// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "rescue_bundle.h"

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <openssl/evp.h>
#include <stdio.h>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <unistd.h>

#include <algorithm>
#include <cctype>
#include <cstring>
#include <ctime>
#include <set>

namespace ryu {
namespace {

constexpr const char* kFormat = "ryu-rescue-bundle-v1";
constexpr size_t kMaxManifestBytes = 64 * 1024;
constexpr size_t kBufSize = 65536;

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
  static const std::string kData = std::string(1, '/') + "data";
  const std::string norm = NormalizePath(path);
  return norm == kData || norm.rfind(kData + "/", 0) == 0 || norm == "/userdata" ||
         norm.rfind("/userdata/", 0) == 0 || norm == "/data_mirror" ||
         norm.rfind("/data_mirror/", 0) == 0;
}

bool IsSafeRel(const std::string& rel) {
  if (rel.empty() || rel.size() > 200 || rel[0] == '/' || rel.find('\\') != std::string::npos ||
      rel.find('\0') != std::string::npos) {
    return false;
  }
  size_t pos = 0;
  while (pos < rel.size()) {
    const size_t slash = rel.find('/', pos);
    const std::string seg = rel.substr(pos, slash == std::string::npos ? std::string::npos : slash - pos);
    if (seg.empty() || seg[0] == '.' || seg == "..") return false;
    if (slash == std::string::npos) break;
    pos = slash + 1;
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

std::string HexDigest(const unsigned char* d, unsigned int len) {
  static constexpr char kHex[] = "0123456789abcdef";
  std::string out;
  out.reserve(len * 2);
  for (unsigned int i = 0; i < len; ++i) {
    out.push_back(kHex[(d[i] >> 4) & 0xf]);
    out.push_back(kHex[d[i] & 0xf]);
  }
  return out;
}

std::string JsonEscape(const std::string& s) {
  std::string out;
  for (unsigned char c : s) {
    switch (c) {
      case '"': out += "\\\""; break;
      case '\\': out += "\\\\"; break;
      case '\n': out += "\\n"; break;
      case '\r': out += "\\r"; break;
      case '\t': out += "\\t"; break;
      default:
        if (c < 0x20) {
          char b[8];
          snprintf(b, sizeof(b), "\\u%04x", c);
          out += b;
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

bool WriteTextHashed(const std::string& path, const std::string& content, RescueBundleEntry* entry,
                     const std::string& rel_name, std::string* err) {
  const std::string tmp = path + ".tmp";
  unlink(tmp.c_str());
  const int fd = open(tmp.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0600);
  if (fd < 0) {
    if (err != nullptr) *err = std::string("Cannot write bundle file: ") + std::strerror(errno);
    return false;
  }
  const bool ok = WriteAll(fd, content.data(), content.size()) && fsync(fd) == 0;
  const bool closed = close(fd) == 0;
  if (!ok || !closed || rename(tmp.c_str(), path.c_str()) != 0) {
    unlink(tmp.c_str());
    if (err != nullptr) *err = "Failed finalizing " + rel_name;
    return false;
  }
  unsigned char d[EVP_MAX_MD_SIZE];
  unsigned int dl = 0;
  if (EVP_Digest(content.data(), content.size(), d, &dl, EVP_sha256(), nullptr) != 1 || dl != 32) {
    if (err != nullptr) *err = "SHA-256 failed for " + rel_name;
    return false;
  }
  entry->file = rel_name;
  entry->bytes = content.size();
  entry->sha256 = HexDigest(d, dl);
  return true;
}

bool CopyFileHashed(const std::string& src, const std::string& dst, const std::string& rel_name,
                    RescueBundleEntry* entry, std::string* err) {
  const int in = open(src.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (in < 0) return false;
  struct stat st = {};
  if (fstat(in, &st) != 0 || !S_ISREG(st.st_mode)) {
    close(in);
    return false;
  }
  const std::string tmp = dst + ".tmp";
  unlink(tmp.c_str());
  const int out = open(tmp.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0600);
  if (out < 0) {
    close(in);
    if (err != nullptr) *err = std::string("Cannot create crash log copy: ") + std::strerror(errno);
    return false;
  }
  EVP_MD_CTX* ctx = EVP_MD_CTX_new();
  bool ok = ctx != nullptr && EVP_DigestInit_ex(ctx, EVP_sha256(), nullptr) == 1;
  char buf[kBufSize];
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
  unsigned char d[EVP_MAX_MD_SIZE];
  unsigned int dl = 0;
  ok = ok && n == 0 && EVP_DigestFinal_ex(ctx, d, &dl) == 1 && dl == 32;
  if (ctx != nullptr) EVP_MD_CTX_free(ctx);
  if (!ok || rename(tmp.c_str(), dst.c_str()) != 0) {
    unlink(tmp.c_str());
    return false;
  }
  entry->file = rel_name;
  entry->bytes = total;
  entry->sha256 = HexDigest(d, dl);
  return true;
}

bool HashFile(const std::string& path, uint64_t* out_bytes, std::string* out_sha) {
  const int fd = open(path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (fd < 0) return false;
  struct stat st = {};
  if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
    close(fd);
    return false;
  }
  EVP_MD_CTX* ctx = EVP_MD_CTX_new();
  bool ok = ctx != nullptr && EVP_DigestInit_ex(ctx, EVP_sha256(), nullptr) == 1;
  char buf[kBufSize];
  uint64_t total = 0;
  ssize_t n = 0;
  while (ok && (n = read(fd, buf, sizeof(buf))) > 0) {
    ok = EVP_DigestUpdate(ctx, buf, static_cast<size_t>(n)) == 1;
    total += static_cast<uint64_t>(n);
  }
  close(fd);
  unsigned char d[EVP_MAX_MD_SIZE];
  unsigned int dl = 0;
  ok = ok && n == 0 && EVP_DigestFinal_ex(ctx, d, &dl) == 1 && dl == 32;
  if (ctx != nullptr) EVP_MD_CTX_free(ctx);
  if (!ok) return false;
  *out_bytes = total;
  *out_sha = HexDigest(d, dl);
  return true;
}

std::string BasenameOf(const std::string& path) {
  const size_t slash = path.rfind('/');
  return slash == std::string::npos ? path : path.substr(slash + 1);
}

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
        const char e = s_[pos_++];
        switch (e) {
          case '"': res.push_back('"'); break;
          case '\\': res.push_back('\\'); break;
          case '/': res.push_back('/'); break;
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
    uint64_t v = 0;
    while (pos_ < s_.size() && std::isdigit(static_cast<unsigned char>(s_[pos_]))) {
      const uint64_t d = static_cast<uint64_t>(s_[pos_++] - '0');
      if (v > (UINT64_MAX - d) / 10) return false;
      v = v * 10 + d;
    }
    *out = v;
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

}  // namespace

RescueBundleResult ExportRescueBundle(const RescueBundleOptions& opts) {
  RescueBundleResult res;
  res.out_dir = opts.out_dir;
  if (IsForbiddenPrefix(opts.out_dir) ||
      (!opts.pstore_dir.empty() && IsForbiddenPrefix(opts.pstore_dir)) ||
      (!opts.last_kmsg_path.empty() && IsForbiddenPrefix(opts.last_kmsg_path)) ||
      (!opts.recovery_log_path.empty() && IsForbiddenPrefix(opts.recovery_log_path))) {
    res.error = "Refusing access to protected path.";
    return res;
  }

  struct stat dst_st = {};
  if (lstat(opts.out_dir.c_str(), &dst_st) == 0) {
    if (S_ISLNK(dst_st.st_mode) || !S_ISDIR(dst_st.st_mode)) {
      res.error = "Rescue bundle destination must be a real directory.";
      return res;
    }
  } else if (mkdir(opts.out_dir.c_str(), 0700) != 0) {
    res.error = std::string("Cannot create rescue bundle directory: ") + std::strerror(errno);
    return res;
  }

  const uint64_t min_needed = 1024ULL * 1024ULL;
  if (opts.enforce_free_override) {
    if (opts.free_bytes_override < min_needed) {
      res.error = "Insufficient free space for rescue bundle.";
      return res;
    }
  } else {
    struct statvfs vfs = {};
    if (statvfs(opts.out_dir.c_str(), &vfs) == 0) {
      const uint64_t free_bytes = static_cast<uint64_t>(vfs.f_bavail) * static_cast<uint64_t>(vfs.f_frsize);
      if (free_bytes < min_needed) {
        res.error = "Insufficient free space for rescue bundle.";
        return res;
      }
    }
  }

  std::vector<RescueBundleEntry> entries;
  auto add_text = [&](const std::string& name, const std::string& text) -> bool {
    RescueBundleEntry e;
    if (!WriteTextHashed(opts.out_dir + "/" + name, text, &e, name, &res.error)) return false;
    entries.push_back(std::move(e));
    return true;
  };
  if (!add_text("slots.txt", opts.slots_report.empty() ? "slots: unavailable\n" : opts.slots_report)) return res;
  if (!add_text("hardware.txt", opts.hardware_report.empty() ? "hardware: unavailable\n" : opts.hardware_report)) {
    return res;
  }
  if (!add_text("boot-check.txt", opts.boot_check_report.empty() ? "boot-check: unavailable\n" : opts.boot_check_report)) {
    return res;
  }

  const std::string crash_dir = opts.out_dir + "/crash-logs";
  mkdir(crash_dir.c_str(), 0700);
  if (!opts.pstore_dir.empty()) {
    if (DIR* dir = opendir(opts.pstore_dir.c_str())) {
      std::vector<std::string> names;
      while (const dirent* d = readdir(dir)) {
        if (d->d_name[0] != '.') names.push_back(d->d_name);
      }
      closedir(dir);
      std::sort(names.begin(), names.end());
      for (const std::string& name : names) {
        const std::string rel = "crash-logs/" + name;
        if (!IsSafeRel(rel)) continue;
        RescueBundleEntry e;
        if (CopyFileHashed(opts.pstore_dir + "/" + name, crash_dir + "/" + name, rel, &e, &res.error)) {
          entries.push_back(std::move(e));
          ++res.crash_logs_copied;
        }
      }
    }
  }
  if (!opts.last_kmsg_path.empty()) {
    const std::string rel = "crash-logs/" + BasenameOf(opts.last_kmsg_path);
    RescueBundleEntry e;
    if (IsSafeRel(rel) && CopyFileHashed(opts.last_kmsg_path, opts.out_dir + "/" + rel, rel, &e, &res.error)) {
      entries.push_back(std::move(e));
      ++res.crash_logs_copied;
    }
  }
  if (!opts.recovery_log_path.empty()) {
    const std::string rel = "crash-logs/" + BasenameOf(opts.recovery_log_path);
    RescueBundleEntry e;
    if (IsSafeRel(rel) && CopyFileHashed(opts.recovery_log_path, opts.out_dir + "/" + rel, rel, &e, &res.error)) {
      entries.push_back(std::move(e));
    }
  }

  std::sort(entries.begin(), entries.end(), [](const RescueBundleEntry& a, const RescueBundleEntry& b) {
    return a.file < b.file;
  });

  const std::string created = opts.created_utc.empty() ? UtcNowIso() : opts.created_utc;
  std::string json = "{\n  \"created_utc\": \"" + JsonEscape(created) + "\",\n";
  json += "  \"files\": [\n";
  for (size_t i = 0; i < entries.size(); ++i) {
    const RescueBundleEntry& e = entries[i];
    json += "    {\n";
    json += "      \"bytes\": " + std::to_string(e.bytes) + ",\n";
    json += "      \"file\": \"" + JsonEscape(e.file) + "\",\n";
    json += "      \"sha256\": \"" + e.sha256 + "\"\n";
    json += i + 1 < entries.size() ? "    },\n" : "    }\n";
  }
  json += "  ],\n  \"format\": \"" + std::string(kFormat) + "\"\n}\n";

  const std::string manifest_path = opts.out_dir + "/manifest.json";
  const std::string tmp = manifest_path + ".tmp";
  unlink(tmp.c_str());
  const int mfd = open(tmp.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0600);
  if (mfd < 0) {
    res.error = "Cannot write rescue manifest.json.";
    return res;
  }
  const bool wrote = WriteAll(mfd, json.data(), json.size()) && fsync(mfd) == 0;
  const bool closed = close(mfd) == 0;
  if (!wrote || !closed || rename(tmp.c_str(), manifest_path.c_str()) != 0) {
    unlink(tmp.c_str());
    res.error = "Failed finalizing rescue manifest.json.";
    return res;
  }

  res.ok = true;
  res.manifest_path = manifest_path;
  res.file_count = entries.size();
  res.files = std::move(entries);
  return res;
}

VerifyRescueBundleResult VerifyRescueBundle(const std::string& bundle_dir) {
  VerifyRescueBundleResult res;
  if (IsForbiddenPrefix(bundle_dir)) {
    res.error = "Refusing protected path.";
    return res;
  }
  struct stat dst = {};
  if (lstat(bundle_dir.c_str(), &dst) != 0 || S_ISLNK(dst.st_mode) || !S_ISDIR(dst.st_mode)) {
    res.error = "Rescue bundle directory missing or is a symlink.";
    return res;
  }
  const std::string mf = bundle_dir + "/manifest.json";
  const int fd = open(mf.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (fd < 0) {
    res.error = "manifest.json missing or is a symlink.";
    return res;
  }
  struct stat mst = {};
  if (fstat(fd, &mst) != 0 || !S_ISREG(mst.st_mode) || mst.st_size <= 0 ||
      static_cast<size_t>(mst.st_size) > kMaxManifestBytes) {
    close(fd);
    res.error = "manifest.json invalid or too large.";
    return res;
  }
  std::string json(static_cast<size_t>(mst.st_size), '\0');
  size_t off = 0;
  while (off < json.size()) {
    const ssize_t n = read(fd, json.data() + off, json.size() - off);
    if (n < 0 && errno == EINTR) continue;
    if (n <= 0) break;
    off += static_cast<size_t>(n);
  }
  close(fd);
  if (off != json.size()) {
    res.error = "Short read on rescue manifest.json.";
    return res;
  }

  JsonCursor cur(json);
  std::string format, created;
  std::vector<RescueBundleEntry> files;
  std::set<std::string> top_keys;
  if (!cur.Consume('{')) {
    res.error = "Invalid rescue manifest JSON.";
    return res;
  }
  while (!cur.Peek('}')) {
    std::string k;
    if (!cur.ReadString(&k) || !cur.Consume(':') || !top_keys.insert(k).second) {
      res.error = "Invalid rescue manifest key.";
      return res;
    }
    if (k == "format") {
      if (!cur.ReadString(&format)) return res;
    } else if (k == "created_utc") {
      if (!cur.ReadString(&created)) return res;
    } else if (k == "files") {
      if (!cur.Consume('[')) return res;
      while (!cur.Peek(']')) {
        RescueBundleEntry e;
        std::set<std::string> ek;
        if (!cur.Consume('{')) return res;
        while (!cur.Peek('}')) {
          std::string key;
          if (!cur.ReadString(&key) || !cur.Consume(':') || !ek.insert(key).second) return res;
          if (key == "bytes") {
            if (!cur.ReadUint64(&e.bytes)) return res;
          } else if (key == "file") {
            if (!cur.ReadString(&e.file)) return res;
          } else if (key == "sha256") {
            if (!cur.ReadString(&e.sha256)) return res;
          } else {
            return res;
          }
          if (!cur.Peek('}') && !cur.Consume(',')) return res;
        }
        if (!cur.Consume('}') || ek.size() != 3) return res;
        files.push_back(std::move(e));
        if (!cur.Peek(']') && !cur.Consume(',')) return res;
      }
      if (!cur.Consume(']')) return res;
    } else {
      res.error = "Unexpected key in rescue manifest: " + k;
      return res;
    }
    if (!cur.Peek('}') && !cur.Consume(',')) return res;
  }
  if (!cur.Consume('}') || !cur.AtEnd() || format != kFormat || files.empty()) {
    res.error = "Invalid rescue manifest format or empty file list.";
    return res;
  }

  std::set<std::string> seen;
  for (const RescueBundleEntry& e : files) {
    if (!IsSafeRel(e.file) || !IsHex64(e.sha256) || !seen.insert(e.file).second) {
      res.failed.push_back(e.file);
      continue;
    }
    uint64_t bytes = 0;
    std::string sha;
    if (!HashFile(bundle_dir + "/" + e.file, &bytes, &sha) || bytes != e.bytes || sha != e.sha256) {
      res.failed.push_back(e.file);
    } else {
      res.verified.push_back(e.file);
    }
  }
  res.ok = res.failed.empty() && !res.verified.empty();
  if (!res.ok && res.error.empty()) {
    res.error = std::to_string(res.failed.size()) + " rescue bundle file(s) failed verification.";
  }
  return res;
}

}  // namespace ryu
