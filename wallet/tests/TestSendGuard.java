// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

import com.chinesetahil.wallet.SendGuard;

public class TestSendGuard {
    static int passed = 0;
    static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("GAGAL: " + name);
        passed++;
    }
    public static void main(String[] args) {
        String a = "CT2Qew9628up4XwNAGWsP66GfaBhicW973g"; // alamat uji kunci 1
        check(SendGuard.parse(a) != null && SendGuard.parse(a).amountLi == -1, "alamat polos");
        check(SendGuard.parse("chinesetahil:" + a).amountLi == -1, "uri tanpa jumlah");
        check(SendGuard.parse("chinesetahil:" + a + "?amount=1,5").amountLi == 1500, "uri jumlah koma");
        check(SendGuard.parse("chinesetahil:" + a + "?amount=1.500").amountLi == 1500, "uri jumlah titik");
        check(SendGuard.parse("bitcoin:" + a) == null, "skema lain ditolak");
        check(SendGuard.parse("chinesetahil:" + a + "?amount=1&to=" + a) == null, "param kedua ditolak");
        check(SendGuard.parse("chinesetahil:" + a + "?amount=1?amount=2") == null, "param dobel ditolak");
        check(SendGuard.parse("chinesetahil:" + a + "#x") == null, "fragmen ditolak");
        check(SendGuard.parse("chinesetahil:" + a + "?amount=%31") == null, "persen ditolak");
        check(SendGuard.parse("chinesetahil:" + a + "?amount=0") == null, "jumlah nol ditolak");
        check(SendGuard.parse("chinesetahil:" + a + "?amount=-5") == null, "jumlah negatif ditolak");
        check(SendGuard.parse("chinesetahil:" + a + "?amount=1.500.000") == null, "pemisah ribuan ditolak");
        check(SendGuard.parse(a.substring(0, a.length() - 1) + "h") == null, "checksum salah ditolak");
        check(SendGuard.parse("halo " + a) == null, "teks bebas ditolak");
        check(SendGuard.parse("") == null && SendGuard.parse(null) == null, "kosong ditolak");
        check(("chinesetahil:" + a + "?amount=1.500").equals(SendGuard.paymentUri(a, 1500)), "uri terima");
        check(SendGuard.paymentUri(a, 0) == null, "uri jumlah nol ditolak");
        check("CT2Q ew96".equals(SendGuard.grouped(a).substring(0, 9)), "kelompok 4-4");
        String poison = a.substring(0, 6) + "11111111111111111111" + a.substring(a.length() - 4);
        check(SendGuard.looksSimilar(a, poison), "mirip awal-akhir terdeteksi");
        check(!SendGuard.looksSimilar(a, a), "alamat sama bukan mirip");
        check(SendGuard.clipboardHijacked(a, "chinesetahil:CTLoDDFaA7ynCsR28K4XgTRQVnkPUxcmzQ6"), "clipboard diganti terdeteksi");
        check(!SendGuard.clipboardHijacked(a, a), "clipboard sama aman");
        check(!SendGuard.clipboardHijacked(a, "teks biasa"), "clipboard bukan alamat aman");
        System.out.println("TestSendGuard OK: " + passed + " pemeriksaan");
    }
}
