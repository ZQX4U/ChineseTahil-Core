#pragma once
// Modul: Wallet, transaksi, coinbase, hex, Merkle root.
// Kode dipindahkan apa adanya dari main.cpp (refactor struktur,
// tanpa perubahan konsensus/perilaku).
#include "common.h"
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
            // Escape pendek + DEL persis json.dumps Python: byte kanonik
            // (digest/ukuran blok) wajib identik antar-implementasi untuk
            // string apa pun, bukan hanya alamat/hex ASCII yang sah.
            else if (c == '\b') { out += "\\b"; i++; }
            else if (c == '\f') { out += "\\f"; i++; }
            else if (c == '\n') { out += "\\n"; i++; }
            else if (c == '\r') { out += "\\r"; i++; }
            else if (c == '\t') { out += "\\t"; i++; }
            else if (c < 0x20 || c == 0x7f) { char b[8]; snprintf(b, sizeof(b), "\\u%04x", c); out += b; i++; }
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
        // Chain ID hanya pada regtest: digest/txid transaksi regtest
        // berbeda dari mainnet, jadi transaksi regtest ditolak node
        // mainnet (txid/tanda tangan tidak cocok) dan sebaliknya.
        // Kanonik mainnet tidak berubah sama sekali.
        if (regtestMode()) o << ",\"chain_id\":\"CT-REGTEST-1\"";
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
        if (regtestMode()) o << ",\"chain_id\":\"CT-REGTEST-1\"";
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
// Encoding konsensus pubkey/sig kanonik: hex huruf kecil saja.
// Bentuk huruf besar adalah representasi non-kanonik dari nilai yang
// sama dan harus ditolak, bukan dinormalisasi diam-diam.
static bool isLowerHex(const string& h, size_t chars = 0) {
    if (chars && h.size() != chars) return false;
    if (h.size() % 2) return false;
    for (char c : h)
        if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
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
