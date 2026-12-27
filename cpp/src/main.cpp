// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

// ChineseTahil Core (C++) — blockchain Proof of Work
// Suplai mentok 1.000.000 CT, reward 50 CT/blok, halving tiap 10.000 blok,
// 1 CT = 1000 li, alamat berawalan CT, kesulitan menyesuaikan otomatis.
//
// Struktur modul (header, satu unit translasi supaya build satu berkas
// `g++ src/main.cpp` dan install-miner.sh tetap bekerja apa adanya):
//   common.h            konstanta konsensus + helper bersama
//   transaction.h       wallet, transaksi, coinbase, Merkle
//   block.h             blok, genesis, kesulitan
//   transaction_sign.h  tanda tangan ECDSA RFC6979 low-S
//   chain.h             penyimpanan, saldo, validasi rantai, PoW
//   json.h              JSON minimal + konversi tx/blok/rantai
//   mempool.h           state node + aturan mempool
//   p2p.h               jaringan P2P 8334
//   http.h              API HTTP/explorer 8333
//   server.h            sinkronisasi peer + listener + node
//   miner.h             helper CLI lokal + menambang satu blok
// Urutan include di bawah sama dengan urutan kode semula di main.cpp;
// isi tiap modul dipindahkan apa adanya (refactor struktur saja,
// tanpa perubahan konsensus/perilaku).
#include "common.h"
#include "transaction.h"
#include "block.h"
#include "transaction_sign.h"
#include "chain.h"
#include "mempool.h"
#include "json.h"
#include "p2p.h"
#include "http.h"
#include "server.h"
#include "miner.h"

