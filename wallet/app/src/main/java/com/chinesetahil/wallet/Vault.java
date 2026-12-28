// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

// Enkripsi rahasia wallet (private key + seed phrase) dengan kunci pembuka:
// PIN 6 angka lama atau password panjang kayak MetaMask. Format baru v3:
// AES-256-GCM AEAD (tag 128 bit, nonce acak 96 bit, AAD mengikat versi,
// iterasi, salt, dan nonce), kunci dari PBKDF2-HmacSHA256 manual buat
// Android lama. Format v2 lama (AES/CBC + HmacSHA256 encrypt-then-MAC,
// kunci enc/mac terpisah) dan format lama 4 bagian tetap bisa DIBUKA
// agar wallet pengguna tidak terkunci, tetapi tidak pernah ditulis lagi;
// enkripsi ulang (ganti kata sandi/migrasi) selalu menghasilkan v3.
// Format v3 sama persis dengan iPhone (Vault.swift). Desktop memakai
// format JSON AES-GCM tersendiri dan tidak saling membuka blob ini.
// Kelas murni tanpa Android supaya bisa dites di JVM; Base64 ditulis
// sendiri karena java.util.Base64 baru ada di API 26 sedangkan minSdk 24.
public class Vault {
    // 210.000 (naik dari 60.000, audit 2026-12-25): tetap di bawah cap
    // dekripsi 250.000 pada APK lama, jadi vault baru tetap bisa dibuka
    // APK lama dan sebaliknya. Desktop memakai 600.000 (OWASP) karena
    // WebCrypto native; di sini PBKDF2 manual Java di HP lama, 600.000
    // membuat buka wallet beberapa detik. Vault lama 60.000 tetap
    // terbaca; iterasi naik saat enkripsi ulang (ganti kata sandi).
    public static final int ITERATIONS = 210000;
    public static final int MIN_PASSWORD = 8;
    public static final int MAX_PASSWORD = 128;

    // ---------- Kebijakan password panjang ----------
    // null bila password diterima, pesan kesalahan bila ditolak.
    public static String passwordError(String pw, String confirm) {
        if (pw == null || pw.length() < MIN_PASSWORD)
            return I18n.t("password_too_short", MIN_PASSWORD);
        if (pw.length() > MAX_PASSWORD)
            return I18n.t("password_too_long", MAX_PASSWORD);
        if (pw.trim().isEmpty())
            return I18n.t("password_spaces_only");
        if (pw.matches("[0-9]+"))
            return I18n.t("password_digits_only");
        if (confirm != null && !pw.equals(confirm))
            return I18n.t("password_mismatch");
        return null;
    }

    // Perkiraan kekuatan sederhana buat ditampilkan ke pengguna.
    public static String strengthLabel(String pw) {
        if (pw == null) return I18n.t("strength_weak");
        int score = 0;
        if (pw.length() >= 8) score++;
        if (pw.length() >= 12) score++;
        if (pw.length() >= 16) score++;
        boolean lower = false, upper = false, digit = false, symbol = false;
        for (int i = 0; i < pw.length(); i++) {
            char c = pw.charAt(i);
            if (c >= 'a' && c <= 'z') lower = true;
            else if (c >= 'A' && c <= 'Z') upper = true;
            else if (c >= '0' && c <= '9') digit = true;
            else symbol = true;
        }
        if (lower && upper) score++;
        if (digit) score++;
        if (symbol) score++;
        if (pw.contains(" ")) score++;  // frasa beberapa kata
        if (score >= 5) return I18n.t("strength_strong");
        if (score >= 3) return I18n.t("strength_medium");
        return I18n.t("strength_weak");
    }

    public static boolean isPin(String secret) {
        return secret != null && secret.matches("[0-9]{6}");
    }

