// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

/**
 * Parser jumlah kirim yang tidak bergantung bahasa antarmuka.
 *
 * Indonesia memakai koma desimal, Inggris/Mandarin memakai titik
 * desimal. Supaya jumlah yang terkirim tidak pernah berubah hanya
 * karena bahasa diganti, keduanya diterima dengan arti yang sama
 * persis di semua bahasa: "1,5" dan "1.5" sama-sama 1500 li, dan
 * "1,500"/"1.500" sama-sama 1500 li (tiga angka desimal = ketelitian
 * li). Jumlah ini selalu jumlah yang diterima penerima secara
 * utuh; biaya jaringan (fee, lihat Fee) ditambahkan di atasnya
 * dan tidak pernah dipotong dari jumlah ini. Pemisah ribuan tidak
 * diterima sama sekali ("1.500.000",
 * "1,500,000", campuran "1.500,25" ditolak), karena di situlah arti
 * bisa melompat 1000x antar bahasa. Negatif, nol, eksponen, tanda
 * plus, spasi di tengah, lebih dari 3 angka desimal, dan jumlah di
 * atas suplai maksimum 1.000.000 CT juga ditolak.
 */
public final class Amount {
    /** Suplai maksimum: 1.000.000 CT = 1.000.000.000 li. */
    public static final long MAX_LI = 1000000000L;

    private Amount() {}

    /** Jumlah dalam li, atau -1 bila masukan tidak valid. */
    public static long parseLi(String text) {
        if (text == null) return -1;
        String s = text.trim();
        if (s.isEmpty() || s.length() > 16) return -1;
        int sep = -1;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') continue;
            if ((c == '.' || c == ',') && sep < 0) { sep = i; continue; }
            return -1;  // negatif, plus, eksponen, spasi, pemisah kedua
        }
        String whole = sep < 0 ? s : s.substring(0, sep);
        String frac = sep < 0 ? "" : s.substring(sep + 1);
        if (whole.isEmpty() && frac.isEmpty()) return -1;
        if (frac.length() > 3) return -1;
        if (whole.length() > 7) return -1;  // > 9.999.999 CT pasti overflow suplai
        long w = whole.isEmpty() ? 0 : Long.parseLong(whole);
        long f = frac.isEmpty() ? 0 : Long.parseLong((frac + "000").substring(0, 3));
        long li = w * 1000 + f;
        if (li <= 0 || li > MAX_LI) return -1;  // nol dan overflow ditolak
        return li;
    }
}
