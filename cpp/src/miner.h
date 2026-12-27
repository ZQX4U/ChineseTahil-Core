#pragma once
// Modul: Helper CLI lokal, berkas wallet, pemilihan mempool, menambang satu blok.
// Kode dipindahkan apa adanya dari main.cpp (refactor struktur,
// tanpa perubahan konsensus/perilaku).
#include "chain.h"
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
        // Berkas lama yang izinnya longgar diketatkan ke 0600:
        // isinya kunci privat polos untuk CLI lokal.
        struct stat st;
        if (stat(walletPath().c_str(), &st) == 0
            && (st.st_mode & 0077) != 0) {
            chmod(walletPath().c_str(), 0600);
            cerr << "Izin data/wallet.txt diketatkan ke 0600.\n";
        }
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
    chmod("data", 0700);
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

