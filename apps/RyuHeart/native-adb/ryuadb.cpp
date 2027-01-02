// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Follows AOSP packages/modules/adb (pairing_auth, pairing_connection, tls, protocol.txt).
// Nothing here logs: the code, the key and the key material must never reach logcat.
#include "ryuadb.h"

#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <poll.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>

#include <algorithm>
#include <cstring>

#include <openssl/aead.h>
#include <openssl/base64.h>
#include <openssl/bn.h>
#include <openssl/bytestring.h>
#include <openssl/curve25519.h>
#include <openssl/digest.h>
#include <openssl/err.h>
#include <openssl/evp.h>
#include <openssl/hkdf.h>
#include <openssl/mem.h>
#include <openssl/rsa.h>
#include <openssl/ssl.h>
#include <openssl/x509.h>

namespace ryuadb {
namespace {

constexpr int kIoTimeoutMs = 10000;
constexpr size_t kMaxOutput = 64 * 1024;

int64_t nowMs() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec * 1000LL + ts.tv_nsec / 1000000;
}

class Fd {
  public:
    explicit Fd(int fd) : fd_(fd) {}
    ~Fd() {
        if (fd_ >= 0) close(fd_);
    }
    Fd(const Fd&) = delete;
    Fd& operator=(const Fd&) = delete;
    int get() const { return fd_; }

  private:
    int fd_;
};

void setTimeout(int fd, int ms) {
    timeval tv{ms / 1000, (ms % 1000) * 1000};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
}

int dial(const std::string& host, int port) {
    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_port = htons(static_cast<uint16_t>(port));
    if (port <= 0 || port > 65535 || inet_pton(AF_INET, host.c_str(), &addr.sin_addr) != 1) return -1;
    int fd = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return -1;
    int flags = fcntl(fd, F_GETFL);
    fcntl(fd, F_SETFL, flags | O_NONBLOCK);
    if (connect(fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) != 0) {
        pollfd p{fd, POLLOUT, 0};
        int err = 0;
        socklen_t len = sizeof(err);
        if (errno != EINPROGRESS || poll(&p, 1, 5000) != 1 ||
            getsockopt(fd, SOL_SOCKET, SO_ERROR, &err, &len) != 0 || err != 0) {
            close(fd);
            return -1;
        }
    }
    fcntl(fd, F_SETFL, flags);
    setTimeout(fd, kIoTimeoutMs);
    return fd;
}

bssl::UniquePtr<EVP_PKEY> parseKey(const Bytes& pkcs8) {
    CBS cbs;
    CBS_init(&cbs, pkcs8.data(), pkcs8.size());
    bssl::UniquePtr<EVP_PKEY> key(EVP_parse_private_key(&cbs));
    if (!key || EVP_PKEY_id(key.get()) != EVP_PKEY_RSA || EVP_PKEY_bits(key.get()) != 2048) return nullptr;
    return key;
}

bssl::UniquePtr<X509> certificate(EVP_PKEY* key) {
    bssl::UniquePtr<X509> x(X509_new());
    if (!x || !X509_set_version(x.get(), 2) ||
        !ASN1_INTEGER_set(X509_get_serialNumber(x.get()), 1) ||
        !X509_gmtime_adj(X509_get_notBefore(x.get()), 0) ||
        !X509_gmtime_adj(X509_get_notAfter(x.get()), 10L * 365 * 24 * 60 * 60) ||
        !X509_set_pubkey(x.get(), key)) {
        return nullptr;
    }
    X509_NAME* name = X509_get_subject_name(x.get());
    auto add = [&](const char* field, const char* value) {
        return X509_NAME_add_entry_by_txt(name, field, MBSTRING_ASC,
                                          reinterpret_cast<const unsigned char*>(value), -1, -1, 0);
    };
    if (!add("C", "US") || !add("O", "Android") || !add("CN", "Adb") ||
        !X509_set_issuer_name(x.get(), name) || X509_sign(x.get(), key, EVP_sha256()) <= 0) {
        return nullptr;
    }
    return x;
}

// ADB does not check the phone's certificate: pairing proves both sides with the code, and
// afterwards the connection goes to this phone itself.
int acceptAnyCert(X509_STORE_CTX*, void*) { return 1; }

class Tls {
  public:
    // Status of the handshake. Takes over nothing: [fd] must outlive this object.
    Status handshake(int fd, EVP_PKEY* key) {
        ERR_clear_error();
        ctx_.reset(SSL_CTX_new(TLS_client_method()));
        auto cert = certificate(key);
        if (!ctx_ || !cert) return BAD_KEY;
        if (!SSL_CTX_set_min_proto_version(ctx_.get(), TLS1_3_VERSION) ||
            !SSL_CTX_set_max_proto_version(ctx_.get(), TLS1_3_VERSION) ||
            !SSL_CTX_use_certificate(ctx_.get(), cert.get()) ||
            !SSL_CTX_use_PrivateKey(ctx_.get(), key)) {
            return BAD_KEY;
        }
        SSL_CTX_set_cert_verify_callback(ctx_.get(), acceptAnyCert, nullptr);
        SSL_CTX_set_verify(ctx_.get(), SSL_VERIFY_PEER | SSL_VERIFY_FAIL_IF_NO_PEER_CERT, nullptr);
        ssl_.reset(SSL_new(ctx_.get()));
        if (!ssl_ || !SSL_set_fd(ssl_.get(), fd)) return PROTOCOL;
        return SSL_connect(ssl_.get()) == 1 ? OK : PROTOCOL;
    }

