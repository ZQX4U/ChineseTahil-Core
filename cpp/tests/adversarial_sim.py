#!/usr/bin/env python3
"""Simulasi jaringan lokal adversarial ChineseTahil (tahap 3, 2026-12-28).

Lokal terisolasi saja: proses node C++ asli (chinesetahild) di port acak
127.0.0.1, peer jahat Python yang bicara protokol P2P teks biasa (tanpa
caps enc1, jadi node jatuh ke fallback teks biasa), dan proxy TCP lokal
penunda/pembuang baris pesan untuk latensi/packet-loss. Tanpa Shadow/
Warnet, tanpa menyentuh node live/VPS, tanpa mining live.

Skenario:
  1. Time-warp: timestamp mundur ke batas MTP, maju ke batas +7200,
     pola bergantian (turun & naik) vs jujur. Rantai hasil pola
     ditambang sungguhan (PoW) dan diserahkan ke node C++ asli;
     lintasan difficulty jangka panjang dihitung model yang memakai
     next_difficulty Python referensi (paritas C++ sudah dibuktikan
     differential fuzzing tahap 1).
  2. IBD: node baru kosong dikepung peer jahat (PoW palsu, genesis
     salah, fork lebih pendek, banjir orphan, klaim rantai raksasa),
     lalu peer jujur disambungkan.
  3. Selfish mining: fork ditahan lalu dirilis, reorg, batas 100 blok,
     rollback saldo/nonce, tx yatim kembali ke mempool.
  4. Eclipse: korban hanya terhubung peer jahat penyaji rantai sah
     tertahan, lalu peer jujur disambungkan.
  5. Latensi/packet loss: 4 node jujur berantai lewat proxy penunda
     250 ms/baris; satu blok relay dibuang proxy; konvergensi diukur.

Jalankan: python3 tests/adversarial_sim.py   (dari chinesetahil-cpp/)
Keluar 0 bila semua cek lolos. Angka persis dicetak per skenario.
"""
import copy, hashlib, json, multiprocessing as mp, os, socket, subprocess
import sys, tempfile, threading, time, urllib.request

CPP_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BIN = os.path.join(CPP_DIR, "chinesetahild")
PY_DIR = os.path.join(os.path.dirname(CPP_DIR), "chinesetahil")
sys.path.insert(0, PY_DIR)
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
from chinesetahil import (Chain, Wallet, coinbase, genesis, make_tx,  # noqa: E402
                          merkle_root, next_difficulty, NETWORK_MAGIC)

PASS = FAIL = 0
RESULTS = []

def check(name, cond, detail=""):
    global PASS, FAIL
    if cond:
        PASS += 1; print(f"LOLOS: {name} {detail}")
    else:
        FAIL += 1; print(f"GAGAL: {name} {detail}")

def result(line):
    RESULTS.append(line); print("HASIL:", line)

# ---------------- pembangunan rantai (PoW sungguhan) ----------------
def _mine_chunk(args):
    pre, suf, diff, start, count = args
    sha = hashlib.sha256
    full, rem = diff // 2, diff % 2
    for nonce in range(start, start + count):
        d = sha(sha(pre + str(nonce).encode() + suf).digest()).digest()
        if d[:full] == b"\x00" * full and (not rem or d[full] < 16):
            return nonce, d.hex()
    return None

def mine_nonce(pre, suf, diff):
    if diff <= 4:
        nonce = 0
        while True:
            hit = _mine_chunk((pre, suf, diff, nonce, 200000))
            if hit:
                return hit
            nonce += 200000
    # difficulty >=5: 4 worker per putaran chunk, pool dimatikan sesudah
    # ketemu supaya tidak ada tugas basi yang terus membakar CPU
    pool = mp.Pool(4)
    try:
        chunk, base = 250000, 0
        while True:
            jobs = [pool.apply_async(_mine_chunk,
                                     ((pre, suf, diff, base + k * chunk, chunk),))
                    for k in range(4)]
            for job in jobs:
                hit = job.get()
                if hit:
                    return hit
            base += 4 * chunk
    finally:
        pool.terminate(); pool.join()

def build(prefix, height, ts_fn, coinbase_fn, extra_txs=None):
    """Perpanjang prefix (deepcopy) sampai height. ts_fn(i, blocks)->ts,
    coinbase_fn(i)->alamat penerima coinbase, extra_txs {i:[tx]}."""
    extra_txs = extra_txs or {}
    blocks = copy.deepcopy(prefix)
    for i in range(len(blocks), height + 1):
        extra = list(extra_txs.get(i, []))
        txs = [coinbase(coinbase_fn(i), i, sum(t["fee"] for t in extra))] + extra
        merkle = merkle_root(txs)
        ts = ts_fn(i, blocks)
        diff = next_difficulty(blocks)
        prev = blocks[-1]["hash"]
        pre = ('{"difficulty":%d,"index":%d,"merkle_root":"%s","nonce":'
               % (diff, i, merkle)).encode()
        suf = (',"prev_hash":"%s","timestamp":%d}' % (prev, ts)).encode()
        nonce, h = mine_nonce(pre, suf, diff)
        blocks.append({"index": i, "timestamp": ts, "prev_hash": prev,
                       "txs": txs, "merkle_root": merkle, "nonce": nonce,
                       "difficulty": diff, "hash": h})
    return blocks

def mtp(blocks):
    ts = sorted(b["timestamp"] for b in blocks[-11:])
    return ts[len(ts) // 2]

def work(chain):
    return sum(16 ** b["difficulty"] for b in chain)

def diff_at(chain, h):
    return chain[h]["difficulty"]

# ---------------- node C++ asli ----------------
def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]; s.close(); return p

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

