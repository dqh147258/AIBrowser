#include <android/log.h>
#include <dirent.h>
#include <errno.h>
#include <jni.h>
#include <fcntl.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <pthread.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdlib.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <unistd.h>
#include "inherited_fd.h"

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "AIBrowserFence", __VA_ARGS__)
#if defined(__aarch64__)
#define EXPECTED_ARCH AUDIT_ARCH_AARCH64
#elif defined(__x86_64__)
#define EXPECTED_ARCH AUDIT_ARCH_X86_64
#else
#error "Unsupported probe ABI"
#endif

// Return errno (0 means a descriptor was obtained). No control socket connects or sends.
static int open_socket(int domain, int type) {
    int fd = socket(domain, type | SOCK_CLOEXEC, 0);
    if (fd < 0) return errno;
    close(fd);
    return 0;
}

static bool test_sockets(const char *phase) {
    int v4tcp = open_socket(AF_INET, SOCK_STREAM), v4udp = open_socket(AF_INET, SOCK_DGRAM);
    int v6tcp = open_socket(AF_INET6, SOCK_STREAM), v6udp = open_socket(AF_INET6, SOCK_DGRAM);
    int local = open_socket(AF_UNIX, SOCK_STREAM);
    LOG("phase=%s v4tcp=%d v4udp=%d v6tcp=%d v6udp=%d unix=%d", phase, v4tcp, v4udp, v6tcp, v6udp, local);
    return v4tcp == EPERM && v4udp == EPERM && v6tcp == EPERM && v6udp == EPERM && local == 0;
}

static bool inspect_fds(void) {
    DIR *dir = opendir("/proc/self/fd");
    if (!dir) return false;
    bool safe = true;
    int local = 0, others = 0;
    for (;;) {
        errno = 0;
        struct dirent *ent = readdir(dir);
        if (!ent) {
            if (errno != 0) safe = false;
            break;
        }
        char *end;
        long fd = strtol(ent->d_name, &end, 10);
        if (*end || end == ent->d_name) continue;
        int pinned = fcntl((int)fd, F_DUPFD_CLOEXEC, 0);
        if (pinned < 0) {
            if (errno != EBADF) safe = false;
            continue;
        }
        int domain = 0;
        socklen_t length = sizeof(domain);
        int err = getsockopt(pinned, SOL_SOCKET, SO_DOMAIN, &domain, &length) == 0 ? 0 : errno;
        enum fd_kind kind = classify_inherited_fd(pinned, domain, err);
        close(pinned);
        if (err != 0 && err != ENOTSOCK)
            LOG("phase=fdFallback fd=%ld kind=%d errno=%d", fd, (int)kind, err);
        if (kind == FD_NON_SOCKET) continue;
        if (kind == FD_LOCAL) {
            ++local;
        } else {
            LOG("phase=fdDomainError fd=%ld domain=%d errno=%d", fd, domain, err);
            ++others;
            safe = false;
        }
    }
    closedir(dir);
    LOG("phase=fdSnapshot unix=%d otherOrUnknown=%d clean=%d", local, others, (int)safe);
    return safe;
}

static pthread_barrier_t barrier;
static bool worker_passed;
static void *existing_worker(void *unused) {
    (void)unused;
    pthread_barrier_wait(&barrier);
    pthread_barrier_wait(&barrier);
    worker_passed = test_sockets("existingThread");
    return NULL;
}

static void *new_worker(void *unused) {
    (void)unused;
    worker_passed = test_sockets("newThread");
    return NULL;
}

static long install(void) {
    // Only direct socket creation is measured by this component. IPC/FD delegation
    // and all Gecko child services require independent qualification.
    const unsigned int deny = SECCOMP_RET_ERRNO | EPERM;
    struct sock_filter filter[] = {
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch)),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, EXPECTED_ARCH, 1, 0),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_KILL_PROCESS),
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)),
#if defined(__x86_64__)
        BPF_JUMP(BPF_JMP | BPF_JSET | BPF_K, 0x40000000u, 0, 1),
        BPF_STMT(BPF_RET | BPF_K, deny),
#endif
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_io_uring_enter, 0, 1),
        BPF_STMT(BPF_RET | BPF_K, deny),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_io_uring_register, 0, 1),
        BPF_STMT(BPF_RET | BPF_K, deny),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_io_uring_setup, 0, 1),
        BPF_STMT(BPF_RET | BPF_K, deny),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_socket, 2, 0),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_socketpair, 1, 0),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, args[0])),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, AF_UNIX, 0, 1),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
        BPF_STMT(BPF_RET | BPF_K, deny)
    };
    struct sock_fprog program = { .len = sizeof(filter) / sizeof(filter[0]), .filter = filter };
    errno = 0;
    int system_filter = prctl(PR_GET_SECCOMP, 0, 0, 0, 0);
    LOG("phase=beforeNNP inheritedSeccomp=%d errno=%d", system_filter, errno);
    if (system_filter != SECCOMP_MODE_FILTER) { errno = ENOTSUP; return -1; }
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0)) return -1;
    LOG("phase=beforeTSYNC nnp=%d syscall=%d", prctl(PR_GET_NO_NEW_PRIVS, 0, 0, 0, 0), __NR_seccomp);
    return syscall(__NR_seccomp, SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_TSYNC, &program);
}

JNIEXPORT jboolean JNICALL Java_app_aibrowser_fence_NetworkFence_nativeInstallAndVerify(JNIEnv *env, jclass cls) {
    (void)env;
    (void)cls;
    pthread_t worker;
    if (pthread_barrier_init(&barrier, NULL, 2)) return JNI_FALSE;
    if (pthread_create(&worker, NULL, existing_worker, NULL)) {
        pthread_barrier_destroy(&barrier);
        return JNI_FALSE;
    }
    pthread_barrier_wait(&barrier);
    long result = install();
    int err = errno;
    LOG("phase=afterTSYNC result=%ld errno=%d", result, err);
    pthread_barrier_wait(&barrier);
    pthread_join(worker, NULL);
    pthread_barrier_destroy(&barrier);
    bool existing = worker_passed;
    if (result != 0) return JNI_FALSE;
    if (pthread_create(&worker, NULL, new_worker, NULL)) return JNI_FALSE;
    pthread_join(worker, NULL);
    bool calling = test_sockets("callingThread");
    bool fds = inspect_fds();
    return fds && existing && worker_passed && calling;
}
