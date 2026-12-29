// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "run_tool.h"

#include <gtest/gtest.h>

#include <chrono>

using ryu::RunTool;

TEST(RunTool, OutputAndExitCode) {
  auto r = RunTool({ "/bin/sh", "-c", "echo one; echo two >&2; exit 2" }, 5000);
  EXPECT_EQ(2, r.exit_code);
  EXPECT_EQ("one\ntwo\n", r.output);
  EXPECT_EQ("two", r.last_line());
}
TEST(RunTool, MissingProgramIsNotSuccess) {
  EXPECT_NE(0, RunTool({ "/nonexistent" }, 5000).exit_code);
}
TEST(RunTool, StuckProgramIsStopped) {
  const auto t = std::chrono::steady_clock::now();
  EXPECT_NE(0, RunTool({ "/bin/sh", "-c", "exec sleep 30" }, 200).exit_code);
  EXPECT_LT(std::chrono::steady_clock::now() - t, std::chrono::seconds(5));
}
TEST(RunTool, KilledIsNotSuccess) {
  EXPECT_NE(0, RunTool({ "/bin/sh", "-c", "kill -9 $$" }, 5000).exit_code);
}
