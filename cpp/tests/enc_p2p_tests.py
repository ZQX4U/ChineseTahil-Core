#!/usr/bin/env python3
"""Tes integrasi enkripsi P2P opsional enc1 (lokal, terisolasi).

- Dua node baru sinkron lewat proxy pencatat: sesudah version, semua
  frame di kabel adalah {"type":"enc",...}, bukan JSON teks biasa.
- Klien teks biasa gaya lama (version tanpa epk, seperti wallet
  Android/iPhone lama) tetap dilayani: get_blocks/get_chain/ping.
- epk rusak / titik orde rendah jatuh ke teks biasa, bukan crash.
- Klien terenkripsi implementasi independen (X25519 RFC 7748 +
  HKDF-SHA256 + AES-256-GCM murni Python di berkas ini, tanpa
  dependensi) bisa handshake, ping, get_blocks, dan mengirim fork
  yang diterima sesuai fork-choice; fork lebih ringan ditolak.
- Peer nakal (frame enc rusak, replay counter, teks biasa sesudah
  sepakat, frame > MAX_MSG) diputus dan rantai tidak berubah.
Jalankan manual atau lewat tests/run_tests.sh (binary sudah ter-build).
"""
import base64, hashlib, hmac, json, os, socket, subprocess, sys
import tempfile, threading, time, urllib.request

CPP_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BIN = os.path.join(CPP_DIR, "chinesetahild")
MAGIC = "CTAHIL"
GENESIS_HASH = "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18"
MAX_MSG = 10 * 1024 * 1024

PASS = FAIL = 0
def check(name, cond):
    global PASS, FAIL
    if cond:
        print("LOLOS:", name); PASS += 1
    else:
        print("GAGAL:", name); FAIL += 1

# ---------- kripto independen: X25519 + HKDF + AES-256-GCM ----------
def x25519(scalar_bytes, u_bytes):
    p = 2**255 - 19
    k = bytearray(scalar_bytes)
    k[0] &= 248; k[31] &= 127; k[31] |= 64
    n = int.from_bytes(k, "little")
    x1 = int.from_bytes(u_bytes, "little") & (2**255 - 1)
    x2, z2, x3, z3, swap = 1, 0, x1, 1, 0
    a24 = 121665
    for t in range(254, -1, -1):
        bit = (n >> t) & 1
        swap ^= bit
        if swap:
            x2, x3 = x3, x2; z2, z3 = z3, z2
        swap = bit
        a = (x2 + z2) % p; aa = a * a % p
        b = (x2 - z2) % p; bb = b * b % p
        e = (aa - bb) % p
        c = (x3 + z3) % p; d = (x3 - z3) % p
        da = d * a % p; cb = c * b % p
        x3 = (da + cb) ** 2 % p
        z3 = x1 * (da - cb) ** 2 % p
        x2 = aa * bb % p
        z2 = e * (aa + a24 * e) % p
    if swap:
        x2, x3 = x3, x2; z2, z3 = z3, z2
    return (x2 * pow(z2, p - 2, p) % p).to_bytes(32, "little")

def hkdf(ikm, salt, info, length=32):
    prk = hmac.new(salt, ikm, hashlib.sha256).digest()
    out, t = b"", b""
    for i in range(1, 256):
        t = hmac.new(prk, t + info + bytes([i]), hashlib.sha256).digest()
        out += t
        if len(out) >= length:
            return out[:length]
    raise AssertionError("hkdf terlalu panjang")

def _gf_mul(a, b):
    r = 0
    while b:
        if b & 1:
            r ^= a
        a = ((a << 1) ^ 0x11b) & 0xff if a & 0x80 else a << 1
        b >>= 1
    return r

def _make_sbox():
    sbox = []
    for x in range(256):
        inv = 0 if x == 0 else next(y for y in range(1, 256)
                                     if _gf_mul(x, y) == 1)
        s = inv
        for shift in (1, 2, 3, 4):
            s ^= ((inv << shift) | (inv >> (8 - shift))) & 0xff
        sbox.append((s ^ 0x63) & 0xff)
    return sbox

