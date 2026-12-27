#!/usr/bin/env bash
# Tes otomatis ChineseTahil C++: genesis, mining, kirim+mempool+konfirmasi,
# penolakan blok rusak/reward digelembungkan/tanda tangan palsu,
# API HTTP, sinkronisasi dua node lokal, unit inti, dan paritas Python/C++
# 520 blok + reorg + payload P2P rusak (tests/parity_tests.py).
set -u
cd "$(dirname "$0")/.."
BIN="$PWD/chinesetahild"
PASS=0; FAIL=0
ok()   { echo "LOLOS: $1"; PASS=$((PASS+1)); }
bad()  { echo "GAGAL: $1"; FAIL=$((FAIL+1)); }
check(){ if eval "$2"; then ok "$1"; else bad "$1"; fi; }

echo "== build =="
make >/dev/null 2>&1 && ok "build" || { bad "build"; exit 1; }

echo "== unit inti (halving/suplai/difficulty/maturity/reorg/overflow) =="
UNITDIR=$(mktemp -d)
if g++ -O1 -std=c++17 -o "$UNITDIR/unit" tests/unit_tests.cpp -lcrypto -pthread 2>"$UNITDIR/build.log" \
   && (cd "$UNITDIR" && ./unit); then ok "unit inti C++"; else bad "unit inti C++"; cat "$UNITDIR/build.log"; fi
rm -rf "$UNITDIR"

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

echo "== coinbase maturity 100 blok + kirim + konfirmasi =="
# Rantai tes dibangun Python: coinbase blok 1 ke ADDR, blok lain ke sink,
# timestamp +200 dtk/blok supaya difficulty turun ke 3.
gen_chain() {  # $1=tinggi $2=dir
python3 - "$1" "$2" "$ADDR" <<'PYEOF'
import hashlib, os, sys
height, outdir, miner = int(sys.argv[1]), sys.argv[2], sys.argv[3]
sink = "CTBNTPaW8S4mYFzjSP74QCt7k2adHEuhtJ2"
def sha256d(b): return hashlib.sha256(hashlib.sha256(b).digest()).digest()
def canon(o):
    import json; return json.dumps(o, sort_keys=True, separators=(",", ":")).encode()
# genesis persis node
cb0 = {"sender":"COINBASE","recipient":"CTGENESISBURNADDRESS00000000000000","amount":50000,"nonce":0,"pubkey":"","sig":[]}
cb0["txid"] = sha256d(canon(cb0)).hex()
blocks = [(0, "0"*64, "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18",
           31900, [cb0], 1735689600, 4)]
for i in range(1, height + 1):
    cb = {"sender":"COINBASE","recipient":miner if i == 1 else sink,
          "amount":50000,"nonce":i,"pubkey":"","sig":[]}
    cb["txid"] = sha256d(canon(cb)).hex()
    ts = 1735689600 + 200 * i; prev = blocks[-1][2]; nonce = 0
    diff = 4 if i <= 10 else 3  # retarget: blok lambat -> difficulty turun ke 3
    while True:
        head = ('{"difficulty":%d,"index":%d,"merkle_root":"%s","nonce":%d,'
                '"prev_hash":"%s","timestamp":%d}' % (diff, i, cb["txid"], nonce, prev, ts))
        h = sha256d(head.encode()).hex()
        if h.startswith("0" * diff): break
        nonce += 1
    blocks.append((i, prev, h, nonce, [cb], ts, diff))
os.makedirs(os.path.join(outdir, "data"), exist_ok=True)
with open(os.path.join(outdir, "data", "chain.txt"), "w") as f:
    for idx, prev, h, nonce, txs, ts, diff in blocks:
        line = ";".join("%s>%s:%d:%d::" % (t["sender"], t["recipient"], t["amount"], t["nonce"]) for t in txs)
        f.write("%d\t%s\t%s\t%d\t%s\t%d\t%d\n" % (idx, prev, h, nonce, line, ts, diff))
PYEOF
}
# batas persis: tip 99 -> tx masuk blok 100, coinbase blok 1 belum matang
mkdir -p "$WORK/immature" && gen_chain 99 "$WORK/immature" && cd "$WORK/immature"
printf '%s\n' "$PRIV" > data/wallet.txt && chmod 600 data/wallet.txt
check "send coinbase belum matang ditolak (blok 100)" '! "$BIN" send wallet "$RECV" 5 >/dev/null 2>&1'
BAL=$("$BIN" balance "$ADDR")
check "saldo tampil matang 0 belum matang 50 ($BAL)" 'echo "$BAL" | grep -q "matang 0 CT, belum matang 50 CT"'
# tip 100 -> tx masuk blok 101, coinbase blok 1 matang
mkdir -p "$WORK/a" && gen_chain 100 "$WORK/a" && cd "$WORK/a"
printf '%s\n' "$PRIV" > data/wallet.txt && chmod 600 data/wallet.txt
BAL=$("$BIN" balance "$ADDR")
check "saldo miner 50 CT matang ($BAL)" 'echo "$BAL" | grep -q "= 50 CT (matang 50 CT"'
"$BIN" send wallet "$RECV" 5 >/dev/null && ok "send coinbase matang masuk mempool (blok 101)" || bad "send coinbase matang masuk mempool (blok 101)"
"$BIN" send wallet "$RECV" 1 >/dev/null && ok "send kedua nonce sesudah pending" || bad "send kedua nonce sesudah pending"
BAL=$("$BIN" balance "$ADDR")
check "saldo matang dikurangi pending+fee 43.998 ($BAL)" 'echo "$BAL" | grep -q "matang 43.998 CT"'
"$BIN" miner "$ADDR" >/dev/null 2>&1 & MINERPID=$!
for i in $(seq 1 60); do
  RBAL=$("$BIN" balance "$RECV" 2>/dev/null)
  echo "$RBAL" | grep -q "= 6 CT" && break
  sleep 0.5
