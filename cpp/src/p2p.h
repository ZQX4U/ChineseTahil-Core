#pragma once
// Modul: Jaringan P2P 8334: handshake, relay, orphan, ban peer, handler pesan.
// Kode dipindahkan apa adanya dari main.cpp (refactor struktur,
// tanpa perubahan konsensus/perilaku).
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
