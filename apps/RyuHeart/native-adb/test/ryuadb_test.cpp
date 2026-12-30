// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Runs the client against a small stand-in for adbd. The pairing side of the stand-in is AOSP's
// own pairing_auth code, and the key format is read back with AOSP's android_pubkey_decode.
#include <arpa/inet.h>
#include <signal.h>
#include <sys/socket.h>
#include <unistd.h>

#include <cstdio>
#include <cstring>
#include <functional>
#include <thread>

#include <openssl/base64.h>
#include <openssl/bytestring.h>
#include <openssl/evp.h>
#include <openssl/rsa.h>
#include <openssl/ssl.h>

#include "../ryuadb.h"
#include "adb/pairing/pairing_auth.h"
#include "crypto_utils/android_pubkey.h"

using namespace ryuadb;
static int failures = 0;
#define EXPECT(x) do { bool ok_ = (x); std::printf("%s  %s\n", ok_ ? "ok  " : "FAIL", #x); failures += !ok_; } while (0)

static Bytes serverKey;
static bssl::UniquePtr<EVP_PKEY> load(const Bytes& k) {
    CBS c;
    CBS_init(&c, k.data(), k.size());
    return bssl::UniquePtr<EVP_PKEY>(EVP_parse_private_key(&c));
}

struct Server {
    int fd, port;
    std::thread t;
    explicit Server(std::function<void(int)> f) {
        fd = socket(AF_INET, SOCK_STREAM, 0);
        sockaddr_in a{};
        a.sin_family = AF_INET;
        a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        bind(fd, (sockaddr*)&a, sizeof(a));
        listen(fd, 1);
        socklen_t n = sizeof(a);
        getsockname(fd, (sockaddr*)&a, &n);
        port = ntohs(a.sin_port);
        t = std::thread([this, f] {
            int c = accept(fd, nullptr, nullptr);
            f(c);
            close(c);
        });
    }
    ~Server() { t.join(); close(fd); }
};

struct TlsServer {
    bssl::UniquePtr<SSL_CTX> ctx{SSL_CTX_new(TLS_server_method())};
    bssl::UniquePtr<SSL> ssl;
    const EVP_PKEY* allowed;  // null: anyone, as in pairing
    static int verify(X509_STORE_CTX* s, void* arg) {
        auto* self = static_cast<TlsServer*>(arg);
        if (!self->allowed) return 1;
        bssl::UniquePtr<EVP_PKEY> k(X509_get_pubkey(X509_STORE_CTX_get0_cert(s)));
        return EVP_PKEY_cmp(k.get(), self->allowed) == 1;
    }
    TlsServer(int fd, const EVP_PKEY* allow) : allowed(allow) {
        auto key = load(serverKey);
        bssl::UniquePtr<X509> x(X509_new());
        X509_gmtime_adj(X509_get_notBefore(x.get()), 0);
        X509_gmtime_adj(X509_get_notAfter(x.get()), 3600);
        X509_set_pubkey(x.get(), key.get());
        X509_sign(x.get(), key.get(), EVP_sha256());
        SSL_CTX_set_min_proto_version(ctx.get(), TLS1_3_VERSION);
        SSL_CTX_set_max_proto_version(ctx.get(), TLS1_3_VERSION);
        SSL_CTX_use_certificate(ctx.get(), x.get());
        SSL_CTX_use_PrivateKey(ctx.get(), key.get());
        SSL_CTX_set_cert_verify_callback(ctx.get(), verify, this);
        SSL_CTX_set_verify(ctx.get(), SSL_VERIFY_PEER | SSL_VERIFY_FAIL_IF_NO_PEER_CERT, nullptr);
        ssl.reset(SSL_new(ctx.get()));
        SSL_set_fd(ssl.get(), fd);
    }
    bool rd(void* p, size_t n) {
        for (auto* b = (uint8_t*)p; n;) {
            int r = SSL_read(ssl.get(), b, n);
            if (r <= 0) return false;
            b += r, n -= r;
        }
        return true;
    }
    bool wr(const void* p, size_t n) { return SSL_write(ssl.get(), p, n) == (int)n; }
};

static void pairingServer(int fd, const std::string& code, std::string* gotLine) {
    TlsServer s(fd, nullptr);
    if (SSL_accept(s.ssl.get()) != 1) return;
    Bytes pw(code.begin(), code.end());
    pw.resize(pw.size() + 64);
    SSL_export_keying_material(s.ssl.get(), pw.data() + code.size(), 64, "adb-label", 10, nullptr, 0, 0);
    auto* a = pairing_auth_server_new(pw.data(), pw.size());
    uint8_t h[6];
    if (!s.rd(h, 6) || h[0] != 1 || h[1] != 0) return;
    Bytes theirs(h[2] << 24 | h[3] << 16 | h[4] << 8 | h[5]);
    s.rd(theirs.data(), theirs.size());
    Bytes ours(pairing_auth_msg_size(a));
    pairing_auth_get_spake2_msg(a, ours.data());
    uint8_t o[6] = {1, 0, 0, 0, (uint8_t)(ours.size() >> 8), (uint8_t)ours.size()};
    s.wr(o, 6), s.wr(ours.data(), ours.size());
    if (!pairing_auth_init_cipher(a, theirs.data(), theirs.size())) return;
    if (!s.rd(h, 6) || h[1] != 1) return;
    Bytes enc(h[2] << 24 | h[3] << 16 | h[4] << 8 | h[5]);
    s.rd(enc.data(), enc.size());
    Bytes dec(pairing_auth_safe_decrypted_size(a, enc.data(), enc.size()));
    size_t n = dec.size();
    if (pairing_auth_decrypt(a, enc.data(), enc.size(), dec.data(), &n) && n == 8192 && dec[0] == 0) {
        *gotLine = (const char*)dec.data() + 1;
        Bytes info(8192, 0), out(pairing_auth_safe_encrypted_size(a, 8192));
        size_t m = out.size();
        pairing_auth_encrypt(a, info.data(), info.size(), out.data(), &m);
        uint8_t p[6] = {1, 1, 0, 0, (uint8_t)(m >> 8), (uint8_t)m};
        s.wr(p, 6), s.wr(out.data(), m);
    }
    pairing_auth_destroy(a);
}

