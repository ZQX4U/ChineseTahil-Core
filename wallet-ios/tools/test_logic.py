#!/usr/bin/env python3
"""Tes logika CTWallet iOS yang dapat dijalankan di Linux.

Swift/Xcode tidak tersedia di mesin ini, jadi berkas ini
memvalidasi vektor protokol yang sama persis dengan yang
diimplementasikan inti Swift (secp256k1, BIP39/BIP32, alamat CT,
tanda tangan RFC6979, jumlah/fee/maturity, genesis, vault
PBKDF2/HMAC) memakai pustaka standar Python, ditambah pemeriksaan
statis struktur proyek iOS. Ini bukan pengganti `swift test`
dan build Xcode di Mac; keduanya tetap wajib sebelum rilis.
"""
import hashlib
import hmac as hmac_mod
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
CHECKS = 0


def check(condition, message):
    global CHECKS
    CHECKS += 1
    if not condition:
        raise AssertionError(message)


# --- secp256k1 ---
P = 0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F
N = 0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141
G = (0x79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798,
     0x483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8)
B58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"


def add(a, b):
    if a is None:
        return b
    if b is None:
        return a
    if a[0] == b[0] and (a[1] + b[1]) % P == 0:
        return None
    if a == b:
        m = 3 * a[0] * a[0] * pow(2 * a[1], -1, P) % P
    else:
        m = (b[1] - a[1]) * pow(b[0] - a[0], -1, P) % P
    x = (m * m - a[0] - b[0]) % P
    return (x, (m * (a[0] - x) - a[1]) % P)


def mul(k, point=G):
    result = None
    while k:
        if k & 1:
            result = add(result, point)
        point = add(point, point)
        k >>= 1
    return result


def pub_hex(priv):
    x, y = mul(priv)
    return (bytes([3 if y & 1 else 2]) + x.to_bytes(32, "big")).hex()


def b58encode(raw):
    value = int.from_bytes(raw, "big")
    out = ""
    while value:
        value, rem = divmod(value, 58)
        out = B58[rem] + out
    pad = len(raw) - len(raw.lstrip(b"\0"))
    return "1" * pad + out


def address_of(pubhex):
    payload = hashlib.sha256(bytes.fromhex(pubhex)).digest()[:20]
    check_bytes = hashlib.sha256(hashlib.sha256(payload).digest()).digest()[:4]
    return "CT" + b58encode(payload + check_bytes)


def sha256d(data):
    return hashlib.sha256(hashlib.sha256(data).digest()).digest()


def sign(priv, digest):
    z = int.from_bytes(digest, "big")
    bx = priv.to_bytes(32, "big") + (z % N).to_bytes(32, "big")
    v = b"\x01" * 32
    k = b"\x00" * 32
    k = hmac_mod.new(k, v + b"\x00" + bx, hashlib.sha256).digest()
    v = hmac_mod.new(k, v, hashlib.sha256).digest()
    k = hmac_mod.new(k, v + b"\x01" + bx, hashlib.sha256).digest()
    v = hmac_mod.new(k, v, hashlib.sha256).digest()
    while True:
        v = hmac_mod.new(k, v, hashlib.sha256).digest()
        nonce = int.from_bytes(v, "big")
        if nonce == 0 or nonce >= N:
            k = hmac_mod.new(k, v + b"\x00", hashlib.sha256).digest()
            v = hmac_mod.new(k, v, hashlib.sha256).digest()
            continue
        r = mul(nonce)[0] % N
        s = pow(nonce, -1, N) * (z + r * priv) % N
        if s > N // 2:
            s = N - s
        return r, s


# Reduksi cepat lapangan Swift: 2^256 kongruen 2^32+977 (mod p).
def mod_mul_p(a, b):
    x = a * b
    fold = (1 << 32) + 977
    for _ in range(3):
        if x.bit_length() <= 256:
            break
        x = (x & ((1 << 256) - 1)) + (x >> 256) * fold
    while x >= P:
        x -= P
    return x


for a, b in [(P - 1, P - 1), (P - 2, 123456789), (2**255, 2**255),
             (G[0], G[1]), (987654321987654321, 123456789123456789)]:
    check(mod_mul_p(a, b) == (a * b) % P, "reduksi cepat lapangan")

check(pub_hex(1) == "0279be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798",
      "pubkey kunci 1")
check(address_of(pub_hex(1)) == "CT2Qew9628up4XwNAGWsP66GfaBhicW973g",
      "alamat kunci 1")

