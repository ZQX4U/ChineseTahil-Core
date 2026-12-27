// Tes unit inti C++ ChineseTahil: konsensus persis Python/golden vectors.
// main.cpp di-include dengan main dinonaktifkan supaya fungsi static teruji
// langsung (reward, difficulty, validasi, reorg) tanpa permukaan CLI baru.
#define main ct_cli_main_disabled
#include "../src/main.cpp"
#include <random>
#undef main

static int PASS = 0, FAIL = 0;
static void check(const string& name, bool cond) {
    if (cond) { cout << "LOLOS: " << name << "\n"; PASS++; }
    else { cout << "GAGAL: " << name << "\n"; FAIL++; }
}
// Bangun rantai deterministik: coinbase blok 1 ke miner, sisanya ke sink,
// timestamp +step/blok (200 = lambat difficulty turun 3, 1 = cepat naik).
static vector<Block> buildChain(const string& miner, const string& sink,
                                long long height, long long step = 200,
                                const map<long long, vector<Tx>>& extra = {},
                                const string& coinbaseTo = "") {
    vector<Block> blocks = {genesis()};
    for (long long i = 1; i <= height; i++) {
        Block b;
        b.index = i; b.prevHash = blocks.back().hash;
        b.timestamp = 1735689600 + step * i;
        b.difficulty = nextDifficulty(blocks);
        auto it = extra.find(i);
        long long fees = 0;
        if (it != extra.end()) for (auto& t : it->second) fees += t.fee;
        b.txs = {coinbase(coinbaseTo.empty() ? (i == 1 ? miner : sink) : coinbaseTo, i, fees)};
        if (it != extra.end())
            b.txs.insert(b.txs.end(), it->second.begin(), it->second.end());
        b.merkle = merkleRoot(b.txs);
        string target(b.difficulty, '0');
        while (true) {
            b.hash = b.computeHash();
            if (b.hash.rfind(target, 0) == 0) break;
            b.nonce++;
        }
        blocks.push_back(b);
    }
    return blocks;
}
// Perpanjang rantai yang ada sampai tinggi `to`, coinbase ke cbTo.
static vector<Block> extendChain(vector<Block> bs, long long to,
                                 const string& cbTo) {
    for (long long i = (long long)bs.size(); i <= to; i++) {
        Block b; b.index = i; b.prevHash = bs.back().hash;
        b.timestamp = 1735689600 + 200 * i;
        b.difficulty = nextDifficulty(bs);
        b.txs = {coinbase(cbTo, i)};
        b.merkle = merkleRoot(b.txs);
        string target(b.difficulty, '0');
        while (true) {
            b.hash = b.computeHash();
            if (b.hash.rfind(target, 0) == 0) break;
            b.nonce++;
        }
        bs.push_back(b);
    }
    return bs;
}
static Tx signedTx(Wallet& w, const string& to, long long amount, long long nonce,
                   long long fee = MIN_FEE) {
    Tx t; t.sender = w.address; t.recipient = to; t.amount = amount; t.fee = fee;
    t.nonce = nonce; t.pubkey = hexOf(w.pub);
    signTx(w, t);
    return t;
}