static Bytes msg(const char* c, uint32_t a0, uint32_t a1, const std::string& d) {
    Bytes b(24 + d.size());
    uint32_t w[6] = {0, a0, a1, (uint32_t)d.size(), 0, 0};
    memcpy(w, c, 4);
    w[5] = ~w[0];
    memcpy(b.data(), w, 24);
    memcpy(b.data() + 24, d.data(), d.size());
    return b;
}

static void adbd(int fd, const Bytes& allowed, std::string* gotCmd, int mode) {
    auto key = load(allowed);
    uint32_t w[6];
    char body[4096];
    recv(fd, w, 24, MSG_WAITALL);
    recv(fd, body, w[3], MSG_WAITALL);
    Bytes b = msg("STLS", 0x01000000, 0, "");
    send(fd, b.data(), b.size(), 0);
    recv(fd, w, 24, MSG_WAITALL);
    TlsServer s(fd, key.get());
    if (SSL_accept(s.ssl.get()) != 1) return;
    b = msg("CNXN", 0x01000001, 4096, "device::");
    s.wr(b.data(), b.size());
    if (!s.rd(w, 24) || !s.rd(body, w[3])) return;
    *gotCmd = body;
    if (mode == 1) { usleep(1500 * 1000); return; }
    b = msg("OKAY", 7, 1, "");
    s.wr(b.data(), b.size());
    for (std::string part : {"hello ", "phone\n"}) {
        b = msg("WRTE", 7, 1, part);
        s.wr(b.data(), b.size());
        if (!s.rd(w, 24) || memcmp(w, "OKAY", 4) || w[2] != 7) return;
    }
    b = msg("CLSE", 7, 1, "");
    s.wr(b.data(), b.size());
    s.rd(w, 24);
}

int main() {
    signal(SIGPIPE, SIG_IGN);
    serverKey = generateKey();
    Bytes mine = generateKey(), other = generateKey();
    EXPECT(mine.size() > 1000 && mine != other);

    std::string line = publicKeyLine(mine, "RyuHeart");
    std::string b64 = line.substr(0, line.find(' '));
    EXPECT(line.substr(b64.size()) == " RyuHeart");
    uint8_t raw[1024];
    size_t rawLen = 0;
    EXPECT(EVP_DecodeBase64(raw, &rawLen, sizeof(raw), (const uint8_t*)b64.data(), b64.size()) == 1);
    RSA* rsa = nullptr;
    EXPECT(android_pubkey_decode(raw, rawLen, &rsa));
    uint8_t again[1024] = {0};
    EXPECT(android_pubkey_encode(rsa, again, sizeof(again)) && !memcmp(raw, again, rawLen));
    auto k = load(mine);
    EXPECT(rsa && !BN_cmp(RSA_get0_n(rsa), RSA_get0_n(EVP_PKEY_get0_RSA(k.get()))));
    RSA_free(rsa);

    std::string got;
    {
        Server s([&](int c) { pairingServer(c, "123456", &got); });
        EXPECT(pair("127.0.0.1", s.port, "123456", mine, "RyuHeart") == OK);
    }
    EXPECT(got == line);
    got.clear();
    {
        Server s([&](int c) { pairingServer(c, "123456", &got); });
        EXPECT(pair("127.0.0.1", s.port, "654321", mine, "RyuHeart") == WRONG_CODE);
    }
    EXPECT(got.empty());

    std::string cmd, out;
    {
        Server s([&](int c) { adbd(c, mine, &cmd, 0); });
        EXPECT(shell("127.0.0.1", s.port, mine, "echo hello", 5000, &out) == OK);
    }
    EXPECT(cmd == "shell:echo hello");
    EXPECT(out == "hello phone\n");
    {
        Server s([&](int c) { adbd(c, mine, &cmd, 0); });
        EXPECT(shell("127.0.0.1", s.port, other, "id", 5000, &out) == NOT_PAIRED);
    }
    {
        Server s([&](int c) { adbd(c, mine, &cmd, 1); });
        EXPECT(shell("127.0.0.1", s.port, mine, "sleep 9", 700, &out) == TIMED_OUT);
    }
    {
        Server s([&](int c) { send(c, "HTTP/1.1 400 Bad Request\r\n\r\n", 28, 0); });
        EXPECT(shell("127.0.0.1", s.port, mine, "id", 5000, &out) == PROTOCOL);
    }
    EXPECT(shell("127.0.0.1", 1, mine, "id", 5000, &out) == CANNOT_CONNECT);
    EXPECT(shell("127.0.0.1", 0, mine, "id", 5000, &out) == CANNOT_CONNECT);
    EXPECT(pair("127.0.0.1", 1, "123456", mine, "x") == CANNOT_CONNECT);
    EXPECT(pair("127.0.0.1", 1, "123456", Bytes{1, 2, 3}, "x") == BAD_KEY);
    std::printf(failures ? "%d FAILED\n" : "all passed\n", failures);
    return failures != 0;
}
