// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation

/// Bilangan bulat tak bertanda berukuran arbitrer (limb 32-bit,
/// little-endian). Hanya operasi yang dibutuhkan secp256k1 dan
/// Base58; tanpa dependensi eksternal agar inti wallet dapat
/// dites di macOS/Linux dan diaudit apa adanya.
public struct BigUInt: Equatable, Comparable, CustomStringConvertible {
    public private(set) var limbs: [UInt32] // ternormalisasi, tanpa nol di ujung

    public init() { limbs = [] }
    public init(_ value: UInt64) {
        if value == 0 { limbs = [] }
        else if value <= UInt64(UInt32.max) { limbs = [UInt32(value)] }
        else { limbs = [UInt32(truncatingIfNeeded: value), UInt32(value >> 32)] }
    }
    public init(limbs raw: [UInt32]) {
        var l = raw
        while let last = l.last, last == 0 { l.removeLast() }
        limbs = l
    }
    /// Byte big-endian (format kunci/hash).
    public init(bytesBE bytes: [UInt8]) {
        var l: [UInt32] = []
        var i = bytes.count
        while i > 0 {
            var limb: UInt32 = 0
            let start = max(0, i - 4)
            for j in start..<i { limb = (limb << 8) | UInt32(bytes[j]) }
            l.append(limb)
            i = start
        }
        self.init(limbs: l)
    }
    public init?(hex: String) {
        let s = hex.lowercased()
        guard !s.isEmpty, s.count % 2 == 0,
              s.allSatisfy({ $0.isHexDigit }) else { return nil }
        var bytes: [UInt8] = []
        var idx = s.startIndex
        while idx < s.endIndex {
            let next = s.index(idx, offsetBy: 2)
            guard let b = UInt8(s[idx..<next], radix: 16) else { return nil }
            bytes.append(b)
            idx = next
        }
        self.init(bytesBE: bytes)
    }

    public var isZero: Bool { limbs.isEmpty }
    public var isOdd: Bool { (limbs.first ?? 0) & 1 == 1 }
    public var bitLength: Int {
        guard let top = limbs.last else { return 0 }
        return (limbs.count - 1) * 32 + (32 - top.leadingZeroBitCount)
    }
    public func testBit(_ i: Int) -> Bool {
        let limb = i / 32
        guard limb < limbs.count else { return false }
        return (limbs[limb] >> UInt32(i % 32)) & 1 == 1
    }
    public var description: String { hexString }
    public var hexString: String {
        if isZero { return "0" }
        var out = String(limbs.last!, radix: 16)
        for limb in limbs.dropLast().reversed() {
            out += String(format: "%08x", limb)
        }
        return out
    }
    /// Tepat 32 byte big-endian; nilai harus < 2^256.
    public var bytes32BE: [UInt8] {
        var out = [UInt8](repeating: 0, count: 32)
        for (i, limb) in limbs.enumerated() where i < 8 {
            for j in 0..<4 {
                out[31 - i * 4 - j] = UInt8(truncatingIfNeeded: limb >> UInt32(j * 8))
            }
        }
        return out
    }
    public var hex64: String { bytes32BE.map { String(format: "%02x", $0) }.joined() }
    public var uint64Value: UInt64? {
        guard limbs.count <= 2 else { return nil }
        var v: UInt64 = 0
        for limb in limbs.reversed() { v = (v << 32) | UInt64(limb) }
        return v
    }

    public static func < (a: BigUInt, b: BigUInt) -> Bool {
        if a.limbs.count != b.limbs.count { return a.limbs.count < b.limbs.count }
        for i in stride(from: a.limbs.count - 1, through: 0, by: -1) {
            if a.limbs[i] != b.limbs[i] { return a.limbs[i] < b.limbs[i] }
        }
        return false
    }

