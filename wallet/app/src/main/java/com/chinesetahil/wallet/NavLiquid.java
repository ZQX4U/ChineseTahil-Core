// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

/** Logika murni geser toolbar Liquid Glass, bisa dites tanpa Android. */
public final class NavLiquid {
    private NavLiquid() {}

    public static int indexFromX(float x, float width, int count) {
        if (width <= 0 || count <= 0) return 0;
        int i = (int) (x / (width / count));
        return Math.max(0, Math.min(count - 1, i));
    }

    /** Pusat penanda mengikuti jari, dijepit di dalam toolbar. */
    public static float clampCenter(float x, float width, int count) {
        if (width <= 0 || count <= 0) return 0;
        float half = width / count / 2f;
        return Math.max(half, Math.min(width - half, x));
    }

    /**
     * Regangan cairan dari kecepatan geser: makin cepat jari bergerak,
     * penanda makin meregang memanjang (maks 1,45x) seperti air tertarik.
     */
    public static float stretch(float dxPerEvent, float tabWidth) {
        if (tabWidth <= 0) return 1f;
        float s = 1f + Math.min(0.45f, Math.abs(dxPerEvent) / tabWidth * 0.9f);
        return s;
    }

    /** Saat meregang memanjang, cairan menipis vertikal. */
    public static float squash(float stretch) {
        return 1f - (stretch - 1f) * 0.45f;
    }

    /** Tab tujuan saat jari dilepas: terdekat dari pusat penanda. */
    public static int settleIndex(float center, float width, int count) {
        return indexFromX(center, width, count);
    }
}
