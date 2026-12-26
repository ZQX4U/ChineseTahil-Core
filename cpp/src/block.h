#pragma once
// Modul: Struktur blok, genesis, penyesuaian kesulitan.
// Kode dipindahkan apa adanya dari main.cpp (refactor struktur,
// tanpa perubahan konsensus/perilaku).
#include "transaction.h"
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
    bool operator==(const Block& o) const {
        return index == o.index && timestamp == o.timestamp && nonce == o.nonce
            && difficulty == o.difficulty && prevHash == o.prevHash && merkle == o.merkle
            && hash == o.hash && txs == o.txs;
    }
    // Ukuran JSON kanonik blok utuh, persis len(canonical(block)) di Python
    size_t canonicalSize() const {
        ostringstream o;
        o << "{\"difficulty\":" << difficulty << ",\"hash\":\"" << Tx::esc(hash)
          << "\",\"index\":" << index << ",\"merkle_root\":\"" << Tx::esc(merkle)
          << "\",\"nonce\":" << nonce << ",\"prev_hash\":\"" << Tx::esc(prevHash)
          << "\",\"timestamp\":" << timestamp << ",\"txs\":[";
        for (size_t i = 0; i < txs.size(); i++) o << (i ? "," : "") << txs[i].canonicalFull();
        o << "]}";
        return o.str().size();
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

