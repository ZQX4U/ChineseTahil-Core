# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.
"""Uji ketahanan lokal (lab terisolasi, rantai tes, bukan jaringan hidup):
simulasi 51%/selfish/reorg, fuzz validator+parser, eclipse/sybil/
slowloris P2P, kriptografi RFC6979/low-S, crash recovery, skala besar.
Alat/serangan yang tidak relevan untuk PoW model akun ini (mis. MEV,
flash loan, reentrancy kontrak) sengaja disaring keluar."""
import copy, json, os, random, socket, sys, tempfile, threading, time, unittest
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(__file__))
from chinesetahil import (Chain, Node, Wallet, genesis, make_tx, merkle_root,
                          strict_json_loads, tx_digest, verify_sig, _add, _mul,
                          _find_nonce, block_hash, N, MAX_MEMPOOL)
from chain_helper import build_blocks, mature_chain

MINER, SINK, ALICE, BOB = Wallet(11), Wallet(12), Wallet(13), Wallet(14)


class TestKonsensus51Selfish(unittest.TestCase):
    def test_minoritas_kalah_mayoritas_work_menang(self):
        honest = build_blocks(MINER.address, SINK.address, height=110)
        chain = Chain(); chain.blocks = copy.deepcopy(honest)
        # penyerang minoritas: fork lebih ringan dari prefix 101
        light = build_blocks(BOB.address, SINK.address, height=105,
                             prefix=honest[:102])
        self.assertFalse(chain.replace(light))
        self.assertEqual(chain.tip["hash"], honest[-1]["hash"])
        # penyerang mayoritas work (>51%): fork lebih berat diterima node
        # mana pun yang mengikuti aturan; ini batas PoW, bukan bug kode
        heavy = build_blocks(BOB.address, SINK.address, height=115,
                             prefix=honest[:102])
        self.assertGreater(chain.work(heavy), chain.work(honest))
        self.assertTrue(chain.replace(heavy))
        self.assertEqual(chain.tip["index"], 115)

    def test_selfish_mining_mereorg_blok_jujur(self):
        base = build_blocks(MINER.address, SINK.address, height=101)
        tx = make_tx(MINER, ALICE.address, 5000, 0)
        honest = build_blocks(MINER.address, SINK.address, height=102,
                              prefix=base, extra_txs={102: [tx]})
        chain = Chain(); chain.blocks = copy.deepcopy(honest)
        self.assertEqual(chain.balance(ALICE.address), 5000)
        # penyerang menahan 2 blok rahasia lalu merilis fork lebih berat
        selfish = build_blocks(BOB.address, SINK.address, height=104,
                               prefix=base)
        self.assertTrue(chain.replace(selfish))
        self.assertEqual(chain.balance(ALICE.address), 0)  # tx jujur yatim
        self.assertEqual(chain.next_nonce(MINER.address), 0)

    def test_reorg_batas_persis_100_dan_101(self):
        a = build_blocks(MINER.address, SINK.address, height=150)
        chain = Chain(); chain.blocks = copy.deepcopy(a)
        # kedalaman tepat 100 (prefix bersama 51 blok): diterima
        fork100 = build_blocks(BOB.address, SINK.address, height=152,
                               prefix=a[:51],
                               coinbase_to={i: BOB.address for i in range(51, 153)})
        self.assertTrue(chain.replace(fork100))
        chain2 = Chain(); chain2.blocks = copy.deepcopy(a)
        # kedalaman 101 (prefix bersama 50 blok): ditolak walau lebih berat
        fork101 = build_blocks(BOB.address, SINK.address, height=152,
                               prefix=a[:50],
                               coinbase_to={i: BOB.address for i in range(50, 153)})
        self.assertGreater(chain2.work(fork101), chain2.work(a))
        self.assertFalse(chain2.replace(fork101))


