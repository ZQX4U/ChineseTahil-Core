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

    // Pemindaian HTML linear, TANPA regex .*? : pola lama
    // "<(script|...)>.*?</\1>" kuadratik pada HTML rusak/tidak
    // tertutup (terukur 80 KB <script> tanpa penutup = 41 detik di
    // desktop; batas unduh artikel 1,5 MB bisa menggantung HP
    // berjam-jam). Semua pemindaian di bawah satu lintasan.
    private static final java.util.Set<String> BLOCK_TAGS = new java.util.HashSet<>(
        java.util.Arrays.asList("script", "style", "noscript", "iframe", "svg",
            "form", "button", "nav", "header", "footer"));
    private static final Pattern SPACES = Pattern.compile("[ \\t\\x0b\\f\\r]+");
    private static final Pattern NL_SPACES = Pattern.compile(" *\\n *");
    private static final Pattern NL_MANY = Pattern.compile("\\n{3,}");
    // Digit entitas dibatasi: "&#" + sejuta digit tanpa ';' tidak
    // boleh membuat regex backtracking kuadratik.
    private static final Pattern NUM_DEC = Pattern.compile("&#(\\d{1,7});");
    private static final Pattern NUM_HEX = Pattern.compile("(?i)&#x([0-9a-f]{1,6});");

    // Nama tag di posisi '<' (huruf kecil), atau null bila bukan tag.
    // Mengembalikan {nama, indeks sesudah '>', 1 bila tag penutup}.
    // Nama null + indeks > lt berarti: '<' berikutnya muncul sebelum
    // '>' (atau dokumen habis), pemindaian lanjut dari indeks itu.
    // Tanpa ini, "<a <a <a ..." tanpa '>' membuat pencarian '>'
    // kuadratik. Nama tag dibatasi 32 karakter.
    private static Object[] parseTag(String s, int lt) {
        int i = lt + 1;
        boolean closing = false;
        if (i < s.length() && s.charAt(i) == '/') { closing = true; i++; }
        int start = i;
        while (i < s.length() && i - start <= 32) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')) i++;
            else break;
        }
        if (i == start || i - start > 32) return null;
        for (int j = i; j < s.length(); j++) {
            char c = s.charAt(j);
            if (c == '>') return new Object[]{
                s.substring(start, i).toLowerCase(java.util.Locale.US),
                j + 1, closing ? 1 : 0};
            if (c == '<') return new Object[]{null, j, 0};
        }
        return new Object[]{null, s.length(), 0};
    }

    // Buang blok script/style/nav/dll beserta isinya. Blok yang tidak
    // tertutup membuang sisa dokumen (isinya tidak pernah ditampilkan).
    static String stripBlocks(String html) {
        StringBuilder out = new StringBuilder(html.length());
        int i = 0;
        while (i < html.length()) {
            int lt = html.indexOf('<', i);
            if (lt < 0) { out.append(html, i, html.length()); break; }
            Object[] tag = parseTag(html, lt);
            if (tag == null) { out.append(html, i, lt + 1); i = lt + 1; continue; }
            if (tag[0] == null) { out.append(html, i, (Integer) tag[1]); i = (Integer) tag[1]; continue; }
            String name = (String) tag[0];
            int after = (Integer) tag[1];
            boolean closing = (Integer) tag[2] == 1;
            if (!closing && BLOCK_TAGS.contains(name)) {
                out.append(html, i, lt).append(' ');
                int close = indexOfCloseTag(html, name, after);
                if (close < 0) return out.toString();
                int gt = html.indexOf('>', close);
                if (gt < 0) return out.toString();
                i = gt + 1;
            } else {
                out.append(html, i, after);
                i = after;
            }
        }
        return out.toString();
    }

    private static int indexOfCloseTag(String s, String name, int from) {
        String needle = "</" + name;
        for (int i = s.indexOf('<', from); i >= 0; i = s.indexOf('<', i + 1)) {
            if (s.regionMatches(true, i, needle, 0, needle.length())) {
                int after = i + needle.length();
                if (after >= s.length() || s.charAt(after) == '>'
                        || Character.isWhitespace(s.charAt(after)))
                    return i;
            }
        }
        return -1;
    }

    /** Bersihkan potongan HTML jadi teks polos yang aman ditampilkan. */
    static String cleanText(String html) {
        if (html == null) return "";
        String stripped = stripBlocks(html);
        StringBuilder sb = new StringBuilder(stripped.length());
        int i = 0;
        while (i < stripped.length()) {
            int lt = stripped.indexOf('<', i);
            if (lt < 0) { sb.append(stripped, i, stripped.length()); break; }
            Object[] tag = parseTag(stripped, lt);
            if (tag == null) { sb.append(stripped, i, lt + 1); i = lt + 1; continue; }
            if (tag[0] == null) { sb.append(stripped, i, (Integer) tag[1]); i = (Integer) tag[1]; continue; }
            sb.append(stripped, i, lt);
            sb.append("br".equals(tag[0]) ? '\n' : ' ');
            i = (Integer) tag[1];
        }
        String s = decodeEntities(sb.toString());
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
        String body = stripBlocks(html);
        java.util.Set<String> seen = new java.util.HashSet<>();
        int i = 0;
        while (out.size() < 80) {
            int lt = body.indexOf('<', i);
            if (lt < 0) break;
            Object[] tag = parseTag(body, lt);
            if (tag == null) { i = lt + 1; continue; }
            if (tag[0] == null) { i = (Integer) tag[1]; continue; }
            int after = (Integer) tag[1];
            if (!"p".equals(tag[0]) || (Integer) tag[2] == 1) { i = after; continue; }
            int close = indexOfCloseTag(body, "p", after);
            if (close < 0) break;  // paragraf tidak tertutup: berhenti
            String text = cleanText(body.substring(after, close));
            int gt = body.indexOf('>', close);
            i = gt < 0 ? body.length() : gt + 1;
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
