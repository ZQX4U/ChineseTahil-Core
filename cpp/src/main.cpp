// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

// ChineseTahil Core (C++) — blockchain Proof of Work
// Suplai mentok 1.000.000 CT, reward 50 CT/blok, halving tiap 10.000 blok,
// 1 CT = 1000 li, alamat berawalan CT, kesulitan menyesuaikan otomatis.
#include "sha256.h"
#include "logo_png.h"
#include <openssl/bn.h>
#include <openssl/ec.h>
#include <openssl/obj_mac.h>
#include <openssl/rand.h>
#include <algorithm>
#include <chrono>
#include <ctime>
#include <fstream>
#include <iostream>
#include <map>
#include <sstream>
#include <cstdlib>
#include <cmath>
#include <mutex>
#include <set>
#include <thread>
#include <atomic>
#include <cerrno>
#include <cstring>
#include <netdb.h>
#include <arpa/inet.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <sys/file.h>
#include <deque>
#include <charconv>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <csignal>
#include <random>
using namespace std;
// Termux/Bionic dan sebagian libc lain tidak selalu mendefinisikan
// MSG_NOSIGNAL; tanpa itu send() ke soket tertutup memicu SIGPIPE yang
// membunuh node, jadi main() juga mengabaikan SIGPIPE.
#ifndef MSG_NOSIGNAL
#define MSG_NOSIGNAL 0
#endif

static const long long UNIT = 1000, REWARD = 50 * UNIT, HALVING = 10000;
static const long long MAX_SUPPLY = 1000000LL * UNIT;
static const long long COINBASE_MATURITY = 100;  // reward blok N baru bisa dibelanjakan di blok N+100 (seperti Bitcoin)
static const size_t MAX_BLOCK_BYTES = 256 * 1024;  // sama seperti Python MAX_BLOCK_BYTES
static const long long MEMPOOL_EXPIRY_SECONDS = 72 * 3600;
static const long long MIN_FEE = 1;  // li; fee minimum konsensus tx biasa
static const long long FEE_TIERS[3][2] = {{100, 2}, {300, 5}, {600, 10}};
// Kebijakan mempool (bukan konsensus): fee rekomendasi menurut keramaian.
static long long recommendedFee(long long mempoolSize) {
    long long fee = MIN_FEE;
    for (auto& tier : FEE_TIERS) if (mempoolSize >= tier[0]) fee = tier[1];
    return fee;
}
// Format li -> CT persis integer (tanpa float: tampilan saldo tidak boleh membulat)
static string fmtCT(long long li) {
    bool neg = li < 0; unsigned long long v = neg ? -(unsigned long long)li : (unsigned long long)li;
    string out = (neg ? "-" : "") + to_string(v / 1000);
    unsigned long long frac = v % 1000;
    if (frac) {
        char b[8]; snprintf(b, sizeof(b), "%03llu", frac);
        string f = b; while (!f.empty() && f.back() == '0') f.pop_back();
        out += "." + f;
    }
    return out;
}
static long long scheduled(long long h) { if (h < 0) return 0; long long x = h / HALVING; return x < 16 ? (REWARD >> x) : 0; }
static long long issuedBefore(long long h) {
    if (h <= 0) return 0;
    long long t = 0;
    // era >= 16 reward-nya 0: batasi loop (sama Python) supaya tinggi
    // raksasa tidak membuat perhitungan berputar tanpa akhir
    for (long long e = 0; e < min(h / HALVING, 16LL); e++) t += (REWARD >> e) * HALVING;
    return t + scheduled(h) * (h % HALVING);
}
static long long blockReward(long long h) {
    if (h < 0) return 0;
    return max(0LL, min(scheduled(h), MAX_SUPPLY - issuedBefore(h)));
}
static string base58(const vector<uint8_t>& in) {
    static const char* A = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
    vector<int> digits(1, 0);
    for (uint8_t b : in) {
        int carry = b;
        for (int& d : digits) { carry += d * 256; d = carry % 58; carry /= 58; }
        while (carry) { digits.push_back(carry % 58); carry /= 58; }
    }
    string out;
    for (uint8_t b : in) { if (b == 0) out += '1'; else break; }
    for (int i = (int)digits.size() - 1; i >= 0; i--) out += A[digits[i]];
    return out;
}
static string addressOf(const vector<uint8_t>& pub) {
    auto h = sha256(pub);
    vector<uint8_t> payload(h.begin(), h.begin() + 20);
    auto chk = sha256d(payload);
    payload.insert(payload.end(), chk.begin(), chk.begin() + 4);
    return "CT" + base58(payload);
}
struct Wallet {
    BIGNUM* priv = nullptr; vector<uint8_t> pub; string address;
    Wallet() = default;
    Wallet(const Wallet&) = delete;
    Wallet& operator=(const Wallet&) = delete;
    Wallet(Wallet&& o) noexcept : priv(o.priv), pub(std::move(o.pub)), address(std::move(o.address)) {
        o.priv = nullptr;
    }
    Wallet& operator=(Wallet&& o) noexcept {
        if (this != &o) {
            BN_clear_free(priv);
            priv = o.priv; o.priv = nullptr;
            pub = std::move(o.pub); address = std::move(o.address);
        }
        return *this;
    }
    ~Wallet() { BN_clear_free(priv); }  // kunci privat dibersihkan dari memori
    static EC_GROUP* group() {
        static EC_GROUP* g = EC_GROUP_new_by_curve_name(NID_secp256k1);
        return g;
    }
    void derive() {
        BN_CTX* ctx = BN_CTX_new();
        EC_POINT* p = EC_POINT_new(group());
        EC_POINT_mul(group(), p, priv, nullptr, nullptr, ctx);
        pub.resize(33);
        EC_POINT_point2oct(group(), p, POINT_CONVERSION_COMPRESSED, pub.data(), 33, ctx);
        address = addressOf(pub);
        EC_POINT_free(p); BN_CTX_free(ctx);
    }
    static Wallet generate() {
        Wallet w; w.priv = BN_new();
        const BIGNUM* order = EC_GROUP_get0_order(group());
        do { if (BN_rand_range(w.priv, order) != 1) { cerr << "RNG gagal\n"; exit(1); } }
        while (BN_is_zero(w.priv));
        w.derive(); return w;
    }
    string privHex() const { char* s = BN_bn2hex(priv); string out = s; OPENSSL_free(s);
        for (char& c : out) c = (char)tolower((unsigned char)c);  // kanonik lowercase, sama Python
        if (out.size() > 64) return "";
        return string(64 - out.size(), '0') + out; }
    static bool validPrivHex(const string& hex) {
        if (hex.size() != 64) return false;
        for (char c : hex) if (!isxdigit((unsigned char)c)) return false;
        BIGNUM* v = nullptr; BN_hex2bn(&v, hex.c_str());
        bool ok = v && !BN_is_zero(v) && BN_cmp(v, EC_GROUP_get0_order(group())) < 0;
        BN_clear_free(v); return ok;
    }
    static Wallet fromHex(const string& hex) {
        Wallet w;
        if (!validPrivHex(hex)) { cerr << "Private key tidak valid\n"; exit(1); }
        BN_hex2bn(&w.priv, hex.c_str()); w.derive(); return w;
    }
};
struct Tx {
    string sender, recipient; long long amount = 0, fee = 0, nonce = 0;  // fee coinbase selalu 0 (tanpa field fee di JSON)
    string pubkey; vector<string> sig;
    static string esc(const string& v) {
        // Sama seperti json.dumps Python (ensure_ascii): non-ASCII jadi \uXXXX,
        // supaya byte kanonik digest/ukuran blok identik antar-implementasi.
        string out;
        for (size_t i = 0; i < v.size();) {
            unsigned char c = v[i];
            if (c == '"' || c == '\\') { out += '\\'; out += (char)c; i++; }
            else if (c < 0x20) { char b[8]; snprintf(b, sizeof(b), "\\u%04x", c); out += b; i++; }
            else if (c < 0x80) { out += (char)c; i++; }
            else {
                int need = (c >= 0xF0) ? 3 : (c >= 0xE0) ? 2 : (c >= 0xC0) ? 1 : -1;
                unsigned cp = need == 3 ? (c & 7) : need == 2 ? (c & 15) : need == 1 ? (c & 31) : c;
                bool ok = need > 0 && i + (size_t)need < v.size();
                if (ok) for (int k = 1; k <= need; k++) {
                    unsigned char cc = v[i + k];
                    if ((cc & 0xC0) != 0x80) { ok = false; break; }
                    cp = (cp << 6) | (cc & 63);
                }
                if (!ok) { char b[8]; snprintf(b, sizeof(b), "\\u%04x", c); out += b; i++; continue; }
                i += need + 1;
                char b[16];
                if (cp < 0x10000) { snprintf(b, sizeof(b), "\\u%04x", cp); out += b; }
                else {
                    cp -= 0x10000;
                    snprintf(b, sizeof(b), "\\u%04x\\u%04x", 0xD800 + (cp >> 10), 0xDC00 + (cp & 1023));
                    out += b;
                }
            }
        }
        return out;
    }
    bool operator==(const Tx& o) const {
        return sender == o.sender && recipient == o.recipient && amount == o.amount
            && fee == o.fee && nonce == o.nonce && pubkey == o.pubkey && sig == o.sig;
    }
    string canonical(bool withSig) const {
        ostringstream o;
        o << "{\"amount\":" << amount;
        if (sender != "COINBASE") o << ",\"fee\":" << fee;
        o << ",\"nonce\":" << nonce << ",\"pubkey\":\"" << esc(pubkey)
          << "\",\"recipient\":\"" << esc(recipient) << "\",\"sender\":\"" << esc(sender) << "\"";
        if (withSig) {
            o << ",\"sig\":[";
            for (size_t i = 0; i < sig.size(); i++) o << (i ? "," : "") << "\"" << esc(sig[i]) << "\"";
            o << "]";
        }
        o << "}"; return o.str();
    }
    string txid() const {
        return hexOf(sha256d(sender == "COINBASE" ? canonical(true) : canonical(false)));
    }
    // JSON kanonik tx utuh termasuk txid (untuk batas ukuran blok, sama Python)
    string canonicalFull() const {
        ostringstream o;
        o << "{\"amount\":" << amount;
        if (sender != "COINBASE") o << ",\"fee\":" << fee;
        o << ",\"nonce\":" << nonce << ",\"pubkey\":\"" << esc(pubkey)
          << "\",\"recipient\":\"" << esc(recipient) << "\",\"sender\":\"" << esc(sender) << "\",\"sig\":[";
        for (size_t i = 0; i < sig.size(); i++) o << (i ? "," : "") << "\"" << esc(sig[i]) << "\"";
        o << "],\"txid\":\"" << txid() << "\"}";
        return o.str();
    }
};
static Tx coinbase(const string& to, long long height, long long fees = 0) {
    // amount = reward emisi + total fee tx biasa (daur ulang, bukan emisi)
    Tx t; t.sender = "COINBASE"; t.recipient = to;
    t.amount = blockReward(height) + fees; t.nonce = height;
    return t;
}
static bool isHex(const string& h, size_t chars = 0) {
    if (chars && h.size() != chars) return false;
    if (h.size() % 2) return false;
    for (char c : h) if (!isxdigit((unsigned char)c)) return false;
    return true;
}
static vector<uint8_t> unhex(const string& h) {
    vector<uint8_t> out;
    if (!isHex(h)) return out;
    auto val = [](char c) { return isdigit((unsigned char)c) ? c - '0' : tolower((unsigned char)c) - 'a' + 10; };
    for (size_t i = 0; i + 1 < h.size(); i += 2) out.push_back((uint8_t)(val(h[i]) * 16 + val(h[i+1])));
    return out;
}
static string merkleRoot(const vector<Tx>& txs) {
    vector<vector<uint8_t>> layer;
    for (auto& t : txs) layer.push_back(unhex(t.txid()));
    if (layer.empty()) layer.push_back(sha256(string("empty")));
    while (layer.size() > 1) {
        if (layer.size() % 2) layer.push_back(layer.back());
        vector<vector<uint8_t>> next;
        for (size_t i = 0; i < layer.size(); i += 2) {
            vector<uint8_t> both = layer[i];
            both.insert(both.end(), layer[i+1].begin(), layer[i+1].end());
            next.push_back(sha256d(both));
        }
        layer = next;
    }
    return hexOf(layer[0]);
}
struct Block {
    long long index = 0, timestamp = 0, nonce = 0; int difficulty = 4;
    string prevHash, merkle, hash; vector<Tx> txs;
    string computeHash() const {
        ostringstream o;
        o << "{\"difficulty\":" << difficulty << ",\"index\":" << index
          << ",\"merkle_root\":\"" << Tx::esc(merkle) << "\",\"nonce\":" << nonce
          << ",\"prev_hash\":\"" << Tx::esc(prevHash) << "\",\"timestamp\":" << timestamp << "}";
        return hexOf(sha256d(o.str()));
    }
    bool operator==(const Block& o) const {
        return index == o.index && timestamp == o.timestamp && nonce == o.nonce
            && difficulty == o.difficulty && prevHash == o.prevHash && merkle == o.merkle
            && hash == o.hash && txs == o.txs;
    }
    // Ukuran JSON kanonik blok utuh, persis len(canonical(block)) di Python
    size_t canonicalSize() const {
        ostringstream o;
        o << "{\"difficulty\":" << difficulty << ",\"hash\":\"" << Tx::esc(hash)
          << "\",\"index\":" << index << ",\"merkle_root\":\"" << Tx::esc(merkle)
          << "\",\"nonce\":" << nonce << ",\"prev_hash\":\"" << Tx::esc(prevHash)
          << "\",\"timestamp\":" << timestamp << ",\"txs\":[";
        for (size_t i = 0; i < txs.size(); i++) o << (i ? "," : "") << txs[i].canonicalFull();
        o << "]}";
        return o.str().size();
    }
};
static Block genesis() {
    // cache: PoW genesis tidak dihitung ulang tiap validateChain (anti DoS CPU)
    static const Block cached = [] {
        Block b; b.timestamp = 1735689600; b.prevHash = string(64, '0');
        b.txs = {coinbase("CTGENESISBURNADDRESS00000000000000", 0)};
        b.merkle = merkleRoot(b.txs);
        while (true) {
            b.hash = b.computeHash();
            if (b.hash.rfind("0000", 0) == 0) break;
            b.nonce++;
        }
        return b;
    }();
    return cached;
}
static int nextDifficulty(const vector<Block>& blocks, size_t count = SIZE_MAX) {
    int n = (int)min(count, blocks.size());
    if (n == 0) return 4;
    if (n < 11 || n % 10 != 1) return blocks[n-1].difficulty;
    long long elapsed = blocks[n-1].timestamp - blocks[n-10].timestamp;
    int d = blocks[n-1].difficulty;
    if (elapsed < 270) d++; else if (elapsed > 1080) d--;
    return max(3, min(8, d));
}

