// SPDX-License-Identifier: Apache-2.0
// kaeru-chroot-exec: enter a Ryū KaeruOS chroot with root's dangerous capabilities removed.
//
//   kaeru-chroot-exec [-u HOSTNAME] [-n] [-P | -U UID:GID[:G1,G2...]] ROOT COMMAND [ARG...]
//
//   -u NAME  private UTS namespace with hostname NAME (prompts name the chroot, not the phone)
//   -n       private network namespace with only loopback up (airgapped run)
//   -P       privileged: keep every capability (vault cryptsetup, explicit user request only)
//   -U SPEC  after the capability drop, become UID:GID with exactly the listed supplementary
//            groups (none if the list is omitted), set no_new_privs and clear every capability
//            set. Numeric only. Cannot be combined with -P.
//
// Plain `chroot` as Android root is not a boundary: with all capabilities a process inside can
// reach the phone through /proc/1/root, open_by_handle_at, a second chroot, mount, mknod, module
// loading or raw I/O. This drops those capabilities from the bounding, inheritable and ambient
// sets before exec, so neither the command nor anything it starts (setuid binaries, root
// daemons) can get them back. Kept: what package managers and network tools need (DAC_OVERRIDE,
// CHOWN, FOWNER, SETUID/SETGID, KILL, SETFCAP, NET_ADMIN, NET_RAW, NET_BIND_SERVICE...).
//
// Lives in /system_ext/bin (read-only, verified) on purpose: a compromised chroot could replace
// its own setpriv/capsh, but not this.

#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <linux/capability.h>
#include <net/if.h>
#include <sched.h>
#include <stdio.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <grp.h>
#include <unistd.h>

#ifndef PR_CAP_AMBIENT
#define PR_CAP_AMBIENT 47
#define PR_CAP_AMBIENT_CLEAR_ALL 4
#endif

// Capability numbers (kept literal so an older uapi header still builds this).
static const int kDrop[] = {
    2,   // DAC_READ_SEARCH: open_by_handle_at reaches any host inode ("shocker" escape)
    9,   // LINUX_IMMUTABLE
    15,  // IPC_OWNER
    16,  // SYS_MODULE: kernel modules
    17,  // SYS_RAWIO: /dev/mem, /proc/kcore, ioperm
    18,  // SYS_CHROOT: chroot-in-chroot escape
    19,  // SYS_PTRACE: /proc/1/root, other processes' memory, fds and environment
    20,  // SYS_PACCT
    21,  // SYS_ADMIN: mount, remount /sys or /proc rw, namespaces, swapon, setns...
    22,  // SYS_BOOT: reboot, kexec
    25,  // SYS_TIME
    27,  // MKNOD: block device nodes for the phone's partitions
    30,  // AUDIT_CONTROL
    32,  // MAC_OVERRIDE
    33,  // MAC_ADMIN: SELinux policy
    34,  // SYSLOG: kernel log, kernel pointers
    37,  // AUDIT_READ
    38,  // PERFMON
    39,  // BPF
    40,  // CHECKPOINT_RESTORE
};

static void die(const char* what) {
    fprintf(stderr, "kaeru-chroot-exec: %s: %s\n", what, strerror(errno));
    exit(126);
}

static void usage(void) {
    fprintf(stderr, "usage: kaeru-chroot-exec [-u HOSTNAME] [-n] [-P | -U UID:GID[:G1,G2...]] ROOT COMMAND "
            "[ARG...]\n");
    exit(2);
}

static void loopback_up(void) {
    int s = socket(AF_INET, SOCK_DGRAM | SOCK_CLOEXEC, 0);
    if (s < 0) die("socket");
    struct ifreq ifr;
    memset(&ifr, 0, sizeof(ifr));
    strncpy(ifr.ifr_name, "lo", IFNAMSIZ - 1);
    if (ioctl(s, SIOCGIFFLAGS, &ifr) < 0) die("SIOCGIFFLAGS lo");
    ifr.ifr_flags |= IFF_UP | IFF_RUNNING;
    if (ioctl(s, SIOCSIFFLAGS, &ifr) < 0) die("SIOCSIFFLAGS lo");
    close(s);
}