done
kill $MINERPID 2>/dev/null; wait $MINERPID 2>/dev/null
check "penerima dapat 6 CT dari 2 tx ($RBAL)" 'echo "$RBAL" | grep -q "= 6 CT"'
EXP=$("$BIN" explorer | tail -1)
check "rantai valid ($EXP)" 'echo "$EXP" | grep -q "Valid: ya"'
cp -r data "$WORK/chain-a"

echo "== node + API HTTP + penolakan =="
cd "$WORK/a"
"$BIN" node --port 18343 --api-port 18341 >node.log 2>&1 & PIDS="$PIDS $!"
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
assert bal["balance"] == 6000, bal
fee = get("/fee")
assert fee["min_fee"] == 1 and fee["recommended_fee"] == 1, fee
assert fee["tiers"] == [[100, 2], [300, 5], [600, 10]], fee
import urllib.error
def raw_req(method, path, headers):
    req = urllib.request.Request("http://127.0.0.1:18341" + path,
                                 method=method, headers=headers)
    with urllib.request.urlopen(req, timeout=5) as r:
        return r.status, r.headers
code, hdrs = raw_req("OPTIONS", "/tx", {"Origin": "null",
                     "Access-Control-Request-Method": "POST"})
assert code == 204 and hdrs.get("Access-Control-Allow-Origin") is None, (code, hdrs)
code, hdrs = raw_req("OPTIONS", "/tx", {"Origin": "https://jahat.example",
                     "Access-Control-Request-Method": "POST"})
assert hdrs.get("Access-Control-Allow-Origin") is None, hdrs
code, hdrs = raw_req("GET", "/fee", {"Origin": "https://zqx4u.biz.id"})
assert hdrs.get("Access-Control-Allow-Origin") == "https://zqx4u.biz.id", hdrs
# ringkasan + pagination + cache: konsisten dengan rantai penuh
summary = get("/summary")
assert summary["height"] == chain["height"], summary
assert summary["total_blocks"] == len(chain["blocks"]), summary
assert summary["tip"] == chain["blocks"][-1]["hash"], summary
assert summary["difficulty"] == chain["blocks"][-1]["difficulty"], summary
assert summary["total_txs"] == sum(len(b["txs"]) for b in chain["blocks"]), summary
burn = "CTGENESISBURNADDRESS00000000000000"
circ = sum(t["amount"] if t["sender"] == "COINBASE" and t["recipient"] != burn
           else -t.get("fee", 0) if t["sender"] != "COINBASE" else 0
           for b in chain["blocks"] for t in b["txs"])
