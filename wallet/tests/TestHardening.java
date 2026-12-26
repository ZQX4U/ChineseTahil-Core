// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;
import java.math.BigInteger;
import java.security.SecureRandom;
import java.util.*;

// Uji ketahanan: RFC6979 deterministik + low-S, tamper vault
// (termasuk malleability bentuk kanonik), parser JSON ketat,
// HTML berita rusak tidak kuadratik, nama kontak raksasa.
public class TestHardening {
    static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
    public static void main(String[] a) throws Exception {
        // ---- RFC6979 / low-S / malleation ----
        SecureRandom sr = new SecureRandom();
        List<BigInteger> privs = new ArrayList<>(Arrays.asList(
            BigInteger.ONE, BigInteger.TWO,
            Crypto.N.subtract(BigInteger.ONE)));
        for (int i = 0; i < 25; i++) privs.add(Crypto.newPriv());
        for (BigInteger priv : privs) {
            String pub = Crypto.pubHex(priv);
            for (int j = 0; j < 3; j++) {
                byte[] digest = new byte[32];
                sr.nextBytes(digest);
                if (j == 0) Arrays.fill(digest, (byte) 0);
                String[] s1 = Crypto.sign(priv, digest);
                String[] s2 = Crypto.sign(priv, digest);
                check(Arrays.equals(s1, s2), "RFC6979 harus deterministik");
                BigInteger r = new BigInteger(s1[0], 16);
                BigInteger s = new BigInteger(s1[1], 16);
                check(r.signum() > 0 && r.compareTo(Crypto.N) < 0, "r di rentang");
                check(s.signum() > 0
                    && s.compareTo(Crypto.N.shiftRight(1)) <= 0, "low-S");
                check(Crypto.verify(pub, digest, s1[0], s1[1]), "verify sah");
                String highS = String.format("%064x", Crypto.N.subtract(s));
                check(!Crypto.verify(pub, digest, s1[0], highS),
                      "high-S (malleation) harus ditolak");
                byte[] other = digest.clone(); other[0] ^= 1;
                check(!Crypto.verify(pub, other, s1[0], s1[1]),
                      "digest lain harus ditolak");
                check(!Crypto.verify(pub.toUpperCase(), digest,
                        s1[0].toUpperCase(), s1[1].toUpperCase()),
                      "hex huruf besar harus ditolak");
                check(!Crypto.verify(pub.toUpperCase(), digest, s1[0], s1[1]),
                      "pubkey huruf besar harus ditolak");
                check(!Crypto.verify(pub, digest, s1[0].toUpperCase(), s1[1]),
                      "sig r huruf besar harus ditolak");
                check(!Crypto.verify(pub, digest, s1[0], s1[1].toUpperCase()),
                      "sig s huruf besar harus ditolak");
            }
        }
        // Jacobian mulSecret harus identik dengan mul affine lama.
        BigInteger[] g = {Crypto.GX, Crypto.GY};
        for (BigInteger priv : privs) {
            BigInteger[] fast = Crypto.mul(priv, g);
            BigInteger[] secret = Crypto.mulSecret(priv, g);
            check(fast[0].equals(secret[0]) && fast[1].equals(secret[1]),
                  "mulSecret Jacobian harus sama dengan mul affine");
        }
        System.out.println("RFC6979 deterministik + low-S OK");

        // ---- Vault tamper + bentuk kanonik ----
        String pw = "kuda baterai stapel benar 2026";
        String plain = "0123456789abcdef0123456789abcdef"
                     + "0123456789abcdef0123456789abcdef";
        String enc = Vault.encrypt(pw, plain);
        check(plain.equals(Vault.decrypt(pw, enc)), "vault membuka data sah");
        check(Vault.decrypt(pw, enc.replace("v2:" + Vault.ITERATIONS + ":", "v2:0" + Vault.ITERATIONS + ":")) == null,
              "iterasi nol di depan harus ditolak");
        check(Vault.decrypt(pw, enc.replace("v2:" + Vault.ITERATIONS + ":", "v2:+" + Vault.ITERATIONS + ":")) == null,
              "iterasi tanda plus harus ditolak");
        // Bit padding base64 tak terpakai tidak boleh bisa diubah.
        String[] parts = enc.split(":");
        int offset = 0;
        for (int pi = 0; pi < parts.length; pi++) {
            int start = offset;
            offset += parts[pi].length() + 1;
            if (pi < 2) continue;
            int pad = parts[pi].endsWith("==") ? 2
                    : parts[pi].endsWith("=") ? 1 : 0;
            if (pad == 0) continue;
            int pos = start + parts[pi].length() - pad - 1;
            for (char c : "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
                    .toCharArray()) {
                if (c == enc.charAt(pos)) continue;
                String mutated = enc.substring(0, pos) + c + enc.substring(pos + 1);
                check(Vault.decrypt(pw, mutated) == null,
                      "bit padding segmen " + pi + " harus ditolak");
            }
        }
        for (int i = 0; i < enc.length(); i++) {
            char c = enc.charAt(i) == 'A' ? 'B' : 'A';
            String mutated = enc.substring(0, i) + c + enc.substring(i + 1);
            check(Vault.decrypt(pw, mutated) == null,
                  "tamper posisi " + i + " harus ditolak");
        }
        System.out.println("VAULT TAMPER + KANONIK OK");

        // ---- Parser JSON ketat ----
        String[] rejected = {
            "{\"a\":01}", "{\"a\":1,}", "[1,2,]", "{\"a\":\"\\ud800\"}",
            "{\"a\":\"\\udc00\"}", "{\"a\":\"\\ud800\\u0041\"}",
            "{\"a\":1,\"a\":2}", "{\"a\":1.5}", "{\"a\":1} sampah",
            "[".repeat(200) + "]".repeat(200)};
        for (String json : rejected) {
            boolean thrown = false;
            try { new P2pClient.Json(json).parse(); }
            catch (java.io.IOException expected) { thrown = true; }
            check(thrown, "JSON harus ditolak: " + json);
        }
        Object pair = new P2pClient.Json("{\"a\":\"\\ud83d\\ude00\"}").parse();
        check(pair instanceof Map, "surrogate berpasangan diterima");
        String big = "[" + "1,".repeat(2000001) + "1]";
        boolean capped = false;
        try { new P2pClient.Json(big).parse(); }
        catch (java.io.IOException expected) { capped = true; }
        check(capped, "anggaran simpul JSON harus membatasi array raksasa");
        System.out.println("PARSER JSON KETAT OK");

        // ---- HTML berita rusak: linear, bukan kuadratik ----
        String[] pathological = {
            "<script>" + "<p>x".repeat(50000),
            "<p>" + "<b>".repeat(50000),
            "<div ".repeat(100000),
            "<a ".repeat(100000) + ">",
            "&#" + "9".repeat(500000),
            "<p>" + "teks artikel yang cukup panjang untuk lolos saringan paragraf berita. ".repeat(3) + "</p>"
                + "<script>jahat".repeat(20000)};
        long started = System.nanoTime();
        for (String html : pathological) {
            NewsArticle.extractParagraphs(html);
            NewsArticle.cleanText(html);
        }
        long elapsedMs = (System.nanoTime() - started) / 1000000;
        check(elapsedMs < 10000, "HTML patologis terlalu lambat: " + elapsedMs + "ms");
        List<String> paras = NewsArticle.extractParagraphs(pathological[5]);
        check(paras.size() == 1 && !paras.get(0).contains("jahat"),
              "paragraf sah tetap terbaca, script dibuang");
        System.out.println("HTML BERITA LINEAR OK (" + elapsedMs + "ms)");

        // ---- Nama/data raksasa ----
        String address = Crypto.addressOf(Crypto.pubHex(BigInteger.ONE));
        check(new Contacts().add("a".repeat(100000), address) != null,
              "nama kontak raksasa ditolak");
        check(Contacts.parse("a".repeat(100000) + "\t" + address + "\n").size() == 0,
              "baris kontak raksasa dilewati");
        check(WatchOnly.parse("a".repeat(100000) + "\t" + address + "\n").size() == 0,
              "baris pantauan raksasa dilewati");
        System.out.println("HARDENING OK");
    }
}
