// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation

/// Kriptografi ChineseTahil, sama persis dengan Android/desktop/node:
/// secp256k1, alamat "CT" + Base58Check(20 byte pertama
/// SHA256(pubkey terkompresi)), tanda tangan ECDSA RFC6979 low-S.
/// Perkalian skalar rahasia memakai koordinat Jacobian dengan pola
/// double-and-add-always 257 bit seperti Android; ini mengurangi
/// kebocoran waktu kasar tetapi bukan constant-time penuh.
public enum Crypto {
    public static let p = BigUInt(hex: "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F")!
    public static let n = BigUInt(hex: "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141")!
    static let gx = BigUInt(hex: "79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798")!
    static let gy = BigUInt(hex: "483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8")!
    static let b58Alphabet = Array("123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz")

    // MARK: Aritmetika lapangan mod p / mod n
    static func modAdd(_ a: BigUInt, _ b: BigUInt, _ m: BigUInt) -> BigUInt {
        let s = a + b
        return s >= m ? s - m : s
    }
    static func modSub(_ a: BigUInt, _ b: BigUInt, _ m: BigUInt) -> BigUInt {
        a >= b ? a - b : a + m - b
    }
    static func modMul(_ a: BigUInt, _ b: BigUInt, _ m: BigUInt) -> BigUInt {
        if m == p { return modMulP(a, b) }
        return (a * b) % m
    }
    /// Reduksi cepat lapangan secp256k1: p = 2^256 - 2^32 - 977,
    /// jadi 2^256 kongruen 2^32 + 977 (mod p). Hasil kali dua
    /// elemen lapangan dilipat dua kali, jauh lebih cepat
    /// daripada pembagian umum pada setiap perkalian Jacobian.
    static func modMulP(_ a: BigUInt, _ b: BigUInt) -> BigUInt {
        var x = a * b
        let fold = BigUInt(0x1_0000_03d1) // 2^32 + 977
        for _ in 0..<3 {
            if x.bitLength <= 256 { break }
            let low = BigUInt(limbs: Array(x.limbs.prefix(8)))
            let high = x.shiftedRight(bits: 256)
            x = low + high * fold
        }
        while x >= p { x = x - p }
        return x
    }

    struct Jacobian { var x: BigUInt; var y: BigUInt; var z: BigUInt }
    static let infinity = Jacobian(x: BigUInt(), y: BigUInt(1), z: BigUInt())

