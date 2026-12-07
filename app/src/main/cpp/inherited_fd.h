#ifndef AIBROWSER_INHERITED_FD_H
#define AIBROWSER_INHERITED_FD_H

#include <errno.h>
#include <linux/magic.h>
#include <stdbool.h>
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/vfs.h>

// The caller pins the open file description for the entire inspection.
enum fd_kind { FD_UNKNOWN, FD_NON_SOCKET, FD_LOCAL };

static bool is_unix_queue_field(const char *line) {
    const char prefix[] = "scm_fds:";
    if (strncmp(line, prefix, sizeof(prefix) - 1) != 0) return false;
    const char *p = line + sizeof(prefix) - 1;
    p += strspn(p, " \t");
    size_t digits = strspn(p, "0123456789");
    if (!digits) return false;
    p += digits;
    return *p == '\0' || strcmp(p, "\n") == 0;
}

static bool kernel_reports_unix_queue(int fd) {
    char path[64];
    snprintf(path, sizeof(path), "/proc/self/fdinfo/%d", fd);
    FILE *info = fopen(path, "re");
    if (!info) return false;
    // Linux net/unix/af_unix.c emits this field for Unix sockets.
    // Only consult it for a socket, never for fdinfo produced by another file type.
    char line[256];
    bool found = false;
    while (fgets(line, sizeof(line), info)) {
        if (is_unix_queue_field(line)) {
            found = true;
            break;
        }
    }
    fclose(info);
    return found;
}

static enum fd_kind classify_inherited_fd(int fd, int domain, int domain_error) {
    if (domain_error == 0) return domain == AF_UNIX ? FD_LOCAL : FD_UNKNOWN;
    if (domain_error == ENOTSOCK) return FD_NON_SOCKET;

    struct stat st;
    bool have_stat = fstat(fd, &st) == 0;
    if (have_stat && !S_ISSOCK(st.st_mode)) return FD_NON_SOCKET;

    struct sockaddr_storage address;
    socklen_t length = sizeof(address);
    if (getsockname(fd, (struct sockaddr *)&address, &length) == 0 && length >= sizeof(sa_family_t))
        return address.ss_family == AF_UNIX ? FD_LOCAL : FD_UNKNOWN;
    length = sizeof(address);
    if (getpeername(fd, (struct sockaddr *)&address, &length) == 0 && length >= sizeof(sa_family_t))
        return address.ss_family == AF_UNIX ? FD_LOCAL : FD_UNKNOWN;

    // Some OEM policies prohibit per-socket getattr on inherited Zygote sockets.
    // statfs examines the filesystem, while procfs renders the protocol-specific queue field.
    struct statfs fs;
    bool socket_file = have_stat || (fstatfs(fd, &fs) == 0 && fs.f_type == SOCKFS_MAGIC);
    if (socket_file && kernel_reports_unix_queue(fd)) return FD_LOCAL;
    return FD_UNKNOWN;
}
#endif