// An inherited descriptor for a directory outside ROOT lets fchdir/openat walk out of a chroot
// whatever the capabilities, so nothing but stdin/stdout/stderr crosses into the chroot.
static void close_extra_fds(void) {
#ifdef SYS_close_range
    if (syscall(SYS_close_range, 3U, ~0U, 0U) == 0) return;
#endif
    long max = sysconf(_SC_OPEN_MAX);
    if (max < 0 || max > 65536) max = 65536;
    for (int fd = 3; fd < max; fd++) close(fd);
}

static void drop_caps(void) {
    for (size_t i = 0; i < sizeof(kDrop) / sizeof(kDrop[0]); i++) {
        // EINVAL: the running kernel does not know this capability, so nothing can hold it.
        if (prctl(PR_CAPBSET_DROP, kDrop[i], 0, 0, 0) < 0 && errno != EINVAL) die("PR_CAPBSET_DROP");
    }
    if (prctl(PR_CAP_AMBIENT, PR_CAP_AMBIENT_CLEAR_ALL, 0, 0, 0) < 0 && errno != EINVAL) {
        die("PR_CAP_AMBIENT_CLEAR_ALL");
    }
    // Root's exec grants inheritable | bounding, so the dropped capabilities must leave the
    // inheritable set too; also clear them from permitted/effective right now.
    struct __user_cap_header_struct hdr = {_LINUX_CAPABILITY_VERSION_3, 0};
    struct __user_cap_data_struct data[2];
    if (syscall(SYS_capget, &hdr, data) < 0) die("capget");
    for (size_t i = 0; i < sizeof(kDrop) / sizeof(kDrop[0]); i++) {
        int c = kDrop[i];
        unsigned bit = 1U << (c % 32);
        data[c / 32].effective &= ~bit;
        data[c / 32].permitted &= ~bit;
        data[c / 32].inheritable &= ~bit;
    }
    if (syscall(SYS_capset, &hdr, data) < 0) die("capset");
}

#define MAX_USER_GROUPS 32

struct user_spec {
    uid_t uid;
    gid_t gid;
    gid_t groups[MAX_USER_GROUPS];
    size_t ngroups;
};

// A plain decimal id: digits only (strtoul alone would accept spaces, '+' and '-'), no overflow,
// and not 0xFFFFFFFF, which is (uid_t)-1, "unchanged" to setuid-family calls.
static int parse_id(const char* s, size_t len, uint32_t* out) {
    if (len == 0 || len > 10) return -1;
    for (size_t i = 0; i < len; i++) {
        if (s[i] < '0' || s[i] > '9') return -1;
    }
    char buf[11];
    memcpy(buf, s, len);
    buf[len] = '\0';
    char* end = NULL;
    errno = 0;
    unsigned long v = strtoul(buf, &end, 10);
    if (errno != 0 || end == buf || *end != '\0' || v >= 0xFFFFFFFFUL) return -1;
    *out = (uint32_t)v;
    return 0;
}

static int parse_user_spec(const char* spec, struct user_spec* u) {
    memset(u, 0, sizeof(*u));
    const char* c1 = strchr(spec, ':');
    if (!c1) return -1;
    uint32_t v;
    if (parse_id(spec, (size_t)(c1 - spec), &v) < 0) return -1;
    u->uid = v;
    const char* g = c1 + 1;
    const char* c2 = strchr(g, ':');
    if (parse_id(g, c2 ? (size_t)(c2 - g) : strlen(g), &v) < 0) return -1;
    u->gid = v;
    if (!c2) return 0;
    const char* p = c2 + 1;
    for (;;) {
        const char* comma = strchr(p, ',');
        if (u->ngroups >= MAX_USER_GROUPS) return -1;
        if (parse_id(p, comma ? (size_t)(comma - p) : strlen(p), &v) < 0) return -1;
        u->groups[u->ngroups++] = v;
        if (!comma) return 0;
        p = comma + 1;
    }
}

