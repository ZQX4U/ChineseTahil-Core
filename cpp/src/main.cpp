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
//   pool.h              gateway mining non-kustodian + klien miner pool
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
#include "pool.h"

int main(int argc, char** argv) {
    signal(SIGPIPE, SIG_IGN);  // send ke soket tertutup = error, bukan mati
    string cmd = argc > 1 ? argv[1] : "help";
    if (regtestMode())
        cerr << "REGTEST LOKAL TERISOLASI (CT_REGTEST=1): genesis, magic "
                "P2P, chain ID CT-REGTEST-1, dan kesulitan berbeda dari "
                "mainnet; koin regtest "
                "tidak bernilai dan tidak dapat masuk jaringan utama.\n";
    if (cmd == "genesis") {
        Block g = genesis();
        cout << "Genesis #" << g.index << " hash " << g.hash << " nonce " << g.nonce << "\n";
        return 0;
    }
    if (cmd == "wallet") {
        if (argc > 2 && string(argv[2]) == "encrypt") {
            if (argc != 3) {
                cerr << "Pakai: wallet encrypt\n";
                return 1;
            }
            return encryptWalletFile() ? 0 : 1;
        }
        if (argc > 2) {
            cerr << "Pakai: wallet [encrypt]\n";
            return 1;
        }
        Wallet w;
        // Alamat saja: wallet terenkripsi tidak meminta kata sandi
        // hanya untuk menampilkan alamat.
        if (!loadWalletFile(w, true, false)) return 1;
        cout << "Alamat : " << w.address << "\n";
        if (!w.pub.empty()) cout << "Pubkey : " << hexOf(w.pub) << "\n";
        if (walletFileIsEncrypted()) {
            cout << "Kunci privat CLI terenkripsi kata sandi di "
                    "data/wallet.txt (izin 0600). Kata sandi hanya "
                    "diminta saat send wallet.\n";
        } else {
            cout << "PERINGATAN: kunci privat CLI tersimpan polos di "
                    "data/wallet.txt (izin 0600). Siapa pun yang membaca "
                    "berkas itu menguasai koinnya. Jalankan "
                    "'./chinesetahild wallet encrypt' untuk "
                    "mengenkripsinya dengan kata sandi, cadangkan "
                    "secara aman, jangan dibagikan, dan jangan simpan "
                    "saldo besar di wallet CLI; gunakan CTWallet "
                    "berkatasandi.\n";
        }
        return 0;
    }
    if (cmd == "mine" || cmd == "miner") {
        string addr;
        if (argc > 2) addr = argv[2];
        else {
            Wallet w;
            if (!loadWalletFile(w, true, false)) return 1;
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
        // Hanya send wallet <tujuan> <CT>: bentuk send <privhex> ...
        // dihapus karena kunci privat tampil di riwayat shell dan
        // daftar proses. Kunci luar harus lebih dulu disimpan sebagai
        // wallet CLI (data/wallet.txt 0600, dianjurkan terenkripsi).
        if (argc < 5) { cerr << "Pakai: send wallet <tujuan> <CT> [--fee <CT>]\n"; return 1; }
        string feeArg;
        if (argc == 7 && string(argv[5]) == "--fee") feeArg = argv[6];
        else if (argc != 5) {
            cerr << "Pakai: send wallet <tujuan> <CT> [--fee <CT>]\n"; return 1;
        }
        Wallet w;
        if (string(argv[2]) != "wallet") {
            cerr << "Bentuk send <kunci-privat> tidak lagi diterima. "
                    "Gunakan: send wallet <tujuan> <CT> [--fee <CT>]\n";
            return 1;
        }
        if (!loadWalletFile(w, false, true)) return 1;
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
            if (!loadWalletFile(w, false, false)) return 1;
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
    if (cmd == "pool") {
        // Gateway mining non-kustodian: node tersinkron + listener pool.
        // Jalankan di direktori data sendiri, sinkron dari seed lewat
        // --peer. Coinbase template langsung ke alamat penambang.
        int poolPort = 8335, p2pPort = 8334, apiPort = 8333;
        string peer;
        for (int i = 2; i < argc; i++) {
            string a = argv[i];
            if ((a == "--port" || a == "--p2p-port" || a == "--api-port")
                && i + 1 < argc) {
                long long pv;
                if (!parseLL(argv[++i], pv) || pv < 0 || pv > 65535
                    || (a == "--port" && pv < 1)) {
                    cerr << "Port tidak valid\n"; return 1;
                }
                if (a == "--port") poolPort = (int)pv;
                else if (a == "--p2p-port") p2pPort = (int)pv;
                else apiPort = (int)pv;
            }
            else if (a == "--peer" && i + 1 < argc) peer = argv[++i];
            else { cerr << "Argumen tidak dikenal: " << a << "\n"; return 1; }
        }
        if ((p2pPort && p2pPort == poolPort)
            || (apiPort && apiPort == poolPort)
            || (p2pPort && apiPort && p2pPort == apiPort)) {
            cerr << "Port pool, P2P, dan API tidak boleh sama\n"; return 1;
        }
        return runNode(p2pPort, apiPort, peer, poolPort);
    }
    if (cmd == "pool-miner") {
        // Satu perintah untuk penambang: alamat publik saja, tanpa
        // frasa/kunci privat, tanpa menjalankan node sendiri.
        if (argc < 4) {
            cerr << "Pakai: pool-miner <host:port> <alamatCT> "
                 << "[--threads N] [--worker nama]\n";
            return 1;
        }
        string endpoint = argv[2], addr = argv[3], worker;
        size_t colon = endpoint.rfind(':');
        long long pv;
        if (colon == string::npos || colon == 0
            || !parseLL(endpoint.substr(colon + 1), pv)
            || pv < 1 || pv > 65535) {
            cerr << "Alamat pool tidak valid, contoh: pool.example:8335\n";
            return 1;
        }
        if (!validAddress(addr)) {
            cerr << "Alamat miner tidak valid\n"; return 1;
        }
        unsigned hw = thread::hardware_concurrency();
        int threads = hw ? (int)min(hw, 64u) : 1;
        for (int i = 4; i < argc; i++) {
            string a = argv[i];
            if (a == "--threads" && i + 1 < argc) {
                long long tv;
                if (!parseLL(argv[++i], tv) || tv < 1 || tv > 256) {
                    cerr << "Jumlah thread tidak valid\n"; return 1;
                }
                threads = (int)tv;
            } else if (a == "--worker" && i + 1 < argc) {
                worker = argv[++i];
                if (worker.size() > 64) {
                    cerr << "Nama worker terlalu panjang\n"; return 1;
                }
            } else { cerr << "Argumen tidak dikenal: " << a << "\n"; return 1; }
        }
        return runPoolMiner(endpoint.substr(0, colon), (int)pv, addr,
                            threads, worker);
    }
    (cmd == "help" ? cout : cerr) << "ChineseTahil Core (C++)\n"
         << "Perintah: genesis | wallet | mine [alamat] [jumlah] | miner [alamat] | "
         << "wallet [encrypt] | send wallet <tujuan> <CT> [--fee <CT>] | balance [alamat] | explorer | "
         << "node --port 8334 [--api-port 8333] [--peer host:8334] | api --port 8333 | "
         << "pool [--port 8335] [--peer host:8334] | "
         << "pool-miner <host:port> <alamatCT> [--threads N]\n";
    return cmd == "help" ? 0 : 1;
}
