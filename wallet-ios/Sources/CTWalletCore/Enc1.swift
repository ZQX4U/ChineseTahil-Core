// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation
#if canImport(CryptoKit)
import CryptoKit
#endif

/// Enkripsi P2P opsional "enc1", format persis node C++
/// (chinesetahil-cpp/src/p2p.h): version menawarkan caps enc1 +
/// epk X25519 ephemeral (hex huruf kecil 64); bila peer membalas
/// enc1+epk sah, kunci per arah diturunkan ECDH + HKDF-SHA256
/// (salt = SHA256("CTAHIL" || 0x00 || epkInitiator ||
/// epkResponder), info "CTAHIL enc1 initiator->responder" /
/// "responder->initiator" || 0x00 || kedua epk urutan yang sama)
/// dan semua frame sesudah version adalah
/// {"type":"enc","n":counter,"ct":base64(ciphertext||tag16)}
/// AES-256-GCM, nonce 4 byte nol || counter BE64, AAD
/// "CTAHIL|i2r|"/"CTAHIL|r2i|" || counter BE64, counter wajib
/// berurutan mulai 0. Peer lama tanpa enc1/epk sah jatuh ke teks
/// biasa persis perilaku lama. Enkripsi oportunistik tanpa
/// identitas node: melindungi dari penyadap pasif, bukan MITM
/// aktif yang mengganti epk. Kriptografi standar CryptoKit
/// (Curve25519/HKDF/AES-GCM), bukan algoritma buatan sendiri.
///
/// Di Linux CryptoKit tidak ada, jadi `generate()` mengembalikan
/// nil dan wallet memakai teks biasa; jalur terenkripsi hanya
/// aktif di iOS/macOS dan wajib dibuktikan build Xcode/simulator.
public enum Enc1 {
    public static let magic = "CTAHIL"
    public static let maxMessageBytes = 10 * 1024 * 1024

    /// epk peer sah hanya bila caps memuat "enc1" dan epk hex
    /// huruf kecil persis 64; selain itu nil (teks biasa).
    public static func peerEpk(version: JSONValue) -> [UInt8]? {
        guard let caps = version.field("caps")?.arrayValue,
              caps.contains(where: { $0.stringValue == "enc1" }),
              let epk = version.field("epk")?.stringValue,
              epk.count == 64,
              epk.allSatisfy({ ("0"..."9").contains($0)
                               || ("a"..."f").contains($0) }),
              let bytes = Hash.unhex(epk), bytes.count == 32
        else { return nil }
        return bytes
    }

    /// Kunci ephemeral X25519 satu koneksi.
    public final class Ephemeral {
        public let publicKey: [UInt8]  // 32 byte mentah
        #if canImport(CryptoKit)
        private let privateKey: Curve25519.KeyAgreement.PrivateKey
        private init(privateKey: Curve25519.KeyAgreement.PrivateKey) {
            self.privateKey = privateKey
            self.publicKey = [UInt8](privateKey.publicKey.rawRepresentation)
        }
        #else
        private init() { self.publicKey = [] }
        #endif

        public var publicKeyHex: String { Hash.hex(publicKey) }

        public static func generate() -> Ephemeral? {
            #if canImport(CryptoKit)
            return Ephemeral(
                privateKey: Curve25519.KeyAgreement.PrivateKey())
            #else
            return nil
            #endif
        }

        /// Turunkan sesi; nil bila epk rusak/orde rendah sehingga
        /// pemanggil jatuh ke teks biasa sebelum mode disepakati.
        public func derive(peerEpk: [UInt8],
                           initiator: Bool) -> Session? {
            #if canImport(CryptoKit)
            guard peerEpk.count == 32, publicKey.count == 32,
                  let peer = try? Curve25519.KeyAgreement.PublicKey(
                      rawRepresentation: Data(peerEpk)),
                  let shared = try? privateKey
                      .sharedSecretFromKeyAgreement(with: peer)
            else { return nil }
            let sharedBytes = shared.withUnsafeBytes { [UInt8]($0) }
            guard sharedBytes.count == 32,
                  sharedBytes.contains(where: { $0 != 0 })
            else { return nil }  // titik orde rendah
            let initEpk = initiator ? publicKey : peerEpk
            let respEpk = initiator ? peerEpk : publicKey
            let salt = Hash.sha256(Array(magic.utf8) + [0]
                                   + initEpk + respEpk)
            func key(_ direction: String) -> SymmetricKey {
                let info = Array("\(magic) enc1 \(direction)".utf8)
                    + [0] + initEpk + respEpk
                return HKDF<SHA256>.deriveKey(
                    inputKeyMaterial: SymmetricKey(data: sharedBytes),
                    salt: Data(salt), info: Data(info),
                    outputByteCount: 32)
            }
            let kI2R = key("initiator->responder")
            let kR2I = key("responder->initiator")
            return Session(sendKey: initiator ? kI2R : kR2I,
                           recvKey: initiator ? kR2I : kI2R,
                           initiator: initiator)
            #else
            return nil
            #endif
        }
    }