    bool exportKey(uint8_t* out, size_t len) {
        // AOSP passes sizeof(), so the label includes its terminating zero.
        static const char kLabel[] = "adb-label";
        return SSL_export_keying_material(ssl_.get(), out, len, kLabel, sizeof(kLabel), nullptr, 0,
                                          0) == 1;
    }

    bool writeAll(const uint8_t* p, size_t n) {
        while (n > 0) {
            int r = SSL_write(ssl_.get(), p, static_cast<int>(n));
            if (r <= 0) return false;
            p += r;
            n -= static_cast<size_t>(r);
        }
        return true;
    }

    bool readAll(uint8_t* p, size_t n) {
        while (n > 0) {
            int r = SSL_read(ssl_.get(), p, static_cast<int>(n));
            if (r <= 0) return false;
            p += r;
            n -= static_cast<size_t>(r);
        }
        return true;
    }

    // In TLS 1.3 the phone refuses an unknown key only after our side of the handshake is
    // done, so the refusal arrives as an alert on the first read.
    bool refusedByPeer() {
        uint32_t e = ERR_peek_last_error();
        return ERR_GET_LIB(e) == ERR_LIB_SSL && ERR_GET_REASON(e) >= SSL_AD_REASON_OFFSET;
    }

  private:
    bssl::UniquePtr<SSL_CTX> ctx_;
    bssl::UniquePtr<SSL> ssl_;
};

// ---- Pairing -----------------------------------------------------------------------------

constexpr uint8_t kPairingVersion = 1;
constexpr uint8_t kTypeSpake2 = 0;
constexpr uint8_t kTypePeerInfo = 1;
constexpr size_t kPeerInfoSize = 8192;
constexpr uint32_t kMaxPairingPayload = 2 * kPeerInfoSize;

bool sendPairing(Tls& tls, uint8_t type, const Bytes& body) {
    uint32_t n = static_cast<uint32_t>(body.size());
    uint8_t h[6] = {kPairingVersion,          type,
                    static_cast<uint8_t>(n >> 24), static_cast<uint8_t>(n >> 16),
                    static_cast<uint8_t>(n >> 8),  static_cast<uint8_t>(n)};
    return tls.writeAll(h, sizeof(h)) && tls.writeAll(body.data(), body.size());
}

bool readPairing(Tls& tls, uint8_t type, Bytes* body) {
    uint8_t h[6];
    if (!tls.readAll(h, sizeof(h)) || h[0] != kPairingVersion || h[1] != type) return false;
    uint32_t n = uint32_t{h[2]} << 24 | uint32_t{h[3]} << 16 | uint32_t{h[4]} << 8 | h[5];
    if (n == 0 || n > kMaxPairingPayload) return false;
    body->resize(n);
    return tls.readAll(body->data(), n);
}

// ---- ADB messages ------------------------------------------------------------------------

constexpr uint32_t cmd(const char (&s)[5]) {
    return uint32_t(uint8_t(s[0])) | uint32_t(uint8_t(s[1])) << 8 | uint32_t(uint8_t(s[2])) << 16 |
           uint32_t(uint8_t(s[3])) << 24;
}
constexpr uint32_t kCnxn = cmd("CNXN"), kStls = cmd("STLS"), kOpen = cmd("OPEN"),
                   kOkay = cmd("OKAY"), kClse = cmd("CLSE"), kWrte = cmd("WRTE");
constexpr uint32_t kVersion = 0x01000001;  // from here on the checksum is not used
constexpr uint32_t kStlsVersion = 0x01000000;
constexpr uint32_t kMaxPayload = 256 * 1024;

struct Message {
    uint32_t command = 0, arg0 = 0, arg1 = 0;
    Bytes data;
};

void put32(uint8_t* p, uint32_t v) {
    for (int i = 0; i < 4; i++) p[i] = static_cast<uint8_t>(v >> (8 * i));
}
uint32_t get32(const uint8_t* p) {
    return uint32_t{p[0]} | uint32_t{p[1]} << 8 | uint32_t{p[2]} << 16 | uint32_t{p[3]} << 24;
}

Bytes encode(uint32_t command, uint32_t arg0, uint32_t arg1, const std::string& data) {
    Bytes b(24 + data.size());
    // The checksum is filled in all the same: the first CNXN goes out before versions are known.
    uint32_t sum = 0;
    for (unsigned char c : data) sum += c;
    put32(&b[0], command);
    put32(&b[4], arg0);
    put32(&b[8], arg1);
    put32(&b[12], static_cast<uint32_t>(data.size()));
    put32(&b[16], sum);
    put32(&b[20], command ^ 0xffffffff);
    if (!data.empty()) memcpy(&b[24], data.data(), data.size());
    return b;
}

template <typename ReadAll>
bool readMessage(ReadAll readAll, Message* m) {
    uint8_t h[24];
    if (!readAll(h, sizeof(h))) return false;
    m->command = get32(h);
    m->arg0 = get32(h + 4);
    m->arg1 = get32(h + 8);
    uint32_t n = get32(h + 12);
    if (get32(h + 20) != (m->command ^ 0xffffffff) || n > kMaxPayload) return false;
    m->data.resize(n);
    return n == 0 || readAll(m->data.data(), n);
}

bool plainWrite(int fd, const Bytes& b) {
    size_t done = 0;
    while (done < b.size()) {
        ssize_t r = send(fd, b.data() + done, b.size() - done, MSG_NOSIGNAL);
        if (r < 0 && errno == EINTR) continue;
        if (r <= 0) return false;
        done += static_cast<size_t>(r);
    }
    return true;
}

bool plainRead(int fd, uint8_t* p, size_t n) {
    while (n > 0) {
        ssize_t r = recv(fd, p, n, 0);
        if (r < 0 && errno == EINTR) continue;
        if (r <= 0) return false;
        p += r;
        n -= static_cast<size_t>(r);
    }
    return true;
}

}  // namespace

