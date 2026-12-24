// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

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
    String sessionPin;  // kunci pembuka sesi ini: password panjang (PIN lama hanya buat migrasi sekali)
    BigInteger priv; String pub, address;
    List<String[]> blocks = new ArrayList<>(); // index, prev, hash, nonce, txs(joined ;)
    TextView balanceView, addressView, statusView, historyView;
    TextView accountView, bioStatus;
    EditText toView, amountView;
    Contacts contacts = new Contacts();
    WatchOnly watchOnly = new WatchOnly();
    TextView passwordStatus;
    int accountIndex = 0, accountCount = 1;  // multi-akun dari seed yang sama
    static final int DIFFICULTY = 4, REWARD = 50000; // satuan li, 1 CT = 1000 li

    // Wallet menyambung langsung ke node lewat P2P TCP 8334, tanpa URL,
    // seperti Bitcoin. Seed node ada di P2pClient, tidak ditampilkan di UI.
    static final String ZERO64 = "0000000000000000000000000000000000000000000000000000000000000000";
    static final int COINBASE_MATURITY = Maturity.COINBASE_MATURITY;
    boolean nodeOnline = false;
    long pendingNonce = -1; // nonce sesudah tx kita yang masih di mempool node
    String syncNote = "";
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
    long strictLong(java.util.Map<String, Object> o, String k) throws Exception {
        Object v = o.get(k);
        if (!(v instanceof Long)) throw new Exception("bukan integer");
        return (Long) v;  // parser P2P menolak float, tidak dipotong diam-diam
    }
    String strictStr(java.util.Map<String, Object> o, String k) throws Exception {
        Object v = o.get(k);
        if (!(v instanceof String)) throw new Exception("bukan string");
        return (String) v;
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
    static final java.util.Set<String> BLOCK_KEYS = new java.util.HashSet<>(java.util.Arrays.asList(
            "index", "timestamp", "prev_hash", "txs", "merkle_root", "nonce", "difficulty", "hash"));
    static final java.util.Set<String> TX_KEYS = new java.util.HashSet<>(java.util.Arrays.asList(
            "sender", "recipient", "amount", "nonce", "pubkey", "sig", "txid"));
    @SuppressWarnings("unchecked")
    java.util.List<String[]> parseChain(java.util.List<Object> arr) throws Exception {
        if (arr.isEmpty() || arr.size() > 1000000) throw new Exception("panjang rantai tidak wajar");
        java.util.List<String[]> fresh = new java.util.ArrayList<>();
        for (Object bo : arr) {
            if (!(bo instanceof java.util.Map)) throw new Exception("blok bukan objek");
            java.util.Map<String, Object> bl = (java.util.Map<String, Object>) bo;
            if (!bl.keySet().equals(BLOCK_KEYS)) throw new Exception("skema blok tidak persis");
            if (!(bl.get("txs") instanceof java.util.List)) throw new Exception("txs bukan daftar");
            java.util.List<Object> txs = (java.util.List<Object>) bl.get("txs");
            if (txs.isEmpty() || txs.size() > 100) throw new Exception("jumlah tx tidak wajar");
            StringBuilder ts = new StringBuilder();
            for (int j = 0; j < txs.size(); j++) {
                if (!(txs.get(j) instanceof java.util.Map)) throw new Exception("tx bukan objek");
                java.util.Map<String, Object> t = (java.util.Map<String, Object>) txs.get(j);
                if (!t.keySet().equals(TX_KEYS)) throw new Exception("skema tx tidak persis");
                String sender = strictStr(t, "sender"), recipient = strictStr(t, "recipient");
                String pubkey = strictStr(t, "pubkey"), txid = strictStr(t, "txid");
                if (!P2pClient.isHex(txid, 64)) throw new Exception("txid rusak");
                if (!(t.get("sig") instanceof java.util.List)) throw new Exception("sig bukan daftar");
                java.util.List<Object> sig = (java.util.List<Object>) t.get("sig");
                if (j > 0) ts.append(";");
                ts.append(sender).append(">").append(recipient).append(":")
                  .append(strictLong(t, "amount")).append(":").append(strictLong(t, "nonce")).append(":");
                if (sig.size() == 2) {
                    if (!(sig.get(0) instanceof String) || !(sig.get(1) instanceof String)
                            || !P2pClient.isHex((String) sig.get(0), 64)
                            || !P2pClient.isHex((String) sig.get(1), 64))
                        throw new Exception("sig rusak");
                    ts.append(sig.get(0)).append(",").append(sig.get(1));
                } else if (!sig.isEmpty()) throw new Exception("sig rusak");
                ts.append(":").append(pubkey);
                // txid dari node harus sama dengan hitungan lokal kita
                if (!txid(ts.toString().substring(ts.lastIndexOf(";") + 1)).equals(txid))
                    throw new Exception("txid tidak cocok");
            }
            String prev = strictStr(bl, "prev_hash"), hash = strictStr(bl, "hash");
            String root = strictStr(bl, "merkle_root");
            if (!P2pClient.isHex(prev, 64) || !P2pClient.isHex(hash, 64)
                    || !P2pClient.isHex(root, 64)) throw new Exception("hash blok rusak");
            if (!merkle(ts.toString()).equals(root)) throw new Exception("merkle root tidak cocok");
            fresh.add(new String[]{String.valueOf(strictLong(bl, "index")), prev, hash,
                String.valueOf(strictLong(bl, "nonce")), ts.toString(),
                String.valueOf(strictLong(bl, "timestamp")),
                String.valueOf(strictLong(bl, "difficulty"))});
        }
        return fresh;
    }
    boolean syncNode() {
        // Sambung langsung ke P2P node (TCP 8334), handshake version/verack,
        // ambil rantai + mempool, validasi penuh lokal sebelum diterima.
        try (P2pClient peer = P2pClient.seed()) {
            long myHeight = blocks.isEmpty() ? 0 : blocks.size() - 1;
            String myTip = blocks.isEmpty() ? ZERO64 : blocks.get(blocks.size() - 1)[2];
            peer.connect(myHeight, myTip);
            if (!peer.ping()) { nodeOnline = false; syncNote = "Node tidak menjawab ping."; return false; }
            nodeOnline = true;
            java.util.List<String[]> fresh = parseChain(peer.getChain());
            // anti-eclipse/fork palsu: hanya terima rantai dengan total work lebih
            // besar dan reorg tidak lebih dalam dari 100 blok (sama seperti node)
            if (workOf(fresh).compareTo(workOf(blocks)) > 0) {
                int common = 0;
                while (common < blocks.size() && common < fresh.size()
                        && blocks.get(common)[2].equals(fresh.get(common)[2])) common++;
                if (blocks.size() - common > 100) {
                    syncNote = "Node aktif, rantai peer ditolak karena reorganisasi terlalu dalam.";
                    return true;
                }
                java.util.List<String[]> old = blocks;
                blocks = fresh;
                if (!validate()) {
                    blocks = old;
                    syncNote = "Node aktif, rantai peer tidak valid dan ditolak.";
                    return true;
                }
                save();
            }
            // nonce berikutnya memperhitungkan tx kita yang masih di mempool
            pendingNonce = -1;
            try {
                for (Object o : peer.getMempool()) {
                    if (o instanceof java.util.Map) {
                        java.util.Map<?, ?> t = (java.util.Map<?, ?>) o;
                        if (address != null && address.equals(t.get("sender"))
                                && t.get("nonce") instanceof Long)
                            pendingNonce = Math.max(pendingNonce, (Long) t.get("nonce") + 1);
                    }
                }
            } catch (Exception ignored) {}
            syncNote = "Node aktif, rantai tersinkron.";
            return true;
        } catch (Exception e) {
            nodeOnline = false;
            syncNote = "Node tidak terhubung, mode lokal.";
            return false;
        }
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
        do { h = blockHash(0, ZERO64, nonce, txs, 1735689600L, 4); nonce++; } while (!h.startsWith("0000"));
        blocks.add(new String[]{"0", ZERO64, h, String.valueOf(nonce - 1), txs, "1735689600", "4"});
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
    // Enkripsi rahasia ada di Vault (format v2 sama persis seperti
    // sebelumnya, format lama tetap bisa dibuka). Kunci pembukanya
    // sekarang password panjang; PIN 6 angka lama hanya dipakai sekali
    // buat migrasi, sesudah itu tidak dipakai lagi.
    String encryptPriv(String secret) { return encryptText(secret, String.format("%064x", priv)); }
    String encryptText(String secret, String plainText) { return Vault.encrypt(secret, plainText); }
    String decryptPriv(String secret, String stored) { return Vault.decrypt(secret, stored); }
    String decryptText(String secret, String stored) { return Vault.decrypt(secret, stored); }
    boolean passwordMode() {
        return "password".equals(prefs.getString("unlock_mode", "pin"));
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
    long totalBalance() { return totalBalanceOf(address); }
    long totalBalanceOf(String addr) { return balances().getOrDefault(addr, 0L); }
    // Coinbase blok j terkunci sampai blok j+100. Tx berikutnya paling cepat
    // masuk blok blocks.size(), jadi yang belum matang adalah coinbase
    // dengan j + 100 > blocks.size().
    long immatureBalance() { return immatureOf(address); }
    long immatureOf(String addr) {
        long locked = 0;
        for (int i = 0; i < blocks.size(); i++) {
            if (Maturity.isMature(i, blocks.size())) continue;
            String cb = blocks.get(i)[4].split(";", -1)[0];
            String[] f = cb.split("[:>]", -1);
            if (f.length == 6 && f[0].equals("COINBASE") && f[1].equals(addr))
                locked += Long.parseLong(f[2]);
        }
        return locked;
    }
    // Saldo yang benar-benar bisa dibelanjakan (matang). Semua cek kirim dan
    // tombol Maks memakai ini, bukan total.
    long balance() { return balanceOf(address); }
    long balanceOf(String addr) {
        return Math.max(0, totalBalanceOf(addr) - immatureOf(addr));
    }
    long nextNonce() {
        long n = Math.max(0, pendingNonce);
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
            Maturity.Tracker maturity = new Maturity.Tracker();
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
                if (!b[2].startsWith(ZERO64.substring(0, diff))) return false;
                maturity.beginBlock(i);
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
                        // hanya saldo matang yang bisa dibelanjakan: total
                        // dikurangi coinbase yang belum 100 blok
                        long spendable = maturity.spendable(f[0],
                                bal.getOrDefault(f[0], 0L));
                        if (spendable < amt) return false;
                        bal.put(f[0], bal.get(f[0]) - amt);
                        bal.put(f[1], bal.getOrDefault(f[1], 0L) + amt);
                        nonces.put(f[0], tn + 1);
                    }
                }
                String[] cb = txs[0].split("[:>]", -1);
                long cbAmt = Long.parseLong(cb[2]);
                bal.put(cb[1], bal.getOrDefault(cb[1], 0L) + cbAmt);
                maturity.creditCoinbase(cb[1], i, cbAmt);
            }
            return true;
        } catch (Exception e) { return false; }
    }
    // ---------- UI/UX v9.1: lega ala Coinbase Wallet tapi orisinal ChineseTahil (tanpa kartu sesak), identitas orisinal ChineseTahil Liquid Glass ----------
    LinearLayout activityBox, tokenBox, newsBox, sendCardBox;
    android.widget.FrameLayout frame;
    ScrollView newsReader;
    TextView newsReaderBody;
    Button newsReaderRetry;
    int newsReaderGen = 0;
    TextView balanceSub, tokenBalance, networkDot;
    TextView sendStatus, sendBalance;
    ScrollView mainScroll;
    Button tabToken, tabActivity;
    LinearLayout[] navItems = new LinearLayout[4];
    IconView[] navIcons = new IconView[4];
    TextView[] navLabels = new TextView[4];
    android.view.View navIndicator;
    android.widget.FrameLayout navBar;
    int navIndex = 0;
    boolean navDragging = false;
    AlertDialog.Builder dlg() {
        return new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }
    void roundClip(android.view.View v, final int radiusDp) {
        v.setClipToOutline(true);
        v.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(radiusDp));
            }
        });
    }
    static final int GOLD = Color.rgb(212, 175, 55);
    static final int INK = Color.rgb(245, 242, 235);
    static final int MUTED = Color.rgb(182, 174, 159);
    static final int CARD = Color.rgb(24, 25, 29);
    static final int FIELD = Color.rgb(16, 17, 20);

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    String shortAddr(String a) {
        if (a == null) return "memuat…";
        return a.length() > 13 ? a.substring(0, 7) + "…" + a.substring(a.length() - 5) : a;
    }
    String fmtCT(long li) {
        String s = String.format(java.util.Locale.US, "%.3f", li / 1000.0)
            .replaceAll("0+$", "").replaceAll("\\.$", "");
        return s + " CT";
    }

    // Ikon garis digambar sendiri di Canvas (tanpa emoji, tanpa aset luar)
    class IconView extends android.view.View {
        final String kind; int color;
        IconView(String kind, int color) { super(MainActivity.this); this.kind = kind; this.color = color; }
        @Override protected void onDraw(android.graphics.Canvas c) {
            super.onDraw(c);
            android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            p.setColor(color); p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(2f, dp(2) * 1.25f)); p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f, r = Math.min(w, h) * 0.30f;
            android.graphics.Path path = new android.graphics.Path();
            switch (kind) {
                case "send": // panah keluar kanan-atas
                    c.drawLine(cx - r, cy + r, cx + r, cy - r, p);
                    path.moveTo(cx + r * 0.1f, cy - r); path.lineTo(cx + r, cy - r); path.lineTo(cx + r, cy - r * 0.1f);
                    c.drawPath(path, p); break;
                case "receive": // panah masuk kiri-bawah
                    c.drawLine(cx + r, cy - r, cx - r, cy + r, p);
                    path.moveTo(cx - r * 0.1f, cy + r); path.lineTo(cx - r, cy + r); path.lineTo(cx - r, cy + r * 0.1f);
                    c.drawPath(path, p); break;
                case "scan": // sudut-sudut QR
                    float s = r * 1.15f, k = s * 0.45f;
                    path.moveTo(cx - s, cy - s + k); path.lineTo(cx - s, cy - s); path.lineTo(cx - s + k, cy - s);
                    path.moveTo(cx + s - k, cy - s); path.lineTo(cx + s, cy - s); path.lineTo(cx + s, cy - s + k);
                    path.moveTo(cx + s, cy + s - k); path.lineTo(cx + s, cy + s); path.lineTo(cx + s - k, cy + s);
                    path.moveTo(cx - s + k, cy + s); path.lineTo(cx - s, cy + s); path.lineTo(cx - s, cy + s - k);
                    c.drawPath(path, p);
                    c.drawLine(cx - s * 0.7f, cy, cx + s * 0.7f, cy, p); break;
                case "copy": // dua kotak tumpang
                    c.drawRoundRect(cx - r * 0.4f, cy - r, cx + r, cy + r * 0.4f, dp(3), dp(3), p);
                    c.drawRoundRect(cx - r, cy - r * 0.4f, cx + r * 0.4f, cy + r, dp(3), dp(3), p); break;
                case "home":
                    path.moveTo(cx - r * 1.1f, cy + r * 0.1f); path.lineTo(cx, cy - r); path.lineTo(cx + r * 1.1f, cy + r * 0.1f);
                    path.moveTo(cx - r * 0.75f, cy - r * 0.25f); path.lineTo(cx - r * 0.75f, cy + r);
                    path.lineTo(cx + r * 0.75f, cy + r); path.lineTo(cx + r * 0.75f, cy - r * 0.25f);
                    c.drawPath(path, p); break;
                case "history": // jam + panah putar
                    c.drawArc(new android.graphics.RectF(cx - r, cy - r, cx + r, cy + r), -60, 300, false, p);
                    path.moveTo(cx + r * 0.55f, cy - r * 1.15f); path.lineTo(cx + r * 0.95f, cy - r * 0.75f);
                    path.lineTo(cx + r * 0.45f, cy - r * 0.55f); c.drawPath(path, p);
                    c.drawLine(cx, cy, cx, cy - r * 0.55f, p);
                    c.drawLine(cx, cy, cx + r * 0.45f, cy + r * 0.2f, p); break;
                case "shield":
                    path.moveTo(cx, cy - r * 1.1f); path.lineTo(cx + r * 0.9f, cy - r * 0.7f);
                    path.lineTo(cx + r * 0.9f, cy + r * 0.2f);
                    path.quadTo(cx + r * 0.9f, cy + r * 0.9f, cx, cy + r * 1.15f);
                    path.quadTo(cx - r * 0.9f, cy + r * 0.9f, cx - r * 0.9f, cy + r * 0.2f);
                    path.lineTo(cx - r * 0.9f, cy - r * 0.7f); path.close();
                    c.drawPath(path, p);
                    path.reset(); path.moveTo(cx - r * 0.4f, cy); path.lineTo(cx - r * 0.1f, cy + r * 0.35f);
                    path.lineTo(cx + r * 0.45f, cy - r * 0.35f); c.drawPath(path, p); break;
                case "contact": // buku alamat: lingkaran kepala + bahu
                    c.drawCircle(cx, cy - r * 0.45f, r * 0.5f, p);
                    path.moveTo(cx - r * 0.95f, cy + r);
                    path.quadTo(cx, cy + r * 0.05f, cx + r * 0.95f, cy + r);
                    c.drawPath(path, p); break;
                case "finger": // sidik jari: busur konsentris
                    c.drawArc(new android.graphics.RectF(cx - r, cy - r * 1.05f, cx + r, cy + r * 1.05f), 180, 180, false, p);
                    c.drawArc(new android.graphics.RectF(cx - r * 0.62f, cy - r * 0.72f, cx + r * 0.62f, cy + r * 0.78f), 180, 205, false, p);
                    c.drawArc(new android.graphics.RectF(cx - r * 0.28f, cy - r * 0.4f, cx + r * 0.28f, cy + r * 0.42f), 180, 220, false, p);
                    c.drawLine(cx - r, cy, cx - r, cy + r * 0.55f, p);
                    c.drawLine(cx + r, cy, cx + r, cy + r * 0.35f, p); break;
                case "key":
                    c.drawCircle(cx - r * 0.45f, cy - r * 0.2f, r * 0.55f, p);
                    c.drawLine(cx - r * 0.05f, cy + r * 0.15f, cx + r, cy + r * 0.85f, p);
                    c.drawLine(cx + r * 0.55f, cy + r * 0.55f, cx + r * 0.85f, cy + r * 0.3f, p);
                    c.drawLine(cx + r * 0.8f, cy + r * 0.75f, cx + r * 1.05f, cy + r * 0.5f, p); break;
                case "eye": // mata watch-only
                    path.moveTo(cx - r * 1.15f, cy);
                    path.quadTo(cx, cy - r * 1.05f, cx + r * 1.15f, cy);
                    path.quadTo(cx, cy + r * 1.05f, cx - r * 1.15f, cy);
                    c.drawPath(path, p);
                    c.drawCircle(cx, cy, r * 0.42f, p); break;
                case "lock": // gembok password
                    c.drawRoundRect(cx - r * 0.85f, cy - r * 0.15f, cx + r * 0.85f, cy + r, dp(4), dp(4), p);
                    c.drawArc(new android.graphics.RectF(cx - r * 0.55f, cy - r * 1.05f, cx + r * 0.55f, cy + r * 0.25f), 180, 180, false, p);
                    c.drawCircle(cx, cy + r * 0.42f, r * 0.16f, p); break;
                default: c.drawCircle(cx, cy, r, p);
            }
        }
    }


    void loadNews() {
        new Thread(() -> {
            String xml = null;
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                    new java.net.URL("https://cointelegraph.com/rss").openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(10000);
                c.setRequestProperty("User-Agent", "ZQWallet");
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                try (java.io.InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[8192]; int n;
                    while ((n = in.read(buf)) > 0 && out.size() < 2000000) out.write(buf, 0, n);
                }
                xml = out.toString("UTF-8");
                prefs.edit().putString("news_cache", xml).apply();
            } catch (Exception e) {
                xml = prefs.getString("news_cache", null);
            }
            final String data = xml;
            runOnUiThread(() -> showNews(data));
        }).start();
    }
    String xmlTag(String item, String tag) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
            "<" + tag + ">(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?</" + tag + ">",
            java.util.regex.Pattern.DOTALL).matcher(item);
        if (!m.find()) return "";
        return m.group(1).replaceAll("<[^>]+>", "").replace("&amp;", "&")
            .replace("&quot;", "\"").replace("&#039;", "'").trim();
    }
    String indoDate(String rss) {
        try {
            java.text.SimpleDateFormat in = new java.text.SimpleDateFormat(
                "EEE, dd MMM yyyy HH:mm:ss Z", java.util.Locale.US);
            java.text.SimpleDateFormat out = new java.text.SimpleDateFormat(
                "d MMM yyyy", new java.util.Locale("id", "ID"));
            return out.format(in.parse(rss.trim()));
        } catch (Exception e) { return ""; }
    }
    void showNews(String xml) {
        if (newsBox == null) return;
        newsBox.removeAllViews();
        if (xml == null || !xml.contains("<item>")) {
            TextView err = text("Berita belum dapat dimuat. Periksa koneksi internet Anda, lalu ketuk di sini untuk mencoba lagi.", 13, MUTED, false);
            err.setPadding(0, dp(12), 0, dp(12)); err.setMinimumHeight(dp(52));
            err.setOnClickListener(v -> { newsBox.removeAllViews();
                newsBox.addView(text("Memuat berita…", 13, MUTED, false)); loadNews(); });
            newsBox.addView(err);
            return;
        }
        String[] items = xml.split("<item>");
        int shown = 0;
        for (int i = 1; i < items.length && shown < 6; i++) {
            String title = NewsArticle.cleanText(xmlTag(items[i], "title"));
            String link = xmlTag(items[i], "link");
            String date = xmlTag(items[i], "pubDate");
            String summary = NewsArticle.cleanText(xmlTag(items[i], "description"));
            if (title.isEmpty() || !NewsArticle.allowedUrl(link)) continue;
            LinearLayout rowBox = new LinearLayout(this);
            rowBox.setOrientation(LinearLayout.VERTICAL);
            rowBox.setPadding(0, dp(18), 0, dp(18));
            rowBox.setMinimumHeight(dp(72));
            rowBox.addView(text(title, 16, INK, true));
            String when = indoDate(date);
            TextView meta = text("Cointelegraph" + (when.isEmpty() ? "" : " · " + when), 13, MUTED, false);
            meta.setPadding(0, dp(6), 0, 0);
            rowBox.addView(meta);
            final String url = link, fTitle = title, fDate = when, fSummary = summary;
            rowBox.setOnClickListener(v -> openNewsReader(fTitle, url, fDate, fSummary));
            newsBox.addView(rowBox);
            if (shown < 5) {
                android.view.View div = new android.view.View(this);
                div.setBackgroundColor(Color.argb(40, 255, 255, 255));
                newsBox.addView(div, new LinearLayout.LayoutParams(-1, 1));
            }
            shown++;
        }
        if (shown == 0) {
            TextView err = text("Berita belum dapat dimuat. Periksa koneksi internet Anda, lalu ketuk di sini untuk mencoba lagi.", 13, MUTED, false);
            err.setPadding(0, dp(12), 0, dp(12)); err.setMinimumHeight(dp(52));
            err.setOnClickListener(v -> { newsBox.removeAllViews();
                newsBox.addView(text("Memuat berita…", 13, MUTED, false)); loadNews(); });
            newsBox.addView(err);
        }
    }

    // ---------- Pembaca berita di dalam aplikasi ----------
    // Artikel ditampilkan sebagai teks polos native. Tidak ada WebView,
    // tidak ada JavaScript dari situs berita, dan halaman berita tidak
    // punya akses apa pun ke wallet.
    void openNewsReader(String title, String url, String date, String summary) {
        if (frame == null) return;
        closeNewsReader();
        final int gen = ++newsReaderGen;
        newsReader = new ScrollView(this);
        newsReader.setFillViewport(true);
        newsReader.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.rgb(19, 18, 16), Color.rgb(11, 11, 12), Color.rgb(14, 13, 11)}));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(36), dp(18), dp(64));
        newsReader.addView(page);

        TextView back = text("‹  Beranda", 16, GOLD, true);
        back.setPadding(0, dp(10), dp(24), dp(14));
        back.setMinimumHeight(dp(52));
        back.setOnClickListener(v -> closeNewsReader());
        page.addView(back);

        TextView meta = text("Cointelegraph" + (date == null || date.isEmpty() ? "" : "  ·  " + date),
            12, MUTED, false);
        meta.setPadding(0, dp(18), 0, dp(10));
        page.addView(meta);
        TextView head = text(title, 26, INK, true);
        head.setLineSpacing(dp(3), 1.12f);
        page.addView(head);
        android.view.View rule = new android.view.View(this);
        rule.setBackgroundColor(Color.argb(90, 212, 175, 55));
        LinearLayout.LayoutParams ruleLp = new LinearLayout.LayoutParams(dp(44), dp(2));
        ruleLp.setMargins(0, dp(22), 0, dp(22));
        page.addView(rule, ruleLp);

        newsReaderBody = text("Memuat artikel…", 16, MUTED, false);
        newsReaderBody.setLineSpacing(dp(4), 1.32f);
        page.addView(newsReaderBody);
        newsReaderRetry = pill("Coba lagi", Color.rgb(34, 35, 40), GOLD);
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(-2, -2);
        retryLp.setMargins(0, dp(22), 0, 0);
        newsReaderRetry.setLayoutParams(retryLp);
        newsReaderRetry.setVisibility(android.view.View.GONE);
        newsReaderRetry.setOnClickListener(v -> loadNewsArticle(gen, url, summary));
        page.addView(newsReaderRetry);
        TextView note = text("Dibaca di dalam ZQWallet · sumber Cointelegraph", 12, MUTED, false);
        note.setPadding(0, dp(36), 0, 0);
        page.addView(note);

        frame.addView(newsReader, new android.widget.FrameLayout.LayoutParams(-1, -1));
        newsReader.setAlpha(0f);
        newsReader.animate().alpha(1f).setDuration(220).start();
        loadNewsArticle(gen, url, summary);
    }
    void closeNewsReader() {
        newsReaderGen++;
        if (newsReader != null && frame != null) frame.removeView(newsReader);
        newsReader = null; newsReaderBody = null; newsReaderRetry = null;
    }
    @Override public void onBackPressed() {
        if (newsReader != null) { closeNewsReader(); return; }
        super.onBackPressed();
    }
    void loadNewsArticle(final int gen, final String url, final String summary) {
        if (newsReaderBody != null) {
            newsReaderBody.setText("Memuat artikel…");
            newsReaderBody.setTextColor(MUTED);
        }
        if (newsReaderRetry != null) newsReaderRetry.setVisibility(android.view.View.GONE);
        new Thread(() -> {
            String body = null;
            try {
                String html = fetchArticleHtml(url);
                java.util.List<String> paras = NewsArticle.extractParagraphs(html);
                if (paras.size() >= 2 && NewsArticle.totalChars(paras) >= 300) {
                    StringBuilder sb = new StringBuilder();
                    for (String p : paras) {
                        if (sb.length() > 0) sb.append("\n\n");
                        sb.append(p);
                    }
                    body = sb.toString();
                }
            } catch (Exception ignored) {}
            if (body == null && summary != null && summary.length() >= 80)
                body = summary + "\n\n(Isi lengkap artikel belum bisa dimuat, ini ringkasan dari Cointelegraph.)";
            final String result = body;
            runOnUiThread(() -> {
                if (gen != newsReaderGen || newsReaderBody == null) return;
                if (result != null) {
                    newsReaderBody.setText(result);
                    newsReaderBody.setTextColor(INK);
                    if (newsReaderRetry != null)
                        newsReaderRetry.setVisibility(android.view.View.GONE);
                } else {
                    newsReaderBody.setText("Artikel belum dapat dimuat. Periksa koneksi internet Anda, lalu coba lagi.");
                    newsReaderBody.setTextColor(MUTED);
                    if (newsReaderRetry != null)
                        newsReaderRetry.setVisibility(android.view.View.VISIBLE);
                }
            });
        }).start();
    }
    String fetchArticleHtml(String url) throws Exception {
        String current = url;
        for (int hop = 0; hop < 4; hop++) {
            if (!NewsArticle.allowedUrl(current)) throw new Exception("alamat berita tidak diizinkan");
            java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                new java.net.URL(current).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(8000); c.setReadTimeout(12000);
            c.setRequestProperty("User-Agent", "ZQWallet");
            c.setRequestProperty("Accept", "text/html");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new Exception("pengalihan berita rusak");
                current = new java.net.URL(new java.net.URL(current), loc).toString();
                continue;
            }
            if (code != 200) { c.disconnect(); throw new Exception("berita gagal dimuat"); }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try (java.io.InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) {
                    if (out.size() + n > 1500000) throw new Exception("artikel terlalu besar");
                    out.write(buf, 0, n);
                }
            } finally { c.disconnect(); }
            return out.toString("UTF-8");
        }
        throw new Exception("pengalihan berita terlalu banyak");
    }

    String validCacheKey = ""; boolean validCacheVal = false;
    boolean validateCached() {
        String key = blocks.size() + ":" + (blocks.isEmpty() ? "" : blocks.get(blocks.size() - 1)[2]);
        if (!key.equals(validCacheKey)) { validCacheKey = key; validCacheVal = validate(); }
        return validCacheVal;
    }
    void refresh() {
        if (balanceView == null) return;
        long bal = balance();
        balanceView.setText(fmtCT(bal));
        if (balanceSub != null) {
            long immature = immatureBalance();
            balanceSub.setText((immature > 0
                    ? "Matang " + fmtCT(bal) + " · Belum matang " + fmtCT(immature)
                      + " (coinbase, 100 blok)"
                    : "ChineseTahil · Mainnet")
                    + (syncNote.startsWith("Node tidak terhubung")
                        ? "\nTidak terhubung · saldo terakhir yang tersinkron" : ""));
        }
        if (networkDot != null) {
            networkDot.setText(nodeOnline ? "● Aktif" : "● Tidak terhubung");
            networkDot.setTextColor(nodeOnline ? Color.rgb(120, 220, 160)
                    : Color.rgb(255, 160, 120));
        }
        if (addressView != null) addressView.setText(shortAddr(address));
        if (accountView != null) accountView.setText("Akun " + (accountIndex + 1) + "  ›");
        if (bioStatus != null) bioStatus.setText(bioStatusText());
        if (passwordStatus != null) passwordStatus.setText(passwordMode()
            ? "Kata sandi panjang aktif · ketuk untuk mengganti kata sandi"
            : "Masih menggunakan PIN lama · ketuk untuk beralih ke kata sandi panjang");
        if (tokenBalance != null) tokenBalance.setText(fmtCT(bal));
        if (sendBalance != null) sendBalance.setText("Saldo matang yang dapat dikirim: "
                + fmtCT(bal));
        if (activityBox != null) {
            activityBox.removeAllViews();
            boolean ada = false; int shown = 0;
            for (int i = blocks.size() - 1; i >= 0 && shown < 50; i--) {
                for (String tx : blocks.get(i)[4].split(";")) {
                    String[] f = tx.split("[:>]", -1);
                    long amt = Long.parseLong(f[2]);
                    String title = null, sub = null, sign = "", kind = "receive";
                    int amtColor = Color.rgb(120, 220, 160);
                    if (f[0].equals("COINBASE") && f[1].equals(address)) {
                        title = "Reward blok"; sub = "Blok #" + i; sign = "+";
                    } else if (f[0].equals(address)) {
                        title = "Kirim"; sub = "Ke " + shortAddr(f[1]) + " · Blok #" + i;
                        sign = "−"; kind = "send"; amtColor = INK;
                    } else if (f[1].equals(address)) {
                        title = "Terima"; sub = "Dari " + shortAddr(f[0]) + " · Blok #" + i; sign = "+";
                    }
                    if (title == null) continue;
                    ada = true; shown++;
                    LinearLayout line = row();
                    line.setPadding(0, dp(16), 0, dp(16));
                    android.widget.FrameLayout badge = new android.widget.FrameLayout(this);
                    badge.setBackground(solid(Color.rgb(34, 35, 40), dp(24)));
                    IconView ic = new IconView(kind, GOLD);
                    android.widget.FrameLayout.LayoutParams ilp =
                        new android.widget.FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER);
                    badge.addView(ic, ilp);
                    line.addView(badge, new LinearLayout.LayoutParams(dp(46), dp(46)));
                    LinearLayout lt = new LinearLayout(this);
                    lt.setOrientation(LinearLayout.VERTICAL);
                    lt.setPadding(dp(14), 0, 0, 0);
                    lt.addView(text(title, 15, INK, true));
                    lt.addView(text(sub, 13, MUTED, false));
                    line.addView(lt, new LinearLayout.LayoutParams(0, -2, 1f));
                    line.addView(text(sign + fmtCT(amt), 15, amtColor, true));
                    activityBox.addView(line);
                }
            }
            if (!ada) {
                LinearLayout empty = new LinearLayout(this);
                empty.setOrientation(LinearLayout.VERTICAL);
                empty.setGravity(Gravity.CENTER_HORIZONTAL);
                empty.setPadding(0, dp(28), 0, dp(28));
                IconView ic = new IconView("history", MUTED);
                empty.addView(ic, new LinearLayout.LayoutParams(dp(44), dp(44)));
                TextView t = text("Belum ada aktivitas", 16, INK, true);
                t.setPadding(0, dp(12), 0, dp(4));
                empty.addView(t);
                TextView s = text("Transaksi masuk dan keluar akan muncul di sini.", 13, MUTED, false);
                s.setGravity(Gravity.CENTER);
                empty.addView(s);
                activityBox.addView(empty);
            }
            TextView foot = text("Tinggi blok " + (blocks.size() - 1)
                + " · Rantai " + (validateCached() ? "valid" : "tidak valid"), 12, MUTED, false);
            foot.setPadding(0, dp(12), 0, 0);
            activityBox.addView(foot);
        }
        if (historyView != null) historyView.setText("");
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
        v.setLineSpacing(dp(2), 1.08f);
        v.setIncludeFontPadding(false);
        return v;
    }
    GradientDrawable solid(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(radius);
        return g;
    }
    GradientDrawable glassCard() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{Color.argb(66, 255, 255, 255), Color.argb(24, 255, 255, 255),
                      Color.argb(46, 255, 255, 255)});
        g.setCornerRadius(dp(28));
        g.setStroke(1, Color.argb(70, 255, 255, 255));
        return g;
    }
    Button pill(String t, int bg, int fg) {
        Button b = new Button(this);
        b.setText(t); b.setTextColor(fg); b.setAllCaps(false); b.setTextSize(15);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setBackground(solid(bg, dp(24)));
        b.setPadding(dp(16), dp(13), dp(16), dp(13));
        b.setMinHeight(dp(50));
        b.setStateListAnimator(null);
        return b;
    }
    LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(22), dp(18), dp(22));
        c.setBackground(glassCard());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(18), 0, dp(18)); c.setLayoutParams(lp);
        return c;
    }
    // Pesan form kirim tampil di dalam kartu kirim juga, bukan cuma di
    // status atas yang tidak kelihatan saat form sedang dibuka di bawah.
    void setSendStatus(String msg) {
        if (statusView != null) statusView.setText(msg);
        if (sendStatus != null) sendStatus.setText(msg);
    }
    EditText dialogInput(String hint) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setTextSize(16);
        input.setMinHeight(dp(56));
        input.setPadding(dp(16), dp(14), dp(16), dp(14));
        return input;
    }
    void formField(LinearLayout form, EditText input) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(6), 0, dp(6));
        form.addView(input, lp);
    }
    void copy(String label, String value, String toast) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText(label, value));
        Toast.makeText(this, toast, Toast.LENGTH_SHORT).show();
    }
    LinearLayout actionCircle(String icon, String label, boolean primary) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        android.widget.FrameLayout circle = new android.widget.FrameLayout(this);
        // Liquid Glass statis: gradasi kaca buram tembus cahaya + tepi
        // mengkilap + bayangan lembut, tanpa blur bergerak (ringan).
        GradientDrawable glassBtn = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            primary
                ? new int[]{Color.argb(235, 246, 214, 110), Color.argb(220, 212, 175, 55),
                            Color.argb(200, 176, 138, 34)}
                : new int[]{Color.argb(92, 255, 255, 255), Color.argb(44, 255, 255, 255),
                            Color.argb(66, 255, 255, 255)});
        glassBtn.setCornerRadius(dp(28));
        glassBtn.setStroke(1, primary ? Color.argb(190, 255, 240, 190)
                                      : Color.argb(130, 255, 255, 255));
        circle.setBackground(glassBtn);
        circle.setElevation(dp(8));
        // Kilau kaca di separuh atas, lapisan statis saja.
        android.view.View sheen = new android.view.View(this);
        GradientDrawable sheenG = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(primary ? 90 : 70, 255, 255, 255), Color.argb(0, 255, 255, 255)});
        sheenG.setCornerRadius(dp(28));
        sheen.setBackground(sheenG);
        circle.addView(sheen, new android.widget.FrameLayout.LayoutParams(-1, dp(28)));
        IconView ic = new IconView(icon, primary ? Color.rgb(24, 20, 6) : GOLD);
        circle.addView(ic, new android.widget.FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        col.addView(circle, new LinearLayout.LayoutParams(dp(56), dp(56)));
        TextView t = text(label, 13, INK, false);
        t.setPadding(0, dp(10), 0, 0);
        col.addView(t);
        col.setClickable(true);
        col.setContentDescription(label);
        col.setMinimumHeight(dp(92));
        col.setPadding(0, dp(2), 0, dp(2));
        return col;
    }
    void pressAnim(android.view.View v) {
        v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90)
            .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()).start();
    }
    void selectTab(boolean token) {
        if (tokenBox != null) tokenBox.setVisibility(token ? android.view.View.VISIBLE : android.view.View.GONE);
        if (activityBox != null) activityBox.setVisibility(token ? android.view.View.GONE : android.view.View.VISIBLE);
        if (tabToken != null) {
            tabToken.setBackground(null);
            tabToken.setTextColor(token ? GOLD : MUTED);
        }
        if (tabActivity != null) {
            tabActivity.setBackground(null);
            tabActivity.setTextColor(!token ? GOLD : MUTED);
        }
    }
    void selectNav(int idx) {
        navIndex = idx;
        for (int i = 0; i < navItems.length; i++) {
            if (navItems[i] == null) continue;
            navItems[i].setBackground(null);
            if (navIcons[i] != null) { navIcons[i].color = i == idx ? GOLD : MUTED; navIcons[i].invalidate(); }
            if (navLabels[i] != null) {
                navLabels[i].setTextColor(i == idx ? GOLD : MUTED);
                navLabels[i].setTypeface(i == idx
                    ? android.graphics.Typeface.DEFAULT_BOLD : android.graphics.Typeface.DEFAULT);
            }
        }
        settleNavIndicator(idx, true);
    }
    // Penanda aktif kaca cair: mengalir ke tab tujuan sambil meregang
    // seperti air tertarik, lalu menetap dengan pantulan lembut.
    void settleNavIndicator(int idx, boolean animate) {
        if (navIndicator == null || navBar == null) return;
        navBar.post(() -> {
            float w = navBar.getWidth() - navBar.getPaddingLeft() - navBar.getPaddingRight();
            if (w <= 0) return;
            float tabW = w / 4f;
            float targetX = navBar.getPaddingLeft() + tabW * idx;
            android.widget.FrameLayout.LayoutParams lp =
                (android.widget.FrameLayout.LayoutParams) navIndicator.getLayoutParams();
            lp.width = Math.round(tabW);
            lp.height = navBar.getHeight() - navBar.getPaddingTop() - navBar.getPaddingBottom();
            lp.leftMargin = 0;
            lp.topMargin = navBar.getPaddingTop();
            navIndicator.setLayoutParams(lp);
            navIndicator.setPivotX(tabW / 2f);
            navIndicator.setPivotY(lp.height / 2f);
            if (!animate) {
                navIndicator.setTranslationX(targetX);
                navIndicator.setScaleX(1f); navIndicator.setScaleY(1f);
                return;
            }
            float dist = Math.abs(targetX - navIndicator.getTranslationX());
            float stretch = 1f + Math.min(0.45f, dist / Math.max(1f, tabW) * 0.22f);
            navIndicator.animate().cancel();
            navIndicator.setScaleX(stretch);
            navIndicator.setScaleY(NavLiquid.squash(stretch));
            navIndicator.animate().translationX(targetX)
                .setDuration(320)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                .withEndAction(() -> navIndicator.animate()
                    .scaleX(1f).scaleY(1f).setDuration(220)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(2.2f))
                    .start())
                .start();
        });
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                             android.view.WindowManager.LayoutParams.FLAG_SECURE);
        prefs = getSharedPreferences("ctwallet", MODE_PRIVATE);
        contacts = Contacts.parse(prefs.getString("contacts", null));
        watchOnly = WatchOnly.parse(prefs.getString("watch_only", null));
        accountCount = Math.max(1, Math.min(Bip39.MAX_ACCOUNTS,
            prefs.getInt("acct_count", 1)));
        accountIndex = Math.max(0, Math.min(accountCount - 1,
            prefs.getInt("acct_active", 0)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        GradientDrawable bgGrad = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.rgb(19, 18, 16), Color.rgb(11, 11, 12), Color.rgb(14, 13, 11)});
        scroll.setBackground(bgGrad);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(40), dp(20), dp(132));
        mainScroll = scroll;
        scroll.addView(root);

        // Area saldo lega tanpa kartu: satu fokus, sycee kecil sebagai identitas
        LinearLayout bal = new LinearLayout(this);
        bal.setOrientation(LinearLayout.VERTICAL);
        bal.setPadding(0, dp(8), 0, dp(4));
        LinearLayout brandRow = row();
        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        brandText.addView(text("ZQWallet", 17, INK, true));
        brandText.addView(text("ChineseTahil", 13, MUTED, false));
        brandRow.addView(brandText, new LinearLayout.LayoutParams(0, -2, 1f));
        networkDot = text("● Tidak terhubung", 12, Color.rgb(255, 160, 120), true);
        networkDot.setPadding(dp(8), dp(7), 0, dp(7));
        brandRow.addView(networkDot);
        bal.addView(brandRow);
        LinearLayout balanceRow = row();
        balanceRow.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams balanceRowLp = new LinearLayout.LayoutParams(-1, -2);
        balanceRowLp.setMargins(0, dp(36), 0, dp(8));
        balanceRow.setLayoutParams(balanceRowLp);
        LinearLayout balanceText = new LinearLayout(this);
        balanceText.setOrientation(LinearLayout.VERTICAL);
        balanceText.addView(text("Saldo", 14, MUTED, false));
        balanceView = text("— CT", 34, INK, true);
        balanceView.setPadding(0, dp(6), 0, 0);
        balanceView.setLetterSpacing(-0.02f);
        balanceText.addView(balanceView);
        balanceSub = text("Memuat saldo…", 13, MUTED, false);
        balanceSub.setPadding(0, dp(6), 0, 0);
        balanceText.addView(balanceSub);
        balanceRow.addView(balanceText, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageView sycee = new ImageView(this);
        sycee.setImageResource(R.drawable.ct_sycee);
        sycee.setScaleType(ImageView.ScaleType.FIT_CENTER);
        sycee.setBackground(null);
        sycee.setContentDescription("Sycee perak ChineseTahil");
        LinearLayout.LayoutParams syceeLp = new LinearLayout.LayoutParams(dp(64), dp(38));
        syceeLp.setMargins(dp(12), dp(8), 0, 0);
        balanceRow.addView(sycee, syceeLp);
        bal.addView(balanceRow);
        LinearLayout addrChip = row();
        addrChip.setPadding(0, dp(18), 0, dp(6));
        addrChip.setMinimumHeight(dp(52));
        addressView = text("memuat…", 14, MUTED, false);
        addrChip.addView(addressView, new LinearLayout.LayoutParams(0, -2, 1f));
        IconView copyIcon = new IconView("copy", GOLD);
        addrChip.addView(copyIcon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        addrChip.setContentDescription("Salin alamat wallet");
        addrChip.setOnClickListener(v -> {
            pressAnim(addrChip);
            if (address != null) copy("alamat", address, "Alamat tersalin");
            else statusView.setText("Tunggu hingga wallet selesai dimuat.");
        });
        bal.addView(addrChip);
        // Pemilih multi-akun (satu seed, jalur BIP32 berbeda per akun)
        accountView = text("Akun 1  ›", 14, GOLD, true);
        accountView.setPadding(0, dp(10), dp(16), dp(12));
        accountView.setMinimumHeight(dp(48));
        accountView.setContentDescription("Pilih akun");
        accountView.setOnClickListener(v -> { pressAnim(accountView); accountMenu(); });
        bal.addView(accountView, new LinearLayout.LayoutParams(-1, -2));
        root.addView(bal);

        // Baris aksi bulat
        LinearLayout actions = row();
        actions.setPadding(0, dp(36), 0, dp(8));
        String[][] acts = {{"send", "Kirim"}, {"receive", "Terima"}, {"scan", "Scan"}, {"copy", "Salin"}};
        LinearLayout[] actionCols = new LinearLayout[4];
        for (int i = 0; i < 4; i++) {
            actionCols[i] = actionCircle(acts[i][0], acts[i][1], i == 0);
            actions.addView(actionCols[i], new LinearLayout.LayoutParams(0, -2, 1f));
        }
        root.addView(actions);

        statusView = text("", 13, Color.rgb(255, 200, 90), false);
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(dp(8), dp(14), dp(8), dp(4));
        statusView.setLineSpacing(dp(2), 1.1f);
        root.addView(statusView);

        // Tab Token | Aktivitas
        LinearLayout tabs = row();
        tabs.setPadding(0, dp(6), 0, 0);
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(-1, -2);
        tabsLp.setMargins(0, dp(40), 0, dp(4));
        tabs.setLayoutParams(tabsLp);
        tabToken = pill("Aset", Color.TRANSPARENT, GOLD);
        tabActivity = pill("Aktivitas", Color.TRANSPARENT, MUTED);
        tabToken.setPadding(0, dp(10), dp(28), dp(10)); tabToken.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        tabActivity.setPadding(0, dp(10), dp(28), dp(10)); tabActivity.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        tabs.addView(tabToken);
        tabs.addView(tabActivity);
        root.addView(tabs);
        tabToken.setOnClickListener(v -> selectTab(true));
        tabActivity.setOnClickListener(v -> selectTab(false));

        tokenBox = new LinearLayout(this);
        tokenBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout ctCard = new LinearLayout(this);
        ctCard.setOrientation(LinearLayout.VERTICAL);
        ctCard.setPadding(0, dp(14), 0, dp(14));
        LinearLayout ctLine = row();
        ImageView ctImg = new ImageView(this);
        ctImg.setImageResource(R.drawable.ct_sycee);
        ctImg.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ctImg.setBackground(null);
        ctLine.addView(ctImg, new LinearLayout.LayoutParams(dp(56), dp(40)));
        LinearLayout ctText = new LinearLayout(this);
        ctText.setOrientation(LinearLayout.VERTICAL);
        ctText.setPadding(dp(16), 0, 0, 0);
        ctText.addView(text("ChineseTahil", 17, INK, true));
        ctText.addView(text("CT · Mainnet", 13, MUTED, false));
        ctLine.addView(ctText, new LinearLayout.LayoutParams(0, -2, 1f));
        tokenBalance = text("— CT", 16, INK, true);
        ctLine.addView(tokenBalance);
        ctCard.addView(ctLine);
        tokenBox.addView(ctCard);
        root.addView(tokenBox);

        activityBox = new LinearLayout(this);
        activityBox.setOrientation(LinearLayout.VERTICAL);
        activityBox.setPadding(0, dp(8), 0, dp(16));
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(-1, -2);
        actLp.setMargins(0, dp(4), 0, dp(8));
        activityBox.setLayoutParams(actLp);
        activityBox.setVisibility(android.view.View.GONE);
        TextView actLoading = text("Memuat aktivitas…", 13, MUTED, false);
        actLoading.setPadding(0, dp(18), 0, dp(18));
        activityBox.addView(actLoading);
        root.addView(activityBox);
        historyView = text("", 1, MUTED, false);
        root.addView(historyView);


        // Berita kripto umum (RSS publik, tanpa API key). Satu-satunya bagian
        // wallet yang memakai internet; transaksi tetap P2P 8334 tanpa URL.
        LinearLayout newsCard = new LinearLayout(this);
        newsCard.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams newsLp = new LinearLayout.LayoutParams(-1, -2);
        newsLp.setMargins(0, dp(48), 0, dp(8)); newsCard.setLayoutParams(newsLp);
        newsCard.addView(text("Berita kripto", 20, INK, true));
        TextView newsSub = text("Cointelegraph · ketuk judul untuk membaca di dalam ZQWallet", 13, MUTED, false);
        newsSub.setPadding(0, dp(8), 0, dp(10));
        newsCard.addView(newsSub);
        newsBox = new LinearLayout(this);
        newsBox.setOrientation(LinearLayout.VERTICAL);
        TextView newsLoading = text("Memuat berita…", 13, MUTED, false);
        newsLoading.setPadding(0, dp(14), 0, dp(14));
        newsBox.addView(newsLoading);
        newsCard.addView(newsBox);
        root.addView(newsCard);
        loadNews();

        // Form kirim (muncul saat Kirim ditekan, beranda tetap lega)
        LinearLayout sendCard = card();
        sendCardBox = sendCard;
        sendCard.setVisibility(android.view.View.GONE);
        sendCard.addView(text("Kirim CT", 20, INK, true));
        sendBalance = text("Saldo matang yang dapat dikirim: memuat…", 13, MUTED, false);
        sendBalance.setPadding(0, dp(8), 0, 0);
        sendCard.addView(sendBalance);
        TextView toLabel = text("Alamat tujuan", 13, MUTED, false);
        toLabel.setPadding(0, dp(16), 0, dp(8));
        sendCard.addView(toLabel);
        LinearLayout toRow = row();
        toView = new EditText(this);
        toView.setHint("CT…");
        toView.setTextColor(INK); toView.setHintTextColor(MUTED);
        toView.setBackground(solid(FIELD, dp(14)));
        toView.setPadding(dp(16), dp(14), dp(16), dp(14));
        toView.setSingleLine(true);
        toView.setTextSize(15);
        toView.setMinHeight(dp(52));
        toRow.addView(toView, new LinearLayout.LayoutParams(0, -2, 1f));
        Button paste = pill("Tempel", Color.rgb(34, 35, 40), GOLD);
        LinearLayout.LayoutParams pasteLp = new LinearLayout.LayoutParams(-2, -2);
        pasteLp.setMargins(dp(8), 0, 0, 0);
        paste.setLayoutParams(pasteLp);
        paste.setPadding(dp(16), dp(13), dp(16), dp(13));
        toRow.addView(paste);
        sendCard.addView(toRow);
        LinearLayout contactRow = row();
        TextView pickContact = text("Pilih dari kontak", 14, GOLD, true);
        pickContact.setPadding(0, dp(12), dp(20), dp(12));
        pickContact.setMinimumHeight(dp(48));
        pickContact.setOnClickListener(v -> pickContact());
        contactRow.addView(pickContact, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView saveContact = text("Simpan jadi kontak", 14, MUTED, false);
        saveContact.setPadding(0, dp(12), 0, dp(12));
        saveContact.setMinimumHeight(dp(48));
        saveContact.setOnClickListener(v ->
            addContactDialog(toView.getText().toString().trim()));
        contactRow.addView(saveContact);
        sendCard.addView(contactRow);
        paste.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                if (t != null && !t.toString().trim().isEmpty()) {
                    toView.setText(t.toString().trim());
                    setSendStatus("Alamat dari papan klip telah dimasukkan. Periksa kembali sebelum mengirim.");
                } else setSendStatus("Papan klip kosong. Salin alamat tujuan terlebih dahulu.");
            } else setSendStatus("Papan klip kosong. Salin alamat tujuan terlebih dahulu.");
        });
        LinearLayout amtHead = row();
        TextView amtLabel = text("Jumlah", 13, MUTED, false);
        amtHead.addView(amtLabel, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView maxBtn = text("Maks", 13, GOLD, true);
        maxBtn.setPadding(dp(14), dp(13), dp(4), dp(13)); maxBtn.setMinimumHeight(dp(48));
        amtHead.addView(maxBtn);
        amtHead.setPadding(0, dp(16), 0, dp(2));
        sendCard.addView(amtHead);
        amountView = new EditText(this);
        amountView.setHint("0 CT");
        amountView.setTextColor(INK); amountView.setHintTextColor(MUTED);
        amountView.setBackground(solid(FIELD, dp(14)));
        amountView.setPadding(dp(16), dp(14), dp(16), dp(14));
        amountView.setInputType(8194);
        amountView.setTextSize(20);
        amountView.setMinHeight(dp(56));
        sendCard.addView(amountView);
        maxBtn.setOnClickListener(v -> {
            if (address == null) return;
            long b = balance();
            amountView.setText((b / 1000) + "." + String.format("%03d", b % 1000));
        });
        Button scan = pill("Scan QR alamat", Color.rgb(34, 35, 40), INK);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.setMargins(0, dp(14), 0, dp(10)); scan.setLayoutParams(slp);
        sendCard.addView(scan);
        scan.setOnClickListener(v -> {
            if (checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                startActivityForResult(new Intent(this, ScanActivity.class), 7);
            } else {
                requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 8);
            }
        });
        Button send = pill("Kirim sekarang", GOLD, Color.BLACK);
        sendCard.addView(send, new LinearLayout.LayoutParams(-1, -2));
        sendStatus = text("", 13, Color.rgb(255, 200, 90), false);
        sendStatus.setPadding(0, dp(14), 0, 0);
        sendStatus.setLineSpacing(dp(2), 1.1f);
        sendCard.addView(sendStatus);
        root.addView(sendCard);

        // Keamanan (muncul dari baris Keamanan di bawah)
        LinearLayout secCard = card();
        secCard.setVisibility(android.view.View.GONE);
        secCard.addView(text("Keamanan", 20, INK, true));
        LinearLayout seedRow = row();
        seedRow.setPadding(0, dp(14), 0, dp(12));
        seedRow.setMinimumHeight(dp(60));
        seedRow.addView(new IconView("shield", GOLD), new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout seedText = new LinearLayout(this);
        seedText.setOrientation(LinearLayout.VERTICAL);
        seedText.setPadding(dp(14), 0, 0, 0);
        seedText.addView(text("Frasa pemulihan 12 kata", 15, INK, true));
        seedText.addView(text("Cadangan dan pemulihan wallet", 13, MUTED, false));
        seedRow.addView(seedText, new LinearLayout.LayoutParams(0, -2, 1f));
        seedRow.addView(text("›", 22, MUTED, false));
        seedRow.setOnClickListener(v -> seedMenu());
        secCard.addView(seedRow);
        LinearLayout keyRow = row();
        keyRow.setPadding(0, dp(12), 0, dp(8));
        keyRow.setMinimumHeight(dp(60));
        keyRow.addView(new IconView("key", GOLD), new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout keyText = new LinearLayout(this);
        keyText.setOrientation(LinearLayout.VERTICAL);
        keyText.setPadding(dp(14), 0, 0, 0);
        keyText.addView(text("Kunci privat", 15, INK, true));
        keyText.addView(text("Salin hanya untuk cadangan pribadi", 13, MUTED, false));
        keyRow.addView(keyText, new LinearLayout.LayoutParams(0, -2, 1f));
        keyRow.addView(text("›", 22, MUTED, false));
        secCard.addView(keyRow);
        LinearLayout contactSecRow = row();
        contactSecRow.setPadding(0, dp(12), 0, dp(8));
        contactSecRow.setMinimumHeight(dp(60));
        contactSecRow.addView(new IconView("contact", GOLD), new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout contactSecText = new LinearLayout(this);
        contactSecText.setOrientation(LinearLayout.VERTICAL);
        contactSecText.setPadding(dp(14), 0, 0, 0);
        contactSecText.addView(text("Kontak alamat", 15, INK, true));
        contactSecText.addView(text("Simpan nama dan alamat CT tujuan", 13, MUTED, false));
        contactSecRow.addView(contactSecText, new LinearLayout.LayoutParams(0, -2, 1f));
        contactSecRow.addView(text("›", 22, MUTED, false));
        contactSecRow.setOnClickListener(v -> contactsMenu());
        secCard.addView(contactSecRow);
        LinearLayout bioRow = row();
        bioRow.setPadding(0, dp(12), 0, dp(8));
        bioRow.setMinimumHeight(dp(60));
        bioRow.addView(new IconView("finger", GOLD), new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout bioText = new LinearLayout(this);
        bioText.setOrientation(LinearLayout.VERTICAL);
        bioText.setPadding(dp(14), 0, 0, 0);
        bioText.addView(text("Biometrik", 15, INK, true));
        bioStatus = text("", 13, MUTED, false);
        bioText.addView(bioStatus);
        bioRow.addView(bioText, new LinearLayout.LayoutParams(0, -2, 1f));
        bioRow.addView(text("›", 22, MUTED, false));
        bioRow.setOnClickListener(v -> toggleBiometric());
        secCard.addView(bioRow);
        LinearLayout passRow = row();
        passRow.setPadding(0, dp(12), 0, dp(8));
        passRow.setMinimumHeight(dp(60));
        passRow.addView(new IconView("lock", GOLD), new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout passText = new LinearLayout(this);
        passText.setOrientation(LinearLayout.VERTICAL);
        passText.setPadding(dp(14), 0, 0, 0);
        passText.addView(text("Kata sandi wallet", 15, INK, true));
        passwordStatus = text("", 13, MUTED, false);
        passText.addView(passwordStatus);
        passRow.addView(passText, new LinearLayout.LayoutParams(0, -2, 1f));
        passRow.addView(text("›", 22, MUTED, false));
        passRow.setOnClickListener(v -> changePasswordDialog());
        secCard.addView(passRow);
        LinearLayout watchRow = row();
        watchRow.setPadding(0, dp(12), 0, dp(8));
        watchRow.setMinimumHeight(dp(60));
        watchRow.addView(new IconView("eye", GOLD), new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout watchText = new LinearLayout(this);
        watchText.setOrientation(LinearLayout.VERTICAL);
        watchText.setPadding(dp(14), 0, 0, 0);
        watchText.addView(text("Alamat pantauan", 15, INK, true));
        watchText.addView(text("Pantau alamat pihak lain, tidak dapat mengirim", 13, MUTED, false));
        watchRow.addView(watchText, new LinearLayout.LayoutParams(0, -2, 1f));
        watchRow.addView(text("›", 22, MUTED, false));
        watchRow.setOnClickListener(v -> watchOnlyMenu());
        secCard.addView(watchRow);
        root.addView(secCard);
        LinearLayout secEntry = row();
        secEntry.setPadding(0, dp(36), 0, dp(12));
        secEntry.setMinimumHeight(dp(56));
        secEntry.addView(text("Keamanan", 16, INK, true), new LinearLayout.LayoutParams(0, -2, 1f));
        secEntry.addView(text("›", 24, MUTED, false));
        secEntry.setOnClickListener(v -> {
            boolean show = secCard.getVisibility() != android.view.View.VISIBLE;
            secCard.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
            if (show) scroll.post(() -> scroll.smoothScrollTo(0, secCard.getTop()));
        });
        root.addView(secEntry);
        TextView warn = text("Frasa pemulihan dan kunci privat adalah kunci wallet Anda. Jangan pernah membagikannya kepada siapa pun, termasuk pihak yang mengaku sebagai admin.", 13, MUTED, false);
        warn.setLineSpacing(dp(3), 1.15f);
        warn.setPadding(0, dp(16), 0, 0);
        root.addView(warn);

        // Toolbar Liquid Glass kayak air: penanda aktif kaca cair bisa
        // digeser/ditarik antar tab, mengalir dan meregang mengikuti
        // jari, menetap di tab tujuan. Ketuk biasa tetap jalan.
        frame = new android.widget.FrameLayout(this);
        frame.addView(scroll);
        navBar = new android.widget.FrameLayout(this);
        GradientDrawable navGlass = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(222, 52, 52, 58), Color.argb(205, 30, 30, 36),
                      Color.argb(215, 20, 20, 24)});
        navGlass.setCornerRadius(dp(34));
        navGlass.setStroke(1, Color.argb(120, 255, 255, 255));
        navBar.setBackground(navGlass);
        navBar.setElevation(dp(18));
        navBar.setPadding(dp(10), dp(10), dp(10), dp(10));
        // Penanda kaca cair di belakang ikon: gradasi emas tembus cahaya,
        // tepi cahaya putih, sudut sangat membulat seperti tetes air.
        navIndicator = new android.view.View(this);
        GradientDrawable drop = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(120, 255, 226, 140), Color.argb(72, 212, 175, 55),
                      Color.argb(46, 212, 175, 55)});
        drop.setCornerRadius(dp(28));
        drop.setStroke(1, Color.argb(150, 255, 240, 190));
        navIndicator.setBackground(drop);
        navBar.addView(navIndicator, new android.widget.FrameLayout.LayoutParams(dp(60), dp(56)));
        LinearLayout nav = row();
        String[][] navDef = {{"home", "Beranda"}, {"send", "Kirim"}, {"receive", "Terima"}, {"history", "Riwayat"}};
        final Runnable[] navAction = new Runnable[4];
        for (int i = 0; i < 4; i++) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(0, dp(7), 0, dp(7));
            item.setMinimumHeight(dp(56));
            item.setContentDescription(navDef[i][1]);
            navIcons[i] = new IconView(navDef[i][0], i == 0 ? GOLD : MUTED);
            item.addView(navIcons[i], new LinearLayout.LayoutParams(dp(22), dp(22)));
            TextView nl = text(navDef[i][1], 12, i == 0 ? GOLD : MUTED, i == 0);
            nl.setPadding(0, dp(4), 0, 0);
            navLabels[i] = nl;
            item.addView(nl);
            final int idx = i;
            navAction[i] = () -> {
                selectNav(idx);
                if (idx == 0) { sendCard.setVisibility(android.view.View.GONE); selectTab(true); scroll.post(() -> scroll.smoothScrollTo(0, 0)); }
                else if (idx == 1) { sendCard.setVisibility(android.view.View.VISIBLE); scroll.post(() -> scroll.smoothScrollTo(0, sendCard.getTop())); toView.requestFocus(); }
                else if (idx == 2) {
                    if (address != null) showQr();
                    else { selectNav(0); statusView.setText("Tunggu hingga wallet selesai dimuat."); }
                }
                else { sendCard.setVisibility(android.view.View.GONE); selectTab(false); scroll.post(() -> scroll.smoothScrollTo(0, tabs.getTop())); }
            };
            navItems[i] = item;
            nav.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        navBar.addView(nav, new android.widget.FrameLayout.LayoutParams(-1, -2));
        // Geser/ditarik: penanda mengikuti jari sambil meregang seperti
        // cairan, dilepas menetap di tab terdekat. Gerak kecil = ketuk.
        final float[] downX = {0f}, lastX = {0f};
        final boolean[] moved = {false};
        navBar.setOnTouchListener((v, e) -> {
            float innerW = v.getWidth() - v.getPaddingLeft() - v.getPaddingRight();
            if (innerW <= 0) return false;
            float x = e.getX() - v.getPaddingLeft();
            float tabW = innerW / 4f;
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    downX[0] = e.getX(); lastX[0] = e.getX(); moved[0] = false;
                    navDragging = true;
                    navIndicator.animate().cancel();
                    return true;
                case android.view.MotionEvent.ACTION_MOVE: {
                    float dx = e.getX() - lastX[0];
                    lastX[0] = e.getX();
                    if (Math.abs(e.getX() - downX[0]) > dp(8)) moved[0] = true;
                    if (moved[0]) {
                        float center = NavLiquid.clampCenter(x, innerW, 4);
                        navIndicator.setTranslationX(v.getPaddingLeft() + center - tabW / 2f);
                        float st = NavLiquid.stretch(dx, tabW);
                        navIndicator.setScaleX(st);
                        navIndicator.setScaleY(NavLiquid.squash(st));
                        int hover = NavLiquid.indexFromX(x, innerW, 4);
                        for (int i = 0; i < 4; i++) {
                            if (navIcons[i] != null) { navIcons[i].color = i == hover ? GOLD : MUTED; navIcons[i].invalidate(); }
                            if (navLabels[i] != null) navLabels[i].setTextColor(i == hover ? GOLD : MUTED);
                        }
                    }
                    return true;
                }
                case android.view.MotionEvent.ACTION_CANCEL:
                    // Geseran dibatalkan sistem: kembali ke tab aktif,
                    // jangan memicu aksi tab mana pun.
                    navDragging = false;
                    selectNav(navIndex);
                    return true;
                case android.view.MotionEvent.ACTION_UP: {
                    navDragging = false;
                    int idx = moved[0]
                        ? NavLiquid.settleIndex(NavLiquid.clampCenter(x, innerW, 4), innerW, 4)
                        : NavLiquid.indexFromX(x, innerW, 4);
                    pressAnim(navItems[idx]);
                    navAction[idx].run();
                    return true;
                }
            }
            return false;
        });
        selectNav(0);
        android.widget.FrameLayout.LayoutParams nlp =
            new android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        nlp.setMargins(dp(12), 0, dp(12), dp(16));
        frame.addView(navBar, nlp);
        setContentView(frame);

        root.setAlpha(0f); root.setTranslationY(dp(14));
        root.animate().alpha(1f).translationY(0).setDuration(420).start();

        statusView.setText("Memuat wallet…");
        String lastCrash = prefs.getString("last_crash", null);
        if (lastCrash != null) {
            prefs.edit().remove("last_crash").apply();
            statusView.setText("Aplikasi sempat tertutup (" + lastCrash + "). Wallet Anda tetap aman.");
        }
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            prefs.edit().putString("last_crash", e.getClass().getSimpleName() + ": " + e.getMessage()).commit();
            System.exit(1);
        });
        askPin();

        actionCols[0].setOnClickListener(v -> {
            pressAnim(actionCols[0]); selectNav(1);
            sendCard.setVisibility(android.view.View.VISIBLE);
            scroll.post(() -> scroll.smoothScrollTo(0, sendCard.getTop())); toView.requestFocus();
        });
        actionCols[1].setOnClickListener(v -> {
            pressAnim(actionCols[1]);
            if (address == null) { statusView.setText("Tunggu wallet selesai dimuat."); return; }
            showQr();
        });
        actionCols[2].setOnClickListener(v -> {
            pressAnim(actionCols[2]);
            if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 8);
            } else {
                startActivityForResult(new Intent(this, ScanActivity.class), 7);
            }
        });
        actionCols[3].setOnClickListener(v -> {
            pressAnim(actionCols[3]);
            if (address != null) copy("alamat", address, "Alamat tersalin");
            else statusView.setText("Tunggu hingga wallet selesai dimuat.");
        });
        send.setOnClickListener(v -> {
            if (address == null) { setSendStatus("Tunggu hingga wallet selesai dimuat."); return; }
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
            } catch (Exception e) { setSendStatus("Masukkan jumlah dalam bentuk angka, maksimal 3 angka di belakang koma."); return; }
            if (!Crypto.validAddress(to)) { setSendStatus("Alamat tujuan belum valid. Periksa kembali setiap karakternya."); return; }
            if (amt <= 0 || amt > balance()) {
                setSendStatus(immatureBalance() > 0
                        ? "Saldo matang tidak cukup. " + fmtCT(immatureBalance())
                          + " masih belum matang (coinbase baru dapat dibelanjakan setelah 100 blok)."
                        : "Saldo tidak cukup.");
                return;
            }
            dlg()
                .setTitle("Konfirmasi kirim")
                .setMessage("Kirim " + (amt / 1000) + "." + String.format("%03d", amt % 1000) + " CT ke alamat lengkap ini:\n" + to + "\n\nPeriksa setiap karakternya. Transaksi blockchain tidak dapat dibatalkan.")
                .setPositiveButton("Ya, kirim", (d, w) -> doSend(to, amt, send))
                .setNegativeButton("Batal", null)
                .show();
        });
        keyRow.setOnClickListener(v -> {
            if (priv == null) { statusView.setText("Tunggu wallet selesai dimuat."); return; }
            dlg().setTitle("Salin kunci privat?")
                .setMessage("Siapa pun yang memiliki kunci privat ini dapat mengambil isi wallet Anda. "
                    + "Papan klip dapat dibaca aplikasi lain. Lanjutkan hanya untuk cadangan pribadi.")
                .setPositiveButton("Ya, salin", (d, w) ->
                    copy("priv", String.format("%064x", priv), "Kunci privat tersalin. Jangan dibagikan."))
                .setNegativeButton("Batal", null).show();
        });
    }
    void doSend(String to, long amt, Button send) {
            long nonce = nextNonce();
            String body = address + ">" + to + ":" + amt + ":" + nonce + ":," + ":" + pub;
            byte[] digest = unhex(txid(body));
            String[] sig = Crypto.sign(priv, digest);
            if (!Crypto.verify(pub, digest, sig[0], sig[1])) { setSendStatus("Transaksi gagal ditandatangani. Coba lagi."); return; }
            String tx = address + ">" + to + ":" + amt + ":" + nonce + ":" + sig[0] + "," + sig[1] + ":" + pub;
            send.setEnabled(false); setSendStatus("Mengirim ke node…");
            new Thread(() -> {
              try {
                String[] f = tx.split("[:>]", -1);
                String json = "{\"sender\":\"" + f[0] + "\",\"recipient\":\"" + f[1] + "\",\"amount\":" + f[2]
                    + ",\"nonce\":" + f[3] + ",\"pubkey\":\"" + f[5] + "\",\"sig\":[\"" + f[4].split(",")[0]
                    + "\",\"" + f[4].split(",")[1] + "\"],\"txid\":\"" + txid(tx) + "\"}";
                boolean ok;
                try (P2pClient peer = P2pClient.seed()) {
                    long myHeight = blocks.isEmpty() ? 0 : blocks.size() - 1;
                    String myTip = blocks.isEmpty() ? ZERO64 : blocks.get(blocks.size() - 1)[2];
                    peer.connect(myHeight, myTip);
                    ok = peer.sendTx(json, txid(tx));
                }
                if (ok) pendingNonce = Math.max(pendingNonce, nonce + 1);
                runOnUiThread(() -> { send.setEnabled(true); setSendStatus(ok ? "Transaksi telah masuk ke mempool node dan menunggu blok penambang." : "Node menolak transaksi ini. Periksa alamat dan saldo, lalu coba lagi."); refresh(); });
              } catch (Exception e) {
                runOnUiThread(() -> { send.setEnabled(true); setSendStatus("Pengiriman gagal karena node tidak terjangkau. Periksa koneksi Anda, lalu coba lagi."); });
              }
            }).start();
    }

    void startWallet(String privHex) {
        new Thread(() -> {
            load(privHex);
            boolean online = syncNode();
            if (sessionPin != null) save();
            runOnUiThread(() -> { statusView.setText(syncNote.isEmpty() ? (online ? "Node aktif, rantai tersinkron." : "Node tidak terhubung, mode lokal.") : syncNote); refresh(); });
        }).start();
    }
    // Kunci utama wallet sekarang password panjang kayak MetaMask.
    // Wallet lama yang masih PIN 6 angka: PIN dipakai sekali buat
    // membuka, lalu langsung migrasi ke password (dialog tidak bisa
    // dilewati), sesudah itu PIN 6 angka tidak dipakai lagi. Biometrik
    // tetap jalan cepat membuka sesudah password dibuat.
    void askPin() {
        String enc = prefs.getString("enc_priv", null);
        // Biometrik dulu bila aktif dan tersedia; gagal/batal jatuh ke
        // password (atau PIN lama yang belum migrasi).
        if (enc != null && BiometricGate.enabled(this) && BiometricGate.available(this)
                && System.currentTimeMillis() >= prefs.getLong("pin_lock_until", 0)) {
            BiometricGate.unlock(this, new BiometricGate.Callback() {
                @Override public void onPin(String secret) { unlockWithSecret(secret, enc); }
                @Override public void onFallback(String reason) {
                    if (reason != null) statusView.setText(reason);
                    askUnlockDialog(enc);
                }
            });
            return;
        }
        askUnlockDialog(enc);
    }
    void unlockWithSecret(String secret, String enc) {
        statusView.setText("Membuka wallet…");
        new Thread(() -> {
            String hex = decryptPriv(secret, enc);
            runOnUiThread(() -> {
                if (hex == null) {
                    int fails = prefs.getInt("pin_fails", 0) + 1;
                    SharedPreferences.Editor ed = prefs.edit().putInt("pin_fails", fails);
                    String what = passwordMode() ? "Kata sandi" : "PIN";
                    if (fails >= 5) {
                        ed.putLong("pin_lock_until", System.currentTimeMillis() + 5 * 60 * 1000).putInt("pin_fails", 0);
                        statusView.setText(what + " salah 5 kali. Wallet dikunci 5 menit.");
                    } else {
                        statusView.setText(what + " salah. Sisa percobaan: " + (5 - fails));
                    }
                    ed.apply();
                    askUnlockDialog(enc);
                    return;
                }
                prefs.edit().putInt("pin_fails", 0).apply();
                sessionPin = secret;
                startWallet(hex);
                if (!passwordMode()) {
                    // Migrasi sekali: PIN lama sudah membuka wallet,
                    // sekarang wajib buat password panjang penggantinya.
                    migrateToPasswordDialog(secret);
                } else {
                    maybeOfferBiometric(secret);
                }
            });
        }).start();
    }
    EditText secretInput(String hint, boolean numericPin) {
        EditText input = new EditText(this);
        input.setPadding(dp(20), dp(16), dp(20), dp(16)); input.setMinHeight(dp(56));
        input.setInputType(numericPin
            ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD
            : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint(hint);
        return input;
    }
    void askUnlockDialog(String enc) {
        if (enc == null) { createPasswordDialog(); return; }
        boolean pwMode = passwordMode();
        EditText input = secretInput(pwMode ? "Kata sandi wallet" : "PIN 6 angka lama", !pwMode);
        AlertDialog.Builder b = dlg();
        b.setTitle(pwMode ? "Masukkan kata sandi" : "Masukkan PIN lama");
        b.setMessage(pwMode
            ? "Kata sandi untuk membuka wallet Anda."
            : "PIN 6 angka ini digunakan satu kali untuk membuka wallet lama Anda, "
              + "setelah itu langsung diganti dengan kata sandi panjang dan PIN tidak digunakan lagi.");
        b.setView(input);
        b.setCancelable(false);
        b.setPositiveButton("Buka", (d, w) -> {
            String secret = pwMode ? input.getText().toString()
                                   : input.getText().toString().trim();
            if (!pwMode && !Vault.isPin(secret)) {
                statusView.setText("PIN lama harus 6 angka."); askUnlockDialog(enc); return;
            }
            if (pwMode && secret.isEmpty()) {
                statusView.setText("Masukkan kata sandi."); askUnlockDialog(enc); return;
            }
            long lockUntil = prefs.getLong("pin_lock_until", 0);
            if (System.currentTimeMillis() < lockUntil) {
                statusView.setText("Terlalu banyak percobaan salah. Coba lagi nanti.");
                askUnlockDialog(enc);
                return;
            }
            unlockWithSecret(secret, enc);
        });
        b.show();
    }
    // Wallet baru: langsung password panjang, tidak ada PIN 6 angka.
    void createPasswordDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText pw = secretInput("Kata sandi baru, minimal 8 karakter", false);
        EditText confirm = secretInput("Ulangi kata sandi", false);
        formField(form, pw); formField(form, confirm);
        dlg().setTitle("Buat kata sandi wallet")
            .setMessage("Kata sandi panjang ini merupakan kunci utama wallet Anda. "
                + "Gunakan gabungan beberapa kata yang hanya Anda ketahui. "
                + "Apabila terlupa, wallet hanya dapat dipulihkan menggunakan frasa pemulihan 12 kata.")
            .setView(form).setCancelable(false)
            .setPositiveButton("Buat wallet", (d, w) -> {
                String secret = pw.getText().toString();
                String err = Vault.passwordError(secret, confirm.getText().toString());
                if (err != null) { statusView.setText(err); createPasswordDialog(); return; }
                prefs.edit().putString("unlock_mode", "password").apply();
                sessionPin = secret;
                startWallet(null);
                statusView.setText("Kata sandi " + Vault.strengthLabel(secret).toLowerCase()
                    + " tersimpan sebagai kunci utama wallet.");
                maybeOfferBiometric(secret);
            }).show();
    }
    // Migrasi PIN lama -> password panjang. Tidak bisa dilewati: sesudah
    // ini PIN 6 angka tidak dipakai lagi. Data lama baru ditimpa sesudah
    // hasil enkripsi ulang terbukti bisa dibuka password baru (Vault).
    void migrateToPasswordDialog(String oldPin) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText pw = secretInput("Kata sandi baru, minimal 8 karakter", false);
        EditText confirm = secretInput("Ulangi kata sandi", false);
        formField(form, pw); formField(form, confirm);
        dlg().setTitle("Ganti PIN menjadi kata sandi")
            .setMessage("PIN 6 angka dihilangkan. Buat kata sandi panjang sebagai kunci utama "
                + "wallet Anda: gabungan beberapa kata yang hanya Anda ketahui. "
                + "Setelah ini, PIN lama tidak dapat digunakan lagi. "
                + "Apabila kata sandi terlupa, pulihkan menggunakan frasa pemulihan 12 kata.")
            .setView(form).setCancelable(false)
            .setPositiveButton("Simpan kata sandi", (d, w) -> {
                String secret = pw.getText().toString();
                String err = Vault.passwordError(secret, confirm.getText().toString());
                if (err != null) { statusView.setText(err); migrateToPasswordDialog(oldPin); return; }
                applyNewPassword(oldPin, secret, true);
            }).show();
    }
    void changePasswordDialog() {
        if (priv == null || sessionPin == null) {
            statusView.setText("Tunggu wallet selesai dimuat."); return;
        }
        if (!passwordMode()) { migrateToPasswordDialog(sessionPin); return; }
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText current = secretInput("Kata sandi saat ini", false);
        EditText pw = secretInput("Kata sandi baru, minimal 8 karakter", false);
        EditText confirm = secretInput("Ulangi kata sandi baru", false);
        formField(form, current); formField(form, pw); formField(form, confirm);
        dlg().setTitle("Ganti kata sandi wallet")
            .setMessage("Masukkan kata sandi saat ini, lalu kata sandi baru. "
                + "Biometrik dinonaktifkan terlebih dahulu dan dapat diaktifkan kembali setelahnya.")
            .setView(form)
            .setPositiveButton("Ganti", (d, w) -> {
                if (!current.getText().toString().equals(sessionPin)) {
                    statusView.setText("Kata sandi saat ini salah."); return;
                }
                String secret = pw.getText().toString();
                String err = Vault.passwordError(secret, confirm.getText().toString());
                if (err != null) { statusView.setText(err); return; }
                applyNewPassword(sessionPin, secret, false);
            }).setNegativeButton("Batal", null).show();
    }
    // Enkripsi ulang private key + seed dari kunci lama ke password baru.
    // Keduanya diverifikasi dulu; prefs baru ditulis sekali sesudah
    // terbukti, jadi kegagalan di tengah tidak mengunci wallet.
    void applyNewPassword(String oldSecret, String newPassword, boolean migration) {
        statusView.setText("Menyimpan kata sandi baru…");
        new Thread(() -> {
            String encPriv = prefs.getString("enc_priv", null);
            String encSeed = prefs.getString("enc_seed", null);
            String freshPriv = encPriv == null
                ? Vault.encrypt(newPassword, String.format("%064x", priv))
                : Vault.reencrypt(oldSecret, newPassword, encPriv);
            String freshSeed = encSeed == null ? null
                : Vault.reencrypt(oldSecret, newPassword, encSeed);
            boolean ok = freshPriv != null && (encSeed == null || freshSeed != null);
            runOnUiThread(() -> {
                if (!ok) {
                    statusView.setText("Kata sandi gagal disimpan. Kunci lama masih berlaku. Coba lagi.");
                    if (migration) migrateToPasswordDialog(oldSecret);
                    return;
                }
                SharedPreferences.Editor ed = prefs.edit()
                    .putString("enc_priv", freshPriv)
                    .putString("unlock_mode", "password")
                    .putInt("pin_fails", 0).remove("pin_lock_until");
                if (freshSeed != null) ed.putString("enc_seed", freshSeed);
                ed.apply();
                sessionPin = newPassword;
                // Kunci biometrik lama menyimpan PIN/password lama: matikan,
                // tawarkan aktifkan lagi dengan password baru.
                BiometricGate.disable(this);
                prefs.edit().putBoolean("bio_offered", false).apply();
                statusView.setText(migration
                    ? "Kata sandi panjang aktif. PIN 6 angka sudah tidak digunakan lagi."
                    : "Kata sandi wallet telah diganti.");
                refresh();
                maybeOfferBiometric(newPassword);
            });
        }).start();
    }

    // ---------- Watch-only ----------
    // Pantau alamat orang lain: saldo + riwayat saja, tidak ada private
    // key-nya jadi tidak bisa kirim. Labelnya jelas di semua layar.
    void saveWatchOnly() {
        prefs.edit().putString("watch_only", watchOnly.serialize()).apply();
    }
    void watchOnlyMenu() {
        List<WatchOnly.Entry> all = watchOnly.all();
        String[] items = new String[all.size() + 1];
        for (int i = 0; i < all.size(); i++)
            items[i] = "Mode pantauan · " + all.get(i).name + "  ·  "
                + shortAddr(all.get(i).address) + "  ·  " + fmtCT(balanceOf(all.get(i).address));
        items[all.size()] = "+ Tambah alamat pantauan";
        dlg().setTitle("Alamat pantauan")
            .setMessage("Alamat yang hanya dipantau: lihat saldo dan riwayat, "
                + "tidak dapat mengirim karena kunci privatnya tidak terdapat pada wallet ini."
                + (all.isEmpty() ? "\n\nBelum ada alamat pantauan." : ""))
            .setItems(items, (d, w) -> {
                if (w == all.size()) { addWatchOnlyDialog(); return; }
                watchOnlyDetail(all.get(w));
            }).show();
    }
    void addWatchOnlyDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText nameIn = dialogInput("Nama pantauan, misalnya Penambang rekan");
        EditText addrIn = dialogInput("Alamat CT orang lain…");
        formField(form, nameIn);
        formField(form, addrIn);
        dlg().setTitle("Tambah alamat pantauan")
            .setMessage("Alamat ini hanya dipantau. Saldo dan riwayatnya dapat dilihat, "
                + "tetapi tidak dapat mengirim dari alamat ini.")
            .setView(form)
            .setPositiveButton("Pantau", (d, w) -> {
                String err = watchOnly.add(nameIn.getText().toString(),
                                            addrIn.getText().toString(), address);
                if (err != null) { statusView.setText(err); return; }
                saveWatchOnly();
                statusView.setText("Alamat pantauan tersimpan (mode pantauan).");
                watchOnlyMenu();
            }).setNegativeButton("Batal", null).show();
    }
    void watchOnlyDetail(WatchOnly.Entry e) {
        List<String> blockTxs = new ArrayList<>();
        for (String[] b : blocks) blockTxs.add(b[4]);
        List<WatchOnly.History> hist = WatchOnly.history(e.address, blockTxs);
        StringBuilder sb = new StringBuilder();
        sb.append("MODE PANTAUAN · hanya dipantau, tidak dapat mengirim\n\n");
        sb.append(e.address).append("\n\n");
        sb.append("Saldo matang: ").append(fmtCT(balanceOf(e.address)));
        long immature = immatureOf(e.address);
        if (immature > 0) sb.append("\nBelum matang: ").append(fmtCT(immature))
            .append(" (coinbase, 100 blok)");
        sb.append("\nTotal: ").append(fmtCT(totalBalanceOf(e.address)));
        sb.append("\n\nRiwayat:");
        if (hist.isEmpty()) sb.append("\nBelum ada transaksi di alamat ini.");
        int shown = 0;
        for (WatchOnly.History h : hist) {
            if (shown++ >= 20) { sb.append("\n…dan ").append(hist.size() - 20).append(" lagi"); break; }
            sb.append("\n").append(h.incoming ? "+" : "−").append(fmtCT(h.amount))
              .append(" · ").append(h.title).append(" · Blok #").append(h.block);
            if (!h.other.equals("COINBASE"))
                sb.append(h.incoming ? " · dari " : " · ke ").append(shortAddr(h.other));
        }
        dlg().setTitle("Mode pantauan · " + e.name)
            .setMessage(sb.toString())
            .setItems(new String[]{"Salin alamat", "Hapus pantauan"}, (d, w) -> {
                if (w == 0) copy("alamat", e.address, "Alamat pantauan tersalin");
                else {
                    watchOnly.remove(e.address); saveWatchOnly();
                    statusView.setText("Pantauan " + e.name + " dihapus.");
                }
            }).show();
    }
    long pausedAt = 0;
    @Override protected void onPause() { super.onPause(); pausedAt = System.currentTimeMillis(); }
    @Override protected void onResume() {
        super.onResume();
        if (pausedAt > 0 && priv != null && System.currentTimeMillis() - pausedAt > 2 * 60 * 1000) {
            priv = null; sessionPin = null; recreate();  // auto-lock 2 menit
        }
    }
    // ---------- Biometrik ----------
    String bioStatusText() {
        if (BiometricGate.enabled(this)) return "Aktif · sentuh sensor untuk membuka, kata sandi tetap dapat digunakan";
        if (BiometricGate.available(this)) return "Belum aktif · ketuk untuk mengaktifkan";
        return "Tidak tersedia pada perangkat ini · gunakan kata sandi";
    }
    void maybeOfferBiometric(String pin) {
        if (BiometricGate.enabled(this) || !BiometricGate.available(this)) return;
        if (prefs.getBoolean("bio_offered", false)) return;
        prefs.edit().putBoolean("bio_offered", true).apply();
        dlg().setTitle("Aktifkan biometrik?")
            .setMessage("Buka wallet menggunakan sidik jari atau wajah tanpa mengetik kata sandi setiap kali. "
                + "Kata sandi panjang tetap menjadi kunci utama dan selalu dapat digunakan.")
            .setPositiveButton("Aktifkan", (d, w) -> {
                boolean ok = BiometricGate.enrollPin(this, pin);
                statusView.setText(ok ? "Biometrik aktif. Buka wallet berikutnya menggunakan sidik jari atau wajah."
                    : "Biometrik gagal diaktifkan pada perangkat ini. Gunakan kata sandi.");
                refresh();
            })
            .setNegativeButton("Nanti", null).show();
    }
    void toggleBiometric() {
        if (sessionPin == null) { statusView.setText("Tunggu wallet selesai dimuat."); return; }
        if (BiometricGate.enabled(this)) {
            dlg().setTitle("Matikan biometrik?")
                .setMessage("Wallet hanya dapat dibuka menggunakan kata sandi.")
                .setPositiveButton("Matikan", (d, w) -> {
                    BiometricGate.disable(this);
                    statusView.setText("Biometrik dimatikan.");
                    refresh();
                }).setNegativeButton("Batal", null).show();
        } else if (!BiometricGate.available(this)) {
            statusView.setText("Perangkat ini tidak memiliki biometrik yang terdaftar. "
                + "Daftarkan sidik jari atau wajah pada Pengaturan perangkat terlebih dahulu. Wallet tetap dapat dibuka menggunakan kata sandi.");
        } else {
            boolean ok = BiometricGate.enrollPin(this, sessionPin);
            statusView.setText(ok ? "Biometrik aktif."
                : "Biometrik gagal diaktifkan pada perangkat ini. Gunakan kata sandi.");
            refresh();
        }
    }

    // ---------- Kontak alamat ----------
    void saveContacts() {
        prefs.edit().putString("contacts", contacts.serialize()).apply();
    }
    void contactsMenu() {
        List<Contacts.Entry> all = contacts.all();
        String[] items = new String[all.size() + 1];
        for (int i = 0; i < all.size(); i++)
            items[i] = all.get(i).name + "  ·  " + shortAddr(all.get(i).address);
        items[all.size()] = "+ Tambah kontak";
        dlg().setTitle("Kontak alamat")
            .setMessage(all.isEmpty() ? "Belum ada kontak. Simpan alamat CT tujuan untuk menghindari kesalahan pengetikan." : null)
            .setItems(items, (d, w) -> {
                if (w == all.size()) { addContactDialog(""); return; }
                Contacts.Entry e = all.get(w);
                dlg().setTitle(e.name)
                    .setMessage(e.address)
                    .setItems(new String[]{"Kirim ke kontak ini", "Salin alamat", "Hapus kontak"},
                        (d2, w2) -> {
                            if (w2 == 0) {
                                toView.setText(e.address);
                                if (sendCardBox != null) {
                                    sendCardBox.setVisibility(android.view.View.VISIBLE);
                                    if (mainScroll != null) mainScroll.post(() ->
                                        mainScroll.smoothScrollTo(0, sendCardBox.getTop()));
                                }
                                setSendStatus("Alamat " + e.name + " telah dimasukkan ke formulir pengiriman.");
                            } else if (w2 == 1) {
                                copy("alamat", e.address, "Alamat " + e.name + " tersalin");
                            } else {
                                contacts.remove(e.address); saveContacts();
                                statusView.setText("Kontak " + e.name + " dihapus.");
                            }
                        }).show();
            }).show();
    }
    void pickContact() {
        List<Contacts.Entry> all = contacts.all();
        if (all.isEmpty()) {
            setSendStatus("Belum ada kontak. Simpan melalui menu Keamanan › Kontak alamat.");
            return;
        }
        String[] items = new String[all.size()];
        for (int i = 0; i < all.size(); i++)
            items[i] = all.get(i).name + "  ·  " + shortAddr(all.get(i).address);
        dlg().setTitle("Pilih kontak")
            .setItems(items, (d, w) -> {
                toView.setText(all.get(w).address);
                statusView.setText("Alamat " + all.get(w).name + " telah dimasukkan ke formulir pengiriman.");
            }).show();
    }
    void addContactDialog(String prefillAddress) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText nameIn = dialogInput("Nama kontak");
        EditText addrIn = dialogInput("Alamat CT…");
        addrIn.setText(prefillAddress == null ? "" : prefillAddress);
        formField(form, nameIn);
        formField(form, addrIn);
        dlg().setTitle("Tambah kontak")
            .setView(form)
            .setPositiveButton("Simpan", (d, w) -> {
                String err = contacts.add(nameIn.getText().toString(),
                                          addrIn.getText().toString());
                if (err != null) { statusView.setText(err); return; }
                saveContacts();
                statusView.setText("Kontak tersimpan.");
            }).setNegativeButton("Batal", null).show();
    }

    // ---------- Multi-akun ----------
    void accountMenu() {
        if (priv == null || sessionPin == null) { statusView.setText("Tunggu wallet selesai dimuat."); return; }
        if (prefs.getString("enc_seed", null) == null) {
            dlg().setTitle("Multi-akun")
                .setMessage("Multi-akun berasal dari satu frasa pemulihan yang sama, "
                    + "setiap akun memiliki alamat yang berbeda. Wallet Anda belum memiliki frasa pemulihan, "
                    + "buat atau pulihkan terlebih dahulu melalui menu Keamanan › Frasa pemulihan.")
                .setPositiveButton("Ke menu frasa pemulihan", (d, w) -> seedMenu())
                .setNegativeButton("Tutup", null).show();
            return;
        }
        statusView.setText("Memuat akun…");
        new Thread(() -> {
            String seed = decryptText(sessionPin, prefs.getString("enc_seed", ""));
            if (seed == null) {
                runOnUiThread(() -> statusView.setText("Frasa pemulihan tidak dapat dibuka."));
                return;
            }
            String[] addrs = new String[accountCount];
            for (int i = 0; i < accountCount; i++)
                addrs[i] = Crypto.addressOf(Crypto.pubHex(Bip39.derivePriv(seed, i)));
            runOnUiThread(() -> {
                boolean canAdd = accountCount < Bip39.MAX_ACCOUNTS;
                String[] items = new String[accountCount + (canAdd ? 1 : 0)];
                for (int i = 0; i < accountCount; i++)
                    items[i] = (i == accountIndex ? "✓ " : "") + "Akun " + (i + 1)
                        + "  ·  " + shortAddr(addrs[i]) + "  ·  " + fmtCT(balanceOf(addrs[i]));
                if (canAdd) items[accountCount] = "+ Akun baru";
                statusView.setText("");
                dlg().setTitle("Pilih akun")
                    .setMessage("Semua akun berasal dari frasa pemulihan yang sama. Saldo yang ditampilkan adalah saldo matang setiap akun.")
                    .setItems(items, (d, w) -> {
                        if (canAdd && w == accountCount) {
                            accountCount++;
                            prefs.edit().putInt("acct_count", accountCount).apply();
                            switchAccount(accountCount - 1);
                        } else if (w != accountIndex) {
                            switchAccount(w);
                        }
                    }).show();
            });
        }).start();
    }
    void switchAccount(int idx) {
        statusView.setText("Pindah ke Akun " + (idx + 1) + "…");
        new Thread(() -> {
            String seed = decryptText(sessionPin, prefs.getString("enc_seed", ""));
            if (seed == null) {
                runOnUiThread(() -> statusView.setText("Frasa pemulihan tidak dapat dibuka."));
                return;
            }
            BigInteger derived = Bip39.derivePriv(seed, idx);
            priv = derived; pub = Crypto.pubHex(priv); address = Crypto.addressOf(pub);
            accountIndex = idx;
            pendingNonce = -1;
            prefs.edit().putInt("acct_active", idx)
                .putString("enc_priv", encryptPriv(sessionPin)).apply();
            syncNode();
            runOnUiThread(() -> {
                statusView.setText("Akun " + (idx + 1) + " aktif · " + shortAddr(address));
                refresh();
            });
        }).start();
    }

    void seedMenu() {
        if (priv == null || sessionPin == null) { statusView.setText("Tunggu wallet selesai dimuat."); return; }
        boolean hasSeed = prefs.getString("enc_seed", null) != null;
        String[] items = hasSeed
            ? new String[]{"Lihat frasa pemulihan", "Pulihkan dari frasa pemulihan lain"}
            : new String[]{"Buat frasa pemulihan baru (alamat baru)", "Pulihkan dari frasa pemulihan",
                           "Tetap menggunakan wallet lama"};
        dlg().setTitle("Frasa pemulihan")
            .setMessage(hasSeed ? "Wallet ini sudah memiliki frasa pemulihan."
                : "Wallet lama Anda tetap dapat digunakan dan dananya tidak hilang. "
                + "Frasa pemulihan baru membuat alamat baru; dana pada alamat lama tetap berada di alamat tersebut "
                + "dan dapat Anda kirim sendiri ke alamat baru apabila dikehendaki.")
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
                if (seed == null) { statusView.setText("Frasa pemulihan tidak dapat dibuka."); return; }
                dlg().setTitle("Frasa pemulihan Anda")
                    .setMessage(numbered(seed) + "\n\nTulis di kertas. Jangan screenshot, jangan bagikan. "
                        + "Siapa pun yang memiliki 12 kata ini dapat mengambil isi wallet.")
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
        dlg().setTitle("Catat 12 kata ini")
            .setMessage(numbered(seed) + "\n\nTulis di kertas sekarang. Jangan screenshot, jangan simpan di chat. "
                + "Apabila catatan ini hilang dan perangkat rusak, wallet tidak dapat dipulihkan.")
            .setPositiveButton("Sudah dicatat", (d, w) -> confirmSeed(seed))
            .setNegativeButton("Batal", null).show();
    }
    void confirmSeed(String seed) {
        String[] w = seed.split(" ");
        java.security.SecureRandom r = new java.security.SecureRandom();
        final int a = r.nextInt(12); int bTmp;
        do { bTmp = r.nextInt(12); } while (bTmp == a); final int b = bTmp;
        EditText input = dialogInput("kata ke-" + (a + 1) + " lalu kata ke-" + (b + 1) + ", pisah spasi");
        dlg().setTitle("Konfirmasi catatan")
            .setMessage("Ketik kata ke-" + (a + 1) + " dan kata ke-" + (b + 1) + " dari catatan Anda.")
            .setView(input)
            .setPositiveButton("Aktifkan", (d, x) -> {
                String[] ans = input.getText().toString().trim().toLowerCase().split("\\s+");
                if (ans.length == 2 && ans[0].equals(w[a]) && ans[1].equals(w[b])) activateSeed(seed);
                else statusView.setText("Kata konfirmasi salah. Frasa pemulihan belum diaktifkan. Coba lagi melalui menu frasa pemulihan.");
            }).setNegativeButton("Batal", null).show();
    }
    void importSeed() {
        EditText input = dialogInput("12 kata frasa pemulihan, pisahkan dengan spasi");
        dlg().setTitle("Pulihkan wallet")
            .setMessage("Masukkan 12 kata frasa pemulihan. Alamat wallet akan berganti ke alamat dari frasa pemulihan ini; "
                + "dana di alamat sebelumnya tetap di alamat itu.")
            .setView(input)
            .setPositiveButton("Pulihkan", (d, x) -> {
                String seed = input.getText().toString().trim().toLowerCase().replaceAll("\\s+", " ");
                if (!Bip39.valid(seed)) { statusView.setText("Frasa pemulihan tidak valid. Periksa kembali kata dan urutannya."); return; }
                activateSeed(seed);
            }).setNegativeButton("Batal", null).show();
    }
    void activateSeed(String seed) {
        statusView.setText("Mengaktifkan alamat dari frasa pemulihan…");
        new Thread(() -> {
            BigInteger derived = Bip39.derivePriv(seed);
            String oldAddress = address;
            priv = derived; pub = Crypto.pubHex(priv); address = Crypto.addressOf(pub);
            accountIndex = 0; accountCount = 1; pendingNonce = -1;
            prefs.edit().putString("enc_seed", encryptText(sessionPin, seed))
                .putString("enc_priv", encryptPriv(sessionPin))
                .putInt("acct_active", 0).putInt("acct_count", 1).apply();
            boolean online = syncNode();
            runOnUiThread(() -> {
                statusView.setText("Alamat frasa pemulihan aktif: " + address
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
            img.setPadding(dp(18), dp(10), dp(18), dp(4));
            img.setBackgroundColor(Color.WHITE);
            img.setContentDescription("QR alamat penerimaan CT Anda");
            img.setAdjustViewBounds(true);
            dlg()
                .setTitle("Terima CT")
                .setMessage("Tunjukkan QR ini ke pengirim, atau salin alamatnya:\n\n" + address)
                .setView(img)
                .setPositiveButton("Salin alamat", (d, w) -> copy("alamat", address, "Alamat tersalin"))
                .setNegativeButton("Tutup", null)
                .setOnDismissListener(d -> { if (navIndex == 2) selectNav(0); })
                .show();
        } catch (Exception e) { statusView.setText("QR gagal dibuat. Salin alamat dari beranda."); }
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 7 && res == RESULT_OK && data != null) {
            String text = data.getStringExtra("result");
            if (text != null) {
                toView.setText(text.trim());
                if (sendCardBox != null) {
                    sendCardBox.setVisibility(android.view.View.VISIBLE);
                    if (mainScroll != null) mainScroll.post(() ->
                        mainScroll.smoothScrollTo(0, sendCardBox.getTop()));
                }
                selectNav(1);
                setSendStatus("Alamat dari QR telah dimasukkan ke formulir pengiriman. Periksa kembali sebelum mengirim.");
            }
        }
    }
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == 8 && grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
            startActivityForResult(new Intent(this, ScanActivity.class), 7);
        } else if (req == 8) {
            setSendStatus("Izin kamera ditolak sehingga pemindaian QR tidak dapat dilakukan. Alamat dapat ditempel secara manual pada formulir pengiriman.");
        }
    }
}
