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
// ---- Wallet CLI terenkripsi kata sandi (opsional, dianjurkan) ----
// Format berkas terenkripsi (izin tetap 0600):
//   CTWALLET1
//   address=<alamat CT publik>
//   kdf=pbkdf2-hmac-sha256 iter=200000 salt=<hex 16 byte>
//   cipher=aes-256-gcm nonce=<hex 12 byte> ct=<hex priv32||tag16>
// Alamat publik disimpan polos agar mine/balance tanpa kata sandi
// tetap berjalan; kunci privat hanya dibuka untuk send wallet.
// Berkas polos lama (satu baris hex) tetap dibaca demi kompatibilitas
// miner yang sudah berjalan, dengan peringatan dan perintah
// `wallet encrypt` untuk memindahkannya. Kata sandi diambil dari
// prompt terminal (echo mati) atau CT_WALLET_PASSWORD dari
// lingkungan lokal pemilik; jangan tulis kata sandi di script/repo.
static bool walletPassword(string& out, bool confirm) {
    const char* env = getenv("CT_WALLET_PASSWORD");
    if (env && *env) { out = env; return true; }
    if (!isatty(STDIN_FILENO)) {
        cerr << "Kata sandi wallet diperlukan: jalankan di terminal "
                "atau tetapkan CT_WALLET_PASSWORD di lingkungan lokal.\n";
        return false;
    }
    auto prompt = [](const char* label, string& value) {
        cerr << label << flush;
        termios oldt{};
        bool echoOff = tcgetattr(STDIN_FILENO, &oldt) == 0;
        if (echoOff) {
            termios t = oldt; t.c_lflag &= ~(tcflag_t)ECHO;
            tcsetattr(STDIN_FILENO, TCSANOW, &t);
        }
        bool ok = (bool)std::getline(cin, value);
        if (echoOff) tcsetattr(STDIN_FILENO, TCSANOW, &oldt);
        cerr << "\n";
        return ok;
    };
    if (!prompt("Kata sandi wallet CLI: ", out) || out.empty()) {
        cerr << "Kata sandi kosong ditolak.\n";
        return false;
    }
    if (confirm) {
        string again;
        if (!prompt("Ulangi kata sandi wallet CLI: ", again)
            || again != out) {
            cerr << "Kata sandi tidak sama; wallet tidak diubah.\n";
            OPENSSL_cleanse(out.data(), out.size());
            return false;
        }
        OPENSSL_cleanse(again.data(), again.size());
    }
    return true;
}
static bool walletKeyFromPassword(const string& password,
                                  const vector<uint8_t>& salt,
                                  array<uint8_t, 32>& key) {
    return PKCS5_PBKDF2_HMAC(password.data(), (int)password.size(),
                             salt.data(), (int)salt.size(), 200000,
                             EVP_sha256(), (int)key.size(),
                             key.data()) == 1;
}
static bool encryptWalletContent(const Wallet& w, const string& password,
                                 string& content) {
    vector<uint8_t> salt(16), nonceBytes(12);
    if (RAND_bytes(salt.data(), (int)salt.size()) != 1
        || RAND_bytes(nonceBytes.data(), (int)nonceBytes.size()) != 1)
        return false;
    array<uint8_t, 32> key{};
    array<uint8_t, 12> nonce{};
    copy(nonceBytes.begin(), nonceBytes.end(), nonce.begin());
    string privHex = w.privHex();
    vector<uint8_t> priv = unhex(privHex);
    vector<uint8_t> aad(w.address.begin(), w.address.end());
    vector<uint8_t> ctTag;
    bool ok = priv.size() == 32
        && walletKeyFromPassword(password, salt, key)
        && aesGcmEncrypt(key, nonce, aad,
                         string((const char*)priv.data(), priv.size()),
                         ctTag);
    OPENSSL_cleanse(key.data(), key.size());
    OPENSSL_cleanse(priv.data(), priv.size());
    OPENSSL_cleanse(privHex.data(), privHex.size());
    if (!ok) return false;
    content = "CTWALLET1\naddress=" + w.address
        + "\nkdf=pbkdf2-hmac-sha256 iter=200000 salt=" + hexOf(salt)
        + "\ncipher=aes-256-gcm nonce=" + hexOf(nonceBytes)
        + " ct=" + hexOf(ctTag) + "\n";
    return true;
}
static bool parseEncryptedWallet(const string& content, string& address,
                                 vector<uint8_t>& salt,
                                 array<uint8_t, 12>& nonce,
                                 vector<uint8_t>& ctTag) {
    istringstream in(content);
    string line, kdfLine, cipherLine;
    if (!getline(in, line) || line != "CTWALLET1") return false;
    if (!getline(in, line) || line.rfind("address=", 0) != 0) return false;
    address = line.substr(8);
    if (!validAddress(address)) return false;
    if (!getline(in, kdfLine) || !getline(in, cipherLine)) return false;
    auto field = [](const string& text, const string& name) {
        size_t pos = text.find(name + "=");
        if (pos == string::npos) return string();
        size_t begin = pos + name.size() + 1;
        size_t end = text.find(' ', begin);
        return text.substr(begin, end == string::npos
                                      ? string::npos : end - begin);
    };
    if (kdfLine.rfind("kdf=pbkdf2-hmac-sha256 iter=200000 ", 0) != 0)
        return false;
    string saltHex = field(kdfLine, "salt");
    string nonceHex = field(cipherLine, "nonce");
    string ctHex = field(cipherLine, "ct");
    if (cipherLine.rfind("cipher=aes-256-gcm ", 0) != 0
        || !isLowerHex(saltHex, 32) || !isLowerHex(nonceHex, 24)
        || !isLowerHex(ctHex, 96))
        return false;
    salt = unhex(saltHex);
    vector<uint8_t> nonceBytes = unhex(nonceHex);
    copy(nonceBytes.begin(), nonceBytes.end(), nonce.begin());
    ctTag = unhex(ctHex);
    return salt.size() == 16 && ctTag.size() == 48;
}
static bool walletFileIsEncrypted() {
    ifstream in(walletPath());
    string first;
    return in && getline(in, first) && first == "CTWALLET1";
}
// Wallet persisten 0600, tidak pernah ditimpa diam-diam (reward ke alamat
// yang private key-nya hilang = koin hilang selamanya).
// needPriv=false hanya membaca alamat publik (mine/balance), jadi
// wallet terenkripsi tidak meminta kata sandi untuk alur miner.
static bool loadWalletFile(Wallet& w, bool create, bool needPriv = true) {
    FileLock lock;
    ifstream in(walletPath());
    if (in) {
        struct stat st;
        if (stat(walletPath().c_str(), &st) == 0
            && (st.st_mode & 0077) != 0) {
            chmod(walletPath().c_str(), 0600);
            cerr << "Izin data/wallet.txt diketatkan ke 0600.\n";
        }
        string content((istreambuf_iterator<char>(in)),
                       istreambuf_iterator<char>());
        if (content.rfind("CTWALLET1\n", 0) == 0) {
            string address;
            vector<uint8_t> salt, ctTag;
            array<uint8_t, 12> nonce{};
            if (!parseEncryptedWallet(content, address, salt, nonce, ctTag)) {
                cerr << "File wallet terenkripsi data/wallet.txt rusak\n";
                return false;
            }
            if (!needPriv) {
                w = Wallet();
                w.address = address;
                return true;
            }
            string password;
            if (!walletPassword(password, false)) return false;
            array<uint8_t, 32> key{};
            string priv;
            vector<uint8_t> aad(address.begin(), address.end());
            bool ok = walletKeyFromPassword(password, salt, key)
                && aesGcmDecrypt(key, nonce, aad, ctTag, priv);
            OPENSSL_cleanse(key.data(), key.size());
            OPENSSL_cleanse(password.data(), password.size());
            if (!ok || priv.size() != 32) {
                cerr << "Kata sandi wallet salah atau berkas rusak.\n";
                return false;
            }
            string privHex = hexOf(vector<uint8_t>(priv.begin(), priv.end()));
            OPENSSL_cleanse(priv.data(), priv.size());
            if (!Wallet::validPrivHex(privHex)) {
                cerr << "Isi wallet terenkripsi tidak valid.\n";
                return false;
            }
            w = Wallet::fromHex(privHex);
            OPENSSL_cleanse(privHex.data(), privHex.size());
            if (w.address != address) {
                cerr << "Alamat wallet terenkripsi tidak cocok.\n";
                return false;
            }
            return true;
        }
        istringstream first(content);
        string hex; first >> hex;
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
    string content;
    const char* env = getenv("CT_WALLET_PASSWORD");
    if (env && *env) {
        if (!encryptWalletContent(w, env, content)) {
            cerr << "Gagal mengenkripsi wallet baru\n";
            return false;
        }
    } else {
        // Tanpa kata sandi eksplisit, perilaku lama dipertahankan
        // agar miner/script tidak macet; perintah wallet memberi
        // peringatan dan jalan enkripsi. Jangan simpan saldo besar.
        content = w.privHex() + "\n";
    }
    int fd = open(walletPath().c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW, 0600);
    if (fd < 0) return loadWalletFile(w, false, needPriv);
    bool ok = write(fd, content.data(), content.size()) == (ssize_t)content.size()
        && fsync(fd) == 0;
    close(fd);
    OPENSSL_cleanse(content.data(), content.size());
    if (!ok) { cerr << "Gagal menyimpan wallet\n"; return false; }
    return true;
}
// Pindahkan wallet polos lama ke format terenkripsi kata sandi.
// Alamat tidak berubah; berkas diganti atomik dengan izin 0600.
static bool encryptWalletFile() {
    if (walletFileIsEncrypted()) {
        cout << "Wallet CLI sudah terenkripsi kata sandi.\n";
        return true;
    }
    Wallet w;
    if (!loadWalletFile(w, false, true)) return false;
    string password, content;
    if (!walletPassword(password, true)) return false;
    bool ok = encryptWalletContent(w, password, content);
    OPENSSL_cleanse(password.data(), password.size());
    if (!ok || !writeAtomic(walletPath(), content)) {
        cerr << "Gagal mengenkripsi data/wallet.txt; berkas lama dipertahankan.\n";
        return false;
    }
    chmod(walletPath().c_str(), 0600);
    cout << "Wallet CLI terenkripsi kata sandi. Alamat tetap "
         << w.address << "\n";
    cout << "Kata sandi yang hilang berarti kunci tidak dapat dibuka; "
            "cadangkan kata sandi secara luring.\n";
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
    // Awal periode sesudah aktivasi anti-time-warp: timestamp tidak
    // boleh di bawah induk (lihat timewarpRuleOk di block.h).
    if (!timewarpRuleOk(b.index, b.timestamp, chain.back().timestamp))
        b.timestamp = chain.back().timestamp;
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

