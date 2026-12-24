# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.
"""Semua fitur node Python + explorer di lab lokal: dispatch P2P semua tipe
pesan, mining rantai tes lewat CLI/API (bukan jaringan hidup), persistensi
restart API, dan paritas tiga bahasa explorer (id/en/zh)."""
import json, os, shutil, socket, subprocess, sys, tempfile, time, unittest
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(__file__))
from chinesetahil import Chain, Node, Wallet, coinbase, make_tx, merkle_root, block_hash, next_difficulty
from chain_helper import build_blocks, mature_chain

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MINER, SINK, ALICE = Wallet(11), Wallet(12), Wallet(13)


class FakeConn:
    def __init__(self): self.sent = []
    def sendall(self, data): self.sent.append(json.loads(data))


class TestDispatchSemuaPesan(unittest.TestCase):
    def setUp(self):
        self.chain = mature_chain(MINER.address, SINK.address)
        self.node = Node(self.chain, port=0, host="127.0.0.1")
        self.node.peers.add(("127.0.0.1", 9))  # lab: jangan sambung keluar

    def dispatch(self, msg):
        conn = FakeConn()
        ok = self.node._dispatch(conn, msg, "203.0.113.7")
        return ok, conn.sent

    def test_ping_get_blocks_get_chain_get_mempool_get_peers(self):
        ok, sent = self.dispatch({"type": "ping"})
        self.assertTrue(ok); self.assertEqual(sent[0]["type"], "pong")
        ok, sent = self.dispatch({"type": "get_blocks", "from": 100, "count": 2})
        self.assertTrue(ok)
        self.assertEqual([b["index"] for b in sent[0]["blocks"]], [100, 101])
        self.assertEqual(sent[0]["height"], 101)
        ok, sent = self.dispatch({"type": "get_chain"})
        self.assertTrue(ok); self.assertEqual(len(sent[0]["blocks"]), 102)
        ok, sent = self.dispatch({"type": "get_mempool"})
        self.assertTrue(ok); self.assertEqual(sent[0]["txs"], [])
        ok, sent = self.dispatch({"type": "get_peers"})
        self.assertTrue(ok); self.assertIn("127.0.0.1:9", sent[0]["peers"])

    def test_tx_mempool_block_chain_masuk(self):
        self.node.peers.clear()  # relay tidak menyambung ke mana pun di lab
        tx = make_tx(MINER, ALICE.address, 1000, 0)
        ok, _ = self.dispatch({"type": "tx", "tx": tx})
        self.assertTrue(ok)
        self.assertEqual(len(self.chain.mempool), 1)
        ok, sent = self.dispatch({"type": "get_mempool"})
        self.assertEqual(sent[0]["txs"][0]["txid"], tx["txid"])
        # blok berikutnya yang sah diterima lewat pesan block
        blk = {"index": 102, "timestamp": self.chain.tip["timestamp"] + 60,
               "prev_hash": self.chain.tip["hash"],
               "txs": [coinbase(SINK.address, 102), tx], "nonce": 0,
               "difficulty": next_difficulty(self.chain.blocks)}
        blk["merkle_root"] = merkle_root(blk["txs"])
        from chinesetahil import _find_nonce
        blk["nonce"], blk["hash"] = _find_nonce(blk)
        ok, _ = self.dispatch({"type": "block", "block": blk})
        self.assertTrue(ok)
        self.assertEqual(self.chain.tip["index"], 102)
        self.assertEqual(self.chain.balance(ALICE.address), 1000)
        # pesan chain yang lebih ringan diabaikan tanpa strike
        ok, _ = self.dispatch({"type": "chain", "blocks": self.chain.blocks[:50]})
        self.assertTrue(ok)
        self.assertEqual(self.chain.tip["index"], 102)
        # pesan mempool berisi tx sah
        tx2 = make_tx(MINER, ALICE.address, 2000, 1)
        ok, _ = self.dispatch({"type": "mempool", "txs": [tx2]})
        self.assertTrue(ok)
        self.assertEqual(len(self.chain.mempool), 1)


def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0))
    port = s.getsockname()[1]; s.close(); return port


