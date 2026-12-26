// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation

/// Enkripsi rahasia wallet (frasa pemulihan) dengan kata sandi.
/// Format v2 sama persis dengan Android: AES-256/CBC/PKCS7 +
/// HMAC-SHA256 encrypt-then-MAC, kunci enc/mac terpisah dari
/// PBKDF2-HMAC-SHA256 210.000 iterasi, salt 32 byte, IV 16 byte.
/// Format lama 4 bagian Android tetap dapat dibuka. Blob hasil
/// utak-atik dibatasi sebelum derivasi (cap iterasi anti-DoS).
public enum Vault {
    public static let iterations = 210_000
    public static let minPassword = 8
    public static let maxPassword = 128

    /// null bila kata sandi diterima; kunci pesan I18n bila ditolak.
    public static func passwordError(_ pw: String, confirm: String? = nil) -> String? {
        if pw.count < minPassword { return "password_too_short" }
        if pw.count > maxPassword { return "password_too_long" }
        if pw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return "password_spaces_only"
        }
        if pw.allSatisfy({ $0.isNumber && $0.isASCII }) { return "password_digits_only" }
        if let confirm, confirm != pw { return "password_mismatch" }
        return nil
    }
    public static func strengthScore(_ pw: String) -> Int {
        var score = 0
        if pw.count >= 8 { score += 1 }
        if pw.count >= 12 { score += 1 }
        if pw.count >= 16 { score += 1 }
        if pw.contains(where: { $0.isLowercase }) && pw.contains(where: { $0.isUppercase }) { score += 1 }
        if pw.contains(where: { $0.isNumber }) { score += 1 }
        if pw.contains(where: { !$0.isLetter && !$0.isNumber && !$0.isWhitespace }) { score += 1 }
        if pw.contains(" ") { score += 1 }
        return score
    }

    static func derive(secret: String, salt: [UInt8], iterations: Int) -> [UInt8] {
        Hash.pbkdf2SHA256(password: Array(secret.utf8), salt: salt,
                          iterations: iterations, keyLength: 32)
    }
    static func b64(_ data: [UInt8]) -> String { Data(data).base64EncodedString() }
    static func unb64(_ s: String) -> [UInt8]? {
        guard s.count % 4 == 0, let data = Data(base64Encoded: s),
              data.base64EncodedString() == s else { return nil } // kanonik saja
        return [UInt8](data)
    }

    public static func encrypt(secret: String, plaintext: String) -> String {
        let salt = Hash.secureRandomBytes(32)
        let iv = Hash.secureRandomBytes(16)
        let encKey = derive(secret: secret, salt: salt + Array("enc".utf8),
                            iterations: iterations)
        let macKey = derive(secret: secret, salt: salt + Array("mac".utf8),
                            iterations: iterations)
        let ct = AES256.cbcEncrypt(key: encKey, iv: iv,
                                   plaintext: Array(plaintext.utf8))
        let head = Array("v2:\(iterations):".utf8)
        let tag = Hash.hmacSHA256(key: macKey, data: head + salt + iv + ct)
        return "v2:\(iterations):\(b64(salt)):\(b64(iv)):\(b64(ct)):\(b64(tag))"
    }

    /// null bila kata sandi salah / data rusak; tidak melempar ke UI.
    public static func decrypt(secret: String, stored: String) -> String? {
        let parts = stored.split(separator: ":", omittingEmptySubsequences: false)
            .map(String.init)
        if parts.count == 6, parts[0] == "v2" {
            guard let iter = Int(parts[1]), parts[1] == String(iter),
                  iter >= 10_000, iter <= 250_000,
                  let salt = unb64(parts[2]), let iv = unb64(parts[3]),
                  let ct = unb64(parts[4]), let tag = unb64(parts[5]),
                  salt.count == 32, iv.count == 16, tag.count == 32,
                  !ct.isEmpty, ct.count % 16 == 0, ct.count <= 4096
            else { return nil }
            let macKey = derive(secret: secret, salt: salt + Array("mac".utf8),
                                iterations: iter)
            let head = Array("v2:\(iter):".utf8)
            let expect = Hash.hmacSHA256(key: macKey, data: head + salt + iv + ct)
            guard Hash.constantTimeEqual(tag, expect) else { return nil }
            let encKey = derive(secret: secret, salt: salt + Array("enc".utf8),
                                iterations: iter)
            guard let plain = AES256.cbcDecrypt(key: encKey, iv: iv, ciphertext: ct)
            else { return nil }
            return String(bytes: plain, encoding: .utf8)
        }
        // Format lama Android (4 bagian, XOR stream + tag SHA256).
        guard parts.count == 4,
              let salt = unb64(parts[0]), let iv = unb64(parts[1]),
              let ct = unb64(parts[2]), let tag = unb64(parts[3]),
              salt.count == 16, iv.count == 16, tag.count == 32,
              !ct.isEmpty, ct.count <= 4096 else { return nil }
        let key = derive(secret: secret, salt: salt, iterations: 20_000)
        let expect = Hash.sha256(Array((Hash.hex(key) + Hash.hex(ct)).utf8))
        guard Hash.constantTimeEqual(tag, expect) else { return nil }
        return String(bytes: xorStream(key: key, iv: iv, data: ct), encoding: .utf8)
    }
    static func xorStream(key: [UInt8], iv: [UInt8], data: [UInt8]) -> [UInt8] {
        var out: [UInt8] = []
        var counter: UInt8 = 0
        while out.count < data.count {
            let ks = Hash.sha256(key + iv + [0, 0, 0, counter])
            counter &+= 1
            for byte in ks where out.count < data.count {
                out.append(data[out.count] ^ byte)
            }
        }
        return out
    }
    /// Ganti kata sandi: dekripsi lama, enkripsi ulang, buktikan
    /// hasil bisa dibuka kata sandi baru sebelum data ditimpa.
    public static func reencrypt(oldSecret: String, newSecret: String,
                                 stored: String) -> String? {
        guard let plain = decrypt(secret: oldSecret, stored: stored) else { return nil }
        let fresh = encrypt(secret: newSecret, plaintext: plain)
        guard decrypt(secret: newSecret, stored: fresh) == plain else { return nil }
        return fresh
    }
}
