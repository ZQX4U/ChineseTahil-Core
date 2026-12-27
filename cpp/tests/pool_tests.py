#!/usr/bin/env python3
"""Tes gateway mining non-kustodian (pool) di salinan terisolasi lokal.

Rantai tes dibangun sendiri (kesulitan 3, coinbase blok 1 matang),
mempool berisi satu transaksi ber-fee 7 li, lalu server pool dan klien
pool-miner dijalankan di port lokal khusus. Node live/VPS tidak disentuh
dan tidak ada mining ke jaringan live.
"""
import hashlib
import json
import os
import signal
import socket
import subprocess
import sys
import tempfile
import time
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BIN = os.path.join(ROOT, "chinesetahild")
POOL_PORT, P2P_PORT, API_PORT = 18335, 18334, 18333
PRIV1 = "0" * 63 + "1"
ADDR = "CT2Qew9628up4XwNAGWsP66GfaBhicW973g"      # dari private key 1
MINER = "CTLoDDFaA7ynCsR28K4XgTRQVnkPUxcmzQ6"     # penerima coinbase pool
SINK = "CTBNTPaW8S4mYFzjSP74QCt7k2adHEuhtJ2"

PASS = FAIL = 0


def check(name, cond, extra=""):
    global PASS, FAIL
    if cond:
        PASS += 1
        print("LOLOS:", name)
    else:
        FAIL += 1
        print("GAGAL:", name, extra)


def sha256d(b):
    return hashlib.sha256(hashlib.sha256(b).digest()).digest()


def canon(o):
    return json.dumps(o, sort_keys=True, separators=(",", ":")).encode()


def gen_chain(outdir, height=100):
    """Rantai deterministik: coinbase blok 1 ke ADDR, sisanya ke sink,
    timestamp +200 dtk/blok sehingga kesulitan turun ke 3."""
    cb0 = {"sender": "COINBASE",
           "recipient": "CTGENESISBURNADDRESS00000000000000",
           "amount": 50000, "nonce": 0, "pubkey": "", "sig": []}
    cb0["txid"] = sha256d(canon(cb0)).hex()
    blocks = [(0, "0" * 64,
               "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18",
               31900, [cb0], 1735689600, 4)]
    for i in range(1, height + 1):
        cb = {"sender": "COINBASE", "recipient": ADDR if i == 1 else SINK,
              "amount": 50000, "nonce": i, "pubkey": "", "sig": []}
        cb["txid"] = sha256d(canon(cb)).hex()
        ts = 1735689600 + 200 * i
        prev = blocks[-1][2]
        diff = 4 if i <= 10 else 3
        nonce = 0
        while True:
            head = {"difficulty": diff, "index": i, "merkle_root": cb["txid"],
                    "nonce": nonce, "prev_hash": prev, "timestamp": ts}
            h = sha256d(canon(head)).hex()
            if h.startswith("0" * diff):
                break
            nonce += 1
        blocks.append((i, prev, h, nonce, [cb], ts, diff))
    os.makedirs(os.path.join(outdir, "data"), exist_ok=True)
    with open(os.path.join(outdir, "data", "chain.txt"), "w") as f:
        for idx, prev, h, nonce, txs, ts, diff in blocks:
            line = ";".join("%s>%s:%d:%d::" % (t["sender"], t["recipient"],
                                               t["amount"], t["nonce"])
                            for t in txs)
            f.write("%d\t%s\t%s\t%d\t%s\t%d\t%d\n"
                    % (idx, prev, h, nonce, line, ts, diff))


class PoolConn:
    def __init__(self):
        self.sock = socket.create_connection(("127.0.0.1", POOL_PORT),
                                             timeout=10)
        self.buf = b""

    def send_raw(self, data):
        self.sock.sendall(data)

    def ask(self, obj):
        self.sock.sendall((json.dumps(obj) + "\n").encode())
        return self.read()

    def read(self):
        while b"\n" not in self.buf:
            chunk = self.sock.recv(65536)
            if not chunk:
                raise ConnectionError("koneksi pool tertutup")
            self.buf += chunk
        line, self.buf = self.buf.split(b"\n", 1)
        return json.loads(line)

    def close(self):
        self.sock.close()


def block_hash(tmpl, nonce):
    head = {"difficulty": tmpl["difficulty"], "index": tmpl["height"],
            "merkle_root": tmpl["merkle_root"], "nonce": nonce,
            "prev_hash": tmpl["prev_hash"], "timestamp": tmpl["timestamp"]}
    return sha256d(canon(head)).hex()


