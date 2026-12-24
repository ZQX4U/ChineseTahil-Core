# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

import os, sys, unittest
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(__file__))
from chinesetahil import Chain, Wallet, make_tx, COINBASE_MATURITY
from chain_helper import build_blocks, mature_chain

class TestCoinbaseMaturity(unittest.TestCase):
    def setUp(self):
        self.miner, self.sink, self.recv = Wallet(11), Wallet(12), Wallet(13)

    def test_konstanta_100(self):
        self.assertEqual(COINBASE_MATURITY, 100)

    def test_belum_matang_ditolak_mempool(self):
        chain = Chain(); chain.mine(self.miner.address)  # blok 1
        tx = make_tx(self.miner, self.recv.address, 1000, 0)
        self.assertFalse(chain.add_tx(tx))  # masuk blok 2, coinbase belum matang
        d = chain.balance_detail(self.miner.address)
        self.assertEqual(d["balance"], 50_000)
        self.assertEqual(d["spendable"], 0)
        self.assertEqual(d["immature"], 50_000)

    def test_blok_50_dan_100_ditolak_validasi(self):
        tx = make_tx(self.miner, self.recv.address, 1000, 0)
        for height in (50, 100):  # batas persis: blok 100 masih belum matang
            blocks = build_blocks(self.miner.address, self.sink.address,
                                  height=height, extra_txs={height: [tx]})
            self.assertFalse(Chain().validate(blocks), f"blok {height} harus ditolak")

    def test_blok_101_bisa_dibelanjakan(self):
        tx = make_tx(self.miner, self.recv.address, 1000, 0)
        blocks = build_blocks(self.miner.address, self.sink.address,
                              height=101, extra_txs={101: [tx]})
        self.assertTrue(Chain().validate(blocks))

    def test_mempool_batas_persis(self):
        # tip 99 -> tx masuk blok 100: ditolak. tip 100 -> masuk blok 101: diterima.
        chain99 = mature_chain(self.miner.address, self.sink.address, height=99)
        tx = make_tx(self.miner, self.recv.address, 1000, 0)
        self.assertFalse(chain99.add_tx(tx))
        chain100 = mature_chain(self.miner.address, self.sink.address, height=100)
        self.assertTrue(chain100.add_tx(tx))
        d = chain100.balance_detail(self.miner.address)
        self.assertEqual(d["spendable"], 50_000 - 1000)  # sesudah mempool keluar
        self.assertEqual(d["immature"], 0)

    def test_saldo_total_tetap_utuh(self):
        chain = mature_chain(self.miner.address, self.sink.address, height=101)
        self.assertTrue(chain.validate(chain.blocks))
        self.assertEqual(chain.balance(self.miner.address), 50_000)

if __name__ == "__main__":
    unittest.main()
