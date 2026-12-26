// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Sumber berita kripto: RSS/Atom publik yang terverifikasi hidup.
 * Coinbase dan CryptoWave tidak menyediakan RSS publik yang dapat
 * diakses (403 / tidak ada feed), jadi tidak dipasang agar tidak ada
 * berita palsu. Semua sumber digabung, diurutkan terbaru, dan diberi
 * label sumbernya. Maksimal beberapa judul per sumber agar HP lama
 * tidak lambat.
 */
final class NewsSources {
    private NewsSources() {}

    static final class Source {
        final String name, feed;
        Source(String name, String feed) { this.name = name; this.feed = feed; }
    }

    static final class Item {
        final String source, title, link, summary;
        final long time;
        Item(String source, String title, String link, String summary, long time) {
            this.source = source; this.title = title; this.link = link;
            this.summary = summary; this.time = time;
        }
    }

    static final Source[] SOURCES = {
        new Source("Cointelegraph", "https://cointelegraph.com/rss"),
        new Source("Decrypt", "https://decrypt.co/feed"),
        new Source("The Block", "https://www.theblock.co/rss.xml"),
        new Source("CryptoSlate", "https://cryptoslate.com/feed/"),
        new Source("BeInCrypto", "https://beincrypto.com/feed/"),
        new Source("AMBCrypto", "https://ambcrypto.com/feed/"),
        new Source("Bitcoin Magazine", "https://bitcoinmagazine.com/feed"),
        new Source("DL News", "https://www.dlnews.com/arc/outboundfeeds/rss/"),
        new Source("The Defiant", "https://thedefiant.io/api/feed"),
        new Source("Blockworks", "https://blockworks.com/feed"),
        new Source("CoinGape", "https://coingape.com/feed/"),
        new Source("Bitcoinist", "https://bitcoinist.com/feed/"),
        new Source("CoinJournal", "https://coinjournal.net/feed/"),
        new Source("Daily Hodl", "https://dailyhodl.com/feed/"),
        new Source("CryptoNews", "https://cryptonews.com/news/feed/"),
        new Source("Finbold", "https://finbold.com/feed/"),
        new Source("Unchained", "https://unchainedcrypto.com/feed/"),
        new Source("Protos", "https://protos.com/feed/"),
        new Source("CoinEdition", "https://coinedition.com/feed/"),
        new Source("CryptoDaily", "https://cryptodaily.co.uk/feed"),
        new Source("Blockonomi", "https://blockonomi.com/feed/"),
        new Source("Coinspeaker", "https://www.coinspeaker.com/news/feed/"),
        new Source("Bitcoin News", "https://news.bitcoin.com/feed/"),
        new Source("TrustNodes", "https://www.trustnodes.com/feed"),
        new Source("Live Bitcoin News", "https://www.livebitcoinnews.com/feed/"),
    };

    /** Host yang boleh diambil: hanya host sumber di atas (+www). */
    static final Set<String> ALLOWED_HOSTS = new HashSet<>();
    static {
        String[] hosts = {
            "cointelegraph.com", "decrypt.co", "theblock.co",
            "cryptoslate.com", "beincrypto.com", "ambcrypto.com",
            "bitcoinmagazine.com", "dlnews.com", "thedefiant.io",
            "blockworks.com", "blockworks.co", "coingape.com",
            "bitcoinist.com", "coinjournal.net", "dailyhodl.com",
            "cryptonews.com", "finbold.com", "unchainedcrypto.com",
            "protos.com", "coinedition.com", "cryptodaily.co.uk",
            "blockonomi.com", "coinspeaker.com", "news.bitcoin.com",
            "trustnodes.com", "livebitcoinnews.com",
        };
        for (String h : hosts) {
            ALLOWED_HOSTS.add(h);
            ALLOWED_HOSTS.add("www." + h);
        }
    }

    static final int MAX_PER_SOURCE = 4;
    static final int MAX_SHOWN = 40;

