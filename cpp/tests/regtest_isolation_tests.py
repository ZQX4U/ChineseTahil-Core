#!/usr/bin/env python3
"""Isolasi regtest keras: genesis, magic P2P, chain ID transaksi.

Node regtest dan mainnet lokal terpisah; transaksi/peer/rantai
regtest wajib ditolak mainnet dan sebaliknya. Tanpa modul Python:
rantai dibangun CLI mine regtest/mainnet di direktori sementara.
"""
import hashlib, http.client, json, os, socket, subprocess, sys, tempfile, time

CPP_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BIN = os.path.join(CPP_DIR, "chinesetahild")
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

def run(args, cwd, regtest=False, timeout=120):
    env = dict(os.environ)
    if regtest:
        env["CT_REGTEST"] = "1"
    else:
        env.pop("CT_REGTEST", None)
    return subprocess.run([BIN] + args, cwd=cwd, env=env,
                          capture_output=True, text=True, timeout=timeout)

def start_node(cwd, regtest=False):
    p2p, api = free_port(), free_port()
    env = dict(os.environ)
    if regtest:
        env["CT_REGTEST"] = "1"
    else:
        env.pop("CT_REGTEST", None)
    proc = subprocess.Popen(
        [BIN, "node", "--port", str(p2p), "--api-port", str(api)],
        cwd=cwd, env=env, stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT, text=True)
    deadline = time.time() + 30
    while time.time() < deadline:
        try:
            return proc, p2p, api, get_json(api, "/")
        except Exception:
            if proc.poll() is not None:
                raise RuntimeError(proc.stdout.read())
            time.sleep(0.2)
    proc.kill(); raise RuntimeError("node tidak hidup")

def get_json(port, path):
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
    conn.request("GET", path, headers={"Host": "localhost"})
    resp = conn.getresponse(); data = json.loads(resp.read()); conn.close()
    assert resp.status == 200, (resp.status, data)
    return data

def post_tx(port, tx):
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
    conn.request("POST", "/tx", body=json.dumps(tx).encode(),
                 headers={"Content-Type": "application/json",
                          "Host": "localhost"})
    resp = conn.getresponse(); data = json.loads(resp.read()); conn.close()
    return data

def handshake_magic(port, magic, tip):
    with socket.create_connection(("127.0.0.1", port), timeout=5) as s:
        s.sendall(json.dumps(
            {"type": "version", "magic": magic, "version": 1,
             "height": 0, "tip": tip, "port": 1}).encode() + b"\n")
        s.settimeout(3)
        try:
            data = s.recv(65536)
        except OSError:
            data = b""
        return b"verack" in data

def mempool_tx(directory):
    """Urai satu tx dari data/mempool.txt menjadi JSON API."""
    with open(os.path.join(directory, "data", "mempool.txt")) as f:
        line = f.read().strip().splitlines()[-1]
    sender, rest = line.split(">", 1)
    recipient, amount, fee, nonce, sig, pubkey = rest.split(":")
    r, s = sig.split(",")
    return {"sender": sender, "recipient": recipient,
            "amount": int(amount), "fee": int(fee),
            "nonce": int(nonce), "pubkey": pubkey, "sig": [r, s],
            "txid": "0" * 64}  # txid diisi pemanggil dari node asal


def sha256d(b):
    return hashlib.sha256(hashlib.sha256(b).digest()).digest()

def canon(o):
    return json.dumps(o, sort_keys=True, separators=(",", ":")).encode()

