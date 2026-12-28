// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Aturan rantai ChineseTahil yang dipakai wallet untuk memvalidasi
 * rantai peer secara penuh di perangkat, termasuk fee transaksi.
 * Kelas murni tanpa Android supaya validasi yang sama persis bisa
 * dites di JVM; MainActivity hanya mendelegasikan ke sini.
 *
 * Format internal satu transaksi di wallet (tx dipisah ";"):
 *   pengirim>penerima:jumlah:fee:nonce:sig:pubkey
 * Coinbase tidak membawa fee, jadi kolom fee-nya kosong:
 *   COINBASE>penerima:jumlah::tinggi::
 * Bentuk kanonik/txid coinbase tidak berubah dari sebelum fee ada,
 * sehingga blok genesis tetap sama persis.
 *
 * Fee: pengirim didebit amount + fee, penerima dikredit amount,
 * dan coinbase blok harus persis imbalan terjadwal ditambah total
 * fee transaksi blok itu. Coinbase yang digelembungkan (atau fee
 * yang tidak dibayarkan ke penambang) membuat rantai tidak valid.
 */
public final class ChainRules {
    public static final int REWARD = 50000; // li, 1 CT = 1000 li
    public static final String ZERO64 =
        "0000000000000000000000000000000000000000000000000000000000000000";
    public static final String GENESIS_HASH =
        "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18";
    public static final long GENESIS_TS = 1735689600L;
    /** Aktivasi anti-time-warp gaya BIP94:
     *  mulai tinggi ini blok awal periode retarget (indeks % 10 == 1)
     *  wajib bertimestamp >= induknya. Blok pertama terkena: 10001. */
    public static final long TIMEWARP_FIX_ACTIVATION_HEIGHT = 10000L;

    static boolean timewarpRuleOk(long index, long ts, long parentTs) {
        return index < TIMEWARP_FIX_ACTIVATION_HEIGHT || index % 10 != 1
                || ts >= parentTs;
    }
    /** Batas ukuran blok konsensus (JSON kanonik), sama node C++. */
    public static final int MAX_BLOCK_BYTES = 256 * 1024;

    private ChainRules() {}

    static int scheduled(int height) {
        int h = height / 10000;
        return h < 16 ? REWARD >> h : 0;
    }

    static long issuedBefore(int height) {
        long total = 0;
        for (int era = 0; era < height / 10000; era++)
            total += (long) (era < 16 ? REWARD >> era : 0) * 10000;
        return total + (long) scheduled(height) * (height % 10000);
    }

    /** Imbalan terjadwal blok ini, belum termasuk fee transaksi. */
    public static int blockReward(int height) {
        long remaining = 1000000000L - issuedBefore(height);
        return (int) Math.max(0, Math.min(scheduled(height), remaining));
    }

    /** Coinbase internal sebesar imbalan terjadwal saja (genesis). */
    public static String coinbaseTx(String to, int height) {
        return coinbaseTxAmount(to, blockReward(height), height);
    }

    /** Coinbase internal sebesar amountLi (imbalan + total fee blok). */
    public static String coinbaseTxAmount(String to, long amountLi, int height) {
        return "COINBASE>" + to + ":" + amountLi + "::" + height + "::";
    }

    /** Transaksi biasa dalam format internal wallet. */
    public static String txInternal(String sender, String recipient,
                                    long amountLi, long feeLi, long nonce,
                                    String sig, String pubkey) {
        return sender + ">" + recipient + ":" + amountLi + ":" + feeLi
            + ":" + nonce + ":" + sig + ":" + pubkey;
    }

    /** Fee (li) dari kolom internal; coinbase selalu 0. */
    public static long feeOf(String[] f) {
        if (f == null || f.length != 7 || f[0].equals("COINBASE")) return 0;
        return Long.parseLong(f[3]);
    }

