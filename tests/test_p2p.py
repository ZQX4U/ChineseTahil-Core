# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

import json, os, socket, sys, tempfile, time, unittest
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from chinesetahil import Chain, Node, Wallet, make_tx, genesis, NETWORK_MAGIC
sys.path.insert(0, os.path.dirname(__file__))
from chain_helper import mature_chain

def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]; s.close(); return p

class TestP2P(unittest.TestCase):
    def setUp(self):
        self.nodes = []
    def tearDown(self):
        for n in self.nodes: n.stop()
    def make_node(self, chain=None):
        node = Node(chain or Chain(), free_port(), host="127.0.0.1")
        node.start(); self.nodes.append(node)
        time.sleep(0.1)
        return node

    def test_genesis_tetap(self):
        self.assertEqual(genesis()["hash"],
            "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18")

    def test_dua_node_sinkron_blok_dan_tx(self):
        miner, recv = Wallet(), Wallet()
        chain_a = mature_chain(miner.address, Wallet(99).address)  # coinbase matang
        chain_b = Chain()
        block = chain_a.tip
        a = self.make_node(chain_a)
        b = self.make_node(chain_b)
        self.assertTrue(b.sync_from("127.0.0.1", a.port))
        self.assertEqual(chain_b.tip["hash"], block["hash"])
        self.assertEqual(chain_b.balance(miner.address), 50_000)
        # tx menyebar A -> B lewat broadcast (handshake + pesan tx)
        tx = make_tx(miner, recv.address, 5_000, 0)
        self.assertTrue(chain_a.add_tx(tx))
        a.peers.add(("127.0.0.1", b.port))
        a.broadcast_tx(tx)
        for _ in range(50):
            if any(t["txid"] == tx["txid"] for t in chain_b.mempool): break
            time.sleep(0.1)
        self.assertTrue(any(t["txid"] == tx["txid"] for t in chain_b.mempool),
                        "tx tidak sampai ke mempool node B")
        # blok baru di B menyebar balik ke A
        block2 = chain_b.mine(miner.address)
        b.peers.add(("127.0.0.1", a.port))
        b.broadcast_block(block2)
        for _ in range(50):
            if chain_a.tip["hash"] == block2["hash"]: break
            time.sleep(0.1)
        self.assertEqual(chain_a.tip["hash"], block2["hash"])
        self.assertEqual(chain_a.balance(recv.address), 5_000)

    def test_peer_nakal_magic_salah_diban(self):
        a = self.make_node()
        for _ in range(3):
            with socket.create_connection(("127.0.0.1", a.port), timeout=5) as s:
                s.sendall(json.dumps({"type": "version", "magic": "SALAH",
                                      "version": 1, "height": 0, "tip": "0" * 64}).encode() + b"\n")
                s.settimeout(2)
                try: self.assertEqual(s.recv(4096), b"")  # ditutup tanpa verack
                except socket.timeout: self.fail("peer nakal tidak ditutup")
        self.assertTrue(a._banned("127.0.0.1"), "peer nakal harus kena ban sementara")
        # selama ban, handshake sah pun ditolak
        with socket.create_connection(("127.0.0.1", a.port), timeout=5) as s:
            s.sendall(json.dumps({"type": "version", "magic": NETWORK_MAGIC,
                                  "version": 1, "height": 0,
                                  "tip": genesis()["hash"], "port": 1}).encode() + b"\n")
            s.settimeout(2)
            try: data = s.recv(4096)
            except (socket.timeout, ConnectionResetError): data = b""
            self.assertNotIn(b"verack", data)

    def test_pesan_asing_ditolak(self):
        a = self.make_node()
        conn, buf, ver = a._connect("127.0.0.1", a.port)  # handshake sah ke diri sendiri
        try:
            self.assertEqual(ver["magic"], NETWORK_MAGIC)
            a._send_msg(conn, {"type": "get_chain"})
            reply, buf = a._read_msg(conn, buf)
            self.assertEqual(reply["type"], "chain")
            self.assertEqual(reply["blocks"][0]["hash"], genesis()["hash"])
        finally:
            conn.close()

    def test_berbagi_file_rantai_antar_proses(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "chain.json")
            miner = Wallet()
            api_chain = Chain(path)    # proses API 8333
            p2p_chain = Chain(path)    # proses P2P 8334
            block = p2p_chain.mine(miner.address)
            self.assertTrue(api_chain.reload_if_changed())
            self.assertEqual(api_chain.tip["hash"], block["hash"])
            # API tidak menimpa rantai P2P yang lebih berat
            stale = Chain(path)
            stale.blocks = [genesis()]
            stale.save()
            check = Chain(path)
            self.assertEqual(check.tip["hash"], block["hash"])

if __name__ == "__main__":
    unittest.main()
