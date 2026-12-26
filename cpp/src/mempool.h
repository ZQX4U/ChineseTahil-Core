#pragma once
// Modul: State node bersama dan aturan mempool (pending, prune, terima tx).
// Kode dipindahkan apa adanya dari main.cpp (refactor struktur,
// tanpa perubahan konsensus/perilaku).
#include "chain.h"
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
// Fork-choice disk SAMA dengan P2P (replaceChainLocked): work harus
// strictly greater (fork equal-work berbeda ditolak, tidak menggeser
// rantai lokal) dan reorg lebih dalam dari 100 blok ditolak; ekstensi
// prefix yang sama (blok baru miner lokal) tetap diterima karena
// depth 0 dan work-nya lebih besar.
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
            if (g_chain.size() - common <= 100
                && chainWork(disk) > chainWork(g_chain)
                && validateChain(disk, common)) {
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