// ---- tanda tangan ECDSA RFC6979 + low-S ----
static vector<uint8_t> hmacSha256(const vector<uint8_t>& key, const vector<uint8_t>& data) {
    vector<uint8_t> k = key;
    if (k.size() > 64) k = sha256(k);
    k.resize(64, 0);
    vector<uint8_t> inner, outer;
    for (int i = 0; i < 64; i++) { inner.push_back(k[i] ^ 0x36); outer.push_back(k[i] ^ 0x5c); }
    inner.insert(inner.end(), data.begin(), data.end());
    auto ih = sha256(inner);
    outer.insert(outer.end(), ih.begin(), ih.end());
    return sha256(outer);
}
static bool signTx(const Wallet& w, Tx& tx) {
    auto digest = sha256d(tx.canonical(false));
    BN_CTX* ctx = BN_CTX_new();
    const BIGNUM* order = EC_GROUP_get0_order(Wallet::group());
    BIGNUM *z = BN_bin2bn(digest.data(), 32, nullptr);
    // RFC6979
    vector<uint8_t> bx(32), bh(32);
    BN_bn2binpad(w.priv, bx.data(), 32);
    BIGNUM* zmod = BN_new(); BN_mod(zmod, z, order, ctx);
    BN_bn2binpad(zmod, bh.data(), 32);
    BN_clear_free(zmod);
    vector<uint8_t> v(32, 0x01), k(32, 0x00), seed;
    seed.insert(seed.end(), v.begin(), v.end()); seed.push_back(0);
    seed.insert(seed.end(), bx.begin(), bx.end()); seed.insert(seed.end(), bh.begin(), bh.end());
    k = hmacSha256(k, seed); v = hmacSha256(k, v);
    seed.clear(); seed.insert(seed.end(), v.begin(), v.end()); seed.push_back(1);
    seed.insert(seed.end(), bx.begin(), bx.end()); seed.insert(seed.end(), bh.begin(), bh.end());
    k = hmacSha256(k, seed); v = hmacSha256(k, v);
    fill(bx.begin(), bx.end(), 0); fill(bh.begin(), bh.end(), 0);
    fill(seed.begin(), seed.end(), 0);
    BIGNUM *r = BN_new(), *s = BN_new();
    bool done = false;
    while (!done) {
        v = hmacSha256(k, v);
        BIGNUM* nonceK = BN_bin2bn(v.data(), 32, nullptr);
        EC_POINT* p = nullptr;
        BIGNUM *x = nullptr, *y = nullptr, *kinv = nullptr, *tmp = nullptr, *half = nullptr;
        if (!BN_is_zero(nonceK) && BN_cmp(nonceK, order) < 0) {
            p = EC_POINT_new(Wallet::group());
            EC_POINT_mul(Wallet::group(), p, nonceK, nullptr, nullptr, ctx);
            x = BN_new(); y = BN_new();
            EC_POINT_get_affine_coordinates(Wallet::group(), p, x, y, ctx);
            BN_mod(r, x, order, ctx);
            if (!BN_is_zero(r)) {
                kinv = BN_mod_inverse(nullptr, nonceK, order, ctx);
                tmp = BN_new();
                BN_mod_mul(tmp, r, w.priv, order, ctx);
                BN_mod_add(tmp, tmp, z, order, ctx);
                if (kinv) BN_mod_mul(s, kinv, tmp, order, ctx);
                if (kinv && !BN_is_zero(s)) {
                    half = BN_new(); BN_rshift1(half, order);
                    if (BN_cmp(s, half) > 0) BN_sub(s, order, s);  // low-S
                    char* rh = BN_bn2hex(r); char* sh = BN_bn2hex(s);
                    string rs = rh, ss = sh;
                    for (char& c : rs) c = (char)tolower((unsigned char)c);
                    for (char& c : ss) c = (char)tolower((unsigned char)c);
                    tx.sig = {string(64 - rs.size(), '0') + rs,
                              string(64 - ss.size(), '0') + ss};
                    OPENSSL_free(rh); OPENSSL_free(sh);
                    done = true;
                }
            }
        }
        BN_clear_free(nonceK); BN_clear_free(x); BN_clear_free(y);
        BN_clear_free(kinv); BN_clear_free(tmp); BN_clear_free(half);
        EC_POINT_free(p);
        if (!done) {
            vector<uint8_t> retry = v; retry.push_back(0);
            k = hmacSha256(k, retry); v = hmacSha256(k, v);
        }
    }
    fill(k.begin(), k.end(), 0); fill(v.begin(), v.end(), 0);
    BN_clear_free(z); BN_clear_free(r); BN_clear_free(s); BN_CTX_free(ctx);
    return true;
}
static bool verifyTx(const Tx& tx) {
    if (tx.sig.size() != 2 || !isHex(tx.sig[0], 64) || !isHex(tx.sig[1], 64)) return false;
    if (!isHex(tx.pubkey, 66)) return false;
    auto pubBytes = unhex(tx.pubkey);
    if (pubBytes[0] != 2 && pubBytes[0] != 3) return false;
    if (addressOf(pubBytes) != tx.sender) return false;
    auto digest = sha256d(tx.canonical(false));
    BN_CTX* ctx = BN_CTX_new();
    const BIGNUM* order = EC_GROUP_get0_order(Wallet::group());
    BIGNUM *r = nullptr, *s = nullptr, *half = BN_new(), *z = nullptr;
    BIGNUM *w = nullptr, *u1 = BN_new(), *u2 = BN_new(), *x = BN_new(), *y = BN_new();
    EC_POINT* pub = EC_POINT_new(Wallet::group());
    EC_POINT* pt = EC_POINT_new(Wallet::group());
    bool ok = false;
    BN_hex2bn(&r, tx.sig[0].c_str()); BN_hex2bn(&s, tx.sig[1].c_str());
    BN_rshift1(half, order);
    if (r && s && !BN_is_zero(r) && !BN_is_zero(s) && BN_cmp(r, order) < 0 && BN_cmp(s, half) <= 0
        && EC_POINT_oct2point(Wallet::group(), pub, pubBytes.data(), pubBytes.size(), ctx)
        && EC_POINT_is_on_curve(Wallet::group(), pub, ctx)
        && !EC_POINT_is_at_infinity(Wallet::group(), pub)) {
        z = BN_bin2bn(digest.data(), 32, nullptr);
        w = BN_mod_inverse(nullptr, s, order, ctx);
        if (w) {
            BN_mod_mul(u1, z, w, order, ctx); BN_mod_mul(u2, r, w, order, ctx);
            if (EC_POINT_mul(Wallet::group(), pt, u1, pub, u2, ctx)
                && !EC_POINT_is_at_infinity(Wallet::group(), pt)
                && EC_POINT_get_affine_coordinates(Wallet::group(), pt, x, y, ctx)) {
                BN_mod(x, x, order, ctx);
                ok = BN_cmp(x, r) == 0;
            }
        }
    }
    BN_clear_free(r); BN_clear_free(s); BN_clear_free(half); BN_clear_free(z);
    BN_clear_free(w); BN_clear_free(u1); BN_clear_free(u2); BN_clear_free(x); BN_clear_free(y);
    EC_POINT_free(pub); EC_POINT_free(pt); BN_CTX_free(ctx);
    return ok;
}
// ---- rantai persisten + mempool ----
// Lock file antar-proses (node/miner/send berbagi data/): flock reentrant
// per-thread supaya fungsi bersarang tidak deadlock pada fd sendiri.
struct FileLock {
    static thread_local int depth;
    static thread_local int fd;
    bool held = false;
    FileLock() {
        if (depth++ > 0) return;
        mkdir("data", 0700);
        fd = open("data/.lock", O_CREAT | O_RDWR | O_NOFOLLOW, 0600);
        if (fd >= 0) { flock(fd, LOCK_EX); held = true; }
    }
    ~FileLock() {
        if (--depth == 0 && fd >= 0) { flock(fd, LOCK_UN); close(fd); fd = -1; }
    }
};
thread_local int FileLock::depth = 0;
thread_local int FileLock::fd = -1;
static string chainPath() { return "data/chain.txt"; }
static string mempoolPath() { return "data/mempool.txt"; }
static string txLine(const Tx& t) {
    string sig = t.sig.size() == 2 ? t.sig[0] + "," + t.sig[1] : string("");
    if (t.sender == "COINBASE")
        return t.sender + ">" + t.recipient + ":" + to_string(t.amount) + ":"
            + to_string(t.nonce) + ":" + sig + ":" + t.pubkey;
    return t.sender + ">" + t.recipient + ":" + to_string(t.amount) + ":"
        + to_string(t.fee) + ":" + to_string(t.nonce) + ":" + sig + ":" + t.pubkey;
}
static bool parseLL(const string& v, long long& out) {
    if (v.empty() || v.size() > 19) return false;
    auto r = from_chars(v.data(), v.data() + v.size(), out);
    return r.ec == errc() && r.ptr == v.data() + v.size();
}
static bool parseTx(const string& line, Tx& t) {
    vector<string> f; string cur;
    for (char c : line) { if (c == ':' || c == '>') { f.push_back(cur); cur.clear(); } else cur += c; }
    f.push_back(cur);
    t.sender = f[0];
    size_t base;  // indeks field nonce
    if (t.sender == "COINBASE") {
        if (f.size() != 6) return false;
        t.fee = 0; base = 3;
    } else {
        if (f.size() != 7) return false;  // tx biasa lama tanpa fee tidak sah
        if (!parseLL(f[3], t.fee)) return false;
        base = 4;
    }
    t.recipient = f[1];
    if (!parseLL(f[2], t.amount) || !parseLL(f[base], t.nonce)) return false;
    t.sig.clear();
    if (!f[base + 1].empty()) {
        auto pos = f[base + 1].find(',');
        if (pos == string::npos) return false;
        t.sig = {f[base + 1].substr(0, pos), f[base + 1].substr(pos + 1)};
    }
    t.pubkey = f[base + 2];
    return true;
}
enum LoadStatus { LOAD_OK, LOAD_MISSING, LOAD_CORRUPT };
// File tidak ada = rantai genesis baru. File ada tapi rusak = CORRUPT:
// pemanggil WAJIB berhenti dan mempertahankan file, jangan reset diam-diam
// ke genesis lalu menimpa rantai asli (kehilangan blok/saldo).
static LoadStatus loadChainFile(vector<Block>& blocks) {
    struct stat st;
    if (stat(chainPath().c_str(), &st) != 0)
        return errno == ENOENT ? (blocks = {genesis()}, LOAD_MISSING) : LOAD_CORRUPT;
    if (!S_ISREG(st.st_mode) || st.st_size > 100 * 1024 * 1024) return LOAD_CORRUPT;
    ifstream in(chainPath());
    if (!in) return LOAD_CORRUPT;
    blocks.clear(); string line;
    while (getline(in, line)) {
        if (line.empty()) continue;
        if (line.size() > 1024 * 1024) return LOAD_CORRUPT;
        vector<string> f; string cur;
        for (char c : line) { if (c == '\t') { f.push_back(cur); cur.clear(); } else cur += c; }
        f.push_back(cur);
        if (f.size() != 7) return LOAD_CORRUPT;
        Block b; long long diff;
        if (!parseLL(f[0], b.index) || !parseLL(f[3], b.nonce)
            || !parseLL(f[5], b.timestamp) || !parseLL(f[6], diff)) return LOAD_CORRUPT;
        if (diff < 3 || diff > 8) return LOAD_CORRUPT;  // cegah truncasi cast int
        b.prevHash = f[1]; b.hash = f[2]; b.difficulty = (int)diff;
        string txs = f[4]; size_t pos = 0;
        while (true) {
            size_t semi = txs.find(';', pos);
            Tx t;
            if (!parseTx(txs.substr(pos, semi - pos), t)) return LOAD_CORRUPT;
            b.txs.push_back(t);
            if (b.txs.size() > 100) return LOAD_CORRUPT;
            if (semi == string::npos) break;
            pos = semi + 1;
        }
        b.merkle = merkleRoot(b.txs);
        blocks.push_back(b);
        if (blocks.size() > 1000000) return LOAD_CORRUPT;
    }
    if (in.bad()) return LOAD_CORRUPT;
    if (blocks.empty()) return LOAD_CORRUPT;  // file kosong bukan genesis sah
    return LOAD_OK;
}
static bool writeAtomic(const string& path, const string& content) {
    FileLock lock;
    mkdir("data", 0700);
    string tmp = path + ".tmp." + to_string((long long)getpid());
    unlink(tmp.c_str());
    int fd = open(tmp.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW, 0600);
    if (fd < 0) return false;
    size_t off = 0;
    while (off < content.size()) {
        ssize_t n = write(fd, content.data() + off, content.size() - off);
        if (n <= 0) { close(fd); unlink(tmp.c_str()); return false; }
        off += (size_t)n;
    }
    if (fsync(fd) != 0 || close(fd) != 0) { unlink(tmp.c_str()); return false; }
    if (rename(tmp.c_str(), path.c_str()) != 0) { unlink(tmp.c_str()); return false; }
    int dfd = open("data", O_DIRECTORY);
    if (dfd >= 0) { fsync(dfd); close(dfd); }
    return true;
}
static bool saveChain(const vector<Block>& blocks) {
    FileLock lock;
    mkdir("data", 0700);
    string tmp = chainPath() + ".tmp." + to_string((long long)getpid());
    unlink(tmp.c_str());
    int fd = open(tmp.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW, 0600);
    if (fd < 0) { cerr << "GAGAL menyimpan rantai ke " << chainPath() << "\n"; return false; }
    FILE* out = fdopen(fd, "w");
    bool ok = out != nullptr;
    if (ok) {
        for (auto& b : blocks) {
            fprintf(out, "%lld\t%s\t%s\t%lld\t", b.index, b.prevHash.c_str(),
                    b.hash.c_str(), b.nonce);
            for (size_t i = 0; i < b.txs.size(); i++)
                fprintf(out, "%s%s", i ? ";" : "", txLine(b.txs[i]).c_str());
            fprintf(out, "\t%lld\t%d\n", b.timestamp, b.difficulty);
        }
        ok = !ferror(out) && fflush(out) == 0 && fsync(fileno(out)) == 0;
        if (fclose(out) != 0) ok = false;
    } else close(fd);
    if (!ok || rename(tmp.c_str(), chainPath().c_str()) != 0) {
        unlink(tmp.c_str());
        cerr << "GAGAL menyimpan rantai ke " << chainPath() << "\n";
        return false;
    }
    int dfd = open("data", O_DIRECTORY);
    if (dfd >= 0) { fsync(dfd); close(dfd); }
    return true;
}
static bool writeMempoolFile(const vector<Tx>& txs) {
    string content;
    for (auto& t : txs) content += txLine(t) + "\n";
    return writeAtomic(mempoolPath(), content);
}
static bool appendMempoolFile(const Tx& tx) {
    FileLock lock;
    mkdir("data", 0700);
    int fd = open(mempoolPath().c_str(), O_WRONLY | O_CREAT | O_APPEND | O_NOFOLLOW, 0600);
    if (fd < 0) return false;
    string line = txLine(tx) + "\n";
    bool ok = write(fd, line.data(), line.size()) == (ssize_t)line.size() && fsync(fd) == 0;
    close(fd);
    return ok;
}
// Baca tx mempool dari file (baris rusak dilewati, maks 10000 baris)
static vector<Tx> readMempoolFile() {
    vector<Tx> out;
    ifstream mp(mempoolPath()); string line; int lines = 0;
    while (getline(mp, line) && ++lines <= 10000) {
        if (line.empty() || line.size() > 4096) continue;
        Tx t; if (parseTx(line, t)) out.push_back(t);
    }
    return out;
}
struct FileStamp { long long sec = -1, nsec = -1, size = -1;
    bool operator==(const FileStamp& o) const { return sec == o.sec && nsec == o.nsec && size == o.size; }
    bool operator!=(const FileStamp& o) const { return !(*this == o); } };