    // ---------- PBKDF2-HmacSHA256 manual ----------
    static byte[] derive(String secret, byte[] salt, int iterations) throws Exception {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes("UTF-8"), "HmacSHA256"));
        byte[] block = new byte[salt.length + 4];
        System.arraycopy(salt, 0, block, 0, salt.length);
        block[salt.length + 3] = 1;
        byte[] u = mac.doFinal(block);
        byte[] out = u.clone();
        for (int i = 1; i < iterations; i++) {
            u = mac.doFinal(u);
            for (int j = 0; j < out.length; j++) out[j] ^= u[j];
        }
        return out;
    }

    static byte[] xorStream(byte[] key, byte[] iv, byte[] data) {
        byte[] out = new byte[data.length];
        int pos = 0, counter = 0;
        while (pos < data.length) {
            byte[] seed = new byte[key.length + iv.length + 4];
            System.arraycopy(key, 0, seed, 0, key.length);
            System.arraycopy(iv, 0, seed, key.length, iv.length);
            seed[seed.length - 1] = (byte) counter++;
            byte[] ks = Crypto.sha256(seed);
            for (int i = 0; i < ks.length && pos < data.length; i++, pos++)
                out[pos] = (byte) (data[pos] ^ ks[i]);
        }
        return out;
    }

    static byte[] hmac(byte[] key, byte[] data) throws Exception {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    // ---------- Enkripsi baru: v3 AES-256-GCM AEAD ----------
    // v3:<iterasi>:<salt32 b64>:<nonce12 b64>:<ciphertext+tag16 b64>
    public static String encrypt(String secret, String plainText) {
        try {
            byte[] salt = new byte[32]; new SecureRandom().nextBytes(salt);
            byte[] nonce = new byte[12]; new SecureRandom().nextBytes(nonce);
            byte[] key = derive(secret, Crypto.cat(salt, "gcm".getBytes("UTF-8")), ITERATIONS);
            byte[] plain = plainText.getBytes("UTF-8");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                        new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad(ITERATIONS, salt, nonce));
            byte[] ct = cipher.doFinal(plain);
            java.util.Arrays.fill(key, (byte) 0);
            java.util.Arrays.fill(plain, (byte) 0);
            return "v3:" + ITERATIONS + ":" + b64(salt) + ":" + b64(nonce)
                + ":" + b64(ct);
        } catch (Exception e) {
            // Jangan pernah turun diam-diam ke format lama yang lebih
            // lemah: AES-GCM tersedia sejak API 19 (minSdk 24), jadi
            // kegagalan di sini berarti ada yang rusak dan pemanggil
            // harus tahu. Format lama hanya tetap bisa DIBUKA decrypt().
            throw new RuntimeException(e);
        }
    }

    static byte[] aad(int iterations, byte[] salt, byte[] nonce) throws Exception {
        return Crypto.cat(("v3:" + iterations + ":").getBytes("UTF-8"), salt, nonce);
    }

    // Format lama 4 bagian; hanya dipakai bila AES tidak tersedia, dan
    // tetap bisa dibuka decrypt() supaya wallet lama tidak terkunci.
    // Package-private: format lemah ini tidak boleh jadi API publik;
    // hanya untuk tes kompatibilitas buka data lama.
    static String encryptFallback(String secret, String plainText) {
        try {
            byte[] salt = new byte[16]; new SecureRandom().nextBytes(salt);
            byte[] iv = new byte[16]; new SecureRandom().nextBytes(iv);
            byte[] key = derive(secret, salt, 20000);
            byte[] plain = plainText.getBytes("UTF-8");
            byte[] ct = xorStream(key, iv, plain);
            byte[] tag = Crypto.sha256((Crypto.hex(key) + Crypto.hex(ct)).getBytes("UTF-8"));
            java.util.Arrays.fill(key, (byte) 0);
            java.util.Arrays.fill(plain, (byte) 0);
            return b64(salt) + ":" + b64(iv) + ":" + b64(ct) + ":" + b64(tag);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    // null bila kunci salah / data rusak; tidak pernah melempar ke UI.
    public static String decrypt(String secret, String stored) {
        try {
            if (secret == null || stored == null) return null;
            String[] parts = stored.split(":");
            if (parts.length == 5 && parts[0].equals("v3")) {
                int iterations = Integer.parseInt(parts[1]);
                if (!parts[1].equals(Integer.toString(iterations))) return null;
                if (iterations < 10000 || iterations > 250000) return null;
                byte[] salt = unb64(parts[2]), nonce = unb64(parts[3]),
                       ct = unb64(parts[4]);
                if (salt.length != 32 || nonce.length != 12
                        || ct.length <= 16 || ct.length > 4096) return null;
                byte[] key = derive(secret, Crypto.cat(salt, "gcm".getBytes("UTF-8")), iterations);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                            new GCMParameterSpec(128, nonce));
                cipher.updateAAD(aad(iterations, salt, nonce));
                byte[] plain = cipher.doFinal(ct);
                java.util.Arrays.fill(key, (byte) 0);
                String out = new String(plain, "UTF-8");
                java.util.Arrays.fill(plain, (byte) 0);
                return out;
            }
            if (parts.length == 6 && parts[0].equals("v2")) {
                int iterations = Integer.parseInt(parts[1]);
                // Bentuk kanonik saja: "060000"/"+60000" yang menunjuk
                // angka sama tidak boleh diterima sebagai data sah.
                if (!parts[1].equals(Integer.toString(iterations))) return null;
                if (iterations < 10000 || iterations > 250000) return null; // cap anti-DoS file tamper
                byte[] salt = unb64(parts[2]), iv = unb64(parts[3]),
                       ct = unb64(parts[4]), tag = unb64(parts[5]);
                if (salt.length != 32 || iv.length != 16 || tag.length != 32
                        || ct.length == 0 || ct.length % 16 != 0 || ct.length > 4096) return null;
                byte[] macKey = derive(secret, Crypto.cat(salt, "mac".getBytes("UTF-8")), iterations);
                byte[] head = ("v2:" + iterations + ":").getBytes("UTF-8");
                byte[] expect = hmac(macKey, Crypto.cat(head, salt, iv, ct));
                java.util.Arrays.fill(macKey, (byte) 0);
                if (!java.security.MessageDigest.isEqual(tag, expect)) return null;
                byte[] encKey = derive(secret, Crypto.cat(salt, "enc".getBytes("UTF-8")), iterations);
                // Dekripsi saja untuk vault v2 lama (encrypt-then-MAC
                // untuk vault v2 lama (encrypt-then-MAC terverifikasi di
                // atas); enkripsi baru selalu AES-GCM v3.
                Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding"); // codeql[java/weak-cryptographic-algorithm]
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(encKey, "AES"),
                            new IvParameterSpec(iv));
                byte[] plain = cipher.doFinal(ct);
                java.util.Arrays.fill(encKey, (byte) 0);
                String out = new String(plain, "UTF-8");
                java.util.Arrays.fill(plain, (byte) 0);
                return out;
            }
            if (parts.length != 4) return null;
            byte[] salt = unb64(parts[0]), iv = unb64(parts[1]),
                   ct = unb64(parts[2]), tag = unb64(parts[3]);
            if (salt.length != 16 || iv.length != 16 || tag.length != 32
                    || ct.length == 0 || ct.length > 4096) return null;
            byte[] key = derive(secret, salt, 20000);
            byte[] expect = Crypto.sha256((Crypto.hex(key) + Crypto.hex(ct)).getBytes("UTF-8"));
            java.util.Arrays.fill(key, (byte) 0);
            if (!java.security.MessageDigest.isEqual(tag, expect)) return null;
            byte[] key2 = derive(secret, salt, 20000);
            String out = new String(xorStream(key2, iv, ct), "UTF-8");
            java.util.Arrays.fill(key2, (byte) 0);
            return out;
        } catch (Exception e) { return null; }
    }

    // Migrasi kunci pembuka (mis. PIN lama -> password panjang): dekripsi
    // pakai kunci lama, enkripsi ulang pakai kunci baru, lalu buktikan hasil
    // enkripsi ulang bisa dibuka kunci baru dan isinya sama persis sebelum
    // pemanggil menimpa data tersimpan. null bila kunci lama salah atau
    // verifikasi gagal; data lama tidak disentuh di sini.
    public static String reencrypt(String oldSecret, String newSecret, String stored) {
        String plain = decrypt(oldSecret, stored);
        if (plain == null) return null;
        String fresh = encrypt(newSecret, plain);
        String check = decrypt(newSecret, fresh);
        if (!plain.equals(check)) return null;
        return fresh;
    }

    // ---------- Base64 standar (sama dengan android.util.Base64 NO_WRAP) ----------
    static final String B64 =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

    static String b64(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < data.length; i += 3) {
            int rem = data.length - i;
            int v = (data[i] & 0xff) << 16
                | (rem > 1 ? (data[i + 1] & 0xff) << 8 : 0)
                | (rem > 2 ? (data[i + 2] & 0xff) : 0);
            sb.append(B64.charAt((v >> 18) & 63));
            sb.append(B64.charAt((v >> 12) & 63));
            sb.append(rem > 1 ? B64.charAt((v >> 6) & 63) : '=');
            sb.append(rem > 2 ? B64.charAt(v & 63) : '=');
        }
        return sb.toString();
    }

    static byte[] unb64(String s) {
        if (s == null || s.length() % 4 != 0) throw new IllegalArgumentException("base64");
        int pad = s.endsWith("==") ? 2 : (s.endsWith("=") ? 1 : 0);
        byte[] out = new byte[s.length() / 4 * 3 - pad];
        int pos = 0;
        for (int i = 0; i < s.length(); i += 4) {
            int v = 0;
            for (int j = 0; j < 4; j++) {
                char c = s.charAt(i + j);
                int d = c == '=' ? 0 : B64.indexOf(c);
                if (d < 0) throw new IllegalArgumentException("base64");
                v = (v << 6) | d;
            }
            if (pos < out.length) out[pos++] = (byte) (v >> 16);
            if (pos < out.length) out[pos++] = (byte) (v >> 8);
            if (pos < out.length) out[pos++] = (byte) v;
        }
        // Kanonik saja: bit padding tak terpakai harus nol dan '='
        // hanya di akhir. Tanpa ini, mengubah bit padding pada data
        // tersimpan tetap membuka plaintext yang sama (malleability
        // format, lolos dari deteksi tamper).
        if (!b64(out).equals(s)) throw new IllegalArgumentException("base64");
        return out;
    }
}
