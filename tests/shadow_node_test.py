# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

"""Tes paritas Python/C++ 500+ blok (checklist Gemini Helium), LOKAL saja.

Rantai fixture deterministik tinggi 501 (bukan jaringan hidup, tanpa mining
jaringan) dengan tx bertanda tangan di blok 101/250/501 disajikan node
Python; node C++ menyinkronkannya lewat P2P. Seluruh blok, hash tip, dan
saldo beberapa alamat wajib sama persis. Sesudah itu node Python kedua
menyinkron balik dari C++ dan rantainya wajib identik juga.
Jalankan: python3 tests/shadow_node_test.py
"""
import json, os, select, subprocess, sys, tempfile, time, urllib.request

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CPP_BIN = os.path.expanduser("~/workspace/chinesetahil-cpp/chinesetahild")
PY_PORT, CPP_P2P, CPP_API = 18334, 18335, 18336
ADDR = "CT2Qew9628up4XwNAGWsP66GfaBhicW973g"  # alamat tes private key 1
SINK = "CTBNTPaW8S4mYFzjSP74QCt7k2adHEuhtJ2"
RECV = None  # diisi dari Wallet(2) di main()
HEIGHT = 501

sys.path.insert(0, BASE)
sys.path.insert(0, os.path.join(BASE, "tests"))
from chain_helper import build_blocks  # noqa: E402
from chinesetahil import Chain, Node, Wallet, genesis, make_tx  # noqa: E402

def get_json(url):
    with urllib.request.urlopen(url, timeout=5) as r:
        return json.load(r)

def main():
    if not os.path.exists(CPP_BIN):
        subprocess.run(["make"], cwd=os.path.dirname(CPP_BIN), check=True)
    # genesis sama persis di kedua implementasi
    out = subprocess.run([CPP_BIN, "genesis"], capture_output=True,
                         text=True, timeout=30).stdout
    assert genesis()["hash"] in out and "nonce 31900" in out, out
    miner, recv = Wallet(1), Wallet(2)
    assert miner.address == ADDR
    recv_addr = recv.address
    extra = {101: [make_tx(miner, recv_addr, 5000, 0)],
             250: [make_tx(miner, recv_addr, 3000, 1)],
             501: [make_tx(recv, SINK, 2000, 0)]}
    blocks = build_blocks(ADDR, SINK, HEIGHT, extra_txs=extra)
    chain = Chain(); chain.blocks = blocks
    assert chain.validate(blocks), "fixture Python tidak valid"
    expected_balances = {a: chain.balance_detail(a) for a in (ADDR, SINK, recv_addr)}
    procs = []
    try:
        with tempfile.TemporaryDirectory() as tmp:
            py_data = os.path.join(tmp, "py-data"); os.makedirs(py_data)
            with open(os.path.join(py_data, "chain.json"), "w") as f:
                json.dump(blocks, f)  # format disk: daftar blok polos
            cpp_dir = os.path.join(tmp, "cpp"); os.makedirs(cpp_dir)
            py_proc = subprocess.Popen(
                [sys.executable, os.path.join(BASE, "p2p.py"), "--port", str(PY_PORT),
                 "--host", "127.0.0.1", "--data-dir", py_data],
                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
            procs.append(py_proc)
            # tunggu server benar-benar listen (memuat 501 blok butuh waktu);
            # sleep tetap membuat C++ menyambung sebelum siap lalu menyerah
            ready, _, _ = select.select([py_proc.stdout], [], [], 60)
            assert ready and "hidup" in py_proc.stdout.readline(), \
                "node Python tidak siap" 
            procs.append(subprocess.Popen(
                [CPP_BIN, "node", "--port", str(CPP_P2P), "--api-port", str(CPP_API),
                 "--peer", f"127.0.0.1:{PY_PORT}"],
                cwd=cpp_dir, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL))
            cpp_chain = None
            for _ in range(120):
                try:
                    cpp_chain = get_json(f"http://127.0.0.1:{CPP_API}/chain")
                    if cpp_chain.get("height") == HEIGHT:
                        break
                except Exception:
                    pass
                time.sleep(0.5)
            assert cpp_chain and cpp_chain.get("height") == HEIGHT, \
                f"node C++ tidak mencapai tinggi {HEIGHT}: {cpp_chain and cpp_chain.get('height')}"
            assert cpp_chain["blocks"] == blocks, \
                "seluruh blok Python vs C++ TIDAK identik"
            for addr, expected in expected_balances.items():
                got = get_json(f"http://127.0.0.1:{CPP_API}/balance/{addr}")
                got = {k: got[k] for k in ("balance", "spendable", "immature",
                                           "maturity_blocks", "height")}
                assert got == expected, (addr, got, expected)
            print(f"PARITAS 501 BLOK COCOK: genesis, {len(blocks)} blok identik, "
                  f"tip {blocks[-1]['hash'][:16]}..., saldo 3 alamat sama persis")
            # arah balik: Python menyinkron dari C++
            back = Chain()
            node = Node(back, port=0, host="127.0.0.1")
            assert node.sync_from("127.0.0.1", CPP_P2P), "sync balik C++->Python gagal"
            assert back.blocks == blocks, "rantai hasil sync balik tidak identik"
            assert back.validate(back.blocks)
            print("SYNC BALIK C++ -> Python COCOK 100%, tanpa mining jaringan hidup")
    finally:
        for p in procs:
            p.terminate()
            try: p.wait(timeout=5)
            except Exception: p.kill()

if __name__ == "__main__":
    main()