static FileStamp stampOf(const string& path) {
    struct stat st;
    if (stat(path.c_str(), &st) != 0) return FileStamp{};
    return { (long long)st.st_mtim.tv_sec, (long long)st.st_mtim.tv_nsec, (long long)st.st_size };
}
static map<string, long long> balances(const vector<Block>& blocks) {
    map<string, long long> bal;
    for (auto& b : blocks) for (auto& t : b.txs) {
        if (t.sender != "COINBASE") bal[t.sender] -= t.amount + t.fee;
        bal[t.recipient] += t.amount;
    }
    return bal;
}
// Saldo bisa dibelanjakan di blok spendableAt: coinbase blok N hanya
// dihitung bila N+COINBASE_MATURITY <= spendableAt.
static map<string, long long> spendableBalances(const vector<Block>& blocks, long long spendableAt) {
    map<string, long long> bal;
    for (auto& b : blocks) for (auto& t : b.txs) {
        if (t.sender != "COINBASE") { bal[t.sender] -= t.amount + t.fee; bal[t.recipient] += t.amount; }
        else if (b.index + COINBASE_MATURITY <= spendableAt) bal[t.recipient] += t.amount;
    }
    return bal;
}
static bool validAddress(const string& addr) {
    if (addr.rfind("CT",0)!=0 || addr.size()>40) return false;
    static const string A="123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
    vector<uint8_t> bytes(1,0);
    for (size_t i=2;i<addr.size();i++) {
        size_t v=A.find(addr[i]); if(v==string::npos) return false;
        int carry=(int)v;
        for (size_t j=0;j<bytes.size();j++){ carry+=bytes[j]*58; bytes[j]=carry%256; carry/=256; }
        while(carry){ bytes.push_back(carry%256); carry/=256; }
    }
    // bytes little-endian; hitung leading '1'
    size_t pad=0; while(2+pad<addr.size() && addr[2+pad]=='1') pad++;
    vector<uint8_t> raw(pad,0);
    for(int i=(int)bytes.size()-1;i>=0;i--) if(!(raw.size()==pad && bytes[i]==0 && i==(int)bytes.size()-1 && pad>0)) raw.push_back(bytes[i]);
    // buang nol berlebih di depan hasil konversi
    while(raw.size()>24 && raw[0]==0) raw.erase(raw.begin());
    if(raw.size()!=24) return false;
    vector<uint8_t> payload(raw.begin(),raw.begin()+20);
    auto chk=sha256d(payload);
    if(!equal(chk.begin(),chk.begin()+4,raw.begin()+20)) return false;
    return addr == "CT" + base58(raw);  // kanonik saja, sama seperti Python/wallet
}
// trusted: blok awal yang PERSIS sama dengan rantai lokal tervalidasi;
// lewati PoW/merkle/ECDSA-nya (anti DoS validasi ulang O(n) tiap blok baru,
// sama seperti _trusted di Python), state saldo/nonce/maturity tetap dibangun.
static bool validateChain(const vector<Block>& blocks, size_t trusted = 0) {
    if (blocks.empty() || blocks.size() > 1000000) return false;
    Block g=genesis();
    auto& g0 = blocks[0];
    if (g0.index!=0 || g0.timestamp!=g.timestamp || g0.prevHash!=g.prevHash || g0.hash!=g.hash
        || g0.merkle!=g.merkle || g0.nonce!=g.nonce || g0.difficulty!=g.difficulty
        || g0.txs.size()!=1 || g0.txs[0].sender!="COINBASE"
        || g0.txs[0].recipient!=g.txs[0].recipient || g0.txs[0].amount!=g.txs[0].amount
        || g0.txs[0].nonce!=0 || !g0.txs[0].pubkey.empty() || !g0.txs[0].sig.empty()) return false;
    map<string, long long> bal; map<string, long long> nonces; set<string> seenTxids;
    vector<tuple<long long,string,long long>> immature;  // (matang di, penerima, jumlah)
    if (trusted > blocks.size()) trusted = blocks.size();
    for (size_t i = 0; i < blocks.size(); i++) {
        auto& b = blocks[i];
        if (i < trusted) {
            vector<tuple<long long,string,long long>> still;
            for (auto& im : immature) {
                if (get<0>(im) <= (long long)i) bal[get<1>(im)] += get<2>(im);
                else still.push_back(im);
            }
            immature = still;
            for (size_t j = 1; j < b.txs.size(); j++) {
                bal[b.txs[j].sender] -= b.txs[j].amount + b.txs[j].fee;
                bal[b.txs[j].recipient] += b.txs[j].amount;
                nonces[b.txs[j].sender] = b.txs[j].nonce + 1;
            }
            for (auto& t : b.txs) seenTxids.insert(t.txid());
            immature.emplace_back((long long)i + COINBASE_MATURITY,
                                  b.txs[0].recipient, b.txs[0].amount);
            continue;
        }
        if (b.index != (long long)i) return false;
        if (i && b.prevHash != blocks[i-1].hash) return false;
        if (b.txs.empty() || b.txs.size()>100) return false;
        if (b.difficulty<3 || b.difficulty>8 || b.nonce<0 || b.timestamp<1735689600) return false;
        if (!isHex(b.prevHash,64) || !isHex(b.merkle,64) || !isHex(b.hash,64)) return false;
        if (b.canonicalSize() > MAX_BLOCK_BYTES) return false;
        if (b.merkle != merkleRoot(b.txs)) return false;
        if (b.computeHash() != b.hash) return false;
        if (b.hash.rfind(string(b.difficulty, '0'), 0) != 0) return false;
        if (i) {
            if (b.difficulty != nextDifficulty(blocks, i)) return false;
            vector<long long> ts;
            for(size_t j=(i>11?i-11:0);j<i;j++) ts.push_back(blocks[j].timestamp);
            sort(ts.begin(),ts.end());
            if (b.timestamp <= ts[ts.size()/2]) return false;
        }
        if (b.timestamp > (long long)time(nullptr) + 7200) return false;
        if (b.txs[0].sender != "COINBASE" || !b.txs[0].pubkey.empty() || !b.txs[0].sig.empty()) return false;
        if (b.txs[0].fee != 0) return false;
        long long totalFees = 0;
        for (size_t j = 1; j < b.txs.size(); j++) {
            if (b.txs[j].fee < MIN_FEE || b.txs[j].fee > MAX_SUPPLY) return false;
            totalFees += b.txs[j].fee;
        }
        if (b.txs[0].amount != blockReward(i) + totalFees || b.txs[0].nonce != (long long)i) return false;
        if (i && !validAddress(b.txs[0].recipient)) return false;
        set<string> txids;
        for (auto& t:b.txs) {
            string id = t.txid();
            if(!txids.insert(id).second || !seenTxids.insert(id).second) return false;
        }
        {   // coinbase blok N matang di blok N+100
            vector<tuple<long long,string,long long>> still;
            for (auto& im : immature) {
                if (get<0>(im) <= (long long)i) bal[get<1>(im)] += get<2>(im);
                else still.push_back(im);
            }
            immature = still;
        }
        for (size_t j = 1; j < b.txs.size(); j++) {
            auto& t = b.txs[j];
            if (t.sender=="COINBASE" || !validAddress(t.sender) || !validAddress(t.recipient)) return false;
            if (t.amount<=0 || t.amount>MAX_SUPPLY || t.nonce<0) return false;
            if (t.fee<MIN_FEE || t.fee>MAX_SUPPLY || t.amount + t.fee > MAX_SUPPLY) return false;
            // cek murah (nonce/saldo) sebelum ECDSA mahal: anti amplifikasi DoS
            if (t.nonce != nonces[t.sender]) return false;
            if (bal[t.sender] < t.amount + t.fee) return false;
            if (!verifyTx(t)) return false;
            bal[t.sender] -= t.amount + t.fee; bal[t.recipient]+=t.amount; nonces[t.sender]++;
        }
        immature.emplace_back((long long)i + COINBASE_MATURITY, b.txs[0].recipient, b.txs[0].amount);
    }
    return true;
}
static unsigned __int128 chainWork(const vector<Block>& blocks){
    unsigned __int128 w=0;
    for(auto&b:blocks){
        if (b.difficulty < 3 || b.difficulty > 8) return 0;  // klaim difficulty liar bukan work
        unsigned __int128 x=1; for(int i=0;i<b.difficulty;i++) x*=16; w+=x;
    }
    return w;
}
static bool blockPowValid(const Block& b) {
    return b.difficulty >= 3 && b.difficulty <= 8 && !b.txs.empty() && b.txs.size() <= 100
        && isHex(b.prevHash,64) && isHex(b.merkle,64) && isHex(b.hash,64)
        && b.canonicalSize() <= MAX_BLOCK_BYTES
        && b.merkle == merkleRoot(b.txs) && b.computeHash() == b.hash
        && b.hash.rfind(string(b.difficulty, '0'), 0) == 0;
}

