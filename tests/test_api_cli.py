# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.
"""Tes API HTTP + CLI lokal: header keamanan, ETag /chain, rate limit per IP
asli di belakang proxy loopback (Caddy), method asing, CLI tidak membuat
wallet untuk perintah baca dan menolak jumlah tidak sah tanpa traceback.
Semua di direktori data sementara, bukan data/ proyek dan bukan jaringan hidup."""
import json, os, socket, stat, subprocess, sys, tempfile, time, unittest

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0))
    port = s.getsockname()[1]; s.close(); return port


def raw(port, payload):
    with socket.create_connection(("127.0.0.1", port), timeout=5) as s:
        s.settimeout(5); s.sendall(payload); data = b""
        try:
            while True:
                chunk = s.recv(65536)
                if not chunk:
                    break
                data += chunk
        except (socket.timeout, ConnectionResetError):
            pass
        return data


class TestApi(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.port = free_port()
        env = dict(os.environ, CT_API_PORT=str(cls.port),
                   CT_API_BIND="127.0.0.1", CT_DATA_DIR=cls.tmp.name)
        cls.proc = subprocess.Popen(
            [sys.executable, os.path.join(BASE, "api.py")], env=env,
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        for _ in range(50):
            try:
                if b"200" in raw(cls.port, b"GET /chain HTTP/1.1\r\nHost: x\r\n\r\n")[:20]:
                    break
            except OSError:
                time.sleep(0.1)

    @classmethod
    def tearDownClass(cls):
        cls.proc.terminate()
        try:
            cls.proc.wait(timeout=5)
        except Exception:
            cls.proc.kill()
        cls.tmp.cleanup()

    def test_explorer_header_keamanan(self):
        r = raw(self.port, b"GET / HTTP/1.1\r\nHost: x\r\n\r\n")
        self.assertIn(b"200", r[:20])
        self.assertIn(b"X-Content-Type-Options: nosniff", r)
        self.assertIn(b"X-Frame-Options: DENY", r)
        self.assertIn(b"Content-Security-Policy:", r)
        self.assertIn(b"frame-ancestors 'none'", r)

    def test_chain_etag_304_dan_genesis(self):
        r = raw(self.port, b"GET /chain HTTP/1.1\r\nHost: x\r\n\r\n")
        head, _, body = r.partition(b"\r\n\r\n")
        data = json.loads(body)
        self.assertEqual(data["blocks"][0]["hash"],
                         "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18")
        etag = [line.split(b": ", 1)[1] for line in head.split(b"\r\n")
                if line.lower().startswith(b"etag:")][0]
        r2 = raw(self.port, b"GET /chain HTTP/1.1\r\nHost: x\r\n"
                            b"If-None-Match: " + etag + b"\r\n\r\n")
        self.assertIn(b"304", r2[:20])

    def test_method_asing_405(self):
        for method in (b"HEAD", b"TRACE", b"PUT", b"DELETE"):
            r = raw(self.port, method + b" /chain HTTP/1.1\r\nHost: x\r\n\r\n")
            self.assertIn(b"405", r[:20], method)

    def test_rate_limit_per_ip_asli_di_belakang_proxy(self):
        # peer loopback = Caddy lokal; X-Forwarded-For entri terakhir = IP asli.
        # Satu IP penyerang tidak boleh mengunci semua pengguna (429 global).
        def post(ip):
            return raw(self.port,
                       b"POST /tx HTTP/1.1\r\nHost: x\r\nContent-Length: 2\r\n"
                       b"X-Forwarded-For: " + ip + b"\r\n\r\n{}")
        codes = [post(b"203.0.113.50").split(b" ")[1] for _ in range(65)]
        self.assertIn(b"429", codes)
        r = post(b"203.0.113.51")
        self.assertNotIn(b"429", r[:20])


class TestCli(unittest.TestCase):
    def run_cli(self, data_dir, *args):
        env = dict(os.environ, CT_DATA_DIR=data_dir)
        return subprocess.run([sys.executable, os.path.join(BASE, "cli.py"), *args],
                              capture_output=True, text=True, timeout=60, env=env)

    def test_perintah_baca_tidak_membuat_wallet(self):
        with tempfile.TemporaryDirectory() as td:
            for args in (("validate",), ("explorer",),
                         ("balance", "CT2Qew9628up4XwNAGWsP66GfaBhicW973g")):
                r = self.run_cli(td, *args)
                self.assertEqual(r.returncode, 0, (args, r.stderr))
                self.assertFalse(os.path.exists(os.path.join(td, "wallet.json")),
                                 args)

    def test_wallet_dibuat_izin_600(self):
        with tempfile.TemporaryDirectory() as td:
            r = self.run_cli(td, "wallet")
            self.assertEqual(r.returncode, 0, r.stderr)
            mode = stat.S_IMODE(os.stat(os.path.join(td, "wallet.json")).st_mode)
            self.assertEqual(mode, 0o600)

    def test_send_jumlah_tidak_sah_ditolak_bersih(self):
        with tempfile.TemporaryDirectory() as td:
            self.run_cli(td, "wallet")
            for amount in ("nan", "inf", "-1", "0", "0.0001"):
                r = self.run_cli(td, "send",
                                 "CTLoDDFaA7ynCsR28K4XgTRQVnkPUxcmzQ6", amount)
                self.assertNotEqual(r.returncode, 0, amount)
                self.assertNotIn("Traceback", r.stderr, amount)


if __name__ == "__main__":
    unittest.main()
