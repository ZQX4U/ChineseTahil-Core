#pragma once
// Modul: Sinkronisasi dari peer, listener, dan menjalankan node.
// Kode dipindahkan apa adanya dari main.cpp (refactor struktur,
// tanpa perubahan konsensus/perilaku).
#include "p2p.h"
#include "http.h"
static void servePoolListener(int port);  // didefinisikan di pool.h
static bool syncFromPeer(const string& host, int port, int myPort = 8334) {
    // catat peer SEBELUM menyambung: sinkron berkala harus bisa mencoba
    // lagi peer --peer yang sedang mati saat node start
    addPeer(host, port);
    // peer yang sedang kena ban misbehavior tidak disinkroni ulang tiap
    // siklus berkala (ban 600 dtk, sama jalur inbound)
    if (isBanned(host)) return false;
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
    // Initiator: tawarkan enc1+epk; peer lama membalas teks biasa dan
    // sinkron berjalan persis perilaku lama, peer baru sepakat
    // terenkripsi mulai verack (lihat initiatorHandshake di p2p.h).
    PeerConn conn(fd);
    Json msg;
    if (!initiatorHandshake(conn, myPort, msg)) { close(fd); return false; }
    bool range = false;
    if (auto* caps = msg.get("caps"); caps && caps->type == Json::ARR)
        for (auto& c : caps->a) if (c.type == Json::STR && c.s == "range") range = true;
    long long claimedHeight = msg.get("height")->n;
    string claimedTip = msg.get("tip")->s;
    vector<Block> cand; bool haveChain = false;
    // misbehavior jalur sinkron (klaim raksasa, batch menyimpang, tip
    // tidak cocok, rantai lebih berat tapi invalid) kena strike/ban
    // sama seperti payload rusak inbound; rantai sah yang lebih ringan
    // atau reorg terlalu dalam BUKAN misbehavior (peer jujur bisa saja
    // tertinggal/fork sah), putus di tengah juga bukan.
    bool misbehavior = false;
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
        // claimedHeight sudah dibatasi validVersion (< 1000000);
        // cek tanpa +1 agar tetap aman bila batas itu berubah.
        bool bad = claimedHeight < 0 || claimedHeight >= 1000000;
        if (bad) misbehavior = true;
        while (!bad) {
            Json req; req.type = Json::OBJ;
            req.o["type"] = Json::str("get_blocks");
            req.o["from"] = Json::num(start); req.o["count"] = Json::num(200);
            if (!conn.sendMsg(req.dump()) || conn.readMsg(msg, 60) != CT_MSG_OK) break;
            auto* rt = msg.get("type"); auto* bl = msg.get("blocks");
            auto* rf = msg.get("from");
            if (!rt || rt->s != "blocks" || !bl || bl->type != Json::ARR
                || bl->a.size() > 200 || !rf || rf->type != Json::NUM
                || rf->n != start
                || (long long)(cand.size() + bl->a.size()) > claimedHeight + 1) {
                misbehavior = true; break;
            }
            vector<Block> batch;
            for (auto& bj : bl->a) {
                Block b;
                if (!blockFromJson(bj, b)
                    || b.index != start + (long long)batch.size()) {
                    bad = true; misbehavior = true; break;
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
        // unduhan lengkap sesuai klaim tinggi tapi tip berbeda dari
        // handshake = peer berbohong; unduhan tidak lengkap (putus di
        // tengah) tidak dihukum
        if (!haveChain && !bad && (long long)cand.size() == claimedHeight + 1)
            misbehavior = true;
    } else {
        conn.sendMsg("{\"type\": \"get_chain\"}");
        if (conn.readMsg(msg, 60) == CT_MSG_OK) {
            auto* bl = msg.get("blocks");
            if (bl) haveChain = chainFromJson(*bl, cand);
            if (bl && !haveChain) misbehavior = true;
        }
    }
    bool changed = false;
    if (haveChain) {
        auto snap = snapshotChain();
        changed = replaceChainPrepared(cand, snap);
        if (changed) {
            lock_guard<mutex> lock(g_mu);
            tryOrphansLocked(host + ":" + to_string(port));
        } else {
            // tolak karena lebih ringan/reorg dalam bukan misbehavior;
            // hanya rantai yang lebih berat, kedalaman wajar, tapi
            // invalid yang kena strike (cek ulang terhadap snapshot
            // terbaru supaya balapan rantai lokal tidak menghukum peer)
            auto now = snapshotChain();
            size_t common = 0;
            while (common < now->size() && common < cand.size()
                   && (*now)[common] == cand[common]) common++;
            if (now->size() - common <= 100
                && chainWork(cand) > chainWork(*now)
                && !validateChain(cand, common))
                misbehavior = true;
        }
    }
    if (misbehavior) {
        strikePeer(host);
        close(fd);
        return false;
    }
    conn.sendMsg("{\"type\": \"get_mempool\"}");
    if (conn.readMsg(msg, 60) == CT_MSG_OK) {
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
        // Slot P2P global 64 (maks 4/IP di bawah): menghabiskan slot
        // butuh banyak IP, bukan segelintir koneksi diam.
        if (peers >= (p2p ? 64 : 32) || (p2p && isBanned(ip))) {
            close(fd); continue;
        }
        string connKey = (p2p ? "p2p:" : "api:") + ip;
        {
            lock_guard<mutex> lock(g_ban_mu);
            // API di belakang Caddy: semua klien tampak 127.0.0.1, cap
            // per-IP 4 akan membatasi seluruh internet; cap global API
            // 32 di atas tetap berlaku. P2P langsung tetap 4 per IP.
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
static int runNode(int p2pPort, int apiPort, const string& peer,
                   int poolPort = 0) {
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
        refreshChainSnapLocked();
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
    if (poolPort > 0) thread([poolPort] { servePoolListener(poolPort); }).detach();
    if (p2pPort > 0) serveListener(p2pPort, true);
    else { while (true) this_thread::sleep_for(chrono::seconds(3600)); }
    return 0;
}

