// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Fee transaksi: tier mempool, vektor digest/txid, tanda tangan,
 * validasi rantai ber-fee (coinbase = imbalan + total fee, coinbase
 * digelembungkan ditolak), Maks/saldo kurang fee, URI pembayaran,
 * skema parseChain, saldo/riwayat pantauan, dan teks tiga bahasa.
 */
public class TestFee {
    static int passed = 0;
    static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("GAGAL: " + name);
        passed++;
    }

    static String addr(long priv) {
        return Crypto.addressOf(Crypto.pubHex(BigInteger.valueOf(priv)));
    }

    // Tambang satu blok kesulitan 4 dengan template kepala kanonik;
    // merkle root dihitung sekali, nonce dicari sampai hash berawalan
    // 0000. Kepala yang sama persis dengan ChainRules.blockHash.
    static String[] mine(int idx, String prev, String txs, long ts) {
        String root = ChainRules.merkle(txs);
        for (long nonce = 0; ; nonce++) {
            String head = "{\"difficulty\":4,\"index\":" + idx
                + ",\"merkle_root\":\"" + root + "\",\"nonce\":" + nonce
                + ",\"prev_hash\":\"" + prev + "\",\"timestamp\":" + ts + "}";
            byte[] h = Crypto.sha256(Crypto.sha256(
                    head.getBytes(StandardCharsets.UTF_8)));
            if (h[0] == 0 && h[1] == 0) {
                return new String[]{String.valueOf(idx), prev, Crypto.hex(h),
                    String.valueOf(nonce), txs, String.valueOf(ts), "4"};
            }
        }
    }

    static String signedTx(long priv, String to, long amt, long fee, long nonce) {
        String pub = Crypto.pubHex(BigInteger.valueOf(priv));
        String from = Crypto.addressOf(pub);
        byte[] digest = Fee.txDigest(from, to, amt, fee, nonce, pub);
        String[] sig = Crypto.sign(BigInteger.valueOf(priv), digest);
        return ChainRules.txInternal(from, to, amt, fee, nonce,
                sig[0] + "," + sig[1], pub);
    }

    // Rantai: genesis, coinbase blok 1 ke A, blok 2-100 ke D, lalu
    // blok 101 berisi tx A->C ber-fee dan coinbase ke B sebesar
    // imbalan + fee. Parameter memungkinkan varian yang harus ditolak.
    static List<String[]> chain(long amt, long fee, long coinbase101) {
        String a = addr(1), b = addr(2), c = addr(3), d = addr(4);
        List<String[]> blocks = new ArrayList<>();
        String genesisTxs = ChainRules.coinbaseTx(
                "CTGENESISBURNADDRESS00000000000000", 0);
        blocks.add(mine(0, ChainRules.ZERO64, genesisTxs, ChainRules.GENESIS_TS));
        for (int i = 1; i <= 100; i++) {
            String txs = ChainRules.coinbaseTx(i == 1 ? a : d, i);
            blocks.add(mine(i, blocks.get(i - 1)[2], txs,
                    ChainRules.GENESIS_TS + i * 60L));
        }
        String txs = ChainRules.coinbaseTxAmount(b, coinbase101, 101)
            + ";" + signedTx(1, c, amt, fee, 0);
        blocks.add(mine(101, blocks.get(100)[2], txs,
                ChainRules.GENESIS_TS + 101 * 60L));
        return blocks;
    }

    public static void main(String[] args) throws Exception {
        // ---- Tier fee rekomendasi menurut isi mempool ----
        check(Fee.recommendedFeeLi(0) == 1, "tier 0 tx = 1 li");
        check(Fee.recommendedFeeLi(99) == 1, "tier 99 tx = 1 li");
        check(Fee.recommendedFeeLi(100) == 2, "tier 100 tx = 2 li");
        check(Fee.recommendedFeeLi(299) == 2, "tier 299 tx = 2 li");
        check(Fee.recommendedFeeLi(300) == 5, "tier 300 tx = 5 li");
        check(Fee.recommendedFeeLi(599) == 5, "tier 599 tx = 5 li");
        check(Fee.recommendedFeeLi(600) == 10, "tier 600 tx = 10 li");
        check(Fee.recommendedFeeLi(100000) == 10, "tier besar = 10 li");
        check(Fee.MIN_FEE_LI == 1 && Fee.validFee(1) && !Fee.validFee(0)
                && !Fee.validFee(-5), "fee minimum konsensus 1 li");

        // ---- Vektor digest/txid (dihitung independen dari JSON kanonik) ----
        String pub1 = Crypto.pubHex(BigInteger.ONE);
        String sender = Crypto.addressOf(pub1);
        String recipient = addr(2);
        check(sender.equals("CT2Qew9628up4XwNAGWsP66GfaBhicW973g")
                && recipient.equals("CTHD45jDVTyu6VgCAvFXzFfma5XCVxzJEu4"),
                "alamat vektor");
        check(Fee.canonicalTx(sender, recipient, 12345, 5, 0, pub1).equals(
                "{\"amount\":12345,\"fee\":5,\"nonce\":0,\"pubkey\":\"" + pub1
                + "\",\"recipient\":\"" + recipient + "\",\"sender\":\""
                + sender + "\"}"), "JSON kanonik memuat fee");
        check(Fee.txid(sender, recipient, 12345, 5, 0, pub1).equals(
                "a99ead125d3b21cadf31cb1e7d50cdb3679ef6353a63d04474d64ae29d677fe4"),
                "vektor txid ber-fee");
        // Coinbase tanpa fee: txid dan genesis tidak berubah.
        check(Fee.coinbaseTxid("CTGENESISBURNADDRESS00000000000000", 50000, 0)
                .equals("773270f853acde2b9d5bce2801ceb37420f73a6546bc2f35ef160abaf2858896"),
                "vektor txid coinbase genesis");
        String[] genesis = mine(0, ChainRules.ZERO64,
                ChainRules.coinbaseTx("CTGENESISBURNADDRESS00000000000000", 0),
                ChainRules.GENESIS_TS);
        check(genesis[2].equals(ChainRules.GENESIS_HASH),
                "hash genesis tidak berubah");

        // ---- Tanda tangan atas digest ber-fee; fee diubah = tidak sah ----
        byte[] digest = Fee.txDigest(sender, recipient, 12345, 5, 0, pub1);
        String[] sig = Crypto.sign(BigInteger.ONE, digest);
        check(Crypto.verify(pub1, digest, sig[0], sig[1]),
                "tanda tangan digest ber-fee sah");
        check(!Crypto.verify(pub1,
                Fee.txDigest(sender, recipient, 12345, 6, 0, pub1),
                sig[0], sig[1]), "fee diubah sesudah tanda tangan ditolak");
        check(!Fee.txid(sender, recipient, 12345, 5, 0, pub1)
                .equals(Fee.txid(sender, recipient, 12345, 6, 0, pub1)),
                "txid berubah bila fee berubah");

        // ---- Maks dan saldo kurang fee ----
        check(Fee.maxAmountLi(50000, 1) == 49999, "Maks = saldo matang - fee");
        check(Fee.maxAmountLi(50000, 10) == 49990, "Maks tier 10 li");
        check(Fee.maxAmountLi(1, 1) == 0 && Fee.maxAmountLi(0, 1) == 0,
                "Maks nol bila saldo hanya cukup untuk fee");
        check(Fee.canAfford(50000, 49999, 1), "saldo pas amount+fee cukup");
        check(!Fee.canAfford(50000, 50000, 1),
                "saldo sebesar amount saja tidak cukup karena fee");
        check(!Fee.canAfford(50000, 49996, 5), "kurang 1 li dari total ditolak");
        check(Fee.totalDebitLi(1500, 1) == 1501, "total dibayar amount+fee");
        check(Fee.totalDebitLi(1500, 0) == -1, "fee nol tidak sah");

        // ---- URI pembayaran: jumlah penerima utuh, fee di atasnya ----
        SendGuard.Request req = SendGuard.parse(
                "chinesetahil:" + recipient + "?amount=1.5");
        check(req != null && req.amountLi == 1500,
                "URI amount tetap jumlah diterima penerima");
        check(Fee.totalDebitLi(req.amountLi, Fee.recommendedFeeLi(0)) == 1501,
                "fee URI ditambah di atas jumlah, bukan memotong penerima");

        // ---- Validasi rantai penuh ber-fee ----
        List<String[]> ok = chain(10000, 5, 50005);
        check(ChainRules.validate(ok),
                "rantai ber-fee sah: coinbase = imbalan + total fee");
        Map<String, Long> bal = ChainRules.balances(ok);
        check(bal.get(addr(1)) == 50000 - 10000 - 5,
                "pengirim didebit amount+fee: " + bal.get(addr(1)));
        check(bal.get(addr(3)) == 10000, "penerima menerima amount utuh");
        check(bal.get(addr(2)) == 50005, "penambang menerima imbalan+fee");
        check(bal.get(addr(4)) == 99L * 50000, "saldo penambang lain utuh");

        check(!ChainRules.validate(chain(10000, 5, 50006)),
                "coinbase digelembungkan 1 li ditolak");
        check(!ChainRules.validate(chain(10000, 5, 50000)),
                "fee tidak dibayarkan ke penambang ditolak");
        check(!ChainRules.validate(chain(10000, 0, 50000)),
                "fee nol di bawah minimum konsensus ditolak");
        check(!ChainRules.validate(chain(49996, 5, 50005)),
                "amount+fee melebihi saldo matang ditolak");
        check(ChainRules.validate(chain(49995, 5, 50005)),
                "amount+fee persis saldo matang diterima (Maks)");

        // Median-time-past ketat: timestamp sama dengan median 11 blok
        // sebelumnya ditolak node C++ (wajib > median), wallet sama.
        List<String[]> mtp = chain(10000, 5, 50005);
        String[] mtpLast = mtp.get(101);
        long median = Long.parseLong(mtp.get(95)[5]);
        mtp.set(101, mine(101, mtp.get(100)[2], mtpLast[4], median));
        check(!ChainRules.validate(mtp),
                "timestamp sama dengan median-time-past ditolak");
        // Ukuran kanonik blok genesis persis node C++/Python: 496 byte,
        // dan batas blok 256 KB ditegakkan validasi wallet.
        check(ChainRules.canonicalBlockSize(genesis) == 496,
                "ukuran kanonik genesis 496 byte");
        check(ChainRules.MAX_BLOCK_BYTES == 256 * 1024,
                "batas blok 256 KB");

        // Format internal lama tanpa kolom fee tidak sah lagi.
        List<String[]> oldFmt = chain(10000, 5, 50005);
        String[] last = oldFmt.get(101).clone();
        String[] parts = last[4].split(";", -1);
        String[] f = parts[1].split("[:>]", -1);
        parts[1] = f[0] + ">" + f[1] + ":" + f[2] + ":" + f[4] + ":"
            + f[5] + ":" + f[6];
        last[4] = parts[0] + ";" + parts[1];
        // Blok ini tidak bisa ditambang lewat merkle() wallet karena
        // tx lama tidak punya txid ber-fee; hash dibuat asal berawalan
        // 0000 dan validasi penuh harus tetap menolaknya.
        last[2] = "0000" + last[2].substring(4);
        oldFmt.set(101, last);
        check(!ChainRules.validate(oldFmt),
                "tx format lama tanpa fee ditolak validasi");

        // ---- Saldo + riwayat pantauan mengikuti fee yang sama ----
        List<String> blockTxs = new ArrayList<>();
        for (String[] b : ok) blockTxs.add(b[4]);
        check(WatchOnly.totalBalance(addr(1), blockTxs) == 39995,
                "saldo pantauan pengirim terdebit fee");
        check(WatchOnly.totalBalance(addr(3), blockTxs) == 10000,
                "saldo pantauan penerima utuh");
        List<WatchOnly.History> sentHist = WatchOnly.history(addr(1), blockTxs);
        check(sentHist.get(0).fee == 5 && !sentHist.get(0).incoming
                && sentHist.get(0).amount == 10000,
                "riwayat pantauan tx keluar menampilkan fee");
        List<WatchOnly.History> recvHist = WatchOnly.history(addr(3), blockTxs);
        check(recvHist.size() == 1 && recvHist.get(0).fee == 5
                && recvHist.get(0).incoming,
                "riwayat pantauan tx masuk menampilkan fee sebagai info");

        // ---- Skema parseChain: tx biasa wajib fee, coinbase tanpa fee ----
        String txInternal = signedTx(1, recipient, 12345, 5, 0);
        String cbInternal = ChainRules.coinbaseTxAmount(addr(2), 50005, 1);
        Map<String, Object> cbMap = new LinkedHashMap<>();
        cbMap.put("sender", "COINBASE");
        cbMap.put("recipient", addr(2));
        cbMap.put("amount", 50005L);
        cbMap.put("nonce", 1L);
        cbMap.put("pubkey", "");
        cbMap.put("sig", new ArrayList<>());
        cbMap.put("txid", ChainRules.txid(cbInternal));
        String[] tf = txInternal.split("[:>]", -1);
        Map<String, Object> txMap = new LinkedHashMap<>();
        txMap.put("sender", tf[0]);
        txMap.put("recipient", tf[1]);
        txMap.put("amount", 12345L);
        txMap.put("fee", 5L);
        txMap.put("nonce", 0L);
        txMap.put("pubkey", tf[6]);
        txMap.put("sig", Arrays.asList(tf[5].split(",", -1)));
        txMap.put("txid", ChainRules.txid(txInternal));
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("index", 1L);
        block.put("timestamp", ChainRules.GENESIS_TS + 60);
        block.put("prev_hash", ChainRules.GENESIS_HASH);
        block.put("txs", Arrays.asList(cbMap, txMap));
        block.put("merkle_root", ChainRules.merkle(cbInternal + ";" + txInternal));
        block.put("nonce", 0L);
        block.put("difficulty", 4L);
        block.put("hash", ChainRules.ZERO64);
        List<String[]> parsed = ChainRules.parseChain(Arrays.asList(block));
        check(parsed.get(0)[4].equals(cbInternal + ";" + txInternal),
                "parseChain menerima skema fee persis");
        txMap.remove("fee");
        check(rejects(block), "parseChain menolak tx biasa tanpa fee");
        txMap.put("fee", 5L);
        cbMap.put("fee", 0L);
        check(rejects(block), "parseChain menolak coinbase ber-fee");
        cbMap.remove("fee");
        txMap.put("extra", 1L);
        check(rejects(block), "parseChain menolak field tambahan");
        txMap.remove("extra");
        // Encoding konsensus pubkey/sig kanonik huruf kecil saja.
        txMap.put("pubkey", tf[6].toUpperCase());
        check(rejects(block), "parseChain menolak pubkey huruf besar");
        txMap.put("pubkey", tf[6]);
        String[] sigParts = tf[5].split(",", -1);
        txMap.put("sig", Arrays.asList(sigParts[0].toUpperCase(), sigParts[1]));
        check(rejects(block), "parseChain menolak sig r huruf besar");
        txMap.put("sig", Arrays.asList(sigParts[0], sigParts[1].toUpperCase()));
        check(rejects(block), "parseChain menolak sig s huruf besar");
        txMap.put("sig", Arrays.asList(sigParts));

        // ---- Migrasi cache lama ----
        check(ChainRules.migrateCachedTxs(
                "COINBASE>" + addr(2) + ":50000:1::")
                .equals("COINBASE>" + addr(2) + ":50000::1::"),
                "cache coinbase lama dimigrasi");
        check(ChainRules.migrateCachedTxs(
                addr(1) + ">" + addr(2) + ":100:0:sig:pub") == null,
                "cache tx biasa lama dibuang untuk sinkron ulang");

        // ---- Teks fee tiga bahasa ----
        I18n.setLang(I18n.ID);
        check(I18n.t("fee_line", "0.001 CT", "1").contains("Biaya jaringan"),
                "label fee Indonesia");
        check(I18n.t("confirm_send_full", "1.500", "1500", "0.001", "1",
                "1.501", "1501", recipient, "").contains("Total dibayar"),
                "konfirmasi Indonesia memuat total");
        I18n.setLang(I18n.EN);
        check(I18n.t("fee_line", "0.001 CT", "1").contains("Network fee"),
                "label fee English");
        check(I18n.t("confirm_send_full", "1.500", "1500", "0.001", "1",
                "1.501", "1501", recipient, "").contains("Total paid"),
                "konfirmasi English memuat total");
        I18n.setLang(I18n.ZH);
        check(I18n.t("fee_line", "0.001 CT", "1").contains("网络费用"),
                "label fee Mandarin");
        check(I18n.t("confirm_send_full", "1.500", "1500", "0.001", "1",
                "1.501", "1501", recipient, "").contains("支付总额"),
                "konfirmasi Mandarin memuat total");
        I18n.setLang(I18n.ID);

        System.out.println("TestFee OK: " + passed + " pemeriksaan");
    }

    static boolean rejects(Map<String, Object> block) {
        try {
            ChainRules.parseChain(Arrays.asList(block));
            return false;
        } catch (Exception e) {
            return true;
        }
    }
}
