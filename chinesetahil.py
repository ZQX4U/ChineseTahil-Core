#!/usr/bin/env python3
# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

"""ChineseTahil Core - blockchain edukasi yang berfungsi penuh.

Fitur nyata: rantai blok terhubung hash sebelumnya, proof-of-work,
transaksi bertanda tangan ECDSA secp256k1, nonce anti-replay/double-spend,
mempool, validasi rantai penuh, penyimpanan persisten, dan node P2P
dengan sinkronisasi rantai terpanjang yang valid.
Tanpa dependensi eksternal. Untuk belajar, bukan untuk uang sungguhan.
"""
import copy, hashlib, ipaddress, json, os, random, secrets, socket, sys, threading, time
try:
    import fcntl
except ImportError:  # non-Unix: lock file tidak tersedia
    fcntl = None

# ---------- util ----------
def sha256(b: bytes) -> bytes: return hashlib.sha256(b).digest()
def sha256d(b: bytes) -> bytes: return sha256(sha256(b))
def canonical(obj) -> bytes: return json.dumps(obj, sort_keys=True, separators=(",", ":")).encode()
def strict_json_loads(data):
    """JSON ketat: tolak duplicate key (beda tafsir antar-implementasi),
    NaN/Infinity, dan nesting >64 tingkat (rantai sah hanya ~5 tingkat;
    nesting ribuan tingkat bisa membuat validator/serializer crash)."""
    raw = data if isinstance(data, (bytes, bytearray)) else str(data).encode()
    depth = 0; in_str = False; esc = False
    for byte in raw:
        c = chr(byte)
        if in_str:
            if esc: esc = False
            elif c == "\\": esc = True
            elif c == '"': in_str = False
        elif c == '"': in_str = True
        elif c in "[{":
            depth += 1
            if depth > 64: raise ValueError("JSON bersarang terlalu dalam")
        elif c in "]}":
            depth -= 1
    def no_dup(pairs):
        obj = {}
        for k, v in pairs:
            if k in obj: raise ValueError("duplicate key")
            obj[k] = v
        return obj
    def no_const(x): raise ValueError("konstanta JSON tidak valid")
    return json.loads(data, object_pairs_hook=no_dup, parse_constant=no_const)

B58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
def b58encode(b: bytes) -> str:
    n = int.from_bytes(b, "big"); s = ""
    while n: n, r = divmod(n, 58); s = B58[r] + s
    pad = len(b) - len(b.lstrip(b"\x00"))
    return "1" * pad + s
