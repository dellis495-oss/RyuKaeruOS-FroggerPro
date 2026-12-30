// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// A small ADB client for one job: pair with this phone's own Wireless debugging and run one
// shell command there, so RyuHeart can start its helper without a computer or another app.
#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace ryuadb {

using Bytes = std::vector<uint8_t>;

// Kept in step with BuiltInAdb.Code in Kotlin.
enum Status {
    OK = 0,
    CANNOT_CONNECT = 1,  // nothing listens on that port
    WRONG_CODE = 2,      // pairing: the six digits do not match
    NOT_PAIRED = 3,      // connecting: the phone does not know our key
    BAD_KEY = 4,         // our own key could not be read
    PROTOCOL = 5,        // the other side answered something unexpected
    TIMED_OUT = 6,
};

// A fresh RSA-2048 key as PKCS#8. Empty on failure.
Bytes generateKey();

// The key's public half the way ADB stores it: base64, a space, the name.
std::string publicKeyLine(const Bytes& pkcs8, const std::string& name);

Status pair(const std::string& host, int port, const std::string& code, const Bytes& pkcs8,
            const std::string& name);

// Runs one command and collects what it prints (at most 64 KiB).
Status shell(const std::string& host, int port, const Bytes& pkcs8, const std::string& command,
             int timeoutMs, std::string* output);

}  // namespace ryuadb