// ---- JSON minimal (parser + serializer, kompatibel Python) ----
struct Json {
    enum Type{NUL,BOOL,NUM,STR,ARR,OBJ} type=NUL;
    bool b=false; long long n=0; string s;
    vector<Json> a; map<string,Json> o;
    static Json str(const string& v){Json j;j.type=STR;j.s=v;return j;}
    static Json num(long long v){Json j;j.type=NUM;j.n=v;return j;}
    static Json boolean(bool v){Json j;j.type=BOOL;j.b=v;return j;}
    const Json* get(const string& k) const { auto it=o.find(k); return it==o.end()?nullptr:&it->second; }
    string dump() const {
        ostringstream out;
        if(type==NUL) out<<"null";
        else if(type==BOOL) out<<(b?"true":"false");
        else if(type==NUM) out<<n;
        else if(type==STR){ out<<'"'<<Tx::esc(s)<<'"'; }
        else if(type==ARR){ out<<'['; for(size_t i=0;i<a.size();i++) out<<(i?",":"")<<a[i].dump(); out<<']'; }
        else { out<<'{'; bool f=true; for(auto&kv:o){ out<<(f?"":",")<<Json::str(kv.first).dump()<<": "<<kv.second.dump(); f=false; } out<<'}'; }
        return out.str();
    }
};
struct JsonParser {
    string s; size_t i=0;
    void ws(){ while(i<s.size() && (s[i]==' '||s[i]=='\t'||s[i]=='\n'||s[i]=='\r')) i++; }
    bool parse(Json& out){ return parseDepth(out, 0); }
    bool parseDepth(Json& out, int depth){
        if(depth>32) return false;  // anti stack-overflow nesting
        ws(); if(i>=s.size()) return false;
        char c=s[i];
        if(c=='{'){ i++; out.type=Json::OBJ; ws();
            if(i<s.size()&&s[i]=='}'){i++;return true;}
            while(true){ Json k; if(!parseDepth(k,depth+1)||k.type!=Json::STR) return false; ws();
                if(i>=s.size()||s[i]!=':') return false;
                i++; Json v; if(!parseDepth(v,depth+1)) return false;
                if(out.o.count(k.s)) return false;  // duplicate key ditolak
                out.o[k.s]=v; ws(); if(i<s.size()&&s[i]==','){i++;continue;}
                if(i<s.size()&&s[i]=='}'){i++;return true;} return false; }
        }
        if(c=='['){ i++; out.type=Json::ARR; ws();
            if(i<s.size()&&s[i]==']'){i++;return true;}
            while(true){ Json v; if(!parseDepth(v,depth+1)) return false; out.a.push_back(v); ws();
                if(out.a.size()>100000) return false;
                if(i<s.size()&&s[i]==','){i++;continue;}
                if(i<s.size()&&s[i]==']'){i++;return true;} return false; }
        }
        if(c=='"'){ i++; out.type=Json::STR;
            while(i<s.size()&&s[i]!='"'){
                unsigned char ch=s[i];
                if(ch<0x20) return false;
                if(ch=='\\'){
                    if(i+1>=s.size()) return false;
                    char e=s[++i];
                    if(e=='"'||e=='\\'||e=='/') out.s+=e;
                    else if(e=='b') out.s+='\b';
                    else if(e=='f') out.s+='\f';
                    else if(e=='n') out.s+='\n';
                    else if(e=='r') out.s+='\r';
                    else if(e=='t') out.s+='\t';
                    else if(e=='u'){
                        if(i+4>=s.size()) return false;
                        string hex=s.substr(i+1,4);
                        if(!isHex(hex,4)) return false;
                        unsigned cp=(unsigned)stoul(hex,nullptr,16); i+=4;
                        if(cp>=0xD800&&cp<=0xDBFF){  // surrogate pair sah -> satu codepoint
                            if(i+6>=s.size()||s[i+1]!='\\'||s[i+2]!='u') return false;
                            string hex2=s.substr(i+3,4);
                            if(!isHex(hex2,4)) return false;
                            unsigned lo=(unsigned)stoul(hex2,nullptr,16);
                            if(lo<0xDC00||lo>0xDFFF) return false;
                            cp=0x10000+((cp-0xD800)<<10)+(lo-0xDC00); i+=6;
                        } else if(cp>=0xDC00&&cp<=0xDFFF) return false;  // lone surrogate ditolak
                        if(cp<0x80) out.s+=(char)cp;
                        else if(cp<0x800){ out.s+=(char)(0xC0|(cp>>6)); out.s+=(char)(0x80|(cp&63)); }
                        else if(cp<0x10000){ out.s+=(char)(0xE0|(cp>>12)); out.s+=(char)(0x80|((cp>>6)&63)); out.s+=(char)(0x80|(cp&63)); }
                        else { out.s+=(char)(0xF0|(cp>>18)); out.s+=(char)(0x80|((cp>>12)&63)); out.s+=(char)(0x80|((cp>>6)&63)); out.s+=(char)(0x80|(cp&63)); }
                    } else return false;
                    i++;
                } else if(ch>=0x80){
                    // UTF-8 ketat persis Python: tolak overlong, surrogate, >U+10FFFF
                    int need = (ch>=0xF0&&ch<=0xF4)?3:(ch>=0xE0)?2:(ch>=0xC2)?1:-1;
                    if(need<0 || i+need>=s.size()) return false;
                    unsigned cp = need==3?(ch&7):need==2?(ch&15):(ch&31);
                    for(int k=1;k<=need;k++){
                        unsigned char cc=(unsigned char)s[i+k];
                        if((cc&0xC0)!=0x80) return false;
                        cp=(cp<<6)|(cc&63);
                    }
                    unsigned mincp = need==3?0x10000:need==2?0x800:0x80;
                    if(cp<mincp||cp>0x10FFFF||(cp>=0xD800&&cp<=0xDFFF)) return false;
                    out.s+=s.substr(i,need+1); i+=need+1;
                } else out.s+=s[i++];
                if(out.s.size()>1024*1024) return false;
            }
            if(i>=s.size()) return false;
            i++; return true;
        }
        if(s.compare(i,4,"true")==0){i+=4;out=Json::boolean(true);return true;}
        if(s.compare(i,5,"false")==0){i+=5;out=Json::boolean(false);return true;}
        if(s.compare(i,4,"null")==0){i+=4;out.type=Json::NUL;return true;}
        // angka: hanya integer desimal ketat (float/eksponen ditolak, anti beda konsensus)
        size_t start=i; if(i<s.size()&&s[i]=='-') i++;
        if(i>=s.size()||!isdigit((unsigned char)s[i])) return false;
        if(s[i]=='0') i++;
        else while(i<s.size()&&isdigit((unsigned char)s[i])) i++;
        if(i<s.size()&&(s[i]=='.'||s[i]=='e'||s[i]=='E')) return false;
        long long v;
        if(!parseLL(s.substr(start,i-start),v)) return false;
        out=Json::num(v); return true;
    }
};
static bool parseJson(const string& s, Json& out){
    out = Json();  // objek bekas tidak boleh memicu duplicate-key palsu
    if(s.size()>10*1024*1024) return false;
    JsonParser p{s,0};
    if(!p.parse(out)) return false;
    p.ws(); return p.i==s.size();  // tolak sampah sesudah JSON
}
static Json txToJson(const Tx& t){
    Json j; j.type=Json::OBJ;
    j.o["sender"]=Json::str(t.sender); j.o["recipient"]=Json::str(t.recipient);
    j.o["amount"]=Json::num(t.amount);
    if (t.sender != "COINBASE") j.o["fee"]=Json::num(t.fee);
    j.o["nonce"]=Json::num(t.nonce);
    j.o["pubkey"]=Json::str(t.pubkey);
    Json sig; sig.type=Json::ARR; for(auto&x:t.sig) sig.a.push_back(Json::str(x));
    j.o["sig"]=sig; j.o["txid"]=Json::str(t.txid());
    return j;
}
static bool txFromJson(const Json& j, Tx& t){
    if(j.type!=Json::OBJ) return false;
    auto *se=j.get("sender"),*re=j.get("recipient"),*am=j.get("amount"),*fe=j.get("fee"),*no=j.get("nonce"),
         *pk=j.get("pubkey"),*sg=j.get("sig"),*id=j.get("txid");
    if(!se||se->type!=Json::STR) return false;
    bool isCoinbase = se->s == "COINBASE";
    // coinbase 7 kunci tanpa fee (genesis identik); tx biasa 8 kunci ber-fee.
    // fee float/bool sudah ditolak parser JSON (hanya integer ketat).
    if(j.o.size() != (isCoinbase ? 7u : 8u)) return false;
    if(!re||!am||!no||!pk||!sg||!id) return false;
    if(!isCoinbase && (!fe || fe->type!=Json::NUM)) return false;
    if(isCoinbase && fe) return false;
    if(re->type!=Json::STR||pk->type!=Json::STR||id->type!=Json::STR) return false;
    if(am->type!=Json::NUM||no->type!=Json::NUM||sg->type!=Json::ARR) return false;
    if(se->s.size()>40||re->s.size()>40||pk->s.size()>66||sg->a.size()>2) return false;
    t.sender=se->s; t.recipient=re->s; t.amount=am->n; t.fee=isCoinbase?0:fe->n;
    t.nonce=no->n; t.pubkey=pk->s; t.sig.clear();
    for(auto&x:sg->a){ if(x.type!=Json::STR||x.s.size()!=64) return false; t.sig.push_back(x.s); }
    if(!isHex(id->s,64) || id->s!=t.txid()) return false;
    return true;
}
static Json blockToJson(const Block& b){
    Json j; j.type=Json::OBJ;
    j.o["index"]=Json::num(b.index); j.o["timestamp"]=Json::num(b.timestamp);
    j.o["prev_hash"]=Json::str(b.prevHash); j.o["merkle_root"]=Json::str(b.merkle);
    j.o["nonce"]=Json::num(b.nonce); j.o["difficulty"]=Json::num(b.difficulty);
    j.o["hash"]=Json::str(b.hash);
    Json txs; txs.type=Json::ARR; for(auto&t:b.txs) txs.a.push_back(txToJson(t));
    j.o["txs"]=txs; return j;
}
static bool blockFromJson(const Json& j, Block& b){
    if(j.type!=Json::OBJ || j.o.size()!=8) return false;
    auto *ix=j.get("index"),*ts=j.get("timestamp"),*ph=j.get("prev_hash"),*mr=j.get("merkle_root"),
         *no=j.get("nonce"),*df=j.get("difficulty"),*ha=j.get("hash"),*tx=j.get("txs");
    if(!ix||!ts||!ph||!mr||!no||!df||!ha||!tx) return false;
    if(ix->type!=Json::NUM||ts->type!=Json::NUM||no->type!=Json::NUM||df->type!=Json::NUM) return false;
    if(ph->type!=Json::STR||mr->type!=Json::STR||ha->type!=Json::STR||tx->type!=Json::ARR) return false;
    if(df->n<3||df->n>8||ix->n<0||no->n<0||tx->a.empty()||tx->a.size()>100) return false;
    if(!isHex(ph->s,64)||!isHex(mr->s,64)||!isHex(ha->s,64)) return false;
    b.index=ix->n;b.timestamp=ts->n;b.prevHash=ph->s;b.merkle=mr->s;b.nonce=no->n;
    b.difficulty=(int)df->n;b.hash=ha->s;b.txs.clear();
    for(auto&tj:tx->a){ Tx t; if(!txFromJson(tj,t)) return false; b.txs.push_back(t); }
    return true;
}
static Json chainToJson(const vector<Block>& blocks){
    Json arr; arr.type=Json::ARR; for(auto&b:blocks) arr.a.push_back(blockToJson(b)); return arr;
}
static bool chainFromJson(const Json& j, vector<Block>& blocks){
    if(j.type!=Json::ARR || j.a.empty() || j.a.size()>1000000) return false;
    blocks.clear();
    for(auto&bj:j.a){ Block b; if(!blockFromJson(bj,b)) return false; blocks.push_back(b); }
    return true;
}
// ---- state node bersama (P2P 8334 + API HTTP 8333 localhost) ----
static mutex g_mu;
static vector<Block> g_chain;
static vector<Tx> g_mempool;
static map<string, long long> g_mempoolSeen;  // txid -> waktu pertama terlihat
static FileStamp g_chainStamp, g_mempoolStamp;
static map<string, Block> g_orphans;          // hash -> blok induk belum dikenal
static deque<string> g_orphanOrder;
static atomic<int> g_myP2pPort{8334};
enum TxResult { TX_OK, TX_REJECT, TX_SIG };
static void broadcastTx(const Tx& tx, const string& excludeEndpoint);
static void broadcastBlock(const Block& b, const string& excludeEndpoint);
static bool replaceChainLocked(const vector<Block>& cand);
static void tryOrphansLocked(const string& excludeEndpoint);

