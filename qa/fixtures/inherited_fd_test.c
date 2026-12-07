// Build with the Android NDK and run in the SDK emulator, outside a fenced process.
#include "../../app/src/main/cpp/inherited_fd.h"
#include <assert.h>
#include <fcntl.h>
#include <unistd.h>

int main(void) {
    assert(is_unix_queue_field("scm_fds: 0\n"));
    assert(is_unix_queue_field("scm_fds:\t24\n"));
    assert(!is_unix_queue_field("scm_fds: -1\n"));
    assert(!is_unix_queue_field("scm_fds:"));
    assert(!is_unix_queue_field("other: scm_fds: 0\n"));
    int file = open("/dev/null", O_RDONLY | O_CLOEXEC);
    int pair[2];
    assert(file >= 0 && socketpair(AF_UNIX, SOCK_STREAM, 0, pair) == 0);
    struct statfs fs;
    assert(fstatfs(pair[0], &fs) == 0 && fs.f_type == SOCKFS_MAGIC);
    assert(kernel_reports_unix_queue(pair[0]));
    assert(classify_inherited_fd(file, 0, EACCES) == FD_NON_SOCKET);
    assert(classify_inherited_fd(pair[0], 0, EACCES) == FD_LOCAL);
    int domains[] = {AF_INET, AF_INET6};
    int types[] = {SOCK_STREAM, SOCK_DGRAM};
    for (size_t i = 0; i < 2; i++) {
        for (size_t j = 0; j < 2; j++) {
            int fd = socket(domains[i], types[j], 0);
            assert(fd >= 0);
            assert(classify_inherited_fd(fd, 0, EACCES) == FD_UNKNOWN);
            assert(!kernel_reports_unix_queue(fd));
            close(fd);
        }
    }
    assert(classify_inherited_fd(-1, 0, EACCES) == FD_UNKNOWN);
    close(pair[0]);
    close(pair[1]);
    close(file);
    puts("PASS inherited descriptors with SO_DOMAIN denied");
    return 0;
}
