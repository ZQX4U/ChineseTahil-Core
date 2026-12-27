#!/usr/bin/env python3
"""Paritas vektor generator di Python, JS desktop, dan Java signed byte.

Swift tidak terkompilasi di mesin ini: hanya cek statis aturan
low-S/hex di ChainRules.swift + Crypto.swift, dinyatakan apa adanya.
"""
import json, os, subprocess, sys, tempfile

CPP_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ROOT = os.path.dirname(CPP_DIR)
PASS = FAIL = 0

def check(name, cond, extra=""):
    global PASS, FAIL
    if cond:
        PASS += 1; print("LOLOS:", name)
    else:
        FAIL += 1; print("GAGAL:", name, extra)

def main():
    gen = os.path.join(CPP_DIR, "tests", "generate_vectors.py")
    out1 = subprocess.run([sys.executable, gen], capture_output=True,
                          text=True, timeout=60)
    out2 = subprocess.run([sys.executable, gen], capture_output=True,
                          text=True, timeout=60)
    check("generator vektor deterministik byte-per-byte",
          out1.returncode == 0 and out1.stdout == out2.stdout)
    vectors = json.loads(out1.stdout)
    check("r/s leading zero tetap 64 hex",
          all(len(v["hex64"]) == 64 and v["length"] == 64
              for v in vectors["sig_components_leading_zero"]))
    check("integer batas suplai/int64/2^53 lengkap",
          {v["name"] for v in vectors["integer_boundaries"]} >= {
              "byte_0x7f", "byte_0x80", "byte_0xff", "uint16_max",
              "supply_li", "js_2_pow_53_plus_1", "int64_max"})

    # JS desktop: BigInt suplai, nonce blok >2^53 dipertahankan
    # parseChainJson, amount/fee di atas suplai ditolak validFee
    # lewat makeTx/parseAmountLi yang diekspor wallet-core.
    core = next((c for c in (
        os.path.join(ROOT, "ct-wallet-desktop", "wallet-core.js"),
        os.path.join(ROOT, "wallet-desktop", "wallet-core.js"))
        if os.path.isfile(c)),
        os.path.join(ROOT, "ct-wallet-desktop", "wallet-core.js"))
    if os.path.isfile(core):
        with tempfile.TemporaryDirectory() as tmp:
            harness = os.path.join(tmp, "v.js")
            with open(harness, "w") as f:
                f.write(r"""
const fs=require("fs"),vm=require("vm");
const src=fs.readFileSync(process.argv[2],"utf8");
const sandbox={console,crypto:globalThis.crypto,TextEncoder,TextDecoder,
 module:{exports:{}},setTimeout,clearTimeout};
sandbox.globalThis=sandbox;vm.createContext(sandbox);
vm.runInContext(src,sandbox);
const core=sandbox.module.exports;
const out={};
out.supply=String(1000000000n);
out.above53=String(9007199254740993n);
const text='{"blocks":[{"index":0,"nonce":9007199254740993},'
 +'{"index":1,"nonce":9223372036854775807}]}';
const blocks=core.parseChainJson(text);
out.nonce1=blocks&&blocks[0].nonce;
out.nonce2=blocks&&blocks[1].nonce;
out.amountMax=core.parseAmountLi("1000000.000");
out.amountOver=core.parseAmountLi("1000000.001");
out.maxSendable=core.maxSendableLi(1000000000,1);
console.log(JSON.stringify(out));
""")
            r = subprocess.run(["node", harness, core],
                               capture_output=True, text=True, timeout=120)
            try:
                js = json.loads(r.stdout.strip().splitlines()[-1])
            except Exception:
                js = {}
            check("JS BigInt suplai + nonce >2^53 tanpa hilang presisi",
                  js.get("supply") == "1000000000"
                  and js.get("above53") == "9007199254740993"
                  and js.get("nonce1") == "9007199254740993"
                  and js.get("nonce2") == "9223372036854775807",
                  r.stdout + r.stderr)
            check("JS amount suplai maksimum persis, di atasnya ditolak",
                  js.get("amountMax") == 1000000000
                  and js.get("amountOver") is None
                  and js.get("maxSendable") == 999999999,
                  str(js))
        # Audit statis jalur amount/fee/nonce/saldo Electron/desktop:
        # konversi BigInt->Number hanya byte base58 dan paritas titik.
        src = open(core).read()
        bad = []
        for i, line in enumerate(src.splitlines(), 1):
            if "Number(" in line and any(
                    k in line for k in ("amount", "fee", "nonce",
                                        "balance", "spendable")):
                bad.append((i, line.strip()))
        check("audit JS: tidak ada BigInt->Number di jalur "
              "amount/fee/nonce/saldo", not bad, str(bad))
    else:
        print("LEWAT: wallet-core.js desktop tidak ada")

    # Java signed byte: byte 0x80..0xff negatif, & 0xff memulihkan.
    with tempfile.TemporaryDirectory() as tmp:
        src = os.path.join(tmp, "SignedBytes.java")
        with open(src, "w") as f:
            f.write(
                "public class SignedBytes{public static void main("
                "String[]a){int[]v={0,1,127,128,129,254,255};"
                "for(int x:v){byte b=(byte)x;"
                "System.out.println(x+\" \"+(int)b+\" \"+(b&0xff));}}}")
        r = subprocess.run(
            ["java", "-m", "jdk.compiler/com.sun.tools.javac.Main",
             "-d", tmp, src], capture_output=True, text=True, timeout=300)
        if r.returncode == 0:
            r = subprocess.run(["java", "-cp", tmp, "SignedBytes"],
                               capture_output=True, text=True, timeout=120)
            got = [tuple(map(int, line.split()))
                   for line in r.stdout.strip().splitlines()]
            want = [(v["unsigned"], v["signed"], v["unsigned"])
                    for v in vectors["java_signed_bytes"]]
            check("Java signed byte 0x7f/0x80/0xff persis vektor",
                  got == want, f"{got} vs {want}")
        else:
            check("Java signed byte terkompilasi", False, r.stderr[-500:])

    # Swift: statis saja, tidak diklaim terkompilasi.
    swift_rules = os.path.join(
        ROOT, "ct-wallet-ios" if os.path.isdir(
            os.path.join(ROOT, "ct-wallet-ios")) else "wallet-ios",
        "Sources", "CTWalletCore",
        "ChainRules.swift")
    swift_crypto = os.path.join(
        ROOT, "ct-wallet-ios" if os.path.isdir(
            os.path.join(ROOT, "ct-wallet-ios")) else "wallet-ios",
        "Sources", "CTWalletCore", "Crypto.swift")
    if os.path.isfile(swift_rules):
        rules = open(swift_rules).read()
        crypto = open(swift_crypto).read() if os.path.isfile(
            swift_crypto) else ""
        check("Swift statis: hex kecil 64/66 + low-S disebut "
              "(tidak terkompilasi di mesin ini)",
              "isLowerHex(tx.sigR, chars: 64)" in rules
              and "isLowerHex(tx.pubkey, chars: 66)" in rules
              and "low-S" in crypto)
    print(f"== paritas vektor: {PASS} lolos, {FAIL} gagal ==")
    return 0 if FAIL == 0 else 1

if __name__ == "__main__":
    sys.exit(main())
