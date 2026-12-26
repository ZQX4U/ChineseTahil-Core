// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

import java.nio.charset.StandardCharsets;

/**
 * Biaya jaringan (fee) transaksi ChineseTahil, kelas murni tanpa
 * Android supaya bisa dites di JVM.
 *
 * Aturan konsensus yang mengikat:
 * - Transaksi biasa membawa field "fee" integer dalam li, minimal
 *   1 li (0,001 CT). Skema persis: sender, recipient, amount, fee,
 *   nonce, pubkey, sig, txid. Coinbase tidak membawa fee dan blok
 *   genesis tidak berubah.
 * - Pengirim membayar amount + fee, penerima menerima amount utuh,
 *   dan fee masuk ke penambang bersama imbalan blok (coinbase blok
 *   = imbalan terjadwal + total fee transaksi blok itu).
 * - tx_digest = SHA256d atas JSON kanonik (kunci terurut abjad,
 *   tanpa spasi, sama seperti canonical() node) berisi sender,
 *   recipient, amount, fee, nonce, pubkey. txid = digest itu, dan
 *   tanda tangan RFC6979 low-S dibuat atas digest yang sama.
 * - Fee rekomendasi mengikuti isi mempool node: di bawah 100 tx
 *   sebesar 1 li, 100-299 sebesar 2 li, 300-599 sebesar 5 li, dan
 *   600 ke atas sebesar 10 li. Node menolak transaksi mempool yang
 *   fee-nya di bawah tier saat itu, jadi wallet selalu memakai
 *   tier dari sinkronisasi mempool terakhir (dan memeriksanya lagi
 *   sesaat sebelum mengirim).
 */
public final class Fee {
    /** Fee konsensus minimum: 1 li = 0,001 CT. */
    public static final long MIN_FEE_LI = 1L;

    private Fee() {}

    /** Fee rekomendasi (li) untuk isi mempool sebanyak mempoolSize tx. */
    public static long recommendedFeeLi(long mempoolSize) {
        if (mempoolSize >= 600) return 10L;
        if (mempoolSize >= 300) return 5L;
        if (mempoolSize >= 100) return 2L;
        return MIN_FEE_LI;
    }

    /** True bila fee memenuhi minimum konsensus dan batas wajar. */
    public static boolean validFee(long feeLi) {
        return feeLi >= MIN_FEE_LI && feeLi <= Amount.MAX_LI;
    }

    /**
     * Total yang dibayar pengirim (amount + fee), atau -1 bila
     * jumlah/fee tidak sah. Penerima tetap menerima amount utuh;
     * fee tidak pernah dipotong dari jumlah penerima, termasuk
     * untuk jumlah dari URI permintaan pembayaran.
     */
    public static long totalDebitLi(long amountLi, long feeLi) {
        if (amountLi <= 0 || amountLi > Amount.MAX_LI || !validFee(feeLi))
            return -1;
        return amountLi + feeLi;
    }

    /** True bila saldo matang menutup amount + fee. */
    public static boolean canAfford(long matureLi, long amountLi, long feeLi) {
        long total = totalDebitLi(amountLi, feeLi);
        return total > 0 && matureLi >= total;
    }

    /**
     * Jumlah terbesar yang bisa dikirim tombol Maks: saldo matang
     * dikurangi fee, tidak pernah negatif. Nol berarti saldo tidak
     * cukup bahkan untuk fee-nya saja.
     */
    public static long maxAmountLi(long matureLi, long feeLi) {
        if (!validFee(feeLi) || matureLi <= feeLi) return 0;
        return matureLi - feeLi;
    }

    /**
     * JSON kanonik transaksi biasa untuk tx_digest: kunci terurut
     * abjad (amount, fee, nonce, pubkey, recipient, sender), tanpa
     * spasi, persis canonical() node.
     */
    public static String canonicalTx(String sender, String recipient,
                                     long amountLi, long feeLi, long nonce,
                                     String pubkey) {
        return "{\"amount\":" + amountLi + ",\"fee\":" + feeLi
            + ",\"nonce\":" + nonce + ",\"pubkey\":\"" + pubkey
            + "\",\"recipient\":\"" + recipient
            + "\",\"sender\":\"" + sender + "\"}";
    }

    /** tx_digest transaksi biasa: SHA256d JSON kanonik di atas. */
    public static byte[] txDigest(String sender, String recipient,
                                  long amountLi, long feeLi, long nonce,
                                  String pubkey) {
        byte[] canon = canonicalTx(sender, recipient, amountLi, feeLi,
                nonce, pubkey).getBytes(StandardCharsets.UTF_8);
        return Crypto.sha256(Crypto.sha256(canon));
    }

    /** txid transaksi biasa, sama dengan tx_digest dalam heksadesimal. */
    public static String txid(String sender, String recipient,
                              long amountLi, long feeLi, long nonce,
                              String pubkey) {
        return Crypto.hex(txDigest(sender, recipient, amountLi, feeLi,
                nonce, pubkey));
    }

    /**
     * JSON kanonik coinbase untuk txid-nya. Coinbase tidak membawa
     * fee, jadi bentuk ini persis seperti sebelum fee ada dan blok
     * genesis tidak berubah.
     */
    public static String canonicalCoinbase(String recipient, long amountLi,
                                           long nonce) {
        return "{\"amount\":" + amountLi + ",\"nonce\":" + nonce
            + ",\"pubkey\":\"\",\"recipient\":\"" + recipient
            + "\",\"sender\":\"COINBASE\",\"sig\":[]}";
    }

    public static String coinbaseTxid(String recipient, long amountLi,
                                      long nonce) {
        byte[] canon = canonicalCoinbase(recipient, amountLi, nonce)
                .getBytes(StandardCharsets.UTF_8);
        return Crypto.hex(Crypto.sha256(Crypto.sha256(canon)));
    }
}