    static func jacDouble(_ a: Jacobian) -> Jacobian {
        if a.z.isZero || a.y.isZero { return infinity }
        let y2 = modMul(a.y, a.y, p)
        let s = modMul(BigUInt(4), modMul(a.x, y2, p), p)
        let m = modMul(BigUInt(3), modMul(a.x, a.x, p), p)
        let x = modSub(modMul(m, m, p), modMul(BigUInt(2), s, p), p)
        let y = modSub(modMul(m, modSub(s, x, p), p),
                       modMul(BigUInt(8), modMul(y2, y2, p), p), p)
        let z = modMul(BigUInt(2), modMul(a.y, a.z, p), p)
        return Jacobian(x: x, y: y, z: z)
    }
    static func jacAddAffine(_ a: Jacobian, _ bx: BigUInt, _ by: BigUInt) -> Jacobian {
        if a.z.isZero { return Jacobian(x: bx, y: by, z: BigUInt(1)) }
        let z1z1 = modMul(a.z, a.z, p)
        let u2 = modMul(bx, z1z1, p)
        let s2 = modMul(by, modMul(a.z, z1z1, p), p)
        let h = modSub(u2, a.x, p)
        if h.isZero {
            if s2 != a.y { return infinity }
            return jacDouble(a)
        }
        let hh = modMul(h, h, p)
        let i = modMul(BigUInt(4), hh, p)
        let j = modMul(h, i, p)
        let r = modMul(BigUInt(2), modSub(s2, a.y, p), p)
        let v = modMul(a.x, i, p)
        let x = modSub(modSub(modMul(r, r, p), j, p), modMul(BigUInt(2), v, p), p)
        let y = modSub(modMul(r, modSub(v, x, p), p),
                       modMul(BigUInt(2), modMul(a.y, j, p), p), p)
        let zh = modAdd(a.z, h, p)
        let z = modSub(modSub(modMul(zh, zh, p), z1z1, p), hh, p)
        return Jacobian(x: x, y: y, z: z)
    }
    static func toAffine(_ a: Jacobian) -> (x: BigUInt, y: BigUInt)? {
        if a.z.isZero { return nil }
        guard let zInv = a.z.modInverse(modulus: p) else { return nil }
        let zInv2 = modMul(zInv, zInv, p)
        return (modMul(a.x, zInv2, p), modMul(a.y, modMul(zInv2, zInv, p), p))
    }
    /// Perkalian skalar rahasia: 257 bit selalu diproses.
    static func mulSecret(_ k: BigUInt, _ px: BigUInt, _ py: BigUInt) -> (x: BigUInt, y: BigUInt)? {
        let kk = k + n
        var r = infinity
        for i in stride(from: 256, through: 0, by: -1) {
            r = jacDouble(r)
            let candidate = jacAddAffine(r, px, py)
            if kk.testBit(i) { r = candidate }
        }
        return toAffine(r)
    }
    static func jacAdd(_ a: Jacobian, _ b: Jacobian) -> Jacobian {
        if a.z.isZero { return b }
        if b.z.isZero { return a }
        let z1z1 = modMul(a.z, a.z, p)
        let z2z2 = modMul(b.z, b.z, p)
        let u1 = modMul(a.x, z2z2, p)
        let u2 = modMul(b.x, z1z1, p)
        let s1 = modMul(a.y, modMul(b.z, z2z2, p), p)
        let s2 = modMul(b.y, modMul(a.z, z1z1, p), p)
        let h = modSub(u2, u1, p)
        if h.isZero {
            return s1 == s2 ? jacDouble(a) : infinity
        }
        let i = modMul(BigUInt(4), modMul(h, h, p), p)
        let j = modMul(h, i, p)
        let r = modMul(BigUInt(2), modSub(s2, s1, p), p)
        let v = modMul(u1, i, p)
        let x = modSub(modSub(modMul(r, r, p), j, p), modMul(BigUInt(2), v, p), p)
        let y = modSub(modMul(r, modSub(v, x, p), p),
                       modMul(BigUInt(2), modMul(s1, j, p), p), p)
        let zh = modAdd(a.z, b.z, p)
        let z = modMul(modSub(modSub(modMul(zh, zh, p), z1z1, p), z2z2, p), h, p)
        return Jacobian(x: x, y: y, z: z)
    }
    /// Perkalian skalar publik (verifikasi).
    static func mulPublic(_ k: BigUInt, _ px: BigUInt, _ py: BigUInt) -> Jacobian {
        var r = infinity
        var addend = Jacobian(x: px, y: py, z: BigUInt(1))
        var scalar = k
        while !scalar.isZero {
            if scalar.isOdd { r = jacAdd(r, addend) }
            addend = jacDouble(addend)
            scalar = scalar.shiftedRight(bits: 1)
        }
        return r
    }
    static func addPoints(_ a: Jacobian, _ b: Jacobian) -> (x: BigUInt, y: BigUInt)? {
        if a.z.isZero { return toAffine(b) }
        if b.z.isZero { return toAffine(a) }
        return toAffine(jacAdd(a, b))
    }

    public static func isValidPriv(_ priv: BigUInt) -> Bool {
        !priv.isZero && priv < n
    }
    public static func newPriv() -> BigUInt {
        while true {
            let candidate = BigUInt(bytesBE: Hash.secureRandomBytes(32))
            if isValidPriv(candidate) { return candidate }
        }
    }
    public static func pubHex(priv: BigUInt) -> String? {
        guard isValidPriv(priv), let pt = mulSecret(priv, gx, gy) else { return nil }
        return Hash.hex([pt.y.isOdd ? 3 : 2] + pt.x.bytes32BE)
    }
    public static func address(ofPubHex pubHex: String) -> String? {
        guard pubHex.count == 66,
              pubHex.allSatisfy({ ($0 >= "0" && $0 <= "9")
                                  || ($0 >= "a" && $0 <= "f") }),
              let pub = Hash.unhex(pubHex), pub.count == 33 else { return nil }
        let payload = Array(Hash.sha256(pub).prefix(20))
        let check = Array(Hash.sha256d(payload).prefix(4))
        return "CT" + base58Encode(payload + check)
    }
    public static func address(priv: BigUInt) -> String? {
        guard let pub = pubHex(priv: priv) else { return nil }
        return address(ofPubHex: pub)
    }