Bytes generateKey() {
    bssl::UniquePtr<RSA> rsa(RSA_new());
    bssl::UniquePtr<BIGNUM> e(BN_new());
    bssl::UniquePtr<EVP_PKEY> key(EVP_PKEY_new());
    if (!rsa || !e || !key || !BN_set_word(e.get(), RSA_F4) ||
        !RSA_generate_key_ex(rsa.get(), 2048, e.get(), nullptr) ||
        !EVP_PKEY_set1_RSA(key.get(), rsa.get())) {
        return {};
    }
    bssl::ScopedCBB cbb;
    uint8_t* der = nullptr;
    size_t len = 0;
    if (!CBB_init(cbb.get(), 1300) || !EVP_marshal_private_key(cbb.get(), key.get()) ||
        !CBB_finish(cbb.get(), &der, &len)) {
        return {};
    }
    Bytes out(der, der + len);
    OPENSSL_cleanse(der, len);
    OPENSSL_free(der);
    return out;
}

std::string publicKeyLine(const Bytes& pkcs8, const std::string& name) {
    auto key = parseKey(pkcs8);
    if (!key) return "";
    const RSA* rsa = EVP_PKEY_get0_RSA(key.get());
    const BIGNUM* n = RSA_get0_n(rsa);
    // struct RSAPublicKey of libcrypto_utils: words, n0inv, modulus, R^2, exponent.
    constexpr size_t kMod = 256;
    uint8_t s[4 + 4 + kMod + kMod + 4];
    bssl::UniquePtr<BN_CTX> ctx(BN_CTX_new());
    bssl::UniquePtr<BIGNUM> r32(BN_new()), inv(BN_new()), rr(BN_new());
    if (!ctx || !r32 || !inv || !rr || !BN_set_bit(r32.get(), 32) ||
        !BN_mod(inv.get(), n, r32.get(), ctx.get()) ||
        !BN_mod_inverse(inv.get(), inv.get(), r32.get(), ctx.get()) ||
        !BN_sub(inv.get(), r32.get(), inv.get()) || !BN_set_bit(rr.get(), kMod * 8) ||
        !BN_mod_sqr(rr.get(), rr.get(), n, ctx.get()) || !BN_bn2le_padded(s + 8, kMod, n) ||
        !BN_bn2le_padded(s + 8 + kMod, kMod, rr.get())) {
        return "";
    }
    put32(s, kMod / 4);
    put32(s + 4, static_cast<uint32_t>(BN_get_word(inv.get())));
    put32(s + 8 + 2 * kMod, static_cast<uint32_t>(BN_get_word(RSA_get0_e(rsa))));
    std::string b64(((sizeof(s) + 2) / 3) * 4 + 1, '\0');
    b64.resize(EVP_EncodeBlock(reinterpret_cast<uint8_t*>(&b64[0]), s, sizeof(s)));
    return b64 + " " + name;
}

