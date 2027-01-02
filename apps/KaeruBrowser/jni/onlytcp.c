// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Takes away this process's right to open anything but TCP connections, for good and for every
// program it starts. WebRTC can then not go around Tor, and Android refuses name lookups too,
// because it only answers apps that may open such connections. Tor itself only needs TCP.
#include <errno.h>
#include <jni.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <netinet/in.h>
#include <stddef.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <unistd.h>

#define LOAD(field) BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, field))
#define SAME(value, yes, no) BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, value, yes, no)
#define RETURN(what) BPF_STMT(BPF_RET | BPF_K, what)

static int can_open(int family, int type) {
    int s = socket(family, type | SOCK_CLOEXEC, 0);
    if (s < 0) return 0;
    close(s);
    return 1;
}

JNIEXPORT jboolean JNICALL
Java_org_froggerpro_browser_OnlyTcp_lock(JNIEnv *env __unused, jclass type __unused) {
    struct sock_filter rules[] = {
        LOAD(arch),
        SAME(AUDIT_ARCH_AARCH64, 1, 0),
        RETURN(SECCOMP_RET_ERRNO | EPERM),
        LOAD(nr),
        SAME(__NR_socket, 0, 6),
        LOAD(args[0]),
        SAME(AF_INET, 1, 0),
        SAME(AF_INET6, 0, 3),
        LOAD(args[1]),
        BPF_STMT(BPF_ALU | BPF_AND | BPF_K, 0xf), // without SOCK_CLOEXEC and SOCK_NONBLOCK
        SAME(SOCK_STREAM, 0, 1),
        RETURN(SECCOMP_RET_ALLOW),
        RETURN(SECCOMP_RET_ERRNO | EPERM),
    };
    struct sock_fprog program = {sizeof(rules) / sizeof(rules[0]), rules};
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0)) return JNI_FALSE;
    // TSYNC: also for the threads that run already. Anything but 0 means it did not work for all.
    if (syscall(__NR_seccomp, SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_TSYNC, &program)) return JNI_FALSE;
    return !can_open(AF_INET, SOCK_DGRAM) && !can_open(AF_INET6, SOCK_DGRAM) && !can_open(AF_INET, SOCK_RAW) &&
           can_open(AF_INET, SOCK_STREAM);
}