def gen_chain(outdir, addr, regtest):
    """Rantai deterministik 101 blok (timestamp +200 dtk) tanpa mining
    CLI mainnet yang kesulitannya naik karena blok cepat."""
    if regtest:
        burn, ts0, gdiff = "CTREGTESTBURNADDRESS0000000000000", 1735689601, 3
        ghash = "00072d3a7117a096ca1a29dfa2a52678af570bb5641252eb0ad7db01cea8162a"
        gnonce = 1699
    else:
        burn, ts0, gdiff = "CTGENESISBURNADDRESS00000000000000", 1735689600, 4
        ghash = "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18"
        gnonce = 31900
    sink = "CTLoDDFaA7ynCsR28K4XgTRQVnkPUxcmzQ6"
    def cb_txid(recipient, nonce):
        cb = {"sender": "COINBASE", "recipient": recipient,
              "amount": 50000, "nonce": nonce, "pubkey": "", "sig": []}
        if regtest:
            cb["chain_id"] = "CT-REGTEST-1"
        return sha256d(canon(cb)).hex()
    blocks = [(0, "0" * 64, ghash, gnonce, burn, ts0, gdiff)]
    for i in range(1, 102):
        recipient = addr if i == 1 else sink
        ts = ts0 + 200 * i
        prev = blocks[-1][2]
        diff = 3 if regtest else (4 if i <= 10 else 3)
        merkle = cb_txid(recipient, i)
        nonce = 0
        while True:
            head = {"difficulty": diff, "index": i, "merkle_root": merkle,
                    "nonce": nonce, "prev_hash": prev, "timestamp": ts}
            h = sha256d(canon(head)).hex()
            if h.startswith("0" * diff):
                break
            nonce += 1
        blocks.append((i, prev, h, nonce, recipient, ts, diff))
    os.makedirs(os.path.join(outdir, "data"), exist_ok=True)
    with open(os.path.join(outdir, "data", "chain.txt"), "w") as f:
        for idx, prev, h, nonce, recipient, ts, diff in blocks:
            line = "COINBASE>%s:50000:%d::" % (recipient, idx)
            f.write("%d\t%s\t%s\t%d\t%s\t%d\t%d\n"
                    % (idx, prev, h, nonce, line, ts, diff))

