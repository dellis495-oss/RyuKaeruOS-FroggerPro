// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Runs one shell command after another for the Terminal page. The folder is kept between commands.
// Programs that ask questions get no answer: there is no keyboard behind them.
#pragma once

#include <sys/types.h>

#include <atomic>
#include <functional>
#include <mutex>
#include <string>
#include <thread>

namespace ryu {

class Console {
 public:
  // out is called from another thread, with text as it arrives. done says the command ended.
  using Output = std::function<void(const std::string& text, bool done)>;
  Console(std::string shell, std::string folder, Output out);
  ~Console();
  bool Run(const std::string& command);  // false while another one runs
  void Stop();                           // ends the running command and what it started
  void Close();                          // Stop, and nothing runs any more; for the thread that owns it
  bool running() const { return running_; }
  std::string folder() const { return folder_; }  // only while nothing runs

 private:
  void Follow(pid_t pid, int out_fd, int folder_fd);
  std::string shell_, folder_;
  Output out_;
  std::atomic<bool> running_{ false }, closed_{ false };
  std::mutex start_;  // Run and Close come from different threads
  std::atomic<pid_t> pid_{ 0 };
  std::thread thread_;
};

}  // namespace ryu