    /** txid satu transaksi format internal, coinbase maupun biasa. */
    public static String txid(String tx) {
        String[] f = tx.split("[:>]", -1);
        if (f[0].equals("COINBASE"))
            return Fee.coinbaseTxid(f[1], Long.parseLong(f[2]),
                    Long.parseLong(f[4]));
        return Fee.txid(f[0], f[1], Long.parseLong(f[2]),
                Long.parseLong(f[3]), Long.parseLong(f[4]), f[6]);
    }

    static byte[] unhex(String h) {
        byte[] out = new byte[h.length() / 2];
        for (int i = 0; i < out.length; i++)
            out[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    public static String merkle(String txs) {
        List<byte[]> layer = new ArrayList<>();
        for (String tx : txs.split(";")) layer.add(unhex(txid(tx)));
        while (layer.size() > 1) {
            if (layer.size() % 2 == 1) layer.add(layer.get(layer.size() - 1));
            List<byte[]> next = new ArrayList<>();
            for (int i = 0; i < layer.size(); i += 2) {
                byte[] both = new byte[64];
                System.arraycopy(layer.get(i), 0, both, 0, 32);
                System.arraycopy(layer.get(i + 1), 0, both, 32, 32);
                next.add(Crypto.sha256(Crypto.sha256(both)));
            }
            layer = next;
        }
        return Crypto.hex(layer.get(0));
    }

    public static String blockHash(int idx, String prev, long nonce,
                                   String txs, long ts, int diff) {
        String head = "{\"difficulty\":" + diff + ",\"index\":" + idx
            + ",\"merkle_root\":\"" + merkle(txs) + "\",\"nonce\":" + nonce
            + ",\"prev_hash\":\"" + prev + "\",\"timestamp\":" + ts + "}";
        return Crypto.hex(Crypto.sha256(Crypto.sha256(head.getBytes())));
    }

    private static long strictLong(Map<String, Object> o, String k) throws Exception {
        Object v = o.get(k);
        if (!(v instanceof Long)) throw new Exception("bukan integer");
        return (Long) v;  // parser P2P menolak float, tidak dipotong diam-diam
    }

    private static String strictStr(Map<String, Object> o, String k) throws Exception {
        Object v = o.get(k);
        if (!(v instanceof String)) throw new Exception("bukan string");
        return (String) v;
    }

    static final Set<String> BLOCK_KEYS = new HashSet<>(Arrays.asList(
            "index", "timestamp", "prev_hash", "txs", "merkle_root",
            "nonce", "difficulty", "hash"));
    // Skema transaksi biasa persis delapan field termasuk fee;
    // coinbase persis tujuh field lama tanpa fee.
    static final Set<String> TX_KEYS = new HashSet<>(Arrays.asList(
            "sender", "recipient", "amount", "fee", "nonce", "pubkey",
            "sig", "txid"));
    static final Set<String> COINBASE_KEYS = new HashSet<>(Arrays.asList(
            "sender", "recipient", "amount", "nonce", "pubkey", "sig",
            "txid"));

    /**
     * Urai rantai dari peer menjadi format internal wallet. Skema
     * tiap blok/transaksi harus persis, txid dan merkle root harus
     * sama dengan hitungan lokal. Validasi konsensus penuh ada di
     * validate().
     */
    @SuppressWarnings("unchecked")
    public static List<String[]> parseChain(List<Object> arr) throws Exception {
        if (arr.isEmpty() || arr.size() > 1000000)
            throw new Exception("panjang rantai tidak wajar");
        List<String[]> fresh = new ArrayList<>();
        for (Object bo : arr) {
            if (!(bo instanceof Map)) throw new Exception("blok bukan objek");
            Map<String, Object> bl = (Map<String, Object>) bo;
            if (!bl.keySet().equals(BLOCK_KEYS))
                throw new Exception("skema blok tidak persis");
            if (!(bl.get("txs") instanceof List))
                throw new Exception("txs bukan daftar");
            List<Object> txs = (List<Object>) bl.get("txs");
            if (txs.isEmpty() || txs.size() > 100)
                throw new Exception("jumlah tx tidak wajar");
            StringBuilder ts = new StringBuilder();
            for (int j = 0; j < txs.size(); j++) {
                if (!(txs.get(j) instanceof Map))
                    throw new Exception("tx bukan objek");
                Map<String, Object> t = (Map<String, Object>) txs.get(j);
                String sender = strictStr(t, "sender");
                boolean coinbase = sender.equals("COINBASE");
                if (!t.keySet().equals(coinbase ? COINBASE_KEYS : TX_KEYS))
                    throw new Exception("skema tx tidak persis");
                String recipient = strictStr(t, "recipient");
                String pubkey = strictStr(t, "pubkey");
                if (coinbase ? !pubkey.isEmpty()
                             : !P2pClient.isLowerHex(pubkey, 66))
                    throw new Exception("pubkey non-kanonik");
                String txid = strictStr(t, "txid");
                if (!P2pClient.isHex(txid, 64))
                    throw new Exception("txid rusak");
                if (!(t.get("sig") instanceof List))
                    throw new Exception("sig bukan daftar");
                List<Object> sig = (List<Object>) t.get("sig");
                if (j > 0) ts.append(";");
                int txStart = ts.length();
                ts.append(sender).append(">").append(recipient).append(":")
                  .append(strictLong(t, "amount")).append(":");
                // Kolom fee internal: kosong untuk coinbase.
                if (!coinbase) ts.append(strictLong(t, "fee"));
                ts.append(":").append(strictLong(t, "nonce")).append(":");
                if (sig.size() == 2) {
                    if (coinbase
                            || !(sig.get(0) instanceof String)
                            || !(sig.get(1) instanceof String)
                            || !P2pClient.isLowerHex((String) sig.get(0), 64)
                            || !P2pClient.isLowerHex((String) sig.get(1), 64))
                        throw new Exception("sig rusak");
                    ts.append(sig.get(0)).append(",").append(sig.get(1));
                } else if (!sig.isEmpty()) throw new Exception("sig rusak");
                ts.append(":").append(pubkey);
                // txid dari node harus sama dengan hitungan lokal kita
                if (!txid(ts.substring(txStart)).equals(txid))
                    throw new Exception("txid tidak cocok");
            }
            String prev = strictStr(bl, "prev_hash"), hash = strictStr(bl, "hash");
            String root = strictStr(bl, "merkle_root");
            if (!P2pClient.isHex(prev, 64) || !P2pClient.isHex(hash, 64)
                    || !P2pClient.isHex(root, 64))
                throw new Exception("hash blok rusak");
            if (!merkle(ts.toString()).equals(root))
                throw new Exception("merkle root tidak cocok");
            fresh.add(new String[]{String.valueOf(strictLong(bl, "index")),
                prev, hash, String.valueOf(strictLong(bl, "nonce")),
                ts.toString(), String.valueOf(strictLong(bl, "timestamp")),
                String.valueOf(strictLong(bl, "difficulty"))});
        }
        return fresh;
    }

    /**
     * Saldo total tiap alamat dari rantai internal: pengirim
     * didebit amount + fee, penerima dikredit amount, coinbase
     * dikredit penuh (imbalan + fee blok) ke penambang. Dipakai
     * akun sendiri, multi-akun, dan alamat pantauan.
     */
    public static Map<String, Long> balances(List<String[]> blocks) {
        Map<String, Long> bal = new HashMap<>();
        for (String[] b : blocks) {
            if (b.length < 5 || b[4] == null) continue;
            for (String tx : b[4].split(";")) {
                String[] f = tx.split("[:>]", -1);
                if (f.length != 7) continue;
                long amt, fee;
                try {
                    amt = Long.parseLong(f[2]);
                    fee = feeOf(f);
                } catch (Exception e) { continue; }
                if (!f[0].equals("COINBASE"))
                    bal.put(f[0], bal.getOrDefault(f[0], 0L) - amt - fee);
                bal.put(f[1], bal.getOrDefault(f[1], 0L) + amt);
            }
        }
        return bal;
    }

    /**
     * Migrasi cache rantai format lama (tanpa kolom fee) ke format
     * internal sekarang. Coinbase lama cukup diberi kolom fee
     * kosong karena txid/genesisnya tidak berubah. Transaksi biasa
     * lama tidak punya fee sehingga tidak sah menurut aturan baru;
     * kembalikan null agar pemanggil membuang cache dan sinkron
     * ulang dari node, bukan mengarang fee untuk tx lama.
     */
    public static String migrateCachedTxs(String txs) {
        if (txs == null || txs.isEmpty()) return null;
        StringBuilder out = new StringBuilder();
        for (String tx : txs.split(";", -1)) {
            String[] f = tx.split("[:>]", -1);
            if (out.length() > 0) out.append(";");
            if (f.length == 7) {
                out.append(tx);
            } else if (f.length == 6 && f[0].equals("COINBASE")) {
                out.append(f[0]).append(">").append(f[1]).append(":")
                   .append(f[2]).append("::").append(f[3]).append(":")
                   .append(f[4]).append(":").append(f[5]);
            } else {
                return null;
            }
        }
        return out.toString();
    }

    /**
     * Ukuran byte JSON kanonik blok utuh, persis Block::canonicalSize
     * node C++: kunci terurut, tanpa spasi, tx memuat txid dan sig.
     * Semua string di sini ASCII tervalidasi (alamat/hex), jadi
     * panjang string sama dengan panjang byte.
     */
    public static int canonicalBlockSize(String[] b) {
        StringBuilder out = new StringBuilder();
        out.append("{\"difficulty\":").append(b[6])
           .append(",\"hash\":\"").append(b[2])
           .append("\",\"index\":").append(b[0])
           .append(",\"merkle_root\":\"").append(merkle(b[4]))
           .append("\",\"nonce\":").append(b[3])
           .append(",\"prev_hash\":\"").append(b[1])
           .append("\",\"timestamp\":").append(b[5])
           .append(",\"txs\":[");
        String[] txs = b[4].split(";", -1);
        for (int j = 0; j < txs.length; j++) {
            if (j > 0) out.append(",");
            String[] f = txs[j].split("[:>]", -1);
            out.append("{\"amount\":").append(f[2]);
            if (!f[0].equals("COINBASE"))
                out.append(",\"fee\":").append(f[3]);
            out.append(",\"nonce\":").append(f[4])
               .append(",\"pubkey\":\"").append(f[6])
               .append("\",\"recipient\":\"").append(f[1])
               .append("\",\"sender\":\"").append(f[0])
               .append("\",\"sig\":[");
            if (!f[5].isEmpty()) {
                String[] sig = f[5].split(",", -1);
                for (int k = 0; k < sig.length; k++) {
                    if (k > 0) out.append(",");
                    out.append("\"").append(sig[k]).append("\"");
                }
            }
            out.append("],\"txid\":\"").append(txid(txs[j]))
               .append("\"}");
        }
        out.append("]}");
        return out.length();
    }

    /** Validasi konsensus penuh rantai internal, termasuk fee. */
    public static boolean validate(List<String[]> blocks) {
        try {
            if (blocks.isEmpty()) return false;
            Map<String, Long> bal = new HashMap<>(), nonces = new HashMap<>();
            Maturity.Tracker maturity = new Maturity.Tracker();
            Set<String> seenTxids = new HashSet<>();
            for (int i = 0; i < blocks.size(); i++) {
                String[] b = blocks.get(i);
                if (b.length != 7 || Integer.parseInt(b[0]) != i) return false;
                long ts = Long.parseLong(b[5]), nonce = Long.parseLong(b[3]);
                int diff = Integer.parseInt(b[6]);
                if (diff < 3 || diff > 8 || nonce < 0 || ts < GENESIS_TS)
                    return false;
                if (ts > System.currentTimeMillis() / 1000 + 7200) return false;
                if (i == 0 && !b[2].equals(GENESIS_HASH)) return false;
                if (i > 0 && !b[1].equals(blocks.get(i - 1)[2])) return false;
                if (i > 0) {
                    List<Long> prev = new ArrayList<>();
                    for (int j = Math.max(0, i - 11); j < i; j++)
                        prev.add(Long.parseLong(blocks.get(j)[5]));
                    java.util.Collections.sort(prev);
                    if (ts <= prev.get(prev.size() / 2)) return false;
                    if (!timewarpRuleOk(i, ts,
                            Long.parseLong(blocks.get(i - 1)[5])))
                        return false;
                    int expect;
                    if (i < 11 || i % 10 != 1) {
                        expect = Integer.parseInt(blocks.get(i - 1)[6]);
                    } else {
                        long elapsed = Long.parseLong(blocks.get(i - 1)[5])
                                - Long.parseLong(blocks.get(i - 10)[5]);
                        expect = Integer.parseInt(blocks.get(i - 1)[6]);
                        if (elapsed < 270) expect++;
                        else if (elapsed > 1080) expect--;
                        expect = Math.max(3, Math.min(8, expect));
                    }
                    if (diff != expect) return false;
                }
                if (!blockHash(i, b[1], nonce, b[4], ts, diff).equals(b[2]))
                    return false;
                if (!b[2].startsWith(ZERO64.substring(0, diff))) return false;
                maturity.beginBlock(i);
                String[] txs = b[4].split(";", -1);
                if (txs.length < 1 || txs.length > 100) return false;
                if (canonicalBlockSize(b) > MAX_BLOCK_BYTES) return false;
                long totalFees = 0;
                for (int j = 0; j < txs.length; j++) {
                    String[] f = txs[j].split("[:>]", -1);
                    if (f.length != 7) return false;
                    long amt = Long.parseLong(f[2]);
                    long tn = Long.parseLong(f[4]);
                    if (!seenTxids.add(txid(txs[j]))) return false;
                    if (j == 0) {
                        // Coinbase tanpa fee: kolom fee, sig, dan pubkey
                        // kosong. Jumlahnya diperiksa sesudah total fee
                        // blok diketahui, di bawah.
                        if (!f[0].equals("COINBASE") || tn != i
                                || !f[3].isEmpty() || !f[5].isEmpty()
                                || !f[6].isEmpty()) return false;
                        if (i > 0 && !Crypto.validAddress(f[1])) return false;
                        // coinbase dikreditkan SESUDAH tx blok ini (sama
                        // seperti node): reward + fee tidak bisa
                        // dibelanjakan di blok yang sama
                    } else {
                        if (f[0].equals("COINBASE")
                                || !Crypto.validAddress(f[0])
                                || !Crypto.validAddress(f[1])) return false;
                        long fee = Long.parseLong(f[3]);
                        if (amt <= 0 || amt > Amount.MAX_LI || tn < 0)
                            return false;
                        if (!Fee.validFee(fee)) return false;
                        if (!P2pClient.isLowerHex(f[6], 66)
                                || !Crypto.addressOf(f[6]).equals(f[0]))
                            return false;
                        String[] sig = f[5].split(",", -1);
                        if (sig.length != 2 || !Crypto.verify(f[6],
                                unhex(txid(txs[j])), sig[0], sig[1]))
                            return false;
                        if (tn != nonces.getOrDefault(f[0], 0L)) return false;
                        // Hanya saldo matang yang bisa dibelanjakan, dan
                        // harus menutup amount + fee sekaligus.
                        long spendable = maturity.spendable(f[0],
                                bal.getOrDefault(f[0], 0L));
                        if (spendable < amt + fee) return false;
                        bal.put(f[0], bal.get(f[0]) - amt - fee);
                        bal.put(f[1], bal.getOrDefault(f[1], 0L) + amt);
                        nonces.put(f[0], tn + 1);
                        totalFees += fee;
                    }
                }
                String[] cb = txs[0].split("[:>]", -1);
                long cbAmt = Long.parseLong(cb[2]);
                // Coinbase persis imbalan terjadwal + total fee blok:
                // digelembungkan maupun fee ditahan sama-sama ditolak.
                if (cbAmt != blockReward(i) + totalFees) return false;
                bal.put(cb[1], bal.getOrDefault(cb[1], 0L) + cbAmt);
                maturity.creditCoinbase(cb[1], i, cbAmt);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
