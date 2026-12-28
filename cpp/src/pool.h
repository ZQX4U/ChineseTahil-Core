#pragma once
// Modul: Gateway mining non-kustodian ("pool" versi pertama) + klien miner.
//
// Desain: server pool adalah node ChineseTahil tersinkron yang memberi
// template blok kepada penambang. Coinbase pada template dibayar LANGSUNG
// ke alamat penambang yang menemukan blok; server tidak memegang kunci,
// frasa, atau koin penambang, dan tidak ada saldo/pembagian hasil di
// server. Ini setara solo mining yang di-hosting: penambang tidak perlu
// menjalankan node sendiri, tetapi imbalan hanya datang bila ia sendiri
// menemukan blok. Share kesulitan rendah hanya statistik umpan balik,
// bukan hak atas pembayaran.
//
// Protokol CTPOOL/1: JSON satu baris per pesan lewat TCP (port 8335).
//   Klien -> server:
//     {"type":"get_template","address":"CT...","worker":"nama"}
//     {"type":"submit","job_id":"...","nonce":123,"hash":"<hex64>"}
//     {"type":"ping"}
//   Server -> klien: satu baris JSON, "ok":true/false; penolakan memakai
//   kode "error" yang stabil (invalid_address, unknown_job, expired_job,
//   stale_template, replay, bad_nonce, hash_mismatch, pow_invalid,
//   block_invalid, rate_limited, malformed, too_large, unknown_type).
// Klien WAJIB memverifikasi template sebelum menambang: coinbase harus
// ke alamatnya sendiri, jumlah coinbase = imbalan blok + total fee, dan
// merkle root harus cocok dengan daftar transaksi. Template yang tidak
// lolos verifikasi tidak ditambang.
#include "miner.h"
#include <condition_variable>
#include <deque>

static const size_t POOL_MAX_LINE = 64 * 1024;   // pesan klien kecil saja
static const long long POOL_JOB_TTL = 180;       // detik
static const size_t POOL_MAX_JOBS = 4096;
static const size_t POOL_MAX_JOBS_PER_ADDR = 64;
static const size_t POOL_MAX_SEEN_NONCES = 8192;  // per job

struct PoolJob {
    Block block;                 // template; nonce diisi saat submit
    string address;              // penerima coinbase (penambang)
    string worker;
    string ip;                   // pembuat job (cap per alamat+IP)
    long long expires = 0;
    int shareDifficulty = 3;
    set<long long> seenNonces;   // anti-replay share/blok per job
    bool blockAccepted = false;
};
static mutex g_pool_mu;
static map<string, PoolJob> g_poolJobs;
static atomic<long long> g_poolShares{0}, g_poolBlocks{0};