// State pending: saldo matang di blok berikutnya + efek mempool berurutan
static void pendingState(map<string,long long>& bal, map<string,long long>& nonces) {
    bal = spendableBalances(g_chain, g_chain.back().index + 1);
    nonces.clear();
    for (auto& b : g_chain) for (auto& t : b.txs)
        if (t.sender != "COINBASE") nonces[t.sender] = t.nonce + 1;
    for (auto& t : g_mempool) {
        bal[t.sender] -= t.amount + t.fee; bal[t.recipient] += t.amount;
        nonces[t.sender] = t.nonce + 1;
    }
}
// Cek tx terhadap state; cek murah (skema/nonce/saldo) sebelum ECDSA mahal
static TxResult checkTxState(const Tx& tx, map<string,long long>& bal,
                             map<string,long long>& nonces) {
    if (tx.sender == "COINBASE" || !validAddress(tx.sender) || !validAddress(tx.recipient))
        return TX_REJECT;
    if (tx.amount <= 0 || tx.amount > MAX_SUPPLY || tx.nonce < 0) return TX_REJECT;
    if (tx.fee < MIN_FEE || tx.fee > MAX_SUPPLY || tx.amount + tx.fee > MAX_SUPPLY)
        return TX_REJECT;
    if (tx.nonce != nonces[tx.sender] || bal[tx.sender] < tx.amount + tx.fee) return TX_REJECT;
    if (!verifyTx(tx)) return TX_SIG;
    return TX_OK;
}
static void pruneExpiredLocked() {
    long long now = time(nullptr);
    vector<Tx> keep; bool changed = false;
    for (auto& t : g_mempool) {
        auto it = g_mempoolSeen.find(t.txid());
        long long seen = it == g_mempoolSeen.end() ? now : it->second;
        if (now - seen <= MEMPOOL_EXPIRY_SECONDS) keep.push_back(t);
        else { changed = true; g_mempoolSeen.erase(t.txid()); }
    }
    if (changed) {
        g_mempool = keep;
        writeMempoolFile(g_mempool);
        g_mempoolStamp = stampOf(mempoolPath());
    }
}
// Buang tx mempool yang jadi invalid (termasuk/sesudah reorg), tulis ulang file
static void pruneMempoolLocked() {
    set<string> included;
    for (auto& b : g_chain) for (auto& t : b.txs) included.insert(t.txid());
    map<string,long long> bal, nonces;
    bal = spendableBalances(g_chain, g_chain.back().index + 1);
    for (auto& b : g_chain) for (auto& t : b.txs)
        if (t.sender != "COINBASE") nonces[t.sender] = t.nonce + 1;
    vector<Tx> keep;
    for (auto& t : g_mempool) {
        if (included.count(t.txid())) { g_mempoolSeen.erase(t.txid()); continue; }
        if (checkTxState(t, bal, nonces) == TX_OK) {
            keep.push_back(t);
            bal[t.sender] -= t.amount + t.fee; bal[t.recipient] += t.amount;
            nonces[t.sender] = t.nonce + 1;
        } else g_mempoolSeen.erase(t.txid());
    }
    g_mempool = keep;
    writeMempoolFile(g_mempool);
    g_mempoolStamp = stampOf(mempoolPath());
}
static bool replaceChainLocked(const vector<Block>& cand) {
    if (cand.empty() || cand.size() > 1000000) return false;
    // Prefix bersama dari isi PERSIS sama, bukan cuma hash (hash tidak
    // mencakup sig: prefix ber-hash sama tapi sig dirusak tidak dipercaya)
    size_t common = 0;
    while (common < g_chain.size() && common < cand.size()
           && g_chain[common] == cand[common]) common++;
    if (g_chain.size() - common > 100) return false;  // reorg terlalu dalam
    if (chainWork(cand) <= chainWork(g_chain)) return false;  // fork choice: work terbesar
    if (!validateChain(cand, common)) return false;
    FileLock lock;
    g_chain = cand;
    saveChain(g_chain);
    g_chainStamp = stampOf(chainPath());
    pruneMempoolLocked();  // rollback nonce/saldo/maturity: tx basi dibuang
    return true;
}
static TxResult addTxReasonLocked(const Tx& tx, bool persist = true,
                                  bool applyFeePolicy = true) {
    pruneExpiredLocked();
    if (g_mempool.size() >= 1000) return TX_REJECT;
    int mine = 0;
    for (auto& t : g_mempool) {
        if (t.txid() == tx.txid()) return TX_REJECT;  // replay/duplikat
        if (t.sender == tx.sender) mine++;
    }
    if (mine >= 25) return TX_REJECT;  // kebijakan anti-spam per pengirim
    // kebijakan fee: di bawah tier keramaian = penolakan biasa (bukan strike)
    if (applyFeePolicy && tx.fee >= MIN_FEE
        && tx.fee < recommendedFee((long long)g_mempool.size())) return TX_REJECT;
    map<string,long long> bal, nonces;
    pendingState(bal, nonces);
    TxResult r = checkTxState(tx, bal, nonces);
    if (r != TX_OK) return r;
    g_mempool.push_back(tx);
    g_mempoolSeen[tx.txid()] = time(nullptr);
    if (persist) {
        appendMempoolFile(tx);
        g_mempoolStamp = stampOf(mempoolPath());
    }
    return TX_OK;
}
static bool addTxLocked(const Tx& tx) { return addTxReasonLocked(tx) == TX_OK; }
// Ambil rantai+mempool terbaru dari disk bila proses lain (miner/send)
// mengubahnya; file korup/lebih ringan tidak menimpa state di memori.
static void reloadLocked() {
    if (stampOf(chainPath()) == g_chainStamp
        && stampOf(mempoolPath()) == g_mempoolStamp) return;
    FileLock lock;
    bool adopted = false;
    if (stampOf(chainPath()) != g_chainStamp) {
        vector<Block> disk;
        LoadStatus st = loadChainFile(disk);
        g_chainStamp = stampOf(chainPath());
        if (st == LOAD_OK) {
            size_t common = 0;
            while (common < g_chain.size() && common < disk.size()
                   && g_chain[common] == disk[common]) common++;
            if (chainWork(disk) >= chainWork(g_chain) && validateChain(disk, common)
                && (disk.back().hash != g_chain.back().hash || disk.size() != g_chain.size())) {
                g_chain = disk; adopted = true;
            }
        }
    }
    if (adopted) pruneMempoolLocked();
    if (stampOf(mempoolPath()) != g_mempoolStamp) {
        for (auto& t : readMempoolFile()) addTxReasonLocked(t, false, false);
        pruneMempoolLocked();
    }
}
static bool sendAll(int fd, const string& data) {
    size_t off = 0;
    while (off < data.size()) {
        ssize_t n = send(fd, data.data() + off, data.size() - off, MSG_NOSIGNAL);
        if (n <= 0) return false;
        off += (size_t)n;
    }
    return true;
}
static const size_t MAX_MSG = 10 * 1024 * 1024;
static mutex g_rate_mu;
static map<string, pair<long long,int>> g_rate;
static bool rateOk(const string& ip, int limit, int cost = 1,
                   const string& bucket = "") {
    // bucket terpisah per jenis permintaan (sama Python): polling GET
    // tidak boleh menghabiskan jatah POST, dan sinkron get_blocks
    // ber-batch tidak boleh kena batas pesan P2P umum.
    lock_guard<mutex> lock(g_rate_mu);
    long long now = time(nullptr);
    if (g_rate.size() > 10000) g_rate.clear();
    auto& e = g_rate[ip + "|" + bucket];
    if (now - e.first >= 60) e = {now, 0};
    e.second += cost;
    return e.second <= limit;
}
// P2P 8334 terpisah dari API HTTP 8333 (localhost belakang Caddy), gaya Bitcoin
static const char* NETWORK_MAGIC = "CTAHIL";
static const long long PROTOCOL_VERSION = 1;
static mutex g_ban_mu;
static map<string, pair<int,long long>> g_bans;  // ip -> (strikes, ban_until)
static map<string,int> g_conn_per_ip;
static set<string> g_peers;  // "host:port" peer langsung yang dikenal
static set<string> g_relayed;
static deque<string> g_relayedOrder;
static bool isBanned(const string& ip) {
    lock_guard<mutex> lock(g_ban_mu);
    auto it = g_bans.find(ip);
    return it != g_bans.end() && time(nullptr) < it->second.second;
}
static void strikePeer(const string& ip) {
    lock_guard<mutex> lock(g_ban_mu);
    if (g_bans.size() > 10000) g_bans.clear();
    auto& e = g_bans[ip];
    if (++e.first >= 3) { e.second = time(nullptr) + 600; e.first = 0; }
}
// Cap peer dikenal + diversitas /24 (anti eclipse); hanya peer langsung,
// alamat gossip tidak otomatis disambungi (anti SSRF ke jaringan lokal)
static bool addPeer(const string& host, long long port) {
    if (host.empty() || host.size() > 64 || port < 1 || port > 65535) return false;
    for (char c : host) if (!(isalnum((unsigned char)c) || c == '.' || c == '-' || c == '_'))
        return false;
    string ep = host + ":" + to_string(port);
    lock_guard<mutex> lock(g_ban_mu);
    if (g_peers.count(ep)) return true;
    if (g_peers.size() >= 256) return false;
    size_t dots = count(host.begin(), host.end(), '.');
    if (dots == 3) {
        string prefix = host.substr(0, host.rfind('.'));
        int same = 0;
        for (auto& x : g_peers) {
            string h = x.substr(0, x.rfind(':'));
            if (count(h.begin(), h.end(), '.') == 3
                && h.substr(0, h.rfind('.')) == prefix) same++;
        }
        if (same >= 8) return false;
    }
    g_peers.insert(ep);
    return true;
}
static Json versionMsg(int myPort) {
    Json m; m.type = Json::OBJ;
    lock_guard<mutex> lock(g_mu);
    reloadLocked();
    m.o["type"] = Json::str("version"); m.o["magic"] = Json::str(NETWORK_MAGIC);
    m.o["version"] = Json::num(PROTOCOL_VERSION);
    m.o["height"] = Json::num(g_chain.back().index);
    m.o["tip"] = Json::str(g_chain.back().hash);
    m.o["port"] = Json::num(myPort);
    Json caps; caps.type = Json::ARR;
    caps.a = {Json::str("range"), Json::str("peers"), Json::str("orphan")};
    m.o["caps"] = caps;
    return m;
}
static bool validVersion(const Json& m) {
    auto *t = m.get("type"), *mg = m.get("magic"), *v = m.get("version"),
         *h = m.get("height"), *tip = m.get("tip");
    return t && t->type == Json::STR && t->s == "version"
        && mg && mg->type == Json::STR && mg->s == NETWORK_MAGIC
        && v && v->type == Json::NUM && v->n >= 1
        && h && h->type == Json::NUM && h->n >= 0
        && tip && tip->type == Json::STR && isHex(tip->s, 64);
}
enum MsgStatus { CT_MSG_OK, CT_MSG_EOF, CT_MSG_BAD };
// Deadline absolut per pesan (anti slowloris drip 1 byte/detik):
// timeout per-recv saja tidak cukup karena tiap byte me-reset timer.
static MsgStatus readLineMsgStatus(int fd, string& buf, Json& out,
                                   int deadlineSec = 10) {
    auto end = chrono::steady_clock::now() + chrono::seconds(deadlineSec);
    while (buf.find('\n') == string::npos) {
        if (buf.size() > MAX_MSG) return CT_MSG_BAD;
        auto remain = chrono::duration_cast<chrono::milliseconds>(
            end - chrono::steady_clock::now()).count();
        if (remain <= 0) return CT_MSG_EOF;  // deadline lewat: putus
        timeval tv{(time_t)(remain / 1000), (suseconds_t)((remain % 1000) * 1000)};
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
        char tmp[65536]; ssize_t n = recv(fd, tmp, sizeof(tmp), 0);
        if (n <= 0) return CT_MSG_EOF;
        buf.append(tmp, n);
    }
    size_t pos = buf.find('\n');
    string line = buf.substr(0, pos); buf.erase(0, pos + 1);
    if (line.size() > MAX_MSG) return CT_MSG_BAD;
    out = Json();  // reset: parser menolak duplicate key pada objek bekas
    return (parseJson(line, out) && out.type == Json::OBJ) ? CT_MSG_OK : CT_MSG_BAD;
}
static bool readLineMsg(int fd, string& buf, Json& out, int deadlineSec = 10) {
    return readLineMsgStatus(fd, buf, out, deadlineSec) == CT_MSG_OK;
}
static bool seenRelay(const string& key) {
    lock_guard<mutex> lock(g_ban_mu);
    if (g_relayed.count(key)) return true;
    g_relayed.insert(key); g_relayedOrder.push_back(key);
    while (g_relayedOrder.size() > 10000) {
        g_relayed.erase(g_relayedOrder.front()); g_relayedOrder.pop_front();
    }
    return false;
}
static void broadcastMsg(const string& line, const string& excludeEndpoint) {
    vector<string> peers;
    { lock_guard<mutex> lock(g_ban_mu); peers.assign(g_peers.begin(), g_peers.end()); }
    // fanout terbatas + acak (sama Python _relay_peers): menyambung 256
    // peer berurutan per tx/blok adalah amplifikasi + stall oleh blackhole
    peers.erase(remove(peers.begin(), peers.end(), excludeEndpoint), peers.end());
    if (peers.empty()) return;
    static thread_local mt19937 rng{random_device{}()};
    shuffle(peers.begin(), peers.end(), rng);
    if (peers.size() > 8) peers.resize(8);
    thread([peers, line, excludeEndpoint] {
        for (auto& ep : peers) {
            if (ep == excludeEndpoint) continue;
            size_t c = ep.rfind(':');
            string host = ep.substr(0, c), port = ep.substr(c + 1);
            addrinfo hints{}, *res = nullptr; hints.ai_socktype = SOCK_STREAM;
            if (getaddrinfo(host.c_str(), port.c_str(), &hints, &res) != 0) continue;
            int fd = ::socket(res->ai_family, res->ai_socktype, res->ai_protocol);
            if (fd >= 0) {
                timeval tv{5, 0};
                setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
                setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
                if (::connect(fd, res->ai_addr, res->ai_addrlen) == 0
                    && sendAll(fd, versionMsg(g_myP2pPort).dump() + "\n")) {
                    string buf; Json m;
                    if (readLineMsg(fd, buf, m) && validVersion(m)
                        && readLineMsg(fd, buf, m)) {
                        auto* at = m.get("type"); auto* am = m.get("magic");
                        if (at && at->s == "verack" && am && am->s == NETWORK_MAGIC)
                            sendAll(fd, line + "\n");
                    }
                }
                close(fd);
            }
            freeaddrinfo(res);
        }
    }).detach();
}
static void broadcastTx(const Tx& tx, const string& excludeEndpoint) {
    if (seenRelay("tx:" + tx.txid())) return;
    Json m; m.type = Json::OBJ;
    m.o["type"] = Json::str("tx"); m.o["tx"] = txToJson(tx);
    broadcastMsg(m.dump(), excludeEndpoint);
}
static void broadcastBlock(const Block& b, const string& excludeEndpoint) {
    if (seenRelay("block:" + b.hash)) return;
    Json m; m.type = Json::OBJ;
    m.o["type"] = Json::str("block"); m.o["block"] = blockToJson(b);
    broadcastMsg(m.dump(), excludeEndpoint);
}
static void tryOrphansLocked(const string& excludeEndpoint) {
    bool progress = true;
    while (progress) {
        progress = false;
        for (auto it = g_orphans.begin(); it != g_orphans.end();) {
            Block b = it->second;
            bool known = false;
            for (auto& x : g_chain) if (x.hash == b.hash) known = true;
            if (known) { it = g_orphans.erase(it); continue; }
            if (b.prevHash == g_chain.back().hash) {
                vector<Block> cand = g_chain; cand.push_back(b);
                if (replaceChainLocked(cand)) {
                    it = g_orphans.erase(it);
                    broadcastBlock(b, excludeEndpoint);
                    progress = true;
                    continue;
                }
            }
            ++it;
        }
    }
}
static void storeOrphanLocked(const Block& b) {
    if (g_orphans.count(b.hash)) return;
    while (g_orphans.size() >= 64 && !g_orphanOrder.empty()) {
        g_orphans.erase(g_orphanOrder.front());
        g_orphanOrder.pop_front();
    }
    g_orphans[b.hash] = b;
    g_orphanOrder.push_back(b.hash);
}
static void handleP2P(int fd, const string& peerIp, int myPort) {
    timeval tv{10, 0}; setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
    string buf; Json msg;
    if (!readLineMsg(fd, buf, msg) || !validVersion(msg)) {
        strikePeer(peerIp); close(fd); return;
    }
    string endpoint = peerIp;
    auto* pp = msg.get("port");
    if (pp && pp->type == Json::NUM && addPeer(peerIp, pp->n))
        endpoint = peerIp + ":" + to_string(pp->n);
    sendAll(fd, versionMsg(myPort).dump() + "\n");
    Json ack; ack.type = Json::OBJ;
    ack.o["type"] = Json::str("verack"); ack.o["magic"] = Json::str(NETWORK_MAGIC);
    sendAll(fd, ack.dump() + "\n");
    while (true) {
        // deadline absolut 60 dtk per pesan P2P (handshake di atas 10 dtk)
        MsgStatus ms = readLineMsgStatus(fd, buf, msg, 60);
        if (ms == CT_MSG_EOF) break;
        if (ms == CT_MSG_BAD) { strikePeer(peerIp); break; }  // payload rusak = misbehavior
        auto* type = msg.get("type");
        string t = (type && type->type == Json::STR) ? type->s : "";
        // biaya rate sama Python: get_blocks bucket sinkron sendiri
        // (rantai >12 ribu blok butuh >60 batch/menit), pesan mahal
        // (chain/mempool besar) membayar lebih dari ping/tx biasa.
        bool rate;
        if (t == "get_blocks") rate = rateOk(peerIp, 600, 1, "p2p-sync");
        else if (t == "get_chain" || t == "chain")
            rate = rateOk(peerIp, 60, 10, "p2p");
        else if (t == "get_mempool" || t == "get_peers")
            rate = rateOk(peerIp, 60, 5, "p2p");
        else if (t == "mempool") {
            auto* txs = msg.get("txs");
            int cost = 1 + (txs && txs->type == Json::ARR
                                ? (int)txs->a.size() / 100 : 10);
            rate = rateOk(peerIp, 60, cost, "p2p");
        } else rate = rateOk(peerIp, 60, 1, "p2p");
        if (!rate) {
            strikePeer(peerIp); break;
        }
        bool ok = true; string reply;
        if (t == "ping") {
            Json r; r.type = Json::OBJ; r.o["type"] = Json::str("pong");
            reply = r.dump();
        } else if (t == "get_blocks") {
            auto *from = msg.get("from"), *count = msg.get("count");
            if (!from || !count || from->type != Json::NUM || count->type != Json::NUM
                || from->n < 0 || count->n < 1 || count->n > 200) ok = false;
            else {
                lock_guard<mutex> lock(g_mu); reloadLocked();
                Json r; r.type = Json::OBJ;
                r.o["type"] = Json::str("blocks"); r.o["from"] = Json::num(from->n);
                Json arr; arr.type = Json::ARR;
                for (long long i = from->n;
                     i < (long long)g_chain.size() && i < from->n + count->n; i++)
                    arr.a.push_back(blockToJson(g_chain[(size_t)i]));
                r.o["blocks"] = arr;
                r.o["height"] = Json::num(g_chain.back().index);
                reply = r.dump();
            }
        } else if (t == "get_chain" || t == "get_mempool" || t == "get_peers") {
            Json r; r.type = Json::OBJ;
            if (t == "get_peers") {
                lock_guard<mutex> lock(g_ban_mu);
                r.o["type"] = Json::str("peers"); Json arr; arr.type = Json::ARR;
                for (auto& x : g_peers) arr.a.push_back(Json::str(x));
                r.o["peers"] = arr;
            } else {
                lock_guard<mutex> lock(g_mu); reloadLocked();
                if (t == "get_chain") {
                    r.o["type"] = Json::str("chain");
                    r.o["blocks"] = chainToJson(g_chain);
                } else {
                    r.o["type"] = Json::str("mempool"); Json arr; arr.type = Json::ARR;
                    for (auto& tx : g_mempool) arr.a.push_back(txToJson(tx));
                    r.o["txs"] = arr;
                }
            }
            reply = r.dump();
        } else if (t == "chain") {
            auto* bl = msg.get("blocks");
            if (!bl || bl->type != Json::ARR) ok = false;
            else {
                vector<Block> cand;
                lock_guard<mutex> lock(g_mu); reloadLocked();
                if (chainFromJson(*bl, cand) && replaceChainLocked(cand)) {
                    cout << "[P2P] Rantai diperbarui ke tinggi "
                         << g_chain.back().index << "\n" << flush;
                    broadcastBlock(g_chain.back(), endpoint);
                    tryOrphansLocked(endpoint);
                }
            }
        } else if (t == "mempool") {
            auto* txs = msg.get("txs");
            if (!txs || txs->type != Json::ARR || txs->a.size() > 1000) ok = false;
            else {
                lock_guard<mutex> lock(g_mu); reloadLocked();
                int bad = 0;
                for (auto& tj : txs->a) {
                    Tx tx;
                    if (!txFromJson(tj, tx)) { if (++bad > 5) { ok = false; break; } continue; }
                    TxResult r = addTxReasonLocked(tx);
                    if (r == TX_OK) broadcastTx(tx, endpoint);
                    else if (r == TX_SIG && ++bad > 5) { ok = false; break; }
                }
            }
        } else if (t == "tx") {
            Tx tx; auto* tj = msg.get("tx");
            if (!tj || !txFromJson(*tj, tx)) ok = false;
            else {
                lock_guard<mutex> lock(g_mu); reloadLocked();
                TxResult r = addTxReasonLocked(tx);
                if (r == TX_OK) broadcastTx(tx, endpoint);
                else if (r == TX_SIG) ok = false;  // sig rusak = misbehavior
            }
        } else if (t == "block") {
            Block b; auto* bj = msg.get("block");
            if (!bj || !blockFromJson(*bj, b)) ok = false;
            else {
                lock_guard<mutex> lock(g_mu); reloadLocked();
                bool known = false, parentKnown = false;
                for (auto& x : g_chain) {
                    if (x.hash == b.hash) known = true;
                    if (x.hash == b.prevHash) parentKnown = true;
                }
                if (known) { /* sudah punya */ }
                else if (b.prevHash != g_chain.back().hash) {
                    if (!blockPowValid(b)) ok = false;
                    else if (!parentKnown) storeOrphanLocked(b);
                } else {
                    vector<Block> cand = g_chain; cand.push_back(b);
                    if (replaceChainLocked(cand)) {
                        broadcastBlock(b, endpoint);
                        tryOrphansLocked(endpoint);
                    } else if (!blockPowValid(b)) ok = false;
                }
            }
        } else ok = false;  // tipe pesan asing
        if (!reply.empty()) sendAll(fd, reply + "\n");
        if (!ok) { strikePeer(peerIp); break; }
    }
    close(fd);
}
// CORS terbatas sama api.py: origin resmi + lokal; "null" = wallet desktop file://
static bool corsAllowed(const string& origin) {
    static const set<string> allowed = {"https://node.zqx4u.biz.id",
        "https://zqx4u.biz.id", "https://www.zqx4u.biz.id", "null"};
    if (allowed.count(origin)) return true;
    for (const char* scheme : {"http://", "https://"})
        for (const char* host : {"localhost", "127.0.0.1"}) {
            string prefix = string(scheme) + host;
            if (origin.rfind(prefix, 0) != 0) continue;
            string rest = origin.substr(prefix.size());
            if (rest.empty()) return true;
            if (rest[0] == ':' && rest.size() > 1
                && rest.find_first_not_of("0123456789", 1) == string::npos)
                return true;
        }
    return false;
}
// Logo explorer tertanam (logo_png.h): explorer.html meminta
// /assets/ct-sycee.png; api.py dulu menyajikannya dari berkas, node C++
// harus menyajikannya sendiri agar ikon tidak pecah sesudah cutover.
static const string& logoPng() {
    static const string png = [] {
        string out; int val = 0, bits = -8;
        for (const char* p = LOGO_PNG_B64; *p; p++) {
            int v;
            if (*p >= 'A' && *p <= 'Z') v = *p - 'A';
            else if (*p >= 'a' && *p <= 'z') v = *p - 'a' + 26;
            else if (*p >= '0' && *p <= '9') v = *p - '0' + 52;
            else if (*p == '+') v = 62;
            else if (*p == '/') v = 63;
            else continue;  // '=' padding
            val = (val << 6) | v; bits += 6;
            if (bits >= 0) { out += (char)((val >> bits) & 0xFF); bits -= 8; }
        }
        return out;
    }();
    return png;
}
// Error HTTP JSON seragam; tidak pernah memantulkan input klien (method/header).
static void sendHttpJsonError(int fd, int code, const char* reason,
                              const string& extra = "") {
    string payload = "{\"ok\": false}";
    ostringstream out;
    out << "HTTP/1.1 " << code << " " << reason << "\r\n"
        << "Content-Type: application/json\r\n"
        << "X-Content-Type-Options: nosniff\r\n"
        << "Cache-Control: no-store\r\n" << extra
        << "Content-Length: " << payload.size()
        << "\r\nConnection: close\r\n\r\n" << payload;
    sendAll(fd, out.str());
}
static void handleConn(int fd, const string& peerIp) {
    // API HTTP saja (localhost belakang Caddy); JSON mentah tanpa handshake
    // tidak dilayani di port ini, P2P wajib lewat 8334 bermagic.
    timeval tv{10, 0}; setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
    // Deadline absolut 15 dtk untuk header+body (anti slowloris drip):
    // SO_RCVTIMEO per-recv saja me-reset tiap byte yang masuk.
    auto deadline = chrono::steady_clock::now() + chrono::seconds(15);
    string data; char buf[65536];
    size_t contentLen = 0, headerEnd = string::npos;
    map<string, string> headers;  // nama lowercase -> nilai (trim)
    map<string, int> headerCounts;
    while (data.size() <= MAX_MSG) {
        auto remain = chrono::duration_cast<chrono::milliseconds>(
            deadline - chrono::steady_clock::now()).count();
        if (remain <= 0) { close(fd); return; }  // slowloris diputus
        timeval rtv{(time_t)(remain / 1000),
                    (suseconds_t)((remain % 1000) * 1000)};
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &rtv, sizeof(rtv));
        ssize_t n = recv(fd, buf, sizeof(buf), 0);
        if (n <= 0) { close(fd); return; }
        data.append(buf, n);
        size_t hp = data.find("\r\n\r\n");
        if (hp == string::npos) {
            if (data.size() > 32 * 1024) {
                sendHttpJsonError(fd, 431, "Request Header Fields Too Large");
                close(fd); return;
            }
            continue;
        }
        if (headerEnd == string::npos) {
            if (hp > 32 * 1024) {
                sendHttpJsonError(fd, 431, "Request Header Fields Too Large");
                close(fd); return;
            }
            headerEnd = hp;
            // Validasi header ketat: NUL/kontrol, obs-fold, tanpa colon,
            // nama non-token, Host/Content-Length/Content-Type ganda,
            // Transfer-Encoding -> 400 (anti request smuggling).
            string block = data.substr(0, hp);
            bool bad = false;
            for (unsigned char c : block)
                if ((c < 0x20 && c != '\r' && c != '\n' && c != '\t')
                    || c == 0x7f) bad = true;
            map<string, int>& counts = headerCounts;
            size_t pos = block.find("\r\n");
            if (pos == string::npos) pos = block.size();
            while (!bad && pos < block.size()) {
                size_t eol = block.find("\r\n", pos + 2);
                if (eol == string::npos) eol = block.size();
                string line = block.substr(pos + 2, eol - pos - 2);
                pos = eol;
                if (line.empty()) continue;
                if (line[0] == ' ' || line[0] == '\t') { bad = true; break; }
                size_t colon = line.find(':');
                if (colon == string::npos || colon == 0) { bad = true; break; }
                string name = line.substr(0, colon);
                for (char& ch : name) {
                    unsigned char c = (unsigned char)ch;
                    if (!(isalnum(c) || strchr("!#$%&'*+-.^_`|~", c))) bad = true;
                    ch = (char)tolower(c);
                }
                if (bad) break;
                string v = line.substr(colon + 1);
                size_t b = v.find_first_not_of(" \t");
                size_t e = v.find_last_not_of(" \t");
                v = b == string::npos ? "" : v.substr(b, e - b + 1);
                // Origin ganda juga ditolak: tafsir ambigu antar-proxy
                // bisa menghasilkan header CORS dobel/berbeda di browser
                if (++counts[name] > 1 && (name == "host"
                        || name == "content-length"
                        || name == "content-type"
                        || name == "origin")) bad = true;
                if (!headers.count(name)) headers[name] = v;
            }
            if (bad || headers.count("transfer-encoding")) {
                sendHttpJsonError(fd, 400, "Bad Request");
                close(fd); return;
            }
            auto cl = headers.find("content-length");
            if (cl != headers.end()) {
                long long parsed;
                if (!parseLL(cl->second, parsed) || parsed < 0) {
                    sendHttpJsonError(fd, 400, "Bad Request");
                    close(fd); return;
                }
                if (parsed > 256 * 1024) {
                    sendHttpJsonError(fd, 413, "Payload Too Large");
                    close(fd); return;
                }
                contentLen = (size_t)parsed;
            }
        }
        if (data.size() >= headerEnd + 4 + contentLen) break;
    }
    if (headerEnd == string::npos || data.size() > MAX_MSG) { close(fd); return; }
    istringstream hs(data.substr(0, data.find("\r\n")));
    string method, path, proto, extra;
    hs >> method >> path >> proto >> extra;
    if (method.empty() || path.empty() || !extra.empty()
        || path[0] != '/' || (proto != "HTTP/1.1" && proto != "HTTP/1.0")) {
        sendHttpJsonError(fd, 400, "Bad Request");
        close(fd); return;
    }
    static const set<string> METHODS = {"GET", "POST", "OPTIONS", "HEAD"};
    if (!METHODS.count(method)) {
        // Method asing: 405 JSON + Allow, method tidak dipantulkan.
        sendHttpJsonError(fd, 405, "Method Not Allowed",
                          "Allow: GET, POST, OPTIONS, HEAD\r\n");
        close(fd); return;
    }
    path = path.substr(0, path.find('?'));  // query string diabaikan, sama Python
    if (method == "POST" && (path == "/tx" || path == "/block")) {
        string ct;
        auto it = headers.find("content-type");
        if (it != headers.end()) {
            ct = it->second;
            for (char& ch : ct) ch = (char)tolower((unsigned char)ch);
        }
        if (ct != "application/json"
            && ct.rfind("application/json;", 0) != 0) {
            sendHttpJsonError(fd, 415, "Unsupported Media Type");
            close(fd); return;
        }
    }
    string body = data.substr(headerEnd + 4, contentLen);
    // Origin dari peta header tervalidasi (ganda sudah ditolak 400 di
    // atas): tepat satu Access-Control-Allow-Origin yang diterbitkan.
    string origin;
    if (auto it = headers.find("origin"); it != headers.end()) origin = it->second;
    bool cors = corsAllowed(origin);
    // IP klien untuk rate limit: API hanya bind loopback di belakang
    // Caddy, jadi tanpa X-Forwarded-For semua pengguna internet berbagi
    // satu jatah 127.0.0.1. Sama api.py: hanya percaya XFF dari peer
    // loopback, ambil entri terakhir (yang ditambahkan proxy lokal),
    // wajib IP literal valid; header ganda diabaikan.
    string clientIp = peerIp;
    if ((peerIp == "127.0.0.1" || peerIp == "::1")
        && headerCounts["x-forwarded-for"] == 1) {
        string xff = headers["x-forwarded-for"];
        size_t comma = xff.rfind(',');
        string last = comma == string::npos ? xff : xff.substr(comma + 1);
        size_t b = last.find_first_not_of(" \t");
        size_t e = last.find_last_not_of(" \t");
        if (b != string::npos) {
            last = last.substr(b, e - b + 1);
            in_addr a4; in6_addr a6;
            if (inet_pton(AF_INET, last.c_str(), &a4) == 1
                || inet_pton(AF_INET6, last.c_str(), &a6) == 1)
                clientIp = last;
        }
    }
    bool isGet = method == "GET" || method == "HEAD";
    Json resp; resp.type = Json::OBJ; int code = 200;
    if (method == "OPTIONS") {
        // preflight CORS: header izin hanya untuk origin terdaftar
        ostringstream out;
        out << "HTTP/1.1 204 No Content\r\n";
        if (cors)
            out << "Access-Control-Allow-Origin: " << origin << "\r\n"
                << "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
                << "Access-Control-Allow-Headers: Content-Type\r\n"
                << "Access-Control-Max-Age: 600\r\nVary: Origin\r\n";
        out << "Content-Length: 0\r\nConnection: close\r\n\r\n";
        sendAll(fd, out.str());
        close(fd);
        return;
    }
    if (isGet && (path == "/assets/ct-sycee.png"
                             || path == "/favicon.ico")) {
        // Aset logo explorer (+ favicon tab): PNG tertanam di binary,
        // setara route api.py; tanpa ini browser menampilkan ikon pecah.
        ostringstream out;
        if (!rateOk(clientIp, 300, 1, "api-get")) {
            string payload = "{\"ok\":false}";
            out << "HTTP/1.1 429 Too Many Requests\r\n"
                << "Content-Type: application/json\r\n"
                << "X-Content-Type-Options: nosniff\r\n"
                << "Cache-Control: no-store\r\nContent-Length: "
                << payload.size() << "\r\nConnection: close\r\n\r\n" << payload;
        } else {
            const string& png = logoPng();
            out << "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\n"
                << "X-Content-Type-Options: nosniff\r\n";
            if (cors)
                out << "Access-Control-Allow-Origin: " << origin
                    << "\r\nVary: Origin\r\n";
            out << "Cache-Control: public, max-age=86400\r\nContent-Length: "
                << png.size() << "\r\nConnection: close\r\n\r\n"
                << (method == "HEAD" ? string("") : png);
        }
        sendAll(fd, out.str());
        close(fd);
        return;
    }
    // bucket terpisah sama api.py: /chain 120, GET lain 300, POST 60
    if (!rateOk(clientIp, method == "POST" ? 60 : path == "/chain" ? 120 : 300,
                1, method == "POST" ? "api-post"
                   : path == "/chain" ? "api-chain" : "api-get")) {
        resp.o["ok"] = Json::boolean(false); code = 429;
    } else {
        lock_guard<mutex> lock(g_mu);
        reloadLocked();
        if (isGet && path == "/chain") {
            resp.o["blocks"] = chainToJson(g_chain);
            resp.o["height"] = Json::num(g_chain.back().index);
        } else if (isGet && path.rfind("/balance/", 0) == 0) {
            string addr = path.substr(9);
            if (!validAddress(addr)) { resp.o["ok"] = Json::boolean(false); code = 400; }
            else {
                long long total = balances(g_chain)[addr];
                long long spendableChain =
                    spendableBalances(g_chain, g_chain.back().index + 1)[addr];
                long long spendable = spendableChain;
                for (auto& t : g_mempool) if (t.sender == addr) spendable -= t.amount + t.fee;
                resp.o["balance"] = Json::num(total);
                resp.o["spendable"] = Json::num(max(0LL, spendable));
                resp.o["immature"] = Json::num(max(0LL, total - spendableChain));
                resp.o["maturity_blocks"] = Json::num(COINBASE_MATURITY);
                resp.o["height"] = Json::num(g_chain.back().index);
            }
        } else if (isGet && path == "/fee") {
            resp.o["min_fee"] = Json::num(MIN_FEE);
            resp.o["recommended_fee"] =
                Json::num(recommendedFee((long long)g_mempool.size()));
            resp.o["mempool"] = Json::num((long long)g_mempool.size());
            Json tiers; tiers.type = Json::ARR;
            for (auto& tier : FEE_TIERS) {
                Json pair; pair.type = Json::ARR;
                pair.a = {Json::num(tier[0]), Json::num(tier[1])};
                tiers.a.push_back(pair);
            }
            resp.o["tiers"] = tiers;
        } else if (isGet && (path == "/" || path == "/explorer")) {
            resp.o["service"] = Json::str("ChineseTahil");
            resp.o["height"] = Json::num(g_chain.back().index);
        } else if (method == "POST" && path == "/tx") {
            Json j; Tx t;
            bool ok = parseJson(body, j) && txFromJson(j, t)
                && addTxReasonLocked(t) == TX_OK;
            if (ok) broadcastTx(t, "");
            resp.o["ok"] = Json::boolean(ok);
        } else if (method == "POST" && path == "/block") {
            Json j; Block b; bool ok = false;
            if (parseJson(body, j) && blockFromJson(j, b)) {
                vector<Block> cand = g_chain; cand.push_back(b);
                ok = replaceChainLocked(cand);
                if (ok) { broadcastBlock(b, ""); tryOrphansLocked(""); }
            }
            resp.o["ok"] = Json::boolean(ok);
            resp.o["height"] = Json::num(g_chain.back().index);
        } else if (!isGet && method != "POST") {
            resp.o["ok"] = Json::boolean(false); code = 405;
        } else { resp.o["ok"] = Json::boolean(false); code = 404; }
    }
    string payload = resp.dump();
    ostringstream out;
    out << "HTTP/1.1 " << code
        << (code == 200 ? " OK" : code == 400 ? " Bad Request"
            : code == 404 ? " Not Found" : code == 405 ? " Method Not Allowed"
            : " Too Many Requests")
        << "\r\nContent-Type: application/json\r\nX-Content-Type-Options: nosniff\r\n";
    if (cors)
        out << "Access-Control-Allow-Origin: " << origin << "\r\nVary: Origin\r\n";
    if (code == 405) out << "Allow: GET, POST, OPTIONS, HEAD\r\n";
    out << "Cache-Control: no-store\r\nContent-Length: " << payload.size()
        << "\r\nConnection: close\r\n\r\n"
        << (method == "HEAD" ? string("") : payload);
    sendAll(fd, out.str());  // di luar lock: klien lambat tidak memblokir node
    close(fd);
}
static bool syncFromPeer(const string& host, int port, int myPort = 8334) {
    // catat peer SEBELUM menyambung: sinkron berkala harus bisa mencoba
    // lagi peer --peer yang sedang mati saat node start
    addPeer(host, port);
    addrinfo hints{}, *res = nullptr; hints.ai_socktype = SOCK_STREAM;
    hints.ai_family = AF_INET;  // P2P IPv4; IPv6 bikin connect HP menggantung
    if (getaddrinfo(host.c_str(), to_string(port).c_str(), &hints, &res) != 0) {
        cerr << "[P2P] DNS peer gagal: " << host << "\n" << flush; return false; }
    int fd = -1;
    for (addrinfo* ai = res; ai; ai = ai->ai_next) {
        fd = ::socket(ai->ai_family, ai->ai_socktype, ai->ai_protocol);
        if (fd < 0) continue;
        timeval tv{10, 0};
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
        setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
        int flags = fcntl(fd, F_GETFL, 0);
        fcntl(fd, F_SETFL, flags | O_NONBLOCK);
        int cr = ::connect(fd, ai->ai_addr, ai->ai_addrlen);
        if (cr != 0 && errno == EINPROGRESS) {
            fd_set wf; FD_ZERO(&wf); FD_SET(fd, &wf);
            timeval ct{10, 0};
            if (select(fd + 1, nullptr, &wf, nullptr, &ct) > 0) {
                int err = 0; socklen_t el = sizeof(err);
                if (getsockopt(fd, SOL_SOCKET, SO_ERROR, &err, &el) == 0 && err == 0) cr = 0;
            }
        }
        fcntl(fd, F_SETFL, flags);
        if (cr == 0) break;
        close(fd); fd = -1;
    }
    freeaddrinfo(res);
    if (fd < 0) { cerr << "[P2P] Gagal sambung peer " << host << ":" << port << "\n" << flush; return false; }
    cerr << "[P2P] Tersambung peer " << host << ":" << port << ", sinkron...\n" << flush;
    sendAll(fd, versionMsg(myPort).dump() + "\n");
    string buf; Json msg;
    if (!readLineMsg(fd, buf, msg) || !validVersion(msg)) { close(fd); return false; }
    bool range = false;
    if (auto* caps = msg.get("caps"); caps && caps->type == Json::ARR)
        for (auto& c : caps->a) if (c.type == Json::STR && c.s == "range") range = true;
    long long claimedHeight = msg.get("height")->n;
    string claimedTip = msg.get("tip")->s;
    if (!readLineMsg(fd, buf, msg)) { close(fd); return false; }
    auto* at = msg.get("type"); auto* am = msg.get("magic");
    if (!at || at->s != "verack" || !am || am->s != NETWORK_MAGIC) {
        close(fd); return false;
    }
    vector<Block> cand; bool haveChain = false;
    bool sameTip = false;
    {
        lock_guard<mutex> lock(g_mu); reloadLocked();
        sameTip = claimedTip == g_chain.back().hash
            && claimedHeight == g_chain.back().index;
    }
    if (sameTip) {
        // sudah sinkron: jangan unduh+validasi ulang seluruh rantai
        // tiap siklus berkala (sama Python sync_from)
    } else if (range) {
        // Sinkron per-batch 200 blok: rantai besar tidak mentok batas
        // pesan 10 MB. Balasan dibatasi ketat sama Python: from harus
        // persis yang diminta, total tidak melebihi tinggi yang diklaim
        // di handshake, dan rantai hanya dipakai bila lengkap sampai
        // tip yang diklaim (peer terputus di tengah tidak mengadopsi
        // potongan fork; siklus berkala berikutnya mencoba lagi).
        long long start = 0;
        bool bad = claimedHeight + 1 > 1000000;
        while (!bad) {
            Json req; req.type = Json::OBJ;
            req.o["type"] = Json::str("get_blocks");
            req.o["from"] = Json::num(start); req.o["count"] = Json::num(200);
            if (!sendAll(fd, req.dump() + "\n") || !readLineMsg(fd, buf, msg, 60)) break;
            auto* rt = msg.get("type"); auto* bl = msg.get("blocks");
            auto* rf = msg.get("from");
            if (!rt || rt->s != "blocks" || !bl || bl->type != Json::ARR
                || bl->a.size() > 200 || !rf || rf->type != Json::NUM
                || rf->n != start
                || (long long)(cand.size() + bl->a.size()) > claimedHeight + 1)
                break;
            vector<Block> batch;
            for (auto& bj : bl->a) {
                Block b;
                if (!blockFromJson(bj, b)
                    || b.index != start + (long long)batch.size()) {
                    bad = true; break;
                }
                batch.push_back(b);
            }
            if (bad) break;
            cand.insert(cand.end(), batch.begin(), batch.end());
            if (batch.size() < 200) break;
            start += (long long)batch.size();
        }
        haveChain = !bad && (long long)cand.size() == claimedHeight + 1
            && !cand.empty() && cand.back().hash == claimedTip;
    } else {
        sendAll(fd, "{\"type\": \"get_chain\"}\n");
        if (readLineMsg(fd, buf, msg, 60)) {
            auto* bl = msg.get("blocks");
            if (bl) haveChain = chainFromJson(*bl, cand);
        }
    }
    bool changed = false;
    if (haveChain) {
        lock_guard<mutex> lock(g_mu);
        changed = replaceChainLocked(cand);
        if (changed) tryOrphansLocked(host + ":" + to_string(port));
    }
    sendAll(fd, "{\"type\": \"get_mempool\"}\n");
    if (readLineMsg(fd, buf, msg, 60)) {
        auto* txs = msg.get("txs");
        if (txs && txs->type == Json::ARR && txs->a.size() <= 1000) {
            lock_guard<mutex> lock(g_mu);
            for (auto& tj : txs->a) {
                Tx tx; if (txFromJson(tj, tx)) addTxLocked(tx);
            }
        }
    }
    close(fd);
    return changed;
}
static void serveListener(int port, bool p2p) {
    int srv = ::socket(AF_INET, SOCK_STREAM, 0);
    int on = 1; setsockopt(srv, SOL_SOCKET, SO_REUSEADDR, &on, sizeof(on));
    sockaddr_in addr{}; addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = p2p ? INADDR_ANY : htonl(INADDR_LOOPBACK);
    addr.sin_port = htons((uint16_t)port);
    if (srv < 0 || ::bind(srv, (sockaddr*)&addr, sizeof(addr)) != 0
        || ::listen(srv, 16) != 0) {
        cerr << "Gagal bind port " << port << ": " << strerror(errno) << "\n" << flush;
        exit(1);  // jangan jalan setengah: API/P2P mati harus ketahuan
    }
    if (p2p) g_myP2pPort = port;
    long long height;
    { lock_guard<mutex> lock(g_mu); height = g_chain.back().index; }
    cout << (p2p ? "[P2P] Node ChineseTahil hidup di port "
                 : "[API] HTTP ChineseTahil di 127.0.0.1:")
         << port << ", tinggi " << height << "\n" << flush;
    atomic<int> peers{0};
    while (true) {
        sockaddr_in peer{}; socklen_t plen = sizeof(peer);
        int fd = ::accept(srv, (sockaddr*)&peer, &plen);
        if (fd < 0) {
            // EMFILE/ENFILE: jangan busy-spin membakar CPU selagi fd penuh
            this_thread::sleep_for(chrono::milliseconds(10));
            continue;
        }
        char ipbuf[64] = {0};
        inet_ntop(AF_INET, &peer.sin_addr, ipbuf, sizeof(ipbuf));
        string ip = ipbuf;
        if (peers >= 32 || (p2p && isBanned(ip))) { close(fd); continue; }
        string connKey = (p2p ? "p2p:" : "api:") + ip;
        {
            lock_guard<mutex> lock(g_ban_mu);
            // API di belakang Caddy: semua klien tampak 127.0.0.1, cap
            // per-IP 4 akan membatasi seluruh internet; cap global 32
            // di atas tetap berlaku. P2P langsung tetap 4 per IP.
            if (g_conn_per_ip[connKey] >= (p2p ? 4 : 32)) { close(fd); continue; }
            g_conn_per_ip[connKey]++;
        }
        peers++;
        thread([fd, &peers, ip, connKey, p2p, port] {
            try { if (p2p) handleP2P(fd, ip, port); else handleConn(fd, ip); }
            catch (...) { close(fd); }
            peers--;
            lock_guard<mutex> lock(g_ban_mu);
            if (g_conn_per_ip[connKey] > 0) g_conn_per_ip[connKey]--;
        }).detach();
    }
}
static int runNode(int p2pPort, int apiPort, const string& peer) {
    {
        lock_guard<mutex> lock(g_mu);
        FileLock flock;
        vector<Block> disk;
        LoadStatus st = loadChainFile(disk);
        if (st == LOAD_CORRUPT) {
            cerr << "File rantai data/chain.txt rusak; node berhenti, "
                    "file dipertahankan untuk diperiksa/dipulihkan.\n";
            return 1;
        }
        if (!validateChain(disk)) {
            cerr << "Rantai di data/chain.txt tidak valid; node berhenti, "
                    "file dipertahankan untuk diperiksa/dipulihkan.\n";
            return 1;
        }
        g_chain = disk;
        g_chainStamp = stampOf(chainPath());
        g_mempoolStamp = stampOf(mempoolPath());
        for (auto& t : readMempoolFile()) addTxReasonLocked(t, false, false);
        pruneMempoolLocked();
    }
    if (p2pPort > 0) g_myP2pPort = p2pPort;
    if (!peer.empty()) {
        size_t c = peer.rfind(':');
        long long pp;
        if (c != string::npos && parseLL(peer.substr(c + 1), pp)
            && pp >= 1 && pp <= 65535)
            thread([peer, pp, p2pPort] { syncFromPeer(peer.substr(0, peer.rfind(':')), (int)pp, p2pPort > 0 ? p2pPort : 8334); }).detach();
        else cerr << "Format --peer tidak valid, sinkron awal dilewati\n";
    }
    // Sinkron berkala sama p2p.py Python: tanpa ini node yang melewatkan
    // blok (peer mati saat start, relay tidak sampai, fork) tertinggal
    // selamanya sampai restart. Bergilir maks 8 peer per siklus 60 dtk;
    // tip sama dilewati murah di syncFromPeer.
    thread([p2pPort] {
        long long cycle = 0;
        while (true) {
            this_thread::sleep_for(chrono::seconds(60));
            vector<string> peers;
            { lock_guard<mutex> lock(g_ban_mu);
              peers.assign(g_peers.begin(), g_peers.end()); }
            if (!peers.empty()) {
                size_t start = (size_t)((cycle * 8) % (long long)peers.size());
                for (size_t k = 0; k < peers.size() && k < 8; k++) {
                    string ep = peers[(start + k) % peers.size()];
                    size_t c = ep.rfind(':');
                    long long pp;
                    if (c != string::npos && parseLL(ep.substr(c + 1), pp)
                        && pp >= 1 && pp <= 65535)
                        syncFromPeer(ep.substr(0, c), (int)pp,
                                     p2pPort > 0 ? p2pPort : 8334);
                }
            }
            cycle++;
        }
    }).detach();
    if (apiPort > 0) thread([apiPort] { serveListener(apiPort, false); }).detach();
    if (p2pPort > 0) serveListener(p2pPort, true);
    else { while (true) this_thread::sleep_for(chrono::seconds(3600)); }
    return 0;
}

