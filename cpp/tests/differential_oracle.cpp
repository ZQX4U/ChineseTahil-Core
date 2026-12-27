// Oracle differential ChineseTahil: mengekspos validator/parser node C++
// (konsensus live) ke harness tests/differential_fuzz.py lewat stdin/stdout
// per baris, supaya mutasi JSON yang sama persis bisa dibandingkan dengan
// implementasi Python dan wallet. Lokal saja, tanpa jaringan/file rantai.
//
// Protokol (payload JSON dikirim base64 agar byte mentah utuh):
//   C <b64 rantai-json>  -> C <parse> <chainFromJson> <validate> <ukuran csv|->
//   S <b64 blok-json>    -> S <canonicalSize|-1>
//   W <len> <charcode>   -> W <canonicalSize blok sintetis coinbase recipient
//                              sepanjang len berisi charcode; definisi bloknya
//                              dicerminkan persis di differential_fuzz.py>
//   E <b64 byte string>  -> E <b64 Tx::esc(string)>
//   R <tinggi>           -> R <blockReward>
//   D <ts csv> <diff csv>-> D <nextDifficulty>
//   Q                    -> keluar
#define main ct_cli_main_disabled
#include "../src/main.cpp"
#undef main

static string b64decode(const string& in) {
    static const string A =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    string out;
    unsigned val = 0;
    int bits = -8;
    for (char c : in) {
        if (c == '=') break;
        size_t p = A.find(c);
        if (p == string::npos) continue;
        val = (val << 6) | (unsigned)p;
        bits += 6;
        if (bits >= 0) {
            out += (char)((val >> bits) & 0xFF);
            bits -= 8;
        }
    }
    return out;
}
static string b64encode(const string& in) {
    static const char* A =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    string out;
    for (size_t i = 0; i < in.size(); i += 3) {
        unsigned v = (unsigned char)in[i] << 16;
        if (i + 1 < in.size()) v |= (unsigned char)in[i + 1] << 8;
        if (i + 2 < in.size()) v |= (unsigned char)in[i + 2];
        out += A[(v >> 18) & 63];
        out += A[(v >> 12) & 63];
        out += i + 1 < in.size() ? A[(v >> 6) & 63] : '=';
        out += i + 2 < in.size() ? A[v & 63] : '=';
    }
    return out;
}
static vector<long long> parseCsv(const string& s) {
    vector<long long> out;
    if (s == "-") return out;
    size_t pos = 0;
    while (true) {
        size_t comma = s.find(',', pos);
        out.push_back(stoll(s.substr(pos, comma - pos)));
        if (comma == string::npos) break;
        pos = comma + 1;
    }
    return out;
}

int main() {
    ios::sync_with_stdio(false);
    string line;
    while (getline(cin, line)) {
        if (line.empty()) continue;
        istringstream in(line);
        string cmd, a, b;
        in >> cmd >> a >> b;
        if (cmd == "Q") break;
        if (cmd == "C") {
            Json j;
            bool parse = parseJson(b64decode(a), j);
            vector<Block> blocks;
            bool from = parse && chainFromJson(j, blocks);
            bool valid = from && validateChain(blocks);
            string sizes = "-";
            if (from) {
                sizes.clear();
                for (size_t i = 0; i < blocks.size(); i++)
                    sizes += (i ? "," : "") + to_string(blocks[i].canonicalSize());
            }
            cout << "C " << parse << " " << from << " " << valid << " "
                 << sizes << "\n";
        } else if (cmd == "S") {
            Json j;
            Block blk;
            bool ok = parseJson(b64decode(a), j) && blockFromJson(j, blk);
            cout << "S " << (ok ? (long long)blk.canonicalSize() : -1) << "\n";
        } else if (cmd == "W") {
            Block blk;
            blk.index = 1;
            blk.timestamp = 1735689800;
            blk.nonce = 0;
            blk.difficulty = 3;
            blk.prevHash = string(64, '0');
            blk.merkle = string(64, '0');
            blk.hash = string(64, '0');
            Tx cb;
            cb.sender = "COINBASE";
            cb.recipient = string((size_t)stoll(a), (char)stoi(b));
            cb.amount = 50000;
            cb.nonce = 1;
            blk.txs = {cb};
            cout << "W " << blk.canonicalSize() << "\n";
        } else if (cmd == "E") {
            cout << "E " << b64encode(Tx::esc(b64decode(a))) << "\n";
        } else if (cmd == "R") {
            cout << "R " << blockReward(stoll(a)) << "\n";
        } else if (cmd == "D") {
            auto ts = parseCsv(a);
            auto df = parseCsv(b);
            vector<Block> blocks(ts.size());
            for (size_t i = 0; i < ts.size(); i++) {
                blocks[i].timestamp = ts[i];
                blocks[i].difficulty = (int)df[i];
            }
            cout << "D " << nextDifficulty(blocks) << "\n";
        } else {
            cout << "? 0\n";
        }
        cout.flush();
    }
    return 0;
}
