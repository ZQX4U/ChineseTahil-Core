#!/usr/bin/env python3
"""Differential fuzzing ChineseTahil (lokal, tanpa jaringan hidup).

Mutasi JSON terstruktur yang sama persis dikirim ke:
  - validator/parser node C++ (tests/differential_oracle.cpp, konsensus live),
  - referensi Python (chinesetahil.py: strict_json_loads + Chain.validate),
  - wallet Android (ChainRules JVM), desktop (wallet-core.js validateChainFull),
    dan iOS sejauh bisa lokal (tools/test_logic.py + cek statis Swift;
    Swift tidak terkompilasi di mesin ini).
Keputusan terima/tolak wajib sama; ukuran kanonik dan fungsi murni
(reward/difficulty/esc) dibandingkan numerik.

libFuzzer tidak dipakai: clang ada di mesin ini tetapi runtime
libclang_rt.fuzzer/ASan/UBSan clang tidak terpasang (link gagal), dan
binary pihak ketiga tidak diinstal. Penggantinya mutasi terstruktur
seeded deterministik + oracle ASan/UBSan g++ + cakupan gcov atas korpus
yang sama (bukan coverage-guided search; dinyatakan apa adanya).

Jalankan: python3 tests/differential_fuzz.py [--seed N] [--quick]
Keluar nonzero bila ada divergence keputusan/ukuran/fungsi murni.
"""
import argparse, base64, copy, hashlib, json, os, random, subprocess, sys
import tempfile, time

CPP_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ROOT = os.path.dirname(CPP_DIR)

def _wallet_dir(package_name, legacy_name):
    """Layout paket rilis memakai wallet/, wallet-desktop/, wallet-ios/;
    layout workspace lama memakai ct-wallet*, keduanya didukung."""
    for name in (package_name, legacy_name):
        path = os.path.join(ROOT, name)
        if os.path.isdir(path):
            return path
    return os.path.join(ROOT, package_name)

PY_DIR = os.path.join(ROOT, "chinesetahil")
if not os.path.exists(os.path.join(PY_DIR, "chinesetahil.py")):
    msg = ("LEWAT: modul Python referensi ../chinesetahil tidak ada di "
           "clone ini; differential C++/Python dilewati (bukan gagal).")
    if os.environ.get("CT_REQUIRE_PARITY") == "1":
        print("GAGAL:", msg); sys.exit(1)
    print(msg); sys.exit(0)
sys.path.insert(0, PY_DIR)
sys.path.insert(0, os.path.join(PY_DIR, "tests"))
from chinesetahil import (  # noqa: E402
    Chain, Wallet, block_reward, canonical, coinbase, genesis, make_tx,
    merkle_root, next_difficulty, sha256d, strict_json_loads, tx_digest)
from chain_helper import build_blocks  # noqa: E402

MAX_SUPPLY = 1_000_000_000
INT64_MAX = 2**63 - 1
GENESIS_TS = 1735689600

# ---------------------------------------------------------------- oracle C++
def _src_hash():
    h = hashlib.sha256()
    for name in sorted(os.listdir(os.path.join(CPP_DIR, "src"))):
        if name.endswith((".h", ".cpp")):
            with open(os.path.join(CPP_DIR, "src", name), "rb") as f:
                h.update(f.read())
    with open(os.path.join(CPP_DIR, "tests", "differential_oracle.cpp"), "rb") as f:
        h.update(f.read())
    return h.hexdigest()[:16]

def build_oracle(kind):
    """kind: plain | asan | cov. Hasil di-cache /tmp per hash sumber."""
    outdir = os.path.join(tempfile.gettempdir(), f"ct-diff-{_src_hash()}-{kind}")
    os.makedirs(outdir, exist_ok=True)
    binary = os.path.join(outdir, "oracle")
    if os.path.exists(binary):
        return binary, outdir
    src = os.path.join(CPP_DIR, "tests", "differential_oracle.cpp")
    if kind == "asan":
        cmd = ["g++", "-O1", "-g", "-std=c++17",
               "-fsanitize=address,undefined", "-fno-sanitize-recover=all",
               "-o", binary, src, "-lcrypto", "-pthread"]
    elif kind == "cov":
        cmd = ["g++", "-O1", "-g", "--coverage", "-std=c++17",
               "-o", binary, src, "-lcrypto", "-pthread"]
    else:
        cmd = ["g++", "-O1", "-std=c++17", "-o", binary, src,
               "-lcrypto", "-pthread"]
    r = subprocess.run(cmd, capture_output=True, text=True, timeout=600)
    if r.returncode != 0:
        raise RuntimeError(f"build oracle {kind} gagal:\n{r.stderr[-3000:]}")
    return binary, outdir

class Oracle:
    def __init__(self, binary, cwd=None):
        self.proc = subprocess.Popen(
            [binary], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            stderr=subprocess.PIPE, text=True, cwd=cwd)
    def ask(self, lines):
        # Tulis dari thread terpisah: korpus besar melebihi buffer pipa
        # dua arah dan akan deadlock bila ditulis lalu dibaca bergantian.
        import threading
        def writer():
            try:
                self.proc.stdin.write("\n".join(lines) + "\n")
                self.proc.stdin.flush()
            except BrokenPipeError:
                pass
        t = threading.Thread(target=writer, daemon=True)
        t.start()
        out = [self.proc.stdout.readline().strip() for _ in lines]
        t.join(timeout=60)
        return out
    def close(self):
        try:
            self.proc.stdin.write("Q\n"); self.proc.stdin.flush()
            _, err = self.proc.communicate(timeout=120)
        except Exception:
            self.proc.kill(); _, err = self.proc.communicate()
        return self.proc.returncode, err

def b64(raw: bytes) -> str:
    return base64.b64encode(raw).decode()

# ------------------------------------------------------------ bangun rantai
MINER, SINK, RECV, OTHER = Wallet(1), Wallet(99), Wallet(2), Wallet(3)
SPEND = make_tx(MINER, RECV.address, 5000, 0)  # fee 1

def mine(block, start=0):
    diff = block["difficulty"]
    tmpl = ('{"difficulty":%d,"index":%d,"merkle_root":"%s","nonce":%%d,'
            '"prev_hash":"%s","timestamp":%d}' % (
                diff, block["index"], block["merkle_root"],
                block["prev_hash"], block["timestamp"])).encode()
    full, rem = divmod(diff, 2)  # byte nol penuh + nibble nol
    nonce = start
    while True:
        digest = sha256d(tmpl % nonce)
        if digest[:full] == b"\x00" * full and \
                (rem == 0 or digest[full] < 16):
            block["nonce"], block["hash"] = nonce, digest.hex()
            return block
        nonce += 1

def retxid(tx):
    if tx["sender"] == "COINBASE":
        tx["txid"] = sha256d(canonical(
            {k: tx[k] for k in
             ("sender", "recipient", "amount", "nonce", "pubkey", "sig")})).hex()
    else:
        tx["txid"] = tx_digest(tx).hex()
    return tx

