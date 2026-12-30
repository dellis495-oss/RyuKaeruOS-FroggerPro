// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The two ends of App access's live shell, joined by plain pipes.
//
//   ryupty tty                       in the terminal app: raw mode, keys and window size to stdout
//   ryupty host TERM PROGRAM ARG...  as the shell user: runs PROGRAM on a new terminal
//
// From tty to host go frames: one byte (0 keys, 1 window size), a length of two bytes, high byte
// first, and that many bytes. A window size is rows and columns, two bytes each. The first frame is
// always a window size. From host to tty goes what the program prints, unchanged.
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

enum { KEYS = 0, SIZE = 1, MAX = 4096 };

static int wake[2];

static void on_signal(int sig) {
    int saved = errno;
    unsigned char b = (unsigned char)sig;
    ssize_t n = write(wake[1], &b, 1);
    (void)n;
    errno = saved;
}

static void watch(int sig) {
    struct sigaction a;
    memset(&a, 0, sizeof a);
    a.sa_handler = on_signal;
    a.sa_flags = SA_RESTART;
    sigaction(sig, &a, NULL);
}

static int open_wake(void) {
    if (pipe2(wake, O_CLOEXEC | O_NONBLOCK) != 0) return -1;
    signal(SIGPIPE, SIG_IGN);
    return 0;
}

static int write_all(int fd, const void* data, size_t n) {
    const char* p = data;
    while (n > 0) {
        ssize_t w = write(fd, p, n);
        if (w < 0 && errno == EINTR) continue;
        if (w <= 0) return -1;
        p += w;
        n -= (size_t)w;
    }
    return 0;
}

static int read_all(int fd, void* data, size_t n) {
    char* p = data;
    while (n > 0) {
        ssize_t r = read(fd, p, n);
        if (r < 0 && errno == EINTR) continue;
        if (r <= 0) return -1;
        p += r;
        n -= (size_t)r;
    }
    return 0;
}

// ---- In the terminal app ----

static int send_frame(unsigned char type, const unsigned char* data, size_t n) {
    unsigned char f[3 + MAX] = {type, (unsigned char)(n >> 8), (unsigned char)n};
    memcpy(f + 3, data, n);
    return write_all(1, f, 3 + n);
}

static int send_size(void) {
    struct winsize w = {0};
    if (ioctl(0, TIOCGWINSZ, &w) != 0 || w.ws_row == 0 || w.ws_col == 0) {
        w.ws_row = 24;
        w.ws_col = 80;
    }
    unsigned char d[4] = {(unsigned char)(w.ws_row >> 8), (unsigned char)w.ws_row,
                          (unsigned char)(w.ws_col >> 8), (unsigned char)w.ws_col};
    return send_frame(SIZE, d, sizeof d);
}