class TestMiningLokalCliApi(unittest.TestCase):
    def run_cli(self, data_dir, *args):
        env = dict(os.environ, CT_DATA_DIR=data_dir)
        return subprocess.run([sys.executable, os.path.join(BASE, "cli.py"), *args],
                              capture_output=True, text=True, timeout=120, env=env)

    def test_cli_semua_perintah_rantai_tes(self):
        with tempfile.TemporaryDirectory() as td:
            r = self.run_cli(td, "wallet")
            self.assertEqual(r.returncode, 0, r.stderr)
            self.assertIn("Alamat: CT", r.stdout)
            r = self.run_cli(td, "mine")  # mining lokal rantai tes saja
            self.assertEqual(r.returncode, 0, r.stderr)
            self.assertIn("Blok #1", r.stdout)
            self.assertIn("Imbalan 50 CT", r.stdout)
            r = self.run_cli(td, "balance")
            self.assertIn("50 CT (matang 0 CT, belum matang 50 CT)", r.stdout)
            # kirim sebelum coinbase matang: ditolak bersih
            r = self.run_cli(td, "send", ALICE.address, "1")
            self.assertNotEqual(r.returncode, 0)
            r = self.run_cli(td, "explorer")
            self.assertIn("Total blok: 2 | Valid: True", r.stdout)
            r = self.run_cli(td, "validate")
            self.assertIn("Rantai valid: True", r.stdout)
            r = self.run_cli(td, "node", "--peer", "bukanpeer")
            self.assertNotEqual(r.returncode, 0)

    def test_api_post_block_tx_dan_restart(self):
        with tempfile.TemporaryDirectory() as td:
            # rantai tes matang ditulis langsung, API di data sementara
            blocks = build_blocks(MINER.address, SINK.address, height=101)
            with open(os.path.join(td, "chain.json"), "w") as f:
                json.dump(blocks, f)
            port = free_port()
            env = dict(os.environ, CT_API_PORT=str(port),
                       CT_API_BIND="127.0.0.1", CT_DATA_DIR=td)

            def start():
                proc = subprocess.Popen(
                    [sys.executable, os.path.join(BASE, "api.py")], env=env,
                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                for _ in range(50):
                    try:
                        with socket.create_connection(("127.0.0.1", port), timeout=2) as s:
                            s.sendall(b"GET /chain HTTP/1.1\r\nHost: x\r\n\r\n")
                            if b"200" in s.recv(4096)[:20]:
                                return proc
                    except OSError:
                        time.sleep(0.1)
                proc.kill(); raise AssertionError("API tidak start")

            def req(payload):
                with socket.create_connection(("127.0.0.1", port), timeout=5) as s:
                    s.settimeout(5); s.sendall(payload); data = b""
                    try:
                        while True:
                            chunk = s.recv(65536)
                            if not chunk: break
                            data += chunk
                    except (socket.timeout, ConnectionResetError):
                        pass
                    return data

            def post(path, obj):
                body = json.dumps(obj).encode()
                r = req(b"POST " + path + b" HTTP/1.1\r\nHost: x\r\n"
                        b"Content-Length: " + str(len(body)).encode()
                        + b"\r\n\r\n" + body)
                return json.loads(r.partition(b"\r\n\r\n")[2])

            proc = start()
            try:
                tx = make_tx(MINER, ALICE.address, 7000, 0)
                self.assertEqual(post(b"/tx", tx), {"ok": True})
                # blok lokal hasil mining rantai tes yang memuat tx itu
                chain = Chain(); chain.blocks = blocks
                blk = {"index": 102, "timestamp": blocks[-1]["timestamp"] + 60,
                       "prev_hash": blocks[-1]["hash"],
                       "txs": [coinbase(SINK.address, 102), tx], "nonce": 0,
                       "difficulty": next_difficulty(blocks)}
                blk["merkle_root"] = merkle_root(blk["txs"])
                from chinesetahil import _find_nonce
                blk["nonce"], blk["hash"] = _find_nonce(blk)
                r = post(b"/block", blk)
                self.assertEqual(r, {"ok": True, "height": 102})
                body = req(b"GET /balance/" + ALICE.address.encode()
                           + b" HTTP/1.1\r\nHost: x\r\n\r\n")
                bal = json.loads(body.partition(b"\r\n\r\n")[2])
                self.assertEqual(bal["balance"], 7000)
                # aset + explorer + 404
                self.assertIn(b"image/png",
                              req(b"GET /assets/ct-sycee.png HTTP/1.1\r\nHost: x\r\n\r\n")[:300])
                self.assertIn(b"404", req(b"GET /tidakada HTTP/1.1\r\nHost: x\r\n\r\n")[:20])
            finally:
                proc.terminate(); proc.wait(timeout=5)
            proc = start()  # restart: tinggi + saldo persisten
            try:
                body = req(b"GET /chain HTTP/1.1\r\nHost: x\r\n\r\n")
                data = json.loads(body.partition(b"\r\n\r\n")[2])
                self.assertEqual(data["height"], 102)
            finally:
                proc.terminate(); proc.wait(timeout=5)


@unittest.skipUnless(shutil.which("node"), "node tidak tersedia")
class TestExplorerTigaBahasa(unittest.TestCase):
    def test_paritas_kunci_dan_placeholder_id_en_zh(self):
        script = r"""
const fs=require('fs');
const html=fs.readFileSync(process.argv[1],'utf8');
const js=html.split('<script>')[1].split('</script>')[0];
const I18N=eval('('+js.slice(js.indexOf('const I18N=')+11,
  js.indexOf('const LOCALES=')).trim().replace(/;$/,'')+')');
const base=Object.keys(I18N.id).sort();
const ph=s=>[...String(s).matchAll(/\{(\w+)\}/g)].map(m=>m[1]).sort().join(',');
for(const l of ['id','en','zh']){
  const keys=Object.keys(I18N[l]).sort();
  if(JSON.stringify(keys)!==JSON.stringify(base)) throw new Error('kunci beda '+l);
  for(const k of base){
    if(!String(I18N[l][k]).trim()) throw new Error('kosong '+l+' '+k);
    if(ph(I18N[l][k])!==ph(I18N.id[k])) throw new Error('placeholder beda '+l+' '+k);
  }
}
const used=new Set([...html.matchAll(/data-i18n(?:-placeholder|-aria)?="(\w+)"/g)].map(m=>m[1]));
for(const k of used) if(!base.includes(k)) throw new Error('data-i18n tak dikenal '+k);
console.log('i18n ok', base.length, 'kunci x 3 bahasa');
"""
        r = subprocess.run(["node", "-e", script,
                            os.path.join(BASE, "explorer.html")],
                           capture_output=True, text=True, timeout=30)
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("i18n ok", r.stdout)


if __name__ == "__main__":
    unittest.main()
