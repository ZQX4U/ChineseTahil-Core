// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.SecureRandom;

public class Crypto {
    static final BigInteger P = new BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F", 16);
    static final BigInteger N = new BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16);
    static final BigInteger GX = new BigInteger("79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798", 16);
    static final BigInteger GY = new BigInteger("483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8", 16);
    static final String B58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";

    // MessageDigest tidak thread-safe, jadi satu per thread dipakai
    // ulang (digest() mereset sendiri). getInstance() per panggilan
    // membayar pencarian provider tiap hash, padahal validasi rantai
    // menghitung hash per blok/tx. Algoritma dan hasil tidak berubah.
    private static final ThreadLocal<MessageDigest> SHA256 = new ThreadLocal<>();
    public static byte[] sha256(byte[] b) {
        try {
            MessageDigest md = SHA256.get();
            if (md == null) {
                md = MessageDigest.getInstance("SHA-256");
                SHA256.set(md);
            }
            return md.digest(b);
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    public static String hex(byte[] b) {
        // String.format("%02x") per byte sangat mahal di HP lama dan
        // hex() dipanggil untuk tiap hash blok/txid saat validasi.
        char[] out = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) {
            int v = b[i] & 0xff;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0f];
        }
        return new String(out);
    }
    public static byte[] unhex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return b;
    }
    static BigInteger[] add(BigInteger[] a, BigInteger[] b) {
        if (a == null) return b; if (b == null) return a;
        if (a[0].equals(b[0]) && a[1].add(b[1]).mod(P).equals(BigInteger.ZERO)) return null;
        BigInteger m;
        if (a[0].equals(b[0]) && a[1].equals(b[1]))
            m = a[0].pow(2).multiply(BigInteger.valueOf(3)).multiply(a[1].multiply(BigInteger.valueOf(2)).modInverse(P)).mod(P);
        else
            m = b[1].subtract(a[1]).multiply(b[0].subtract(a[0]).mod(P).modInverse(P)).mod(P);
        BigInteger x = m.pow(2).subtract(a[0]).subtract(b[0]).mod(P);
        BigInteger y = m.multiply(a[0].subtract(x)).subtract(a[1]).mod(P);
        return new BigInteger[]{x, y};
    }
    static BigInteger[] mul(BigInteger k, BigInteger[] point) {
        BigInteger[] r = null;
        while (k.signum() > 0) {
            if (k.testBit(0)) r = add(r, point);
            point = add(point, point); k = k.shiftRight(1);
        }
        return r;
    }
    // Perkalian skalar rahasia (kunci privat, nonce RFC6979): pola
    // operasi dibuat tetap, 257 bit selalu diproses dengan
    // double-and-add-always, supaya waktu eksekusi tidak membocorkan
    // panjang bit / bobot Hamming skalar seperti mul() biasa
    // (kunci kecil selesai jauh lebih cepat). k digeser +N (N*G =
    // titik tak hingga, hasil sama) agar bit teratas selalu di
    // posisi yang sama. Ini BUKAN constant-time penuh: BigInteger
    // Java tetap variable-time terhadap ukuran operand, jadi risiko
    // timing lokal yang sangat presisi masih tersisa (lihat README).
    // verify() tetap memakai mul() cepat karena datanya publik.
    // Koordinat Jacobian: tanpa modInverse per penjumlahan (dulu
    // tiap add() affine membayar satu inversi modular mahal),
    // satu inversi saja di akhir. Hasil identik dengan mul().
    private static BigInteger mod(BigInteger v) { return v.mod(P); }
    private static BigInteger[] jacDouble(BigInteger[] a) {
        if (a[2].signum() == 0 || a[1].signum() == 0)
            return new BigInteger[]{BigInteger.ZERO, BigInteger.ONE, BigInteger.ZERO};
        BigInteger y2 = mod(a[1].multiply(a[1]));
        BigInteger s = mod(a[0].multiply(y2).shiftLeft(2));
        BigInteger m = mod(a[0].multiply(a[0]).multiply(BigInteger.valueOf(3)));
        BigInteger x = mod(m.multiply(m).subtract(s.shiftLeft(1)));
        BigInteger y = mod(m.multiply(s.subtract(x))
            .subtract(y2.multiply(y2).shiftLeft(3)));
        BigInteger z = mod(a[1].multiply(a[2]).shiftLeft(1));
        return new BigInteger[]{x, y, z};
    }
    private static BigInteger[] jacAddAffine(BigInteger[] a, BigInteger[] b) {
        if (a[2].signum() == 0)
            return new BigInteger[]{b[0], b[1], BigInteger.ONE};
        BigInteger z1z1 = mod(a[2].multiply(a[2]));
        BigInteger u2 = mod(b[0].multiply(z1z1));
        BigInteger s2 = mod(b[1].multiply(a[2]).multiply(z1z1));
        BigInteger h = mod(u2.subtract(a[0]));
        if (h.signum() == 0) {
            if (!s2.equals(a[1]))
                return new BigInteger[]{BigInteger.ZERO, BigInteger.ONE, BigInteger.ZERO};
            return jacDouble(a);
        }
        BigInteger hh = mod(h.multiply(h));
        BigInteger i = mod(hh.shiftLeft(2));
        BigInteger j = mod(h.multiply(i));
        BigInteger r = mod(s2.subtract(a[1]).shiftLeft(1));
        BigInteger v = mod(a[0].multiply(i));
        BigInteger x = mod(r.multiply(r).subtract(j).subtract(v.shiftLeft(1)));
        BigInteger y = mod(r.multiply(v.subtract(x))
            .subtract(a[1].multiply(j).shiftLeft(1)));
        BigInteger z = mod(a[2].add(h).multiply(a[2].add(h))
            .subtract(z1z1).subtract(hh));
        return new BigInteger[]{x, y, z};
    }
    static BigInteger[] mulSecret(BigInteger k, BigInteger[] point) {
        BigInteger kk = k.add(N);
        BigInteger[] r = {BigInteger.ZERO, BigInteger.ONE, BigInteger.ZERO};
        for (int i = 256; i >= 0; i--) {
            r = jacDouble(r);
            BigInteger[] candidate = jacAddAffine(r, point);
            if (kk.testBit(i)) r = candidate;
        }
        if (r[2].signum() == 0) return null;
        BigInteger zInv = r[2].modInverse(P);
        BigInteger zInv2 = mod(zInv.multiply(zInv));
        return new BigInteger[]{mod(r[0].multiply(zInv2)),
                                mod(r[1].multiply(zInv2).multiply(zInv))};
    }
    public static String pubHex(BigInteger priv) {
        if (priv == null || priv.signum() <= 0 || priv.compareTo(N) >= 0)
            throw new IllegalArgumentException("kunci privat di luar rentang");
        BigInteger[] pt = mulSecret(priv, new BigInteger[]{GX, GY});
        byte[] x = pt[0].toByteArray();
        byte[] out = new byte[33];
        out[0] = (byte) (pt[1].testBit(0) ? 3 : 2);
        int len = Math.min(32, x.length);
        System.arraycopy(x, x.length - len, out, 33 - len, len);
        return hex(out);
    }
    public static String addressOf(String pubHex) {
        byte[] h = sha256(unhex(pubHex));
        byte[] payload = new byte[20];
        System.arraycopy(h, 0, payload, 0, 20);
        byte[] check = sha256(sha256(payload));
        byte[] full = new byte[24];
        System.arraycopy(payload, 0, full, 0, 20);
        System.arraycopy(check, 0, full, 20, 4);
        return "CT" + b58encode(full);
    }
    public static String b58encode(byte[] b) {
        BigInteger n = new BigInteger(1, b);
        StringBuilder s = new StringBuilder();
        while (n.signum() > 0) {
            BigInteger[] dr = n.divideAndRemainder(BigInteger.valueOf(58));
            s.insert(0, B58.charAt(dr[1].intValue())); n = dr[0];
        }
        for (byte x : b) { if (x == 0) s.insert(0, '1'); else break; }
        return s.toString();
    }
    public static boolean validAddress(String addr) {
        try {
            if (addr == null || !addr.startsWith("CT") || addr.length() > 40) return false;
            BigInteger n = BigInteger.ZERO;
            for (char c : addr.substring(2).toCharArray()) {
                int i = B58.indexOf(c); if (i < 0) return false;
                n = n.multiply(BigInteger.valueOf(58)).add(BigInteger.valueOf(i));
            }
            byte[] body = n.toByteArray();
            int off = (body.length > 1 && body[0] == 0) ? 1 : 0;
            int pad = 0;
            while (2 + pad < addr.length() && addr.charAt(2 + pad) == '1') pad++;
            if (pad + body.length - off != 24) return false;
            byte[] raw = new byte[24];
            System.arraycopy(body, off, raw, pad, body.length - off);
            if (!addr.equals("CT" + b58encode(raw))) return false;  // kanonik saja
            byte[] payload = new byte[20];
            System.arraycopy(raw, 0, payload, 0, 20);
            byte[] check = sha256(sha256(payload));
            for (int i = 0; i < 4; i++) if (raw[20 + i] != check[i]) return false;
            return true;
        } catch (Exception e) { return false; }
    }
    public static BigInteger newPriv() {
        SecureRandom r = new SecureRandom();
        BigInteger k;
        do { k = new BigInteger(256, r); } while (k.signum() == 0 || k.compareTo(N) >= 0);
        return k;
    }
    static byte[] hmac(byte[] key, byte[] data) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    static byte[] cat(byte[]... parts) {
        int len = 0; for (byte[] p : parts) len += p.length;
        byte[] out = new byte[len]; int pos = 0;
        for (byte[] p : parts) { System.arraycopy(p, 0, out, pos, p.length); pos += p.length; }
        return out;
    }
    static byte[] to32(BigInteger v) {
        byte[] b = v.toByteArray(); byte[] out = new byte[32];
        int len = Math.min(32, b.length);
        System.arraycopy(b, b.length - len, out, 32 - len, len);
        return out;
    }
    public static String[] sign(BigInteger priv, byte[] digest) {
        if (priv == null || priv.signum() <= 0 || priv.compareTo(N) >= 0 || digest == null || digest.length != 32)
            throw new IllegalArgumentException("kunci/digest tidak valid");
        // nonce deterministik RFC6979
        BigInteger z = new BigInteger(1, digest);
        byte[] bx = cat(to32(priv), to32(z.mod(N)));
        byte[] v = new byte[32]; java.util.Arrays.fill(v, (byte) 1);
        byte[] kk = new byte[32];
        kk = hmac(kk, cat(v, new byte[]{0}, bx));
        v = hmac(kk, v);
        kk = hmac(kk, cat(v, new byte[]{1}, bx));
        v = hmac(kk, v);
        while (true) {
            v = hmac(kk, v);
            BigInteger k = new BigInteger(1, v);
            if (k.signum() == 0 || k.compareTo(N) >= 0) {
                kk = hmac(kk, cat(v, new byte[]{0}));
                v = hmac(kk, v);
                continue;
            }
            BigInteger r = mulSecret(k, new BigInteger[]{GX, GY})[0].mod(N);
            if (r.signum() == 0) continue;
            BigInteger s = k.modInverse(N).multiply(z.add(r.multiply(priv))).mod(N);
            if (s.signum() == 0) continue;
            if (s.compareTo(N.shiftRight(1)) > 0) s = N.subtract(s);
            return new String[]{String.format("%064x", r), String.format("%064x", s)};
        }
    }
    public static boolean verify(String pubHex, byte[] digest, String rHex, String sHex) {
        try {
            if (pubHex == null || pubHex.length() != 66 || rHex == null || rHex.length() != 64
                    || sHex == null || sHex.length() != 64 || digest == null || digest.length != 32) return false;
            // Hex kanonik huruf kecil saja, sama seperti yang
            // dihasilkan sign()/pubHex() dan diterima node: bentuk
            // huruf besar tidak boleh jadi varian tx yang berbeda.
            for (String h : new String[]{pubHex, rHex, sHex})
                for (int i = 0; i < h.length(); i++) {
                    char c = h.charAt(i);
                    if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')))
                        return false;
                }
            BigInteger r = new BigInteger(rHex, 16), s = new BigInteger(sHex, 16);
            if (r.signum() <= 0 || r.compareTo(N) >= 0 || s.signum() <= 0
                    || s.compareTo(N.shiftRight(1)) > 0) return false;  // low-S
            byte[] pub = unhex(pubHex);
            if (pub[0] != 2 && pub[0] != 3) return false;
            BigInteger x = new BigInteger(1, java.util.Arrays.copyOfRange(pub, 1, 33));
            if (x.compareTo(P) >= 0) return false;
            BigInteger y2 = x.pow(3).add(BigInteger.valueOf(7)).mod(P);
            BigInteger y = y2.modPow(P.add(BigInteger.ONE).divide(BigInteger.valueOf(4)), P);
            if (!y.pow(2).mod(P).equals(y2)) return false;  // titik harus di kurva
            if (y.testBit(0) != (pub[0] == 3)) y = P.subtract(y);
            BigInteger z = new BigInteger(1, digest);
            BigInteger w = s.modInverse(N);
            BigInteger[] pt = add(mul(z.multiply(w).mod(N), new BigInteger[]{GX, GY}),
                                   mul(r.multiply(w).mod(N), new BigInteger[]{x, y}));
            return pt != null && pt[0].mod(N).equals(r);
        } catch (Exception e) { return false; }
    }
}
