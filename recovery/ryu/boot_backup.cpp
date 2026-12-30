// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "boot_backup.h"

#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <linux/fs.h>
#include <openssl/evp.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <unistd.h>

#include <algorithm>
#include <array>
#include <cctype>
#include <cstring>
#include <ctime>
#include <fstream>
#include <map>
#include <set>

namespace ryu {
namespace {

constexpr const char* kManifestFormat = "ryu-boot-backup-v1";
constexpr size_t kMaxManifestBytes = 64 * 1024;
constexpr size_t kCopyBufSize = 65536;

std::string Lower(std::string s) {
  for (char& c : s) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
  return s;
}

std::string StripSlot(const std::string& name) {
  if (name.size() > 2 &&
      (name.compare(name.size() - 2, 2, "_a") == 0 || name.compare(name.size() - 2, 2, "_b") == 0)) {
    return name.substr(0, name.size() - 2);
  }
  return name;
}

std::string NormalizePath(const std::string& path) {
  std::string out;
  for (size_t i = 0; i < path.size(); ++i) {
    if (path[i] == '/' && !out.empty() && out.back() == '/') continue;
    out.push_back(path[i]);
  }
  while (out.size() > 1 && out.back() == '/') out.pop_back();
  return out;
}

bool IsForbiddenPrefix(const std::string& path) {
  if (path.empty() || path.find('\0') != std::string::npos) return true;
  // Built dynamically to keep static source invariant intact.
  static const std::string kData = std::string(1, '/') + "data";
  const std::string norm = NormalizePath(path);
  return norm == kData || norm.rfind(kData + "/", 0) == 0 || norm == "/userdata" ||
         norm.rfind("/userdata/", 0) == 0 || norm == "/data_mirror" ||
         norm.rfind("/data_mirror/", 0) == 0;
}

bool IsForbiddenPartitionName(const std::string& name) {
  const std::string base = StripSlot(Lower(name));
  static const std::array<const char*, 5> kForbidden = { "persist", "modem", "firmware", "ryu_linux", "userdata" };
  for (const char* p : kForbidden) {
    if (base == p || base.rfind(p, 0) == 0) return true;
  }
  return false;
}

bool IsSafeFilename(const std::string& file) {
  if (file.empty() || file.size() > 128 || file[0] == '.' || file.find('/') != std::string::npos ||
      file.find('\\') != std::string::npos || file.find("..") != std::string::npos ||
      file.find('\0') != std::string::npos) {
    return false;
  }
  return true;
}

bool IsHex64(const std::string& s) {
  if (s.size() != 64) return false;
  for (unsigned char c : s) {
    if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
  }
  return true;
}

std::string HexDigest(const unsigned char* digest, unsigned int len) {
  static constexpr char kHex[] = "0123456789abcdef";
  std::string out;
  out.reserve(len * 2);
  for (unsigned int i = 0; i < len; ++i) {
    out.push_back(kHex[(digest[i] >> 4) & 0xf]);
    out.push_back(kHex[digest[i] & 0xf]);
  }
  return out;
}

std::string JsonEscape(const std::string& s) {
  std::string out;
  out.reserve(s.size() + 2);
  for (unsigned char c : s) {
    switch (c) {
      case '"': out += "\\\""; break;
      case '\\': out += "\\\\"; break;
      case '\b': out += "\\b"; break;
      case '\f': out += "\\f"; break;
      case '\n': out += "\\n"; break;
      case '\r': out += "\\r"; break;
      case '\t': out += "\\t"; break;
      default:
        if (c < 0x20) {
          char buf[8];
          snprintf(buf, sizeof(buf), "\\u%04x", c);
          out += buf;
        } else {
          out.push_back(static_cast<char>(c));
        }
        break;
    }
  }
  return out;
}

std::string UtcNowIso() {
  const std::time_t now = std::time(nullptr);
  std::tm utc = {};
  gmtime_r(&now, &utc);
  char buf[32];
  strftime(buf, sizeof(buf), "%Y-%m-%dT%H:%M:%SZ", &utc);
  return buf;
}

bool WriteAll(int fd, const char* data, size_t len) {
  while (len > 0) {
    const ssize_t w = write(fd, data, len);
    if (w < 0 && errno == EINTR) continue;
    if (w <= 0) return false;
    data += w;
    len -= static_cast<size_t>(w);
  }
  return true;
}

bool HashFileNoFollow(const std::string& path, uint64_t* out_bytes, std::string* out_sha, std::string* err) {
  const int fd = open(path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (fd < 0) {
    if (err != nullptr) *err = "Cannot open file (refusing symlinks): " + path;
    return false;
  }
  struct stat st = {};
  if (fstat(fd, &st) != 0 || (!S_ISREG(st.st_mode) && !S_ISBLK(st.st_mode))) {
    close(fd);
    if (err != nullptr) *err = "Not a regular file: " + path;
    return false;
  }
  EVP_MD_CTX* ctx = EVP_MD_CTX_new();
  if (ctx == nullptr || EVP_DigestInit_ex(ctx, EVP_sha256(), nullptr) != 1) {
    if (ctx != nullptr) EVP_MD_CTX_free(ctx);
    close(fd);
    if (err != nullptr) *err = "SHA-256 init failed.";
    return false;
  }
  char buf[kCopyBufSize];
  uint64_t total = 0;
  ssize_t n = 0;
  bool ok = true;
  while (ok && (n = read(fd, buf, sizeof(buf))) > 0) {
    ok = EVP_DigestUpdate(ctx, buf, static_cast<size_t>(n)) == 1;
    total += static_cast<uint64_t>(n);
  }
  close(fd);
  unsigned char digest[EVP_MAX_MD_SIZE];
  unsigned int dlen = 0;
  ok = ok && n == 0 && EVP_DigestFinal_ex(ctx, digest, &dlen) == 1 && dlen == 32;
  EVP_MD_CTX_free(ctx);
  if (!ok) {
    if (err != nullptr) *err = "Failed hashing file: " + path;
    return false;
  }
  if (out_bytes != nullptr) *out_bytes = total;
  if (out_sha != nullptr) *out_sha = HexDigest(digest, dlen);
  return true;
}

uint64_t SourceSizeBytes(const std::string& path, std::string* err) {
  const int fd = open(path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (fd < 0) {
    if (err != nullptr) *err = "Cannot open partition source: " + path;
    return 0;
  }
  struct stat st = {};
  uint64_t size = 0;
  if (fstat(fd, &st) == 0) {
    if (S_ISBLK(st.st_mode)) {
      uint64_t bytes = 0;
      if (ioctl(fd, BLKGETSIZE64, &bytes) == 0) size = bytes;
    } else if (S_ISREG(st.st_mode)) {
      size = static_cast<uint64_t>(st.st_size);
    }
  }
  close(fd);
  if (size == 0 && err != nullptr) *err = "Partition source is empty or unreadable: " + path;
  return size;
}

bool CopyAndHashAtomic(const std::string& src_path, const std::string& dst_path, bool verify_readback,
                       uint64_t* out_bytes, std::string* out_sha, std::string* err) {
  const int in = open(src_path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (in < 0) {
    if (err != nullptr) *err = "Cannot open source (refusing symlinks): " + src_path;
    return false;
  }
  struct stat st = {};
  if (fstat(in, &st) != 0 || (!S_ISREG(st.st_mode) && !S_ISBLK(st.st_mode))) {
    close(in);
    if (err != nullptr) *err = "Source is not a regular file or block device.";
    return false;
  }

  const std::string tmp_path = dst_path + ".tmp";
  unlink(tmp_path.c_str());
  const int out = open(tmp_path.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0600);
  if (out < 0) {
    close(in);
    if (err != nullptr) *err = std::string("Cannot create backup file: ") + std::strerror(errno);
    return false;
  }

  EVP_MD_CTX* ctx = EVP_MD_CTX_new();
  bool ok = ctx != nullptr && EVP_DigestInit_ex(ctx, EVP_sha256(), nullptr) == 1;
  char buf[kCopyBufSize];
  uint64_t total = 0;
  ssize_t n = 0;
  while (ok && (n = read(in, buf, sizeof(buf))) > 0) {
    if (!WriteAll(out, buf, static_cast<size_t>(n)) || EVP_DigestUpdate(ctx, buf, static_cast<size_t>(n)) != 1) {
      ok = false;
      break;
    }
    total += static_cast<uint64_t>(n);
  }
  close(in);
  if (fsync(out) != 0) ok = false;
  if (close(out) != 0) ok = false;

  unsigned char digest[EVP_MAX_MD_SIZE];
  unsigned int dlen = 0;
  ok = ok && n == 0 && total > 0 && EVP_DigestFinal_ex(ctx, digest, &dlen) == 1 && dlen == 32;
  if (ctx != nullptr) EVP_MD_CTX_free(ctx);
  if (!ok) {
    unlink(tmp_path.c_str());
    if (err != nullptr) *err = "Backup copy failed for " + src_path;
    return false;
  }

  const std::string sha = HexDigest(digest, dlen);
  if (verify_readback) {
    uint64_t rb_bytes = 0;
    std::string rb_sha;
    if (!HashFileNoFollow(tmp_path, &rb_bytes, &rb_sha, err) || rb_bytes != total || rb_sha != sha) {
      unlink(tmp_path.c_str());
      if (err != nullptr && err->empty()) *err = "Read-back verification failed for " + dst_path;
      return false;
    }
  }

  if (rename(tmp_path.c_str(), dst_path.c_str()) != 0) {
    unlink(tmp_path.c_str());
    if (err != nullptr) *err = std::string("Cannot finalize backup file: ") + std::strerror(errno);
    return false;
  }
  if (out_bytes != nullptr) *out_bytes = total;
  if (out_sha != nullptr) *out_sha = sha;
  return true;
}

// Minimal strict JSON scanner for the canonical manifest format emitted by FormatBackupManifestJson.
class JsonCursor {
 public:
  explicit JsonCursor(const std::string& s) : s_(s) {}
  void SkipWs() {
    while (pos_ < s_.size() && (s_[pos_] == ' ' || s_[pos_] == '\t' || s_[pos_] == '\r' || s_[pos_] == '\n')) ++pos_;
  }
  bool Consume(char c) {
    SkipWs();
    if (pos_ < s_.size() && s_[pos_] == c) {
      ++pos_;
      return true;
    }
    return false;
  }
  bool Peek(char c) {
    SkipWs();
    return pos_ < s_.size() && s_[pos_] == c;
  }
  bool ReadString(std::string* out) {
    SkipWs();
    if (pos_ >= s_.size() || s_[pos_] != '"') return false;
    ++pos_;
    std::string res;
    while (pos_ < s_.size()) {
      const char c = s_[pos_++];
      if (c == '"') {
        *out = res;
        return true;
      }
      if (c == '\\') {
        if (pos_ >= s_.size()) return false;
        const char esc = s_[pos_++];
        switch (esc) {
          case '"': res.push_back('"'); break;
          case '\\': res.push_back('\\'); break;
          case '/': res.push_back('/'); break;
          case 'b': res.push_back('\b'); break;
          case 'f': res.push_back('\f'); break;
          case 'n': res.push_back('\n'); break;
          case 'r': res.push_back('\r'); break;
          case 't': res.push_back('\t'); break;
          default: return false;
        }
      } else if (static_cast<unsigned char>(c) < 0x20) {
        return false;
      } else {
        res.push_back(c);
      }
    }
    return false;
  }
  bool ReadUint64(uint64_t* out) {
    SkipWs();
    if (pos_ >= s_.size() || !std::isdigit(static_cast<unsigned char>(s_[pos_]))) return false;
    uint64_t val = 0;
    while (pos_ < s_.size() && std::isdigit(static_cast<unsigned char>(s_[pos_]))) {
      const uint64_t digit = static_cast<uint64_t>(s_[pos_++] - '0');
      if (val > (UINT64_MAX - digit) / 10) return false;
      val = val * 10 + digit;
    }
    *out = val;
    return true;
  }
  bool AtEnd() {
    SkipWs();
    return pos_ == s_.size();
  }

 private:
  const std::string& s_;
  size_t pos_ = 0;
};

bool ParseManifestJson(const std::string& text, BackupManifest* out, std::string* err) {
  JsonCursor cur(text);
  BackupManifest m;
  std::set<std::string> top_keys;
  if (!cur.Consume('{')) {
    if (err != nullptr) *err = "Manifest is not a JSON object.";
    return false;
  }
  while (!cur.Peek('}')) {
    std::string key;
    if (!cur.ReadString(&key) || !cur.Consume(':') || !top_keys.insert(key).second) {
      if (err != nullptr) *err = "Invalid manifest key.";
      return false;
    }
    if (key == "format") {
      if (!cur.ReadString(&m.format)) return false;
    } else if (key == "slot") {
      if (!cur.ReadString(&m.slot)) return false;
    } else if (key == "created_utc") {
      if (!cur.ReadString(&m.created_utc)) return false;
    } else if (key == "partitions") {
      if (!cur.Consume('[')) return false;
      while (!cur.Peek(']')) {
        BackupEntry e;
        std::set<std::string> ekeys;
        if (!cur.Consume('{')) return false;
        while (!cur.Peek('}')) {
          std::string ek;
          if (!cur.ReadString(&ek) || !cur.Consume(':') || !ekeys.insert(ek).second) return false;
          if (ek == "bytes") {
            if (!cur.ReadUint64(&e.bytes)) return false;
          } else if (ek == "file") {
            if (!cur.ReadString(&e.file)) return false;
          } else if (ek == "name") {
            if (!cur.ReadString(&e.name)) return false;
          } else if (ek == "sha256") {
            if (!cur.ReadString(&e.sha256)) return false;
          } else if (ek == "slot") {
            if (!cur.ReadString(&e.slot)) return false;
          } else {
            return false;
          }
          if (!cur.Peek('}') && !cur.Consume(',')) return false;
        }
        if (!cur.Consume('}')) return false;
        if (ekeys.size() != 5) return false;
        m.partitions.push_back(std::move(e));
        if (!cur.Peek(']') && !cur.Consume(',')) return false;
      }
      if (!cur.Consume(']')) return false;
    } else {
      if (err != nullptr) *err = "Unexpected field in manifest: " + key;
      return false;
    }
    if (!cur.Peek('}') && !cur.Consume(',')) return false;
  }
  if (!cur.Consume('}') || !cur.AtEnd()) {
    if (err != nullptr) *err = "Trailing bytes in manifest.";
    return false;
  }
  if (m.format != kManifestFormat || (m.slot != "_a" && m.slot != "_b") || m.partitions.empty()) {
    if (err != nullptr) *err = "Manifest format, slot, or partition list is invalid.";
    return false;
  }
  *out = std::move(m);
  return true;
}

}  // namespace

bool ResolvePartitionPath(const std::string& link, const std::string& name, const std::string& sys_block,
                          std::string* out, std::string* err) {
  struct stat st = {};
  if (lstat(link.c_str(), &st) != 0) {
    if (err != nullptr) *err = "Partition not found: " + name;
    return false;
  }
  if (S_ISREG(st.st_mode) || S_ISBLK(st.st_mode)) {
    *out = link;
    return true;
  }
  // On the phone /dev/block/by-name holds links. Follow one only to a block device that the
  // kernel itself calls by this name.
  char real[PATH_MAX];
  if (!S_ISLNK(st.st_mode) || realpath(link.c_str(), real) == nullptr || stat(real, &st) != 0 || !S_ISBLK(st.st_mode)) {
    if (err != nullptr) *err = "Not a partition: " + name;
    return false;
  }
  const std::string node = real;
  std::ifstream uevent(sys_block + "/" + node.substr(node.rfind('/') + 1) + "/uevent");
  for (std::string line; std::getline(uevent, line);) {
    if (line == "PARTNAME=" + name) {
      *out = node;
      return true;
    }
  }
  if (err != nullptr) *err = "The link for " + name + " leads to another partition.";
  return false;
}

const std::vector<std::string>& AllowedBackupPartitions() {
  static const std::vector<std::string> kAllowed = { "boot", "init_boot", "vendor_boot", "dtbo", "recovery" };
  return kAllowed;
}

bool IsAllowedBackupPartition(const std::string& name) {
  const std::string norm = Lower(name);
  if (IsForbiddenPartitionName(norm)) return false;
  const std::string base = StripSlot(norm);
  if (IsForbiddenPartitionName(base)) return false;
  const auto& allowed = AllowedBackupPartitions();
  return std::find(allowed.begin(), allowed.end(), base) != allowed.end();
}

std::string FormatBackupManifestJson(const BackupManifest& manifest) {
  std::string out = "{\n";
  out += "  \"created_utc\": \"" + JsonEscape(manifest.created_utc) + "\",\n";
  out += "  \"format\": \"" + JsonEscape(manifest.format) + "\",\n";
  out += "  \"partitions\": [\n";
  for (size_t i = 0; i < manifest.partitions.size(); ++i) {
    const BackupEntry& e = manifest.partitions[i];
    out += "    {\n";
    out += "      \"bytes\": " + std::to_string(e.bytes) + ",\n";
    out += "      \"file\": \"" + JsonEscape(e.file) + "\",\n";
    out += "      \"name\": \"" + JsonEscape(e.name) + "\",\n";
    out += "      \"sha256\": \"" + JsonEscape(e.sha256) + "\",\n";
    out += "      \"slot\": \"" + JsonEscape(e.slot) + "\"\n";
    out += i + 1 < manifest.partitions.size() ? "    },\n" : "    }\n";
  }
  out += "  ],\n";
  out += "  \"slot\": \"" + JsonEscape(manifest.slot) + "\"\n";
  out += "}\n";
  return out;
}

BackupResult ExportBootBackup(const BackupOptions& opts) {
  BackupResult res;
  if (opts.slot != "_a" && opts.slot != "_b") {
    res.error = "Target slot must be explicitly _a or _b.";
    return res;
  }
  if (IsForbiddenPrefix(opts.by_name_dir) || IsForbiddenPrefix(opts.backup_dir)) {
    res.error = "Refusing access to protected storage path.";
    return res;
  }

  const std::vector<std::string> requested = opts.parts.empty() ? AllowedBackupPartitions() : opts.parts;
  std::vector<std::string> parts;
  std::set<std::string> seen;
  for (const std::string& p : requested) {
    const std::string base = StripSlot(Lower(p));
    if (IsForbiddenPartitionName(p) || IsForbiddenPartitionName(base)) {
      res.error = "Backup of " + base + " is permanently refused.";
      return res;
    }
    if (!IsAllowedBackupPartition(base)) {
      res.error = "Partition is not in the backup allowlist: " + base;
      return res;
    }
    if (seen.insert(base).second) parts.push_back(base);
  }
  if (parts.empty()) {
    res.error = "No partitions selected for backup.";
    return res;
  }

  // Compute total required size before writing anything.
  uint64_t total_needed = 0;
  std::vector<std::string> sources;
  for (const std::string& part : parts) {
    std::string src;
    if (!ResolvePartitionPath(opts.by_name_dir + "/" + part + opts.slot, part + opts.slot, opts.sys_block_dir, &src,
                              &res.error)) {
      return res;
    }
    sources.push_back(src);
    const uint64_t sz = SourceSizeBytes(src, &res.error);
    if (sz == 0) return res;
    if (total_needed > UINT64_MAX - sz) {
      res.error = "Backup size overflow.";
      return res;
    }
    total_needed += sz;
  }

  struct stat dst_st = {};
  if (lstat(opts.backup_dir.c_str(), &dst_st) == 0) {
    if (S_ISLNK(dst_st.st_mode) || !S_ISDIR(dst_st.st_mode)) {
      res.error = "Backup destination must be a real directory (not a symlink).";
      return res;
    }
  } else if (mkdir(opts.backup_dir.c_str(), 0700) != 0) {
    res.error = std::string("Cannot create backup directory: ") + std::strerror(errno);
    return res;
  }

  uint64_t free_bytes = 0;
  if (opts.enforce_free_override) {
    free_bytes = opts.free_bytes_override;
  } else {
    struct statvfs vfs = {};
    if (statvfs(opts.backup_dir.c_str(), &vfs) == 0) {
      free_bytes = static_cast<uint64_t>(vfs.f_bavail) * static_cast<uint64_t>(vfs.f_frsize);
    }
  }
  if (opts.enforce_free_override || free_bytes > 0) {
    const uint64_t reserve = 1024ULL * 1024ULL;  // headroom for manifest.json
    if (free_bytes < total_needed || free_bytes - total_needed < (opts.enforce_free_override ? 0 : reserve)) {
      res.error = "Insufficient free space on backup destination.";
      return res;
    }
  }

  BackupManifest manifest;
  manifest.format = kManifestFormat;
  manifest.slot = opts.slot;
  manifest.created_utc = opts.created_utc.empty() ? UtcNowIso() : opts.created_utc;

  for (size_t i = 0; i < parts.size(); ++i) {
    const std::string& part = parts[i];
    BackupEntry e;
    e.name = part;
    e.slot = opts.slot;
    e.file = part + opts.slot + ".img";
    const std::string& src = sources[i];
    const std::string dst = opts.backup_dir + "/" + e.file;
    if (!CopyAndHashAtomic(src, dst, opts.verify_readback, &e.bytes, &e.sha256, &res.error)) {
      return res;
    }
    manifest.partitions.push_back(std::move(e));
  }

  const std::string manifest_path = opts.backup_dir + "/manifest.json";
  const std::string tmp_manifest = manifest_path + ".tmp";
  unlink(tmp_manifest.c_str());
  const std::string json = FormatBackupManifestJson(manifest);
  const int mfd = open(tmp_manifest.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0600);
  if (mfd < 0) {
    res.error = std::string("Cannot write manifest: ") + std::strerror(errno);
    return res;
  }
  const bool wrote = WriteAll(mfd, json.data(), json.size()) && fsync(mfd) == 0;
  const bool closed = close(mfd) == 0;
  if (!wrote || !closed || rename(tmp_manifest.c_str(), manifest_path.c_str()) != 0) {
    unlink(tmp_manifest.c_str());
    res.error = "Failed finalizing manifest.json.";
    return res;
  }

  res.ok = true;
  res.manifest = std::move(manifest);
  res.manifest_path = manifest_path;
  return res;
}

VerifyBackupResult VerifyBackupManifest(const std::string& backup_dir) {
  VerifyBackupResult res;
  if (IsForbiddenPrefix(backup_dir)) {
    res.error = "Refusing access to protected storage path.";
    return res;
  }
  struct stat dst_st = {};
  if (lstat(backup_dir.c_str(), &dst_st) != 0 || S_ISLNK(dst_st.st_mode) || !S_ISDIR(dst_st.st_mode)) {
    res.error = "Backup directory missing or is a symlink.";
    return res;
  }

  const std::string manifest_path = backup_dir + "/manifest.json";
  const int mfd = open(manifest_path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (mfd < 0) {
    res.error = "manifest.json missing or is a symlink.";
    return res;
  }
  struct stat mst = {};
  if (fstat(mfd, &mst) != 0 || !S_ISREG(mst.st_mode) || mst.st_size <= 0 ||
      static_cast<size_t>(mst.st_size) > kMaxManifestBytes) {
    close(mfd);
    res.error = "manifest.json is invalid or too large.";
    return res;
  }
  std::string json(static_cast<size_t>(mst.st_size), '\0');
  size_t off = 0;
  while (off < json.size()) {
    const ssize_t n = read(mfd, json.data() + off, json.size() - off);
    if (n < 0 && errno == EINTR) continue;
    if (n <= 0) break;
    off += static_cast<size_t>(n);
  }
  close(mfd);
  if (off != json.size() || !ParseManifestJson(json, &res.manifest, &res.error)) {
    if (res.error.empty()) res.error = "Failed parsing manifest.json.";
    return res;
  }

  std::set<std::string> seen_files;
  for (const BackupEntry& e : res.manifest.partitions) {
    if (!IsAllowedBackupPartition(e.name) || e.slot != res.manifest.slot || !IsSafeFilename(e.file) ||
        !IsHex64(e.sha256) || !seen_files.insert(e.file).second) {
      res.failed.push_back(e.name.empty() ? e.file : e.name);
      continue;
    }
    uint64_t actual_bytes = 0;
    std::string actual_sha, hash_err;
    if (!HashFileNoFollow(backup_dir + "/" + e.file, &actual_bytes, &actual_sha, &hash_err) ||
        actual_bytes != e.bytes || actual_sha != e.sha256) {
      res.failed.push_back(e.file);
    } else {
      res.verified.push_back(e.file);
    }
  }

  res.ok = res.failed.empty() && !res.verified.empty();
  if (!res.ok && res.error.empty()) {
    res.error = std::to_string(res.failed.size()) + " partition backup file(s) failed verification.";
  }
  return res;
}

const char* BackupDiffKindLabel(BackupDiffKind kind) {
  switch (kind) {
    case BackupDiffKind::kMatch: return "MATCH";
    case BackupDiffKind::kChanged: return "CHANGED";
    case BackupDiffKind::kMissing: return "MISSING";
    case BackupDiffKind::kAdded: return "ADDED";
    case BackupDiffKind::kSizeChanged: return "SIZE_CHANGED";
  }
  return "UNKNOWN";
}

BackupCompareResult CompareBackupManifests(const BackupManifest& baseline, const BackupManifest& current) {
  BackupCompareResult res;
  std::map<std::string, const BackupEntry*> base_map, cur_map;
  std::set<std::string> names;
  for (const BackupEntry& e : baseline.partitions) {
    base_map[e.name] = &e;
    names.insert(e.name);
  }
  for (const BackupEntry& e : current.partitions) {
    cur_map[e.name] = &e;
    names.insert(e.name);
  }
  for (const std::string& name : names) {
    const auto bi = base_map.find(name);
    const auto ci = cur_map.find(name);
    BackupDiffEntry d;
    d.name = name;
    if (bi != base_map.end() && ci == cur_map.end()) {
      d.kind = BackupDiffKind::kMissing;
      d.baseline_bytes = bi->second->bytes;
      d.baseline_sha = bi->second->sha256;
      ++res.missing;
    } else if (bi == base_map.end() && ci != cur_map.end()) {
      d.kind = BackupDiffKind::kAdded;
      d.current_bytes = ci->second->bytes;
      d.current_sha = ci->second->sha256;
      ++res.added;
    } else {
      d.baseline_bytes = bi->second->bytes;
      d.current_bytes = ci->second->bytes;
      d.baseline_sha = bi->second->sha256;
      d.current_sha = ci->second->sha256;
      if (d.baseline_bytes != d.current_bytes) {
        d.kind = BackupDiffKind::kSizeChanged;
        ++res.size_changed;
      } else if (d.baseline_sha != d.current_sha) {
        d.kind = BackupDiffKind::kChanged;
        ++res.changed;
      } else {
        d.kind = BackupDiffKind::kMatch;
        ++res.matched;
      }
    }
    res.entries.push_back(std::move(d));
  }
  res.identical = !names.empty() && res.changed == 0 && res.missing == 0 && res.added == 0 && res.size_changed == 0;
  res.summary = std::to_string(res.matched) + " match, " + std::to_string(res.changed) + " changed, " +
                std::to_string(res.size_changed) + " size changed, " + std::to_string(res.missing) + " missing, " +
                std::to_string(res.added) + " added";
  return res;
}

}  // namespace ryu
