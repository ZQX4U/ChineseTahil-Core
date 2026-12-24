#!/usr/bin/env bash
# Tes otomatis ChineseTahil C++: genesis, mining, kirim+mempool+konfirmasi,
# penolakan blok rusak/reward digelembungkan/tanda tangan palsu,
# API HTTP, dan sinkronisasi dua node lokal.
set -u
cd "$(dirname "$0")/.."
BIN="$PWD/chinesetahild"
PASS=0; FAIL=0
ok()   { echo "LOLOS: $1"; PASS=$((PASS+1)); }
bad()  { echo "GAGAL: $1"; FAIL=$((FAIL+1)); }
check(){ if eval "$2"; then ok "$1"; else bad "$1"; fi; }

echo "== build =="
make >/dev/null 2>&1 && ok "build" || { bad "build"; exit 1; }

WORK=$(mktemp -d)
PIDS=""
cleanup(){ for p in $PIDS; do kill $p 2>/dev/null; done; rm -rf "$WORK"; }
trap cleanup EXIT

echo "== genesis =="
OUT=$("$BIN" genesis)
check "genesis hash tetap" 'echo "$OUT" | grep -q "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18"'
check "genesis nonce 31900" 'echo "$OUT" | grep -q "nonce 31900"'

# alamat tes dari private key 1 (diketahui) dan penerima
PRIV=0000000000000000000000000000000000000000000000000000000000000001
ADDR=CT2Qew9628up4XwNAGWsP66GfaBhicW973g
RECV=CTLoDDFaA7ynCsR28K4XgTRQVnkPUxcmzQ6

echo "== mining + kirim + mempool + konfirmasi =="
mkdir -p "$WORK/a" && cd "$WORK/a"
timeout 3 "$BIN" miner "$ADDR" >/dev/null 2>&1
BAL=$("$BIN" balance "$ADDR")
check "saldo miner > 0 sesudah mining singkat ($BAL)" 'echo "$BAL" | grep -qv "= 0 CT"'
# kesulitan naik sesudah 10 blok cepat (retarget), beri waktu lebih lama
"$BIN" send "$PRIV" "$RECV" 5 >/dev/null && ok "send masuk mempool" || bad "send masuk mempool"
timeout 25 "$BIN" miner "$ADDR" >/dev/null 2>&1
RBAL=$("$BIN" balance "$RECV")
check "penerima dapat 5 CT ($RBAL)" 'echo "$RBAL" | grep -q "= 5 CT"'
EXP=$("$BIN" explorer | tail -1)
check "rantai valid ($EXP)" 'echo "$EXP" | grep -q "Valid: ya"'
cp -r data "$WORK/chain-a"

echo "== node + API HTTP + penolakan =="
cd "$WORK/a"
"$BIN" node --port 18341 >node.log 2>&1 & PIDS="$PIDS $!"
sleep 1
python3 - "$ADDR" "$RECV" <<'PY'
import json, sys, urllib.request, copy
addr, recv = sys.argv[1], sys.argv[2]
def get(p):
    with urllib.request.urlopen("http://127.0.0.1:18341"+p, timeout=5) as r:
        return json.load(r)
def post(p, obj):
    req = urllib.request.Request("http://127.0.0.1:18341"+p,
        data=json.dumps(obj).encode(), headers={"Content-Type":"application/json"})
    with urllib.request.urlopen(req, timeout=5) as r:
        return json.load(r)
root = get("/")
assert root["service"] == "ChineseTahil", root
chain = get("/chain")
assert chain["height"] >= 1 and chain["blocks"][0]["hash"].startswith("00008232"), chain["height"]
bal = get("/balance/" + recv)
assert bal["balance"] == 5000, bal
print("API GET /, /chain, /balance ok, tinggi", chain["height"])

# blok rusak: hash diacak
bad = copy.deepcopy(chain["blocks"][-1]); bad["index"] += 1
bad["prev_hash"] = chain["blocks"][-1]["hash"]; bad["hash"] = "0000" + "f"*60
r = post("/block", bad); assert r["ok"] is False, r
print("blok rusak ditolak")

# reward digelembungkan: coinbase 999 CT, nonce dicari ulang agar hash lolos PoW
import hashlib
def sha256d(b): return hashlib.sha256(hashlib.sha256(b).digest()).digest()
def canon(o): return json.dumps(o, sort_keys=True, separators=(",",":")).encode()
tip = chain["blocks"][-1]
cb = {"sender":"COINBASE","recipient":addr,"amount":999000,"nonce":tip["index"]+1,"pubkey":"","sig":[]}
cb["txid"] = sha256d(canon(cb)).hex()
blk = {"index":tip["index"]+1,"timestamp":tip["timestamp"]+60,"prev_hash":tip["hash"],
       "txs":[cb],"merkle_root":cb["txid"],"nonce":0,"difficulty":4}