    public static func + (a: BigUInt, b: BigUInt) -> BigUInt {
        var out: [UInt32] = []
        var carry: UInt64 = 0
        for i in 0..<max(a.limbs.count, b.limbs.count) {
            let av = i < a.limbs.count ? UInt64(a.limbs[i]) : 0
            let bv = i < b.limbs.count ? UInt64(b.limbs[i]) : 0
            let sum = av + bv + carry
            out.append(UInt32(truncatingIfNeeded: sum))
            carry = sum >> 32
        }
        if carry > 0 { out.append(UInt32(carry)) }
        return BigUInt(limbs: out)
    }
    /// Prasyarat a >= b.
    public static func - (a: BigUInt, b: BigUInt) -> BigUInt {
        precondition(a >= b, "BigUInt negatif")
        var out: [UInt32] = []
        var borrow: Int64 = 0
        for i in 0..<a.limbs.count {
            let bv = i < b.limbs.count ? Int64(b.limbs[i]) : 0
            var diff = Int64(a.limbs[i]) - bv - borrow
            if diff < 0 { diff += 1 << 32; borrow = 1 } else { borrow = 0 }
            out.append(UInt32(diff))
        }
        return BigUInt(limbs: out)
    }
    public static func * (a: BigUInt, b: BigUInt) -> BigUInt {
        if a.isZero || b.isZero { return BigUInt() }
        var out = [UInt32](repeating: 0, count: a.limbs.count + b.limbs.count)
        for i in 0..<a.limbs.count {
            var carry: UInt64 = 0
            for j in 0..<b.limbs.count {
                let idx = i + j
                let cur = UInt64(out[idx]) + UInt64(a.limbs[i]) * UInt64(b.limbs[j]) + carry
                out[idx] = UInt32(truncatingIfNeeded: cur)
                carry = cur >> 32
            }
            var idx = i + b.limbs.count
            while carry > 0 {
                let cur = UInt64(out[idx]) + carry
                out[idx] = UInt32(truncatingIfNeeded: cur)
                carry = cur >> 32
                idx += 1
            }
        }
        return BigUInt(limbs: out)
    }
    public func shiftedLeft(bits: Int) -> BigUInt {
        if isZero || bits == 0 { return self }
        let limbShift = bits / 32, bitShift = bits % 32
        var out = [UInt32](repeating: 0, count: limbShift)
        var carry: UInt32 = 0
        for limb in limbs {
            out.append((limb << UInt32(bitShift)) | carry)
            carry = bitShift == 0 ? 0 : limb >> UInt32(32 - bitShift)
        }
        if carry > 0 { out.append(carry) }
        return BigUInt(limbs: out)
    }
    public func shiftedRight(bits: Int) -> BigUInt {
        let limbShift = bits / 32, bitShift = bits % 32
        guard limbShift < limbs.count else { return BigUInt() }
        var out: [UInt32] = []
        for i in limbShift..<limbs.count {
            var v = limbs[i] >> UInt32(bitShift)
            if bitShift > 0, i + 1 < limbs.count {
                v |= limbs[i + 1] << UInt32(32 - bitShift)
            }
            out.append(v)
        }
        return BigUInt(limbs: out)
    }
    /// Pembagian biner geser-kurang: cukup cepat untuk 256-bit dan
    /// jauh lebih mudah diaudit daripada Knuth Algorithm D.
    public func divmod(_ divisor: BigUInt) -> (quotient: BigUInt, remainder: BigUInt) {
        precondition(!divisor.isZero, "pembagian nol")
        if self < divisor { return (BigUInt(), self) }
        var quotient = BigUInt()
        var remainder = self
        var shift = bitLength - divisor.bitLength
        var d = divisor.shiftedLeft(bits: shift)
        while shift >= 0 {
            if remainder >= d {
                remainder = remainder - d
                quotient = quotient + BigUInt(1).shiftedLeft(bits: shift)
            }
            d = d.shiftedRight(bits: 1)
            shift -= 1
        }
        return (quotient, remainder)
    }
    public static func / (a: BigUInt, b: BigUInt) -> BigUInt { a.divmod(b).quotient }
    public static func % (a: BigUInt, b: BigUInt) -> BigUInt { a.divmod(b).remainder }

    public func modPow(exponent: BigUInt, modulus: BigUInt) -> BigUInt {
        if modulus == BigUInt(1) { return BigUInt() }
        var result = BigUInt(1)
        var base = self % modulus
        var e = exponent
        while !e.isZero {
            if e.isOdd { result = (result * base) % modulus }
            e = e.shiftedRight(bits: 1)
            if !e.isZero { base = (base * base) % modulus }
        }
        return result
    }
    /// Invers modular via Euclid diperluas; nil bila tidak koprima.
    public func modInverse(modulus m: BigUInt) -> BigUInt? {
        var oldR = self % m, r = m
        var oldS = SignedBig(1), s = SignedBig(0)
        while !r.isZero {
            let q = oldR / r
            (oldR, r) = (r, oldR - q * r)
            (oldS, s) = (s, oldS - SignedBig(magnitude: q) * s)
        }
        guard oldR == BigUInt(1) else { return nil }
        if oldS.negative { return m - (oldS.magnitude % m) }
        return oldS.magnitude % m
    }
}

struct SignedBig {
    var negative: Bool
    var magnitude: BigUInt
    init(_ v: Int) { negative = v < 0; magnitude = BigUInt(UInt64(abs(v))) }
    init(magnitude: BigUInt, negative: Bool = false) {
        self.magnitude = magnitude
        self.negative = negative && !magnitude.isZero
    }
    static func - (a: SignedBig, b: SignedBig) -> SignedBig {
        if a.negative == b.negative {
            if a.magnitude >= b.magnitude {
                return SignedBig(magnitude: a.magnitude - b.magnitude, negative: a.negative)
            }
            return SignedBig(magnitude: b.magnitude - a.magnitude, negative: !a.negative)
        }
        return SignedBig(magnitude: a.magnitude + b.magnitude, negative: a.negative)
    }
    static func * (a: SignedBig, b: SignedBig) -> SignedBig {
        SignedBig(magnitude: a.magnitude * b.magnitude,
                  negative: a.negative != b.negative)
    }
}
