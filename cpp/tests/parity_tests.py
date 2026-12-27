#!/usr/bin/env python3
"""Tes paritas Python <-> C++ ChineseTahil (lokal, tanpa jaringan hidup).

- Rantai 520 blok dibangun implementasi Python, divalidasi Python, lalu
  disinkronkan node C++ lewat P2P get_blocks per-batch: tinggi, hash tip,
  saldo total/matang/belum matang wajib sama persis.
- Maturity batas persis: spend coinbase blok 1 di blok 100 (H+99) ditolak
  C++, di blok 101 (H+100) diterima.
- Reorg lewat P2P: rollback saldo + nonce bisa dipakai lagi.
- Payload P2P/API rusak: garbage, tipe asing, sig rusak, orphan, overflow.
Jalankan lewat tests/run_tests.sh (binary harus sudah ter-build).
"""
import copy, json, os, socket, subprocess, sys, tempfile, time, urllib.request

CPP_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BIN = os.path.join(CPP_DIR, "chinesetahild")
PY_DIR = os.path.join(os.path.dirname(CPP_DIR), "chinesetahil")
sys.path.insert(0, PY_DIR)
sys.path.insert(0, os.path.join(PY_DIR, "tests"))
# Modul Python referensi TIDAK disertakan di repo publik (keputusan
# pemilik: node utama C++ murni; berkas Python lama tidak dikembalikan).
# Di clone publik suite ini dilewati dengan pesan jelas, bukan gagal
# palsu; tetapkan CT_REQUIRE_PARITY=1 untuk mewajibkannya (CI internal
# yang menyediakan direktori ../chinesetahil).
if not os.path.isfile(os.path.join(PY_DIR, "chinesetahil.py")):
    msg = ("LEWAT: modul Python referensi ../chinesetahil tidak ada di "
           "clone ini; tes paritas Python/C++ tidak dijalankan. "
           "Sediakan direktori chinesetahil di samping cpp untuk "
           "menjalankannya.")
    if os.environ.get("CT_REQUIRE_PARITY") == "1":
        print("GAGAL:", msg); sys.exit(1)
    print(msg); sys.exit(0)
from chinesetahil import Chain, Node, Wallet, make_tx, genesis, NETWORK_MAGIC  # noqa: E402
from chain_helper import build_blocks  # noqa: E402

PASS = FAIL = 0
def check(name, cond):
    global PASS, FAIL
    if cond:
        print("LOLOS:", name); PASS += 1
    else:
        print("GAGAL:", name); FAIL += 1

def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]; s.close(); return p

def get_json(port, path):
    with urllib.request.urlopen(f"http://127.0.0.1:{port}{path}", timeout=5) as r:
        return json.load(r)

def post_json(port, path, obj):
    req = urllib.request.Request(
        f"http://127.0.0.1:{port}{path}", data=json.dumps(obj).encode(),
        headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=5) as r:
        return json.load(r)

def wait_height(api_port, height, timeout=30):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        try:
            last = get_json(api_port, "/")
            if last["height"] == height:
                return last
        except Exception:
            pass
        time.sleep(0.25)
    raise AssertionError(f"tinggi tidak sampai {height}: {last}")

def p2p_send(port, msgs, read_reply=False):
    """Handshake sah lalu kirim pesan; kembalikan balasan terakhir bila diminta."""
    with socket.create_connection(("127.0.0.1", port), timeout=5) as s:
        f = s.makefile("rb")
        s.sendall(json.dumps({"type": "version", "magic": NETWORK_MAGIC,
                              "version": 1, "height": 0,
                              "tip": genesis()["hash"], "port": 1}).encode() + b"\n")
        ver = json.loads(f.readline()); ack = json.loads(f.readline())
        assert ver["magic"] == NETWORK_MAGIC and ack["type"] == "verack", (ver, ack)
        reply = None
        for m in msgs:
            s.sendall((m if isinstance(m, bytes)
                       else json.dumps(m).encode()) + b"\n")
            if read_reply:
                reply = json.loads(f.readline())
        return reply

