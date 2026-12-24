// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

// ChineseTahil Core (C++) — blockchain Proof of Work
// Suplai mentok 1.000.000 CT, reward 50 CT/blok, halving tiap 10.000 blok,
// 1 CT = 1000 li, alamat berawalan CT, kesulitan menyesuaikan otomatis.
#include "sha256.h"
#include <openssl/bn.h>
#include <openssl/ec.h>
#include <openssl/obj_mac.h>
#include <openssl/rand.h>
#include <algorithm>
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
#include <charconv>
using namespace std;

static const long long UNIT = 1000, REWARD = 50 * UNIT, HALVING = 10000;
static const long long MAX_SUPPLY = 1000000LL * UNIT;
static const long long COINBASE_MATURITY = 100;  // reward blok N baru bisa dibelanjakan di blok N+100 (seperti Bitcoin)
static long long scheduled(long long h) { long long x = h / HALVING; return x < 16 ? (REWARD >> x) : 0; }
static long long issuedBefore(long long h) {
    if (h <= 0) return 0;
    long long t = 0;
    for (long long e = 0; e < h / HALVING; e++) t += (e < 16 ? (REWARD >> e) : 0) * HALVING;
    return t + scheduled(h) * (h % HALVING);
}
static long long blockReward(long long h) {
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
    string sender, recipient; long long amount = 0, nonce = 0;
    string pubkey; vector<string> sig;
    static string esc(const string& v) {
        string out;
        for (unsigned char c : v) {
            if (c == '"' || c == '\\') { out += '\\'; out += (char)c; }
            else if (c < 0x20) { char b[8]; snprintf(b, sizeof(b), "\\u%04x", c); out += b; }
            else out += (char)c;
        }
        return out;
    }
    string canonical(bool withSig) const {
        ostringstream o;
        o << "{\"amount\":" << amount << ",\"nonce\":" << nonce << ",\"pubkey\":\"" << esc(pubkey)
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
};
static Tx coinbase(const string& to, long long height) {
    Tx t; t.sender = "COINBASE"; t.recipient = to; t.amount = blockReward(height); t.nonce = height;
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
    vector<uint8_t> v(32, 0x01), k(32, 0x00), seed;
    seed.insert(seed.end(), v.begin(), v.end()); seed.push_back(0);
    seed.insert(seed.end(), bx.begin(), bx.end()); seed.insert(seed.end(), bh.begin(), bh.end());
    k = hmacSha256(k, seed); v = hmacSha256(k, v);
    seed.clear(); seed.insert(seed.end(), v.begin(), v.end()); seed.push_back(1);
    seed.insert(seed.end(), bx.begin(), bx.end()); seed.insert(seed.end(), bh.begin(), bh.end());
    k = hmacSha256(k, seed); v = hmacSha256(k, v);
    BIGNUM *r = BN_new(), *s = BN_new();
    while (true) {
        v = hmacSha256(k, v);
        BIGNUM* nonceK = BN_bin2bn(v.data(), 32, nullptr);
        if (!BN_is_zero(nonceK) && BN_cmp(nonceK, order) < 0) {
            EC_POINT* p = EC_POINT_new(Wallet::group());
            EC_POINT_mul(Wallet::group(), p, nonceK, nullptr, nullptr, ctx);
            BIGNUM *x = BN_new(), *y = BN_new();
            EC_POINT_get_affine_coordinates(Wallet::group(), p, x, y, ctx);
            BN_mod(r, x, order, ctx);
            if (!BN_is_zero(r)) {
                BIGNUM *kinv = BN_mod_inverse(nullptr, nonceK, order, ctx);
                BIGNUM *tmp = BN_new();
                BN_mod_mul(tmp, r, w.priv, order, ctx);
                BN_mod_add(tmp, tmp, z, order, ctx);
                BN_mod_mul(s, kinv, tmp, order, ctx);
                if (!BN_is_zero(s)) {
                    BIGNUM* half = BN_new(); BN_rshift1(half, order);
                    if (BN_cmp(s, half) > 0) BN_sub(s, order, s); // low-S
                    char* rh = BN_bn2hex(r); char* sh = BN_bn2hex(s);
                    string rs = rh, ss = sh;
                    tx.sig = {string(64 - rs.size(), '0') + rs, string(64 - ss.size(), '0') + ss};
                    OPENSSL_free(rh); OPENSSL_free(sh);
                    return true;
                }
            }
        }
        vector<uint8_t> retry = v; retry.push_back(0);
        k = hmacSha256(k, retry); v = hmacSha256(k, v);
    }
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
static string chainPath() { return "data/chain.txt"; }
static string txLine(const Tx& t) {
    return t.sender + ">" + t.recipient + ":" + to_string(t.amount) + ":" + to_string(t.nonce)
        + ":" + (t.sig.size() == 2 ? t.sig[0] + "," + t.sig[1] : string(""))
        + ":" + t.pubkey;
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
    if (f.size() != 6) return false;
    t.sender = f[0]; t.recipient = f[1];
    if (!parseLL(f[2], t.amount) || !parseLL(f[3], t.nonce)) return false;
    t.sig.clear();
    if (!f[4].empty()) {
        auto pos = f[4].find(',');
        if (pos == string::npos) return false;
        t.sig = {f[4].substr(0, pos), f[4].substr(pos + 1)};
    }
    t.pubkey = f[5];
    return true;
}
static vector<Block> loadChain() {
    ifstream in(chainPath());
    if (!in) return {genesis()};
    in.seekg(0, ios::end);
    if (in.tellg() > 100 * 1024 * 1024) return {genesis()};
    in.seekg(0);
    vector<Block> blocks; string line;
    while (getline(in, line)) {
        if (line.empty()) continue;
        if (line.size() > 1024 * 1024) return {genesis()};
        vector<string> f; string cur;
        for (char c : line) { if (c == '\t') { f.push_back(cur); cur.clear(); } else cur += c; }
        f.push_back(cur);
        if (f.size() != 7) return {genesis()};
        Block b; long long diff;
        if (!parseLL(f[0], b.index) || !parseLL(f[3], b.nonce)
            || !parseLL(f[5], b.timestamp) || !parseLL(f[6], diff)) return {genesis()};
        b.prevHash = f[1]; b.hash = f[2]; b.difficulty = (int)diff;
        string txs = f[4]; size_t pos = 0;
        while (true) {
            size_t semi = txs.find(';', pos);
            Tx t;
            if (!parseTx(txs.substr(pos, semi - pos), t)) return {genesis()};
            b.txs.push_back(t);
            if (b.txs.size() > 100) return {genesis()};
            if (semi == string::npos) break;
            pos = semi + 1;
        }
        b.merkle = merkleRoot(b.txs);
        blocks.push_back(b);
        if (blocks.size() > 1000000) return {genesis()};
    }
    return blocks.empty() ? vector<Block>{genesis()} : blocks;
}
static void saveChain(const vector<Block>& blocks) {
    mkdir("data", 0700);
    string tmp = chainPath() + ".tmp";
    int fd = open(tmp.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (fd < 0) return;
    FILE* out = fdopen(fd, "w");
    for (auto& b : blocks) {
        fprintf(out, "%lld\t%s\t%s\t%lld\t", b.index, b.prevHash.c_str(), b.hash.c_str(), b.nonce);
        for (size_t i = 0; i < b.txs.size(); i++) fprintf(out, "%s%s", i ? ";" : "", txLine(b.txs[i]).c_str());
        fprintf(out, "\t%lld\t%d\n", b.timestamp, b.difficulty);
    }
    fflush(out); fsync(fileno(out)); fclose(out);
    rename(tmp.c_str(), chainPath().c_str());  // atomik
    int dfd = open("data", O_DIRECTORY);
    if (dfd >= 0) { fsync(dfd); close(dfd); }
}
static map<string, long long> balances(const vector<Block>& blocks) {
    map<string, long long> bal;
    for (auto& b : blocks) for (auto& t : b.txs) {
        if (t.sender != "COINBASE") bal[t.sender] -= t.amount;
        bal[t.recipient] += t.amount;
    }
    return bal;
}
// Saldo bisa dibelanjakan di blok spendableAt: coinbase blok N hanya
// dihitung bila N+COINBASE_MATURITY <= spendableAt.
static map<string, long long> spendableBalances(const vector<Block>& blocks, long long spendableAt) {
    map<string, long long> bal;
    for (auto& b : blocks) for (auto& t : b.txs) {
        if (t.sender != "COINBASE") { bal[t.sender] -= t.amount; bal[t.recipient] += t.amount; }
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
static bool validateChain(const vector<Block>& blocks) {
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
    for (size_t i = 0; i < blocks.size(); i++) {
        auto& b = blocks[i];
        if (b.index != (long long)i) return false;
        if (i && b.prevHash != blocks[i-1].hash) return false;
        if (b.txs.empty() || b.txs.size()>100) return false;
        if (b.difficulty<3 || b.difficulty>8 || b.nonce<0 || b.timestamp<1735689600) return false;
        if (!isHex(b.prevHash,64) || !isHex(b.merkle,64) || !isHex(b.hash,64)) return false;
        if (b.merkle != merkleRoot(b.txs)) return false;
        if (b.computeHash() != b.hash) return false;
        if (b.hash.rfind(string(b.difficulty, '0'), 0) != 0) return false;
        if (i) {
            if (b.difficulty != nextDifficulty(blocks, i)) return false;
            vector<long long> ts;
            for(size_t j=(i>11?i-11:0);j<i;j++) ts.push_back(blocks[j].timestamp);
            sort(ts.begin(),ts.end());
            if (b.timestamp < ts[ts.size()/2]) return false;
        }
        if (b.timestamp > (long long)time(nullptr) + 7200) return false;
        if (b.txs[0].sender != "COINBASE" || !b.txs[0].pubkey.empty() || !b.txs[0].sig.empty()) return false;
        if (b.txs[0].amount != blockReward(i) || b.txs[0].nonce != (long long)i) return false;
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
            if (!verifyTx(t)) return false;
            if (t.nonce != nonces[t.sender]) return false;
            if (bal[t.sender] < t.amount) return false;
            bal[t.sender] -= t.amount; bal[t.recipient]+=t.amount; nonces[t.sender]++;
        }
        immature.emplace_back((long long)i + COINBASE_MATURITY, b.txs[0].recipient, b.txs[0].amount);
    }
    return true;
}
static unsigned __int128 chainWork(const vector<Block>& blocks){
    unsigned __int128 w=0;
    for(auto&b:blocks){ unsigned __int128 x=1; for(int i=0;i<b.difficulty;i++) x*=16; w+=x; }
    return w;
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
                if(i>=s.size()||s[i]!=':') return false; i++; Json v; if(!parseDepth(v,depth+1)) return false;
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
                        unsigned cp=stoul(hex,nullptr,16); i+=4;
                        if(cp>=0xD800&&cp<=0xDFFF) return false;  // surrogate: tolak, cukup untuk alamat/hex
                        if(cp<0x80) out.s+=(char)cp;
                        else if(cp<0x800){ out.s+=(char)(0xC0|(cp>>6)); out.s+=(char)(0x80|(cp&63)); }
                        else { out.s+=(char)(0xE0|(cp>>12)); out.s+=(char)(0x80|((cp>>6)&63)); out.s+=(char)(0x80|(cp&63)); }
                    } else return false;
                    i++;
                } else if(ch>=0x80){
                    // validasi UTF-8 ketat: byte mentah invalid beda tafsir antar-implementasi
                    int need = (ch>=0xF0)?3:(ch>=0xE0)?2:(ch>=0xC0)?1:-1;
                    if(need<0 || i+need>=s.size()) return false;
                    for(int k=1;k<=need;k++)
                        if(((unsigned char)s[i+k]&0xC0)!=0x80) return false;
                    out.s+=s.substr(i,need+1); i+=need+1;
                } else out.s+=s[i++];
                if(out.s.size()>1024*1024) return false;
            }
            if(i>=s.size()) return false; i++; return true;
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
    if(s.size()>10*1024*1024) return false;
    JsonParser p{s,0};
    if(!p.parse(out)) return false;
    p.ws(); return p.i==s.size();  // tolak sampah sesudah JSON
}
static Json txToJson(const Tx& t){
    Json j; j.type=Json::OBJ;
    j.o["sender"]=Json::str(t.sender); j.o["recipient"]=Json::str(t.recipient);
    j.o["amount"]=Json::num(t.amount); j.o["nonce"]=Json::num(t.nonce);
    j.o["pubkey"]=Json::str(t.pubkey);
    Json sig; sig.type=Json::ARR; for(auto&x:t.sig) sig.a.push_back(Json::str(x));
    j.o["sig"]=sig; j.o["txid"]=Json::str(t.txid());
    return j;
}
static bool txFromJson(const Json& j, Tx& t){
    if(j.type!=Json::OBJ || j.o.size()!=7) return false;
    auto *se=j.get("sender"),*re=j.get("recipient"),*am=j.get("amount"),*no=j.get("nonce"),
         *pk=j.get("pubkey"),*sg=j.get("sig"),*id=j.get("txid");
    if(!se||!re||!am||!no||!pk||!sg||!id) return false;
    if(se->type!=Json::STR||re->type!=Json::STR||pk->type!=Json::STR||id->type!=Json::STR) return false;
    if(am->type!=Json::NUM||no->type!=Json::NUM||sg->type!=Json::ARR) return false;
    if(se->s.size()>40||re->s.size()>40||pk->s.size()>66||sg->a.size()>2) return false;
    t.sender=se->s; t.recipient=re->s; t.amount=am->n; t.nonce=no->n; t.pubkey=pk->s; t.sig.clear();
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
    if(j.type!=Json::ARR || j.a.empty() || j.a.size()>1000000) return false; blocks.clear();
    for(auto&bj:j.a){ Block b; if(!blockFromJson(bj,b)) return false; blocks.push_back(b); }
    return true;
}
// ---- state node bersama (P2P + HTTP satu port) ----
static mutex g_mu;
static vector<Block> g_chain;
static vector<Tx> g_mempool;
static bool replaceChainLocked(const vector<Block>& cand){
    size_t common=0;
    while(common<g_chain.size()&&common<cand.size()&&g_chain[common].hash==cand[common].hash) common++;
    if(g_chain.size()-common>100) return false;
    if(chainWork(cand)>chainWork(g_chain) && validateChain(cand)){
        g_chain=cand; saveChain(g_chain);
        set<string> inc; for(auto&b:g_chain)for(auto&t:b.txs)inc.insert(t.txid());
        vector<Tx> keep; for(auto&t:g_mempool) if(!inc.count(t.txid())) keep.push_back(t);
        g_mempool=keep;
        return true;
    }
    return false;
}
static bool addTxLocked(const Tx& tx){
    if(g_mempool.size()>=1000) return false;
    int mine=0;
    for(auto&t:g_mempool){ if(t.txid()==tx.txid()) return false; if(t.sender==tx.sender) mine++; }
    if(mine>=25) return false;  // kebijakan anti-spam per pengirim
    if(tx.sender=="COINBASE"||!validAddress(tx.sender)||!validAddress(tx.recipient)) return false;
    if(tx.amount<=0||tx.amount>MAX_SUPPLY||!verifyTx(tx)) return false;
    auto bal=spendableBalances(g_chain, g_chain.back().index + 1); map<string,long long> nonces;
    for(auto&b:g_chain)for(auto&t:b.txs) if(t.sender!="COINBASE") nonces[t.sender]=t.nonce+1;
    for(auto&t:g_mempool){ bal[t.sender]-=t.amount; bal[t.recipient]+=t.amount; nonces[t.sender]=t.nonce+1; }
    if(tx.nonce!=nonces[tx.sender]||bal[tx.sender]<tx.amount) return false;
    g_mempool.push_back(tx);
    mkdir("data",0700);
    int mfd=open("data/mempool.txt",O_WRONLY|O_CREAT|O_APPEND,0600);
    if(mfd>=0){ string line=txLine(tx)+"\n"; (void)!write(mfd,line.data(),line.size()); fsync(mfd); close(mfd); }
    return true;
}
static bool sendAll(int fd,const string& data){
    size_t off=0; while(off<data.size()){ ssize_t n=send(fd,data.data()+off,data.size()-off,MSG_NOSIGNAL);  // peer putus tidak membunuh node via SIGPIPE
        if(n<=0) return false; off+=n; } return true;
}
static const size_t MAX_MSG=10*1024*1024;
static mutex g_rate_mu;
static map<string,pair<long long,int>> g_rate;
static bool rateOk(const string& ip,int limit){
    lock_guard<mutex> lock(g_rate_mu);
    long long now=time(nullptr);
    if(g_rate.size()>10000) g_rate.clear();  // sebelum ambil referensi: clear membatalkan referensi (UB)
    auto& e=g_rate[ip];
    if(now-e.first>=60) e={now,0};
    return ++e.second<=limit;
}
// P2P 8334 terpisah dari API HTTP 8333 (localhost belakang Caddy), gaya Bitcoin
static const char* NETWORK_MAGIC="CTAHIL";
static const long long PROTOCOL_VERSION=1;
static mutex g_ban_mu;
static map<string,pair<int,long long>> g_bans;  // ip -> (strikes, ban_until)
static map<string,int> g_conn_per_ip;
static set<string> g_peers;  // "host:port"
static bool isBanned(const string& ip){
    lock_guard<mutex> lock(g_ban_mu);
    auto it=g_bans.find(ip);
    return it!=g_bans.end() && time(nullptr)<it->second.second;
}
static void strikePeer(const string& ip){
    lock_guard<mutex> lock(g_ban_mu);
    auto& e=g_bans[ip];
    if(++e.first>=3){ e.second=time(nullptr)+600; e.first=0; }
    if(g_bans.size()>10000) g_bans.clear();
}
static Json versionMsg(int myPort){
    Json m; m.type=Json::OBJ;
    lock_guard<mutex> lock(g_mu);
    m.o["type"]=Json::str("version"); m.o["magic"]=Json::str(NETWORK_MAGIC);
    m.o["version"]=Json::num(PROTOCOL_VERSION);
    m.o["height"]=Json::num(g_chain.back().index);
    m.o["tip"]=Json::str(g_chain.back().hash);
    m.o["port"]=Json::num(myPort);
    return m;
}
static bool validVersion(const Json& m){
    auto *t=m.get("type"),*mg=m.get("magic"),*v=m.get("version"),*h=m.get("height"),*tip=m.get("tip");
    return t&&t->type==Json::STR&&t->s=="version"&&mg&&mg->type==Json::STR&&mg->s==NETWORK_MAGIC
        &&v&&v->type==Json::NUM&&v->n>=1&&h&&h->type==Json::NUM&&h->n>=0
        &&tip&&tip->type==Json::STR&&isHex(tip->s,64);
}
static bool readLineMsg(int fd,string& buf,Json& out){
    while(buf.find('\n')==string::npos){
        if(buf.size()>MAX_MSG) return false;
        char tmp[65536]; ssize_t n=recv(fd,tmp,sizeof(tmp),0);
        if(n<=0) return false;
        buf.append(tmp,n);
    }
    size_t pos=buf.find('\n');
    string line=buf.substr(0,pos); buf.erase(0,pos+1);
    if(line.size()>MAX_MSG) return false;
    out=Json();  // reset: parser menolak duplicate key pada objek bekas
    return parseJson(line,out)&&out.type==Json::OBJ;
}
static void handleP2P(int fd,const string& peerIp,int myPort){
    timeval tv{10,0}; setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&tv,sizeof(tv));
    setsockopt(fd,SOL_SOCKET,SO_SNDTIMEO,&tv,sizeof(tv));
    string buf; Json msg;
    if(!readLineMsg(fd,buf,msg)||!validVersion(msg)){ strikePeer(peerIp); close(fd); return; }
    auto* pp=msg.get("port");
    if(pp&&pp->type==Json::NUM&&pp->n>=1&&pp->n<=65535){
        lock_guard<mutex> lock(g_ban_mu); g_peers.insert(peerIp+":"+to_string(pp->n));
    }
    sendAll(fd,versionMsg(myPort).dump()+"\n");
    Json ack; ack.type=Json::OBJ; ack.o["type"]=Json::str("verack"); ack.o["magic"]=Json::str(NETWORK_MAGIC);
    sendAll(fd,ack.dump()+"\n");
    timeval tv2{30,0}; setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&tv2,sizeof(tv2));
    while(readLineMsg(fd,buf,msg)){
        if(!rateOk(peerIp,60)){ strikePeer(peerIp); break; }
        auto* type=msg.get("type"); string t=type?type->s:"";
        bool known=true;
        if(t=="ping"){
            Json r; r.type=Json::OBJ; r.o["type"]=Json::str("pong"); sendAll(fd,r.dump()+"\n");
        } else if(t=="get_chain"||t=="get_mempool"||t=="get_peers"){
            Json r; r.type=Json::OBJ;
            if(t=="get_chain"){ lock_guard<mutex> lock(g_mu);
                r.o["type"]=Json::str("chain"); r.o["blocks"]=chainToJson(g_chain); }
            else if(t=="get_mempool"){ lock_guard<mutex> lock(g_mu);
                r.o["type"]=Json::str("mempool"); Json arr; arr.type=Json::ARR;
                for(auto&tx:g_mempool) arr.a.push_back(txToJson(tx)); r.o["txs"]=arr; }
            else { lock_guard<mutex> lock(g_ban_mu);
                r.o["type"]=Json::str("peers"); Json arr; arr.type=Json::ARR;
                for(auto&x:g_peers) arr.a.push_back(Json::str(x)); r.o["peers"]=arr; }
            sendAll(fd,r.dump()+"\n");
        } else if(t=="chain"||t=="mempool"||t=="tx"||t=="block"){
            lock_guard<mutex> lock(g_mu);
            if(t=="chain"){ vector<Block> cand; auto* bl=msg.get("blocks");
                if(bl&&chainFromJson(*bl,cand)&&replaceChainLocked(cand))
                    cout<<"[P2P] Rantai diperbarui ke tinggi "<<g_chain.back().index<<"\n"<<flush; }
            else if(t=="mempool"){ auto* txs=msg.get("txs");
                if(txs&&txs->type==Json::ARR&&txs->a.size()<=1000)
                    for(auto&tj:txs->a){ Tx tx; if(txFromJson(tj,tx)) addTxLocked(tx); } }
            else if(t=="tx"){ Tx tx; auto* tj=msg.get("tx");
                if(tj&&txFromJson(*tj,tx)) addTxLocked(tx); }
            else { Block b; auto* bj=msg.get("block");
                if(bj&&blockFromJson(*bj,b)){ vector<Block> cand=g_chain; cand.push_back(b); replaceChainLocked(cand); } }
        } else known=false;
        if(!known){ strikePeer(peerIp); break; }
    }
    close(fd);
}
static void handleConn(int fd, const string& peerIp){
    timeval tv{10,0}; setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&tv,sizeof(tv));
    setsockopt(fd,SOL_SOCKET,SO_SNDTIMEO,&tv,sizeof(tv));
    string data; char buf[65536];
    // baca sampai header HTTP lengkap / baris JSON lengkap / body cukup
    size_t contentLen=0; bool isHttp=false, decided=false;
    while(data.size()<=MAX_MSG){
        ssize_t n=recv(fd,buf,sizeof(buf),0);
        if(n<=0) break;
        data.append(buf,n);
        if(!decided && data.size()>=4){ isHttp = data.rfind("GET ",0)==0||data.rfind("POST",0)==0; decided=true; }
        if(isHttp){
            size_t hp=data.find("\r\n\r\n");
            if(hp!=string::npos){
                string head=data.substr(0,hp);
                if(hp>16384){ close(fd); return; }
                // tolak request smuggling: chunked / Content-Length ganda
                string low=head;
                for(char& ch: low) ch=tolower((unsigned char)ch);
                if(low.find("transfer-encoding:")!=string::npos){ close(fd); return; }
                size_t firstCl=low.find("content-length:");
                if(firstCl!=string::npos && low.find("content-length:",firstCl+1)!=string::npos){
                    close(fd); return;
                }
                size_t cp=head.find("Content-Length:");
                if(cp==string::npos) cp=head.find("content-length:");
                if(cp!=string::npos){
                    string v=head.substr(cp+15, head.find("\r\n",cp)-cp-15);
                    long long parsed;
                    size_t b=v.find_first_not_of(" \t"), e2=v.find_last_not_of(" \t\r");
                    if(b==string::npos||!parseLL(v.substr(b,e2-b+1),parsed)||parsed<0||parsed>256*1024){
                        close(fd); return;
                    }
                    contentLen=(size_t)parsed;
                }
                if(data.size()>=hp+4+contentLen) break;
            }
        } else if(data.find('\n')!=string::npos) break;
    }
    if(data.size()>MAX_MSG){ close(fd); return; }
    if(isHttp){
        istringstream hs(data); string method,path; hs>>method>>path;
        size_t hp=data.find("\r\n\r\n");
        string body=hp==string::npos?"":data.substr(hp+4);
        Json resp; resp.type=Json::OBJ; int code=200;
        if(!rateOk(peerIp, method=="POST"?60:300)){
            resp.o["ok"]=Json::boolean(false); code=429;
            string payload=resp.dump();
            ostringstream out;
            out<<"HTTP/1.1 429 Too Many Requests\r\nContent-Type: application/json\r\nContent-Length: "
               <<payload.size()<<"\r\nConnection: close\r\n\r\n"<<payload;
            sendAll(fd,out.str()); close(fd); return;
        }
        lock_guard<mutex> lock(g_mu);
        if(method=="GET"&&path=="/chain"){
            resp.o["blocks"]=chainToJson(g_chain); resp.o["height"]=Json::num(g_chain.back().index);
        } else if(method=="GET"&&path.rfind("/balance/",0)==0){
            string addr=path.substr(9);
            if(!validAddress(addr)){ resp.o["ok"]=Json::boolean(false); code=400; }
            else {
                long long total = balances(g_chain)[addr];
                long long spendable = spendableBalances(g_chain, g_chain.back().index + 1)[addr];
                for (auto& t : g_mempool) if (t.sender == addr) spendable -= t.amount;
                resp.o["balance"]=Json::num(total);
                resp.o["spendable"]=Json::num(max(0LL, spendable));
                resp.o["immature"]=Json::num(max(0LL, total - spendableBalances(g_chain, g_chain.back().index + 1)[addr]));
                resp.o["maturity_blocks"]=Json::num(COINBASE_MATURITY);
                resp.o["height"]=Json::num(g_chain.back().index);
            }
        } else if(method=="GET"){
            resp.o["service"]=Json::str("ChineseTahil"); resp.o["height"]=Json::num(g_chain.back().index);
        } else if(method=="POST"&&path=="/tx"){
            Json j; Tx t; bool ok=parseJson(body,j)&&txFromJson(j,t)&&addTxLocked(t);
            resp.o["ok"]=Json::boolean(ok);
        } else if(method=="POST"&&path=="/block"){
            Json j; Block b; bool ok=false;
            if(parseJson(body,j)&&blockFromJson(j,b)){
                vector<Block> cand=g_chain; cand.push_back(b);
                ok=validateChain(cand);
                if(ok){ g_chain=cand; saveChain(g_chain);
                    set<string> inc; for(auto&t:b.txs)inc.insert(t.txid());
                    vector<Tx> keep; for(auto&t:g_mempool) if(!inc.count(t.txid())) keep.push_back(t);
                    g_mempool=keep; }
            }
            resp.o["ok"]=Json::boolean(ok); resp.o["height"]=Json::num(g_chain.back().index);
        } else { resp.o["ok"]=Json::boolean(false); code=404; }
        string payload=resp.dump();
        ostringstream out;
        out<<"HTTP/1.1 "<<code<<(code==200?" OK":code==400?" Bad Request":" Not Found")
           <<"\r\nContent-Type: application/json\r\nX-Content-Type-Options: nosniff\r\nCache-Control: no-store\r\n"
           <<"Content-Length: "<<payload.size()<<"\r\nConnection: close\r\n\r\n"<<payload;
        sendAll(fd,out.str());
    } else {
        if(!rateOk(peerIp,60)){ close(fd); return; }  // P2P juga dibatasi, bukan cuma HTTP
        Json msg;
        if(parseJson(data,msg)){
            auto* type=msg.get("type");
            string t=type?type->s:"";
            lock_guard<mutex> lock(g_mu);
            if(t=="get_chain"){
                Json resp; resp.type=Json::OBJ; resp.o["type"]=Json::str("chain");
                resp.o["blocks"]=chainToJson(g_chain);
                sendAll(fd,resp.dump()+"\n");
            } else if(t=="chain"){
                vector<Block> cand; auto* bl=msg.get("blocks");
                if(bl&&chainFromJson(*bl,cand)&&replaceChainLocked(cand))
                    cout<<"[P2P] Rantai diperbarui ke tinggi "<<g_chain.back().index<<"\n"<<flush;
            } else if(t=="tx"){
                Tx tx; auto* tj=msg.get("tx");
                if(tj&&txFromJson(*tj,tx)) addTxLocked(tx);
            } else if(t=="block"){
                Block b; auto* bj=msg.get("block");
                if(bj&&blockFromJson(*bj,b)){ vector<Block> cand=g_chain; cand.push_back(b); replaceChainLocked(cand); }
            }
        }
    }
    close(fd);
}
static bool syncFromPeer(const string& host,int port,int myPort=8334){
    addrinfo hints{},*res=nullptr; hints.ai_socktype=SOCK_STREAM;
    if(getaddrinfo(host.c_str(),to_string(port).c_str(),&hints,&res)!=0) return false;
    int fd=socket(res->ai_family,res->ai_socktype,res->ai_protocol);
    timeval tv{10,0}; setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&tv,sizeof(tv));
    setsockopt(fd,SOL_SOCKET,SO_SNDTIMEO,&tv,sizeof(tv));
    if(connect(fd,res->ai_addr,res->ai_addrlen)!=0){ close(fd); freeaddrinfo(res); return false; }
    freeaddrinfo(res);
    sendAll(fd,versionMsg(myPort).dump()+"\n");
    string buf; Json msg;
    if(!readLineMsg(fd,buf,msg)||!validVersion(msg)){ close(fd); return false; }
    if(!readLineMsg(fd,buf,msg)){ close(fd); return false; }
    auto* at=msg.get("type"); auto* am=msg.get("magic");
    if(!at||at->s!="verack"||!am||am->s!=NETWORK_MAGIC){ close(fd); return false; }
    sendAll(fd,"{\"type\": \"get_chain\"}\n");
    if(!readLineMsg(fd,buf,msg)){ close(fd); return false; }
    auto* bl=msg.get("blocks"); vector<Block> cand;
    bool changed=false;
    if(bl&&chainFromJson(*bl,cand)){
        lock_guard<mutex> lock(g_mu); changed=replaceChainLocked(cand);
    }
    sendAll(fd,"{\"type\": \"get_mempool\"}\n");
    if(readLineMsg(fd,buf,msg)){
        auto* txs=msg.get("txs");
        if(txs&&txs->type==Json::ARR){
            lock_guard<mutex> lock(g_mu);
            for(auto&tj:txs->a){ Tx tx; if(txFromJson(tj,tx)) addTxLocked(tx); }
        }
    }
    close(fd);
    { lock_guard<mutex> lock(g_ban_mu); g_peers.insert(host+":"+to_string(port)); }
    return changed;
}
static void serveListener(int port,bool p2p){
    int srv=socket(AF_INET,SOCK_STREAM,0);
    int on=1; setsockopt(srv,SOL_SOCKET,SO_REUSEADDR,&on,sizeof(on));
    sockaddr_in addr{}; addr.sin_family=AF_INET;
    addr.sin_addr.s_addr=p2p?INADDR_ANY:htonl(INADDR_LOOPBACK);  // API hanya localhost (Caddy)
    addr.sin_port=htons(port);
    if(bind(srv,(sockaddr*)&addr,sizeof(addr))!=0||listen(srv,16)!=0){
        cerr<<"Gagal bind port "<<port<<": "<<strerror(errno)<<"\n"; return; }
    cout<<(p2p?"[P2P] Node ChineseTahil hidup di port ":"[API] HTTP ChineseTahil di 127.0.0.1:")
        <<port<<", tinggi "<<g_chain.back().index<<"\n"<<flush;
    atomic<int> peers{0};
    while(true){
        sockaddr_in peer{}; socklen_t plen=sizeof(peer);
        int fd=accept(srv,(sockaddr*)&peer,&plen);
        if(fd<0) continue;
        char ipbuf[64]={0};
        inet_ntop(AF_INET,&peer.sin_addr,ipbuf,sizeof(ipbuf));
        string ip=ipbuf;
        if(peers>=32||isBanned(ip)){ close(fd); continue; }
        { lock_guard<mutex> lock(g_ban_mu);
          if(g_conn_per_ip[ip]>=4){ close(fd); continue; }
          g_conn_per_ip[ip]++; }
        peers++;
        thread([fd,&peers,ip,p2p,port]{
            try{ if(p2p) handleP2P(fd,ip,port); else handleConn(fd,ip); }
            catch(...){ close(fd); }
            peers--;
            lock_guard<mutex> lock(g_ban_mu);
            if(g_conn_per_ip[ip]>0) g_conn_per_ip[ip]--;
        }).detach();
    }
}
static int runNode(int p2pPort,int apiPort,const string& peer){
    { lock_guard<mutex> lock(g_mu); g_chain=loadChain();
      if(!validateChain(g_chain)) g_chain={genesis()}; }
    if(!peer.empty()){
        size_t c=peer.rfind(':');
        if(c!=string::npos) { long long pp; if (parseLL(peer.substr(c+1),pp) && pp>=1 && pp<=65535) syncFromPeer(peer.substr(0,c),(int)pp,p2pPort); }
    }
    if(apiPort>0) thread([apiPort]{ serveListener(apiPort,false); }).detach();
    if(p2pPort>0) serveListener(p2pPort,true);
    else { while(true) this_thread::sleep_for(chrono::seconds(3600)); }
    return 0;
}

