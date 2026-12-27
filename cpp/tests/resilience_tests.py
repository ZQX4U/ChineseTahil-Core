#!/usr/bin/env python3
"""Uji ketahanan ChineseTahil C++ lokal (rantai tes, bukan jaringan hidup).

Mencakup: simulasi 51%/selfish mining, fuzz validator/parser lewat
API+P2P, eclipse/sybil/slowloris, relay tiga node, node+miner+send
bersamaan, crash recovery (kill -9 + restart), stress konkurensi,
dan skala rantai 520 blok yang sudah ada di parity_tests.py.
"""
import copy, json, math, os, random, socket, subprocess, sys, tempfile
import threading, time, urllib.error, urllib.request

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
from chinesetahil import Chain, Wallet, make_tx, genesis, NETWORK_MAGIC  # noqa: E402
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
    while time.time() < deadline:
        try:
            if get_json(api_port, "/")["height"] == height:
                return True
        except Exception:
            pass
        time.sleep(0.25)
    return False

def write_chain_file(directory, blocks):
    os.makedirs(os.path.join(directory, "data"), exist_ok=True)
    with open(os.path.join(directory, "data", "chain.txt"), "w") as f:
        for b in blocks:
            line = ";".join(
                ("%s>%s:%d:%d:%s:%s" % (t["sender"], t["recipient"], t["amount"],
                                        t["nonce"], ",".join(t["sig"]), t["pubkey"]))
                if t["sender"] == "COINBASE" else
                ("%s>%s:%d:%d:%d:%s:%s" % (t["sender"], t["recipient"], t["amount"],
                                           t["fee"], t["nonce"],
                                           ",".join(t["sig"]), t["pubkey"]))
                for t in b["txs"])
            f.write("%d\t%s\t%s\t%d\t%s\t%d\t%d\n" % (
                b["index"], b["prev_hash"], b["hash"], b["nonce"], line,
                b["timestamp"], b["difficulty"]))

