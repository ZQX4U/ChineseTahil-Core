// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation

/// Nilai JSON hasil parser ketat: hanya objek/array/string/
/// integer/true/false/null. Duplicate key, angka non-bulat, dan
/// sisa sampah sesudah objek ditolak, sama seperti node dan
/// P2pClient Android. Dipakai untuk pesan P2P dan API node agar
/// peer jahat tidak menyelundupkan field kedua yang berbeda.
public enum JSONValue: Equatable {
    case null
    case bool(Bool)
    case int(Int64)
    case string(String)
    case array([JSONValue])
    case object([(String, JSONValue)])

    public static func == (a: JSONValue, b: JSONValue) -> Bool {
        switch (a, b) {
        case (.null, .null): return true
        case (.bool(let x), .bool(let y)): return x == y
        case (.int(let x), .int(let y)): return x == y
        case (.string(let x), .string(let y)): return x == y
        case (.array(let x), .array(let y)): return x == y
        case (.object(let x), .object(let y)):
            return x.count == y.count
                && zip(x, y).allSatisfy { $0.0 == $1.0 && $0.1 == $1.1 }
        default: return false
        }
    }
    public func field(_ key: String) -> JSONValue? {
        guard case .object(let fields) = self else { return nil }
        return fields.first(where: { $0.0 == key })?.1
    }
    public var intValue: Int64? {
        guard case .int(let n) = self else { return nil }
        return n
    }
    public var stringValue: String? {
        guard case .string(let s) = self else { return nil }
        return s
    }
    public var arrayValue: [JSONValue]? {
        guard case .array(let a) = self else { return nil }
        return a
    }
    public var objectKeys: Set<String>? {
        guard case .object(let fields) = self else { return nil }
        return Set(fields.map { $0.0 })
    }
}

public enum StrictJSON {
    public enum ParseError: Error { case invalid }

    public static func parse(_ bytes: [UInt8]) throws -> JSONValue {
        var parser = Parser(bytes: bytes)
        let value = try parser.value(depth: 0)
        parser.skipWhitespace()
        guard parser.pos == bytes.count else { throw ParseError.invalid }
        return value
    }
    public static func parse(_ text: String) throws -> JSONValue {
        try parse(Array(text.utf8))
    }
    /// Escape string untuk JSON keluar (pesan P2P / POST /tx).
    public static func escape(_ s: String) -> String {
        var out = ""
        for scalar in s.unicodeScalars {
            switch scalar {
            case "\"": out += "\\\""
            case "\\": out += "\\\\"
            case "\n": out += "\\n"
            case "\r": out += "\\r"
            case "\t": out += "\\t"
            default:
                if scalar.value < 0x20 {
                    out += String(format: "\\u%04x", scalar.value)
                } else {
                    out.unicodeScalars.append(scalar)
                }
            }
        }
        return out
    }

    struct Parser {
        let bytes: [UInt8]
        var pos = 0
        var nodes = 0
        static let maxNodes = 2_000_000

