// Kerangka mutator P2P structure-aware ChineseTahil.
//
// Kompatibel libFuzzer (LLVMFuzzerTestOneInput) bila runtime clang
// libFuzzer tersedia, tetapi juga terkompilasi dan berjalan sebagai
// korpus runner biasa di bawah ASan/UBSan g++:
//   g++ -O1 -g -std=c++17 -fsanitize=address,undefined \
//       -fno-sanitize-recover=all -o /tmp/p2p_mutator \
//       tests/p2p_mutator_harness.cpp -lcrypto -pthread
//   /tmp/p2p_mutator berkas-korpus...
// Setiap berkas korpus adalah satu pesan P2P mentah (JSON satu baris
// atau frame enc1). Harness hanya menjalankan parser/validator yang
// sama dengan node; tidak membuka soket dan tidak menyentuh jaringan.
#define main ct_cli_main_disabled
#include "../src/main.cpp"
#undef main

extern "C" int LLVMFuzzerTestOneInput(const uint8_t* data, size_t size) {
    if (size > MAX_MSG) return 0;
    string raw((const char*)data, size);
    Json msg;
    if (!parseJson(raw, msg) || msg.type != Json::OBJ) return 0;
    (void)validVersion(msg);
    vector<uint8_t> epk;
    (void)peerOffersEnc(msg, epk);
    auto* type = msg.get("type");
    string t = (type && type->type == Json::STR) ? type->s : "";
    if (t == "tx") {
        Tx tx;
        if (auto* tj = msg.get("tx")) (void)txFromJson(*tj, tx);
    } else if (t == "block") {
        Block b;
        if (auto* bj = msg.get("block")) {
            if (blockFromJson(*bj, b)) {
                (void)b.canonicalSize();
                (void)blockPowValid(b);
            }
        }
    } else if (t == "chain") {
        vector<Block> blocks;
        if (auto* bl = msg.get("blocks"))
            if (chainFromJson(*bl, blocks)) (void)validateChain(blocks);
    } else if (t == "mempool") {
        if (auto* txs = msg.get("txs"); txs && txs->type == Json::ARR) {
            for (auto& tj : txs->a) {
                Tx tx;
                (void)txFromJson(tj, tx);
            }
        }
    } else if (t == "enc") {
        // Frame enc1 rusak terhadap sesi tetap: counter/tag/base64
        // apa pun wajib ditolak tanpa crash.
        EncSession session;
        session.active = true;
        session.initiator = false;
        string plaintext;
        (void)encDecryptFrame(session, msg, plaintext);
    } else if (t == "get_blocks") {
        auto* from = msg.get("from");
        auto* count = msg.get("count");
        if (from && count && from->type == Json::NUM
            && count->type == Json::NUM) {
            // Cerminkan penjaga overflow handler: jangan from+count.
            size_t start = from->n < 0 ? 0 : (size_t)min<long long>(
                from->n, 1000000);
            size_t span = count->n < 0 ? 0 : (size_t)min<long long>(
                count->n, 200);
            (void)(start + span);
        }
    }
    return 0;
}

#ifndef CT_LIBFUZZER
int main(int argc, char** argv) {
    long long cases = 0;
    for (int i = 1; i < argc; i++) {
        ifstream in(argv[i], ios::binary);
        if (!in) {
            cerr << "korpus tidak terbaca: " << argv[i] << "\n";
            return 1;
        }
        string data((istreambuf_iterator<char>(in)),
                    istreambuf_iterator<char>());
        LLVMFuzzerTestOneInput((const uint8_t*)data.data(), data.size());
        cases++;
    }
    cout << "p2p_mutator_harness: " << cases << " kasus korpus selesai\n";
    return 0;
}
#endif
