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
        Block b;
        if (regtestMode()) {
            // Genesis regtest BERBEDA dari mainnet (cap waktu, alamat
            // bakar berlabel, kesulitan tetap 3): hash-nya berbeda,
            // jadi validateChain mainnet menolak rantai regtest dan
            // validateChain regtest menolak rantai mainnet.
            b.timestamp = 1735689601;
            b.difficulty = 3;
            b.prevHash = string(64, '0');
            b.txs = {coinbase("CTREGTESTBURNADDRESS0000000000000", 0)};
        } else {
            b.timestamp = 1735689600; b.prevHash = string(64, '0');
            b.txs = {coinbase("CTGENESISBURNADDRESS00000000000000", 0)};
        }
        b.merkle = merkleRoot(b.txs);
        string target(b.difficulty, '0');
        while (true) {
            b.hash = b.computeHash();
            if (b.hash.rfind(target, 0) == 0) break;
            b.nonce++;
        }
        return b;
    }();
    return cached;
}
// Aturan anti-time-warp gaya BIP94, diskalakan ke periode CT yang hanya
// 10 blok (target 540 detik): tanpa kelonggaran mundur sama sekali pada
// blok awal periode, karena kelonggaran ala Bitcoin (2 jam) jauh lebih
// besar dari target satu periode CT dan tidak akan menutup celahnya.
static bool timewarpRuleOk(long long index, long long timestamp,
                           long long parentTimestamp) {
    if (regtestMode()) return true;
    if (index < TIMEWARP_FIX_ACTIVATION_HEIGHT || index % 10 != 1)
        return true;
    return timestamp >= parentTimestamp;
}
static int nextDifficulty(const vector<Block>& blocks, size_t count = SIZE_MAX) {
    // Regtest: kesulitan tetap terendah yang sah (3) agar blok cepat
    // ditambang lokal; aturan mainnet di bawah tidak berubah.
    if (regtestMode()) return 3;
    int n = (int)min(count, blocks.size());
    if (n == 0) return 4;
    if (n < 11 || n % 10 != 1) return blocks[n-1].difficulty;
    long long elapsed = blocks[n-1].timestamp - blocks[n-10].timestamp;
    int d = blocks[n-1].difficulty;
    if (elapsed < 270) d++; else if (elapsed > 1080) d--;
    return max(3, min(8, d));
}