        mutating func skipWhitespace() {
            while pos < bytes.count,
                  bytes[pos] == 0x20 || bytes[pos] == 0x09
                    || bytes[pos] == 0x0d || bytes[pos] == 0x0a {
                pos += 1
            }
        }
        mutating func peek() throws -> UInt8 {
            skipWhitespace()
            guard pos < bytes.count else { throw ParseError.invalid }
            return bytes[pos]
        }
        mutating func value(depth: Int) throws -> JSONValue {
            guard depth <= 64 else { throw ParseError.invalid }
            nodes += 1
            guard nodes <= Self.maxNodes else { throw ParseError.invalid }
            switch try peek() {
            case 0x7b: return try object(depth: depth)   // {
            case 0x5b: return try array(depth: depth)    // [
            case 0x22: return .string(try string())      // "
            case 0x74: try literal("true"); return .bool(true)
            case 0x66: try literal("false"); return .bool(false)
            case 0x6e: try literal("null"); return .null
            default: return try number()
            }
        }
        mutating func literal(_ lit: String) throws {
            let expected = Array(lit.utf8)
            guard pos + expected.count <= bytes.count,
                  Array(bytes[pos..<(pos + expected.count)]) == expected
            else { throw ParseError.invalid }
            pos += expected.count
        }
        mutating func object(depth: Int) throws -> JSONValue {
            pos += 1
            var fields: [(String, JSONValue)] = []
            var seen = Set<String>()
            if try peek() == 0x7d { pos += 1; return .object(fields) }
            while true {
                guard try peek() == 0x22 else { throw ParseError.invalid }
                let key = try string()
                guard seen.insert(key).inserted else { throw ParseError.invalid }
                guard try peek() == 0x3a else { throw ParseError.invalid }
                pos += 1
                fields.append((key, try value(depth: depth + 1)))
                let next = try peek()
                if next == 0x2c { pos += 1; continue }
                if next == 0x7d { pos += 1; return .object(fields) }
                throw ParseError.invalid
            }
        }
        mutating func array(depth: Int) throws -> JSONValue {
            pos += 1
            var items: [JSONValue] = []
            if try peek() == 0x5d { pos += 1; return .array(items) }
            while true {
                items.append(try value(depth: depth + 1))
                let next = try peek()
                if next == 0x2c { pos += 1; continue }
                if next == 0x5d { pos += 1; return .array(items) }
                throw ParseError.invalid
            }
        }
        mutating func string() throws -> String {
            // bytes[pos] == '"'
            pos += 1
            var out: [UInt8] = []
            while pos < bytes.count {
                let byte = bytes[pos]
                pos += 1
                if byte == 0x22 {
                    guard let s = String(bytes: out, encoding: .utf8)
                    else { throw ParseError.invalid }
                    return s
                }
                if byte < 0x20 { throw ParseError.invalid }
                if byte == 0x5c { // backslash
                    guard pos < bytes.count else { throw ParseError.invalid }
                    let esc = bytes[pos]
                    pos += 1
                    switch esc {
                    case 0x22: out.append(0x22)
                    case 0x5c: out.append(0x5c)
                    case 0x2f: out.append(0x2f)
                    case 0x62: out.append(0x08)
                    case 0x66: out.append(0x0c)
                    case 0x6e: out.append(0x0a)
                    case 0x72: out.append(0x0d)
                    case 0x74: out.append(0x09)
                    case 0x75: // \uXXXX (+ pasangan surrogate)
                        let cp = try hex4()
                        var scalarValue = cp
                        if (0xd800...0xdbff).contains(cp) {
                            guard pos + 1 < bytes.count,
                                  bytes[pos] == 0x5c, bytes[pos + 1] == 0x75
                            else { throw ParseError.invalid }
                            pos += 2
                            let low = try hex4()
                            guard (0xdc00...0xdfff).contains(low)
                            else { throw ParseError.invalid }
                            scalarValue = 0x10000 + ((cp - 0xd800) << 10) + (low - 0xdc00)
                        } else if (0xdc00...0xdfff).contains(cp) {
                            throw ParseError.invalid
                        }
                        guard let scalar = UnicodeScalar(scalarValue) else {
                            throw ParseError.invalid
                        }
                        out += Array(String(scalar).utf8)
                    default: throw ParseError.invalid
                    }
                } else {
                    out.append(byte)
                }
            }
            throw ParseError.invalid
        }
        mutating func hex4() throws -> UInt32 {
            guard pos + 4 <= bytes.count else { throw ParseError.invalid }
            var value: UInt32 = 0
            for i in 0..<4 {
                let c = bytes[pos + i]
                value <<= 4
                switch c {
                case 0x30...0x39: value |= UInt32(c - 0x30)
                case 0x61...0x66: value |= UInt32(c - 0x61 + 10)
                case 0x41...0x46: value |= UInt32(c - 0x41 + 10)
                default: throw ParseError.invalid
                }
            }
            pos += 4
            return value
        }
        mutating func number() throws -> JSONValue {
            // Integer saja: pecahan/eksponen ditolak, tidak dipotong.
            let start = pos
            if pos < bytes.count, bytes[pos] == 0x2d { pos += 1 }
            guard pos < bytes.count, (0x30...0x39).contains(bytes[pos])
            else { throw ParseError.invalid }
            if bytes[pos] == 0x30 {
                pos += 1
            } else {
                while pos < bytes.count, (0x30...0x39).contains(bytes[pos]) { pos += 1 }
            }
            if pos < bytes.count,
               bytes[pos] == 0x2e || bytes[pos] == 0x65 || bytes[pos] == 0x45 {
                throw ParseError.invalid
            }
            guard let text = String(bytes: Array(bytes[start..<pos]), encoding: .utf8),
                  let value = Int64(text) else { throw ParseError.invalid }
            return .int(value)
        }
    }
}