Status pair(const std::string& host, int port, const std::string& code, const Bytes& pkcs8,
            const std::string& name) {
    auto key = parseKey(pkcs8);
    std::string line = publicKeyLine(pkcs8, name);
    if (!key || line.empty() || line.size() + 2 > kPeerInfoSize) return BAD_KEY;
    Fd fd(dial(host, port));
    if (fd.get() < 0) return CANNOT_CONNECT;
    Tls tls;
    if (Status s = tls.handshake(fd.get(), key.get()); s != OK) return s;

    // The password is the code followed by a secret only this TLS session has.
    constexpr size_t kExported = 64;
    Bytes password(code.begin(), code.end());
    password.resize(code.size() + kExported);
    if (!tls.exportKey(password.data() + code.size(), kExported)) return PROTOCOL;

    static const uint8_t kClient[] = "adb pair client";  // both names include their zero
    static const uint8_t kServer[] = "adb pair server";
    bssl::UniquePtr<SPAKE2_CTX> spake(
            SPAKE2_CTX_new(spake2_role_alice, kClient, sizeof(kClient), kServer, sizeof(kServer)));
    Bytes ours(SPAKE2_MAX_MSG_SIZE), theirs;
    size_t oursLen = 0;
    bool made = spake && SPAKE2_generate_msg(spake.get(), ours.data(), &oursLen, ours.size(),
                                             password.data(), password.size()) == 1;
    OPENSSL_cleanse(password.data(), password.size());
    if (!made) return PROTOCOL;
    ours.resize(oursLen);
    if (!sendPairing(tls, kTypeSpake2, ours) || !readPairing(tls, kTypeSpake2, &theirs)) return PROTOCOL;

    uint8_t secret[SPAKE2_MAX_KEY_SIZE];
    size_t secretLen = 0;
    if (SPAKE2_process_msg(spake.get(), secret, &secretLen, sizeof(secret), theirs.data(),
                           theirs.size()) != 1) {
        return PROTOCOL;
    }
    static const uint8_t kInfo[] = "adb pairing_auth aes-128-gcm key";
    uint8_t aes[16];
    bssl::ScopedEVP_AEAD_CTX aead;
    bool ready = HKDF(aes, sizeof(aes), EVP_sha256(), secret, secretLen, nullptr, 0, kInfo,
                      sizeof(kInfo) - 1) == 1 &&
                 EVP_AEAD_CTX_init(aead.get(), EVP_aead_aes_128_gcm(), aes, sizeof(aes),
                                   EVP_AEAD_DEFAULT_TAG_LENGTH, nullptr) == 1;
    OPENSSL_cleanse(secret, sizeof(secret));
    OPENSSL_cleanse(aes, sizeof(aes));
    if (!ready) return PROTOCOL;

    // One message each way, so the sequence number in the nonce is zero for both.
    const uint8_t nonce[12] = {0};
    Bytes info(kPeerInfoSize, 0);  // type 0: ADB_RSA_PUB_KEY
    memcpy(info.data() + 1, line.data(), line.size());
    Bytes sealed(info.size() + 16);
    size_t sealedLen = 0;
    if (!EVP_AEAD_CTX_seal(aead.get(), sealed.data(), &sealedLen, sealed.size(), nonce, sizeof(nonce),
                           info.data(), info.size(), nullptr, 0)) {
        return PROTOCOL;
    }
    sealed.resize(sealedLen);
    Bytes reply;
    // A phone that could not open our message (other code) hangs up here instead of answering.
    if (!sendPairing(tls, kTypePeerInfo, sealed) || !readPairing(tls, kTypePeerInfo, &reply)) return WRONG_CODE;
    Bytes opened(reply.size());
    size_t openedLen = 0;
    if (!EVP_AEAD_CTX_open(aead.get(), opened.data(), &openedLen, opened.size(), nonce, sizeof(nonce),
                           reply.data(), reply.size(), nullptr, 0)) {
        return WRONG_CODE;
    }
    return openedLen == kPeerInfoSize ? OK : PROTOCOL;
}

