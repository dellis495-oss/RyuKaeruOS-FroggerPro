// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "boot_check.h"

#include <fcntl.h>
#include <libavb/libavb.h>
#include <openssl/evp.h>
#include <string.h>
#include <unistd.h>

#include <algorithm>
#include <fstream>
#include <iterator>
#include <memory>

namespace ryu {

namespace {

constexpr size_t kMaxVbmeta = 1024 * 1024;

struct File {
  explicit File(const std::string& path) : fd(open(path.c_str(), O_RDONLY | O_CLOEXEC)) {}
  ~File() {
    if (fd >= 0) close(fd);
  }
  bool Read(uint64_t at, size_t n, std::string* out) const {
    out->resize(n);
    for (size_t got = 0; got < n;) {
      const ssize_t r = pread(fd, out->data() + got, n - got, at + got);
      if (r <= 0) return false;
      got += r;
    }
    return true;
  }
  int fd;
};

// The signed part of a partition: at its start (vbmeta), or where the footer at its end says.
bool ReadVbmeta(const File& f, std::string* out) {
  const off_t size = f.fd < 0 ? -1 : lseek(f.fd, 0, SEEK_END);
  if (size < AVB_FOOTER_SIZE) return false;
  std::string raw;
  if (!f.Read(size - AVB_FOOTER_SIZE, AVB_FOOTER_SIZE, &raw)) return false;
  AvbFooter footer;
  if (memcmp(raw.data(), AVB_FOOTER_MAGIC, AVB_FOOTER_MAGIC_LEN) == 0 &&
      avb_footer_validate_and_byteswap(reinterpret_cast<const AvbFooter*>(raw.data()), &footer)) {
    const uint64_t total = static_cast<uint64_t>(size);
    return footer.vbmeta_size <= kMaxVbmeta && footer.vbmeta_offset <= total &&
           footer.vbmeta_size <= total - footer.vbmeta_offset &&
           f.Read(footer.vbmeta_offset, footer.vbmeta_size, out);
  }
  return f.Read(0, std::min<uint64_t>(size, 64 * 1024), out);
}

PartState CheckHash(const File& f, const AvbHashDescriptor& d, const uint8_t* salt, const uint8_t* digest) {
  if (f.fd < 0) return PartState::kUnreadable;
  const std::string name(reinterpret_cast<const char*>(d.hash_algorithm),
                         strnlen(reinterpret_cast<const char*>(d.hash_algorithm), sizeof(d.hash_algorithm)));
  const EVP_MD* md = name == "sha256" ? EVP_sha256() : name == "sha512" ? EVP_sha512() : nullptr;
  if (md == nullptr) return PartState::kUnreadable;
  const std::unique_ptr<EVP_MD_CTX, decltype(&EVP_MD_CTX_free)> ctx(EVP_MD_CTX_new(), EVP_MD_CTX_free);
  if (!ctx) return PartState::kUnreadable;
  EVP_DigestInit_ex(ctx.get(), md, nullptr);
  EVP_DigestUpdate(ctx.get(), salt, d.salt_len);
  std::string buf;
  for (uint64_t at = 0; at < d.image_size;) {
    const size_t n = std::min<uint64_t>(d.image_size - at, 4 << 20);
    if (!f.Read(at, n, &buf)) return PartState::kUnreadable;
    EVP_DigestUpdate(ctx.get(), buf.data(), n);
    at += n;
  }
  uint8_t got[EVP_MAX_MD_SIZE];
  unsigned len = 0;
  EVP_DigestFinal_ex(ctx.get(), got, &len);
  return len == d.digest_len && memcmp(got, digest, len) == 0 ? PartState::kGenuine : PartState::kChanged;
}

struct Walker {
  std::string by_name, suffix;
  BootCheck* result;

  std::string Path(const std::string& name) const { return by_name + "/" + name + suffix; }

  // key: what must have signed this partition.
  void Signed(const std::string& name, const std::string& key, bool top) {
    std::string blob;
    if (!ReadVbmeta(File(Path(name)), &blob)) return Add(name, PartState::kUnreadable);
    const auto* data = reinterpret_cast<const uint8_t*>(blob.data());
    const uint8_t* signer = nullptr;
    size_t signer_len = 0;
    if (avb_vbmeta_image_verify(data, blob.size(), &signer, &signer_len) != AVB_VBMETA_VERIFY_RESULT_OK)
      return Add(name, PartState::kChanged);
    if (key.empty() || key != std::string(reinterpret_cast<const char*>(signer), signer_len))
      return Add(name, PartState::kOtherKey);

    AvbVBMetaImageHeader header;
    avb_vbmeta_image_header_to_host_byte_order(reinterpret_cast<const AvbVBMetaImageHeader*>(data), &header);
    result->checks_off |= header.flags != 0;

    size_t n = 0;
    const AvbDescriptor** all = avb_descriptor_get_all(data, blob.size(), &n);
    std::vector<std::pair<std::string, std::string>> chained;
    PartState own = PartState::kGenuine;
    for (size_t i = 0; i < n; ++i) {
      AvbDescriptor d;
      if (!avb_descriptor_validate_and_byteswap(all[i], &d)) continue;
      const auto* bytes = reinterpret_cast<const uint8_t*>(all[i]);
      if (d.tag == AVB_DESCRIPTOR_TAG_HASH) {
        AvbHashDescriptor h;
        if (!avb_hash_descriptor_validate_and_byteswap(reinterpret_cast<const AvbHashDescriptor*>(bytes), &h)) continue;
        const uint8_t* text = bytes + sizeof(h);
        const std::string part(reinterpret_cast<const char*>(text), h.partition_name_len);
        const uint8_t* salt = text + h.partition_name_len;
        const PartState state = CheckHash(File(Path(part)), h, salt, salt + h.salt_len);
        if (part == name) {
          own = state;
        } else {
          Add(part, state);
        }
      } else if (d.tag == AVB_DESCRIPTOR_TAG_CHAIN_PARTITION && top) {
        AvbChainPartitionDescriptor c;
        if (!avb_chain_partition_descriptor_validate_and_byteswap(
                reinterpret_cast<const AvbChainPartitionDescriptor*>(bytes), &c)) {
          continue;
        }
        const char* text = reinterpret_cast<const char*>(bytes) + sizeof(c);
        chained.emplace_back(std::string(text, c.partition_name_len),
                             std::string(text + c.partition_name_len, c.public_key_len));
      }
    }
    avb_free(all);
    Add(name, own);
    for (const auto& [part, part_key] : chained) Signed(part, part_key, false);
  }

  void Add(const std::string& name, PartState state) { result->parts.push_back({ name, state }); }
};

}  // namespace

bool BootCheck::good() const {
  return !parts.empty() && !checks_off &&
         std::all_of(parts.begin(), parts.end(), [](const Part& p) { return p.state == PartState::kGenuine; });
}

BootCheck CheckBootParts(const std::string& by_name, const std::string& suffix, const std::string& key_file) {
  std::ifstream in(key_file, std::ios::binary);
  const std::string key{ std::istreambuf_iterator<char>(in), {} };
  BootCheck r;
  Walker{ by_name, suffix, &r }.Signed("vbmeta", key, true);
  std::sort(r.parts.begin(), r.parts.end(), [](const auto& a, const auto& b) { return a.name < b.name; });
  return r;
}

const char* StateText(PartState state) {
  switch (state) {
    case PartState::kGenuine: return "Genuine";
    case PartState::kChanged: return "CHANGED";
    case PartState::kOtherKey: return "Signed by someone else";
    case PartState::kUnreadable: return "Can't be read";
  }
  return "";
}

}  // namespace ryu
