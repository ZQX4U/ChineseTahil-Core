#pragma once
// Modul: Penyimpanan rantai/mempool di disk, saldo, validasi rantai, work, PoW.
// Kode dipindahkan apa adanya dari main.cpp (refactor struktur,
// tanpa perubahan konsensus/perilaku).
#include "block.h"
#include "transaction_sign.h"
// ---- rantai persisten + mempool ----
// Lock file antar-proses (node/miner/send berbagi data/): flock reentrant
// per-thread supaya fungsi bersarang tidak deadlock pada fd sendiri.
struct FileLock {
    static thread_local int depth;
    static thread_local int fd;
    bool held = false;
    FileLock() {
        if (depth++ > 0) return;
        mkdir("data", 0700);
        fd = open("data/.lock", O_CREAT | O_RDWR | O_NOFOLLOW, 0600);
        if (fd >= 0) { flock(fd, LOCK_EX); held = true; }
    }
    ~FileLock() {
        if (--depth == 0 && fd >= 0) { flock(fd, LOCK_UN); close(fd); fd = -1; }
    }
};
thread_local int FileLock::depth = 0;
thread_local int FileLock::fd = -1;
static string chainPath() { return "data/chain.txt"; }
static string mempoolPath() { return "data/mempool.txt"; }
static string txLine(const Tx& t) {
    string sig = t.sig.size() == 2 ? t.sig[0] + "," + t.sig[1] : string("");
    if (t.sender == "COINBASE")
        return t.sender + ">" + t.recipient + ":" + to_string(t.amount) + ":"
            + to_string(t.nonce) + ":" + sig + ":" + t.pubkey;
    return t.sender + ">" + t.recipient + ":" + to_string(t.amount) + ":"
        + to_string(t.fee) + ":" + to_string(t.nonce) + ":" + sig + ":" + t.pubkey;
}
static bool parseLL(const string& v, long long& out) {
    if (v.empty() || v.size() > 19) return false;
    auto r = from_chars(v.data(), v.data() + v.size(), out);
    return r.ec == errc() && r.ptr == v.data() + v.size();
}
static bool parseTx(const string& line, Tx& t) {
    vector<string> f; string cur;
    for (char c : line) { if (c == ':' || c == '>') { f.push_back(cur); cur.clear(); } else cur += c; }
    f.push_back(cur);
    t.sender = f[0];
    size_t base;  // indeks field nonce
    if (t.sender == "COINBASE") {
        if (f.size() != 6) return false;
        t.fee = 0; base = 3;
    } else {
        if (f.size() != 7) return false;  // tx biasa lama tanpa fee tidak sah
        if (!parseLL(f[3], t.fee)) return false;
        base = 4;
    }
    t.recipient = f[1];
    if (!parseLL(f[2], t.amount) || !parseLL(f[base], t.nonce)) return false;
    t.sig.clear();
    if (!f[base + 1].empty()) {
        auto pos = f[base + 1].find(',');
        if (pos == string::npos) return false;
        t.sig = {f[base + 1].substr(0, pos), f[base + 1].substr(pos + 1)};
    }
    t.pubkey = f[base + 2];
    return true;
}
enum LoadStatus { LOAD_OK, LOAD_MISSING, LOAD_CORRUPT };
// File tidak ada = rantai genesis baru. File ada tapi rusak = CORRUPT:
// pemanggil WAJIB berhenti dan mempertahankan file, jangan reset diam-diam
// ke genesis lalu menimpa rantai asli (kehilangan blok/saldo).
static LoadStatus loadChainFile(vector<Block>& blocks) {
    struct stat st;
    if (stat(chainPath().c_str(), &st) != 0)
        return errno == ENOENT ? (blocks = {genesis()}, LOAD_MISSING) : LOAD_CORRUPT;
    if (!S_ISREG(st.st_mode) || st.st_size > 100 * 1024 * 1024) return LOAD_CORRUPT;
    ifstream in(chainPath());
    if (!in) return LOAD_CORRUPT;
    blocks.clear(); string line;
    while (getline(in, line)) {
        if (line.empty()) continue;
        if (line.size() > 1024 * 1024) return LOAD_CORRUPT;
        vector<string> f; string cur;
        for (char c : line) { if (c == '\t') { f.push_back(cur); cur.clear(); } else cur += c; }
        f.push_back(cur);
        if (f.size() != 7) return LOAD_CORRUPT;
        Block b; long long diff;
        if (!parseLL(f[0], b.index) || !parseLL(f[3], b.nonce)
            || !parseLL(f[5], b.timestamp) || !parseLL(f[6], diff)) return LOAD_CORRUPT;
        if (diff < 3 || diff > 8) return LOAD_CORRUPT;  // cegah truncasi cast int
        b.prevHash = f[1]; b.hash = f[2]; b.difficulty = (int)diff;
        string txs = f[4]; size_t pos = 0;
        while (true) {
            size_t semi = txs.find(';', pos);
            Tx t;
            if (!parseTx(txs.substr(pos, semi - pos), t)) return LOAD_CORRUPT;
            b.txs.push_back(t);
            if (b.txs.size() > 100) return LOAD_CORRUPT;
            if (semi == string::npos) break;
            pos = semi + 1;
        }
        b.merkle = merkleRoot(b.txs);
        blocks.push_back(b);
        if (blocks.size() > 1000000) return LOAD_CORRUPT;
    }
    if (in.bad()) return LOAD_CORRUPT;
    if (blocks.empty()) return LOAD_CORRUPT;  // file kosong bukan genesis sah
    return LOAD_OK;
}
static bool writeAtomic(const string& path, const string& content) {
    FileLock lock;
    mkdir("data", 0700);
    string tmp = path + ".tmp." + to_string((long long)getpid());
    unlink(tmp.c_str());
    int fd = open(tmp.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW, 0600);
    if (fd < 0) return false;
    size_t off = 0;
    while (off < content.size()) {
        ssize_t n = write(fd, content.data() + off, content.size() - off);
        if (n <= 0) { close(fd); unlink(tmp.c_str()); return false; }
        off += (size_t)n;
    }
    if (fsync(fd) != 0 || close(fd) != 0) { unlink(tmp.c_str()); return false; }
    if (rename(tmp.c_str(), path.c_str()) != 0) { unlink(tmp.c_str()); return false; }
    int dfd = open("data", O_DIRECTORY);
    if (dfd >= 0) { fsync(dfd); close(dfd); }
    return true;
}
static bool saveChain(const vector<Block>& blocks) {
    FileLock lock;
    mkdir("data", 0700);
    string tmp = chainPath() + ".tmp." + to_string((long long)getpid());
    unlink(tmp.c_str());
    int fd = open(tmp.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW, 0600);
    if (fd < 0) { cerr << "GAGAL menyimpan rantai ke " << chainPath() << "\n"; return false; }
    FILE* out = fdopen(fd, "w");
    bool ok = out != nullptr;
    if (ok) {
        for (auto& b : blocks) {
            fprintf(out, "%lld\t%s\t%s\t%lld\t", b.index, b.prevHash.c_str(),
                    b.hash.c_str(), b.nonce);
            for (size_t i = 0; i < b.txs.size(); i++)
                fprintf(out, "%s%s", i ? ";" : "", txLine(b.txs[i]).c_str());
            fprintf(out, "\t%lld\t%d\n", b.timestamp, b.difficulty);
        }
        ok = !ferror(out) && fflush(out) == 0 && fsync(fileno(out)) == 0;
        if (fclose(out) != 0) ok = false;
    } else close(fd);
    if (!ok || rename(tmp.c_str(), chainPath().c_str()) != 0) {
        unlink(tmp.c_str());
        cerr << "GAGAL menyimpan rantai ke " << chainPath() << "\n";
        return false;
    }
    int dfd = open("data", O_DIRECTORY);
    if (dfd >= 0) { fsync(dfd); close(dfd); }
    return true;
}
static bool writeMempoolFile(const vector<Tx>& txs) {
    string content;
    for (auto& t : txs) content += txLine(t) + "\n";
    return writeAtomic(mempoolPath(), content);
}
static bool appendMempoolFile(const Tx& tx) {
    FileLock lock;
    mkdir("data", 0700);
    int fd = open(mempoolPath().c_str(), O_WRONLY | O_CREAT | O_APPEND | O_NOFOLLOW, 0600);
    if (fd < 0) return false;
    string line = txLine(tx) + "\n";
    bool ok = write(fd, line.data(), line.size()) == (ssize_t)line.size() && fsync(fd) == 0;
    close(fd);
    return ok;
}
// Baca tx mempool dari file (baris rusak dilewati, maks 10000 baris)
static vector<Tx> readMempoolFile() {
    vector<Tx> out;
    ifstream mp(mempoolPath()); string line; int lines = 0;
    while (getline(mp, line) && ++lines <= 10000) {
        if (line.empty() || line.size() > 4096) continue;
        Tx t; if (parseTx(line, t)) out.push_back(t);
    }
    return out;
}
struct FileStamp { long long sec = -1, nsec = -1, size = -1;
    bool operator==(const FileStamp& o) const { return sec == o.sec && nsec == o.nsec && size == o.size; }
    bool operator!=(const FileStamp& o) const { return !(*this == o); } };