static Json poolError(const string& code) {
    Json r; r.type = Json::OBJ;
    r.o["ok"] = Json::boolean(false);
    r.o["error"] = Json::str(code);
    return r;
}
static string poolJobId() {
    uint8_t buf[16];
    if (RAND_bytes(buf, sizeof(buf)) != 1) return "";
    return hexOf(vector<uint8_t>(buf, buf + sizeof(buf)));
}
// Buat template blok untuk alamat penambang dari rantai+mempool node ini.
// Pemilihan transaksi sama persis miner lokal: fee tertinggi dulu,
// nonce berurutan, saldo cukup, maks 99 tx di belakang coinbase.
static Json poolMakeTemplate(const string& address, const string& worker,
                             const string& ip = "") {
    Block b;
    vector<Tx> chosen;
    long long totalFees = 0;
    {
        lock_guard<mutex> lock(g_mu);
        reloadLocked();
        if (g_chain.empty()) return poolError("node_not_ready");
        b.index = g_chain.back().index + 1;
        b.prevHash = g_chain.back().hash;
        vector<long long> prevTs;
        for (size_t i = g_chain.size() > 11 ? g_chain.size() - 11 : 0;
             i < g_chain.size(); i++)
            prevTs.push_back(g_chain[i].timestamp);
        sort(prevTs.begin(), prevTs.end());
        b.timestamp = max((long long)time(nullptr),
                          prevTs[prevTs.size() / 2] + 1);
        if (!timewarpRuleOk(b.index, b.timestamp,
                            g_chain.back().timestamp))
            b.timestamp = g_chain.back().timestamp;
        b.difficulty = nextDifficulty(g_chain);
        map<string,long long> bal, nonces;
        bal = spendableBalances(g_chain, g_chain.back().index + 1);
        for (auto& blk : g_chain) for (auto& t : blk.txs)
            if (t.sender != "COINBASE") nonces[t.sender] = t.nonce + 1;
        chosen = selectMempoolTxs(g_mempool, bal, nonces, 99);
    }
    for (auto& t : chosen) totalFees += t.fee;
    b.txs = {coinbase(address, b.index, totalFees)};
    b.txs.insert(b.txs.end(), chosen.begin(), chosen.end());
    b.merkle = merkleRoot(b.txs);
    b.nonce = 0;
    b.hash = "";
    int shareDiff = max(3, b.difficulty - 2);
    string jobId = poolJobId();
    if (jobId.empty()) return poolError("internal");
    long long now = time(nullptr);
    {
        lock_guard<mutex> lock(g_pool_mu);
        for (auto it = g_poolJobs.begin(); it != g_poolJobs.end();) {
            if (it->second.expires < now) it = g_poolJobs.erase(it);
            else ++it;
        }
        size_t mine = 0;
        for (auto& kv : g_poolJobs)
            if (kv.second.address == address && kv.second.ip == ip) mine++;
        if (g_poolJobs.size() >= POOL_MAX_JOBS
            || mine >= POOL_MAX_JOBS_PER_ADDR)
            return poolError("rate_limited");
        PoolJob job;
        job.block = b; job.address = address; job.worker = worker;
        job.ip = ip;
        job.expires = now + POOL_JOB_TTL;
        job.shareDifficulty = shareDiff;
        g_poolJobs[jobId] = job;
    }
    Json r; r.type = Json::OBJ;
    r.o["ok"] = Json::boolean(true);
    r.o["type"] = Json::str("template");
    r.o["job_id"] = Json::str(jobId);
    r.o["height"] = Json::num(b.index);
    r.o["prev_hash"] = Json::str(b.prevHash);
    r.o["timestamp"] = Json::num(b.timestamp);
    r.o["difficulty"] = Json::num(b.difficulty);
    r.o["share_difficulty"] = Json::num(shareDiff);
    r.o["merkle_root"] = Json::str(b.merkle);
    r.o["coinbase_recipient"] = Json::str(address);
    r.o["coinbase_amount"] = Json::num(b.txs[0].amount);
    r.o["total_fees"] = Json::num(totalFees);
    r.o["expires_at"] = Json::num(now + POOL_JOB_TTL);
    Json txs; txs.type = Json::ARR;
    for (auto& t : b.txs) txs.a.push_back(txToJson(t));
    r.o["txs"] = txs;
    return r;
}
// Terima share/blok: validasi hash dan PoW murah dulu, blok yang memenuhi
// kesulitan jaringan divalidasi penuh terhadap rantai (aturan yang sama
// dengan blok P2P/HTTP) sebelum diteruskan ke jaringan.
static Json poolSubmit(const string& jobId, long long nonce,
                       const string& hashHex) {
    PoolJob job;
    {
        lock_guard<mutex> lock(g_pool_mu);
        auto it = g_poolJobs.find(jobId);
        if (it == g_poolJobs.end()) return poolError("unknown_job");
        job = it->second;
    }
    if (time(nullptr) > job.expires) {
        lock_guard<mutex> lock(g_pool_mu);
        g_poolJobs.erase(jobId);
        return poolError("expired_job");
    }
    if (job.blockAccepted) return poolError("replay");
    if (nonce < 0) return poolError("bad_nonce");
    if (!isLowerHex(hashHex, 64)) return poolError("hash_mismatch");
    Block b = job.block;
    b.nonce = nonce;
    b.hash = b.computeHash();
    if (b.hash != hashHex) return poolError("hash_mismatch");
    int zeros = 0;
    while (zeros < 64 && b.hash[zeros] == '0') zeros++;
    if (zeros < job.shareDifficulty) return poolError("pow_invalid");
    {
        lock_guard<mutex> lock(g_pool_mu);
        auto it = g_poolJobs.find(jobId);
        if (it == g_poolJobs.end()) return poolError("unknown_job");
        if (it->second.blockAccepted
            || it->second.seenNonces.count(nonce))
            return poolError("replay");
        if (it->second.seenNonces.size() >= POOL_MAX_SEEN_NONCES)
            return poolError("rate_limited");  // cache duplicate terbatas
        it->second.seenNonces.insert(nonce);
    }
    if (zeros < b.difficulty) {
        // Share basi sesudah blok baru ditolak sama seperti blok basi:
        // statistik share hanya untuk template tip saat ini.
        auto snap = snapshotChain();
        if (snap->empty() || snap->back().hash != b.prevHash
            || snap->back().index + 1 != b.index)
            return poolError("stale_template");
        g_poolShares++;
        Json r; r.type = Json::OBJ;
        r.o["ok"] = Json::boolean(true);
        r.o["accepted"] = Json::boolean(true);
        r.o["block"] = Json::boolean(false);
        r.o["share_difficulty"] = Json::num(job.shareDifficulty);
        return r;
    }
    auto snap = snapshotChain();
    if (snap->empty() || snap->back().hash != b.prevHash
        || snap->back().index + 1 != b.index)
        return poolError("stale_template");
    vector<Block> cand = *snap;
    cand.push_back(b);
    if (!replaceChainPrepared(cand, snap)) {
        auto now = snapshotChain();
        if (now->empty() || now->back().hash != b.prevHash)
            return poolError("stale_template");
        return poolError("block_invalid");
    }
    {
        lock_guard<mutex> lock(g_pool_mu);
        auto it = g_poolJobs.find(jobId);
        if (it != g_poolJobs.end()) it->second.blockAccepted = true;
    }
    g_poolBlocks++;
    broadcastBlock(b, "");
    {
        lock_guard<mutex> lock(g_mu);
        tryOrphansLocked("");
    }
    Json r; r.type = Json::OBJ;
    r.o["ok"] = Json::boolean(true);
    r.o["accepted"] = Json::boolean(true);
    r.o["block"] = Json::boolean(true);
    r.o["height"] = Json::num(b.index);
    r.o["hash"] = Json::str(b.hash);
    r.o["coinbase_amount"] = Json::num(b.txs[0].amount);
    r.o["coinbase_recipient"] = Json::str(b.txs[0].recipient);
    return r;
}
// Baca satu baris JSON dibatasi POOL_MAX_LINE; false = tutup koneksi.
struct PoolLineReader {
    int fd; string buf;
    bool readLine(string& out, bool& tooLarge) {
        tooLarge = false;
        while (true) {
            size_t pos = buf.find('\n');
            if (pos != string::npos) {
                if (pos > POOL_MAX_LINE) { tooLarge = true; return false; }
                out = buf.substr(0, pos);
                buf.erase(0, pos + 1);
                if (!out.empty() && out.back() == '\r') out.pop_back();
                return true;
            }
            if (buf.size() > POOL_MAX_LINE) { tooLarge = true; return false; }
            char tmp[8192];
            ssize_t n = recv(fd, tmp, sizeof(tmp), 0);
            if (n <= 0) return false;
            buf.append(tmp, (size_t)n);
        }
    }
};
static void handlePoolConn(int fd, const string& ip) {
    timeval tv{120, 0};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
    PoolLineReader reader{fd, ""};
    string line;
    while (true) {
        bool tooLarge = false;
        if (!reader.readLine(line, tooLarge)) {
            if (tooLarge) sendAll(fd, poolError("too_large").dump() + "\n");
            break;
        }
        Json msg, resp;
        if (!parseJson(line, msg) || msg.type != Json::OBJ) {
            resp = rateOk(ip, 60, 1, "pool-bad")
                ? poolError("malformed") : poolError("rate_limited");
        } else {
            auto* type = msg.get("type");
            string t = type && type->type == Json::STR ? type->s : "";
            if (t == "ping") {
                if (!rateOk(ip, 600, 1, "pool-ping")) {
                    resp = poolError("rate_limited");
                    if (!sendAll(fd, resp.dump() + "\n")) break;
                    continue;
                }
                auto snap = snapshotChain();
                resp.type = Json::OBJ;
                resp.o["ok"] = Json::boolean(true);
                resp.o["type"] = Json::str("pong");
                resp.o["height"] = Json::num(
                    snap->empty() ? -1 : snap->back().index);
            } else if (t == "get_template") {
                if (!rateOk(ip, 60, 1, "pool-template")) {
                    resp = poolError("rate_limited");
                } else {
                    auto* addr = msg.get("address");
                    auto* worker = msg.get("worker");
                    string w = worker && worker->type == Json::STR
                        && worker->s.size() <= 64 ? worker->s : "";
                    if (!addr || addr->type != Json::STR
                        || !validAddress(addr->s))
                        resp = poolError("invalid_address");
                    else resp = poolMakeTemplate(addr->s, w, ip);
                }
            } else if (t == "submit") {
                if (!rateOk(ip, 600, 1, "pool-submit")) {
                    resp = poolError("rate_limited");
                } else {
                    auto* job = msg.get("job_id");
                    auto* nonce = msg.get("nonce");
                    auto* hash = msg.get("hash");
                    if (!job || job->type != Json::STR || job->s.size() > 64
                        || !nonce || nonce->type != Json::NUM
                        || !hash || hash->type != Json::STR)
                        resp = poolError("malformed");
                    else resp = poolSubmit(job->s, nonce->n, hash->s);
                }
            } else {
                resp = rateOk(ip, 60, 1, "pool-bad")
                    ? poolError("unknown_type")
                    : poolError("rate_limited");
            }
        }
        if (!sendAll(fd, resp.dump() + "\n")) break;
    }
    close(fd);
}
static void servePoolListener(int port) {
    int srv = ::socket(AF_INET, SOCK_STREAM, 0);
    int on = 1; setsockopt(srv, SOL_SOCKET, SO_REUSEADDR, &on, sizeof(on));
    sockaddr_in addr{}; addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = INADDR_ANY;
    addr.sin_port = htons((uint16_t)port);
    if (srv < 0 || ::bind(srv, (sockaddr*)&addr, sizeof(addr)) != 0
        || ::listen(srv, 64) != 0) {
        cerr << "Gagal bind port pool " << port << ": "
             << strerror(errno) << "\n" << flush;
        exit(1);  // jangan jalan setengah: pool mati harus ketahuan
    }
    long long height;
    { lock_guard<mutex> lock(g_mu); height = g_chain.back().index; }
    cout << "[POOL] Gateway mining non-kustodian hidup di port " << port
         << ", tinggi " << height << "\n" << flush;
    atomic<int> conns{0};
    while (true) {
        sockaddr_in peer{}; socklen_t plen = sizeof(peer);
        int fd = ::accept(srv, (sockaddr*)&peer, &plen);
        if (fd < 0) {
            this_thread::sleep_for(chrono::milliseconds(10));
            continue;
        }
        char ipbuf[64] = {0};
        inet_ntop(AF_INET, &peer.sin_addr, ipbuf, sizeof(ipbuf));
        string ip = ipbuf;
        string connKey = "pool:" + ip;
        bool full = conns >= 64;
        if (!full) {
            lock_guard<mutex> lock(g_ban_mu);
            if (g_conn_per_ip[connKey] >= 8) full = true;
            else g_conn_per_ip[connKey]++;
        }
        if (full) { close(fd); continue; }
        conns++;
        thread([fd, &conns, ip, connKey] {
            try { handlePoolConn(fd, ip); }
            catch (...) { close(fd); }
            conns--;
            lock_guard<mutex> lock(g_ban_mu);
            if (g_conn_per_ip[connKey] > 0) g_conn_per_ip[connKey]--;
        }).detach();
    }
}