class TestFuzzValidatorParser(unittest.TestCase):
    def test_fuzz_mutasi_validator_tidak_crash(self):
        rng = random.Random(20261225)
        base = build_blocks(MINER.address, SINK.address, height=12)
        chain = Chain()
        crashes = 0
        for _ in range(1500):
            blocks = copy.deepcopy(base)
            b = rng.choice(blocks)
            field = rng.choice(list(b.keys()))
            b[field] = rng.choice([None, True, 1.5, -1, 2**70, "x" * 500,
                                   [], {}, [None], "\ud800", float("nan")])
            try:
                self.assertIsInstance(chain.validate(blocks), bool)
            except Exception:
                crashes += 1
        self.assertEqual(crashes, 0)

    def test_fuzz_parser_json_ketat(self):
        rng = random.Random(7)
        seed = json.dumps({"type": "tx", "amount": 1000}).encode()
        for _ in range(1000):
            data = bytearray(seed)
            for _ in range(rng.randint(1, 8)):
                data[rng.randrange(len(data))] = rng.randrange(256)
            try:
                strict_json_loads(bytes(data))
            except Exception:
                pass  # ditolak bersih; yang dilarang adalah crash proses
        for bad in (b'{"a":1}garbage', b'{"a":01}', b"{'a':1}", b'{"a":}',
                    b'[' * 5000 + b']' * 5000, b'{"a":1,"a":2}',
                    b'{"a":NaN}', b'\xff\xfe{}'):
            with self.assertRaises(Exception, msg=bad[:30]):
                strict_json_loads(bad)


class FakeConn:
    def __init__(self, chunks=()):
        self.chunks = list(chunks); self.sent = []
    def recv(self, n):
        return self.chunks.pop(0) if self.chunks else b""
    def sendall(self, data):
        self.sent.append(data)


class TestP2PEclipseSybilSlowloris(unittest.TestCase):
    def setUp(self):
        self.node = Node(Chain(), port=0, host="127.0.0.1")

    def test_sybil_diversitas_dan_cap_peer(self):
        accepted = sum(self.node._add_peer(f"203.0.113.{i}", 8334, gossip=True)
                       for i in range(1, 60))
        self.assertLessEqual(accepted, 8)  # maks 8 per /24
        node2 = Node(Chain(), port=0, host="127.0.0.1")
        total = 0
        for a in range(1, 40):
            for b in range(1, 20):
                total += node2._add_peer(f"45.{a}.{b}.1", 8334, gossip=True)
        self.assertLessEqual(len(node2.peers), 256)
        self.assertLessEqual(total, 256)

    def test_relay_fanout_terbatas(self):
        for i in range(50):
            self.node.peers.add((f"45.1.{i}.1", 8334))
        relay = self.node._relay_peers(exclude_ip="45.1.0.1")
        self.assertLessEqual(len(relay), 8)
        self.assertNotIn(("45.1.0.1", 8334), relay)

    def test_slowloris_pesan_tidak_lengkap_dan_raksasa(self):
        # koneksi tutup di tengah baris: kembali None, bukan hang/crash
        msg, _ = Node._read_msg(FakeConn([b'{"type":"pin']), b"")
        self.assertIsNone(msg)
        # baris tanpa newline melebihi batas pesan: ditolak
        big = FakeConn([b"x" * (1024 * 1024)] * 11)
        with self.assertRaises(ValueError):
            Node._read_msg(big, b"")
        # timeout socket server terpasang (handshake 10 dtk, idle 30 dtk)
        import inspect
        src = inspect.getsource(Node._handle)
        self.assertIn("settimeout(10)", src)
        self.assertIn("settimeout(30)", src)

    def test_ban_dan_rate_limit(self):
        ip = "203.0.113.99"
        for _ in range(3):
            self.node._strike(ip)
        self.assertTrue(self.node._banned(ip))
        results = [self.node._rate_ok("203.0.113.100") for _ in range(70)]
        self.assertEqual(results.count(True), 60)


