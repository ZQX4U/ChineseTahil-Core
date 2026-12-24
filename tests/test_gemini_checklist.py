# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.
"""Checklist Gemini Helium yang belum tercakup tes lama:
halving/suplai era akhir, maturity generik H+99/H+100, reorg rollback
nonce/saldo/maturity, difficulty stress, negatif/nol/overflow/replay,
payload P2P rusak, genesis sama, plus regresi audit 2026-12-24 malam.
Paritas 500+ blok ada di shadow_node_test.py; explorer di test_explorer.py.
"""
import copy, json, os, socket, subprocess, sys, tempfile, threading, time, unittest
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(__file__))
from chinesetahil import (Chain, Node, Wallet, block_hash, block_reward, coinbase,
                          genesis, make_tx, merkle_root, next_difficulty,
                          MAX_NONCE, MAX_SUPPLY, NETWORK_MAGIC)
from chain_helper import build_blocks, mature_chain

MINER, SINK, ALICE, BOB = Wallet(11), Wallet(12), Wallet(13), Wallet(14)


class TestHalvingSuplaiEraAkhir(unittest.TestCase):
    def test_semua_era_sampai_nol(self):
        # reward era e = 50000 >> e untuk e<16, sesudah itu 0 persis
        for era in range(0, 20):
            expected = (50_000 >> era) if era < 16 else 0
            for h in (era * 10_000, era * 10_000 + 9_999):
                self.assertEqual(block_reward(h), expected, f"era {era} h {h}")

    def test_total_suplai_dan_batas_keras(self):
        total = sum(block_reward(era * 10_000) * 10_000 for era in range(20))
        self.assertEqual(total, 999_940_000)  # 999.940 CT, di bawah cap 1 jt
        self.assertLessEqual(total, MAX_SUPPLY)
        # tinggi raksasa tidak boleh membuat loop era meledak / reward negatif
        t0 = time.time()
        self.assertEqual(block_reward(10**12), 0)
        self.assertLess(time.time() - t0, 1.0)

    def test_reward_monoton_turun(self):
        rewards = [block_reward(h) for h in range(0, 200_001, 9_999)]
        self.assertEqual(rewards, sorted(rewards, reverse=True))


class TestMaturityGenerik(unittest.TestCase):
    """Coinbase di blok H=10: belanja di H+99=109 ditolak, H+100=110 diterima."""

    def _blocks(self, height, spend_at=None):
        extra = {}
        if spend_at:
            extra[spend_at] = [make_tx(MINER, ALICE.address, 1000, 0)]
        return build_blocks(MINER.address, SINK.address, height=height,
                            extra_txs=extra, coinbase_to={1: SINK.address,
                                                         10: MINER.address})

    def test_h_plus_99_ditolak_h_plus_100_diterima(self):
        self.assertFalse(Chain().validate(self._blocks(109, spend_at=109)))
        self.assertTrue(Chain().validate(self._blocks(110, spend_at=110)))

    def test_mempool_batas_generik(self):
        tx = make_tx(MINER, ALICE.address, 1000, 0)
        c108 = Chain(); c108.blocks = self._blocks(108)  # masuk blok 109
        self.assertFalse(c108.add_tx(copy.deepcopy(tx)))
        c109 = Chain(); c109.blocks = self._blocks(109)  # masuk blok 110
        self.assertTrue(c109.add_tx(copy.deepcopy(tx)))
        d = c109.balance_detail(MINER.address)
        self.assertEqual(d["immature"], 0)