// ---- klien miner pool (satu perintah, alamat publik saja) ----
static atomic<bool> g_poolClientStop{false};
static void poolClientSignal(int) { g_poolClientStop = true; }
static int poolConnect(const string& host, int port) {
    addrinfo hints{}, *res = nullptr;
    hints.ai_socktype = SOCK_STREAM;
    hints.ai_family = AF_INET;
    if (getaddrinfo(host.c_str(), to_string(port).c_str(), &hints, &res) != 0)
        return -1;
    int fd = -1;
    for (addrinfo* ai = res; ai; ai = ai->ai_next) {
        fd = ::socket(ai->ai_family, ai->ai_socktype, ai->ai_protocol);
        if (fd < 0) continue;
        timeval tv{15, 0};
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
        setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
        if (::connect(fd, ai->ai_addr, ai->ai_addrlen) == 0) break;
        close(fd); fd = -1;
    }
    freeaddrinfo(res);
    return fd;
}
// Verifikasi template dari pool sebelum menambang: coinbase wajib ke
// alamat penambang sendiri dengan jumlah imbalan+fee yang benar, dan
// merkle root wajib cocok dengan transaksi yang diberikan.
static bool poolVerifyTemplate(const Json& msg, const string& address,
                               Block& tmpl, string& jobId,
                               int& shareDiff, string& why) {
    auto* ok = msg.get("ok");
    if (!ok || ok->type != Json::BOOL || !ok->b) {
        auto* e = msg.get("error");
        why = e && e->type == Json::STR ? e->s : "respons pool tidak valid";
        return false;
    }
    auto *job = msg.get("job_id"), *height = msg.get("height"),
         *prev = msg.get("prev_hash"), *ts = msg.get("timestamp"),
         *diff = msg.get("difficulty"), *sdiff = msg.get("share_difficulty"),
         *merkle = msg.get("merkle_root"), *txs = msg.get("txs");
    if (!job || job->type != Json::STR || job->s.empty() || job->s.size() > 64
        || !height || height->type != Json::NUM || height->n < 1
        || !prev || prev->type != Json::STR || !isLowerHex(prev->s, 64)
        || !ts || ts->type != Json::NUM
        || !diff || diff->type != Json::NUM || diff->n < 3 || diff->n > 8
        || !sdiff || sdiff->type != Json::NUM || sdiff->n < 3
        || sdiff->n > diff->n
        || !merkle || merkle->type != Json::STR || !isLowerHex(merkle->s, 64)
        || !txs || txs->type != Json::ARR || txs->a.empty()
        || txs->a.size() > 100) {
        why = "template tidak lengkap";
        return false;
    }
    tmpl.index = height->n;
    tmpl.prevHash = prev->s;
    tmpl.timestamp = ts->n;
    tmpl.difficulty = (int)diff->n;
    tmpl.merkle = merkle->s;
    tmpl.nonce = 0;
    tmpl.hash = "";
    tmpl.txs.clear();
    long long fees = 0;
    for (size_t i = 0; i < txs->a.size(); i++) {
        Tx t;
        if (!txFromJson(txs->a[i], t)) { why = "transaksi template rusak"; return false; }
        if (i > 0) fees += t.fee;
        tmpl.txs.push_back(t);
    }
    if (tmpl.txs[0].sender != "COINBASE"
        || tmpl.txs[0].recipient != address) {
        why = "coinbase template BUKAN ke alamat Anda; menolak menambang";
        return false;
    }
    if (tmpl.txs[0].amount != blockReward(tmpl.index) + fees
        || tmpl.txs[0].nonce != tmpl.index) {
        why = "jumlah coinbase template tidak sesuai imbalan+fee";
        return false;
    }
    if (merkleRoot(tmpl.txs) != tmpl.merkle) {
        why = "merkle root template tidak cocok";
        return false;
    }
    jobId = job->s;
    shareDiff = (int)sdiff->n;
    return true;
}
struct PoolMineCtx {
    Block tmpl;
    int shareDiff = 3;
    atomic<bool> stop{false};
    atomic<long long> hashes{0};
    atomic<long long> foundNonce{-1};
    mutex qmu;
    condition_variable qcv;
    deque<long long> queue;
};
static int poolLeadingZeros(const string& hash) {
    int z = 0;
    while (z < (int)hash.size() && hash[z] == '0') z++;
    return z;
}
static void poolMineWorker(PoolMineCtx& ctx, long long start, int stride) {
    Block b = ctx.tmpl;
    long long nonce = start;
    long long local = 0;
    while (!ctx.stop.load(memory_order_relaxed)
           && !g_poolClientStop.load(memory_order_relaxed)) {
        b.nonce = nonce;
        b.hash = b.computeHash();
        local++;
        int zeros = poolLeadingZeros(b.hash);
        if (zeros >= ctx.shareDiff) {
            {
                lock_guard<mutex> lock(ctx.qmu);
                ctx.queue.push_back(nonce);
            }
            ctx.qcv.notify_one();
            if (zeros >= b.difficulty) {
                ctx.foundNonce = nonce;
                ctx.stop = true;
                ctx.qcv.notify_one();
                break;
            }
        }
        nonce += stride;
        if (nonce < 0) break;  // ruang nonce habis (praktis tidak terjadi)
        if ((local & 4095) == 0) {
            ctx.hashes += 4096;
            local = 0;
        }
    }
    ctx.hashes += local;
}
static int runPoolMiner(const string& host, int port, const string& address,
                        int threads, const string& worker) {
    signal(SIGINT, poolClientSignal);
    signal(SIGTERM, poolClientSignal);
    cout << "Miner pool ChineseTahil: " << host << ":" << port
         << " | reward langsung ke " << address << " | " << threads
         << " thread CPU. Ctrl+C untuk berhenti.\n" << flush;
    long long sharesOk = 0, sharesBad = 0, blocksFound = 0;
    while (!g_poolClientStop) {
        int fd = poolConnect(host, port);
        if (fd < 0) {
            cerr << "Gagal tersambung ke pool, mencoba lagi 5 detik...\n"
                 << flush;
            for (int i = 0; i < 50 && !g_poolClientStop; i++)
                this_thread::sleep_for(chrono::milliseconds(100));
            continue;
        }
        PoolLineReader reader{fd, ""};
        bool reconnect = false;
        while (!g_poolClientStop && !reconnect) {
            Json req; req.type = Json::OBJ;
            req.o["type"] = Json::str("get_template");
            req.o["address"] = Json::str(address);
            if (!worker.empty()) req.o["worker"] = Json::str(worker);
            string line;
            bool tooLarge = false;
            if (!sendAll(fd, req.dump() + "\n")
                || !reader.readLine(line, tooLarge)) {
                reconnect = true;
                break;
            }
            Json msg;
            Block tmpl; string jobId, why; int shareDiff = 3;
            if (!parseJson(line, msg)
                || !poolVerifyTemplate(msg, address, tmpl, jobId,
                                       shareDiff, why)) {
                cerr << "Template ditolak: " << why << "\n" << flush;
                close(fd);
                return 1;  // pool tidak jujur/rusak: jangan menambang
            }
            cout << "Template blok #" << tmpl.index << " kesulitan "
                 << tmpl.difficulty << " coinbase "
                 << fmtCT(tmpl.txs[0].amount) << " CT ke alamat Anda, "
                 << tmpl.txs.size() - 1 << " tx mempool\n" << flush;
            PoolMineCtx ctx;
            ctx.tmpl = tmpl;
            ctx.shareDiff = shareDiff;
            uint8_t rnd[8];
            long long start = 0;
            if (RAND_bytes(rnd, sizeof(rnd)) == 1)
                memcpy(&start, rnd, sizeof(start)), start &= (1LL << 62) - 1;
            vector<thread> workers;
            for (int i = 0; i < threads; i++)
                workers.emplace_back(poolMineWorker, ref(ctx),
                                     start + i, threads);
            auto tmplStart = chrono::steady_clock::now();
            auto lastStat = tmplStart;
            long long lastHashes = 0;
            bool refresh = false;
            while (!ctx.stop && !g_poolClientStop && !refresh) {
                long long nonce = -1;
                {
                    unique_lock<mutex> lock(ctx.qmu);
                    ctx.qcv.wait_for(lock, chrono::milliseconds(500),
                        [&] { return !ctx.queue.empty() || ctx.stop.load(); });
                    if (!ctx.queue.empty()) {
                        nonce = ctx.queue.front();
                        ctx.queue.pop_front();
                    }
                }
                if (nonce >= 0) {
                    Block b = tmpl;
                    b.nonce = nonce;
                    b.hash = b.computeHash();
                    Json sub; sub.type = Json::OBJ;
                    sub.o["type"] = Json::str("submit");
                    sub.o["job_id"] = Json::str(jobId);
                    sub.o["nonce"] = Json::num(nonce);
                    sub.o["hash"] = Json::str(b.hash);
                    string respLine;
                    bool tl = false;
                    if (!sendAll(fd, sub.dump() + "\n")
                        || !reader.readLine(respLine, tl)) {
                        reconnect = true;
                        break;
                    }
                    Json resp;
                    bool accepted = false, isBlock = false;
                    string err;
                    if (parseJson(respLine, resp)) {
                        auto* a = resp.get("accepted");
                        auto* bl = resp.get("block");
                        auto* e = resp.get("error");
                        accepted = a && a->type == Json::BOOL && a->b;
                        isBlock = bl && bl->type == Json::BOOL && bl->b;
                        if (e && e->type == Json::STR) err = e->s;
                    }
                    if (accepted && isBlock) {
                        blocksFound++;
                        cout << "BLOK #" << tmpl.index << " ditemukan dan "
                             << "diterima pool, coinbase "
                             << fmtCT(tmpl.txs[0].amount)
                             << " CT ke " << address << " (matang sesudah "
                             << COINBASE_MATURITY << " blok)\n" << flush;
                        refresh = true;
                    } else if (accepted) {
                        sharesOk++;
                    } else {
                        sharesBad++;
                        cerr << "Share ditolak pool: "
                             << (err.empty() ? "tidak diketahui" : err)
                             << "\n" << flush;
                        if (err == "stale_template" || err == "expired_job"
                            || err == "unknown_job" || err == "replay")
                            refresh = true;
                    }
                }
                auto now = chrono::steady_clock::now();
                if (now - lastStat >= chrono::seconds(10)) {
                    long long h = ctx.hashes.load();
                    double secs = chrono::duration<double>(now - lastStat)
                                      .count();
                    cout << "Hashrate ~" << (long long)((h - lastHashes) / secs)
                         << " H/s | share diterima " << sharesOk
                         << " ditolak " << sharesBad << " | blok "
                         << blocksFound << "\n" << flush;
                    lastHashes = h;
                    lastStat = now;
                }
                if (now - tmplStart >= chrono::seconds(60)) refresh = true;
            }
            ctx.stop = true;
            ctx.qcv.notify_all();
            for (auto& w : workers) w.join();
        }
        close(fd);
        if (reconnect && !g_poolClientStop) {
            cerr << "Koneksi pool terputus, menyambung ulang 5 detik...\n"
                 << flush;
            for (int i = 0; i < 50 && !g_poolClientStop; i++)
                this_thread::sleep_for(chrono::milliseconds(100));
        }
    }
    cout << "Miner berhenti. Share diterima " << sharesOk << ", ditolak "
         << sharesBad << ", blok ditemukan " << blocksFound << ".\n";
    return 0;
}
