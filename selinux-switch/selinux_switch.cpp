// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
//
// selinux-switch: password-gated SELinux enforcing/permissive switch for FroggerPro.
//
// Run as root, e.g. `su -c selinux-switch <command>`:
//   selinux-switch status          current mode and whether a password is set
//   selinux-switch set-password    set the password, or change it (asks for the current one)
//   selinux-switch permissive      switch to permissive (asks for the password)
//   selinux-switch enforcing       switch to enforcing (no password: it only adds protection)
//
// The password is read from the terminal with echo off, or as one line from stdin
// when stdin is not a terminal. It is stored as a salted PBKDF2-SHA256 hash in
// /data/adb/selinux-switch/password (root only, 0600).
//
// The mode is the kernel's runtime enforce flag, so the phone always boots enforcing.
// This gates the switch, not root: any process that already has root can write
// /sys/fs/selinux/enforce itself. Which apps get root is the real gate.
//
// `permissive` also writes /data/adb/selinux-switch/permissive-boot (the current boot_id), and
// `enforcing` removes it. `kaeru-mode selinux-guard` re-enforces any Permissive switch that has
// no marker for this boot (for example NetHunter's CompatCheckService running setenforce 0).

#define LOG_TAG "selinux-switch"

#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdio.h>
#include <string.h>
#include <sys/file.h>
#include <sys/stat.h>
#include <termios.h>
#include <unistd.h>

#include <string>
#include <vector>

#include <android-base/file.h>
#include <android-base/parseint.h>
#include <android-base/strings.h>
#include <android-base/unique_fd.h>
#include <log/log.h>
#include <openssl/crypto.h>
#include <openssl/digest.h>
#include <openssl/evp.h>
#include <openssl/mem.h>
#include <openssl/rand.h>
#include <selinux/selinux.h>

namespace {

constexpr char kParentDir[] = "/data/adb";
constexpr char kDir[] = "/data/adb/selinux-switch";
constexpr char kPasswordFile[] = "/data/adb/selinux-switch/password";
constexpr char kPermissiveMarker[] = "/data/adb/selinux-switch/permissive-boot";
constexpr char kBootIdFile[] = "/proc/sys/kernel/random/boot_id";
constexpr char kScheme[] = "pbkdf2-sha256";
constexpr uint32_t kIterations = 600000;
constexpr uint32_t kMinIterations = 100000;
constexpr uint32_t kMaxIterations = 5000000;
constexpr size_t kSaltLen = 16;
constexpr size_t kKeyLen = 32;
constexpr size_t kMinPasswordLen = 8;
constexpr size_t kMaxPasswordLen = 256;
constexpr unsigned kFailureDelaySeconds = 3;

volatile sig_atomic_t g_tty_saved = 0;
struct termios g_saved_termios = {};

void RestoreTtySignalHandler(int sig) {
    if (g_tty_saved) {
        tcsetattr(STDIN_FILENO, TCSAFLUSH, &g_saved_termios);
    }
    _exit(128 + sig);
}

struct StoredHash {
    uint32_t iterations = 0;
    std::vector<uint8_t> salt;
    std::vector<uint8_t> key;
};

enum class LoadResult { kOk, kMissing, kInvalid };

// Wipes a password from memory when it goes out of scope.
class Secret {
  public:
    ~Secret() { Clear(); }
    std::string& str() { return value_; }
    const std::string& str() const { return value_; }
    void Clear() {
        if (!value_.empty()) OPENSSL_cleanse(value_.data(), value_.size());
        value_.clear();
    }

