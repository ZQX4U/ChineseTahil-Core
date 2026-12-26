// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation

/// Penjaga formulir kirim: parser permintaan pembayaran QR/tempel
/// yang ketat dan deteksi alamat mirip (address poisoning) serta
/// perubahan papan klip (clipboard hijack). Format diterima:
///   CT... | chinesetahil:CT... | chinesetahil:CT...?amount=1.5
/// Parameter lain/dobel, fragmen, persen-encoding, dan skema lain
/// ditolak seluruhnya.
public enum SendGuard {
    public struct Request: Equatable {
        public let address: String
        /// Jumlah diterima penerima (li); nil bila tidak disebut.
        public let amountLi: Int64?
    }
    public static func parse(_ text: String) -> Request? {
        let s = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !s.isEmpty, s.count <= 128 else { return nil }
        for c in s {
            if c <= " " || c == "%" || c == "#" || c == "\"" || c == "<" || c == ">" {
                return nil
            }
        }
        var rest = s
        if rest.hasPrefix("chinesetahil:") {
            rest = String(rest.dropFirst("chinesetahil:".count))
        } else if rest.contains(":") {
            return nil
        }
        var address = rest
        var amountLi: Int64? = nil
        if let q = rest.firstIndex(of: "?") {
            address = String(rest[rest.startIndex..<q])
            let query = String(rest[rest.index(after: q)...])
            guard query.hasPrefix("amount="), !query.contains("&"),
                  !query.contains("?"),
                  let parsed = Amount.parseLi(String(query.dropFirst("amount=".count)))
            else { return nil }
            amountLi = parsed
        }
        guard Crypto.validAddress(address) else { return nil }
        return Request(address: address, amountLi: amountLi)
    }
    public static func paymentURI(address: String, amountLi: Int64?) -> String? {
        guard Crypto.validAddress(address) else { return nil }
        guard let amountLi else { return "chinesetahil:" + address }
        guard amountLi > 0, amountLi <= Amount.maxLi else { return nil }
        return "chinesetahil:\(address)?amount=\(amountLi / 1000)."
            + String(format: "%03d", amountLi % 1000)
    }
    /// Alamat dikelompokkan 4-4 agar mudah diperiksa mata.
    public static func grouped(_ address: String) -> String {
        var out = ""
        for (i, c) in address.enumerated() {
            if i > 0, i % 4 == 0 { out += " " }
            out.append(c)
        }
        return out
    }
    public static func short(_ address: String) -> String {
        guard address.count > 16 else { return address }
        return "\(address.prefix(10))…\(address.suffix(6))"
    }
    /// Awal (6) dan akhir (4) sama tetapi alamat berbeda: pola
    /// penipuan address poisoning.
    public static func looksSimilar(_ a: String, _ b: String) -> Bool {
        guard a != b, a.count >= 12, b.count >= 12 else { return false }
        return a.prefix(6) == b.prefix(6) && a.suffix(4) == b.suffix(4)
    }
    public static func clipboardHijacked(pastedAddress: String,
                                         clipboardNow: String?) -> Bool {
        guard let clipboardNow, let now = parse(clipboardNow) else { return false }
        return now.address != pastedAddress
    }
}

/// Buku alamat kontak (maks 100) dan alamat pantauan watch-only
/// (maks 50). Data publik nama + alamat, disimpan polos.
public struct AddressBookEntry: Equatable, Identifiable {
    public var id: String { address }
    public let name: String
    public let address: String
    public init(name: String, address: String) {
        self.name = name
        self.address = address
    }
}
public enum AddressBook {
    public static let maxContacts = 100
    public static let maxWatch = 50
    public static let maxName = 40

    public static func cleanName(_ name: String) -> String? {
        guard name.count <= 1000 else { return nil }
        let cleaned = name.split(whereSeparator: { $0.isWhitespace })
            .joined(separator: " ")
        guard !cleaned.isEmpty, cleaned.count <= maxName else { return nil }
        return cleaned
    }
    /// Mengembalikan kunci pesan kesalahan, atau nil bila berhasil.
    public static func add(to list: inout [AddressBookEntry], name: String,
                           address: String, max: Int,
                           ownAddress: String? = nil) -> String? {
        guard let cleaned = cleanName(name) else { return "contact_name_required" }
        let addr = address.trimmingCharacters(in: .whitespaces)
        guard Crypto.validAddress(addr) else { return "contact_address_invalid" }
        if let ownAddress, ownAddress == addr { return "watch_own_address" }
        for entry in list {
            if entry.address == addr { return "contact_already" }
            if entry.name.lowercased() == cleaned.lowercased() {
                return "contact_name_taken"
            }
        }
        guard list.count < max else { return "contacts_full" }
        list.append(AddressBookEntry(name: cleaned, address: addr))
        list.sort { $0.name.lowercased() < $1.name.lowercased() }
        return nil
    }
    public static func serialize(_ list: [AddressBookEntry]) -> String {
        list.map { "\($0.name)\t\($0.address)" }.joined(separator: "\n")
    }
    /// Baris rusak dilewati diam-diam agar data korup tidak
    /// membuat wallet gagal dibuka.
    public static func parse(_ stored: String, max: Int) -> [AddressBookEntry] {
        var list: [AddressBookEntry] = []
        for line in stored.split(separator: "\n").prefix(max * 4) {
            guard line.count <= 512 else { continue }
            let fields = line.split(separator: "\t", omittingEmptySubsequences: false)
            guard fields.count == 2 else { continue }
            _ = add(to: &list, name: String(fields[0]),
                    address: String(fields[1]), max: max)
        }
        return list
    }
}