// ---- CLI ----
static bool loadLocalChain(vector<Block>& chain,
                           const vector<Block>* known = nullptr) {
    FileLock lock;
    LoadStatus st = loadChainFile(chain);
    if (st == LOAD_CORRUPT) {
        cerr << "File rantai data/chain.txt rusak; berhenti, file dipertahankan "
                "untuk diperiksa/dipulihkan (tidak di-reset ke genesis).\n";
        return false;
    }
    size_t trusted = 0;
    if (known) {
        while (trusted < chain.size() && trusted < known->size()
               && chain[trusted] == (*known)[trusted]) trusted++;
    }
    if (!validateChain(chain, trusted)) {
        cerr << "Rantai lokal tidak valid; berhenti, file dipertahankan.\n";
        return false;
    }
    return true;
}
static string walletPath() { return "data/wallet.txt"; }
// Wallet persisten 0600, tidak pernah ditimpa diam-diam (reward ke alamat
// yang private key-nya hilang = koin hilang selamanya)
static bool loadWalletFile(Wallet& w, bool create) {
    FileLock lock;
    ifstream in(walletPath());
    if (in) {
        string hex; in >> hex;
        if (!Wallet::validPrivHex(hex)) {
            cerr << "File wallet data/wallet.txt rusak\n";
            return false;
        }
        w = Wallet::fromHex(hex);
        return true;
    }
    if (!create) {
        cerr << "Belum ada wallet tersimpan; jalankan: ./chinesetahild wallet\n";
        return false;
    }
    mkdir("data", 0700);
    w = Wallet::generate();
    int fd = open(walletPath().c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW, 0600);
    if (fd < 0) return loadWalletFile(w, false);  // balapan proses lain: pakai yang ada
    string content = w.privHex() + "\n";
    bool ok = write(fd, content.data(), content.size()) == (ssize_t)content.size()
        && fsync(fd) == 0;
    close(fd);
    if (!ok) { cerr << "Gagal menyimpan wallet\n"; return false; }
    return true;
}
// Saring mempool file jadi daftar pending yang sah berurutan terhadap rantai
static vector<Tx> filteredPending(const vector<Block>& chain,
                                  map<string,long long>& bal,
                                  map<string,long long>& nonces) {
    bal = spendableBalances(chain, chain.back().index + 1);
    nonces.clear();
    set<string> seen;
    for (auto& b : chain) for (auto& t : b.txs) {
        seen.insert(t.txid());
        if (t.sender != "COINBASE") nonces[t.sender] = t.nonce + 1;
    }
    vector<Tx> keep;
    for (auto& t : readMempoolFile()) {
        if (keep.size() >= 1000 || seen.count(t.txid())) continue;
        if (checkTxState(t, bal, nonces) == TX_OK) {
            keep.push_back(t); seen.insert(t.txid());
            bal[t.sender] -= t.amount + t.fee; bal[t.recipient] += t.amount;
            nonces[t.sender] = t.nonce + 1;
        }
    }
    return keep;
}
// Pilih tx mempool untuk blok: fee tertinggi dulu, tx hanya eligible bila
// nonce-nya urutan berikutnya bagi pengirim dan saldo cukup amount+fee.
static vector<Tx> selectMempoolTxs(const vector<Tx>& pending,
                                   map<string,long long> bal,
                                   map<string,long long> nonces,
                                   size_t capacity) {
    vector<Tx> remaining = pending;
    stable_sort(remaining.begin(), remaining.end(),
                [](const Tx& a, const Tx& b) { return a.fee > b.fee; });
    vector<Tx> chosen;
    set<string> seen, bad;
    while (chosen.size() < capacity) {
        const Tx* picked = nullptr;
        for (auto& tx : remaining) {
            string id = tx.txid();
            if (seen.count(id) || bad.count(id)) continue;
            if (tx.nonce != nonces[tx.sender]) continue;
            if (bal[tx.sender] < tx.amount + tx.fee) continue;
            if (checkTxState(tx, bal, nonces) == TX_OK) { picked = &tx; break; }
            bad.insert(id);
        }
        if (!picked) break;
        chosen.push_back(*picked);
        seen.insert(picked->txid());
        bal[picked->sender] -= picked->amount + picked->fee;
        bal[picked->recipient] += picked->amount;
        nonces[picked->sender] = picked->nonce + 1;
    }
    return chosen;
}
enum MineResult { MINE_OK, MINE_RETRY, MINE_FATAL };
// Tambang satu blok di atas rantai disk terbaru, sertakan mempool sah,
// simpan atomik; bila rantai disk maju selama PoW, blok dibuang (retry)
// supaya tidak menimpa blok proses lain.
static MineResult mineOne(const string& addr, Block& mined, long long& tries,
                          vector<Block>& known) {
    vector<Block> chain;
    vector<Tx> pending;
    {
        FileLock lock;
        if (!loadLocalChain(chain, &known)) return MINE_FATAL;
        known = chain;
        map<string,long long> bal, nonces;
        pending = filteredPending(chain, bal, nonces);
    }
    Block b;
    b.index = (long long)chain.size(); b.prevHash = chain.back().hash;
    // timestamp wajib > median-time-past (sama Python mine): blok beruntun
    // dalam detik yang sama tidak boleh membuat miner menghasilkan blok invalid
    vector<long long> prevTs;
    for (size_t i = chain.size() > 11 ? chain.size() - 11 : 0; i < chain.size(); i++)
        prevTs.push_back(chain[i].timestamp);
    sort(prevTs.begin(), prevTs.end());
    b.timestamp = max((long long)time(nullptr), prevTs[prevTs.size() / 2] + 1);
    b.difficulty = nextDifficulty(chain);
    map<string,long long> baseBal, baseNonces;
    baseBal = spendableBalances(chain, chain.back().index + 1);
    for (auto& blk : chain) for (auto& t : blk.txs)
        if (t.sender != "COINBASE") baseNonces[t.sender] = t.nonce + 1;
    vector<Tx> chosen = selectMempoolTxs(pending, baseBal, baseNonces, 99);
    long long totalFees = 0;
    for (auto& t : chosen) totalFees += t.fee;
    b.txs = {coinbase(addr, b.index, totalFees)};
    b.txs.insert(b.txs.end(), chosen.begin(), chosen.end());
    b.merkle = merkleRoot(b.txs);
    string target(b.difficulty, '0');
    tries = 0;
    while (true) {
        b.hash = b.computeHash(); tries++;
        if (b.hash.rfind(target, 0) == 0) break;
        b.nonce++;
    }
    FileLock lock;
    vector<Block> disk;
    if (!loadLocalChain(disk, &chain)) return MINE_FATAL;
    if (disk.back().hash != chain.back().hash || disk.size() != chain.size()) {
        known = disk;
        return MINE_RETRY;  // rantai maju selama PoW: jangan timpa
    }
    vector<Block> cand = disk; cand.push_back(b);
    if (!validateChain(cand, disk.size())) {
        cerr << "Blok hasil mining tidak valid, tidak disimpan\n";
        return MINE_FATAL;
    }
    if (!saveChain(cand)) return MINE_FATAL;
    // Tulis ulang mempool: buang yang terkonfirmasi/basi, pertahankan sisanya
    // (termasuk tx yang masuk selama PoW), jangan hapus file membabi buta.
    map<string,long long> bal, nonces;
    writeMempoolFile(filteredPending(cand, bal, nonces));
    known = cand;
    mined = b;
    return MINE_OK;
}