  private:
    std::string value_;
};

std::string ToHex(const std::vector<uint8_t>& bytes) {
    static constexpr char kDigits[] = "0123456789abcdef";
    std::string out;
    out.reserve(bytes.size() * 2);
    for (uint8_t b : bytes) {
        out.push_back(kDigits[b >> 4]);
        out.push_back(kDigits[b & 0xf]);
    }
    return out;
}

int HexValue(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

bool FromHex(const std::string& hex, std::vector<uint8_t>* out) {
    if (hex.empty() || hex.size() % 2 != 0) return false;
    out->clear();
    out->reserve(hex.size() / 2);
    for (size_t i = 0; i < hex.size(); i += 2) {
        int hi = HexValue(hex[i]);
        int lo = HexValue(hex[i + 1]);
        if (hi < 0 || lo < 0) return false;
        out->push_back(static_cast<uint8_t>((hi << 4) | lo));
    }
    return true;
}

bool Derive(const std::string& password, const std::vector<uint8_t>& salt, uint32_t iterations,
            std::vector<uint8_t>* key) {
    key->assign(kKeyLen, 0);
    return PKCS5_PBKDF2_HMAC(password.data(), password.size(), salt.data(), salt.size(),
                             iterations, EVP_sha256(), key->size(), key->data()) == 1;
}

bool Verify(const StoredHash& hash, const std::string& password) {
    std::vector<uint8_t> key;
    if (!Derive(password, hash.salt, hash.iterations, &key)) return false;
    bool match = key.size() == hash.key.size() &&
                 CRYPTO_memcmp(key.data(), hash.key.data(), key.size()) == 0;
    OPENSSL_cleanse(key.data(), key.size());
    return match;
}

// Reads one line directly via read(2) (no stdio buffering) with pre-reserved buffer.
bool ReadPassword(const char* prompt, Secret* out) {
    out->Clear();
    out->str().reserve(kMaxPasswordLen);
    const bool tty = isatty(STDIN_FILENO);
    struct termios saved = {};
    bool restore = false;
    struct sigaction old_int = {}, old_term = {};
    if (tty) {
        fprintf(stderr, "%s", prompt);
        fflush(stderr);
        if (tcgetattr(STDIN_FILENO, &saved) == 0) {
            g_saved_termios = saved;
            g_tty_saved = 1;
            struct sigaction sa = {};
            sa.sa_handler = RestoreTtySignalHandler;
            sigemptyset(&sa.sa_mask);
            sigaction(SIGINT, &sa, &old_int);
            sigaction(SIGTERM, &sa, &old_term);
            struct termios noecho = saved;
            noecho.c_lflag &= ~(ECHO | ECHONL);
            restore = tcsetattr(STDIN_FILENO, TCSAFLUSH, &noecho) == 0;
        }
    }

    bool too_long = false;
    bool got_eof = false;
    char ch = 0;
    while (true) {
        ssize_t n = TEMP_FAILURE_RETRY(read(STDIN_FILENO, &ch, 1));
        if (n <= 0) {
            got_eof = true;
            break;
        }
        if (ch == '\n') break;
        if (out->str().size() >= kMaxPasswordLen) {
            too_long = true;
            continue;
        }
        out->str().push_back(ch);
    }
    OPENSSL_cleanse(&ch, sizeof(ch));

    if (restore) {
        tcsetattr(STDIN_FILENO, TCSAFLUSH, &saved);
        g_tty_saved = 0;
        sigaction(SIGINT, &old_int, nullptr);
        sigaction(SIGTERM, &old_term, nullptr);
    }
    if (tty) fputc('\n', stderr);

    if (!out->str().empty() && out->str().back() == '\r') out->str().pop_back();
    if (too_long) {
        fprintf(stderr, "Password is longer than %zu characters.\n", kMaxPasswordLen);
        out->Clear();
        return false;
    }
    if (got_eof && out->str().empty()) {
        fprintf(stderr, "No password given.\n");
        return false;
    }
    return true;
}

LoadResult LoadHash(StoredHash* hash) {
    // Open with O_NOFOLLOW and fstat the fd to eliminate path TOCTOU races.
    android::base::unique_fd fd(open(kPasswordFile, O_RDONLY | O_NOFOLLOW | O_CLOEXEC));
    if (fd < 0) {
        if (errno == ENOENT) return LoadResult::kMissing;
        fprintf(stderr, "Cannot read %s: %s\n", kPasswordFile, strerror(errno));
        return LoadResult::kInvalid;
    }
    struct stat st;
    if (fstat(fd, &st) != 0) {
        fprintf(stderr, "Cannot stat %s: %s\n", kPasswordFile, strerror(errno));
        return LoadResult::kInvalid;
    }
    // Refuse a file someone other than root could have written.
    if (!S_ISREG(st.st_mode) || st.st_uid != 0 || (st.st_mode & 0077) != 0) {
        fprintf(stderr, "%s must be a regular file owned by root with mode 0600.\n",
                kPasswordFile);
        return LoadResult::kInvalid;
    }

    std::string content;
    if (!android::base::ReadFdToString(fd, &content)) {
        fprintf(stderr, "Cannot read %s: %s\n", kPasswordFile, strerror(errno));
        return LoadResult::kInvalid;
    }
    std::vector<std::string> parts = android::base::Split(android::base::Trim(content), "$");
    if (parts.size() != 4 || parts[0] != kScheme ||
        !android::base::ParseUint(parts[1], &hash->iterations) ||
        hash->iterations < kMinIterations || hash->iterations > kMaxIterations ||
        !FromHex(parts[2], &hash->salt) || hash->salt.size() < kSaltLen ||
        !FromHex(parts[3], &hash->key) || hash->key.size() != kKeyLen) {
        fprintf(stderr, "%s is not in the expected format.\n", kPasswordFile);
        return LoadResult::kInvalid;
    }
    return LoadResult::kOk;
}

bool EnsureDir(const char* path) {
    if (mkdir(path, 0700) != 0 && errno != EEXIST) {
        fprintf(stderr, "Cannot create %s: %s\n", path, strerror(errno));
        return false;
    }
    android::base::unique_fd dfd(open(path, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC));
    struct stat st;
    if (dfd < 0 || fstat(dfd, &st) != 0 || !S_ISDIR(st.st_mode) || st.st_uid != 0) {
        fprintf(stderr, "%s must be a directory owned by root.\n", path);
        return false;
    }
    return true;
}

bool SaveHash(const StoredHash& hash) {
    if (!EnsureDir(kParentDir) || !EnsureDir(kDir)) return false;
    android::base::unique_fd dir(open(kDir, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC));
    if (dir < 0 || fchmod(dir, 0700) != 0) {
        fprintf(stderr, "Cannot secure %s: %s\n", kDir, strerror(errno));
        return false;
    }

    std::string content = std::string(kScheme) + "$" + std::to_string(hash.iterations) + "$" +
                          ToHex(hash.salt) + "$" + ToHex(hash.key) + "\n";
    std::string tmp_name = "password.tmp." + std::to_string(getpid());
    unlinkat(dir, tmp_name.c_str(), 0);
    android::base::unique_fd fd(
            openat(dir, tmp_name.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC,
                   0600));
    if (fd < 0) {
        fprintf(stderr, "Cannot create %s/%s: %s\n", kDir, tmp_name.c_str(), strerror(errno));
        return false;
    }
    if (!android::base::WriteFully(fd, content.data(), content.size()) || fsync(fd) != 0) {
        fprintf(stderr, "Cannot write %s/%s: %s\n", kDir, tmp_name.c_str(), strerror(errno));
        unlinkat(dir, tmp_name.c_str(), 0);
        return false;
    }
    fd.reset();
    if (renameat(dir, tmp_name.c_str(), dir, "password") != 0) {
        fprintf(stderr, "Cannot replace %s: %s\n", kPasswordFile, strerror(errno));
        unlinkat(dir, tmp_name.c_str(), 0);
        return false;
    }
    fsync(dir);
    return true;
}

// Asks for the stored password. Serializes attempts via flock and sleeps on failure.
bool CheckPassword(const StoredHash& hash, const char* prompt) {
    android::base::unique_fd lock_fd(open(kDir, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC));
    if (lock_fd >= 0) flock(lock_fd, LOCK_EX);
    Secret password;
    if (!ReadPassword(prompt, &password)) return false;
    if (Verify(hash, password.str())) return true;
    ALOGW("wrong password");
    sleep(kFailureDelaySeconds);
    fprintf(stderr, "Wrong password.\n");
    return false;
}

const char* ModeName(int enforce) {
    switch (enforce) {
        case 1:
            return "Enforcing";
        case 0:
            return "Permissive";
        default:
            return "Unknown";
    }
}

int CmdStatus() {
    StoredHash hash;
    LoadResult loaded = LoadHash(&hash);
    printf("SELinux: %s\n", ModeName(security_getenforce()));
    printf("Password: %s\n", loaded == LoadResult::kOk        ? "set"
                             : loaded == LoadResult::kMissing ? "not set"
                                                              : "invalid file");
    return 0;
}

bool IsPermissiveAuthorizedThisBoot() {
    std::string boot_id, marker;
    if (!android::base::ReadFileToString(kBootIdFile, &boot_id)) return false;
    android::base::unique_fd fd(open(kPermissiveMarker, O_RDONLY | O_NOFOLLOW | O_CLOEXEC));
    if (fd < 0 || !android::base::ReadFdToString(fd, &marker)) return false;
    boot_id = android::base::Trim(boot_id);
    return !boot_id.empty() && android::base::Trim(marker) == boot_id;
}

// Atomically record (or clear) that this boot's Permissive mode was authorized with the password.
bool UpdatePermissiveMarker(int enforce) {
    if (enforce != 0) {
        if (unlink(kPermissiveMarker) != 0 && errno != ENOENT) {
            ALOGE("cannot remove %s: %s", kPermissiveMarker, strerror(errno));
            return false;
        }
        return true;
    }
    std::string boot_id;
    if (!android::base::ReadFileToString(kBootIdFile, &boot_id) || !EnsureDir(kDir)) {
        ALOGE("cannot record authorized permissive mode");
        return false;
    }
    android::base::unique_fd dir(open(kDir, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC));
    if (dir < 0) {
        ALOGE("cannot open %s: %s", kDir, strerror(errno));
        return false;
    }
    std::string tmp_name = "permissive-boot.tmp." + std::to_string(getpid());
    unlinkat(dir, tmp_name.c_str(), 0);
    android::base::unique_fd fd(
            openat(dir, tmp_name.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC,
                   0600));
    std::string data = android::base::Trim(boot_id) + "\n";
    if (fd < 0 || !android::base::WriteFully(fd, data.data(), data.size()) || fsync(fd) != 0) {
        ALOGE("cannot write %s/%s: %s", kDir, tmp_name.c_str(), strerror(errno));
        unlinkat(dir, tmp_name.c_str(), 0);
        return false;
    }
    fd.reset();
    if (renameat(dir, tmp_name.c_str(), dir, "permissive-boot") != 0) {
        ALOGE("cannot replace %s: %s", kPermissiveMarker, strerror(errno));
        unlinkat(dir, tmp_name.c_str(), 0);
        return false;
    }
    fsync(dir);
    return true;
}

int SetMode(int enforce) {
    // Mark before switching so the guard never sees an authorized Permissive without a marker.
    if (enforce == 0 && !UpdatePermissiveMarker(0)) {
        fprintf(stderr, "Cannot record authorized Permissive marker; refusing to lower SELinux.\n");
        return 1;
    }
    if (security_setenforce(enforce) != 0) {
        int saved = errno;
        if (enforce == 0) UpdatePermissiveMarker(1);
        errno = saved;
        fprintf(stderr, "Cannot set SELinux to %s: %s\n", ModeName(enforce), strerror(errno));
        ALOGE("setenforce %d failed: %s", enforce, strerror(errno));
        return 1;
    }
    if (enforce != 0) UpdatePermissiveMarker(enforce);
    ALOGI("SELinux set to %s", ModeName(enforce));
    printf("SELinux: %s\n", ModeName(security_getenforce()));
    return 0;
}

int CmdEnforcing() {
    // Always clear any stale permissive-boot marker even if SELinux is already Enforcing
    // (e.g., switched back via `setenforce 1`), so kaeru_selinux_guard stays armed.
    UpdatePermissiveMarker(1);
    if (security_getenforce() == 1) {
        printf("SELinux is already Enforcing.\n");
        return 0;
    }
    return SetMode(1);
}

int CmdPermissive() {
    if (security_getenforce() == 0 && IsPermissiveAuthorizedThisBoot()) {
        printf("SELinux is already Permissive.\n");
        return 0;
    }
    StoredHash hash;
    switch (LoadHash(&hash)) {
        case LoadResult::kOk:
            break;
        case LoadResult::kMissing:
            fprintf(stderr, "No password is set. Run 'selinux-switch set-password' first.\n");
            return 1;
        case LoadResult::kInvalid:
            return 1;
    }
    if (!CheckPassword(hash, "Password: ")) return 1;
    return SetMode(0);
}

int CmdSetPassword() {
    StoredHash current;
    switch (LoadHash(&current)) {
        case LoadResult::kOk:
            if (!CheckPassword(current, "Current password: ")) return 1;
            break;
        case LoadResult::kMissing:
            break;
        case LoadResult::kInvalid:
            fprintf(stderr, "Fix or delete %s first.\n", kPasswordFile);
            return 1;
    }

    Secret first, second;
    if (!ReadPassword("New password: ", &first)) return 1;
    if (first.str().size() < kMinPasswordLen) {
        fprintf(stderr, "Password must be at least %zu characters.\n", kMinPasswordLen);
        return 1;
    }
    if (!ReadPassword("Repeat new password: ", &second)) return 1;
    if (first.str() != second.str()) {
        fprintf(stderr, "Passwords do not match.\n");
        return 1;
    }

    StoredHash hash;
    hash.iterations = kIterations;
    hash.salt.assign(kSaltLen, 0);
    if (RAND_bytes(hash.salt.data(), hash.salt.size()) != 1 ||
        !Derive(first.str(), hash.salt, hash.iterations, &hash.key)) {
        fprintf(stderr, "Cannot derive the password hash.\n");
        return 1;
    }
    if (!SaveHash(hash)) return 1;
    ALOGI("password %s", current.key.empty() ? "set" : "changed");
    printf("Password saved.\n");
    return 0;
}

void Usage() {
    fprintf(stderr,
            "Usage: selinux-switch <command>\n"
            "  status         show the SELinux mode and whether a password is set\n"
            "  set-password   set or change the password\n"
            "  permissive     switch to Permissive (asks for the password)\n"
            "  enforcing      switch to Enforcing\n"
            "The phone always boots Enforcing. Must run as root.\n");
}

}  // namespace

int main(int argc, char** argv) {
    if (argc != 2) {
        Usage();
        return 2;
    }
    const std::string cmd = argv[1];
    if (cmd == "-h" || cmd == "--help" || cmd == "help") {
        Usage();
        return 0;
    }
    if (getuid() != 0) {
        fprintf(stderr, "selinux-switch must run as root (try: su -c selinux-switch %s).\n",
                cmd.c_str());
        return 1;
    }
    if (is_selinux_enabled() <= 0) {
        fprintf(stderr, "SELinux is not enabled.\n");
        return 1;
    }

    if (cmd == "status") return CmdStatus();
    if (cmd == "enforcing") return CmdEnforcing();
    if (cmd == "permissive") return CmdPermissive();
    if (cmd == "set-password") return CmdSetPassword();
    Usage();
    return 2;
}
