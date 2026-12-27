#pragma once
// Modul: API HTTP/explorer 8333 di belakang Caddy, CORS, logo tertanam.
// Kode dipindahkan apa adanya dari main.cpp (refactor struktur,
// tanpa perubahan konsensus/perilaku).
#include "p2p.h"
#include "json.h"
static bool corsAllowed(const string& origin) {
    // Origin "null" (file://, sandbox iframe, redirect) tidak
    // dipercaya: siapa pun dapat mengirimnya. CTWallet Desktop
    // mengakses API node lewat proses utama Electron, bukan CORS.
    static const set<string> allowed = {"https://node.zqx4u.biz.id",
        "https://zqx4u.biz.id", "https://www.zqx4u.biz.id"};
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
// Pagination GET /chain (backward-compatible): tanpa offset/limit
// perilaku lama persis (seluruh rantai, hanya blocks+height; query lain
// diabaikan). Dengan offset dan/atau limit: offset = indeks blok awal
// (0 = genesis, boleh melebihi tinggi -> irisan kosong), limit 1..500
// (default 500 bila hanya offset), offset default 0 bila hanya limit.
// Nilai wajib integer desimal non-negatif polos (digit saja, tanpa
// tanda/spasi/desimal/encoding); duplikat atau nilai buruk -> false (400).
struct ChainPageRequest {
    bool paginated = false;
    long long offset = 0;
    long long limit = 500;
};
static bool parseChainPageQuery(const string& query, ChainPageRequest& out) {
    out = ChainPageRequest{};
    bool seenOffset = false, seenLimit = false;
    size_t pos = 0;
    while (pos <= query.size()) {
        size_t amp = query.find('&', pos);
        string seg = query.substr(pos, amp == string::npos
                                       ? string::npos : amp - pos);
        pos = amp == string::npos ? query.size() + 1 : amp + 1;
        if (seg.empty()) continue;  // "&&" / "&" di ujung: diabaikan
        size_t eq = seg.find('=');
        string name = seg.substr(0, eq);
        if (name != "offset" && name != "limit") continue;  // query lain diabaikan
        bool& seen = name == "offset" ? seenOffset : seenLimit;
        if (seen || eq == string::npos) return false;  // duplikat / tanpa nilai
        seen = true;
        string v = seg.substr(eq + 1);
        if (v.empty() || v.find_first_not_of("0123456789") != string::npos)
            return false;
        size_t first = v.find_first_not_of('0');  // nol di depan sah: 007 = 7
        long long parsed;
        if (!parseLL(first == string::npos ? "0" : v.substr(first), parsed))
            return false;  // overflow int64
        if (name == "offset") out.offset = parsed;
        else {
            if (parsed < 1 || parsed > 500) return false;
            out.limit = parsed;
        }
    }
    out.paginated = seenOffset || seenLimit;
    return true;
}
// Respons irisan /chain: blocks[offset, offset+limit), height = indeks
// tip, total_blocks = jumlah blok (height+1), returned = isi irisan,
// next_offset = offset halaman berikut atau null bila sudah habis.
static Json chainPageJson(const vector<Block>& chain,
                          const ChainPageRequest& req) {
    long long total = (long long)chain.size();
    size_t start = req.offset >= total ? chain.size() : (size_t)req.offset;
    size_t count = min((size_t)req.limit, chain.size() - start);
    Json resp; resp.type = Json::OBJ;
    Json blocks; blocks.type = Json::ARR;
    for (size_t i = start; i < start + count; i++)
        blocks.a.push_back(blockToJson(chain[i]));
    resp.o["blocks"] = blocks;
    resp.o["height"] = Json::num(chain.empty() ? -1 : chain.back().index);
    resp.o["total_blocks"] = Json::num(total);
    resp.o["offset"] = Json::num(req.offset);
    resp.o["limit"] = Json::num(req.limit);
    resp.o["returned"] = Json::num((long long)count);
    resp.o["next_offset"] = start + count < chain.size()
        ? Json::num(req.offset + (long long)count) : Json{};
    return resp;
}
// Validasi Host: HTTP/1.1 wajib tepat satu Host yang dikenal.
// Daftar bawaan adalah host publik resmi + loopback lokal; operator
// dengan nama host lain menambahkannya lewat CT_ALLOWED_HOSTS
// (dipisah koma, tanpa port) saat menjalankan node di belakang
// reverse proxy-nya sendiri. Host asing/kosong/rusak -> 400, supaya
// permintaan tidak diterima atas nama virtual-host yang bukan milik
// layanan ini. HTTP/1.0 tanpa Host tetap diterima (RFC 9112), tetapi
// Host yang dikirim tetap wajib dikenal.
static bool hostAllowed(const string& rawHost) {
    if (rawHost.empty() || rawHost.size() > 255) return false;
    string host = rawHost;
    for (char& c : host) c = (char)tolower((unsigned char)c);
    // Pisahkan port opsional; IPv6 literal wajib kurung siku.
    string name = host;
    if (!host.empty() && host[0] == '[') {
        size_t close = host.find(']');
        if (close == string::npos) return false;
        name = host.substr(0, close + 1);
        string rest = host.substr(close + 1);
        if (!rest.empty() && (rest[0] != ':' || rest.size() == 1
            || rest.find_first_not_of("0123456789", 1) != string::npos))
            return false;
    } else {
        size_t colon = host.rfind(':');
        if (colon != string::npos) {
            string port = host.substr(colon + 1);
            if (port.empty()
                || port.find_first_not_of("0123456789") != string::npos)
                return false;
            name = host.substr(0, colon);
        }
        if (name.empty() || name.front() == '.' || name.back() == '.'
            || name.find("..") != string::npos)
            return false;
        for (char c : name)
            if (!(isalnum((unsigned char)c) || c == '.' || c == '-'))
                return false;
    }
    static const set<string> allowed = {"node.zqx4u.biz.id",
        "zqx4u.biz.id", "www.zqx4u.biz.id", "localhost", "127.0.0.1",
        "[::1]"};
    if (allowed.count(name)) return true;
    const char* extra = getenv("CT_ALLOWED_HOSTS");
    if (!extra) return false;
    string list = extra;
    size_t pos = 0;
    while (pos <= list.size()) {
        size_t comma = list.find(',', pos);
        string item = list.substr(pos, comma == string::npos
                                      ? string::npos : comma - pos);
        pos = comma == string::npos ? list.size() + 1 : comma + 1;
        for (char& c : item) c = (char)tolower((unsigned char)c);
        if (!item.empty() && item == name) return true;
    }
    return false;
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
    {
        auto hostIt = headers.find("host");
        bool hostOk = hostIt != headers.end()
            ? hostAllowed(hostIt->second)
            : proto == "HTTP/1.0";
        if (!hostOk) {
            sendHttpJsonError(fd, 400, "Bad Request");
            close(fd); return;
        }
    }
    static const set<string> METHODS = {"GET", "POST", "OPTIONS", "HEAD"};
    if (!METHODS.count(method)) {
        // Method asing: 405 JSON + Allow, method tidak dipantulkan.
        sendHttpJsonError(fd, 405, "Method Not Allowed",
                          "Allow: GET, POST, OPTIONS, HEAD\r\n");
        close(fd); return;
    }
    // Query string: hanya offset/limit GET /chain yang dibaca (pagination);
    // selebihnya diabaikan persis seperti sebelumnya, sama Python.
    string query;
    if (size_t q = path.find('?'); q != string::npos) {
        query = path.substr(q + 1);
        path = path.substr(0, q);
    }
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
    // IP klien untuk rate limit: X-Forwarded-For hanya dipercaya
    // bila operator menyatakan eksplisit API berada di belakang
    // reverse proxy tepercaya lewat CT_TRUST_XFF=1 (proxy itu wajib
    // menimpa XFF klien dengan IP klien asli, lihat SECURITY.md).
    // Tanpa konfigurasi itu, XFF dari peer loopback pun diabaikan:
    // proses lokal mana pun tidak dapat memutar XFF untuk melewati
    // rate limit. Dengan CT_TRUST_XFF=1, hanya peer loopback yang
    // dipercaya, entri terakhir XFF (yang ditambahkan proxy lokal)
    // dipakai, wajib IP literal valid, header ganda diabaikan.
    string clientIp = peerIp;
    const char* trustXff = getenv("CT_TRUST_XFF");
    if (trustXff && string(trustXff) == "1"
        && (peerIp == "127.0.0.1" || peerIp == "::1")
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
    // Bucket terpisah: /chain 120, GET lain 300, POST /tx 60,
    // POST /block 30 (blok sah kira-kira 1/menit; jalur ini memicu
    // validasi kandidat rantai, jadi jatahnya lebih ketat).
    // Di atas bucket per-IP ada bucket global longgar: memutar
    // identitas klien (mis. XFF di belakang proxy yang salah
    // konfigurasi) tetap terbentur batas agregat, sedangkan
    // pengguna sah di belakang Caddy tidak berbagi jatah per-IP.
    string payload;
    bool havePayload = false;
    shared_ptr<const string> payloadShared;
    string payloadPrefix, payloadSuffix;
    static atomic<int> chainHttpInFlight{0};
    struct ChainHttpGuard {
        atomic<int>& counter; bool held = false;
        ~ChainHttpGuard() { if (held) counter--; }
    } chainHttpGuard{chainHttpInFlight};
    int perIpLimit = method == "POST" ? (path == "/block" ? 30 : 60)
        : path == "/chain" ? 120 : 300;
    string bucket = method == "POST"
        ? (path == "/block" ? "api-block" : "api-post")
        : path == "/chain" ? "api-chain" : "api-get";
    int globalLimit = method == "POST" ? (path == "/block" ? 120 : 600)
        : path == "/chain" ? 1200 : 3000;
    if (!rateOk(clientIp, perIpLimit, 1, bucket)
        || !rateOk("*global*", globalLimit, 1, bucket + "-global")) {
        resp.o["ok"] = Json::boolean(false); code = 429;
    } else if (isGet && path == "/chain") {
        ChainPageRequest page;
        if (!parseChainPageQuery(query, page)) {
            resp.o["ok"] = Json::boolean(false); code = 400;
        } else if (!page.paginated) {
            // Seluruh rantai tetap tersedia demi kompatibilitas
            // cadangan/wallet lama, tetapi serialisasinya di-cache
            // per tip (single-flight, di luar mutex) dan dikirim
            // tanpa menyalin string cache. Konkurensi respons penuh
            // dibatasi global agar pembaca lambat tidak menghabiskan
            // slot API; klien baru dianjurkan memakai pagination.
            if (chainHttpInFlight.fetch_add(1) >= 8) {
                chainHttpInFlight--;
                resp.o["ok"] = Json::boolean(false); code = 429;
            } else {
                chainHttpGuard.held = true;
                CachedChainJson cached = blocksJsonCached();
                payloadShared = cached.blocksJson;
                payloadPrefix = "{\"blocks\": ";
                payloadSuffix = ", \"height\": "
                    + to_string(cached.height) + "}";
                havePayload = true;
            }
        } else {
            auto snap = snapshotChain();
            resp = chainPageJson(*snap, page);
        }
    } else if (isGet && path == "/summary") {
        payloadShared = summaryJsonCached();
        havePayload = true;
    } else if (isGet && path.rfind("/balance/", 0) == 0) {
        string addr = path.substr(9);
        if (!validAddress(addr)) { resp.o["ok"] = Json::boolean(false); code = 400; }
        else {
            vector<Tx> mempool;
            {
                lock_guard<mutex> lock(g_mu);
                reloadLocked();
                mempool = g_mempool;
            }
            // Saldo rantai dari peta cache per tip (dibangun sekali,
            // bukan pindai O(rantai) per permintaan); efek mempool
            // tetap dihitung segar di bawah.
            long long height = -1;
            auto balances = balanceCacheCached(height);
            AddrBalance bal;
            if (auto it = balances->find(addr); it != balances->end())
                bal = it->second;
            long long spendable = bal.spendableChain;
            for (auto& t : mempool)
                if (t.sender == addr) spendable -= t.amount + t.fee;
            resp.o["balance"] = Json::num(bal.total);
            resp.o["spendable"] = Json::num(max(0LL, spendable));
            resp.o["immature"] =
                Json::num(max(0LL, bal.total - bal.spendableChain));
            resp.o["maturity_blocks"] = Json::num(COINBASE_MATURITY);
            resp.o["height"] = Json::num(height);
        }
    } else if (isGet && path == "/fee") {
        lock_guard<mutex> lock(g_mu);
        reloadLocked();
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
        lock_guard<mutex> lock(g_mu);
        reloadLocked();
        resp.o["service"] = Json::str("ChineseTahil");
        resp.o["height"] = Json::num(g_chain.back().index);
        if (regtestMode()) {
            resp.o["regtest"] = Json::boolean(true);
            resp.o["chain_id"] = Json::str("CT-REGTEST-1");
        }
    } else if (method == "POST" && path == "/tx") {
        Json j; Tx t;
        bool parsed = parseJson(body, j) && txFromJson(j, t);
        bool ok = false;
        if (parsed) {
            lock_guard<mutex> lock(g_mu);
            reloadLocked();
            ok = addTxReasonLocked(t) == TX_OK;
        }
        if (ok) broadcastTx(t, "");
        resp.o["ok"] = Json::boolean(ok);
    } else if (method == "POST" && path == "/block") {
        Json j; Block b; bool ok = false;
        if (parseJson(body, j) && blockFromJson(j, b)) {
            auto snap = snapshotChain();
            vector<Block> cand = *snap; cand.push_back(b);
            ok = replaceChainPrepared(cand, snap);
            if (ok) {
                broadcastBlock(b, "");
                lock_guard<mutex> lock(g_mu);
                tryOrphansLocked("");
            }
        }
        resp.o["ok"] = Json::boolean(ok);
        lock_guard<mutex> lock(g_mu);
        resp.o["height"] = Json::num(g_chain.back().index);
    } else if (!isGet && method != "POST") {
        resp.o["ok"] = Json::boolean(false); code = 405;
    } else { resp.o["ok"] = Json::boolean(false); code = 404; }
    if (!havePayload) payload = resp.dump();
    size_t payloadSize = payloadShared
        ? payloadPrefix.size() + payloadShared->size() + payloadSuffix.size()
        : payload.size();
    ostringstream out;
    out << "HTTP/1.1 " << code
        << (code == 200 ? " OK" : code == 400 ? " Bad Request"
            : code == 404 ? " Not Found" : code == 405 ? " Method Not Allowed"
            : " Too Many Requests")
        << "\r\nContent-Type: application/json\r\nX-Content-Type-Options: nosniff\r\n";
    if (cors)
        out << "Access-Control-Allow-Origin: " << origin << "\r\nVary: Origin\r\n";
    if (code == 405) out << "Allow: GET, POST, OPTIONS, HEAD\r\n";
    out << "Cache-Control: no-store\r\nContent-Length: " << payloadSize
        << "\r\nConnection: close\r\n\r\n";
    sendAll(fd, out.str());  // di luar lock: klien lambat tidak memblokir node
    if (method != "HEAD") {
        if (payloadShared) {
            if (!payloadPrefix.empty()) sendAll(fd, payloadPrefix);
            sendAll(fd, *payloadShared);
            if (!payloadSuffix.empty()) sendAll(fd, payloadSuffix);
        } else sendAll(fd, payload);
    }
    close(fd);
}
