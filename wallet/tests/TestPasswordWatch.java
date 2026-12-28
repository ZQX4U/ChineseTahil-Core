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

        // Enkripsi baru selalu v3 AES-GCM AEAD
        String encPrivPin = Vault.encrypt(pin, privHex);
        String encSeedPin = Vault.encrypt(pin, seed);
        check(encPrivPin.startsWith("v3:210000:"), "format v3 GCM");
        check(encPrivPin.split(":").length == 5, "v3 lima bagian");
        // Fixture vault v2 lama (AES/CBC + HMAC, salt/IV deterministik,
        // kata sandi "kata sandi fixture lama") wajib tetap terbuka agar
        // wallet pengguna lama tidak terkunci sesudah migrasi GCM.
        String v2Fixture = "v2:210000:AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=:"
            + "AAECAwQFBgcICQoLDA0ODw==:"
            + "00pKU0x0VqOzsy+XhzgBo7Qko+5viDF/d08HCBah539fDJb+4KsMr2ExIkyJzblGl5921X42LC849LrOgDCesxcuNbah5UXhoe0eRD8BFzAXrqDKP7HD23Fl8JEe+99Q:"
            + "8p9hk/hOODT3pYRIBDRe//m2xEL4aJdCAunTC47oYik=";
        check(seed.equals(Vault.decrypt("kata sandi fixture lama", v2Fixture)),
            "vault v2 lama tetap terbuka");
        // Fixture v3 deterministik yang sama dipakai tes iPhone:
        // membuktikan format GCM Android/iPhone saling membuka.
        String v3Fixture = "v3:210000:AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=:"
            + "ICEiIyQlJicoKSor:"
            + "vRxOi5aKnXhhdMmu5+XYZi08fcaXPoijxmnzKJTSGHxxiBtkoKk5BKK/yci5UnwMHUwo7ztZkWx/ZgNp9FwyUqD/qDMyuQNuNlWbQSxtY1UzSvi+TBQUJgZIyGBKrr7FlA8o3L/98sNLZZBz5w==";
        check(seed.equals(Vault.decrypt("kata sandi fixture v3", v3Fixture)),
            "fixture v3 lintas platform terbuka");
        check(Vault.decrypt("kata sandi fixture salah", v2Fixture) == null,
            "vault v2 kata sandi salah ditolak");
        String v2Migrated = Vault.reencrypt("kata sandi fixture lama", password, v2Fixture);
        check(v2Migrated != null && v2Migrated.startsWith("v3:")
            && seed.equals(Vault.decrypt(password, v2Migrated)),
            "migrasi v2 ke v3 GCM");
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
        // dan bisa dimigrasi ke password format v3
        String legacy = Vault.encryptFallback(pin, privHex);
        check(!legacy.startsWith("v2:"), "format lama");
        check(privHex.equals(Vault.decrypt(pin, legacy)), "format lama tetap terbaca");
        String legacyMigrated = Vault.reencrypt(pin, password, legacy);
        check(legacyMigrated != null && legacyMigrated.startsWith("v3:"), "migrasi format lama ke v3");
        check(privHex.equals(Vault.decrypt(password, legacyMigrated)), "hasil migrasi format lama terbaca password");
        check(Vault.decrypt(pin, legacyMigrated) == null, "PIN tidak berlaku sesudah migrasi format lama");

        // Data diubah orang (tamper) ditolak tag GCM: ubah ciphertext
        // dan ubah tag (byte terakhir) dua-duanya wajib gagal.
        String[] gp = encPrivPw.split(":");
        char[] ctChars = gp[4].toCharArray();
        ctChars[0] = ctChars[0] == 'A' ? 'B' : 'A';
        String tamperedCt = String.join(":", gp[0], gp[1], gp[2], gp[3], new String(ctChars));
        check(Vault.decrypt(password, tamperedCt) == null, "ciphertext GCM dirusak ditolak");
        String tampered = encPrivPw.substring(0, encPrivPw.length() - 2) + "AA";
        check(Vault.decrypt(password, tampered) == null, "tag GCM dirusak ditolak");
        // AAD mengikat iterasi: menurunkan iterasi di header ditolak.
        check(Vault.decrypt(password, encPrivPw.replace("v3:210000:", "v3:10000:")) == null,
            "iterasi header dirusak ditolak");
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
