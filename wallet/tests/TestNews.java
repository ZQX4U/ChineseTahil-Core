// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

import java.util.List;

public class TestNews {
    static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        System.out.println("OK " + name);
    }
    public static void main(String[] args) {
        check(NewsArticle.allowedUrl("https://cointelegraph.com/news/x"), "url cointelegraph");
        check(NewsArticle.allowedUrl("https://www.cointelegraph.com/news/x?a=1"), "url www");
        check(!NewsArticle.allowedUrl("http://cointelegraph.com/news/x"), "http ditolak");
        check(!NewsArticle.allowedUrl("https://jahat.example/news/x"), "host lain ditolak");
        check(!NewsArticle.allowedUrl("https://cointelegraph.com@jahat.example/"), "userinfo ditolak");
        check(!NewsArticle.allowedUrl("javascript:alert(1)"), "javascript ditolak");
        check(NewsSources.SOURCES.length >= 25, "sumber berita banyak: " + NewsSources.SOURCES.length);
        check(NewsArticle.allowedUrl("https://decrypt.co/123/x"), "host decrypt");
        check(NewsArticle.allowedUrl("https://www.theblock.co/post/1"), "host the block");
        check(!NewsArticle.allowedUrl("https://coinbase.com/blog/x"), "coinbase tanpa rss tidak dipasang");

        String rss = "<rss><channel>"
            + "<item><title>Berita lama</title><link>https://decrypt.co/1/a</link>"
            + "<pubDate>Thu, 24 Dec 2026 10:00:00 GMT</pubDate><description>Ringkasan lama</description></item>"
            + "<item><title>Berita baru</title><link>https://decrypt.co/2/b</link>"
            + "<pubDate>Fri, 25 Dec 2026 10:00:00 GMT</pubDate><description>Ringkasan baru</description></item>"
            + "</channel></rss>";
        java.util.List<NewsSources.Item> parsed =
            NewsSources.parse(rss, NewsSources.SOURCES[1]);
        check(parsed.size() == 2, "rss terurai");
        String atom = "<feed><entry><title>Atom baru</title>"
            + "<link href=\"https://blockworks.com/news/x\"/>"
            + "<published>2026-12-25T12:00:00Z</published><summary>Isi atom</summary></entry></feed>";
        java.util.List<NewsSources.Item> atomItems =
            NewsSources.parse(atom, new NewsSources.Source("Blockworks", "https://blockworks.com/feed"));
        check(atomItems.size() == 1 && atomItems.get(0).link.contains("blockworks.com"),
            "atom terurai");
        java.util.List<NewsSources.Item> all = new java.util.ArrayList<>(parsed);
        all.addAll(atomItems);
        all.add(parsed.get(1)); // duplikat
        java.util.List<NewsSources.Item> merged = NewsSources.merge(all);
        check(merged.size() == 3, "duplikat dibuang");
        check(merged.get(0).title.equals("Atom baru"), "urut terbaru dulu");
        check(merged.get(2).title.equals("Berita lama"), "terlama terakhir");

        String html = "<html><head><style>p{color:red}</style>"
            + "<script>alert('xss')</script></head><body><nav><p>Menu navigasi yang panjang sekali di sini ya</p></nav>"
            + "<p>Bitcoin &amp; Ether naik hari ini menurut data pasar yang dirilis pagi ini.</p>"
            + "<p>Pendek</p>"
            + "<p>Sberbank said it was the first Russian bank to integrate crypto trading into its app.</p>"
            + "<p>Bitcoin &amp; Ether naik hari ini menurut data pasar yang dirilis pagi ini.</p>"
            + "<iframe src='https://jahat.example'></iframe></body></html>";
        List<String> paras = NewsArticle.extractParagraphs(html);
        check(paras.size() == 2, "paragraf bersih tanpa duplikat: " + paras);
        check(paras.get(0).contains("Bitcoin & Ether"), "entitas dibuka");
        check(!paras.toString().contains("alert"), "script dibuang");
        check(!paras.toString().contains("navigasi"), "nav dibuang");
        check(NewsArticle.cleanText("<p>Halo&nbsp;&#8212; dunia</p>").equals("Halo \u2014 dunia"),
            "cleanText entitas numerik");
        System.out.println("NEWS OK");
    }
}
