// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;
import java.util.*;

// Mode watch-only: pantau alamat CT orang lain (saldo + riwayat) tanpa
// private key-nya, jadi TIDAK bisa kirim dari alamat itu. Berguna buat
// mantau alamat miner atau alamat publik tanpa risiko. Data yang disimpan
// cuma nama + alamat publik, polos di SharedPreferences seperti kontak.
// Kelas murni tanpa Android supaya bisa dites di JVM.
public class WatchOnly {
    public static final int MAX_WATCH = 50;
    public static final int MAX_NAME = 40;

    public static class Entry {
        public final String name, address;
        Entry(String n, String a) { name = n; address = a; }
    }

    // Satu baris riwayat alamat yang dipantau.
    public static class History {
        public final String title;      // Reward blok / Kirim / Terima
        public final String other;      // alamat lawan (atau COINBASE)
        public final long amount;       // li, selalu positif
        public final long fee;          // li; 0 untuk coinbase
        public final int block;
        public final boolean incoming;
        History(String t, String o, long a, long fee, int b, boolean in) {
            title = t; other = o; amount = a; this.fee = fee;
            block = b; incoming = in;
        }
    }

    final List<Entry> list = new ArrayList<>();

    public List<Entry> all() { return Collections.unmodifiableList(list); }
    public int size() { return list.size(); }

    // null bila berhasil, pesan kesalahan bila ditolak. Alamat sendiri
    // ditolak: itu akun wallet, bukan watch-only, biar tidak bingung
    // mana yang bisa kirim dan mana yang cuma dipantau.
    public String add(String name, String address, String ownAddress) {
        String n = Contacts.cleanName(name);
        if (n == null) return I18n.t("watch_name_required", MAX_NAME);
        String a = address == null ? "" : address.trim();
        if (!Crypto.validAddress(a)) return I18n.t("ct_address_invalid");
        if (ownAddress != null && ownAddress.equals(a))
            return I18n.t("watch_own_address");
        for (Entry e : list) {
            if (e.address.equals(a)) return I18n.t("watch_already", e.name);
            if (e.name.equalsIgnoreCase(n)) return I18n.t("watch_name_taken", n);
        }
        if (list.size() >= MAX_WATCH) return I18n.t("watch_full", MAX_WATCH);
        list.add(new Entry(n, a));
        Collections.sort(list, (x, y) -> x.name.compareToIgnoreCase(y.name));
        return null;
    }

    public boolean remove(String address) {
        for (int i = 0; i < list.size(); i++)
            if (list.get(i).address.equals(address)) { list.remove(i); return true; }
        return false;
    }

    public Entry byAddress(String address) {
        if (address == null) return null;
        for (Entry e : list) if (e.address.equals(address.trim())) return e;
        return null;
    }

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        for (Entry e : list) sb.append(e.name).append('\t').append(e.address).append('\n');
        return sb.toString();
    }

    // Baris rusak dilewati diam-diam, sama seperti kontak.
    public static WatchOnly parse(String stored) {
        WatchOnly w = new WatchOnly();
        if (stored == null) return w;
        // Sama seperti Contacts.parse: jalan di onCreate, jadi batasi
        // baris yang dipindai agar data korup raksasa tidak menggantung
        // pembukaan aplikasi. Data sah maks MAX_WATCH baris pendek.
        int scanned = 0, start = 0;
        while (start <= stored.length() && scanned < MAX_WATCH * 4) {
            int nl = stored.indexOf('\n', start);
            String line = nl < 0 ? stored.substring(start)
                                 : stored.substring(start, nl);
            scanned++;
            if (line.length() > 512) { if (nl < 0) break; start = nl + 1; continue; }
            String[] f = line.split("\t", -1);
            if (f.length == 2) w.add(f[0], f[1], null);
            if (nl < 0) break;
            start = nl + 1;
        }
        return w;
    }

    // String.split("[:>]") mengompilasi regex tiap tx; pola ini dipakai
    // berulang saat memindai seluruh rantai buat riwayat/saldo pantauan.
    private static final java.util.regex.Pattern TX_FIELDS =
        java.util.regex.Pattern.compile("[:>]");

    // Riwayat alamat dari daftar tx tiap blok (format internal wallet:
    // "pengirim>penerima:jumlah:fee:nonce:sig:pubkey", kolom fee
    // coinbase kosong, tx dipisah ";"). Urut terbaru dulu. Fee tx
    // keluar adalah biaya yang dibayar alamat ini; fee tx masuk
    // ditampilkan sebagai info (dibayar pengirim). Murni hitung dari
    // rantai yang sudah tervalidasi, tidak butuh kunci apa pun.
    public static List<History> history(String address, List<String> blockTxs) {
        List<History> out = new ArrayList<>();
        if (address == null || blockTxs == null) return out;
        for (int i = blockTxs.size() - 1; i >= 0; i--) {
            String txs = blockTxs.get(i);
            if (txs == null || txs.isEmpty()) continue;
            for (String tx : txs.split(";")) {
                String[] f = TX_FIELDS.split(tx, -1);
                if (f.length != 7) continue;
                boolean coinbase = f[0].equals("COINBASE") && f[1].equals(address);
                boolean sent = !coinbase && f[0].equals(address);
                boolean received = !coinbase && !sent && f[1].equals(address);
                if (!coinbase && !sent && !received) continue;
                long amt, fee;
                try {
                    amt = Long.parseLong(f[2]);
                    fee = ChainRules.feeOf(f);
                } catch (Exception e) { continue; }
                if (coinbase)
                    out.add(new History(I18n.t("block_reward"), "COINBASE", amt, 0, i, true));
                else if (sent)
                    out.add(new History(I18n.t("send"), f[1], amt, fee, i, false));
                else
                    out.add(new History(I18n.t("receive"), f[0], amt, fee, i, true));
            }
        }
        return out;
    }

    // Saldo total alamat dari rantai (li): pengirim didebit
    // amount + fee, penerima dikredit amount, coinbase dikredit
    // penuh. Saldo matang dihitung pemanggil dengan aturan coinbase
    // maturity yang sama seperti akun sendiri.
    public static long totalBalance(String address, List<String> blockTxs) {
        long bal = 0;
        if (address == null || blockTxs == null) return 0;
        for (String txs : blockTxs) {
            if (txs == null || txs.isEmpty()) continue;
            for (String tx : txs.split(";")) {
                String[] f = TX_FIELDS.split(tx, -1);
                if (f.length != 7) continue;
                if (!f[0].equals(address) && !f[1].equals(address)) continue;
                long amt, fee;
                try {
                    amt = Long.parseLong(f[2]);
                    fee = ChainRules.feeOf(f);
                } catch (Exception e) { continue; }
                if (f[0].equals(address)) bal -= amt + fee;
                if (f[1].equals(address)) bal += amt;
            }
        }
        return bal;
    }
}