int main() {
    // ---- genesis + golden vectors ----
    Block g = genesis();
    check("genesis hash golden",
          g.hash == "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18");
    check("genesis nonce/timestamp/difficulty",
          g.nonce == 31900 && g.timestamp == 1735689600 && g.difficulty == 4);
    check("genesis merkle golden",
          g.merkle == "773270f853acde2b9d5bce2801ceb37420f73a6546bc2f35ef160abaf2858896");
    check("sha256 kosong",
          hexOf(sha256(string(""))) ==
          "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    check("sha256 abc + sha256d kosong vektor standar",
          hexOf(sha256(string("abc"))) ==
          "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
          && hexOf(sha256d(string(""))) ==
          "5df6e0e2761359d30a8275058e299fcc0381534545f55cf43e41983f5d4c9456");
    Wallet w1 = Wallet::fromHex(
        "0000000000000000000000000000000000000000000000000000000000000001");
    check("wallet privkey 1 alamat golden",
          w1.address == "CT2Qew9628up4XwNAGWsP66GfaBhicW973g");
    check("wallet privkey 1 pubkey golden",
          hexOf(w1.pub) ==
          "0279be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798");
    Wallet recv = Wallet::fromHex(
        "0000000000000000000000000000000000000000000000000000000000000002");
    Tx golden = signedTx(w1, "CTLoDDFaA7ynCsR28K4XgTRQVnkPUxcmzQ6", 12345, 0);
    check("tx bertanda tangan golden (RFC6979 deterministik)",
          golden.fee == 1
          && golden.txid() == "4a6ed49267d114a5ddca2a1c8f60c4d0b898071d05f448ed103fff77df450889"
          && golden.sig[0] == "0c976cbf5e8b798101a1f3f74c3fd4931fcc7f6e84bb69332f908722809bff03"
          && golden.sig[1] == "421d57b866dee979c104c713292fddf03b47ee3150964889640b454ac2596902");
    check("verify tx golden", verifyTx(golden));
    {
        auto upper = [](string v) {
            for (char& c : v) c = (char)toupper((unsigned char)c);
            return v;
        };
        Tx upperPub = golden; upperPub.pubkey = upper(upperPub.pubkey);
        Tx upperR = golden; upperR.sig[0] = upper(upperR.sig[0]);
        Tx upperS = golden; upperS.sig[1] = upper(upperS.sig[1]);
        Tx mixedPub = golden; mixedPub.pubkey[2] = 'B';
        check("pubkey/sig hex huruf besar non-kanonik ditolak",
              upperPub.pubkey != golden.pubkey && upperR.sig[0] != golden.sig[0]
              && upperS.sig[1] != golden.sig[1]
              && !verifyTx(upperPub) && !verifyTx(upperR)
              && !verifyTx(upperS) && !verifyTx(mixedPub));
    }
    check("alamat kanonik saja",
          validAddress(w1.address) && !validAddress("CT1" + w1.address.substr(2))
          && !validAddress("CT" + string(38, '1')) && !validAddress("bukanalamat"));
    check("fmtCT persis tanpa float",
          fmtCT(50000) == "50" && fmtCT(6250) == "6.25" && fmtCT(1) == "0.001"
          && fmtCT(999940000) == "999940" && fmtCT(1234567) == "1234.567");

    // ---- halving + suplai sampai era akhir ----
    check("reward jadwal golden",
          blockReward(0) == 50000 && blockReward(1) == 50000
          && blockReward(9999) == 50000 && blockReward(10000) == 25000
          && blockReward(20000) == 12500 && blockReward(30000) == 6250
          && blockReward(100000) == 48 && blockReward(160000) == 0
          && blockReward(1000000) == 0);
    long long total = 0;
    for (long long h = 0; h < 300000; h++) total += blockReward(h);
    check("suplai total terjadwal 999.940 CT <= mentok 1 juta",
          total == 999940000 && total <= MAX_SUPPLY);
    check("issuedBefore batas era",
          issuedBefore(0) == 0 && issuedBefore(10000) == 500000000
          && issuedBefore(20000) == 750000000 && issuedBefore(160000) == 999940000);

    // ---- difficulty stress: retarget, batas persis, clamp 3..8 ----
    auto fakeBlocks = [](int n, long long step, int diff) {
        vector<Block> bs;
        for (int i = 0; i < n; i++) {
            Block b; b.index = i; b.timestamp = 1735689600 + step * i;
            b.difficulty = diff; bs.push_back(b);
        }
        return bs;
    };
    check("difficulty awal 4 dan tetap sebelum retarget",
          nextDifficulty({}) == 4
          && nextDifficulty(fakeBlocks(10, 1, 4)) == 4
          && nextDifficulty(fakeBlocks(12, 1, 4)) == 4);
    // jendela 10 blok: elapsed = 9*step; <270 naik, >1080 turun, persis = tetap
    check("difficulty cepat naik / lambat turun",
          nextDifficulty(fakeBlocks(11, 29, 4)) == 5
          && nextDifficulty(fakeBlocks(11, 121, 4)) == 3);
    check("difficulty batas persis 270/1080 tetap",
          nextDifficulty(fakeBlocks(11, 30, 4)) == 4
          && nextDifficulty(fakeBlocks(11, 120, 4)) == 4);
    check("difficulty clamp bawah 3 atas 8",
          nextDifficulty(fakeBlocks(11, 1000, 3)) == 3
          && nextDifficulty(fakeBlocks(11, 1, 8)) == 8
          && nextDifficulty(fakeBlocks(11, 1, 7)) == 8);
    // stress berurutan: blok cepat terus -> naik tiap retarget sampai clamp
    {
        vector<Block> bs = fakeBlocks(1, 1, 4);
        vector<int> seen;
        for (int i = 1; i <= 61; i++) {
            Block b; b.index = i; b.timestamp = 1735689600 + i;
            b.difficulty = nextDifficulty(bs); bs.push_back(b);
            if (i % 10 == 1 && i > 1) seen.push_back(b.difficulty);
        }
        check("difficulty stress naik berurutan lalu clamp 8",
              seen == vector<int>({5, 6, 7, 8, 8, 8}));
    }
    {
        vector<Block> bs = fakeBlocks(1, 1000, 6);
        vector<int> seen;
        for (int i = 1; i <= 41; i++) {
            Block b; b.index = i; b.timestamp = 1735689600 + 1000LL * i;
            b.difficulty = nextDifficulty(bs); bs.push_back(b);
            if (i % 10 == 1 && i > 1) seen.push_back(b.difficulty);
        }
        check("difficulty stress turun berurutan lalu clamp 3",
              seen == vector<int>({5, 4, 3, 3}));
    }

    // ---- maturity: coinbase blok 1 (H=1), H+99=100 ditolak, H+100=101 diterima ----
    Wallet miner = Wallet::fromHex(
        "000000000000000000000000000000000000000000000000000000000000000b");
    Wallet sink = Wallet::fromHex(
        "000000000000000000000000000000000000000000000000000000000000000c");
    Tx spend = signedTx(miner, recv.address, 1000, 0);
    check("maturity konstanta 100", COINBASE_MATURITY == 100);
    check("spend di blok 50 ditolak",
          !validateChain(buildChain(miner.address, sink.address, 50, 200, {{50, {spend}}})));
    check("spend di H+99 (blok 100) ditolak",
          !validateChain(buildChain(miner.address, sink.address, 100, 200, {{100, {spend}}})));
    check("spend di H+100 (blok 101) diterima",
          validateChain(buildChain(miner.address, sink.address, 101, 200, {{101, {spend}}})));
    {
        auto chain99 = buildChain(miner.address, sink.address, 99);
        auto chain100 = buildChain(miner.address, sink.address, 100);
        check("spendable tip 99 = 0, tip 100 = 50 CT",
              spendableBalances(chain99, 100)[miner.address] == 0
              && spendableBalances(chain100, 101)[miner.address] == 50000
              && balances(chain100)[miner.address] == 50000);
    }

    // ---- negatif/nol/overflow/replay/high-S/double-spend ----
    {
        auto base = buildChain(miner.address, sink.address, 101);
        g_chain = base; g_mempool.clear(); g_mempoolSeen.clear();
        check("mempool tx sah diterima", addTxReasonLocked(spend, false) == TX_OK);
        check("replay tx sama ditolak", addTxReasonLocked(spend, false) == TX_REJECT);
        Tx zero = signedTx(miner, recv.address, 0, 1);
        Tx neg = signedTx(miner, recv.address, -1000, 1);
        Tx over = signedTx(miner, recv.address, MAX_SUPPLY + 1, 1);
        Tx huge = signedTx(miner, recv.address, 9223372036854775807LL, 1);
        check("amount nol/negatif/overflow ditolak",
              addTxReasonLocked(zero, false) == TX_REJECT
              && addTxReasonLocked(neg, false) == TX_REJECT
              && addTxReasonLocked(over, false) == TX_REJECT
              && addTxReasonLocked(huge, false) == TX_REJECT);
        Tx wrongNonce = signedTx(miner, recv.address, 1000, 7);
        Tx tooMuch = signedTx(miner, recv.address, 9999000, 1);
        check("nonce loncat dan saldo kurang ditolak",
              addTxReasonLocked(wrongNonce, false) == TX_REJECT
              && addTxReasonLocked(tooMuch, false) == TX_REJECT);
        // high-S: s' = N - s harus ditolak walau ECDSA matematis sah
        Tx highS = signedTx(miner, recv.address, 1000, 1);
        {
            BIGNUM* s = nullptr; BN_hex2bn(&s, highS.sig[1].c_str());
            BIGNUM* ns = BN_new();
            BN_sub(ns, EC_GROUP_get0_order(Wallet::group()), s);
            char* h = BN_bn2hex(ns); string hs = h;
            highS.sig[1] = string(64 - hs.size(), '0') + hs;
            OPENSSL_free(h); BN_clear_free(s); BN_clear_free(ns);
        }
        check("high-S ditolak sebagai sig rusak",
              !verifyTx(highS) && addTxReasonLocked(highS, false) == TX_SIG);
        Tx forged = signedTx(recv, recv.address, 1000, 0);
        forged.sender = miner.address;
        check("tanda tangan palsu ditolak", addTxReasonLocked(forged, false) != TX_OK);
        g_mempool.clear(); g_mempoolSeen.clear();
    }
    {
        // replay lintas blok: tx yang sama dua kali dalam rantai ditolak
        Tx spend2 = signedTx(miner, recv.address, 1000, 1);
        auto chain = buildChain(miner.address, sink.address, 103, 200,
                                {{101, {spend}}, {102, {spend2}}, {103, {spend}}});
        check("replay lintas blok ditolak validasi", !validateChain(chain));
        auto dbl = buildChain(miner.address, sink.address, 102, 200,
                              {{101, {spend}}, {102, {signedTx(miner, recv.address, 49500, 1)}}});
        check("double-spend melebihi saldo ditolak", !validateChain(dbl));
    }

    // ---- reorg: rollback nonce/saldo/maturity + batas kedalaman ----
    {
        // Rantai A: spend terkonfirmasi blok 101. Fork B lebih berat tanpa
        // spend, coinbase blok 102-103 ke sink: sesudah reorg saldo penerima
        // kembali 0, nonce pengirim bisa dipakai lagi, coinbase A hilang.
        auto chainA = buildChain(miner.address, sink.address, 101, 200,
                                 {{101, {spend}}});
        auto chainB = buildChain(miner.address, sink.address, 103);
        g_chain = chainA; g_mempool.clear(); g_mempoolSeen.clear();
        check("reorg work lebih besar diterima", replaceChainLocked(chainB));
        check("reorg rollback saldo penerima",
              balances(g_chain)[recv.address] == 0
              && balances(g_chain)[miner.address] == 50000);
        // tx yatim reorg kembali sendiri ke mempool (nonce rollback);
        // menambahkannya lagi adalah duplikat
        check("reorg rollback nonce: tx yatim kembali ke mempool sendiri",
              g_mempool.size() == 1 && g_mempool[0].txid() == spend.txid()
              && addTxReasonLocked(spend, false) != TX_OK);
        g_mempool.clear(); g_mempoolSeen.clear();
        check("reorg work sama/lebih kecil ditolak",
              !replaceChainLocked(chainA) && !replaceChainLocked(chainB));
        // reorg dalam >100: rantai lokal 150, fork dari genesis 160 blok
        auto deep = buildChain(miner.address, sink.address, 150);
        auto forkDeep = buildChain(sink.address, miner.address, 160, 200, {},
                                   sink.address);
        g_chain = deep;
        check("reorg lebih dalam dari 100 blok ditolak",
              !replaceChainLocked(forkDeep));
        check("rantai lokal utuh sesudah reorg dalam ditolak",
              g_chain.back().hash == deep.back().hash);
        // maturity sesudah reorg: coinbase fork blok 1 ke sink belum matang
        // di tip 100, matang untuk blok 101
        auto fork100 = buildChain(sink.address, miner.address, 100, 200, {},
                                  sink.address);
        check("maturity coinbase fork H+99 belum matang",
              spendableBalances(fork100, 100)[sink.address] < balances(fork100)[sink.address]);
    }

    // ---- paritas rantai panjang 520 blok + blok rusak ----
    {
        auto chain = buildChain(miner.address, sink.address, 520, 200,
                                {{101, {spend}}});
        check("rantai 520 blok valid", validateChain(chain));
        check("saldo rantai 520 persis",
              balances(chain)[miner.address] == 48999
              && balances(chain)[recv.address] == 1000
              && balances(chain)[sink.address] == 519LL * 50000 + 1);
        auto tampered = chain;
        tampered[300].txs[0].recipient = recv.address;
        check("blok tengah dirusak ditolak", !validateChain(tampered));
        auto inflated = chain;
        inflated[520].txs[0].amount = 999000;
        check("reward digelembungkan ditolak", !validateChain(inflated));
        auto future = chain;
        future[520].timestamp = time(nullptr) + 999999;
        check("timestamp masa depan ditolak", !validateChain(future));
        check("chainWork difficulty liar = 0",
              chainWork(vector<Block>{[] { Block b; b.difficulty = 100; return b; }()}) == 0);
    }


    // ---- fitur/edge tambahan: parser, skema, alamat, kunci ----
    {
        Json j;
        check("parser JSON sah + surrogate pair",
              parseJson("{\"a\":[1,-2,true,null,\"x\\ud83d\\ude00\"]}", j)
              && j.o["a"].a[4].s.size() == 5);
        bool allBad = true;
        for (const char* bad : {"{\"a\":1,\"a\":2}", "{\"a\":1.5}", "{\"a\":1e3}",
                                "{\"a\":01}", "{\"a\":NaN}", "{\"a\":Infinity}",
                                "{\"a\":1}garbage", "{\"a\":\"\\ud800\"}",
                                "{\"a\":\"\\udc00\"}", "[1,]", "{'a':1}",
                                "{\"a\":9223372036854775808}", ""})
            allBad = allBad && !parseJson(bad, j);
        string deep(100, '['); deep += string(100, ']');
        check("parser JSON rusak/float/dupkey/overflow/nesting ditolak",
              allBad && !parseJson(deep, j));
        string overlong = "{\"a\":\"\xc0\xaf\"}";
        string surrogateUtf8 = "{\"a\":\"\xed\xa0\x80\"}";
        check("parser UTF-8 overlong/surrogate ditolak",
              !parseJson(overlong, j) && !parseJson(surrogateUtf8, j));
        // fuzz parser deterministik: mutasi acak tidak boleh crash
        mt19937 rng(42);
        string seed = "{\"type\":\"tx\",\"tx\":{\"amount\":1000,\"nonce\":0}}";
        for (int i = 0; i < 2000; i++) {
            string m = seed;
            for (int k = 0; k < 4; k++) m[rng() % m.size()] = (char)(rng() % 256);
            Json fj; parseJson(m, fj);
        }
        check("fuzz parser 2000 mutasi tanpa crash", true);
        check("alamat edge ditolak",
              !validAddress("ct" + w1.address.substr(2))
              && !validAddress("CT0OIl") && !validAddress("")
              && !validAddress(w1.address + "1")
              && !validAddress("CTGENESISBURNADDRESS00000000000000"));
        check("private key edge",
              !Wallet::validPrivHex(string(64, '0'))
              && !Wallet::validPrivHex(
                     "fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141")
              && Wallet::validPrivHex(
                     "fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364140")
              && !Wallet::validPrivHex("zz"));
        Tx again = signedTx(w1, "CTLoDDFaA7ynCsR28K4XgTRQVnkPUxcmzQ6", 12345, 0);
        check("RFC6979 deterministik berulang + low-S",
              again.sig == golden.sig);
        Tx other = signedTx(w1, "CTLoDDFaA7ynCsR28K4XgTRQVnkPUxcmzQ6", 12346, 0);
        check("RFC6979 pesan beda tanda tangan beda", other.sig != golden.sig);
        Tx zeroSig = golden; zeroSig.sig = {string(64, '0'), string(64, '0')};
        Tx offCurve = golden;
        offCurve.pubkey = "02" + string(63, '0') + "1";  // x=1: cek kurva di verify
        check("sig nol dan pubkey tak cocok alamat ditolak",
              !verifyTx(zeroSig) && !verifyTx(offCurve));
        check("reward tinggi negatif aman", blockReward(-10000) == 0
              && scheduled(-1) == 0 && issuedBefore(-5) == 0);
    }
    // ---- skema tx/block JSON ketat ----
    {
        Json j; Tx t; Block b;
        string txJson = txToJson(golden).dump();
        check("tx JSON roundtrip", parseJson(txJson, j) && txFromJson(j, t)
              && t.txid() == golden.txid());
        Json extra = j; extra.o["admin"] = Json::boolean(true);
        Json missing = j; missing.o.erase("sig");
        Json wrongType = j; wrongType.o["amount"] = Json::str("1000");
        check("tx field ekstra/hilang/tipe salah ditolak",
              !txFromJson(extra, t) && !txFromJson(missing, t)
              && !txFromJson(wrongType, t));
        string blockJson = blockToJson(genesis()).dump();
        check("block JSON roundtrip", parseJson(blockJson, j)
              && blockFromJson(j, b) && b == genesis());
        Json bExtra = j; bExtra.o["admin"] = Json::boolean(true);
        check("block field ekstra ditolak", !blockFromJson(bExtra, b));
    }
    // ---- konsensus edge: ukuran blok, tx count, coinbase, self-spend ----
    {
        Block big = genesis();
        big.index = 1; big.prevHash = genesis().hash;
        big.timestamp = 1735689600 + 60; big.difficulty = 4;
        Tx huge; huge.sender = string(300000, 'A');
        huge.recipient = miner.address; huge.amount = 1;
        big.txs = {coinbase(miner.address, 1), huge};
        big.merkle = merkleRoot(big.txs); big.hash = big.computeHash();
        check("blok >256KB ditolak", big.canonicalSize() > MAX_BLOCK_BYTES
              && !validateChain({genesis(), big}));
        // Byte kanonik persis json.dumps Python (differential_fuzz.py):
        // escape pendek dan DEL bentuk unicode-escape, bukan
        // bentuk panjang untuk karakter kontrol yang punya escape pendek.
        check("esc kanonik persis Python",
              Tx::esc("a\nb\tc\rd\be\ff") == "a\\nb\\tc\\rd\\be\\ff"
              && Tx::esc(string(1, '\x7f')) == "\\u007f"
              && Tx::esc(string(1, '\x01')) == "\\u0001");
        auto many = buildChain(miner.address, sink.address, 101);
        many[101].txs.insert(many[101].txs.end(), 100, spend);
        check("blok >100 tx ditolak", !validateChain(many));
        Tx selfSpend = signedTx(miner, miner.address, 1000, 0);
        check("self-spend sah nonce naik saldo kurang fee",
              validateChain(buildChain(miner.address, sink.address, 101, 200,
                                       {{101, {selfSpend}}})));
        Tx exact = signedTx(miner, recv.address, 49999, 0);  // +fee 1 = pas saldo
        Tx exactPlus = signedTx(miner, recv.address, 50000, 0);  // amount pas, fee kurang
        check("spend amount+fee persis saldo diterima, kurang fee ditolak",
              validateChain(buildChain(miner.address, sink.address, 101, 200,
                                       {{101, {exact}}}))
              && !validateChain(buildChain(miner.address, sink.address, 101, 200,
                                           {{101, {exactPlus}}})));
        // fuzz validator: mutasi blok acak selalu bool, tidak crash
        mt19937 rng(7);
        auto base = buildChain(miner.address, sink.address, 105, 200,
                               {{101, {spend}}});
        for (int i = 0; i < 200; i++) {
            auto mutated = base;
            Block& mb = mutated[1 + rng() % 105];
            switch (rng() % 6) {
                case 0: mb.timestamp += (long long)rng() % 1000000; break;
                case 1: mb.nonce = (long long)rng(); break;
                case 2: mb.difficulty = (int)(rng() % 12); break;
                case 3: mb.txs[0].amount = (long long)rng() % 1000000; break;
                case 4: mb.prevHash = string(64, 'f'); break;
                default: mb.merkle = string(64, '0'); break;
            }
            validateChain(mutated);
        }
        check("fuzz validator 200 mutasi tanpa crash", true);
    }
    // ---- difficulty rantai nyata cepat/lambat ----
    {
        auto fast = buildChain(miner.address, sink.address, 11, 1);
        check("rantai cepat difficulty naik di blok 11",
              fast[11].difficulty == 5 && validateChain(fast));
        auto slow = buildChain(miner.address, sink.address, 21, 200);
        check("rantai lambat difficulty turun ke 3",
              slow[11].difficulty == 3 && slow[21].difficulty == 3
              && validateChain(slow));
    }
    // ---- reorg batas persis 100 + prune mempool + fork work sama ----
    {
        auto prefix = buildChain(miner.address, sink.address, 50);
        auto chainLocal = extendChain(prefix, 150, sink.address);  // depth 100
        auto chainFork = extendChain(prefix, 160, miner.address);
        g_chain = chainLocal; g_mempool.clear(); g_mempoolSeen.clear();
        check("reorg tepat 100 blok diterima work lebih besar",
              replaceChainLocked(chainFork)
              && g_chain.back().hash == chainFork.back().hash);
        auto equalA = extendChain(prefix, 60, sink.address);
        auto equalB = extendChain(prefix, 60, miner.address);
        g_chain = equalA;
        check("fork work sama persis ditolak", !replaceChainLocked(equalB));
        // prune mempool sesudah reorg: nonce terpakai tx lain di fork
        auto chainA2 = buildChain(miner.address, sink.address, 101);
        Tx competing = signedTx(miner, sink.address, 5000, 0);
        auto chainB2 = buildChain(miner.address, sink.address, 103, 200,
                                  {{101, {competing}}});
        g_chain = chainA2; g_mempool.clear(); g_mempoolSeen.clear();
        bool added = addTxReasonLocked(spend, false) == TX_OK;
        bool replaced = replaceChainLocked(chainB2);
        check("mempool basi di-prune sesudah reorg",
              added && replaced && g_mempool.empty());
    }
    // ---- kebijakan node: peer cap/diversitas, orphan cap, relay cap, rate ----
    {
        { lock_guard<mutex> lock(g_ban_mu); g_peers.clear(); }
        int accepted = 0;
        for (int i = 0; i < 20; i++)
            if (addPeer("203.0.113." + to_string(i), 8334)) accepted++;
        check("eclipse: maks 8 peer per /24", accepted == 8);
        check("peer host/port invalid ditolak",
              !addPeer(string(100, 'x'), 8334) && !addPeer("198.51.100.1", 99999)
              && !addPeer("198.51.100.1;rm", 8334));
        { lock_guard<mutex> lock(g_ban_mu); g_peers.clear(); }
    }
    {
        g_orphans.clear(); g_orphanOrder.clear();
        for (int i = 0; i < 200; i++) {
            Block b; b.hash = string(60, '0') + to_string(1000 + i);
            storeOrphanLocked(b);
        }
        check("orphan pool cap 64", g_orphans.size() == 64);
        g_orphans.clear(); g_orphanOrder.clear();
        bool first = seenRelay("tx:uji-relay-cap");
        bool second = seenRelay("tx:uji-relay-cap");
        check("relay dedup", !first && second);
        check("rate limit biaya get_chain",
              rateOk("198.51.100.99", 60, 10) && rateOk("198.51.100.99", 60, 50)
              && !rateOk("198.51.100.99", 60, 1));
    }
    // ---- mempool cap per pengirim + kedaluwarsa ----
    {
        auto base = buildChain(miner.address, sink.address, 101);
        g_chain = base; g_mempool.clear(); g_mempoolSeen.clear();
        bool allOk = true;
        for (long long nonce = 0; nonce < 25; nonce++)
            allOk = allOk && addTxReasonLocked(
                signedTx(miner, recv.address, 1, nonce), false) == TX_OK;
        check("mempool 25 per pengirim diterima, ke-26 ditolak",
              allOk && addTxReasonLocked(
                  signedTx(miner, recv.address, 1, 25), false) == TX_REJECT);
        for (auto& kv : g_mempoolSeen) kv.second = time(nullptr) - MEMPOOL_EXPIRY_SECONDS - 1;
        pruneExpiredLocked();
        check("mempool kedaluwarsa 72 jam di-prune", g_mempool.empty());
    }
    // ---- reload disk: adopsi, korup dipertahankan, lebih ringan diabaikan ----
    {
        auto diskChain = buildChain(miner.address, sink.address, 105);
        g_chain = {genesis()}; g_mempool.clear(); g_mempoolSeen.clear();
        saveChain(diskChain);
        g_chainStamp = FileStamp{}; g_mempoolStamp = FileStamp{};
        reloadLocked();
        check("reload disk mengadopsi rantai miner",
              g_chain.back().hash == diskChain.back().hash);
        { ofstream bad(chainPath()); bad << "rusak\n"; }
        g_chainStamp = FileStamp{};
        reloadLocked();
        check("reload file korup mempertahankan state memori",
              g_chain.back().hash == diskChain.back().hash);
        saveChain({genesis()});
        g_chainStamp = FileStamp{};
        reloadLocked();
        check("reload rantai lebih ringan diabaikan",
              g_chain.back().hash == diskChain.back().hash);
        // Fork-choice disk sama dengan P2P: rantai lokal vs fork coinbase
        // sink sejak blok 1 (prefix bersama hanya genesis). Potongan
        // rantai deterministik yang sama dipakai untuk semua kasus.
        auto local101 = buildChain(miner.address, sink.address, 101);
        auto fork102 = buildChain(miner.address, sink.address, 102, 200, {},
                                  sink.address);
        auto head = [](const vector<Block>& bs, size_t n) {
            return vector<Block>(bs.begin(), bs.begin() + (long)n);
        };
        auto reloadFromDisk = [&](const vector<Block>& local,
                                  const vector<Block>& disk) {
            g_chain = local; g_mempool.clear(); g_mempoolSeen.clear();
            saveChain(disk);
            g_chainStamp = FileStamp{};
            reloadLocked();
            return g_chain.back().hash;
        };
        // equal-work berbeda (tinggi 60 vs 60): ditolak, lokal utuh
        check("reload fork equal-work berbeda ditolak",
              chainWork(head(local101, 61)) == chainWork(head(fork102, 61))
              && head(local101, 61).back().hash != head(fork102, 61).back().hash
              && reloadFromDisk(head(local101, 61), head(fork102, 61))
                     == head(local101, 61).back().hash);
        // reorg 101 blok walau work disk lebih besar: ditolak
        check("reload reorg lebih dalam dari 100 blok ditolak",
              chainWork(fork102) > chainWork(local101)
              && reloadFromDisk(local101, fork102) == local101.back().hash);
        // reorg tepat 100 blok dengan work lebih besar: diterima
        check("reload reorg tepat 100 blok work lebih besar diterima",
              chainWork(head(fork102, 102)) > chainWork(head(local101, 101))
              && reloadFromDisk(head(local101, 101), head(fork102, 102))
                     == head(fork102, 102).back().hash);
        // ekstensi prefix sama (blok baru miner lokal di disk): diterima
        auto extended = extendChain(local101, 104, sink.address);
        check("reload ekstensi prefix sama diterima",
              reloadFromDisk(local101, extended) == extended.back().hash);
    }
    // ---- pagination GET /chain: parser query + irisan/metadata ----
    {
        ChainPageRequest page;
        check("pagination tanpa offset/limit = perilaku lama",
              parseChainPageQuery("", page) && !page.paginated
              && parseChainPageQuery("x=1", page) && !page.paginated
              && parseChainPageQuery("x=1&y&Offset=5&LIMIT=5", page)
              && !page.paginated);
        check("pagination offset+limit terbaca, default terisi",
              parseChainPageQuery("offset=0&limit=10", page) && page.paginated
              && page.offset == 0 && page.limit == 10
              && parseChainPageQuery("limit=500", page) && page.offset == 0
              && page.limit == 500
              && parseChainPageQuery("offset=9999999999", page)
              && page.offset == 9999999999LL && page.limit == 500
              && parseChainPageQuery("x=1&offset=007&limit=1", page)
              && page.offset == 7 && page.limit == 1);
        bool allBad = true;
        for (const char* bad : {"offset=-1", "offset=", "offset", "offset=abc",
                                "offset=1.5", "offset=+1", "offset=1e3",
                                "offset=%31", "offset= 1", "offset=1 ",
                                "offset=99999999999999999999",
                                "limit=0", "limit=501", "limit=-5", "limit=",
                                "limit", "limit=2.0",
                                "offset=1&offset=2", "limit=1&limit=1",
                                "offset=1&limit=2&offset=3", "x=1&limit=999"})
            allBad = allBad && !parseChainPageQuery(bad, page);
        check("pagination nilai buruk/duplikat/limit di luar 1..500 ditolak",
              allBad);
        // Blok sintetis (helper hanya mengiris, bukan memvalidasi):
        // 11 blok indeks 0..10, hash unik per blok.
        vector<Block> fake;
        for (long long i = 0; i <= 10; i++) {
            Block b; b.index = i; b.hash = "hash" + to_string(i);
            fake.push_back(b);
        }
        auto pageJson = [&](const char* q) {
            ChainPageRequest r;
            parseChainPageQuery(q, r);
            return chainPageJson(fake, r);
        };
        Json first = pageJson("offset=0&limit=3");
        check("pagination halaman pertama + metadata",
              first.o["blocks"].a.size() == 3
              && first.o["blocks"].a[0].o["hash"].s == "hash0"
              && first.o["blocks"].a[2].o["index"].n == 2
              && first.o["height"].n == 10 && first.o["total_blocks"].n == 11
              && first.o["offset"].n == 0 && first.o["limit"].n == 3
              && first.o["returned"].n == 3 && first.o["next_offset"].n == 3);
        Json tail = pageJson("offset=9&limit=500");
        check("pagination halaman terakhir next_offset null",
              tail.o["returned"].n == 2
              && tail.o["blocks"].a[1].o["hash"].s == "hash10"
              && tail.o["next_offset"].type == Json::NUL);
        Json tipOnly = pageJson("offset=10&limit=1");
        Json beyond = pageJson("offset=1000");
        Json atEnd = pageJson("offset=11&limit=5");
        check("pagination offset di/past ujung = irisan kosong sah",
              tipOnly.o["returned"].n == 1
              && tipOnly.o["next_offset"].type == Json::NUL
              && beyond.o["returned"].n == 0 && beyond.o["blocks"].a.empty()
              && beyond.o["offset"].n == 1000 && beyond.o["limit"].n == 500
              && beyond.o["height"].n == 10
              && beyond.o["next_offset"].type == Json::NUL
              && atEnd.o["returned"].n == 0
              && atEnd.o["next_offset"].type == Json::NUL);
        Json limitOnly = pageJson("limit=2");
        Json offsetOnly = pageJson("offset=10");
        check("pagination hanya limit / hanya offset",
              limitOnly.o["offset"].n == 0 && limitOnly.o["returned"].n == 2
              && limitOnly.o["next_offset"].n == 2
              && offsetOnly.o["limit"].n == 500
              && offsetOnly.o["returned"].n == 1
              && offsetOnly.o["next_offset"].type == Json::NUL);
    }
    // ---- skala: rantai 1200 blok ----
    {
        auto chain = buildChain(miner.address, sink.address, 1200, 200,
                                {{101, {spend}}});
        check("skala rantai 1200 blok valid + saldo persis",
              validateChain(chain)
              && balances(chain)[sink.address] == 1199LL * 50000 + 1
              && chain.size() == 1201);
    }

    // ---- fee transaksi: konsensus + kebijakan mempool + prioritas miner ----
    {
        check("tier fee rekomendasi batas 99/100/299/300/599/600",
              MIN_FEE == 1 && recommendedFee(0) == 1 && recommendedFee(99) == 1
              && recommendedFee(100) == 2 && recommendedFee(299) == 2
              && recommendedFee(300) == 5 && recommendedFee(599) == 5
              && recommendedFee(600) == 10 && recommendedFee(1000) == 10);
        check("genesis coinbase tanpa fee",
              genesis().txs[0].fee == 0
              && txToJson(genesis().txs[0]).get("fee") == nullptr
              && txToJson(golden).get("fee") != nullptr);
        auto base = buildChain(miner.address, sink.address, 101);
        g_chain = base; g_mempool.clear(); g_mempoolSeen.clear();
        Tx feeZero = signedTx(miner, recv.address, 1000, 0, 0);
        Tx feeNeg = signedTx(miner, recv.address, 1000, 0, -5);
        Tx feeHuge = signedTx(miner, recv.address, 1000, 0, MAX_SUPPLY);
        check("fee nol/negatif/amount+fee>suplai ditolak",
              addTxReasonLocked(feeZero, false) == TX_REJECT
              && addTxReasonLocked(feeNeg, false) == TX_REJECT
              && addTxReasonLocked(feeHuge, false) == TX_REJECT);
        // JSON tx tanpa fee / fee float ditolak parser+skema
        Json noFee; Tx parsed;
        string goldenJson = txToJson(golden).dump();
        check("JSON tx ber-fee terbaca, tanpa fee ditolak",
              parseJson(goldenJson, noFee) && txFromJson(noFee, parsed)
              && parsed.fee == 1
              && (!parseJson("{\"sender\":\"x\",\"fee\":1.5}", noFee)));
        // coinbase reward+fee diterima; digelembungkan/dikurangi ditolak
        Tx withFee = signedTx(miner, recv.address, 1000, 0, 250);
        auto feeChain = buildChain(miner.address, sink.address, 101, 200,
                                   {{101, {withFee}}});
        check("coinbase reward+fee diterima",
              validateChain(feeChain)
              && feeChain[101].txs[0].amount == blockReward(101) + 250
              && balances(feeChain)[miner.address] == 50000 - 1250
              && balances(feeChain)[recv.address] == 1000);
        auto inflatedFee = feeChain; inflatedFee[101].txs[0].amount += 1;
        auto deflatedFee = feeChain; deflatedFee[101].txs[0].amount -= 1;
        auto noFeeCb = feeChain; noFeeCb[101].txs[0].amount -= 250;
        check("coinbase fee digelembungkan/dikurangi/tanpa fee ditolak",
              !validateChain(inflatedFee) && !validateChain(deflatedFee)
              && !validateChain(noFeeCb));
        // suplai: total saldo = emisi terjadwal, fee hanya daur ulang
        long long sumBal = 0;
        for (auto& kv : balances(feeChain)) sumBal += kv.second;
        long long issued = 0;
        for (auto& b : feeChain) issued += blockReward(b.index);
        check("fee tidak mengubah suplai/emisi", sumBal == issued);
        // kebijakan: mempool ramai 100 -> fee 1 ditolak biasa, fee 2 diterima
        g_chain = base; g_mempool.clear(); g_mempoolSeen.clear();
        for (int i = 0; i < 100; i++) {
            Tx dummy; dummy.sender = sink.address; dummy.recipient = recv.address;
            dummy.amount = 1; dummy.fee = 1; dummy.nonce = i;
            dummy.pubkey = string(66, '0'); dummy.sig = {string(64, '0'), string(64, '0')};
            // txid unik lewat nonce; isi mempool langsung untuk uji tier
            g_mempool.push_back(dummy);
        }
        Tx lowFee = signedTx(miner, recv.address, 1000, 0, 1);
        check("add_tx fee di bawah tier saat ramai ditolak biasa",
              addTxReasonLocked(lowFee, false) == TX_REJECT);
        g_mempool.clear(); g_mempoolSeen.clear();
        check("add_tx fee minimum saat sepi diterima",
              addTxReasonLocked(lowFee, false) == TX_OK);
        // miner prioritas fee + urutan nonce per pengirim
        auto funded = buildChain(miner.address, sink.address, 101, 200,
            {{101, {signedTx(miner, recv.address, 10000, 0, 1)}}});
        map<string,long long> bal = spendableBalances(funded, 102);
        map<string,long long> nonces;
        for (auto& b : funded) for (auto& t : b.txs)
            if (t.sender != "COINBASE") nonces[t.sender] = t.nonce + 1;
        Tx low = signedTx(miner, sink.address, 100, 1, 1);
        Tx mid = signedTx(miner, sink.address, 100, 2, 50);
        Tx high = signedTx(recv, sink.address, 100, 0, 500);
        auto chosen = selectMempoolTxs({low, mid, high}, bal, nonces, 99);
        check("miner prioritas fee + urutan nonce",
              chosen.size() == 3 && chosen[0].txid() == high.txid()
              && chosen[1].txid() == low.txid()
              && chosen[2].txid() == mid.txid());
    }

    // ---- enkripsi P2P opsional enc1: HKDF, roundtrip, penolakan ----
    {
        // vektor uji RFC 5869 kasus 1 (SHA-256)
        vector<uint8_t> okm;
        check("HKDF-SHA256 vektor RFC5869",
              hkdfSha256(vector<uint8_t>(22, 0x0b),
                         unhex("000102030405060708090a0b0c"),
                         unhex("f0f1f2f3f4f5f6f7f8f9"), 42, okm)
              && hexOf(okm) ==
                  "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865");
        auto mkPair = [](EncSession& a, EncSession& b) {
            EphemeralKey ka, kb;
            return EphemeralKey::generate(ka) && EphemeralKey::generate(kb)
                && ka.pubHex().size() == 64 && isLowerHex(ka.pubHex(), 64)
                && deriveEncSession(ka, kb.pub, true, a)
                && deriveEncSession(kb, ka.pub, false, b)
                && a.active && b.active
                && a.sendKey == b.recvKey && a.recvKey == b.sendKey
                && a.sendKey != a.recvKey;
        };
        EncSession init, resp;
        check("enc1 ECDH+HKDF kunci arah terpisah cocok antar-pihak",
              mkPair(init, resp));
        string frame, plain;
        Json fj;
        check("enc1 roundtrip initiator->responder counter 0",
              encEncryptFrame(init, "{\"type\": \"ping\"}", frame)
              && parseJson(frame, fj) && fj.get("type")->s == "enc"
              && fj.get("n")->n == 0
              && encDecryptFrame(resp, fj, plain)
              && plain == "{\"type\": \"ping\"}");
        check("enc1 replay frame yang sama ditolak",
              !encDecryptFrame(resp, fj, plain));
        string frame2;
        check("enc1 roundtrip responder->initiator counter 0",
              encEncryptFrame(resp, "{\"type\": \"pong\"}", frame2)
              && parseJson(frame2, fj)
              && encDecryptFrame(init, fj, plain)
              && plain == "{\"type\": \"pong\"}");
        // kunci arah salah: frame i2r tidak bisa dibuka sesi initiator
        // sendiri (kunci terima r2i + AAD r2i)
        EncSession i2, r2;
        string fI;
        bool wrongDir = mkPair(i2, r2)
            && encEncryptFrame(i2, "{\"type\": \"ping\"}", fI)
            && parseJson(fI, fj) && !encDecryptFrame(i2, fj, plain);
        check("enc1 kunci arah salah ditolak", wrongDir);
        // counter lompat: frame n=1 tiba sebelum n=0
        EncSession i3, r3;
        string f0, f1;
        bool skip = mkPair(i3, r3)
            && encEncryptFrame(i3, "{\"type\": \"ping\"}", f0)
            && encEncryptFrame(i3, "{\"type\": \"ping\"}", f1)
            && parseJson(f1, fj) && !encDecryptFrame(r3, fj, plain)
            && parseJson(f0, fj) && encDecryptFrame(r3, fj, plain);
        check("enc1 counter lompat ditolak, urutan benar diterima", skip);
        // ciphertext dirusak, tag dirusak, base64 rusak, field ekstra
        EncSession i4, r4;
        string good;
        bool tamper = mkPair(i4, r4)
            && encEncryptFrame(i4, "{\"type\": \"get_chain\"}", good)
            && parseJson(good, fj);
        Json badCt = fj;
        badCt.o["ct"].s[0] = badCt.o["ct"].s[0] == 'A' ? 'B' : 'A';
        Json badTag = fj;
        {
            vector<uint8_t> raw;
            b64DecodeStrict(badTag.o["ct"].s, raw);
            raw.back() ^= 1;
            badTag.o["ct"] = Json::str(b64Encode(raw));
        }
        Json badB64 = fj; badB64.o["ct"] = Json::str("bukan!base64");
        Json extra = fj; extra.o["x"] = Json::num(1);
        Json plainMsg; parseJson("{\"type\": \"ping\"}", plainMsg);
        check("enc1 ciphertext/tag/base64 rusak + field ekstra + teks "
              "biasa sesudah sepakat ditolak",
              tamper && !encDecryptFrame(r4, badCt, plain)
              && !encDecryptFrame(r4, badTag, plain)
              && !encDecryptFrame(r4, badB64, plain)
              && !encDecryptFrame(r4, extra, plain)
              && !encDecryptFrame(r4, plainMsg, plain)
              && encDecryptFrame(r4, fj, plain)
              && plain == "{\"type\": \"get_chain\"}");
        // epk rusak -> tidak menawarkan enc1 (jatuh teks biasa), dan
        // epk titik orde rendah gagal derive tanpa mengaktifkan sesi
        auto versionWith = [](const string& caps, const string& epk) {
            Json v;
            parseJson("{\"type\":\"version\",\"magic\":\"CTAHIL\","
                      "\"version\":1,\"height\":0,\"tip\":\""
                      + string(64, '0') + "\",\"caps\":" + caps
                      + ",\"epk\":\"" + epk + "\"}", v);
            return v;
        };
        vector<uint8_t> epkOut;
        EphemeralKey mine;
        EncSession inactive;
        string upperEpk = string(64, 'A');
        check("enc1 epk rusak/huruf besar/tanpa caps = jatuh teks biasa",
              !peerOffersEnc(versionWith("[\"range\"]", string(64, 'a')), epkOut)
              && !peerOffersEnc(versionWith("[\"enc1\"]", upperEpk), epkOut)
              && !peerOffersEnc(versionWith("[\"enc1\"]", "abc"), epkOut)
              && !peerOffersEnc(versionWith("[\"enc1\"]", string(63, 'a')), epkOut)
              && peerOffersEnc(versionWith("[\"range\",\"enc1\"]",
                                           string(64, 'a')), epkOut)
              && epkOut.size() == 32
              && EphemeralKey::generate(mine)
              && !deriveEncSession(mine, vector<uint8_t>(32, 0), true, inactive)
              && !inactive.active);
        // version tanpa epk = bentuk lama persis (tanpa enc1/epk)
        g_chain = {genesis()};
        Json plainVer = versionMsg(8334);
        Json encVer = versionMsg(8334, mine.pubHex());
        bool plainCapsOk = plainVer.get("epk") == nullptr;
        for (auto& c : plainVer.get("caps")->a)
            if (c.s == "enc1") plainCapsOk = false;
        check("enc1 version teks biasa tanpa epk/enc1, version enc "
              "memuat keduanya",
              plainCapsOk && encVer.get("epk")
              && encVer.get("epk")->s == mine.pubHex()
              && peerOffersEnc(encVer, epkOut));
    }

    // ---- gateway mining non-kustodian (pool): share + verifikasi klien ----
    {
        Wallet miner = Wallet::fromHex(
            "0000000000000000000000000000000000000000000000000000000000000001");
        Wallet sink = Wallet::fromHex(
            "0000000000000000000000000000000000000000000000000000000000000002");
        // rantai cepat: kesulitan naik ke 5 di blok 11, template blok 12
        // kesulitan 5 dengan share kesulitan 3 (share != blok)
        g_chain = buildChain(miner.address, sink.address, 11, 1);
        g_mempool.clear();
        g_chainStamp = stampOf(chainPath());
        g_mempoolStamp = stampOf(mempoolPath());
        refreshChainSnapLocked();
        Json tmpl = poolMakeTemplate(miner.address, "unit");
        check("pool template kesulitan 5 share 3 coinbase ke penambang",
              tmpl.get("ok") && tmpl.get("ok")->b
              && tmpl.get("difficulty")->n == 5
              && tmpl.get("share_difficulty")->n == 3
              && tmpl.get("coinbase_recipient")->s == miner.address
              && tmpl.get("coinbase_amount")->n == blockReward(12));
        Block parsed; string jobId, why; int shareDiff = 0;
        check("pool klien memverifikasi template sah",
              poolVerifyTemplate(tmpl, miner.address, parsed, jobId,
                                 shareDiff, why) && shareDiff == 3);
        Json tampered = tmpl;
        tampered.o["txs"].a[0].o["recipient"] = Json::str(sink.address);
        // txid coinbase ikut berubah; perbarui supaya hanya penerima
        // yang salah, bukan format transaksinya
        Tx cb;
        txFromJson(tmpl.o["txs"].a[0], cb);
        cb.recipient = sink.address;
        tampered.o["txs"].a[0] = txToJson(cb);
        check("pool klien menolak coinbase bukan ke alamatnya",
              !poolVerifyTemplate(tampered, miner.address, parsed, jobId,
                                  shareDiff, why));
        // cari nonce share (3-4 nol) dan nonce lemah (<3 nol)
        long long shareNonce = -1, weakNonce = -1;
        string shareHash, weakHash;
        for (long long n = 0; shareNonce < 0 || weakNonce < 0; n++) {
            Block b = parsed; b.nonce = n; b.hash = b.computeHash();
            int z = poolLeadingZeros(b.hash);
            if (z >= 3 && z < 5 && shareNonce < 0) {
                shareNonce = n; shareHash = b.hash;
            }
            if (z < 3 && weakNonce < 0) { weakNonce = n; weakHash = b.hash; }
        }
        Json share = poolSubmit(jobId, shareNonce, shareHash);
        check("pool share sah diterima bukan blok",
              share.get("accepted") && share.get("accepted")->b
              && share.get("block") && !share.get("block")->b);
        Json replay = poolSubmit(jobId, shareNonce, shareHash);
        check("pool replay share ditolak",
              replay.get("error") && replay.get("error")->s == "replay");
        Json weak = poolSubmit(jobId, weakNonce, weakHash);
        check("pool share lemah ditolak",
              weak.get("error") && weak.get("error")->s == "pow_invalid");
        Json fake = poolSubmit(jobId, weakNonce, string(64, '0'));
        check("pool hash palsu ditolak",
              fake.get("error") && fake.get("error")->s == "hash_mismatch");
        // Coinbase/Merkle template identik byte-per-byte dengan blok
        // yang divalidasi penuh. (parsed tertimpa uji tampered di atas,
        // verifikasi ulang template asli.)
        poolVerifyTemplate(tmpl, miner.address, parsed, jobId, shareDiff, why);
        check("pool coinbase+merkle template identik blok penuh",
              txToJson(parsed.txs[0]).dump() == tmpl.o["txs"].a[0].dump()
              && merkleRoot(parsed.txs) == tmpl.get("merkle_root")->s
              && parsed.merkle == tmpl.get("merkle_root")->s);
        // Ambang persis: 2 nol ditolak, 3 dan 4 nol share, >=5 blok.
        long long n2 = -1, n3 = -1, n4 = -1, n5 = -1;
        string h2, h3, h4, h5;
        for (long long n = 0; n2 < 0 || n3 < 0 || n4 < 0 || n5 < 0; n++) {
            Block bb = parsed; bb.nonce = n; bb.hash = bb.computeHash();
            int z = poolLeadingZeros(bb.hash);
            if (z == 2 && n2 < 0) { n2 = n; h2 = bb.hash; }
            if (z == 3 && n3 < 0) { n3 = n; h3 = bb.hash; }
            if (z == 4 && n4 < 0) { n4 = n; h4 = bb.hash; }
            if (z >= 5 && n5 < 0) { n5 = n; h5 = bb.hash; }
        }
        Json r2 = poolSubmit(jobId, n2, h2);
        check("pool share tepat 2 nol (ambang-1) ditolak",
              r2.get("error") && r2.get("error")->s == "pow_invalid");
        if (n3 != shareNonce) {
            Json r3 = poolSubmit(jobId, n3, h3);
            check("pool share tepat 3 nol (ambang) diterima bukan blok",
                  r3.get("accepted") && r3.get("accepted")->b
                  && r3.get("block") && !r3.get("block")->b);
        }
        Json r4 = poolSubmit(jobId, n4, h4);
        check("pool share 4 nol (di atas ambang, di bawah jaringan) share",
              r4.get("accepted") && r4.get("accepted")->b
              && r4.get("block") && !r4.get("block")->b);
        // Job kedua sebelum blok diterima, untuk uji share basi.
        Json tmpl2 = poolMakeTemplate(miner.address, "unit2");
        Block parsed2; string jobId2, why2; int sd2 = 0;
        poolVerifyTemplate(tmpl2, miner.address, parsed2, jobId2, sd2, why2);
        Json r5 = poolSubmit(jobId, n5, h5);
        check("pool share tembus target jaringan jadi blok diterima",
              r5.get("accepted") && r5.get("accepted")->b
              && r5.get("block") && r5.get("block")->b
              && g_chain.back().index == 12);
        // Share job lama sesudah tip berubah: stale, bukan diterima.
        long long staleNonce = -1; string staleHash;
        for (long long n = 0; staleNonce < 0; n++) {
            Block bb = parsed2; bb.nonce = n; bb.hash = bb.computeHash();
            int z = poolLeadingZeros(bb.hash);
            if (z >= 3 && z < 5) { staleNonce = n; staleHash = bb.hash; }
        }
        Json stale = poolSubmit(jobId2, staleNonce, staleHash);
        check("pool share job lama sesudah tip baru stale",
              stale.get("error")
              && stale.get("error")->s == "stale_template");
        // Cache duplicate terbatas: isi sampai cap, share baru ditolak
        // rate_limited (bukan OOM/eviction diam-diam).
        Json tmpl3 = poolMakeTemplate(miner.address, "unit3");
        Block parsed3; string jobId3, why3; int sd3 = 0;
        poolVerifyTemplate(tmpl3, miner.address, parsed3, jobId3, sd3, why3);
        {
            lock_guard<mutex> lock(g_pool_mu);
            for (long long i = 0; i < (long long)POOL_MAX_SEEN_NONCES; i++)
                g_poolJobs[jobId3].seenNonces.insert(1000000 + i);
        }
        long long capNonce = -1; string capHash;
        for (long long n = 0; capNonce < 0; n++) {
            Block bb = parsed3; bb.nonce = n; bb.hash = bb.computeHash();
            if (poolLeadingZeros(bb.hash) >= 3) {
                capNonce = n; capHash = bb.hash;
            }
        }
        Json capped = poolSubmit(jobId3, capNonce, capHash);
        check("pool cache duplicate penuh 8192 menolak rate_limited",
              capped.get("error")
              && capped.get("error")->s == "rate_limited");
        // TTL job batas persis: expires==now masih sah, now-1 kedaluwarsa.
        {
            lock_guard<mutex> lock(g_pool_mu);
            g_poolJobs[jobId3].seenNonces.clear();
            g_poolJobs[jobId3].expires = time(nullptr);
        }
        Json ttlOk = poolSubmit(jobId3, capNonce, capHash);
        check("pool job tepat di expires diterima",
              ttlOk.get("accepted") && ttlOk.get("accepted")->b);
        Json tmpl4 = poolMakeTemplate(miner.address, "unit4");
        Block parsed4; string jobId4, why4; int sd4 = 0;
        poolVerifyTemplate(tmpl4, miner.address, parsed4, jobId4, sd4, why4);
        long long expNonce = -1; string expHash;
        for (long long n = 0; expNonce < 0; n++) {
            Block bb = parsed4; bb.nonce = n; bb.hash = bb.computeHash();
            if (poolLeadingZeros(bb.hash) >= 3) {
                expNonce = n; expHash = bb.hash;
            }
        }
        {
            lock_guard<mutex> lock(g_pool_mu);
            g_poolJobs[jobId4].expires = time(nullptr) - 1;
        }
        Json ttlBad = poolSubmit(jobId4, expNonce, expHash);
        check("pool job sesudah expires ditolak expired_job",
              ttlBad.get("error")
              && ttlBad.get("error")->s == "expired_job");
        g_poolJobs.clear();
        g_chain = {genesis()};
        refreshChainSnapLocked();
    }


    // ---- audit ulang: overflow, Host, rate prune, cache saldo ----
    {
        Json ver; ver.type = Json::OBJ;
        ver.o["type"] = Json::str("version");
        ver.o["magic"] = Json::str("CTAHIL");
        ver.o["version"] = Json::num(1);
        ver.o["tip"] = Json::str(string(64, '0'));
        ver.o["height"] = Json::num(9223372036854775807LL);
        check("handshake height LLONG_MAX ditolak (tanpa overflow +1)",
              !validVersion(ver));
        ver.o["height"] = Json::num(999999);
        check("handshake height batas rantai diterima", validVersion(ver));
        ver.o["height"] = Json::num(1000000);
        check("handshake height di atas batas rantai ditolak",
              !validVersion(ver));
        check("Host dikenal diterima, asing/kosong ditolak",
              hostAllowed("node.zqx4u.biz.id")
              && hostAllowed("localhost:8333")
              && hostAllowed("127.0.0.1:8333")
              && hostAllowed("[::1]:8333")
              && !hostAllowed("evil.example")
              && !hostAllowed("")
              && !hostAllowed("localhost:abc")
              && !hostAllowed("local_host"));
        // Rate prune tidak mereset jatah pengguna lain.
        check("rate bucket awal penuh",
              rateOk("9.9.9.9", 1, 1, "unit-prune")
              && !rateOk("9.9.9.9", 1, 1, "unit-prune"));
        for (int i = 0; i < 10005; i++)
            rateOk("10.0." + to_string(i / 250) + "."
                       + to_string(i % 250),
                   1000000, 1, "unit-fill");
        check("rate prune >10000 tidak mereset bucket lama",
              !rateOk("9.9.9.9", 1, 1, "unit-prune"));
        // Cache saldo per tip sama persis balanceOf satu alamat.
        Wallet miner = Wallet::fromHex(
            "0000000000000000000000000000000000000000000000000000000000000001");
        Wallet sink = Wallet::fromHex(
            "0000000000000000000000000000000000000000000000000000000000000002");
        g_chain = buildChain(miner.address, sink.address, 101);
        g_mempool.clear();
        g_chainStamp = stampOf(chainPath());
        g_mempoolStamp = stampOf(mempoolPath());
        refreshChainSnapLocked();
        long long height = -1;
        auto cached = balanceCacheCached(height);
        AddrBalance direct = balanceOf(g_chain, miner.address, height + 1);
        auto it = cached->find(miner.address);
        check("cache saldo per tip sama balanceOf",
              height == 101 && it != cached->end()
              && it->second.total == direct.total
              && it->second.spendableChain == direct.spendableChain);
        auto cached2 = balanceCacheCached(height);
        check("cache saldo dipakai ulang untuk tip sama",
              cached2 == cached);
        g_chain = {genesis()};
        refreshChainSnapLocked();
    }


        // Mempool penuh: penolakan, bukan eviction diam-diam.
        {
            g_chain = buildChain(miner.address, sink.address, 101);
            g_mempool.clear(); g_mempoolSeen.clear();
            Tx filler; filler.sender = miner.address;
            filler.recipient = sink.address; filler.amount = 1;
            filler.fee = 1; filler.nonce = 0;
            g_mempool.assign(1000, filler);
            check("mempool global penuh 1000 menolak tx baru",
                  addTxReasonLocked(filler, false) == TX_REJECT
                  && g_mempool.size() == 1000);
            g_mempool.assign(25, filler);
            check("mempool per-pengirim penuh 25 menolak tx baru",
                  addTxReasonLocked(filler, false) == TX_REJECT
                  && g_mempool.size() == 25);
            g_mempool.clear(); g_mempoolSeen.clear();
            g_chain = {genesis()}; refreshChainSnapLocked();
        }

    cout << "== unit: " << PASS << " lolos, " << FAIL << " gagal ==\n";
    return FAIL == 0 ? 0 : 1;
}