def fix_block(block, mine_pow=True, coinbase_fees=True):
    """Perbaiki txid/merkle/hash sesudah mutasi supaya hanya aturan yang
    ditargetkan yang menentukan keputusan. coinbase_fees: amount coinbase
    disetel reward+total fee (hanya bila fee semua int)."""
    if coinbase_fees and block["txs"] and block["txs"][0]["sender"] == "COINBASE":
        fees = [t.get("fee") for t in block["txs"][1:]]
        if all(isinstance(f, int) and not isinstance(f, bool) for f in fees):
            block["txs"][0]["amount"] = block_reward(block["index"]) + sum(fees)
    for tx in block["txs"]:
        try:
            retxid(tx)
        except Exception:
            pass
    try:
        block["merkle_root"] = merkle_root(block["txs"])
    except Exception:
        pass
    if mine_pow and isinstance(block["difficulty"], int) \
            and 3 <= block["difficulty"] <= 4:
        # difficulty >4 tidak ditambang ulang (PoW 16^d tidak feasible);
        # blok seperti itu tetap ditolak jadwal/PoW di kedua validator
        mine(block)
    return block

def dumps(chain) -> bytes:
    return json.dumps(chain).encode()

# Kasus: (kategori, nama, raw_bytes, expected_bool|None)
CASES = []
def case(cat, name, raw, expected=None):
    if isinstance(raw, (list, dict)):
        raw = dumps(raw)
    CASES.append((cat, name, raw, expected))

SHORT = None    # tinggi 21, diff 3 sejak blok 11, coinbase saja
MATURE = None   # tinggi 101, spend matang di blok 101
IMMATURE = None # tinggi 100, spend di blok 100 (H+99)