class TestReorgRollback(unittest.TestCase):
    def test_rollback_nonce_saldo_maturity(self):
        # Rantai A: coinbase miner blok 1 matang, tx nonce 0 di blok 102.
        tx = make_tx(MINER, ALICE.address, 5000, 0)
        a = build_blocks(MINER.address, SINK.address, height=105,
                         extra_txs={102: [tx]})
        chain = Chain(); chain.blocks = copy.deepcopy(a)
        self.assertTrue(chain.validate(chain.blocks))
        self.assertEqual(chain.balance(ALICE.address), 5000)
        self.assertEqual(chain.next_nonce(MINER.address), 1)
        # Fork B dari prefix bersama 101, lebih berat (110 > 105), tanpa tx,
        # coinbase blok 102..110 ke miner (belum matang).
        b = build_blocks(MINER.address, SINK.address, height=110, prefix=a[:102],
                         coinbase_to={i: MINER.address for i in range(102, 111)})
        self.assertTrue(chain.replace(b))
        self.assertEqual(chain.tip["index"], 110)
        # saldo + nonce kembali seperti tx tidak pernah ada
        self.assertEqual(chain.balance(ALICE.address), 0)
        self.assertEqual(chain.next_nonce(MINER.address), 0)
        d = chain.balance_detail(MINER.address)
        self.assertEqual(d["balance"], 50_000 + 9 * 50_000)
        self.assertEqual(d["spendable"], 50_000)       # cuma coinbase blok 1
        self.assertEqual(d["immature"], 9 * 50_000)    # coinbase fork belum matang
        # tx yatim boleh masuk mempool lagi (bukan replay: bloknya ter-reorg),
        # dan tx konflik nonce 0 yang lain juga sah sesudah rollback
        self.assertTrue(chain.add_tx(copy.deepcopy(tx)))
        chain.mempool.clear(); chain._cache_key = None
        self.assertTrue(chain.add_tx(make_tx(MINER, BOB.address, 7000, 0)))

    def test_reorg_membuang_mempool_yang_konflik(self):
        a = build_blocks(MINER.address, SINK.address, height=105)
        chain = Chain(); chain.blocks = copy.deepcopy(a)
        pending = make_tx(MINER, ALICE.address, 5000, 0)
        self.assertTrue(chain.add_tx(pending))
        # fork memuat tx konflik nonce 0 ke BOB; mempool lama harus dibuang
        conflict = make_tx(MINER, BOB.address, 6000, 0)
        b = build_blocks(MINER.address, SINK.address, height=110, prefix=a[:102],
                         extra_txs={103: [conflict]})
        self.assertTrue(chain.replace(b))
        self.assertEqual(chain.mempool, [])
        self.assertEqual(chain.balance(BOB.address), 6000)
        self.assertEqual(chain.next_nonce(MINER.address), 1)


class TestDifficultyStress(unittest.TestCase):
    @staticmethod
    def _window(elapsed, diff=5):
        # 11 blok: retarget terjadi, jendela = 10 blok terakhir (9 interval)
        blocks = [{"timestamp": 1_000_000, "difficulty": diff}]
        for i in range(1, 11):
            ts = 1_000_000 + round(elapsed * (i - 1) / 9) if i > 1 else 1_000_000
            blocks.append({"timestamp": ts, "difficulty": diff})
        blocks[-1]["timestamp"] = blocks[1]["timestamp"] + elapsed
        return blocks

    def test_batas_persis_retarget(self):
        self.assertEqual(next_difficulty(self._window(269)), 6)   # < separuh: naik
        self.assertEqual(next_difficulty(self._window(270)), 5)   # = separuh: tetap
        self.assertEqual(next_difficulty(self._window(1080)), 5)  # = 2x: tetap
        self.assertEqual(next_difficulty(self._window(1081)), 4)  # > 2x: turun

    def test_clamp_3_dan_8(self):
        self.assertEqual(next_difficulty(self._window(1, diff=8)), 8)
        self.assertEqual(next_difficulty(self._window(99999, diff=3)), 3)

    def test_osilasi_cepat_lambat(self):
        blocks = [{"timestamp": 1_735_689_600 + 60 * i, "difficulty": 4}
                  for i in range(11)]
        diffs = []
        ts = blocks[-1]["timestamp"]
        for round_ in range(12):
            step = 5 if round_ % 2 == 0 else 500  # bergantian sangat cepat/lambat
            for _ in range(10):
                ts += step
                blocks.append({"timestamp": ts,
                               "difficulty": next_difficulty(blocks)})
            diffs.append(blocks[-1]["difficulty"])
        self.assertTrue(all(3 <= d <= 8 for d in diffs), diffs)

    def test_timestamp_mundur_atau_sama_dengan_median_ditolak(self):
        # spec: timestamp wajib > median-time-past, bukan >=
        c = Chain()
        for ts, ok in ((1735689600, False), (1735689601, True)):
            blk = {"index": 1, "timestamp": ts, "prev_hash": c.tip["hash"],
                   "txs": [coinbase(MINER.address, 1)], "nonce": 0, "difficulty": 4}
            blk["merkle_root"] = merkle_root(blk["txs"])
            while not block_hash(blk).startswith("0000"):
                blk["nonce"] += 1
            blk["hash"] = block_hash(blk)
            self.assertEqual(c.validate([c.blocks[0], blk]), ok, ts)


