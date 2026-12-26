// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;
import java.math.BigInteger;
import java.util.*;

public class TestPasswordWatch {
    static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    public static void main(String[] a) {
        String pin = "123456";
        String password = "kuda baterai stapel benar 2026";
        String privHex = String.format("%064x", BigInteger.valueOf(42));
        String seed = Bip39.fromEntropy(new byte[16]);

        // Kebijakan password panjang
        check(Vault.passwordError("pendek", "pendek") != null, "password pendek harus ditolak");
        check(Vault.passwordError("12345678", "12345678") != null, "password cuma angka harus ditolak");
        check(Vault.passwordError("        ", "        ") != null, "password spasi harus ditolak");
        check(Vault.passwordError(password, "beda konfirmasi") != null, "konfirmasi beda harus ditolak");
        check(Vault.passwordError(password, password) == null, "password frasa harus diterima");
        check(Vault.isPin(pin) && !Vault.isPin(password), "isPin");
        System.out.println("kekuatan password contoh: " + Vault.strengthLabel(password));

        // Wallet lama: enc_priv + enc_seed terenkripsi PIN 6 angka (v2)
        String encPrivPin = Vault.encrypt(pin, privHex);
        String encSeedPin = Vault.encrypt(pin, seed);
        check(encPrivPin.startsWith("v2:"), "format v2");
        check(privHex.equals(Vault.decrypt(pin, encPrivPin)), "PIN lama membuka data lama");
        check(Vault.decrypt("654321", encPrivPin) == null, "PIN salah ditolak");
        check(Vault.decrypt(password, encPrivPin) == null, "password belum berlaku sebelum migrasi");

        // Migrasi sekali: PIN -> password panjang, terverifikasi di Vault
        String encPrivPw = Vault.reencrypt(pin, password, encPrivPin);
        String encSeedPw = Vault.reencrypt(pin, password, encSeedPin);
        check(encPrivPw != null && encSeedPw != null, "migrasi harus berhasil");
        check(privHex.equals(Vault.decrypt(password, encPrivPw)), "password membuka private key hasil migrasi");
        check(seed.equals(Vault.decrypt(password, encSeedPw)), "password membuka seed hasil migrasi");
        // Sesudah migrasi PIN 6 angka tidak dipakai lagi
        check(Vault.decrypt(pin, encPrivPw) == null, "PIN lama tidak boleh membuka sesudah migrasi");
        check(Vault.decrypt(pin, encSeedPw) == null, "PIN lama tidak boleh membuka seed sesudah migrasi");
        // Migrasi dengan PIN salah gagal dan tidak menghasilkan data baru
        check(Vault.reencrypt("000000", password, encPrivPin) == null, "migrasi PIN salah harus gagal");

        // Format lama 4 bagian (fallback HP lama) tetap bisa dibuka,
        // dan bisa dimigrasi ke password format v2
        String legacy = Vault.encryptFallback(pin, privHex);
        check(!legacy.startsWith("v2:"), "format lama");
        check(privHex.equals(Vault.decrypt(pin, legacy)), "format lama tetap terbaca");
        String legacyMigrated = Vault.reencrypt(pin, password, legacy);
        check(legacyMigrated != null && legacyMigrated.startsWith("v2:"), "migrasi format lama ke v2");
        check(privHex.equals(Vault.decrypt(password, legacyMigrated)), "hasil migrasi format lama terbaca password");
        check(Vault.decrypt(pin, legacyMigrated) == null, "PIN tidak berlaku sesudah migrasi format lama");

        // Data diubah orang (tamper) ditolak MAC
        String tampered = encPrivPw.substring(0, encPrivPw.length() - 2) + "AA";
        check(Vault.decrypt(password, tampered) == null, "data tamper harus ditolak");
        check(Vault.decrypt(password, "bukan format") == null, "format rusak ditolak");
        check(Vault.decrypt(password, null) == null, "null ditolak");

        // Ganti password lagi (password -> password baru)
        String password2 = "tahil perak naik gunung 99!";
        String encPrivPw2 = Vault.reencrypt(password, password2, encPrivPw);
        check(privHex.equals(Vault.decrypt(password2, encPrivPw2)), "password baru membuka");
        check(Vault.decrypt(password, encPrivPw2) == null, "password lama tidak berlaku");

        // ---------- Watch-only ----------
        String own = Crypto.addressOf(Crypto.pubHex(Bip39.derivePriv(seed, 0)));
        String other = Crypto.addressOf(Crypto.pubHex(Bip39.derivePriv(seed, 1)));
        String third = Crypto.addressOf(Crypto.pubHex(Bip39.derivePriv(seed, 2)));
        WatchOnly w = new WatchOnly();
        check(w.add("Miner teman", other, own) == null, "tambah watch-only");
        check(w.add("Alamat sendiri", own, own) != null, "alamat sendiri bukan watch-only");
        check(w.add("Dobel", other, own) != null, "alamat dobel ditolak");
        check(w.add("miner teman", third, own) != null, "nama dobel ditolak");
        check(w.add("Rusak", "CTbukanalamat", own) != null, "alamat rusak ditolak");
        check(w.add("", third, own) != null, "nama kosong ditolak");
        check(w.add("Toko", third, own) == null, "tambah watch-only kedua");
        check(w.size() == 2 && w.all().get(0).name.equals("Miner teman"), "urut abjad");
        WatchOnly back = WatchOnly.parse(w.serialize());
        check(back.size() == 2 && back.byAddress(other) != null, "serialize-parse utuh");
        check(WatchOnly.parse("rusak\nNama\tCTrusak\n").size() == 0, "data korup dilewati");
        check(back.remove(other) && back.size() == 1, "hapus pantauan");

        // Saldo + riwayat dari rantai, tanpa kunci apa pun
        List<String> chain = Arrays.asList(
            "COINBASE>" + other + ":50000::0::",
            "COINBASE>" + own + ":50000::1::;" + other + ">" + third + ":12345:5:0:sig:pub",
            "COINBASE>" + own + ":50000::2::;" + third + ">" + other + ":2000:2:0:sig:pub");
        // Pengirim didebit amount+fee, penerima menerima amount utuh.
        check(WatchOnly.totalBalance(other, chain) == 50000 - 12345 - 5 + 2000,
            "saldo watch-only: " + WatchOnly.totalBalance(other, chain));
        check(WatchOnly.totalBalance(third, chain) == 12345 - 2000 - 2, "saldo pihak ketiga");
        List<WatchOnly.History> hist = WatchOnly.history(other, chain);
        check(hist.size() == 3, "riwayat watch-only: " + hist.size());
        check(hist.get(0).title.equals("Terima") && hist.get(0).amount == 2000
            && hist.get(0).fee == 2
            && hist.get(0).block == 2 && hist.get(0).incoming, "riwayat terbaru dulu");
        check(hist.get(1).title.equals("Kirim") && !hist.get(1).incoming
            && hist.get(1).fee == 5
            && hist.get(1).other.equals(third), "riwayat kirim");
        check(hist.get(2).title.equals("Reward blok") && hist.get(2).amount == 50000,
            "riwayat reward");
        check(WatchOnly.history(own, chain).size() == 2, "riwayat alamat lain terpisah");

        System.out.println("PASSWORD+WATCHONLY OK");
    }
}