int main(int argc, char** argv) {
    string cmd = argc > 1 ? argv[1] : "help";
    if (cmd == "genesis") {
        Block g = genesis();
        cout << "Genesis #" << g.index << " hash " << g.hash << " nonce " << g.nonce << "\n";
        return 0;
    }
    if (cmd == "wallet") {
        Wallet w = Wallet::generate();
        cout << "Alamat : " << w.address << "\n";
        cout << "Pubkey : " << hexOf(w.pub) << "\n";
        cout << "Private key tersimpan hanya bila lu menyimpannya sendiri.\n";
        return 0;
    }
    if (cmd == "mine") {
        string addr = argc > 2 ? argv[2] : Wallet::generate().address;
        if (!validAddress(addr)) { cerr << "Alamat miner tidak valid\n"; return 1; }
        vector<Block> chain = {genesis()};
        long long countLL = 1;
        if (argc > 3 && (!parseLL(argv[3], countLL) || countLL < 1 || countLL > 100000)) {
            cerr << "Jumlah blok tidak valid\n"; return 1;
        }
        int count = (int)countLL;
        for (int i = 0; i < count; i++) {
            Block b;
            b.index = chain.size(); b.prevHash = chain.back().hash;
            b.timestamp = time(nullptr); b.difficulty = nextDifficulty(chain);
            b.txs = {coinbase(addr, b.index)};
            b.merkle = merkleRoot(b.txs);
            string target(b.difficulty, '0');
            auto start = time(nullptr);
            while (true) {
                b.hash = b.computeHash();
                if (b.hash.rfind(target, 0) == 0) break;
                b.nonce++;
            }
            cout << "Blok #" << b.index << " " << b.hash << " nonce " << b.nonce
                 << " reward " << blockReward(b.index) / UNIT << " CT ke " << addr
                 << " (" << time(nullptr) - start << " dtk)\n";
            chain.push_back(b);
        }
        return 0;
    }
    if (cmd == "miner") {
        // penambang terus-menerus: ambil mempool, rakit blok, cari nonce, simpan
        string addr = argc > 2 ? argv[2] : Wallet::generate().address;
        if (!validAddress(addr)) { cerr << "Alamat miner tidak valid\n"; return 1; }
        auto chain = loadChain();
        if (!validateChain(chain)) chain = {genesis()};
        cout << "Miner ChineseTahil jalan. Reward ke " << addr << " | tinggi " << chain.back().index << "\n";
        while (true) {
            Block b;
            b.index = chain.size(); b.prevHash = chain.back().hash;
            b.timestamp = time(nullptr); b.difficulty = nextDifficulty(chain);
            b.txs = {coinbase(addr, b.index)};
            ifstream mp("data/mempool.txt"); string line;
            auto bal = spendableBalances(chain, chain.back().index + 1);
            map<string,long long> nonces; set<string> seen;
            for (auto& bl : chain) for (auto& x : bl.txs) {
                seen.insert(x.txid());
                if (x.sender != "COINBASE") nonces[x.sender] = x.nonce + 1;
            }
            int mpLines = 0;
            while (getline(mp, line) && ++mpLines <= 10000) if (!line.empty() && line.size() <= 4096 && b.txs.size() < 100) {
                Tx t;
                if (!parseTx(line, t)) continue;
                if (t.sender=="COINBASE" || !validAddress(t.sender) || !validAddress(t.recipient)) continue;
                if (t.amount<=0 || t.amount>MAX_SUPPLY || t.nonce!=nonces[t.sender]) continue;
                if (seen.count(t.txid())) continue;
                if (verifyTx(t) && bal[t.sender] >= t.amount) {
                    b.txs.push_back(t); seen.insert(t.txid());
                    bal[t.sender] -= t.amount; bal[t.recipient] += t.amount; nonces[t.sender]++;
                }
            }
            b.merkle = merkleRoot(b.txs);
            string target(b.difficulty, '0');
            long long tries = 0; auto start = time(nullptr);
            while (true) {
                b.hash = b.computeHash(); tries++;
                if (b.hash.rfind(target, 0) == 0) break;
                b.nonce++;
            }
            chain.push_back(b); saveChain(chain);
            remove("data/mempool.txt");
            long long secs = max(1LL, (long long)time(nullptr) - start);
            cout << "Blok #" << b.index << " " << b.hash.substr(0, 16) << "... tx " << b.txs.size()
                 << " hashrate ~" << tries / secs << " H/s reward " << blockReward(b.index) / UNIT << " CT\n" << flush;
        }
    }
    if (cmd == "send") {
        // send <privhex> <alamat tujuan> <jumlah CT> (privhex terlihat di riwayat shell: hati-hati)
        if (argc < 5) { cerr << "Pakai: send <privhex> <tujuan> <CT>\n"; return 1; }
        Wallet w = Wallet::fromHex(argv[2]);
        Tx t; t.sender = w.address; t.recipient = argv[3];
        if (!validAddress(t.recipient)) { cerr << "Alamat tujuan tidak valid\n"; return 1; }
        {   // parse desimal persis ke li, tanpa float
            string v = argv[4]; size_t dot = v.find('.');
            string whole = dot==string::npos ? v : v.substr(0,dot);
            string frac = dot==string::npos ? "" : v.substr(dot+1);
            long long wv = 0, fv = 0;
            if (frac.size() > 3 || (whole.empty() && frac.empty())
                || (!whole.empty() && !parseLL(whole, wv))
                || (!frac.empty() && !parseLL(frac + string(3-frac.size(),'0'), fv))
                || wv < 0 || wv > 1000000) { cerr << "Jumlah tidak valid\n"; return 1; }
            t.amount = wv * UNIT + fv;
            if (t.amount <= 0 || t.amount > MAX_SUPPLY) { cerr << "Jumlah tidak valid\n"; return 1; }
        }
        t.pubkey = hexOf(w.pub);
        auto chain = loadChain();
        if (!validateChain(chain)) { cerr << "Rantai lokal tidak valid\n"; return 1; }
        long long n = 0;
        for (auto& b : chain) for (auto& x : b.txs) if (x.sender == w.address) n = max(n, x.nonce + 1);
        t.nonce = n;
        if (spendableBalances(chain, chain.back().index + 1)[w.address] < t.amount) { cout << "Saldo matang tidak cukup (coinbase matang sesudah 100 blok).\n"; return 1; }
        signTx(w, t);
        mkdir("data", 0700);
        ofstream mp("data/mempool.txt", ios::app);
        mp << txLine(t) << "\n";
        cout << "Transaksi " << t.txid().substr(0, 16) << "... masuk mempool, menunggu penambang.\n";
        return 0;
    }
    if (cmd == "balance") {
        auto chain = loadChain();
        if (!validateChain(chain)) { cerr << "Rantai lokal tidak valid\n"; return 1; }
        string addr = argc > 2 ? argv[2] : "";
        long long total = balances(chain)[addr];
        long long spendable = spendableBalances(chain, chain.back().index + 1)[addr];
        cout << addr << " = " << total / (double)UNIT << " CT (matang "
             << spendable / (double)UNIT << " CT, belum matang "
             << (total - spendable) / (double)UNIT << " CT)\n";
        return 0;
    }
    if (cmd == "explorer") {
        auto chain = loadChain();
        for (auto& b : chain)
            cout << "#" << b.index << " " << b.hash.substr(0, 16) << "... tx " << b.txs.size()
                 << " nonce " << b.nonce << " kesulitan " << b.difficulty << "\n";
        cout << "Total blok: " << chain.size() << " | Valid: " << (validateChain(chain) ? "ya" : "tidak") << "\n";
        return 0;
    }
    if (cmd == "node" || cmd == "api") {
        int port = cmd=="node" ? 8334 : 8333;  // P2P 8334, API 8333
        int apiPort = cmd=="node" ? 8333 : 0;
        string peer;
        for (int i = 2; i < argc; i++) {
            string a = argv[i];
            if (a == "--port" && i + 1 < argc) {
                long long pv; if (!parseLL(argv[++i], pv) || pv < 1 || pv > 65535) {
                    cerr << "Port tidak valid\n"; return 1;
                } port = (int)pv;
            }
            else if (a == "--api-port" && i + 1 < argc) {
                long long pv; if (!parseLL(argv[++i], pv) || pv < 0 || pv > 65535) {
                    cerr << "Port API tidak valid\n"; return 1;
                } apiPort = (int)pv;
            }
            else if (a == "--peer" && i + 1 < argc) peer = argv[++i];
        }
        if (cmd == "api") return runNode(0, port, peer);
        return runNode(port, apiPort, peer);
    }
    cout << "ChineseTahil Core (C++)\nPerintah: genesis | wallet | mine [alamat] [jumlah] | miner [alamat] | send <privhex> <tujuan> <CT> | balance <alamat> | explorer | node --port 8334 [--api-port 8333] [--peer host:8334] | api --port 8333\n";
    return 0;
}
