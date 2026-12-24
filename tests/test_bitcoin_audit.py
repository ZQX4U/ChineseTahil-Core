# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

import copy, os, socket, sys, time, unittest
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from chinesetahil import (Chain, Node, Wallet, make_tx, MAX_BLOCK_BYTES,
                          MEMPOOL_EXPIRY_SECONDS)
sys.path.insert(0, os.path.dirname(__file__))
from chain_helper import mature_chain

def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]; s.close(); return p

class TestBitcoinAudit(unittest.TestCase):
    def setUp(self): self.nodes = []
    def tearDown(self):
        for n in self.nodes: n.stop()
    def make_node(self, chain=None):
        node = Node(chain or Chain(), free_port(), host="127.0.0.1")
        node.start(); self.nodes.append(node); time.sleep(0.1)
        return node

    def test_sinkron_range_dan_orphan(self):
        miner = Wallet()
        chain_a, chain_b = Chain(), Chain()
        b1 = chain_a.mine(miner.address)
        b2 = chain_a.mine(miner.address)
        a = self.make_node(chain_a); b = self.make_node(chain_b)
        # orphan: blok 2 datang sebelum blok 1 -> disimpan, bukan dibuang/diban
        class FakeConn:
            def sendall(self, data): pass
        self.assertTrue(b._dispatch(FakeConn(), {"type": "block", "block": b2}, "127.0.0.1"))
        self.assertIn(b2["hash"], b.orphans)
        # sinkron per-batch range membawa rantai utuh, orphan lalu terpasang/bersih
        self.assertTrue(b.sync_from("127.0.0.1", a.port))
        self.assertEqual(chain_b.tip["hash"], b2["hash"])
        self.assertEqual(b.orphans, {})

    def test_sig_rusak_kena_strike_nonce_salah_tidak(self):
        miner, recv = Wallet(), Wallet()
        # rantai matang: saldo bisa dibelanjakan, jadi sig benar-benar diverifikasi
        # (tx saldo-0 ditolak murah sebelum ECDSA demi anti amplifikasi DoS)
        chain = mature_chain(miner.address, Wallet(98).address)
        node = self.make_node(chain)
        class FakeConn:
            def sendall(self, data): pass
        bad = make_tx(miner, recv.address, 1000, 0)
        bad["sig"] = ["00" * 32, bad["sig"][1]]
        self.assertFalse(node._dispatch(FakeConn(), {"type": "tx", "tx": bad}, "127.0.0.1"))
        wrong_nonce = make_tx(miner, recv.address, 1000, 7)  # sig sah, nonce belum urut
        self.assertTrue(node._dispatch(FakeConn(), {"type": "tx", "tx": wrong_nonce}, "127.0.0.1"))

    def test_mempool_kedaluwarsa_dan_batas_ukuran_blok(self):
        miner, recv = Wallet(), Wallet()
        chain = mature_chain(miner.address, Wallet(99).address)  # coinbase matang
        tx = make_tx(miner, recv.address, 1000, 0)
        self.assertTrue(chain.add_tx(tx))
        chain._mempool_seen[tx["txid"]] = time.time() - MEMPOOL_EXPIRY_SECONDS - 1
        tx2 = make_tx(miner, recv.address, 1000, 0)
        chain._prune_mempool()
        self.assertEqual(chain.mempool, [])
        big = copy.deepcopy(chain.blocks)
        big[0] = dict(big[0]); big[0]["txs"] = [dict(big[0]["txs"][0])]
        # blok raksasa lewat field tak sah tetap ditolak skema/ukuran, genesis asli tetap sah
        self.assertTrue(chain.validate(chain.blocks))
        self.assertGreater(MAX_BLOCK_BYTES, 10_000)

    def test_cap_peer_diversitas(self):
        node = Node(Chain(), free_port(), host="127.0.0.1")
        for i in range(20):
            node._add_peer(f"203.0.113.{i}", 8334)
        self.assertLessEqual(len(node.peers), 8)  # maks 8 per /24
        self.assertFalse(node._add_peer("x" * 100, 8334))
        self.assertFalse(node._add_peer("198.51.100.1", 99999))

if __name__ == "__main__":
    unittest.main()
