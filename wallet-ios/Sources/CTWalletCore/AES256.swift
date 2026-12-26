// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation

/// AES-256 (FIPS 197) murni Swift untuk format vault yang sama
/// dengan Android: AES/CBC/PKCS7 + HMAC-SHA256 encrypt-then-MAC.
/// S-box diturunkan dari invers GF(2^8) agar tidak ada tabel
/// raksasa yang rawan salah ketik.
public enum AES256 {
    static func gfMul(_ a: UInt8, _ b: UInt8) -> UInt8 {
        var a = a, b = b, result: UInt8 = 0
        while b > 0 {
            if b & 1 == 1 { result ^= a }
            let hi = a & 0x80
            a <<= 1
            if hi != 0 { a ^= 0x1b }
            b >>= 1
        }
        return result
    }
    static func gfPow(_ a: UInt8, _ e: Int) -> UInt8 {
        var result: UInt8 = 1, base = a, exp = e
        while exp > 0 {
            if exp & 1 == 1 { result = gfMul(result, base) }
            base = gfMul(base, base)
            exp >>= 1
        }
        return result
    }
    static let sbox: [UInt8] = (0...255).map { i in
        let inv: UInt8 = i == 0 ? 0 : gfPow(UInt8(i), 254)
        var s = inv
        for shift in 1...4 {
            s ^= (inv << UInt8(shift)) | (inv >> UInt8(8 - shift))
        }
        return s ^ 0x63
    }
    static let invSbox: [UInt8] = {
        var inv = [UInt8](repeating: 0, count: 256)
        for (i, v) in sbox.enumerated() { inv[Int(v)] = UInt8(i) }
        return inv
    }()

    static func expandKey(_ key: [UInt8]) -> [[UInt8]] {
        // 15 round key untuk AES-256 (Nk=8, Nr=14)
        var w = key
        let rcon: [UInt8] = [0x01,0x02,0x04,0x08,0x10,0x20,0x40]
        var i = 8
        while w.count < 240 {
            var temp = Array(w[(w.count - 4)..<w.count])
            if i % 8 == 0 {
                temp = [sbox[Int(temp[1])] ^ rcon[i / 8 - 1],
                        sbox[Int(temp[2])], sbox[Int(temp[3])], sbox[Int(temp[0])]]
            } else if i % 8 == 4 {
                temp = temp.map { sbox[Int($0)] }
            }
            for j in 0..<4 { w.append(w[w.count - 32] ^ temp[j]) }
            i += 1
        }
        return stride(from: 0, to: 240, by: 16).map { Array(w[$0..<($0 + 16)]) }
    }

    static func addRoundKey(_ state: inout [UInt8], _ roundKey: [UInt8]) {
        for i in 0..<16 { state[i] ^= roundKey[i] }
    }
    static func shiftRows(_ s: inout [UInt8]) {
        let old = s
        for row in 0..<4 {
            for col in 0..<4 {
                s[col * 4 + row] = old[((col + row) % 4) * 4 + row]
            }
        }
    }
    static func invShiftRows(_ s: inout [UInt8]) {
        let old = s
        for row in 0..<4 {
            for col in 0..<4 {
                s[col * 4 + row] = old[((col - row + 4) % 4) * 4 + row]
            }
        }
    }
    static func mixColumns(_ s: inout [UInt8]) {
        for col in 0..<4 {
            let i = col * 4
            let (a, b, c, d) = (s[i], s[i+1], s[i+2], s[i+3])
            s[i]   = gfMul(a, 2) ^ gfMul(b, 3) ^ c ^ d
            s[i+1] = a ^ gfMul(b, 2) ^ gfMul(c, 3) ^ d
            s[i+2] = a ^ b ^ gfMul(c, 2) ^ gfMul(d, 3)
            s[i+3] = gfMul(a, 3) ^ b ^ c ^ gfMul(d, 2)
        }
    }
    static func invMixColumns(_ s: inout [UInt8]) {
        for col in 0..<4 {
            let i = col * 4
            let (a, b, c, d) = (s[i], s[i+1], s[i+2], s[i+3])
            s[i]   = gfMul(a, 14) ^ gfMul(b, 11) ^ gfMul(c, 13) ^ gfMul(d, 9)
            s[i+1] = gfMul(a, 9) ^ gfMul(b, 14) ^ gfMul(c, 11) ^ gfMul(d, 13)
            s[i+2] = gfMul(a, 13) ^ gfMul(b, 9) ^ gfMul(c, 14) ^ gfMul(d, 11)
            s[i+3] = gfMul(a, 11) ^ gfMul(b, 13) ^ gfMul(c, 9) ^ gfMul(d, 14)
        }
    }

    public static func encryptBlock(key: [UInt8], block: [UInt8]) -> [UInt8] {
        precondition(key.count == 32 && block.count == 16)
        let rk = expandKey(key)
        var s = block
        addRoundKey(&s, rk[0])
        for round in 1..<14 {
            s = s.map { sbox[Int($0)] }
            shiftRows(&s)
            mixColumns(&s)
            addRoundKey(&s, rk[round])
        }
        s = s.map { sbox[Int($0)] }
        shiftRows(&s)
        addRoundKey(&s, rk[14])
        return s
    }
    public static func decryptBlock(key: [UInt8], block: [UInt8]) -> [UInt8] {
        precondition(key.count == 32 && block.count == 16)
        let rk = expandKey(key)
        var s = block
        addRoundKey(&s, rk[14])
        for round in stride(from: 13, through: 1, by: -1) {
            invShiftRows(&s)
            s = s.map { invSbox[Int($0)] }
            addRoundKey(&s, rk[round])
            invMixColumns(&s)
        }
        invShiftRows(&s)
        s = s.map { invSbox[Int($0)] }
        addRoundKey(&s, rk[0])
        return s
    }

    /// AES-CBC dengan padding PKCS7.
    public static func cbcEncrypt(key: [UInt8], iv: [UInt8], plaintext: [UInt8]) -> [UInt8] {
        let pad = 16 - (plaintext.count % 16)
        var data = plaintext + [UInt8](repeating: UInt8(pad), count: pad)
        var previous = iv
        var out: [UInt8] = []
        while !data.isEmpty {
            let block = Array(data.prefix(16))
            data.removeFirst(16)
            let xored = zip(block, previous).map(^)
            let encrypted = encryptBlock(key: key, block: xored)
            out += encrypted
            previous = encrypted
        }
        return out
    }
    public static func cbcDecrypt(key: [UInt8], iv: [UInt8], ciphertext: [UInt8]) -> [UInt8]? {
        guard !ciphertext.isEmpty, ciphertext.count % 16 == 0 else { return nil }
        var previous = iv
        var out: [UInt8] = []
        var data = ciphertext
        while !data.isEmpty {
            let block = Array(data.prefix(16))
            data.removeFirst(16)
            let decrypted = decryptBlock(key: key, block: block)
            out += zip(decrypted, previous).map(^)
            previous = block
        }
        guard let pad = out.last, pad >= 1, pad <= 16, Int(pad) <= out.count else { return nil }
        let padding = out.suffix(Int(pad))
        guard padding.allSatisfy({ $0 == pad }) else { return nil }
        return Array(out.dropLast(Int(pad)))
    }
}