static FileStamp stampOf(const string& path) {
    struct stat st;
    if (stat(path.c_str(), &st) != 0) return FileStamp{};
    return { (long long)st.st_mtim.tv_sec, (long long)st.st_mtim.tv_nsec, (long long)st.st_size };
}
static map<string, long long> balances(const vector<Block>& blocks) {
    map<string, long long> bal;
    for (auto& b : blocks) for (auto& t : b.txs) {
        if (t.sender != "COINBASE") bal[t.sender] -= t.amount + t.fee;
        bal[t.recipient] += t.amount;
    }
    return bal;
}
// Saldo bisa dibelanjakan di blok spendableAt: coinbase blok N hanya
// dihitung bila N+COINBASE_MATURITY <= spendableAt.
static map<string, long long> spendableBalances(const vector<Block>& blocks, long long spendableAt) {
    map<string, long long> bal;
    for (auto& b : blocks) for (auto& t : b.txs) {
        if (t.sender != "COINBASE") { bal[t.sender] -= t.amount + t.fee; bal[t.recipient] += t.amount; }
        else if (b.index + COINBASE_MATURITY <= spendableAt) bal[t.recipient] += t.amount;
    }
    return bal;
}
// Saldo satu alamat dalam satu lintasan tanpa membangun peta seluruh
// alamat: total dan bagian coinbase yang sudah matang di spendableAt.
struct AddrBalance { long long total = 0, spendableChain = 0; };
static AddrBalance balanceOf(const vector<Block>& blocks,
                             const string& addr, long long spendableAt) {
    AddrBalance out;
    for (auto& b : blocks) for (auto& t : b.txs) {
        if (t.sender == addr && t.sender != "COINBASE") {
            out.total -= t.amount + t.fee;
            out.spendableChain -= t.amount + t.fee;
        }
        if (t.recipient == addr) {
            out.total += t.amount;
            if (t.sender != "COINBASE"
                || b.index + COINBASE_MATURITY <= spendableAt)
                out.spendableChain += t.amount;
        }
    }
    return out;
}
// Ringkasan rantai untuk situs/penjelajah: statistik asli tanpa
// mengirim seluruh rantai. circulatingLi sama rumus situs: coinbase
// bukan alamat bakar dikurangi total fee (fee daur ulang, bukan emisi).
struct ChainSummary {
    long long height = -1, totalBlocks = 0, totalTxs = 0;
    long long circulatingLi = 0; int difficulty = 0; string tip;
};
static ChainSummary computeChainSummary(const vector<Block>& blocks) {
    ChainSummary out;
    out.totalBlocks = (long long)blocks.size();
    if (!blocks.empty()) {
        out.height = blocks.back().index;
        out.tip = blocks.back().hash;
        out.difficulty = blocks.back().difficulty;
    }
    for (auto& b : blocks) for (auto& t : b.txs) {
        out.totalTxs++;
        if (t.sender == "COINBASE") {
            if (t.recipient != "CTGENESISBURNADDRESS00000000000000")
                out.circulatingLi += t.amount;
        } else out.circulatingLi -= t.fee;
    }
    return out;
}
static bool validAddress(const string& addr) {
    if (addr.rfind("CT",0)!=0 || addr.size()>40) return false;
    static const string A="123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
    vector<uint8_t> bytes(1,0);
    for (size_t i=2;i<addr.size();i++) {
        size_t v=A.find(addr[i]); if(v==string::npos) return false;
        int carry=(int)v;
        for (size_t j=0;j<bytes.size();j++){ carry+=bytes[j]*58; bytes[j]=carry%256; carry/=256; }
        while(carry){ bytes.push_back(carry%256); carry/=256; }
    }
    // bytes little-endian; hitung leading '1'
    size_t pad=0; while(2+pad<addr.size() && addr[2+pad]=='1') pad++;
    vector<uint8_t> raw(pad,0);
    for(int i=(int)bytes.size()-1;i>=0;i--) if(!(raw.size()==pad && bytes[i]==0 && i==(int)bytes.size()-1 && pad>0)) raw.push_back(bytes[i]);
    // buang nol berlebih di depan hasil konversi
    while(raw.size()>24 && raw[0]==0) raw.erase(raw.begin());
    if(raw.size()!=24) return false;
    vector<uint8_t> payload(raw.begin(),raw.begin()+20);
    auto chk=sha256d(payload);
    if(!equal(chk.begin(),chk.begin()+4,raw.begin()+20)) return false;
    return addr == "CT" + base58(raw);  // kanonik saja, sama seperti Python/wallet
}
// trusted: blok awal yang PERSIS sama dengan rantai lokal tervalidasi;
// lewati PoW/merkle/ECDSA-nya (anti DoS validasi ulang O(n) tiap blok baru,
// sama seperti _trusted di Python), state saldo/nonce/maturity tetap dibangun.
static bool validateChain(const vector<Block>& blocks, size_t trusted = 0) {
    if (blocks.empty() || blocks.size() > 1000000) return false;
    Block g=genesis();
    auto& g0 = blocks[0];
    if (g0.index!=0 || g0.timestamp!=g.timestamp || g0.prevHash!=g.prevHash || g0.hash!=g.hash
        || g0.merkle!=g.merkle || g0.nonce!=g.nonce || g0.difficulty!=g.difficulty
        || g0.txs.size()!=1 || g0.txs[0].sender!="COINBASE"
        || g0.txs[0].recipient!=g.txs[0].recipient || g0.txs[0].amount!=g.txs[0].amount
        || g0.txs[0].nonce!=0 || !g0.txs[0].pubkey.empty() || !g0.txs[0].sig.empty()) return false;
    map<string, long long> bal; map<string, long long> nonces; set<string> seenTxids;
    vector<tuple<long long,string,long long>> immature;  // (matang di, penerima, jumlah)
    if (trusted > blocks.size()) trusted = blocks.size();
    for (size_t i = 0; i < blocks.size(); i++) {
        auto& b = blocks[i];
        if (i < trusted) {
            vector<tuple<long long,string,long long>> still;
            for (auto& im : immature) {
                if (get<0>(im) <= (long long)i) bal[get<1>(im)] += get<2>(im);
                else still.push_back(im);
            }
            immature = still;
            for (size_t j = 1; j < b.txs.size(); j++) {
                bal[b.txs[j].sender] -= b.txs[j].amount + b.txs[j].fee;
                bal[b.txs[j].recipient] += b.txs[j].amount;
                nonces[b.txs[j].sender] = b.txs[j].nonce + 1;
            }
            for (auto& t : b.txs) seenTxids.insert(t.txid());
            immature.emplace_back((long long)i + COINBASE_MATURITY,
                                  b.txs[0].recipient, b.txs[0].amount);
            continue;
        }
        if (b.index != (long long)i) return false;
        if (i && b.prevHash != blocks[i-1].hash) return false;
        if (b.txs.empty() || b.txs.size()>100) return false;
        if (b.difficulty<3 || b.difficulty>8 || b.nonce<0 || b.timestamp<1735689600) return false;
        if (!isHex(b.prevHash,64) || !isHex(b.merkle,64) || !isHex(b.hash,64)) return false;
        if (b.canonicalSize() > MAX_BLOCK_BYTES) return false;
        if (b.merkle != merkleRoot(b.txs)) return false;
        if (b.computeHash() != b.hash) return false;
        if (b.hash.rfind(string(b.difficulty, '0'), 0) != 0) return false;
        if (i) {
            if (b.difficulty != nextDifficulty(blocks, i)) return false;
            vector<long long> ts;
            for(size_t j=(i>11?i-11:0);j<i;j++) ts.push_back(blocks[j].timestamp);
            sort(ts.begin(),ts.end());
            if (b.timestamp <= ts[ts.size()/2]) return false;
            if (!timewarpRuleOk((long long)i, b.timestamp,
                                blocks[i-1].timestamp)) return false;
        }
        if (b.timestamp > (long long)time(nullptr) + 7200) return false;
        if (b.txs[0].sender != "COINBASE" || !b.txs[0].pubkey.empty() || !b.txs[0].sig.empty()) return false;
        if (b.txs[0].fee != 0) return false;
        long long totalFees = 0;
        for (size_t j = 1; j < b.txs.size(); j++) {
            if (b.txs[j].fee < MIN_FEE || b.txs[j].fee > MAX_SUPPLY) return false;
            totalFees += b.txs[j].fee;
        }
        if (b.txs[0].amount != blockReward(i) + totalFees || b.txs[0].nonce != (long long)i) return false;
        if (i && !validAddress(b.txs[0].recipient)) return false;
        set<string> txids;
        for (auto& t:b.txs) {
            string id = t.txid();
            if(!txids.insert(id).second || !seenTxids.insert(id).second) return false;
        }
        {   // coinbase blok N matang di blok N+100
            vector<tuple<long long,string,long long>> still;
            for (auto& im : immature) {
                if (get<0>(im) <= (long long)i) bal[get<1>(im)] += get<2>(im);
                else still.push_back(im);
            }
            immature = still;
        }
        for (size_t j = 1; j < b.txs.size(); j++) {
            auto& t = b.txs[j];
            if (t.sender=="COINBASE" || !validAddress(t.sender) || !validAddress(t.recipient)) return false;
            if (t.amount<=0 || t.amount>MAX_SUPPLY || t.nonce<0) return false;
            if (t.fee<MIN_FEE || t.fee>MAX_SUPPLY || t.amount + t.fee > MAX_SUPPLY) return false;
            // cek murah (nonce/saldo) sebelum ECDSA mahal: anti amplifikasi DoS
            if (t.nonce != nonces[t.sender]) return false;
            if (bal[t.sender] < t.amount + t.fee) return false;
            if (!verifyTx(t)) return false;
            bal[t.sender] -= t.amount + t.fee; bal[t.recipient]+=t.amount; nonces[t.sender]++;
        }
        immature.emplace_back((long long)i + COINBASE_MATURITY, b.txs[0].recipient, b.txs[0].amount);
    }
    return true;
}
static unsigned __int128 chainWork(const vector<Block>& blocks){
    unsigned __int128 w=0;
    for(auto&b:blocks){
        if (b.difficulty < 3 || b.difficulty > 8) return 0;  // klaim difficulty liar bukan work
        unsigned __int128 x=1; for(int i=0;i<b.difficulty;i++) x*=16; w+=x;
    }
    return w;
}
static bool blockPowValid(const Block& b) {
    return b.difficulty >= 3 && b.difficulty <= 8 && !b.txs.empty() && b.txs.size() <= 100
        && isHex(b.prevHash,64) && isHex(b.merkle,64) && isHex(b.hash,64)
        && b.canonicalSize() <= MAX_BLOCK_BYTES
        && b.merkle == merkleRoot(b.txs) && b.computeHash() == b.hash
        && b.hash.rfind(string(b.difficulty, '0'), 0) == 0;
}