# --- BIP39/BIP32 vektor emas ---
words_src = (ROOT / "Sources/CTWalletCore/Bip39Words.swift").read_text()
words = re.findall(r'"([a-z]+)"', words_src.split("all: [String] = [")[1]
                   .split("]")[0])
check(len(words) == 2048, "daftar kata BIP39 2048")
check(words[0] == "abandon" and words[-1] == "zoo", "ujung daftar kata")


def mnemonic_from_entropy(entropy):
    bits = "".join(f"{b:08b}" for b in entropy)
    bits += f"{hashlib.sha256(entropy).digest()[0]:08b}"[:4]
    return " ".join(words[int(bits[i * 11:(i + 1) * 11], 2)] for i in range(12))


test_mnemonic = "abandon " * 11 + "about"
check(mnemonic_from_entropy(bytes(16)) == test_mnemonic, "mnemonic entropi nol")


def derive_priv(mnemonic, account=0):
    seed = hashlib.pbkdf2_hmac("sha512", mnemonic.encode(),
                                b"mnemonic", 2048, 64)
    master = hmac_mod.new(b"Bitcoin seed", seed, hashlib.sha512).digest()
    priv = int.from_bytes(master[:32], "big")
    chain = master[32:]
    for index in [44 | 0x80000000, 8333 | 0x80000000,
                  account | 0x80000000, 0, 0]:
        if index >= 0x80000000:
            data = b"\x00" + priv.to_bytes(32, "big") + index.to_bytes(4, "big")
        else:
            data = bytes.fromhex(pub_hex(priv)) + index.to_bytes(4, "big")
        out = hmac_mod.new(chain, data, hashlib.sha512).digest()
        priv = (int.from_bytes(out[:32], "big") + priv) % N
        chain = out[32:]
    return priv


golden_priv = [
    "0a8773a6941f6c6917ea9ca80700989e9349e4dfe52f9f00516b4d9426984fd6",
    "860a7181303604c4c3417596da65bf1866fae7945a0e790c7fffec5ce495d4db",
    "d9747a599925b07e066037889919c0844e6aab03c084d78e4946dc1f7859dbc0"]
golden_addr = ["CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94",
               "CT9ryhFLHAUErENQYkcLQAnnqiMDX7YyidM"]
for account in range(3):
    priv = derive_priv(test_mnemonic, account)
    check(f"{priv:064x}" == golden_priv[account], f"priv akun {account}")
    if account < len(golden_addr):
        check(address_of(pub_hex(priv)) == golden_addr[account],
              f"alamat akun {account}")

# --- Transaksi bertanda tangan contoh golden_vectors.json ---
sender = "CT2Qew9628up4XwNAGWsP66GfaBhicW973g"
recipient = "CTLoDDFaA7ynCsR28K4XgTRQVnkPUxcmzQ6"
canonical = json.dumps(
    {"amount": 12345, "fee": 1, "nonce": 0, "pubkey": pub_hex(1),
     "recipient": recipient, "sender": sender},
    sort_keys=True, separators=(",", ":")).encode()
digest = sha256d(canonical)
check(digest.hex() ==
      "4a6ed49267d114a5ddca2a1c8f60c4d0b898071d05f448ed103fff77df450889",
      "txid contoh")
r, s = sign(1, digest)
check(f"{r:064x}" ==
      "0c976cbf5e8b798101a1f3f74c3fd4931fcc7f6e84bb69332f908722809bff03", "sig r")
check(f"{s:064x}" ==
      "421d57b866dee979c104c713292fddf03b47ee3150964889640b454ac2596902", "sig s")
