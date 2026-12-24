// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

/** Tes coinbase maturity 100 blok seperti Bitcoin. */
public class TestMaturity {
    public static void main(String[] a) {
        // coinbase blok 1: belum matang di blok 100, matang di blok 101
        if (Maturity.isMature(1, 100)) throw new AssertionError("blok 100 harus belum matang");
        if (!Maturity.isMature(1, 101)) throw new AssertionError("blok 101 harus matang");
        if (Maturity.isMature(0, 99)) throw new AssertionError("genesis blok 99 belum matang");
        if (!Maturity.isMature(0, 100)) throw new AssertionError("genesis blok 100 matang");
        System.out.println("batas N+100 OK");

        Maturity.Tracker t = new Maturity.Tracker();
        String miner = "CTminer", other = "CTother";
        long balMiner = 0;
        // blok 1: coinbase 50000 ke miner, dikreditkan sesudah tx blok itu
        t.beginBlock(1);
        balMiner += 50000;
        t.creditCoinbase(miner, 1, 50000);
        // blok 2..100: belum bisa dibelanjakan sama sekali
        for (int h = 2; h <= 100; h++) {
            t.beginBlock(h);
            if (t.spendable(miner, balMiner) != 0)
                throw new AssertionError("blok " + h + " spendable harus 0");
        }
        System.out.println("coinbase terkunci blok 2-100 OK");
        // blok 101: matang, bisa dibelanjakan penuh
        t.beginBlock(101);
        if (t.spendable(miner, balMiner) != 50000)
            throw new AssertionError("blok 101 spendable harus 50000");
        balMiner -= 50000; // belanjakan semua ke other (dana biasa, tidak terkunci)
        if (t.spendable(miner, balMiner) != 0)
            throw new AssertionError("sesudah belanja spendable harus 0");
        System.out.println("matang dan bisa dibelanjakan di blok 101 OK");

        // campuran: saldo biasa 7000 + coinbase baru 50000 di blok 102
        balMiner += 7000;
        t.beginBlock(102);
        balMiner += 50000;
        t.creditCoinbase(miner, 102, 50000);
        t.beginBlock(103);
        if (t.spendable(miner, balMiner) != 7000)
            throw new AssertionError("campuran: spendable harus 7000, dapat "
                    + t.spendable(miner, balMiner));
        if (t.locked(miner) != 50000) throw new AssertionError("locked harus 50000");
        if (t.locked(other) != 0) throw new AssertionError("alamat lain tidak terkunci");
        t.beginBlock(202);
        if (t.spendable(miner, balMiner) != 57000)
            throw new AssertionError("blok 202 semua matang harus 57000");
        System.out.println("campuran saldo biasa + coinbase terkunci OK");
        System.out.println("MATURITY OK");
    }
}
