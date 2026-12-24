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
