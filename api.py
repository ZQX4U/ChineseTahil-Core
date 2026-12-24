#!/usr/bin/env python3
# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

"""API HTTP ChineseTahil untuk wallet: GET /chain, POST /tx, POST /block.

Endpoint publik hanya baca + kirim tx bertanda tangan / blok PoW.
Tidak ada endpoint admin. Batas body, timeout, dan rate limit per IP
melindungi node dari flood; validasi konsensus tetap di chinesetahil.py.
"""
import json, os, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit, unquote
from chinesetahil import Chain, valid_address, strict_json_loads
DATA = os.path.join(os.path.dirname(os.path.abspath(__file__)), "data")
os.makedirs(DATA, exist_ok=True)
chain = Chain(os.path.join(DATA, "chain.json"))
MAX_BODY = 256 * 1024  # blok maks 100 tx jauh di bawah ini
_rate_lock = threading.Lock()
_rate = {}  # ip -> [jendela_mulai, hitungan]

def rate_ok(ip, limit):
    now = time.time()
    with _rate_lock:
        start, count = _rate.get(ip, (now, 0))
        if now - start >= 60:
            start, count = now, 0
        count += 1
        _rate[ip] = (start, count)
        if len(_rate) > 10000:  # cegah memori bengkak dari IP berganti-ganti
            _rate.clear(); _rate[ip] = (start, count)
        return count <= limit

class H(BaseHTTPRequestHandler):
    timeout = 10  # slowloris: koneksi lambat diputus
    server_version = "ChineseTahil"
    sys_version = ""
    def _headers(self, code, ctype, length):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(length))
        self.send_header("X-Content-Type-Options", "nosniff")
        origin = self.headers.get("Origin", "")
        if origin in ("null", "https://node.zqx4u.biz.id", "http://localhost", "https://localhost", "http://127.0.0.1", "https://127.0.0.1") or origin.startswith(("http://localhost:", "https://localhost:", "http://127.0.0.1:", "https://127.0.0.1:")):
            self.send_header("Access-Control-Allow-Origin", origin)
            self.send_header("Vary", "Origin")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            self.send_header("Access-Control-Allow-Headers", "Content-Type")
            self.send_header("Access-Control-Max-Age", "600")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        self.end_headers()
    def _send(self, obj, code=200):
        body = json.dumps(obj).encode()
        self._headers(code, "application/json", len(body))
        self.wfile.write(body)
    def do_GET(self):
        chain.reload_if_changed()  # ambil blok/tx terbaru dari proses P2P 8334
        if not rate_ok(self.client_address[0], 300):
            return self._send({"ok": False, "error": "Batas permintaan terlampaui"}, 429)
        path = urlsplit(self.path).path
        if path in ("/", "/explorer"):
            p = os.path.join(os.path.dirname(os.path.abspath(__file__)), "explorer.html")
            try:
                body = open(p, "rb").read()
            except OSError:
                return self._send({"service": "ChineseTahil", "height": chain.tip["index"]})
            self._headers(200, "text/html; charset=utf-8", len(body))
            self.wfile.write(body)
        elif path in ("/assets/ct-sycee.png", "/assets/ct-sycee.jpg"):
            name = os.path.basename(path)
            p = os.path.join(os.path.dirname(os.path.abspath(__file__)), "assets", name)
            try:
                body = open(p, "rb").read()
            except OSError:
                return self._send({"ok": False}, 404)
            self._headers(200, "image/png" if name.endswith(".png") else "image/jpeg", len(body))
            self.wfile.write(body)
        elif path == "/chain":
            with chain.lock:
                self._send({"blocks": chain.blocks, "height": chain.tip["index"]})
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
        if not rate_ok(self.client_address[0], 60):
            return self._send({"ok": False, "error": "Batas permintaan terlampaui"}, 429)
        path = urlsplit(self.path).path
        if path not in ("/tx", "/block"):
            return self._send({"ok": False}, 404)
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
        if path == "/tx":
            self._send({"ok": chain.add_tx(data)})
        else:
            with chain.lock:
                cand = chain.blocks + [data]
            ok = chain.replace(cand)  # fork choice + bersih mempool, sama seperti P2P
            self._send({"ok": ok, "height": chain.tip["index"]})
    def _method_not_allowed(self):
        self._send({"ok": False}, 405)
    do_PUT = do_DELETE = do_PATCH = _method_not_allowed
    def do_OPTIONS(self):
        self._headers(204, "text/plain", 0)
    def log_message(self, *a): pass
if __name__ == "__main__":
    bind = os.environ.get("CT_API_BIND", "127.0.0.1")  # di belakang Caddy HTTPS
    port = int(os.environ.get("CT_API_PORT", "8333"))
    print(f"API ChineseTahil berjalan pada {bind}:{port} (P2P terpisah pada port 8334)")
    srv = ThreadingHTTPServer((bind, port), H)
    srv.daemon_threads = True
    srv.serve_forever()