while True:
    h = sha256d(canon({k:blk[k] for k in ("index","timestamp","prev_hash","merkle_root","nonce","difficulty")})).hex()
    if h.startswith("0000"): break
    blk["nonce"] += 1
blk["hash"] = h
r = post("/block", blk); assert r["ok"] is False, r
print("reward digelembungkan ditolak")

# tanda tangan palsu pada POST /tx
tx = None
for b in chain["blocks"]:
    for t in b["txs"]:
        if t["sender"] != "COINBASE": tx = copy.deepcopy(t)
assert tx, "tidak ada tx kirim di rantai"
tx["amount"] = 1; tx["nonce"] += 1
tx["txid"] = sha256d(canon({k:tx[k] for k in ("sender","recipient","amount","nonce","pubkey")})).hex()
r = post("/tx", tx); assert r["ok"] is False, r
print("tanda tangan palsu ditolak")
PY
[ $? -eq 0 ] && ok "API + penolakan blok/reward/tanda tangan" || bad "API + penolakan blok/reward/tanda tangan"

echo "== sinkronisasi dua node =="
mkdir -p "$WORK/b" && cd "$WORK/b"
"$BIN" node --port 18342 --peer 127.0.0.1:18341 >node.log 2>&1 & PIDS="$PIDS $!"
sleep 1
python3 - <<'PY'
import json, urllib.request
def height(port):
    with urllib.request.urlopen(f"http://127.0.0.1:{port}/", timeout=5) as r:
        return json.load(r)["height"]
a, b = height(18341), height(18342)
print("tinggi node A", a, "node B", b)
assert a == b and a >= 1
PY
[ $? -eq 0 ] && ok "node B sinkron dari node A" || bad "node B sinkron dari node A"


echo "== serangan parser/API =="
python3 - <<'PY'
import socket
def raw(req):
    with socket.create_connection(("127.0.0.1",18341),timeout=5) as s:
        s.sendall(req); s.shutdown(socket.SHUT_WR)
        data=b""
        try:
            while True:
                chunk=s.recv(4096)
                if not chunk: break
                data+=chunk
        except Exception: pass
        return data
def post(body):
    return raw(b"POST /tx HTTP/1.1\r\nHost: x\r\nContent-Length: "+str(len(body)).encode()+b"\r\n\r\n"+body)
for name,body in [
    ("float", b'{"sender":"x","recipient":"y","amount":1.5,"nonce":0,"pubkey":"","sig":[],"txid":"'+b"0"*64+b'"}'),
    ("dupkey", b'{"sender":"x","sender":"y","recipient":"y","amount":1,"nonce":0,"pubkey":"","sig":[],"txid":"'+b"0"*64+b'"}'),
    ("nesting", b"["*5000+b"]"*5000),
    ("trailing", b'{"sender":"x"}garbage'),
    ("bool", b'{"sender":"x","recipient":"y","amount":true,"nonce":0,"pubkey":"","sig":[],"txid":"'+b"0"*64+b'"}'),
]:
    r=post(body)
    assert b'"ok": false' in r or b"400" in r or r==b"", (name,r[:120])
    print(name,"ditolak")
raw(b"POST /tx HTTP/1.1\r\nHost: x\r\nContent-Length: -99999999999999999999\r\n\r\n{}")
raw(b"POST /tx HTTP/1.1\r\nHost: x\r\nContent-Length: abc\r\n\r\n{}")
r=raw(b"GET / HTTP/1.1\r\nHost: x\r\n\r\n")
assert b"ChineseTahil" in r, r[:200]
print("node tetap hidup sesudah Content-Length jahat")
PY
[ $? -eq 0 ] && ok "parser JSON ketat + API tidak crash" || bad "parser JSON ketat + API tidak crash"
check "send alamat invalid ditolak" '! "$BIN" send "$PRIV" "bukanalamat" 1 >/dev/null 2>&1'
check "send jumlah desimal berlebih ditolak" '! "$BIN" send "$PRIV" "$RECV" 1.0001 >/dev/null 2>&1'
check "mine alamat invalid ditolak" '! "$BIN" mine "bukanalamat" 1 >/dev/null 2>&1'
# putaran 2: alamat non-kanonik (leading 1 berlebih) harus ditolak seperti Python/wallet
check "mine alamat non-kanonik ditolak" '! "$BIN" mine "CT1${ADDR#CT}" 1 >/dev/null 2>&1'
check "send alamat non-kanonik ditolak" '! "$BIN" send "$PRIV" "CT1${RECV#CT}" 1 >/dev/null 2>&1'

echo "== hasil: $PASS lolos, $FAIL gagal =="
[ "$FAIL" -eq 0 ]
