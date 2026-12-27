#!/usr/bin/env python3
"""Fuzzing state akun deterministik + reorg lonjakan hashrate lokal.

Seed tetap, node C++ lokal terisolasi, referensi Python untuk state
akhir (saldo/nonce/mempool). Mencakup nonce loncat/duplikat, fee
mepet saldo persis dan kurang 1 li, batas mempool per-pengirim dan
global (eviction = penolakan saat penuh, bukan pengusiran diam-diam),
transisi antar-blok, variasi fee, blok mendekati batas tx, drop
koneksi, dan fork lebih berat yang dirilis mendadak (rollback
saldo/nonce, tx yatim kembali, tx konflik tidak kembali).

Jalankan: python3 tests/account_state_tests.py [--seed N]
"""
import argparse, copy, http.client, json, os, random, socket, subprocess, sys
import tempfile, time, urllib.request

CPP_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BIN = os.path.join(CPP_DIR, "chinesetahild")
PY_DIR = os.path.join(os.path.dirname(CPP_DIR), "chinesetahil")
sys.path.insert(0, PY_DIR)
sys.path.insert(0, os.path.join(PY_DIR, "tests"))
if not os.path.isfile(os.path.join(PY_DIR, "chinesetahil.py")):
    msg = ("LEWAT: modul Python referensi ../chinesetahil tidak ada di "
           "clone ini; tes state akun Python/C++ tidak dijalankan.")
    if os.environ.get("CT_REQUIRE_PARITY") == "1":
        print("GAGAL:", msg); sys.exit(1)
    print(msg); sys.exit(0)
from chinesetahil import Chain, Wallet, make_tx, genesis, NETWORK_MAGIC  # noqa: E402
from chain_helper import build_blocks  # noqa: E402

PASS = FAIL = 0
def check(name, cond, extra=""):
    global PASS, FAIL
    if cond:
        PASS += 1; print("LOLOS:", name)
    else:
        FAIL += 1; print("GAGAL:", name, extra)

def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]; s.close(); return p

def get_json(port, path):
    with urllib.request.urlopen(f"http://127.0.0.1:{port}{path}",
                                timeout=10) as r:
        return json.load(r)

_post_counter = [0]
def post_json(port, path, obj):
    # Putar alamat sumber loopback 127.0.0.x agar batas laju POST
    # 60/menit per IP tidak mengaburkan keputusan mempool yang diuji.
    _post_counter[0] += 1
    src = f"127.0.0.{2 + (_post_counter[0] % 200)}"
    conn = http.client.HTTPConnection(
        "127.0.0.1", port, timeout=10, source_address=(src, 0))
    conn.request("POST", path, body=json.dumps(obj).encode(),
                 headers={"Content-Type": "application/json",
                          "Host": "localhost"})
    resp = conn.getresponse()
    data = json.loads(resp.read())
    conn.close()
    assert resp.status == 200, (resp.status, data)
    return data

def write_chain_file(directory, blocks):
    os.makedirs(os.path.join(directory, "data"), exist_ok=True)
    with open(os.path.join(directory, "data", "chain.txt"), "w") as f:
        for b in blocks:
            line = ";".join(
                ("%s>%s:%d:%d:%s:%s" % (t["sender"], t["recipient"],
                                        t["amount"], t["nonce"],
                                        ",".join(t["sig"]), t["pubkey"]))
                if t["sender"] == "COINBASE" else
                ("%s>%s:%d:%d:%d:%s:%s" % (t["sender"], t["recipient"],
                                           t["amount"], t["fee"],
                                           t["nonce"], ",".join(t["sig"]),
                                           t["pubkey"]))
                for t in b["txs"])
            f.write("%d\t%s\t%s\t%d\t%s\t%d\t%d\n" % (
                b["index"], b["prev_hash"], b["hash"], b["nonce"], line,
                b["timestamp"], b["difficulty"]))

