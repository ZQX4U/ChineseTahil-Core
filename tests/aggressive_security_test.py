#!/usr/bin/env python3
# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.
"""Tes keamanan agresif ChineseTahil, LOKAL saja (bukan VPS hidup):
fuzzing parser, double-spend race, replay, tx/blok palsu, peer nakal,
flood mempool/P2P, reorg, timestamp, overflow. Jalankan manual:
python3 tests/aggressive_security_test.py"""
import copy, json, os, random, socket, sys, threading, time
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(__file__))
from chinesetahil import *
from chinesetahil import _is_hex
from chain_helper import mature_chain, build_blocks

random.seed(1337)
results = []
def check(name, cond, detail=""):
    results.append((name, bool(cond), detail))
    print(("LOLOS " if cond else "GAGAL ") + name + (f" :: {detail}" if detail else ""))

miner, sink, alice, bob = Wallet(11), Wallet(22), Wallet(33), Wallet(44)
chain = mature_chain(miner.address, sink.address)
assert chain.validate(chain.blocks)
good = make_tx(miner, alice.address, 1000, 0)
check("tx sah diterima mempool", chain.add_tx(copy.deepcopy(good)))
chain.mempool.clear(); chain._cache_key = None

def mutated(**kw):
    t = copy.deepcopy(good); t.update(kw); return t
attacks = {
 "amount negatif": mutated(amount=-1000), "amount nol": mutated(amount=0),
 "amount overflow 2^63": mutated(amount=2**63), "amount raksasa 10^4000": mutated(amount=10**4000),
 "amount bool": mutated(amount=True), "amount float": mutated(amount=1.5),
 "amount string": mutated(amount="1000"), "nonce negatif": mutated(nonce=-1),
 "nonce overflow": mutated(nonce=MAX_NONCE+1), "nonce bool": mutated(nonce=False),
 "sender coinbase": mutated(sender="COINBASE"),
 "recipient rusak": mutated(recipient="CTrusak"), "recipient surrogate": mutated(recipient="\ud800"*10),
 "sig nol": mutated(sig=["0"*64, "0"*64]),
 "sig high-S": mutated(sig=[good["sig"][0], format(N-int(good["sig"][1],16),"064x")]),
 "sig r=N": mutated(sig=[format(N,"064x"), good["sig"][1]]),
 "pubkey orang lain": mutated(pubkey=alice.pub.hex()),
 "txid palsu": mutated(txid="0"*64), "field ekstra": {**good, "admin": True},
 "field kurang": {k:v for k,v in good.items() if k!="sig"},
}
for name, tx in attacks.items():
    try: ok = chain.add_tx(tx)
    except Exception as e: ok = f"CRASH {type(e).__name__}: {e}"
    check(f"tx ditolak: {name}", ok is False, str(ok) if ok is not False else "")
t2 = make_tx(miner, alice.address, 1000, 0); t2["recipient"] = bob.address
check("sig dipakai ulang ke penerima lain ditolak", chain.add_tx(t2) is False)

race_chain = mature_chain(miner.address, sink.address)
competing = [make_tx(miner, Wallet(1000+i).address, 50000, 0) for i in range(40)]
outcomes = []
threads = [threading.Thread(target=lambda tx=t: outcomes.append(race_chain.add_tx(tx))) for t in competing]
[t.start() for t in threads]; [t.join() for t in threads]
check("double-spend race 40 thread: tepat 1 diterima", outcomes.count(True) == 1,
      f"diterima={outcomes.count(True)}")
check("replay tx sama ditolak",
      race_chain.add_tx(copy.deepcopy(competing[outcomes.index(True)])) is False)
c2 = mature_chain(miner.address, sink.address)
tx = make_tx(miner, alice.address, 5000, 0); assert c2.add_tx(tx)
c2.mine(sink.address)
check("replay tx yang sudah di blok ditolak", c2.add_tx(copy.deepcopy(tx)) is False)
check("saldo alice sesudah blok benar", c2.balance(alice.address) == 5000)

base = mature_chain(miner.address, sink.address)
def try_block(mut):
    cand = copy.deepcopy(base.blocks); b = copy.deepcopy(base.blocks[-1])
    b["index"] = len(cand); b["prev_hash"] = cand[-1]["hash"]
    b["timestamp"] = cand[-1]["timestamp"] + 60
    b["txs"] = [coinbase(sink.address, b["index"])]
    b["merkle_root"] = merkle_root(b["txs"]); b["difficulty"] = next_difficulty(cand)
    mut(b); b["merkle_root"] = merkle_root(b["txs"]) if all(
        isinstance(t, dict) and _is_hex(t.get("txid"), 64) for t in b["txs"]) else b["merkle_root"]
    b["nonce"] = 0
    while not block_hash(b).startswith("0"*b["difficulty"]): b["nonce"] += 1
    b["hash"] = block_hash(b)
    return base.validate(cand + [b])
