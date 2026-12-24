#!/usr/bin/env python3
"""ChineseTahil Core - blockchain edukasi yang berfungsi penuh.

Fitur nyata: rantai blok terhubung hash sebelumnya, proof-of-work,
transaksi bertanda tangan ECDSA secp256k1, nonce anti-replay/double-spend,
mempool, validasi rantai penuh, penyimpanan persisten, dan node P2P
dengan sinkronisasi rantai terpanjang yang valid.
Tanpa dependensi eksternal. Untuk belajar, bukan untuk uang sungguhan.
"""
import copy, hashlib, json, os, secrets, socket, threading, time

# ---------- util ----------
def sha256(b: bytes) -> bytes: return hashlib.sha256(b).digest()
def sha256d(b: bytes) -> bytes: return sha256(sha256(b))
def canonical(obj) -> bytes: return json.dumps(obj, sort_keys=True, separators=(",", ":")).encode()
def strict_json_loads(data):
    """JSON ketat: tolak duplicate key (beda tafsir antar-implementasi) dan NaN/Infinity."""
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
    r = None
    while k:
        if k & 1: r = _add(r, point)
        point = _add(point, point); k >>= 1
    return r

class Wallet:
    def __init__(self, priv=None):
        if priv is None: priv = secrets.randbelow(N - 1) + 1
        if not _is_int(priv) or not (1 <= priv < N): raise ValueError("private key di luar rentang secp256k1")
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
    total = 0
    for era in range(height // HALVING_INTERVAL):
        total += (REWARD >> era if era < 16 else 0) * HALVING_INTERVAL
    return total + _scheduled(height) * (height % HALVING_INTERVAL)
def block_reward(height):
    return max(0, min(_scheduled(height), MAX_SUPPLY - _issued_before(height)))
DIFFICULTY = 4  # kesulitan awal: jumlah nol hex di awal hash
TARGET_BLOCK_TIME = 60  # detik per blok
MAX_TX_PER_BLOCK = 100
MAX_MEMPOOL = 1000
MAX_MEMPOOL_PER_SENDER = 25  # kebijakan anti-spam mempool (bukan aturan konsensus)
MAX_CHAIN_BLOCKS = 1_000_000
MAX_NONCE = 2**63 - 1  # cocok long long C++/Java, anti overflow lintas implementasi
MAX_MSG_BYTES = 10 * 1024 * 1024
MAX_PEERS = 32
TX_KEYS = {"sender", "recipient", "amount", "nonce", "pubkey", "sig", "txid"}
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
    return sha256d(canonical({k: tx[k] for k in ("sender", "recipient", "amount", "nonce", "pubkey")}))
def make_tx(wallet: Wallet, recipient: str, amount: int, nonce: int):
    tx = {"sender": wallet.address, "recipient": recipient, "amount": amount,
          "nonce": nonce, "pubkey": wallet.pub.hex()}
    r, s = wallet.sign(tx_digest(tx))
    tx["sig"] = [format(r, "064x"), format(s, "064x")]
    tx["txid"] = tx_digest(tx).hex()
    return tx
def coinbase(recipient: str, height: int):
    tx = {"sender": "COINBASE", "recipient": recipient, "amount": block_reward(height),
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
_GENESIS = None
def genesis():
    # cache: menghitung ulang PoW genesis tiap validate() = amplifikasi DoS
    global _GENESIS
    if _GENESIS is None:
        tx = coinbase("CTGENESISBURNADDRESS00000000000000", 0)
        b = {"index": 0, "timestamp": 1735689600, "prev_hash": "0" * 64,
             "txs": [tx], "merkle_root": merkle_root([tx]), "nonce": 0, "difficulty": DIFFICULTY}
        while not block_hash(b).startswith("0" * DIFFICULTY): b["nonce"] += 1
        b["hash"] = block_hash(b)
        _GENESIS = b
    return copy.deepcopy(_GENESIS)

class Chain:
    def __init__(self, path=None):
        self.path = path
        self.lock = threading.RLock()  # API/P2P multi-thread: cegah race double-spend
        self.blocks = [genesis()]
        self.mempool = []
        if path and os.path.exists(path):
            try:
                if os.path.getsize(path) > 100 * 1024 * 1024: raise ValueError("file rantai terlalu besar")
                with open(path) as f: saved = strict_json_loads(f.read())
                if self.validate(saved): self.blocks = saved
            except Exception:
                pass  # file rusak: mulai dari genesis, jangan crash
    @property
    def tip(self): return self.blocks[-1]
    def state(self, blocks=None):
        balances, nonces = {}, {}
        for b in (blocks or self.blocks):
            for tx in b["txs"]:
                if tx["sender"] != "COINBASE":
                    balances[tx["sender"]] = balances.get(tx["sender"], 0) - tx["amount"]
                    nonces[tx["sender"]] = tx["nonce"] + 1
                balances[tx["recipient"]] = balances.get(tx["recipient"], 0) + tx["amount"]
        return balances, nonces
    def balance(self, addr): return self.state()[0].get(addr, 0)
    def next_nonce(self, addr):
        _, nonces = self.state()
        n = nonces.get(addr, 0)
        for tx in self.mempool:
            if tx["sender"] == addr: n = max(n, tx["nonce"] + 1)
        return n
    def check_tx(self, tx, balances, nonces):
        # skema ketat dulu: input tak tepercaya tidak boleh membuat validator crash
        if not isinstance(tx, dict) or set(tx.keys()) != TX_KEYS: return False
        if tx["sender"] == "COINBASE": return False
        if not valid_address(tx["sender"]) or not valid_address(tx["recipient"]): return False
        if not _is_int(tx["amount"]) or tx["amount"] <= 0 or tx["amount"] > MAX_SUPPLY: return False
        if not _is_int(tx["nonce"]) or not (0 <= tx["nonce"] <= MAX_NONCE): return False
        if not _is_hex(tx["pubkey"], 66): return False
        if not isinstance(tx["sig"], list) or len(tx["sig"]) != 2 \
                or not all(_is_hex(x, 64) for x in tx["sig"]): return False
        if not _is_hex(tx["txid"], 64): return False
        if pub_to_address(tx["pubkey"]) != tx["sender"]: return False
        digest = tx_digest(tx)
        if tx["txid"] != digest.hex(): return False
        r, s = int(tx["sig"][0], 16), int(tx["sig"][1], 16)
        if not verify_sig(tx["pubkey"], digest, r, s): return False
        if tx["nonce"] != nonces.get(tx["sender"], 0): return False
        if balances.get(tx["sender"], 0) < tx["amount"]: return False
        return True
    def _pending_state(self):
        # cache saldo+nonce mempool, diperbarui inkremental (anti flood O(n^2))
        key = (self.tip["hash"], len(self.mempool))
        if getattr(self, "_cache_key", None) != key:
            balances, nonces = self.state()
            for pending in self.mempool:
                balances[pending["sender"]] -= pending["amount"]
                balances[pending["recipient"]] = balances.get(pending["recipient"], 0) + pending["amount"]
                nonces[pending["sender"]] = pending["nonce"] + 1
            self._cache = (balances, nonces)
            self._cache_key = key
        return self._cache
    def add_tx(self, tx):
        with self.lock:
            if not isinstance(tx, dict): return False
            if len(self.mempool) >= MAX_MEMPOOL: return False
            if any(t["txid"] == tx.get("txid") for t in self.mempool): return False
            if sum(1 for t in self.mempool if t["sender"] == tx.get("sender")) >= MAX_MEMPOOL_PER_SENDER:
                return False
            balances, nonces = self._pending_state()
            if not self.check_tx(tx, balances, nonces): return False
            balances[tx["sender"]] -= tx["amount"]
            balances[tx["recipient"]] = balances.get(tx["recipient"], 0) + tx["amount"]
            nonces[tx["sender"]] = tx["nonce"] + 1
            self.mempool.append(tx)
            self._cache_key = (self.tip["hash"], len(self.mempool))
            return True
    def mine(self, miner_address):
        if not valid_address(miner_address): raise ValueError("alamat miner tidak valid")
        with self.lock:
            # saring mempool basi/invalid (mis. sesudah reorg): miner tidak boleh
            # menciptakan blok invalid lalu menyimpannya sebagai rantai lokal
            balances, nonces = self.state()
            chosen, seen = [], set()
            for tx in self.mempool:
                if len(chosen) >= MAX_TX_PER_BLOCK - 1: break
                if isinstance(tx, dict) and tx.get("txid") in seen: continue
                if self.check_tx(tx, balances, nonces):
                    chosen.append(tx); seen.add(tx["txid"])
                    balances[tx["sender"]] -= tx["amount"]
                    balances[tx["recipient"]] = balances.get(tx["recipient"], 0) + tx["amount"]
                    nonces[tx["sender"]] = tx["nonce"] + 1
            txs = [coinbase(miner_address, self.tip["index"] + 1)] + chosen
            b = {"index": self.tip["index"] + 1, "timestamp": int(time.time()),
                 "prev_hash": self.tip["hash"], "txs": txs,
                 "merkle_root": merkle_root(txs), "nonce": 0, "difficulty": next_difficulty(self.blocks)}
            while not block_hash(b).startswith("0" * b["difficulty"]): b["nonce"] += 1
            b["hash"] = block_hash(b)
            if not self.validate(self.blocks + [b]):
                raise ValueError("blok hasil mining tidak valid, tidak disimpan")
            self.blocks.append(b)
            included = {t["txid"] for t in chosen}
            self.mempool = [t for t in self.mempool
                            if not (isinstance(t, dict) and t.get("txid") in included)]
            self._cache_key = None
            self.save()
            return b
    def validate(self, blocks) -> bool:
        if not isinstance(blocks, list) or not blocks or len(blocks) > MAX_CHAIN_BLOCKS: return False
        if blocks[0] != genesis(): return False
        balances, nonces, seen_txids = {}, {}, set()
        for i, b in enumerate(blocks):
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
            for t in b["txs"]:
                if not isinstance(t, dict) or set(t.keys()) != TX_KEYS: return False
                if not _is_hex(t["txid"], 64): return False
            if b["merkle_root"] != merkle_root(b["txs"]): return False
            if block_hash(b) != b["hash"]: return False
            if not b["hash"].startswith("0" * b["difficulty"]): return False
            if i and b["difficulty"] != next_difficulty(blocks[:i]): return False
            if len(b["txs"]) > MAX_TX_PER_BLOCK: return False
            if b["timestamp"] > int(time.time()) + 7200: return False
            if i:
                prev_ts = sorted(x["timestamp"] for x in blocks[max(0, i - 11):i])
                if b["timestamp"] < prev_ts[len(prev_ts) // 2]: return False
            cb = b["txs"][0]
            if not isinstance(cb, dict) or set(cb.keys()) != TX_KEYS: return False
            if cb["sender"] != "COINBASE" or cb["pubkey"] != "" or cb["sig"] != []: return False
            if not _is_int(cb["amount"]) or not _is_int(cb["nonce"]): return False
            if cb["amount"] != block_reward(i) or cb["nonce"] != i: return False
            if i and not valid_address(cb["recipient"]): return False
            if not _is_hex(cb["txid"], 64): return False
            txids = [t.get("txid") if isinstance(t, dict) else None for t in b["txs"]]
            if len(set(txids)) != len(txids): return False
            if seen_txids.intersection(txids): return False  # txid unik global, anti-replay lintas blok
            seen_txids.update(txids)
            if cb["txid"] != sha256d(canonical({k: cb[k] for k in ("sender", "recipient", "amount", "nonce", "pubkey", "sig")})).hex(): return False
            for tx in b["txs"][1:]:
                if not self.check_tx(tx, balances, nonces): return False
                balances[tx["sender"]] -= tx["amount"]
                balances[tx["recipient"]] = balances.get(tx["recipient"], 0) + tx["amount"]
                nonces[tx["sender"]] = tx["nonce"] + 1
            cb = b["txs"][0]
            balances[cb["recipient"]] = balances.get(cb["recipient"], 0) + cb["amount"]
        return True
    def work(self, blocks):
        return sum(16 ** b["difficulty"] for b in blocks)
    def replace(self, blocks) -> bool:
        with self.lock:
            # pra-cek murah sebelum validasi penuh yang mahal (anti DoS CPU):
            # bentuk dasar, kedalaman reorg, dan total work harus lebih besar
            if not isinstance(blocks, list) or not blocks or len(blocks) > MAX_CHAIN_BLOCKS:
                return False
            common = 0
            for a, b in zip(self.blocks, blocks):
                if not isinstance(b, dict) or a["hash"] != b.get("hash"): break
                common += 1
            if len(self.blocks) - common > 100: return False
            try:
                cand_work = sum(16 ** b["difficulty"] for b in blocks
                                if _is_int(b.get("difficulty")) and 3 <= b["difficulty"] <= 8)
                if cand_work <= self.work(self.blocks): return False
            except Exception:
                return False
            if not self.validate(blocks): return False
            self.blocks = blocks
            included = {t["txid"] for b in blocks for t in b["txs"]}
            # buang tx mempool yang jadi invalid sesudah reorg
            balances, nonces = self.state()
            keep = []
            for t in self.mempool:
                if isinstance(t, dict) and t.get("txid") in included: continue
                if self.check_tx(t, balances, nonces):
                    keep.append(t)
                    balances[t["sender"]] -= t["amount"]
                    balances[t["recipient"]] = balances.get(t["recipient"], 0) + t["amount"]
                    nonces[t["sender"]] = t["nonce"] + 1
            self.mempool = keep
            self._cache_key = None
            self.save()
            return True
    def save(self):
        if self.path:
            tmp = self.path + ".tmp"
            fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            with os.fdopen(fd, "w") as f:
                json.dump(self.blocks, f); f.flush(); os.fsync(f.fileno())
            os.replace(tmp, self.path)  # atomik: crash tidak merusak rantai lama
            try:
                dfd = os.open(os.path.dirname(os.path.abspath(self.path)), os.O_DIRECTORY)
                try: os.fsync(dfd)
                finally: os.close(dfd)
            except OSError:
                pass

# ---------- node P2P ----------
class Node:
    def __init__(self, chain: Chain, port: int):
        self.chain, self.port, self.peers = chain, port, set()
    def serve(self):
        srv = socket.socket(); srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind(("0.0.0.0", self.port)); srv.listen(16)
        print(f"[P2P] Node ChineseTahil hidup di port {self.port}, tinggi {self.chain.tip['index']}")
        sem = threading.Semaphore(MAX_PEERS)
        while True:
            conn, _ = srv.accept()
            if not sem.acquire(blocking=False):
                conn.close(); continue
            def run(c=conn):
                try: self._handle(c)
                finally: sem.release()
            threading.Thread(target=run, daemon=True).start()
    def _handle(self, conn):
        try:
            conn.settimeout(10)
            data = b""
            while not data.endswith(b"\n"):
                chunk = conn.recv(65536)
                if not chunk: return
                data += chunk
                if len(data) > MAX_MSG_BYTES: return
            msg = strict_json_loads(data)
            if not isinstance(msg, dict): return
            if msg.get("type") == "get_chain":
                conn.sendall((json.dumps({"type": "chain", "blocks": self.chain.blocks}) + "\n").encode())
            elif msg.get("type") == "chain":
                if self.chain.replace(msg.get("blocks")):
                    print(f"[P2P] Rantai diperbarui ke tinggi {self.chain.tip['index']}")
            elif msg.get("type") == "tx":
                self.chain.add_tx(msg.get("tx"))
            elif msg.get("type") == "block":
                blocks = self.chain.blocks + [msg.get("block")]
                if not self.chain.replace(blocks):
                    pass
        except Exception:
            pass
        finally:
            conn.close()
    def _send(self, host, port, msg):
        with socket.create_connection((host, port), timeout=5) as s:
            s.sendall((json.dumps(msg) + "\n").encode())
            if msg.get("type") == "get_chain":
                data = b""
                while not data.endswith(b"\n"):
                    chunk = s.recv(65536)
                    if not chunk: break
                    data += chunk
                    if len(data) > MAX_MSG_BYTES: raise ValueError("pesan peer terlalu besar")
                return strict_json_loads(data)
    def sync_from(self, host, port):
        reply = self._send(host, port, {"type": "get_chain"})
        return self.chain.replace(reply.get("blocks") if isinstance(reply, dict) else None)
    def broadcast_block(self, block):
        for host, port in list(self.peers):
            try: self._send(host, port, {"type": "block", "block": block})
            except Exception: pass