    // Tag sederhana tanpa regex: <tag>...</tag> atau <tag ...>...</tag>.
    static String tag(String item, String name) {
        String open = "<" + name;
        int a = item.indexOf(open);
        while (a >= 0) {
            int after = a + open.length();
            if (after < item.length()) {
                char c = item.charAt(after);
                if (c == '>' || c == ' ' || c == '\t' || c == '\n' || c == '/') break;
            }
            a = item.indexOf(open, a + 1);
        }
        if (a < 0) return "";
        int gt = item.indexOf('>', a);
        if (gt < 0) return "";
        if (gt > a && item.charAt(gt - 1) == '/') return ""; // tag kosong
        int b = item.indexOf("</" + name + ">", gt);
        if (b < 0) return "";
        String inner = item.substring(gt + 1, b)
            .replace("<![CDATA[", "").replace("]]>", "");
        return NewsArticle.cleanText(inner);
    }

    // Atom: <link href="..."/> ; RSS: <link>...</link>.
    static String linkOf(String item) {
        String link = tag(item, "link");
        if (!link.isEmpty()) return link.trim();
        int a = item.indexOf("<link");
        while (a >= 0) {
            int gt = item.indexOf('>', a);
            if (gt < 0) return "";
            String tagText = item.substring(a, gt);
            int h = tagText.indexOf("href=\"");
            if (h >= 0) {
                int e = tagText.indexOf('"', h + 6);
                if (e > h) return NewsArticle.decodeEntities(
                    tagText.substring(h + 6, e)).trim();
            }
            a = item.indexOf("<link", gt);
        }
        return "";
    }

    static long parseDate(String s) {
        if (s == null || s.trim().isEmpty()) return 0;
        String v = s.trim();
        String[] patterns = {
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd HH:mm:ss",
        };
        for (String p : patterns) {
            try {
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(
                    p, java.util.Locale.US);
                f.setLenient(false);
                return f.parse(v).getTime();
            } catch (Exception ignored) {}
        }
        // Atom kadang berakhiran Z.
        if (v.endsWith("Z")) return parseDate(v.substring(0, v.length() - 1) + "+00:00");
        return 0;
    }

    /** Urai satu feed RSS/Atom, maksimal MAX_PER_SOURCE judul. */
    static List<Item> parse(String xml, Source source) {
        List<Item> out = new ArrayList<>();
        if (xml == null) return out;
        String marker = xml.contains("<item") ? "<item" : "<entry";
        int i = 0;
        while (out.size() < MAX_PER_SOURCE) {
            int a = xml.indexOf(marker, i);
            if (a < 0) break;
            int gt = xml.indexOf('>', a);
            if (gt < 0) break;
            String close = marker.equals("<item") ? "</item>" : "</entry>";
            int b = xml.indexOf(close, gt);
            if (b < 0) break;
            String chunk = xml.substring(gt + 1, b);
            i = b + close.length();
            String title = tag(chunk, "title");
            String link = linkOf(chunk);
            if (title.isEmpty() || !NewsArticle.allowedUrl(link)) continue;
            String date = tag(chunk, "pubDate");
            if (date.isEmpty()) date = tag(chunk, "published");
            if (date.isEmpty()) date = tag(chunk, "updated");
            if (date.isEmpty()) date = tag(chunk, "dc:date");
            String summary = tag(chunk, "description");
            if (summary.isEmpty()) summary = tag(chunk, "summary");
            if (summary.isEmpty()) summary = tag(chunk, "content:encoded");
            if (summary.length() > 1200) summary = summary.substring(0, 1200);
            out.add(new Item(source.name, title, link, summary, parseDate(date)));
        }
        return out;
    }

    /** Gabung semua sumber: buang duplikat, urut terbaru, batasi. */
    static List<Item> merge(List<Item> all) {
        List<Item> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<Item> sorted = new ArrayList<>(all);
        Collections.sort(sorted, (x, y) -> Long.compare(y.time, x.time));
        for (Item it : sorted) {
            String key = it.link.toLowerCase(java.util.Locale.US);
            String titleKey = it.title.toLowerCase(java.util.Locale.US);
            if (!seen.add(key) || !seen.add("t:" + titleKey)) continue;
            out.add(it);
            if (out.size() >= MAX_SHOWN) break;
        }
        return out;
    }
}