def mine_nonce(tmpl, zeros):
    nonce = 0
    while True:
        h = block_hash(tmpl, nonce)
        if h.startswith("0" * zeros):
            return nonce, h
        nonce += 1


def weak_nonce(tmpl, zeros):
    nonce = 0
    while True:
        h = block_hash(tmpl, nonce)
        if not h.startswith("0" * zeros):
            return nonce, h
        nonce += 1


def main():
    subprocess.run(["make", "-s"], cwd=ROOT, check=True)
    work = tempfile.mkdtemp(prefix="ct-pool-test-")
    server_dir = os.path.join(work, "poolserver")
    os.makedirs(server_dir)
    gen_chain(server_dir, 100)
    # Transaksi mempool ber-fee 7 li dari ADDR (coinbase blok 1 matang
    # di blok 101) memakai CLI biner yang sama.
    with open(os.path.join(server_dir, "data", "wallet.txt"), "w") as f:
        f.write(PRIV1 + "\n")
    os.chmod(os.path.join(server_dir, "data", "wallet.txt"), 0o600)
    r = subprocess.run([BIN, "send", "wallet", MINER, "1", "--fee", "0.007"],
                       cwd=server_dir, capture_output=True, text=True)
    check("tx mempool ber-fee 7 li masuk", r.returncode == 0, r.stderr)

    server = subprocess.Popen(
        [BIN, "pool", "--port", str(POOL_PORT),
         "--p2p-port", str(P2P_PORT), "--api-port", str(API_PORT)],
        cwd=server_dir, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        text=True)
    try:
        conn = None
        for _ in range(50):
            try:
                conn = PoolConn()
                break
            except OSError:
                time.sleep(0.2)
        check("server pool menerima koneksi", conn is not None)
        if conn is None:
            return 1

        pong = conn.ask({"type": "ping"})
        check("ping height 100", pong.get("ok") and pong.get("height") == 100,
              str(pong))

        bad = conn.ask({"type": "get_template", "address": "bukan-alamat"})
        check("alamat tidak valid ditolak",
              bad.get("error") == "invalid_address", str(bad))

        tmpl = conn.ask({"type": "get_template", "address": MINER,
                         "worker": "tes"})
        check("template height 101 kesulitan 3",
              tmpl.get("ok") and tmpl.get("height") == 101
              and tmpl.get("difficulty") == 3, str(tmpl)[:200])
        check("coinbase template ke alamat penambang",
              tmpl.get("coinbase_recipient") == MINER
              and tmpl["txs"][0]["recipient"] == MINER)
        check("coinbase = imbalan 50000 + fee 7 li",
              tmpl.get("coinbase_amount") == 50007
              and tmpl.get("total_fees") == 7
              and len(tmpl.get("txs", [])) == 2, str(tmpl)[:200])
        merkle = sha256d(bytes.fromhex(tmpl["txs"][0]["txid"])
                         + bytes.fromhex(tmpl["txs"][1]["txid"])).hex()
        check("merkle root template cocok", merkle == tmpl["merkle_root"])
        cb = tmpl["txs"][0]
        cb_canon = {k: cb[k] for k in
                    ("sender", "recipient", "amount", "nonce",
                     "pubkey", "sig")}
        check("coinbase txid Python byte-per-byte cocok template",
              sha256d(canon(cb_canon)).hex() == cb["txid"])

        r = conn.ask({"type": "submit", "job_id": tmpl["job_id"],
                      "nonce": 0, "hash": "0" * 64})
        check("hash palsu ditolak", r.get("error") == "hash_mismatch", str(r))

        nonce, h = weak_nonce(tmpl, tmpl["share_difficulty"])
        r = conn.ask({"type": "submit", "job_id": tmpl["job_id"],
                      "nonce": nonce, "hash": h})
        check("share di bawah kesulitan ditolak",
              r.get("error") == "pow_invalid", str(r))
        # Ambang persis: tepat share_difficulty-1 nol ditolak.
        exact_nonce = 0
        while True:
            exact_h = block_hash(tmpl, exact_nonce)
            zeros = len(exact_h) - len(exact_h.lstrip("0"))
            if zeros == tmpl["share_difficulty"] - 1:
                break
            exact_nonce += 1
        r = conn.ask({"type": "submit", "job_id": tmpl["job_id"],
                      "nonce": exact_nonce, "hash": exact_h})
        check("share tepat di bawah ambang (%d nol) ditolak" % zeros,
              r.get("error") == "pow_invalid", str(r))

        nonce, h = mine_nonce(tmpl, tmpl["difficulty"])
        r = conn.ask({"type": "submit", "job_id": tmpl["job_id"],
                      "nonce": nonce, "hash": h})
        check("blok sah diterima", r.get("accepted") and r.get("block")
              and r.get("height") == 101, str(r))
        check("coinbase blok diterima ke penambang + fee",
              r.get("coinbase_recipient") == MINER
              and r.get("coinbase_amount") == 50007, str(r))

        r = conn.ask({"type": "submit", "job_id": tmpl["job_id"],
                      "nonce": nonce, "hash": h})
        check("replay submit ditolak", r.get("error") == "replay", str(r))

        r = conn.ask({"type": "submit", "job_id": "0" * 32,
                      "nonce": nonce, "hash": h})
        check("job tidak dikenal ditolak",
              r.get("error") == "unknown_job", str(r))

        # Template basi: dua template height sama, yang kedua menang,
        # submit template pertama sesudahnya harus stale.
        t1 = conn.ask({"type": "get_template", "address": MINER})
        t2 = conn.ask({"type": "get_template", "address": MINER})
        check("dua template height 102",
              t1.get("height") == 102 and t2.get("height") == 102)
        n2, h2 = mine_nonce(t2, t2["difficulty"])
        r = conn.ask({"type": "submit", "job_id": t2["job_id"],
                      "nonce": n2, "hash": h2})
        check("blok kedua diterima", r.get("accepted") and r.get("block"),
              str(r))
        n1, h1 = mine_nonce(t1, t1["difficulty"])
        r = conn.ask({"type": "submit", "job_id": t1["job_id"],
                      "nonce": n1, "hash": h1})
        check("template basi ditolak",
              r.get("error") == "stale_template", str(r))

        conn.send_raw(b"bukan json\n")
        r = conn.read()
        check("pesan rusak ditolak", r.get("error") == "malformed", str(r))
        r = conn.ask({"type": "tidak_dikenal"})
        check("tipe pesan asing ditolak",
              r.get("error") == "unknown_type", str(r))
        for label, payload in [
                ("null byte", b'{"type":"ping"}\x00\n'),
                ("float ekstrem nonce",
                 b'{"type":"submit","job_id":"x","nonce":1e999,'
                 b'"hash":"' + b"0" * 64 + b'"}\n'),
                ("integer raksasa nonce",
                 b'{"type":"submit","job_id":"x",'
                 b'"nonce":99999999999999999999999,'
                 b'"hash":"' + b"0" * 64 + b'"}\n'),
                ("array bukan objek", b'[1,2,3]\n'),
                ("nesting dalam", b'{"a":' * 40 + b'1' + b'}' * 40 + b'\n')]:
            conn.send_raw(payload)
            r = conn.read()
            check("pool payload %s ditolak" % label,
                  r.get("error") in ("malformed", "rate_limited"), str(r))
        r = conn.ask({"type": "ping"})
        check("pool tetap hidup sesudah payload rusak", r.get("ok") is True)
        conn.close()

        big = PoolConn()
        big.send_raw(b"x" * 70000 + b"\n")
        r = big.read()
        check("pesan terlalu besar ditolak",
              r.get("error") == "too_large", str(r))
        big.close()
        # Batas persis 64KB: baris ping + spasi tepat 65536 byte sah,
        # 65537 byte too_large. Slowloris parsial lalu putus mendadak
        # tidak membocorkan slot: koneksi baru tetap dilayani.
        exact = PoolConn()
        payload = b'{"type":"ping"}'
        exact.send_raw(payload + b" " * (65536 - len(payload)) + b"\n")
        r = exact.read()
        check("baris tepat 64KB diterima", r.get("ok") is True, str(r))
        exact.send_raw(payload + b" " * (65537 - len(payload)) + b"\n")
        r = exact.read()
        check("baris 64KB+1 ditolak too_large",
              r.get("error") == "too_large", str(r))
        exact.close()
        for _ in range(12):
            abrupt = socket.create_connection(("127.0.0.1", POOL_PORT),
                                              timeout=5)
            abrupt.sendall(b'{"type":"pin')  # slowloris parsial
            abrupt.close()  # putus mendadak
        time.sleep(0.5)
        after = PoolConn()
        r = after.ask({"type": "ping"})
        check("slot koneksi bebas sesudah 12 putus mendadak",
              r.get("ok") is True, str(r))
        after.close()
        # Noisy neighbor: IP rakus kena rate limit template, IP lain
        # (sumber loopback berbeda) tetap dapat template.
        def conn_from(ip):
            sock = socket.socket()
            sock.bind((ip, 0))
            sock.connect(("127.0.0.1", POOL_PORT))
            sock.settimeout(10)
            c = PoolConn.__new__(PoolConn)
            c.sock = sock; c.buf = b""
            return c
        greedy = conn_from("127.0.0.20")
        limited_at = None
        for i in range(80):
            r = greedy.ask({"type": "get_template", "address": MINER})
            if r.get("error") == "rate_limited":
                limited_at = i + 1
                break
        neighbour = conn_from("127.0.0.21")
        r = neighbour.ask({"type": "get_template", "address": MINER})
        check("noisy neighbor kena limit di %s, tetangga tetap dapat "
              "template" % limited_at,
              limited_at is not None and r.get("ok") is True, str(r)[:160])
        greedy.close(); neighbour.close()

        # Klien pool-miner sungguhan: satu perintah, alamat publik saja.
        miner = subprocess.Popen(
            [BIN, "pool-miner", "127.0.0.1:%d" % POOL_PORT, MINER,
             "--threads", "2", "--worker", "tes-klien"],
            cwd=work, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            text=True)
        height = 102
        for _ in range(120):
            time.sleep(0.25)
            try:
                with urllib.request.urlopen(
                        "http://127.0.0.1:%d/summary" % API_PORT,
                        timeout=3) as resp:
                    height = json.load(resp)["height"]
            except OSError:
                pass
            if height >= 103:
                break
        miner.send_signal(signal.SIGINT)
        out, _ = miner.communicate(timeout=15)
        check("klien pool-miner menemukan blok", height >= 103,
              "height=%s out=%s" % (height, out[-400:]))
        check("klien berhenti bersih Ctrl+C",
              miner.returncode == 0 and "Miner berhenti" in out,
              "rc=%s out=%s" % (miner.returncode, out[-400:]))

        with urllib.request.urlopen(
                "http://127.0.0.1:%d/chain" % API_PORT, timeout=5) as resp:
            chain = json.load(resp)
        blocks = chain["blocks"]
        pool_blocks = [b for b in blocks if b["index"] >= 101]
        check("blok pool masuk rantai node",
              len(pool_blocks) >= 3 and chain["height"] >= 103,
              "height=%s" % chain["height"])
        check("semua coinbase blok pool ke penambang",
              all(b["txs"][0]["recipient"] == MINER for b in pool_blocks))
        check("coinbase blok pertama memuat fee, berikutnya imbalan saja",
              pool_blocks[0]["txs"][0]["amount"] == 50007
              and all(b["txs"][0]["amount"] == 50000
                      for b in pool_blocks[1:]))
        with urllib.request.urlopen(
                "http://127.0.0.1:%d/balance/%s" % (API_PORT, MINER),
                timeout=5) as resp:
            bal = json.load(resp)
        expected = 1000 + sum(b["txs"][0]["amount"] for b in pool_blocks)
        check("saldo penambang = tx + coinbase langsung",
              bal["balance"] == expected,
              "balance=%s expected=%s" % (bal["balance"], expected))

        # Beban miner sintetis + payload rusak: 50 ping dan 30 JSON
        # rusak dari koneksi bergantian, server tetap menjawab.
        load = PoolConn()
        t0 = time.time()
        pings = malformed = 0
        for i in range(50):
            r = load.ask({"type": "ping"})
            if r.get("ok"):
                pings += 1
            if i % 5 < 3:
                load.send_raw(b'{"type":"submit",rusak\n')
                r = load.read()
                if r.get("error") in ("malformed", "rate_limited"):
                    malformed += 1
        load_secs = time.time() - t0
        check("beban sintetis pool: %d/50 ping, %d/30 rusak ditolak "
              "dalam %.2f dtk" % (pings, malformed, load_secs),
              pings == 50 and malformed == 30)
        load.close()

        # Rate limit template per IP: harus kena dalam batas wajar.
        rl = PoolConn()
        limited = False
        for _ in range(80):
            r = rl.ask({"type": "get_template", "address": MINER})
            if r.get("error") == "rate_limited":
                limited = True
                break
        check("rate limit template bekerja", limited)
        rl.close()
    finally:
        server.terminate()
        try:
            server.wait(timeout=10)
        except subprocess.TimeoutExpired:
            server.kill()

    print("HASIL: %d lolos, %d gagal" % (PASS, FAIL))
    return 1 if FAIL else 0


if __name__ == "__main__":
    sys.exit(main())
