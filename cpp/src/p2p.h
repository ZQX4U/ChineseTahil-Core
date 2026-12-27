#pragma once
// Modul: Jaringan P2P 8334: handshake, relay, orphan, ban peer, handler pesan.
// Kode dipindahkan apa adanya dari main.cpp (refactor struktur,
// tanpa perubahan konsensus/perilaku).
//
// Enkripsi P2P opsional "enc1": negosiasi lewat caps+epk pada pesan
// version yang sudah ada; peer lama (tanpa enc1/epk sah, termasuk
// wallet Android/iPhone lama) tetap dilayani teks biasa persis seperti
// sebelumnya. Ini enkripsi oportunistik TANPA identitas node: kunci
// ephemeral X25519 per koneksi, tanpa pinning/sertifikat, sehingga
// melindungi dari penyadap pasif tetapi BUKAN dari MITM aktif yang
// mengganti epk di tengah jalan. Jangan klaim terautentikasi.
#include "mempool.h"
#include "json.h"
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
    // Jangan reset global: penyerang yang memutar IP/XFF sampai peta
    // penuh tidak boleh menghapus jatah semua pengguna lain. Buang
    // hanya entri kedaluwarsa; bila masih penuh, buang yang tertua.
    if (g_rate.size() > 10000) {
        for (auto it = g_rate.begin(); it != g_rate.end();) {
            if (now - it->second.first >= 60) it = g_rate.erase(it);
            else ++it;
        }
        while (g_rate.size() > 10000) {
            auto oldest = g_rate.begin();
            for (auto it = g_rate.begin(); it != g_rate.end(); ++it)
                if (it->second.first < oldest->second.first) oldest = it;
            g_rate.erase(oldest);
        }
    }
    auto& e = g_rate[ip + "|" + bucket];
    if (now - e.first >= 60) e = {now, 0};
    e.second += cost;
    return e.second <= limit;
}
// P2P 8334 terpisah dari API HTTP 8333 (localhost belakang Caddy), gaya Bitcoin
static const char* NETWORK_MAGIC = "CTAHIL";
// Magic regtest berbeda: peer regtest dan mainnet saling menolak
// handshake, jadi rantai uji tidak dapat bocor lewat P2P.
static const char* networkMagic() {
    return regtestMode() ? "CTREGTEST" : NETWORK_MAGIC;
}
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
    // Sama seperti rate limit: jangan hapus semua ban sekaligus.
    if (g_bans.size() > 10000) {
        long long now = time(nullptr);
        for (auto it = g_bans.begin(); it != g_bans.end();) {
            if (it->second.second <= now && it->second.first == 0)
                it = g_bans.erase(it);
            else ++it;
        }
        while (g_bans.size() > 10000) g_bans.erase(g_bans.begin());
    }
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
// epkHex kosong = version teks biasa persis perilaku lama (tanpa caps
// enc1, tanpa field epk). Initiator selalu menawarkan epk ephemeral;
// responder hanya membalas epk bila initiator menawarkan enc1+epk sah
// dan penurunan kunci berhasil (lihat handleP2P).
static Json versionMsg(int myPort, const string& epkHex = "") {
    Json m; m.type = Json::OBJ;
    lock_guard<mutex> lock(g_mu);
    reloadLocked();
    m.o["type"] = Json::str("version"); m.o["magic"] = Json::str(networkMagic());
    m.o["version"] = Json::num(PROTOCOL_VERSION);
    m.o["height"] = Json::num(g_chain.back().index);
    m.o["tip"] = Json::str(g_chain.back().hash);
    m.o["port"] = Json::num(myPort);
    Json caps; caps.type = Json::ARR;
    caps.a = {Json::str("range"), Json::str("peers"), Json::str("orphan")};
    if (!epkHex.empty()) {
        caps.a.push_back(Json::str("enc1"));
        m.o["epk"] = Json::str(epkHex);
    }
    m.o["caps"] = caps;
    return m;
}
static bool validVersion(const Json& m) {
    auto *t = m.get("type"), *mg = m.get("magic"), *v = m.get("version"),
         *h = m.get("height"), *tip = m.get("tip");
    return t && t->type == Json::STR && t->s == "version"
        && mg && mg->type == Json::STR && mg->s == networkMagic()
        && v && v->type == Json::NUM && v->n >= 1
        // Batas tinggi sama batas panjang rantai: klaim LLONG_MAX
        // ditolak di handshake, bukan overflow pada claimedHeight+1.
        && h && h->type == Json::NUM && h->n >= 0 && h->n < 1000000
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
// ---- Enkripsi P2P opsional enc1 (lihat catatan batas di kepala file) ----
// Skema: X25519 ephemeral (OpenSSL EVP) -> HKDF-SHA256 (RFC 5869, di
// atas hmacSha256 yang sudah ada di transaction_sign.h) -> dua kunci AES-256-GCM terpisah per arah
// (initiator->responder dan responder->initiator). Salt dan info HKDF
// mengikat magic CTAHIL dan kedua epk (urutan initiator, responder),
// jadi kunci terikat transkrip negosiasi koneksi ini. Nonce GCM 12
// byte = 4 byte nol || counter 64-bit big-endian per arah mulai 0;
// AAD = "CTAHIL|i2r|" atau "CTAHIL|r2i|" || counter big-endian.
// Frame sesudah handshake: satu baris JSON
// {"type":"enc","n":counter,"ct":base64(ciphertext||tag16)} dengan
// plaintext = JSON pesan lama persis. Counter wajib persis berurutan.
static string b64Encode(const vector<uint8_t>& in) {
    static const char* A =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    string out;
    for (size_t i = 0; i < in.size(); i += 3) {
        size_t rem = in.size() - i;
        uint32_t v = (uint32_t)in[i] << 16;
        if (rem > 1) v |= (uint32_t)in[i + 1] << 8;
        if (rem > 2) v |= in[i + 2];
        out += A[(v >> 18) & 63]; out += A[(v >> 12) & 63];
        out += rem > 1 ? A[(v >> 6) & 63] : '=';
        out += rem > 2 ? A[v & 63] : '=';
    }
    return out;
}
static bool b64DecodeStrict(const string& s, vector<uint8_t>& out) {
    out.clear();
    if (s.empty() || s.size() % 4) return false;
    auto val = [](char c) -> int {
        if (c >= 'A' && c <= 'Z') return c - 'A';
        if (c >= 'a' && c <= 'z') return c - 'a' + 26;
        if (c >= '0' && c <= '9') return c - '0' + 52;
        if (c == '+') return 62;
        if (c == '/') return 63;
        return -1;
    };
    size_t pad = 0;
    if (s.back() == '=') pad++;
    if (s.size() >= 2 && s[s.size() - 2] == '=') pad++;
    for (size_t i = 0; i < s.size(); i += 4) {
        int v[4];
        for (int k = 0; k < 4; k++) {
            char c = s[i + k];
            if (c == '=') {
                if (i + 4 != s.size() || k < 2) return false;
                v[k] = 0;
            } else {
                v[k] = val(c);
                if (v[k] < 0) return false;
            }
        }
        uint32_t x = ((uint32_t)v[0] << 18) | ((uint32_t)v[1] << 12)
                   | ((uint32_t)v[2] << 6) | (uint32_t)v[3];
        out.push_back((uint8_t)(x >> 16));
        out.push_back((uint8_t)(x >> 8));
        out.push_back((uint8_t)x);
    }
    out.resize(out.size() - pad);
    // kanonik saja: bit sisa pada karakter terakhir wajib nol
    return b64Encode(out) == s;
}
static bool hkdfSha256(const vector<uint8_t>& ikm,
                       const vector<uint8_t>& salt,
                       const vector<uint8_t>& info, size_t len,
                       vector<uint8_t>& out) {
    if (len == 0 || len > 255 * 32) return false;
    vector<uint8_t> prk = hmacSha256(
        salt.empty() ? vector<uint8_t>(32, 0) : salt, ikm);
    out.clear();
    vector<uint8_t> t;
    for (uint8_t i = 1; out.size() < len; i++) {
        vector<uint8_t> msg = t;
        msg.insert(msg.end(), info.begin(), info.end());
        msg.push_back(i);
        t = hmacSha256(prk, msg);
        out.insert(out.end(), t.begin(), t.end());
    }
    out.resize(len);
    OPENSSL_cleanse(prk.data(), prk.size());
    return true;
}
struct EphemeralKey {
    EVP_PKEY* pkey = nullptr;
    vector<uint8_t> pub;  // 32 byte X25519
    EphemeralKey() = default;
    EphemeralKey(const EphemeralKey&) = delete;
    EphemeralKey& operator=(const EphemeralKey&) = delete;
    ~EphemeralKey() { EVP_PKEY_free(pkey); }
    string pubHex() const { return hexOf(pub); }  // hex huruf kecil 64
    static bool generate(EphemeralKey& out) {
        EVP_PKEY_CTX* ctx = EVP_PKEY_CTX_new_id(EVP_PKEY_X25519, nullptr);
        if (!ctx) return false;
        EVP_PKEY* k = nullptr;
        bool ok = EVP_PKEY_keygen_init(ctx) > 0
               && EVP_PKEY_keygen(ctx, &k) > 0 && k;
        EVP_PKEY_CTX_free(ctx);
        if (!ok) { EVP_PKEY_free(k); return false; }
        vector<uint8_t> pub(32);
        size_t len = pub.size();
        if (EVP_PKEY_get_raw_public_key(k, pub.data(), &len) != 1
            || len != 32) {
            EVP_PKEY_free(k); return false;
        }
        EVP_PKEY_free(out.pkey);
        out.pkey = k; out.pub = pub;
        return true;
    }
};
// Tawaran sah hanya bila caps memuat "enc1" DAN epk hex huruf kecil
// persis 64 char. Selain itu (peer lama, epk rusak/huruf besar, caps
// tanpa enc1) pemanggil WAJIB jatuh ke teks biasa, bukan memutus.
static bool peerOffersEnc(const Json& version, vector<uint8_t>& epkOut) {
    auto* caps = version.get("caps");
    auto* epk = version.get("epk");
    if (!caps || caps->type != Json::ARR || !epk || epk->type != Json::STR)
        return false;
    bool has = false;
    for (auto& c : caps->a)
        if (c.type == Json::STR && c.s == "enc1") has = true;
    if (!has || !isLowerHex(epk->s, 64)) return false;
    epkOut = unhex(epk->s);
    return epkOut.size() == 32;
}
struct EncSession {
    bool active = false;
    bool initiator = false;
    array<uint8_t, 32> sendKey{}, recvKey{};
    uint64_t sendCtr = 0, recvCtr = 0;
    EncSession() = default;
    EncSession(const EncSession&) = delete;
    EncSession& operator=(const EncSession&) = delete;
    ~EncSession() {
        OPENSSL_cleanse(sendKey.data(), sendKey.size());
        OPENSSL_cleanse(recvKey.data(), recvKey.size());
    }
};
// ECDH + HKDF. Gagal (termasuk epk titik orde rendah yang menghasilkan
// shared secret nol) mengembalikan false dan out tetap tidak aktif,
// sehingga pemanggil jatuh ke teks biasa sebelum mode disepakati.
static bool deriveEncSession(const EphemeralKey& mine,
                             const vector<uint8_t>& peerEpk,
                             bool initiator, EncSession& out) {
    if (!mine.pkey || mine.pub.size() != 32 || peerEpk.size() != 32)
        return false;
    EVP_PKEY* peer = EVP_PKEY_new_raw_public_key(
        EVP_PKEY_X25519, nullptr, peerEpk.data(), peerEpk.size());
    if (!peer) return false;
    EVP_PKEY_CTX* ctx = EVP_PKEY_CTX_new(mine.pkey, nullptr);
    vector<uint8_t> shared(32);
    size_t slen = shared.size();
    bool ok = ctx && EVP_PKEY_derive_init(ctx) > 0
           && EVP_PKEY_derive_set_peer(ctx, peer) > 0
           && EVP_PKEY_derive(ctx, shared.data(), &slen) > 0 && slen == 32;
    EVP_PKEY_CTX_free(ctx);
    EVP_PKEY_free(peer);
    bool allZero = true;
    for (uint8_t b : shared) if (b) allZero = false;
    if (!ok || allZero) {
        OPENSSL_cleanse(shared.data(), shared.size());
        return false;
    }
    const vector<uint8_t>& initEpk = initiator ? mine.pub : peerEpk;
    const vector<uint8_t>& respEpk = initiator ? peerEpk : mine.pub;
    vector<uint8_t> saltIn(networkMagic(), networkMagic() + strlen(networkMagic()));
    saltIn.push_back(0);
    saltIn.insert(saltIn.end(), initEpk.begin(), initEpk.end());
    saltIn.insert(saltIn.end(), respEpk.begin(), respEpk.end());
    vector<uint8_t> salt = sha256(saltIn);
    auto infoFor = [&](const char* dir) {
        string prefix = string(networkMagic()) + " enc1 " + dir;
        vector<uint8_t> info(prefix.begin(), prefix.end());
        info.push_back(0);
        info.insert(info.end(), initEpk.begin(), initEpk.end());
        info.insert(info.end(), respEpk.begin(), respEpk.end());
        return info;
    };
    vector<uint8_t> kI2R, kR2I;
    ok = hkdfSha256(shared, salt, infoFor("initiator->responder"), 32, kI2R)
      && hkdfSha256(shared, salt, infoFor("responder->initiator"), 32, kR2I);
    OPENSSL_cleanse(shared.data(), shared.size());
    if (!ok) return false;
    const vector<uint8_t>& send = initiator ? kI2R : kR2I;
    const vector<uint8_t>& recv = initiator ? kR2I : kI2R;
    copy(send.begin(), send.end(), out.sendKey.begin());
    copy(recv.begin(), recv.end(), out.recvKey.begin());
    OPENSSL_cleanse(kI2R.data(), kI2R.size());
    OPENSSL_cleanse(kR2I.data(), kR2I.size());
    out.initiator = initiator;
    out.sendCtr = 0; out.recvCtr = 0;
    out.active = true;
    return true;
}
static array<uint8_t, 12> encNonce(uint64_t ctr) {
    array<uint8_t, 12> nonce{};
    for (int i = 0; i < 8; i++)
        nonce[4 + i] = (uint8_t)(ctr >> (56 - 8 * i));
    return nonce;
}
static vector<uint8_t> encAad(bool initiatorToResponder, uint64_t ctr) {
    string prefix = string(networkMagic())
                  + (initiatorToResponder ? "|i2r|" : "|r2i|");
    vector<uint8_t> aad(prefix.begin(), prefix.end());
    for (int i = 0; i < 8; i++) aad.push_back((uint8_t)(ctr >> (56 - 8 * i)));
    return aad;
}
static bool aesGcmEncrypt(const array<uint8_t, 32>& key,
                          const array<uint8_t, 12>& nonce,
                          const vector<uint8_t>& aad,
                          const string& plaintext,
                          vector<uint8_t>& ctTag) {
    EVP_CIPHER_CTX* ctx = EVP_CIPHER_CTX_new();
    if (!ctx) return false;
    vector<uint8_t> ct(plaintext.size());
    array<uint8_t, 16> tag{};
    int len = 0;
    bool ok = EVP_EncryptInit_ex(ctx, EVP_aes_256_gcm(), nullptr,
                                 nullptr, nullptr) == 1
        && EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_SET_IVLEN,
                               (int)nonce.size(), nullptr) == 1
        && EVP_EncryptInit_ex(ctx, nullptr, nullptr,
                              key.data(), nonce.data()) == 1
        && EVP_EncryptUpdate(ctx, nullptr, &len, aad.data(),
                             (int)aad.size()) == 1;
    if (ok && !plaintext.empty())
        ok = EVP_EncryptUpdate(ctx, ct.data(), &len,
                               (const uint8_t*)plaintext.data(),
                               (int)plaintext.size()) == 1
          && len == (int)plaintext.size();
    if (ok)
        ok = EVP_EncryptFinal_ex(ctx, ct.data() + ct.size(), &len) == 1
          && EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_GET_TAG,
                                 (int)tag.size(), tag.data()) == 1;
    EVP_CIPHER_CTX_free(ctx);
    if (!ok) return false;
    ctTag = ct;
    ctTag.insert(ctTag.end(), tag.begin(), tag.end());
    return true;
}
static bool aesGcmDecrypt(const array<uint8_t, 32>& key,
                          const array<uint8_t, 12>& nonce,
                          const vector<uint8_t>& aad,
                          const vector<uint8_t>& ctTag,
                          string& plaintext) {
    if (ctTag.size() < 16) return false;
    size_t ctLen = ctTag.size() - 16;
    EVP_CIPHER_CTX* ctx = EVP_CIPHER_CTX_new();
    if (!ctx) return false;
    vector<uint8_t> pt(ctLen);
    int len = 0;
    bool ok = EVP_DecryptInit_ex(ctx, EVP_aes_256_gcm(), nullptr,
                                 nullptr, nullptr) == 1
        && EVP_CIPHER_CTX_ctrl(ctx, EVP_CTRL_GCM_SET_IVLEN,
                               (int)nonce.size(), nullptr) == 1
        && EVP_DecryptInit_ex(ctx, nullptr, nullptr,
                              key.data(), nonce.data()) == 1
        && EVP_DecryptUpdate(ctx, nullptr, &len, aad.data(),
                             (int)aad.size()) == 1;
    if (ok && ctLen)
        ok = EVP_DecryptUpdate(ctx, pt.data(), &len, ctTag.data(),
                               (int)ctLen) == 1 && len == (int)ctLen;
    if (ok)
        ok = EVP_CIPHER_CTX_ctrl(
                 ctx, EVP_CTRL_GCM_SET_TAG, 16,
                 const_cast<uint8_t*>(ctTag.data() + ctLen)) == 1
          && EVP_DecryptFinal_ex(ctx, pt.data() + pt.size(), &len) == 1;
    EVP_CIPHER_CTX_free(ctx);
    if (!ok) return false;
    plaintext.assign((const char*)pt.data(), pt.size());
    return true;
}
static bool encEncryptFrame(EncSession& s, const string& plaintext,
                            string& frame) {
    if (!s.active || s.sendCtr > (uint64_t)INT64_MAX - 1) return false;
    vector<uint8_t> ctTag;
    if (!aesGcmEncrypt(s.sendKey, encNonce(s.sendCtr),
                       encAad(s.initiator, s.sendCtr), plaintext, ctTag))
        return false;
    frame = "{\"type\":\"enc\",\"n\":" + to_string(s.sendCtr)
          + ",\"ct\":\"" + b64Encode(ctTag) + "\"}";
    s.sendCtr++;
    return true;
}
// Counter salah/replay/lompat, tag/ciphertext rusak, base64 rusak,
// atau bentuk frame menyimpang semuanya false; pemanggil memperlakukan
// sebagai misbehavior (strike + putus), sama payload rusak.
static bool encDecryptFrame(EncSession& s, const Json& frame,
                            string& plaintext) {
    if (!s.active || frame.type != Json::OBJ || frame.o.size() != 3)
        return false;
    auto* type = frame.get("type");
    auto* n = frame.get("n");
    auto* ct = frame.get("ct");
    if (!type || type->type != Json::STR || type->s != "enc"
        || !n || n->type != Json::NUM || n->n < 0
        || (uint64_t)n->n != s.recvCtr
        || !ct || ct->type != Json::STR)
        return false;
    vector<uint8_t> ctTag;
    if (!b64DecodeStrict(ct->s, ctTag) || ctTag.size() < 16
        || ctTag.size() - 16 > MAX_MSG)
        return false;
    if (!aesGcmDecrypt(s.recvKey, encNonce(s.recvCtr),
                       encAad(!s.initiator, s.recvCtr), ctTag, plaintext))
        return false;
    s.recvCtr++;
    return true;
}
// Abstraksi koneksi peer: send/read pesan seragam teks biasa atau
// terenkripsi. Deadline anti-slowloris per pesan, batas MAX_MSG per
// baris frame, rate limit/ban/orphan/relay/fork-choice di pemanggil
// tidak berubah. Sesudah mode terenkripsi disepakati, pesan teks biasa
// (type bukan "enc") ditolak sebagai CT_MSG_BAD.
struct PeerConn {
    int fd;
    string buf;
    EncSession enc;
    explicit PeerConn(int f) : fd(f) {}
    PeerConn(const PeerConn&) = delete;
    PeerConn& operator=(const PeerConn&) = delete;
    bool sendRawLine(const string& line) { return sendAll(fd, line + "\n"); }
    bool sendMsg(const string& line) {
        if (!enc.active) return sendRawLine(line);
        // Frame terenkripsi wajib muat MAX_MSG (base64 mengembang
        // plaintext); pesan yang tidak muat tidak dikirim dan counter
        // tidak terpakai. Sinkron range 200 blok adalah jalur utama.
        size_t b64Len = 4 * ((line.size() + 16 + 2) / 3);
        size_t overhead = string("{\"type\":\"enc\",\"n\":,\"ct\":\"\"}").size()
                        + to_string(enc.sendCtr).size();
        if (line.size() > MAX_MSG || b64Len + overhead > MAX_MSG)
            return false;
        string frame;
        if (!encEncryptFrame(enc, line, frame)) return false;
        return sendRawLine(frame);
    }
    // Kirim pesan dari beberapa potongan tanpa menyalin gabungannya:
    // respons get_chain memakai string cache bersama apa adanya.
    // Jalur terenkripsi tetap menggabungkan (plaintext wajib utuh
    // untuk AES-GCM) dan tetap dibatasi MAX_MSG oleh sendMsg.
    bool sendMsgParts(const vector<const string*>& parts) {
        if (enc.active) {
            string joined;
            size_t total = 0;
            for (auto* part : parts) total += part->size();
            joined.reserve(total);
            for (auto* part : parts) joined += *part;
            return sendMsg(joined);
        }
        for (auto* part : parts)
            if (!sendAll(fd, *part)) return false;
        return sendAll(fd, "\n");
    }
    MsgStatus readRaw(Json& out, int deadlineSec = 10) {
        return readLineMsgStatus(fd, buf, out, deadlineSec);
    }
    MsgStatus readMsg(Json& out, int deadlineSec = 10) {
        Json raw;
        MsgStatus ms = readRaw(raw, deadlineSec);
        if (ms != CT_MSG_OK) return ms;
        if (!enc.active) { out = raw; return CT_MSG_OK; }
        string plaintext;
        if (!encDecryptFrame(enc, raw, plaintext)) return CT_MSG_BAD;
        out = Json();
        return (parseJson(plaintext, out) && out.type == Json::OBJ)
                   ? CT_MSG_OK : CT_MSG_BAD;
    }
};
// Jabat tangan sisi initiator (syncFromPeer + broadcastMsg): kirim
// version(+epk), baca version teks biasa peer, turunkan kunci bila
// peer sepakat enc1+epk sah, lalu baca verack terenkripsi bila
// sepakat / teks biasa bila tidak. Peer lama mengabaikan epk dan
// membalas version+verack teks biasa; jalur itu persis perilaku lama.
static bool initiatorHandshake(PeerConn& conn, int myPort,
                               Json& peerVersion) {
    EphemeralKey mine;
    bool offered = EphemeralKey::generate(mine);
    if (!conn.sendRawLine(
            versionMsg(myPort, offered ? mine.pubHex() : "").dump()))
        return false;
    if (conn.readRaw(peerVersion) != CT_MSG_OK
        || !validVersion(peerVersion))
        return false;
    vector<uint8_t> peerEpk;
    if (offered && peerOffersEnc(peerVersion, peerEpk))
        deriveEncSession(mine, peerEpk, true, conn.enc);
    // derive gagal: enc tetap tidak aktif -> verack dibaca teks biasa.
    Json ack;
    if (conn.readMsg(ack) != CT_MSG_OK) return false;
    auto* at = ack.get("type");
    auto* am = ack.get("magic");
    return at && at->type == Json::STR && at->s == "verack"
        && am && am->type == Json::STR && am->s == networkMagic();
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
                if (::connect(fd, res->ai_addr, res->ai_addrlen) == 0) {
                    PeerConn conn(fd);
                    Json m;
                    if (initiatorHandshake(conn, g_myP2pPort, m))
                        conn.sendMsg(line);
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
    if (g_orphans.empty()) return;
    set<string> knownHashes;
    for (auto& x : g_chain) knownHashes.insert(x.hash);
    bool progress = true;
    while (progress) {
        progress = false;
        for (auto it = g_orphans.begin(); it != g_orphans.end();) {
            Block b = it->second;
            if (knownHashes.count(b.hash)) {
                it = g_orphans.erase(it); continue;
            }
            if (b.prevHash == g_chain.back().hash) {
                vector<Block> cand = g_chain; cand.push_back(b);
                if (replaceChainLocked(cand)) {
                    knownHashes.insert(b.hash);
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
    PeerConn conn(fd);
    Json msg;
    if (conn.readRaw(msg) != CT_MSG_OK || !validVersion(msg)) {
        strikePeer(peerIp); close(fd); return;
    }
    string endpoint = peerIp;
    auto* pp = msg.get("port");
    if (pp && pp->type == Json::NUM && addPeer(peerIp, pp->n))
        endpoint = peerIp + ":" + to_string(pp->n);
    // Responder: sepakat enkripsi hanya bila initiator menawarkan
    // enc1+epk sah dan penurunan kunci berhasil; selain itu version
    // dan verack teks biasa persis perilaku lama (wallet lama aman).
    // Bila sepakat, version memuat epk responder dan verack sudah
    // terenkripsi (counter responder mulai 0).
    string myEpkHex;
    vector<uint8_t> peerEpk;
    if (peerOffersEnc(msg, peerEpk)) {
        EphemeralKey mine;
        if (EphemeralKey::generate(mine)
            && deriveEncSession(mine, peerEpk, false, conn.enc))
            myEpkHex = mine.pubHex();
    }
    conn.sendRawLine(versionMsg(myPort, myEpkHex).dump());
    Json ack; ack.type = Json::OBJ;
    ack.o["type"] = Json::str("verack"); ack.o["magic"] = Json::str(networkMagic());
    conn.sendMsg(ack.dump());
    while (true) {
        // Deadline absolut 30 dtk per pesan P2P (handshake 10 dtk):
        // koneksi sah bersifat singkat, slot tidak lama terikat peer diam.
        MsgStatus ms = conn.readMsg(msg, 30);
        if (ms == CT_MSG_EOF) break;
        if (ms == CT_MSG_BAD) { strikePeer(peerIp); break; }  // payload rusak = misbehavior
        auto* type = msg.get("type");
        string t = (type && type->type == Json::STR) ? type->s : "";
        // biaya rate sama Python: get_blocks bucket sinkron sendiri
        // (rantai >12 ribu blok butuh >60 batch/menit), pesan mahal
        // (chain/mempool besar) membayar lebih dari ping/tx biasa.
        bool rate;
        if (t == "get_blocks") rate = rateOk(peerIp, 600, 1, "p2p-sync");
        else if (t == "get_chain")
            // Rantai penuh: maks 3x/menit/IP (wallet sah hanya meminta
            // saat tip berubah, kira-kira sekali per blok).
            rate = rateOk(peerIp, 60, 20, "p2p-chain");
        else if (t == "chain")
            rate = rateOk(peerIp, 60, 10, "p2p");
        else if (t == "get_mempool" || t == "get_peers")
            rate = rateOk(peerIp, 60, 5, "p2p");
        else if (t == "mempool") {
            auto* txs = msg.get("txs");
            int cost = 1 + (txs && txs->type == Json::ARR
                                ? (int)txs->a.size() / 100 : 10);
            rate = rateOk(peerIp, 60, cost, "p2p");
        } else rate = rateOk(peerIp, 60, 1, "p2p");
        bool ok = true; string reply;
        // Respons rantai penuh yang sedang dikirim (potongan cache,
        // tanpa salinan) dan penjaga konkurensinya.
        CachedChainJson chainReply;
        bool haveChainReply = false;
        static atomic<int> chainRepliesInFlight{0};
        struct ChainReplyGuard {
            atomic<int>& counter; bool held = false;
            ~ChainReplyGuard() { if (held) counter--; }
        } chainGuard{chainRepliesInFlight};
        if (!rate && t == "get_chain") {
            // Batas laju bukan misbehavior (banyak wallet bisa berbagi
            // satu IP NAT): balas error, jangan strike/ban peer sah.
            Json r; r.type = Json::OBJ;
            r.o["error"] = Json::str("rate_limited");
            r.o["type"] = Json::str("error");
            conn.sendMsg(r.dump());
            continue;
        }
        if (!rate) {
            strikePeer(peerIp); break;
        }
        if (t == "ping") {
            Json r; r.type = Json::OBJ; r.o["type"] = Json::str("pong");
            reply = r.dump();
        } else if (t == "get_blocks") {
            auto *from = msg.get("from"), *count = msg.get("count");
            if (!from || !count || from->type != Json::NUM || count->type != Json::NUM
                || from->n < 0 || count->n < 1 || count->n > 200) ok = false;
            else {
                auto snap = snapshotChain();
                Json r; r.type = Json::OBJ;
                r.o["type"] = Json::str("blocks"); r.o["from"] = Json::num(from->n);
                Json arr; arr.type = Json::ARR;
                // from boleh LLONG_MAX: jangan hitung from+count
                // (overflow). Potong ke ukuran rantai lebih dulu.
                size_t start = from->n >= (long long)snap->size()
                    ? snap->size() : (size_t)from->n;
                size_t end = min(snap->size(), start + (size_t)count->n);
                for (size_t i = start; i < end; i++)
                    arr.a.push_back(blockToJson((*snap)[i]));
                r.o["blocks"] = arr;
                r.o["height"] = Json::num(snap->back().index);
                reply = r.dump();
            }
        } else if (t == "get_chain") {
            // Serialisasi di-cache per tip, single-flight, dibangun di
            // luar mutex; respons dibatasi MAX_MSG, rantai lebih besar
            // wajib sinkron per batch get_blocks (caps "range").
            // Konkurensi dibatasi global: pembaca lambat tidak dapat
            // menghabiskan seluruh slot koneksi P2P dengan respons
            // besar; kelebihan permintaan dibalas rate_limited.
            if (chainRepliesInFlight.fetch_add(1) >= 4) {
                chainRepliesInFlight--;
                Json r; r.type = Json::OBJ;
                r.o["error"] = Json::str("rate_limited");
                r.o["type"] = Json::str("error");
                reply = r.dump();
            } else {
                chainGuard.held = true;
                chainReply = blocksJsonCached();
                if (chainReply.blocksJson->size() + 32 > MAX_MSG) {
                    Json r; r.type = Json::OBJ;
                    r.o["error"] = Json::str("chain_too_large_use_get_blocks");
                    r.o["type"] = Json::str("error");
                    reply = r.dump();
                } else haveChainReply = true;
            }
        } else if (t == "get_mempool" || t == "get_peers") {
            Json r; r.type = Json::OBJ;
            if (t == "get_peers") {
                lock_guard<mutex> lock(g_ban_mu);
                r.o["type"] = Json::str("peers"); Json arr; arr.type = Json::ARR;
                for (auto& x : g_peers) arr.a.push_back(Json::str(x));
                r.o["peers"] = arr;
            } else {
                vector<Tx> mempool;
                {
                    lock_guard<mutex> lock(g_mu); reloadLocked();
                    mempool = g_mempool;
                }
                r.o["type"] = Json::str("mempool"); Json arr; arr.type = Json::ARR;
                for (auto& tx : mempool) arr.a.push_back(txToJson(tx));
                r.o["txs"] = arr;
            }
            reply = r.dump();
        } else if (t == "chain") {
            auto* bl = msg.get("blocks");
            if (!bl || bl->type != Json::ARR) ok = false;
            else {
                vector<Block> cand;
                if (chainFromJson(*bl, cand)) {
                    auto snap = snapshotChain();
                    if (replaceChainPrepared(cand, snap)) {
                        Block tip;
                        {
                            lock_guard<mutex> lock(g_mu);
                            tip = g_chain.back();
                            cout << "[P2P] Rantai diperbarui ke tinggi "
                                 << tip.index << "\n" << flush;
                            tryOrphansLocked(endpoint);
                        }
                        broadcastBlock(tip, endpoint);
                    }
                }
            }
        } else if (t == "mempool") {
            auto* txs = msg.get("txs");
            if (!txs || txs->type != Json::ARR || txs->a.size() > 1000) ok = false;
            else {
                vector<Tx> parsed; int bad = 0;
                for (auto& tj : txs->a) {
                    Tx tx;
                    if (!txFromJson(tj, tx)) { if (++bad > 5) break; continue; }
                    parsed.push_back(tx);
                }
                vector<Tx> accepted;
                {
                    lock_guard<mutex> lock(g_mu); reloadLocked();
                    for (auto& tx : parsed) {
                        TxResult r = addTxReasonLocked(tx);
                        if (r == TX_OK) accepted.push_back(tx);
                        else if (r == TX_SIG && ++bad > 5) break;
                    }
                }
                if (bad > 5) ok = false;
                for (auto& tx : accepted) broadcastTx(tx, endpoint);
            }
        } else if (t == "tx") {
            Tx tx; auto* tj = msg.get("tx");
            if (!tj || !txFromJson(*tj, tx)) ok = false;
            else {
                TxResult r;
                {
                    lock_guard<mutex> lock(g_mu); reloadLocked();
                    r = addTxReasonLocked(tx);
                }
                if (r == TX_OK) broadcastTx(tx, endpoint);
                else if (r == TX_SIG) ok = false;  // sig rusak = misbehavior
            }
        } else if (t == "block") {
            Block b; auto* bj = msg.get("block");
            if (!bj || !blockFromJson(*bj, b)) ok = false;
            else {
                auto snap = snapshotChain();
                bool known = false, parentKnown = false;
                for (auto& x : *snap) {
                    if (x.hash == b.hash) known = true;
                    if (x.hash == b.prevHash) parentKnown = true;
                    if (known && parentKnown) break;
                }
                if (known) { /* sudah punya */ }
                else if (b.prevHash != snap->back().hash) {
                    if (!blockPowValid(b)) ok = false;
                    else if (!parentKnown) {
                        lock_guard<mutex> lock(g_mu);
                        storeOrphanLocked(b);
                    }
                } else {
                    vector<Block> cand = *snap; cand.push_back(b);
                    if (replaceChainPrepared(cand, snap)) {
                        broadcastBlock(b, endpoint);
                        lock_guard<mutex> lock(g_mu);
                        tryOrphansLocked(endpoint);
                    } else if (!blockPowValid(b)) ok = false;
                }
            }
        } else ok = false;  // tipe pesan asing
        if (haveChainReply) {
            static const string chainPrefix = "{\"blocks\": ";
            static const string chainSuffix = ", \"type\": \"chain\"}";
            conn.sendMsgParts({&chainPrefix, chainReply.blocksJson.get(),
                               &chainSuffix});
        } else if (!reply.empty()) conn.sendMsg(reply);
        if (!ok) { strikePeer(peerIp); break; }
    }
    close(fd);
}
// CORS terbatas: origin resmi + lokal; Origin "null" ditolak.
