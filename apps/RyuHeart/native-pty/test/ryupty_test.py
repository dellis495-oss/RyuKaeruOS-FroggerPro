#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Runs both ends of ryupty on the PC, joined by pipes as on the phone."""
import fcntl, os, pty, re, select, signal, struct, subprocess, sys, termios, time

exe = sys.argv[1]
done = 0


def ok(cond, what):
    global done
    if not cond:
        sys.exit(f"FAILED: {what}")
    done += 1


def size(fd, rows, cols):
    fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", rows, cols, 0, 0))


class Pair:
    """A terminal (ours), `ryupty tty` on it, `ryupty host` behind that."""

    def __init__(self, *program, rows=33, cols=101):
        self.master, slave = pty.openpty()
        size(slave, rows, cols)
        self.slave = slave
        self.before = termios.tcgetattr(slave)
        self.tty = subprocess.Popen([exe, "tty"], stdin=slave, stdout=subprocess.PIPE, start_new_session=True,
                                    preexec_fn=lambda: fcntl.ioctl(0, termios.TIOCSCTTY, 0))
        self.host = subprocess.Popen([exe, "host", "xterm-test", *program], stdin=self.tty.stdout, stdout=subprocess.PIPE,
                                     env={**os.environ, "CLASSPATH": "leak"})
        self.tty.stdout.close()
        self.text = b""

    def until(self, pattern, seconds=5):
        end = time.time() + seconds
        while not re.search(pattern, self.text):
            if time.time() > end or not select.select([self.host.stdout], [], [], end - time.time())[0]:
                sys.exit(f"FAILED: no {pattern!r} in {self.text[-300:]!r}")
            got = os.read(self.host.stdout.fileno(), 65536)
            if not got:
                sys.exit(f"FAILED: ended before {pattern!r}: {self.text[-300:]!r}")
            self.text += got

    def type(self, text):
        self.text = b""
        os.write(self.master, text)

    def rest(self):
        while got := os.read(self.host.stdout.fileno(), 65536):
            self.text += got
        return self.host.wait(5)


p = Pair("/bin/sh")
p.type(b"stty size; echo $TERM [$CLASSPATH] $((6*7)); tty\n")
p.until(rb"33 101\r\n"); ok(True, "first size")
p.until(rb"xterm-test \[\] 42"); ok(True, "TERM set, CLASSPATH gone")
p.until(rb"/dev/pts/\d+"); ok(True, "a real terminal")
size(p.slave, 50, 90)
os.kill(p.tty.pid, signal.SIGWINCH)
time.sleep(0.2)
p.type(b"stty size\n"); p.until(rb"50 90"); ok(True, "resize")
p.type(b"cd /usr; pwd\n"); p.until(rb"\n/usr\r"); ok(True, "cd stays")
p.type(b"sleep 60\n"); time.sleep(0.3); p.type(b"\x03"); time.sleep(0.2)
p.type(b"echo back$((1+1))\n"); p.until(rb"back2"); ok(True, "Ctrl-C ends the program, not the shell")
p.type(b"stty raw -echo; echo go; head -c 200000 | cksum; stty sane\n"); p.until(rb"go")
blob = os.urandom(200000)
want = subprocess.run(["cksum"], input=blob, stdout=subprocess.PIPE).stdout.split()[0]
sent = 0
while sent < len(blob):
    sent += os.write(p.master, blob[sent:sent + 1024])
p.until(want + rb" 200000", 20); ok(True, "200000 random bytes arrive whole")
p.type(b"exit 7\n"); ok(p.rest() == 7, "exit code")
os.kill(p.tty.pid, signal.SIGTERM); p.tty.wait(5)
ok(termios.tcgetattr(p.slave) == p.before, "terminal restored")

p = Pair("/bin/sh", "-c", "seq 1 60000")
ok(p.rest() == 0 and p.text.endswith(b"\r\n60000\r\n") and p.text.count(b"\n") == 60000, "all output before the end")
p.tty.wait(5); ok(termios.tcgetattr(p.slave) == p.before, "terminal restored when the other end goes")

p = Pair("/bin/sh", "-c", "kill -9 $$"); ok(p.rest() == 137, "killed program")
p = Pair("/nonexistent"); ok(p.rest() == 127, "missing program")

p = Pair("/bin/sh", "-c", "echo pid $$; exec sleep 60"); p.until(rb"pid \d+\r")
pid = int(re.search(rb"pid (\d+)", p.text)[1])
p.tty.kill(); p.tty.wait()
p.host.wait(5); time.sleep(0.2)
ok(not os.path.exists(f"/proc/{pid}"), "nothing left behind when the terminal app dies")

r = subprocess.run([exe, "host", "x", "/bin/echo", "no"], input=b"\0\0\1a", stdout=subprocess.PIPE)
ok(r.returncode == 125 and r.stdout == b"", "no program without a window size")
print(f"ryupty: {done} checks pass")
