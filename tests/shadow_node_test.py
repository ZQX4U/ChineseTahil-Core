# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

"""Tes shadow node C++: sinkron dari node Python lewat P2P, tanpa mining.

Rantai fixture lokal tinggi 101 (blok tes deterministik dari chain_helper,
bukan jaringan hidup) disajikan node Python; node C++ menyinkronkannya
sebagai peer. Tinggi blok, hash tip, dan saldo alamat contoh wajib cocok
100 persen. Jalankan: python3 tests/shadow_node_test.py
"""
import json, os, subprocess, sys, tempfile, time, urllib.request

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CPP_BIN = os.path.expanduser("~/workspace/chinesetahil-cpp/chinesetahild")
PY_PORT, CPP_P2P, CPP_API = 18334, 18335, 18336
ADDR = "CT2Qew9628up4XwNAGWsP66GfaBhicW973g"  # alamat tes private key 1
SINK = "CTBNTPaW8S4mYFzjSP74QCt7k2adHEuhtJ2"

sys.path.insert(0, BASE)
sys.path.insert(0, os.path.join(BASE, "tests"))
from chain_helper import build_blocks  # noqa: E402
from chinesetahil import Chain  # noqa: E402

def get_json(url):
    with urllib.request.urlopen(url, timeout=5) as r:
        return json.load(r)

def main():
    if not os.path.exists(CPP_BIN):
        subprocess.run(["make"], cwd=os.path.dirname(CPP_BIN), check=True)
    blocks = build_blocks(ADDR, SINK, 101)
    chain = Chain(); chain.blocks = blocks
    assert chain.validate(blocks)
    expected = {"height": blocks[-1]["index"], "tip": blocks[-1]["hash"],
                "balance": chain.balance_detail(ADDR)}
    procs = []
    try:
        with tempfile.TemporaryDirectory() as tmp:
            py_data = os.path.join(tmp, "py-data"); os.makedirs(py_data)
            with open(os.path.join(py_data, "chain.json"), "w") as f:
                json.dump(blocks, f)  # format disk: daftar blok polos
            cpp_dir = os.path.join(tmp, "cpp"); os.makedirs(cpp_dir)
            procs.append(subprocess.Popen(
                [sys.executable, os.path.join(BASE, "p2p.py"), "--port", str(PY_PORT),
                 "--host", "127.0.0.1", "--data-dir", py_data],
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL))
            time.sleep(1)
            procs.append(subprocess.Popen(
                [CPP_BIN, "node", "--port", str(CPP_P2P), "--api-port", str(CPP_API),
                 "--peer", f"127.0.0.1:{PY_PORT}"],
                cwd=cpp_dir, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL))
            cpp_chain = cpp_balance = None
            for _ in range(60):
                try:
                    cpp_chain = get_json(f"http://127.0.0.1:{CPP_API}/chain")
                    if cpp_chain.get("height") == expected["height"]:
                        cpp_balance = get_json(
                            f"http://127.0.0.1:{CPP_API}/balance/{ADDR}")
                        break
                except Exception:
                    pass
                time.sleep(0.5)
            assert cpp_chain, "node C++ tidak merespons API"
            got = {"height": cpp_chain["height"],
                   "tip": cpp_chain["blocks"][-1]["hash"],
                   "balance": {k: cpp_balance[k] for k in
                               ("balance", "spendable", "immature",
                                "maturity_blocks", "height")}}
            print("Python:", json.dumps(expected, sort_keys=True))
            print("C++   :", json.dumps(got, sort_keys=True))
            assert got == expected, "shadow node TIDAK cocok"
            print("SHADOW NODE COCOK 100%: tinggi, hash tip, saldo sama persis, "
                  "tanpa mining")
    finally:
        for p in procs:
            p.terminate()
            try: p.wait(timeout=5)
            except Exception: p.kill()

if __name__ == "__main__":
    main()
