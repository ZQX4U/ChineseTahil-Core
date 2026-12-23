#!/usr/bin/env python3
"""ChineseTahil Core - blockchain edukasi yang berfungsi penuh.

Fitur nyata: rantai blok terhubung hash sebelumnya, proof-of-work,
transaksi bertanda tangan ECDSA secp256k1, nonce anti-replay/double-spend,
mempool, validasi rantai penuh, penyimpanan persisten, dan node P2P
dengan sinkronisasi rantai terpanjang yang valid.
Tanpa dependensi eksternal. Untuk belajar, bukan untuk uang sungguhan.
"""
import hashlib, json, os, secrets, socket, threading, time

# ---------- util ----------
def sha256(b: bytes) -> bytes: return hashlib.sha256(b).digest()
def sha256d(b: bytes) -> bytes: return sha256(sha256(b))
def canonical(obj) -> bytes: return json.dumps(obj, sort_keys=True, separators=(",", ":")).encode()

B58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
def b58encode(b: bytes) -> str:
    n = int.from_bytes(b, "big"); s = ""
    while n: n, r = divmod(n, 58); s = B58[r] + s
    pad = len(b) - len(b.lstrip(b"\x00"))
    return "1" * pad + s
def b58decode(s: str) -> bytes:
    n = 0
    for c in s: n = n * 58 + B58.index(c)
    pad = len(s) - len(s.lstrip("1"))
    body = n.to_bytes((n.bit_length() + 7) // 8, "big") if n else b""
    return b"\x00" * pad + body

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
        self.priv = priv or (secrets.randbelow(N - 1) + 1)
        x, y = _mul(self.priv)
        self.pub = (b"\x02" if y % 2 == 0 else b"\x03") + x.to_bytes(32, "big")
        payload = b"\x1c" + sha256(self.pub)[:20]
        self.address = b58encode(payload + sha256d(payload)[:4])
    @property
    def priv_hex(self): return format(self.priv, "064x")
    @classmethod
    def from_hex(cls, h): return cls(int(h, 16))
    def sign(self, digest: bytes):
        z = int.from_bytes(digest, "big")
        while True:
            k = secrets.randbelow(N - 1) + 1
            r = _mul(k)[0] % N
            if r == 0: continue
            s = pow(k, N - 2, N) * (z + r * self.priv) % N
            if s == 0: continue
            if s > N // 2: s = N - s
            return r, s

def pub_to_address(pub_hex: str) -> str:
    payload = b"\x1c" + sha256(bytes.fromhex(pub_hex))[:20]
    return b58encode(payload + sha256d(payload)[:4])
def valid_address(addr: str) -> bool:
    try:
        raw = b58decode(addr)
        return len(raw) == 25 and raw[0] == 0x1c and sha256d(raw[:21])[:4] == raw[21:]
    except Exception:
        return False
def verify_sig(pub_hex: str, digest: bytes, r: int, s: int) -> bool:
    if not (1 <= r < N and 1 <= s < N): return False
    pub = bytes.fromhex(pub_hex)
    if len(pub) != 33 or pub[0] not in (2, 3): return False
    x = int.from_bytes(pub[1:], "big")
    if x >= P: return False
    y2 = (pow(x, 3, P) + 7) % P
    y = pow(y2, (P + 1) // 4, P)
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
DIFFICULTY = 4  # jumlah nol hex di awal hash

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
def genesis():
    tx = coinbase("CTGENESISBURNADDRESS00000000000000", 0)
    b = {"index": 0, "timestamp": 1735689600, "prev_hash": "0" * 64,
         "txs": [tx], "merkle_root": merkle_root([tx]), "nonce": 0, "difficulty": DIFFICULTY}
    while not block_hash(b).startswith("0" * DIFFICULTY): b["nonce"] += 1
    b["hash"] = block_hash(b)
    return b

class Chain:
    def __init__(self, path=None):
        self.path = path
        self.blocks = [genesis()]
        self.mempool = []
        if path and os.path.exists(path):
            with open(path) as f: saved = json.load(f)
            if self.validate(saved): self.blocks = saved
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
        if tx["sender"] == "COINBASE": return False
        if not valid_address(tx["sender"]) or not valid_address(tx["recipient"]): return False
        if not isinstance(tx["amount"], int) or tx["amount"] <= 0: return False
        if pub_to_address(tx["pubkey"]) != tx["sender"]: return False
        if tx.get("txid") != tx_digest(tx).hex(): return False
        r, s = (int(tx["sig"][0], 16), int(tx["sig"][1], 16))
        if not verify_sig(tx["pubkey"], tx_digest(tx), r, s): return False
        if tx["nonce"] != nonces.get(tx["sender"], 0): return False
        if balances.get(tx["sender"], 0) < tx["amount"]: return False
        return True
    def add_tx(self, tx):
        balances, nonces = self.state()
        for pending in self.mempool:
            balances[pending["sender"]] -= pending["amount"]
            balances[pending["recipient"]] = balances.get(pending["recipient"], 0) + pending["amount"]
            nonces[pending["sender"]] = pending["nonce"] + 1
        if any(t["txid"] == tx["txid"] for t in self.mempool): return False
        if not self.check_tx(tx, balances, nonces): return False
        self.mempool.append(tx)
        return True
    def mine(self, miner_address):
        txs = [coinbase(miner_address, self.tip["index"] + 1)] + self.mempool
        b = {"index": self.tip["index"] + 1, "timestamp": int(time.time()),
             "prev_hash": self.tip["hash"], "txs": txs,
             "merkle_root": merkle_root(txs), "nonce": 0, "difficulty": DIFFICULTY}
        while not block_hash(b).startswith("0" * DIFFICULTY): b["nonce"] += 1
        b["hash"] = block_hash(b)
        self.blocks.append(b); self.mempool = []
        self.save()
        return b
    def validate(self, blocks) -> bool:
        if not blocks or blocks[0] != genesis(): return False
        balances, nonces = {}, {}
        for i, b in enumerate(blocks):
            if b["index"] != i: return False
            if i and b["prev_hash"] != blocks[i - 1]["hash"]: return False
            if b["merkle_root"] != merkle_root(b["txs"]): return False
            if block_hash(b) != b["hash"]: return False
            if not b["hash"].startswith("0" * b["difficulty"]): return False
            if not b["txs"] or b["txs"][0]["sender"] != "COINBASE": return False
            if b["txs"][0]["amount"] != block_reward(i) or b["txs"][0]["nonce"] != i: return False
            cb = b["txs"][0]
            if cb["txid"] != sha256d(canonical({k: cb[k] for k in ("sender", "recipient", "amount", "nonce", "pubkey", "sig")})).hex(): return False
            for tx in b["txs"][1:]:
                if not self.check_tx(tx, balances, nonces): return False
                balances[tx["sender"]] -= tx["amount"]
                balances[tx["recipient"]] = balances.get(tx["recipient"], 0) + tx["amount"]
                nonces[tx["sender"]] = tx["nonce"] + 1
            cb = b["txs"][0]
            balances[cb["recipient"]] = balances.get(cb["recipient"], 0) + cb["amount"]
        return True
    def replace(self, blocks) -> bool:
        if len(blocks) > len(self.blocks) and self.validate(blocks):
            self.blocks = blocks
            included = {t["txid"] for b in blocks for t in b["txs"]}
            self.mempool = [t for t in self.mempool if t["txid"] not in included]
            self.save()
            return True
        return False
    def save(self):
        if self.path:
            tmp = self.path + ".tmp"
            with open(tmp, "w") as f: json.dump(self.blocks, f)
            os.replace(tmp, self.path)

# ---------- node P2P ----------
class Node:
    def __init__(self, chain: Chain, port: int):
        self.chain, self.port, self.peers = chain, port, set()
    def serve(self):
        srv = socket.socket(); srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind(("0.0.0.0", self.port)); srv.listen(16)
        print(f"[P2P] Node ChineseTahil hidup di port {self.port}, tinggi {self.chain.tip['index']}")
        while True:
            conn, _ = srv.accept()
            threading.Thread(target=self._handle, args=(conn,), daemon=True).start()
    def _handle(self, conn):
        try:
            data = b""
            while not data.endswith(b"\n"):
                chunk = conn.recv(65536)
                if not chunk: return
                data += chunk
            msg = json.loads(data)
            if msg["type"] == "get_chain":
                conn.sendall((json.dumps({"type": "chain", "blocks": self.chain.blocks}) + "\n").encode())
            elif msg["type"] == "chain":
                if self.chain.replace(msg["blocks"]):
                    print(f"[P2P] Rantai diperbarui ke tinggi {self.chain.tip['index']}")
            elif msg["type"] == "tx":
                self.chain.add_tx(msg["tx"])
            elif msg["type"] == "block":
                blocks = self.chain.blocks + [msg["block"]]
                if not self.chain.replace(blocks):
                    pass
        except Exception:
            pass
        finally:
            conn.close()
    def _send(self, host, port, msg):
        with socket.create_connection((host, port), timeout=5) as s:
            s.sendall((json.dumps(msg) + "\n").encode())
            if msg["type"] == "get_chain":
                data = b""
                while not data.endswith(b"\n"):
                    chunk = s.recv(65536)
                    if not chunk: break
                    data += chunk
                return json.loads(data)
    def sync_from(self, host, port):
        reply = self._send(host, port, {"type": "get_chain"})
        return self.chain.replace(reply["blocks"])
    def broadcast_block(self, block):
        for host, port in list(self.peers):
            try: self._send(host, port, {"type": "block", "block": block})
            except Exception: pass
