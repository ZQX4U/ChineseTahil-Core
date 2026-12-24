# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

"""Pembantu tes: rantai dengan coinbase blok 1 yang sudah matang.

Blok dibangun manual bertimestamp +200 detik/blok supaya difficulty
turun ke 3 (retarget), nonce dicari dengan template canonical langsung
supaya 101 blok tidak lambat. Blok 1 coinbase ke miner, blok lain ke sink,
jadi saldo miner persis 50 CT dan matang di blok 101.
"""
import copy, hashlib, os, sys
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from chinesetahil import Chain, coinbase, genesis, merkle_root, next_difficulty

_cache = {}

def _sha256d(b):
    return hashlib.sha256(hashlib.sha256(b).digest()).digest()

def build_blocks(miner_addr, sink_addr, height=101, extra_txs=None):
    """Blok 0..height. extra_txs: dict tinggi -> daftar tx sesudah coinbase."""
    extra_txs = extra_txs or {}
    blocks = [genesis()]
    for i in range(1, height + 1):
        txs = [coinbase(miner_addr if i == 1 else sink_addr, i)] + list(extra_txs.get(i, []))
        merkle = merkle_root(txs)
        ts = 1735689600 + 200 * i  # lambat: difficulty turun ke 3, tes cepat
        diff = next_difficulty(blocks)
        prev = blocks[-1]["hash"]
        nonce = 0
        while True:
            head = ('{"difficulty":%d,"index":%d,"merkle_root":"%s","nonce":%d,'
                    '"prev_hash":"%s","timestamp":%d}' % (diff, i, merkle, nonce, prev, ts))
            h = _sha256d(head.encode()).hex()
            if h.startswith("0" * diff):
                break
            nonce += 1
        blocks.append({"index": i, "timestamp": ts, "prev_hash": prev, "txs": txs,
                       "merkle_root": merkle, "nonce": nonce, "difficulty": diff, "hash": h})
    return blocks

def mature_chain(miner_addr, sink_addr, height=101):
    key = (miner_addr, sink_addr, height)
    if key not in _cache:
        _cache[key] = build_blocks(miner_addr, sink_addr, height)
    chain = Chain()
    chain.blocks = copy.deepcopy(_cache[key])
    return chain
