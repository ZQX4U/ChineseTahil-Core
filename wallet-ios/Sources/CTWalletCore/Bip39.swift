// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation

/// BIP39 (12 kata, entropi 128 bit + checksum 4 bit) dan derivasi
/// BIP32 secp256k1 jalur m/44'/8333'/akun'/0/0 (8333 = coin type
/// khusus ChineseTahil), sama persis dengan Android dan desktop
/// sehingga frasa yang sama menghasilkan alamat yang sama di
/// semua platform. Seed: PBKDF2-HMAC-SHA512(mnemonic NFKD,
/// "mnemonic", 2048, 64 byte).
public enum Bip39 {
    public static let maxAccounts = 20

    public static func generate() -> String {
        fromEntropy(Hash.secureRandomBytes(16))!
    }
    public static func fromEntropy(_ entropy: [UInt8]) -> String? {
        guard entropy.count == 16 else { return nil }
        let hash = Hash.sha256(entropy)
        var bits = ""
        for byte in entropy { bits += String(byte, radix: 2).paddedLeft(8) }
        bits += String(hash[0], radix: 2).paddedLeft(8).prefix(4)
        var words: [String] = []
        for i in 0..<12 {
            let start = bits.index(bits.startIndex, offsetBy: i * 11)
            let end = bits.index(start, offsetBy: 11)
            let idx = Int(bits[start..<end], radix: 2)!
            words.append(Bip39Words.all[idx])
        }
        return words.joined(separator: " ")
    }
    /// Satu normalisasi untuk semua jalur pemulihan: huruf
    /// besar/kecil dan spasi berantakan tidak boleh menghasilkan
    /// alamat berbeda dari frasa yang sama.
    public static func normalize(_ mnemonic: String) -> String {
        mnemonic.lowercased()
            .split(whereSeparator: { $0.isWhitespace })
            .joined(separator: " ")
    }
    public static func valid(_ mnemonic: String) -> Bool {
        let words = normalize(mnemonic).split(separator: " ").map(String.init)
        guard words.count == 12 else { return false }
        var bits = ""
        for word in words {
            guard let idx = Bip39Words.index[word] else { return false }
            bits += String(idx, radix: 2).paddedLeft(11)
        }
        var entropy: [UInt8] = []
        for i in 0..<16 {
            let start = bits.index(bits.startIndex, offsetBy: i * 8)
            let end = bits.index(start, offsetBy: 8)
            entropy.append(UInt8(bits[start..<end], radix: 2)!)
        }
        return fromEntropy(entropy) == words.joined(separator: " ")
    }
    public static func seed(_ mnemonic: String) -> [UInt8] {
        let norm = normalize(mnemonic)
            .decomposedStringWithCompatibilityMapping // NFKD
        return Hash.pbkdf2SHA512(password: Array(norm.utf8),
                                 salt: Array("mnemonic".utf8),
                                 iterations: 2048, keyLength: 64)
    }
    static func ser32(_ i: UInt32) -> [UInt8] {
        [UInt8(i >> 24), UInt8(truncatingIfNeeded: i >> 16),
         UInt8(truncatingIfNeeded: i >> 8), UInt8(truncatingIfNeeded: i)]
    }
    /// Kunci privat akun dari frasa pemulihan; nil bila frasa
    /// tidak valid atau nomor akun di luar rentang 0..<20.
    public static func derivePriv(mnemonic: String, account: Int = 0) -> BigUInt? {
        guard account >= 0, account < maxAccounts, valid(mnemonic) else { return nil }
        let master = Hash.hmacSHA512(key: Array("Bitcoin seed".utf8),
                                     data: seed(mnemonic))
        var priv = BigUInt(bytesBE: Array(master[0..<32]))
        guard Crypto.isValidPriv(priv) else { return nil }
        var chain = Array(master[32..<64])
        let path: [UInt32] = [44 | 0x8000_0000, 8333 | 0x8000_0000,
                              UInt32(account) | 0x8000_0000, 0, 0]
        for index in path {
            let data: [UInt8]
            if index >= 0x8000_0000 {
                data = [0] + priv.bytes32BE + ser32(index)
            } else {
                guard let pub = Crypto.pubHex(priv: priv),
                      let pubBytes = Hash.unhex(pub) else { return nil }
                data = pubBytes + ser32(index)
            }
            let out = Hash.hmacSHA512(key: chain, data: data)
            let il = BigUInt(bytesBE: Array(out[0..<32]))
            guard il < Crypto.n else { return nil }
            let child = (il + priv) % Crypto.n
            guard !child.isZero else { return nil }
            priv = child
            chain = Array(out[32..<64])
        }
        return priv
    }
}

extension String {
    func paddedLeft(_ width: Int) -> String {
        count >= width ? self : String(repeating: "0", count: width - count) + self
    }
}