class TestNegatifNolOverflowReplay(unittest.TestCase):
    def setUp(self):
        self.chain = mature_chain(MINER.address, SINK.address)

    def test_amount_dan_nonce_jahat(self):
        for amount, nonce in ((-1, 0), (0, 0), (MAX_SUPPLY + 1, 0),
                              (2**63, 0), (1000, -1), (1000, MAX_NONCE + 1)):
            tx = make_tx(MINER, ALICE.address, amount, nonce)
            self.assertFalse(self.chain.add_tx(tx), (amount, nonce))

    def test_replay_mempool_dan_terkonfirmasi(self):
        tx = make_tx(MINER, ALICE.address, 1000, 0)
        self.assertTrue(self.chain.add_tx(copy.deepcopy(tx)))
        self.assertFalse(self.chain.add_tx(copy.deepcopy(tx)))  # replay mempool
        self.chain.mine(SINK.address)
        self.assertFalse(self.chain.add_tx(copy.deepcopy(tx)))  # replay terkonfirmasi
        self.assertEqual(self.chain.balance(ALICE.address), 1000)

    def test_coinbase_negatif_dan_overflow_di_blok(self):
        base = mature_chain(MINER.address, SINK.address).blocks
        for amount in (-50_000, 0, MAX_SUPPLY + 1, 2**63):
            cand = copy.deepcopy(base)
            cb = coinbase(SINK.address, len(cand))
            cb["amount"] = amount
            from chinesetahil import canonical, sha256d
            cb["txid"] = sha256d(canonical(
                {k: cb[k] for k in ("sender", "recipient", "amount", "nonce",
                                    "pubkey", "sig")})).hex()
            blk = {"index": len(cand), "timestamp": cand[-1]["timestamp"] + 60,
                   "prev_hash": cand[-1]["hash"], "txs": [cb], "nonce": 0,
                   "difficulty": next_difficulty(cand)}
            blk["merkle_root"] = merkle_root([cb])
            while not block_hash(blk).startswith("0" * blk["difficulty"]):
                blk["nonce"] += 1
            blk["hash"] = block_hash(blk)
            self.assertFalse(Chain().validate(cand + [blk]), amount)


class FakeConn:
    def __init__(self): self.sent = []
    def sendall(self, data): self.sent.append(data)


class TestP2PPayloadRusak(unittest.TestCase):
    def setUp(self):
        self.node = Node(mature_chain(MINER.address, SINK.address), port=0,
                         host="127.0.0.1")

    def test_dispatch_payload_rusak_ditolak_tanpa_crash(self):
        bad = [
            {"type": "tx", "tx": [1, 2]},
            {"type": "tx"},
            {"type": "block", "block": "bukanblok"},
            {"type": "block", "block": {"index": 1}},
            {"type": "chain", "blocks": {"bukan": "list"}},
            {"type": "chain"},
            {"type": "mempool", "txs": "bukanlist"},
            {"type": "mempool", "txs": [{}] * 1001},
            {"type": "get_blocks", "from": -1, "count": 10},
            {"type": "get_blocks", "from": 0, "count": 0},
            {"type": "get_blocks", "from": 0, "count": 201},
            {"type": "get_blocks", "from": "0", "count": 10},
            {"type": "get_blocks", "from": True, "count": 10},
            {"type": "tipe-asing"},
            {"tanpa": "type"},
            {"type": 123},
        ]
        for msg in bad:
            self.assertFalse(self.node._dispatch(FakeConn(), msg, "203.0.113.9"),
                             msg)
        self.assertTrue(self.node.chain.validate(self.node.chain.blocks))

    def test_gossip_ip_privat_ditolak_eksplisit_boleh(self):
        # addr gossip tidak boleh mengarahkan node ke layanan internal (SSRF)
        for host in ("127.0.0.1", "10.0.0.5", "192.168.1.1", "169.254.169.254",
                     "metadata.google.internal", "::1", "0.0.0.0"):
            self.assertFalse(self.node._add_peer(host, 8334, gossip=True), host)
        self.assertTrue(self.node._add_peer("8.8.8.8", 8334, gossip=True))
        # peer eksplisit operator / handshake lokal tetap boleh (LAN, tes lokal)
        self.assertTrue(self.node._add_peer("127.0.0.1", 8334))

    def test_blok_invalid_berulang_tidak_divalidasi_ulang(self):
        chain = self.node.chain
        # blok penerus tip, PoW sah, tapi coinbase digelembungkan -> replace gagal
        cb = coinbase(SINK.address, chain.tip["index"] + 1)
        cb["amount"] = 999_000
        from chinesetahil import canonical, sha256d
        cb["txid"] = sha256d(canonical(
            {k: cb[k] for k in ("sender", "recipient", "amount", "nonce",
                                "pubkey", "sig")})).hex()
        blk = {"index": chain.tip["index"] + 1,
               "timestamp": chain.tip["timestamp"] + 60,
               "prev_hash": chain.tip["hash"], "txs": [cb], "nonce": 0,
               "difficulty": next_difficulty(chain.blocks)}
        blk["merkle_root"] = merkle_root([cb])
        while not block_hash(blk).startswith("0" * blk["difficulty"]):
            blk["nonce"] += 1
        blk["hash"] = block_hash(blk)
        calls = []
        orig = chain.replace
        chain.replace = lambda blocks: (calls.append(1), orig(blocks))[1]
        try:
            for _ in range(5):
                self.node._dispatch(FakeConn(), {"type": "block", "block": blk},
                                    "203.0.113.9")
        finally:
            chain.replace = orig
        self.assertEqual(len(calls), 1)  # sisanya kena cache penolakan

    def test_sync_batch_melebihi_batas_ditolak(self):
        # peer jahat mengirim batch >200 blok: klien harus berhenti, bukan
        # menelan memori tanpa batas
        srv = socket.socket(); srv.setsockopt(socket.SOL_SOCKET,
                                              socket.SO_REUSEADDR, 1)
        srv.bind(("127.0.0.1", 0)); srv.listen(1)
        port = srv.getsockname()[1]

        def evil_peer():
            conn, _ = srv.accept()
            f = conn.makefile("rb")
            f.readline()  # version klien
            conn.sendall((json.dumps(
                {"type": "version", "magic": NETWORK_MAGIC, "version": 1,
                 "height": 999999, "tip": "0" * 64, "port": port,
                 "caps": ["range"]}) + "\n").encode())
            conn.sendall((json.dumps(
                {"type": "verack", "magic": NETWORK_MAGIC}) + "\n").encode())
            f.readline()  # get_blocks
            conn.sendall((json.dumps(
                {"type": "blocks", "from": 0,
                 "blocks": [genesis()] * 5000, "height": 999999}) + "\n").encode())
            conn.close(); srv.close()

        threading.Thread(target=evil_peer, daemon=True).start()
        client = Node(Chain(), port=0, host="127.0.0.1")
        with self.assertRaises(ValueError):
            client.sync_from("127.0.0.1", port)
        self.assertEqual(client.chain.tip["index"], 0)


