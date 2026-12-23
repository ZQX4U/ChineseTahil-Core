#!/usr/bin/env python3
"""API HTTP ChineseTahil untuk wallet: GET /chain, POST /tx, POST /block."""
import json, os
from http.server import BaseHTTPRequestHandler, HTTPServer
from chinesetahil import Chain
DATA = os.path.join(os.path.dirname(os.path.abspath(__file__)), "data")
os.makedirs(DATA, exist_ok=True)
chain = Chain(os.path.join(DATA, "chain.json"))
class H(BaseHTTPRequestHandler):
    def _send(self, obj, code=200):
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)
    def do_GET(self):
        if self.path == "/chain":
            self._send({"blocks": chain.blocks, "height": chain.tip["index"]})
        elif self.path.startswith("/balance/"):
            self._send({"balance": chain.balance(self.path.split("/")[2])})
        else:
            self._send({"service": "ChineseTahil", "height": chain.tip["index"]})
    def do_POST(self):
        try:
            n = int(self.headers.get("Content-Length", 0))
            if n > 10_000_000: return self._send({"ok": False}, 413)
            data = json.loads(self.rfile.read(n) or b"{}")
        except Exception:
            return self._send({"ok": False}, 400)
        if self.path == "/tx":
            self._send({"ok": chain.add_tx(data)})
        elif self.path == "/block":
            blocks = chain.blocks + [data]
            ok = chain.validate(blocks)
            if ok:
                chain.blocks = blocks
                chain.mempool = [t for t in chain.mempool if t["txid"] not in {x["txid"] for x in data["txs"]}]
                chain.save()
            self._send({"ok": ok, "height": chain.tip["index"]})
        else:
            self._send({"ok": False}, 404)
    def log_message(self, *a): pass
if __name__ == "__main__":
    print("API ChineseTahil di port 8333")
    HTTPServer(("0.0.0.0", 8333), H).serve_forever()
