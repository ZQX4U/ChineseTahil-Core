# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

import copy, os, random, sys, unittest
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from chinesetahil import (Chain, Wallet, make_tx, valid_address, verify_sig,
                          genesis, block_reward, MAX_SUPPLY, N, P)
import os as _os, sys as _sys; _sys.path.insert(0, _os.path.dirname(__file__))
from chain_helper import mature_chain

class TestKeamanan(unittest.TestCase):
    def setUp(self):
        self.alice, self.bob = Wallet(1), Wallet(2)
        # coinbase blok 1 alice sudah matang (tip 101) supaya tx bisa dibelanjakan
        self.chain = mature_chain(self.alice.address, Wallet(99).address)

    def test_genesis_tetap(self):
        self.assertEqual(genesis()["hash"],
            "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18")

    def test_bool_dan_float_ditolak(self):
        for bad in (True, 1.5, "1000", None, -5, 0, MAX_SUPPLY + 1):
            tx = make_tx(self.alice, self.bob.address, 1000, 0)
            tx["amount"] = bad
            self.assertFalse(self.chain.add_tx(tx), repr(bad))

    def test_skema_rusak_tidak_crash(self):
        for bad in (None, [], "x", 42, {}, {"sender": 1},
                    {"sender": self.alice.address, "recipient": self.bob.address,
                     "amount": 1, "nonce": 0, "pubkey": "zz", "sig": [], "txid": "00"}):
            self.assertFalse(self.chain.add_tx(bad))
        for bad in (None, [], "x", [None], [{"index": 0}], [[[[[]]]]]):
            self.assertFalse(self.chain.validate(bad))

    def test_field_ekstra_ditolak(self):
        tx = make_tx(self.alice, self.bob.address, 1000, 0)
        tx["admin"] = True
        self.assertFalse(self.chain.add_tx(tx))
        blocks = copy.deepcopy(self.chain.blocks)
        blocks[-1]["admin"] = True
        self.assertFalse(self.chain.validate(blocks))

    def test_high_s_ditolak(self):
        tx = make_tx(self.alice, self.bob.address, 1000, 0)
        r, s = int(tx["sig"][0], 16), int(tx["sig"][1], 16)
        tx["sig"][1] = format(N - s, "064x")
        self.assertFalse(verify_sig(tx["pubkey"], bytes(32), r, N - s))
        self.assertFalse(self.chain.add_tx(tx))

    def test_pubkey_di_luar_kurva_ditolak(self):
        # cari x yang x^3+7 bukan residu kuadratik
        for x in range(1, 100):
            y2 = (pow(x, 3, P) + 7) % P
            if pow(y2, (P - 1) // 2, P) == P - 1:
                pub = "02" + format(x, "064x")
                self.assertFalse(verify_sig(pub, bytes(32), 1, 1))
                return
        self.fail("tidak ketemu x di luar kurva")

    def test_alamat_nonkanonik_ditolak(self):
        self.assertFalse(valid_address("CT1" + self.alice.address[2:]))
        self.assertFalse(valid_address(None))
        self.assertFalse(valid_address("CT" + "1" * 100))

    def test_coinbase_pubkey_sig_harus_kosong(self):
        blocks = copy.deepcopy(self.chain.blocks)
        blocks[-1]["txs"][0]["sig"] = ["00" * 32, "00" * 32]
        self.assertFalse(self.chain.validate(blocks))

    def test_replay_lintas_blok_ditolak(self):
        tx = make_tx(self.alice, self.bob.address, 1000, 0)
        self.assertTrue(self.chain.add_tx(tx))
        self.chain.mine(self.alice.address)
        self.assertFalse(self.chain.add_tx(copy.deepcopy(tx)))

    def test_mempool_per_pengirim_dibatasi(self):
        for nonce in range(25):
            self.assertTrue(self.chain.add_tx(
                make_tx(self.alice, self.bob.address, 1, nonce)))
        self.assertFalse(self.chain.add_tx(
            make_tx(self.alice, self.bob.address, 1, 25)))

    def test_reward_halving_dan_suplai(self):
        self.assertEqual(block_reward(1), 50000)
        self.assertEqual(block_reward(10000), 25000)
        self.assertEqual(block_reward(20000), 12500)
        total = sum(block_reward(h) for h in range(0, 200000))
        self.assertLessEqual(total, MAX_SUPPLY)

    def test_wallet_priv_di_luar_rentang(self):
        for bad in (0, -1, N, N + 1, True, "1"):
            with self.assertRaises(ValueError):
                Wallet(bad)

    def test_fuzz_validasi_tidak_crash(self):
        rng = random.Random(42)
        base = copy.deepcopy(self.chain.blocks)
        for _ in range(300):
            blocks = copy.deepcopy(base)
            b = rng.choice(blocks)
            key = rng.choice(list(b.keys()))
            b[key] = rng.choice([None, -1, 1.5, "x" * 500, [], {}, True, 2**80])
            self.assertIsInstance(self.chain.validate(blocks), bool)

if __name__ == "__main__":
    unittest.main()

class TestKeamananPutaran2(unittest.TestCase):
    """Serangan putaran kedua: validator crash, mempool basi, JSON duplikat."""
    def setUp(self):
        self.alice, self.bob = Wallet(1), Wallet(2)
        # coinbase blok 1 alice sudah matang (tip 101) supaya tx bisa dibelanjakan
        self.chain = mature_chain(self.alice.address, Wallet(99).address)

    def test_validate_tx_rusak_tidak_crash(self):
        import time as _time
        g = self.chain.blocks[0]
        for txs in (["x"], [{}], [dict(g["txs"][0], txid="zz" * 32)],
                    [dict(g["txs"][0], txid=123)], [None], [[1, 2]]):
            b = copy.deepcopy(g)
            b.update(index=1, prev_hash=g["hash"], txs=txs, timestamp=int(_time.time()))
            self.assertFalse(self.chain.validate([g, b]), repr(txs)[:60])

    def test_miner_mempool_basi_tidak_merusak_rantai(self):
        tx = make_tx(self.alice, self.bob.address, 1000, 0)
        self.assertTrue(self.chain.add_tx(tx))
        self.chain.blocks = [genesis()]  # simulasi reorg: pendanaan hilang
        b = self.chain.mine(Wallet(9).address)
        self.assertEqual(len(b["txs"]), 1)  # tx basi dibuang, cuma coinbase
        self.assertTrue(self.chain.validate(self.chain.blocks))

    def test_json_duplicate_key_dan_nan_ditolak(self):
        from chinesetahil import strict_json_loads
        for bad in ('{"amount":1,"amount":999}', '{"amount":NaN}',
                    '{"amount":Infinity}', '{"a":{"b":1,"b":2}}'):
            with self.assertRaises(ValueError):
                strict_json_loads(bad)
        self.assertEqual(strict_json_loads('{"amount":1}'), {"amount": 1})

    def test_genesis_cache_tidak_bisa_diracuni(self):
        g = genesis()
        g["hash"] = "f" * 64
        g["txs"][0]["amount"] = 999999
        self.assertEqual(genesis()["hash"],
            "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18")

    def test_coinbase_tidak_bisa_dibelanjakan_blok_sama(self):
        import time as _time
        from chinesetahil import coinbase, merkle_root, block_hash, next_difficulty
        c = Chain(); m = Wallet(11)
        spend = make_tx(m, Wallet(12).address, 1000, 0)
        blk = {"index": 1, "timestamp": int(_time.time()), "prev_hash": c.tip["hash"],
               "txs": [coinbase(m.address, 1), spend], "nonce": 0,
               "difficulty": next_difficulty(c.blocks)}
        blk["merkle_root"] = merkle_root(blk["txs"])
        while not block_hash(blk).startswith("0" * blk["difficulty"]):
            blk["nonce"] += 1
        blk["hash"] = block_hash(blk)
        self.assertFalse(c.validate([c.blocks[0], blk]))

    def test_fuzz_mutasi_txs_tidak_crash(self):
        rng = random.Random(7)
        base = copy.deepcopy(self.chain.blocks)
        for _ in range(300):
            blocks = copy.deepcopy(base)
            b = rng.choice(blocks)
            b["txs"] = rng.choice([None, "x", [None], [{}], [{"txid": None}],
                                   [{"txid": "zz"}], 42, [[]], [dict(b["txs"][0], amount="x")]])
            self.assertIsInstance(self.chain.validate(blocks), bool)