Status shell(const std::string& host, int port, const Bytes& pkcs8, const std::string& command,
             int timeoutMs, std::string* output) {
    output->clear();
    auto key = parseKey(pkcs8);
    if (!key) return BAD_KEY;
    Fd fd(dial(host, port));
    if (fd.get() < 0) return CANNOT_CONNECT;
    const int64_t deadline = nowMs() + timeoutMs;

    Message m;
    auto plain = [&](uint8_t* p, size_t n) { return plainRead(fd.get(), p, n); };
    if (!plainWrite(fd.get(), encode(kCnxn, kVersion, kMaxPayload, "host::features=cmd")) ||
        !readMessage(plain, &m) || m.command != kStls ||
        !plainWrite(fd.get(), encode(kStls, kStlsVersion, 0, ""))) {
        return PROTOCOL;
    }
    Tls tls;
    if (Status s = tls.handshake(fd.get(), key.get()); s != OK) return tls.refusedByPeer() ? NOT_PAIRED : s;
    auto secure = [&](uint8_t* p, size_t n) { return tls.readAll(p, n); };
    auto send = [&](const Bytes& b) { return tls.writeAll(b.data(), b.size()); };
    if (!readMessage(secure, &m)) return tls.refusedByPeer() ? NOT_PAIRED : PROTOCOL;
    if (m.command != kCnxn) return PROTOCOL;

    constexpr uint32_t kLocal = 1;
    if (!send(encode(kOpen, kLocal, 0, "shell:" + command + std::string(1, '\0')))) return PROTOCOL;
    for (;;) {
        int64_t left = deadline - nowMs();
        if (left <= 0) return TIMED_OUT;
        setTimeout(fd.get(), static_cast<int>(left));
        if (!readMessage(secure, &m)) return nowMs() >= deadline ? TIMED_OUT : PROTOCOL;
        if (m.arg1 != kLocal) continue;
        if (m.command == kWrte) {
            size_t room = kMaxOutput - output->size();
            output->append(reinterpret_cast<const char*>(m.data.data()), std::min(room, m.data.size()));
            if (!send(encode(kOkay, kLocal, m.arg0, ""))) return PROTOCOL;
        } else if (m.command == kClse) {
            send(encode(kClse, kLocal, m.arg0, ""));
            return OK;
        } else if (m.command != kOkay) {
            return PROTOCOL;
        }
    }
}

}  // namespace ryuadb
