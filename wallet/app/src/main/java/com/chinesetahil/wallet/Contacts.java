// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;
import java.util.*;

// Buku alamat kontak: nama + alamat CT publik. Ini data publik (bukan
// rahasia), jadi disimpan polos di SharedPreferences sebagai baris
// "nama\talamat". Kelas murni tanpa Android supaya bisa dites di JVM.
public class Contacts {
    public static final int MAX_CONTACTS = 100;
    public static final int MAX_NAME = 40;

    public static class Entry {
        public final String name, address;
        Entry(String n, String a) { name = n; address = a; }
    }

    final List<Entry> list = new ArrayList<>();

    public List<Entry> all() { return Collections.unmodifiableList(list); }
    public int size() { return list.size(); }

    private static final java.util.regex.Pattern TAB_NL =
        java.util.regex.Pattern.compile("[\\t\\n\\r]+");
    private static final java.util.regex.Pattern WHITESPACE =
        java.util.regex.Pattern.compile("\\s+");

    static String cleanName(String name) {
        if (name == null) return null;
        String n = WHITESPACE.matcher(TAB_NL.matcher(name).replaceAll(" "))
            .replaceAll(" ").trim();
        if (n.isEmpty() || n.length() > MAX_NAME) return null;
        return n;
    }

    // null bila berhasil, pesan kesalahan bila ditolak.
    public String add(String name, String address) {
        String n = cleanName(name);
        if (n == null) return "Masukkan nama kontak, maksimal " + MAX_NAME + " karakter.";
        String a = address == null ? "" : address.trim();
        if (!Crypto.validAddress(a)) return "Alamat CT kontak tidak valid.";
        for (Entry e : list) {
            if (e.address.equals(a)) return "Alamat ini sudah ada di kontak sebagai " + e.name + ".";
            if (e.name.equalsIgnoreCase(n)) return "Nama kontak " + n + " sudah dipakai.";
        }
        if (list.size() >= MAX_CONTACTS) return "Kontak sudah penuh (" + MAX_CONTACTS + ").";
        list.add(new Entry(n, a));
        sort();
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

    void sort() {
        Collections.sort(list, (a, b) -> a.name.compareToIgnoreCase(b.name));
    }

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        for (Entry e : list) sb.append(e.name).append('\t').append(e.address).append('\n');
        return sb.toString();
    }

    // Baris rusak/alamat tidak valid dilewati diam-diam: data kontak yang
    // korup tidak boleh membuat wallet gagal dibuka.
    public static Contacts parse(String stored) {
        Contacts c = new Contacts();
        if (stored == null) return c;
        // parse() jalan di onCreate (UI thread). Data sah paling besar
        // MAX_CONTACTS baris pendek; batasi baris yang dipindai supaya
        // prefs korup/disisipi data raksasa tidak menggantung pembukaan
        // aplikasi. Baris rusak di awal tetap diberi ruang dilewati.
        int scanned = 0, start = 0;
        while (start <= stored.length() && scanned < MAX_CONTACTS * 4) {
            int nl = stored.indexOf('\n', start);
            String line = nl < 0 ? stored.substring(start)
                                 : stored.substring(start, nl);
            scanned++;
            String[] f = line.split("\t", -1);
            if (f.length == 2) c.add(f[0], f[1]);
            if (nl < 0) break;
            start = nl + 1;
        }
        return c;
    }
}