assert summary["circulating_li"] == circ, (summary, circ)
page = get("/chain?offset=0&limit=2")
assert page["returned"] == 2 and page["next_offset"] == 2, page
assert page["blocks"] == chain["blocks"][:2], page
page2 = get("/chain?offset=%d&limit=500" % (len(chain["blocks"]) - 1))
assert page2["returned"] == 1 and page2["next_offset"] is None, page2
assert get("/chain") == chain, "cache /chain berubah tanpa blok baru"
assert get("/summary") == summary, "cache /summary berubah tanpa blok baru"
print("ringkasan + pagination + cache ok")
print("API GET /, /chain, /balance, /fee + CORS ok, tinggi", chain["height"])
# logo explorer: route aset wajib tersaji dari binary C++ (ikon tidak pecah)
import hashlib as _hl
for p in ("/assets/ct-sycee.png", "/favicon.ico"):
    with urllib.request.urlopen("http://127.0.0.1:18341" + p, timeout=5) as r:
        body = r.read()
        assert r.status == 200 and r.headers.get_content_type() == "image/png", (p, r.status, r.headers)
    assert body[:8] == b"\x89PNG\r\n\x1a\n" and len(body) == 95040, (p, len(body))
    assert _hl.sha256(body).hexdigest() == \
        "edec26645087f792e638f46dfa5ef5428a636a0e530c82734fa0fb376a7057c3", p
print("logo /assets/ct-sycee.png + /favicon.ico ok")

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
tx["txid"] = sha256d(canon({k:tx[k] for k in ("sender","recipient","amount","fee","nonce","pubkey")})).hex()
r = post("/tx", tx); assert r["ok"] is False, r
print("tanda tangan palsu ditolak")
PY
[ $? -eq 0 ] && ok "API + penolakan blok/reward/tanda tangan" || bad "API + penolakan blok/reward/tanda tangan"

echo "== sinkronisasi dua node =="
mkdir -p "$WORK/b" && cd "$WORK/b"
"$BIN" node --port 18344 --api-port 18342 --peer 127.0.0.1:18343 >node.log 2>&1 & PIDS="$PIDS $!"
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
    return raw(b"POST /tx HTTP/1.1\r\nHost: localhost\r\nContent-Length: "+str(len(body)).encode()+b"\r\n\r\n"+body)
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
raw(b"POST /tx HTTP/1.1\r\nHost: localhost\r\nContent-Length: -99999999999999999999\r\n\r\n{}")
raw(b"POST /tx HTTP/1.1\r\nHost: localhost\r\nContent-Length: abc\r\n\r\n{}")
r=raw(b"GET / HTTP/1.1\r\nHost: localhost\r\n\r\n")
assert b"ChineseTahil" in r, r[:200]
print("node tetap hidup sesudah Content-Length jahat")
PY
[ $? -eq 0 ] && ok "parser JSON ketat + API tidak crash" || bad "parser JSON ketat + API tidak crash"
python3 - <<'PY2'
import socket, json
# peer nakal: magic salah tidak dapat verack
with socket.create_connection(("127.0.0.1",18343),timeout=5) as sk:
    sk.sendall(json.dumps({"type":"version","magic":"SALAH","version":1,"height":0,"tip":"0"*64}).encode()+b"\n")
    sk.settimeout(2)
    try: data=sk.recv(4096)
    except Exception: data=b""
    assert b"verack" not in data, data
print("peer magic salah ditolak")
PY2
[ $? -eq 0 ] && ok "P2P handshake magic" || bad "P2P handshake magic"
printf '%s\n' "$PRIV" > data/wallet.txt && chmod 600 data/wallet.txt
check "send <privhex> ditolak" '! "$BIN" send "$PRIV" "$RECV" 1 >/dev/null 2>&1'
check "send alamat invalid ditolak" '! "$BIN" send wallet "bukanalamat" 1 >/dev/null 2>&1'
check "send jumlah desimal berlebih ditolak" '! "$BIN" send wallet "$RECV" 1.0001 >/dev/null 2>&1'
check "mine alamat invalid ditolak" '! "$BIN" mine "bukanalamat" 1 >/dev/null 2>&1'
# putaran 2: alamat non-kanonik (leading 1 berlebih) harus ditolak seperti Python/wallet
check "mine alamat non-kanonik ditolak" '! "$BIN" mine "CT1${ADDR#CT}" 1 >/dev/null 2>&1'
check "send alamat non-kanonik ditolak" '! "$BIN" send wallet "CT1${RECV#CT}" 1 >/dev/null 2>&1'