check("blok sah diterima validator", try_block(lambda b: None) is True)
check("coinbase digelembungkan ditolak",
      try_block(lambda b: b["txs"][0].update(amount=999999)) is False)
check("coinbase kedua ditolak",
      try_block(lambda b: b["txs"].append(coinbase(alice.address, b["index"]))) is False)
check("timestamp masa depan +3 jam ditolak",
      try_block(lambda b: b.update(timestamp=int(time.time())+3*3600)) is False)
check("timestamp mundur di bawah median ditolak",
      try_block(lambda b: b.update(timestamp=1735689600)) is False)
exp_diff = next_difficulty(base.blocks)
check("difficulty diubah sendiri ditolak",
      try_block(lambda b: b.update(difficulty=exp_diff+1)) is False)
_nb = copy.deepcopy(base.blocks[-1])
_nb.update(index=len(base.blocks), prev_hash=base.blocks[-1]["hash"],
           timestamp=base.blocks[-1]["timestamp"]+60,
           txs=[coinbase(sink.address, len(base.blocks))],
           nonce=MAX_NONCE+1, difficulty=exp_diff)
_nb["merkle_root"] = merkle_root(_nb["txs"]); _nb["hash"] = block_hash(_nb)
check("nonce overflow ditolak", base.validate(base.blocks+[_nb]) is False)
check("surrogate di field tx blok tidak crash validator",
      try_block(lambda b: b["txs"].append(
          {**make_tx(miner, alice.address, 1, 0), "sender": "\ud800"})) is False)
# prefix ber-hash sama tapi sig dirusak tidak boleh dipercaya validasi suffix
c_sig = mature_chain(miner.address, sink.address)
_tampered = copy.deepcopy(c_sig.blocks)
# tanam tx sah di blok terakhir lewat rantai baru, lalu rusak sig-nya
c_t = mature_chain(miner.address, sink.address)
assert c_t.add_tx(make_tx(miner, alice.address, 100, 0)); c_t.mine(sink.address)
_evil = copy.deepcopy(c_t.blocks); _evil[-1]["txs"][1]["sig"] = ["1"*64, "2"*64]
check("rantai sig dirusak di suffix ditolak replace",
      mature_chain(miner.address, sink.address).replace(_evil) is False)

c3 = mature_chain(miner.address, sink.address)
check("reorg fork lebih ringan ditolak",
      c3.replace(copy.deepcopy(build_blocks(alice.address, sink.address, height=100))) is False)
check("reorg dalam >100 ditolak walau lebih berat",
      c3.replace(copy.deepcopy(build_blocks(alice.address, sink.address, height=103))) is False)
c4 = Chain(); c4.blocks = build_blocks(miner.address, sink.address, height=50)
check("reorg dangkal lebih berat diterima",
      c4.replace(copy.deepcopy(build_blocks(alice.address, sink.address, height=52))) is True)

crashes = 0; trials = 0
seeds = [json.dumps(base.blocks), json.dumps(good)]
for _ in range(3000):
    s = bytearray(random.choice(seeds).encode())
    for _ in range(random.randint(1, 12)):
        if s: s[random.randrange(len(s))] = random.randrange(256)
    trials += 1
    try: obj = strict_json_loads(bytes(s))
    except Exception: continue
    try:
        if isinstance(obj, list): base.validate(obj); base.replace(obj)
        elif isinstance(obj, dict): base.add_tx(obj)
    except Exception as e:
        crashes += 1; print("  crash fuzz:", type(e).__name__, e)
def rand_obj(depth=0):
    k = random.choice(["int","str","bool","none","float","surrogate","bigint"]
                      + (["list","dict"] if depth < 4 else []))
    if k == "list": return [rand_obj(depth+1) for _ in range(random.randint(0,5))]
    if k == "dict": return {random.choice(["sender","txid","index","txs","hash","amount"]):
                             rand_obj(depth+1) for _ in range(random.randint(0,6))}
    return {"int": random.randint(-2**70, 2**70),
            "str": random.choice(["", "CT", "0"*64, "COINBASE", "x"*5000]),
            "bool": random.choice([True, False]), "none": None,
            "float": random.choice([1.5, float("nan")]), "surrogate": "\ud800\udfff",
            "bigint": 10**random.randint(100, 4000)}[k]
for _ in range(3000):
    trials += 1; obj = rand_obj()
    try:
        if isinstance(obj, list): base.validate(obj)
        elif isinstance(obj, dict):
            b = copy.deepcopy(base.blocks[-1]); b.update(obj)
            base.validate(base.blocks + [b]); base.add_tx(obj)
    except Exception as e:
        crashes += 1; print("  crash struktur:", type(e).__name__, e)
check(f"fuzzing {trials} mutasi: validator tidak crash", crashes == 0, f"crash={crashes}")

