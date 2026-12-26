// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

/**
 * Penjaga formulir kirim: parser permintaan pembayaran QR/tempel yang
 * ketat dan deteksi alamat mirip (address poisoning) serta perubahan
 * papan klip (clipboard hijack). Kelas murni tanpa Android supaya
 * bisa dites di JVM.
 *
 * Format yang diterima, tidak lebih:
 *   CT...                                   alamat polos
 *   chinesetahil:CT...                      URI tanpa jumlah
 *   chinesetahil:CT...?amount=1.5           URI dengan jumlah (CT)
 * Jumlah pada URI adalah jumlah yang diterima penerima secara
 * utuh. Biaya jaringan tidak termasuk di dalamnya: wallet
 * menambahkan fee di atas jumlah itu dan menampilkannya pada
 * formulir serta konfirmasi kirim, tidak pernah mengurangi
 * jumlah penerima diam-diam.
 * Jumlah memakai parser Amount yang sama dengan ketikan manual
 * (koma/titik desimal sama, pemisah ribuan ditolak). Parameter lain,
 * parameter dobel, fragmen (#), persen-encoding, spasi di tengah,
 * dan skema lain ditolak seluruhnya: QR/tempel jahat tidak boleh
 * menyelundupkan tujuan atau jumlah kedua yang tidak terlihat.
 */
public final class SendGuard {
    private SendGuard() {}

    public static final class Request {
        public final String address;
        /** Jumlah diterima penerima (li), atau -1 bila tidak disebut. Fee ditambah di atasnya. */
        public final long amountLi;
        Request(String address, long amountLi) {
            this.address = address;
            this.amountLi = amountLi;
        }
    }

    /** Hasil parse, atau null bila teks bukan permintaan CT yang sah. */
    public static Request parse(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.isEmpty() || s.length() > 128) return null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= ' ' || c == '%' || c == '#' || c == '"' || c == '<' || c == '>')
                return null;
        }
        String rest = s;
        if (rest.startsWith("chinesetahil:")) rest = rest.substring("chinesetahil:".length());
        else if (rest.contains(":")) return null;  // skema lain ditolak
        String address = rest;
        long amountLi = -1;
        int q = rest.indexOf('?');
        if (q >= 0) {
            address = rest.substring(0, q);
            String query = rest.substring(q + 1);
            if (!query.startsWith("amount=") || query.indexOf('&') >= 0
                    || query.indexOf('?', 1) >= 0)
                return null;
            amountLi = Amount.parseLi(query.substring("amount=".length()));
            if (amountLi < 0) return null;
        }
        if (!Crypto.validAddress(address)) return null;
        return new Request(address, amountLi);
    }

    /** URI permintaan pembayaran untuk QR terima; jumlah -1 = tanpa jumlah. */
    public static String paymentUri(String address, long amountLi) {
        if (!Crypto.validAddress(address)) return null;
        if (amountLi < 0) return "chinesetahil:" + address;
        if (amountLi == 0 || amountLi > Amount.MAX_LI) return null;
        return "chinesetahil:" + address + "?amount="
            + (amountLi / 1000) + "." + String.format("%03d", amountLi % 1000);
    }

    /** Alamat dikelompokkan 4-4 agar mudah diperiksa mata per kelompok. */
    public static String grouped(String address) {
        if (address == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < address.length(); i++) {
            if (i > 0 && i % 4 == 0) out.append(' ');
            out.append(address.charAt(i));
        }
        return out.toString();
    }

    /**
     * Mirip berbahaya: awal (6) dan akhir (4) sama tetapi alamatnya
     * berbeda. Pola penipuan address poisoning meniru persis bagian
     * yang biasa diperiksa orang (awal…akhir) dari riwayat/kontak.
     */
    public static boolean looksSimilar(String a, String b) {
        if (a == null || b == null || a.equals(b)) return false;
        if (a.length() < 12 || b.length() < 12) return false;
        return a.substring(0, 6).equals(b.substring(0, 6))
            && a.substring(a.length() - 4).equals(b.substring(b.length() - 4));
    }

    /**
     * Papan klip berubah sejak alamat ditempel: isi sekarang adalah
     * alamat CT sah yang berbeda dari yang ditempel. Itu tanda khas
     * aplikasi jahat mengganti alamat salinan di latar belakang.
     */
    public static boolean clipboardHijacked(String pastedAddress, String clipboardNow) {
        if (pastedAddress == null || clipboardNow == null) return false;
        Request now = parse(clipboardNow);
        return now != null && !now.address.equals(pastedAddress);
    }
}
