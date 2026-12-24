#!/usr/bin/env python3
# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

"""API HTTP ChineseTahil untuk wallet: GET /chain, POST /tx, POST /block.

Endpoint publik hanya baca + kirim tx bertanda tangan / blok PoW.
Tidak ada endpoint admin. Batas body, timeout, rate limit per IP asli,
dan batas koneksi bersamaan melindungi node dari flood; validasi
konsensus tetap di chinesetahil.py.

Di belakang Caddy (peer loopback), IP asli diambil dari entri terakhir
X-Forwarded-For yang ditambahkan proxy lokal. Header itu TIDAK dipercaya
bila peer bukan loopback, supaya klien langsung tidak bisa memalsukan IP
untuk menghindari rate limit.
"""
import hashlib, ipaddress, json, os, re, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit, unquote
from chinesetahil import (Chain, FEE_TIERS, MIN_FEE, recommended_fee,
                          valid_address, strict_json_loads)
BASE = os.path.dirname(os.path.abspath(__file__))
DATA = os.environ.get("CT_DATA_DIR") or os.path.join(BASE, "data")
os.makedirs(DATA, exist_ok=True)
chain = Chain(os.path.join(DATA, "chain.json"))
MAX_BODY = 256 * 1024  # blok maks 100 tx jauh di bawah ini
MAX_CONNECTIONS = 64   # batas thread bersamaan (anti slowloris/flood koneksi)
MAX_HEADER_BYTES = 32 * 1024  # total header; stdlib hanya membatasi per-baris/jumlah
REQUEST_DEADLINE = 15  # detik absolut membaca request (header+body), anti drip slowloris
_rate_lock = threading.Lock()
_rate = {}  # (ip, bucket) -> [jendela_mulai, hitungan]
_chain_cache = {"key": None, "body": b"", "etag": ""}
# CORS terbatas: hanya origin wallet/explorer resmi + lokal (wallet desktop
# file:// mengirim Origin "null"); origin lain tidak mendapat header CORS.
CORS_ORIGINS = {"https://node.zqx4u.biz.id", "https://zqx4u.biz.id",
                "https://www.zqx4u.biz.id", "null"}
_CORS_LOCAL = re.compile(r"https?://(localhost|127\.0\.0\.1)(:\d+)?\Z")
def cors_origin(origin):
    """Origin yang boleh membaca respons, atau None bila tidak diizinkan."""
    if not origin: return None
    if origin in CORS_ORIGINS or _CORS_LOCAL.match(origin): return origin
    return None

def rate_ok(ip, limit, bucket=""):
    now = time.time()
    key = (ip, bucket)
    with _rate_lock:
        start, count = _rate.get(key, (now, 0))
        if now - start >= 60:
            start, count = now, 0
        count += 1
        _rate[key] = (start, count)
        if len(_rate) > 10000:  # cegah memori bengkak dari IP berganti-ganti
            _rate.clear(); _rate[key] = (start, count)
        return count <= limit

def client_ip(peer_ip, forwarded_for):
    """IP klien untuk rate limit. X-Forwarded-For hanya dipercaya dari
    proxy loopback (Caddy lokal); entri terakhir adalah IP yang dilihat
    proxy, entri sebelumnya bisa dipalsukan klien."""
    try:
        if not ipaddress.ip_address(peer_ip).is_loopback:
            return peer_ip
    except ValueError:
        return peer_ip
    if forwarded_for:
        last = forwarded_for.rsplit(",", 1)[-1].strip()
        try:
            return str(ipaddress.ip_address(last))
        except ValueError:
            pass
    return peer_ip

class _DeadlineReader:
    """rfile dengan deadline absolut: timeout socket adalah per-recv (idle),
    jadi drip 1 byte/detik bisa menahan koneksi selamanya, dan readline
    buffered stdlib tidak pernah me-rearm timeout di tengah satu baris.
    Reader ini recv sendiri dan memangkas timeout tiap recv ke sisa
    deadline request."""
    def __init__(self, conn, deadline, idle):
        self._conn, self._deadline, self._idle = conn, deadline, idle
        self._buf = bytearray(); self._eof = False
    def _fill(self):
        remaining = self._deadline - time.monotonic()
        if remaining <= 0: raise TimeoutError("deadline request terlampaui")
        self._conn.settimeout(min(self._idle, remaining))
        chunk = self._conn.recv(65536)
        if chunk: self._buf += chunk
        else: self._eof = True
    def readline(self, size=-1):
        while True:
            nl = self._buf.find(b"\n")
            if nl >= 0 and (size < 0 or nl + 1 <= size):
                line = bytes(self._buf[:nl + 1]); del self._buf[:nl + 1]
                return line
            if size >= 0 and len(self._buf) >= size:
                line = bytes(self._buf[:size]); del self._buf[:size]
                return line
            if self._eof:
                line = bytes(self._buf); self._buf.clear(); return line
            self._fill()
    def read(self, size=-1):
        if size is None or size < 0:
            while not self._eof: self._fill()
            data = bytes(self._buf); self._buf.clear(); return data
        while len(self._buf) < size and not self._eof:
            self._fill()
        data = bytes(self._buf[:size]); del self._buf[:size]
        return data
    def close(self):
        pass  # socket ditutup handler sesudah wfile flush

