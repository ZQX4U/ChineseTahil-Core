# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

import copy, os, sys, unittest
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from chinesetahil import Chain, Wallet, make_tx, valid_address, valid_address
import os as _os, sys as _sys; _sys.path.insert(0, _os.path.dirname(__file__))
from chain_helper import mature_chain

class TestChineseTahil(unittest.TestCase):
    def setUp(self):
        self.chain = Chain()
        self.alice, self.bob = Wallet(), Wallet()
    def test_address_valid(self):
        self.assertTrue(valid_address(self.alice.address))
        self.assertFalse(valid_address(self.alice.address[:-1] + "1"))
    def test_mine_and_balance(self):
        self.chain.mine(self.alice.address)
        self.assertEqual(self.chain.balance(self.alice.address), 50_000)
        self.assertTrue(self.chain.validate(self.chain.blocks))
    def test_signed_transfer_and_double_spend_blocked(self):
        # coinbase matang sesudah 100 blok: pakai rantai matang
        self.chain = mature_chain(self.alice.address, Wallet(99).address)
        tx = make_tx(self.alice, self.bob.address, 20_000, 0)
        self.assertTrue(self.chain.add_tx(tx))
        self.chain.mine(self.alice.address)
        self.assertEqual(self.chain.balance(self.alice.address), 80_000)
        self.assertEqual(self.chain.balance(self.bob.address), 20_000)
        replay = make_tx(self.alice, self.bob.address, 20_000, 0)
        self.assertFalse(self.chain.add_tx(replay))
        too_much = make_tx(self.alice, self.bob.address, 9999_000, 1)
        self.assertFalse(self.chain.add_tx(too_much))
    def test_forged_signature_rejected(self):
        self.chain.mine(self.alice.address)
        tx = make_tx(self.bob, self.bob.address, 10_000, 0)
        tx["sender"] = self.alice.address
        self.assertFalse(self.chain.add_tx(tx))
    def test_tampered_block_invalidates_chain(self):
        self.chain.mine(self.alice.address)
        forged = copy.deepcopy(self.chain.blocks)
        forged[1]["txs"][0]["recipient"] = self.bob.address
        self.assertFalse(self.chain.validate(forged))
    def test_longest_valid_chain_wins(self):
        other = Chain()
        other.mine(self.bob.address); other.mine(self.bob.address)
        self.assertTrue(self.chain.replace(other.blocks))
        self.assertEqual(self.chain.balance(self.bob.address), 100_000)

if __name__ == "__main__":
    unittest.main()

class TestSerangan(unittest.TestCase):
    def setUp(self):
        self.chain = Chain()
        self.alice = Wallet()
        self.bob = Wallet()
        self.chain.mine(self.alice.address)
    def test_timestamp_masa_depan_ditolak(self):
        import copy, time
        blocks = copy.deepcopy(self.chain.blocks)
        blocks[-1]["timestamp"] = int(time.time()) + 999999
        self.assertFalse(self.chain.validate(blocks))
    def test_blok_raksasa_ditolak(self):
        import copy
        blocks = copy.deepcopy(self.chain.blocks)
        blocks[-1]["txs"] = blocks[-1]["txs"] * 200
        self.assertFalse(self.chain.validate(blocks))
    def test_reward_digelembungkan_ditolak(self):
        import copy
        blocks = copy.deepcopy(self.chain.blocks)
        blocks[-1]["txs"][0]["amount"] = 999999000
        self.assertFalse(self.chain.validate(blocks))
    def test_kesulitan_diturunkan_ditolak(self):
        import copy
        blocks = copy.deepcopy(self.chain.blocks)
        blocks[-1]["difficulty"] = 1
        self.assertFalse(self.chain.validate(blocks))
    def test_alamat_format_lama_ditolak(self):
        self.assertFalse(valid_address("Cbp1VQBZiKm2iutie7ajP6WZKV565YV7wr"))
        self.assertTrue(self.alice.address.startswith("CT"))
