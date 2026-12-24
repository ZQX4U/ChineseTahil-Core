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
    TextView passwordStatus, languageStatus;
    boolean secCardOpen = false, syncOffline = false;
    String draftTo = "", draftAmount = "";
    android.view.View secCardBox;
    int accountIndex = 0, accountCount = 1;  // multi-akun dari seed yang sama
    static final int DIFFICULTY = 4, REWARD = 50000; // satuan li, 1 CT = 1000 li

    // Wallet menyambung langsung ke node lewat P2P TCP 8334, tanpa URL,
    // seperti Bitcoin. Seed node ada di P2pClient, tidak ditampilkan di UI.
    static final String ZERO64 = "0000000000000000000000000000000000000000000000000000000000000000";
    static final int COINBASE_MATURITY = Maturity.COINBASE_MATURITY;
    boolean nodeOnline = false;
    long pendingNonce = -1; // nonce sesudah tx kita yang masih di mempool node
    String syncNoteKey = ""; // kunci I18n, diterjemahkan saat ditampilkan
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
        syncOffline = false;
        // Sambung langsung ke P2P node (TCP 8334), handshake version/verack,
        // ambil rantai + mempool, validasi penuh lokal sebelum diterima.
        try (P2pClient peer = P2pClient.seed()) {
            long myHeight = blocks.isEmpty() ? 0 : blocks.size() - 1;
            String myTip = blocks.isEmpty() ? ZERO64 : blocks.get(blocks.size() - 1)[2];
            peer.connect(myHeight, myTip);
            if (!peer.ping()) { nodeOnline = false; syncNoteKey = "node_no_ping"; return false; }
            nodeOnline = true;
            java.util.List<String[]> fresh = parseChain(peer.getChain());
            // anti-eclipse/fork palsu: hanya terima rantai dengan total work lebih
            // besar dan reorg tidak lebih dalam dari 100 blok (sama seperti node)
            if (workOf(fresh).compareTo(workOf(blocks)) > 0) {
                int common = 0;
                while (common < blocks.size() && common < fresh.size()
                        && blocks.get(common)[2].equals(fresh.get(common)[2])) common++;
                if (blocks.size() - common > 100) {
                    syncNoteKey = "node_reorg_rejected";
                    return true;
                }
                java.util.List<String[]> old = blocks;
                blocks = fresh;
                if (!validate()) {
                    blocks = old;
                    syncNoteKey = "node_chain_invalid";
                    return true;
                }
                save();
            }
            // nonce berikutnya memperhitungkan tx kita yang masih di mempool
            pendingNonce = -1;
            try {
                // Mempool peer tidak terautentikasi: nonce raksasa dari
                // peer jahat tidak boleh menggeser nonce kirim kita
                // jauh dari nonce rantai (DoS/replay). Hanya terima
                // nonce dalam jendela wajar sesudah nonce rantai.
                long chainNonce = 0;
                for (String[] b : blocks) for (String tx : b[4].split(";")) {
                    String[] f = tx.split("[:>]", -1);
                    if (f.length == 6 && f[0].equals(address))
                        chainNonce = Math.max(chainNonce, Long.parseLong(f[3]) + 1);
                }
                for (Object o : peer.getMempool()) {
                    if (o instanceof java.util.Map) {
                        java.util.Map<?, ?> t = (java.util.Map<?, ?>) o;
                        if (address != null && address.equals(t.get("sender"))
                                && t.get("nonce") instanceof Long) {
                            long n = (Long) t.get("nonce");
                            if (n >= chainNonce && n < chainNonce + 1000)
                                pendingNonce = Math.max(pendingNonce, n + 1);
                        }
                    }
                }
            } catch (Exception ignored) {}
            syncNoteKey = "node_synced";
            return true;
        } catch (Exception e) {
            nodeOnline = false; syncOffline = true;
            syncNoteKey = "node_offline_local";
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
        ed.commit();  // kredensial/rantai: jangan hilang bila proses mati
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
    // False bila kunci tersimpan rusak: JANGAN diam-diam membuat
    // kunci baru (alamat berubah, dana lama seolah hilang). Pemanggil
    // mencoba pemulihan dari frasa pemulihan, atau memberi tahu
    // pengguna. Rantai cache yang rusak dibuang dan disinkron ulang
    // dari node, bukan membuat aplikasi crash berulang tiap dibuka.
    boolean load(String privHex) {
        String p = privHex != null ? privHex : prefs.getString("priv", null);
        if (p == null) {
            priv = Crypto.newPriv();
        } else {
            if (!p.matches("[0-9a-fA-F]{1,64}")) return false;
            priv = new BigInteger(p, 16);
            if (priv.signum() <= 0 || priv.compareTo(Crypto.N) >= 0) return false;
        }
        pub = Crypto.pubHex(priv); address = Crypto.addressOf(pub);
        if (!prefs.getBoolean("net_v4", false)) {
            prefs.edit().remove("chain").putBoolean("net_v4", true).apply();
        }
        blocks.clear();
        String chain = prefs.getString("chain", null);
        boolean chainOk = false;
        if (chain != null && !chain.trim().isEmpty()) {
            chainOk = true;
            for (String line : chain.split("\n")) {
                if (line.isEmpty()) continue;
                String[] fields = line.split("\t", -1);
                if (fields.length != 7) { chainOk = false; break; }
                blocks.add(fields);
            }
            if (chainOk && !validate()) chainOk = false;
        }
        if (!chainOk) {
            blocks.clear();
            genesis();
            prefs.edit().remove("chain").apply();
        }
        validCacheKey = blocks.size() + ":" + blocks.get(blocks.size() - 1)[2];
        validCacheVal = true;
        return true;
    }
    // Kunci privat rusak tetapi frasa pemulihan masih ada: turunkan
    // ulang kunci akun aktif dari frasa dan tulis ulang enc_priv.
    String recoverPrivFromSeed() {
        try {
            if (sessionPin == null) return null;
            String encSeed = prefs.getString("enc_seed", null);
            if (encSeed == null) return null;
            String seed = decryptText(sessionPin, encSeed);
            if (seed == null || !Bip39.valid(seed)) return null;
            String hex = String.format("%064x",
                Bip39.derivePriv(seed, accountIndex));
            prefs.edit().putString("enc_priv",
                encryptText(sessionPin, hex)).commit();
            return hex;
        } catch (Exception e) { return null; }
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
    boolean balanceHidden = false;
    IconView balanceEye;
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
    // Dialog adalah jendela terpisah dari activity: FLAG_SECURE di
    // activity saja tidak menutup dialog frasa pemulihan/kata sandi
    // dari screenshot dan perekaman layar, jadi tiap dialog dipasang
    // FLAG_SECURE sendiri saat ditampilkan.
    static class SecureBuilder extends AlertDialog.Builder {
        SecureBuilder(Context c) {
            super(c, android.R.style.Theme_DeviceDefault_Dialog_Alert);
        }
        @Override public AlertDialog show() {
            AlertDialog d = super.show();
            if (d.getWindow() != null)
                d.getWindow().setFlags(
                    android.view.WindowManager.LayoutParams.FLAG_SECURE,
                    android.view.WindowManager.LayoutParams.FLAG_SECURE);
            return d;
        }
    }
    AlertDialog.Builder dlg() { return new SecureBuilder(this); }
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
        if (a == null) return I18n.t("loading");
        return a.length() > 13 ? a.substring(0, 7) + "…" + a.substring(a.length() - 5) : a;
    }
    String fmtCT(long li) {
        String s = String.format(java.util.Locale.US, "%.3f", li / 1000.0)
            .replaceAll("0+$", "").replaceAll("\\.$", "");
        return s + " CT";
    }

    // Ikon garis digambar sendiri di Canvas (tanpa emoji, tanpa aset luar)
    class IconView extends android.view.View {
        String kind; int color;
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
                case "eyeoff": // mata tertutup: saldo disembunyikan
                    path.moveTo(cx - r * 1.15f, cy);
                    path.quadTo(cx, cy - r * 1.05f, cx + r * 1.15f, cy);
                    path.quadTo(cx, cy + r * 1.05f, cx - r * 1.15f, cy);
                    c.drawPath(path, p);
                    c.drawLine(cx - r * 0.95f, cy + r * 0.95f, cx + r * 0.95f, cy - r * 0.95f, p); break;
                case "lock": // gembok password
                    c.drawRoundRect(cx - r * 0.85f, cy - r * 0.15f, cx + r * 0.85f, cy + r, dp(4), dp(4), p);
                    c.drawArc(new android.graphics.RectF(cx - r * 0.55f, cy - r * 1.05f, cx + r * 0.55f, cy + r * 0.25f), 180, 180, false, p);
                    c.drawCircle(cx, cy + r * 0.42f, r * 0.16f, p); break;
                case "globe": // bola dunia pilihan bahasa
                    c.drawCircle(cx, cy, r, p);
                    c.drawLine(cx - r, cy, cx + r, cy, p);
                    c.drawArc(new android.graphics.RectF(cx - r * 0.45f, cy - r, cx + r * 0.45f, cy + r), 90, 180, false, p);
                    c.drawArc(new android.graphics.RectF(cx - r * 0.45f, cy - r, cx + r * 0.45f, cy + r), 270, 180, false, p);
                    break;
                default: c.drawCircle(cx, cy, r, p);
            }
        }
    }


    void loadNews() {
        new Thread(() -> {
            String xml = null;
            try {
                xml = fetchAllowed("https://cointelegraph.com/rss", 2000000,
                        "application/rss+xml, application/xml, text/xml");
                prefs.edit().putString("news_cache", xml).apply();
            } catch (Exception e) {
                xml = prefs.getString("news_cache", null);
            }
            final String data = xml;
            runOnUiThread(() -> showNews(data));
        }).start();
    }
    // Tanpa regex .*? (kuadratik pada RSS rusak/tidak tertutup):
    // cari tag pembuka/penutup secara linear, bersihkan sebagai teks.
    String xmlTag(String item, String tag) {
        String open = "<" + tag + ">", close = "</" + tag + ">";
        int a = item.indexOf(open);
        if (a < 0) return "";
        a += open.length();
        int b = item.indexOf(close, a);
        if (b < 0) return "";
        String inner = item.substring(a, b)
            .replace("<![CDATA[", "").replace("]]>", "");
        return NewsArticle.cleanText(inner);
    }
    String indoDate(String rss) {
        try {
            java.text.SimpleDateFormat in = new java.text.SimpleDateFormat(
                "EEE, dd MMM yyyy HH:mm:ss Z", java.util.Locale.US);
            java.text.SimpleDateFormat out = new java.text.SimpleDateFormat(
                "d MMM yyyy", I18n.locale());
            return out.format(in.parse(rss.trim()));
        } catch (Exception e) { return ""; }
    }
    void showNews(String xml) {
        if (newsBox == null) return;
        newsBox.removeAllViews();
        if (xml == null || !xml.contains("<item>")) {
            TextView err = text(I18n.t("news_load_failed"), 13, MUTED, false);
            err.setPadding(0, dp(12), 0, dp(12)); err.setMinimumHeight(dp(52));
            err.setOnClickListener(v -> { newsBox.removeAllViews();
                newsBox.addView(text(I18n.t("loading_news"), 13, MUTED, false)); loadNews(); });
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
            TextView err = text(I18n.t("news_load_failed"), 13, MUTED, false);
            err.setPadding(0, dp(12), 0, dp(12)); err.setMinimumHeight(dp(52));
            err.setOnClickListener(v -> { newsBox.removeAllViews();
                newsBox.addView(text(I18n.t("loading_news"), 13, MUTED, false)); loadNews(); });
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

        TextView back = text("‹  " + I18n.t("home"), 16, GOLD, true);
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

        newsReaderBody = text(I18n.t("loading_article"), 16, MUTED, false);
        newsReaderBody.setLineSpacing(dp(4), 1.32f);
        page.addView(newsReaderBody);
        newsReaderRetry = pill(I18n.t("retry"), Color.rgb(34, 35, 40), GOLD);
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(-2, -2);
        retryLp.setMargins(0, dp(22), 0, 0);
        newsReaderRetry.setLayoutParams(retryLp);
        newsReaderRetry.setVisibility(android.view.View.GONE);
        newsReaderRetry.setOnClickListener(v -> loadNewsArticle(gen, url, summary));
        page.addView(newsReaderRetry);
        TextView note = text(I18n.t("article_source_note"), 12, MUTED, false);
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
            newsReaderBody.setText(I18n.t("loading_article"));
            newsReaderBody.setTextColor(MUTED);
        }
        if (newsReaderRetry != null) newsReaderRetry.setVisibility(android.view.View.GONE);
        new Thread(() -> {
            String body = null;
            try {
                String html = fetchAllowed(url, 1500000, "text/html");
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
                body = summary + I18n.t("article_summary_note");
            final String result = body;
            runOnUiThread(() -> {
                if (gen != newsReaderGen || newsReaderBody == null) return;
                if (result != null) {
                    newsReaderBody.setText(result);
                    newsReaderBody.setTextColor(INK);
                    if (newsReaderRetry != null)
                        newsReaderRetry.setVisibility(android.view.View.GONE);
                } else {
                    newsReaderBody.setText(I18n.t("article_load_failed"));
                    newsReaderBody.setTextColor(MUTED);
                    if (newsReaderRetry != null)
                        newsReaderRetry.setVisibility(android.view.View.VISIBLE);
                }
            });
        }).start();
    }
    // Satu-satunya jalur ambil berita (RSS + artikel): hanya HTTPS
    // Cointelegraph, pengalihan diperiksa ulang tiap hop, ukuran
    // dibatasi keras. Tidak ada WebView/JavaScript sama sekali.
    String fetchAllowed(String url, int maxBytes, String accept) throws Exception {
        String current = url;
        for (int hop = 0; hop < 4; hop++) {
            if (!NewsArticle.allowedUrl(current)) throw new Exception("alamat berita tidak diizinkan");
            java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                new java.net.URL(current).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(8000); c.setReadTimeout(12000);
            c.setRequestProperty("User-Agent", "CTWallet");
            c.setRequestProperty("Accept", accept);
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
                    if (out.size() + n > maxBytes) throw new Exception("berita terlalu besar");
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
        balanceView.setText(balanceHidden ? "****** CT" : fmtCT(bal));
        if (balanceEye != null) {
            balanceEye.kind = balanceHidden ? "eyeoff" : "eye";
            balanceEye.setContentDescription(balanceHidden
                ? I18n.t("show_balance") : I18n.t("hide_balance"));
            balanceEye.invalidate();
        }
        if (balanceSub != null) {
            long immature = immatureBalance();
            balanceSub.setText((balanceHidden ? I18n.t("balance_hidden")
                    : immature > 0
                    ? I18n.t("balance_mature_immature", fmtCT(bal), fmtCT(immature))
                    : "ChineseTahil · Mainnet")
                    + (syncOffline ? I18n.t("offline_last_synced") : ""));
        }
        if (networkDot != null) {
            networkDot.setText("● " + I18n.t(nodeOnline ? "active" : "offline"));
            networkDot.setTextColor(nodeOnline ? Color.rgb(120, 220, 160)
                    : Color.rgb(255, 160, 120));
        }
        if (addressView != null) addressView.setText(shortAddr(address));
        if (accountView != null) accountView.setText(I18n.t("account_n", accountIndex + 1) + "  ›");
        if (bioStatus != null) bioStatus.setText(bioStatusText());
        if (passwordStatus != null) passwordStatus.setText(I18n.t(passwordMode()
            ? "password_long_status" : "pin_legacy_status"));
        if (languageStatus != null) languageStatus.setText(
            I18n.t("language_status", I18n.nativeName(I18n.getLang())));
        if (tokenBalance != null) tokenBalance.setText(balanceHidden ? "****** CT" : fmtCT(bal));
        if (sendBalance != null) sendBalance.setText(I18n.t("sendable_balance", balanceHidden ? "****** CT" : fmtCT(bal)));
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
                        title = I18n.t("block_reward"); sub = I18n.t("block_n", i); sign = "+";
                    } else if (f[0].equals(address)) {
                        title = I18n.t("send"); sub = I18n.t("to_block", shortAddr(f[1]), i);
                        sign = "−"; kind = "send"; amtColor = INK;
                    } else if (f[1].equals(address)) {
                        title = I18n.t("receive"); sub = I18n.t("from_block", shortAddr(f[0]), i); sign = "+";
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
                    line.addView(text(balanceHidden ? "****** CT" : sign + fmtCT(amt), 15, amtColor, true));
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
                TextView t = text(I18n.t("no_activity"), 16, INK, true);
                t.setPadding(0, dp(12), 0, dp(4));
                empty.addView(t);
                TextView s = text(I18n.t("no_activity_sub"), 13, MUTED, false);
                s.setGravity(Gravity.CENTER);
                empty.addView(s);
                activityBox.addView(empty);
            }
            TextView foot = text(I18n.t("chain_height", blocks.size() - 1,
                I18n.t(validateCached() ? "valid" : "invalid")), 12, MUTED, false);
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
    // Kunci privat di papan klip: tandai sensitif (Android 13+ tidak
    // menampilkan pratinjau) dan hapus otomatis sesudah 60 detik bila
    // isinya masih kunci yang sama.
    void copySensitive(String value, String toast) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = ClipData.newPlainText("CT", value);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
        }
        cm.setPrimaryClip(clip);
        Toast.makeText(this, toast, Toast.LENGTH_SHORT).show();
        new android.os.Handler(getMainLooper()).postDelayed(() -> {
            try {
                if (cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                    CharSequence cur = cm.getPrimaryClip().getItemAt(0).getText();
                    if (cur != null && cur.toString().equals(value))
                        cm.setPrimaryClip(ClipData.newPlainText("", ""));
                }
            } catch (Exception ignored) {}
        }, 60000);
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
        // Hanya nama kelas pengecualian yang disimpan/ditampilkan:
        // pesan pengecualian bisa memuat potongan masukan pengguna.
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                prefs.edit().putString("last_crash",
                    e.getClass().getSimpleName()).commit();
            } catch (Throwable ignored) {}
            System.exit(1);
        });
        I18n.setLang(prefs.getString(I18n.PREF_KEY, I18n.ID));
        contacts = Contacts.parse(prefs.getString("contacts", null));
        watchOnly = WatchOnly.parse(prefs.getString("watch_only", null));
        accountCount = Math.max(1, Math.min(Bip39.MAX_ACCOUNTS,
            prefs.getInt("acct_count", 1)));
        accountIndex = Math.max(0, Math.min(accountCount - 1,
            prefs.getInt("acct_active", 0)));
        balanceHidden = prefs.getBoolean("hide_balance", false);
        buildUi();
        String lastCrash = prefs.getString("last_crash", null);
        if (lastCrash != null) {
            prefs.edit().remove("last_crash").apply();
            statusView.setText(I18n.t("app_closed", lastCrash));
        }
        askPin();
    }

    // Seluruh tampilan dibangun di sini agar ganti bahasa cukup
    // membangun ulang tampilan: sesi, saldo asli, dan draf formulir
    // tetap, wallet tidak dikunci ulang dan tidak ada saldo contoh.
    void buildUi() {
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
        brandText.addView(text("CTWallet", 17, INK, true));
        brandText.addView(text("ChineseTahil", 13, MUTED, false));
        brandRow.addView(brandText, new LinearLayout.LayoutParams(0, -2, 1f));
        networkDot = text("● " + I18n.t(nodeOnline ? "active" : "offline"), 12, Color.rgb(255, 160, 120), true);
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
        LinearLayout balanceLabelRow = row();
        balanceLabelRow.setGravity(Gravity.CENTER_VERTICAL);
        balanceLabelRow.addView(text(I18n.t("balance"), 14, MUTED, false));
        balanceEye = new IconView(balanceHidden ? "eyeoff" : "eye", GOLD);
        balanceEye.setPadding(dp(12), dp(12), dp(12), dp(12));
        balanceEye.setContentDescription(balanceHidden
            ? I18n.t("show_balance") : I18n.t("hide_balance"));
        balanceEye.setOnClickListener(v -> {
            pressAnim(balanceEye);
            balanceHidden = !balanceHidden;
            prefs.edit().putBoolean("hide_balance", balanceHidden).apply();
            refresh();
        });
        LinearLayout.LayoutParams eyeLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        eyeLp.setMargins(dp(4), 0, 0, 0);
        balanceLabelRow.addView(balanceEye, eyeLp);
        balanceText.addView(balanceLabelRow);
        balanceView = text(balanceHidden ? "****** CT" : "— CT", 34, INK, true);
        balanceView.setPadding(0, dp(6), 0, 0);
        balanceView.setLetterSpacing(-0.02f);
        balanceText.addView(balanceView);
        balanceSub = text(I18n.t("loading_balance"), 13, MUTED, false);
        balanceSub.setPadding(0, dp(6), 0, 0);
        balanceText.addView(balanceSub);
        balanceRow.addView(balanceText, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageView sycee = new ImageView(this);
        sycee.setImageResource(R.drawable.ct_sycee);
        sycee.setScaleType(ImageView.ScaleType.FIT_CENTER);
        sycee.setBackground(null);
        sycee.setContentDescription(I18n.t("sycee_desc"));
        LinearLayout.LayoutParams syceeLp = new LinearLayout.LayoutParams(dp(64), dp(38));
        syceeLp.setMargins(dp(12), dp(8), 0, 0);
        balanceRow.addView(sycee, syceeLp);
        bal.addView(balanceRow);
        LinearLayout addrChip = row();
        addrChip.setPadding(0, dp(18), 0, dp(6));
        addrChip.setMinimumHeight(dp(52));
        addressView = text(I18n.t("loading"), 14, MUTED, false);
        addrChip.addView(addressView, new LinearLayout.LayoutParams(0, -2, 1f));
        IconView copyIcon = new IconView("copy", GOLD);
        addrChip.addView(copyIcon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        addrChip.setContentDescription(I18n.t("copy_wallet_address"));
        addrChip.setOnClickListener(v -> {
            pressAnim(addrChip);
            if (address != null) copy("CT", address, I18n.t("address_copied"));
            else statusView.setText(I18n.t("wait_wallet"));
        });
        bal.addView(addrChip);
        // Pemilih multi-akun (satu seed, jalur BIP32 berbeda per akun)
        accountView = text(I18n.t("account_n", accountIndex + 1) + "  ›", 14, GOLD, true);
        accountView.setPadding(0, dp(10), dp(16), dp(12));
        accountView.setMinimumHeight(dp(48));
        accountView.setContentDescription(I18n.t("choose_account"));
        accountView.setOnClickListener(v -> { pressAnim(accountView); accountMenu(); });
        bal.addView(accountView, new LinearLayout.LayoutParams(-1, -2));
        root.addView(bal);

        // Baris aksi bulat
        LinearLayout actions = row();
        actions.setPadding(0, dp(36), 0, dp(8));
        String[][] acts = {{"send", I18n.t("send")}, {"receive", I18n.t("receive")}, {"scan", I18n.t("scan")}, {"copy", I18n.t("copy")}};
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
        tabToken = pill(I18n.t("assets"), Color.TRANSPARENT, GOLD);
        tabActivity = pill(I18n.t("activity"), Color.TRANSPARENT, MUTED);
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
        TextView actLoading = text(I18n.t("loading_activity"), 13, MUTED, false);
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
        newsCard.addView(text(I18n.t("crypto_news"), 20, INK, true));
        TextView newsSub = text(I18n.t("news_subtitle"), 13, MUTED, false);
        newsSub.setPadding(0, dp(8), 0, dp(10));
        newsCard.addView(newsSub);
        newsBox = new LinearLayout(this);
        newsBox.setOrientation(LinearLayout.VERTICAL);
        TextView newsLoading = text(I18n.t("loading_news"), 13, MUTED, false);
        newsLoading.setPadding(0, dp(14), 0, dp(14));
        newsBox.addView(newsLoading);
        newsCard.addView(newsBox);
        root.addView(newsCard);
        loadNews();

        // Form kirim (muncul saat Kirim ditekan, beranda tetap lega)
        LinearLayout sendCard = card();
        sendCardBox = sendCard;
        sendCard.setVisibility(android.view.View.GONE);
        sendCard.addView(text(I18n.t("send_ct"), 20, INK, true));
        sendBalance = text(I18n.t("sendable_loading"), 13, MUTED, false);
        sendBalance.setPadding(0, dp(8), 0, 0);
        sendCard.addView(sendBalance);
        TextView toLabel = text(I18n.t("destination_address"), 13, MUTED, false);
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
        if (!draftTo.isEmpty()) toView.setText(draftTo);
        toRow.addView(toView, new LinearLayout.LayoutParams(0, -2, 1f));
        Button paste = pill(I18n.t("paste"), Color.rgb(34, 35, 40), GOLD);
        LinearLayout.LayoutParams pasteLp = new LinearLayout.LayoutParams(-2, -2);
        pasteLp.setMargins(dp(8), 0, 0, 0);
        paste.setLayoutParams(pasteLp);
        paste.setPadding(dp(16), dp(13), dp(16), dp(13));
        toRow.addView(paste);
        sendCard.addView(toRow);
        LinearLayout contactRow = row();
        TextView pickContact = text(I18n.t("pick_from_contacts"), 14, GOLD, true);
        pickContact.setPadding(0, dp(12), dp(20), dp(12));
        pickContact.setMinimumHeight(dp(48));
        pickContact.setOnClickListener(v -> pickContact());
        contactRow.addView(pickContact, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView saveContact = text(I18n.t("save_as_contact"), 14, MUTED, false);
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
                if (t != null && !t.toString().trim().isEmpty()
                        && t.toString().trim().length() <= 64) {
                    toView.setText(t.toString().trim());
                    setSendStatus(I18n.t("clipboard_inserted"));
                } else setSendStatus(I18n.t("clipboard_empty"));
            } else setSendStatus(I18n.t("clipboard_empty"));
        });
        LinearLayout amtHead = row();
        TextView amtLabel = text(I18n.t("amount"), 13, MUTED, false);
        amtHead.addView(amtLabel, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView maxBtn = text(I18n.t("max"), 13, GOLD, true);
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
        if (!draftAmount.isEmpty()) amountView.setText(draftAmount);
        sendCard.addView(amountView);
        maxBtn.setOnClickListener(v -> {
            if (address == null) return;
            long b = balance();
            amountView.setText((b / 1000) + "." + String.format("%03d", b % 1000));
        });
        Button scan = pill(I18n.t("scan_qr_address"), Color.rgb(34, 35, 40), INK);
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
        Button send = pill(I18n.t("send_now"), GOLD, Color.BLACK);
        sendCard.addView(send, new LinearLayout.LayoutParams(-1, -2));
        sendStatus = text("", 13, Color.rgb(255, 200, 90), false);
        sendStatus.setPadding(0, dp(14), 0, 0);
        sendStatus.setLineSpacing(dp(2), 1.1f);
        sendCard.addView(sendStatus);
        root.addView(sendCard);

        // Keamanan (muncul dari baris Keamanan di bawah)
        LinearLayout secCard = card();
        secCard.setVisibility(android.view.View.GONE);
        secCard.addView(text(I18n.t("security"), 20, INK, true));
        LinearLayout seedRow = row();
        seedRow.setPadding(0, dp(14), 0, dp(12));
        seedRow.setMinimumHeight(dp(60));
        seedRow.addView(new IconView("shield", GOLD), new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout seedText = new LinearLayout(this);
        seedText.setOrientation(LinearLayout.VERTICAL);
        seedText.setPadding(dp(14), 0, 0, 0);
        seedText.addView(text(I18n.t("seed_phrase_12"), 15, INK, true));
        seedText.addView(text(I18n.t("seed_subtitle"), 13, MUTED, false));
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
        keyText.addView(text(I18n.t("private_key"), 15, INK, true));
        keyText.addView(text(I18n.t("private_key_sub"), 13, MUTED, false));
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
        contactSecText.addView(text(I18n.t("contacts_title"), 15, INK, true));
        contactSecText.addView(text(I18n.t("contacts_sub"), 13, MUTED, false));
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
        bioText.addView(text(I18n.t("biometric"), 15, INK, true));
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
        passText.addView(text(I18n.t("wallet_password"), 15, INK, true));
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
        watchText.addView(text(I18n.t("watch_address"), 15, INK, true));
        watchText.addView(text(I18n.t("watch_sub"), 13, MUTED, false));
        watchRow.addView(watchText, new LinearLayout.LayoutParams(0, -2, 1f));
        watchRow.addView(text("›", 22, MUTED, false));
        watchRow.setOnClickListener(v -> watchOnlyMenu());
        secCard.addView(watchRow);
        LinearLayout langRow = row();
        langRow.setPadding(0, dp(12), 0, dp(8));
        langRow.setMinimumHeight(dp(60));
        langRow.addView(new IconView("globe", GOLD), new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout langText = new LinearLayout(this);
        langText.setOrientation(LinearLayout.VERTICAL);
        langText.setPadding(dp(14), 0, 0, 0);
        langText.addView(text(I18n.t("language"), 15, INK, true));
        languageStatus = text(I18n.t("language_status", I18n.nativeName(I18n.getLang())), 13, MUTED, false);
        langText.addView(languageStatus);
        langRow.addView(langText, new LinearLayout.LayoutParams(0, -2, 1f));
        langRow.addView(text("›", 22, MUTED, false));
        langRow.setContentDescription(I18n.t("language"));
        langRow.setOnClickListener(v -> languageMenu());
        secCard.addView(langRow);
        secCardBox = secCard;
        secCard.setVisibility(secCardOpen ? android.view.View.VISIBLE : android.view.View.GONE);
        root.addView(secCard);
        LinearLayout secEntry = row();
        secEntry.setPadding(0, dp(36), 0, dp(12));
        secEntry.setMinimumHeight(dp(56));
        secEntry.addView(text(I18n.t("security"), 16, INK, true), new LinearLayout.LayoutParams(0, -2, 1f));
        secEntry.addView(text("›", 24, MUTED, false));
        secEntry.setOnClickListener(v -> {
            boolean show = secCard.getVisibility() != android.view.View.VISIBLE;
            secCardOpen = show;
            secCard.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
            if (show) scroll.post(() -> scroll.smoothScrollTo(0, secCard.getTop()));
        });
        root.addView(secEntry);
        TextView warn = text(I18n.t("security_warn"), 13, MUTED, false);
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
        String[][] navDef = {{"home", I18n.t("home")}, {"send", I18n.t("send")}, {"receive", I18n.t("receive")}, {"history", I18n.t("history")}};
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
                    else { selectNav(0); statusView.setText(I18n.t("wait_wallet")); }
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

        statusView.setText(address == null ? I18n.t("loading_wallet")
            : syncNoteKey.isEmpty() ? "" : I18n.t(syncNoteKey));

        actionCols[0].setOnClickListener(v -> {
            pressAnim(actionCols[0]); selectNav(1);
            sendCard.setVisibility(android.view.View.VISIBLE);
            scroll.post(() -> scroll.smoothScrollTo(0, sendCard.getTop())); toView.requestFocus();
        });
        actionCols[1].setOnClickListener(v -> {
            pressAnim(actionCols[1]);
            if (address == null) { statusView.setText(I18n.t("wait_wallet")); return; }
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
            if (address != null) copy("CT", address, I18n.t("address_copied"));
            else statusView.setText(I18n.t("wait_wallet"));
        });
        send.setOnClickListener(v -> {
            if (address == null) { setSendStatus(I18n.t("wait_wallet")); return; }
            String to = toView.getText().toString().trim();
            // Parser tidak bergantung bahasa: koma/titik desimal sama
            // artinya di Indonesia/Inggris/Mandarin, pemisah ribuan,
            // negatif, nol, dan overflow ditolak (lihat Amount).
            long amt = Amount.parseLi(amountView.getText().toString());
            if (amt < 0) { setSendStatus(I18n.t("amount_invalid")); return; }
            if (!Crypto.validAddress(to)) { setSendStatus(I18n.t("destination_invalid")); return; }
            if (amt <= 0 || amt > balance()) {
                setSendStatus(immatureBalance() > 0
                        ? I18n.t("insufficient_mature", balanceHidden ? "****** CT" : fmtCT(immatureBalance()))
                        : I18n.t("insufficient_balance"));
                return;
            }
            dlg()
                .setTitle(I18n.t("confirm_send"))
                .setMessage(I18n.t("confirm_send_msg", (amt / 1000) + "." + String.format("%03d", amt % 1000), to))
                .setPositiveButton(I18n.t("yes_send"), (d, w) -> doSend(to, amt, send))
                .setNegativeButton(I18n.t("cancel"), null)
                .show();
        });
        keyRow.setOnClickListener(v -> {
            if (priv == null) { statusView.setText(I18n.t("wait_wallet")); return; }
            requirePassword(() -> dlg().setTitle(I18n.t("copy_private_key_title"))
                .setMessage(I18n.t("copy_private_key_msg"))
                .setPositiveButton(I18n.t("yes_copy"), (d, w) ->
                    copySensitive(String.format("%064x", priv), I18n.t("private_key_copied")))
                .setNegativeButton(I18n.t("cancel"), null).show());
        });
        if (address != null) refresh();
        if (secCardOpen && secCardBox != null)
            scroll.post(() -> scroll.smoothScrollTo(0, secCardBox.getTop()));
    }

    // Pemilih bahasa di menu Keamanan: tersimpan di SharedPreferences,
    // tampilan langsung dibangun ulang dalam bahasa pilihan.
    void languageMenu() {
        String[] items = new String[I18n.CODES.length];
        for (int i = 0; i < items.length; i++)
            items[i] = (I18n.CODES[i].equals(I18n.getLang()) ? "✓ " : "")
                + I18n.nativeName(I18n.CODES[i]);
        dlg().setTitle(I18n.t("language"))
            .setMessage(I18n.t("language_msg"))
            .setItems(items, (d, w) -> {
                String code = I18n.CODES[w];
                if (code.equals(I18n.getLang())) return;
                if (toView != null) draftTo = toView.getText().toString();
                if (amountView != null) draftAmount = amountView.getText().toString();
                prefs.edit().putString(I18n.PREF_KEY, code).apply();
                I18n.setLang(code);
                closeNewsReader();
                buildUi();
            })
            .setNegativeButton(I18n.t("cancel"), null).show();
    }
    void doSend(String to, long amt, Button send) {
            long nonce = nextNonce();
            String body = address + ">" + to + ":" + amt + ":" + nonce + ":," + ":" + pub;
            byte[] digest = unhex(txid(body));
            String[] sig = Crypto.sign(priv, digest);
            if (!Crypto.verify(pub, digest, sig[0], sig[1])) { setSendStatus(I18n.t("tx_sign_failed")); return; }
            String tx = address + ">" + to + ":" + amt + ":" + nonce + ":" + sig[0] + "," + sig[1] + ":" + pub;
            send.setEnabled(false); setSendStatus(I18n.t("sending_node"));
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
                runOnUiThread(() -> { send.setEnabled(true); setSendStatus(ok ? I18n.t("tx_mempool") : I18n.t("tx_rejected")); refresh(); });
              } catch (Exception e) {
                runOnUiThread(() -> { send.setEnabled(true); setSendStatus(I18n.t("tx_unreachable")); });
              }
            }).start();
    }

    void startWallet(String privHex) {
        new Thread(() -> {
            boolean loaded;
            try {
                loaded = load(privHex);
                if (!loaded) {
                    String recovered = recoverPrivFromSeed();
                    loaded = recovered != null && load(recovered);
                }
            } catch (Exception e) { loaded = false; }
            if (!loaded) {
                priv = null;
                runOnUiThread(() -> statusView.setText(I18n.t("wallet_data_damaged")));
                return;
            }
            boolean online = syncNode();
            if (sessionPin != null) save();
            runOnUiThread(() -> { statusView.setText(syncNoteKey.isEmpty() ? (online ? I18n.t("node_synced") : I18n.t("node_offline_local")) : I18n.t(syncNoteKey)); refresh(); });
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
        statusView.setText(I18n.t("opening_wallet"));
        new Thread(() -> {
            String hex = decryptPriv(secret, enc);
            runOnUiThread(() -> {
                if (hex == null) {
                    int fails = prefs.getInt("pin_fails", 0) + 1;
                    SharedPreferences.Editor ed = prefs.edit().putInt("pin_fails", fails);
                    String what = passwordMode() ? I18n.t("password_word") : "PIN";
                    if (fails >= 5) {
                        ed.putLong("pin_lock_until", System.currentTimeMillis() + 5 * 60 * 1000).putInt("pin_fails", 0);
                        statusView.setText(I18n.t("wrong_locked", what));
                    } else {
                        statusView.setText(I18n.t("wrong_attempts", what, 5 - fails));
                    }
                    ed.commit();  // kunci percobaan tidak boleh hilang saat proses mati
                    askUnlockDialog(enc, statusView.getText().toString());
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

    // ---------- Layar PIN / kata sandi ----------
    // Kartu kaca charcoal-emas dengan logo tahil bulat, menggantikan
    // dialog bawaan Android yang polos. Semua teks dari I18n (tiga
    // bahasa), huruf tegak bawaan sistem, kesalahan tampil di dalam
    // kartu tanpa menutup layar atau menghapus isian.
    interface AuthAction { String run(); }  // null = berhasil, tutup kartu

    GradientDrawable authFieldBg(boolean focused) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{Color.argb(52, 255, 255, 255), Color.argb(22, 255, 255, 255),
                      Color.argb(40, 255, 255, 255)});
        g.setCornerRadius(dp(20));
        g.setStroke(focused ? 2 : 1, focused ? Color.argb(210, 212, 175, 55)
                                             : Color.argb(72, 255, 255, 255));
        return g;
    }
    GradientDrawable goldBtnBg() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{Color.rgb(238, 205, 105), Color.rgb(212, 175, 55),
                      Color.rgb(176, 138, 32)});
        g.setCornerRadius(dp(28));
        g.setStroke(1, Color.argb(200, 255, 240, 190));
        return g;
    }
    AlertDialog authDialogRef;
    void showAuthDialog(String title, String message, String[] labels,
                        EditText[] inputs, boolean pinDots, EditText strengthInput,
                        String primaryLabel, boolean cancelable,
                        String initialError, AuthAction action) {
        showAuthDialog(title, message, labels, inputs, pinDots, strengthInput,
            primaryLabel, cancelable, initialError, null, false, action);
    }
    void showAuthDialog(String title, String message, String[] labels,
                        EditText[] inputs, boolean pinDots, EditText strengthInput,
                        String primaryLabel, boolean cancelable,
                        String initialError, android.view.View extra,
                        boolean ackRequired, AuthAction action) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(28), dp(30), dp(28), dp(26));
        GradientDrawable cardBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{Color.rgb(40, 41, 47), Color.rgb(19, 20, 24), Color.rgb(31, 28, 20)});
        cardBg.setCornerRadius(dp(32));
        cardBg.setStroke(1, Color.argb(110, 212, 175, 55));
        card.setBackground(cardBg);
        card.setElevation(dp(12));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher);
        logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        logo.setContentDescription("CTWallet");
        roundClip(logo, 52);
        card.addView(logo, new LinearLayout.LayoutParams(dp(104), dp(104)));

        TextView brand = text("CTWallet", 14, GOLD, true);
        brand.setLetterSpacing(0.22f);
        brand.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams brandLp = new LinearLayout.LayoutParams(-1, -2);
        brandLp.setMargins(0, dp(16), 0, 0);
        card.addView(brand, brandLp);

        TextView head = text(title, 24, INK, true);
        head.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams headLp = new LinearLayout.LayoutParams(-1, -2);
        headLp.setMargins(0, dp(10), 0, dp(12));
        card.addView(head, headLp);

        TextView msg = text(message, 14, MUTED, false);
        msg.setGravity(Gravity.CENTER);
        msg.setLineSpacing(dp(3), 1.25f);
        card.addView(msg, new LinearLayout.LayoutParams(-1, -2));

        if (extra != null) {
            LinearLayout.LayoutParams extraLp = new LinearLayout.LayoutParams(-1, -2);
            extraLp.setMargins(0, dp(20), 0, 0);
            card.addView(extra, extraLp);
        }

        // Titik PIN: terisi emas mengikuti jumlah angka yang diketik.
        final android.view.View[] dots = new android.view.View[6];
        if (pinDots) {
            LinearLayout dotRow = new LinearLayout(this);
            dotRow.setOrientation(LinearLayout.HORIZONTAL);
            dotRow.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams dotRowLp = new LinearLayout.LayoutParams(-1, -2);
            dotRowLp.setMargins(0, dp(22), 0, dp(2));
            for (int i = 0; i < 6; i++) {
                dots[i] = new android.view.View(this);
                dots[i].setBackground(solid(Color.argb(70, 255, 255, 255), dp(6)));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(12), dp(12));
                dlp.setMargins(dp(7), 0, dp(7), 0);
                dotRow.addView(dots[i], dlp);
            }
            card.addView(dotRow, dotRowLp);
            inputs[0].addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
                public void onTextChanged(CharSequence c, int a, int b, int d) {
                    for (int i = 0; i < 6; i++)
                        dots[i].setBackground(solid(i < c.length() ? GOLD
                            : Color.argb(70, 255, 255, 255), dp(6)));
                }
                public void afterTextChanged(android.text.Editable e) {}
            });
        }

        for (int i = 0; i < inputs.length; i++) {
            final EditText input = inputs[i];
            TextView lab = text(labels[i], 13, MUTED, true);
            LinearLayout.LayoutParams labLp = new LinearLayout.LayoutParams(-1, -2);
            labLp.setMargins(dp(4), dp(20), 0, dp(8));
            card.addView(lab, labLp);

            android.widget.FrameLayout field = new android.widget.FrameLayout(this);
            field.addView(input, new android.widget.FrameLayout.LayoutParams(-1, -2));
            boolean numeric = (input.getInputType()
                & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER;
            if (!numeric) {
                // Tombol mata: tampilkan/sembunyikan kata sandi.
                final int hiddenType = input.getInputType();
                final boolean[] shown = {false};
                IconView eye = new IconView("eyeoff", GOLD);
                eye.setPadding(dp(12), dp(12), dp(12), dp(12));
                eye.setContentDescription(I18n.t("show_secret"));
                eye.setOnClickListener(v -> {
                    shown[0] = !shown[0];
                    int sel = input.getSelectionStart();
                    input.setInputType(shown[0]
                        ? InputType.TYPE_CLASS_TEXT
                            | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        : hiddenType);
                    eye.kind = shown[0] ? "eye" : "eyeoff";
                    eye.setContentDescription(I18n.t(shown[0] ? "hide_secret" : "show_secret"));
                    eye.invalidate();
                    if (sel >= 0) input.setSelection(Math.min(sel, input.getText().length()));
                });
                android.widget.FrameLayout.LayoutParams eyeLp =
                    new android.widget.FrameLayout.LayoutParams(dp(48), dp(48),
                        Gravity.END | Gravity.CENTER_VERTICAL);
                eyeLp.setMargins(0, 0, dp(6), 0);
                field.addView(eye, eyeLp);
            }
            card.addView(field, new LinearLayout.LayoutParams(-1, -2));

            if (input == strengthInput) {
                LinearLayout meter = new LinearLayout(this);
                meter.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams meterLp = new LinearLayout.LayoutParams(-1, -2);
                meterLp.setMargins(dp(4), dp(12), dp(4), 0);
                final android.view.View[] segs = new android.view.View[3];
                for (int j = 0; j < 3; j++) {
                    segs[j] = new android.view.View(this);
                    segs[j].setBackground(solid(Color.argb(56, 255, 255, 255), dp(3)));
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(5), 1f);
                    if (j > 0) slp.setMargins(dp(6), 0, 0, 0);
                    meter.addView(segs[j], slp);
                }
                card.addView(meter, meterLp);
                final TextView strengthText = text("", 13, MUTED, false);
                LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-1, -2);
                stLp.setMargins(dp(4), dp(8), 0, 0);
                card.addView(strengthText, stLp);
                input.addTextChangedListener(new android.text.TextWatcher() {
                    public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
                    public void onTextChanged(CharSequence c, int a, int b, int d) {
                        String pw = c.toString();
                        if (pw.isEmpty()) {
                            strengthText.setText("");
                            for (android.view.View seg : segs)
                                seg.setBackground(solid(Color.argb(56, 255, 255, 255), dp(3)));
                            return;
                        }
                        String label = Vault.strengthLabel(pw);
                        int filled = label.equals(I18n.t("strength_strong")) ? 3
                            : label.equals(I18n.t("strength_medium")) ? 2 : 1;
                        int color = filled == 3 ? Color.rgb(126, 204, 144)
                            : filled == 2 ? GOLD : Color.rgb(232, 150, 92);
                        for (int j = 0; j < 3; j++)
                            segs[j].setBackground(solid(j < filled ? color
                                : Color.argb(56, 255, 255, 255), dp(3)));
                        strengthText.setText(I18n.t("password_strength", label));
                        strengthText.setTextColor(color);
                    }
                    public void afterTextChanged(android.text.Editable e) {}
                });
            }
        }

        final TextView error = text(initialError == null ? "" : initialError, 14,
            Color.rgb(255, 150, 140), false);
        error.setGravity(Gravity.CENTER);
        error.setLineSpacing(dp(3), 1.2f);
        error.setVisibility(initialError == null || initialError.isEmpty()
            ? android.view.View.GONE : android.view.View.VISIBLE);
        LinearLayout.LayoutParams errLp = new LinearLayout.LayoutParams(-1, -2);
        errLp.setMargins(0, dp(18), 0, 0);
        card.addView(error, errLp);

        final CheckBox ack = ackRequired ? new CheckBox(this) : null;
        if (ack != null) {
            ack.setText(I18n.t("ack_password"));
            ack.setTextSize(14);
            ack.setTextColor(MUTED);
            ack.setTypeface(android.graphics.Typeface.DEFAULT);
            ack.setLineSpacing(dp(3), 1.2f);
            ack.setButtonTintList(android.content.res.ColorStateList.valueOf(GOLD));
            ack.setPadding(dp(6), dp(10), 0, dp(10));
            ack.setMinHeight(dp(52));
            LinearLayout.LayoutParams ackLp = new LinearLayout.LayoutParams(-1, -2);
            ackLp.setMargins(0, dp(18), 0, 0);
            card.addView(ack, ackLp);
        }

        Button primary = new Button(this);
        primary.setText(primaryLabel);
        primary.setAllCaps(false);
        primary.setTextSize(16);
        primary.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        primary.setTextColor(Color.rgb(28, 22, 6));
        primary.setBackground(goldBtnBg());
        primary.setMinHeight(dp(56));
        primary.setStateListAnimator(null);
        primary.setElevation(dp(6));
        LinearLayout.LayoutParams primLp = new LinearLayout.LayoutParams(-1, -2);
        primLp.setMargins(0, dp(24), 0, 0);
        card.addView(primary, primLp);
        if (ack != null) {
            primary.setEnabled(false);
            primary.setAlpha(0.45f);
            ack.setOnCheckedChangeListener((v, checked) -> {
                primary.setEnabled(checked);
                primary.setAlpha(checked ? 1f : 0.45f);
            });
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(card, new ScrollView.LayoutParams(-1, -2));

        AlertDialog dialog = dlg().setView(scroll).setCancelable(cancelable).create();
        authDialogRef = dialog;
        Runnable submit = () -> {
            String err = action.run();
            if (err == null) { dialog.dismiss(); return; }
            error.setText(err);
            error.setVisibility(android.view.View.VISIBLE);
            android.animation.ObjectAnimator shake =
                android.animation.ObjectAnimator.ofFloat(card, "translationX",
                    0, dp(10), dp(-10), dp(6), dp(-6), 0);
            shake.setDuration(320);
            shake.start();
        };
        primary.setOnClickListener(v -> submit.run());
        for (int i = 0; i < inputs.length; i++) {
            final int idx = i;
            inputs[i].setImeOptions(i + 1 < inputs.length
                ? android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                : android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            inputs[i].setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                        && idx + 1 < inputs.length) {
                    inputs[idx + 1].requestFocus();
                    return true;
                }
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                    submit.run();
                    return true;
                }
                return false;
            });
        }
        if (cancelable) {
            Button cancel = new Button(this);
            cancel.setText(I18n.t("cancel"));
            cancel.setAllCaps(false);
            cancel.setTextSize(15);
            cancel.setTextColor(MUTED);
            cancel.setBackground(solid(Color.TRANSPARENT, dp(24)));
            cancel.setMinHeight(dp(52));
            cancel.setStateListAnimator(null);
            cancel.setOnClickListener(v -> dialog.dismiss());
            LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(-1, -2);
            cancelLp.setMargins(0, dp(6), 0, 0);
            card.addView(cancel, cancelLp);
        }
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.92f);
            dialog.getWindow().setLayout(width,
                android.view.WindowManager.LayoutParams.WRAP_CONTENT);
            android.view.WindowManager.LayoutParams attrs =
                dialog.getWindow().getAttributes();
            attrs.dimAmount = 0.74f;
            dialog.getWindow().setAttributes(attrs);
            dialog.getWindow().setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        if (inputs.length > 0) inputs[0].requestFocus();
    }
    EditText secretInput(String hint, boolean numericPin) {
        EditText input = new EditText(this);
        input.setPadding(dp(20), dp(16), numericPin ? dp(20) : dp(60), dp(16));
        input.setMinHeight(dp(58));
        input.setSingleLine(true);
        input.setTextSize(numericPin ? 22 : 17);
        input.setTextColor(INK);
        input.setHintTextColor(Color.argb(150, 182, 174, 159));
        input.setTypeface(android.graphics.Typeface.DEFAULT);
        if (numericPin) {
            input.setGravity(Gravity.CENTER);
            input.setLetterSpacing(0.35f);
            input.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(6)});
        }
        input.setBackground(authFieldBg(false));
        input.setOnFocusChangeListener((v, focused) ->
            input.setBackground(authFieldBg(focused)));
        input.setInputType(numericPin
            ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD
            : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        if (android.os.Build.VERSION.SDK_INT >= 26)
            input.setImportantForAutofill(
                android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        input.setHint(hint);
        input.setContentDescription(hint);
        return input;
    }
    void askUnlockDialog(String enc) { askUnlockDialog(enc, null); }
    void askUnlockDialog(String enc, String initialError) {
        if (enc == null) { createPasswordDialog(); return; }
        boolean pwMode = passwordMode();
        EditText input = secretInput(pwMode ? "••••••••" : "••••••", !pwMode);
        showAuthDialog(
            I18n.t("welcome_back"),
            I18n.t(pwMode ? "unlock_password_msg" : "unlock_old_pin_msg"),
            new String[]{I18n.t(pwMode ? "wallet_password" : "old_pin_hint")},
            new EditText[]{input},
            !pwMode, null, I18n.t("unlock_btn"), false, initialError, () -> {
                String secret = pwMode ? input.getText().toString()
                                       : input.getText().toString().trim();
                if (!pwMode && !Vault.isPin(secret)) return I18n.t("old_pin_must_6");
                if (pwMode && secret.isEmpty()) return I18n.t("enter_password_dot");
                long lockUntil = prefs.getLong("pin_lock_until", 0);
                if (System.currentTimeMillis() < lockUntil)
                    return I18n.t("too_many_attempts");
                unlockWithSecret(secret, enc);
                return null;
            });
    }
    // Wallet baru: langsung password panjang, tidak ada PIN 6 angka.
    void createPasswordDialog() {
        EditText pw = secretInput("••••••••", false);
        EditText confirm = secretInput("••••••••", false);
        showAuthDialog(I18n.t("create_wallet_password"), I18n.t("create_password_msg"),
            new String[]{I18n.t("new_password_label"), I18n.t("repeat_password")},
            new EditText[]{pw, confirm},
            false, pw, I18n.t("create_wallet_btn"), false, null, null, true, () -> {
                String secret = pw.getText().toString();
                String err = Vault.passwordError(secret, confirm.getText().toString());
                if (err != null) return err;
                prefs.edit().putString("unlock_mode", "password").commit();
                sessionPin = secret;
                startWallet(null);
                statusView.setText(I18n.t("password_saved", Vault.strengthLabel(secret)));
                maybeOfferBiometric(secret);
                return null;
            });
    }
    // Migrasi PIN lama -> password panjang. Tidak bisa dilewati: sesudah
    // ini PIN 6 angka tidak dipakai lagi. Data lama baru ditimpa sesudah
    // hasil enkripsi ulang terbukti bisa dibuka password baru (Vault).
    void migrateToPasswordDialog(String oldPin) { migrateToPasswordDialog(oldPin, null); }
    void migrateToPasswordDialog(String oldPin, String initialError) {
        EditText pw = secretInput("••••••••", false);
        EditText confirm = secretInput("••••••••", false);
        showAuthDialog(I18n.t("pin_to_password_title"), I18n.t("pin_to_password_msg"),
            new String[]{I18n.t("new_password_label"), I18n.t("repeat_password")},
            new EditText[]{pw, confirm},
            false, pw, I18n.t("save_password_btn"), false, initialError, () -> {
                String secret = pw.getText().toString();
                String err = Vault.passwordError(secret, confirm.getText().toString());
                if (err != null) return err;
                applyNewPassword(oldPin, secret, true);
                return null;
            });
    }
    void changePasswordDialog() {
        if (priv == null || sessionPin == null) {
            statusView.setText(I18n.t("wait_wallet")); return;
        }
        if (!passwordMode()) { migrateToPasswordDialog(sessionPin); return; }
        EditText current = secretInput("••••••••", false);
        EditText pw = secretInput("••••••••", false);
        EditText confirm = secretInput("••••••••", false);
        showAuthDialog(I18n.t("change_wallet_password"), I18n.t("change_password_msg"),
            new String[]{I18n.t("current_password"), I18n.t("new_password_label"),
                         I18n.t("repeat_new_password")},
            new EditText[]{current, pw, confirm},
            false, pw, I18n.t("change"), true, null, () -> {
                if (!java.security.MessageDigest.isEqual(
                        current.getText().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        sessionPin.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                    return I18n.t("current_password_wrong");
                String secret = pw.getText().toString();
                String err = Vault.passwordError(secret, confirm.getText().toString());
                if (err != null) return err;
                applyNewPassword(sessionPin, secret, false);
                return null;
            });
    }
    // Enkripsi ulang private key + seed dari kunci lama ke password baru.
    // Keduanya diverifikasi dulu; prefs baru ditulis sekali sesudah
    // terbukti, jadi kegagalan di tengah tidak mengunci wallet.
    void applyNewPassword(String oldSecret, String newPassword, boolean migration) {
        statusView.setText(I18n.t("saving_password"));
        new Thread(() -> {
          try {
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
                    statusView.setText(I18n.t("password_save_failed"));
                    if (migration) migrateToPasswordDialog(oldSecret, I18n.t("password_save_failed"));
                    return;
                }
                SharedPreferences.Editor ed = prefs.edit()
                    .putString("enc_priv", freshPriv)
                    .putString("unlock_mode", "password")
                    .putInt("pin_fails", 0).remove("pin_lock_until");
                if (freshSeed != null) ed.putString("enc_seed", freshSeed);
                ed.commit();
                sessionPin = newPassword;
                // Kunci biometrik lama menyimpan PIN/password lama: matikan,
                // tawarkan aktifkan lagi dengan password baru.
                BiometricGate.disable(this);
                prefs.edit().putBoolean("bio_offered", false).apply();
                statusView.setText(
                    I18n.t(migration ? "password_long_active" : "password_changed"));
                refresh();
                maybeOfferBiometric(newPassword);
            });
          } catch (Exception e) {
            runOnUiThread(() -> {
                statusView.setText(I18n.t("password_save_failed"));
                if (migration) migrateToPasswordDialog(oldSecret, I18n.t("password_save_failed"));
            });
          }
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
            items[i] = I18n.t("watch_mode_item", all.get(i).name,
                shortAddr(all.get(i).address),
                balanceHidden ? "****** CT" : fmtCT(balanceOf(all.get(i).address)));
        items[all.size()] = I18n.t("add_watch_address");
        dlg().setTitle(I18n.t("watch_address"))
            .setMessage(I18n.t("watch_menu_msg") + (all.isEmpty() ? I18n.t("watch_none_suffix") : ""))
            .setItems(items, (d, w) -> {
                if (w == all.size()) { addWatchOnlyDialog(); return; }
                watchOnlyDetail(all.get(w));
            }).show();
    }
    void addWatchOnlyDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText nameIn = dialogInput(I18n.t("watch_name_hint"));
        EditText addrIn = dialogInput(I18n.t("other_ct_hint"));
        formField(form, nameIn);
        formField(form, addrIn);
        dlg().setTitle(I18n.t("add_watch_title"))
            .setMessage(I18n.t("add_watch_msg"))
            .setView(form)
            .setPositiveButton(I18n.t("watch_btn"), (d, w) -> {
                String err = watchOnly.add(nameIn.getText().toString(),
                                            addrIn.getText().toString(), address);
                if (err != null) { statusView.setText(err); return; }
                saveWatchOnly();
                statusView.setText(I18n.t("watch_saved"));
                watchOnlyMenu();
            }).setNegativeButton(I18n.t("cancel"), null).show();
    }
    void watchOnlyDetail(WatchOnly.Entry e) {
        List<String> blockTxs = new ArrayList<>();
        for (String[] b : blocks) blockTxs.add(b[4]);
        List<WatchOnly.History> hist = WatchOnly.history(e.address, blockTxs);
        StringBuilder sb = new StringBuilder();
        sb.append(I18n.t("watch_detail_header"));
        sb.append(e.address).append("\n\n");
        sb.append(I18n.t("mature_balance_line",
            balanceHidden ? "****** CT" : fmtCT(balanceOf(e.address))));
        long immature = immatureOf(e.address);
        if (immature > 0) sb.append(I18n.t("immature_line",
            balanceHidden ? "****** CT" : fmtCT(immature)));
        sb.append(I18n.t("total_line",
            balanceHidden ? "****** CT" : fmtCT(totalBalanceOf(e.address))));
        sb.append(I18n.t("history_line"));
        if (hist.isEmpty()) sb.append(I18n.t("no_tx_address"));
        int shown = 0;
        for (WatchOnly.History h : hist) {
            if (shown++ >= 20) { sb.append(I18n.t("and_more", hist.size() - 20)); break; }
            sb.append("\n").append(balanceHidden ? "****** CT"
                    : (h.incoming ? "+" : "−") + fmtCT(h.amount))
              .append(" · ").append(h.title).append(" · ").append(I18n.t("block_n", h.block));
            if (!h.other.equals("COINBASE"))
                sb.append(I18n.t(h.incoming ? "from_addr" : "to_addr", shortAddr(h.other)));
        }
        dlg().setTitle(I18n.t("watch_mode_title", e.name))
            .setMessage(sb.toString())
            .setItems(new String[]{I18n.t("copy_address"), I18n.t("delete_watch")}, (d, w) -> {
                if (w == 0) copy("CT", e.address, I18n.t("watch_address_copied"));
                else {
                    watchOnly.remove(e.address); saveWatchOnly();
                    statusView.setText(I18n.t("watch_deleted", e.name));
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
        if (BiometricGate.enabled(this)) return I18n.t("bio_status_active");
        if (BiometricGate.available(this)) return I18n.t("bio_status_inactive");
        return I18n.t("bio_status_unavailable");
    }
    void maybeOfferBiometric(String pin) {
        if (BiometricGate.enabled(this) || !BiometricGate.available(this)) return;
        if (prefs.getBoolean("bio_offered", false)) return;
        prefs.edit().putBoolean("bio_offered", true).apply();
        dlg().setTitle(I18n.t("bio_enable_title"))
            .setMessage(I18n.t("bio_enable_msg"))
            .setPositiveButton(I18n.t("enable"), (d, w) ->
                BiometricGate.enroll(this, pin, ok -> {
                    statusView.setText(I18n.t(ok ? "bio_enabled_next" : "bio_enable_failed"));
                    refresh();
                }))
            .setNegativeButton(I18n.t("later"), null).show();
    }
    void toggleBiometric() {
        if (sessionPin == null) { statusView.setText(I18n.t("wait_wallet")); return; }
        if (BiometricGate.enabled(this)) {
            dlg().setTitle(I18n.t("bio_disable_title"))
                .setMessage(I18n.t("bio_disable_msg"))
                .setPositiveButton(I18n.t("bio_disable_btn"), (d, w) -> {
                    BiometricGate.disable(this);
                    statusView.setText(I18n.t("bio_disabled"));
                    refresh();
                }).setNegativeButton(I18n.t("cancel"), null).show();
        } else if (!BiometricGate.available(this)) {
            statusView.setText(I18n.t("bio_not_enrolled"));
        } else {
            BiometricGate.enroll(this, sessionPin, ok -> {
                statusView.setText(I18n.t(ok ? "bio_enabled_short" : "bio_enable_failed"));
                refresh();
            });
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
        items[all.size()] = I18n.t("add_contact_item");
        dlg().setTitle(I18n.t("contacts_title"))
            .setMessage(all.isEmpty() ? I18n.t("no_contacts_msg") : null)
            .setItems(items, (d, w) -> {
                if (w == all.size()) { addContactDialog(""); return; }
                Contacts.Entry e = all.get(w);
                dlg().setTitle(e.name)
                    .setMessage(e.address)
                    .setItems(new String[]{I18n.t("send_to_contact"), I18n.t("copy_address"), I18n.t("delete_contact")},
                        (d2, w2) -> {
                            if (w2 == 0) {
                                toView.setText(e.address);
                                if (sendCardBox != null) {
                                    sendCardBox.setVisibility(android.view.View.VISIBLE);
                                    if (mainScroll != null) mainScroll.post(() ->
                                        mainScroll.smoothScrollTo(0, sendCardBox.getTop()));
                                }
                                setSendStatus(I18n.t("address_inserted_name", e.name));
                            } else if (w2 == 1) {
                                copy("CT", e.address, I18n.t("address_copied_name", e.name));
                            } else {
                                contacts.remove(e.address); saveContacts();
                                statusView.setText(I18n.t("contact_deleted", e.name));
                            }
                        }).show();
            }).show();
    }
    void pickContact() {
        List<Contacts.Entry> all = contacts.all();
        if (all.isEmpty()) {
            setSendStatus(I18n.t("no_contacts_send"));
            return;
        }
        String[] items = new String[all.size()];
        for (int i = 0; i < all.size(); i++)
            items[i] = all.get(i).name + "  ·  " + shortAddr(all.get(i).address);
        dlg().setTitle(I18n.t("choose_contact"))
            .setItems(items, (d, w) -> {
                toView.setText(all.get(w).address);
                statusView.setText(I18n.t("address_inserted_name", all.get(w).name));
            }).show();
    }
    void addContactDialog(String prefillAddress) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText nameIn = dialogInput(I18n.t("contact_name_hint"));
        EditText addrIn = dialogInput(I18n.t("ct_address_hint"));
        addrIn.setText(prefillAddress == null ? "" : prefillAddress);
        formField(form, nameIn);
        formField(form, addrIn);
        dlg().setTitle(I18n.t("add_contact"))
            .setView(form)
            .setPositiveButton(I18n.t("save"), (d, w) -> {
                String err = contacts.add(nameIn.getText().toString(),
                                          addrIn.getText().toString());
                if (err != null) { statusView.setText(err); return; }
                saveContacts();
                statusView.setText(I18n.t("contact_saved"));
            }).setNegativeButton(I18n.t("cancel"), null).show();
    }

    // ---------- Multi-akun ----------
    void accountMenu() {
        if (priv == null || sessionPin == null) { statusView.setText(I18n.t("wait_wallet")); return; }
        if (prefs.getString("enc_seed", null) == null) {
            dlg().setTitle(I18n.t("multi_account"))
                .setMessage(I18n.t("multi_account_msg"))
                .setPositiveButton(I18n.t("go_seed_menu"), (d, w) -> seedMenu())
                .setNegativeButton(I18n.t("close"), null).show();
            return;
        }
        statusView.setText(I18n.t("loading_accounts"));
        new Thread(() -> {
            String seed = decryptText(sessionPin, prefs.getString("enc_seed", ""));
            if (seed == null) {
                runOnUiThread(() -> statusView.setText(I18n.t("seed_cannot_open")));
                return;
            }
            String[] addrs = new String[accountCount];
            try {
                for (int i = 0; i < accountCount; i++)
                    addrs[i] = Crypto.addressOf(Crypto.pubHex(Bip39.derivePriv(seed, i)));
            } catch (Exception e) {
                runOnUiThread(() -> statusView.setText(I18n.t("seed_cannot_open")));
                return;
            }
            runOnUiThread(() -> {
                boolean canAdd = accountCount < Bip39.MAX_ACCOUNTS;
                String[] items = new String[accountCount + (canAdd ? 1 : 0)];
                for (int i = 0; i < accountCount; i++)
                    items[i] = (i == accountIndex ? "✓ " : "") + I18n.t("account_n", i + 1)
                        + "  ·  " + shortAddr(addrs[i]) + "  ·  "
                        + (balanceHidden ? "****** CT" : fmtCT(balanceOf(addrs[i])));
                if (canAdd) items[accountCount] = I18n.t("new_account_item");
                statusView.setText("");
                dlg().setTitle(I18n.t("choose_account"))
                    .setMessage(I18n.t("choose_account_msg"))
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
        statusView.setText(I18n.t("switching_account", idx + 1));
        new Thread(() -> {
            String seed = decryptText(sessionPin, prefs.getString("enc_seed", ""));
            BigInteger derived;
            try {
                if (seed == null) throw new IllegalStateException("seed");
                derived = Bip39.derivePriv(seed, idx);
            } catch (Exception e) {
                runOnUiThread(() -> statusView.setText(I18n.t("seed_cannot_open")));
                return;
            }
            priv = derived; pub = Crypto.pubHex(priv); address = Crypto.addressOf(pub);
            accountIndex = idx;
            pendingNonce = -1;
            prefs.edit().putInt("acct_active", idx)
                .putString("enc_priv", encryptPriv(sessionPin)).commit();
            syncNode();
            runOnUiThread(() -> {
                statusView.setText(I18n.t("account_active", idx + 1, shortAddr(address)));
                refresh();
            });
        }).start();
    }

    // Aksi yang membuka rahasia (frasa pemulihan, kunci privat) atau
    // mengganti wallet wajib konfirmasi kata sandi lagi, walaupun
    // wallet sedang terbuka: orang yang memegang HP yang belum
    // terkunci tidak langsung bisa mengambil kuncinya.
    int reauthFails = 0;
    void requirePassword(Runnable onOk) {
        if (sessionPin == null) { statusView.setText(I18n.t("wait_wallet")); return; }
        boolean pwMode = passwordMode();
        EditText input = secretInput(pwMode ? "••••••••" : "••••••", !pwMode);
        showAuthDialog(I18n.t("confirm_password_title"), I18n.t("confirm_password_msg"),
            new String[]{I18n.t(pwMode ? "wallet_password" : "old_pin_hint")},
            new EditText[]{input},
            !pwMode, null, I18n.t("unlock_btn"), true, null, () -> {
                String entered = pwMode ? input.getText().toString()
                                        : input.getText().toString().trim();
                boolean ok = java.security.MessageDigest.isEqual(
                    entered.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    sessionPin.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                if (ok) { reauthFails = 0; onOk.run(); return null; }
                if (++reauthFails >= 5) {
                    // Tebakan berulang di HP yang sedang terbuka:
                    // kunci wallet seperti auto-lock.
                    reauthFails = 0; priv = null; sessionPin = null; recreate();
                    return null;
                }
                input.setText("");
                return I18n.t("current_password_wrong");
            });
    }

    // Frasa pemulihan ala MetaMask: grid 12 kata bernomor yang awalnya
    // tertutup, diketuk untuk menampilkan, kotak peringatan di atasnya.
    // Logo dan warna tetap CTWallet (tahil bulat, charcoal-emas).
    EditText plainInput(String hint, boolean multiline) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setTextSize(16);
        input.setTextColor(INK);
        input.setHintTextColor(Color.argb(150, 182, 174, 159));
        input.setTypeface(android.graphics.Typeface.DEFAULT);
        input.setPadding(dp(20), dp(16), dp(20), dp(16));
        input.setMinHeight(multiline ? dp(118) : dp(58));
        if (multiline) {
            input.setGravity(Gravity.TOP | Gravity.START);
            input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        } else {
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        }
        input.setBackground(authFieldBg(false));
        input.setOnFocusChangeListener((v, focused) ->
            input.setBackground(authFieldBg(focused)));
        if (android.os.Build.VERSION.SDK_INT >= 26)
            input.setImportantForAutofill(
                android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        input.setContentDescription(hint);
        return input;
    }
    android.view.View seedPhraseView(String seed, String note) {
        String[] words = seed.split(" ");
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        LinearLayout warn = new LinearLayout(this);
        warn.setOrientation(LinearLayout.HORIZONTAL);
        warn.setGravity(Gravity.CENTER_VERTICAL);
        warn.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable warnBg = new GradientDrawable();
        warnBg.setColor(Color.argb(38, 212, 175, 55));
        warnBg.setCornerRadius(dp(20));
        warnBg.setStroke(1, Color.argb(120, 212, 175, 55));
        warn.setBackground(warnBg);
        IconView shield = new IconView("shield", GOLD);
        warn.addView(shield, new LinearLayout.LayoutParams(dp(30), dp(30)));
        TextView noteText = text(note.trim(), 13, MUTED, false);
        noteText.setLineSpacing(dp(3), 1.25f);
        noteText.setPadding(dp(12), 0, 0, 0);
        warn.addView(noteText, new LinearLayout.LayoutParams(0, -2, 1f));
        box.addView(warn, new LinearLayout.LayoutParams(-1, -2));

        final TextView[] wordViews = new TextView[words.length];
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(-1, -2);
        gridLp.setMargins(0, dp(16), 0, 0);
        for (int r = 0; r < 4; r++) {
            LinearLayout rowLayout = new LinearLayout(this);
            rowLayout.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 3; c++) {
                int i = r * 3 + c;
                LinearLayout chip = new LinearLayout(this);
                chip.setOrientation(LinearLayout.HORIZONTAL);
                chip.setGravity(Gravity.CENTER_VERTICAL);
                chip.setPadding(dp(12), dp(12), dp(8), dp(12));
                chip.setBackground(authFieldBg(false));
                TextView num = text(String.valueOf(i + 1), 12, MUTED, false);
                chip.addView(num);
                wordViews[i] = text("••••••", 15, INK, true);
                wordViews[i].setPadding(dp(8), 0, 0, 0);
                chip.addView(wordViews[i]);
                LinearLayout.LayoutParams chipLp =
                    new LinearLayout.LayoutParams(0, -2, 1f);
                chipLp.setMargins(c == 0 ? 0 : dp(8), r == 0 ? 0 : dp(8), 0, 0);
                rowLayout.addView(chip, chipLp);
            }
            grid.addView(rowLayout, new LinearLayout.LayoutParams(-1, -2));
        }
        box.addView(grid, gridLp);

        final boolean[] revealed = {false};
        TextView toggle = text(I18n.t("reveal_seed"), 15, GOLD, true);
        toggle.setGravity(Gravity.CENTER);
        toggle.setPadding(0, dp(16), 0, dp(8));
        toggle.setMinHeight(dp(52));
        toggle.setOnClickListener(v -> {
            revealed[0] = !revealed[0];
            for (int i = 0; i < words.length; i++)
                wordViews[i].setText(revealed[0] ? words[i] : "••••••");
            toggle.setText(I18n.t(revealed[0] ? "hide_seed" : "reveal_seed"));
        });
        box.addView(toggle, new LinearLayout.LayoutParams(-1, -2));
        return box;
    }
    void seedMenu() {
        // priv boleh null saat data rusak: menu ini justru jalur
        // pemulihannya, asal sesi kata sandi sudah terbuka.
        if (sessionPin == null) { statusView.setText(I18n.t("wait_wallet")); return; }
        boolean hasSeed = prefs.getString("enc_seed", null) != null;
        String[] items = hasSeed
            ? new String[]{I18n.t("view_seed"), I18n.t("restore_other_seed")}
            : new String[]{I18n.t("create_new_seed"), I18n.t("restore_seed"),
                           I18n.t("keep_old_wallet")};
        LinearLayout options = new LinearLayout(this);
        options.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            LinearLayout opt = new LinearLayout(this);
            opt.setOrientation(LinearLayout.HORIZONTAL);
            opt.setGravity(Gravity.CENTER_VERTICAL);
            opt.setPadding(dp(20), dp(18), dp(20), dp(18));
            opt.setMinimumHeight(dp(60));
            opt.setBackground(authFieldBg(false));
            TextView label = text(items[i], 16, INK, true);
            opt.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
            opt.addView(text("›", 22, GOLD, true));
            LinearLayout.LayoutParams optLp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) optLp.setMargins(0, dp(10), 0, 0);
            opt.setOnClickListener(v -> {
                if (authDialogRef != null) authDialogRef.dismiss();
                if (hasSeed && idx == 0) requirePassword(this::showSeed);
                else if (idx == 0 && !hasSeed) requirePassword(this::createSeed);
                else if (idx == 1) requirePassword(this::importSeed);
            });
            options.addView(opt, optLp);
        }
        showAuthDialog(I18n.t("seed_phrase"),
            I18n.t(hasSeed ? "has_seed_msg" : "old_wallet_seed_msg"),
            new String[0], new EditText[0], false, null,
            I18n.t("close"), true, null, options, false, () -> null);
    }
    void showSeed() {
        new Thread(() -> {
            String seed = decryptText(sessionPin, prefs.getString("enc_seed", ""));
            runOnUiThread(() -> {
                if (seed == null) { statusView.setText(I18n.t("seed_cannot_open")); return; }
                showAuthDialog(I18n.t("your_seed_title"), I18n.t("seed_subtitle"),
                    new String[0], new EditText[0], false, null,
                    I18n.t("close"), true, null,
                    seedPhraseView(seed, I18n.t("seed_write_note")), false, () -> null);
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
        showAuthDialog(I18n.t("write_seed_title"), I18n.t("seed_subtitle"),
            new String[0], new EditText[0], false, null,
            I18n.t("recorded_btn"), true, null,
            seedPhraseView(seed, I18n.t("write_seed_note")), false,
            () -> { confirmSeed(seed); return null; });
    }
    EditText seedInput(String hint) {
        EditText input = dialogInput(hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        if (android.os.Build.VERSION.SDK_INT >= 26)
            input.setImportantForAutofill(
                android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        return input;
    }
    void confirmSeed(String seed) {
        String[] w = seed.split(" ");
        java.security.SecureRandom r = new java.security.SecureRandom();
        final int a = r.nextInt(12); int bTmp;
        do { bTmp = r.nextInt(12); } while (bTmp == a); final int b = bTmp;
        EditText first = plainInput(I18n.t("word_n", a + 1), false);
        EditText second = plainInput(I18n.t("word_n", b + 1), false);
        showAuthDialog(I18n.t("confirm_note_title"),
            I18n.t("seed_confirm_msg", a + 1, b + 1),
            new String[]{I18n.t("word_n", a + 1), I18n.t("word_n", b + 1)},
            new EditText[]{first, second}, false, null,
            I18n.t("enable"), true, null, null, false, () -> {
                if (first.getText().toString().trim().toLowerCase().equals(w[a])
                        && second.getText().toString().trim().toLowerCase().equals(w[b])) {
                    activateSeed(seed);
                    return null;
                }
                return I18n.t("seed_confirm_wrong_retry");
            });
    }
    void importSeed() {
        EditText input = plainInput(I18n.t("restore_seed_hint"), true);
        showAuthDialog(I18n.t("restore_wallet_title"), I18n.t("restore_wallet_msg"),
            new String[]{I18n.t("seed_phrase_12")},
            new EditText[]{input}, false, null,
            I18n.t("restore_btn"), true, null, null, false, () -> {
                String seed = input.getText().toString().trim().toLowerCase()
                    .replaceAll("\\s+", " ");
                if (!Bip39.valid(seed)) return I18n.t("seed_invalid");
                activateSeed(seed);
                return null;
            });
    }
    void activateSeed(String seed) { activateSeed(seed, false); }
    void activateSeed(String seed, boolean confirmed) {
        statusView.setText(I18n.t("activating_seed"));
        new Thread(() -> {
            BigInteger derived;
            try { derived = Bip39.derivePriv(seed); }
            catch (Exception e) {
                runOnUiThread(() -> statusView.setText(I18n.t("seed_invalid")));
                return;
            }
            String newAddress = Crypto.addressOf(Crypto.pubHex(derived));
            String oldAddress = address;
            if (!confirmed && oldAddress != null && !oldAddress.equals(newAddress)) {
                // Kunci alamat lama akan ditimpa: pastikan pengguna
                // sadar dana lama harus sudah dipindah/dicadangkan.
                long oldBalance = balanceOf(oldAddress);
                runOnUiThread(() -> dlg().setTitle(I18n.t("seed_replace_title"))
                    .setMessage(I18n.t("seed_replace_msg", oldAddress,
                        balanceHidden ? "****** CT" : fmtCT(oldBalance), newAddress))
                    .setPositiveButton(I18n.t("seed_replace_btn"),
                        (d, w) -> activateSeed(seed, true))
                    .setNegativeButton(I18n.t("cancel"),
                        (d, w) -> statusView.setText(""))
                    .show());
                return;
            }
            priv = derived; pub = Crypto.pubHex(priv); address = newAddress;
            accountIndex = 0; accountCount = 1; pendingNonce = -1;
            prefs.edit().putString("enc_seed", encryptText(sessionPin, seed))
                .putString("enc_priv", encryptPriv(sessionPin))
                .putInt("acct_active", 0).putInt("acct_count", 1).commit();
            boolean online = syncNode();
            runOnUiThread(() -> {
                statusView.setText(I18n.t("seed_active", address)
                    + (oldAddress != null && !oldAddress.equals(address)
                        ? I18n.t("seed_old_address_note", oldAddress) : ""));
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
            img.setContentDescription(I18n.t("qr_desc"));
            img.setAdjustViewBounds(true);
            dlg()
                .setTitle(I18n.t("receive_ct"))
                .setMessage(I18n.t("receive_qr_msg", address))
                .setView(img)
                .setPositiveButton(I18n.t("copy_address"), (d, w) -> copy("CT", address, I18n.t("address_copied")))
                .setNegativeButton(I18n.t("close"), null)
                .setOnDismissListener(d -> { if (navIndex == 2) selectNav(0); })
                .show();
        } catch (Exception e) { statusView.setText(I18n.t("qr_failed")); }
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 7 && res == RESULT_OK && data != null) {
            String text = data.getStringExtra("result");
            if (text != null && Crypto.validAddress(text.trim())) {
                toView.setText(text.trim());
                if (sendCardBox != null) {
                    sendCardBox.setVisibility(android.view.View.VISIBLE);
                    if (mainScroll != null) mainScroll.post(() ->
                        mainScroll.smoothScrollTo(0, sendCardBox.getTop()));
                }
                selectNav(1);
                setSendStatus(I18n.t("qr_inserted"));
            } else if (text != null) {
                setSendStatus(I18n.t("destination_invalid"));
            }
        }
    }
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == 8 && grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
            startActivityForResult(new Intent(this, ScanActivity.class), 7);
        } else if (req == 8) {
            setSendStatus(I18n.t("camera_permission_denied"));
        }
    }
}
