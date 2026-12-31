// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "usb_install.h"

#include <errno.h>
#include <fcntl.h>
#include <linux/fs.h>
#include <openssl/evp.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <array>
#include <cctype>
#include <cstring>
#include <set>

#include "boot_backup.h"
#include "rollback_guard.h"
#include "sparse_flash.h"
#include "usb_drive.h"

namespace ryu {
namespace {

constexpr const char* kKitFormat = "ryu-field-kit-v1";
constexpr size_t kMaxManifestBytes = 128 * 1024;
constexpr size_t kBufSize = 65536;

std::string Lower(std::string s) {
  for (char& c : s) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
  return s;
}

bool IsForbiddenPartition(const std::string& part) {
  const std::string p = Lower(part);
  static const std::array<const char*, 10> kRefused = {
    "persist", "modem", "fsg", "efs", "xbl", "abl", "userdata", "metadata", "super", "firmware"
  };
  for (const char* r : kRefused) {
    if (p == r || p.rfind(r, 0) == 0) return true;
  }
  return false;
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

class JsonReader {
 public:
  explicit JsonReader(const std::string& s) : s_(s) {}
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
  bool ReadBool(bool* out) {
    SkipWs();
    if (s_.compare(pos_, 4, "true") == 0) {
      pos_ += 4;
      *out = true;
      return true;
    }
    if (s_.compare(pos_, 5, "false") == 0) {
      pos_ += 5;
      *out = false;
      return true;
    }
    return false;
  }
  bool AtEnd() {
    SkipWs();
    return pos_ == s_.size();
  }

 private:
  const std::string& s_;
  size_t pos_ = 0;
};

bool ParseImageObj(JsonReader& cur, KitImage* out) {
  std::set<std::string> keys;
  if (!cur.Consume('{')) return false;
  while (!cur.Peek('}')) {
    std::string k;
    if (!cur.ReadString(&k) || !cur.Consume(':') || !keys.insert(k).second) return false;
    if (k == "bytes") {
      if (!cur.ReadUint64(&out->bytes)) return false;
    } else if (k == "file") {
      if (!cur.ReadString(&out->file)) return false;
    } else if (k == "partition") {
      if (!cur.ReadString(&out->partition)) return false;
    } else if (k == "sha256") {
      if (!cur.ReadString(&out->sha256)) return false;
    } else {
      return false;
    }
    if (!cur.Peek('}') && !cur.Consume(',')) return false;
  }
  return cur.Consume('}') && keys.size() == 4;
}

bool ParseRootfsPartObj(JsonReader& cur, KitRootfsPart* out) {
  std::set<std::string> keys;
  if (!cur.Consume('{')) return false;
  while (!cur.Peek('}')) {
    std::string k;
    if (!cur.ReadString(&k) || !cur.Consume(':') || !keys.insert(k).second) return false;
    if (k == "bytes") {
      if (!cur.ReadUint64(&out->bytes)) return false;
    } else if (k == "file") {
      if (!cur.ReadString(&out->file)) return false;
    } else if (k == "sha256") {
      if (!cur.ReadString(&out->sha256)) return false;
    } else {
      return false;
    }
    if (!cur.Peek('}') && !cur.Consume(',')) return false;
  }
  return cur.Consume('}') && keys.size() == 3;
}

bool ParseOtaZipObj(JsonReader& cur, KitOtaZip* out) {
  std::set<std::string> keys;
  if (!cur.Consume('{')) return false;
  while (!cur.Peek('}')) {
    std::string k;
    if (!cur.ReadString(&k) || !cur.Consume(':') || !keys.insert(k).second) return false;
    if (k == "bytes") {
      if (!cur.ReadUint64(&out->bytes)) return false;
    } else if (k == "file") {
      if (!cur.ReadString(&out->file)) return false;
    } else if (k == "sha256") {
      if (!cur.ReadString(&out->sha256)) return false;
    } else {
      return false;
    }
    if (!cur.Peek('}') && !cur.Consume(',')) return false;
  }
  return cur.Consume('}') && keys.size() == 3;
}

bool ValidateImageList(const std::vector<KitImage>& images, const std::vector<std::string>& allowlist,
                       bool require_recovery_tail, std::string* err) {
  std::set<std::string> seen;
  bool seen_tail = false;
  for (const KitImage& img : images) {
    if (IsForbiddenPartition(img.partition)) {
      if (err != nullptr) *err = "Forbidden partition in Field Kit: " + img.partition;
      return false;
    }
    if (std::find(allowlist.begin(), allowlist.end(), img.partition) == allowlist.end()) {
      if (err != nullptr) *err = "Disallowed partition in Field Kit: " + img.partition;
      return false;
    }
    if (!seen.insert(img.partition).second) {
      if (err != nullptr) *err = "Duplicate partition in Field Kit: " + img.partition;
      return false;
    }
    if (!IsSafeKitRelPath(img.file) || img.bytes == 0 || !IsHex64(img.sha256)) {
      if (err != nullptr) *err = "Invalid file entry for partition: " + img.partition;
      return false;
    }
    const bool is_tail = img.partition == "vbmeta" || (require_recovery_tail && img.partition == "recovery");
    if (is_tail) {
      seen_tail = true;
    } else if (seen_tail) {
      if (err != nullptr) {
        *err = require_recovery_tail ? "recovery and vbmeta must be strictly last in Android repair images."
                                     : "vbmeta must be strictly last in Linux boot images.";
      }
      return false;
    }
  }
  return true;
}

bool WriteRawImageWithReadback(const std::string& src_path, const std::string& dst_path, uint64_t expected_bytes,
                               const std::string& expected_sha256, bool verify_readback, std::string* err) {
  const int in = open(src_path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (in < 0) {
    if (err != nullptr) *err = "Cannot open kit image (refusing symlinks): " + src_path;
    return false;
  }
  struct stat dst_st = {};
  if (lstat(dst_path.c_str(), &dst_st) != 0 || S_ISLNK(dst_st.st_mode) ||
      (!S_ISREG(dst_st.st_mode) && !S_ISBLK(dst_st.st_mode))) {
    close(in);
    if (err != nullptr) *err = "Invalid destination device: " + dst_path;
    return false;
  }
  const int out = open(dst_path.c_str(), O_WRONLY | O_NOFOLLOW | O_CLOEXEC);
  if (out < 0) {
    close(in);
    if (err != nullptr) *err = "Cannot open target partition for writing: " + dst_path;
    return false;
  }

  uint64_t cap = 0;
  if (S_ISBLK(dst_st.st_mode)) {
    ioctl(out, BLKGETSIZE64, &cap);
  } else {
    cap = static_cast<uint64_t>(dst_st.st_size);
  }
  if (cap == 0 || expected_bytes > cap) {
    close(in);
    close(out);
    if (err != nullptr) *err = "Image exceeds target partition size.";
    return false;
  }

  EVP_MD_CTX* ctx = EVP_MD_CTX_new();
  bool ok = ctx != nullptr && EVP_DigestInit_ex(ctx, EVP_sha256(), nullptr) == 1;
  uint8_t buf[kBufSize];
  uint64_t written = 0;
  ssize_t n = 0;
  while (ok && (n = read(in, buf, sizeof(buf))) > 0) {
    size_t off = 0;
    while (off < static_cast<size_t>(n)) {
      const ssize_t w = write(out, buf + off, static_cast<size_t>(n) - off);
      if (w < 0 && errno == EINTR) continue;
      if (w <= 0) {
        ok = false;
        break;
      }
      off += static_cast<size_t>(w);
    }
    if (!ok || EVP_DigestUpdate(ctx, buf, static_cast<size_t>(n)) != 1) {
      ok = false;
      break;
    }
    written += static_cast<uint64_t>(n);
  }
  close(in);
  if (fsync(out) != 0) ok = false;
  if (close(out) != 0) ok = false;

  unsigned char d[EVP_MAX_MD_SIZE];
  unsigned int dl = 0;
  ok = ok && n == 0 && written == expected_bytes && EVP_DigestFinal_ex(ctx, d, &dl) == 1 && dl == 32;
  if (ctx != nullptr) EVP_MD_CTX_free(ctx);
  if (!ok || HexDigest(d, dl) != expected_sha256) {
    if (err != nullptr) *err = "Image write/hash mismatch for " + dst_path;
    return false;
  }

  if (verify_readback) {
    const int chk = open(dst_path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    if (chk < 0) {
      if (err != nullptr) *err = "Cannot reopen partition for read-back verification.";
      return false;
    }
    if (S_ISBLK(dst_st.st_mode)) ioctl(chk, BLKFLSBUF, 0);
    EVP_MD_CTX* vctx = EVP_MD_CTX_new();
    bool vok = vctx != nullptr && EVP_DigestInit_ex(vctx, EVP_sha256(), nullptr) == 1;
    uint64_t left = expected_bytes;
    while (vok && left > 0) {
      const size_t step = static_cast<size_t>(std::min<uint64_t>(sizeof(buf), left));
      size_t got = 0;
      while (got < step) {
        const ssize_t r = read(chk, buf + got, step - got);
        if (r < 0 && errno == EINTR) continue;
        if (r <= 0) {
          vok = false;
          break;
        }
        got += static_cast<size_t>(r);
      }
      if (vok && EVP_DigestUpdate(vctx, buf, step) != 1) vok = false;
      left -= step;
    }
    close(chk);
    unsigned char vd[EVP_MAX_MD_SIZE];
    unsigned int vdl = 0;
    vok = vok && EVP_DigestFinal_ex(vctx, vd, &vdl) == 1 && vdl == 32;
    if (vctx != nullptr) EVP_MD_CTX_free(vctx);
    if (!vok || HexDigest(vd, vdl) != expected_sha256) {
      if (err != nullptr) *err = "Read-back verification failed for " + dst_path;
      return false;
    }
  }
  return true;
}

bool CheckSingleFile(const std::string& kit_dir, const std::string& rel, uint64_t want_bytes,
                     const std::string& want_sha, std::string* err) {
  std::string full;
  if (!ResolveSafeBrowsePath(kit_dir, rel, &full, err)) return false;
  uint64_t actual_bytes = 0;
  const std::string actual_sha = ComputeFileSha256(full, &actual_bytes);
  if (actual_sha.empty()) {
    if (err != nullptr) *err = "Cannot read file (missing or symlink): " + rel;
    return false;
  }
  if (actual_bytes != want_bytes) {
    if (err != nullptr) *err = "Size mismatch for " + rel;
    return false;
  }
  if (actual_sha != want_sha) {
    if (err != nullptr) *err = "SHA-256 mismatch for " + rel;
    return false;
  }
  return true;
}

}  // namespace

const std::vector<std::string>& AllowedLinuxKitPartitions() {
  static const std::vector<std::string> kAllowed = {
    "boot", "init_boot", "vendor_boot", "dtbo", "pvmfw", "vbmeta_system", "vbmeta_vendor", "vbmeta"
  };
  return kAllowed;
}

const std::vector<std::string>& AllowedAndroidRepairPartitions() {
  static const std::vector<std::string> kAllowed = {
    "boot", "init_boot", "vendor_boot", "dtbo", "vbmeta_system", "vbmeta_vendor", "recovery", "vbmeta"
  };
  return kAllowed;
}

bool IsSafeKitRelPath(const std::string& rel) {
  if (rel.empty() || rel.size() > 256 || rel[0] == '/' || rel.find('\\') != std::string::npos ||
      rel.find('\0') != std::string::npos) {
    return false;
  }
  size_t pos = 0;
  while (pos < rel.size()) {
    const size_t slash = rel.find('/', pos);
    const std::string seg = rel.substr(pos, slash == std::string::npos ? std::string::npos : slash - pos);
    if (seg.empty() || seg[0] == '.' || seg == "..") return false;
    for (unsigned char c : seg) {
      if (c < 0x20 || c == 0x7f) return false;
    }
    if (slash == std::string::npos) break;
    pos = slash + 1;
  }
  return true;
}

std::vector<std::string> DiscoverFieldKits(const std::string& usb_root) {
  std::vector<std::string> found;
  if (IsForbiddenDataPath(usb_root)) return found;
  std::string err;
  for (const BrowseEntry& e : BrowseFolder(usb_root, "KaeruOS", &err)) {
    if (!e.is_dir || e.name.rfind("field-kit", 0) != 0) continue;
    std::string dir_full;
    if (!ResolveSafeBrowsePath(usb_root, e.rel_path, &dir_full, &err)) continue;
    const std::string mf = dir_full + "/manifest.json";
    struct stat st = {};
    if (lstat(mf.c_str(), &st) == 0 && S_ISREG(st.st_mode)) found.push_back(dir_full);
  }
  return found;
}

bool LoadFieldKit(const std::string& kit_dir, FieldKit* out, std::string* err) {
  if (out == nullptr) return false;
  *out = {};
  if (IsForbiddenDataPath(kit_dir)) {
    if (err != nullptr) *err = "Refusing protected path.";
    return false;
  }
  struct stat dst = {};
  if (lstat(kit_dir.c_str(), &dst) != 0 || S_ISLNK(dst.st_mode) || !S_ISDIR(dst.st_mode)) {
    if (err != nullptr) *err = "Field Kit directory missing or is a symlink.";
    return false;
  }
  const std::string mf = kit_dir + "/manifest.json";
  const int fd = open(mf.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (fd < 0) {
    if (err != nullptr) *err = "manifest.json missing or is a symlink.";
    return false;
  }
  struct stat mst = {};
  if (fstat(fd, &mst) != 0 || !S_ISREG(mst.st_mode) || mst.st_size <= 0 ||
      static_cast<size_t>(mst.st_size) > kMaxManifestBytes) {
    close(fd);
    if (err != nullptr) *err = "manifest.json invalid or too large.";
    return false;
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
    if (err != nullptr) *err = "Short read on manifest.json.";
    return false;
  }

  JsonReader cur(json);
  FieldKit kit;
  kit.dir = kit_dir;
  std::set<std::string> top_keys;
  if (!cur.Consume('{')) {
    if (err != nullptr) *err = "manifest.json is not a JSON object.";
    return false;
  }
  while (!cur.Peek('}')) {
    std::string k;
    if (!cur.ReadString(&k) || !cur.Consume(':') || !top_keys.insert(k).second) {
      if (err != nullptr) *err = "Invalid or duplicate manifest key.";
      return false;
    }
    if (k == "format") {
      if (!cur.ReadString(&kit.format)) return false;
    } else if (k == "kit_id") {
      if (!cur.ReadString(&kit.kit_id)) return false;
    } else if (k == "created_utc") {
      if (!cur.ReadString(&kit.created_utc)) return false;
    } else if (k == "linux") {
      kit.has_linux = true;
      std::set<std::string> lk;
      if (!cur.Consume('{')) return false;
      while (!cur.Peek('}')) {
        std::string key;
        if (!cur.ReadString(&key) || !cur.Consume(':') || !lk.insert(key).second) return false;
        if (key == "distro") {
          if (!cur.ReadString(&kit.linux_payload.distro)) return false;
        } else if (key == "layout") {
          if (!cur.ReadString(&kit.linux_payload.layout)) return false;
        } else if (key == "rootfs_sparse") {
          if (!cur.ReadBool(&kit.linux_payload.rootfs_sparse)) return false;
        } else if (key == "rootfs_expanded_bytes") {
          if (!cur.ReadUint64(&kit.linux_payload.rootfs_expanded_bytes)) return false;
        } else if (key == "rootfs_parts") {
          if (!cur.Consume('[')) return false;
          while (!cur.Peek(']')) {
            KitRootfsPart p;
            if (!ParseRootfsPartObj(cur, &p)) return false;
            kit.linux_payload.rootfs_parts.push_back(std::move(p));
            if (!cur.Peek(']') && !cur.Consume(',')) return false;
          }
          if (!cur.Consume(']')) return false;
        } else if (key == "images") {
          if (!cur.Consume('[')) return false;
          while (!cur.Peek(']')) {
            KitImage img;
            if (!ParseImageObj(cur, &img)) return false;
            kit.linux_payload.images.push_back(std::move(img));
            if (!cur.Peek(']') && !cur.Consume(',')) return false;
          }
          if (!cur.Consume(']')) return false;
        } else {
          if (err != nullptr) *err = "Unknown key in linux section: " + key;
          return false;
        }
        if (!cur.Peek('}') && !cur.Consume(',')) return false;
      }
      if (!cur.Consume('}')) return false;
    } else if (k == "android") {
      kit.has_android = true;
      std::set<std::string> ak;
      if (!cur.Consume('{')) return false;
      while (!cur.Peek('}')) {
        std::string key;
        if (!cur.ReadString(&key) || !cur.Consume(':') || !ak.insert(key).second) return false;
        if (key == "version") {
          if (!cur.ReadString(&kit.android_payload.version)) return false;
        } else if (key == "images") {
          if (!cur.Consume('[')) return false;
          while (!cur.Peek(']')) {
            KitImage img;
            if (!ParseImageObj(cur, &img)) return false;
            kit.android_payload.images.push_back(std::move(img));
            if (!cur.Peek(']') && !cur.Consume(',')) return false;
          }
          if (!cur.Consume(']')) return false;
        } else if (key == "ota_zip") {
          kit.android_payload.has_ota_zip = true;
          if (!ParseOtaZipObj(cur, &kit.android_payload.ota_zip)) return false;
        } else {
          if (err != nullptr) *err = "Unknown key in android section: " + key;
          return false;
        }
        if (!cur.Peek('}') && !cur.Consume(',')) return false;
      }
      if (!cur.Consume('}')) return false;
    } else {
      if (err != nullptr) *err = "Unknown top-level key in manifest.json: " + k;
      return false;
    }
    if (!cur.Peek('}') && !cur.Consume(',')) return false;
  }
  if (!cur.Consume('}') || !cur.AtEnd()) {
    if (err != nullptr) *err = "Malformed trailing bytes in manifest.json.";
    return false;
  }

  if (kit.format != kKitFormat || kit.kit_id.empty() || (!kit.has_linux && !kit.has_android)) {
    if (err != nullptr) *err = "Invalid Field Kit format, kit_id, or empty payload.";
    return false;
  }
  if (kit.has_linux) {
    if (kit.linux_payload.layout != "ryu_linux" || kit.linux_payload.rootfs_parts.empty()) {
      if (err != nullptr) *err = "Invalid Linux Field Kit layout or missing rootfs_parts.";
      return false;
    }
    for (const KitRootfsPart& p : kit.linux_payload.rootfs_parts) {
      if (!IsSafeKitRelPath(p.file) || p.bytes == 0 || !IsHex64(p.sha256)) {
        if (err != nullptr) *err = "Invalid rootfs_parts entry.";
        return false;
      }
    }
    if (!ValidateImageList(kit.linux_payload.images, AllowedLinuxKitPartitions(), false, err)) return false;
  }
  if (kit.has_android) {
    if (!ValidateImageList(kit.android_payload.images, AllowedAndroidRepairPartitions(), true, err)) return false;
    if (kit.android_payload.has_ota_zip) {
      const KitOtaZip& z = kit.android_payload.ota_zip;
      if (!IsSafeKitRelPath(z.file) || z.bytes == 0 || !IsHex64(z.sha256)) {
        if (err != nullptr) *err = "Invalid ota_zip entry.";
        return false;
      }
    }
    if (kit.android_payload.images.empty() && !kit.android_payload.has_ota_zip) {
      if (err != nullptr) *err = "Android Field Kit payload is empty.";
      return false;
    }
  }

  *out = std::move(kit);
  return true;
}

VerifyKitResult VerifyFieldKit(
    const FieldKit& kit,
    std::function<void(const std::string& file, size_t idx, size_t total)> progress) {
  VerifyKitResult res;
  struct Item { std::string file; uint64_t bytes; std::string sha; };
  std::vector<Item> items;
  if (kit.has_linux) {
    for (const KitRootfsPart& p : kit.linux_payload.rootfs_parts) items.push_back({ p.file, p.bytes, p.sha256 });
    for (const KitImage& img : kit.linux_payload.images) items.push_back({ img.file, img.bytes, img.sha256 });
  }
  if (kit.has_android) {
    for (const KitImage& img : kit.android_payload.images) items.push_back({ img.file, img.bytes, img.sha256 });
    if (kit.android_payload.has_ota_zip) {
      const KitOtaZip& z = kit.android_payload.ota_zip;
      items.push_back({ z.file, z.bytes, z.sha256 });
    }
  }
  for (size_t i = 0; i < items.size(); ++i) {
    if (progress) progress(items[i].file, i + 1, items.size());
    std::string ferr;
    if (!CheckSingleFile(kit.dir, items[i].file, items[i].bytes, items[i].sha, &ferr)) {
      res.failed_files.push_back(items[i].file);
      if (res.error.empty()) res.error = ferr;
    } else {
      ++res.files_checked;
    }
  }
  if (res.failed_files.empty() && kit.has_linux && kit.linux_payload.rootfs_sparse) {
    std::vector<std::string> part_paths;
    for (const KitRootfsPart& p : kit.linux_payload.rootfs_parts) {
      std::string full;
      if (!ResolveSafeBrowsePath(kit.dir, p.file, &full, &res.error)) {
        res.failed_files.push_back(p.file);
        break;
      }
      part_paths.push_back(full);
    }
    if (res.failed_files.empty()) {
      SparseInfo info;
      if (!ProbeSparseHeader(part_paths, &info, &res.error)) {
        res.failed_files.push_back(kit.linux_payload.rootfs_parts.front().file);
      } else if (kit.linux_payload.rootfs_expanded_bytes > 0 &&
                 info.expanded_bytes != kit.linux_payload.rootfs_expanded_bytes) {
        res.failed_files.push_back(kit.linux_payload.rootfs_parts.front().file);
        res.error = "Sparse expanded size does not match manifest rootfs_expanded_bytes.";
      }
    }
  }
  res.ok = res.failed_files.empty() && res.files_checked > 0;
  return res;
}

KitInstallResult InstallLinuxFromKit(
    const FieldKit& kit, const KitInstallEnv& env,
    std::function<void(const std::string& step, uint64_t done, uint64_t total)> progress) {
  KitInstallResult res;
  if (!kit.has_linux) {
    res.error = "This Field Kit does not contain a Linux payload.";
    return res;
  }
  if (env.target_slot != "_a" && env.target_slot != "_b") {
    res.error = "Target slot must be explicitly _a or _b.";
    return res;
  }
  if (env.target_slot_kind == SlotKind::kAndroid) {
    res.error = "Refusing to install Linux onto the Android slot.";
    return res;
  }

  // Verify every single file before writing anything.
  const VerifyKitResult vr = VerifyFieldKit(kit);
  if (!vr.ok) {
    res.error = "Field Kit verification failed before flashing: " + vr.error;
    return res;
  }

  // On a locked bootloader, refuse unverified boot images.
  if (env.verified_boot_state != "orange") {
    if (!env.avb_check) {
      res.error = "Locked bootloader: AVB verification hook is required before flashing.";
      return res;
    }
    for (const KitImage& img : kit.linux_payload.images) {
      std::string full, avb_err;
      if (!ResolveSafeBrowsePath(kit.dir, img.file, &full, &avb_err) ||
          !env.avb_check(full, img.partition, &avb_err)) {
        res.error = "AVB verification failed for " + img.partition + ": " + avb_err;
        return res;
      }
    }
  }

  // Resolve ALL target partitions strictly before writing a single byte.
  std::string rootfs_dev;
  if (!ResolvePartitionPath(env.by_name_dir + "/ryu_linux", "ryu_linux", env.sys_block_dir, &rootfs_dev,
                            &res.error)) {
    return res;
  }
  std::vector<std::string> image_devs;
  std::vector<std::string> image_srcs;
  for (const KitImage& img : kit.linux_payload.images) {
    std::string dev, src;
    const std::string full_name = img.partition + env.target_slot;
    if (!ResolvePartitionPath(env.by_name_dir + "/" + full_name, full_name, env.sys_block_dir, &dev, &res.error) ||
        !ResolveSafeBrowsePath(kit.dir, img.file, &src, &res.error)) {
      return res;
    }
    image_devs.push_back(dev);
    image_srcs.push_back(src);
  }

  // Check vbmeta rollback safety if requested and both headers are valid AVB0 (or explicitly supplied).
  if (env.check_rollback) {
    for (size_t i = 0; i < kit.linux_payload.images.size(); ++i) {
      if (kit.linux_payload.images[i].partition != "vbmeta") continue;
      VbmetaHeaderInfo cand_hdr, inst_hdr, other_hdr;
      std::string rb_err;
      if (!ReadVbmetaHeaderFromFile(image_srcs[i], &cand_hdr, &rb_err)) break;
      std::optional<uint64_t> inst_rb = env.installed_vbmeta_rb;
      if (!inst_rb.has_value() && ReadVbmetaHeaderFromFile(image_devs[i], &inst_hdr, &rb_err)) {
        inst_rb = inst_hdr.rollback_index;
      }
      std::optional<uint64_t> other_rb = env.other_slot_rb;
      if (!other_rb.has_value()) {
        const std::string other = env.target_slot == "_a" ? "_b" : "_a";
        std::string other_dev;
        if (ResolvePartitionPath(env.by_name_dir + "/vbmeta" + other, "vbmeta" + other, env.sys_block_dir,
                                 &other_dev, &rb_err) &&
            ReadVbmetaHeaderFromFile(other_dev, &other_hdr, &rb_err)) {
          other_rb = other_hdr.rollback_index;
        }
      }
      if (inst_rb.has_value()) {
        const RollbackCheckResult rbc =
            CheckRollbackSafety(*inst_rb, cand_hdr.rollback_index, env.verified_boot_state != "orange", other_rb);
        if (!rbc.ok()) {
          res.error = rbc.reason;
          return res;
        }
      }
    }
  }

  // Flash rootfs stream to ryu_linux.
  std::vector<std::string> rootfs_paths;
  for (const KitRootfsPart& p : kit.linux_payload.rootfs_parts) {
    std::string full;
    if (!ResolveSafeBrowsePath(kit.dir, p.file, &full, &res.error)) return res;
    rootfs_paths.push_back(full);
  }
  if (kit.linux_payload.rootfs_sparse) {
    const SparseFlashResult sr = FlashSparseStream(
        rootfs_paths, rootfs_dev, env.verify_readback, 0,
        [&](uint64_t done, uint64_t total, const std::string& phase) {
          if (env.byte_progress) env.byte_progress(done, total, "ryu_linux " + phase);
          if (progress && phase == "write") progress("ryu_linux", done, total);
        });
    if (!sr.ok) {
      res.error = "ryu_linux sparse flash failed: " + sr.error;
      return res;
    }
    res.written_partitions.push_back("ryu_linux");
  } else {
    if (rootfs_paths.size() != 1) {
      res.error = "Non-sparse rootfs supports only one image file.";
      return res;
    }
    if (!WriteRawImageWithReadback(rootfs_paths[0], rootfs_dev, kit.linux_payload.rootfs_parts[0].bytes,
                                   kit.linux_payload.rootfs_parts[0].sha256, env.verify_readback, &res.error)) {
      return res;
    }
    res.written_partitions.push_back("ryu_linux");
  }

  // Flash allowlisted Linux boot images (vbmeta strictly last).
  for (size_t i = 0; i < kit.linux_payload.images.size(); ++i) {
    const KitImage& img = kit.linux_payload.images[i];
    if (progress) progress(img.partition + env.target_slot, 0, img.bytes);
    if (env.byte_progress) env.byte_progress(0, img.bytes, img.partition + env.target_slot + " write");
    if (!WriteRawImageWithReadback(image_srcs[i], image_devs[i], img.bytes, img.sha256, env.verify_readback,
                                   &res.error)) {
      return res;
    }
    res.written_partitions.push_back(img.partition + env.target_slot);
    if (env.byte_progress) env.byte_progress(img.bytes, img.bytes, img.partition + env.target_slot + " verify");
    if (progress) progress(img.partition + env.target_slot, img.bytes, img.bytes);
  }

  res.ok = true;
  return res;
}

KitInstallResult InstallAndroidRepairFromKit(
    const FieldKit& kit, const KitInstallEnv& env,
    std::function<void(const std::string& step, uint64_t done, uint64_t total)> progress) {
  KitInstallResult res;
  if (!kit.has_android || kit.android_payload.images.empty()) {
    res.error = "This Field Kit has no Android repair images.";
    return res;
  }
  if (env.target_slot != "_a" && env.target_slot != "_b") {
    res.error = "Target slot must be explicitly _a or _b.";
    return res;
  }
  if (env.target_slot_kind != SlotKind::kAndroid) {
    res.error = "Refusing Android repair: target slot is not confirmed as Android.";
    return res;
  }

  const VerifyKitResult vr = VerifyFieldKit(kit);
  if (!vr.ok) {
    res.error = "Field Kit verification failed before flashing: " + vr.error;
    return res;
  }

  if (env.verified_boot_state != "orange") {
    if (!env.avb_check) {
      res.error = "Locked bootloader: AVB verification hook is required before flashing.";
      return res;
    }
    for (const KitImage& img : kit.android_payload.images) {
      std::string full, avb_err;
      if (!ResolveSafeBrowsePath(kit.dir, img.file, &full, &avb_err) ||
          !env.avb_check(full, img.partition, &avb_err)) {
        res.error = "AVB verification failed for " + img.partition + ": " + avb_err;
        return res;
      }
    }
  }

  std::vector<std::string> image_devs, image_srcs;
  for (const KitImage& img : kit.android_payload.images) {
    std::string dev, src;
    const std::string full_name = img.partition + env.target_slot;
    if (!ResolvePartitionPath(env.by_name_dir + "/" + full_name, full_name, env.sys_block_dir, &dev, &res.error) ||
        !ResolveSafeBrowsePath(kit.dir, img.file, &src, &res.error)) {
      return res;
    }
    image_devs.push_back(dev);
    image_srcs.push_back(src);
  }

  // Check vbmeta rollback safety if requested and both headers are valid AVB0 (or explicitly supplied).
  if (env.check_rollback) {
    for (size_t i = 0; i < kit.android_payload.images.size(); ++i) {
      if (kit.android_payload.images[i].partition != "vbmeta") continue;
      VbmetaHeaderInfo cand_hdr, inst_hdr, other_hdr;
      std::string rb_err;
      if (!ReadVbmetaHeaderFromFile(image_srcs[i], &cand_hdr, &rb_err)) break;
      std::optional<uint64_t> inst_rb = env.installed_vbmeta_rb;
      if (!inst_rb.has_value() && ReadVbmetaHeaderFromFile(image_devs[i], &inst_hdr, &rb_err)) {
        inst_rb = inst_hdr.rollback_index;
      }
      std::optional<uint64_t> other_rb = env.other_slot_rb;
      if (!other_rb.has_value()) {
        const std::string other = env.target_slot == "_a" ? "_b" : "_a";
        std::string other_dev;
        if (ResolvePartitionPath(env.by_name_dir + "/vbmeta" + other, "vbmeta" + other, env.sys_block_dir,
                                 &other_dev, &rb_err) &&
            ReadVbmetaHeaderFromFile(other_dev, &other_hdr, &rb_err)) {
          other_rb = other_hdr.rollback_index;
        }
      }
      if (inst_rb.has_value()) {
        const RollbackCheckResult rbc =
            CheckRollbackSafety(*inst_rb, cand_hdr.rollback_index, env.verified_boot_state != "orange", other_rb);
        if (!rbc.ok()) {
          res.error = rbc.reason;
          return res;
        }
      }
    }
  }

  for (size_t i = 0; i < kit.android_payload.images.size(); ++i) {
    const KitImage& img = kit.android_payload.images[i];
    if (progress) progress(img.partition + env.target_slot, 0, img.bytes);
    if (env.byte_progress) env.byte_progress(0, img.bytes, img.partition + env.target_slot + " write");
    if (!WriteRawImageWithReadback(image_srcs[i], image_devs[i], img.bytes, img.sha256, env.verify_readback,
                                   &res.error)) {
      return res;
    }
    res.written_partitions.push_back(img.partition + env.target_slot);
    if (env.byte_progress) env.byte_progress(img.bytes, img.bytes, img.partition + env.target_slot + " verify");
    if (progress) progress(img.partition + env.target_slot, img.bytes, img.bytes);
  }

  res.ok = true;
  return res;
}

bool VerifyUsbOtaZip(const FieldKit& kit, std::string* out_zip_path, std::string* err) {
  if (!kit.has_android || !kit.android_payload.has_ota_zip) {
    if (err != nullptr) *err = "This Field Kit does not include an Android OTA zip.";
    return false;
  }
  const KitOtaZip& z = kit.android_payload.ota_zip;
  if (!CheckSingleFile(kit.dir, z.file, z.bytes, z.sha256, err)) return false;
  if (out_zip_path != nullptr) {
    return ResolveSafeBrowsePath(kit.dir, z.file, out_zip_path, err);
  }
  return true;
}

}  // namespace ryu
