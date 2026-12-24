// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * Coinbase maturity seperti Bitcoin: reward coinbase blok N baru bisa
 * dibelanjakan di blok N+100. Model akun ChineseTahil melacaknya sebagai
 * lot terkunci per alamat; saldo bisa dibelanjakan = total saldo dikurangi
 * coinbase yang belum matang. Dana hasil transaksi biasa tidak terkunci.
 */
public final class Maturity {
    public static final int COINBASE_MATURITY = 100;

    private Maturity() {}

    /** True bila coinbase blok coinbaseHeight boleh dibelanjakan di spendHeight. */
    public static boolean isMature(long coinbaseHeight, long spendHeight) {
        return spendHeight >= coinbaseHeight + COINBASE_MATURITY;
    }

    /** Pelacak lot coinbase terkunci selama validasi rantai blok demi blok. */
    public static final class Tracker {
        private final Map<String, ArrayDeque<long[]>> lots = new HashMap<>();
        private final Map<String, Long> lockedSum = new HashMap<>();
        // Blok terbukanya lot terkunci paling awal. Selama height belum
        // mencapainya, beginBlock tidak perlu memindai semua alamat
        // (dulu O(jumlah alamat) per blok selama validasi rantai).
        private long nextUnlock = Long.MAX_VALUE;

        /** Lot yang blok terbukanya sudah tercapai menjadi matang. */
        public void beginBlock(long height) {
            if (height < nextUnlock) return;
            nextUnlock = Long.MAX_VALUE;
            java.util.Iterator<Map.Entry<String, ArrayDeque<long[]>>> it =
                    lots.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, ArrayDeque<long[]>> e = it.next();
                ArrayDeque<long[]> q = e.getValue();
                while (!q.isEmpty() && q.peek()[0] <= height) {
                    lockedSum.put(e.getKey(),
                            lockedSum.getOrDefault(e.getKey(), 0L) - q.poll()[1]);
                }
                if (q.isEmpty()) it.remove();
                else nextUnlock = Math.min(nextUnlock, q.peek()[0]);
            }
        }

        public void creditCoinbase(String address, long height, long amount) {
            long unlock = height + COINBASE_MATURITY;
            lots.computeIfAbsent(address, k -> new ArrayDeque<>())
                    .add(new long[]{unlock, amount});
            if (unlock < nextUnlock) nextUnlock = unlock;
            lockedSum.put(address, lockedSum.getOrDefault(address, 0L) + amount);
        }

        public long locked(String address) {
            return lockedSum.getOrDefault(address, 0L);
        }

        public long spendable(String address, long totalBalance) {
            return totalBalance - locked(address);
        }
    }
}
