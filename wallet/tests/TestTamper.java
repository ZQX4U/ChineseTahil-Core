// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
package com.chinesetahil.wallet;
// Tes tamper/brute-force format Vault: bit flip, password salah,
// iterasi digelembungkan, format rusak. Semua harus null, tidak crash.
public class TestTamper {
    static int fail = 0;
    static void check(String name, boolean ok) {
        System.out.println((ok ? "LOLOS " : "GAGAL ") + name); if (!ok) fail++;
    }
    public static void main(String[] a) {
        String pw = "kata sandi panjang tes";
        String stored = Vault.encrypt(pw, "rahasia-tes-123");
        check("password benar membuka", "rahasia-tes-123".equals(Vault.decrypt(pw, stored)));
        check("password salah ditolak", Vault.decrypt("salah total sekali", stored) == null);
        check("PIN 6 angka tidak membuka password wallet", Vault.decrypt("123456", stored) == null);
        String[] p = stored.split(":");
        for (int i = 2; i < p.length; i++) {
            String[] q = p.clone();
            char c = q[i].charAt(0); q[i] = (c == 'A' ? 'B' : 'A') + q[i].substring(1);
            check("tamper bagian " + i + " ditolak", Vault.decrypt(pw, String.join(":", q)) == null);
        }
        String[] q = p.clone(); q[1] = "1000000";
        long t0 = System.currentTimeMillis();
        check("iterasi digelembungkan 1jt ditolak cepat",
              Vault.decrypt(pw, String.join(":", q)) == null && System.currentTimeMillis() - t0 < 2000);
        q = p.clone(); q[1] = "1";
        check("iterasi diturunkan ditolak", Vault.decrypt(pw, String.join(":", q)) == null);
        check("format sampah ditolak", Vault.decrypt(pw, "bukan:format:valid:sama:sekali:ya") == null);
        check("format kosong ditolak", Vault.decrypt(pw, "") == null);
        check("null ditolak", Vault.decrypt(null, stored) == null && Vault.decrypt(pw, null) == null);
        String fb = Vault.encryptFallback(pw, "rahasia-tes-123");
        check("fallback password benar membuka", "rahasia-tes-123".equals(Vault.decrypt(pw, fb)));
        String[] f = fb.split(":"); f[2] = (f[2].charAt(0) == 'A' ? 'B' : 'A') + f[2].substring(1);
        check("fallback tamper ditolak", Vault.decrypt(pw, String.join(":", f)) == null);
        // brute force kecil: 200 tebakan password umum tidak ada yang membuka
        boolean opened = false;
        for (int i = 0; i < 200; i++)
            if (Vault.decrypt("tebakan" + i + "panjang", stored) != null) opened = true;
        check("brute force 200 tebakan gagal semua", !opened);
        System.out.println(fail == 0 ? "TAMPER OK" : "TAMPER GAGAL " + fail);
        System.exit(fail == 0 ? 0 : 1);
    }
}
