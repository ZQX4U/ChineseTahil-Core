// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pembaca berita aman: hanya mengambil TEKS artikel, tidak pernah
 * menjalankan JavaScript dan tidak memakai WebView. Halaman berita
 * tidak punya akses apa pun ke wallet.
 */
final class NewsArticle {
    private NewsArticle() {}

    /** Hanya artikel HTTPS Cointelegraph yang boleh diambil. */
    static boolean allowedUrl(String url) {
        if (url == null) return false;
        try {
            java.net.URI u = new java.net.URI(url.trim());
            String host = u.getHost();
            return "https".equalsIgnoreCase(u.getScheme())
                && host != null
                && (host.equalsIgnoreCase("cointelegraph.com")
                    || host.equalsIgnoreCase("www.cointelegraph.com"))
                && u.getUserInfo() == null;
        } catch (Exception e) {
            return false;
        }
    }

    private static final Pattern SCRIPT = Pattern.compile(
        "(?is)<(script|style|noscript|iframe|svg|form|button|nav|header|footer)\\b[^>]*>.*?</\\1>");
    private static final Pattern PARAGRAPH = Pattern.compile(
        "(?is)<p\\b[^>]*>(.*?)</p>");
    private static final Pattern TAG = Pattern.compile("(?s)<[^>]+>");
    // Pola-pola ini dulu dikompilasi ulang lewat String.replaceAll pada
    // tiap panggilan cleanText/decodeEntities, termasuk dari UI thread
    // saat daftar berita ditampilkan dan per paragraf artikel.
    private static final Pattern BR = Pattern.compile("(?i)<br\\s*/?>");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\x0b\\f\\r]+");
    private static final Pattern NL_SPACES = Pattern.compile(" *\\n *");
    private static final Pattern NL_MANY = Pattern.compile("\\n{3,}");
    private static final Pattern NUM_DEC = Pattern.compile("&#(\\d+);");
    private static final Pattern NUM_HEX = Pattern.compile("(?i)&#x([0-9a-f]+);");

    /** Bersihkan potongan HTML jadi teks polos yang aman ditampilkan. */
    static String cleanText(String html) {
        if (html == null) return "";
        String s = SCRIPT.matcher(html).replaceAll(" ");
        s = BR.matcher(s).replaceAll("\n");
        s = TAG.matcher(s).replaceAll(" ");
        s = decodeEntities(s);
        s = s.replace('\u00a0', ' ');
        s = SPACES.matcher(s).replaceAll(" ");
        s = NL_SPACES.matcher(s).replaceAll("\n");
        s = NL_MANY.matcher(s).replaceAll("\n\n");
        return s.trim();
    }

    static String decodeEntities(String s) {
        if (s == null) return "";
        String out = s
            .replace("&nbsp;", " ")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#039;", "'")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">");
        // Entitas numerik desimal dan heksadesimal.
        out = decodeNumeric(out, NUM_DEC, 10);
        out = decodeNumeric(out, NUM_HEX, 16);
        // &amp; terakhir supaya tidak membuka entitas lain dua kali.
        return out.replace("&amp;", "&");
    }

    private static String decodeNumeric(String s, Pattern p, int radix) {
        Matcher m = p.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String rep = " ";
            try {
                int cp = Integer.parseInt(m.group(1), radix);
                if (cp >= 32 && cp < 0x110000 && !(cp >= 0xD800 && cp <= 0xDFFF))
                    rep = new String(Character.toChars(cp));
            } catch (Exception ignored) {}
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /**
     * Ambil paragraf artikel dari HTML. Paragraf pendek, duplikat, dan
     * sisa navigasi dibuang. Hasilnya teks polos saja.
     */
    static List<String> extractParagraphs(String html) {
        List<String> out = new ArrayList<>();
        if (html == null) return out;
        String body = SCRIPT.matcher(html).replaceAll(" ");
        Matcher m = PARAGRAPH.matcher(body);
        java.util.Set<String> seen = new java.util.HashSet<>();
        while (m.find() && out.size() < 80) {
            String text = cleanText(m.group(1));
            if (text.length() < 40) continue;
            if (!seen.add(text)) continue;
            out.add(text);
        }
        return out;
    }

    static int totalChars(List<String> paragraphs) {
        int n = 0;
        for (String p : paragraphs) n += p.length();
        return n;
    }
}
