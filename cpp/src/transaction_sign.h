#pragma once
// Modul: Tanda tangan ECDSA RFC6979 low-S dan verifikasi transaksi.
// Kode dipindahkan apa adanya dari main.cpp (refactor struktur,
// tanpa perubahan konsensus/perilaku).
#include "transaction.h"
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
    if (tx.sig.size() != 2 || !isLowerHex(tx.sig[0], 64)
        || !isLowerHex(tx.sig[1], 64)) return false;
    if (!isLowerHex(tx.pubkey, 66)) return false;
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
