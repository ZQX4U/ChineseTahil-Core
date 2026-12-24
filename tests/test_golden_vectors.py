# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

"""Golden vectors: nilai persis yang wajib sama di Python dan C++."""
import json, os, sys, unittest
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(__file__))
from chinesetahil import (Chain, Wallet, block_reward, genesis, make_tx,
                          merkle_root)
from chain_helper import build_blocks

V = json.load(open(os.path.join(os.path.dirname(__file__), "golden_vectors.json")))
SINK = "CTBNTPaW8S4mYFzjSP74QCt7k2adHEuhtJ2"
RECV = "CTLoDDFaA7ynCsR28K4XgTRQVnkPUxcmzQ6"

class GoldenVectors(unittest.TestCase):
    def test_genesis(self):
        self.assertEqual(genesis(), V["genesis"])
        self.assertEqual(merkle_root(genesis()["txs"]), V["merkle_root_genesis"])

    def test_wallet_and_signed_tx(self):
        w = Wallet(1)
        self.assertEqual(w.pub.hex(), V["test_wallet_privkey_1"]["pubkey"])
        self.assertEqual(w.address, V["test_wallet_privkey_1"]["address"])
        self.assertEqual(make_tx(w, RECV, 12345, 0), V["signed_tx_example"])

    def test_reward_schedule(self):
        for h, reward in V["reward_schedule_li"].items():
            self.assertEqual(block_reward(int(h)), reward, h)
        self.assertEqual(sum(block_reward(h) for h in range(200000)),
                         V["total_scheduled_li"])
        self.assertLessEqual(V["total_scheduled_li"], V["max_supply_li"])

    def test_fixture_chain_101(self):
        f = V["fixture_chain_101"]
        blocks = build_blocks(f["miner_address"], SINK, 101)
        chain = Chain(); chain.blocks = blocks
        self.assertTrue(chain.validate(blocks))
        self.assertEqual(blocks[-1]["index"], f["height"])
        self.assertEqual(blocks[-1]["hash"], f["tip_hash"])
        self.assertEqual(chain.balance_detail(f["miner_address"]),
                         f["miner_balance_detail"])
        self.assertEqual(chain.balance(SINK), f["sink_balance"])

if __name__ == "__main__":
    unittest.main()