def b58decode(s: str) -> bytes:
    if not isinstance(s, str) or len(s) > 64: raise ValueError("base58 tidak valid")
    n = 0
    for c in s:
        if c not in B58: raise ValueError("base58 tidak valid")
        n = n * 58 + B58.index(c)
    pad = len(s) - len(s.lstrip("1"))
    body = n.to_bytes((n.bit_length() + 7) // 8, "big") if n else b""
    return b"\x00" * pad + body
def _is_int(v) -> bool:
    return isinstance(v, int) and not isinstance(v, bool)
def _is_hex(v, chars=None) -> bool:
    return isinstance(v, str) and (chars is None or len(v) == chars) \
        and all(c in "0123456789abcdefABCDEF" for c in v)

# ---------- ECDSA secp256k1 (murni, untuk edukasi) ----------
P = 0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F
N = 0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141
G = (0x79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798,
     0x483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8)
def _add(a, b):
    if a is None: return b
    if b is None: return a
    x1, y1 = a; x2, y2 = b
    if x1 == x2 and (y1 + y2) % P == 0: return None
    if a == b: m = (3 * x1 * x1) * pow(2 * y1, P - 2, P) % P
    else: m = (y2 - y1) * pow(x2 - x1, P - 2, P) % P
    x = (m * m - x1 - x2) % P
    return (x, (m * (x1 - x) - y1) % P)
def _mul(k, point=G):
    """Perkalian skalar secp256k1 koordinat Jacobian: satu invers modular
    di akhir, bukan satu per penjumlahan titik seperti affine murni
    (~200 ms -> belasan ms; verify ECDSA adalah jalur panas validator).
    Hasil identik dengan _add berulang; dibuktikan tes ekuivalensi."""
    k %= N
    if k == 0 or point is None: return None
    # akumulator Jacobian (X, Y, Z), titik dasar affine (mixed addition)
    ax, ay, az = 0, 1, 0  # tak-hingga
    bx, by = point
    for bit in bin(k)[2:]:
        # gandakan akumulator
        if az != 0 and ay != 0:
            y2 = ay * ay % P
            s_ = 4 * ax * y2 % P
            m_ = 3 * ax * ax % P
            ax, ay, az = (m_ * m_ - 2 * s_) % P, \
                (m_ * (s_ - (m_ * m_ - 2 * s_) % P) - 8 * y2 * y2) % P, \
                2 * ay * az % P
        elif az != 0:
            ax, ay, az = 0, 1, 0
        if bit == "1":
            if az == 0:
                ax, ay, az = bx, by, 1
            else:
                z2 = az * az % P
                u2 = bx * z2 % P
                s2 = by * az % P * z2 % P
                h = (u2 - ax) % P
                r_ = (s2 - ay) % P
                if h == 0:
                    if r_ != 0:
                        ax, ay, az = 0, 1, 0  # P + (-P) = tak-hingga
                    else:  # P + P: gandakan titik dasar
                        y2 = by * by % P
                        s_ = 4 * bx * y2 % P
                        m_ = 3 * bx * bx % P
                        ax = (m_ * m_ - 2 * s_) % P
                        ay = (m_ * (s_ - ax) - 8 * y2 * y2) % P
                        az = 2 * by % P
                else:
                    hh = h * h % P
                    hhh = h * hh % P
                    v = ax * hh % P
                    ax = (r_ * r_ - hhh - 2 * v) % P
                    ay = (r_ * (v - ax) - ay * hhh) % P
                    az = az * h % P
    if az == 0: return None
    zinv = pow(az, P - 2, P)
    zinv2 = zinv * zinv % P
    return (ax * zinv2 % P, ay * zinv2 % P * zinv % P)

class Wallet:
    def __init__(self, priv=None):
        if priv is None: priv = secrets.randbelow(N - 1) + 1
        if not _is_int(priv) or not (1 <= priv < N): raise ValueError("kunci privat di luar rentang secp256k1")
        self.priv = priv
        x, y = _mul(self.priv)
        self.pub = (b"\x02" if y % 2 == 0 else b"\x03") + x.to_bytes(32, "big")
        payload = sha256(self.pub)[:20]
        self.address = "CT" + b58encode(payload + sha256d(payload)[:4])
    @property
    def priv_hex(self): return format(self.priv, "064x")
    @classmethod
    def from_hex(cls, h):
        if not _is_hex(h, 64): raise ValueError("private key harus 64 hex")
        return cls(int(h, 16))
    def sign(self, digest: bytes):
        if not isinstance(digest, (bytes, bytearray)) or len(digest) != 32:
            raise ValueError("digest harus 32 byte")
        # nonce deterministik RFC6979 (HMAC-SHA256), anti kebocoran kunci dari RNG lemah
        import hmac as _hmac
        z = int.from_bytes(digest, "big")
        bx = self.priv.to_bytes(32, "big") + (z % N).to_bytes(32, "big")
        v = b"\x01" * 32
        kk = b"\x00" * 32
        kk = _hmac.new(kk, v + b"\x00" + bx, hashlib.sha256).digest()
        v = _hmac.new(kk, v, hashlib.sha256).digest()
        kk = _hmac.new(kk, v + b"\x01" + bx, hashlib.sha256).digest()
        v = _hmac.new(kk, v, hashlib.sha256).digest()
        while True:
            v = _hmac.new(kk, v, hashlib.sha256).digest()
            k = int.from_bytes(v, "big")
            if not (1 <= k < N):
                kk = _hmac.new(kk, v + b"\x00", hashlib.sha256).digest()
                v = _hmac.new(kk, v, hashlib.sha256).digest()
                continue
            r = _mul(k)[0] % N
            if r == 0: continue
            s = pow(k, N - 2, N) * (z + r * self.priv) % N
            if s == 0: continue
            if s > N // 2: s = N - s
            return r, s

def pub_to_address(pub_hex: str) -> str:
    if not _is_hex(pub_hex, 66): raise ValueError("pubkey harus 33 byte hex")
    payload = sha256(bytes.fromhex(pub_hex))[:20]
    return "CT" + b58encode(payload + sha256d(payload)[:4])
def valid_address(addr) -> bool:
    try:
        if not isinstance(addr, str) or not addr.startswith("CT") or len(addr) > 40: return False
        raw = b58decode(addr[2:])
        # kanonik: tolak leading-'1' berlebih / representasi ganda alamat yang sama
        return len(raw) == 24 and sha256d(raw[:20])[:4] == raw[20:] \
            and addr == "CT" + b58encode(raw)
    except Exception:
        return False
def verify_sig(pub_hex, digest, r, s) -> bool:
    if not _is_int(r) or not _is_int(s): return False
    if not (1 <= r < N and 1 <= s <= N // 2): return False  # low-S anti-malleability
    if not _is_hex(pub_hex, 66): return False
    if not isinstance(digest, (bytes, bytearray)) or len(digest) != 32: return False
    pub = bytes.fromhex(pub_hex)
    if pub[0] not in (2, 3): return False
    x = int.from_bytes(pub[1:], "big")
    if x >= P: return False
    y2 = (pow(x, 3, P) + 7) % P
    y = pow(y2, (P + 1) // 4, P)
    if pow(y, 2, P) != y2: return False  # titik harus benar-benar di kurva
    if (y % 2 == 0) != (pub[0] == 2): y = P - y
    z = int.from_bytes(digest, "big")
    w = pow(s, N - 2, N)
    point = _add(_mul(z * w % N), _mul(r * w % N, (x, y)))
    return point is not None and point[0] % N == r

# ---------- transaksi & blok ----------
UNIT = 1000  # 1 CT = 10 mace = 100 candareen = 1000 li
REWARD = 50 * UNIT
HALVING_INTERVAL = 10_000
MAX_SUPPLY = 1_000_000 * UNIT
def _scheduled(height):
    halvings = height // HALVING_INTERVAL
    return REWARD >> halvings if halvings < 16 else 0
def _issued_before(height):
    if height <= 0: return 0
    total = 0
    # era >= 16 reward-nya 0: batasi loop supaya tinggi raksasa tidak
    # membuat perhitungan reward berputar tanpa akhir (DoS CPU)
    for era in range(min(height // HALVING_INTERVAL, 16)):
        total += (REWARD >> era) * HALVING_INTERVAL
    return total + _scheduled(height) * (height % HALVING_INTERVAL)
def block_reward(height):
    return max(0, min(_scheduled(height), MAX_SUPPLY - _issued_before(height)))
DIFFICULTY = 4  # kesulitan awal: jumlah nol hex di awal hash
TARGET_BLOCK_TIME = 60  # detik per blok
MAX_TX_PER_BLOCK = 100
COINBASE_MATURITY = 100  # reward blok N baru bisa dibelanjakan di blok N+100 (seperti Bitcoin)
MAX_BLOCK_BYTES = 256 * 1024  # batas ukuran blok byte (seperti block weight Bitcoin), di atas 100 tx sah
MEMPOOL_EXPIRY_SECONDS = 72 * 3600  # kebijakan mempool: tx basi kedaluwarsa (Bitcoin 336 jam)
MAX_ORPHAN_BLOCKS = 64
MAX_KNOWN_PEERS = 256
SYNC_BATCH_BLOCKS = 200  # sinkron per-batch, rantai besar tidak mentok batas pesan 10 MB
MAX_MEMPOOL = 1000
MAX_MEMPOOL_PER_SENDER = 25  # kebijakan anti-spam mempool (bukan aturan konsensus)
MAX_CHAIN_BLOCKS = 1_000_000
MAX_NONCE = 2**63 - 1  # cocok long long C++/Java, anti overflow lintas implementasi
MAX_MSG_BYTES = 10 * 1024 * 1024
MAX_PEERS = 32
API_PORT = 8333   # API HTTP/HTTPS gateway wallet+explorer (di belakang Caddy)
P2P_PORT = 8334   # P2P antar-node, seperti port P2P Bitcoin terpisah dari RPC
NETWORK_MAGIC = "CTAHIL"  # penanda jaringan di handshake, tolak peer jaringan lain
PROTOCOL_VERSION = 1
MAX_CONN_PER_IP = 4
BAN_STRIKES = 3
BAN_SECONDS = 600
P2P_RATE_PER_MIN = 60
TX_KEYS = {"sender", "recipient", "amount", "fee", "nonce", "pubkey", "sig", "txid"}
COINBASE_KEYS = {"sender", "recipient", "amount", "nonce", "pubkey", "sig", "txid"}
MIN_FEE = 1  # li; fee minimum konsensus untuk tx biasa
FEE_TIERS = ((100, 2), (300, 5), (600, 10))  # (isi mempool >=, fee rekomendasi li)
def recommended_fee(mempool_size):
    """Kebijakan mempool (bukan konsensus): fee rekomendasi menurut
    keramaian mempool. Blok tertambang tetap sah dengan fee MIN_FEE."""
    fee = MIN_FEE
    for threshold, tier_fee in FEE_TIERS:
        if mempool_size >= threshold: fee = tier_fee
    return fee
BLOCK_KEYS = {"index", "timestamp", "prev_hash", "txs", "merkle_root", "nonce", "difficulty", "hash"}
RETARGET_INTERVAL = 10  # blok
def next_difficulty(blocks):
    """Kesulitan menyesuaikan otomatis tiap 10 blok menuju 60 detik/blok."""
    if not blocks: return DIFFICULTY
    if len(blocks) < RETARGET_INTERVAL + 1:
        return blocks[-1]["difficulty"]
    if len(blocks) % RETARGET_INTERVAL != 1:
        return blocks[-1]["difficulty"]
    window = blocks[-RETARGET_INTERVAL:]
    elapsed = window[-1]["timestamp"] - window[0]["timestamp"]
    expected = TARGET_BLOCK_TIME * (RETARGET_INTERVAL - 1)
    d = blocks[-1]["difficulty"]
    if elapsed < expected // 2:
        d += 1
    elif elapsed > expected * 2:
        d -= 1
    return max(3, min(8, d))

def tx_digest(tx) -> bytes:
    return sha256d(canonical({k: tx[k] for k in ("sender", "recipient", "amount", "fee", "nonce", "pubkey")}))
def make_tx(wallet: Wallet, recipient: str, amount: int, nonce: int, fee: int = MIN_FEE):
    tx = {"sender": wallet.address, "recipient": recipient, "amount": amount,
          "fee": fee, "nonce": nonce, "pubkey": wallet.pub.hex()}
    r, s = wallet.sign(tx_digest(tx))
    tx["sig"] = [format(r, "064x"), format(s, "064x")]
    tx["txid"] = tx_digest(tx).hex()
    return tx
def coinbase(recipient: str, height: int, fees: int = 0):
    # skema coinbase TIDAK berubah (tanpa fee) supaya genesis identik;
    # amount = reward emisi + total fee tx biasa blok itu (daur ulang)
    tx = {"sender": "COINBASE", "recipient": recipient, "amount": block_reward(height) + fees,
          "nonce": height, "pubkey": "", "sig": []}
    tx["txid"] = sha256d(canonical(tx)).hex()
    return tx
def merkle_root(txs) -> str:
    layer = [bytes.fromhex(t["txid"]) for t in txs] or [sha256(b"empty")]
    while len(layer) > 1:
        if len(layer) % 2: layer.append(layer[-1])
        layer = [sha256d(layer[i] + layer[i + 1]) for i in range(0, len(layer), 2)]
    return layer[0].hex()
def block_hash(block) -> str:
    head = {k: block[k] for k in ("index", "timestamp", "prev_hash", "merkle_root", "nonce", "difficulty")}
    return sha256d(canonical(head)).hex()
def _find_nonce(block):
    """Cari nonce PoW dengan template JSON kanonik langsung (identik byte
    dengan canonical(head) di block_hash, dibuktikan tes), tanpa
    json.dumps ulang tiap percobaan nonce."""
    target = "0" * block["difficulty"]
    template = ('{"difficulty":%d,"index":%d,"merkle_root":"%s","nonce":%%d,'
                '"prev_hash":"%s","timestamp":%d}'
                % (block["difficulty"], block["index"], block["merkle_root"],
                   block["prev_hash"], block["timestamp"]))
    nonce = 0
    while True:
        h = sha256d((template % nonce).encode()).hex()
        if h.startswith(target):
            return nonce, h
        nonce += 1
_GENESIS = None
def genesis():
    # cache: menghitung ulang PoW genesis tiap validate() = amplifikasi DoS
    global _GENESIS
    if _GENESIS is None:
        tx = coinbase("CTGENESISBURNADDRESS00000000000000", 0)
        b = {"index": 0, "timestamp": 1735689600, "prev_hash": "0" * 64,
             "txs": [tx], "merkle_root": merkle_root([tx]), "nonce": 0, "difficulty": DIFFICULTY}
        b["nonce"], b["hash"] = _find_nonce(b)
        _GENESIS = b
    return copy.deepcopy(_GENESIS)

class Chain:
    def __init__(self, path=None):
        self.path = path
        self.lock = threading.RLock()  # API/P2P multi-thread: cegah race double-spend
        self.blocks = [genesis()]
        self.mempool = []
        self._mempool_seen = {}
        self._disk_stamp = None
        self._disk_corrupt = False  # file rantai ada tapi rusak/tidak valid
        if path:
            self.reload_if_changed(force=True)
    # --- berbagi file rantai antar-proses (API 8333 dan P2P 8334) ---
    @property
    def _mempool_path(self):
        return self.path + ".mempool.json" if self.path else None
    def _stamp(self):
        try:
            st = os.stat(self.path)
            return (st.st_mtime_ns, st.st_size)
        except OSError:
            return None
    def _file_lock(self):
        """Context manager flock eksklusif di <chain>.lock (serialisasi antar-proses)."""
        import contextlib
        @contextlib.contextmanager
        def cm():
            if not self.path or fcntl is None:
                yield; return
            os.makedirs(os.path.dirname(os.path.abspath(self.path)), exist_ok=True)
            fd = os.open(self.path + ".lock", os.O_CREAT | os.O_RDWR, 0o600)
            try:
                fcntl.flock(fd, fcntl.LOCK_EX)
                yield
            finally:
                fcntl.flock(fd, fcntl.LOCK_UN); os.close(fd)
        return cm()
    def _read_disk(self):
        blocks, mempool = None, []
        if self.path and os.path.exists(self.path):
            if os.path.getsize(self.path) > 100 * 1024 * 1024: raise ValueError("file rantai terlalu besar")
            with open(self.path) as f: blocks = strict_json_loads(f.read())
        mp = self._mempool_path
        if mp and os.path.exists(mp) and os.path.getsize(mp) <= 10 * 1024 * 1024:
            try:
                with open(mp) as f: mempool = strict_json_loads(f.read())
            except Exception:
                mempool = []
        return blocks, mempool if isinstance(mempool, list) else []
    def _sync_mempool_seen(self):
        # _mempool_seen hanya untuk tx yang masih di mempool: tanpa dibersihkan
        # ia tumbuh tanpa batas selama node hidup (kebocoran memori)
        now = time.time()
        self._mempool_seen = {t["txid"]: self._mempool_seen.get(t["txid"], now)
                              for t in self.mempool
                              if isinstance(t, dict) and "txid" in t}
    def _disk_chain_acceptable(self, saved):
        """Rantai dari disk wajib memenuhi fork-choice yang sama seperti P2P:
        work lebih besar (atau tip sama persis untuk gabung mempool) dan
        reorg tidak lebih dalam dari 100 blok. Tanpa ini, proses basi yang
        menimpa file bisa memaksa reorg dalam / flip fork equal-work yang
        ditolak jalur P2P. Pengecualian: rantai lokal masih genesis saja
        (baru start) selalu boleh memuat rantai disk yang valid."""
        if not isinstance(saved, list) or not saved: return False
        if len(self.blocks) <= 1: return True
        common = self._common_prefix(saved)
        if len(self.blocks) - common > 100: return False
        saved_work, local_work = self.work(saved), self.work(self.blocks)
        if saved_work < local_work: return False
        if saved_work == local_work and saved[-1]["hash"] != self.tip["hash"]:
            return False
        return True
    def reload_if_changed(self, force=False):
        """Ambil rantai+mempool terbaru dari disk bila proses lain (API/P2P) mengubahnya."""
        if not self.path: return False
        if not force and self._stamp() == self._disk_stamp: return False
        try:
            with self._file_lock():
                saved, saved_mempool = self._read_disk()
                stamp = self._stamp()
        except Exception:
            # file rusak: pertahankan rantai di memori, tandai korup supaya
            # save() menolak menimpanya (rantai asli tidak hilang diam-diam)
            if not self._disk_corrupt:
                print(f"[Chain] PERINGATAN: file rantai {self.path} rusak, "
                      "tidak akan ditimpa; periksa/pulihkan manual", file=sys.stderr, flush=True)
            self._disk_corrupt = True
            return False
        if saved is None:
            with self.lock:
                self._disk_stamp = stamp
                self._disk_corrupt = False
            return False
        if not self.validate(saved, _trusted=self._common_prefix(saved)):
            if not self._disk_corrupt:
                print(f"[Chain] PERINGATAN: file rantai {self.path} tidak valid, "
                      "tidak akan ditimpa; periksa/pulihkan manual", file=sys.stderr, flush=True)
            self._disk_corrupt = True
            return False
        self._disk_corrupt = False
        with self.lock:
            if not self._disk_chain_acceptable(saved):
                self._disk_stamp = stamp
                return False
            changed = saved[-1]["hash"] != self.tip["hash"]
            self.blocks = saved
            balances, nonces = self.state(spendable_at=self.tip["index"] + 1)
            keep = []
            for t in saved_mempool[:MAX_MEMPOOL]:
                if isinstance(t, dict) and self.check_tx(t, balances, nonces):
                    keep.append(t)
                    balances[t["sender"]] -= t["amount"] + t["fee"]
                    balances[t["recipient"]] = balances.get(t["recipient"], 0) + t["amount"]
                    nonces[t["sender"]] = t["nonce"] + 1
            # gabung mempool lokal yang belum ada di disk
            known = {t["txid"] for t in keep}
            for t in self.mempool:
                if t["txid"] not in known and self.check_tx(t, balances, nonces):
                    keep.append(t); known.add(t["txid"])
                    balances[t["sender"]] -= t["amount"] + t["fee"]
                    balances[t["recipient"]] = balances.get(t["recipient"], 0) + t["amount"]
                    nonces[t["sender"]] = t["nonce"] + 1
            self.mempool = keep
            self._sync_mempool_seen()
            self._cache_key = None
            self._disk_stamp = stamp
            return changed
    @property
    def tip(self): return self.blocks[-1]
    def state(self, blocks=None, spendable_at=None):
        """Saldo+nonce. spendable_at=tinggi blok tempat tx akan masuk:
        coinbase blok N hanya dihitung bila N+COINBASE_MATURITY <= spendable_at.
        Tanpa spendable_at, saldo total (termasuk belum matang)."""
        balances, nonces = {}, {}
        for b in (blocks or self.blocks):
            for tx in b["txs"]:
                if tx["sender"] != "COINBASE":
                    balances[tx["sender"]] = balances.get(tx["sender"], 0) - tx["amount"] - tx["fee"]
                    nonces[tx["sender"]] = tx["nonce"] + 1
                    balances[tx["recipient"]] = balances.get(tx["recipient"], 0) + tx["amount"]
                elif spendable_at is None or b["index"] + COINBASE_MATURITY <= spendable_at:
                    balances[tx["recipient"]] = balances.get(tx["recipient"], 0) + tx["amount"]
        return balances, nonces
    def balance(self, addr): return self.state()[0].get(addr, 0)
    def balance_detail(self, addr):
        """Total, matang (bisa dibelanjakan di blok berikutnya), belum matang.
        Satu lintasan rantai, bukan tiga kali state() penuh."""
        total = mature = 0
        spendable_at = self.tip["index"] + 1
        for b in self.blocks:
            for tx in b["txs"]:
                if tx["sender"] == "COINBASE":
                    if tx["recipient"] == addr:
                        total += tx["amount"]
                        if b["index"] + COINBASE_MATURITY <= spendable_at:
                            mature += tx["amount"]
                else:
                    if tx["sender"] == addr:
                        total -= tx["amount"] + tx["fee"]; mature -= tx["amount"] + tx["fee"]
                    if tx["recipient"] == addr:
                        total += tx["amount"]; mature += tx["amount"]
        spendable = mature
        for tx in self.mempool:
            if tx["sender"] == addr: spendable -= tx["amount"] + tx["fee"]
        return {"balance": total, "spendable": max(0, spendable),
                "immature": max(0, total - mature),
                "maturity_blocks": COINBASE_MATURITY, "height": self.tip["index"]}
    def next_nonce(self, addr):
        _, nonces = self.state()
        n = nonces.get(addr, 0)
        for tx in self.mempool:
            if tx["sender"] == addr: n = max(n, tx["nonce"] + 1)
        return n
    def check_tx(self, tx, balances, nonces):
        return self.check_tx_reason(tx, balances, nonces) is None
    def check_tx_reason(self, tx, balances, nonces):
        """None bila sah; 'sig' bila tanda tangan rusak; 'reject' selain itu.
        Cek murah (skema, nonce, saldo) WAJIB sebelum verify ECDSA yang
        mahal (~150 ms murni Python): kalau tidak, flood tx saldo-0 dari
        wallet buatan penyerang membakar CPU node (amplifikasi DoS)."""
        # skema ketat dulu: input tak tepercaya tidak boleh membuat validator crash
        if not isinstance(tx, dict) or set(tx.keys()) != TX_KEYS: return "reject"
        if tx["sender"] == "COINBASE": return "reject"
        if not valid_address(tx["sender"]) or not valid_address(tx["recipient"]): return "reject"
        if not _is_int(tx["amount"]) or tx["amount"] <= 0 or tx["amount"] > MAX_SUPPLY: return "reject"
        if not _is_int(tx["fee"]) or not (MIN_FEE <= tx["fee"] <= MAX_SUPPLY): return "reject"
        if tx["amount"] + tx["fee"] > MAX_SUPPLY: return "reject"
        if not _is_int(tx["nonce"]) or not (0 <= tx["nonce"] <= MAX_NONCE): return "reject"
        if not _is_hex(tx["pubkey"], 66): return "reject"
        if not isinstance(tx["sig"], list) or len(tx["sig"]) != 2 \
                or not all(_is_hex(x, 64) for x in tx["sig"]): return "reject"
        if not _is_hex(tx["txid"], 64): return "reject"
        if pub_to_address(tx["pubkey"]) != tx["sender"]: return "reject"
        if tx["nonce"] != nonces.get(tx["sender"], 0): return "reject"
        if balances.get(tx["sender"], 0) < tx["amount"] + tx["fee"]: return "reject"
        digest = tx_digest(tx)
        if tx["txid"] != digest.hex(): return "sig"
        r, s = int(tx["sig"][0], 16), int(tx["sig"][1], 16)
        if not verify_sig(tx["pubkey"], digest, r, s): return "sig"
        return None
    def _pending_state(self):
        # cache saldo+nonce mempool, diperbarui inkremental (anti flood O(n^2))
        key = (self.tip["hash"], len(self.mempool))
        if getattr(self, "_cache_key", None) != key:
            balances, nonces = self.state(spendable_at=self.tip["index"] + 1)
            for pending in self.mempool:
                balances[pending["sender"]] -= pending["amount"] + pending["fee"]
                balances[pending["recipient"]] = balances.get(pending["recipient"], 0) + pending["amount"]
                nonces[pending["sender"]] = pending["nonce"] + 1
            self._cache = (balances, nonces)
            self._cache_key = key
        return self._cache
    def _prune_mempool(self):
        now = time.time()
        keep = []
        for t in self.mempool:
            seen = self._mempool_seen.setdefault(t["txid"], now)
            if now - seen <= MEMPOOL_EXPIRY_SECONDS: keep.append(t)
            else: self._mempool_seen.pop(t["txid"], None)
        if len(keep) != len(self.mempool):
            self.mempool = keep; self._cache_key = None
    def add_tx(self, tx):
        return self.add_tx_reason(tx) == "ok"
    def add_tx_reason(self, tx):
        """'ok' diterima; 'sig' tanda tangan rusak (misbehavior peer);
        'reject' ditolak biasa (nonce/saldo/duplikat/batas)."""
        with self.lock:
            if self._disk_corrupt: return "reject"
            self._prune_mempool()
            if not isinstance(tx, dict): return "reject"
            if len(self.mempool) >= MAX_MEMPOOL: return "reject"
            if any(t["txid"] == tx.get("txid") for t in self.mempool): return "reject"
            if sum(1 for t in self.mempool if t["sender"] == tx.get("sender")) >= MAX_MEMPOOL_PER_SENDER:
                return "reject"
            # kebijakan fee mempool: di bawah tier keramaian = penolakan
            # biasa (bukan strike sig); cek murah sebelum ECDSA
            if _is_int(tx.get("fee")) and MIN_FEE <= tx["fee"] < recommended_fee(len(self.mempool)):
                return "reject"
            balances, nonces = self._pending_state()
            reason = self.check_tx_reason(tx, balances, nonces)
            if reason is not None: return reason
            balances[tx["sender"]] -= tx["amount"] + tx["fee"]
            balances[tx["recipient"]] = balances.get(tx["recipient"], 0) + tx["amount"]
            nonces[tx["sender"]] = tx["nonce"] + 1
            self.mempool.append(tx)
            self._mempool_seen[tx["txid"]] = time.time()
            self._cache_key = (self.tip["hash"], len(self.mempool))
            self._save_mempool()
            return "ok"
    def mine(self, miner_address):
        if not valid_address(miner_address): raise ValueError("alamat miner tidak valid")
        with self.lock:
            # saring mempool basi/invalid (mis. sesudah reorg): miner tidak boleh
            # menciptakan blok invalid lalu menyimpannya sebagai rantai lokal
            balances, nonces = self.state(spendable_at=self.tip["index"] + 1)
            # prioritas fee tertinggi dulu; tx hanya eligible bila nonce-nya
            # urutan berikutnya bagi pengirim dan saldo cukup amount+fee
            chosen, seen, bad = [], set(), set()
            remaining = [tx for tx in self.mempool if isinstance(tx, dict)]
            remaining.sort(key=lambda t: -(t["fee"] if _is_int(t.get("fee")) else 0))
            while len(chosen) < MAX_TX_PER_BLOCK - 1:
                picked = None
                for tx in remaining:
                    if tx.get("txid") in seen or tx.get("txid") in bad: continue
                    # cek murah dulu supaya sig tx yang belum eligible
                    # (nonce/saldo) tidak diverifikasi berulang
                    if not _is_int(tx.get("fee")) or not _is_int(tx.get("amount")): continue
                    if tx.get("nonce") != nonces.get(tx.get("sender"), 0): continue
                    if balances.get(tx.get("sender"), 0) < tx["amount"] + tx["fee"]: continue
                    if self.check_tx(tx, balances, nonces):
                        picked = tx; break
                    bad.add(tx.get("txid"))  # eligible tapi tidak sah: jangan coba lagi
                if picked is None: break
                chosen.append(picked); seen.add(picked["txid"])
                balances[picked["sender"]] -= picked["amount"] + picked["fee"]
                balances[picked["recipient"]] = balances.get(picked["recipient"], 0) + picked["amount"]
                nonces[picked["sender"]] = picked["nonce"] + 1
            total_fees = sum(tx["fee"] for tx in chosen)
            txs = [coinbase(miner_address, self.tip["index"] + 1, total_fees)] + chosen
            # timestamp wajib > median-time-past: dua blok dalam detik yang
            # sama tidak boleh membuat miner menghasilkan blok invalid
            prev_ts = sorted(x["timestamp"] for x in self.blocks[-11:])
            ts = max(int(time.time()), prev_ts[len(prev_ts) // 2] + 1)
            b = {"index": self.tip["index"] + 1, "timestamp": ts,
                 "prev_hash": self.tip["hash"], "txs": txs,
                 "merkle_root": merkle_root(txs), "nonce": 0, "difficulty": next_difficulty(self.blocks)}
            b["nonce"], b["hash"] = _find_nonce(b)
            if not self.validate(self.blocks + [b], _trusted=len(self.blocks)):
                raise ValueError("blok hasil mining tidak valid, tidak disimpan")
            old_mempool = self.mempool
            self.blocks.append(b)
            included = {t["txid"] for t in chosen}
            self.mempool = [t for t in self.mempool
                            if not (isinstance(t, dict) and t.get("txid") in included)]
            self._sync_mempool_seen()
            self._cache_key = None
            try:
                self.save()
            except Exception:
                self.blocks.pop(); self.mempool = old_mempool
                self._sync_mempool_seen(); self._cache_key = None
                raise
            return b
    def _common_prefix(self, blocks):
        """Blok awal yang PERSIS sama (isi penuh, bukan cuma hash: hash tidak
        mencakup sig) dengan rantai lokal yang sudah tervalidasi."""
        n = 0
        for a, b in zip(self.blocks, blocks):
            try:
                if a != b: break
            except RecursionError:
                break  # struktur bersarang jahat: anggap beda, validator menolak
            n += 1
        return n
    def validate(self, blocks, _trusted=0) -> bool:
        # _trusted: blok awal yang persis sama dengan rantai lokal tervalidasi;
        # lewati verify sig/PoW-nya (anti DoS validasi ulang O(n) tiap blok baru),
        # state saldo/nonce/maturity tetap dibangun ulang dari awal.
        if not isinstance(blocks, list) or not blocks or len(blocks) > MAX_CHAIN_BLOCKS: return False
        try:
            if blocks[0] != genesis(): return False
        except RecursionError:
            return False
        balances, nonces, seen_txids = {}, {}, set()
        immature = []  # (tinggi_matang, penerima, jumlah) coinbase belum matang
        for i, b in enumerate(blocks):
            if i < _trusted:
                still = []
                for mature_at, recip, amt in immature:
                    if mature_at <= i: balances[recip] = balances.get(recip, 0) + amt
                    else: still.append((mature_at, recip, amt))
                immature = still
                for tx in b["txs"][1:]:
                    balances[tx["sender"]] -= tx["amount"] + tx["fee"]
                    balances[tx["recipient"]] = balances.get(tx["recipient"], 0) + tx["amount"]
                    nonces[tx["sender"]] = tx["nonce"] + 1
                seen_txids.update(t["txid"] for t in b["txs"])
                immature.append((i + COINBASE_MATURITY, b["txs"][0]["recipient"], b["txs"][0]["amount"]))
                continue
            if not isinstance(b, dict) or set(b.keys()) != BLOCK_KEYS: return False
            if not _is_int(b["index"]) or not _is_int(b["timestamp"]) \
                    or not _is_int(b["nonce"]) or not _is_int(b["difficulty"]): return False
            if not (0 <= b["nonce"] <= MAX_NONCE) or not (3 <= b["difficulty"] <= 8): return False
            if b["timestamp"] < 1735689600: return False
            if not all(_is_hex(b[k], 64) for k in ("prev_hash", "merkle_root", "hash")): return False
            if not isinstance(b["txs"], list) or not (1 <= len(b["txs"]) <= MAX_TX_PER_BLOCK): return False
            if b["index"] != i: return False
            if i and b["prev_hash"] != blocks[i - 1]["hash"]: return False
            # skema tx dulu sebelum merkle: tx rusak tidak boleh membuat validator crash
            for pos, t in enumerate(b["txs"]):
                if not isinstance(t, dict) or set(t.keys()) != (COINBASE_KEYS if pos == 0 else TX_KEYS): return False
                if not _is_hex(t["txid"], 64): return False
            try:
                if len(canonical(b)) > MAX_BLOCK_BYTES: return False
            except (RecursionError, ValueError, TypeError):
                return False  # nesting dalam / surrogate: tolak, jangan crash
            if b["merkle_root"] != merkle_root(b["txs"]): return False
            if block_hash(b) != b["hash"]: return False
            if not b["hash"].startswith("0" * b["difficulty"]): return False
            if i and b["difficulty"] != next_difficulty(blocks[:i]): return False
            if len(b["txs"]) > MAX_TX_PER_BLOCK: return False
            if b["timestamp"] > int(time.time()) + 7200: return False
            if i:
                prev_ts = sorted(x["timestamp"] for x in blocks[max(0, i - 11):i])
                # median-time-past Bitcoin: timestamp wajib > median, bukan >=
                if b["timestamp"] <= prev_ts[len(prev_ts) // 2]: return False
            cb = b["txs"][0]
            if not isinstance(cb, dict) or set(cb.keys()) != COINBASE_KEYS: return False
            if cb["sender"] != "COINBASE" or cb["pubkey"] != "" or cb["sig"] != []: return False
            if not _is_int(cb["amount"]) or not _is_int(cb["nonce"]): return False
            total_fees = 0
            for t in b["txs"][1:]:
                if not _is_int(t["fee"]) or not (MIN_FEE <= t["fee"] <= MAX_SUPPLY): return False
                total_fees += t["fee"]
            if cb["amount"] != block_reward(i) + total_fees or cb["nonce"] != i: return False
            if i and not valid_address(cb["recipient"]): return False
            if not _is_hex(cb["txid"], 64): return False
            txids = [t.get("txid") if isinstance(t, dict) else None for t in b["txs"]]
            if len(set(txids)) != len(txids): return False
            if seen_txids.intersection(txids): return False  # txid unik global, anti-replay lintas blok
            seen_txids.update(txids)
            if cb["txid"] != sha256d(canonical({k: cb[k] for k in ("sender", "recipient", "amount", "nonce", "pubkey", "sig")})).hex(): return False
            # coinbase blok N matang di blok N+100: lepas yang sudah matang
            still = []
            for mature_at, recip, amt in immature:
                if mature_at <= i: balances[recip] = balances.get(recip, 0) + amt
                else: still.append((mature_at, recip, amt))
            immature = still
            for tx in b["txs"][1:]:
                if not self.check_tx(tx, balances, nonces): return False
                balances[tx["sender"]] -= tx["amount"] + tx["fee"]
                balances[tx["recipient"]] = balances.get(tx["recipient"], 0) + tx["amount"]
                nonces[tx["sender"]] = tx["nonce"] + 1
            cb = b["txs"][0]
            immature.append((i + COINBASE_MATURITY, cb["recipient"], cb["amount"]))
        return True
    def work(self, blocks):
        return sum(16 ** b["difficulty"] for b in blocks)
    def replace(self, blocks) -> bool:
        with self.lock:
            # pra-cek murah sebelum validasi penuh yang mahal (anti DoS CPU):
            # bentuk dasar, kedalaman reorg, dan total work harus lebih besar
            if not isinstance(blocks, list) or not blocks or len(blocks) > MAX_CHAIN_BLOCKS:
                return False
            # prefix bersama dihitung dari isi PERSIS sama, bukan cuma hash
            # (hash blok tidak mencakup sig tx: prefix ber-hash sama tapi sig
            # dirusak tidak boleh ikut dipercaya validasi suffix)
            common = self._common_prefix(blocks)
            if len(self.blocks) - common > 100: return False
            try:
                cand_work = sum(16 ** b["difficulty"] for b in blocks
                                if _is_int(b.get("difficulty")) and 3 <= b["difficulty"] <= 8)
                if cand_work <= self.work(self.blocks): return False
            except Exception:
                return False
            if not self.validate(blocks, _trusted=common): return False
            old_blocks, old_mempool = self.blocks, self.mempool
            self.blocks = blocks
            included = {t["txid"] for b in blocks for t in b["txs"]}
            # buang tx mempool yang jadi invalid sesudah reorg
            balances, nonces = self.state(spendable_at=self.tip["index"] + 1)
            keep = []
            for t in self.mempool:
                if isinstance(t, dict) and t.get("txid") in included: continue
                if self.check_tx(t, balances, nonces):
                    keep.append(t)
                    balances[t["sender"]] -= t["amount"] + t["fee"]
                    balances[t["recipient"]] = balances.get(t["recipient"], 0) + t["amount"]
                    nonces[t["sender"]] = t["nonce"] + 1
            self.mempool = keep
            self._sync_mempool_seen()
            self._cache_key = None
            try:
                self.save()
            except Exception:
                self.blocks, self.mempool = old_blocks, old_mempool
                self._sync_mempool_seen(); self._cache_key = None
                raise
            return True
    def _atomic_write(self, path, obj):
        # tmp unik + O_EXCL|O_NOFOLLOW: symlink tmp jahat tidak boleh
        # mengarahkan penulisan menimpa file lain (mis. wallet.json)
        tmp = f"{path}.tmp.{os.getpid()}.{secrets.token_hex(6)}"
        fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_EXCL
                     | getattr(os, "O_NOFOLLOW", 0), 0o600)
        with os.fdopen(fd, "w") as f:
            json.dump(obj, f); f.flush(); os.fsync(f.fileno())
        os.replace(tmp, path)  # atomik: crash tidak merusak file lama
        try:
            dfd = os.open(os.path.dirname(os.path.abspath(path)), os.O_DIRECTORY)
            try: os.fsync(dfd)
            finally: os.close(dfd)
        except OSError:
            pass
    def _save_mempool(self):
        if self.path:
            with self._file_lock():
                # gabung dengan mempool proses lain, jangan timpa tx-nya;
                # isi disk tetap divalidasi ulang saat reload sebelum dipakai
                try:
                    _, disk_mempool = self._read_disk()
                except Exception:
                    disk_mempool = []
                merged, seen = [], set()
                for t in list(self.mempool) + disk_mempool:
                    if isinstance(t, dict) and t.get("txid") not in seen:
                        seen.add(t.get("txid")); merged.append(t)
                    if len(merged) >= MAX_MEMPOOL: break
                self._atomic_write(self._mempool_path, merged)
    def save(self):
        if not self.path: return
        with self._file_lock():
            # file rantai yang ada tapi rusak/tidak valid TIDAK boleh ditimpa
            # diam-diam: itu menghapus satu-satunya salinan rantai asli
            if os.path.exists(self.path):
                try:
                    saved, _ = self._read_disk()
                except Exception:
                    self._disk_corrupt = True
                    raise ValueError(
                        f"file rantai {self.path} rusak; menolak menimpa, "
                        "pulihkan manual dari cadangan")
                if saved is not None and not (
                        isinstance(saved, list) and saved
                        and self.validate(saved, _trusted=self._common_prefix(saved))):
                    self._disk_corrupt = True
                    raise ValueError(
                        f"file rantai {self.path} tidak valid; menolak "
                        "menimpa, pulihkan manual dari cadangan")
            else:
                saved = None
            # anti-timpa: jangan clobber rantai disk yang lebih berat, fork
            # equal-work berbeda, atau yang akan ter-reorg >100 blok oleh
            # rantai lokal proses basi ini
            if saved is not None and saved[-1]["hash"] != self.tip["hash"] \
                    and (self.work(saved) >= self.work(self.blocks)
                         or len(saved) - self._common_prefix(saved) > 100):
                self._disk_stamp = None  # paksa reload pada akses berikutnya
                return
            self._atomic_write(self.path, self.blocks)
            self._atomic_write(self._mempool_path, self.mempool)
            self._disk_corrupt = False
            self._disk_stamp = self._stamp()

def _tx_signature_valid(tx) -> bool:
    try:
        if set(tx.keys()) != TX_KEYS or tx["sender"] == "COINBASE": return False
        if not valid_address(tx["sender"]) or pub_to_address(tx["pubkey"]) != tx["sender"]:
            return False
        digest = tx_digest(tx)
        return tx["txid"] == digest.hex() and isinstance(tx["sig"], list) and len(tx["sig"]) == 2 \
            and all(_is_hex(x, 64) for x in tx["sig"]) \
            and verify_sig(tx["pubkey"], digest, int(tx["sig"][0], 16), int(tx["sig"][1], 16))
    except Exception:
        return False
def _block_pow_valid(block) -> bool:
    try:
        if not isinstance(block, dict) or set(block.keys()) != BLOCK_KEYS: return False
        if not isinstance(block["txs"], list) or not (1 <= len(block["txs"]) <= MAX_TX_PER_BLOCK):
            return False
        if not all(isinstance(t, dict) and _is_hex(t.get("txid"), 64) for t in block["txs"]):
            return False
        if len(canonical(block)) > MAX_BLOCK_BYTES: return False
        return _is_int(block["difficulty"]) and 3 <= block["difficulty"] <= 8 \
            and all(_is_hex(block[k], 64) for k in ("prev_hash", "merkle_root", "hash")) \
            and block_hash(block) == block["hash"] \
            and block["hash"].startswith("0" * block["difficulty"]) \
            and block["merkle_root"] == merkle_root(block["txs"])
    except Exception:
        return False

# ---------- node P2P (port 8334, terpisah dari API 8333) ----------
class Node:
    """Node P2P gaya Bitcoin: handshake version/verack bermagic jaringan,
    tukar blok + tx mempool, sinkronisasi rantai work terberat yang valid,
    ban sementara peer nakal, batas koneksi per IP, timeout, rate limit.
    Satu pesan JSON per baris. API HTTP wallet/explorer tetap di 8333."""
    def __init__(self, chain: Chain, port: int = P2P_PORT, host: str = "0.0.0.0"):
        self.chain, self.port, self.host = chain, port, host
        self.peers = set()          # (host, port) peer keluar yang dikenal
        self.orphans = {}           # hash -> blok yang induknya belum dikenal
        self._relayed = set()       # txid/hash yang sudah diteruskan (anti relay loop/amplifikasi)
        self._bans = {}             # ip -> (strikes, ban_until)
        self._ban_lock = threading.Lock()
        self._conn_per_ip = {}
        self._rate = {}             # (ip, bucket) -> (window_start, count)
        self._rejected = {}         # hash blok ditolak -> tip saat ditolak
        self._srv = None
        self._stop = threading.Event()
    def _add_peer(self, host, port, gossip=False):
        """Cap peer dikenal + diversitas /24 (anti eclipse lewat addr gossip).
        Peer dari gossip hanya boleh IP publik literal: hostname/IP privat
        dari peer asing tidak boleh mengarahkan node menyambung layanan
        internal (SSRF/port-scan). Peer eksplisit operator dan IP sumber
        handshake langsung tetap boleh privat (LAN/tes lokal)."""
        if not isinstance(host, str) or not host or len(host) > 64: return False
        if not _is_int(port) or not (1 <= port <= 65535): return False
        if gossip:
            try:
                if not ipaddress.ip_address(host).is_global: return False
            except ValueError:
                return False
        if (host, port) in self.peers: return True
        if len(self.peers) >= MAX_KNOWN_PEERS: return False
        prefix = host.rsplit(".", 1)[0] if host.count(".") == 3 else host
        same = sum(1 for h, _ in self.peers
                   if (h.rsplit(".", 1)[0] if h.count(".") == 3 else h) == prefix)
        if same >= 8: return False
        self.peers.add((host, port)); return True
    def _seen_relay(self, key):
        if key in self._relayed: return True
        self._relayed.add(key)
        if len(self._relayed) > 10000: self._relayed.clear(); self._relayed.add(key)
        return False
    # --- ban & batas ---
    def _banned(self, ip):
        with self._ban_lock:
            strikes, until = self._bans.get(ip, (0, 0))
            return time.time() < until
    def _strike(self, ip):
        with self._ban_lock:
            strikes, until = self._bans.get(ip, (0, 0))
            strikes += 1
            if strikes >= BAN_STRIKES:
                until = time.time() + BAN_SECONDS
                strikes = 0
            self._bans[ip] = (strikes, until)
            if len(self._bans) > 10000: self._bans.clear()
    def _rate_ok(self, ip, cost=1, bucket="msg", limit=None):
        now = time.time()
        key = (ip, bucket)
        with self._ban_lock:
            start, count = self._rate.get(key, (now, 0))
            if now - start >= 60: start, count = now, 0
            count += cost
            self._rate[key] = (start, count)
            if len(self._rate) > 10000: self._rate.clear(); self._rate[key] = (start, count)
            return count <= (P2P_RATE_PER_MIN if limit is None else limit)
    def _version_msg(self):
        self.chain.reload_if_changed()
        with self.chain.lock:
            return {"type": "version", "magic": NETWORK_MAGIC, "version": PROTOCOL_VERSION,
                    "height": self.chain.tip["index"], "tip": self.chain.tip["hash"],
                    "port": self.port, "caps": ["range", "peers", "orphan"]}
    @staticmethod
    def _valid_version(msg):
        return isinstance(msg, dict) and msg.get("type") == "version" \
            and msg.get("magic") == NETWORK_MAGIC \
            and _is_int(msg.get("version")) and msg["version"] >= 1 \
            and _is_int(msg.get("height")) and msg["height"] >= 0 \
            and _is_hex(msg.get("tip"), 64)
    @staticmethod
    def _send_msg(conn, msg):
        conn.sendall((json.dumps(msg) + "\n").encode())
    @staticmethod
    def _read_msg(conn, buf, idle=30, deadline=60):
        """Baca satu baris JSON; kembalikan (msg, sisa_buf) atau (None, buf) bila tutup.
        Deadline absolut per pesan: timeout socket per-recv saja bisa ditahan
        selamanya dengan drip 1 byte di bawah batas idle (slowloris)."""
        end = time.monotonic() + deadline
        while b"\n" not in buf:
            remaining = end - time.monotonic()
            if remaining <= 0: raise TimeoutError("deadline pesan peer terlampaui")
            conn.settimeout(min(idle, remaining))
            chunk = conn.recv(65536)
            if not chunk: return None, buf
            buf += chunk
            if len(buf) > MAX_MSG_BYTES: raise ValueError("pesan peer terlalu besar")
        line, buf = buf.split(b"\n", 1)
        if len(line) > MAX_MSG_BYTES: raise ValueError("pesan peer terlalu besar")
        msg = strict_json_loads(line)
        if not isinstance(msg, dict): raise ValueError("pesan bukan objek")
        return msg, buf
    def serve(self):
        srv = socket.socket(); srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind((self.host, self.port)); srv.listen(16); srv.settimeout(1)
        self._srv = srv
        self.port = srv.getsockname()[1]
        print(f"[P2P] Node ChineseTahil hidup di port {self.port}, tinggi {self.chain.tip['index']}", flush=True)
        sem = threading.Semaphore(MAX_PEERS)
        while not self._stop.is_set():
            try:
                conn, addr = srv.accept()
            except socket.timeout:
                continue
            except OSError:
                break
            ip = addr[0]
            if self._banned(ip) or not sem.acquire(blocking=False):
                conn.close(); continue
            with self._ban_lock:
                if self._conn_per_ip.get(ip, 0) >= MAX_CONN_PER_IP:
                    conn.close(); sem.release(); continue
                self._conn_per_ip[ip] = self._conn_per_ip.get(ip, 0) + 1
            def run(c=conn, ip=ip):
                try: self._handle(c, ip)
                finally:
                    sem.release()
                    with self._ban_lock:
                        self._conn_per_ip[ip] = max(0, self._conn_per_ip.get(ip, 1) - 1)
            threading.Thread(target=run, daemon=True).start()
        srv.close()
    def start(self):
        t = threading.Thread(target=self.serve, daemon=True); t.start()
        for _ in range(50):
            if self._srv is not None: break
            time.sleep(0.02)
        return t
    def stop(self):
        self._stop.set()
        if self._srv:
            try: self._srv.close()
            except OSError: pass
    def _handle(self, conn, ip):
        try:
            conn.settimeout(10)  # handshake harus cepat
            buf = b""
            msg, buf = self._read_msg(conn, buf, idle=10, deadline=10)
            if not self._valid_version(msg):
                self._strike(ip); return
            self._add_peer(ip, msg.get("port"))
            self._send_msg(conn, self._version_msg())
            self._send_msg(conn, {"type": "verack", "magic": NETWORK_MAGIC})
            conn.settimeout(30)  # idle timeout sesudah handshake
            while not self._stop.is_set():
                msg, buf = self._read_msg(conn, buf, idle=30, deadline=60)
                if msg is None: return
                mtype = msg.get("type")
                if mtype == "get_blocks":
                    # bucket sinkron terpisah: rantai besar butuh banyak batch,
                    # batas pesan umum 60/menit akan memutus sinkron >12 rb blok
                    ok = self._rate_ok(ip, bucket="sync", limit=600)
                elif mtype in ("get_chain", "chain"):
                    ok = self._rate_ok(ip, cost=10)
                elif mtype == "mempool":
                    txs = msg.get("txs")
                    ok = self._rate_ok(ip, cost=1 + (len(txs) // 100
                                       if isinstance(txs, list) else 10))
                elif mtype in ("get_mempool", "get_peers"):
                    ok = self._rate_ok(ip, cost=5)
                else:
                    ok = self._rate_ok(ip)
                if not ok:
                    self._strike(ip); return
                if not self._dispatch(conn, msg, ip):
                    self._strike(ip); return
        except (ValueError, RecursionError):
            self._strike(ip)
        except Exception:
            pass
        finally:
            conn.close()
    def _dispatch(self, conn, msg, ip):
        """True bila pesan sah; False = peer nakal (kena strike)."""
        t = msg.get("type")
        self.chain.reload_if_changed()
        if t == "ping":
            self._send_msg(conn, {"type": "pong"}); return True
        if t == "get_blocks":
            start, count = msg.get("from"), msg.get("count")
            if not _is_int(start) or not _is_int(count) or start < 0 or not (1 <= count <= SYNC_BATCH_BLOCKS):
                return False
            with self.chain.lock:
                blocks = copy.deepcopy(self.chain.blocks[start:start + count])
                height = self.chain.tip["index"]
            self._send_msg(conn, {"type": "blocks", "from": start, "blocks": blocks,
                                  "height": height}); return True
        if t == "get_chain":
            with self.chain.lock: blocks = copy.deepcopy(self.chain.blocks)
            self._send_msg(conn, {"type": "chain", "blocks": blocks}); return True
        if t == "get_mempool":
            with self.chain.lock: txs = copy.deepcopy(self.chain.mempool)
            self._send_msg(conn, {"type": "mempool", "txs": txs}); return True
        if t == "get_peers":
            self._send_msg(conn, {"type": "peers",
                                  "peers": [f"{h}:{p}" for h, p in sorted(self.peers)]}); return True
        if t == "chain":
            blocks = msg.get("blocks")
            if not isinstance(blocks, list): return False
            before = self.chain.tip["hash"]
            cand_tip = blocks[-1].get("hash") if blocks and isinstance(blocks[-1], dict) else None
            cache_key = ("chain", cand_tip, len(blocks))
            if self._rejected.get(cache_key) == before:
                return True  # rantai sama sudah ditolak di tip ini: jangan validasi ulang
            if self.chain.replace(blocks):
                print(f"[P2P] Rantai diperbarui ke tinggi {self.chain.tip['index']}", flush=True)
                if self.chain.tip["hash"] != before:
                    self.broadcast_block(self.chain.tip, exclude_ip=ip)
            elif cand_tip:
                if len(self._rejected) >= 1024: self._rejected.clear()
                self._rejected[cache_key] = before
            return True  # rantai lebih ringan/invalid bukan kejahatan, cukup diabaikan
        if t == "mempool":
            txs = msg.get("txs")
            if not isinstance(txs, list) or len(txs) > MAX_MEMPOOL: return False
            bad_sig = 0
            for tx in txs:
                r = self.chain.add_tx_reason(tx)
                if r == "ok": self.broadcast_tx(tx, exclude_ip=ip)
                elif r == "sig":
                    # satu pesan berisi 1000 sig rusak = 1000 verify ECDSA
                    # mahal; berhenti cepat dan anggap misbehavior
                    bad_sig += 1
                    if bad_sig > 5: return False
            return True
        if t == "tx":
            tx = msg.get("tx")
            if not isinstance(tx, dict): return False
            r = self.chain.add_tx_reason(tx)
            if r == "ok": self.broadcast_tx(tx, exclude_ip=ip)
            elif r == "sig":
                return False  # tanda tangan rusak = misbehavior (Bitcoin ban skor), bukan sekadar nonce/baldo
            return True
        if t == "block":
            block = msg.get("block")
            if not isinstance(block, dict) or set(block.keys()) != BLOCK_KEYS: return False
            if not _is_hex(block.get("hash"), 64) or not _is_hex(block.get("prev_hash"), 64):
                return False
            with self.chain.lock:
                known = {b["hash"] for b in self.chain.blocks}
                tip_hash = self.chain.tip["hash"]
                cand = self.chain.blocks + [block]
            if block["hash"] in known:
                return True  # sudah punya: jangan validasi ulang rantai penuh
            if self._rejected.get(block["hash"]) == tip_hash:
                return True  # blok sama sudah ditolak di tip ini (anti bakar ECDSA berulang)
            if block["prev_hash"] != tip_hash:
                # bukan penerus tip: kandidat tempel-di-ujung tidak akan pernah
                # sah, jadi jangan bakar CPU validasi. Orphan hanya disimpan
                # bila PoW+ukuran sah (sampah raksasa tidak boleh memenuhi pool),
                # pool penuh membuang yang tertua.
                if not _block_pow_valid(block):
                    return False
                if block["prev_hash"] not in known:
                    while len(self.orphans) >= MAX_ORPHAN_BLOCKS:
                        self.orphans.pop(next(iter(self.orphans)))
                    self.orphans[block["hash"]] = block
                return True
            if self.chain.replace(cand):
                self.orphans.pop(block["hash"], None)
                self.broadcast_block(block, exclude_ip=ip)
                self._try_orphans(exclude_ip=ip)
            else:
                if len(self._rejected) >= 1024: self._rejected.clear()
                self._rejected[block["hash"]] = tip_hash
                if not _block_pow_valid(block):
                    return False  # PoW/hash rusak = misbehavior
            return True
        return False  # tipe pesan asing
    def _connect(self, host, port, timeout=5):
        """Sambung + handshake; kembalikan (conn, buf, version_peer)."""
        conn = socket.create_connection((host, port), timeout=timeout)
        try:
            conn.settimeout(max(timeout, 2))
            self._send_msg(conn, self._version_msg())
            buf = b""
            msg, buf = self._read_msg(conn, buf, idle=max(timeout, 2), deadline=15)
            if not self._valid_version(msg):
                raise ValueError("handshake peer tidak valid (magic/versi)")
            msg2, buf = self._read_msg(conn, buf, idle=max(timeout, 2), deadline=15)
            if not isinstance(msg2, dict) or msg2.get("type") != "verack" \
                    or msg2.get("magic") != NETWORK_MAGIC:
                raise ValueError("verack peer tidak valid")
            return conn, buf, msg
        except Exception:
            conn.close(); raise
    def _request(self, host, port, msg, expect):
        conn, buf, _ = self._connect(host, port)
        try:
            self._send_msg(conn, msg)
            reply, _ = self._read_msg(conn, buf, idle=10, deadline=60)
            if not isinstance(reply, dict) or reply.get("type") != expect:
                raise ValueError(f"balasan peer bukan {expect}")
            return reply
        finally:
            conn.close()
    def _try_orphans(self, exclude_ip=None):
        progress = True
        while progress:
            progress = False
            for h, block in list(self.orphans.items()):
                with self.chain.lock:
                    if h in {b["hash"] for b in self.chain.blocks}:
                        self.orphans.pop(h, None); continue
                    cand = self.chain.blocks + [block]
                    parent_known = block["prev_hash"] in {b["hash"] for b in self.chain.blocks}
                if parent_known and self.chain.replace(cand):
                    self.orphans.pop(h, None); progress = True
                    self.broadcast_block(block, exclude_ip=exclude_ip)
    def sync_from(self, host, port):
        """Sinkron rantai + mempool dari peer; True bila rantai lokal berubah/maju.
        Peer berkemampuan 'range' disinkron per-batch 200 blok (rantai besar
        tidak mentok batas pesan); peer lama/C++ lewat get_chain utuh.
        Balasan peer dibatasi ketat (batch, total, tinggi yang diklaim di
        handshake) supaya peer jahat tidak menelan memori klien, dan rantai
        tidak diunduh ulang bila tip peer persis sama dengan tip lokal."""
        self._add_peer(host, port)
        conn, buf, ver = self._connect(host, port)
        caps = ver.get("caps") if isinstance(ver.get("caps"), list) else []
        changed = False
        try:
            with self.chain.lock:
                same_tip = ver["tip"] == self.chain.tip["hash"] \
                    and ver["height"] == self.chain.tip["index"]
            if same_tip:
                pass  # sudah sinkron: hemat bandwidth + validasi ulang
            elif "range" in caps:
                blocks, start = [], 0
                claimed = ver["height"] + 1
                if claimed > MAX_CHAIN_BLOCKS:
                    raise ValueError("tinggi rantai peer melebihi batas")
                while True:
                    self._send_msg(conn, {"type": "get_blocks", "from": start,
                                          "count": SYNC_BATCH_BLOCKS})
                    reply, buf = self._read_msg(conn, buf, idle=10, deadline=60)
                    if not isinstance(reply, dict) or reply.get("type") != "blocks" \
                            or not isinstance(reply.get("blocks"), list) \
                            or reply.get("from") != start \
                            or len(reply["blocks"]) > SYNC_BATCH_BLOCKS \
                            or len(blocks) + len(reply["blocks"]) > claimed:
                        raise ValueError("balasan get_blocks tidak valid/melebihi batas")
                    blocks.extend(reply["blocks"])
                    if len(reply["blocks"]) < SYNC_BATCH_BLOCKS: break
                    start += len(reply["blocks"])
                changed = self.chain.replace(blocks)
            else:
                self._send_msg(conn, {"type": "get_chain"})
                reply, buf = self._read_msg(conn, buf, idle=10, deadline=60)
                if not isinstance(reply, dict) or reply.get("type") != "chain" \
                        or not isinstance(reply.get("blocks"), list) \
                        or len(reply["blocks"]) > MAX_CHAIN_BLOCKS:
                    raise ValueError("balasan get_chain tidak valid")
                changed = self.chain.replace(reply["blocks"])
        finally:
            conn.close()
        self._try_orphans()
        try:  # addr gossip terbatas: hanya IP publik literal (anti SSRF)
            pr = self._request(host, port, {"type": "get_peers"}, "peers")
            entries = pr.get("peers")
            for entry in (entries if isinstance(entries, list) else [])[:MAX_KNOWN_PEERS]:
                if isinstance(entry, str):
                    h, _, pp = entry.rpartition(":")
                    if pp.isdigit(): self._add_peer(h, int(pp), gossip=True)
        except Exception:
            pass
        try:
            mp = self._request(host, port, {"type": "get_mempool"}, "mempool")
            txs = mp.get("txs")
            for tx in (txs if isinstance(txs, list) else [])[:MAX_MEMPOOL]:
                self.chain.add_tx(tx)
        except Exception:
            pass
        return changed
    def _relay_peers(self, exclude_ip=None):
        # fanout terbatas + acak: menyambung 256 peer berurutan per tx/blok
        # adalah amplifikasi + stall handler oleh peer blackhole
        peers = [(h, p) for h, p in self.peers if h != exclude_ip]
        random.shuffle(peers)
        return peers[:8]
    def broadcast_tx(self, tx, exclude_ip=None):
        if self._seen_relay("tx:" + str(tx.get("txid"))): return
        for host, port in self._relay_peers(exclude_ip):
            try:
                conn, _, _ = self._connect(host, port, timeout=2)
                try: self._send_msg(conn, {"type": "tx", "tx": tx})
                finally: conn.close()
            except Exception:
                pass
    def broadcast_block(self, block, exclude_ip=None):
        if self._seen_relay("block:" + str(block.get("hash"))): return
        for host, port in self._relay_peers(exclude_ip):
            try:
                conn, _, _ = self._connect(host, port, timeout=2)
                try: self._send_msg(conn, {"type": "block", "block": block})
                finally: conn.close()
            except Exception:
                pass