def main():
    procs = []
    try:
        with tempfile.TemporaryDirectory() as tmp:
            reg = os.path.join(tmp, "regtest"); os.makedirs(reg)
            main_dir = os.path.join(tmp, "mainnet"); os.makedirs(main_dir)
            g_main = run(["genesis"], main_dir).stdout
            g_reg = run(["genesis"], reg, regtest=True)
            check("genesis regtest berbeda + label jelas",
                  g_reg.stdout != g_main
                  and "REGTEST" in g_reg.stderr
                  and "CT-REGTEST-1" in g_reg.stderr,
                  g_reg.stdout + g_reg.stderr)
            # Wallet tes sama di kedua jaringan (kunci 1) agar replay
            # lintas jaringan benar-benar teruji, bukan beda saldo.
            for d in (reg, main_dir):
                os.makedirs(os.path.join(d, "data"), exist_ok=True)
                with open(os.path.join(d, "data", "wallet.txt"), "w") as f:
                    f.write("0" * 63 + "1\n")
                os.chmod(os.path.join(d, "data", "wallet.txt"), 0o600)
            addr = "CT2Qew9628up4XwNAGWsP66GfaBhicW973g"
            recv = "CTLoDDFaA7ynCsR28K4XgTRQVnkPUxcmzQ6"
            # Rantai deterministik 101 blok tiap jaringan: coinbase
            # blok 1 matang di blok 101.
            t0 = time.time()
            gen_chain(reg, addr, regtest=True)
            gen_chain(main_dir, addr, regtest=False)
            check(f"rantai deterministik 101 blok kedua jaringan "
                  f"({time.time()-t0:.1f} dtk)", True)
            mine_dir = os.path.join(tmp, "regmine"); os.makedirs(mine_dir)
            t0 = time.time()
            r = run(["mine", addr, "3"], mine_dir, regtest=True, timeout=120)
            check(f"regtest mine CLI 3 blok ({time.time()-t0:.1f} dtk)",
                  r.returncode == 0, r.stderr[-500:])
            check("rantai regtest ditolak explorer mainnet",
                  run(["explorer"], reg).returncode != 0)
            check("rantai mainnet ditolak explorer regtest",
                  run(["explorer"], main_dir, regtest=True).returncode != 0)
            # Buat tx di tiap jaringan lewat CLI send wallet.
            r_reg = run(["send", "wallet", recv, "1"], reg, regtest=True)
            r_main = run(["send", "wallet", recv, "1"], main_dir)
            check("send wallet regtest dan mainnet lokal diterima",
                  r_reg.returncode == 0 and r_main.returncode == 0,
                  r_reg.stderr + r_main.stderr)
            tx_reg = mempool_tx(reg)
            tx_main = mempool_tx(main_dir)
            check("tanda tangan regtest berbeda mainnet (chain ID)",
                  tx_reg["sig"] != tx_main["sig"])
            # Node kedua jaringan; ambil txid sah dari mempool P2P
            # tidak perlu: txid salah saja sudah ditolak, jadi isi
            # txid dari perhitungan node asal lewat get_mempool.
            proc_reg, p2p_reg, api_reg, root_reg = start_node(reg, True)
            procs.append(proc_reg)
            proc_main, p2p_main, api_main, root_main = start_node(main_dir)
            procs.append(proc_main)
            check("label API regtest chain_id, mainnet tanpa label",
                  root_reg.get("regtest") is True
                  and root_reg.get("chain_id") == "CT-REGTEST-1"
                  and "regtest" not in root_main
                  and "chain_id" not in root_main,
                  f"{root_reg} vs {root_main}")
            tip_reg = get_json(api_reg, "/summary")["tip"]
            tip_main = get_json(api_main, "/summary")["tip"]
            check("tip regtest berbeda mainnet", tip_reg != tip_main)
            check("peer magic CTREGTEST ditolak mainnet, diterima regtest",
                  not handshake_magic(p2p_main, "CTREGTEST", tip_reg)
                  and handshake_magic(p2p_reg, "CTREGTEST", tip_reg))
            check("peer magic CTAHIL ditolak regtest, diterima mainnet",
                  not handshake_magic(p2p_reg, "CTAHIL", tip_main)
                  and handshake_magic(p2p_main, "CTAHIL", tip_main))
            # Txid sah: minta mempool lewat P2P ke node asal.
            def mempool_via_p2p(port, magic, tip):
                with socket.create_connection(
                        ("127.0.0.1", port), timeout=10) as s:
                    f = s.makefile("rb")
                    s.sendall(json.dumps(
                        {"type": "version", "magic": magic, "version": 1,
                         "height": 101, "tip": tip,
                         "port": 1}).encode() + b"\n")
                    f.readline(); f.readline()
                    s.sendall(b'{"type":"get_mempool"}\n')
                    return json.loads(f.readline())["txs"]
            txs_reg = mempool_via_p2p(p2p_reg, "CTREGTEST", tip_reg)
            txs_main = mempool_via_p2p(p2p_main, "CTAHIL", tip_main)
            check("mempool asal berisi tepat 1 tx tiap jaringan",
                  len(txs_reg) == 1 and len(txs_main) == 1)
            if txs_reg and txs_main:
                check("tx regtest ditolak API mainnet (cross-network)",
                      post_tx(api_main, txs_reg[0])["ok"] is False)
                check("tx mainnet ditolak API regtest (cross-network)",
                      post_tx(api_reg, txs_main[0])["ok"] is False)
                check("txid regtest berbeda mainnet untuk input sama",
                      txs_reg[0]["txid"] != txs_main[0]["txid"])
    finally:
        for proc in procs:
            try:
                proc.kill()
            except Exception:
                pass
    print(f"== isolasi regtest: {PASS} lolos, {FAIL} gagal ==")
    return 0 if FAIL == 0 else 1

if __name__ == "__main__":
    sys.exit(main())
