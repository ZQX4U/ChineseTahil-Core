// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation

/// Jumlah dan biaya transaksi, sama persis dengan Android/desktop.
/// 1 CT = 1000 li; suplai maksimum 1.000.000 CT. Pemisah desimal
/// '.' dan ',' berarti sama di ketiga bahasa, pemisah ribuan
/// ditolak, sehingga jumlah tidak berubah karena bahasa diganti.
/// Fee minimum konsensus 1 li; pengirim membayar jumlah + fee,
/// penerima menerima jumlah utuh, fee masuk penambang lewat
/// coinbase (imbalan + total fee, matang 100 blok).
public enum Amount {
    public static let maxLi: Int64 = 1_000_000_000

    /// Jumlah dalam li, atau nil bila masukan tidak valid.
    public static func parseLi(_ text: String) -> Int64? {
        let s = text.trimmingCharacters(in: .whitespaces)
        guard !s.isEmpty, s.count <= 16 else { return nil }
        var sep: String.Index? = nil
        for idx in s.indices {
            let c = s[idx]
            if c.isNumber && c.isASCII { continue }
            if (c == "." || c == ",") && sep == nil { sep = idx; continue }
            return nil
        }
        let whole = sep.map { String(s[s.startIndex..<$0]) } ?? s
        let frac = sep.map { String(s[s.index(after: $0)...]) } ?? ""
        guard !(whole.isEmpty && frac.isEmpty), frac.count <= 3,
              whole.count <= 7 else { return nil }
        let w = whole.isEmpty ? Int64(0) : Int64(whole)
        let f = frac.isEmpty ? Int64(0)
            : Int64((frac + "000").prefix(3))
        guard let w, let f else { return nil }
        let li = w * 1000 + f
        guard li > 0, li <= maxLi else { return nil }
        return li
    }
    /// Tampilan CT dengan tepat 3 desimal, mis. 1500 li -> "1.500".
    public static func formatCT(_ li: Int64) -> String {
        let sign = li < 0 ? "-" : ""
        let v = abs(li)
        return "\(sign)\(v / 1000).\(String(format: "%03d", v % 1000))"
    }
    /// Tampilan CT ringkas untuk saldo besar (pemisah ribuan titik,
    /// desimal dibuang bila bulat), mis. 1234567 -> "1.234,567".
    public static func formatCTGrouped(_ li: Int64) -> String {
        let sign = li < 0 ? "-" : ""
        let v = abs(li)
        var whole = String(v / 1000)
        var grouped = ""
        while whole.count > 3 {
            grouped = "." + whole.suffix(3) + grouped
            whole = String(whole.dropLast(3))
        }
        grouped = whole + grouped
        let frac = v % 1000
        if frac == 0 { return sign + grouped }
        var fracText = String(format: "%03d", frac)
        while fracText.hasSuffix("0") { fracText.removeLast() }
        return "\(sign)\(grouped),\(fracText)"
    }
}

public enum Fee {
    public static let minFeeLi: Int64 = 1
    public static func recommendedFeeLi(mempoolSize: Int) -> Int64 {
        if mempoolSize >= 600 { return 10 }
        if mempoolSize >= 300 { return 5 }
        if mempoolSize >= 100 { return 2 }
        return minFeeLi
    }
    public static func validFee(_ feeLi: Int64) -> Bool {
        feeLi >= minFeeLi && feeLi <= Amount.maxLi
    }
    public static func totalDebitLi(amountLi: Int64, feeLi: Int64) -> Int64? {
        guard amountLi > 0, amountLi <= Amount.maxLi, validFee(feeLi) else { return nil }
        return amountLi + feeLi
    }
    public static func canAfford(matureLi: Int64, amountLi: Int64, feeLi: Int64) -> Bool {
        guard let total = totalDebitLi(amountLi: amountLi, feeLi: feeLi) else { return false }
        return matureLi >= total
    }
    public static func maxAmountLi(matureLi: Int64, feeLi: Int64) -> Int64 {
        guard validFee(feeLi), matureLi > feeLi else { return 0 }
        return matureLi - feeLi
    }
    /// JSON kanonik transaksi (kunci terurut abjad, tanpa spasi),
    /// persis canonical() node. txid = SHA256d bentuk ini.
    public static func canonicalTx(sender: String, recipient: String,
                                   amountLi: Int64, feeLi: Int64,
                                   nonce: Int64, pubkey: String) -> String {
        "{\"amount\":\(amountLi),\"fee\":\(feeLi),\"nonce\":\(nonce),"
            + "\"pubkey\":\"\(pubkey)\",\"recipient\":\"\(recipient)\","
            + "\"sender\":\"\(sender)\"}"
    }
    public static func txDigest(sender: String, recipient: String,
                                amountLi: Int64, feeLi: Int64,
                                nonce: Int64, pubkey: String) -> [UInt8] {
        Hash.sha256d(Array(canonicalTx(sender: sender, recipient: recipient,
                                       amountLi: amountLi, feeLi: feeLi,
                                       nonce: nonce, pubkey: pubkey).utf8))
    }
    public static func txid(sender: String, recipient: String,
                            amountLi: Int64, feeLi: Int64,
                            nonce: Int64, pubkey: String) -> String {
        Hash.hex(txDigest(sender: sender, recipient: recipient,
                          amountLi: amountLi, feeLi: feeLi,
                          nonce: nonce, pubkey: pubkey))
    }
    public static func canonicalCoinbase(recipient: String, amountLi: Int64,
                                         nonce: Int64) -> String {
        "{\"amount\":\(amountLi),\"nonce\":\(nonce),\"pubkey\":\"\","
            + "\"recipient\":\"\(recipient)\",\"sender\":\"COINBASE\",\"sig\":[]}"
    }
    public static func coinbaseTxid(recipient: String, amountLi: Int64,
                                    nonce: Int64) -> String {
        Hash.hex(Hash.sha256d(Array(canonicalCoinbase(
            recipient: recipient, amountLi: amountLi, nonce: nonce).utf8)))
    }
    /// Validasi jawaban GET /fee node; nil berarti pakai minimum
    /// dan tampilkan keadaan itu apa adanya.
    public static func parseFeeQuote(_ data: Data) -> Int64? {
        guard let value = try? StrictJSON.parse([UInt8](data)),
              case .object(let fields) = value else { return nil }
        func intField(_ key: String) -> Int64? {
            guard let v = fields.first(where: { $0.0 == key })?.1,
                  case .int(let n) = v else { return nil }
            return n
        }
        guard intField("min_fee") == minFeeLi,
              let mempool = intField("mempool"), mempool >= 0,
              let recommended = intField("recommended_fee"),
              recommended == recommendedFeeLi(mempoolSize: Int(mempool))
        else { return nil }
        return recommended
    }
}

/// Coinbase maturity 100 blok: reward blok N baru dapat
/// dibelanjakan di blok N+100.
public enum Maturity {
    public static let coinbaseMaturity = 100
    public static func isMature(coinbaseHeight: Int, spendHeight: Int) -> Bool {
        spendHeight >= coinbaseHeight + coinbaseMaturity
    }
}