def start_node(directory, peer=None):
    p2p, api = free_port(), free_port()
    args = [BIN, "node", "--port", str(p2p), "--api-port", str(api)]
    if peer:
        args += ["--peer", peer]
    proc = subprocess.Popen(args, cwd=directory,
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return proc, p2p, api

def raw_http(port, req):
    with socket.create_connection(("127.0.0.1", port), timeout=5) as s:
        s.sendall(req); s.shutdown(socket.SHUT_WR)
        data = b""
        try:
            while True:
                chunk = s.recv(4096)
                if not chunk:
                    break
                data += chunk
        except Exception:
            pass
        return data

def handshake(port, claimed_port=1):
    s = socket.create_connection(("127.0.0.1", port), timeout=5)
    f = s.makefile("rb")
    s.sendall(json.dumps({"type": "version", "magic": NETWORK_MAGIC,
                          "version": 1, "height": 0, "tip": genesis()["hash"],
                          "port": claimed_port}).encode() + b"\n")
    ver = json.loads(f.readline()); ack = json.loads(f.readline())
    assert ver["magic"] == NETWORK_MAGIC and ack["type"] == "verack"
    return s, f

# ---------- simulasi 51% / selfish (model, bukan bukti konsensus) ----------
def attack_probability(q, confirmations):
    """Rumus whitepaper Bitcoin: peluang penyerang mengejar dari belakang."""
    p = 1 - q
    lam = confirmations * q / p
    total = 1.0
    for k in range(confirmations + 1):
        poisson = math.exp(-lam) * lam ** k / math.factorial(k)
        total -= poisson * (1 - (q / p) ** (confirmations - k))
    return total

def selfish_revenue(alpha, rounds=200000, seed=42):
    """Simulasi selfish mining gamma=0: state lead + balapan 0'."""
    rng = random.Random(seed)
    lead = 0
    race = False
    attacker = honest = 0
    for _ in range(rounds):
        attacker_finds = rng.random() < alpha
        if race:
            if attacker_finds:
                attacker += 2
            else:
                honest += 2
            race = False; lead = 0
        elif lead == 0:
            if attacker_finds:
                lead = 1
            else:
                honest += 1
        elif lead == 1:
            if attacker_finds:
                lead = 2
            else:
                race = True; lead = 0
        elif lead == 2:
            if attacker_finds:
                lead = 3
            else:
                attacker += 2; lead = 0
        else:  # lead >= 3: terbitkan satu blok tiap blok jujur
            if attacker_finds:
                lead += 1
            else:
                attacker += 1; lead -= 1
    return attacker / max(1, attacker + honest)

def simulations():
    p10 = attack_probability(0.10, 6)
    p30 = attack_probability(0.30, 6)
    p40 = attack_probability(0.40, 6)
    print(f"simulasi 51%: q=10% {p10:.4%}, q=30% {p30:.2%}, q=40% {p40:.2%} "
          f"membalik 6 konfirmasi")
    check("simulasi 51%: risiko naik tajam mendekati mayoritas",
          p10 < 0.01 < p30 < p40 and p40 > 0.3)
    check("simulasi 51%: konfirmasi lebih banyak menurunkan risiko",
          attack_probability(0.30, 12) < p30)
    rev30 = selfish_revenue(0.30)
    rev40 = selfish_revenue(0.40)
    print(f"simulasi selfish mining gamma=0: alpha=30% revenue {rev30:.2%}, "
          f"alpha=40% revenue {rev40:.2%}")
    check("simulasi selfish: di atas ambang ~1/3 revenue melebihi hashrate",
          rev40 > 0.40 and rev30 < rev40)

def main():
    simulations()
    miner, sink, recv = Wallet(1), Wallet(99), Wallet(2)
    spend = make_tx(miner, recv.address, 5000, 0)
    blocks101 = build_blocks(miner.address, sink.address, 101,
                             extra_txs={101: [spend]})
    procs = []
    try:
        with tempfile.TemporaryDirectory() as tmp:
            # ---- relay tiga node A -> B -> C ----
            dirs = {}
            nodes = {}
            for name in "ABC":
                d = os.path.join(tmp, name); os.makedirs(d)
                write_chain_file(d, blocks101)
                dirs[name] = d
            proc_a, p2p_a, api_a = start_node(dirs["A"]); procs.append(proc_a)
            assert wait_height(api_a, 101)
            proc_b, p2p_b, api_b = start_node(dirs["B"], f"127.0.0.1:{p2p_a}")
            procs.append(proc_b); assert wait_height(api_b, 101)
            proc_c, p2p_c, api_c = start_node(dirs["C"], f"127.0.0.1:{p2p_b}")
            procs.append(proc_c); assert wait_height(api_c, 101)
            tx = make_tx(miner, recv.address, 1000, 1)
            check("relay: tx masuk API node A",
                  post_json(api_a, "/tx", tx)["ok"] is True)
            relayed = False
            for _ in range(40):
                detail = get_json(api_c, f"/balance/{miner.address}")
                # spendable C berkurang amount+fee tx pending hasil relay
                if detail["spendable"] == 50000 - 5001 - 1001:
                    relayed = True; break
                time.sleep(0.25)
            check("relay: tx menyebar A->B->C", relayed)

            # ---- HTTP abuse + fitur API ----
            check("API query string diabaikan",
                  get_json(api_a, "/chain?x=1")["height"] == 101)
            check("API path asing 404",
                  b"404" in raw_http(api_a, b"GET /admin HTTP/1.1\r\nHost: localhost\r\n\r\n"))
            check("API PUT 405",
                  b"405" in raw_http(api_a, b"PUT /tx HTTP/1.1\r\nHost: localhost\r\n"
                                            b"Content-Length: 2\r\n\r\n{}"))
            check("API chunked ditolak 400",
                  b" 400 " in raw_http(api_a, b"POST /tx HTTP/1.1\r\nHost: localhost\r\n"
                                  b"Transfer-Encoding: chunked\r\n\r\n0\r\n\r\n"))
            check("API Content-Length ganda ditolak 400",
                  b" 400 " in raw_http(api_a, b"POST /tx HTTP/1.1\r\nHost: localhost\r\n"
                                  b"Content-Length: 2\r\nContent-Length: 2\r\n\r\n{}"))
            # paritas OWASP: header cacat 400, >32KB 431, CT wajib 415,
            # method asing 405 JSON + Allow tanpa pantulan
            for nama, req in [
                    ("obs-fold", b"GET / HTTP/1.1\r\nHost: localhost\r\n folded\r\n\r\n"),
                    ("tanpa colon", b"GET / HTTP/1.1\r\nHost: localhost\r\nBad\r\n\r\n"),
                    ("Host ganda", b"GET / HTTP/1.1\r\nHost: a\r\nHost: b\r\n\r\n"),
                    ("NUL", b"GET / HTTP/1.1\r\nHost: localhost\r\nX-A: a\x00b\r\n\r\n")]:
                check(f"API header cacat {nama} 400",
                      b" 400 " in raw_http(api_a, req))
            check("API header >32KB 431",
                  b" 431 " in raw_http(api_a, b"GET / HTTP/1.1\r\nHost: localhost\r\nX: "
                                       + b"A" * 40000 + b"\r\n\r\n"))
            check("API POST /tx tanpa Content-Type 415",
                  b" 415 " in raw_http(api_a, b"POST /tx HTTP/1.1\r\nHost: localhost\r\n"
                                       b"Content-Length: 2\r\n\r\n{}"))
            check("API POST /block Content-Type salah 415",
                  b" 415 " in raw_http(api_a, b"POST /block HTTP/1.1\r\nHost: localhost\r\n"
                                       b"Content-Type: text/plain\r\n"
                                       b"Content-Length: 2\r\n\r\n{}"))
            r405 = raw_http(api_a, b"FOOBAR /tx HTTP/1.1\r\nHost: localhost\r\n\r\n")
            check("API method asing 405 JSON + Allow tanpa pantulan",
                  b" 405 " in r405 and b"Allow: GET, POST, OPTIONS, HEAD" in r405
                  and b'"ok": false' in r405 and b"FOOBAR" not in r405)
            mixed = json.dumps({"type": "x"}).encode()
            resp = raw_http(api_a, b"POST /tx HTTP/1.1\r\nHost: localhost\r\n"
                                   b"CoNtEnT-LeNgTh: " + str(len(mixed)).encode()
                                   + b"\r\n\r\n" + mixed)
            check("API Content-Length mixed-case dibaca", b'"ok": false' in resp)
            check("API JSON mentah tanpa HTTP ditolak 400",
                  b" 400 " in raw_http(api_a, b'{"type":"get_chain"}\r\n\r\n'))
            check("API balance alamat invalid 400",
                  b"400" in raw_http(api_a, b"GET /balance/bukanalamat HTTP/1.1\r\n"
                                            b"Host: localhost\r\n\r\n"))

            # ---- fuzz API/P2P deterministik ----
            rng = random.Random(1234)
            base_tx = json.dumps(make_tx(miner, recv.address, 1, 2)).encode()
            for _ in range(120):
                payload = bytearray(base_tx)
                for _ in range(rng.randint(1, 8)):
                    payload[rng.randrange(len(payload))] = rng.randrange(256)
                raw_http(api_a, b"POST /tx HTTP/1.1\r\nHost: localhost\r\nContent-Length: "
                         + str(len(payload)).encode() + b"\r\n\r\n" + bytes(payload))
            check("fuzz API 120 mutasi tx: node hidup tinggi tetap",
                  get_json(api_a, "/")["height"] == 101)
            # P2P fuzz di node C (ban IP lokal tidak mengganggu API)
            for _ in range(30):
                try:
                    s, f = handshake(p2p_c)
                    s.sendall(bytes(rng.randrange(256) for _ in range(200)) + b"\n")
                    s.close()
                except Exception:
                    pass
            check("fuzz P2P 30 payload acak: API node C hidup",
                  get_json(api_c, "/")["height"] == 101)

            # ---- slowloris: koneksi lambat tidak memblokir yang lain ----
            slow = socket.create_connection(("127.0.0.1", api_a), timeout=5)
            slow.sendall(b"GET / HTTP/1.1\r\nHost: localhost")  # header tidak selesai
            try:
                check("slowloris HTTP: permintaan lain tetap dilayani",
                      get_json(api_a, "/")["height"] == 101)
            finally:
                slow.close()
            # ---- sybil koneksi: maks 4 koneksi P2P per IP ----
            held = []
            try:
                for _ in range(4):
                    s, f = handshake(p2p_b)
                    held.append(s)
                fifth_ok = True
                try:
                    s5, f5 = handshake(p2p_b)
                    held.append(s5)
                except Exception:
                    fifth_ok = False
                check("sybil: koneksi P2P ke-5 dari IP sama ditolak", not fifth_ok)
            finally:
                for s in held:
                    s.close()

            # ---- stress konkurensi API ----
            errors = []
            def hammer():
                try:
                    for _ in range(20):
                        get_json(api_a, "/")
                except Exception as e:  # noqa: BLE001
                    errors.append(e)
            threads = [threading.Thread(target=hammer) for _ in range(10)]
            for t in threads:
                t.start()
            for t in threads:
                t.join()
            check("stress 10 thread x20 GET tanpa error fatal",
                  get_json(api_a, "/")["height"] == 101)

            # ---- crash recovery: kill -9 node, restart, rantai+mempool utuh ----
            proc_a.kill(); proc_a.wait(timeout=5)
            proc_a2, p2p_a2, api_a2 = start_node(dirs["A"]); procs.append(proc_a2)
            check("crash recovery node: tinggi pulih sesudah kill -9",
                  wait_height(api_a2, 101))
            check("crash recovery node: mempool tx pulih dari file",
                  get_json(api_a2, f"/balance/{miner.address}")["spendable"]
                  == 50000 - 5001 - 1001)
            # sisa file tmp crash tidak merusak rantai
            with open(os.path.join(dirs["A"], "data", "chain.txt.tmp.999"), "w") as f:
                f.write("sisa crash")
            check("sisa tmp crash diabaikan",
                  get_json(api_a2, "/")["height"] == 101)
            # ---- 51% aktual: fork penyerang lebih berat membalik spend ----
            competing = make_tx(miner, sink.address, 5000, 0)
            fork = build_blocks(miner.address, sink.address, 103,
                                extra_txs={101: [competing]})
            s51, f51 = handshake(p2p_a2)
            s51.sendall(json.dumps({"type": "chain", "blocks": fork}).encode() + b"\n")
            s51.close()
            check("51% fork lebih berat diterima (reorg)",
                  wait_height(api_a2, 103))
            check("51% spend terkonfirmasi terbalik saldo penerima 0",
                  get_json(api_a2, f"/balance/{recv.address}")["balance"] == 0)
            # tx yatim yang konflik nonce dengan fork pemenang tidak
            # boleh kembali ke mempool (yang tidak konflik wajib kembali:
            # dibuktikan tests/adversarial_sim.py skenario 3). Mempool
            # berisi tepat 1 tx: pending nonce1 dari relay sebelum crash,
            # spendable miner = 50000-5001(competing)-1001(pending)
            check("51% tx yatim konflik nonce tidak kembali ke mempool",
                  get_json(api_a2, "/fee")["mempool"] == 1
                  and get_json(api_a2, f"/balance/{miner.address}")["spendable"]
                  == 43998)

        # ---- node + send CLI + miner CLI bersamaan di rantai tes ----
        with tempfile.TemporaryDirectory() as tmp:
            blocks100 = build_blocks(miner.address, sink.address, 100)
            write_chain_file(tmp, blocks100)
            proc, p2p, api = start_node(tmp); procs.append(proc)
            assert wait_height(api, 100)
            # Kunci tes 1 disimpan sebagai wallet CLI; bentuk
            # send <privhex> sudah dihapus dan wajib ditolak.
            with open(os.path.join(tmp, "data", "wallet.txt"), "w") as f:
                f.write(format(1, "064x") + "\n")
            os.chmod(os.path.join(tmp, "data", "wallet.txt"), 0o600)
            r_bad = subprocess.run(
                [BIN, "send", format(1, "064x"), recv.address, "5"],
                cwd=tmp, capture_output=True, text=True, timeout=30)
            check("send <privhex> ditolak", r_bad.returncode != 0)
            r = subprocess.run([BIN, "send", "wallet", recv.address, "5"],
                               cwd=tmp, capture_output=True, text=True, timeout=30)
            check("send CLI saat node jalan", r.returncode == 0)
            check("node melihat mempool dari send CLI (reload)",
                  get_json(api, f"/balance/{miner.address}")["spendable"] == 44999)  # 5 CT + fee 1 li
            miner_proc = subprocess.Popen([BIN, "miner", sink.address], cwd=tmp,
                                          stdout=subprocess.DEVNULL,
                                          stderr=subprocess.DEVNULL)
            procs.append(miner_proc)
            mined = False
            for _ in range(240):  # miner bisa melewati 101 sebelum polling
                if get_json(api, "/")["height"] >= 101:
                    mined = True; break
                time.sleep(0.25)
            check("miner CLI menambang blok 101, node reload tanpa restart", mined)
            check("tx send CLI terkonfirmasi miner",
                  get_json(api, f"/balance/{recv.address}")["balance"] == 5000)
            # tx lewat API sesudah mining tidak menimpa blok miner
            tx2 = make_tx(miner, recv.address, 1000, 1)
            check("POST tx sesudah mining diterima",
                  post_json(api, "/tx", tx2)["ok"] is True)
            confirmed = False
            for _ in range(120):
                if get_json(api, f"/balance/{recv.address}")["balance"] == 6000:
                    confirmed = True; break
                time.sleep(0.5)
            check("miner memasukkan tx API, rantai tidak tertimpa", confirmed)
            miner_proc.kill(); miner_proc.wait(timeout=5)
            height_after = get_json(api, "/")["height"]
            proc.kill(); proc.wait(timeout=5)
            proc2, p2p2, api2 = start_node(tmp); procs.append(proc2)
            check("crash recovery miner+node: tinggi terakhir pulih",
                  wait_height(api2, height_after))
    finally:
        for p in procs:
            try:
                p.kill()
            except Exception:
                pass
    print(f"== ketahanan: {PASS} lolos, {FAIL} gagal ==")
    return 0 if FAIL == 0 else 1

if __name__ == "__main__":
    sys.exit(main())