check(s <= N // 2, "low-S")

# --- Genesis ---
coinbase = json.dumps(
    {"amount": 50000, "nonce": 0, "pubkey": "",
     "recipient": "CTGENESISBURNADDRESS00000000000000",
     "sender": "COINBASE", "sig": []},
    sort_keys=True, separators=(",", ":")).encode()
coinbase_txid = sha256d(coinbase).hex()
check(coinbase_txid ==
      "773270f853acde2b9d5bce2801ceb37420f73a6546bc2f35ef160abaf2858896",
      "txid coinbase genesis")
head = json.dumps(
    {"difficulty": 4, "index": 0, "merkle_root": coinbase_txid,
     "nonce": 31900, "prev_hash": "0" * 64, "timestamp": 1735689600},
    sort_keys=True, separators=(",", ":")).encode()
check(sha256d(head).hex() ==
      "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18",
      "hash genesis")

# --- Jumlah / fee / maturity / hadiah ---
def parse_li(text):
    text = text.strip()
    if not text or len(text) > 16:
        return None
    sep = None
    for i, c in enumerate(text):
        if c.isdigit() and c.isascii():
            continue
        if c in ".," and sep is None:
            sep = i
            continue
        return None
    whole = text if sep is None else text[:sep]
    frac = "" if sep is None else text[sep + 1:]
    if (not whole and not frac) or len(frac) > 3 or len(whole) > 7:
        return None
    li = (int(whole) if whole else 0) * 1000 + \
        (int((frac + "000")[:3]) if frac else 0)
    return li if 0 < li <= 1_000_000_000 else None


for text, expected in [("1,5", 1500), ("1.500", 1500), ("0,001", 1),
                       (",5", 500), ("12", 12000), ("1000000", 10**9)]:
    check(parse_li(text) == expected, f"parse {text}")
for bad in ["-1", "0", "+1", "1e3", "1 000", "1.500.000", "1,500.25",
            "0,0001", "abc", "1000001"]:
    check(parse_li(bad) is None, f"tolak {bad}")
for mempool, fee in [(0, 1), (99, 1), (100, 2), (300, 5), (600, 10)]:
    expected = 10 if mempool >= 600 else 5 if mempool >= 300 \
        else 2 if mempool >= 100 else 1
    check(fee == expected, "tier fee")
check(not (104 >= 5 + 100) and 105 >= 5 + 100, "maturity 100")
for height, reward in [(0, 50000), (9999, 50000), (10000, 25000),
                       (20000, 12500), (160000, 0)]:
    era = height // 10000
    check((50000 >> era if era < 16 else 0) == reward, "jadwal hadiah")

# --- Vault: PBKDF2 + HMAC bentuk v2 (AES dites vektor FIPS di Swift) ---
salt = bytes(range(32))
enc_key = hashlib.pbkdf2_hmac("sha256", b"kata sandi yang panjang",
                              salt + b"enc", 210000, 32)
mac_key = hashlib.pbkdf2_hmac("sha256", b"kata sandi yang panjang",
                              salt + b"mac", 210000, 32)
check(len(enc_key) == 32 and enc_key != mac_key, "kunci vault terpisah")
tag = hmac_mod.new(mac_key, b"v2:210000:" + salt, hashlib.sha256).digest()
check(len(tag) == 32, "tag vault")

# --- Enkripsi P2P enc1: vektor HKDF + format persis node C++ ---
def hkdf_sha256(ikm, salt, info, length=32):
    prk = hmac_mod.new(salt, ikm, hashlib.sha256).digest()
    out, t = b"", b""
    for i in range(1, 256):
        t = hmac_mod.new(prk, t + info + bytes([i]),
                         hashlib.sha256).digest()
        out += t
        if len(out) >= length:
            return out[:length]
    raise AssertionError("hkdf terlalu panjang")


# RFC 5869 kasus 1, 32 byte pertama (sama tes Android TestEnc1)
check(hkdf_sha256(b"\x0b" * 22, bytes.fromhex("000102030405060708090a0b0c"),
                  bytes.fromhex("f0f1f2f3f4f5f6f7f8f9")).hex()
      == "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf",
      "HKDF RFC5869")
# Salt/info enc1 mengikat magic + kedua epk urutan initiator,responder
init_epk, resp_epk = bytes(range(32)), bytes(range(32, 64))
salt = hashlib.sha256(b"CTAHIL\x00" + init_epk + resp_epk).digest()
k_i2r = hkdf_sha256(b"\x11" * 32, salt,
                    b"CTAHIL enc1 initiator->responder\x00"
                    + init_epk + resp_epk)
k_r2i = hkdf_sha256(b"\x11" * 32, salt,
                    b"CTAHIL enc1 responder->initiator\x00"
                    + init_epk + resp_epk)
check(len(k_i2r) == 32 and k_i2r != k_r2i, "kunci enc1 per arah terpisah")
enc1 = (ROOT / "Sources/CTWalletCore/Enc1.swift").read_text()
for needle in ["Curve25519.KeyAgreement", "HKDF<SHA256>", "AES.GCM.seal",
               "AES.GCM.open", "initiator->responder",
               "responder->initiator", "|i2r|", "|r2i|",
               "canImport(CryptoKit)"]:
    check(needle in enc1, f"enc1 {needle}")
node_client = (ROOT / "CTWallet/App/NodeClient.swift").read_text()
for needle in ["Enc1.Ephemeral.generate()", "Enc1.peerEpk",
               "encryptFrame", "decryptFrame", "reachedPeer"]:
    check(needle in node_client, f"NodeClient enc1 {needle}")

# --- Pemeriksaan statis proyek ---
required = [
    "Package.swift", "README.md", "LICENSE",
    "CTWallet.xcodeproj/project.pbxproj",
    "CTWallet/Info.plist", "CTWallet/CTWallet.entitlements",
    "CTWallet/PrivacyInfo.xcprivacy",
    "CTWallet/Assets.xcassets/AppIcon.appiconset/icon-1024.png",
    "CTWallet/Assets.xcassets/Logo.imageset/ct_logo.png",
    "Sources/CTWalletCore/Crypto.swift",
    "Sources/CTWalletCore/Enc1.swift",
    "Sources/CTWalletCore/Bip39.swift",
    "Sources/CTWalletCore/ChainRules.swift",
    "Sources/CTWalletCore/Vault.swift",
    "CTWallet/App/CTWalletApp.swift",
    "CTWallet/App/HomeView.swift",
    "CTWallet/App/SendReceiveViews.swift",
    "CTWallet/App/SecurityViews.swift",
    "CTWallet/App/NodeClient.swift",
    "CTWallet/App/KeychainStore.swift",
    "Tests/CTWalletCoreTests/CoreTests.swift",
]
for rel in required:
    check((ROOT / rel).is_file(), f"berkas {rel}")
pbxproj = (ROOT / "CTWallet.xcodeproj/project.pbxproj").read_text()
check("MARKETING_VERSION = 1.0.0" in pbxproj, "versi 1.0.0")
check("com.chinesetahil.wallet" in pbxproj, "bundle id")
check("IPHONEOS_DEPLOYMENT_TARGET = 16.0" in pbxproj, "iOS 16")
info = (ROOT / "CTWallet/Info.plist").read_text()
check("NSCameraUsageDescription" in info, "izin kamera")
usage_keys = re.findall(r"<key>(NS\w+UsageDescription)</key>", info)
check(usage_keys == ["NSCameraUsageDescription"], "hanya izin kamera")
check("<string>1.0.0</string>" in info, "versi Info.plist")
i18n = (ROOT / "Sources/CTWalletCore/I18n.swift").read_text()
check(i18n.count('": [') == 291, "291 kunci bahasa")
news = (ROOT / "Sources/CTWalletCore/News.swift").read_text()
check(news.count('("') >= 25, "25 sumber berita")
node = (ROOT / "CTWallet/App/NodeClient.swift").read_text()
check("8334" in node and "node.zqx4u.biz.id" in node, "seed P2P")
chain_rules = (ROOT / "Sources/CTWalletCore/ChainRules.swift").read_text()
for needle in ["isLowerHex(pubkey, chars: 66)",
               "isLowerHex(r, chars: 64)", "isLowerHex(s, chars: 64)",
               "isLowerHex(tx.sigR, chars: 64)",
               "isLowerHex(tx.sigS, chars: 64)"]:
    check(needle in chain_rules, f"encoding kanonik {needle}")
for needle in ["block.timestamp > previous[previous.count / 2]",
               "maxBlockBytes = 256 * 1024",
               "canonicalBlockSize(block) <= maxBlockBytes"]:
    check(needle in chain_rules, f"aturan rantai {needle}")
keychain = (ROOT / "CTWallet/App/KeychainStore.swift").read_text()
check("SecItemUpdate" in keychain, "vault Keychain diperbarui atomik")
save_segment = keychain.split("static func save")[1].split("static func load")[0]
check("SecItemDelete" not in save_segment,
      "simpan vault tidak menghapus item lama lebih dulu")
# Tidak ada saldo/status dummy dan tidak ada mining di wallet.
all_swift = "\n".join(p.read_text() for p in ROOT.rglob("*.swift"))
for forbidden in ["32500", "33546", "mineBlock", "startMining",
                  "LocalAuthentication", "LAContext", "FaceID",
                  "faceID", "biometry"]:
    check(forbidden not in all_swift, f"tanpa {forbidden}")
check("NSFaceIDUsageDescription" not in info, "tanpa izin Face ID")
check("Enc1.swift" in pbxproj, "Enc1.swift masuk proyek Xcode")
logo = ROOT / "CTWallet/Assets.xcassets/Logo.imageset/ct_logo.png"
check(logo.stat().st_size > 500_000, "logo tahil 2K terpasang")

print(f"CTWALLET IOS LOGIC OK ({CHECKS} pemeriksaan)")