SBOX = _make_sbox()
RCON = [1, 2, 4, 8, 16, 32, 64, 128, 27, 54, 108, 216, 171, 77]

def _aes256_round_keys(key):
    words = [list(key[i:i + 4]) for i in range(0, 32, 4)]
    for i in range(8, 60):
        temp = list(words[i - 1])
        if i % 8 == 0:
            temp = [SBOX[temp[1]] ^ RCON[i // 8 - 1], SBOX[temp[2]],
                    SBOX[temp[3]], SBOX[temp[0]]]
        elif i % 8 == 4:
            temp = [SBOX[b] for b in temp]
        words.append([words[i - 8][j] ^ temp[j] for j in range(4)])
    return words  # 60 kata; ronde r memakai kata 4r..4r+3

def _aes256_encrypt_block(key, block):
    words = _aes256_round_keys(key)
    state = [block[i] ^ words[i // 4][i % 4] for i in range(16)]
    for rnd in range(1, 15):
        state = [SBOX[b] for b in state]
        # ShiftRows: baris r bergeser kiri r (state[r + 4c])
        state = [state[r + 4 * ((c + r) % 4)]
                 for c in range(4) for r in range(4)]
        # susun ulang ke urutan kolom: indeks r+4c
        state = [state[4 * c + r] for c in range(4) for r in range(4)]
        if rnd < 14:
            mixed = [0] * 16
            for c in range(4):
                a = state[4 * c:4 * c + 4]
                mixed[4 * c + 0] = _gf_mul(a[0], 2) ^ _gf_mul(a[1], 3) ^ a[2] ^ a[3]
                mixed[4 * c + 1] = a[0] ^ _gf_mul(a[1], 2) ^ _gf_mul(a[2], 3) ^ a[3]
                mixed[4 * c + 2] = a[0] ^ a[1] ^ _gf_mul(a[2], 2) ^ _gf_mul(a[3], 3)
                mixed[4 * c + 3] = _gf_mul(a[0], 3) ^ a[1] ^ a[2] ^ _gf_mul(a[3], 2)
            state = mixed
        rk = words[4 * rnd:4 * rnd + 4]
        state = [state[i] ^ rk[i // 4][i % 4] for i in range(16)]
    return bytes(state)

def _ghash(h, aad, ct):
    def gf128_mul(x, y):
        z, v = 0, y
        for i in range(128):
            if (x >> (127 - i)) & 1:
                z ^= v
            v = (v >> 1) ^ (0xe1000000000000000000000000000000
                             if v & 1 else 0)
        return z
    hint = int.from_bytes(h, "big")
    data = aad + b"\x00" * (-len(aad) % 16) + ct + b"\x00" * (-len(ct) % 16)
    data += (len(aad) * 8).to_bytes(8, "big") + (len(ct) * 8).to_bytes(8, "big")
    y = 0
    for i in range(0, len(data), 16):
        y = gf128_mul(y ^ int.from_bytes(data[i:i + 16], "big"), hint)
    return y.to_bytes(16, "big")

def aes_gcm_encrypt(key, nonce, aad, plaintext):
    h = _aes256_encrypt_block(key, b"\x00" * 16)
    j0 = nonce + b"\x00\x00\x00\x01"
    ct = bytearray()
    for i in range(0, len(plaintext), 16):
        counter = nonce + (2 + i // 16).to_bytes(4, "big")
        stream = _aes256_encrypt_block(key, counter)
        chunk = plaintext[i:i + 16]
        ct += bytes(a ^ b for a, b in zip(chunk, stream))
    s = _ghash(h, aad, bytes(ct))
    tag = bytes(a ^ b for a, b in zip(s, _aes256_encrypt_block(key, j0)))
    return bytes(ct) + tag

def aes_gcm_decrypt(key, nonce, aad, ct_tag):
    ct, tag = ct_tag[:-16], ct_tag[-16:]
    h = _aes256_encrypt_block(key, b"\x00" * 16)
    j0 = nonce + b"\x00\x00\x00\x01"
    s = _ghash(h, aad, ct)
    expect = bytes(a ^ b for a, b in zip(s, _aes256_encrypt_block(key, j0)))
    if not hmac.compare_digest(expect, tag):
        raise ValueError("tag GCM tidak cocok")
    pt = bytearray()
    for i in range(0, len(ct), 16):
        counter = nonce + (2 + i // 16).to_bytes(4, "big")
        stream = _aes256_encrypt_block(key, counter)
        pt += bytes(a ^ b for a, b in zip(ct[i:i + 16], stream))
    return bytes(pt)

class EncClient:
    """Klien P2P terenkripsi enc1 sisi initiator."""
    def __init__(self, port, source_ip=None):
        self.sock = socket.socket()
        self.sock.settimeout(10)
        if source_ip:
            self.sock.bind((source_ip, 0))
        self.sock.connect(("127.0.0.1", port))
        self.file = self.sock.makefile("rb")
        self.priv = os.urandom(32)
        self.pub = x25519(self.priv, (9).to_bytes(32, "little"))
        self.send_ctr = 0
        self.recv_ctr = 0
        self.send_key = self.recv_key = None
        self.peer_version = None

    def _send_line(self, data):
        self.sock.sendall(data + b"\n")

    def _read_line(self):
        line = self.file.readline()
        if not line:
            raise ConnectionError("koneksi ditutup peer")
        return line.rstrip(b"\n")

    def handshake(self):
        self._send_line(json.dumps({
            "type": "version", "magic": MAGIC, "version": 1, "height": 0,
            "tip": GENESIS_HASH, "port": 1,
            "caps": ["range", "peers", "orphan", "enc1"],
            "epk": self.pub.hex()}).encode())
        self.peer_version = json.loads(self._read_line())
        epk = self.peer_version.get("epk", "")
        assert "enc1" in self.peer_version.get("caps", []), self.peer_version
        assert len(epk) == 64 and epk == epk.lower(), epk
        peer_pub = bytes.fromhex(epk)
        shared = x25519(self.priv, peer_pub)
        assert shared != b"\x00" * 32
        salt = hashlib.sha256(MAGIC.encode() + b"\x00" + self.pub
                              + peer_pub).digest()
        def info(direction):
            return (MAGIC + " enc1 " + direction).encode() + b"\x00" \
                + self.pub + peer_pub
        self.send_key = hkdf(shared, salt, info("initiator->responder"))
        self.recv_key = hkdf(shared, salt, info("responder->initiator"))
        ack = self.read_msg()
        assert ack == {"type": "verack", "magic": MAGIC}, ack
        return self.peer_version

    def frame_for(self, obj, ctr=None):
        ctr = self.send_ctr if ctr is None else ctr
        nonce = b"\x00" * 4 + ctr.to_bytes(8, "big")
        aad = (MAGIC + "|i2r|").encode() + ctr.to_bytes(8, "big")
        ct = aes_gcm_encrypt(self.send_key, nonce, aad,
                             json.dumps(obj).encode())
        return json.dumps({"type": "enc", "n": ctr,
                           "ct": base64.b64encode(ct).decode()}).encode()

    def send_msg(self, obj):
        self._send_line(self.frame_for(obj))
        self.send_ctr += 1

    def read_msg(self):
        frame = json.loads(self._read_line())
        assert frame.get("type") == "enc", frame
        assert frame.get("n") == self.recv_ctr, frame
        nonce = b"\x00" * 4 + self.recv_ctr.to_bytes(8, "big")
        aad = (MAGIC + "|r2i|").encode() + self.recv_ctr.to_bytes(8, "big")
        pt = aes_gcm_decrypt(self.recv_key, nonce, aad,
                             base64.b64decode(frame["ct"]))
        self.recv_ctr += 1
        return json.loads(pt)

    def expect_closed(self):
        self.sock.settimeout(5)
        try:
            data = self.file.readline()
        except (ConnectionResetError, socket.timeout):
            return True
        return data == b""

    def close(self):
        try:
            self.sock.close()
        except Exception:
            pass

# ---------- rantai uji ----------
def sha256d(b):
    return hashlib.sha256(hashlib.sha256(b).digest()).digest()

def canon(o):
    return json.dumps(o, sort_keys=True, separators=(",", ":")).encode()

def build_chain(height, coinbase_to):
    cb0 = {"sender": "COINBASE",
           "recipient": "CTGENESISBURNADDRESS00000000000000",
           "amount": 50000, "nonce": 0, "pubkey": "", "sig": []}
    cb0["txid"] = sha256d(canon(cb0)).hex()
    blocks = [{"index": 0, "timestamp": 1735689600,
               "prev_hash": "0" * 64, "merkle_root": cb0["txid"],
               "nonce": 31900, "difficulty": 4, "hash": GENESIS_HASH,
               "txs": [cb0]}]
    for i in range(1, height + 1):
        cb = {"sender": "COINBASE", "recipient": coinbase_to,
              "amount": 50000, "nonce": i, "pubkey": "", "sig": []}
        cb["txid"] = sha256d(canon(cb)).hex()
        ts = 1735689600 + 200 * i
        diff = 4 if i <= 10 else 3
        nonce = 0
        while True:
            head = {"difficulty": diff, "index": i,
                    "merkle_root": cb["txid"], "nonce": nonce,
                    "prev_hash": blocks[-1]["hash"], "timestamp": ts}
            h = sha256d(canon(head)).hex()
            if h.startswith("0" * diff):
                break
            nonce += 1
        blocks.append({"index": i, "timestamp": ts,
                       "prev_hash": blocks[-1]["hash"],
                       "merkle_root": cb["txid"], "nonce": nonce,
                       "difficulty": diff, "hash": h, "txs": [cb]})
    return blocks

def write_chain(directory, blocks):
    os.makedirs(os.path.join(directory, "data"), exist_ok=True)
    with open(os.path.join(directory, "data", "chain.txt"), "w") as f:
        for b in blocks:
            line = ";".join("%s>%s:%d:%d::" % (t["sender"], t["recipient"],
                                               t["amount"], t["nonce"])
                            for t in b["txs"])
            f.write("%d\t%s\t%s\t%d\t%s\t%d\t%d\n" % (
                b["index"], b["prev_hash"], b["hash"], b["nonce"], line,
                b["timestamp"], b["difficulty"]))

def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]; s.close(); return p

def get_json(port, path):
    with urllib.request.urlopen(f"http://127.0.0.1:{port}{path}",
                                timeout=5) as r:
        return json.load(r)

def wait_height(api_port, height, timeout=30):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        try:
            last = get_json(api_port, "/")
            if last["height"] == height:
                return True
        except Exception:
            pass
        time.sleep(0.25)
    print("tinggi tidak sampai", height, "terakhir", last)
    return False

def start_node(directory, p2p_port, api_port, peer=None):
    args = [BIN, "node", "--port", str(p2p_port),
            "--api-port", str(api_port)]
    if peer:
        args += ["--peer", peer]
    return subprocess.Popen(args, cwd=directory,
                            stdout=subprocess.DEVNULL,
                            stderr=subprocess.DEVNULL)

class RecordingProxy:
    """Proxy TCP pencatat baris dua arah (bukti kabel terenkripsi)."""
    def __init__(self, target_port):
        self.target_port = target_port
        self.lines = {"c2s": [], "s2c": []}
        self.lock = threading.Lock()
        self.server = socket.socket()
        self.server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.server.bind(("127.0.0.1", 0))
        self.port = self.server.getsockname()[1]
        self.server.listen(4)
        self.thread = threading.Thread(target=self._accept, daemon=True)
        self.thread.start()

    def _accept(self):
        while True:
            try:
                client, _ = self.server.accept()
            except OSError:
                return
            upstream = socket.create_connection(
                ("127.0.0.1", self.target_port), timeout=10)
            for src, dst, key in ((client, upstream, "c2s"),
                                  (upstream, client, "s2c")):
                threading.Thread(target=self._pump,
                                 args=(src, dst, key), daemon=True).start()

    def _pump(self, src, dst, key):
        buf = b""
        try:
            while True:
                data = src.recv(65536)
                if not data:
                    break
                buf += data
                while b"\n" in buf:
                    line, buf = buf.split(b"\n", 1)
                    with self.lock:
                        self.lines[key].append(line)
                dst.sendall(data)
        except OSError:
            pass
        try:
            dst.shutdown(socket.SHUT_WR)
        except OSError:
            pass

    def close(self):
        self.server.close()

def plain_client(port, version_extra=None, source_ip=None):
    sock = socket.socket()
    sock.settimeout(10)
    if source_ip:
        sock.bind((source_ip, 0))
    sock.connect(("127.0.0.1", port))
    f = sock.makefile("rb")
    version = {"type": "version", "magic": MAGIC, "version": 1,
               "height": 0, "tip": GENESIS_HASH, "port": 1}
    if version_extra:
        version.update(version_extra)
    sock.sendall(json.dumps(version).encode() + b"\n")
    ver = json.loads(f.readline())
    ack = json.loads(f.readline())
    return sock, f, ver, ack

def main():
    # Kripto klien tes: kesepakatan DH dua pihak + vektor AES-256-GCM
    # kunci/nonce nol; interoperabilitas sesungguhnya dibuktikan di
    # bawah melawan OpenSSL node (handshake klien enc independen).
    priv_a, priv_b = os.urandom(32), os.urandom(32)
    pub_a = x25519(priv_a, (9).to_bytes(32, "little"))
    pub_b = x25519(priv_b, (9).to_bytes(32, "little"))
    check("X25519 kesepakatan dua pihak + AES-256-GCM vektor nol",
          x25519(priv_a, pub_b) == x25519(priv_b, pub_a)
          and x25519(priv_a, pub_b) != b"\x00" * 32
          and aes_gcm_encrypt(bytes(32), bytes(12), b"",
                              bytes(16)).hex()
          == "cea7403d4d606b6e074ec5d3baf39d18"
             "d0d1c8a799996bf0265b98b5d48ab919")
    sink_a = "CTBNTPaW8S4mYFzjSP74QCt7k2adHEuhtJ2"
    sink_b = "CT2Qew9628up4XwNAGWsP66GfaBhicW973g"
    chain_a = build_chain(12, sink_a)
    chain_b = build_chain(15, sink_b)  # fork lebih berat dari A
    procs = []
    try:
        with tempfile.TemporaryDirectory() as tmp:
            # ---- node A (rantai 12) + proxy pencatat + node B kosong ----
            dir_a = os.path.join(tmp, "a"); os.makedirs(dir_a)
            write_chain(dir_a, chain_a)
            p2p_a, api_a = free_port(), free_port()
            procs.append(start_node(dir_a, p2p_a, api_a))
            check("node A hidup tinggi 12", wait_height(api_a, 12))
            proxy = RecordingProxy(p2p_a)
            dir_b = os.path.join(tmp, "b"); os.makedirs(dir_b)
            p2p_b, api_b = free_port(), free_port()
            procs.append(start_node(dir_b, p2p_b, api_b,
                                    peer=f"127.0.0.1:{proxy.port}"))
            check("node B sinkron dari A lewat proxy", wait_height(api_b, 12))
            time.sleep(0.5)
            c2s, s2c = proxy.lines["c2s"], proxy.lines["s2c"]
            ver_i = json.loads(c2s[0]); ver_r = json.loads(s2c[0])
            check("kabel: version initiator menawarkan enc1+epk 64 hex kecil",
                  "enc1" in ver_i.get("caps", [])
                  and len(ver_i.get("epk", "")) == 64
                  and ver_i["epk"] == ver_i["epk"].lower())
            check("kabel: version responder membalas enc1+epk",
                  "enc1" in ver_r.get("caps", [])
                  and len(ver_r.get("epk", "")) == 64)
            rest_c2s, rest_s2c = c2s[1:], s2c[1:]
            def all_enc(lines):
                return bool(lines) and all(
                    json.loads(x).get("type") == "enc" for x in lines)
            check("kabel: semua frame sesudah version terenkripsi (dua arah)",
                  all_enc(rest_c2s) and all_enc(rest_s2c))
            wire = b"\n".join(rest_c2s + rest_s2c)
            check("kabel: tidak ada plaintext verack/get_blocks/blocks/"
                  "get_mempool",
                  all(m not in wire for m in
                      (b"verack", b"get_blocks", b'"blocks"',
                       b"get_mempool", b'"height"')))
            def counters(lines):
                return [json.loads(x)["n"] for x in lines]
            check("kabel: counter per arah mulai 0 berurutan",
                  counters(rest_c2s) == list(range(len(rest_c2s)))
                  and counters(rest_s2c) == list(range(len(rest_s2c))))
            tip_b = get_json(api_b, "/chain")["blocks"][-1]["hash"]
            check("node B tip sama dengan A",
                  tip_b == chain_a[-1]["hash"])
            proxy.close()

            # ---- klien teks biasa gaya lama (wallet lama) ----
            sock, f, ver, ack = plain_client(p2p_a)
            check("klien lama: version balasan tanpa epk/enc1, verack polos",
                  "epk" not in ver and "enc1" not in ver.get("caps", [])
                  and ack.get("type") == "verack")
            sock.sendall(b'{"type":"get_blocks","from":0,"count":5}\n')
            reply = json.loads(f.readline())
            check("klien lama: get_blocks teks biasa",
                  reply.get("type") == "blocks"
                  and len(reply.get("blocks", [])) == 5
                  and reply.get("height") == 12)
            sock.sendall(b'{"type":"get_chain"}\n')
            reply = json.loads(f.readline())
            check("klien lama: get_chain teks biasa",
                  reply.get("type") == "chain"
                  and len(reply.get("blocks", [])) == 13)
            sock.sendall(b'{"type":"ping"}\n')
            check("klien lama: ping/pong teks biasa",
                  json.loads(f.readline()).get("type") == "pong")
            sock.close()

            # ---- epk rusak / orde rendah: jatuh teks biasa ----
            for name, extra in (
                    ("epk bukan hex", {"caps": ["enc1"], "epk": "ZZZ"}),
                    ("epk huruf besar", {"caps": ["enc1"],
                                         "epk": "A" * 64}),
                    ("epk nol orde rendah", {"caps": ["enc1"],
                                             "epk": "0" * 64}),
                    ("epk tanpa caps enc1", {"epk": "a" * 64})):
                sock, f, ver, ack = plain_client(p2p_a, extra)
                sock.sendall(b'{"type":"ping"}\n')
                pong = json.loads(f.readline())
                check(f"jatuh teks biasa: {name}",
                      "epk" not in ver
                      and "enc1" not in ver.get("caps", [])
                      and ack.get("type") == "verack"
                      and pong.get("type") == "pong")
                sock.close()

            # ---- klien terenkripsi independen ----
            client = EncClient(p2p_a)
            client.handshake()
            client.send_msg({"type": "ping"})
            check("klien enc independen: verack+ping/pong terenkripsi",
                  client.read_msg().get("type") == "pong")
            client.send_msg({"type": "get_blocks", "from": 10, "count": 3})
            reply = client.read_msg()
            check("klien enc independen: get_blocks terenkripsi",
                  reply.get("type") == "blocks"
                  and len(reply.get("blocks", [])) == 3
                  and reply["blocks"][-1]["hash"] == chain_a[-1]["hash"])
            client.close()

            # ---- fork/reorg lewat koneksi terenkripsi ----
            dir_c = os.path.join(tmp, "c"); os.makedirs(dir_c)
            write_chain(dir_c, chain_a)
            p2p_c, api_c = free_port(), free_port()
            procs.append(start_node(dir_c, p2p_c, api_c))
            check("node C hidup tinggi 12", wait_height(api_c, 12))
            client = EncClient(p2p_c)
            client.handshake()
            client.send_msg({"type": "chain", "blocks": chain_b})
            client.send_msg({"type": "ping"})
            pong = client.read_msg()
            check("fork lebih berat lewat enc diterima (reorg ke 15)",
                  pong.get("type") == "pong"
                  and wait_height(api_c, 15)
                  and get_json(api_c, "/chain")["blocks"][-1]["hash"]
                  == chain_b[-1]["hash"])
            client.close()
            client = EncClient(p2p_c)
            client.handshake()
            client.send_msg({"type": "chain", "blocks": chain_a})
            client.send_msg({"type": "ping"})
            client.read_msg()
            check("fork lebih ringan lewat enc ditolak fork-choice",
                  get_json(api_c, "/")["height"] == 15)
            client.close()

            # ---- peer nakal: diputus, rantai tidak berubah ----
            # IP sumber berbeda per kasus supaya strike/ban per IP
            # tidak mencemari kasus berikutnya.
            client = EncClient(p2p_c, source_ip="127.0.0.2")
            client.handshake()
            frame = json.loads(client.frame_for({"type": "ping"}))
            raw = bytearray(base64.b64decode(frame["ct"]))
            raw[0] ^= 1
            frame["ct"] = base64.b64encode(bytes(raw)).decode()
            client._send_line(json.dumps(frame).encode())
            check("nakal: ciphertext dirusak diputus, rantai tetap 15",
                  client.expect_closed()
                  and get_json(api_c, "/")["height"] == 15)
            client.close()

            client = EncClient(p2p_c, source_ip="127.0.0.3")
            client.handshake()
            replay = client.frame_for({"type": "ping"})
            client._send_line(replay); client.send_ctr += 1
            client.read_msg()  # pong sah
            client._send_line(replay)  # replay counter 0
            check("nakal: replay counter diputus, rantai tetap 15",
                  client.expect_closed()
                  and get_json(api_c, "/")["height"] == 15)
            client.close()

            client = EncClient(p2p_c, source_ip="127.0.0.4")
            client.handshake()
            client._send_line(b'{"type":"ping"}')  # teks biasa sesudah sepakat
            check("nakal: teks biasa sesudah sepakat diputus",
                  client.expect_closed()
                  and get_json(api_c, "/")["height"] == 15)
            client.close()

            client = EncClient(p2p_c, source_ip="127.0.0.5")
            client.handshake()
            try:
                client.sock.sendall(b'{"type":"enc","n":0,"ct":"'
                                    + b"A" * (MAX_MSG + 16) + b'"}\n')
            except OSError:
                pass
            check("nakal: frame > MAX_MSG diputus, rantai tetap 15",
                  client.expect_closed()
                  and get_json(api_c, "/")["height"] == 15)
            client.close()
    finally:
        for p in procs:
            p.terminate()
        for p in procs:
            try:
                p.wait(timeout=5)
            except Exception:
                p.kill()
    print(f"== enc P2P: {PASS} lolos, {FAIL} gagal ==")
    return 0 if FAIL == 0 else 1

if __name__ == "__main__":
    sys.exit(main())
