package com.chinesetahil.wallet;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;
import java.math.BigInteger;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.text.InputType;
import android.util.Base64;
import android.widget.ImageView;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.util.*;

public class MainActivity extends Activity {
    SharedPreferences prefs;
    String sessionPin;
    BigInteger priv; String pub, address;
    List<String[]> blocks = new ArrayList<>(); // index, prev, hash, nonce, txs(joined ;)
    TextView balanceView, addressView, statusView, historyView;
    EditText toView, amountView;
    static final int DIFFICULTY = 4, REWARD = 50000; // satuan li, 1 CT = 1000 li

    static final String NODE = "http://103.55.38.131:8333";
    String txCanonical(String tx, boolean withSig) {
        String[] f = tx.split("[:>]", -1);
        String pub = f.length > 5 ? f[5] : "";
        String base = "{\"amount\":" + f[2] + ",\"nonce\":" + f[3] + ",\"pubkey\":\"" + pub
            + "\",\"recipient\":\"" + f[1] + "\",\"sender\":\"" + f[0] + "\"";
        if (!withSig) return base + "}";
        String sig = f[0].equals("COINBASE") ? "[]" : "[\"" + f[4].split(",")[0] + "\",\"" + f[4].split(",")[1] + "\"]";
        return base + ",\"sig\":" + sig + "}";
    }
    String txid(String tx) {
        String[] f = tx.split("[:>]", -1);
        String canon = f[0].equals("COINBASE") ? txCanonical(tx, true) : txCanonical(tx, false);
        return Crypto.hex(Crypto.sha256(Crypto.sha256(canon.getBytes())));
    }
    byte[] unhex(String h) {
        byte[] out = new byte[h.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        return out;
    }
    String merkle(String txs) {
        java.util.List<byte[]> layer = new java.util.ArrayList<>();
        for (String tx : txs.split(";")) layer.add(unhex(txid(tx)));
        while (layer.size() > 1) {
            if (layer.size() % 2 == 1) layer.add(layer.get(layer.size() - 1));
            java.util.List<byte[]> next = new java.util.ArrayList<>();
            for (int i = 0; i < layer.size(); i += 2) {
                byte[] both = new byte[64];
                System.arraycopy(layer.get(i), 0, both, 0, 32);
                System.arraycopy(layer.get(i + 1), 0, both, 32, 32);
                next.add(Crypto.sha256(Crypto.sha256(both)));
            }
            layer = next;
        }
        return Crypto.hex(layer.get(0));
    }
    String blockHash(int idx, String prev, long nonce, String txs, long ts, int diff) {
        String head = "{\"difficulty\":" + diff + ",\"index\":" + idx + ",\"merkle_root\":\"" + merkle(txs)
            + "\",\"nonce\":" + nonce + ",\"prev_hash\":\"" + prev + "\",\"timestamp\":" + ts + "}";
        return Crypto.hex(Crypto.sha256(Crypto.sha256(head.getBytes())));
    }
    String http(String method, String path, String body) {
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(NODE + path).openConnection();
            c.setConnectTimeout(5000); c.setReadTimeout(8000);
            c.setRequestMethod(method);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.getOutputStream().write(body.getBytes("UTF-8"));
            }
            if (c.getResponseCode() != 200) return null;
            java.io.InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 10 * 1024 * 1024) return null;  // batas respons node
            }
            return out.toString("UTF-8");
        } catch (Exception e) { return null; }
    }
    String blockJson(String[] b) {
        StringBuilder txs = new StringBuilder();
        for (String tx : b[4].split(";")) {
            String[] f = tx.split("[:>]", -1);
            if (txs.length() > 0) txs.append(",");
            String pub = f.length > 5 ? f[5] : "";
            String sig = f[0].equals("COINBASE") ? "[]" : "[\"" + f[4].split(",")[0] + "\",\"" + f[4].split(",")[1] + "\"]";
            txs.append("{\"sender\":\"").append(f[0]).append("\",\"recipient\":\"").append(f[1])
               .append("\",\"amount\":").append(f[2]).append(",\"nonce\":").append(f[3])
               .append(",\"pubkey\":\"").append(pub).append("\",\"sig\":").append(sig)
               .append(",\"txid\":\"").append(txid(tx)).append("\"}");
        }
        return "{\"index\":" + b[0] + ",\"timestamp\":" + b[5] + ",\"prev_hash\":\"" + b[1]
            + "\",\"txs\":[" + txs + "],\"merkle_root\":\"" + merkle(b[4]) + "\",\"nonce\":" + b[3]
            + ",\"difficulty\":" + b[6] + ",\"hash\":\"" + b[2] + "\"}";
    }
    long strictLong(org.json.JSONObject o, String k) throws Exception {
        Object v = o.get(k);
        if (!(v instanceof Number)) throw new Exception("bukan angka");
        String str = v.toString();
        if (str.contains(".") || str.contains("e") || str.contains("E"))
            throw new Exception("angka tidak bulat");  // float node jahat tidak dipotong diam-diam
        return Long.parseLong(str);
    }
    java.math.BigInteger workOf(java.util.List<String[]> chain) {
        java.math.BigInteger w = java.math.BigInteger.ZERO;
        for (String[] b : chain) {
            try {
                int d = Integer.parseInt(b[6]);
                if (d >= 3 && d <= 8) w = w.add(java.math.BigInteger.valueOf(16).pow(d));
            } catch (Exception ignored) {}
        }
        return w;
    }
    boolean syncNode() {
        String resp = http("GET", "/chain", null);
        if (resp == null) return false;
        try {
            org.json.JSONArray arr = new org.json.JSONObject(resp).getJSONArray("blocks");
            if (arr.length() > 1000000) return false;
            if (arr.length() < blocks.size()) return true;  // rantai lebih pendek: abaikan
            java.util.List<String[]> fresh = new java.util.ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject bl = arr.getJSONObject(i);
                org.json.JSONArray txs = bl.getJSONArray("txs");
                if (txs.length() < 1 || txs.length() > 100) return false;
                StringBuilder ts = new StringBuilder();
                for (int j = 0; j < txs.length(); j++) {
                    org.json.JSONObject t = txs.getJSONObject(j);
                    if (j > 0) ts.append(";");
                    ts.append(t.getString("sender")).append(">").append(t.getString("recipient")).append(":")
                      .append(strictLong(t, "amount")).append(":").append(strictLong(t, "nonce")).append(":");
                    org.json.JSONArray sig = t.getJSONArray("sig");
                    if (sig.length() == 2) ts.append(sig.getString(0)).append(",").append(sig.getString(1));
                    ts.append(":").append(t.optString("pubkey", ""));
                }
                fresh.add(new String[]{String.valueOf(strictLong(bl, "index")), bl.getString("prev_hash"),
                    bl.getString("hash"), String.valueOf(strictLong(bl, "nonce")), ts.toString(),
                    String.valueOf(strictLong(bl, "timestamp")), String.valueOf(strictLong(bl, "difficulty"))});
            }
            // anti-eclipse/fork palsu: hanya terima rantai dengan total work lebih
            // besar dan reorg tidak lebih dalam dari 100 blok (sama seperti node)
            if (workOf(fresh).compareTo(workOf(blocks)) <= 0) return true;
            int common = 0;
            while (common < blocks.size() && common < fresh.size()
                    && blocks.get(common)[2].equals(fresh.get(common)[2])) common++;
            if (blocks.size() - common > 100) return false;
            java.util.List<String[]> old = blocks;
            blocks = fresh;
            if (!validate()) { blocks = old; return false; }
            save();
            return true;
        } catch (Exception e) { return false; }
    }
    boolean postBlock() {
        String resp = http("POST", "/block", blockJson(blocks.get(blocks.size() - 1)));
        return resp != null && resp.contains("\"ok\": true");
    }
    int scheduled(int height) { int h = height / 10000; return h < 16 ? REWARD >> h : 0; }
    long issuedBefore(int height) {
        long total = 0;
        for (int era = 0; era < height / 10000; era++) total += (long) (era < 16 ? REWARD >> era : 0) * 10000;
        return total + (long) scheduled(height) * (height % 10000);
    }
    int blockReward(int height) {
        long remaining = 1000000000L - issuedBefore(height);
        return (int) Math.max(0, Math.min(scheduled(height), remaining));
    }
    String coinbaseTx(String to, int height) { return "COINBASE>" + to + ":" + blockReward(height) + ":" + height + "::"; }
    int nextDifficulty() {
        int n = blocks.size();
        if (n < 11 || n % 10 != 1) return Integer.parseInt(blocks.get(n - 1)[6]);
        long elapsed = Long.parseLong(blocks.get(n - 1)[5]) - Long.parseLong(blocks.get(n - 10)[5]);
        int d = Integer.parseInt(blocks.get(n - 1)[6]);
        if (elapsed < 270) d++;
        else if (elapsed > 1080) d--;
        return Math.max(3, Math.min(8, d));
    }
    void genesis() {
        String txs = coinbaseTx("CTGENESISBURNADDRESS00000000000000", 0);
        long nonce = 0; String h;
        do { h = blockHash(0, "0".repeat(64), nonce, txs, 1735689600L, 4); nonce++; } while (!h.startsWith("0000"));
        blocks.add(new String[]{"0", "0".repeat(64), h, String.valueOf(nonce - 1), txs, "1735689600", "4"});
    }
    void save() {
        StringBuilder sb = new StringBuilder();
        for (String[] b : blocks) sb.append(String.join("\t", b)).append("\n");
        SharedPreferences.Editor ed = prefs.edit().putString("chain", sb.toString());
        if (sessionPin != null) {
            String encNow = prefs.getString("enc_priv", null);
            if (encNow == null || !encNow.startsWith("v2:"))
                ed.putString("enc_priv", encryptPriv(sessionPin));  // migrasi format lama ke v2
            ed.remove("priv");
        } else {
            ed.remove("priv");  // private key tidak pernah ditulis polos ke penyimpanan
        }
        ed.apply();
    }
    static final int PIN_ITERATIONS = 60000;
    byte[] pinKey(String pin, byte[] salt) throws Exception { return pinKey(pin, salt, 20000); }
    byte[] pinKey(String pin, byte[] salt, int iterations) throws Exception {
        // PBKDF2-HmacSHA256 manual: algoritma bawaan tidak ada di Android lama
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(pin.getBytes("UTF-8"), "HmacSHA256"));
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
    byte[] xorStream(byte[] key, byte[] iv, byte[] data) {
        byte[] out = new byte[data.length];
        int pos = 0, counter = 0;
        while (pos < data.length) {
            byte[] seed = new byte[key.length + iv.length + 4];
            System.arraycopy(key, 0, seed, 0, key.length);
            System.arraycopy(iv, 0, seed, key.length, iv.length);
            seed[seed.length - 1] = (byte) counter++;
            byte[] ks = Crypto.sha256(seed);
            for (int i = 0; i < ks.length && pos < data.length; i++, pos++) out[pos] = (byte) (data[pos] ^ ks[i]);
        }
        return out;
    }
    byte[] hmacSha256(byte[] key, byte[] data) throws Exception {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }
    String encryptPriv(String pin) { return encryptText(pin, String.format("%064x", priv)); }
    String encryptText(String pin, String plainText) {
        try {
            // format v2: AES/CBC + HmacSHA256 encrypt-then-MAC, kunci enc/mac terpisah
            byte[] salt = new byte[32]; new SecureRandom().nextBytes(salt);
            byte[] iv = new byte[16]; new SecureRandom().nextBytes(iv);
            byte[] encKey = pinKey(pin, Crypto.cat(salt, "enc".getBytes("UTF-8")), PIN_ITERATIONS);
            byte[] macKey = pinKey(pin, Crypto.cat(salt, "mac".getBytes("UTF-8")), PIN_ITERATIONS);
            byte[] plain = plainText.getBytes("UTF-8");
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(encKey, "AES"),
                        new javax.crypto.spec.IvParameterSpec(iv));
            byte[] ct = cipher.doFinal(plain);
            byte[] head = ("v2:" + PIN_ITERATIONS + ":").getBytes("UTF-8");
            byte[] tag = hmacSha256(macKey, Crypto.cat(head, salt, iv, ct));
            java.util.Arrays.fill(encKey, (byte) 0); java.util.Arrays.fill(macKey, (byte) 0);
            java.util.Arrays.fill(plain, (byte) 0);
            return "v2:" + PIN_ITERATIONS + ":" + Base64.encodeToString(salt, 2) + ":"
                + Base64.encodeToString(iv, 2) + ":" + Base64.encodeToString(ct, 2) + ":"
                + Base64.encodeToString(tag, 2);
        } catch (Exception e) {
            // fallback format lama bila AES tidak tersedia di HP lama
            try {
                byte[] salt = new byte[16]; new SecureRandom().nextBytes(salt);
                byte[] iv = new byte[16]; new SecureRandom().nextBytes(iv);
                byte[] key = pinKey(pin, salt);
                byte[] plain = plainText.getBytes("UTF-8");
                byte[] ct = xorStream(key, iv, plain);
                byte[] tag = Crypto.sha256((Crypto.hex(key) + Crypto.hex(ct)).getBytes("UTF-8"));
                return Base64.encodeToString(salt, 2) + ":" + Base64.encodeToString(iv, 2) + ":"
                    + Base64.encodeToString(ct, 2) + ":" + Base64.encodeToString(tag, 2);
            } catch (Exception e2) { throw new RuntimeException(e2); }
        }
    }
    String decryptPriv(String pin, String stored) { return decryptText(pin, stored); }
    String decryptText(String pin, String stored) {
        try {
            String[] parts = stored.split(":");
            if (parts.length == 6 && parts[0].equals("v2")) {
                int iterations = Integer.parseInt(parts[1]);
                if (iterations < 10000 || iterations > 1000000) return null;
                byte[] salt = Base64.decode(parts[2], 2), iv = Base64.decode(parts[3], 2),
                       ct = Base64.decode(parts[4], 2), tag = Base64.decode(parts[5], 2);
                if (salt.length != 32 || iv.length != 16 || tag.length != 32) return null;
                byte[] macKey = pinKey(pin, Crypto.cat(salt, "mac".getBytes("UTF-8")), iterations);
                byte[] head = ("v2:" + iterations + ":").getBytes("UTF-8");
                byte[] expect = hmacSha256(macKey, Crypto.cat(head, salt, iv, ct));
                java.util.Arrays.fill(macKey, (byte) 0);
                if (!java.security.MessageDigest.isEqual(tag, expect)) return null;
                byte[] encKey = pinKey(pin, Crypto.cat(salt, "enc".getBytes("UTF-8")), iterations);
                Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(encKey, "AES"),
                            new javax.crypto.spec.IvParameterSpec(iv));
                byte[] plain = cipher.doFinal(ct);
                java.util.Arrays.fill(encKey, (byte) 0);
                String hex = new String(plain, "UTF-8");
                java.util.Arrays.fill(plain, (byte) 0);
                return hex;
            }
            if (parts.length != 4) return null;
            byte[] salt = Base64.decode(parts[0], 2), iv = Base64.decode(parts[1], 2),
                   ct = Base64.decode(parts[2], 2), tag = Base64.decode(parts[3], 2);
            byte[] key = pinKey(pin, salt);
            byte[] expect = Crypto.sha256((Crypto.hex(key) + Crypto.hex(ct)).getBytes("UTF-8"));
            if (!java.security.MessageDigest.isEqual(tag, expect)) return null;
            return new String(xorStream(key, iv, ct), "UTF-8");
        } catch (Exception e) { return null; }
    }
    void load(String privHex) {
        String p = privHex != null ? privHex : prefs.getString("priv", null);
        priv = p == null ? Crypto.newPriv() : new BigInteger(p, 16);
        if (priv.signum() <= 0 || priv.compareTo(Crypto.N) >= 0) priv = Crypto.newPriv();
        pub = Crypto.pubHex(priv); address = Crypto.addressOf(pub);
        if (!prefs.getBoolean("net_v4", false)) {
            prefs.edit().remove("chain").putBoolean("net_v4", true).apply();
        }
        String chain = prefs.getString("chain", null);
        if (chain == null) { genesis(); save(); }
        else for (String line : chain.split("\n")) if (!line.isEmpty()) blocks.add(line.split("\t", -1));
    }
    Map<String, Long> balances() {
        Map<String, Long> bal = new HashMap<>();
        for (String[] b : blocks) for (String tx : b[4].split(";")) {
            String[] f = tx.split("[:>]", -1);
            long amt = Long.parseLong(f[2]);
            if (!f[0].equals("COINBASE")) bal.put(f[0], bal.getOrDefault(f[0], 0L) - amt);
            bal.put(f[1], bal.getOrDefault(f[1], 0L) + amt);
        }
        return bal;
    }
    long balance() { return balances().getOrDefault(address, 0L); }
    long nextNonce() {
        long n = 0;
        for (String[] b : blocks) for (String tx : b[4].split(";")) {
            String[] f = tx.split("[:>]", -1);
            if (f[0].equals(address)) n = Math.max(n, Long.parseLong(f[3]) + 1);
        }
        return n;
    }
    boolean validate() {
        try {
            if (blocks.isEmpty()) return false;
            Map<String, Long> bal = new HashMap<>(), nonces = new HashMap<>();
            java.util.Set<String> seenTxids = new java.util.HashSet<>();
            for (int i = 0; i < blocks.size(); i++) {
                String[] b = blocks.get(i);
                if (b.length != 7 || Integer.parseInt(b[0]) != i) return false;
                long ts = Long.parseLong(b[5]), nonce = Long.parseLong(b[3]);
                int diff = Integer.parseInt(b[6]);
                if (diff < 3 || diff > 8 || nonce < 0 || ts < 1735689600L) return false;
                if (ts > System.currentTimeMillis() / 1000 + 7200) return false;
                if (i == 0 && !b[2].equals("00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18")) return false;
                if (i > 0 && !b[1].equals(blocks.get(i - 1)[2])) return false;
                if (i > 0) {
                    java.util.List<Long> prev = new java.util.ArrayList<>();
                    for (int j = Math.max(0, i - 11); j < i; j++) prev.add(Long.parseLong(blocks.get(j)[5]));
                    java.util.Collections.sort(prev);
                    if (ts < prev.get(prev.size() / 2)) return false;  // median-time-past
                    int expect;
                    if (i < 11 || i % 10 != 1) expect = Integer.parseInt(blocks.get(i - 1)[6]);
                    else {
                        long elapsed = Long.parseLong(blocks.get(i - 1)[5]) - Long.parseLong(blocks.get(i - 10)[5]);
                        expect = Integer.parseInt(blocks.get(i - 1)[6]);
                        if (elapsed < 270) expect++; else if (elapsed > 1080) expect--;
                        expect = Math.max(3, Math.min(8, expect));
                    }
                    if (diff != expect) return false;
                }
                if (!blockHash(i, b[1], nonce, b[4], ts, diff).equals(b[2])) return false;
                if (!b[2].startsWith("0".repeat(diff))) return false;
                String[] txs = b[4].split(";", -1);
                if (txs.length < 1 || txs.length > 100) return false;
                for (int j = 0; j < txs.length; j++) {
                    String[] f = txs[j].split("[:>]", -1);
                    if (f.length != 6) return false;
                    long amt = Long.parseLong(f[2]), tn = Long.parseLong(f[3]);
                    if (!seenTxids.add(txid(txs[j]))) return false;
                    if (j == 0) {
                        if (!f[0].equals("COINBASE") || amt != blockReward(i) || tn != i
                                || !f[4].isEmpty() || !f[5].isEmpty()) return false;
                        if (i > 0 && !Crypto.validAddress(f[1])) return false;
                        // coinbase dikreditkan SESUDAH tx blok ini (sama seperti node):
                        // reward tidak bisa dibelanjakan di blok yang sama
                    } else {
                        if (f[0].equals("COINBASE") || !Crypto.validAddress(f[0]) || !Crypto.validAddress(f[1])) return false;
                        if (amt <= 0 || amt > 1000000000L || tn < 0) return false;
                        if (f[5].length() != 66 || !Crypto.addressOf(f[5]).equals(f[0])) return false;
                        String[] sig = f[4].split(",", -1);
                        if (sig.length != 2 || !Crypto.verify(f[5], unhex(txid(txs[j])), sig[0], sig[1])) return false;
                        if (tn != nonces.getOrDefault(f[0], 0L)) return false;
                        if (bal.getOrDefault(f[0], 0L) < amt) return false;
                        bal.put(f[0], bal.get(f[0]) - amt);
                        bal.put(f[1], bal.getOrDefault(f[1], 0L) + amt);
                        nonces.put(f[0], tn + 1);
                    }
                }
                String[] cb = txs[0].split("[:>]", -1);
                bal.put(cb[1], bal.getOrDefault(cb[1], 0L) + Long.parseLong(cb[2]));
            }
            return true;
        } catch (Exception e) { return false; }
    }
    void mineBlock(String extraTx) {
        int idx = blocks.size();
        String prev = blocks.get(idx - 1)[2];
        String txs = coinbaseTx(address, idx) + (extraTx == null ? "" : ";" + extraTx);
        long ts = System.currentTimeMillis() / 1000;
        int diff = nextDifficulty();
        long nonce = 0; String h;
        String root = merkle(txs);
        do {
            String head = "{\"difficulty\":" + diff + ",\"index\":" + idx + ",\"merkle_root\":\"" + root
                + "\",\"nonce\":" + nonce + ",\"prev_hash\":\"" + prev + "\",\"timestamp\":" + ts + "}";
            h = Crypto.hex(Crypto.sha256(Crypto.sha256(head.getBytes())));
            nonce++;
        } while (!h.startsWith("0".repeat(diff)));
        blocks.add(new String[]{String.valueOf(idx), prev, h, String.valueOf(nonce - 1), txs, String.valueOf(ts), String.valueOf(diff)});
        save();
    }
    void refresh() {
        balanceView.setText(String.format(java.util.Locale.US, "%.3f", balance() / 1000.0).replaceAll("0+$", "").replaceAll("\\.$", "") + " CT");
        addressView.setText(address);
        StringBuilder sb = new StringBuilder();
        sb.append("Transaksi lu:\n");
        boolean ada = false;
        for (int i = blocks.size() - 1; i >= 0; i--) {
            for (String tx : blocks.get(i)[4].split(";")) {
                String[] f = tx.split("[:>]", -1);
                String amt = String.format(java.util.Locale.US, "%.3f", Long.parseLong(f[2]) / 1000.0).replaceAll("0+$", "").replaceAll("\\.$", "");
                if (f[0].equals("COINBASE") && f[1].equals(address)) {
                    sb.append("+").append(amt).append(" CT  mining blok #").append(i).append("\n"); ada = true;
                } else if (f[0].equals(address)) {
                    sb.append("-").append(amt).append(" CT  kirim ke ").append(f[1].substring(0, 10)).append("...\n"); ada = true;
                } else if (f[1].equals(address)) {
                    sb.append("+").append(amt).append(" CT  terima dari ").append(f[0].substring(0, 10)).append("...\n"); ada = true;
                }
            }
        }
        if (!ada) sb.append("Belum ada transaksi masuk atau keluar.\n");
        sb.append("\nTinggi blok: ").append(blocks.size() - 1)
          .append("   Rantai valid: ").append(validate() ? "YA" : "TIDAK").append("\n\n");
        for (int i = blocks.size() - 1; i >= 0 && i > blocks.size() - 16; i--) {
            String[] b = blocks.get(i);
            sb.append("#").append(b[0]).append("  ").append(b[2].substring(0, 20)).append("...\n");
            for (String tx : b[4].split(";")) {
                String[] f = tx.split("[:>]", -1);
                sb.append("   ").append(f[0].length() > 14 ? f[0].substring(0, 14) + ".." : f[0])
                  .append(" -> ").append(f[1].length() > 14 ? f[1].substring(0, 14) + ".." : f[1])
                  .append(" : ").append(String.format(java.util.Locale.US, "%.3f", Long.parseLong(f[2]) / 1000.0).replaceAll("0+$", "").replaceAll("\\.$", "")).append(" CT\n");
            }
        }
        historyView.setText(sb.toString());
    }
    TextView label(String t, int size, int color) {
        TextView v = new TextView(this); v.setText(t); v.setTextSize(size); v.setTextColor(color);
        v.setPadding(0, 14, 0, 4); return v;
    }
    GradientDrawable glass(int fill, float radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{fill, Color.argb(70, 255, 255, 255), fill});
        g.setCornerRadius(radius);
        g.setStroke(2, Color.argb(140, 255, 255, 255));
        return g;
    }
    LinearLayout panel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(40, 28, 40, 36);
        p.setBackground(glass(Color.argb(46, 255, 255, 255), 56f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, 18, 0, 18); p.setLayoutParams(lp);
        return p;
    }
    Button button(String t) {
        Button b = new Button(this); b.setText(t); b.setTextColor(Color.WHITE);
        b.setAllCaps(false); b.setTextSize(16);
        b.setBackground(glass(Color.argb(90, 40, 200, 140), 60f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, 14, 0, 14); b.setLayoutParams(lp);
        return b;
    }
    LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }
    TextView text(String t, int size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t); v.setTextSize(size); v.setTextColor(color);
        if (bold) v.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return v;
    }
    GradientDrawable solid(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(radius);
        return g;
    }
    Button pill(String t, int bg, int fg) {
        Button b = new Button(this);
        b.setText(t); b.setTextColor(fg); b.setAllCaps(false); b.setTextSize(15);
        b.setBackground(solid(bg, 40f));
        b.setPadding(0, 26, 0, 26);
        return b;
    }
    LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(44, 40, 44, 44);
        GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{Color.argb(72, 255, 255, 255), Color.argb(28, 255, 255, 255), Color.argb(52, 255, 255, 255)});
        glass.setCornerRadius(56f);
        glass.setStroke(2, Color.argb(110, 255, 255, 255));
        c.setBackground(glass);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, 14, 0, 14); c.setLayoutParams(lp);
        return c;
    }
    void copy(String label, String value, String toast) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText(label, value));
        Toast.makeText(this, toast, Toast.LENGTH_SHORT).show();
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                             android.view.WindowManager.LayoutParams.FLAG_SECURE);
        prefs = getSharedPreferences("ctwallet", MODE_PRIVATE);
        int bg = Color.rgb(13, 15, 20), cardBg = Color.rgb(23, 26, 33);
        int green = Color.rgb(212, 175, 55), muted = Color.rgb(158, 152, 140);  // aksen emas tahil

        ScrollView scroll = new ScrollView(this);
        GradientDrawable aurora = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.rgb(16, 15, 13), Color.rgb(10, 10, 11), Color.rgb(13, 12, 10)});
        scroll.setBackground(aurora);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(44, 56, 44, 56);
        scroll.addView(root);

        LinearLayout header = row();
        TextView avatar = text("ZQ", 16, Color.BLACK, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(solid(green, 60f));
        header.addView(avatar, new LinearLayout.LayoutParams(104, 104));
        LinearLayout htext = new LinearLayout(this);
        htext.setOrientation(LinearLayout.VERTICAL);
        htext.setPadding(28, 0, 0, 0);
        htext.addView(text("ZQWallet", 20, Color.WHITE, true));
        htext.addView(text("ChineseTahil Network", 13, muted, false));
        header.addView(htext);
        root.addView(header);

        LinearLayout bal = card();
        ImageView sycee = new ImageView(this);
        sycee.setImageResource(R.drawable.ct_sycee);
        sycee.setScaleType(ImageView.ScaleType.CENTER_CROP);
        LinearLayout.LayoutParams syceeLp = new LinearLayout.LayoutParams(-1, 300);
        syceeLp.setMargins(0, 0, 0, 28);
        sycee.setLayoutParams(syceeLp);
        bal.addView(sycee);
        bal.addView(text("Total saldo", 14, muted, false));
        balanceView = text("0 CT", 48, Color.WHITE, true);
        bal.addView(balanceView);
        addressView = text("memuat wallet...", 13, muted, false);
        addressView.setPadding(0, 10, 0, 0);
        bal.addView(addressView);
        addressView.setOnClickListener(v -> { if (address != null) copy("alamat", address, "Alamat tersalin"); });
        root.addView(bal);

        LinearLayout actions = row();
        String[] names = {"Kirim", "Terima", "Scan", "Explorer"};
        Button[] actionBtns = new Button[4];
        for (int i = 0; i < 4; i++) {
            Button b = pill(names[i], i == 0 ? green : cardBg, i == 0 ? Color.BLACK : Color.WHITE);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(i == 0 ? 0 : 8, 10, i == 3 ? 0 : 8, 10);
            b.setLayoutParams(lp);
            actions.addView(b);
            actionBtns[i] = b;
        }
        root.addView(actions);

        LinearLayout assets = card();
        assets.addView(text("Aset", 17, Color.WHITE, true));
        String[][] rows = {
            {"CT", "ChineseTahil", "saldo di atas"},
            {"BTC", "Bitcoin", "belum terhubung"},
            {"ETH", "Ethereum", "belum terhubung"},
            {"USDT", "Tether", "belum terhubung"}
        };
        for (String[] r : rows) {
            LinearLayout line = row();
            line.setPadding(0, 24, 0, 24);
            TextView coin = text(r[0], 13, Color.WHITE, true);
            coin.setGravity(Gravity.CENTER);
            coin.setBackground(solid(Color.rgb(38, 43, 54), 60f));
            line.addView(coin, new LinearLayout.LayoutParams(96, 96));
            LinearLayout lt = new LinearLayout(this);
            lt.setOrientation(LinearLayout.VERTICAL);
            lt.setPadding(26, 0, 0, 0);
            lt.addView(text(r[1], 16, Color.WHITE, true));
            lt.addView(text(r[2], 13, muted, false));
            line.addView(lt);
            assets.addView(line);
        }
        root.addView(assets);

        LinearLayout sendCard = card();
        sendCard.addView(text("Kirim CT", 17, Color.WHITE, true));
        toView = new EditText(this);
        toView.setHint("Alamat tujuan"); toView.setTextColor(Color.WHITE);
        toView.setHintTextColor(muted); toView.setBackground(solid(Color.rgb(15, 17, 23), 24f));
        toView.setPadding(32, 30, 32, 30);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.setMargins(0, 22, 0, 14); toView.setLayoutParams(tlp);
        sendCard.addView(toView);
        amountView = new EditText(this);
        amountView.setHint("Jumlah CT, contoh 0.5"); amountView.setTextColor(Color.WHITE);
        amountView.setHintTextColor(muted); amountView.setBackground(solid(Color.rgb(15, 17, 23), 24f));
        amountView.setPadding(32, 30, 32, 30); amountView.setInputType(8194);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.setMargins(0, 0, 0, 22); amountView.setLayoutParams(alp);
        sendCard.addView(amountView);
        Button scan = pill("Scan QR alamat", cardBg, Color.WHITE);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.setMargins(0, 0, 0, 14); scan.setLayoutParams(slp);
        sendCard.addView(scan);
        scan.setOnClickListener(v -> {
            if (checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                startActivityForResult(new Intent(this, ScanActivity.class), 7);
            } else {
                requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 8);
            }
        });
        Button send = pill("Kirim sekarang", green, Color.BLACK);
        sendCard.addView(send, new LinearLayout.LayoutParams(-1, -2));
        root.addView(sendCard);

        statusView = text("", 14, Color.rgb(255, 200, 90), false);
        statusView.setPadding(6, 8, 6, 8);
        root.addView(statusView);

        LinearLayout exCard = card();
        exCard.addView(text("Riwayat blok", 17, Color.WHITE, true));
        historyView = text("", 13, muted, false);
        historyView.setPadding(0, 16, 0, 0);
        exCard.addView(historyView);
        root.addView(exCard);

        Button backup = pill("Salin private key", cardBg, Color.WHITE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.setMargins(0, 14, 0, 0); backup.setLayoutParams(blp);
        root.addView(backup);
        Button seedBtn = pill("Seed phrase 12 kata", cardBg, Color.WHITE);
        LinearLayout.LayoutParams seedLp = new LinearLayout.LayoutParams(-1, -2);
        seedLp.setMargins(0, 14, 0, 0); seedBtn.setLayoutParams(seedLp);
        root.addView(seedBtn);
        seedBtn.setOnClickListener(v -> seedMenu());
        TextView warn = text("Private key dan seed phrase itu kunci wallet lu. Jangan pernah bagikan ke siapa pun.", 12, muted, false);
        warn.setPadding(6, 18, 6, 0);
        root.addView(warn);

        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.addView(scroll);
        LinearLayout nav = row();
        GradientDrawable navGlass = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(90, 255, 255, 255), Color.argb(40, 255, 255, 255)});
        navGlass.setCornerRadius(48f);
        navGlass.setStroke(2, Color.argb(100, 255, 255, 255));
        nav.setBackground(navGlass);
        nav.setPadding(10, 18, 10, 26);
        String[] tabs = {"Beranda", "Kirim", "Terima", "Riwayat"};
        for (int i = 0; i < tabs.length; i++) {
            Button t = pill(tabs[i], Color.TRANSPARENT, i == 0 ? green : muted);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            t.setLayoutParams(lp);
            final int idx = i;
            t.setOnClickListener(v -> {
                if (idx == 0) scroll.post(() -> scroll.smoothScrollTo(0, 0));
                else if (idx == 1) { scroll.post(() -> scroll.smoothScrollTo(0, sendCard.getTop())); toView.requestFocus(); }
                else if (idx == 2) { if (address != null) showQr(); }
                else scroll.post(() -> scroll.smoothScrollTo(0, exCard.getTop()));
            });
            nav.addView(t);
        }
        android.widget.FrameLayout.LayoutParams nlp = new android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        nlp.setMargins(28, 0, 28, 28);
        frame.addView(nav, nlp);
        root.setPadding(44, 56, 44, 220);
        setContentView(frame);
        statusView.setText("Memuat wallet...");
        String lastCrash = prefs.getString("last_crash", null);
        if (lastCrash != null) {
            prefs.edit().remove("last_crash").apply();
            statusView.setText("Crash terakhir: " + lastCrash);
        }
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            prefs.edit().putString("last_crash", e.getClass().getSimpleName() + ": " + e.getMessage()).commit();
            System.exit(1);
        });
        askPin();

        actionBtns[0].setOnClickListener(v -> toView.requestFocus());
        actionBtns[1].setOnClickListener(v -> {
            if (address == null) { statusView.setText("Tunggu wallet selesai dimuat."); return; }
            showQr();
        });
        actionBtns[2].setOnClickListener(v -> {
            if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 7);
            } else {
                startActivityForResult(new Intent(this, ScanActivity.class), 7);
            }
        });
        actionBtns[3].setOnClickListener(v -> scroll.post(() -> scroll.smoothScrollTo(0, exCard.getTop())));
        send.setOnClickListener(v -> {
            if (address == null) { statusView.setText("Tunggu wallet selesai dimuat."); return; }
            String to = toView.getText().toString().trim();
            long amt;
            try {
                String amtText = amountView.getText().toString().trim().replace(",", ".");
                int dot = amtText.indexOf('.');
                String whole = dot < 0 ? amtText : amtText.substring(0, dot);
                String frac = dot < 0 ? "" : amtText.substring(dot + 1);
                if (frac.length() > 3 || (whole.isEmpty() && frac.isEmpty())
                        || !whole.matches("[0-9]*") || !frac.matches("[0-9]*"))
                    throw new NumberFormatException();
                long w = whole.isEmpty() ? 0 : Long.parseLong(whole);
                long f = frac.isEmpty() ? 0 : Long.parseLong((frac + "000").substring(0, 3));
                if (w > 1000000) throw new NumberFormatException();
                amt = w * 1000 + f;
            } catch (Exception e) { statusView.setText("Jumlahnya isi angka dulu, maks 3 desimal."); return; }
            if (!Crypto.validAddress(to)) { statusView.setText("Alamat tujuan tidak valid."); return; }
            if (amt <= 0 || amt > balance()) { statusView.setText("Saldo tidak cukup."); return; }
            new AlertDialog.Builder(this)
                .setTitle("Konfirmasi kirim")
                .setMessage("Kirim " + (amt / 1000) + "." + String.format("%03d", amt % 1000) + " CT ke alamat lengkap ini:\n" + to + "\n\nPeriksa tiap karakternya. Transaksi blockchain tidak bisa dibatalkan.")
                .setPositiveButton("Ya, kirim", (d, w) -> doSend(to, amt, send))
                .setNegativeButton("Batal", null)
                .show();
            return;
        });
        backup.setOnClickListener(v -> {
            if (priv == null) { statusView.setText("Tunggu wallet selesai dimuat."); return; }
            new AlertDialog.Builder(this).setTitle("Salin private key?")
                .setMessage("Siapa pun yang punya private key ini bisa mengambil isi wallet lu. "
                    + "Clipboard bisa dibaca aplikasi lain. Lanjut hanya untuk backup sendiri.")
                .setPositiveButton("Ya, salin", (d, w) ->
                    copy("priv", String.format("%064x", priv), "Private key tersalin. Jangan bagikan."))
                .setNegativeButton("Batal", null).show();
        });
    }
    void doSend(String to, long amt, Button send) {
            long nonce = nextNonce();
            String body = address + ">" + to + ":" + amt + ":" + nonce + ":," + ":" + pub;
            byte[] digest = unhex(txid(body));
            String[] sig = Crypto.sign(priv, digest);
            if (!Crypto.verify(pub, digest, sig[0], sig[1])) { statusView.setText("Tanda tangan gagal."); return; }
            String tx = address + ">" + to + ":" + amt + ":" + nonce + ":" + sig[0] + "," + sig[1] + ":" + pub;
            send.setEnabled(false); statusView.setText("Mengirim ke node...");
            new Thread(() -> {
              try {
                String[] f = tx.split("[:>]", -1);
                String json = "{\"sender\":\"" + f[0] + "\",\"recipient\":\"" + f[1] + "\",\"amount\":" + f[2]
                    + ",\"nonce\":" + f[3] + ",\"pubkey\":\"" + f[5] + "\",\"sig\":[\"" + f[4].split(",")[0]
                    + "\",\"" + f[4].split(",")[1] + "\"],\"txid\":\"" + txid(tx) + "\"}";
                String resp = http("POST", "/tx", json);
                boolean ok = resp != null && resp.contains("\"ok\": true");
                runOnUiThread(() -> { send.setEnabled(true); statusView.setText(ok ? "Transaksi masuk mempool node, menunggu blok penambang." : "Node menolak transaksi."); refresh(); });
              } catch (Exception e) {
                runOnUiThread(() -> { send.setEnabled(true); statusView.setText("Kirim gagal: " + e.getMessage()); });
              }
            }).start();
    }

    void startWallet(String privHex) {
        new Thread(() -> {
            load(privHex);
            boolean online = syncNode();
            if (sessionPin != null) save();
            runOnUiThread(() -> { statusView.setText(online ? "Node online, rantai tersinkron." : "Node offline, mode lokal."); refresh(); });
        }).start();
    }
    void askPin() {
        String enc = prefs.getString("enc_priv", null);
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setHint("PIN 6 angka");
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle(enc == null ? "Buat PIN wallet" : "Masukkan PIN");
        b.setMessage(enc == null
            ? "PIN ini mengenkripsi private key lu. Kalau lupa, wallet tidak bisa dibuka lagi."
            : "PIN buat membuka wallet lu.");
        b.setView(input);
        b.setCancelable(false);
        b.setPositiveButton("Buka", (d, w) -> {
            String pin = input.getText().toString().trim();
            if (!pin.matches("[0-9]{6}")) { statusView.setText("PIN harus 6 angka."); askPin(); return; }
            if (enc == null) {
                sessionPin = pin;
                startWallet(null);
            } else {
                long lockUntil = prefs.getLong("pin_lock_until", 0);
                if (System.currentTimeMillis() < lockUntil) {
                    statusView.setText("Terlalu banyak PIN salah. Coba lagi nanti.");
                    return;
                }
                statusView.setText("Membuka wallet...");
                new Thread(() -> {
                String hex = decryptPriv(pin, enc);
                runOnUiThread(() -> {
                if (hex == null) {
                    int fails = prefs.getInt("pin_fails", 0) + 1;
                    SharedPreferences.Editor ed = prefs.edit().putInt("pin_fails", fails);
                    if (fails >= 5) {
                        ed.putLong("pin_lock_until", System.currentTimeMillis() + 5 * 60 * 1000).putInt("pin_fails", 0);
                        statusView.setText("PIN salah 5 kali. Wallet dikunci 5 menit.");
                    } else {
                        statusView.setText("PIN salah. Sisa percobaan: " + (5 - fails));
                    }
                    ed.apply();
                    askPin();
                    return;
                }
                prefs.edit().putInt("pin_fails", 0).apply();
                sessionPin = pin;
                startWallet(hex);
                });
                }).start();
            }
        });
        b.show();
    }
    long pausedAt = 0;
    @Override protected void onPause() { super.onPause(); pausedAt = System.currentTimeMillis(); }
    @Override protected void onResume() {
        super.onResume();
        if (pausedAt > 0 && priv != null && System.currentTimeMillis() - pausedAt > 2 * 60 * 1000) {
            priv = null; sessionPin = null; recreate();  // auto-lock 2 menit
        }
    }
    void seedMenu() {
        if (priv == null || sessionPin == null) { statusView.setText("Tunggu wallet selesai dimuat."); return; }
        boolean hasSeed = prefs.getString("enc_seed", null) != null;
        String[] items = hasSeed
            ? new String[]{"Lihat seed phrase", "Pulihkan dari seed phrase lain"}
            : new String[]{"Buat seed phrase baru (alamat baru)", "Pulihkan dari seed phrase",
                           "Tetap pakai wallet lama"};
        new AlertDialog.Builder(this).setTitle("Seed phrase")
            .setMessage(hasSeed ? "Wallet ini sudah punya seed phrase."
                : "Wallet lama lu tetap bisa dipakai dan dananya tidak hilang. "
                + "Seed phrase baru membuat alamat baru; dana di alamat lama tetap di sana "
                + "dan bisa lu kirim sendiri ke alamat baru bila mau.")
            .setItems(items, (d, w) -> {
                if (hasSeed && w == 0) showSeed();
                else if (w == 0 && !hasSeed) createSeed();
                else if (w == 1 || (hasSeed && w == 1)) importSeed();
            }).show();
    }
    void showSeed() {
        new Thread(() -> {
            String seed = decryptText(sessionPin, prefs.getString("enc_seed", ""));
            runOnUiThread(() -> {
                if (seed == null) { statusView.setText("Seed tidak bisa dibuka."); return; }
                new AlertDialog.Builder(this).setTitle("Seed phrase lu")
                    .setMessage(numbered(seed) + "\n\nTulis di kertas. Jangan screenshot, jangan bagikan. "
                        + "Siapa pun yang punya 12 kata ini bisa mengambil isi wallet.")
                    .setPositiveButton("Tutup", null).show();
            });
        }).start();
    }
    String numbered(String seed) {
        String[] w = seed.split(" ");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < w.length; i++)
            sb.append(i + 1).append(". ").append(w[i]).append(i % 3 == 2 ? "\n" : "   ");
        return sb.toString();
    }
    void createSeed() {
        String seed = Bip39.generate();
        new AlertDialog.Builder(this).setTitle("Catat 12 kata ini")
            .setMessage(numbered(seed) + "\n\nTulis di kertas sekarang. Jangan screenshot, jangan simpan di chat. "
                + "Kalau kertas ini hilang dan HP rusak, wallet tidak bisa dipulihkan.")
            .setPositiveButton("Sudah dicatat", (d, w) -> confirmSeed(seed))
            .setNegativeButton("Batal", null).show();
    }
    void confirmSeed(String seed) {
        String[] w = seed.split(" ");
        java.security.SecureRandom r = new java.security.SecureRandom();
        final int a = r.nextInt(12); int bTmp;
        do { bTmp = r.nextInt(12); } while (bTmp == a); final int b = bTmp;
        EditText input = new EditText(this);
        input.setHint("kata ke-" + (a + 1) + " lalu kata ke-" + (b + 1) + ", pisah spasi");
        new AlertDialog.Builder(this).setTitle("Konfirmasi catatan")
            .setMessage("Ketik kata ke-" + (a + 1) + " dan kata ke-" + (b + 1) + " dari catatan lu.")
            .setView(input)
            .setPositiveButton("Aktifkan", (d, x) -> {
                String[] ans = input.getText().toString().trim().toLowerCase().split("\\s+");
                if (ans.length == 2 && ans[0].equals(w[a]) && ans[1].equals(w[b])) activateSeed(seed);
                else statusView.setText("Kata konfirmasi salah. Seed belum diaktifkan, coba lagi dari menu seed.");
            }).setNegativeButton("Batal", null).show();
    }
    void importSeed() {
        EditText input = new EditText(this);
        input.setHint("12 kata seed phrase, pisah spasi");
        new AlertDialog.Builder(this).setTitle("Pulihkan wallet")
            .setMessage("Masukkan 12 kata seed phrase. Alamat wallet akan berganti ke alamat dari seed ini; "
                + "dana di alamat sebelumnya tetap di alamat itu.")
            .setView(input)
            .setPositiveButton("Pulihkan", (d, x) -> {
                String seed = input.getText().toString().trim().toLowerCase().replaceAll("\\s+", " ");
                if (!Bip39.valid(seed)) { statusView.setText("Seed phrase tidak valid, periksa lagi kata dan urutannya."); return; }
                activateSeed(seed);
            }).setNegativeButton("Batal", null).show();
    }
    void activateSeed(String seed) {
        statusView.setText("Mengaktifkan alamat dari seed...");
        new Thread(() -> {
            BigInteger derived = Bip39.derivePriv(seed);
            String oldAddress = address;
            priv = derived; pub = Crypto.pubHex(priv); address = Crypto.addressOf(pub);
            prefs.edit().putString("enc_seed", encryptText(sessionPin, seed))
                .putString("enc_priv", encryptPriv(sessionPin)).apply();
            boolean online = syncNode();
            runOnUiThread(() -> {
                statusView.setText("Alamat seed aktif: " + address
                    + (oldAddress != null && !oldAddress.equals(address)
                        ? "\nAlamat lama " + oldAddress + " tetap ada; kirim dananya ke alamat baru bila mau pindah." : ""));
                refresh();
            });
        }).start();
    }
    void showQr() {
        try {
            BitMatrix matrix = new QRCodeWriter().encode(address, BarcodeFormat.QR_CODE, 640, 640);
            Bitmap bmp = Bitmap.createBitmap(640, 640, Bitmap.Config.RGB_565);
            for (int x = 0; x < 640; x++) for (int y = 0; y < 640; y++)
                bmp.setPixel(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
            ImageView img = new ImageView(this);
            img.setImageBitmap(bmp);
            new AlertDialog.Builder(this)
                .setTitle("Alamat penerimaan")
                .setMessage(address)
                .setView(img)
                .setPositiveButton("Salin alamat", (d, w) -> copy("alamat", address, "Alamat tersalin"))
                .setNegativeButton("Tutup", null)
                .show();
        } catch (Exception e) { statusView.setText("QR gagal dibuat."); }
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 7 && res == RESULT_OK && data != null) {
            String text = data.getStringExtra("result");
            if (text != null) {
                toView.setText(text.trim());
                statusView.setText("Alamat dari QR masuk ke form kirim.");
            }
        }
    }
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == 8 && grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
            startActivityForResult(new Intent(this, ScanActivity.class), 7);
        } else if (req == 8) {
            statusView.setText("Izin kamera ditolak, scan QR tidak bisa jalan.");
        }
    }
}
