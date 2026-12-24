// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

import com.chinesetahil.wallet.NavLiquid;
public class TestNavLiquid {
    static void ok(boolean b, String m) { if (!b) throw new AssertionError(m); }
    public static void main(String[] a) {
        ok(NavLiquid.indexFromX(10, 400, 4) == 0, "tab0");
        ok(NavLiquid.indexFromX(150, 400, 4) == 1, "tab1");
        ok(NavLiquid.indexFromX(399, 400, 4) == 3, "tab3");
        ok(NavLiquid.indexFromX(-50, 400, 4) == 0, "clamp kiri");
        ok(NavLiquid.indexFromX(999, 400, 4) == 3, "clamp kanan");
        ok(NavLiquid.clampCenter(0, 400, 4) == 50f, "pusat min");
        ok(NavLiquid.clampCenter(400, 400, 4) == 350f, "pusat maks");
        ok(NavLiquid.clampCenter(200, 400, 4) == 200f, "pusat tengah");
        ok(NavLiquid.stretch(0, 100) == 1f, "diam tidak meregang");
        ok(NavLiquid.stretch(20, 100) > 1.1f, "geser meregang");
        ok(NavLiquid.stretch(10000, 100) <= 1.45f, "regangan dibatasi");
        ok(NavLiquid.squash(1.45f) < 1f, "meregang menipis");
        ok(NavLiquid.settleIndex(260, 400, 4) == 2, "menetap tab2");
        System.out.println("NAV LIQUID OK");
    }
}