    /// Sesi terenkripsi satu koneksi, counter per arah mulai 0.
    public final class Session {
        private let initiator: Bool
        private var sendCtr: UInt64 = 0
        private var recvCtr: UInt64 = 0
        #if canImport(CryptoKit)
        private let sendKey: SymmetricKey
        private let recvKey: SymmetricKey
        init(sendKey: SymmetricKey, recvKey: SymmetricKey,
             initiator: Bool) {
            self.sendKey = sendKey
            self.recvKey = recvKey
            self.initiator = initiator
        }
        #else
        init(initiator: Bool) { self.initiator = initiator }
        #endif

        private func nonce(_ ctr: UInt64) -> [UInt8] {
            [0, 0, 0, 0] + (0..<8).map {
                UInt8(truncatingIfNeeded: ctr >> UInt64(56 - 8 * $0))
            }
        }
        private func aad(initiatorToResponder: Bool,
                         ctr: UInt64) -> [UInt8] {
            Array("\(magic)\(initiatorToResponder ? "|i2r|" : "|r2i|")"
                .utf8) + (0..<8).map {
                    UInt8(truncatingIfNeeded: ctr >> UInt64(56 - 8 * $0))
                }
        }

        /// Enkripsi satu pesan JSON lama menjadi frame enc.
        public func encryptFrame(_ plaintext: String) -> String? {
            #if canImport(CryptoKit)
            let pt = Array(plaintext.utf8)
            guard pt.count <= Self.maxMessageBytes,
                  let nonce = try? AES.GCM.Nonce(data: Data(nonce(sendCtr))),
                  let sealed = try? AES.GCM.seal(
                      Data(pt), using: sendKey, nonce: nonce,
                      authenticating: Data(aad(
                          initiatorToResponder: initiator, ctr: sendCtr)))
            else { return nil }
            let ctTag = [UInt8](sealed.ciphertext) + [UInt8](sealed.tag)
            let frame = "{\"type\":\"enc\",\"n\":\(sendCtr),\"ct\":\""
                + Data(ctTag).base64EncodedString() + "\"}"
            guard frame.utf8.count <= Self.maxMessageBytes else {
                return nil
            }
            sendCtr += 1
            return frame
            #else
            return nil
            #endif
        }

        /// Dekripsi frame enc peer; nil untuk counter salah/replay/
        /// lompat, tag rusak, base64 tidak kanonik, field ekstra,
        /// atau frame teks biasa sesudah enc1 disepakati.
        public func decryptFrame(_ frame: JSONValue) -> String? {
            #if canImport(CryptoKit)
            guard frame.objectKeys == ["type", "n", "ct"],
                  frame.field("type")?.stringValue == "enc",
                  let n = frame.field("n")?.intValue,
                  n >= 0, UInt64(n) == recvCtr,
                  let ct = frame.field("ct")?.stringValue,
                  ct.count % 4 == 0,
                  let ctTagData = Data(base64Encoded: ct),
                  ctTagData.base64EncodedString() == ct
            else { return nil }
            let ctTag = [UInt8](ctTagData)
            guard ctTag.count >= 16,
                  ctTag.count - 16 <= Self.maxMessageBytes,
                  let nonce = try? AES.GCM.Nonce(data: Data(nonce(recvCtr))),
                  let box = try? AES.GCM.SealedBox(
                      nonce: nonce,
                      ciphertext: Data(ctTag.dropLast(16)),
                      tag: Data(ctTag.suffix(16))),
                  let pt = try? AES.GCM.open(
                      box, using: recvKey,
                      authenticating: Data(aad(
                          initiatorToResponder: !initiator, ctr: recvCtr)))
            else { return nil }
            recvCtr += 1
            return String(bytes: [UInt8](pt), encoding: .utf8)
            #else
            return nil
            #endif
        }
    }
}
