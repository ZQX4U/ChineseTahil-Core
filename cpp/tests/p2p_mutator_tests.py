#!/usr/bin/env python3
"""Mutator P2P structure-aware ke node lokal ASan/UBSan terisolasi.

Runtime libFuzzer clang tidak terpasang di mesin ini, jadi korpus
yang sama dijalankan lewat harness terkompilasi ASan/UBSan g++
(tests/p2p_mutator_harness.cpp, kompatibel LLVMFuzzerTestOneInput)
dan dikirim ke node lokal ASan/UBSan. LibFuzzer sungguhan belum
jalan dan tidak diklaim jalan. Node live tidak disentuh.
"""
import hashlib, json, os, random, socket, subprocess, sys, tempfile, time

CPP_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PASS = FAIL = 0

def check(name, cond, extra=""):
    global PASS, FAIL
    if cond:
        PASS += 1; print("LOLOS:", name)
    else:
        FAIL += 1; print("GAGAL:", name, extra)

def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]; s.close(); return p

def corpus():
    rng = random.Random(20261228)
    tip = "0" * 64
    base = [
        {"type": "version", "magic": "CTAHIL", "version": 1,
         "height": 0, "tip": tip, "port": 8334,
         "caps": ["range", "enc1"], "epk": "11" * 32},
        {"type": "get_chain"},
        {"type": "get_blocks", "from": 0, "count": 200},
        {"type": "get_blocks", "from": 9223372036854775807,
         "count": 200},
        {"type": "get_mempool"},
        {"type": "ping"},
        {"type": "tx", "tx": {}},
        {"type": "block", "block": {}},
        {"type": "chain", "blocks": []},
        {"type": "mempool", "txs": []},
        {"type": "enc", "n": 0, "ct": "AAAA"},
    ]
    cases = []
    for msg in base:
        raw = json.dumps(msg).encode()
        cases.append(raw)
        # Stream terputus tengah frame pada beberapa titik.
        for cut in (1, len(raw) // 3, len(raw) // 2, len(raw) - 1):
            if 0 < cut < len(raw):
                cases.append(raw[:cut])
        # Shift/unaligned: geser byte, sisip byte, balik potongan.
        for shift in (1, 2, 7):
            cases.append(raw[shift:] + raw[:shift])
            cases.append(b"\x00" * shift + raw)
        # Mutasi byte deterministik.
        for _ in range(12):
            mutated = bytearray(raw)
            for _ in range(rng.randrange(1, 6)):
                mutated[rng.randrange(len(mutated))] = rng.randrange(256)
            cases.append(bytes(mutated))
    # Length-prefix rusak: protokol newline-JSON tidak memakai length
    # prefix; nilai panjang/ukuran array raksasa di field wajib ditolak.
    cases += [
        b'{"type":"get_blocks","from":0,"count":9223372036854775807}',
        b'{"type":"get_blocks","from":-9223372036854775808,"count":-1}',
        b'{"type":"mempool","txs":[' + b'null,' * 100001 + b'null]}',
        b'{"type":"chain","blocks":[' + b'null,' * 10001 + b'null]}',
        b'{"type":"enc","n":9223372036854775807,"ct":"' + b'A' * 4096 + b'"}',
        b'{"type":"enc","n":-1,"ct":"!!!!"}',
        b'{"type":"version","magic":"CTAHIL","version":1,'
        b'"height":9223372036854775807,"tip":"' + b'0' * 64 + b'"}',
        b'\xff\xfe{"type":"ping"}',
        b'{"type":"ping"}\x00{"type":"ping"}',
        b'[' * 100 + b']' * 100,
    ]
    return cases

def main():
    cases = corpus()
    with tempfile.TemporaryDirectory() as tmp:
        corpus_dir = os.path.join(tmp, "corpus"); os.makedirs(corpus_dir)
        paths = []
        for i, raw in enumerate(cases):
            path = os.path.join(corpus_dir, f"case-{i:04d}.bin")
            with open(path, "wb") as f:
                f.write(raw)
            paths.append(path)
        harness = os.path.join(tmp, "p2p_mutator")
        r = subprocess.run(
            ["g++", "-O1", "-g", "-std=c++17",
             "-fsanitize=address,undefined", "-fno-sanitize-recover=all",
             "-o", harness,
             os.path.join(CPP_DIR, "tests", "p2p_mutator_harness.cpp"),
             "-lcrypto", "-pthread"],
            capture_output=True, text=True, timeout=900)
        check("harness mutator terkompilasi ASan/UBSan g++",
              r.returncode == 0, r.stderr[-1000:])
        if r.returncode != 0:
            print(f"== mutator P2P: {PASS} lolos, {FAIL} gagal ==")
            return 1
        r = subprocess.run([harness] + paths, capture_output=True,
                           text=True, timeout=600)
        check(f"korpus harness {len(cases)} kasus tanpa crash/sanitizer",
              r.returncode == 0
              and "runtime error" not in r.stderr
              and "ERROR: AddressSanitizer" not in r.stderr,
              r.stdout + r.stderr[-1000:])

        node_bin = os.path.join(tmp, "chinesetahild-asan")
        r = subprocess.run(
            ["g++", "-O1", "-g", "-std=c++17",
             "-fsanitize=address,undefined", "-fno-sanitize-recover=all",
             "-o", node_bin, os.path.join(CPP_DIR, "src", "main.cpp"),
             "-lcrypto", "-pthread"],
            capture_output=True, text=True, timeout=900)
        check("node ASan/UBSan terkompilasi", r.returncode == 0,
              r.stderr[-1000:])
        if r.returncode != 0:
            print(f"== mutator P2P: {PASS} lolos, {FAIL} gagal ==")
            return 1
        work = os.path.join(tmp, "node"); os.makedirs(work)
        p2p, api = free_port(), free_port()
        log = open(os.path.join(tmp, "node.log"), "wb")
        proc = subprocess.Popen(
            [node_bin, "node", "--port", str(p2p),
             "--api-port", str(api)],
            cwd=work, stdout=log, stderr=subprocess.STDOUT)
        try:
            time.sleep(2)
            sent = closed = 0
            # Kirim subset korpus sebagai pesan pertama dan sesudah
            # handshake sah; putar IP sumber loopback agar ban/rate
            # per IP tidak mengaburkan hasil crash.
            subset = cases[::7]
            for i, raw in enumerate(subset):
                src = f"127.0.0.{2 + (i % 200)}"
                try:
                    with socket.create_connection(
                            ("127.0.0.1", p2p), timeout=3,
                            source_address=(src, 0)) as s:
                        s.sendall(raw + b"\n")
                        sent += 1
                        s.settimeout(0.3)
                        try:
                            if not s.recv(4096):
                                closed += 1
                        except OSError:
                            pass
                except OSError:
                    closed += 1
            alive = proc.poll() is None
            check(f"node ASan hidup sesudah {sent} mutasi P2P "
                  f"({closed} koneksi tertutup/ditolak)", alive)
            # Handshake sah + ping masih dijawab.
            pong = False
            try:
                with socket.create_connection(
                        ("127.0.0.1", p2p), timeout=5,
                        source_address=("127.0.0.250", 0)) as s:
                    f = s.makefile("rb")
                    genesis_tip = ("00008232b2b7a2b4ed7372a14a84c8764a3abd"
                                   "511c0733123294a6c62134ed18")
                    s.sendall(json.dumps(
                        {"type": "version", "magic": "CTAHIL",
                         "version": 1, "height": 0, "tip": genesis_tip,
                         "port": 1}).encode() + b"\n")
                    f.readline(); f.readline()
                    s.sendall(b'{"type":"ping"}\n')
                    pong = b"pong" in f.readline()
            except OSError:
                pong = False
            check("node ASan menjawab ping sah sesudah mutasi", pong)
        finally:
            proc.kill()
            try:
                proc.wait(timeout=10)
            except Exception:
                pass
            log.close()
        log_text = open(os.path.join(tmp, "node.log"),
                        errors="replace").read()
        check("tidak ada laporan ASan/UBSan di log node",
              "runtime error" not in log_text
              and "ERROR: AddressSanitizer" not in log_text,
              log_text[-1000:])
    print(f"== mutator P2P: {PASS} lolos, {FAIL} gagal ==")
    return 0 if FAIL == 0 else 1

if __name__ == "__main__":
    sys.exit(main())
