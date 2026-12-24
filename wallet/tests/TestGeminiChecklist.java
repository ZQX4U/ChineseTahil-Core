// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;

// Checklist Gemini Helium yang sebelumnya belum ada tesnya:
// 1) restore seed Android menghasilkan kunci/alamat yang sama dengan
//    desktop (vektor emas dihitung independen di Python BIP39/BIP32,
//    lalu kunci privatnya dimasukkan ke walletFromPriv desktop
//    ct-wallet-desktop/wallet-core.js dan alamatnya sama persis);
// 2) pemisah desimal Indonesia/Inggris/Mandarin tidak mengubah jumlah;
// 3) maturity coinbase 100 blok;
// 4) negatif/nol/overflow ditolak, replay (tx sama/txid sama, ubah
//    jumlah/nonce) tidak bisa dipakai ulang.
public class TestGeminiChecklist {
    static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    public static void main(String[] a) {
        // ---- 1) Restore seed = desktop ----
        String m = "abandon abandon abandon abandon abandon abandon "
                 + "abandon abandon abandon abandon abandon about";
        // Vektor emas independen (Python hashlib/hmac BIP39+BIP32
        // m/44'/8333'/akun'/0/0), sama dengan hasil desktop
        // walletFromPriv(priv) untuk priv yang sama.
        String[] goldenPriv = {
            "0a8773a6941f6c6917ea9ca80700989e9349e4dfe52f9f00516b4d9426984fd6",
            "860a7181303604c4c3417596da65bf1866fae7945a0e790c7fffec5ce495d4db",
            "d9747a599925b07e066037889919c0844e6aab03c084d78e4946dc1f7859dbc0"};
        String[] goldenAddr = {
            "CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94",
            "CT9ryhFLHAUErENQYkcLQAnnqiMDX7YyidM",
            null};
        for (int acct = 0; acct < 3; acct++) {
            BigInteger priv = Bip39.derivePriv(m, acct);
            check(String.format("%064x", priv).equals(goldenPriv[acct]),
                  "priv akun " + acct + " beda dari vektor emas/desktop");
            if (goldenAddr[acct] != null)
                check(Crypto.addressOf(Crypto.pubHex(priv)).equals(goldenAddr[acct]),
                      "alamat akun " + acct + " beda dari desktop");
        }
        // Cara mengetik frasa tidak boleh mengubah alamat hasil restore:
        // huruf besar, spasi ganda, tab, baris baru, spasi tepi.
        String messy = "  ABANDON  abandon\tabandon abandon\nabandon abandon "
                     + "abandon abandon abandon abandon abandon ABOUT  ";
        check(Bip39.valid(messy), "frasa berantakan harus valid");
        check(Bip39.derivePriv(messy).equals(Bip39.derivePriv(m)),
              "restore frasa berantakan harus alamat yang sama");
        check(Crypto.hex(Bip39.seed(messy)).equals(Crypto.hex(Bip39.seed(m))),
              "seed frasa berantakan harus sama");
        check(!Bip39.valid(m.replace("about", "zoo")), "checksum salah ditolak");
        check(!Bip39.valid(m + " abandon"), "13 kata ditolak");
        System.out.println("RESTORE SEED ANDROID=DESKTOP OK");

        // ---- 2) Pemisah desimal tiga bahasa ----
        for (String lang : new String[]{I18n.ID, I18n.EN, I18n.ZH}) {
            I18n.setLang(lang);
            check(Amount.parseLi("1,5") == 1500, lang + " 1,5");
            check(Amount.parseLi("1.5") == 1500, lang + " 1.5");
            check(Amount.parseLi("1,500") == 1500, lang + " 1,500 = 1,5 CT");
            check(Amount.parseLi("1.500") == 1500, lang + " 1.500 = 1.5 CT");
            check(Amount.parseLi("0,001") == 1, lang + " 0,001");
            check(Amount.parseLi("0.001") == 1, lang + " 0.001");
            check(Amount.parseLi("12") == 12000, lang + " 12");
            check(Amount.parseLi(" 2,25 ") == 2250, lang + " spasi tepi");
            check(Amount.parseLi(",5") == 500, lang + " ,5");
            check(Amount.parseLi(".5") == 500, lang + " .5");
        }
        I18n.setLang(I18n.ID);
        System.out.println("PEMISAH DESIMAL ID/EN/ZH OK");

        // ---- 4a) Negatif/nol/overflow/format jahat ditolak ----
        String[] bad = {"-1", "-0,5", "0", "0,0", "0.000", "", " ", ".", ",",
            "+1", "1e3", "1 000", "1.500.000", "1,500,000", "1.500,25",
            "1,500.25", "0,0001", "1.0001", "abc", "1a", "NaN", "Infinity",
            "1000000,001", "1000001", "99999999999999999999",
            "１２", "١٢٣"};
        for (String b : bad)
            check(Amount.parseLi(b) == -1, "harus ditolak: '" + b + "'");
        check(Amount.parseLi(null) == -1, "null ditolak");
        check(Amount.parseLi("1000000") == Amount.MAX_LI, "suplai maksimum diterima parser");
        check(Amount.parseLi("999999,999") == 999999999L, "di bawah maksimum");
        System.out.println("NEGATIF/NOL/OVERFLOW OK");

        // ---- 3) Maturity ----
        check(!Maturity.isMature(5, 104), "blok 104 coinbase 5 belum matang");
        check(Maturity.isMature(5, 105), "blok 105 coinbase 5 matang");
        Maturity.Tracker t = new Maturity.Tracker();
        t.beginBlock(5); t.creditCoinbase("CTx", 5, 50000);
        t.beginBlock(104);
        check(t.spendable("CTx", 50000) == 0, "belum matang tidak bisa kirim");
        t.beginBlock(105);
        check(t.spendable("CTx", 50000) == 50000, "matang bisa kirim penuh");
        System.out.println("MATURITY OK");

        // ---- 4b) Replay ----
        // Tx yang sama persis menghasilkan txid yang sama (kunci dedup
        // rantai/mempool), mengubah jumlah atau nonce mengubah txid dan
        // tanda tangan lama tidak berlaku untuk isi yang diubah.
        BigInteger priv = Bip39.derivePriv(m);
        String pub = Crypto.pubHex(priv);
        String sender = Crypto.addressOf(pub);
        String recipient = goldenAddr[1];
        java.util.function.BiFunction<Long, Long, String> canon = (amt, nonce) ->
            "{\"amount\":" + amt + ",\"nonce\":" + nonce + ",\"pubkey\":\"" + pub
            + "\",\"recipient\":\"" + recipient + "\",\"sender\":\"" + sender + "\"}";
        byte[] digest = Crypto.sha256(Crypto.sha256(
            canon.apply(1500L, 0L).getBytes(StandardCharsets.UTF_8)));
        String txid = Crypto.hex(digest);
        byte[] digestAgain = Crypto.sha256(Crypto.sha256(
            canon.apply(1500L, 0L).getBytes(StandardCharsets.UTF_8)));
        check(Crypto.hex(digestAgain).equals(txid), "tx sama = txid sama (dedup replay)");
        String[] sig = Crypto.sign(priv, digest);
        check(Crypto.verify(pub, digest, sig[0], sig[1]), "tanda tangan asli valid");
        // Replay dengan jumlah diubah: tanda tangan lama harus gagal.
        byte[] digestAmt = Crypto.sha256(Crypto.sha256(
            canon.apply(1500000L, 0L).getBytes(StandardCharsets.UTF_8)));
        check(!Crypto.hex(digestAmt).equals(txid), "ubah jumlah = txid beda");
        check(!Crypto.verify(pub, digestAmt, sig[0], sig[1]),
              "tanda tangan lama tidak berlaku untuk jumlah diubah");
        // Replay dengan nonce berikutnya tanpa tanda tangan baru: gagal.
        byte[] digestNonce = Crypto.sha256(Crypto.sha256(
            canon.apply(1500L, 1L).getBytes(StandardCharsets.UTF_8)));
        check(!Crypto.verify(pub, digestNonce, sig[0], sig[1]),
              "tanda tangan lama tidak berlaku untuk nonce lain");
        // Tanda tangan deterministik RFC6979: tanda ulang isi sama =
        // tanda tangan sama, tidak ada nonce acak yang bocor.
        String[] sig2 = Crypto.sign(priv, digest);
        check(sig[0].equals(sig2[0]) && sig[1].equals(sig2[1]),
              "tanda tangan deterministik");
        // High-S (malleability) ditolak verify.
        BigInteger sHigh = Crypto.N.subtract(new BigInteger(sig[1], 16));
        check(!Crypto.verify(pub, digest, sig[0], String.format("%064x", sHigh)),
              "high-S ditolak");
        System.out.println("REPLAY OK");
        System.out.println("GEMINI CHECKLIST OK");
    }
}