int main(int argc, char** argv) {
    signal(SIGPIPE, SIG_IGN);  // send ke soket tertutup = error, bukan mati
    string cmd = argc > 1 ? argv[1] : "help";
    if (cmd == "genesis") {
        Block g = genesis();
        cout << "Genesis #" << g.index << " hash " << g.hash << " nonce " << g.nonce << "\n";
        return 0;
    }
    if (cmd == "wallet") {
        Wallet w;
        if (!loadWalletFile(w, true)) return 1;
        cout << "Alamat : " << w.address << "\n";
        cout << "Pubkey : " << hexOf(w.pub) << "\n";
        cout << "PERINGATAN: kunci privat CLI tersimpan polos di "
                "data/wallet.txt (izin 0600). Siapa pun yang membaca "
                "berkas itu menguasai koinnya. Cadangkan secara aman, "
                "jangan dibagikan, dan jangan simpan saldo besar di "
                "wallet CLI; gunakan CTWallet berkatasandi.\n";
        return 0;
    }
    if (cmd == "mine" || cmd == "miner") {
        string addr;
        if (argc > 2) addr = argv[2];
        else {
            Wallet w;
            if (!loadWalletFile(w, true)) return 1;
            addr = w.address;
        }
        if (!validAddress(addr)) { cerr << "Alamat miner tidak valid\n"; return 1; }
        long long count = 1;
        if (cmd == "mine" && argc > 3
            && (!parseLL(argv[3], count) || count < 1 || count > 100000)) {
            cerr << "Jumlah blok tidak valid\n"; return 1;
        }
        if (cmd == "miner") {
            vector<Block> chain;
            if (!loadLocalChain(chain)) return 1;
            cout << "Miner ChineseTahil jalan. Reward ke " << addr
                 << " | tinggi " << chain.back().index << "\n" << flush;
        }
        vector<Block> known;
        for (long long done = 0; cmd == "miner" || done < count;) {
            Block b; long long tries = 0;
            auto start = time(nullptr);
            MineResult r = mineOne(addr, b, tries, known);
            if (r == MINE_FATAL) return 1;
            if (r == MINE_RETRY) continue;
            done++;
            long long secs = max(1LL, (long long)time(nullptr) - start);
            long long fees = 0;
            for (size_t i = 1; i < b.txs.size(); i++) fees += b.txs[i].fee;
            cout << "Blok #" << b.index << " " << b.hash.substr(0, 16)
                 << "... tx " << b.txs.size() << " nonce " << b.nonce
                 << " reward " << fmtCT(b.txs[0].amount) << " CT ke " << addr;
            if (fees) cout << " (termasuk fee " << fmtCT(fees) << " CT)";
            cout << " hashrate ~" << tries / secs << " H/s\n" << flush;
        }
        return 0;
    }
    if (cmd == "send") {
        // send wallet <tujuan> <CT>  (disarankan: private key tidak tampil)
        // send <privhex> <tujuan> <CT> (privhex terlihat di riwayat shell/ps)
        if (argc < 5) { cerr << "Pakai: send wallet <tujuan> <CT> [--fee <CT>]\n"; return 1; }
        string feeArg;
        if (argc == 7 && string(argv[5]) == "--fee") feeArg = argv[6];
        else if (argc != 5) {
            cerr << "Pakai: send wallet <tujuan> <CT> [--fee <CT>]\n"; return 1;
        }
        Wallet w;
        if (string(argv[2]) == "wallet") {
            if (!loadWalletFile(w, false)) return 1;
        } else {
            if (!Wallet::validPrivHex(argv[2])) {
                cerr << "Private key tidak valid\n"; return 1;
            }
            w = Wallet::fromHex(argv[2]);
        }
        Tx t; t.sender = w.address; t.recipient = argv[3];
        if (!validAddress(t.recipient)) { cerr << "Alamat tujuan tidak valid\n"; return 1; }
        auto parseCT = [](const string& v, long long& out) {
            // parse desimal persis ke li, tanpa float
            size_t dot = v.find('.');
            string whole = dot == string::npos ? v : v.substr(0, dot);
            string frac = dot == string::npos ? "" : v.substr(dot + 1);
            long long wv = 0, fv = 0;
            if (frac.size() > 3 || (whole.empty() && frac.empty())
                || (!whole.empty() && !parseLL(whole, wv))
                || (!frac.empty() && !parseLL(frac + string(3 - frac.size(), '0'), fv))
                || wv < 0 || wv > 1000000) return false;
            out = wv * UNIT + fv;
            return out > 0 && out <= MAX_SUPPLY;
        };
        if (!parseCT(argv[4], t.amount)) {
            cerr << "Jumlah tidak valid\n"; return 1;
        }
        t.pubkey = hexOf(w.pub);
        FileLock lock;
        vector<Block> chain;
        if (!loadLocalChain(chain)) return 1;
        map<string,long long> bal, nonces;
        vector<Tx> pending = filteredPending(chain, bal, nonces);
        int mine = 0;
        for (auto& x : pending) if (x.sender == w.address) mine++;
        if (pending.size() >= 1000 || mine >= 25) {
            cerr << "Mempool penuh untuk pengirim ini\n"; return 1;
        }
        long long recommended = recommendedFee((long long)pending.size());
        if (!feeArg.empty()) {
            if (!parseCT(feeArg, t.fee) || t.fee < MIN_FEE) {
                cerr << "Fee tidak valid: minimum 0.001 CT (1 li)\n"; return 1;
            }
            if (t.fee < recommended) {
                cerr << "Fee di bawah rekomendasi mempool saat ini ("
                     << fmtCT(recommended) << " CT)\n"; return 1;
            }
        } else t.fee = recommended;
        cout << "Fee transaksi: " << fmtCT(t.fee) << " CT\n";
        t.nonce = nonces[w.address];  // sesudah tx pending, bukan cuma rantai
        if (bal[w.address] < t.amount + t.fee) {
            cout << "Saldo matang tidak cukup untuk jumlah+fee (coinbase matang "
                    "sesudah 100 blok, dikurangi tx pending).\n";
            return 1;
        }
        signTx(w, t);
        if (!appendMempoolFile(t)) { cerr << "Gagal menulis mempool\n"; return 1; }
        cout << "Transaksi " << t.txid().substr(0, 16)
             << "... masuk mempool dengan fee " << fmtCT(t.fee)
             << " CT, menunggu penambang.\n";
        return 0;
    }
    if (cmd == "balance") {
        string addr = argc > 2 ? argv[2] : "";
        if (addr.empty()) {
            Wallet w;
            if (!loadWalletFile(w, false)) return 1;
            addr = w.address;
        }
        if (!validAddress(addr)) { cerr << "Alamat tidak valid\n"; return 1; }
        vector<Block> chain;
        if (!loadLocalChain(chain)) return 1;
        long long total = balances(chain)[addr];
        long long spendableChain =
            spendableBalances(chain, chain.back().index + 1)[addr];
        map<string,long long> bal, nonces;
        long long outgoing = 0;
        for (auto& t : filteredPending(chain, bal, nonces))
            if (t.sender == addr) outgoing += t.amount + t.fee;
        long long spendable = max(0LL, spendableChain - outgoing);
        cout << addr << " = " << fmtCT(total) << " CT (matang "
             << fmtCT(spendable) << " CT, belum matang "
             << fmtCT(max(0LL, total - spendableChain)) << " CT)\n";
        return 0;
    }
    if (cmd == "explorer") {
        vector<Block> chain;
        {
            FileLock lock;
            if (loadChainFile(chain) == LOAD_CORRUPT) {
                cerr << "File rantai data/chain.txt rusak\n";
                return 1;
            }
        }
        for (auto& b : chain)
            cout << "#" << b.index << " " << b.hash.substr(0, 16) << "... tx "
                 << b.txs.size() << " nonce " << b.nonce
                 << " kesulitan " << b.difficulty << "\n";
        bool valid = validateChain(chain);
        cout << "Total blok: " << chain.size()
             << " | Valid: " << (valid ? "ya" : "tidak") << "\n";
        return valid ? 0 : 1;
    }
    if (cmd == "node" || cmd == "api") {
        int port = cmd == "node" ? 8334 : 8333;  // P2P 8334, API 8333
        int apiPort = cmd == "node" ? 8333 : 0;
        string peer;
        for (int i = 2; i < argc; i++) {
            string a = argv[i];
            if ((a == "--port" || a == "--api-port") && i + 1 < argc) {
                long long pv;
                if (!parseLL(argv[++i], pv) || pv < 0 || pv > 65535
                    || (a == "--port" && pv < 1)) {
                    cerr << "Port tidak valid\n"; return 1;
                }
                if (a == "--port") port = (int)pv; else apiPort = (int)pv;
            }
            else if (a == "--peer" && i + 1 < argc) peer = argv[++i];
            else { cerr << "Argumen tidak dikenal: " << a << "\n"; return 1; }
        }
        if (cmd == "api") return runNode(0, port, peer);
        if (apiPort == port) {
            cerr << "Port P2P dan API tidak boleh sama\n"; return 1;
        }
        return runNode(port, apiPort, peer);
    }
    (cmd == "help" ? cout : cerr) << "ChineseTahil Core (C++)\n"
         << "Perintah: genesis | wallet | mine [alamat] [jumlah] | miner [alamat] | "
         << "send wallet <tujuan> <CT> [--fee <CT>] | balance [alamat] | explorer | "
         << "node --port 8334 [--api-port 8333] [--peer host:8334] | api --port 8333\n";
    return cmd == "help" ? 0 : 1;
}