echo "== wallet persisten + mine persisten + file korup =="
mkdir -p "$WORK/w" && cd "$WORK/w"
W1=$("$BIN" wallet | head -1); W2=$("$BIN" wallet | head -1)
check "wallet persisten alamat sama ($W1)" '[ "$W1" = "$W2" ]'
check "wallet file 0600" '[ "$(stat -c %a data/wallet.txt)" = "600" ]'
timeout 60 "$BIN" mine >/dev/null 2>&1 && timeout 60 "$BIN" mine >/dev/null 2>&1
EXP=$("$BIN" explorer | tail -1)
check "mine persisten lanjut tinggi 2 ($EXP)" 'echo "$EXP" | grep -q "Total blok: 3 | Valid: ya"'
echo rusak > data/chain.txt
check "file rantai korup ditolak" '! "$BIN" balance >/dev/null 2>&1'
check "file korup dipertahankan tidak di-reset" '[ "$(cat data/chain.txt)" = "rusak" ]'

echo "== CLI edge: argumen, jumlah, wallet rusak =="
check "help exit 0" '"$BIN" help >/dev/null 2>&1'
check "perintah asing ditolak" '! "$BIN" perintah-asing >/dev/null 2>&1'
check "node port abc ditolak" '! "$BIN" node --port abc >/dev/null 2>&1'
check "node port 0 ditolak" '! "$BIN" node --port 0 >/dev/null 2>&1'
check "node port 65536 ditolak" '! "$BIN" node --port 65536 >/dev/null 2>&1'
check "node argumen asing ditolak" '! "$BIN" node --admin >/dev/null 2>&1'
check "node port P2P=API ditolak" '! "$BIN" node --port 19001 --api-port 19001 >/dev/null 2>&1'
check "balance alamat invalid ditolak" '! "$BIN" balance bukanalamat >/dev/null 2>&1'
mkdir -p "$WORK/cli" && gen_chain 100 "$WORK/cli" && cd "$WORK/cli"
printf '%s\n' "$PRIV" > data/wallet.txt && chmod 600 data/wallet.txt
check "send jumlah 0 ditolak" '! "$BIN" send wallet "$RECV" 0 >/dev/null 2>&1'
check "send jumlah negatif ditolak" '! "$BIN" send wallet "$RECV" -1 >/dev/null 2>&1'
check "send jumlah 4 desimal ditolak" '! "$BIN" send wallet "$RECV" 1.0001 >/dev/null 2>&1'
check "send jumlah eksponen ditolak" '! "$BIN" send wallet "$RECV" 1e3 >/dev/null 2>&1'
check "send jumlah di atas suplai ditolak" '! "$BIN" send wallet "$RECV" 1000000.001 >/dev/null 2>&1'
mkdir -p "$WORK/nowallet" && (cd "$WORK/nowallet" && ! "$BIN" send wallet "$RECV" 1 >/dev/null 2>&1) && ok "send wallet belum ada ditolak" || bad "send wallet belum ada ditolak"
"$BIN" send wallet "$RECV" .5 >/dev/null 2>&1 && ok "send .5 CT sah" || bad "send .5 CT sah"
"$BIN" send wallet "$RECV" 5. >/dev/null 2>&1 && ok "send 5. CT sah" || bad "send 5. CT sah"
BAL=$("$BIN" balance "$ADDR")
check "saldo pending pecahan+fee persis 44.498 ($BAL)" 'echo "$BAL" | grep -q "matang 44.498 CT"'
check "send --fee 0 ditolak" '! "$BIN" send wallet "$RECV" 1 --fee 0 >/dev/null 2>&1'
check "send --fee 0.0001 ditolak" '! "$BIN" send wallet "$RECV" 1 --fee 0.0001 >/dev/null 2>&1'
OUT=$("$BIN" send wallet "$RECV" 1 --fee 0.005 2>&1)
check "send --fee 0.005 tampil fee ($OUT)" 'echo "$OUT" | grep -q "Fee transaksi: 0.005 CT"'
mkdir -p "$WORK/badwallet/data" && cd "$WORK/badwallet"
echo rusak > data/wallet.txt
check "wallet file rusak ditolak" '! "$BIN" wallet >/dev/null 2>&1'
check "send wallet rusak ditolak" '! "$BIN" send wallet "$RECV" 1 >/dev/null 2>&1'