    public static func base58Encode(_ bytes: [UInt8]) -> String {
        var value = BigUInt(bytesBE: bytes)
        var out = ""
        let radix = BigUInt(58)
        while !value.isZero {
            let (q, r) = value.divmod(radix)
            out = String(b58Alphabet[Int(r.uint64Value ?? 0)]) + out
            value = q
        }
        for byte in bytes {
            if byte == 0 { out = "1" + out } else { break }
        }
        return out
    }
    public static func base58Decode(_ s: String) -> [UInt8]? {
        guard s.count <= 64 else { return nil }
        var value = BigUInt()
        for ch in s {
            guard let idx = b58Alphabet.firstIndex(of: ch) else { return nil }
            value = value * BigUInt(58) + BigUInt(UInt64(idx))
        }
        var pad = 0
        for ch in s { if ch == "1" { pad += 1 } else { break } }
        var body: [UInt8] = []
        var v = value
        while !v.isZero {
            let (q, r) = v.divmod(BigUInt(256))
            body.insert(UInt8(r.uint64Value ?? 0), at: 0)
            v = q
        }
        return [UInt8](repeating: 0, count: pad) + body
    }
    public static func validAddress(_ addr: String) -> Bool {
        guard addr.hasPrefix("CT"), addr.count <= 40,
              let raw = base58Decode(String(addr.dropFirst(2))),
              raw.count == 24 else { return false }
        guard addr == "CT" + base58Encode(raw) else { return false } // kanonik saja
        let check = Array(Hash.sha256d(Array(raw.prefix(20))).prefix(4))
        return Array(raw.suffix(4)) == check
    }

    /// Tanda tangan ECDSA deterministik RFC6979, low-S.
    /// Mengembalikan (r, s) heksadesimal 64 karakter huruf kecil.
    public static func sign(priv: BigUInt, digest: [UInt8]) -> (r: String, s: String)? {
        guard isValidPriv(priv), digest.count == 32 else { return nil }
        let z = BigUInt(bytesBE: digest)
        let bx = priv.bytes32BE + (z % n).bytes32BE
        var v = [UInt8](repeating: 1, count: 32)
        var k = [UInt8](repeating: 0, count: 32)
        k = Hash.hmacSHA256(key: k, data: v + [0] + bx)
        v = Hash.hmacSHA256(key: k, data: v)
        k = Hash.hmacSHA256(key: k, data: v + [1] + bx)
        v = Hash.hmacSHA256(key: k, data: v)
        while true {
            v = Hash.hmacSHA256(key: k, data: v)
            let nonce = BigUInt(bytesBE: v)
            if nonce.isZero || nonce >= n {
                k = Hash.hmacSHA256(key: k, data: v + [0])
                v = Hash.hmacSHA256(key: k, data: v)
                continue
            }
            guard let point = mulSecret(nonce, gx, gy) else { continue }
            let r = point.x % n
            if r.isZero { continue }
            guard let kInv = nonce.modInverse(modulus: n) else { continue }
            var s = modMul(kInv, modAdd(z % n, modMul(r, priv, n), n), n)
            if s.isZero { continue }
            if s > n.shiftedRight(bits: 1) { s = n - s }
            return (r.hex64, s.hex64)
        }
    }

    public static func verify(pubHex: String, digest: [UInt8],
                              rHex: String, sHex: String) -> Bool {
        // Hex kanonik huruf kecil saja, sama seperti node/Android.
        for h in [pubHex, rHex, sHex] {
            guard h.allSatisfy({ ($0 >= "0" && $0 <= "9") || ($0 >= "a" && $0 <= "f") })
            else { return false }
        }
        guard pubHex.count == 66, rHex.count == 64, sHex.count == 64,
              digest.count == 32,
              let r = BigUInt(hex: rHex), let s = BigUInt(hex: sHex),
              let pub = Hash.unhex(pubHex) else { return false }
        guard !r.isZero, r < n, !s.isZero, s <= n.shiftedRight(bits: 1) else { return false }
        guard pub[0] == 2 || pub[0] == 3 else { return false }
        let x = BigUInt(bytesBE: Array(pub[1..<33]))
        guard x < p else { return false }
        let y2 = modAdd(modMul(modMul(x, x, p), x, p), BigUInt(7), p)
        var y = y2.modPow(exponent: (p + BigUInt(1)) / BigUInt(4), modulus: p)
        guard modMul(y, y, p) == y2 else { return false } // titik harus di kurva
        if y.isOdd != (pub[0] == 3) { y = p - y }
        let z = BigUInt(bytesBE: digest)
        guard let w = s.modInverse(modulus: n) else { return false }
        let u1 = modMul(z % n, w, n)
        let u2 = modMul(r, w, n)
        guard let pt = addPoints(mulPublic(u1, gx, gy), mulPublic(u2, x, y))
        else { return false }
        return pt.x % n == r
    }
}