class TestGenesisSama(unittest.TestCase):
    def test_genesis_python_golden_cpp(self):
        g = genesis()
        self.assertEqual(g["hash"],
                         "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18")
        self.assertEqual((g["index"], g["timestamp"], g["nonce"], g["difficulty"]),
                         (0, 1735689600, 31900, 4))
        cpp = os.path.expanduser("~/workspace/chinesetahil-cpp/chinesetahild")
        if os.path.exists(cpp):
            out = subprocess.run([cpp, "genesis"], capture_output=True,
                                 text=True, timeout=30).stdout
            self.assertIn(g["hash"], out)
            self.assertIn("nonce 31900", out)


class TestRegresiAudit(unittest.TestCase):
    def test_validator_tidak_crash_nesting_dalam(self):
        blocks = copy.deepcopy(mature_chain(MINER.address, SINK.address).blocks)
        nested, cur = [], None
        cur = nested
        for _ in range(10000):
            nxt = []; cur.append(nxt); cur = nxt
        blocks[-1]["txs"][0]["amount"] = nested
        self.assertFalse(Chain().validate(blocks))
        self.assertFalse(mature_chain(MINER.address, SINK.address).replace(blocks))

    def test_reload_disk_tolak_equal_work_divergen_dan_reorg_dalam(self):
        with tempfile.TemporaryDirectory() as td:
            path = os.path.join(td, "chain.json")
            a = mature_chain(MINER.address, SINK.address, height=101)
            chain = Chain(path); chain.blocks = copy.deepcopy(a.blocks)
            chain.save()
            fork = build_blocks(Wallet(99).address, Wallet(98).address, height=101)
            with open(path, "w") as f:
                json.dump(fork, f)
            self.assertFalse(chain.reload_if_changed(force=True))
            self.assertEqual(chain.tip["hash"], a.tip["hash"])
            deep = build_blocks(Wallet(97).address, Wallet(96).address, height=150)
            with open(path, "w") as f:
                json.dump(deep, f)
            self.assertFalse(chain.reload_if_changed(force=True))
            self.assertEqual(chain.tip["index"], 101)

    def test_mempool_seen_dibersihkan(self):
        chain = mature_chain(MINER.address, SINK.address)
        self.assertTrue(chain.add_tx(make_tx(MINER, ALICE.address, 1000, 0)))
        self.assertEqual(len(chain._mempool_seen), 1)
        chain.mine(SINK.address)
        self.assertEqual(chain.mempool, [])
        self.assertEqual(chain._mempool_seen, {})


if __name__ == "__main__":
    unittest.main()