// Becomes the target user for good: nothing can be regained by exec or by a later setuid(0).
// Runs after drop_caps(), while we still hold SETPCAP/SETUID/SETGID.
static void become_user(const struct user_spec* u) {
    // Empty the bounding set too, so no exec (even of a file with file capabilities) can grant
    // anything. Needs CAP_SETPCAP, which is lost with the uid change below.
    for (int c = 0; c < 64; c++) {
        if (prctl(PR_CAPBSET_READ, c, 0, 0, 0) == 1 && prctl(PR_CAPBSET_DROP, c, 0, 0, 0) < 0) {
            die("PR_CAPBSET_DROP");
        }
    }
    if (setgroups(u->ngroups, u->groups) < 0) die("setgroups");
    if (setgid(u->gid) < 0) die("setgid");
    if (setuid(u->uid) < 0) die("setuid");
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) < 0) die("PR_SET_NO_NEW_PRIVS");
    if (prctl(PR_CAP_AMBIENT, PR_CAP_AMBIENT_CLEAR_ALL, 0, 0, 0) < 0 && errno != EINVAL) {
        die("PR_CAP_AMBIENT_CLEAR_ALL");
    }
    struct __user_cap_header_struct hdr = {_LINUX_CAPABILITY_VERSION_3, 0};
    struct __user_cap_data_struct data[2];
    memset(data, 0, sizeof(data));
    if (syscall(SYS_capset, &hdr, data) < 0) die("capset");
    // Verify rather than trust: ids, no way back to root, and nothing left in any set.
    if (getuid() != u->uid || geteuid() != u->uid || getgid() != u->gid || getegid() != u->gid) {
        errno = EPERM;
        die("uid/gid not applied");
    }
    if (u->uid != 0 && (setuid(0) == 0 || geteuid() == 0)) {
        errno = EPERM;
        die("root regained");
    }
    memset(data, 0xff, sizeof(data));
    if (syscall(SYS_capget, &hdr, data) < 0) die("capget");
    if (data[0].effective | data[0].permitted | data[0].inheritable | data[1].effective |
        data[1].permitted | data[1].inheritable) {
        errno = EPERM;
        die("capabilities not cleared");
    }
}

int main(int argc, char** argv) {
    const char* host = NULL;
    const char* userspec = NULL;
    int netns = 0, privileged = 0, opt;
    while ((opt = getopt(argc, argv, "+u:nPU:")) != -1) {
        switch (opt) {
            case 'u': host = optarg; break;
            case 'n': netns = 1; break;
            case 'P': privileged = 1; break;
            case 'U': userspec = optarg; break;
            default: usage();
        }
    }
    if (argc - optind < 2) usage();
    struct user_spec user;
    if (userspec) {
        if (privileged || parse_user_spec(userspec, &user) < 0) usage();
    }
    const char* root = argv[optind];
    char** cmd = &argv[optind + 1];

    if (getuid() != 0 && geteuid() != 0) {
        errno = EPERM;
        die("must run as root");
    }
    int flags = (host ? CLONE_NEWUTS : 0) | (netns ? CLONE_NEWNET : 0);
    if (flags && unshare(flags) < 0) die("unshare");
    if (host && sethostname(host, strlen(host)) < 0) die("sethostname");
    if (netns) loopback_up();

    close_extra_fds();
    if (chdir(root) < 0) die("chdir ROOT");
    if (chroot(".") < 0) die("chroot");
    if (chdir("/") < 0) die("chdir /");

    if (privileged) {
        fprintf(stderr, "kaeru-chroot-exec: PRIVILEGED session: full root, no isolation\n");
    } else {
        drop_caps();
        if (userspec) become_user(&user);
    }
    execvp(cmd[0], cmd);
    die(cmd[0]);
    return 127;
}