def main():
    miner, sink, recv = Wallet(1), Wallet(99), Wallet(2)
    spend = make_tx(miner, recv.address, 5000, 0)

    # ---- rantai 520 blok Python -> sinkron C++ per-batch ----
    blocks = build_blocks(miner.address, sink.address, 520,
                          extra_txs={101: [spend]})
    py_chain = Chain(); py_chain.blocks = copy.deepcopy(blocks)
    check("Python: rantai 520 valid", py_chain.validate(blocks))
    check("Python: genesis sama", blocks[0] == genesis())
    expected_detail = py_chain.balance_detail(miner.address)

    procs, nodes = [], []
    try:
        with tempfile.TemporaryDirectory() as tmp:
            py_node = Node(py_chain, free_port(), host="127.0.0.1")
            py_node.start(); nodes.append(py_node); time.sleep(0.2)
            cpp_dir = os.path.join(tmp, "cpp"); os.makedirs(cpp_dir)
            p2p_port, api_port = free_port(), free_port()
            procs.append(subprocess.Popen(
                [BIN, "node", "--port", str(p2p_port), "--api-port", str(api_port),
                 "--peer", f"127.0.0.1:{py_node.port}"],
                cwd=cpp_dir, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL))
            wait_height(api_port, 520)
            cpp_chain = get_json(api_port, "/chain")
            check("paritas 520: tinggi + hash tip sama",
                  cpp_chain["height"] == 520
                  and cpp_chain["blocks"][-1]["hash"] == blocks[-1]["hash"]
                  and cpp_chain["blocks"][0] == blocks[0])
            detail = get_json(api_port, f"/balance/{miner.address}")
            check("paritas 520: saldo miner sama persis",
                  all(detail[k] == expected_detail[k] for k in
                      ("balance", "spendable", "immature", "maturity_blocks", "height")))
            check("paritas 520: saldo sink + penerima sama",
                  get_json(api_port, f"/balance/{sink.address}")["balance"]
                  == py_chain.balance(sink.address)
                  and get_json(api_port, f"/balance/{recv.address}")["balance"] == 5000)

            # ---- overflow/negatif/nol/replay lewat API ----
            for name, amount in [("nol", 0), ("negatif", -1000),
                                 ("overflow suplai", 1_000_000_001),
                                 ("overflow int64", 9223372036854775807)]:
                tx = make_tx(miner, recv.address, 1000, 1)
                tx["amount"] = amount
                check(f"API tx amount {name} ditolak",
                      post_json(api_port, "/tx", tx)["ok"] is False)
            check("API replay tx terkonfirmasi ditolak",
                  post_json(api_port, "/tx", spend)["ok"] is False)

            # ---- payload P2P rusak ----
            reply = p2p_send(p2p_port, [{"type": "get_blocks", "from": 518, "count": 200}],
                             read_reply=True)
            check("P2P get_blocks batch ujung",
                  reply["type"] == "blocks" and len(reply["blocks"]) == 3
                  and reply["blocks"][-1]["hash"] == blocks[-1]["hash"])
            # sig rusak: tx sah nonce/saldo tapi sig diganti -> ditolak + strike
            bad_sig = make_tx(miner, recv.address, 1000, 1)
            bad_sig["sig"] = ["00" * 32, bad_sig["sig"][1]]
            p2p_send(p2p_port, [{"type": "tx", "tx": bad_sig}])
            time.sleep(0.3)
            check("P2P sig rusak tidak masuk mempool",
                  get_json(api_port, f"/balance/{miner.address}")["spendable"]
                  == expected_detail["spendable"])
            for name, payload in [
                    ("garbage bukan JSON", b"\x00\xff bukan json"),
                    ("tipe asing", {"type": "admin_mine"}),
                    ("get_blocks count raksasa",
                     {"type": "get_blocks", "from": 0, "count": 999999}),
                    ("get_blocks from negatif",
                     {"type": "get_blocks", "from": -1, "count": 10}),
                    ("duplicate key", b'{"type":"ping","type":"get_chain"}'),
                    ("float", b'{"type":"tx","tx":{"amount":1.5}}')]:
                try:
                    p2p_send(p2p_port, [payload])
                    time.sleep(0.2)
                    alive = get_json(api_port, "/")["height"] == 520
                except Exception:
                    alive = get_json(api_port, "/")["height"] == 520
                check(f"P2P payload {name} ditolak, node hidup", alive)
            # sesudah >=3 strike IP kena ban sementara: handshake sah pun ditolak
            try:
                p2p_send(p2p_port, [{"type": "ping"}], read_reply=True)
                banned = False
            except Exception:
                banned = True
            check("peer nakal kena ban sesudah 3 strike", banned)

        # ---- maturity H+99 ditolak / H+100 diterima (rantai file C++) ----
        for height, want_valid in [(100, False), (101, True)]:
            chain_h = build_blocks(miner.address, sink.address, height,
                                   extra_txs={height: [spend]})
            check(f"Python maturity blok {height} valid={want_valid}",
                  Chain().validate(chain_h) == want_valid)
            with tempfile.TemporaryDirectory() as tmp:
                os.makedirs(os.path.join(tmp, "data"))
                with open(os.path.join(tmp, "data", "chain.txt"), "w") as f:
                    for b in chain_h:
                        line = ";".join(
                            ("%s>%s:%d:%d:%s:%s" % (
                                t["sender"], t["recipient"], t["amount"], t["nonce"],
                                ",".join(t["sig"]), t["pubkey"]))
                            if t["sender"] == "COINBASE" else
                            ("%s>%s:%d:%d:%d:%s:%s" % (
                                t["sender"], t["recipient"], t["amount"], t["fee"],
                                t["nonce"], ",".join(t["sig"]), t["pubkey"]))
                            for t in b["txs"])
                        f.write("%d\t%s\t%s\t%d\t%s\t%d\t%d\n" % (
                            b["index"], b["prev_hash"], b["hash"], b["nonce"],
                            line, b["timestamp"], b["difficulty"]))
                r = subprocess.run([BIN, "explorer"], cwd=tmp,
                                   capture_output=True, text=True, timeout=30)
                check(f"C++ maturity blok {height} valid={want_valid}",
                      (r.returncode == 0) == want_valid
                      and ("Valid: ya" in r.stdout) == want_valid)

        # ---- reorg lewat P2P: rollback saldo + nonce ----
        chain_a = build_blocks(miner.address, sink.address, 101,
                               extra_txs={101: [spend]})
        chain_b = build_blocks(miner.address, sink.address, 103)
        with tempfile.TemporaryDirectory() as tmp:
            p2p_port, api_port = free_port(), free_port()
            procs.append(subprocess.Popen(
                [BIN, "node", "--port", str(p2p_port), "--api-port", str(api_port)],
                cwd=tmp, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL))
            wait_height(api_port, 0)
            p2p_send(p2p_port, [{"type": "chain", "blocks": chain_a}])
            wait_height(api_port, 101)
            check("reorg: sebelum, penerima 5 CT",
                  get_json(api_port, f"/balance/{recv.address}")["balance"] == 5000)
            p2p_send(p2p_port, [{"type": "chain", "blocks": chain_b}])
            wait_height(api_port, 103)
            check("reorg: saldo penerima rollback ke 0",
                  get_json(api_port, f"/balance/{recv.address}")["balance"] == 0)
            # tx yatim reorg kembali sendiri ke mempool (nonce rollback):
            # kirim ulang tx yang sama adalah duplikat, bukan diterima lagi
            check("reorg: tx yatim kembali ke mempool sendiri",
                  get_json(api_port, "/fee")["mempool"] == 1)
            check("reorg: kirim ulang tx yatim ditolak duplikat",
                  post_json(api_port, "/tx", spend)["ok"] is False)
            # orphan: blok 105 datang sebelum 104, lalu 104 memasang keduanya
            chain_c = build_blocks(miner.address, sink.address, 105)
            p2p_send(p2p_port, [{"type": "block", "block": chain_c[105]}])
            time.sleep(0.3)
            check("orphan disimpan, tinggi tetap 103",
                  get_json(api_port, "/")["height"] == 103)
            p2p_send(p2p_port, [{"type": "block", "block": chain_c[104]}])
            wait_height(api_port, 105)
            check("orphan terpasang sesudah induk datang",
                  get_json(api_port, "/chain")["blocks"][-1]["hash"]
                  == chain_c[105]["hash"])
    finally:
        for n in nodes:
            n.stop()
        for p in procs:
            p.terminate()
            try:
                p.wait(timeout=5)
            except Exception:
                p.kill()
    print(f"== paritas: {PASS} lolos, {FAIL} gagal ==")
    return 0 if FAIL == 0 else 1

if __name__ == "__main__":
    sys.exit(main())