class Node:
    def __init__(self, directory, chain=None, peer=None):
        self.dir = directory
        os.makedirs(directory, exist_ok=True)
        if chain is not None:
            write_chain_file(directory, chain)
        self.proc = None; self.p2p = self.api = None
        self.started_at = None
        self.start(peer)

    def start(self, peer=None):
        self.p2p, self.api = free_port(), free_port()
        args = [BIN, "node", "--port", str(self.p2p), "--api-port", str(self.api)]
        if peer:
            args += ["--peer", peer]
        self.proc = subprocess.Popen(args, cwd=self.dir,
                                     stdout=subprocess.DEVNULL,
                                     stderr=subprocess.DEVNULL)
        self.started_at = time.time()
        deadline = time.time() + 15
        while time.time() < deadline:
            try:
                self.get("/"); return
            except Exception:
                time.sleep(0.1)
        raise RuntimeError("node tidak hidup")

    def stop(self):
        if self.proc:
            self.proc.kill(); self.proc.wait(timeout=5); self.proc = None

    def restart(self, peer=None):
        self.stop(); self.start(peer)

    def get(self, path):
        with urllib.request.urlopen(f"http://127.0.0.1:{self.api}{path}",
                                    timeout=5) as r:
            return json.load(r)

    def post(self, path, obj):
        req = urllib.request.Request(
            f"http://127.0.0.1:{self.api}{path}",
            data=json.dumps(obj).encode(),
            headers={"Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=10) as r:
            return json.load(r)

    def height(self):
        return self.get("/")["height"]

    def wait_height(self, height, timeout=30):
        t0 = time.time()
        while time.time() - t0 < timeout:
            try:
                if self.height() == height:
                    return time.time() - t0
            except Exception:
                pass
            time.sleep(0.1)
        return None

# ---------------- peer jahat / klien P2P teks biasa ----------------
class EvilPeer:
    """Server P2P Python: menyajikan chain apa adanya lewat get_blocks.
    claimed_height/tip bisa bohong; batch_hook(start)->list|None untuk
    perilaku khusus (mis. rantai raksasa lalu putus)."""
    def __init__(self, chain, claimed_height=None, claimed_tip=None,
                 batch_hook=None):
        self.chain = chain or []
        self.claimed_height = (self.chain[-1]["index"] if self.chain else 0) \
            if claimed_height is None else claimed_height
        self.claimed_tip = (self.chain[-1]["hash"] if self.chain
                            else genesis()["hash"]) \
            if claimed_tip is None else claimed_tip
        self.batch_hook = batch_hook
        self.counts = {"conn": 0, "get_blocks": 0, "get_chain": 0,
                       "get_mempool": 0, "blocks_sent": 0, "bytes_sent": 0}
        self.lock = threading.Lock()
        self.srv = socket.socket()
        self.srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.srv.bind(("127.0.0.1", 0)); self.srv.listen(16)
        self.port = self.srv.getsockname()[1]
        self._stop = threading.Event()
        threading.Thread(target=self._serve, daemon=True).start()

    def _serve(self):
        self.srv.settimeout(0.5)
        while not self._stop.is_set():
            try:
                conn, _ = self.srv.accept()
            except Exception:
                continue
            threading.Thread(target=self._handle, args=(conn,),
                             daemon=True).start()

    def _send(self, conn, obj):
        data = (json.dumps(obj) + "\n").encode()
        with self.lock:
            self.counts["bytes_sent"] += len(data)
        conn.sendall(data)

    def _handle(self, conn):
        with self.lock:
            self.counts["conn"] += 1
        f = conn.makefile("rb")
        try:
            conn.settimeout(30)
            line = f.readline()
            if not line:
                return
            ver = json.loads(line)
            if ver.get("magic") != NETWORK_MAGIC:
                return
            self._send(conn, {"type": "version", "magic": NETWORK_MAGIC,
                              "version": 1, "height": self.claimed_height,
                              "tip": self.claimed_tip, "port": self.port,
                              "caps": ["range", "peers", "orphan"]})
            self._send(conn, {"type": "verack", "magic": NETWORK_MAGIC})
            while True:
                line = f.readline()
                if not line:
                    return
                msg = json.loads(line)
                t = msg.get("type")
                with self.lock:
                    if t in self.counts:
                        self.counts[t] += 1
                if t == "get_blocks":
                    start, count = msg["from"], msg["count"]
                    if self.batch_hook:
                        batch = self.batch_hook(start)
                        if batch is None:
                            return  # putus di tengah sinkron
                    else:
                        batch = self.chain[start:start + count]
                    with self.lock:
                        self.counts["blocks_sent"] += len(batch)
                    self._send(conn, {"type": "blocks", "from": start,
                                      "blocks": batch,
                                      "height": self.claimed_height})
                elif t == "get_chain":
                    self._send(conn, {"type": "chain", "blocks": self.chain})
                elif t == "get_mempool":
                    self._send(conn, {"type": "mempool", "txs": []})
                elif t == "get_peers":
                    self._send(conn, {"type": "peers", "peers": []})
                elif t == "ping":
                    self._send(conn, {"type": "pong"})
        except Exception:
            pass
        finally:
            try: conn.close()
            except Exception: pass

    def stop(self):
        self._stop.set()
        try: self.srv.close()
        except Exception: pass

def handshake(port, claimed_port=1, timeout=5):
    """Klien P2P teks biasa. Mengembalikan (sock, file, version).
    Melempar Exception bila ditolak/ban (EOF sebelum verack)."""
    s = socket.create_connection(("127.0.0.1", port), timeout=timeout)
    s.settimeout(timeout)
    f = s.makefile("rb")
    s.sendall(json.dumps({"type": "version", "magic": NETWORK_MAGIC,
                          "version": 1, "height": 0,
                          "tip": genesis()["hash"],
                          "port": claimed_port}).encode() + b"\n")
    ver = json.loads(f.readline())
    ack = json.loads(f.readline())
    assert ver["magic"] == NETWORK_MAGIC and ack["type"] == "verack"
    return s, f, ver

def send_msg(sock, obj):
    sock.sendall((json.dumps(obj) + "\n").encode())

# ---------------- proxy latensi/drop ----------------
class Proxy:
    """Proxy TCP lokal: menunda tiap baris pesan delay_s detik;
    drop_pred(obj)->True membuang baris itu (packet loss lapisan pesan;
    TCP sendiri tidak kehilangan paket di loopback)."""
    def __init__(self, target_port, delay_s=0.25, drop_pred=None):
        self.target = target_port; self.delay = delay_s
        self.drop_pred = drop_pred
        self.dropped = []
        self.seen_blocks = []
        self.srv = socket.socket()
        self.srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.srv.bind(("127.0.0.1", 0)); self.srv.listen(16)
        self.port = self.srv.getsockname()[1]
        self._stop = threading.Event()
        threading.Thread(target=self._serve, daemon=True).start()

    def _serve(self):
        self.srv.settimeout(0.5)
        while not self._stop.is_set():
            try:
                conn, _ = self.srv.accept()
            except Exception:
                continue
            threading.Thread(target=self._handle, args=(conn,),
                             daemon=True).start()

    def _pump(self, src, dst, is_client_to_server):
        f = src.makefile("rb")
        try:
            while True:
                line = f.readline()
                if not line:
                    break
                if is_client_to_server and self.drop_pred:
                    try:
                        obj = json.loads(line)
                    except Exception:
                        obj = {}
                    if obj.get("type") == "block":
                        self.seen_blocks.append(
                            obj.get("block", {}).get("index"))
                    if self.drop_pred(obj):
                        self.dropped.append(obj.get("block", {}).get("index"))
                        continue
                if self.delay:
                    time.sleep(self.delay)
                dst.sendall(line)
        except Exception:
            pass
        try: dst.shutdown(socket.SHUT_WR)
        except Exception: pass

    def _handle(self, conn):
        try:
            upstream = socket.create_connection(("127.0.0.1", self.target),
                                                timeout=5)
        except Exception:
            conn.close(); return
        threading.Thread(target=self._pump, args=(upstream, conn, False),
                         daemon=True).start()
        self._pump(conn, upstream, True)

    def stop(self):
        self._stop.set()
        try: self.srv.close()
        except Exception: pass

# ---------------- rantai bersama ----------------
NOW0 = int(time.time())
MINER, RECV, SINK, ATK = Wallet(1), Wallet(2), Wallet(99), Wallet(7)

def honest_prefix30():
    # 30 blok spacing 60 dtk, tip ts=NOW0, difficulty tetap 4
    return build([genesis()], 30,
                 lambda i, b: NOW0 - (30 - i) * 60,
                 lambda i: SINK.address)

def mature_prefix110():
    # blok1 coinbase ke MINER (matang di 101), spacing 200 dtk ->
    # difficulty turun ke lantai 3 sejak blok 11, tip ts=NOW0
    return build([genesis()], 110,
                 lambda i, b: NOW0 - (110 - i) * 200,
                 lambda i: MINER.address if i == 1 else SINK.address)

def extend_honest(prefix, height, coinbase_addr=None, spacing=60,
                  extra_txs=None, ts_offset=0):
    base_h, base_ts = prefix[-1]["index"], prefix[-1]["timestamp"]
    return build(prefix, height,
                 lambda i, b: base_ts + ts_offset + spacing * (i - base_h),
                 lambda i: coinbase_addr or SINK.address, extra_txs)

# ================= skenario 1: time-warp =================
def scenario1(tmp, p30, m110):
    print("\n== Skenario 1: time-warp ==")
    cap = NOW0 + 7200

    # --- 1A pola bergantian turun: blok %10==0 ts=cap, sisanya MTP+1 ---
    def ts_alt_down(i, blocks):
        return cap if i % 10 == 0 else mtp(blocks) + 1
    t0 = time.time()
    alt = build(p30, 130, ts_alt_down, lambda i: ATK.address)
    mine_s = time.time() - t0
    result(f"1A bergantian-turun: 100 blok penyerang (31..130) ditambang "
           f"{mine_s:.1f} dtk waktu nyata; difficulty blok31={diff_at(alt,31)} "
           f"40={diff_at(alt,40)} 41={diff_at(alt,41)} 130={diff_at(alt,130)}; "
           f"ts31={alt[31]['timestamp']-NOW0:+d} ts40={alt[40]['timestamp']-NOW0:+d} "
           f"ts130={alt[130]['timestamp']-NOW0:+d} (relatif NOW0); "
           f"work 100 blok={work(alt[31:])}")
    node = Node(os.path.join(tmp, "tw-alt"))
    s, f, _ = handshake(node.p2p)
    send_msg(s, {"type": "chain", "blocks": alt}); s.close()
    dt = node.wait_height(130, timeout=20)
    summ = node.get("/summary")
    check("1A node C++ menerima rantai bergantian-turun penuh",
          dt is not None and summ["difficulty"] == 3 and summ["tip"] == alt[-1]["hash"],
          f"tinggi={node.height()} difficulty={summ['difficulty']} dalam {dt}")
    node.stop()

    # model keberlanjutan: pola sama 1000 blok lagi tanpa PoW
    model = [{"timestamp": b["timestamp"], "difficulty": b["difficulty"]}
             for b in alt]
    for i in range(131, 1131):
        d = next_difficulty(model)
        ts = cap if i % 10 == 0 else mtp(model) + 1
        model.append({"timestamp": ts, "difficulty": d})
    result(f"1A model 1000 blok lanjutan (131..1130): difficulty akhir="
           f"{model[-1]['difficulty']}, ts kecil terakhir="
           f"{model[-2]['timestamp']-NOW0:+d}, semua retarget tetap lantai 3: "
           f"{all(b['difficulty']==3 for b in model[41:])}")

    # pembanding jujur-cepat (spacing 1 dtk) & jujur 60 dtk: model difficulty
    for name, spacing in (("jujur-cepat 1dtk/blok", 1), ("jujur 60dtk/blok", 60)):
        m = [{"timestamp": b["timestamp"], "difficulty": b["difficulty"]}
             for b in p30]
        traj = {}
        for i in range(31, 131):
            d = next_difficulty(m)
            if i % 10 == 1:
                traj[i] = d
            m.append({"timestamp": NOW0 + spacing * (i - 30), "difficulty": d})
        w = sum(16 ** b["difficulty"] for b in m[31:])
        result(f"1A pembanding {name}: difficulty di blok "
               f"{traj}, work 100 blok={w} "
               f"(rasio vs penyerang {w/work(alt[31:]):.3g}x)")

    # --- 1B semua mundur ke MTP+1 (dari lantai 3): difficulty naik ---
    back = build(m110, 131, lambda i, b: mtp(b) + 1, lambda i: ATK.address)
    result(f"1B semua-MTP+1: blok111..131 difficulty "
           f"111={diff_at(back,111)} 120={diff_at(back,120)} "
           f"121={diff_at(back,121)} 130={diff_at(back,130)} 131={diff_at(back,131)}; "
           f"ts131={back[131]['timestamp']-NOW0:+d}")
    node = Node(os.path.join(tmp, "tw-back"))
    s, f, _ = handshake(node.p2p)
    send_msg(s, {"type": "chain", "blocks": back}); s.close()
    dt = node.wait_height(131, timeout=20)
    check("1B node menerima rantai MTP+1 (difficulty naik 3->5)",
          dt is not None and node.get("/summary")["difficulty"] == 5,
          f"tinggi={node.height()}")
    node.stop()

    # --- 1C semua maju spacing 121 dtk menuju cap +7200 ---
    fwd = build(p30, 70, lambda i, b: NOW0 + 121 * (i - 30),
                lambda i: ATK.address)
    result(f"1C maju-121dtk: difficulty 31={diff_at(fwd,31)} "
           f"41={diff_at(fwd,41)} 70={diff_at(fwd,70)}; ts70={fwd[70]['timestamp']-NOW0:+d} "
           f"(cap +7200 tercapai di blok {30 + 7200//121} bila ditambang seketika)")
    node = Node(os.path.join(tmp, "tw-fwd"))
    s, f, _ = handshake(node.p2p)
    send_msg(s, {"type": "chain", "blocks": fwd}); s.close()
    dt = node.wait_height(70, timeout=20)
    check("1C node menerima rantai maju-121dtk (difficulty 4->3)",
          dt is not None and node.get("/summary")["difficulty"] == 3,
          f"tinggi={node.height()}")
    node.stop()

    # batas persis: ts=cap diterima, cap+1 ditolak, ts=MTP ditolak, MTP+1 diterima
    probes = []
    base_mtp = mtp(p30)
    # offset terhadap waktu mulai probe; mining+POST <1 dtk sehingga
    # +7199 masih di dalam cap +7200 dan +7203 pasti di luarnya
    probe_t0 = int(time.time())
    for name, ts in (("ts=mulai+7199 (dalam cap)", probe_t0 + 7199),
                     ("ts=mulai+7203 (luar cap)", probe_t0 + 7203),
                     ("ts=MTP persis", base_mtp),
                     ("ts=MTP+1", base_mtp + 1)):
        blk_chain = build(p30, 31, lambda i, b, ts=ts: ts,
                          lambda i: ATK.address)
        probes.append((name, blk_chain[31]))
    node = Node(os.path.join(tmp, "tw-probe"), chain=p30)
    for name, blk in probes:
        r = node.post("/block", blk)
        result(f"1C probe {name}: POST /block ok={r['ok']} tinggi sesudah={r['height']}")
        if r["ok"]:
            node.restart()  # kembalikan ke tinggi 30? tidak: file sudah maju
            # bangun ulang direktori bersih untuk probe berikutnya
            node.stop()
            write_chain_file(node.dir, p30)
            node.start()
    node.stop()

    # --- 1D pola bergantian naik (griefing): blok %10==1 ts=cap ---
    def ts_alt_up(i, blocks):
        return cap if i % 10 == 1 else mtp(blocks) + 1
    up = build(m110, 131, ts_alt_up, lambda i: ATK.address)
    result(f"1D bergantian-naik: difficulty 111={diff_at(up,111)} "
           f"120={diff_at(up,120)} 121={diff_at(up,121)} "
           f"130={diff_at(up,130)} 131={diff_at(up,131)}; "
           f"ts111={up[111]['timestamp']-NOW0:+d} ts120={up[120]['timestamp']-NOW0:+d}")
    node = Node(os.path.join(tmp, "tw-up"))
    s, f, _ = handshake(node.p2p)
    send_msg(s, {"type": "chain", "blocks": up}); s.close()
    dt = node.wait_height(131, timeout=20)
    check("1D node menerima rantai bergantian-naik (difficulty 3->5)",
          dt is not None and node.get("/summary")["difficulty"] == 5,
          f"tinggi={node.height()}")
    node.stop()
    # model: lanjutkan pola naik sampai difficulty 8 + work yang dibutuhkan
    m = [{"timestamp": b["timestamp"], "difficulty": b["difficulty"]} for b in up]
    i = 132
    while m[-1]["difficulty"] < 8 and i < 400:
        d = next_difficulty(m)
        ts = cap if i % 10 == 1 else mtp(m) + 1
        m.append({"timestamp": ts, "difficulty": d}); i += 1
    first8 = next(b_i for b_i, b in enumerate(m) if b["difficulty"] == 8)
    result(f"1D model pola naik diteruskan: difficulty 8 pertama di blok "
           f"{first8}; work penyerang blok111..{first8-1}="
           f"{sum(16**b['difficulty'] for b in m[111:first8])} hash harapan")

# ================= skenario 2: IBD =================
def scenario2(tmp, m110, honest130, honest_node):
    print("\n== Skenario 2: IBD dikepung peer jahat ==")
    variants = []

    fake_pow = extend_honest(m110, 140, ATK.address)
    fake_pow[115] = dict(fake_pow[115], hash="000" + "f" * 61)
    variants.append(("2A PoW palsu rantai 140", EvilPeer(fake_pow)))

    fake_genesis = build(
        [{"index": 0, "timestamp": 1735689600, "prev_hash": "0" * 64,
          "txs": [coinbase(ATK.address, 0)],
          "merkle_root": merkle_root([coinbase(ATK.address, 0)]),
          "nonce": 0, "difficulty": 4, "hash": ""}],
        0, lambda i, b: 1735689600, lambda i: ATK.address)
    # tambang genesis palsu manual lalu perpanjang spacing 200
    g = fake_genesis[0]
    pre = ('{"difficulty":4,"index":0,"merkle_root":"%s","nonce":'
           % g["merkle_root"]).encode()
    suf = (',"prev_hash":"%s","timestamp":1735689600}' % ("0" * 64)).encode()
    g["nonce"], g["hash"] = mine_nonce(pre, suf, 4)
    fake_gen_chain = build(fake_genesis, 130,
                           lambda i, b: NOW0 - (130 - i) * 200,
                           lambda i: ATK.address)
    variants.append(("2B genesis salah rantai 130", EvilPeer(fake_gen_chain)))

    short_fork = extend_honest(m110, 120, ATK.address, ts_offset=30)
    variants.append(("2C fork sah lebih pendek 120", EvilPeer(short_fork)))

    variants.append(("2D klaim raksasa tinggi 2000000",
                     EvilPeer([], claimed_height=2000000,
                              claimed_tip="ab" * 32)))

    # 2E klaim 999999, sajikan 30 batch blok format-sah lalu putus
    state = {"batches": 0}
    def giant_hook(start):
        state["batches"] += 1
        if state["batches"] > 30:
            return None
        batch = []
        for k in range(200):
            b = copy.deepcopy(honest130[(start + k) % len(honest130)])
            b["index"] = start + k
            batch.append(b)
        return batch
    variants.append(("2E klaim 999999 sajikan 6000 blok lalu putus",
                     EvilPeer([], claimed_height=999999,
                              claimed_tip="cd" * 32, batch_hook=giant_hook)))

    # tinggi yang diharapkan sesudah peer jahat: fork sah 120 memang
    # diadopsi node kosong (lebih berat dari genesis, node tidak tahu
    # ada rantai jujur 130); varian invalid/raksasa tetap genesis
    expected_evil = {"2A": 0, "2B": 0, "2C": 120, "2D": 0, "2E": 0}
    for name, evil in variants:
        victim = Node(os.path.join(tmp, "ibd-" + name.split()[0]),
                      peer=f"127.0.0.1:{evil.port}")
        t0 = time.time()
        # tunggu sinkron jahat selesai/ditolak: get_blocks tercatat + jeda
        while time.time() - t0 < 10 and evil.counts["get_blocks"] == 0 \
                and "2000000" not in name:
            time.sleep(0.1)
        time.sleep(1.5)
        h_evil = victim.height()
        counts = dict(evil.counts)
        # peer jujur disambungkan (restart dengan --peer jujur)
        t1 = time.time()
        victim.restart(peer=f"127.0.0.1:{honest_node.p2p}")
        dt = victim.wait_height(130, timeout=20)
        result(f"{name}: sesudah peer jahat tinggi={h_evil} "
               f"(get_blocks={counts['get_blocks']} blok_dikirim={counts['blocks_sent']} "
               f"byte={counts['bytes_sent']}); sesudah peer jujur tinggi="
               f"{victim.height()} sinkron {dt if dt is None else round(dt,2)} dtk")
        check(f"{name}: tinggi sesudah jahat={expected_evil[name.split()[0]]}, "
              f"pulih ke 130 sesudah jujur",
              h_evil == expected_evil[name.split()[0]] and dt is not None)
        victim.stop(); evil.stop()

    # 2F banjir orphan bersamaan sinkron jujur
    victim = Node(os.path.join(tmp, "ibd-orphan"),
                  peer=f"127.0.0.1:{honest_node.p2p}")
    orphans = []
    for k in range(65):
        idx = 500 + k
        txs = [coinbase(ATK.address, idx)]
        merkle = merkle_root(txs)
        prev = hashlib.sha256(f"orphan-{k}".encode()).hexdigest()
        pre = ('{"difficulty":3,"index":%d,"merkle_root":"%s","nonce":'
               % (idx, merkle)).encode()
        suf = (',"prev_hash":"%s","timestamp":%d}' % (prev, NOW0)).encode()
        nonce, h = mine_nonce(pre, suf, 3)
        orphans.append({"index": idx, "timestamp": NOW0, "prev_hash": prev,
                        "txs": txs, "merkle_root": merkle, "nonce": nonce,
                        "difficulty": 3, "hash": h})
    s, f, _ = handshake(victim.p2p)
    sent = 0; disconnected_at = None
    try:
        for b in orphans:
            send_msg(s, {"type": "block", "block": b}); sent += 1
        s.settimeout(3)
        # sesudah batas rate 60/menit, node memutus koneksi: kirim ping,
        # balasan pong tidak akan datang
        send_msg(s, {"type": "ping"})
        data = f.readline()
        if not data:
            disconnected_at = sent
    except Exception:
        disconnected_at = sent
    s.close()
    dt = victim.wait_height(130, timeout=20)
    result(f"2F banjir orphan: {sent} blok orphan PoW-sah dikirim satu koneksi; "
           f"koneksi diputus node sesudah batas rate: {disconnected_at is not None}; "
           f"tinggi korban={victim.height()} (jujur 130), API hidup")
    check("2F korban sinkron jujur 130 di tengah banjir orphan",
          dt is not None and victim.height() == 130)
    victim.stop()

    # 2G strike/ban inbound: 3 blok PoW-rusak penerus tip -> ban IP
    victim = Node(os.path.join(tmp, "ibd-ban"), chain=honest130[:121])
    tip = honest130[120]
    bad = dict(tip, index=121, prev_hash=tip["hash"], hash="000" + "e" * 61,
               timestamp=NOW0 + 60)
    for attempt in range(3):
        s, f, _ = handshake(victim.p2p)
        send_msg(s, {"type": "block", "block": bad})
        time.sleep(0.3); s.close()
    banned = False
    try:
        s, f, _ = handshake(victim.p2p, timeout=3); s.close()
    except Exception:
        banned = True
    result(f"2G 3x blok PoW-rusak inbound: koneksi ke-4 dari IP sama "
           f"ditolak/ban={banned}; tinggi korban tetap {victim.height()}")
    check("2G peer jahat inbound kena ban sesudah 3 strike", banned)
    victim.stop()

# ================= skenario 3: selfish mining =================
def scenario3(tmp, m110):
    print("\n== Skenario 3: selfish mining / reorg ==")
    spend = make_tx(MINER, RECV.address, 5000, 0)          # jujur nonce0
    spend2 = make_tx(MINER, RECV.address, 1000, 1)         # jujur nonce1
    competing = make_tx(MINER, SINK.address, 5000, 0)      # fork nonce0
    honest = extend_honest(m110, 120, extra_txs={111: [spend], 112: [spend2]})
    fork_equal = extend_honest(m110, 120, ATK.address, ts_offset=30,
                               extra_txs={111: [competing]})
    fork_long = extend_honest(m110, 123, ATK.address, ts_offset=30,
                              extra_txs={111: [competing]})
    victim = Node(os.path.join(tmp, "selfish"), chain=honest)
    bal = lambda a: victim.get(f"/balance/{a}")["balance"]
    result(f"3 awal: korban tinggi=120 saldo RECV={bal(RECV.address)} "
           f"MINER={bal(MINER.address)}")
    # fork equal-work dirilis dulu: harus ditolak (first-seen)
    s, f, _ = handshake(victim.p2p)
    send_msg(s, {"type": "chain", "blocks": fork_equal}); s.close()
    time.sleep(1.0)
    h_eq = victim.height(); tip_eq = victim.get("/summary")["tip"]
    result(f"3 fork equal-work tinggi120 dirilis: korban tinggi={h_eq} "
           f"tip tetap jujur={tip_eq == honest[-1]['hash']}")
    check("3 equal-work fork ditolak", h_eq == 120 and tip_eq == honest[-1]["hash"])
    # fork lebih panjang dirilis: reorg kedalaman 10
    t0 = time.time()
    s, f, _ = handshake(victim.p2p)
    send_msg(s, {"type": "chain", "blocks": fork_long}); s.close()
    dt = victim.wait_height(123, timeout=20)
    mempool_n = victim.get("/fee")["mempool"]
    result(f"3 fork 123 dirilis: korban tinggi={victim.height()} reorg "
           f"{None if dt is None else round(dt,2)} dtk; saldo RECV={bal(RECV.address)} "
           f"SINK={bal(SINK.address)} MINER={bal(MINER.address)}; "
           f"mempool={mempool_n} tx (tx jujur nonce1 yatim)")
    check("3 reorg selfish diterima, spend jujur terbalik",
          dt is not None and bal(RECV.address) == 0)
    check("3 tx yatim nonce1 kembali ke mempool (bukan hilang)",
          mempool_n == 1, f"mempool={mempool_n}")
    # nonce rollback: nonce0 replay ditolak, nonce2 (sesudah yatim) diterima
    r0 = victim.post("/tx", make_tx(MINER, RECV.address, 100, 0))
    r2 = victim.post("/tx", make_tx(MINER, RECV.address, 100, 2))
    result(f"3 sesudah reorg: POST tx nonce0 ok={r0['ok']}, nonce2 ok={r2['ok']}")
    check("3 nonce rollback benar (0 ditolak, 2 diterima)",
          r0["ok"] is False and r2["ok"] is True)
    victim.stop()

    # paritas Python: replace() juga mengembalikan tx yatim
    py = Chain(); py.blocks = copy.deepcopy(honest); py.mempool = []
    ok = py.replace(copy.deepcopy(fork_long))
    result(f"3 Python Chain.replace: ok={ok} mempool sesudah="
           f"{[t['nonce'] for t in py.mempool]}")
    check("3 Python tx yatim kembali ke mempool",
          ok and [t["nonce"] for t in py.mempool] == [1])

    # batas reorg 100: korban 210, fork dari 109 (kedalaman 101) ditolak,
    # fork dari 110 (kedalaman persis 100) diterima
    honest210 = extend_honest(m110, 210)
    fork101 = extend_honest(honest210[:110], 212, ATK.address, ts_offset=30)
    fork100 = extend_honest(m110, 211, ATK.address, ts_offset=30)
    victim = Node(os.path.join(tmp, "reorg100"), chain=honest210)
    s, f, _ = handshake(victim.p2p)
    send_msg(s, {"type": "chain", "blocks": fork101}); s.close()
    time.sleep(1.5)
    h1 = victim.height()
    s, f, _ = handshake(victim.p2p)
    send_msg(s, {"type": "chain", "blocks": fork100}); s.close()
    dt = victim.wait_height(211, timeout=20)
    result(f"3 batas reorg: korban 210; fork kedalaman101 (212) -> tinggi {h1}; "
           f"fork kedalaman100 (211) -> tinggi {victim.height()} "
           f"dalam {None if dt is None else round(dt,2)} dtk")
    check("3 reorg >100 ditolak, =100 diterima", h1 == 210 and dt is not None)
    victim.stop()

# ================= skenario 4: eclipse =================
def scenario4(tmp, m110, honest130, honest_node):
    print("\n== Skenario 4: eclipse ==")
    held = extend_honest(m110, 115, ATK.address, ts_offset=30)
    evil = EvilPeer(held)
    victim = Node(os.path.join(tmp, "eclipse"), peer=f"127.0.0.1:{evil.port}")
    dt = victim.wait_height(115, timeout=20)
    time.sleep(2.0)  # evil menahan: tidak ada blok baru
    h_held = victim.height()
    result(f"4 korban hanya peer jahat: sinkron ke rantai tertahan 115 "
           f"dalam {None if dt is None else round(dt,2)} dtk, tetap {h_held} "
           f"sementara jaringan jujur di 130 (tertinggal 15 blok)")
    check("4 korban tertahan di 115 selama eclipse", h_held == 115)
    t0 = time.time()
    victim.restart(peer=f"127.0.0.1:{honest_node.p2p}")
    dt = victim.wait_height(130, timeout=20)
    result(f"4 peer jujur disambungkan (restart --peer): korban pulih ke "
           f"{victim.height()} dalam {None if dt is None else round(dt,2)} dtk "
           f"(reorg kedalaman 5 dari fork jahat)")
    check("4 korban pulih ke 130 sesudah peer jujur", dt is not None)
    victim.stop(); evil.stop()

# ================= skenario 5: latensi/drop (dimulai duluan) =================
class Scenario5:
    def __init__(self, tmp, m110):
        print("\n== Skenario 5: latensi/packet loss (setup, jalan paralel) ==")
        self.chain120 = extend_honest(m110, 120)
        self.ext = extend_honest(self.chain120, 125)  # blok 121..125 jujur
        self.nodes = {}
        for name in "ABCD":
            self.nodes[name] = Node(os.path.join(tmp, f"lat-{name}"),
                                    chain=self.chain120)
        self._wire()
        self.t_start = self.nodes["C"].started_at

    def _wire(self, arm_drop=False):
        # proxy searah A->B->C->D + daftarkan tetangga berikutnya lewat
        # handshake klaim port proxy. Catatan baseline: relay balik
        # mengajarkan endpoint langsung tetangga, sehingga drop proxy
        # bisa dilewati jalur langsung; fase drop karena itu dimulai
        # sesudah restart semua node + wiring ulang (peer dikenal bersih).
        drop_once = {"done": False}
        def drop123(obj):
            # antar-node C++ sepakat enc1: blok relay tiba sebagai frame
            # {"type":"enc"} terenkripsi, proxy tidak bisa membaca isinya.
            # Frame enc pertama dari B ke C sesudah wiring adalah relay
            # blok123 (satu-satunya alasan B menyambung C di fase ini).
            if (arm_drop and obj.get("type") in ("enc", "block")
                    and not drop_once["done"]):
                drop_once["done"] = True
                return True
            return False
        self.proxies = {
            "AB": Proxy(self.nodes["B"].p2p, delay_s=0.25),
            "BC": Proxy(self.nodes["C"].p2p, delay_s=0.25, drop_pred=drop123),
            "CD": Proxy(self.nodes["D"].p2p, delay_s=0.25),
        }
        for node_name, proxy_name in (("A", "AB"), ("B", "BC"), ("C", "CD")):
            s, f, _ = handshake(self.nodes[node_name].p2p,
                                claimed_port=self.proxies[proxy_name].port)
            s.close()

    def inject(self, height):
        blk = self.ext[height]
        t0 = time.time()
        r = self.nodes["A"].post("/block", blk)
        assert r["ok"], (height, r)
        return t0

    def times_to(self, height, t0, timeout=15):
        times = {}
        deadline = time.time() + timeout
        while time.time() < deadline and len(times) < 4:
            for name, node in self.nodes.items():
                if name not in times:
                    try:
                        if node.height() >= height:
                            times[name] = round(time.time() - t0, 2)
                    except Exception:
                        pass
            time.sleep(0.05)
        return times

    def run_latency_and_drop(self):
        t0 = self.inject(121)
        times = self.times_to(121, t0)
        result(f"5 latensi 250ms/baris A->B->C->D blok121: waktu capai "
               f"tinggi121 {times} dtk")
        check("5 semua node konvergen blok121 lewat proxy latensi",
              len(times) == 4)
        t0 = self.inject(122)
        times = self.times_to(122, t0)
        result(f"5 blok122: waktu capai {times} dtk")
        # restart semua node (rantai 122 persisten) + wiring ulang supaya
        # satu-satunya jalur B->C adalah proxy pembuang; tanpa ini relay
        # balik mengajarkan endpoint langsung C ke B dan drop terlewati
        for p in self.proxies.values():
            p.stop()
        for nd in self.nodes.values():
            nd.restart()
        self._wire(arm_drop=True)
        self.t_start = self.nodes["C"].started_at
        result(f"5 restart+wiring ulang untuk fase drop: tinggi "
               f"{ {n: nd.height() for n, nd in self.nodes.items()} }")
        # drop blok123 di proxy BC
        self.t_drop = time.time()
        self.inject(123)
        time.sleep(4)
        h = {n: nd.height() for n, nd in self.nodes.items()}
        result(f"5 blok123 dibuang proxy BC (dropped={self.proxies['BC'].dropped}): "
               f"tinggi {h}")
        check("5 drop menahan C/D di 122, A/B maju 123",
              h == {"A": 123, "B": 123, "C": 122, "D": 122}, str(h))
        self.inject(124)
        time.sleep(4)
        h = {n: nd.height() for n, nd in self.nodes.items()}
        result(f"5 blok124 dirilis: tinggi {h} (C menyimpan 124 sbg orphan, "
               f"induk 123 hilang)")
        check("5 orphan 124 tidak menembus C yang kehilangan 123",
              h["C"] == 122 and h["D"] == 122 and h["B"] == 124, str(h))

    def finish(self):
        print("\n== Skenario 5: pemulihan ==")
        # C pulih sendiri lewat sinkron berkala 60 dtk dari peer dikenal (B)
        deadline = self.t_start + 80
        recovered = None
        while time.time() < deadline:
            if self.nodes["C"].height() >= 124:
                recovered = time.time() - self.t_drop
                break
            time.sleep(1.0)
        result(f"5 C pulih ke {self.nodes['C'].height()} lewat sinkron berkala "
               f"{None if recovered is None else round(recovered,1)} dtk sesudah drop; "
               f"D masih {self.nodes['D'].height()}")
        check("5 C pulih otonom lewat sinkron berkala", recovered is not None)
        # blok125: C menerima, D menyimpan orphan (induk 124 belum punya)
        t0 = self.inject(125)
        times = self.times_to(125, t0, timeout=10)
        h = {n: nd.height() for n, nd in self.nodes.items()}
        result(f"5 blok125: waktu capai {times}; tinggi {h}")
        # peer lain me-relay ulang blok yang hilang ke D: 123 lalu 124,
        # orphan 125 harus menyambung sendiri
        for height in (123, 124):
            s, f, _ = handshake(self.nodes["D"].p2p)
            send_msg(s, {"type": "block", "block": self.ext[height]})
            s.close(); time.sleep(0.5)
        dt = self.nodes["D"].wait_height(125, timeout=10)
        tips = {n: nd.get("/summary")["tip"] for n, nd in self.nodes.items()}
        result(f"5 D sesudah relay ulang 123+124: tinggi "
               f"{self.nodes['D'].height()} dalam {None if dt is None else round(dt,2)} dtk; "
               f"semua tip sama={len(set(tips.values())) == 1}")
        check("5 semua node konvergen tip sama tinggi125",
              dt is not None and len(set(tips.values())) == 1)
        for nd in self.nodes.values():
            nd.stop()
        for p in self.proxies.values():
            p.stop()

# ---- peer jahat sinkron berulang: strike dari jalur sync (paralel) ----
class SyncStrikeProbe:
    """Korban genesis hanya mengenal 3 endpoint peer jahat yang sama-sama
    menyajikan rantai PoW-palsu lebih berat. Sinkron awal + siklus
    berkala 60 dtk menyentuh ketiganya; sesudah 3 strike IP jahat harus
    kena ban (handshake inbound ditolak)."""
    def __init__(self, tmp, m110):
        fake = extend_honest(m110, 140, ATK.address)
        fake[115] = dict(fake[115], hash="000" + "f" * 61)
        self.evils = [EvilPeer(fake) for _ in range(3)]
        self.victim = Node(os.path.join(tmp, "sync-strike"),
                           peer=f"127.0.0.1:{self.evils[0].port}")
        for evil in self.evils[1:]:
            s, f, _ = handshake(self.victim.p2p, claimed_port=evil.port)
            s.close()
        self.t_start = self.victim.started_at

    def finish(self):
        deadline = self.t_start + 85
        banned = False
        while time.time() < deadline:
            try:
                s, f, _ = handshake(self.victim.p2p, timeout=3); s.close()
            except Exception:
                banned = True; break
            time.sleep(2.0)
        counts = [dict(e.counts) for e in self.evils]
        result(f"2H strike jalur sinkron: korban tinggi={self.victim.height()}; "
               f"get_blocks per peer jahat={[c['get_blocks'] for c in counts]}; "
               f"handshake inbound sesudahnya ditolak/ban={banned}")
        check("2H peer jahat jalur sinkron kena strike/ban", banned)
        self.victim.stop()
        for e in self.evils:
            e.stop()

def main():
    print(f"adversarial_sim: NOW0={NOW0} bin={BIN}")
    t_all = time.time()
    with tempfile.TemporaryDirectory() as tmp:
        p30 = honest_prefix30()
        m110 = mature_prefix110()
        honest130 = extend_honest(m110, 130)
        result(f"rantai dasar: prefix30 difficulty={diff_at(p30,30)} "
               f"tip_ts-NOW0={p30[-1]['timestamp']-NOW0}; mature110 "
               f"difficulty={diff_at(m110,110)}; jujur130 work={work(honest130)}")
        honest_node = Node(os.path.join(tmp, "honest"), chain=honest130)
        # yang butuh timer 60 dtk dimulai duluan, jalan paralel
        s5 = Scenario5(tmp, m110)
        s5.run_latency_and_drop()
        probe = SyncStrikeProbe(tmp, m110)
        scenario1(tmp, p30, m110)
        scenario2(tmp, m110, honest130, honest_node)
        scenario3(tmp, m110)
        scenario4(tmp, m110, honest130, honest_node)
        probe.finish()
        s5.finish()
        honest_node.stop()
    print(f"\n== adversarial_sim: {PASS} lolos, {FAIL} gagal, "
          f"total {time.time()-t_all:.1f} dtk ==")
    return 0 if FAIL == 0 else 1

if __name__ == "__main__":
    sys.exit(main())