static int run_tty(void) {
    struct termios before, raw;
    if (tcgetattr(0, &before) != 0 || open_wake() != 0) return 1;
    watch(SIGWINCH);
    watch(SIGTERM);
    watch(SIGINT);
    watch(SIGHUP);
    raw = before;
    cfmakeraw(&raw);
    if (tcsetattr(0, TCSADRAIN, &raw) != 0) return 1;
    int ok = send_size() == 0;
    unsigned char buf[MAX];
    // The last entry asks for nothing, so poll reports only that the reader has gone.
    struct pollfd p[3] = {{0, POLLIN, 0}, {wake[0], POLLIN, 0}, {1, 0, 0}};
    while (ok) {
        if (poll(p, 3, -1) < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (p[2].revents != 0) break;
        if (p[1].revents != 0) {
            unsigned char sig;
            while (ok && read(wake[0], &sig, 1) == 1) ok = sig == SIGWINCH && send_size() == 0;
        }
        if (ok && p[0].revents != 0) {
            ssize_t n = read(0, buf, sizeof buf);
            if (n < 0 && (errno == EINTR || errno == EAGAIN)) continue;
            ok = n > 0 && send_frame(KEYS, buf, (size_t)n) == 0;
        }
    }
    tcsetattr(0, TCSADRAIN, &before);
    return 0;
}

// ---- As the shell user ----

static void set_size(int fd, const unsigned char* d) {
    struct winsize w = {0};
    w.ws_row = (unsigned short)(d[0] << 8 | d[1]);
    w.ws_col = (unsigned short)(d[2] << 8 | d[3]);
    ioctl(fd, TIOCSWINSZ, &w);
}

static void child(const char* name, const char* term, char** argv) {
    setsid();
    int fd = open(name, O_RDWR);
    if (fd < 0 || ioctl(fd, TIOCSCTTY, 0) != 0) _exit(126);
    dup2(fd, 0);
    dup2(fd, 1);
    dup2(fd, 2);
    if (fd > 2) close(fd);
    for (int i = 3; i < 1024; i++) close(i);
    signal(SIGPIPE, SIG_DFL);
    setenv("TERM", term, 1);
    unsetenv("CLASSPATH");
    execv(argv[0], argv);
    perror(argv[0]);
    _exit(127);
}

static int run_host(const char* term, char** argv) {
    unsigned char head[3], data[MAX];
    if (read_all(0, head, 3) != 0 || head[0] != SIZE || head[1] != 0 || head[2] != 4 || read_all(0, data, 4) != 0) return 125;
    int m = open("/dev/ptmx", O_RDWR | O_CLOEXEC);
    char name[64];
    if (m < 0 || grantpt(m) != 0 || unlockpt(m) != 0 || ptsname_r(m, name, sizeof name) != 0) return 126;
    struct termios t;
    if (tcgetattr(m, &t) == 0) {
        t.c_iflag |= IUTF8;
        tcsetattr(m, TCSANOW, &t);
    }
    set_size(m, data);
    if (open_wake() != 0) return 126;
    watch(SIGCHLD);
    watch(SIGTERM);
    watch(SIGHUP);
    pid_t pid = fork();
    if (pid < 0) return 126;
    if (pid == 0) child(name, term, argv);
    fcntl(m, F_SETFL, O_NONBLOCK);

    // Frames are taken in pieces, and keys the program has not read yet hold back the next ones.
    size_t have = 0, want = 0;  // of the header, then of the body
    int body = 0, status = 0, ended = 0;
    unsigned char keys[MAX], out[16384];
    size_t from = 0, till = 0;
    while (!ended) {
        struct pollfd p[4] = {{from == till ? 0 : -1, POLLIN, 0},
                              {m, (short)(POLLIN | (from < till ? POLLOUT : 0)), 0},
                              {wake[0], POLLIN, 0},
                              {1, 0, 0}};
        if (poll(p, 4, -1) < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (p[3].revents != 0) break;
        if (p[2].revents != 0) {
            unsigned char sig;
            int stop = 0;
            while (read(wake[0], &sig, 1) == 1) stop |= sig != SIGCHLD;
            if (stop) break;
            ended = waitpid(pid, &status, WNOHANG) == pid;
        }
        if (p[1].revents & (POLLIN | POLLHUP | POLLERR)) {
            ssize_t n = read(m, out, sizeof out);
            if (n > 0) {
                if (write_all(1, out, (size_t)n) != 0) break;
            } else if (n == 0 || (errno != EAGAIN && errno != EINTR)) {
                // Every process has closed the terminal. The program itself is about to end.
                if (!ended) ended = waitpid(pid, &status, 0) == pid;
            }
        }
        if (from < till && (p[1].revents & POLLOUT)) {
            ssize_t n = write(m, keys + from, till - from);
            if (n > 0) from += (size_t)n;
        }
        if (p[0].revents != 0) {
            size_t need = body ? want : 3;
            ssize_t n = read(0, (body ? data : head) + have, need - have);
            if (n < 0 && errno == EINTR) continue;
            if (n <= 0) break;
            have += (size_t)n;
            if (have < need) continue;
            have = 0;
            if (!body) {
                want = (size_t)(head[1] << 8 | head[2]);
                if (want > MAX) break;
                body = want > 0;
                continue;
            }
            body = 0;
            if (head[0] == SIZE && want == 4) {
                set_size(m, data);
            } else if (head[0] == KEYS) {
                memcpy(keys, data, want);
                from = 0;
                till = want;
            }
        }
    }
    if (!ended) {  // The terminal app is gone. Closing the terminal hangs up on the program.
        close(m);
        kill(-pid, SIGHUP);
        for (int i = 0; i < 20 && waitpid(pid, &status, WNOHANG) == 0; i++) usleep(50000);
        kill(-pid, SIGKILL);
        return 129;
    }
    for (;;) {  // What it printed last.
        ssize_t n = read(m, out, sizeof out);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0 || write_all(1, out, (size_t)n) != 0) break;
    }
    return WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
}

int main(int argc, char** argv) {
    if (argc == 2 && strcmp(argv[1], "tty") == 0) return run_tty();
    if (argc >= 4 && strcmp(argv[1], "host") == 0) return run_host(argv[2], argv + 3);
    fprintf(stderr, "Usage: ryupty tty | ryupty host TERM PROGRAM [ARG...]\n");
    return 2;
}