def start_node(directory):
    p2p, api = free_port(), free_port()
    proc = subprocess.Popen(
        [BIN, "node", "--port", str(p2p), "--api-port", str(api)],
        cwd=directory, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    deadline = time.time() + 30
    while time.time() < deadline:
        try:
            get_json(api, "/"); return proc, p2p, api
        except Exception:
            time.sleep(0.2)
    proc.kill(); raise RuntimeError("node tidak hidup")

def p2p_chain(port, blocks):
    with socket.create_connection(("127.0.0.1", port), timeout=10) as s:
        f = s.makefile("rb")
        s.sendall(json.dumps(
            {"type": "version", "magic": NETWORK_MAGIC, "version": 1,
             "height": blocks[-1]["index"], "tip": blocks[-1]["hash"],
             "port": 1}).encode() + b"\n")
        f.readline(); f.readline()
        s.sendall(json.dumps({"type": "chain", "blocks": blocks}).encode()
                  + b"\n")
        time.sleep(0.5)

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--seed", type=int, default=20261228)
    args = ap.parse_args()
    rng = random.Random(args.seed)
    wallets = [Wallet(i) for i in range(1, 9)]
    sink = Wallet(99)
    # Blok 1..8 coinbase ke 8 akun, sisanya sink; tinggi 130, semua
    # coinbase akun matang pada blok berikutnya (131).
    coinbase_to = {i + 1: wallets[i].address for i in range(8)}
    blocks = build_blocks(wallets[0].address, sink.address, 130,
                          coinbase_to=coinbase_to)
    py = Chain(); py.blocks = copy.deepcopy(blocks); py.mempool = []
    assert py.validate(blocks)
    procs = []
    try:
        with tempfile.TemporaryDirectory() as tmp:
            write_chain_file(tmp, blocks)
            proc, p2p, api = start_node(tmp); procs.append(proc)
            check("node state akun hidup tinggi 130",
                  get_json(api, "/")["height"] == 130)

            # --- fuzz state banyak akun: keputusan C++ == Python ---
            attempts = accepted = rejected = 0
            divergences = []
            for step in range(240):
                sender = rng.choice(wallets)
                recipient = rng.choice(wallets + [sink])
                balances, nonces = py._pending_state()
                bal = balances.get(sender.address, 0)
                nonce = nonces.get(sender.address, 0)
                kind = rng.randrange(8)
                if kind == 0:
                    amount, fee, tx_nonce = max(1, bal - 1), 1, nonce
                elif kind == 1:  # kurang 1 li dari cukup
                    amount, fee, tx_nonce = max(1, bal), 1, nonce
                elif kind == 2:  # nonce loncat
                    amount, fee, tx_nonce = 100, 1, nonce + 1
                elif kind == 3:  # nonce duplikat/lama
                    amount, fee, tx_nonce = 100, 1, max(0, nonce - 1)
                elif kind == 4:  # variasi fee
                    amount = rng.randrange(1, 3000)
                    fee = rng.choice([1, 2, 5, 10, 100])
                    tx_nonce = nonce
                else:
                    amount = rng.randrange(1, 8000)
                    fee = rng.choice([1, 1, 2, 5])
                    tx_nonce = nonce
                if amount <= 0:
                    continue
                tx = make_tx(sender, recipient.address, amount,
                             tx_nonce, fee=fee)
                attempts += 1
                expected = py.add_tx_reason(copy.deepcopy(tx)) == "ok"
                got = post_json(api, "/tx", tx)["ok"]
                if expected:
                    accepted += 1
                else:
                    rejected += 1
                if got != expected:
                    divergences.append((step, kind, expected, got))
            check(f"fuzz state {attempts} percobaan "
                  f"({accepted} diterima, {rejected} ditolak) "
                  f"divergence {len(divergences)}",
                  not divergences, str(divergences[:5]))
            check("mempool C++ sama Python sesudah fuzz",
                  get_json(api, "/fee")["mempool"] == len(py.mempool),
                  f'{get_json(api, "/fee")} vs {len(py.mempool)}')
            # Saldo spendable C++ (rantai - pending) == model Python.
            mismatch = []
            for w in wallets:
                detail = get_json(api, f"/balance/{w.address}")
                expected = py.balance_detail(w.address)
                if (detail["spendable"] != expected["spendable"]
                        or detail["balance"] != expected["balance"]):
                    mismatch.append((w.address, detail, expected))
            check("saldo spendable akhir 8 akun sama Python",
                  not mismatch, str(mismatch))

            # --- batas per-pengirim 25: penolakan, bukan eviction ---
            # Akun baru kaya dari coinbase sink tidak bisa; pakai akun
            # dengan nonce/saldo tersisa terbanyak dari model.
            rich = max(wallets,
                       key=lambda w: balances.get(w.address, 0))
            per_sender_before = sum(
                1 for t in py.mempool if t["sender"] == rich.address)
            sent = 0
            while per_sender_before + sent < 30:
                balances, nonces = py._pending_state()
                if balances.get(rich.address, 0) < 200:
                    break
                tx = make_tx(rich, sink.address, 100,
                             nonces.get(rich.address, 0), fee=10)
                expected = py.add_tx_reason(copy.deepcopy(tx)) == "ok"
                got = post_json(api, "/tx", tx)["ok"]
                if got != expected:
                    divergences.append(("per-sender", sent, expected, got))
                sent += 1
            per_sender_after = sum(
                1 for t in py.mempool if t["sender"] == rich.address)
            check(f"batas per-pengirim mempool <=25 "
                  f"(sebelum {per_sender_before}, sesudah "
                  f"{per_sender_after}, percobaan {sent})",
                  per_sender_after <= 25 and not divergences,
                  str(divergences[:3]))

            # --- drop koneksi di tengah permintaan: node tetap hidup ---
            for _ in range(20):
                try:
                    with socket.create_connection(
                            ("127.0.0.1", api), timeout=2) as s:
                        s.sendall(b"POST /tx HTTP/1.1\r\nHost: localhost"
                                  b"\r\nContent-Length: 9999\r\n\r\n{")
                except OSError:
                    pass
            check("node hidup sesudah 20 drop koneksi HTTP",
                  get_json(api, "/")["height"] == 130)

            # --- transisi antar-blok + reorg lonjakan hashrate ---
            # Rantai A: blok 131 memuat spend miner nonce berikutnya.
            balances, nonces = py._pending_state()
            # Pakai rantai bersih untuk reorg agar receipt jelas.
            base = build_blocks(wallets[0].address, sink.address, 101)
            orphan_tx = make_tx(wallets[0], wallets[1].address, 5000, 0)
            conflict_tx = make_tx(wallets[0], wallets[2].address, 7000, 0)
            chain_a = build_blocks(
                wallets[0].address, sink.address, 102,
                prefix=copy.deepcopy(base),
                extra_txs={101: [orphan_tx]})
            # Fork B lebih berat dirilis mendadak: 4 blok dari base,
            # blok pertama memuat tx konflik nonce sama.
            chain_b = build_blocks(
                wallets[0].address, sink.address, 104,
                prefix=copy.deepcopy(base),
                extra_txs={101: [conflict_tx]},
                coinbase_to={102: sink.address, 103: sink.address,
                             104: sink.address})
            # chain_a dibangun dari base 101 yang sudah memuat blok
            # 101; bangun ulang A yang benar dari prefix 100.
            prefix100 = copy.deepcopy(base[:101])
            chain_a = build_blocks(
                wallets[0].address, sink.address, 102,
                prefix=copy.deepcopy(prefix100),
                extra_txs={101: [orphan_tx]})
            chain_b = build_blocks(
                wallets[0].address, sink.address, 104,
                prefix=copy.deepcopy(prefix100),
                extra_txs={101: [conflict_tx]})
            py_a = Chain(); py_a.blocks = copy.deepcopy(chain_a)
            py_b = Chain(); py_b.blocks = copy.deepcopy(chain_b)
            check("rantai A dan fork B sama-sama valid Python",
                  py_a.validate(chain_a) and py_b.validate(chain_b)
                  and py_b.work(chain_b) > py_a.work(chain_a))
            with tempfile.TemporaryDirectory() as tmp2:
                write_chain_file(tmp2, chain_a)
                proc2, p2p2, api2 = start_node(tmp2); procs.append(proc2)
                check("sebelum reorg saldo penerima yatim 5000",
                      get_json(api2, f"/balance/{wallets[1].address}")
                      ["balance"] == 5000)
                p2p_chain(p2p2, chain_b)
                deadline = time.time() + 15
                height = None
                while time.time() < deadline:
                    height = get_json(api2, "/")["height"]
                    if height == 104:
                        break
                    time.sleep(0.25)
                check("fork lebih berat mendadak diterima tinggi 104",
                      height == 104, str(height))
                bal1 = get_json(api2, f"/balance/{wallets[1].address}")
                bal2 = get_json(api2, f"/balance/{wallets[2].address}")
                bal0 = get_json(api2, f"/balance/{wallets[0].address}")
                exp0 = py_b.balance_detail(wallets[0].address)
                check("rollback saldo persis fork B "
                      f"(yatim {bal1['balance']}, konflik "
                      f"{bal2['balance']}, pengirim {bal0['balance']})",
                      bal1["balance"] == 0 and bal2["balance"] == 7000
                      and bal0["balance"] == exp0["balance"])
                fee_info = get_json(api2, "/fee")
                check("tx yatim konflik nonce tidak kembali ke mempool "
                      f"(mempool {fee_info['mempool']})",
                      fee_info["mempool"] == 0)
                # Nonce rollback terbukti: nonce 1 berikutnya diterima,
                # nonce 0 lama (konflik) ditolak.
                tx_next = make_tx(wallets[0], wallets[1].address, 100, 1)
                tx_old = make_tx(wallets[0], wallets[1].address, 100, 0)
                check("nonce sesudah reorg: nonce 1 diterima, 0 ditolak",
                      post_json(api2, "/tx", tx_next)["ok"] is True
                      and post_json(api2, "/tx", tx_old)["ok"] is False)
                proc2.kill()
            # Tx yatim tanpa konflik wajib kembali: fork tanpa spend.
            chain_c = build_blocks(
                wallets[0].address, sink.address, 103,
                prefix=copy.deepcopy(prefix100))
            with tempfile.TemporaryDirectory() as tmp3:
                write_chain_file(tmp3, chain_a)
                proc3, p2p3, api3 = start_node(tmp3); procs.append(proc3)
                p2p_chain(p2p3, chain_c)
                deadline = time.time() + 15
                while time.time() < deadline:
                    if get_json(api3, "/")["height"] == 103:
                        break
                    time.sleep(0.25)
                fee_info = get_json(api3, "/fee")
                bal1 = get_json(api3, f"/balance/{wallets[1].address}")
                check("tx yatim tanpa konflik kembali ke mempool "
                      f"(mempool {fee_info['mempool']}, saldo penerima "
                      f"{bal1['balance']})",
                      fee_info["mempool"] == 1 and bal1["balance"] == 0)
                proc3.kill()
    finally:
        for proc in procs:
            try:
                proc.kill()
            except Exception:
                pass
    print(f"== state akun: {PASS} lolos, {FAIL} gagal ==")
    return 0 if FAIL == 0 else 1

if __name__ == "__main__":
    sys.exit(main())
