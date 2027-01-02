// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "console.h"

#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <sys/wait.h>
#include <unistd.h>

#include <utility>

namespace ryu {

// Descriptor 9 tells where the command ended up. The command itself does not get it.
static constexpr const char* kScript = "trap 'pwd >&9' EXIT; cd \"$1\" 2>/dev/null; eval \"$2\" 9>&-";

Console::Console(std::string shell, std::string folder, Output out)
    : shell_(std::move(shell)), folder_(std::move(folder)), out_(std::move(out)) {}

Console::~Console() {
  Close();
}

void Console::Close() {
  std::lock_guard<std::mutex> lock(start_);
  closed_ = true;
  Stop();
  if (thread_.joinable()) thread_.join();
}

bool Console::Run(const std::string& command) {
  std::lock_guard<std::mutex> lock(start_);
  if (running_ || closed_) return false;
  if (thread_.joinable()) thread_.join();
  int out[2], where[2];
  if (pipe2(out, O_CLOEXEC) != 0) return false;
  if (pipe2(where, O_CLOEXEC) != 0) {
    close(out[0]);
    close(out[1]);
    return false;
  }
  const std::string script = kScript;
  const char* argv[] = { shell_.c_str(), "-c", script.c_str(), "sh", folder_.c_str(), command.c_str(), nullptr };
  const int null = open("/dev/null", O_RDONLY | O_CLOEXEC);
  const pid_t pid = fork();
  if (pid == 0) {
    // Only calls that are safe after fork in a program with threads.
    setsid();
    dup2(null, STDIN_FILENO);
    dup2(out[1], STDOUT_FILENO);
    dup2(out[1], STDERR_FILENO);
    if (where[1] == 9) {
      fcntl(9, F_SETFD, 0);
    } else {
      dup2(where[1], 9);
    }
    execv(argv[0], const_cast<char**>(argv));
    _exit(127);
  }
  if (null >= 0) close(null);
  close(out[1]);
  close(where[1]);
  if (pid < 0) {
    close(out[0]);
    close(where[0]);
    return false;
  }
  running_ = true;
  pid_ = pid;
  thread_ = std::thread(&Console::Follow, this, pid, out[0], where[0]);
  return true;
}

void Console::Stop() {
  if (const pid_t pid = pid_; pid > 0) {
    kill(-pid, SIGKILL);
    kill(pid, SIGKILL);  // just started: it may not lead its own group yet
  }
}

void Console::Follow(pid_t pid, int out_fd, int folder_fd) {
  std::string folder;
  pollfd fds[] = { { out_fd, POLLIN, 0 }, { folder_fd, POLLIN, 0 } };
  bool ended = false;
  // Something left in the background may hold the pipe open: stop listening once the shell ended
  // and has nothing more to say.
  while (fds[0].fd >= 0) {
    siginfo_t info = {};
    if (!ended) ended = waitid(P_PID, pid, &info, WEXITED | WNOHANG | WNOWAIT) == 0 && info.si_pid == pid;
    const int n = poll(fds, 2, ended ? 0 : 100);
    if (n < 0 && errno != EINTR) break;
    if (n <= 0) {
      if (ended) break;
      continue;
    }
    for (pollfd& f : fds) {
      if (f.fd < 0 || f.revents == 0) continue;
      char buf[4096];
      const ssize_t got = read(f.fd, buf, sizeof(buf));
      if (got <= 0) {
        f.fd = -1;
      } else if (f.fd == out_fd) {
        out_(std::string(buf, got), false);
      } else {
        folder.append(buf, got);
      }
    }
  }
  // The output ends before the shell writes its folder.
  int status = 0;
  while (true) {
    siginfo_t info = {};
    if (waitid(P_PID, pid, &info, WEXITED | WNOWAIT) == 0 || errno != EINTR) break;
  }
  if (fds[1].fd >= 0) {
    fcntl(folder_fd, F_SETFL, O_NONBLOCK);
    char buf[4096];
    for (ssize_t got; (got = read(folder_fd, buf, sizeof(buf))) > 0;) folder.append(buf, got);
  }
  close(out_fd);
  close(folder_fd);
  pid_ = 0;  // before the number may be used again
  while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {
  }
  if (!folder.empty() && folder.back() == '\n') folder.pop_back();
  if (!folder.empty()) folder_ = folder;
  std::string last;
  if (WIFSIGNALED(status)) last = "[stopped]\n";
  if (WIFEXITED(status) && WEXITSTATUS(status) != 0) last = "[exit " + std::to_string(WEXITSTATUS(status)) + "]\n";
  running_ = false;
  out_(last, true);
}

}  // namespace ryu