echo "== Host/XFF, wallet terenkripsi, regtest terisolasi =="
mkdir -p "$WORK/hosttest" && cp -r "$WORK/chain-a" "$WORK/hosttest/data" && cd "$WORK/hosttest"
"$BIN" node --port 18347 --api-port 18348 >node.log 2>&1 & HOSTPID=$!; PIDS="$PIDS $HOSTPID"
sleep 1
python3 - <<'PYEOF'
import socket
def raw(req):
    with socket.create_connection(("127.0.0.1",18348),timeout=5) as s:
        s.sendall(req); s.shutdown(socket.SHUT_WR)
        data=b""
        while True:
            chunk=s.recv(4096)
            if not chunk: break
            data+=chunk
        return data
assert b" 400 " in raw(b"GET / HTTP/1.1\r\nHost: evil.example\r\n\r\n"), "Host asing"
assert b" 400 " in raw(b"GET / HTTP/1.1\r\n\r\n"), "Host kosong 1.1"
assert b" 400 " in raw(b"GET / HTTP/1.1\r\nHost: \r\n\r\n"), "Host kosong nilai"
assert b"ChineseTahil" in raw(b"GET / HTTP/1.1\r\nHost: localhost\r\n\r\n")
assert b"ChineseTahil" in raw(b"GET / HTTP/1.0\r\n\r\n"), "HTTP/1.0 tanpa Host"
codes=[]
for i in range(65):
    r=raw(b"POST /tx HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
          b"X-Forwarded-For: 10.0.0."+str(i).encode()+b"\r\nContent-Length: 2\r\n\r\n{}")
    codes.append(r.split(b" ",2)[1])
assert b"429" in codes, codes
print("Host asing/kosong ditolak; XFF tanpa konfigurasi proxy tidak dipercaya")
PYEOF
[ $? -eq 0 ] && ok "Host validasi + XFF tidak dipercaya tanpa CT_TRUST_XFF" || bad "Host validasi + XFF tidak dipercaya tanpa CT_TRUST_XFF"
kill $HOSTPID 2>/dev/null; wait $HOSTPID 2>/dev/null
CT_TRUST_XFF=1 "$BIN" node --port 18349 --api-port 18350 >node2.log 2>&1 & HOSTPID=$!; PIDS="$PIDS $HOSTPID"
sleep 1
python3 - <<'PYEOF'
import socket
def raw(req):
    with socket.create_connection(("127.0.0.1",18350),timeout=5) as s:
        s.sendall(req); s.shutdown(socket.SHUT_WR)
        data=b""
        while True:
            chunk=s.recv(4096)
            if not chunk: break
            data+=chunk
        return data
codes=[]
for i in range(65):
    r=raw(b"POST /tx HTTP/1.1\r\nHost: node.zqx4u.biz.id\r\nContent-Type: application/json\r\n"
          b"X-Forwarded-For: 10.0.1."+str(i).encode()+b"\r\nContent-Length: 2\r\n\r\n{}")
    codes.append(r.split(b" ",2)[1])
assert b"429" not in codes, codes
print("CT_TRUST_XFF=1: IP klien berbeda dari proxy loopback dapat jatah sendiri")
PYEOF
[ $? -eq 0 ] && ok "XFF dipercaya hanya dengan CT_TRUST_XFF=1" || bad "XFF dipercaya hanya dengan CT_TRUST_XFF=1"
kill $HOSTPID 2>/dev/null; wait $HOSTPID 2>/dev/null