int main(int argc, char** argv) {
    signal(SIGPIPE, SIG_IGN);  // send ke soket tertutup = error, bukan mati
    string cmd = argc > 1 ? argv[1] : "help";
    if (cmd == "genesis") {
        Block g = genesis();
        cout << "Genesis #" << g.index << " hash " << g.hash << " nonce " << g.nonce << "\n";
        return 0;
    }
    if (cmd == "wallet") {
        Wallet w;
        if (!loadWalletFile(w, true)) return 1;
        cout << "Alamat : " << w.address << "\n";
        cout << "Pubkey : " << hexOf(w.pub) << "\n";
        cout << "Private key tersimpan di data/wallet.txt (0600), jangan dibagikan/dihapus.\n";
        return 0;
    }
    if (cmd == "mine" || cmd == "miner") {
        string addr;
        if (argc > 2) addr = argv[2];
        else {
            Wallet w;
            if (!loadWalletFile(w, true)) return 1;
            addr = w.address;
        }
        if (!validAddress(addr)) { cerr << "Alamat miner tidak valid\n"; return 1; }
        long long count = 1;
        if (cmd == "mine" && argc > 3
            && (!parseLL(argv[3], count) || count < 1 || count > 100000)) {
            cerr << "Jumlah blok tidak valid\n"; return 1;
        }
        if (cmd == "miner") {
            vector<Block> chain;
            if (!loadLocalChain(chain)) return 1;
            cout << "Miner ChineseTahil jalan. Reward ke " << addr
                 << " | tinggi " << chain.back().index << "\n" << flush;
        }
        vector<Block> known;
        for (long long done = 0; cmd == "miner" || done < count;) {
            Block b; long long tries = 0;
            auto start = time(nullptr);
            MineResult r = mineOne(addr, b, tries, known);
            if (r == MINE_FATAL) return 1;
            if (r == MINE_RETRY) continue;
            done++;
            long long secs = max(1LL, (long long)time(nullptr) - start);
            long long fees = 0;
            for (size_t i = 1; i < b.txs.size(); i++) fees += b.txs[i].fee;
            cout << "Blok #" << b.index << " " << b.hash.substr(0, 16)
                 << "... tx " << b.txs.size() << " nonce " << b.nonce
                 << " reward " << fmtCT(b.txs[0].amount) << " CT ke " << addr;
            if (fees) cout << " (termasuk fee " << fmtCT(fees) << " CT)";
            cout << " hashrate ~" << tries / secs << " H/s\n" << flush;
        }
        return 0;
    }
    if (cmd == "send") {
        // send wallet <tujuan> <CT>  (disarankan: private key tidak tampil)
        // send <privhex> <tujuan> <CT> (privhex terlihat di riwayat shell/ps)
        if (argc < 5) { cerr << "Pakai: send wallet <tujuan> <CT> [--fee <CT>]\n"; return 1; }
        string feeArg;
        if (argc == 7 && string(argv[5]) == "--fee") feeArg = argv[6];
        else if (argc != 5) {
            cerr << "Pakai: send wallet <tujuan> <CT> [--fee <CT>]\n"; return 1;
        }
        Wallet w;
        if (string(argv[2]) == "wallet") {
            if (!loadWalletFile(w, false)) return 1;
        } else {
            if (!Wallet::validPrivHex(argv[2])) {
                cerr << "Private key tidak valid\n"; return 1;
            }
            w = Wallet::fromHex(argv[2]);
        }
        Tx t; t.sender = w.address; t.recipient = argv[3];
        if (!validAddress(t.recipient)) { cerr << "Alamat tujuan tidak valid\n"; return 1; }
        auto parseCT = [](const string& v, long long& out) {
            // parse desimal persis ke li, tanpa float
            size_t dot = v.find('.');
            string whole = dot == string::npos ? v : v.substr(0, dot);
            string frac = dot == string::npos ? "" : v.substr(dot + 1);
            long long wv = 0, fv = 0;
            if (frac.size() > 3 || (whole.empty() && frac.empty())
                || (!whole.empty() && !parseLL(whole, wv))
                || (!frac.empty() && !parseLL(frac + string(3 - frac.size(), '0'), fv))
                || wv < 0 || wv > 1000000) return false;
            out = wv * UNIT + fv;
            return out > 0 && out <= MAX_SUPPLY;
        };
        if (!parseCT(argv[4], t.amount)) {
            cerr << "Jumlah tidak valid\n"; return 1;
        }
        t.pubkey = hexOf(w.pub);
        FileLock lock;
        vector<Block> chain;
        if (!loadLocalChain(chain)) return 1;
        map<string,long long> bal, nonces;
        vector<Tx> pending = filteredPending(chain, bal, nonces);
        int mine = 0;
        for (auto& x : pending) if (x.sender == w.address) mine++;
        if (pending.size() >= 1000 || mine >= 25) {
            cerr << "Mempool penuh untuk pengirim ini\n"; return 1;
        }
        long long recommended = recommendedFee((long long)pending.size());
        if (!feeArg.empty()) {
            if (!parseCT(feeArg, t.fee) || t.fee < MIN_FEE) {
                cerr << "Fee tidak valid: minimum 0.001 CT (1 li)\n"; return 1;
            }
            if (t.fee < recommended) {
                cerr << "Fee di bawah rekomendasi mempool saat ini ("
                     << fmtCT(recommended) << " CT)\n"; return 1;
            }
        } else t.fee = recommended;
        cout << "Fee transaksi: " << fmtCT(t.fee) << " CT\n";
        t.nonce = nonces[w.address];  // sesudah tx pending, bukan cuma rantai
        if (bal[w.address] < t.amount + t.fee) {
            cout << "Saldo matang tidak cukup untuk jumlah+fee (coinbase matang "
                    "sesudah 100 blok, dikurangi tx pending).\n";
            return 1;
        }
        signTx(w, t);
        if (!appendMempoolFile(t)) { cerr << "Gagal menulis mempool\n"; return 1; }
        cout << "Transaksi " << t.txid().substr(0, 16)
             << "... masuk mempool dengan fee " << fmtCT(t.fee)
             << " CT, menunggu penambang.\n";
        return 0;
    }
    if (cmd == "balance") {
        string addr = argc > 2 ? argv[2] : "";
        if (addr.empty()) {
            Wallet w;
            if (!loadWalletFile(w, false)) return 1;
            addr = w.address;
        }
        if (!validAddress(addr)) { cerr << "Alamat tidak valid\n"; return 1; }
        vector<Block> chain;
        if (!loadLocalChain(chain)) return 1;
        long long total = balances(chain)[addr];
        long long spendableChain =
            spendableBalances(chain, chain.back().index + 1)[addr];
        map<string,long long> bal, nonces;
        long long outgoing = 0;
        for (auto& t : filteredPending(chain, bal, nonces))
            if (t.sender == addr) outgoing += t.amount + t.fee;
        long long spendable = max(0LL, spendableChain - outgoing);
        cout << addr << " = " << fmtCT(total) << " CT (matang "
             << fmtCT(spendable) << " CT, belum matang "
             << fmtCT(max(0LL, total - spendableChain)) << " CT)\n";
        return 0;
    }
    if (cmd == "explorer") {
        vector<Block> chain;
        {
            FileLock lock;
            if (loadChainFile(chain) == LOAD_CORRUPT) {
                cerr << "File rantai data/chain.txt rusak\n";
                return 1;
            }
        }
        for (auto& b : chain)
            cout << "#" << b.index << " " << b.hash.substr(0, 16) << "... tx "
                 << b.txs.size() << " nonce " << b.nonce
                 << " kesulitan " << b.difficulty << "\n";
        bool valid = validateChain(chain);
        cout << "Total blok: " << chain.size()
             << " | Valid: " << (valid ? "ya" : "tidak") << "\n";
        return valid ? 0 : 1;
    }
    if (cmd == "node" || cmd == "api") {
        int port = cmd == "node" ? 8334 : 8333;  // P2P 8334, API 8333
        int apiPort = cmd == "node" ? 8333 : 0;
        string peer;
        for (int i = 2; i < argc; i++) {
            string a = argv[i];
            if ((a == "--port" || a == "--api-port") && i + 1 < argc) {
                long long pv;
                if (!parseLL(argv[++i], pv) || pv < 0 || pv > 65535
                    || (a == "--port" && pv < 1)) {
                    cerr << "Port tidak valid\n"; return 1;
                }
                if (a == "--port") port = (int)pv; else apiPort = (int)pv;
            }
            else if (a == "--peer" && i + 1 < argc) peer = argv[++i];
            else { cerr << "Argumen tidak dikenal: " << a << "\n"; return 1; }
        }
        if (cmd == "api") return runNode(0, port, peer);
        if (apiPort == port) {
            cerr << "Port P2P dan API tidak boleh sama\n"; return 1;
        }
        return runNode(port, apiPort, peer);
    }
    (cmd == "help" ? cout : cerr) << "ChineseTahil Core (C++)\n"
         << "Perintah: genesis | wallet | mine [alamat] [jumlah] | miner [alamat] | "
         << "send wallet <tujuan> <CT> [--fee <CT>] | balance [alamat] | explorer | "
         << "node --port 8334 [--api-port 8333] [--peer host:8334] | api --port 8333\n";
    return cmd == "help" ? 0 : 1;
}
