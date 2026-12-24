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
        b.txs = {coinbase(coinbaseTo.empty() ? (i == 1 ? miner : sink) : coinbaseTo, i)};
        auto it = extra.find(i);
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
static Tx signedTx(Wallet& w, const string& to, long long amount, long long nonce) {
    Tx t; t.sender = w.address; t.recipient = to; t.amount = amount;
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
          golden.txid() == "19b2a9b56b22c1f0e5e4f797979690c823e2c627be0879d88db53556a696c8f0"
          && golden.sig[0] == "e63bb26a1ade6dafd2bac65a64e1b513d440abf9c4c7394cf762fa29ebd38057"
          && golden.sig[1] == "2d340b79dc61cc746650bea3d2f090720edb1650b03bcf1a0e615111496c2841");
    check("verify tx golden", verifyTx(golden));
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
        check("reorg rollback nonce: tx lama bisa masuk mempool lagi",
              addTxReasonLocked(spend, false) == TX_OK);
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
              balances(chain)[miner.address] == 49000
              && balances(chain)[recv.address] == 1000
              && balances(chain)[sink.address] == 519LL * 50000);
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
        auto many = buildChain(miner.address, sink.address, 101);
        many[101].txs.insert(many[101].txs.end(), 100, spend);
        check("blok >100 tx ditolak", !validateChain(many));
        Tx selfSpend = signedTx(miner, miner.address, 1000, 0);
        check("self-spend sah nonce naik saldo tetap",
              validateChain(buildChain(miner.address, sink.address, 101, 200,
                                       {{101, {selfSpend}}})));
        Tx exact = signedTx(miner, recv.address, 50000, 0);
        Tx exactPlus = signedTx(miner, recv.address, 50001, 0);
        check("spend persis saldo diterima, saldo+1 ditolak",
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
        auto extend = [&](vector<Block> bs, long long to, const string& cbTo) {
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
        };
        auto chainLocal = extend(prefix, 150, sink.address);   // reorg depth 100
        auto chainFork = extend(prefix, 160, miner.address);
        g_chain = chainLocal; g_mempool.clear(); g_mempoolSeen.clear();
        check("reorg tepat 100 blok diterima work lebih besar",
              replaceChainLocked(chainFork)
              && g_chain.back().hash == chainFork.back().hash);
        auto equalA = extend(prefix, 60, sink.address);
        auto equalB = extend(prefix, 60, miner.address);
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
    }
    // ---- skala: rantai 1200 blok ----
    {
        auto chain = buildChain(miner.address, sink.address, 1200, 200,
                                {{101, {spend}}});
        check("skala rantai 1200 blok valid + saldo persis",
              validateChain(chain)
              && balances(chain)[sink.address] == 1199LL * 50000
              && chain.size() == 1201);
    }

    cout << "== unit: " << PASS << " lolos, " << FAIL << " gagal ==\n";
    return FAIL == 0 ? 0 : 1;
}