mkdir -p "$WORK/encwallet" && gen_chain 100 "$WORK/encwallet" && cd "$WORK/encwallet"
printf '%s\n' "$PRIV" > data/wallet.txt && chmod 600 data/wallet.txt
CT_WALLET_PASSWORD='kata-sandi-tes-123' "$BIN" wallet encrypt >/dev/null 2>&1 \
  && ok "wallet encrypt polos ke terenkripsi" || bad "wallet encrypt polos ke terenkripsi"
check "berkas terenkripsi tanpa kunci polos" 'head -1 data/wallet.txt | grep -q CTWALLET1 && ! grep -q "$PRIV" data/wallet.txt'
check "wallet terenkripsi izin 0600" '[ "$(stat -c %a data/wallet.txt)" = "600" ]'
WADDR=$("$BIN" wallet 2>/dev/null | head -1)
check "alamat wallet terenkripsi tanpa kata sandi ($WADDR)" 'echo "$WADDR" | grep -q "$ADDR"'
check "balance wallet terenkripsi tanpa kata sandi" '"$BIN" balance >/dev/null 2>&1'
check "send kata sandi salah ditolak" '! CT_WALLET_PASSWORD=salah "$BIN" send wallet "$RECV" 1 >/dev/null 2>&1'
CT_WALLET_PASSWORD='kata-sandi-tes-123' "$BIN" send wallet "$RECV" 1 >/dev/null 2>&1 \
  && ok "send wallet terenkripsi kata sandi benar" || bad "send wallet terenkripsi kata sandi benar"

mkdir -p "$WORK/regtest" && cd "$WORK/regtest"
check "genesis regtest berbeda mainnet" '[ "$(CT_REGTEST=1 "$BIN" genesis 2>/dev/null)" != "$("$BIN" genesis)" ]'
CT_REGTEST=1 timeout 60 "$BIN" mine >/dev/null 2>&1 \
  && CT_REGTEST=1 timeout 60 "$BIN" mine >/dev/null 2>&1 \
  && ok "regtest mine cepat kesulitan 3" || bad "regtest mine cepat kesulitan 3"
EXP=$(CT_REGTEST=1 "$BIN" explorer 2>/dev/null | tail -1)
check "rantai regtest valid di regtest ($EXP)" 'echo "$EXP" | grep -q "Valid: ya"'
check "rantai regtest ditolak mainnet" '! "$BIN" explorer >/dev/null 2>&1'
cd "$WORK/a"
check "rantai mainnet ditolak regtest" '! CT_REGTEST=1 "$BIN" explorer >/dev/null 2>&1'

echo "== paritas Python/C++ 520 blok + reorg + payload rusak =="
cd "$(dirname "$BIN")"
if python3 tests/parity_tests.py; then ok "paritas Python/C++"; else bad "paritas Python/C++"; fi

echo "== ketahanan: 51%/selfish/fuzz/eclipse/slowloris/relay/crash/stress =="
if python3 tests/resilience_tests.py; then ok "ketahanan DeepSeek lokal"; else bad "ketahanan DeepSeek lokal"; fi

echo "== enkripsi P2P opsional enc1 + fallback teks biasa =="
if python3 tests/enc_p2p_tests.py; then ok "enkripsi P2P enc1"; else bad "enkripsi P2P enc1"; fi

echo "== gateway mining non-kustodian (pool) =="
if python3 tests/pool_tests.py; then ok "pool mining non-kustodian"; else bad "pool mining non-kustodian"; fi

echo "== state akun deterministik + paritas vektor =="
if python3 tests/account_state_tests.py; then ok "state akun + reorg hashrate"; else bad "state akun + reorg hashrate"; fi
if python3 tests/vector_parity_tests.py; then ok "paritas vektor Python/JS/Java"; else bad "paritas vektor Python/JS/Java"; fi

echo "== simulasi jaringan adversarial lokal: time-warp/IBD/selfish/eclipse/latensi =="
if python3 tests/adversarial_sim.py; then ok "simulasi adversarial lokal"; else bad "simulasi adversarial lokal"; fi

echo "== hasil: $PASS lolos, $FAIL gagal =="
[ "$FAIL" -eq 0 ]