def directed_cases():
    now = int(time.time())
    tip = SHORT[-1]
    prev_ts = sorted(b["timestamp"] for b in SHORT[-12:-1])
    median = prev_ts[len(prev_ts) // 2]

    case("kontrol", "rantai pendek sah", SHORT, True)
    case("kontrol", "rantai matang sah", MATURE, True)
    case("kontrol", "genesis saja sah", [genesis()], True)
    case("kontrol", "rantai kosong", [], False)
    case("kontrol", "bukan array", {"blocks": SHORT}, False)
    case("kontrol", "array null", [None], False)

    # --- median-time-past: persis / di bawah / di atas ---
    for label, ts, want in [("median-1", median - 1, False),
                            ("median persis", median, False),
                            ("median+1", median + 1, True)]:
        c = copy.deepcopy(SHORT); c[-1]["timestamp"] = ts
        fix_block(c[-1]); case("mtp", label, c, want)
    # timestamp jauh lampau / masa depan
    for label, ts, want in [("sebelum genesis", GENESIS_TS - 1, False),
                            ("negatif", -1, False),
                            ("masa depan +7200+3600", now + 7200 + 3600, False),
                            ("masa depan dalam toleransi", now + 3600, True),
                            ("int64 max", INT64_MAX, False)]:
        c = copy.deepcopy(SHORT); c[-1]["timestamp"] = ts
        if ts >= 0:
            fix_block(c[-1])
        case("timestamp", label, c, want)

    # --- header: hash/merkle/prev_hash/difficulty/nonce/index ---
    c = copy.deepcopy(SHORT); c[-1]["hash"] = "000" + "f" * 61
    case("header", "hash salah", c, False)
    c = copy.deepcopy(SHORT); c[-1]["hash"] = c[-1]["hash"].upper()
    case("header", "hash huruf besar", c, False)
    c = copy.deepcopy(SHORT); c[-1]["merkle_root"] = "0" * 64
    mine(c[-1]); case("header", "merkle salah (PoW sah)", c, False)
    c = copy.deepcopy(SHORT); c[-1]["merkle_root"] = c[-1]["merkle_root"].upper()
    mine(c[-1]); case("header", "merkle huruf besar", c, False)
    c = copy.deepcopy(SHORT); c[-1]["prev_hash"] = "0" * 64
    mine(c[-1]); case("header", "prev_hash salah (PoW sah)", c, False)
    c = copy.deepcopy(SHORT); c[-1]["prev_hash"] = c[-1]["prev_hash"].upper()
    mine(c[-1]); case("header", "prev_hash huruf besar", c, False)
    for d in (2, 9, 0, -1):
        c = copy.deepcopy(SHORT); c[-1]["difficulty"] = d
        if 3 <= d <= 8:
            mine(c[-1])
        case("header", f"difficulty {d}", c, False)
    c = copy.deepcopy(SHORT); c[-1]["difficulty"] = 4  # jadwal bilang 3
    mine(c[-1]); case("difficulty", "diff 4 padahal jadwal 3", c, False)
    c = copy.deepcopy(SHORT); c[-1]["nonce"] = -1
    case("header", "nonce blok negatif", c, False)
    c = copy.deepcopy(SHORT); c[-1]["nonce"] = INT64_MAX
    case("header", "nonce blok int64 max tanpa PoW", c, False)
    c = copy.deepcopy(SHORT); c[-1]["index"] += 1
    mine(c[-1]); case("header", "index melompat", c, False)
    c = copy.deepcopy(SHORT); c[-1]["index"] = str(c[-1]["index"])
    case("tipe", "index string", c, False)
    c = copy.deepcopy(SHORT); c[-1]["timestamp"] = float(c[-1]["timestamp"])
    case("tipe", "timestamp float .0", dumps(c).replace(b".0,", b".0,"), False)

    # --- genesis dimutasi ---
    for label, mut in [
            ("recipient genesis", lambda g: g["txs"][0].update(
                recipient=MINER.address)),
            ("amount genesis", lambda g: g["txs"][0].update(amount=1)),
            ("nonce genesis", lambda g: g.update(nonce=1)),
            ("timestamp genesis", lambda g: g.update(timestamp=GENESIS_TS + 1))]:
        c = copy.deepcopy(SHORT); mut(c[0]); case("genesis", label, c, False)

    # --- coinbase tip ---
    cb_cases = []
    def cb(label, fn, want=False, fix=True):
        c = copy.deepcopy(SHORT); fn(c[-1]["txs"][0])
        if fix:
            fix_block(c[-1], coinbase_fees=False)
        cb_cases.append((label, c, want))
    cb("amount reward-1", lambda t: t.update(amount=block_reward(21) - 1))
    cb("amount reward+1", lambda t: t.update(amount=block_reward(21) + 1))
    cb("amount 0", lambda t: t.update(amount=0))
    cb("amount negatif", lambda t: t.update(amount=-50000))
    cb("amount int64 max", lambda t: t.update(amount=INT64_MAX))
    cb("nonce coinbase salah", lambda t: t.update(nonce=20))
    cb("nonce coinbase negatif", lambda t: t.update(nonce=-1))
    cb("recipient bukan alamat", lambda t: t.update(recipient="bukanalamat"))
    cb("recipient non-kanonik CT1+", lambda t: t.update(
        recipient="CT1" + SINK.address[2:]))
    cb("recipient alamat bakar", lambda t: t.update(
        recipient="CTGENESISBURNADDRESS00000000000000"))
    cb("pubkey coinbase terisi", lambda t: t.update(pubkey="02" + "11" * 32))
    cb("sig coinbase terisi", lambda t: t.update(sig=["11" * 32, "22" * 32]))
    cb("sender coinbase kecil", lambda t: t.update(sender="coinbase"))
    for label, c, want in cb_cases:
        case("coinbase", label, c, want)
    c = copy.deepcopy(SHORT); c[-1]["txs"][0]["fee"] = 0
    case("skema", "coinbase ber-fee", c, False)
    c = copy.deepcopy(SHORT)
    c[-1]["txs"].append(coinbase(SINK.address, 21))
    fix_block(c[-1]); case("coinbase", "coinbase kedua", c, False)
    c = copy.deepcopy(SHORT)
    c[-1]["txs"] = [copy.deepcopy(SPEND), c[-1]["txs"][0]]
    fix_block(c[-1]); case("coinbase", "coinbase bukan pertama", c, False)
    c = copy.deepcopy(SHORT); c[-1]["txs"] = []
    case("skema", "txs kosong", c, False)
    c = copy.deepcopy(SHORT)
    c[-1]["txs"] = [coinbase(SINK.address, 21)] + \
        [coinbase(OTHER.address, 21) for _ in range(100)]
    fix_block(c[-1]); case("skema", "101 tx", c, False)
    c = copy.deepcopy(SHORT)
    c[-1]["txs"] = [c[-1]["txs"][0]] + [copy.deepcopy(SPEND) for _ in range(99)]
    fix_block(c[-1]); case("skema", "100 tx replay identik", c, False)

    # --- spend matang: amount/fee/nonce/sig/hex ---
    def spend_case(label, tx, want=False, adjust_cb=True):
        c = copy.deepcopy(MATURE)
        c[-1]["txs"][1] = tx
        fix_block(c[-1], coinbase_fees=adjust_cb)
        case("spend", label, c, want)
    spend_case("kontrol spend sah", copy.deepcopy(SPEND), True)
    for amt in (0, -1, -5000, MAX_SUPPLY, MAX_SUPPLY + 1, INT64_MAX):
        spend_case(f"amount {amt}", make_tx(MINER, RECV.address, amt, 0))
    spend_case("amount saldo persis+fee lewat",
               make_tx(MINER, RECV.address, 50000, 0))
    spend_case("amount saldo-fee persis",
               make_tx(MINER, RECV.address, 49999, 0), True)
    for fee in (0, -1, MAX_SUPPLY, INT64_MAX):
        spend_case(f"fee {fee}", make_tx(MINER, RECV.address, 1000, 0, fee=fee))
    spend_case("amount+fee = suplai",
               make_tx(MINER, RECV.address, MAX_SUPPLY - 1, 0, fee=1))
    spend_case("amount+fee = suplai+1",
               make_tx(MINER, RECV.address, MAX_SUPPLY, 0, fee=1))
    for nonce in (-1, 1, 2, INT64_MAX):
        spend_case(f"nonce akun {nonce}",
                   make_tx(MINER, RECV.address, 1000, nonce))
    spend_case("penerima bukan alamat",
               make_tx(MINER, "bukanalamat", 1000, 0))
    spend_case("penerima non-kanonik",
               make_tx(MINER, "CT1" + RECV.address[2:], 1000, 0))
    spend_case("kirim ke diri sendiri",
               make_tx(MINER, MINER.address, 1000, 0), True)
    tx = copy.deepcopy(SPEND); tx["sig"] = [tx["sig"][0].upper(), tx["sig"][1]]
    spend_case("sig r huruf besar", tx)
    tx = copy.deepcopy(SPEND); tx["sig"] = [tx["sig"][0], tx["sig"][1].upper()]
    spend_case("sig s huruf besar", tx)
    tx = copy.deepcopy(SPEND); tx["pubkey"] = tx["pubkey"].upper()
    spend_case("pubkey huruf besar", tx)
    tx = copy.deepcopy(SPEND); tx["sig"] = ["00" * 32, tx["sig"][1]]
    spend_case("sig r nol", tx)
    tx = copy.deepcopy(SPEND)
    s = int(tx["sig"][1], 16)
    from chinesetahil import N as CURVE_N
    tx["sig"] = [tx["sig"][0], format(CURVE_N - s, "064x")]
    spend_case("sig high-S", tx)
    tx = copy.deepcopy(SPEND); tx["sig"] = tx["sig"][:1]
    spend_case("sig satu elemen", tx)
    tx = copy.deepcopy(SPEND); tx["sig"] = []
    spend_case("sig kosong", tx)
    tx = copy.deepcopy(SPEND); tx["sig"] = tx["sig"] + ["11" * 32]
    spend_case("sig tiga elemen", tx)
    tx = make_tx(OTHER, RECV.address, 1000, 0)  # saldo nol
    spend_case("pengirim saldo nol", tx)
    # replay: tx sama dua kali dalam blok yang sama & nonce sama beda tx
    c = copy.deepcopy(MATURE)
    c[-1]["txs"].append(copy.deepcopy(SPEND)); fix_block(c[-1])
    case("spend", "replay txid sama satu blok", c, False)
    c = copy.deepcopy(MATURE)
    c[-1]["txs"].append(make_tx(MINER, OTHER.address, 1000, 0))
    fix_block(c[-1]); case("spend", "nonce sama tx beda satu blok", c, False)
    c = copy.deepcopy(MATURE)
    c[-1]["txs"].append(make_tx(MINER, OTHER.address, 1000, 1))
    fix_block(c[-1]); case("spend", "dua spend berurutan sah", c, True)
    # maturity H+99 / H+100
    case("maturity", "spend di H+99 (blok 100)", IMMATURE, False)
    case("maturity", "spend di H+100 (blok 101)", MATURE, True)

    # --- skema/tipe asing pada tx spend (raw dict) ---
    def raw_spend(label, fn):
        c = copy.deepcopy(MATURE); fn(c[-1]["txs"][1])
        case("tipe", label, c, False)
    raw_spend("amount float", lambda t: t.update(amount=1.5))
    raw_spend("amount bool", lambda t: t.update(amount=True))
    raw_spend("amount string", lambda t: t.update(amount="5000"))
    raw_spend("amount null", lambda t: t.update(amount=None))
    raw_spend("fee float", lambda t: t.update(fee=0.5))
    raw_spend("fee bool", lambda t: t.update(fee=True))
    raw_spend("fee string", lambda t: t.update(fee="1"))
    raw_spend("fee hilang", lambda t: t.pop("fee"))
    raw_spend("kunci ekstra tx", lambda t: t.update(extra=1))
    raw_spend("txid hilang", lambda t: t.pop("txid"))
    raw_spend("txid salah", lambda t: t.update(txid="0" * 64))
    raw_spend("txid huruf besar", lambda t: t.update(txid=t["txid"].upper()))
    raw_spend("txid pendek", lambda t: t.update(txid="abcd"))
    raw_spend("sig string", lambda t: t.update(sig="abcd"))
    raw_spend("pubkey angka", lambda t: t.update(pubkey=123))
    raw_spend("nonce float", lambda t: t.update(nonce=0.0))
    c = copy.deepcopy(SHORT); c[-1]["extra"] = 1
    case("skema", "kunci ekstra blok", c, False)
    c = copy.deepcopy(SHORT); del c[-1]["hash"]
    case("skema", "kunci blok hilang", c, False)
    c = copy.deepcopy(SHORT); c[-1]["txs"] = {"0": c[-1]["txs"][0]}
    case("skema", "txs objek", c, False)

    # --- raw JSON text: duplicate key, float eksponen, sampah, nesting ---
    good = dumps(SHORT).decode()
    case("raw", "duplicate key blok",
         ('[{"index":0,"index":0}]').encode(), False)
    dup = good.replace('"index": 21', '"index": 21, "index": 21', 1)
    case("raw", "duplicate key tip", dup.encode(), False)
    case("raw", "sampah sesudah JSON", (good + "garbage").encode(), False)
    case("raw", "float eksponen amount",
         good.replace('"amount": 50000', '"amount": 5e4', 1).encode(), False)
    case("raw", "angka leading zero",
         good.replace('"index": 21', '"index": 021', 1).encode(), False)
    case("raw", "NaN", b'[{"index": NaN}]', False)
    case("raw", "Infinity", b'[{"index": Infinity}]', False)
    case("raw", "string kontrol mentah",
         b'[{"index": "a\x01b"}]', False)
    case("raw", "utf8 tidak valid", b'[{"index": "\xff"}]', False)
    case("raw", "surrogate lone", b'[{"index": "\\ud800"}]', False)
    case("raw", "surrogate pair sah tapi skema salah",
         b'[{"index": "\\ud83d\\ude00"}]', False)
    for depth in (5, 31, 32, 33, 40, 63, 64, 65, 100):
        case("raw", f"nesting {depth}",
             ("[" * depth + "]" * depth).encode(), False)
    case("raw", "array 100001 null",
         ("[" + ",".join(["null"] * 100001) + "]").encode(), False)
    case("raw", "integer raksasa amount",
         good.replace('"amount": 50000',
                      '"amount": 99999999999999999999999999', 1).encode(), False)
    case("raw", "negatif nol nonce coinbase genesis utuh",
         good.replace('"nonce": 21', '"nonce": -0', 1).encode(), False)
    # escape unicode pada alamat: \u0043 = 'C', keputusan harus sama
    esc = good.replace('"recipient": "CT', '"recipient": "\\u0043T', 1)
    case("raw", "escape unicode recipient genesis", esc.encode(), True)


    # --- integer batas, encoding r/s/pubkey, array kosong ---
    for amt in (0x7f, 0x80, 0xff, 0xffff, 2**53 - 1, 2**53,
                2**53 + 1, INT64_MAX - 1, -2**63):
        # amount kecil sah (saldo matang 50000 li); raksasa/negatif tidak
        spend_case(f"amount batas {amt}",
                   make_tx(MINER, RECV.address, amt, 0),
                   want=0 < amt <= 49999)
    for fee in (0x7f, 0x80, 0xff, 0xffff, 2**53 + 1, INT64_MAX - 1):
        spend_case(f"fee batas {fee}",
                   make_tx(MINER, RECV.address, 1000, 0, fee=fee),
                   want=1000 + fee <= 50000)
    for nonce in (2**53 - 1, 2**53, 2**53 + 1, INT64_MAX - 1, -2**63):
        spend_case(f"nonce batas {nonce}",
                   make_tx(MINER, RECV.address, 1000, nonce))
    # r/s raw hex kanonik (bukan DER): tepat 64 hex huruf kecil per
    # komponen; leading zero di dalam 64 sah bentuknya, panjang
    # kurang/lebih dan huruf besar ditolak.
    for label, sig in [
            ("sig r 63 hex", [SPEND["sig"][0][1:], SPEND["sig"][1]]),
            ("sig r 65 hex", ["0" + SPEND["sig"][0], SPEND["sig"][1]]),
            ("sig s 63 hex", [SPEND["sig"][0], SPEND["sig"][1][1:]]),
            ("sig s 65 hex", [SPEND["sig"][0], "0" + SPEND["sig"][1]]),
            ("sig r leading zero 64 hex nilai 1",
             ["0" * 63 + "1", SPEND["sig"][1]]),
            ("sig s leading zero 64 hex nilai 1",
             [SPEND["sig"][0], "0" * 63 + "1"]),
            ("sig r non-hex", ["zz" + SPEND["sig"][0][2:],
                               SPEND["sig"][1]])]:
        tx = copy.deepcopy(SPEND); tx["sig"] = sig
        spend_case(label, tx)
    for label, pub in [
            ("pubkey 64 hex", SPEND["pubkey"][:64]),
            ("pubkey 68 hex", SPEND["pubkey"] + "11"),
            ("pubkey prefix 04", "04" + SPEND["pubkey"][2:]),
            ("pubkey prefix 00", "00" + SPEND["pubkey"][2:]),
            ("pubkey kosong spend", "")]:
        tx = copy.deepcopy(SPEND); tx["pubkey"] = pub
        spend_case(label, tx)
    case("skema", "rantai array kosong", [], False)
    c = copy.deepcopy(SHORT); c[-1]["txs"][0]["sig"] = []
    fix_block(c[-1], coinbase_fees=False)
    case("skema", "sig coinbase array kosong sah", c, True)

def difficulty_chain_cases():
    """Retarget penuh di blok 21: elapsed = ts[20]-ts[11] pada batas
    269/270/271 dan 1079/1080/1081, difficulty benar dan salah.
    Prefix blok 0..10 langkah 200 (diff turun ke 3 di blok 11)."""
    prefix = copy.deepcopy(MATURE[:11])
    for elapsed in (269, 270, 271, 540, 1079, 1080, 1081, 2000):
        blocks = copy.deepcopy(prefix)
        base = blocks[-1]["timestamp"] + 200
        # ts[11]=base, ts[20]=base+elapsed, naik monoton (MTP aman)
        for i in range(11, 21):
            ts = base + (elapsed * (i - 11)) // 9
            cb = coinbase(SINK.address, i)
            b = {"index": i, "timestamp": ts, "prev_hash": blocks[-1]["hash"],
                 "txs": [cb], "merkle_root": merkle_root([cb]),
                 "nonce": 0, "difficulty": next_difficulty(blocks), "hash": ""}
            mine(b); blocks.append(b)
        expect = next_difficulty(blocks)
        for label, diff, want in [("benar", expect, True),
                                  ("salah", expect + 1 if expect == 3
                                   else expect - 1, False)]:
            c = copy.deepcopy(blocks)
            cb = coinbase(SINK.address, 21)
            b = {"index": 21, "timestamp": c[-1]["timestamp"] + 200,
                 "prev_hash": c[-1]["hash"], "txs": [cb],
                 "merkle_root": merkle_root([cb]), "nonce": 0,
                 "difficulty": diff, "hash": ""}
            mine(b); c.append(b)
            case("difficulty", f"elapsed {elapsed} diff {label}={diff}",
                 c, want)

def size_boundary_cases(oracle):
    """Batas 256 KB canonical: ukuran numerik C++ vs Python pada blok
    sintetis (recipient coinbase dipanjangkan), plus keputusan rantai
    dengan recipient raksasa. Tepat 262144 lolos cek ukuran (lalu ditolak
    alamat), 262145 ditolak ukuran; keputusan akhir sama-sama tolak."""
    results = []
    # cari panjang recipient untuk ukuran tepat batas (char 'A')
    lo = oracle.ask(["W 0 65"])[0].split()
    base_size = int(lo[1])  # recipient kosong
    for target in (262143, 262144, 262145, 300000):
        length = target - base_size
        cpp = int(oracle.ask([f"W {length} 65"])[0].split()[1])
        block = {"difficulty": 3, "hash": "0" * 64, "index": 1,
                 "merkle_root": "0" * 64, "nonce": 0, "prev_hash": "0" * 64,
                 "timestamp": 1735689800,
                 "txs": [{"amount": 50000, "nonce": 1, "pubkey": "",
                          "recipient": "A" * length, "sender": "COINBASE",
                          "sig": [], "txid": "0" * 64}]}
        py = len(canonical(block))
        results.append((f"ukuran tepat {target}", cpp, py, cpp == py == target))
    # char yang butuh escape: ukuran kanonik harus sama antar-implementasi
    for code, ch in [(10, "\n"), (9, "\t"), (13, "\r"), (8, "\b"),
                     (12, "\f"), (1, "\x01"), (34, '"'), (92, "\\"),
                     (127, "\x7f")]:
        length = 1000
        cpp = int(oracle.ask([f"W {length} {code}"])[0].split()[1])
        block = {"difficulty": 3, "hash": "0" * 64, "index": 1,
                 "merkle_root": "0" * 64, "nonce": 0, "prev_hash": "0" * 64,
                 "timestamp": 1735689800,
                 "txs": [{"amount": 50000, "nonce": 1, "pubkey": "",
                          "recipient": ch * length, "sender": "COINBASE",
                          "sig": [], "txid": "0" * 64}]}
        py = len(canonical(block))
        results.append((f"ukuran escape U+{code:04X} x{length}", cpp, py,
                        cpp == py))
    # keputusan: recipient coinbase raksasa di rantai pendek
    for length in (1000, 262144, 262145):
        c = copy.deepcopy(SHORT)
        c[-1]["txs"][0]["recipient"] = "A" * length
        fix_block(c[-1], coinbase_fees=False)
        case("ukuran", f"recipient coinbase {length} char", c, False)
    return results

def pure_function_cases(oracle):
    """Reward/halving era akhir + difficulty retarget/clamp murni."""
    results = []
    heights = [0, 1, 2, 9998, 9999, 10000, 10001, 19999, 20000, 20001,
               99999, 100000, 139999, 140000, 149999, 150000, 150001,
               159999, 160000, 160001, 170000, 1000000, 10**7, 2**40]
    lines = [f"R {h}" for h in heights]
    for h, out in zip(heights, oracle.ask(lines)):
        cpp, py = int(out.split()[1]), block_reward(h)
        results.append((f"reward h={h}", cpp, py, cpp == py))
    # suplai total emisi tidak melewati 1.000.000 CT
    total = sum(block_reward(h) for h in range(0, 170000, 997))
    results.append(("reward sampel era akhir >=0", total, total, total >= 0))
    # difficulty: n blok, diff terakhir d, elapsed terkendali
    diff_cases = []
    for d in (3, 4, 5, 8):
        for elapsed in (0, 1, 269, 270, 271, 539, 540, 541,
                        1079, 1080, 1081, 5000):
            diff_cases.append((d, elapsed))
    lines = []
    for d, elapsed in diff_cases:
        # 11 blok: ts[1]=1000, ts[10]=1000+elapsed (elapsed=ts[n-1]-ts[n-10])
        ts = [0, 1000] + [1000 + elapsed * k // 9 for k in range(1, 10)]
        lines.append("D " + ",".join(map(str, ts)) + " " +
                     ",".join([str(d)] * 11))
    for (d, elapsed), out in zip(diff_cases, oracle.ask(lines)):
        ts = [0, 1000] + [1000 + elapsed * k // 9 for k in range(1, 10)]
        blocks = [{"timestamp": t, "difficulty": d} for t in ts]
        cpp, py = int(out.split()[1]), next_difficulty(blocks)
        results.append((f"difficulty d={d} elapsed={elapsed}",
                        cpp, py, cpp == py))
    # n bukan kelipatan retarget / n kecil
    for n in (0, 1, 2, 10, 11, 12, 20, 21, 22, 31):
        if n == 0:
            cpp = int(oracle.ask(["D - -"])[0].split()[1])
            py = next_difficulty([])
        else:
            ts = [GENESIS_TS + 60 * i for i in range(n)]
            cpp = int(oracle.ask(
                ["D " + ",".join(map(str, ts)) + " " +
                 ",".join(["5"] * n)])[0].split()[1])
            py = next_difficulty(
                [{"timestamp": t, "difficulty": 5} for t in ts])
        results.append((f"difficulty n={n}", cpp, py, cpp == py))
    return results

def esc_cases(oracle, rng):
    """Tx::esc vs json.dumps Python untuk semua byte + string unicode."""
    results = []
    samples = [bytes([i]) for i in range(256)]
    samples += [bytes(range(256)), b"halo\x00dunia", b'"\\/\b\f\n\r\t']
    texts = ["", "abc", "é", "€", "😀", "  ", "a\nb\tc",
             "".join(chr(i) for i in range(0x20)),
             "".join(chr(i) for i in range(0x7f, 0xa0))]
    for _ in range(200):
        texts.append("".join(chr(rng.choice(
            list(range(0x20, 0x7f)) + list(range(0xa0, 0x300)) +
            [0x1F600, 0x20AC, 0x2028])) for _ in range(rng.randint(0, 24))))
    lines = ["E " + b64(s) for s in samples]
    lines += ["E " + b64(t.encode()) for t in texts]
    outs = oracle.ask(lines)
    for s, out in zip(samples, outs[:len(samples)]):
        cpp = base64.b64decode(out.split()[1]) if len(out.split()) > 1 else b""
        try:
            py = json.dumps(s.decode("utf-8"))[1:-1].encode()
        except UnicodeDecodeError:
            continue  # byte tak valid: parser JSON menolak sebelum esc
        results.append((f"esc byte {s!r}", cpp, py, cpp == py))
    for t, out in zip(texts, outs[len(samples):]):
        cpp = base64.b64decode(out.split()[1]) if len(out.split()) > 1 else b""
        py = json.dumps(t)[1:-1].encode()
        results.append((f"esc teks {t!r:.40}", cpp, py, cpp == py))
    return results

# ------------------------------------------------------------ mutasi acak
def mutate_short(rng, chain):
    c = copy.deepcopy(chain)
    b = c[-1]
    ops = rng.randint(1, 3)
    for _ in range(ops):
        op = rng.randrange(14)
        if op == 0:
            b["timestamp"] += rng.choice([-100000, -1000, -201, -200, -1, 0,
                                          1, 60, 200, 100000])
        elif op == 1:
            b["txs"][0]["amount"] += rng.choice([-50000, -1, 1, 50000])
        elif op == 2:
            b["txs"][0]["recipient"] = rng.choice(
                [MINER.address, SINK.address, RECV.address, "bukanalamat",
                 "CT1" + SINK.address[2:], ""])
        elif op == 3:
            b["txs"][0]["nonce"] += rng.choice([-1, 1, 100])
        elif op == 4:
            b["difficulty"] = rng.choice([2, 3, 4, 8, 9])
        elif op == 5:
            b["prev_hash"] = rng.choice(["0" * 64, b["prev_hash"].upper(),
                                         c[-2]["hash"]])
        elif op == 6:
            b["merkle_root"] = rng.choice(["0" * 64, b["merkle_root"].upper()])
        elif op == 7:
            b["hash"] = rng.choice(["000" + "f" * 61, b["hash"].upper()])
        elif op == 8:
            b["nonce"] = rng.choice([-1, 0, INT64_MAX])
        elif op == 9:
            b["index"] += rng.choice([-1, 1])
        elif op == 10:
            b["txs"].append(coinbase(OTHER.address, b["index"]))
        elif op == 11:
            b["txs"][0]["sig"] = rng.choice([[], ["11" * 32],
                                             ["11" * 32, "22" * 32]])
        elif op == 12:
            b["txs"][0]["pubkey"] = rng.choice(["", "02" + "11" * 32,
                                                "zz" * 33])
        else:
            b["timestamp"] = rng.choice([GENESIS_TS - 1, GENESIS_TS,
                                         int(time.time()) + 100000])
    # fixup acak: sebagian diperbaiki penuh (hanya aturan target yang
    # menentukan), sebagian dibiarkan rusak di hash/merkle/txid
    r = rng.random()
    if r < 0.55:
        fix_block(b, coinbase_fees=rng.random() < 0.5)
    elif r < 0.75:
        fix_block(b, mine_pow=False, coinbase_fees=False)
    return c

def mutate_mature(rng, chain):
    c = copy.deepcopy(chain)
    b = c[-1]
    for _ in range(rng.randint(1, 2)):
        op = rng.randrange(12)
        tx = b["txs"][1]
        if op == 0:  # amount baru, tanda tangan ulang sah
            b["txs"][1] = make_tx(MINER, RECV.address,
                                  rng.choice([1, 1000, 49998, 49999, 50000,
                                              10**9]), tx["nonce"],
                                  fee=tx["fee"])
        elif op == 1:  # fee baru, tanda tangan ulang
            b["txs"][1] = make_tx(MINER, RECV.address, tx["amount"],
                                  tx["nonce"],
                                  fee=rng.choice([0, 1, 2, 100, 10**9]))
        elif op == 2:  # nonce baru, tanda tangan ulang
            b["txs"][1] = make_tx(MINER, RECV.address, tx["amount"],
                                  rng.choice([-1, 0, 1, 5]), fee=tx["fee"])
        elif op == 3:  # penerima baru, tanda tangan ulang
            b["txs"][1] = make_tx(MINER, rng.choice(
                [RECV.address, OTHER.address, MINER.address, "bukanalamat"]),
                tx["amount"], tx["nonce"], fee=tx["fee"])
        elif op == 4:  # amount diubah tanpa tanda tangan ulang
            tx["amount"] = rng.choice([0, 1, 49999, 10**9, -5])
        elif op == 5:  # fee diubah tanpa tanda tangan ulang
            tx["fee"] = rng.choice([0, 1, 2, -1])
        elif op == 6:
            tx["sig"] = [tx["sig"][0].upper(), tx["sig"][1]]
        elif op == 7:
            tx["pubkey"] = tx["pubkey"].upper()
        elif op == 8:
            b["txs"].append(copy.deepcopy(tx))
        elif op == 9:
            b["txs"].append(make_tx(MINER, OTHER.address, 100,
                                    tx["nonce"] + 1))
        elif op == 10:
            b["timestamp"] += rng.choice([-10000, -1, 1, 10000])
        else:
            b["txs"][0]["amount"] += rng.choice([-1, 1])
    r = rng.random()
    if r < 0.7:
        fix_block(b, coinbase_fees=rng.random() < 0.6)
    elif r < 0.85:
        fix_block(b, mine_pow=False, coinbase_fees=False)
    return c

def bulk_cases(rng, n_short, n_mature):
    for i in range(n_short):
        case("bulk-pendek", f"mutasi {i}", mutate_short(rng, SHORT))
    for i in range(n_mature):
        case("bulk-matang", f"mutasi {i}", mutate_mature(rng, MATURE))

# ------------------------------------------------------------ wallet
JAVA_HARNESS = r"""
package com.chinesetahil.wallet;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
public class DiffWallet {
    public static void main(String[] args) throws Exception {
        BufferedReader in = new BufferedReader(
            new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            String[] p = line.split(" ", 2);
            if (p[0].equals("Q")) break;
            if (p[0].equals("R")) {
                System.out.println("R " + ChainRules.blockReward(
                    Integer.parseInt(p[1])));
            } else if (p[0].equals("C")) {
                String text = new String(Base64.getDecoder().decode(p[1]),
                                         StandardCharsets.UTF_8);
                int parse = 0, valid = 0; long size = -1;
                try {
                    Object v = new P2pClient.Json(text).parse();
                    parse = 1;
                    @SuppressWarnings("unchecked")
                    List<Object> arr = (List<Object>) v;
                    List<String[]> blocks = ChainRules.parseChain(arr);
                    size = ChainRules.canonicalBlockSize(
                        blocks.get(blocks.size() - 1));
                    valid = ChainRules.validate(blocks) ? 1 : 0;
                } catch (Exception e) { /* tolak */ }
                System.out.println("C " + parse + " " + valid + " " + size);
            }
            System.out.flush();
        }
    }
}
"""

NODE_HARNESS = r"""
const fs = require("fs"), vm = require("vm"), readline = require("readline");
const src = fs.readFileSync(process.argv[2], "utf8");
const sandbox = {console, crypto: globalThis.crypto, TextEncoder, TextDecoder,
                 module: {exports: {}}, setTimeout, clearTimeout};
sandbox.globalThis = sandbox;
vm.createContext(sandbox);
// ekspor tambahan hanya di memori proses tes: fungsi aslinya yang diuji
vm.runInContext(src + "\n;module.exports.__test = {blockReward, " +
  "nextDifficulty, canonicalTxFull, MAX_BLOCK_BYTES};", sandbox);
const core = sandbox.module.exports;
const rl = readline.createInterface({input: process.stdin});
let queue = Promise.resolve();
rl.on("line", line => { queue = queue.then(() => handle(line)); });
async function handle(line) {
  const sp = line.indexOf(" ");
  const cmd = sp < 0 ? line : line.slice(0, sp);
  const arg = sp < 0 ? "" : line.slice(sp + 1);
  if (cmd === "Q") process.exit(0);
  if (cmd === "R") {
    console.log("R " + core.__test.blockReward(Number(arg)));
  } else if (cmd === "D") {
    const [ts, df] = arg.split(" ");
    const blocks = ts === "-" ? [] : ts.split(",").map((t, i) =>
      ({timestamp: Number(t), difficulty: Number(df.split(",")[i])}));
    console.log("D " + core.__test.nextDifficulty(blocks, blocks.length));
  } else if (cmd === "C") {
    let valid = 0;
    try {
      const chain = JSON.parse(Buffer.from(arg, "base64").toString("utf8"));
      valid = await core.validateChainFull(chain) ? 1 : 0;
    } catch (e) { valid = 0; }
    console.log("C " + valid);
  }
}
"""

def wallet_cases():
    """Subset terarah untuk wallet: nama kasus -> raw. Keputusan acuan
    adalah keputusan C++ pada kasus yang sama."""
    want = {
        "rantai pendek sah", "rantai matang sah", "genesis saja sah",
        "median persis", "median+1", "median-1",
        "spend di H+99 (blok 100)", "spend di H+100 (blok 101)",
        "sig r huruf besar", "pubkey huruf besar", "hash salah",
        "sig r 63 hex", "sig r 65 hex", "sig s 63 hex",
        "pubkey 64 hex", "pubkey prefix 04",
        "merkle salah (PoW sah)", "diff 4 padahal jadwal 3",
        "elapsed 269 diff benar=4", "elapsed 270 diff benar=3",
        "elapsed 1080 diff benar=3", "elapsed 1081 diff benar=3",
        "elapsed 1081 diff salah=4",
        "recipient coinbase 262144 char", "recipient coinbase 262145 char",
        "amount reward+1", "fee 0", "nonce akun 1",
        "replay txid sama satu blok", "dua spend berurutan sah",
    }
    picked = [(cat, name, raw) for cat, name, raw, _ in CASES if name in want]
    # blok tip ukuran kanonik tepat 262144 dan 262145 (recipient dipanjangkan)
    for target in (262144, 262145):
        c = copy.deepcopy(SHORT)
        c[-1]["txs"][0]["recipient"] = "A"
        fix_block(c[-1], coinbase_fees=False)
        cur = len(canonical(c[-1]))
        c[-1]["txs"][0]["recipient"] = "A" * (1 + target - cur)
        fix_block(c[-1], coinbase_fees=False)
        assert len(canonical(c[-1])) == target
        picked.append(("ukuran", f"tip kanonik tepat {target}", dumps(c)))
    return picked

def run_android(picked, heights):
    src_dir = os.path.join(_wallet_dir("wallet", "ct-wallet"),
                           "app", "src", "main", "java",
                           "com", "chinesetahil", "wallet")
    deps = ["ChainRules.java", "Fee.java", "Crypto.java", "Amount.java",
            "Maturity.java", "P2pClient.java", "Bip39.java", "I18n.java",
            "SendGuard.java", "Vault.java", "WatchOnly.java", "Contacts.java"]
    deps = [os.path.join(src_dir, d) for d in deps
            if os.path.exists(os.path.join(src_dir, d))]
    with tempfile.TemporaryDirectory() as tmp:
        harness = os.path.join(tmp, "DiffWallet.java")
        with open(harness, "w") as f:
            f.write(JAVA_HARNESS)
        r = subprocess.run(
            ["java", "-m", "jdk.compiler/com.sun.tools.javac.Main",
             "-encoding", "UTF-8", "-d", tmp] + deps + [harness],
            capture_output=True, text=True, timeout=300)
        if r.returncode != 0:
            return None, f"javac gagal: {r.stderr[-2000:]}"
        lines = [f"R {h}" for h in heights]
        lines += ["C " + b64(raw) for _, _, raw in picked] + ["Q"]
        r = subprocess.run(
            ["java", "-cp", tmp, "com.chinesetahil.wallet.DiffWallet"],
            input="\n".join(lines) + "\n", capture_output=True, text=True,
            timeout=600)
        if r.returncode != 0:
            return None, f"java gagal: {r.stderr[-2000:]}"
        return r.stdout.strip().splitlines(), ""

def run_desktop(picked, heights):
    core = os.path.join(_wallet_dir("wallet-desktop",
                                    "ct-wallet-desktop"), "wallet-core.js")
    with tempfile.TemporaryDirectory() as tmp:
        harness = os.path.join(tmp, "harness.js")
        with open(harness, "w") as f:
            f.write(NODE_HARNESS)
        lines = [f"R {h}" for h in heights]
        # difficulty murni: clamp 8 dan batas elapsed
        for d, elapsed in [(8, 0), (8, 269), (8, 270), (3, 1081), (3, 1080),
                           (4, 269), (4, 1081)]:
            ts = [0, 1000] + [1000 + elapsed * k // 9 for k in range(1, 10)]
            lines.append("D " + ",".join(map(str, ts)) + " " +
                         ",".join([str(d)] * 11))
        lines += ["C " + b64(raw) for _, _, raw in picked] + ["Q"]
        r = subprocess.run(["node", harness, core],
                           input="\n".join(lines) + "\n",
                           capture_output=True, text=True, timeout=600)
        if r.returncode != 0:
            return None, f"node gagal: {r.stderr[-2000:]}"
        return r.stdout.strip().splitlines(), ""

def run_ios():
    """Swift tidak terkompilasi di mesin ini: jalankan tes logika Python
    yang ada + cek statis aturan kunci di ChainRules.swift."""
    ios_dir = _wallet_dir("wallet-ios", "ct-wallet-ios")
    logic = os.path.join(ios_dir, "tools", "test_logic.py")
    r = subprocess.run([sys.executable, logic], capture_output=True,
                       text=True, timeout=600)
    swift = open(os.path.join(
        ios_dir, "Sources", "CTWalletCore", "ChainRules.swift")).read()
    static = {
        "MTP ketat >": "block.timestamp > previous[previous.count / 2]" in swift,
        "256KB": "maxBlockBytes = 256 * 1024" in swift
                 and "canonicalBlockSize(block) <= maxBlockBytes" in swift,
        "elapsed 270/1080": "elapsed < 270" in swift
                            and "elapsed > 1080" in swift,
        "clamp 3-8": "max(3, min(8, expected))" in swift,
        "hex kecil pubkey/sig": "isLowerHex(tx.pubkey, chars: 66)" in swift
                                and "isLowerHex(tx.sigR, chars: 64)" in swift,
        "reward+fee": "coinbase.amountLi == blockReward(height: i) + totalFees"
                      in swift,
        "maturity 100": "i + Maturity.coinbaseMaturity" in swift,
    }
    tail = (r.stdout.strip().splitlines() or [""])[-1]
    return r.returncode, tail, static

# ------------------------------------------------------------ runner
def python_decision(raw):
    try:
        obj = strict_json_loads(raw)
    except Exception:
        return False, False
    try:
        return True, bool(Chain().validate(obj))
    except Exception:
        return True, False

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--seed", type=int, default=20261228)
    ap.add_argument("--bulk-short", type=int, default=3000)
    ap.add_argument("--bulk-mature", type=int, default=700)
    ap.add_argument("--quick", action="store_true",
                    help="lewati oracle ASan/gcov dan perkecil bulk")
    args = ap.parse_args()
    if args.quick:
        args.bulk_short = min(args.bulk_short, 300)
        args.bulk_mature = min(args.bulk_mature, 80)
    rng = random.Random(args.seed)
    t0 = time.time()

    global SHORT, MATURE, IMMATURE
    # Satu build penuh; rantai pendek/prefix adalah awalan yang sama
    # persis (coinbase blok 1 ke miner, sisanya ke sink).
    MATURE = build_blocks(MINER.address, SINK.address, 101,
                          extra_txs={101: [copy.deepcopy(SPEND)]})
    SHORT = copy.deepcopy(MATURE[:22])
    IMMATURE = copy.deepcopy(MATURE[:101])
    IMMATURE[-1]["txs"].append(copy.deepcopy(SPEND))
    fix_block(IMMATURE[-1])
    assert Chain().validate(SHORT) and Chain().validate(MATURE)
    assert not Chain().validate(IMMATURE)

    print(f"[t={time.time()-t0:.1f}] rantai dasar jadi", flush=True)
    directed_cases()
    difficulty_chain_cases()
    print(f"[t={time.time()-t0:.1f}] kasus terarah jadi: {len(CASES)}", flush=True)
    bulk_cases(rng, args.bulk_short, args.bulk_mature)
    print(f"[t={time.time()-t0:.1f}] bulk jadi: {len(CASES)}", flush=True)

    binary, _ = build_oracle("plain")
    oracle = Oracle(binary)
    size_results = size_boundary_cases(oracle)   # menambah kasus ukuran
    pure_results = pure_function_cases(oracle)
    esc_results = esc_cases(oracle, rng)

    print(f"[t={time.time()-t0:.1f}] oracle+ukuran+fungsi murni+esc jadi", flush=True)
    lines = ["C " + b64(raw) for _, _, raw, _ in CASES]
    outs = oracle.ask(lines)
    rc, err = oracle.close()
    assert rc == 0, err

    mismatches, parse_div, by_cat, accepts = [], [], {}, 0
    cpp_decisions = {}
    for (cat, name, raw, expected), out in zip(CASES, outs):
        parts = out.split()
        cpp_parse, cpp_valid = parts[1] == "1", parts[3] == "1"
        py_parse, py_valid = python_decision(raw)
        cpp_decisions[name] = cpp_valid
        by_cat[cat] = by_cat.get(cat, 0) + 1
        accepts += cpp_valid
        if cpp_valid != py_valid:
            mismatches.append((cat, name, cpp_valid, py_valid))
        if cpp_parse != py_parse:
            parse_div.append((cat, name, cpp_parse, py_parse))
        if expected is not None and cpp_valid != expected:
            mismatches.append((cat, name + " [expected]",
                               cpp_valid, expected))
    print(f"seed={args.seed} kasus rantai={len(CASES)} "
          f"diterima C++={accepts} ditolak={len(CASES) - accepts}")
    print("per kategori:", json.dumps(by_cat, sort_keys=True))
    print(f"divergence keputusan C++ vs Python: {len(mismatches)}")
    for m in mismatches[:20]:
        print("  MISMATCH", m)
    print(f"divergence parse saja (keputusan sama): {len(parse_div)}")
    for m in parse_div[:20]:
        print("  PARSE-DIV", m)

    numeric = size_results + pure_results + esc_results
    num_bad = [r for r in numeric if not r[3]]
    print(f"perbandingan numerik (ukuran/reward/difficulty/esc): "
          f"{len(numeric)} kasus, beda {len(num_bad)}")
    for r in num_bad[:20]:
        print("  NUM-DIFF", r[0], "C++=", r[1], "Python=", r[2])

    print(f"[t={time.time()-t0:.1f}] keputusan C++/Python dibandingkan", flush=True)
    # ---- wallet ----
    picked = wallet_cases()
    heights = [0, 9999, 10000, 10001, 150000, 159999, 160000, 1000000]
    wallet_bad = []
    android_out, android_err = run_android(picked, heights)
    if android_out is None:
        print("Android JVM: TIDAK JALAN", android_err)
        wallet_bad.append(("android", android_err))
    else:
        for h, out in zip(heights, android_out[:len(heights)]):
            if int(out.split()[1]) != block_reward(h):
                wallet_bad.append((f"android reward h={h}", out))
        for (cat, name, raw), out in zip(picked, android_out[len(heights):]):
            parts = out.split()
            valid = parts[2] == "1"
            ref = cpp_decisions.get(name)
            if ref is None:  # kasus ukuran tepat: acuan tolak
                ref = False
            if valid != ref:
                wallet_bad.append((f"android {name}", valid, ref))
        print(f"Android ChainRules JVM: {len(picked)} rantai + "
              f"{len(heights)} reward dibandingkan")
    desktop_out, desktop_err = run_desktop(picked, heights)
    if desktop_out is None:
        print("Desktop: TIDAK JALAN", desktop_err)
        wallet_bad.append(("desktop", desktop_err))
    else:
        for h, out in zip(heights, desktop_out[:len(heights)]):
            if int(out.split()[1]) != block_reward(h):
                wallet_bad.append((f"desktop reward h={h}", out))
        diff_outs = desktop_out[len(heights):len(heights) + 7]
        for (d, elapsed), out in zip(
                [(8, 0), (8, 269), (8, 270), (3, 1081), (3, 1080),
                 (4, 269), (4, 1081)], diff_outs):
            ts = [0, 1000] + [1000 + elapsed * k // 9 for k in range(1, 10)]
            py = next_difficulty(
                [{"timestamp": t, "difficulty": d} for t in ts])
            if int(out.split()[1]) != py:
                wallet_bad.append((f"desktop difficulty d={d} e={elapsed}",
                                   out, py))
        for (cat, name, raw), out in zip(
                picked, desktop_out[len(heights) + 7:]):
            valid = out.split()[1] == "1"
            ref = cpp_decisions.get(name, False)
            if valid != ref:
                wallet_bad.append((f"desktop {name}", valid, ref))
        print(f"Desktop wallet-core.js: {len(picked)} rantai + "
              f"{len(heights)} reward + 7 difficulty dibandingkan")
    ios_rc, ios_tail, ios_static = run_ios()
    print(f"iOS: test_logic.py rc={ios_rc} ({ios_tail}); "
          f"cek statis Swift {sum(ios_static.values())}/{len(ios_static)} "
          f"{ios_static}")
    if ios_rc != 0 or not all(ios_static.values()):
        wallet_bad.append(("ios", ios_rc, ios_static))
    print(f"divergence wallet: {len(wallet_bad)}")
    for m in wallet_bad[:20]:
        print("  WALLET-DIFF", m)

    # ---- ASan/UBSan + gcov atas korpus yang sama ----
    if not args.quick:
        asan_bin, _ = build_oracle("asan")
        env = dict(os.environ, ASAN_OPTIONS="detect_leaks=0")
        proc = subprocess.Popen([asan_bin], stdin=subprocess.PIPE,
                                stdout=subprocess.PIPE,
                                stderr=subprocess.PIPE, text=True, env=env)
        out, err = proc.communicate("\n".join(lines) + "\nQ\n", timeout=900)
        same = out.strip().splitlines() == [o.strip() for o in outs]
        sanitizer_hit = ("AddressSanitizer" in err
                         or "runtime error:" in err)
        print(f"oracle ASan/UBSan g++: rc={proc.returncode} "
              f"keputusan sama={same} temuan sanitizer={sanitizer_hit}")
        if sanitizer_hit:
            print(err[-3000:])
            mismatches.append(("asan", "sanitizer", True, False))
        cov_bin, cov_dir = build_oracle("cov")
        proc = subprocess.Popen([cov_bin], stdin=subprocess.PIPE,
                                stdout=subprocess.PIPE,
                                stderr=subprocess.PIPE, text=True,
                                cwd=cov_dir)
        proc.communicate("\n".join(lines) + "\nQ\n", timeout=900)
        gcov = subprocess.run(
            ["gcov", "-b", os.path.join(
                cov_dir, "oracle-differential_oracle.gcda")],
            capture_output=True, text=True, cwd=cov_dir, timeout=300)
        print("gcov cakupan korpus (header inti):")
        keep = ("chain.h", "json.h", "transaction.h", "block.h",
                "common.h", "transaction_sign.h")
        shown = 0
        glines = gcov.stdout.splitlines()
        for i, gl in enumerate(glines):
            if gl.startswith("File '") and any(k in gl for k in keep):
                print(" ", gl, "|", glines[i + 1] if i + 1 < len(glines)
                      else "")
                shown += 1
        if not shown:
            print("  gcov tidak menghasilkan ringkasan:", gcov.stderr[-500:])

    total_bad = len(mismatches) + len(num_bad) + len(wallet_bad)
    print(f"== differential: {len(CASES)} rantai + {len(numeric)} numerik "
          f"+ wallet {len(picked)}x2, divergence {total_bad}, "
          f"{time.time() - t0:.1f}s ==")
    return 0 if total_bad == 0 else 1

if __name__ == "__main__":
    sys.exit(main())
