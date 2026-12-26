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
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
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
    volatile List<String[]> blocks = new ArrayList<>(); // index, prev, hash, nonce, txs(joined ;)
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
    // Fee rekomendasi dari isi mempool node pada sinkronisasi
    // terakhir (tier Fee.recommendedFeeLi). Sebelum sinkron pertama
    // dipakai fee minimum konsensus 1 li.
    long recommendedFeeLi = Fee.MIN_FEE_LI;
    long mempoolSize = -1; // -1 = belum pernah terbaca dari node
    String syncNoteKey = ""; // kunci I18n, diterjemahkan saat ditampilkan
    // Sinkronisasi otomatis berkala selagi wallet terbuka dan
    // aplikasi di depan: saldo/riwayat mengikuti blok baru tanpa
    // harus keluar-masuk (relog). Polling ringan karena syncNode
    // melewatkan unduhan rantai bila tip peer sama persis.
    static final long AUTO_SYNC_MS = 15000;
    final android.os.Handler autoSyncHandler =
        new android.os.Handler(android.os.Looper.getMainLooper());
    boolean autoSyncOn = false;
    final java.util.concurrent.atomic.AtomicBoolean syncBusy =
        new java.util.concurrent.atomic.AtomicBoolean(false);
    final Object syncNodeLock = new Object();
    final Runnable autoSyncTick = new Runnable() {
        @Override public void run() {
            if (!autoSyncOn) return;
            syncInBackground();
            autoSyncHandler.postDelayed(this, AUTO_SYNC_MS);
        }
    };
    void startAutoSync() {
        if (autoSyncOn) return;
        autoSyncOn = true;
        autoSyncHandler.removeCallbacks(autoSyncTick);
        autoSyncHandler.postDelayed(autoSyncTick, AUTO_SYNC_MS);
    }
    void stopAutoSync() {
        autoSyncOn = false;
        autoSyncHandler.removeCallbacks(autoSyncTick);
    }
    // Satu sinkronisasi latar; panggilan yang tumpang tindih
    // dilewati, tampilan diperbarui di utas utama sesudahnya.
    void syncInBackground() {
        if (priv == null || address == null) return;
        if (!syncBusy.compareAndSet(false, true)) return;
        final long before = blocks.isEmpty() ? -1 : blocks.size() - 1;
        final boolean wasOnline = nodeOnline;
        new Thread(() -> {
            boolean online;
            try {
                online = syncNode();
            } finally {
                syncBusy.set(false);
            }
            final long after = blocks.isEmpty() ? -1 : blocks.size() - 1;
            final boolean changed = after != before || online != wasOnline;
            runOnUiThread(() -> {
                if (priv == null || isFinishing()) return;
                refresh();
                if (changed && statusView != null)
                    statusView.setText(syncNoteKey.isEmpty()
                        ? I18n.t(online ? "node_synced" : "node_offline_local")
                        : I18n.t(syncNoteKey));
            });
        }).start();
    }
    // Aturan rantai + fee ada di ChainRules/Fee (kelas murni yang
    // dites di JVM); di sini hanya delegasi agar pemanggil lama tetap.
    String txid(String tx) { return ChainRules.txid(tx); }
    byte[] unhex(String h) { return ChainRules.unhex(h); }
    String merkle(String txs) { return ChainRules.merkle(txs); }
    String blockHash(int idx, String prev, long nonce, String txs, long ts, int diff) {
        return ChainRules.blockHash(idx, prev, nonce, txs, ts, diff);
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
    java.util.List<String[]> parseChain(java.util.List<Object> arr) throws Exception {
        return ChainRules.parseChain(arr);
    }
    boolean syncNode() {
        synchronized (syncNodeLock) { return syncNodeLocked(); }
    }
    boolean syncNodeLocked() {
        syncOffline = false;
        // Sambung langsung ke P2P node (TCP 8334), handshake version/verack,
        // ambil rantai + mempool, validasi penuh lokal sebelum diterima.
        try (P2pClient peer = P2pClient.seed()) {
            long myHeight = blocks.isEmpty() ? 0 : blocks.size() - 1;
            String myTip = blocks.isEmpty() ? ZERO64 : blocks.get(blocks.size() - 1)[2];
            peer.connect(myHeight, myTip);
            if (!peer.ping()) { nodeOnline = false; syncNoteKey = "node_no_ping"; return false; }
            nodeOnline = true;
            // Tip peer sama persis dengan tip lokal: rantai tidak
            // berubah, lewati unduhan rantai penuh (polling berkala
            // tetap ringan di HP dan jaringan lambat). Mempool di
            // bawah tetap dibaca untuk fee dan nonce tertunda.
            boolean sameTip = !blocks.isEmpty()
                && peer.peerHeight == myHeight
                && myTip.equals(peer.peerTip);
            java.util.List<String[]> fresh = sameTip ? null
                : parseChain(peer.getChain());
            // anti-eclipse/fork palsu: hanya terima rantai dengan total work lebih
            // besar dan reorg tidak lebih dalam dari 100 blok (sama seperti node)
            if (fresh != null && workOf(fresh).compareTo(workOf(blocks)) > 0) {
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
                    if (f.length == 7 && f[0].equals(address))
                        chainNonce = Math.max(chainNonce, Long.parseLong(f[4]) + 1);
                }
                // Isi mempool yang sama menentukan fee rekomendasi:
                // tier menurut jumlah tx yang menunggu di node.
                java.util.List<Object> mempool = peer.getMempool();
                mempoolSize = mempool.size();
                recommendedFeeLi = Fee.recommendedFeeLi(mempoolSize);
                for (Object o : mempool) {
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
    int blockReward(int height) { return ChainRules.blockReward(height); }
    String coinbaseTx(String to, int height) { return ChainRules.coinbaseTx(to, height); }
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
                // Cache lama tanpa kolom fee: coinbase dimigrasi,
                // tx biasa lama membuat cache dibuang dan sinkron
                // ulang (fee tx lama tidak boleh dikarang).
                String migrated = ChainRules.migrateCachedTxs(fields[4]);
                if (migrated == null) { chainOk = false; break; }
                fields[4] = migrated;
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
    Map<String, Long> balances() { java.util.List<String[]> snap = blocks; return ChainRules.balances(snap); }
    long totalBalance() { return totalBalanceOf(address); }
    long totalBalanceOf(String addr) { return balances().getOrDefault(addr, 0L); }
    // Coinbase blok j terkunci sampai blok j+100. Tx berikutnya paling cepat
    // masuk blok blocks.size(), jadi yang belum matang adalah coinbase
    // dengan j + 100 > blocks.size().
    long immatureBalance() { return immatureOf(address); }
    long immatureOf(String addr) {
        java.util.List<String[]> snap = blocks;
        long locked = 0;
        for (int i = 0; i < snap.size(); i++) {
            if (Maturity.isMature(i, snap.size())) continue;
            String cb = snap.get(i)[4].split(";", -1)[0];
            String[] f = cb.split("[:>]", -1);
            if (f.length == 7 && f[0].equals("COINBASE") && f[1].equals(addr))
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
        java.util.List<String[]> snap = blocks;
        for (String[] b : snap) for (String tx : b[4].split(";")) {
            String[] f = tx.split("[:>]", -1);
            if (f.length == 7 && f[0].equals(address))
                n = Math.max(n, Long.parseLong(f[4]) + 1);
        }
        return n;
    }
    boolean validate() { return ChainRules.validate(blocks); }
    // ---------- UI/UX v9.1: lega ala Coinbase Wallet tapi orisinal ChineseTahil (tanpa kartu sesak), identitas orisinal ChineseTahil Liquid Glass ----------
    LinearLayout activityBox, tokenBox, newsBox, sendCardBox;
    boolean newsExpanded;
    int historyLimit = 20;
    android.widget.FrameLayout frame;
    ScrollView newsReader;
    TextView newsReaderBody;
    Button newsReaderRetry;
    int newsReaderGen = 0;
    TextView balanceSub, tokenBalance, networkDot;
    boolean balanceHidden = false;
    IconView balanceEye;
    TextView sendStatus, sendBalance, feeView;
    TextView addrCheck;
    // Sumber alamat tujuan (tempel/scan/kontak/manual) untuk peringatan
    // clipboard hijack: alamat hasil tempel dicatat, lalu papan klip
    // dibaca ulang sebelum konfirmasi kirim.
    String pastedAddress = null;
    String addrSourceNote = "";
    ScrollView mainScroll;
    Button tabToken, tabActivity;
    LinearLayout[] navItems = new LinearLayout[4];
    IconView[] navIcons = new IconView[4];
    TextView[] navLabels = new TextView[4];
    android.view.View navIndicator;
    android.widget.FrameLayout navBar;
    int navIndex = 0;
    boolean navDragging = false;
    // Screenshot diizinkan di layar biasa (beranda, kirim, terima,
    // riwayat, kontak, bahasa). Dialog sensitif saja yang dipasang
    // FLAG_SECURE: kata sandi/PIN, frasa pemulihan, dan kunci privat,
    // agar rahasia tidak ikut tertangkap screenshot/perekaman layar.
    static class SecureBuilder extends AlertDialog.Builder {
        final boolean secure;
        SecureBuilder(Context c, boolean secure) {
            super(c, android.R.style.Theme_DeviceDefault_Dialog_Alert);
            this.secure = secure;
        }
        private AlertDialog applySecure(AlertDialog d) {
            if (secure && d.getWindow() != null)
                d.getWindow().setFlags(
                    android.view.WindowManager.LayoutParams.FLAG_SECURE,
                    android.view.WindowManager.LayoutParams.FLAG_SECURE);
            return d;
        }
        // Dialog kata sandi/frasa dibuat lewat create() lalu show(),
        // jadi FLAG_SECURE harus dipasang di kedua jalur.
        @Override public AlertDialog create() { return applySecure(super.create()); }
        @Override public AlertDialog show() { return applySecure(super.show()); }
    }
    AlertDialog.Builder dlg() { return new SecureBuilder(this, false); }

    // ---------- Dialog Liquid Glass ----------
    // Kaca bening sungguhan, bukan kartu charcoal pekat: isian
    // hanya tint gelap tipis sehingga layar di belakang dialog
    // tetap terlihat tembus, ditambah kilau specular di kiri
    // atas, pantulan emas di tepi bawah, dan rim terang dua
    // lapis seperti tepi kaca cair. Di Android 12+ latar di
    // belakang jendela juga diburamkan sistem (blur behind);
    // di HP lama transparansi + rim tetap bekerja tanpa blur.
    // Redup latar sengaja ringan agar tembusnya terasa, tint
    // kartu menjaga teks tetap terbaca di atas latar ramai.
    LayerDrawable glassDialogBg() {
        GradientDrawable tint = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[]{Color.argb(46, 70, 76, 88), Color.argb(66, 13, 15, 19),
                      Color.argb(50, 66, 50, 22)});
        tint.setCornerRadius(dp(34));
        GradientDrawable sheen = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(96, 255, 255, 255), Color.argb(22, 255, 255, 255),
                      Color.argb(0, 255, 255, 255)});
        sheen.setCornerRadius(dp(34));
        GradientDrawable glow = new GradientDrawable();
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientCenter(0.10f, 0.0f);
        glow.setGradientRadius(dp(300));
        glow.setColors(new int[]{Color.argb(120, 255, 252, 235),
                                 Color.argb(0, 255, 248, 220)});
        glow.setCornerRadius(dp(34));
        GradientDrawable refract = new GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            new int[]{Color.argb(70, 255, 226, 140), Color.argb(0, 212, 175, 55)});
        refract.setCornerRadius(dp(34));
        GradientDrawable rim = new GradientDrawable();
        rim.setColor(Color.TRANSPARENT);
        rim.setCornerRadius(dp(34));
        rim.setStroke(Math.max(2, dp(1)), Color.argb(245, 255, 255, 255));
        GradientDrawable innerRim = new GradientDrawable();
        innerRim.setColor(Color.TRANSPARENT);
        innerRim.setCornerRadius(dp(32));
        innerRim.setStroke(1, Color.argb(96, 255, 240, 190));
        LayerDrawable layers = new LayerDrawable(new android.graphics.drawable.Drawable[]{
            tint, glow, sheen, refract, rim, innerRim});
        layers.setLayerInset(5, dp(2), dp(2), dp(2), dp(2));
        return layers;
    }
    // Jendela dialog kaca: transparan, redup ringan, dan blur
    // latar di Android 12+ agar isi di belakang dialog terlihat
    // buram tembus seperti kaca asli.
    void applyGlassWindow(AlertDialog dialog, float dim) {
        if (dialog.getWindow() == null) return;
        dialog.getWindow().setBackgroundDrawable(
            new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.92f);
        dialog.getWindow().setLayout(width,
            android.view.WindowManager.LayoutParams.WRAP_CONTENT);
        android.view.WindowManager.LayoutParams attrs =
            dialog.getWindow().getAttributes();
        attrs.dimAmount = dim;
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            attrs.flags |= android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            attrs.setBlurBehindRadius(dp(56));
        }
        dialog.getWindow().setAttributes(attrs);
    }
    // Panel kaca di dalam kartu dialog (baris pilihan, rincian
    // jumlah, alamat). Pilihan aktif diberi tepi dan semburat emas.
    GradientDrawable glassPanelBg(boolean highlighted) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            highlighted
                ? new int[]{Color.argb(58, 212, 175, 55), Color.argb(26, 212, 175, 55),
                            Color.argb(40, 255, 255, 255)}
                : new int[]{Color.argb(38, 255, 255, 255), Color.argb(15, 255, 255, 255),
                            Color.argb(30, 255, 255, 255)});
        g.setCornerRadius(dp(22));
        g.setStroke(highlighted ? 2 : 1, highlighted
            ? Color.argb(215, 255, 226, 140) : Color.argb(125, 255, 255, 255));
        return g;
    }
    // Permukaan kaca bening yang sama untuk seluruh layar utama
    // (beranda, berita, kirim, riwayat, keamanan): tint tipis,
    // kilau atas, pantulan emas bawah, rim terang. Statis dan
    // ringan untuk HP lama, tanpa blur bergerak.
    LayerDrawable glassSurfaceBg(int radiusDp, boolean highlighted) {
        int r = dp(radiusDp);
        // Kaca gelembung bening: tint sangat tipis agar latar
        // tembus, kilau specular radial di kiri atas, pita cahaya
        // di tepi atas, refraksi emas di tepi bawah, dan rim
        // terang dua lapis seperti permukaan gelembung.
        GradientDrawable tint = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            highlighted
                ? new int[]{Color.argb(34, 212, 175, 55), Color.argb(18, 30, 28, 22),
                            Color.argb(26, 255, 255, 255)}
                : new int[]{Color.argb(28, 255, 255, 255), Color.argb(10, 255, 255, 255),
                            Color.argb(20, 212, 175, 55)});
        tint.setCornerRadius(r);
        GradientDrawable glow = new GradientDrawable();
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientCenter(0.12f, 0.0f);
        glow.setGradientRadius(dp(320));
        glow.setColors(new int[]{Color.argb(88, 255, 252, 235),
                                 Color.argb(0, 255, 252, 235)});
        glow.setCornerRadius(r);
        GradientDrawable sheen = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(84, 255, 255, 255), Color.argb(18, 255, 255, 255),
                      Color.argb(0, 255, 255, 255), Color.argb(0, 255, 255, 255)});
        sheen.setCornerRadius(r);
        GradientDrawable refract = new GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            new int[]{Color.argb(56, 255, 226, 140), Color.argb(14, 212, 175, 55),
                      Color.argb(0, 212, 175, 55)});
        refract.setCornerRadius(r);
        GradientDrawable rim = new GradientDrawable();
        rim.setColor(Color.TRANSPARENT);
        rim.setCornerRadius(r);
        rim.setStroke(Math.max(2, dp(1)), highlighted
            ? Color.argb(235, 255, 240, 200) : Color.argb(205, 255, 255, 255));
        GradientDrawable innerRim = new GradientDrawable();
        innerRim.setColor(Color.TRANSPARENT);
        innerRim.setCornerRadius(Math.max(dp(4), r - dp(2)));
        innerRim.setStroke(1, Color.argb(90, 255, 255, 255));
        LayerDrawable layers = new LayerDrawable(new android.graphics.drawable.Drawable[]{
            tint, glow, sheen, refract, rim, innerRim});
        layers.setLayerInset(5, dp(2), dp(2), dp(2), dp(2));
        return layers;
    }
    Button glassDialogButton(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setMinHeight(dp(54));
        b.setPadding(dp(20), dp(12), dp(20), dp(12));
        b.setStateListAnimator(null);
        if (primary) {
            b.setTextColor(Color.rgb(28, 22, 6));
            b.setBackground(goldBtnBg());
            b.setElevation(dp(6));
        } else {
            b.setTextColor(INK);
            GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.argb(48, 255, 255, 255), Color.argb(18, 255, 255, 255),
                          Color.argb(34, 255, 255, 255)});
            bg.setCornerRadius(dp(28));
            bg.setStroke(1, Color.argb(185, 255, 255, 255));
            b.setBackground(bg);
        }
        return b;
    }
    // Kartu dialog dengan judul dan garis aksen emas kecil.
    LinearLayout glassDialogCard(String title) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(24), dp(24), dp(24), dp(24));
        card.setBackground(glassDialogBg());
        card.setElevation(dp(14));
        android.view.View accent = new android.view.View(this);
        GradientDrawable accentBg = new GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{GOLD, Color.argb(0, 212, 175, 55)});
        accentBg.setCornerRadius(dp(3));
        accent.setBackground(accentBg);
        card.addView(accent, new LinearLayout.LayoutParams(dp(40), dp(4)));
        TextView head = text(title, 20, INK, true);
        head.setGravity(Gravity.START);
        head.setLineSpacing(0, 1.2f);
        head.setShadowLayer(dp(6), 0, dp(2), Color.argb(170, 0, 0, 0));
        LinearLayout.LayoutParams headLp = new LinearLayout.LayoutParams(-1, -2);
        headLp.setMargins(0, dp(12), 0, 0);
        card.addView(head, headLp);
        return card;
    }
    AlertDialog showGlassDialog(LinearLayout card) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(card, new ScrollView.LayoutParams(-1, -2));
        AlertDialog dialog = dlg().setView(scroll).create();
        dialog.show();
        applyGlassWindow(dialog, 0.30f);
        card.setAlpha(0f);
        card.setScaleX(0.96f);
        card.setScaleY(0.96f);
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start();
        return dialog;
    }
    void addDialogCancel(LinearLayout card, final AlertDialog[] ref,
                         Runnable onCancel) {
        Button cancel = glassDialogButton(I18n.t("cancel"), false);
        cancel.setContentDescription(I18n.t("cancel"));
        cancel.setOnClickListener(v -> {
            if (ref[0] != null) ref[0].dismiss();
            if (onCancel != null) onCancel.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(10), 0, 0);
        card.addView(cancel, lp);
    }
    // Baris label-nilai pada rincian konfirmasi kirim.
    LinearLayout dialogDetailRow(String label, String value, boolean strong) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView lab = text(label, 14, MUTED, false);
        lab.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        lab.setLineSpacing(0, 1.3f);
        row.addView(lab, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView val = text(value, 14, strong ? GOLD : INK, true);
        val.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        val.setLineSpacing(0, 1.3f);
        LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(-2, -2);
        valLp.setMargins(dp(12), 0, 0, 0);
        row.addView(val, valLp);
        return row;
    }

    // Dialog daftar pilihan: pesan + tombol pilihan dalam satu
    // kartu Liquid Glass. AlertDialog setMessage+setItems membuat
    // daftar tidak tampil di Android, jadi semua menu pilihan
    // (akun, bahasa, kontak, alamat pantauan) memakai helper ini.
    // Pilihan aktif bertanda centang diberi semburat emas, pilihan
    // tambah baru berawalan + berwarna emas. Batal selalu tampil
    // sebagai tombol kaca penuh dan tidak mengubah data.
    interface ChoiceAction { void run(int which); }
    void choiceDialog(String title, String message, String[] items, ChoiceAction action) {
        LinearLayout card = glassDialogCard(title);
        if (message != null && !message.isEmpty()) {
            TextView msg = text(message, 14, Color.rgb(224, 218, 204), false);
            msg.setShadowLayer(dp(5), 0, dp(1), Color.argb(170, 0, 0, 0));
            msg.setGravity(Gravity.START);
            msg.setLineSpacing(0, 1.4f);
            LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(-1, -2);
            msgLp.setMargins(0, dp(8), 0, dp(16));
            card.addView(msg, msgLp);
        }
        final AlertDialog[] ref = new AlertDialog[1];
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            boolean selected = items[i].startsWith("✓");
            boolean addNew = items[i].startsWith("+");
            Button b = new Button(this);
            b.setText(items[i]);
            b.setAllCaps(false);
            b.setTextSize(15);
            b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            b.setTextColor(addNew ? GOLD : INK);
            b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            b.setLineSpacing(0, 1.3f);
            b.setIncludeFontPadding(false);
            b.setMinHeight(dp(56));
            b.setPadding(dp(16), dp(12), dp(16), dp(12));
            b.setBackground(glassPanelBg(selected));
            b.setStateListAnimator(null);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, i == 0 && (message == null || message.isEmpty())
                ? dp(16) : (i == 0 ? 0 : dp(10)), 0, 0);
            b.setLayoutParams(lp);
            b.setOnClickListener(v -> { if (ref[0] != null) ref[0].dismiss(); action.run(idx); });
            card.addView(b);
        }
        addDialogCancel(card, ref,
            () -> statusView.setText(I18n.t("cancelled_no_change")));
        ref[0] = showGlassDialog(card);
    }

    // Konfirmasi kirim dalam kartu Liquid Glass: jumlah besar di
    // panel kaca, rincian biaya dan total, alamat lengkap
    // berkelompok di panel tersendiri, catatan sumber/peringatan
    // bila ada, lalu tombol emas Ya, kirim dan tombol Batal.
    // Isi dan urutan persis konfirmasi sebelumnya, hanya
    // tampilannya yang dirapikan.
    void confirmSendDialog(String to, long amt, long fee, String note,
                           Runnable onConfirm) {
        LinearLayout card = glassDialogCard(I18n.t("confirm_send"));

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.START);
        hero.setPadding(dp(16), dp(16), dp(16), dp(16));
        hero.setBackground(glassPanelBg(true));
        TextView heroLabel = text(I18n.t("recipient_amount"), 12, MUTED, true);
        heroLabel.setAllCaps(true);
        heroLabel.setLetterSpacing(0.08f);
        heroLabel.setGravity(Gravity.START);
        hero.addView(heroLabel, new LinearLayout.LayoutParams(-1, -2));
        TextView heroAmount = text(fmtPlainLi(amt) + " CT", 32, INK, true);
        heroAmount.setGravity(Gravity.START);
        heroAmount.setLineSpacing(0, 1.1f);
        LinearLayout.LayoutParams heroAmtLp = new LinearLayout.LayoutParams(-1, -2);
        heroAmtLp.setMargins(0, dp(8), 0, 0);
        hero.addView(heroAmount, heroAmtLp);
        TextView heroLi = text(amt + " li", 13, MUTED, false);
        heroLi.setGravity(Gravity.START);
        LinearLayout.LayoutParams heroLiLp = new LinearLayout.LayoutParams(-1, -2);
        heroLiLp.setMargins(0, dp(6), 0, 0);
        hero.addView(heroLi, heroLiLp);
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(-1, -2);
        heroLp.setMargins(0, dp(16), 0, 0);
        card.addView(hero, heroLp);

        LinearLayout detail = new LinearLayout(this);
        detail.setOrientation(LinearLayout.VERTICAL);
        detail.setPadding(dp(16), dp(16), dp(16), dp(16));
        detail.setBackground(glassPanelBg(false));
        detail.addView(dialogDetailRow(I18n.t("network_fee"),
            fmtPlainLi(fee) + " CT (" + fee + " li)", false),
            new LinearLayout.LayoutParams(-1, -2));
        android.view.View divider = new android.view.View(this);
        divider.setBackgroundColor(Color.argb(46, 255, 255, 255));
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, 1);
        divLp.setMargins(0, dp(12), 0, dp(12));
        detail.addView(divider, divLp);
        detail.addView(dialogDetailRow(I18n.t("total_paid"),
            fmtPlainLi(amt + fee) + " CT (" + (amt + fee) + " li)", true),
            new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(-1, -2);
        detailLp.setMargins(0, dp(10), 0, 0);
        card.addView(detail, detailLp);

        TextView addrLabel = text(I18n.t("full_address"), 12, MUTED, true);
        addrLabel.setAllCaps(true);
        addrLabel.setLetterSpacing(0.08f);
        addrLabel.setGravity(Gravity.START);
        LinearLayout.LayoutParams addrLabLp = new LinearLayout.LayoutParams(-1, -2);
        addrLabLp.setMargins(0, dp(20), 0, dp(8));
        card.addView(addrLabel, addrLabLp);
        TextView addr = text(SendGuard.grouped(to), 15, INK, true);
        addr.setTypeface(android.graphics.Typeface.MONOSPACE);
        addr.setGravity(Gravity.START);
        addr.setLineSpacing(0, 1.45f);
        addr.setPadding(dp(16), dp(14), dp(16), dp(14));
        addr.setBackground(glassPanelBg(false));
        card.addView(addr, new LinearLayout.LayoutParams(-1, -2));

        if (note != null && !note.trim().isEmpty()) {
            TextView noteView = text(note.trim(), 14, GOLD, false);
            noteView.setGravity(Gravity.START);
            noteView.setLineSpacing(0, 1.4f);
            noteView.setPadding(dp(16), dp(14), dp(16), dp(14));
            noteView.setBackground(glassPanelBg(true));
            LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1, -2);
            noteLp.setMargins(0, dp(10), 0, 0);
            card.addView(noteView, noteLp);
        }

        TextView warn = text(I18n.t("confirm_send_warn"), 13, MUTED, false);
        warn.setGravity(Gravity.START);
        warn.setLineSpacing(0, 1.4f);
        LinearLayout.LayoutParams warnLp = new LinearLayout.LayoutParams(-1, -2);
        warnLp.setMargins(0, dp(14), 0, 0);
        card.addView(warn, warnLp);

        final AlertDialog[] ref = new AlertDialog[1];
        Button primary = glassDialogButton(I18n.t("yes_send"), true);
        primary.setOnClickListener(v -> {
            if (ref[0] != null) ref[0].dismiss();
            onConfirm.run();
        });
        LinearLayout.LayoutParams primLp = new LinearLayout.LayoutParams(-1, -2);
        primLp.setMargins(0, dp(18), 0, 0);
        card.addView(primary, primLp);
        addDialogCancel(card, ref, null);
        ref[0] = showGlassDialog(card);
    }
    AlertDialog.Builder secureDlg() { return new SecureBuilder(this, true); }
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
    // Jumlah polos tiga desimal untuk formulir/konfirmasi, misalnya
    // 1501 li -> "1.501". Titik desimal di semua bahasa, sama seperti
    // parser Amount, agar tidak berubah arti saat bahasa diganti.
    String fmtPlainLi(long li) {
        return (li / 1000) + "." + String.format("%03d", li % 1000);
    }
    // Baris biaya jaringan di formulir kirim: fee rekomendasi tier
    // mempool terakhir, dan total dibayar begitu jumlah sah terisi.
    // Jumlah dari QR/tempel adalah jumlah yang diterima penerima;
    // fee selalu ditambah di atasnya, tidak memotong jumlah itu.
    void updateFeeLine() {
        if (feeView == null) return;
        long fee = recommendedFeeLi;
        long amt = amountView == null ? -1
            : Amount.parseLi(amountView.getText().toString());
        if (amt > 0) {
            feeView.setText(I18n.t("fee_total_line", fmtCT(fee),
                String.valueOf(fee), fmtCT(amt + fee)));
        } else {
            feeView.setText(I18n.t("fee_line", fmtCT(fee),
                String.valueOf(fee)));
        }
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
            // Panah putih di atas emas diberi bayangan cokelat tipis
            // agar tetap tegas terbaca, tanpa mengubah warnanya.
            if (color == Color.WHITE)
                p.setShadowLayer(dp(2), 0, dp(1), Color.argb(120, 90, 64, 0));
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
                case "scan": // mata pindai bulat: empat busur lengkung
                    // mengelilingi lensa, bukan sudut kotak QR.
                    float s = r * 1.12f;
                    android.graphics.RectF orbit =
                        new android.graphics.RectF(cx - s, cy - s, cx + s, cy + s);
                    c.drawArc(orbit, -165, 60, false, p);
                    c.drawArc(orbit, -75, 60, false, p);
                    c.drawArc(orbit, 15, 60, false, p);
                    c.drawArc(orbit, 105, 60, false, p);
                    c.drawCircle(cx, cy, r * 0.42f, p);
                    c.drawLine(cx - r * 0.72f, cy, cx + r * 0.72f, cy, p);
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    c.drawCircle(cx, cy, r * 0.15f, p);
                    p.setStyle(android.graphics.Paint.Style.STROKE); break;
                case "copy": // dua lingkaran tumpang: salinan bulat,
                    // bukan dua kotak. Tanda tambah kecil di lingkaran
                    // depan menandakan salinan baru.
                    c.drawCircle(cx + r * 0.38f, cy - r * 0.38f, r * 0.70f, p);
                    c.drawCircle(cx - r * 0.32f, cy + r * 0.32f, r * 0.78f, p);
                    c.drawLine(cx - r * 0.32f, cy + r * 0.08f,
                               cx - r * 0.32f, cy + r * 0.56f, p);
                    c.drawLine(cx - r * 0.56f, cy + r * 0.32f,
                               cx - r * 0.08f, cy + r * 0.32f, p); break;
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
            // 25 sumber RSS publik diambil paralel (6 sekaligus),
            // tiap feed dibatasi 350 KB dan 4 judul agar HP lama
            // tidak lambat. Sumber yang gagal dilewati; yang berhasil
            // digabung dan diurutkan terbaru.
            java.util.List<NewsSources.Item> all =
                java.util.Collections.synchronizedList(new java.util.ArrayList<>());
            java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(6);
            java.util.List<java.util.concurrent.Future<?>> jobs = new java.util.ArrayList<>();
            for (NewsSources.Source src : NewsSources.SOURCES) {
                jobs.add(pool.submit(() -> {
                    try {
                        String xml = fetchAllowed(src.feed, 350000,
                            "application/rss+xml, application/atom+xml, application/xml, text/xml");
                        all.addAll(NewsSources.parse(xml, src));
                    } catch (Exception ignored) {}
                    return null;
                }));
            }
            for (java.util.concurrent.Future<?> j : jobs) {
                try { j.get(25, java.util.concurrent.TimeUnit.SECONDS); }
                catch (Exception ignored) {}
            }
            pool.shutdownNow();
            java.util.List<NewsSources.Item> merged = NewsSources.merge(all);
            if (!merged.isEmpty()) {
                StringBuilder cache = new StringBuilder();
                for (NewsSources.Item it : merged) {
                    if (cache.length() > 0) cache.append('\n');
                    cache.append(enc(it.source)).append('\t').append(enc(it.title))
                        .append('\t').append(enc(it.link)).append('\t')
                        .append(enc(it.summary)).append('\t').append(it.time);
                }
                prefs.edit().putString("news_cache_v2", cache.toString()).apply();
            } else {
                merged = decodeNewsCache(prefs.getString("news_cache_v2", null));
            }
            final java.util.List<NewsSources.Item> data = merged;
            runOnUiThread(() -> showNews(data));
        }).start();
    }
    static String enc(String v) {
        return android.util.Base64.encodeToString(
            (v == null ? "" : v).getBytes(java.nio.charset.StandardCharsets.UTF_8),
            android.util.Base64.NO_WRAP);
    }
    static String dec(String v) {
        try {
            return new String(android.util.Base64.decode(v, android.util.Base64.NO_WRAP),
                java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }
    java.util.List<NewsSources.Item> decodeNewsCache(String cache) {
        java.util.List<NewsSources.Item> out = new java.util.ArrayList<>();
        if (cache == null) return out;
        for (String line : cache.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length != 5) continue;
            long t = 0;
            try { t = Long.parseLong(f[4]); } catch (Exception ignored) {}
            NewsSources.Item it = new NewsSources.Item(
                dec(f[0]), dec(f[1]), dec(f[2]), dec(f[3]), t);
            if (!it.title.isEmpty() && NewsArticle.allowedUrl(it.link)) out.add(it);
        }
        return out;
    }
    String indoDate(long time) {
        if (time <= 0) return "";
        return new java.text.SimpleDateFormat("d MMM yyyy", I18n.locale())
            .format(new java.util.Date(time));
    }
    void showNews(java.util.List<NewsSources.Item> items) {
        if (newsBox == null) return;
        newsBox.removeAllViews();
        if (items == null || items.isEmpty()) {
            TextView err = text(I18n.t("news_load_failed"), 13, MUTED, false);
            err.setPadding(dp(16), dp(16), dp(16), dp(16));
            err.setBackground(glassSurfaceBg(22, false));
            err.setMinimumHeight(dp(56));
            err.setOnClickListener(v -> { newsBox.removeAllViews();
                newsBox.addView(text(I18n.t("loading_news"), 13, MUTED, false)); loadNews(); });
            newsBox.addView(err);
            return;
        }
        int shown = 0;
        for (NewsSources.Item it : items) {
            LinearLayout rowBox = new LinearLayout(this);
            rowBox.setOrientation(LinearLayout.VERTICAL);
            rowBox.setPadding(dp(16), dp(16), dp(16), dp(16));
            rowBox.setBackground(glassSurfaceBg(24, false));
            rowBox.setMinimumHeight(dp(76));
            TextView headline = text(it.title, 16, INK, true);
            headline.setLineSpacing(0, 1.3f);
            rowBox.addView(headline);
            String when = indoDate(it.time);
            TextView meta = text(it.source + (when.isEmpty() ? "" : " \u00b7 " + when),
                12, GOLD, true);
            meta.setPadding(0, dp(8), 0, 0);
            rowBox.addView(meta);
            rowBox.setOnClickListener(v ->
                openNewsReader(it.title, it.link, when, it.summary, it.source));
            LinearLayout.LayoutParams rowLp =
                new LinearLayout.LayoutParams(-1, -2);
            rowLp.setMargins(0, shown == 0 ? dp(4) : dp(10), 0, 0);
            newsBox.addView(rowBox, rowLp);
            shown++;
        }
    }

    // ---------- Pembaca berita di dalam aplikasi ----------
    // Artikel ditampilkan sebagai teks polos native. Tidak ada WebView,
    // tidak ada JavaScript dari situs berita, dan halaman berita tidak
    // punya akses apa pun ke wallet.
    void openNewsReader(String title, String url, String date, String summary, String source) {
        if (frame == null) return;
        closeNewsReader();
        final int gen = ++newsReaderGen;
        newsReader = new ScrollView(this);
        newsReader.setFillViewport(true);
        newsReader.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.rgb(19, 18, 16), Color.rgb(11, 11, 12), Color.rgb(14, 13, 11)}));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(36), dp(20), dp(96));
        newsReader.addView(page);

        TextView back = text("‹  " + I18n.t("home"), 15, GOLD, true);
        back.setPadding(dp(16), dp(12), dp(16), dp(12));
        back.setBackground(glassSurfaceBg(24, false));
        back.setGravity(Gravity.CENTER);
        back.setMinimumHeight(dp(48));
        back.setOnClickListener(v -> closeNewsReader());
        page.addView(back, new LinearLayout.LayoutParams(-2, -2));

        TextView meta = text(source + (date == null || date.isEmpty() ? "" : "  \u00b7  " + date),
            12, MUTED, false);
        meta.setPadding(0, dp(22), 0, dp(10));
        meta.setLetterSpacing(0.04f);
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
        newsReaderBody.setLineSpacing(0, 1.5f);
        newsReaderBody.setPadding(dp(18), dp(18), dp(18), dp(18));
        newsReaderBody.setBackground(glassSurfaceBg(26, false));
        page.addView(newsReaderBody, new LinearLayout.LayoutParams(-1, -2));
        newsReaderRetry = pill(I18n.t("retry"), Color.rgb(34, 35, 40), GOLD);
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(-2, -2);
        retryLp.setMargins(0, dp(22), 0, 0);
        newsReaderRetry.setLayoutParams(retryLp);
        newsReaderRetry.setVisibility(android.view.View.GONE);
        newsReaderRetry.setOnClickListener(v -> loadNewsArticle(gen, url, summary, source));
        page.addView(newsReaderRetry);
        TextView note = text(I18n.t("article_source_note", source), 12, MUTED, false);
        note.setPadding(0, dp(36), 0, 0);
        page.addView(note);

        frame.addView(newsReader, new android.widget.FrameLayout.LayoutParams(-1, -1));
        newsReader.setAlpha(0f);
        newsReader.animate().alpha(1f).setDuration(220).start();
        loadNewsArticle(gen, url, summary, source);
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
    void loadNewsArticle(final int gen, final String url, final String summary, final String source) {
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
                body = summary + I18n.t("article_summary_note", source);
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
    // host sumber berita, pengalihan diperiksa ulang tiap hop, ukuran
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
        java.util.List<String[]> snap = blocks;
        String key = snap.size() + ":" + (snap.isEmpty() ? "" : snap.get(snap.size() - 1)[2]);
        if (!key.equals(validCacheKey)) {
            validCacheKey = key;
            validCacheVal = ChainRules.validate(snap);
        }
        return validCacheVal;
    }
    void refresh() {
        if (balanceView == null) return;
        // Potret rantai sekali: sinkronisasi latar dapat mengganti
        // blocks di tengah penggambaran riwayat.
        final java.util.List<String[]> snap = blocks;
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
        if (accountView != null) accountView.setText(I18n.t("choose_account") + "  ·  " + I18n.t("account_n", accountIndex + 1) + "  ›");
        if (bioStatus != null) bioStatus.setText(bioStatusText());
        if (passwordStatus != null) passwordStatus.setText(I18n.t(passwordMode()
            ? "password_long_status" : "pin_legacy_status"));
        if (languageStatus != null) languageStatus.setText(
            I18n.t("language_status", I18n.nativeName(I18n.getLang())));
        if (tokenBalance != null) tokenBalance.setText(balanceHidden ? "****** CT" : fmtCT(bal));
        if (sendBalance != null) sendBalance.setText(I18n.t("sendable_balance", balanceHidden ? "****** CT" : fmtCT(bal)));
        updateFeeLine();
        if (activityBox != null) {
            activityBox.removeAllViews();
            // Kumpulkan seluruh riwayat dulu agar jumlahnya jujur dan
            // tidak ada transaksi yang hilang kepotong batas tampil.
            java.util.List<Object[]> entries = new java.util.ArrayList<>();
            for (int i = snap.size() - 1; i >= 0; i--) {
                for (String tx : snap.get(i)[4].split(";")) {
                    String[] f = tx.split("[:>]", -1);
                    if (f.length != 7) continue;
                    long amt, txFee;
                    try {
                        amt = Long.parseLong(f[2]);
                        txFee = ChainRules.feeOf(f);
                    } catch (Exception e) { continue; }
                    String title = null, sub = null, sign = "", kind = "receive";
                    int amtColor = Color.rgb(120, 220, 160);
                    if (f[0].equals("COINBASE") && f[1].equals(address)) {
                        title = I18n.t("block_reward"); sub = I18n.t("block_n", i); sign = "+";
                    } else if (f[0].equals(address)) {
                        // Tx keluar: fee yang kita bayar selalu tampil.
                        title = I18n.t("send");
                        sub = I18n.t("to_block", shortAddr(f[1]), i)
                            + " · " + I18n.t("history_fee",
                                balanceHidden ? "****** CT" : fmtCT(txFee));
                        sign = "\u2212"; kind = "send"; amtColor = INK;
                    } else if (f[1].equals(address)) {
                        // Tx masuk: fee dibayar pengirim, tampil sebagai
                        // info; jumlah yang diterima tetap utuh.
                        title = I18n.t("receive");
                        sub = I18n.t("from_block", shortAddr(f[0]), i)
                            + " · " + I18n.t("history_fee",
                                balanceHidden ? "****** CT" : fmtCT(txFee));
                        sign = "+";
                    }
                    if (title == null) continue;
                    entries.add(new Object[]{title, sub, sign, kind, amtColor, amt});
                }
            }
            int total = entries.size();
            int shown = Math.min(historyLimit, total);
            for (int n = 0; n < shown; n++) {
                Object[] e = entries.get(n);
                LinearLayout line = row();
                line.setPadding(dp(14), dp(14), dp(14), dp(14));
                line.setBackground(glassSurfaceBg(24, false));
                android.widget.FrameLayout badge = new android.widget.FrameLayout(this);
                badge.setBackground(glassSurfaceBg(23, true));
                IconView ic = new IconView((String) e[3], GOLD);
                android.widget.FrameLayout.LayoutParams ilp =
                    new android.widget.FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER);
                badge.addView(ic, ilp);
                line.addView(badge, new LinearLayout.LayoutParams(dp(46), dp(46)));
                LinearLayout lt = new LinearLayout(this);
                lt.setOrientation(LinearLayout.VERTICAL);
                lt.setPadding(dp(14), 0, dp(10), 0);
                lt.addView(text((String) e[0], 15, INK, true));
                TextView subView = text((String) e[1], 12, MUTED, false);
                subView.setPadding(0, dp(4), 0, 0);
                lt.addView(subView);
                line.addView(lt, new LinearLayout.LayoutParams(0, -2, 1f));
                TextView amtView = text(balanceHidden ? "****** CT"
                    : e[2] + fmtCT((Long) e[5]), 15, (Integer) e[4], true);
                amtView.setGravity(Gravity.END);
                line.addView(amtView);
                LinearLayout.LayoutParams lineLp =
                    new LinearLayout.LayoutParams(-1, -2);
                lineLp.setMargins(0, n == 0 ? dp(4) : dp(10), 0, 0);
                activityBox.addView(line, lineLp);
            }
            if (total == 0) {
                LinearLayout empty = new LinearLayout(this);
                empty.setOrientation(LinearLayout.VERTICAL);
                empty.setGravity(Gravity.CENTER_HORIZONTAL);
                empty.setPadding(dp(20), dp(28), dp(20), dp(28));
                empty.setBackground(glassSurfaceBg(26, false));
                IconView ic = new IconView("history", MUTED);
                empty.addView(ic, new LinearLayout.LayoutParams(dp(44), dp(44)));
                TextView t = text(I18n.t("no_activity"), 16, INK, true);
                t.setPadding(0, dp(12), 0, dp(4));
                empty.addView(t);
                TextView s2 = text(I18n.t("no_activity_sub"), 13, MUTED, false);
                s2.setGravity(Gravity.CENTER);
                empty.addView(s2);
                activityBox.addView(empty);
            } else {
                TextView count = text(I18n.t("history_showing", shown, total), 12, MUTED, false);
                count.setPadding(dp(4), dp(16), 0, dp(10));
                activityBox.addView(count);
                if (shown < total) {
                    Button more = pill(I18n.t("show_more_history"),
                        Color.rgb(34, 35, 40), GOLD);
                    more.setMinHeight(dp(52));
                    more.setOnClickListener(v -> { historyLimit += 20; refresh(); });
                    activityBox.addView(more, new LinearLayout.LayoutParams(-1, -2));
                    Button all = pill(I18n.t("show_all_history"),
                        Color.TRANSPARENT, MUTED);
                    all.setMinHeight(dp(52));
                    all.setOnClickListener(v -> { historyLimit = Integer.MAX_VALUE; refresh(); });
                    activityBox.addView(all, new LinearLayout.LayoutParams(-1, -2));
                } else if (total > 20) {
                    Button less = pill(I18n.t("show_less_history"),
                        Color.TRANSPARENT, MUTED);
                    less.setMinHeight(dp(52));
                    less.setOnClickListener(v -> { historyLimit = 20; refresh(); });
                    activityBox.addView(less, new LinearLayout.LayoutParams(-1, -2));
                }
            }
            TextView foot = text(I18n.t("chain_height", snap.size() - 1,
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
        v.setLineSpacing(0, 1.28f);
        v.setIncludeFontPadding(false);
        return v;
    }
    GradientDrawable solid(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(radius);
        return g;
    }
    android.graphics.drawable.Drawable glassCard() {
        return glassSurfaceBg(30, false);
    }
    Button pill(String t, int bg, int fg) {
        Button b = new Button(this);
        b.setText(t); b.setTextColor(fg); b.setAllCaps(false); b.setTextSize(15);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        if (bg == GOLD) b.setBackground(goldBtnBg());
        else if (bg == Color.TRANSPARENT) b.setBackground(null);
        else b.setBackground(glassSurfaceBg(26, false));
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setPadding(dp(18), dp(13), dp(18), dp(13));
        b.setMinHeight(dp(52));
        b.setStateListAnimator(null);
        return b;
    }
    LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(20), dp(22), dp(20), dp(22));
        c.setBackground(glassCard());
        c.setElevation(dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(16), 0, dp(16)); c.setLayoutParams(lp);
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
        input.setTextColor(INK);
        input.setHintTextColor(MUTED);
        input.setBackground(glassSurfaceBg(20, false));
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
    // Rahasia di papan klip (kunci privat/frasa pemulihan): tandai
    // sensitif (Android 13+ tidak menampilkan pratinjau) dan hapus
    // otomatis sesudah 60 detik bila isinya masih rahasia yang sama.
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
                : new int[]{Color.argb(64, 255, 255, 255), Color.argb(26, 255, 255, 255),
                            Color.argb(48, 255, 255, 255)});
        glassBtn.setCornerRadius(dp(28));
        glassBtn.setStroke(Math.max(2, dp(1)), primary
            ? Color.argb(245, 255, 248, 220) : Color.argb(205, 255, 255, 255));
        circle.setBackground(glassBtn);
        circle.setElevation(dp(8));
        // Kilau kaca di separuh atas, lapisan statis saja.
        android.view.View sheen = new android.view.View(this);
        GradientDrawable sheenG = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(primary ? 130 : 110, 255, 255, 255), Color.argb(0, 255, 255, 255)});
        sheenG.setCornerRadius(dp(28));
        sheen.setBackground(sheenG);
        android.widget.FrameLayout.LayoutParams sheenLp =
            new android.widget.FrameLayout.LayoutParams(-1, dp(30));
        sheenLp.setMargins(dp(7), dp(4), dp(7), 0);
        circle.addView(sheen, sheenLp);
        // Panah Kirim putih di atas lingkaran emas (bukan merah/
        // oranye kemerahan); bayangan tipis di IconView menjaga
        // panah tetap tegas. Ikon aksi lain emas di kaca gelap.
        IconView ic = new IconView(icon, primary ? Color.WHITE : GOLD);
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
            tabToken.setBackground(token ? glassSurfaceBg(24, true) : null);
            tabToken.setTextColor(token ? GOLD : MUTED);
        }
        if (tabActivity != null) {
            tabActivity.setBackground(!token ? glassSurfaceBg(24, true) : null);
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
            float targetX = navBar.getPaddingLeft() + tabW * idx + dp(4);
            android.widget.FrameLayout.LayoutParams lp =
                (android.widget.FrameLayout.LayoutParams) navIndicator.getLayoutParams();
            lp.width = Math.round(tabW) - dp(8);
            lp.height = dp(52);
            lp.leftMargin = 0;
            lp.topMargin = Math.max(0, (navBar.getHeight() - dp(52)) / 2);
            navIndicator.setLayoutParams(lp);
            navIndicator.setPivotX(lp.width / 2f);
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
        // Tanpa FLAG_SECURE di activity: screenshot layar biasa boleh.
        // Layar kata sandi/frasa/kunci privat diamankan per dialog.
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
        newsExpanded = prefs.getBoolean("news_expanded", false);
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
        root.setPadding(dp(20), dp(40), dp(20), dp(112));
        scroll.setClipToPadding(false);
        mainScroll = scroll;
        scroll.addView(root);

        // Area saldo lega tanpa kartu: satu fokus, sycee kecil sebagai identitas
        LinearLayout bal = new LinearLayout(this);
        bal.setOrientation(LinearLayout.VERTICAL);
        bal.setPadding(dp(20), dp(20), dp(20), dp(18));
        bal.setBackground(glassSurfaceBg(32, true));
        bal.setElevation(dp(8));
        LinearLayout brandRow = row();
        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        brandText.addView(text("CTWallet", 17, INK, true));
        brandText.addView(text("ChineseTahil", 13, MUTED, false));
        brandRow.addView(brandText, new LinearLayout.LayoutParams(0, -2, 1f));
        networkDot = text("● " + I18n.t(nodeOnline ? "active" : "offline"), 12, Color.rgb(255, 160, 120), true);
        networkDot.setPadding(dp(12), dp(7), dp(12), dp(7));
        networkDot.setBackground(glassSurfaceBg(18, false));
        networkDot.setGravity(Gravity.CENTER);
        brandRow.addView(networkDot);
        bal.addView(brandRow);
        LinearLayout balanceRow = row();
        balanceRow.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams balanceRowLp = new LinearLayout.LayoutParams(-1, -2);
        balanceRowLp.setMargins(0, dp(28), 0, dp(4));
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
        balanceView.setSingleLine(true);
        if (Build.VERSION.SDK_INT >= 26)
            balanceView.setAutoSizeTextTypeUniformWithConfiguration(18, 34, 1, TypedValue.COMPLEX_UNIT_SP);
        balanceText.addView(balanceView);
        balanceSub = text(I18n.t("loading_balance"), 13, MUTED, false);
        balanceSub.setPadding(0, dp(6), 0, 0);
        balanceText.addView(balanceSub);
        balanceRow.addView(balanceText, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageView sycee = new ImageView(this);
        sycee.setImageResource(R.drawable.ct_logo);
        sycee.setScaleType(ImageView.ScaleType.FIT_CENTER);
        sycee.setAdjustViewBounds(true);
        sycee.setBackground(null);
        sycee.setContentDescription(I18n.t("sycee_desc"));
        LinearLayout.LayoutParams syceeLp = new LinearLayout.LayoutParams(dp(104), dp(64));
        syceeLp.setMargins(dp(12), dp(8), 0, 0);
        balanceRow.addView(sycee, syceeLp);
        bal.addView(balanceRow);
        LinearLayout addrChip = row();
        addrChip.setPadding(dp(14), dp(10), dp(14), dp(10));
        addrChip.setBackground(glassSurfaceBg(20, false));
        addrChip.setMinimumHeight(dp(52));
        LinearLayout.LayoutParams addrLp =
            new LinearLayout.LayoutParams(-1, -2);
        addrLp.setMargins(0, dp(16), 0, 0);
        addrChip.setLayoutParams(addrLp);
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
        accountView = text(I18n.t("choose_account") + "  ·  " + I18n.t("account_n", accountIndex + 1) + "  ›", 14, GOLD, true);
        accountView.setPadding(dp(14), dp(12), dp(14), dp(12));
        accountView.setBackground(glassSurfaceBg(20, false));
        accountView.setMinimumHeight(dp(52));
        LinearLayout.LayoutParams acctLp =
            new LinearLayout.LayoutParams(-1, -2);
        acctLp.setMargins(0, dp(10), 0, 0);
        accountView.setLayoutParams(acctLp);
        accountView.setContentDescription(I18n.t("choose_account"));
        accountView.setOnClickListener(v -> { pressAnim(accountView); accountMenu(); });
        bal.addView(accountView);
        root.addView(bal);

        // Baris aksi bulat
        LinearLayout actions = row();
        actions.setPadding(0, dp(28), 0, dp(4));
        String[][] acts = {{"send", I18n.t("send")}, {"receive", I18n.t("receive")}, {"scan", I18n.t("scan")}, {"copy", I18n.t("copy")}};
        LinearLayout[] actionCols = new LinearLayout[4];
        for (int i = 0; i < 4; i++) {
            actionCols[i] = actionCircle(acts[i][0], acts[i][1], i == 0);
            actions.addView(actionCols[i], new LinearLayout.LayoutParams(0, -2, 1f));
        }
        root.addView(actions);

        statusView = text("", 13, Color.rgb(255, 200, 90), false);
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(dp(12), dp(12), dp(12), dp(4));
        statusView.setLineSpacing(dp(2), 1.1f);
        root.addView(statusView);

        // Tab Token | Aktivitas
        LinearLayout tabs = row();
        tabs.setPadding(dp(6), dp(6), dp(6), dp(6));
        tabs.setBackground(glassSurfaceBg(28, false));
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(-1, -2);
        tabsLp.setMargins(0, dp(32), 0, dp(12));
        tabs.setLayoutParams(tabsLp);
        tabToken = pill(I18n.t("assets"), Color.TRANSPARENT, GOLD);
        tabActivity = pill(I18n.t("activity"), Color.TRANSPARENT, MUTED);
        tabToken.setPadding(dp(12), dp(10), dp(12), dp(10));
        tabActivity.setPadding(dp(12), dp(10), dp(12), dp(10));
        tabs.addView(tabToken, new LinearLayout.LayoutParams(0, -2, 1f));
        tabs.addView(tabActivity, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(tabs);
        tabToken.setOnClickListener(v -> selectTab(true));
        tabActivity.setOnClickListener(v -> selectTab(false));

        tokenBox = new LinearLayout(this);
        tokenBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout ctCard = new LinearLayout(this);
        ctCard.setOrientation(LinearLayout.VERTICAL);
        ctCard.setPadding(dp(16), dp(16), dp(16), dp(16));
        ctCard.setBackground(glassSurfaceBg(26, false));
        LinearLayout ctLine = row();
        ImageView ctImg = new ImageView(this);
        ctImg.setImageResource(R.drawable.ct_logo);
        ctImg.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ctImg.setAdjustViewBounds(true);
        ctImg.setBackground(null);
        ctLine.addView(ctImg, new LinearLayout.LayoutParams(dp(78), dp(48)));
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
        activityBox.setPadding(0, dp(2), 0, dp(8));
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
        newsCard.setPadding(dp(18), dp(18), dp(18), dp(18));
        newsCard.setBackground(glassSurfaceBg(30, false));
        newsCard.setElevation(dp(6));
        LinearLayout.LayoutParams newsLp = new LinearLayout.LayoutParams(-1, -2);
        newsLp.setMargins(0, dp(32), 0, dp(8)); newsCard.setLayoutParams(newsLp);
        LinearLayout newsHead = row();
        newsHead.setMinimumHeight(dp(52));
        TextView newsTitle = text(I18n.t("crypto_news"), 20, INK, true);
        newsHead.addView(newsTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView newsChevron = text("\u2304", 22, GOLD, true);
        newsChevron.setGravity(Gravity.CENTER);
        newsChevron.setBackground(glassSurfaceBg(24, true));
        newsChevron.setRotation(newsExpanded ? 180f : 0f);
        newsHead.addView(newsChevron, new LinearLayout.LayoutParams(dp(48), dp(48)));
        newsHead.setContentDescription(I18n.t(newsExpanded ? "collapse_news" : "expand_news"));
        newsCard.addView(newsHead);
        LinearLayout newsBody = new LinearLayout(this);
        newsBody.setOrientation(LinearLayout.VERTICAL);
        TextView newsSub = text(I18n.t("news_subtitle"), 13, MUTED, false);
        newsSub.setPadding(0, dp(8), 0, dp(12));
        newsSub.setLineSpacing(0, 1.35f);
        newsBody.addView(newsSub);
        newsBox = new LinearLayout(this);
        newsBox.setOrientation(LinearLayout.VERTICAL);
        TextView newsLoading = text(I18n.t("loading_news"), 13, MUTED, false);
        newsLoading.setPadding(dp(16), dp(16), dp(16), dp(16));
        newsLoading.setBackground(glassSurfaceBg(22, false));
        newsBox.addView(newsLoading);
        newsBody.addView(newsBox);
        newsBody.setVisibility(newsExpanded
            ? android.view.View.VISIBLE : android.view.View.GONE);
        newsCard.addView(newsBody);
        newsHead.setOnClickListener(v -> {
            newsExpanded = !newsExpanded;
            prefs.edit().putBoolean("news_expanded", newsExpanded).apply();
            newsChevron.animate().rotation(newsExpanded ? 180f : 0f)
                .setDuration(220).start();
            newsHead.setContentDescription(
                I18n.t(newsExpanded ? "collapse_news" : "expand_news"));
            if (newsExpanded) {
                newsBody.setAlpha(0f);
                newsBody.setVisibility(android.view.View.VISIBLE);
                newsBody.animate().alpha(1f).setDuration(220).start();
            } else {
                newsBody.animate().alpha(0f).setDuration(160)
                    .withEndAction(() -> newsBody.setVisibility(
                        android.view.View.GONE)).start();
            }
        });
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
        toView.setBackground(glassSurfaceBg(20, false));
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
        TextView sendHint = text(I18n.t("send_check_hint"), 12, MUTED, false);
        sendHint.setPadding(0, dp(8), 0, 0);
        sendHint.setLineSpacing(dp(2), 1.1f);
        sendCard.addView(sendHint);
        addrCheck = text("", 13, MUTED, false);
        addrCheck.setPadding(0, dp(8), 0, 0);
        addrCheck.setLineSpacing(dp(2), 1.15f);
        sendCard.addView(addrCheck);
        toView.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            public void onTextChanged(CharSequence c, int a, int b, int d) {}
            public void afterTextChanged(android.text.Editable e) { updateAddrCheck(); }
        });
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
            String clip = clipboardText();
            if (clip == null || clip.trim().isEmpty()) {
                setSendStatus(I18n.t("clipboard_empty")); return;
            }
            // Anti clipboard hijack + alamat salah: hanya alamat CT sah
            // (atau permintaan chinesetahil:...?amount=) yang dimasukkan.
            // Isi papan klip lain ditolak seluruhnya, tidak pernah
            // dimasukkan sebagian ke formulir.
            SendGuard.Request payReq = SendGuard.parse(clip);
            if (payReq == null) { setSendStatus(I18n.t("addr_invalid_paste")); return; }
            pastedAddress = payReq.address;
            addrSourceNote = I18n.t("addr_source_paste");
            toView.setText(payReq.address);
            if (payReq.amountLi > 0)
                amountView.setText((payReq.amountLi / 1000) + "."
                    + String.format("%03d", payReq.amountLi % 1000));
            updateAddrCheck();
            setSendStatus(I18n.t(payReq.amountLi > 0 ? "qr_amount_inserted" : "clipboard_inserted"));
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
        amountView.setBackground(glassSurfaceBg(20, false));
        amountView.setPadding(dp(16), dp(14), dp(16), dp(14));
        amountView.setInputType(8194);
        amountView.setTextSize(20);
        amountView.setMinHeight(dp(56));
        if (!draftAmount.isEmpty()) amountView.setText(draftAmount);
        sendCard.addView(amountView);
        // Biaya jaringan tegak dan jelas di bawah jumlah: fee tier
        // mempool terakhir plus total dibayar (jumlah + fee).
        feeView = text("", 13, MUTED, false);
        feeView.setPadding(dp(14), dp(12), dp(14), dp(12));
        feeView.setBackground(glassSurfaceBg(20, true));
        feeView.setLineSpacing(0, 1.35f);
        LinearLayout.LayoutParams feeLp =
            new LinearLayout.LayoutParams(-1, -2);
        feeLp.setMargins(0, dp(10), 0, 0);
        feeView.setLayoutParams(feeLp);
        sendCard.addView(feeView);
        amountView.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            public void onTextChanged(CharSequence c, int a, int b, int d) {}
            public void afterTextChanged(android.text.Editable e) { updateFeeLine(); }
        });
        updateFeeLine();
        maxBtn.setOnClickListener(v -> {
            if (address == null) return;
            // Maks = saldo matang dikurangi fee, agar total dibayar
            // (jumlah + fee) tidak pernah melebihi saldo matang.
            long max = Fee.maxAmountLi(balance(), recommendedFeeLi);
            amountView.setText(fmtPlainLi(max));
            if (max <= 0)
                setSendStatus(I18n.t("insufficient_balance_fee",
                    fmtCT(recommendedFeeLi), fmtCT(recommendedFeeLi)));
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
        sendStatus.setLineSpacing(0, 1.35f);
        sendCard.addView(sendStatus);
        root.addView(sendCard);

        // Keamanan (muncul dari baris Keamanan di bawah)
        LinearLayout secCard = card();
        secCard.setVisibility(android.view.View.GONE);
        secCard.addView(text(I18n.t("security"), 20, INK, true));
        LinearLayout seedRow = row();
        seedRow.setPadding(dp(14), dp(12), dp(14), dp(12));
        seedRow.setBackground(glassSurfaceBg(22, false));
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
        LinearLayout.LayoutParams seedRowLp =
            new LinearLayout.LayoutParams(-1, -2);
        seedRowLp.setMargins(0, dp(10), 0, 0);
        secCard.addView(seedRow, seedRowLp);
        LinearLayout keyRow = row();
        keyRow.setPadding(dp(14), dp(12), dp(14), dp(12));
        keyRow.setBackground(glassSurfaceBg(22, false));
        keyRow.setMinimumHeight(dp(60));
        keyRow.addView(new IconView("key", GOLD), new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout keyText = new LinearLayout(this);
        keyText.setOrientation(LinearLayout.VERTICAL);
        keyText.setPadding(dp(14), 0, 0, 0);
        keyText.addView(text(I18n.t("private_key"), 15, INK, true));
        keyText.addView(text(I18n.t("private_key_sub"), 13, MUTED, false));
        keyRow.addView(keyText, new LinearLayout.LayoutParams(0, -2, 1f));
        keyRow.addView(text("›", 22, MUTED, false));
        LinearLayout.LayoutParams keyRowLp =
            new LinearLayout.LayoutParams(-1, -2);
        keyRowLp.setMargins(0, dp(10), 0, 0);
        secCard.addView(keyRow, keyRowLp);
        LinearLayout contactSecRow = row();
        contactSecRow.setPadding(dp(14), dp(12), dp(14), dp(12));
        contactSecRow.setBackground(glassSurfaceBg(22, false));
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
        LinearLayout.LayoutParams contactSecRowLp =
            new LinearLayout.LayoutParams(-1, -2);
        contactSecRowLp.setMargins(0, dp(10), 0, 0);
        secCard.addView(contactSecRow, contactSecRowLp);
        LinearLayout bioRow = row();
        bioRow.setPadding(dp(14), dp(12), dp(14), dp(12));
        bioRow.setBackground(glassSurfaceBg(22, false));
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
        LinearLayout.LayoutParams bioRowLp =
            new LinearLayout.LayoutParams(-1, -2);
        bioRowLp.setMargins(0, dp(10), 0, 0);
        secCard.addView(bioRow, bioRowLp);
        LinearLayout passRow = row();
        passRow.setPadding(dp(14), dp(12), dp(14), dp(12));
        passRow.setBackground(glassSurfaceBg(22, false));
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
        LinearLayout.LayoutParams passRowLp =
            new LinearLayout.LayoutParams(-1, -2);
        passRowLp.setMargins(0, dp(10), 0, 0);
        secCard.addView(passRow, passRowLp);
        LinearLayout watchRow = row();
        watchRow.setPadding(dp(14), dp(12), dp(14), dp(12));
        watchRow.setBackground(glassSurfaceBg(22, false));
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
        LinearLayout.LayoutParams watchRowLp =
            new LinearLayout.LayoutParams(-1, -2);
        watchRowLp.setMargins(0, dp(10), 0, 0);
        secCard.addView(watchRow, watchRowLp);
        LinearLayout acctRow = row();
        acctRow.setPadding(dp(14), dp(12), dp(14), dp(12));
        acctRow.setBackground(glassSurfaceBg(22, false));
        acctRow.setMinimumHeight(dp(60));
        acctRow.addView(new IconView("contact", GOLD), new LinearLayout.LayoutParams(dp(26), dp(26)));
        LinearLayout acctText = new LinearLayout(this);
        acctText.setOrientation(LinearLayout.VERTICAL);
        acctText.setPadding(dp(14), 0, 0, 0);
        acctText.addView(text(I18n.t("accounts_title"), 15, INK, true));
        acctText.addView(text(I18n.t("accounts_sub"), 13, MUTED, false));
        acctRow.addView(acctText, new LinearLayout.LayoutParams(0, -2, 1f));
        acctRow.addView(text("›", 22, MUTED, false));
        acctRow.setContentDescription(I18n.t("accounts_title"));
        acctRow.setOnClickListener(v -> accountMenu());
        LinearLayout.LayoutParams acctRowLp =
            new LinearLayout.LayoutParams(-1, -2);
        acctRowLp.setMargins(0, dp(10), 0, 0);
        secCard.addView(acctRow, acctRowLp);
        LinearLayout langRow = row();
        langRow.setPadding(dp(14), dp(12), dp(14), dp(12));
        langRow.setBackground(glassSurfaceBg(22, false));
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
        LinearLayout.LayoutParams langRowLp =
            new LinearLayout.LayoutParams(-1, -2);
        langRowLp.setMargins(0, dp(10), 0, 0);
        secCard.addView(langRow, langRowLp);
        secCardBox = secCard;
        secCard.setVisibility(secCardOpen ? android.view.View.VISIBLE : android.view.View.GONE);
        root.addView(secCard);
        LinearLayout secEntry = row();
        secEntry.setPadding(dp(18), dp(14), dp(18), dp(14));
        secEntry.setBackground(glassSurfaceBg(26, false));
        secEntry.setMinimumHeight(dp(60));
        LinearLayout.LayoutParams secEntryLp =
            new LinearLayout.LayoutParams(-1, -2);
        secEntryLp.setMargins(0, dp(28), 0, dp(8));
        secEntry.setLayoutParams(secEntryLp);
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
        warn.setLineSpacing(0, 1.4f);
        warn.setPadding(dp(16), dp(14), dp(16), dp(14));
        warn.setBackground(glassSurfaceBg(22, true));
        root.addView(warn);

        // Toolbar Liquid Glass kayak air: penanda aktif kaca cair bisa
        // digeser/ditarik antar tab, mengalir dan meregang mengikuti
        // jari, menetap di tab tujuan. Ketuk biasa tetap jalan.
        frame = new android.widget.FrameLayout(this);
        frame.addView(scroll);
        navBar = new android.widget.FrameLayout(this);
        GradientDrawable navTint = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{Color.argb(132, 70, 76, 88), Color.argb(118, 18, 19, 24),
                      Color.argb(126, 58, 46, 24)});
        navTint.setCornerRadius(dp(32));
        GradientDrawable navSheen = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(104, 255, 255, 255), Color.argb(20, 255, 255, 255),
                      Color.argb(0, 255, 255, 255)});
        navSheen.setCornerRadius(dp(32));
        GradientDrawable navRim = new GradientDrawable();
        navRim.setColor(Color.TRANSPARENT);
        navRim.setCornerRadius(dp(32));
        navRim.setStroke(Math.max(2, dp(1)), Color.argb(245, 255, 255, 255));
        navBar.setBackground(new LayerDrawable(new android.graphics.drawable.Drawable[]{
            navTint, navSheen, navRim}));
        navBar.setElevation(dp(10));
        navBar.setPadding(dp(6), dp(6), dp(6), dp(6));
        // Penanda kaca cair di belakang ikon: gradasi emas tembus cahaya,
        // tepi cahaya putih, sudut sangat membulat seperti tetes air.
        navIndicator = new android.view.View(this);
        GradientDrawable drop = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(120, 255, 226, 140), Color.argb(72, 212, 175, 55),
                      Color.argb(46, 212, 175, 55)});
        drop.setCornerRadius(dp(21));
        drop.setStroke(1, Color.argb(150, 255, 240, 190));
        navIndicator.setBackground(drop);
        navIndicator.setElevation(dp(2));
        navBar.addView(navIndicator, new android.widget.FrameLayout.LayoutParams(dp(56), dp(52)));
        LinearLayout nav = row();
        String[][] navDef = {{"home", I18n.t("home")}, {"send", I18n.t("send")}, {"receive", I18n.t("receive")}, {"history", I18n.t("history")}};
        final Runnable[] navAction = new Runnable[4];
        for (int i = 0; i < 4; i++) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(0, dp(2), 0, dp(2));
            item.setMinimumHeight(dp(52));
            item.setContentDescription(navDef[i][1]);
            navIcons[i] = new IconView(navDef[i][0], i == 0 ? GOLD : MUTED);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(20), dp(20));
            iconLp.gravity = Gravity.CENTER_HORIZONTAL;
            item.addView(navIcons[i], iconLp);
            TextView nl = text(navDef[i][1], 11, i == 0 ? GOLD : MUTED, i == 0);
            nl.setGravity(Gravity.CENTER);
            nl.setSingleLine(true);
            nl.setPadding(0, dp(3), 0, 0);
            navLabels[i] = nl;
            item.addView(nl, new LinearLayout.LayoutParams(-1, -2));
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
            nav.addView(item, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        navBar.addView(nav, new android.widget.FrameLayout.LayoutParams(-1, -1));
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
                        navIndicator.setTranslationX(v.getPaddingLeft() + center - (tabW - dp(8)) / 2f);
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
            new android.widget.FrameLayout.LayoutParams(-1, dp(64), Gravity.BOTTOM);
        nlp.setMargins(dp(18), 0, dp(18), dp(12));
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
            // Saldo matang harus menutup jumlah + biaya jaringan.
            // Jumlah yang diterima penerima tetap amt utuh.
            final long fee = recommendedFeeLi;
            if (!Fee.canAfford(balance(), amt, fee)) {
                String msg = I18n.t("insufficient_balance_fee",
                    fmtCT(fee), fmtCT(amt + fee));
                if (immatureBalance() > 0)
                    msg += " " + I18n.t("insufficient_mature",
                        balanceHidden ? "****** CT" : fmtCT(immatureBalance()));
                setSendStatus(msg);
                return;
            }
            // Anti clipboard hijack: alamat hasil tempel yang masih sama
            // dengan isi formulir, tetapi papan klip sekarang berisi
            // alamat sah lain = salinan diganti aplikasi lain. Batalkan.
            if (pastedAddress != null && pastedAddress.equals(to)
                    && SendGuard.clipboardHijacked(pastedAddress, clipboardText())) {
                pastedAddress = null; addrSourceNote = "";
                dlg().setTitle(I18n.t("clipboard_changed_title"))
                    .setMessage(I18n.t("clipboard_changed_msg"))
                    .setPositiveButton(I18n.t("close"), null).show();
                return;
            }
            StringBuilder note = new StringBuilder();
            String cname = contactNameFor(to);
            if (cname != null) note.append(I18n.t("addr_source_contact", cname));
            else if (!addrSourceNote.isEmpty()) note.append(addrSourceNote);
            String similar = similarKnown(to);
            if (similar != null) {
                if (note.length() > 0) note.append("\n\n");
                note.append(I18n.t("addr_similar_warn", similar));
            }
            if (to.equals(address)) {
                if (note.length() > 0) note.append("\n\n");
                note.append(I18n.t("self_send_warn"));
            }
            if (priv == null || sessionPin == null) {
                setSendStatus(I18n.t("wait_wallet"));
                return;
            }
            // Konfirmasi rincian dulu, lalu verifikasi kata sandi
            // wallet sebelum transaksi ditandatangani/dikirim:
            // HP yang sedang terbuka tidak bisa dipakai orang lain
            // untuk mengirim. Batal di kata sandi = tidak terkirim.
            confirmSendDialog(to, amt, fee, note.toString(),
                () -> requirePassword(
                    I18n.t("send_password_title"),
                    I18n.t("send_password_msg", fmtPlainLi(amt),
                        fmtPlainLi(amt + fee)),
                    I18n.t("yes_send"),
                    () -> doSend(to, amt, fee, send)));
        });
        keyRow.setOnClickListener(v -> {
            if (priv == null) { statusView.setText(I18n.t("wait_wallet")); return; }
            requirePassword(() -> secureDlg().setTitle(I18n.t("copy_private_key_title"))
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
        choiceDialog(I18n.t("language"), I18n.t("language_msg"), items, w -> {
                String code = I18n.CODES[w];
                if (code.equals(I18n.getLang())) return;
                if (toView != null) draftTo = toView.getText().toString();
                if (amountView != null) draftAmount = amountView.getText().toString();
                prefs.edit().putString(I18n.PREF_KEY, code).apply();
                I18n.setLang(code);
                closeNewsReader();
                buildUi();
            });
    }
    String clipboardText() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                return t == null ? null : t.toString();
            }
        } catch (Exception ignored) {}
        return null;
    }
    // Nama kontak untuk alamat ini, atau null. Kontak dimuat ulang dari
    // prefs agar selalu mutakhir sesudah tambah/hapus kontak.
    String contactNameFor(String addr) {
        try {
            Contacts c = Contacts.parse(prefs.getString("contacts", null));
            for (Contacts.Entry e : c.all()) if (e.address.equals(addr)) return e.name;
        } catch (Exception ignored) {}
        return null;
    }
    // Alamat dikenal yang mirip berbahaya (awal+akhir sama, beda alamat)
    // dari kontak dan riwayat rantai: pola address poisoning.
    String similarKnown(String addr) {
        try {
            Contacts c = Contacts.parse(prefs.getString("contacts", null));
            for (Contacts.Entry e : c.all())
                if (SendGuard.looksSimilar(addr, e.address)) return e.name + " (" + shortAddr(e.address) + ")";
        } catch (Exception ignored) {}
        for (String[] b : blocks) {
            if (b.length < 5 || b[4] == null) continue;
            for (String tx : b[4].split(";", -1)) {
                String[] f = tx.split("[:>]", -1);
                if (f.length < 2) continue;
                for (String known : new String[]{f[0], f[1]})
                    if (Crypto.validAddress(known) && SendGuard.looksSimilar(addr, known))
                        return shortAddr(known);
            }
        }
        return null;
    }
    // Baris pemeriksaan langsung di bawah alamat: checksum, alamat
    // berkelompok 4-4, sumber, dan peringatan mirip/ke diri sendiri.
    void updateAddrCheck() {
        if (addrCheck == null || toView == null) return;
        String to = toView.getText().toString().trim();
        if (to.isEmpty()) { addrCheck.setText(""); return; }
        if (!Crypto.validAddress(to)) {
            addrCheck.setTextColor(Color.rgb(255, 150, 120));
            addrCheck.setText(I18n.t("addr_checksum_bad"));
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(I18n.t("addr_checksum_ok")).append("\n").append(SendGuard.grouped(to));
        String name = contactNameFor(to);
        if (name != null) sb.append("\n").append(I18n.t("addr_source_contact", name));
        else if (!addrSourceNote.isEmpty()) sb.append("\n").append(addrSourceNote);
        String similar = similarKnown(to);
        if (similar != null) sb.append("\n").append(I18n.t("addr_similar_warn", similar));
        if (to.equals(address)) sb.append("\n").append(I18n.t("self_send_warn"));
        addrCheck.setTextColor(similar != null ? Color.rgb(255, 150, 120) : MUTED);
        addrCheck.setText(sb.toString());
    }
    void doSend(String to, long amt, long fee, Button send) {
            send.setEnabled(false); setSendStatus(I18n.t("sending_node"));
            new Thread(() -> {
              try {
                boolean ok;
                long nonce = nextNonce();
                try (P2pClient peer = P2pClient.seed()) {
                    long myHeight = blocks.isEmpty() ? 0 : blocks.size() - 1;
                    String myTip = blocks.isEmpty() ? ZERO64 : blocks.get(blocks.size() - 1)[2];
                    peer.connect(myHeight, myTip);
                    // Periksa tier fee mempool sesaat sebelum kirim:
                    // node menolak tx di bawah tier saat itu. Bila
                    // tier naik di atas yang sudah dikonfirmasi
                    // pengguna, batalkan dan minta konfirmasi ulang
                    // dengan total terbaru; fee tidak pernah dinaikkan
                    // diam-diam di atas persetujuan pengguna.
                    java.util.List<Object> mempool = peer.getMempool();
                    mempoolSize = mempool.size();
                    recommendedFeeLi = Fee.recommendedFeeLi(mempoolSize);
                    if (recommendedFeeLi > fee) {
                        long newFee = recommendedFeeLi;
                        runOnUiThread(() -> {
                            send.setEnabled(true);
                            setSendStatus(I18n.t("fee_changed", fmtCT(newFee)));
                            updateFeeLine();
                        });
                        return;
                    }
                    // Tanda tangan atas tx_digest yang memuat fee
                    // (RFC6979 low-S, sama seperti sebelumnya).
                    byte[] digest = Fee.txDigest(address, to, amt, fee, nonce, pub);
                    String[] sig = Crypto.sign(priv, digest);
                    if (!Crypto.verify(pub, digest, sig[0], sig[1])) {
                        runOnUiThread(() -> {
                            send.setEnabled(true);
                            setSendStatus(I18n.t("tx_sign_failed"));
                        });
                        return;
                    }
                    String txid = Crypto.hex(digest);
                    String json = "{\"sender\":\"" + address
                        + "\",\"recipient\":\"" + to
                        + "\",\"amount\":" + amt + ",\"fee\":" + fee
                        + ",\"nonce\":" + nonce + ",\"pubkey\":\"" + pub
                        + "\",\"sig\":[\"" + sig[0] + "\",\"" + sig[1]
                        + "\"],\"txid\":\"" + txid + "\"}";
                    ok = peer.sendTx(json, txid);
                }
                if (ok) pendingNonce = Math.max(pendingNonce, nonce + 1);
                runOnUiThread(() -> { send.setEnabled(true); setSendStatus(ok ? I18n.t("tx_mempool") : I18n.t("tx_rejected")); refresh(); startAutoSync(); });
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
            runOnUiThread(() -> { statusView.setText(syncNoteKey.isEmpty() ? (online ? I18n.t("node_synced") : I18n.t("node_offline_local")) : I18n.t(syncNoteKey)); refresh(); startAutoSync(); });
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
            new int[]{Color.argb(44, 255, 255, 255), Color.argb(16, 255, 255, 255),
                      Color.argb(32, 255, 255, 255)});
        g.setCornerRadius(dp(20));
        g.setStroke(focused ? 2 : 1, focused ? Color.argb(230, 255, 226, 140)
                                             : Color.argb(135, 255, 255, 255));
        return g;
    }
    GradientDrawable goldBtnBg() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{Color.argb(236, 246, 218, 128), Color.argb(224, 212, 175, 55),
                      Color.argb(212, 176, 138, 32)});
        g.setCornerRadius(dp(28));
        g.setStroke(1, Color.argb(240, 255, 248, 220));
        return g;
    }
    AlertDialog authDialogRef;
    // Aksi aman saat tombol Batal dialog kata sandi ditekan. Diisi
    // pemanggil yang dialognya wajib (buka/buat/migrasi) agar batal
    // kembali tanpa mengubah data; dialog lain cukup tertutup.
    Runnable authOnCancel;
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
        card.setPadding(dp(24), dp(24), dp(24), dp(24));
        card.setBackground(glassDialogBg());
        card.setElevation(dp(12));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ct_logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setAdjustViewBounds(true);
        logo.setContentDescription("CTWallet");
        card.addView(logo, new LinearLayout.LayoutParams(dp(168), dp(103)));

        TextView brand = text("CTWallet", 14, GOLD, true);
        brand.setLetterSpacing(0.22f);
        brand.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams brandLp = new LinearLayout.LayoutParams(-1, -2);
        brandLp.setMargins(0, dp(14), 0, 0);
        card.addView(brand, brandLp);

        TextView head = text(title, 22, INK, true);
        head.setShadowLayer(dp(6), 0, dp(2), Color.argb(170, 0, 0, 0));
        head.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams headLp = new LinearLayout.LayoutParams(-1, -2);
        head.setLineSpacing(0, 1.2f);
        headLp.setMargins(0, dp(8), 0, dp(8));
        card.addView(head, headLp);

        TextView msg = text(message, 14, Color.rgb(224, 218, 204), false);
        msg.setShadowLayer(dp(5), 0, dp(1), Color.argb(170, 0, 0, 0));
        msg.setGravity(Gravity.CENTER);
        msg.setLineSpacing(0, 1.4f);
        LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(-1, -2);
        msgLp.setMargins(dp(8), 0, dp(8), 0);
        card.addView(msg, msgLp);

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
            TextView lab = text(labels[i], 12, MUTED, true);
            lab.setAllCaps(true);
            lab.setLetterSpacing(0.08f);
            lab.setGravity(Gravity.START);
            LinearLayout.LayoutParams labLp = new LinearLayout.LayoutParams(-1, -2);
            labLp.setMargins(0, dp(18), 0, dp(6));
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
        primary.setTextSize(15);
        primary.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        primary.setGravity(Gravity.CENTER);
        primary.setIncludeFontPadding(false);
        primary.setTextColor(Color.rgb(28, 22, 6));
        primary.setBackground(goldBtnBg());
        primary.setMinHeight(dp(54));
        primary.setStateListAnimator(null);
        primary.setElevation(dp(6));
        LinearLayout.LayoutParams primLp = new LinearLayout.LayoutParams(-1, -2);
        primLp.setMargins(0, dp(20), 0, 0);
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

        AlertDialog dialog = secureDlg().setView(scroll).setCancelable(cancelable).create();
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
        // Tombol Batal SELALU tampil jelas di semua dialog kata sandi,
        // termasuk yang tidak bisa ditutup lewat tombol kembali/ketuk
        // luar. Batal tidak pernah menjalankan aksi utama dan tidak
        // mengubah data; pemanggil wajib mengisi authOnCancel bila
        // perlu pesan/kembali yang aman.
        {
            Button cancel = new Button(this);
            cancel.setText(I18n.t("cancel"));
            cancel.setAllCaps(false);
            cancel.setTextSize(15);
            cancel.setGravity(Gravity.CENTER);
            cancel.setIncludeFontPadding(false);
            cancel.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            cancel.setTextColor(INK);
            GradientDrawable cancelBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.argb(48, 255, 255, 255), Color.argb(18, 255, 255, 255),
                          Color.argb(34, 255, 255, 255)});
            cancelBg.setCornerRadius(dp(28));
            cancelBg.setStroke(1, Color.argb(185, 255, 255, 255));
            cancel.setBackground(cancelBg);
            cancel.setMinHeight(dp(54));
            cancel.setStateListAnimator(null);
            cancel.setContentDescription(I18n.t("cancel"));
            final Runnable onCancel = authOnCancel;
            authOnCancel = null;
            cancel.setOnClickListener(v -> {
                dialog.dismiss();
                if (onCancel != null) onCancel.run();
                else statusView.setText(I18n.t("cancelled_no_change"));
            });
            LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(-1, -2);
            cancelLp.setMargins(0, dp(10), 0, 0);
            card.addView(cancel, cancelLp);
        }
        dialog.show();
        applyGlassWindow(dialog, 0.38f);
        if (dialog.getWindow() != null) {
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
        authOnCancel = () -> { statusView.setText(I18n.t("cancelled_still_locked")); finish(); };
        showAuthDialog(
            I18n.t("login_wallet"),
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
        authOnCancel = () -> { statusView.setText(I18n.t("cancelled_still_locked")); finish(); };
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
        authOnCancel = () -> { priv = null; sessionPin = null; recreate(); };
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
        choiceDialog(I18n.t("watch_address"),
            I18n.t("watch_menu_msg") + (all.isEmpty() ? I18n.t("watch_none_suffix") : ""),
            items, w -> {
                if (w == all.size()) { addWatchOnlyDialog(); return; }
                watchOnlyDetail(all.get(w));
            });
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
            if (h.fee > 0)
                sb.append(" · ").append(I18n.t("history_fee",
                    balanceHidden ? "****** CT" : fmtCT(h.fee)));
            if (!h.other.equals("COINBASE"))
                sb.append(I18n.t(h.incoming ? "from_addr" : "to_addr", shortAddr(h.other)));
        }
        choiceDialog(I18n.t("watch_mode_title", e.name), sb.toString(),
            new String[]{I18n.t("copy_address"), I18n.t("delete_watch")}, w -> {
                if (w == 0) copy("CT", e.address, I18n.t("watch_address_copied"));
                else {
                    watchOnly.remove(e.address); saveWatchOnly();
                    statusView.setText(I18n.t("watch_deleted", e.name));
                }
            });
    }
    long pausedAt = 0;
    @Override protected void onPause() {
        super.onPause();
        pausedAt = System.currentTimeMillis();
        stopAutoSync();  // tidak polling selagi aplikasi di belakang
    }
    @Override protected void onResume() {
        super.onResume();
        if (pausedAt > 0 && priv != null && System.currentTimeMillis() - pausedAt > 2 * 60 * 1000) {
            priv = null; sessionPin = null; recreate();  // auto-lock 2 menit
            return;
        }
        // Kembali ke depan: sinkron sekarang juga (blok yang masuk
        // selagi aplikasi di belakang langsung tampil), lalu
        // lanjutkan polling berkala. Tanpa relog.
        if (priv != null && address != null) {
            syncInBackground();
            startAutoSync();
        }
    }
    @Override protected void onDestroy() {
        stopAutoSync();
        super.onDestroy();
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
        choiceDialog(I18n.t("contacts_title"),
            all.isEmpty() ? I18n.t("no_contacts_msg") : null, items, w -> {
                if (w == all.size()) { addContactDialog(""); return; }
                Contacts.Entry e = all.get(w);
                choiceDialog(e.name, e.address,
                    new String[]{I18n.t("send_to_contact"), I18n.t("copy_address"), I18n.t("delete_contact")},
                        w2 -> {
                            if (w2 == 0) {
                                pastedAddress = null; addrSourceNote = I18n.t("addr_source_contact", e.name);
                                    toView.setText(e.address); updateAddrCheck();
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
                        });
            });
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
        choiceDialog(I18n.t("choose_contact"), null, items, w -> {
                pastedAddress = null; addrSourceNote = I18n.t("addr_source_contact", all.get(w).name);
                    toView.setText(all.get(w).address); updateAddrCheck();
                statusView.setText(I18n.t("address_inserted_name", all.get(w).name));
            });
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
    // Dialog pemuatan kaca: ditampilkan seketika saat Ganti Akun
    // diketuk, sebelum dekripsi frasa pemulihan yang memerlukan
    // waktu, agar pengguna langsung melihat tampilan menunggu
    // yang sama dengan dialog akun, bukan layar diam.
    AlertDialog showGlassLoadingDialog(String title, String message) {
        LinearLayout card = glassDialogCard(title);
        LinearLayout row = row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(16), dp(16), dp(16));
        row.setBackground(glassPanelBg(true));
        android.widget.ProgressBar spinner =
            new android.widget.ProgressBar(this);
        spinner.setIndeterminate(true);
        spinner.getIndeterminateDrawable().setColorFilter(
            GOLD, android.graphics.PorterDuff.Mode.SRC_IN);
        row.addView(spinner, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView msg = text(message, 15, INK, true);
        msg.setLineSpacing(0, 1.35f);
        LinearLayout.LayoutParams msgLp =
            new LinearLayout.LayoutParams(0, -2, 1f);
        msgLp.setMargins(dp(14), 0, 0, 0);
        row.addView(msg, msgLp);
        LinearLayout.LayoutParams rowLp =
            new LinearLayout.LayoutParams(-1, -2);
        rowLp.setMargins(0, dp(16), 0, 0);
        card.addView(row, rowLp);
        AlertDialog dialog = showGlassDialog(card);
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        return dialog;
    }
    void accountMenu() {
        if (priv == null || sessionPin == null) { statusView.setText(I18n.t("wait_wallet")); return; }
        if (prefs.getString("enc_seed", null) == null) {
            dlg().setTitle(I18n.t("multi_account"))
                .setMessage(I18n.t("multi_account_msg"))
                .setPositiveButton(I18n.t("go_seed_menu"), (d, w) -> seedMenu())
                .setNegativeButton(I18n.t("cancel"),
                    (d, w) -> statusView.setText(I18n.t("cancelled_no_change"))).show();
            return;
        }
        statusView.setText(I18n.t("loading_accounts"));
        final AlertDialog loading = showGlassLoadingDialog(
            I18n.t("choose_account"), I18n.t("loading_accounts"));
        new Thread(() -> {
            String seed = decryptText(sessionPin, prefs.getString("enc_seed", ""));
            if (seed == null) {
                runOnUiThread(() -> { loading.dismiss();
                    statusView.setText(I18n.t("seed_cannot_open")); });
                return;
            }
            String[] addrs = new String[accountCount];
            try {
                for (int i = 0; i < accountCount; i++)
                    addrs[i] = Crypto.addressOf(Crypto.pubHex(Bip39.derivePriv(seed, i)));
            } catch (Exception e) {
                runOnUiThread(() -> { loading.dismiss();
                    statusView.setText(I18n.t("seed_cannot_open")); });
                return;
            }
            runOnUiThread(() -> {
                loading.dismiss();
                boolean canAdd = accountCount < Bip39.MAX_ACCOUNTS;
                String[] items = new String[accountCount + (canAdd ? 1 : 0)];
                for (int i = 0; i < accountCount; i++)
                    items[i] = (i == accountIndex ? "✓ " : "") + I18n.t("account_n", i + 1)
                        + "  ·  " + shortAddr(addrs[i]) + "  ·  "
                        + (balanceHidden ? "****** CT" : fmtCT(balanceOf(addrs[i])));
                if (canAdd) items[accountCount] = I18n.t("new_account_item");
                statusView.setText("");
                choiceDialog(I18n.t("choose_account"),
                    I18n.t("choose_account_msg"), items, w -> {
                        if (canAdd && w == accountCount) {
                            accountCount++;
                            prefs.edit().putInt("acct_count", accountCount).apply();
                            switchAccount(accountCount - 1);
                        } else if (w != accountIndex) {
                            switchAccount(w);
                        }
                    });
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
        requirePassword(I18n.t("confirm_password_title"),
            I18n.t("confirm_password_msg"), I18n.t("unlock_btn"), onOk);
    }
    // Verifikasi kata sandi ulang untuk aksi sensitif, termasuk
    // mengirim CT. Dialognya layar aman (FLAG_SECURE), tombol
    // Batal selalu tampil dan tidak menjalankan aksi; salah 5
    // kali wallet terkunci seperti auto-lock.
    void requirePassword(String title, String message,
                         String primaryLabel, Runnable onOk) {
        if (sessionPin == null) { statusView.setText(I18n.t("wait_wallet")); return; }
        boolean pwMode = passwordMode();
        EditText input = secretInput(pwMode ? "••••••••" : "••••••", !pwMode);
        showAuthDialog(title, message,
            new String[]{I18n.t(pwMode ? "wallet_password" : "old_pin_hint")},
            new EditText[]{input},
            !pwMode, null, primaryLabel, true, null, () -> {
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
        // Menyalin hanya sesudah kata sandi ulang (requirePassword
        // sebelum layar ini), peringatan di atas, dan frasa benar-benar
        // ditampilkan. Dialog konfirmasi kedua menjelaskan risiko papan
        // klip; salinan memakai jalur sensitif yang sama seperti kunci
        // privat (tanda sensitif Android 13+, hapus otomatis 60 detik).
        Button copySeed = pill(I18n.t("copy_seed"), Color.rgb(34, 35, 40), GOLD);
        copySeed.setContentDescription(I18n.t("copy_seed"));
        copySeed.setEnabled(false);
        copySeed.setAlpha(0.45f);
        copySeed.setOnClickListener(v -> secureDlg()
            .setTitle(I18n.t("copy_seed_title"))
            .setMessage(I18n.t("copy_seed_msg"))
            .setPositiveButton(I18n.t("yes_copy"), (d, w) ->
                copySensitive(String.join(" ", words), I18n.t("seed_copied")))
            .setNegativeButton(I18n.t("cancel"), null).show());
        toggle.setOnClickListener(v -> {
            revealed[0] = !revealed[0];
            for (int i = 0; i < words.length; i++)
                wordViews[i].setText(revealed[0] ? words[i] : "••••••");
            toggle.setText(I18n.t(revealed[0] ? "hide_seed" : "reveal_seed"));
            copySeed.setEnabled(revealed[0]);
            copySeed.setAlpha(revealed[0] ? 1f : 0.45f);
        });
        box.addView(toggle, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(-1, -2);
        copyLp.setMargins(0, dp(4), 0, dp(8));
        box.addView(copySeed, copyLp);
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
    void showQr() { showQr(-1); }
    void showQr(long amountLi) {
        try {
            String uri = SendGuard.paymentUri(address, amountLi);
            if (uri == null) { statusView.setText(I18n.t("amount_invalid")); return; }
            BitMatrix matrix = new QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, 640, 640);
            Bitmap bmp = Bitmap.createBitmap(640, 640, Bitmap.Config.RGB_565);
            for (int x = 0; x < 640; x++) for (int y = 0; y < 640; y++)
                bmp.setPixel(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
            // QR terima dalam kartu kaca bening yang sama dengan
            // dialog lain. Panel QR sendiri tetap putih pekat dan
            // bertepi membulat agar tetap mudah dipindai kamera.
            LinearLayout card = glassDialogCard(I18n.t("receive_ct"));
            String msg = amountLi > 0
                ? I18n.t("receive_qr_amount_msg",
                    (amountLi / 1000) + "." + String.format("%03d", amountLi % 1000),
                    SendGuard.grouped(address))
                : I18n.t("receive_qr_msg", SendGuard.grouped(address));
            // Pisahkan kalimat pembuka dari alamat berkelompok agar
            // alamat tampil rapi di panel monospace tersendiri.
            String grouped = SendGuard.grouped(address);
            String intro = msg.replace(grouped, "").trim();
            TextView introView = text(intro, 14, Color.rgb(224, 218, 204), false);
            introView.setLineSpacing(0, 1.4f);
            LinearLayout.LayoutParams introLp =
                new LinearLayout.LayoutParams(-1, -2);
            introLp.setMargins(0, dp(8), 0, dp(16));
            card.addView(introView, introLp);

            android.widget.FrameLayout qrPanel =
                new android.widget.FrameLayout(this);
            qrPanel.setPadding(dp(16), dp(16), dp(16), dp(16));
            GradientDrawable qrBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.WHITE, Color.rgb(246, 242, 230)});
            qrBg.setCornerRadius(dp(26));
            qrBg.setStroke(1, Color.argb(220, 255, 240, 190));
            qrPanel.setBackground(qrBg);
            qrPanel.setElevation(dp(8));
            ImageView img = new ImageView(this);
            img.setImageBitmap(bmp);
            img.setContentDescription(I18n.t("qr_desc"));
            img.setAdjustViewBounds(true);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            qrPanel.addView(img, new android.widget.FrameLayout.LayoutParams(-1, -2));
            card.addView(qrPanel, new LinearLayout.LayoutParams(-1, -2));

            TextView addrLabel = text(I18n.t("receive_address_label"), 12, MUTED, true);
            addrLabel.setAllCaps(true);
            addrLabel.setLetterSpacing(0.08f);
            LinearLayout.LayoutParams addrLabLp =
                new LinearLayout.LayoutParams(-1, -2);
            addrLabLp.setMargins(0, dp(18), 0, dp(8));
            card.addView(addrLabel, addrLabLp);
            TextView addr = text(grouped, 15, INK, true);
            addr.setTypeface(android.graphics.Typeface.MONOSPACE);
            addr.setLineSpacing(0, 1.45f);
            addr.setPadding(dp(16), dp(14), dp(16), dp(14));
            addr.setBackground(glassPanelBg(false));
            card.addView(addr, new LinearLayout.LayoutParams(-1, -2));

            EditText amtIn = dialogInput(I18n.t("receive_amount_hint"));
            amtIn.setInputType(8194);
            if (amountLi > 0) amtIn.setText((amountLi / 1000) + "."
                + String.format("%03d", amountLi % 1000));
            LinearLayout.LayoutParams amtLp =
                new LinearLayout.LayoutParams(-1, -2);
            amtLp.setMargins(0, dp(14), 0, 0);
            card.addView(amtIn, amtLp);

            final AlertDialog[] ref = new AlertDialog[1];
            Button copyBtn = glassDialogButton(I18n.t("copy_address"), true);
            copyBtn.setOnClickListener(v -> {
                if (ref[0] != null) ref[0].dismiss();
                copy("CT", address, I18n.t("address_copied"));
            });
            LinearLayout.LayoutParams copyLp =
                new LinearLayout.LayoutParams(-1, -2);
            copyLp.setMargins(0, dp(18), 0, 0);
            card.addView(copyBtn, copyLp);
            Button makeBtn = glassDialogButton(I18n.t("receive_make_qr"), false);
            makeBtn.setOnClickListener(v -> {
                String t = amtIn.getText().toString().trim();
                if (ref[0] != null) ref[0].dismiss();
                if (t.isEmpty()) { showQr(-1); return; }
                long a = Amount.parseLi(t);
                if (a < 0) { statusView.setText(I18n.t("amount_invalid")); showQr(-1); }
                else showQr(a);
            });
            LinearLayout.LayoutParams makeLp =
                new LinearLayout.LayoutParams(-1, -2);
            makeLp.setMargins(0, dp(10), 0, 0);
            card.addView(makeBtn, makeLp);
            Button closeBtn = glassDialogButton(I18n.t("close"), false);
            closeBtn.setOnClickListener(v -> {
                if (ref[0] != null) ref[0].dismiss();
            });
            LinearLayout.LayoutParams closeLp =
                new LinearLayout.LayoutParams(-1, -2);
            closeLp.setMargins(0, dp(10), 0, 0);
            card.addView(closeBtn, closeLp);
            ref[0] = showGlassDialog(card);
            ref[0].setOnDismissListener(d -> {
                if (navIndex == 2) selectNav(0);
            });
        } catch (Exception e) { statusView.setText(I18n.t("qr_failed")); }
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 7 && res == RESULT_OK && data != null) {
            String text = data.getStringExtra("result");
            SendGuard.Request payReq = text == null ? null : SendGuard.parse(text);
            if (payReq != null) {
                pastedAddress = null;
                addrSourceNote = I18n.t("addr_source_scan");
                toView.setText(payReq.address);
                if (payReq.amountLi > 0 && amountView != null)
                    amountView.setText((payReq.amountLi / 1000) + "."
                        + String.format("%03d", payReq.amountLi % 1000));
                updateAddrCheck();
                if (sendCardBox != null) {
                    sendCardBox.setVisibility(android.view.View.VISIBLE);
                    if (mainScroll != null) mainScroll.post(() ->
                        mainScroll.smoothScrollTo(0, sendCardBox.getTop()));
                }
                selectNav(1);
                setSendStatus(I18n.t(payReq.amountLi > 0 ? "qr_amount_inserted" : "qr_inserted"));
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