class TestKriptografi(unittest.TestCase):
    def test_rfc6979_deterministik_dan_low_s(self):
        for priv in (1, 2, 12345, 987654321):
            w = Wallet(priv)
            for amount in (1, 1000, 50000):
                tx1 = make_tx(w, ALICE.address, amount, 0)
                tx2 = make_tx(w, ALICE.address, amount, 0)
                self.assertEqual(tx1["sig"], tx2["sig"])  # deterministik
                r, s = (int(tx1["sig"][0], 16), int(tx1["sig"][1], 16))
                self.assertLessEqual(s, N // 2)  # low-S selalu
                self.assertTrue(verify_sig(tx1["pubkey"], tx_digest(tx1), r, s))
                self.assertFalse(verify_sig(tx1["pubkey"], tx_digest(tx1),
                                            r, N - s))  # high-S ditolak

    def test_mul_jacobian_sama_dengan_affine(self):
        # ekuivalensi implementasi cepat vs penjumlahan affine berulang
        from chinesetahil import G
        for k in (1, 2, 3, 7, 100, 12345, 2**128 + 12345, N - 1):
            expected = None
            # double-and-add affine sebagai referensi
            addend, kk = G, k
            while kk:
                if kk & 1:
                    expected = _add(expected, addend)
                addend = _add(addend, addend); kk >>= 1
            self.assertEqual(_mul(k), expected, k)
        self.assertIsNone(_mul(0))
        self.assertIsNone(_mul(N))

    def test_find_nonce_sama_dengan_block_hash(self):
        blk = {"index": 7, "timestamp": 1735689600 + 420,
               "prev_hash": "ab" * 32, "merkle_root": "cd" * 32,
               "nonce": 0, "difficulty": 3}
        nonce, h = _find_nonce(blk)
        blk["nonce"] = nonce
        self.assertEqual(block_hash(blk), h)
        self.assertTrue(h.startswith("000"))


class TestCrashRecoverySkala(unittest.TestCase):
    def test_file_rantai_korup_tidak_ditimpa(self):
        with tempfile.TemporaryDirectory() as td:
            path = os.path.join(td, "chain.json")
            with open(path, "w") as f:
                f.write('{"rusak": [1,2,')
            chain = Chain(path)
            self.assertTrue(chain._disk_corrupt)
            with self.assertRaises(ValueError):
                chain.mine(MINER.address)
            with open(path) as f:
                self.assertEqual(f.read(), '{"rusak": [1,2,')
            self.assertEqual(chain.tip["index"], 0)  # rollback memori

    def test_persistensi_dan_mempool_pulih_sesudah_restart(self):
        with tempfile.TemporaryDirectory() as td:
            path = os.path.join(td, "chain.json")
            blocks = build_blocks(MINER.address, SINK.address, height=101)
            with open(path, "w") as f:
                json.dump(blocks, f)
            chain = Chain(path)
            tx = make_tx(MINER, ALICE.address, 1000, 0)
            self.assertTrue(chain.add_tx(tx))
            chain2 = Chain(path)  # simulasi restart proses
            self.assertEqual(chain2.tip["hash"], blocks[-1]["hash"])
            self.assertEqual([t["txid"] for t in chain2.mempool], [tx["txid"]])
            mined = chain2.mine(SINK.address)
            chain3 = Chain(path)
            self.assertEqual(chain3.tip["hash"], mined["hash"])
            self.assertEqual(chain3.balance(ALICE.address), 1000)

    def test_skala_1000_blok_validasi_dan_ukuran(self):
        blocks = build_blocks(MINER.address, SINK.address, height=1000)
        chain = Chain(); chain.blocks = blocks
        t0 = time.time()
        self.assertTrue(chain.validate(blocks))
        validate_s = time.time() - t0
        size = len(json.dumps({"blocks": blocks, "height": 1000}).encode())
        # batas longgar anti-regresi katastrofik, bukan benchmark ketat
        self.assertLess(validate_s, 30)
        self.assertLess(size, 2 * 1024 * 1024)
        self.assertEqual(chain.balance(MINER.address), 50_000)

    def test_mempool_cap_total(self):
        chain = mature_chain(MINER.address, SINK.address)
        # isi mempool sampai cap lewat tx sah berurutan dari miner
        # (per pengirim maks 25, jadi cap total dibuktikan lewat suntikan
        # langsung + penolakan tx berikutnya)
        chain.mempool = [make_tx(MINER, ALICE.address, 1, i)
                         for i in range(MAX_MEMPOOL)]
        chain._cache_key = None
        self.assertFalse(chain.add_tx(make_tx(MINER, BOB.address, 1, 0)))


if __name__ == "__main__":
    unittest.main()