class H(BaseHTTPRequestHandler):
    timeout = 10  # slowloris: koneksi idle diputus (deadline absolut di setup)
    server_version = "ChineseTahil"
    sys_version = ""
    def setup(self):
        super().setup()
        self.rfile = _DeadlineReader(
            self.connection,
            time.monotonic() + REQUEST_DEADLINE, self.timeout)
    def parse_request(self):
        if not super().parse_request():
            return False
        total = sum(len(k) + len(v) + 4 for k, v in self.headers.items())
        if total > MAX_HEADER_BYTES:
            self._send({"ok": False}, 431); return False
        # header cacat (tanpa colon, obs-fold, NUL/CR/LF di nilai, Host
        # ganda) ditolak: parser stdlib terlalu lenient, beda tafsir dengan
        # proxy di depan bisa jadi celah smuggling.
        values = [v for _, v in self.headers.items()]
        # defect multipart dari parser email diabaikan (Content-Type ditolak
        # 415 di do_POST); yang berbahaya hanya baris header tanpa colon.
        bad_defect = any(type(d).__name__ == "MissingHeaderBodySeparatorDefect"
                         for d in self.headers.defects)
        if (bad_defect or len(self.headers.get_all("Host") or []) > 1
                or any(c in v for v in values for c in "\r\n\x00")):
            self._send({"ok": False}, 400); return False
        return True
    def __getattr__(self, name):
        # method asing apa pun (BREW, get, ...) -> 405 JSON, bukan 501 HTML
        # bawaan stdlib yang memantulkan nama method.
        if name.startswith("do_"):
            return self._method_not_allowed
        raise AttributeError(name)
    def _ip(self):
        return client_ip(self.client_address[0],
                         self.headers.get("X-Forwarded-For"))
    def _headers(self, code, ctype, length, etag=None, cache="no-store", allow=None):
        try: self.connection.settimeout(10)  # deadline baca selesai; tulis wajar
        except OSError: pass
        self.send_response(code)
        if allow:
            self.send_header("Allow", allow)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(length))
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Content-Security-Policy",
                         "default-src 'self'; script-src 'self' 'unsafe-inline'; "
                         "style-src 'self' 'unsafe-inline'; img-src 'self'; "
                         "connect-src 'self'; object-src 'none'; "
                         "base-uri 'none'; frame-ancestors 'none'")
        self.send_header("Cache-Control", cache)
        origin = cors_origin(self.headers.get("Origin"))
        if origin:
            self.send_header("Access-Control-Allow-Origin", origin)
            self.send_header("Vary", "Origin")
        if etag:
            self.send_header("ETag", etag)
        self.send_header("Connection", "close")
        self.end_headers()
    def _send(self, obj, code=200, allow=None):
        body = json.dumps(obj).encode()
        self._headers(code, "application/json", len(body), allow=allow)
        if self.command != "HEAD":
            self.wfile.write(body)
    def do_GET(self):
        chain.reload_if_changed()  # ambil blok/tx terbaru dari proses P2P 8334
        path = urlsplit(self.path).path
        # /chain adalah respons terbesar: bucket rate sendiri yang lebih ketat
        if path == "/chain":
            if not rate_ok(self._ip(), 120, "chain"):
                return self._send({"ok": False, "error": "Batas permintaan terlampaui"}, 429)
        elif not rate_ok(self._ip(), 300, "get"):
            return self._send({"ok": False, "error": "Batas permintaan terlampaui"}, 429)
        if path in ("/", "/explorer"):
            p = os.path.join(BASE, "explorer.html")
            try:
                with open(p, "rb") as f:
                    body = f.read()
            except OSError:
                return self._send({"service": "ChineseTahil", "height": chain.tip["index"]})
            self._headers(200, "text/html; charset=utf-8", len(body))
            self.wfile.write(body)
        elif path in ("/assets/ct-sycee.png", "/assets/ct-sycee.jpg"):
            name = os.path.basename(path)
            p = os.path.join(BASE, "assets", name)
            try:
                with open(p, "rb") as f:
                    body = f.read()
            except OSError:
                return self._send({"ok": False}, 404)
            self._headers(200, "image/png" if name.endswith(".png") else "image/jpeg", len(body))
            self.wfile.write(body)
        elif path == "/chain":
            with chain.lock:
                key = (chain.tip["index"], chain.tip["hash"])
                if _chain_cache["key"] != key:
                    body = json.dumps({"blocks": chain.blocks,
                                       "height": chain.tip["index"]}).encode()
                    _chain_cache.update(
                        key=key, body=body,
                        etag='"' + hashlib.sha256(body).hexdigest()[:32] + '"')
                body, etag = _chain_cache["body"], _chain_cache["etag"]
            if self.headers.get("If-None-Match") == etag:
                return self._headers(304, "application/json", 0, etag=etag,
                                     cache="no-cache")
            self._headers(200, "application/json", len(body), etag=etag,
                          cache="no-cache")
            self.wfile.write(body)
        elif path == "/fee":
            with chain.lock:
                n = len(chain.mempool)
            self._send({"min_fee": MIN_FEE, "recommended_fee": recommended_fee(n),
                        "mempool": n, "tiers": [list(t) for t in FEE_TIERS]})
        elif path.startswith("/balance/"):
            parts = path.split("/")
            if len(parts) != 3: return self._send({"ok": False}, 404)
            addr = unquote(parts[2])
            if not valid_address(addr):
                return self._send({"ok": False, "error": "Alamat tidak valid"}, 400)
            with chain.lock:
                self._send(chain.balance_detail(addr))
        else:
            self._send({"ok": False}, 404)
    def do_POST(self):
        chain.reload_if_changed()
        if not rate_ok(self._ip(), 60, "post"):
            return self._send({"ok": False, "error": "Batas permintaan terlampaui"}, 429)
        path = urlsplit(self.path).path
        if path not in ("/tx", "/block"):
            return self._send({"ok": False}, 404)
        # hanya JSON: text/plain dsb adalah "simple request" lintas origin
        # tanpa preflight CORS; wallet resmi selalu mengirim application/json.
        ctype = (self.headers.get("Content-Type") or "").split(";", 1)[0].strip().lower()
        if ctype != "application/json":
            return self._send({"ok": False}, 415)
        try:
            # tolak request smuggling: chunked / Content-Length ganda / bukan digit murni
            if self.headers.get("Transfer-Encoding") is not None:
                return self._send({"ok": False}, 400)
            lens = self.headers.get_all("Content-Length") or []
            if len(lens) != 1: return self._send({"ok": False}, 411)
            raw_len = lens[0].strip()
            if not raw_len.isdigit(): return self._send({"ok": False}, 400)
            n = int(raw_len)
            if n > MAX_BODY: return self._send({"ok": False}, 413)
            data = strict_json_loads(self.rfile.read(n) or b"{}")
        except (ValueError, RecursionError):
            return self._send({"ok": False}, 400)
        if not isinstance(data, dict):
            return self._send({"ok": False}, 400)
        try:
            if path == "/tx":
                self._send({"ok": chain.add_tx(data)})
            else:
                with chain.lock:
                    cand = chain.blocks + [data]
                ok = chain.replace(cand)  # fork choice + bersih mempool, sama seperti P2P
                self._send({"ok": ok, "height": chain.tip["index"]})
        except Exception:
            # mis. file rantai disk korup: jawab 500 bersih, jangan putus koneksi
            self._send({"ok": False, "error": "Node tidak dapat menyimpan rantai"}, 500)
    def do_OPTIONS(self):
        # preflight CORS (mis. POST /tx dari wallet desktop): hanya origin
        # terdaftar yang mendapat header izin; selain itu tanpa header CORS
        origin = cors_origin(self.headers.get("Origin"))
        try: self.connection.settimeout(10)
        except OSError: pass
        self.send_response(204)
        if origin:
            self.send_header("Access-Control-Allow-Origin", origin)
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            self.send_header("Access-Control-Allow-Headers", "Content-Type")
            self.send_header("Access-Control-Max-Age", "600")
            self.send_header("Vary", "Origin")
        self.send_header("Content-Length", "0")
        self.send_header("Connection", "close")
        self.end_headers()
    def _method_not_allowed(self):
        self._send({"ok": False}, 405, allow="GET, POST, OPTIONS")
    do_HEAD = do_PUT = do_DELETE = do_PATCH = _method_not_allowed
    do_TRACE = do_CONNECT = _method_not_allowed
    def log_message(self, *a): pass

class Server(ThreadingHTTPServer):
    daemon_threads = True
    def handle_error(self, request, client_address):
        # putus/timeout klien bukan error server: jangan banjir log traceback
        if isinstance(sys.exc_info()[1], (ConnectionError, TimeoutError)):
            return
        super().handle_error(request, client_address)
    def __init__(self, *a, **kw):
        self._sem = threading.Semaphore(MAX_CONNECTIONS)
        super().__init__(*a, **kw)
    def process_request(self, request, client_address):
        if not self._sem.acquire(blocking=False):
            request.close()  # penuh: tolak cepat, jangan buat thread tanpa batas
            return
        try:
            super().process_request(request, client_address)
        except Exception:
            self._sem.release()
            raise
    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            self._sem.release()

if __name__ == "__main__":
    bind = os.environ.get("CT_API_BIND", "127.0.0.1")  # di belakang Caddy HTTPS
    port = int(os.environ.get("CT_API_PORT", "8333"))
    print(f"API ChineseTahil berjalan pada {bind}:{port} (P2P terpisah pada port 8334)")
    Server((bind, port), H).serve_forever()
