// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Lock-Screen Duress PIN/Password provisioner (/system_ext/bin/kaeru-duress).
//
// Writes a salted PBKDF2-HMAC-SHA256 hash to /data/system/kaeru_duress.hash (0600 system:system),
// checked in constant time by LockSettingsService.doVerifyCredential() on lock-screen entry.
// Matching the duress PIN triggers `sys.kaeru.duress_burn=1` -> `kaeru-mode duress-exec`.
//
// Usage (as root):
//   kaeru-duress status
//   kaeru-duress set [pin_or_password]   (reads hidden TTY or stdin if omitted)
//   kaeru-duress clear
//   kaeru-duress reboot <on|off>         (also reboot to BFU after burn completes)
//   kaeru-duress shred-vaults <on|off>   (cryptographically shred LUKS2 vault headers on burn/duress)
//   kaeru-duress factory-reset <on|off>  (default on: destroy the storage keys and factory reset)

#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <termios.h>
#include <unistd.h>

#include <openssl/crypto.h>
#include <openssl/evp.h>
#include <openssl/rand.h>

#include <string>

namespace {

constexpr const char* kHashPath = "/data/system/kaeru_duress.hash";
constexpr const char* kStateDir = "/data/local/kaeru";
constexpr const char* kRebootFlag = "/data/local/kaeru/duress_reboot";
constexpr const char* kShredVaultsFlag = "/data/local/kaeru/duress_shred_vaults";
// On unless the file says 0: duress destroys every key that decrypts /data and factory resets.
constexpr const char* kFactoryResetFlag = "/data/local/kaeru/duress_factory_reset";
constexpr uint32_t kIterations = 120000;
constexpr size_t kSaltLen = 16;
constexpr size_t kKeyLen = 32;
constexpr uid_t kSystemUid = 1000;
constexpr gid_t kSystemGid = 1000;

std::string ToHex(const uint8_t* data, size_t len) {
    static const char kHex[] = "0123456789abcdef";
    std::string out(len * 2, '\0');
    for (size_t i = 0; i < len; ++i) {
        out[i * 2] = kHex[(data[i] >> 4) & 0x0F];
        out[i * 2 + 1] = kHex[data[i] & 0x0F];
    }
    return out;
}

bool ReadSecret(std::string* out) {
    struct termios oldt {};
    bool tty = isatty(STDIN_FILENO);
    if (tty) {
        fprintf(stderr, "Enter duress PIN/password (min 4 chars): ");
        fflush(stderr);
        if (tcgetattr(STDIN_FILENO, &oldt) == 0) {
            struct termios newt = oldt;
            newt.c_lflag &= ~static_cast<tcflag_t>(ECHO);
            tcsetattr(STDIN_FILENO, TCSAFLUSH, &newt);
        }
    }
    char buf[256] = {};
    char* res = fgets(buf, sizeof(buf), stdin);
    if (tty) {
        tcsetattr(STDIN_FILENO, TCSAFLUSH, &oldt);
        fprintf(stderr, "\n");
    }
    if (!res) return false;
    size_t len = strlen(buf);
    while (len > 0 && (buf[len - 1] == '\n' || buf[len - 1] == '\r')) {
        buf[--len] = '\0';
    }
    out->assign(buf, len);
    OPENSSL_cleanse(buf, sizeof(buf));
    return true;
}

int ReadBoolFlag(const char* path) {
    if (FILE* f = fopen(path, "re")) {
        char b[16] = {};
        int v = (fgets(b, sizeof(b), f) && b[0] == '1') ? 1 : 0;
        fclose(f);
        return v;
    }
    return 0;
}

int FactoryResetOn() {
    FILE* f = fopen(kFactoryResetFlag, "re");
    if (!f) return 1;
    char b[8] = {0};
    int v = (fgets(b, sizeof(b), f) && b[0] == '0') ? 0 : 1;
    fclose(f);
    return v;
}

int WriteBoolFlag(const char* path, int v) {
    mkdir(kStateDir, 0700);
    FILE* f = fopen(path, "we");
    if (!f) return 1;
    fprintf(f, "%d\n", v ? 1 : 0);
    fclose(f);
    chmod(path, 0600);
    return 0;
}

int CmdStatus() {
    struct stat st {};
    bool configured = (stat(kHashPath, &st) == 0);
    printf("duress_configured=%d\n", configured ? 1 : 0);
    printf("duress_reboot=%d\n", ReadBoolFlag(kRebootFlag));
    printf("duress_shred_vaults=%d\n", ReadBoolFlag(kShredVaultsFlag));
    printf("duress_factory_reset=%d\n", FactoryResetOn());
    return 0;
}

int CmdSet(int argc, char** argv) {
    std::string secret;
    if (argc >= 3) {
        secret = argv[2];
    } else if (!ReadSecret(&secret)) {
        fprintf(stderr, "[kaeru-duress] failed to read credential\n");
        return 1;
    }
    if (secret.size() < 4 || secret.size() > 128) {
        OPENSSL_cleanse(&secret[0], secret.size());
        fprintf(stderr, "[kaeru-duress] credential must be 4..128 characters\n");
        return 2;
    }

    uint8_t salt[kSaltLen];
    uint8_t key[kKeyLen];
    if (RAND_bytes(salt, sizeof(salt)) != 1) {
        OPENSSL_cleanse(&secret[0], secret.size());
        fprintf(stderr, "[kaeru-duress] RAND_bytes failed\n");
        return 1;
    }
    int ok = PKCS5_PBKDF2_HMAC(secret.data(), static_cast<int>(secret.size()),
                               salt, sizeof(salt), kIterations, EVP_sha256(),
                               sizeof(key), key);
    OPENSSL_cleanse(&secret[0], secret.size());
    if (ok != 1) {
        OPENSSL_cleanse(key, sizeof(key));
        fprintf(stderr, "[kaeru-duress] PBKDF2 failed\n");
        return 1;
    }

    std::string line = "pbkdf2-sha256$" + std::to_string(kIterations) + "$" +
                       ToHex(salt, sizeof(salt)) + "$" + ToHex(key, sizeof(key)) + "\n";
    OPENSSL_cleanse(key, sizeof(key));

    std::string tmp = std::string(kHashPath) + ".tmp";
    int fd = open(tmp.c_str(), O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    if (fd < 0) {
        fprintf(stderr, "[kaeru-duress] open(%s) failed: %s\n", tmp.c_str(), strerror(errno));
        return 1;
    }
    ssize_t wr = write(fd, line.data(), line.size());
    fsync(fd);
    fchmod(fd, 0600);
    fchown(fd, kSystemUid, kSystemGid);
    close(fd);
    if (wr != static_cast<ssize_t>(line.size()) || rename(tmp.c_str(), kHashPath) != 0) {
        unlink(tmp.c_str());
        fprintf(stderr, "[kaeru-duress] atomic write failed: %s\n", strerror(errno));
        return 1;
    }
    printf("[kaeru-duress] Duress PIN/password configured (%u PBKDF2-SHA256 iterations).\n", kIterations);
    return CmdStatus();
}

int CmdClear() {
    int fd = open(kHashPath, O_WRONLY | O_CLOEXEC);
    if (fd >= 0) {
        uint8_t zeros[256] = {};
        (void)write(fd, zeros, sizeof(zeros));
        fsync(fd);
        close(fd);
    }
    unlink(kHashPath);
    printf("[kaeru-duress] Duress PIN/password cleared.\n");
    return CmdStatus();
}

int CmdReboot(int argc, char** argv) {
    if (argc < 3) {
        fprintf(stderr, "usage: kaeru-duress reboot <on|off>\n");
        return 2;
    }
    int v = (strcmp(argv[2], "on") == 0 || strcmp(argv[2], "1") == 0) ? 1 : 0;
    if (WriteBoolFlag(kRebootFlag, v) != 0) return 1;
    return CmdStatus();
}

int CmdShredVaults(int argc, char** argv) {
    if (argc < 3) {
        fprintf(stderr, "usage: kaeru-duress shred-vaults <on|off>\n");
        return 2;
    }
    int v = (strcmp(argv[2], "on") == 0 || strcmp(argv[2], "1") == 0) ? 1 : 0;
    if (WriteBoolFlag(kShredVaultsFlag, v) != 0) return 1;
    return CmdStatus();
}

int CmdFactoryReset(int argc, char** argv) {
    if (argc < 3) {
        fprintf(stderr, "usage: kaeru-duress factory-reset <on|off>\n");
        return 2;
    }
    int v = (strcmp(argv[2], "on") == 0 || strcmp(argv[2], "1") == 0) ? 1 : 0;
    if (WriteBoolFlag(kFactoryResetFlag, v) != 0) return 1;
    return CmdStatus();
}

} // namespace

int main(int argc, char** argv) {
    if (getuid() != 0) {
        fprintf(stderr, "[kaeru-duress] ERROR: run as root\n");
        return 1;
    }
    std::string cmd = (argc >= 2) ? argv[1] : "status";
    if (cmd == "status") return CmdStatus();
    if (cmd == "set") return CmdSet(argc, argv);
    if (cmd == "clear") return CmdClear();
    if (cmd == "reboot") return CmdReboot(argc, argv);
    if (cmd == "shred-vaults") return CmdShredVaults(argc, argv);
    if (cmd == "factory-reset") return CmdFactoryReset(argc, argv);
    fprintf(stderr, "usage: kaeru-duress <status|set [pin]|clear|reboot <on|off>|shred-vaults <on|off>|"
            "factory-reset <on|off>>\n");
    return 2;
}
