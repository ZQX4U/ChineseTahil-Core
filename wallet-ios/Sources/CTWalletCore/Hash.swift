// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation
#if canImport(CommonCrypto)
import CommonCrypto
#endif

/// SHA-256 / SHA-512 murni Swift (FIPS 180-4), HMAC (RFC 2104), dan
/// PBKDF2 (RFC 8018). Ditulis sendiri agar inti wallet tidak
/// bergantung CryptoKit/CommonCrypto dan hasil hash-nya identik
/// dengan Android, desktop, dan node C++.
public enum Hash {
    @inline(__always) static func rotr(_ x: UInt32, _ n: UInt32) -> UInt32 {
        (x >> n) | (x << (32 - n))
    }
    @inline(__always) static func rotr64(_ x: UInt64, _ n: UInt64) -> UInt64 {
        (x >> n) | (x << (64 - n))
    }

    public static func sha256(_ data: [UInt8]) -> [UInt8] {
        let k: [UInt32] = [
            0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,
            0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
            0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
            0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
            0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,
            0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
            0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,
            0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2]
        var h: [UInt32] = [0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,
                           0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19]
        var msg = data
        let bitLen = UInt64(data.count) &* 8
        msg.append(0x80)
        while msg.count % 64 != 56 { msg.append(0) }
        for i in stride(from: 7, through: 0, by: -1) {
            msg.append(UInt8(truncatingIfNeeded: bitLen >> UInt64(i * 8)))
        }
        for chunkStart in stride(from: 0, to: msg.count, by: 64) {
            var w = [UInt32](repeating: 0, count: 64)
            for i in 0..<16 {
                let j = chunkStart + i * 4
                w[i] = UInt32(msg[j]) << 24 | UInt32(msg[j+1]) << 16
                     | UInt32(msg[j+2]) << 8 | UInt32(msg[j+3])
            }
            for i in 16..<64 {
                let s0 = rotr(w[i-15], 7) ^ rotr(w[i-15], 18) ^ (w[i-15] >> 3)
                let s1 = rotr(w[i-2], 17) ^ rotr(w[i-2], 19) ^ (w[i-2] >> 10)
                w[i] = w[i-16] &+ s0 &+ w[i-7] &+ s1
            }
            var (a,b,c,d,e,f,g,hh) = (h[0],h[1],h[2],h[3],h[4],h[5],h[6],h[7])
            for i in 0..<64 {
                let s1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25)
                let ch = (e & f) ^ (~e & g)
                let t1 = hh &+ s1 &+ ch &+ k[i] &+ w[i]
                let s0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22)
                let maj = (a & b) ^ (a & c) ^ (b & c)
                let t2 = s0 &+ maj
                hh = g; g = f; f = e; e = d &+ t1
                d = c; c = b; b = a; a = t1 &+ t2
            }
            h = [h[0]&+a, h[1]&+b, h[2]&+c, h[3]&+d,
                 h[4]&+e, h[5]&+f, h[6]&+g, h[7]&+hh]
        }
        return h.flatMap { [UInt8($0 >> 24), UInt8(truncatingIfNeeded: $0 >> 16),
                            UInt8(truncatingIfNeeded: $0 >> 8), UInt8(truncatingIfNeeded: $0)] }
    }

    public static func sha512(_ data: [UInt8]) -> [UInt8] {
        let k: [UInt64] = [
            0x428a2f98d728ae22,0x7137449123ef65cd,0xb5c0fbcfec4d3b2f,0xe9b5dba58189dbbc,
            0x3956c25bf348b538,0x59f111f1b605d019,0x923f82a4af194f9b,0xab1c5ed5da6d8118,
            0xd807aa98a3030242,0x12835b0145706fbe,0x243185be4ee4b28c,0x550c7dc3d5ffb4e2,
            0x72be5d74f27b896f,0x80deb1fe3b1696b1,0x9bdc06a725c71235,0xc19bf174cf692694,
            0xe49b69c19ef14ad2,0xefbe4786384f25e3,0x0fc19dc68b8cd5b5,0x240ca1cc77ac9c65,
            0x2de92c6f592b0275,0x4a7484aa6ea6e483,0x5cb0a9dcbd41fbd4,0x76f988da831153b5,
            0x983e5152ee66dfab,0xa831c66d2db43210,0xb00327c898fb213f,0xbf597fc7beef0ee4,
            0xc6e00bf33da88fc2,0xd5a79147930aa725,0x06ca6351e003826f,0x142929670a0e6e70,
            0x27b70a8546d22ffc,0x2e1b21385c26c926,0x4d2c6dfc5ac42aed,0x53380d139d95b3df,
            0x650a73548baf63de,0x766a0abb3c77b2a8,0x81c2c92e47edaee6,0x92722c851482353b,
            0xa2bfe8a14cf10364,0xa81a664bbc423001,0xc24b8b70d0f89791,0xc76c51a30654be30,
            0xd192e819d6ef5218,0xd69906245565a910,0xf40e35855771202a,0x106aa07032bbd1b8,
            0x19a4c116b8d2d0c8,0x1e376c085141ab53,0x2748774cdf8eeb99,0x34b0bcb5e19b48a8,
            0x391c0cb3c5c95a63,0x4ed8aa4ae3418acb,0x5b9cca4f7763e373,0x682e6ff3d6b2b8a3,
            0x748f82ee5defb2fc,0x78a5636f43172f60,0x84c87814a1f0ab72,0x8cc702081a6439ec,
            0x90befffa23631e28,0xa4506cebde82bde9,0xbef9a3f7b2c67915,0xc67178f2e372532b,
            0xca273eceea26619c,0xd186b8c721c0c207,0xeada7dd6cde0eb1e,0xf57d4f7fee6ed178,
            0x06f067aa72176fba,0x0a637dc5a2c898a6,0x113f9804bef90dae,0x1b710b35131c471b,
            0x28db77f523047d84,0x32caab7b40c72493,0x3c9ebe0a15c9bebc,0x431d67c49c100d4c,
            0x4cc5d4becb3e42b6,0x597f299cfc657e2a,0x5fcb6fab3ad6faec,0x6c44198c4a475817]
        var h: [UInt64] = [0x6a09e667f3bcc908,0xbb67ae8584caa73b,0x3c6ef372fe94f82b,
                           0xa54ff53a5f1d36f1,0x510e527fade682d1,0x9b05688c2b3e6c1f,
                           0x1f83d9abfb41bd6b,0x5be0cd19137e2179]
        var msg = data
        let bitLen = UInt64(data.count) &* 8
        msg.append(0x80)
        while msg.count % 128 != 112 { msg.append(0) }
        msg += [UInt8](repeating: 0, count: 8)
        for i in stride(from: 7, through: 0, by: -1) {
            msg.append(UInt8(truncatingIfNeeded: bitLen >> UInt64(i * 8)))
        }
        for chunkStart in stride(from: 0, to: msg.count, by: 128) {
            var w = [UInt64](repeating: 0, count: 80)
            for i in 0..<16 {
                var v: UInt64 = 0
                for j in 0..<8 { v = (v << 8) | UInt64(msg[chunkStart + i * 8 + j]) }
                w[i] = v
            }
            for i in 16..<80 {
                let s0 = rotr64(w[i-15], 1) ^ rotr64(w[i-15], 8) ^ (w[i-15] >> 7)
                let s1 = rotr64(w[i-2], 19) ^ rotr64(w[i-2], 61) ^ (w[i-2] >> 6)
                w[i] = w[i-16] &+ s0 &+ w[i-7] &+ s1
            }
            var (a,b,c,d,e,f,g,hh) = (h[0],h[1],h[2],h[3],h[4],h[5],h[6],h[7])
            for i in 0..<80 {
                let s1 = rotr64(e, 14) ^ rotr64(e, 18) ^ rotr64(e, 41)
                let ch = (e & f) ^ (~e & g)
                let t1 = hh &+ s1 &+ ch &+ k[i] &+ w[i]
                let s0 = rotr64(a, 28) ^ rotr64(a, 34) ^ rotr64(a, 39)
                let maj = (a & b) ^ (a & c) ^ (b & c)
                let t2 = s0 &+ maj
                hh = g; g = f; f = e; e = d &+ t1
                d = c; c = b; b = a; a = t1 &+ t2
            }
            h = [h[0]&+a, h[1]&+b, h[2]&+c, h[3]&+d,
                 h[4]&+e, h[5]&+f, h[6]&+g, h[7]&+hh]
        }
        return h.flatMap { v in (0..<8).map { UInt8(truncatingIfNeeded: v >> UInt64((7 - $0) * 8)) } }
    }

    public static func sha256d(_ data: [UInt8]) -> [UInt8] { sha256(sha256(data)) }

    static func hmac(key: [UInt8], data: [UInt8], blockSize: Int,
                     hash: ([UInt8]) -> [UInt8]) -> [UInt8] {
        var k = key.count > blockSize ? hash(key) : key
        if k.count < blockSize { k += [UInt8](repeating: 0, count: blockSize - k.count) }
        let inner = hash(k.map { $0 ^ 0x36 } + data)
        return hash(k.map { $0 ^ 0x5c } + inner)
    }
    public static func hmacSHA256(key: [UInt8], data: [UInt8]) -> [UInt8] {
        hmac(key: key, data: data, blockSize: 64, hash: sha256)
    }
    public static func hmacSHA512(key: [UInt8], data: [UInt8]) -> [UInt8] {
        hmac(key: key, data: data, blockSize: 128, hash: sha512)
    }

    static func pbkdf2(password: [UInt8], salt: [UInt8], iterations: Int,
                       keyLength: Int, hmac: ([UInt8], [UInt8]) -> [UInt8],
                       hashLength: Int) -> [UInt8] {
        var out: [UInt8] = []
        var blockIndex: UInt32 = 1
        while out.count < keyLength {
            var u = hmac(password, salt + [UInt8(blockIndex >> 24),
                        UInt8(truncatingIfNeeded: blockIndex >> 16),
                        UInt8(truncatingIfNeeded: blockIndex >> 8),
                        UInt8(truncatingIfNeeded: blockIndex)])
            var t = u
            for _ in 1..<max(1, iterations) {
                u = hmac(password, u)
                for i in 0..<hashLength { t[i] ^= u[i] }
            }
            out += t
            blockIndex += 1
        }
        return Array(out.prefix(keyLength))
    }
    public static func pbkdf2SHA256(password: [UInt8], salt: [UInt8],
                                    iterations: Int, keyLength: Int = 32) -> [UInt8] {
        #if canImport(CommonCrypto)
        // Jalur cepat iOS/macOS untuk 210.000 iterasi vault;
        // hasil identik dengan implementasi murni di bawah yang
        // dipakai Linux dan tes vektor.
        var out = [UInt8](repeating: 0, count: keyLength)
        let status = password.withUnsafeBufferPointer { pw in
            salt.withUnsafeBufferPointer { sl in
                CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2),
                    pw.baseAddress.map { UnsafeRawPointer($0).assumingMemoryBound(to: Int8.self) },
                    password.count, sl.baseAddress, salt.count,
                    CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                    UInt32(iterations), &out, keyLength)
            }
        }
        if status == kCCSuccess { return out }
        #endif
        return pbkdf2(password: password, salt: salt, iterations: iterations,
               keyLength: keyLength, hmac: hmacSHA256, hashLength: 32)
    }
    public static func pbkdf2SHA512(password: [UInt8], salt: [UInt8],
                                    iterations: Int, keyLength: Int = 64) -> [UInt8] {
        pbkdf2(password: password, salt: salt, iterations: iterations,
               keyLength: keyLength, hmac: hmacSHA512, hashLength: 64)
    }

    public static func hex(_ bytes: [UInt8]) -> String {
        bytes.map { String(format: "%02x", $0) }.joined()
    }
    public static func unhex(_ s: String) -> [UInt8]? {
        guard s.count % 2 == 0 else { return nil }
        var out: [UInt8] = []
        var idx = s.startIndex
        while idx < s.endIndex {
            let next = s.index(idx, offsetBy: 2)
            guard let b = UInt8(s[idx..<next], radix: 16) else { return nil }
            out.append(b)
            idx = next
        }
        return out
    }
    /// Perbandingan waktu-tetap untuk tag/kata sandi turunan.
    public static func constantTimeEqual(_ a: [UInt8], _ b: [UInt8]) -> Bool {
        guard a.count == b.count else { return false }
        var diff: UInt8 = 0
        for i in 0..<a.count { diff |= a[i] ^ b[i] }
        return diff == 0
    }
    public static func secureRandomBytes(_ count: Int) -> [UInt8] {
        var rng = SystemRandomNumberGenerator()
        return (0..<count).map { _ in UInt8.random(in: 0...255, using: &rng) }
    }
}