c5 = mature_chain(miner.address, sink.address)
attacker = Wallet(999)
flood = [make_tx(attacker, alice.address, 1, i) for i in range(200)]
t0 = time.time(); accepted = sum(c5.add_tx(t) for t in flood); dt = time.time()-t0
check("flood 200 tx saldo-0: 0 diterima", accepted == 0)
check("flood tx saldo-0 murah ditolak (cek saldo sebelum ECDSA)", dt < 0.5, f"{dt:.2f} dtk/200 tx")
c6 = mature_chain(miner.address, sink.address)
n = sum(c6.add_tx(make_tx(miner, alice.address, 1, i)) for i in range(40))
check("mempool per pengirim maks 25", n == 25, f"diterima={n}")

node_chain = mature_chain(miner.address, sink.address)
node = Node(node_chain, port=0, host="127.0.0.1"); node.start(); time.sleep(0.3)
port = node.port
def raw_send(payload: bytes):
    s = socket.create_connection(("127.0.0.1", port), timeout=5); s.settimeout(3)
    s.sendall(payload); data = b""
    try:
        while b"\n" not in data:
            chunk = s.recv(65536)
            if not chunk: break
            data += chunk
    except (socket.timeout, ConnectionResetError): pass
    s.close(); return data
check("peer magic salah ditolak",
      b"version" not in raw_send(b'{"type":"version","magic":"BITCOIN","version":1,"height":0,"tip":"' + b"0"*64 + b'"}\n'))
check("peer sampah biner ditolak", raw_send(b"\x00\xff\xfe garbage\n") == b"")
check("peer JSON bersarang dalam ditolak", raw_send(b'{"a":'*5000 + b"1" + b"}"*5000 + b"\n") == b"")
check("peer duplicate key ditolak",
      raw_send(b'{"type":"version","type":"version","magic":"CTAHIL","version":1,"height":0,"tip":"' + b"0"*64 + b'"}\n') == b"")
_hs = [1]
def handshake():
    # IP sumber beda tiap handshake: IP tes sebelumnya sudah kena ban strike
    _hs[0] += 1
    s = socket.socket(); s.bind((f"127.0.0.{_hs[0]}", 0)); s.settimeout(5)
    s.connect(("127.0.0.1", port))
    s.sendall((json.dumps({"type":"version","magic":"CTAHIL","version":1,"height":0,
                            "tip":"0"*64,"port":0})+"\n").encode())
    buf = b""
    while buf.count(b"\n") < 2: buf += s.recv(65536)
    return s
s = handshake()
junk_block = {"index": 500, "timestamp": 1735689600, "prev_hash": "f"*64,
              "txs": [{"sender":"COINBASE","recipient":alice.address,"amount":1,"nonce":500,
                       "pubkey":"","sig":[],"txid":"0"*64}] + [{"x": "y"*100000}]*50,
              "merkle_root": "0"*64, "nonce": 0, "difficulty": 3, "hash": "e"*64}
s.sendall((json.dumps({"type":"block","block":junk_block})+"\n").encode()); time.sleep(0.5)
check("blok orphan sampah/raksasa tidak disimpan", len(node.orphans) == 0,
      f"orphans={len(node.orphans)}")
s.close()
s2 = handshake(); sent = 0; pongs = 0; closed = False
try:
    for i in range(200):
        s2.sendall(b'{"type":"ping"}\n'); sent += 1
    # kuras balasan: pong yang sudah terbuffer bukan berarti koneksi masih
    # dibuka; yang dibuktikan adalah server memutus dan pong berhenti di
    # sekitar batas rate 60/menit
    s2.settimeout(3); data = b""
    while True:
        chunk = s2.recv(65536)
        if not chunk:
            closed = True; break
        data += chunk
    pongs = data.count(b'"pong"')
except (ConnectionResetError, BrokenPipeError):
    closed = True
except socket.timeout:
    closed = False
check("flood ping kena rate limit/diputus", closed and pongs <= 65,
      f"terkirim={sent} pong={pongs} putus={closed}")
s2.close()
s3 = handshake(); known = node_chain.blocks[-1]; t0 = time.time()
for _ in range(20):
    try: s3.sendall((json.dumps({"type":"block","block":known})+"\n").encode())
    except BrokenPipeError: break
time.sleep(0.5); dt = time.time()-t0
check("blok dikenal dikirim ulang ditangani cepat", dt < 2, f"{dt:.2f} dtk")
s3.close(); node.stop()
check("rantai node utuh sesudah peer nakal",
      node_chain.validate(node_chain.blocks) and node_chain.tip["index"] == 101)

print(f"\n=== {sum(1 for _,ok,_ in results if ok)}/{len(results)} lolos ===")
sys.exit(0 if all(ok for _,ok,_ in results) else 1)
