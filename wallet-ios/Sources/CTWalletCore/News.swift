// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation

/// Berita kripto umum dari 25 sumber RSS publik yang sama dengan
/// Android/desktop. Hanya host sumber ini yang boleh diambil;
/// tidak ada berita dummy bila jaringan gagal.
public struct NewsItem: Equatable, Identifiable {
    public var id: String { link }
    public let source: String
    public let title: String
    public let link: String
    public let summary: String
    public let time: Int64
}
public enum News {
    public static let sources: [(name: String, feed: String)] = [
        ("Cointelegraph", "https://cointelegraph.com/rss"),
        ("Decrypt", "https://decrypt.co/feed"),
        ("The Block", "https://www.theblock.co/rss.xml"),
        ("CryptoSlate", "https://cryptoslate.com/feed/"),
        ("BeInCrypto", "https://beincrypto.com/feed/"),
        ("AMBCrypto", "https://ambcrypto.com/feed/"),
        ("Bitcoin Magazine", "https://bitcoinmagazine.com/feed"),
        ("DL News", "https://www.dlnews.com/arc/outboundfeeds/rss/"),
        ("The Defiant", "https://thedefiant.io/api/feed"),
        ("Blockworks", "https://blockworks.com/feed"),
        ("CoinGape", "https://coingape.com/feed/"),
        ("Bitcoinist", "https://bitcoinist.com/feed/"),
        ("CoinJournal", "https://coinjournal.net/feed/"),
        ("Daily Hodl", "https://dailyhodl.com/feed/"),
        ("CryptoNews", "https://cryptonews.com/news/feed/"),
        ("Finbold", "https://finbold.com/feed/"),
        ("Unchained", "https://unchainedcrypto.com/feed/"),
        ("Protos", "https://protos.com/feed/"),
        ("CoinEdition", "https://coinedition.com/feed/"),
        ("CryptoDaily", "https://cryptodaily.co.uk/feed"),
        ("Blockonomi", "https://blockonomi.com/feed/"),
        ("Coinspeaker", "https://www.coinspeaker.com/news/feed/"),
        ("Bitcoin News", "https://news.bitcoin.com/feed/"),
        ("TrustNodes", "https://www.trustnodes.com/feed"),
        ("Live Bitcoin News", "https://www.livebitcoinnews.com/feed/"),
    ]
    public static let allowedHosts: Set<String> = {
        var hosts = Set<String>()
        for source in sources {
            if let host = URL(string: source.feed)?.host {
                hosts.insert(host)
                hosts.insert(host.hasPrefix("www.")
                    ? String(host.dropFirst(4)) : "www." + host)
            }
        }
        hosts.insert("blockworks.co")
        hosts.insert("www.blockworks.co")
        return hosts
    }()
    public static func isAllowed(url: URL) -> Bool {
        url.scheme == "https" && url.host.map { allowedHosts.contains($0) } == true
    }

    static func stripTags(_ text: String) -> String {
        var out = ""
        var inTag = false
        for c in text {
            if c == "<" { inTag = true }
            else if c == ">" { inTag = false }
            else if !inTag { out.append(c) }
        }
        return out
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#39;", with: "'")
            .replacingOccurrences(of: "&apos;", with: "'")
            .replacingOccurrences(of: "&nbsp;", with: " ")
            .split(whereSeparator: { $0.isWhitespace })
            .joined(separator: " ")
    }
    static func tagContent(_ item: String, _ name: String) -> String {
        guard let open = item.range(of: "<\(name)"),
              let openEnd = item.range(of: ">", range: open.upperBound..<item.endIndex),
              let close = item.range(of: "</\(name)>",
                                     range: openEnd.upperBound..<item.endIndex)
        else { return "" }
        var content = String(item[openEnd.upperBound..<close.lowerBound])
        if content.hasPrefix("<![CDATA[") {
            content = String(content.dropFirst(9))
            if content.hasSuffix("]]>") { content = String(content.dropLast(3)) }
        }
        return stripTags(content)
    }
    static func linkContent(_ item: String) -> String {
        let plain = tagContent(item, "link")
        if plain.hasPrefix("https://") { return plain }
        // Atom: <link href="https://..."/>
        guard let href = item.range(of: "href=\""),
              let end = item.range(of: "\"", range: href.upperBound..<item.endIndex)
        else { return "" }
        return String(item[href.upperBound..<end.lowerBound])
    }
    static func parseDate(_ text: String) -> Int64 {
        let formats = ["EEE, dd MMM yyyy HH:mm:ss Z",
                       "EEE, dd MMM yyyy HH:mm:ss zzz",
                       "yyyy-MM-dd'T'HH:mm:ssZ",
                       "yyyy-MM-dd'T'HH:mm:ss.SSSZ"]
        for format in formats {
            let formatter = DateFormatter()
            formatter.locale = Locale(identifier: "en_US_POSIX")
            formatter.dateFormat = format
            if let date = formatter.date(from: text) {
                return Int64(date.timeIntervalSince1970)
            }
        }
        return 0
    }
    /// Urai RSS/Atom satu sumber; maksimal 5 judul per sumber.
    public static func parse(xml: String, sourceName: String,
                             limit: Int = 5) -> [NewsItem] {
        var items: [NewsItem] = []
        for separator in ["<item", "<entry"] {
            var rest = xml[...]
            while items.count < limit,
                  let start = rest.range(of: separator) {
                let tail = rest[start.lowerBound...]
                let endTag = separator == "<item" ? "</item>" : "</entry>"
                guard let end = tail.range(of: endTag) else { break }
                let chunk = String(tail[tail.startIndex..<end.upperBound])
                rest = tail[end.upperBound...]
                let title = tagContent(chunk, "title")
                let link = linkContent(chunk)
                guard !title.isEmpty, let url = URL(string: link),
                      isAllowed(url: url) else { continue }
                var summary = tagContent(chunk, "description")
                if summary.isEmpty { summary = tagContent(chunk, "summary") }
                var date = tagContent(chunk, "pubDate")
                if date.isEmpty { date = tagContent(chunk, "published") }
                if date.isEmpty { date = tagContent(chunk, "updated") }
                items.append(NewsItem(source: sourceName, title: title,
                                      link: link,
                                      summary: String(summary.prefix(500)),
                                      time: parseDate(date)))
            }
            if !items.isEmpty { break }
        }
        return items
    }
    public static func merged(_ groups: [[NewsItem]]) -> [NewsItem] {
        var seen = Set<String>()
        var out: [NewsItem] = []
        for item in groups.flatMap({ $0 }).sorted(by: { $0.time > $1.time }) {
            let key = item.link.lowercased()
            let titleKey = "t:" + item.title.lowercased()
            if seen.contains(key) || seen.contains(titleKey) { continue }
            seen.insert(key)
            seen.insert(titleKey)
            out.append(item)
        }
        return out
    }
}
