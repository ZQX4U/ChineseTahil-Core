// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

import com.chinesetahil.wallet.*;
import java.math.BigInteger;
import java.util.*;

public class TestAccounts {
    public static void main(String[] a) {
        String m = Bip39.fromEntropy(new byte[16]);

        // Akun 0 harus sama persis dengan jalur lama (alamat tidak berubah)
        BigInteger old = Bip39.derivePriv(m);
        BigInteger acct0 = Bip39.derivePriv(m, 0);
        if (!old.equals(acct0)) throw new AssertionError("akun 0 berubah dari jalur lama");

        // Multi-akun: deterministik, alamat valid, semua berbeda
        Set<String> addrs = new HashSet<>();
        for (int i = 0; i < 5; i++) {
            BigInteger p = Bip39.derivePriv(m, i);
            if (!p.equals(Bip39.derivePriv(m, i)))
                throw new AssertionError("akun " + i + " tidak deterministik");
            String addr = Crypto.addressOf(Crypto.pubHex(p));
            if (!Crypto.validAddress(addr))
                throw new AssertionError("alamat akun " + i + " tidak valid: " + addr);
            if (!addrs.add(addr)) throw new AssertionError("alamat akun dobel: " + addr);
            System.out.println("akun " + (i + 1) + ": " + addr);
        }
        // Seed berbeda -> akun sama nomor, alamat berbeda
        String m2 = Bip39.fromEntropy(new byte[]{
            1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16});
        String other = Crypto.addressOf(Crypto.pubHex(Bip39.derivePriv(m2, 0)));
        if (addrs.contains(other)) throw new AssertionError("seed beda alamat sama");

        // Nomor akun di luar rentang ditolak
        for (int bad : new int[]{-1, Bip39.MAX_ACCOUNTS, 999}) {
            try {
                Bip39.derivePriv(m, bad);
                throw new AssertionError("akun " + bad + " harus ditolak");
            } catch (IllegalArgumentException expected) {}
        }

        // Kontak
        String addrA = Crypto.addressOf(Crypto.pubHex(Bip39.derivePriv(m, 1)));
        String addrB = Crypto.addressOf(Crypto.pubHex(Bip39.derivePriv(m, 2)));
        Contacts c = new Contacts();
        if (c.add("Budi", addrA) != null) throw new AssertionError("tambah kontak gagal");
        if (c.add("Ani", addrB) != null) throw new AssertionError("tambah kontak 2 gagal");
        if (c.size() != 2) throw new AssertionError("ukuran kontak");
        if (c.add("Budi Lagi", addrA) == null) throw new AssertionError("alamat dobel harus ditolak");
        if (c.add("budi", addrB) == null) throw new AssertionError("nama dobel harus ditolak");
        if (c.add("Rusak", "CTbukanalamat") == null) throw new AssertionError("alamat rusak harus ditolak");
        if (c.add("Rusak", "bukan CT sama sekali") == null) throw new AssertionError("alamat non-CT harus ditolak");
        if (c.add("", addrB) == null) throw new AssertionError("nama kosong harus ditolak");
        if (c.add("Nama\tjahat\nbaris", addrB) == null && c.byAddress(addrB) == null)
            throw new AssertionError("nama ber-tab harus dibersihkan atau ditolak");
        // urut abjad
        if (!c.all().get(0).name.equals("Ani")) throw new AssertionError("kontak tidak urut abjad");
        // serialize -> parse pulih utuh
        Contacts back = Contacts.parse(c.serialize());
        if (back.size() != 2) throw new AssertionError("parse kontak tidak utuh");
        if (back.byAddress(addrA) == null || !back.byAddress(addrA).name.equals("Budi"))
            throw new AssertionError("kontak Budi hilang sesudah parse");
        // data korup tidak membuat parse gagal
        Contacts corrupt = Contacts.parse("baris rusak\nNama\tCTrusak\n\t\nBudi\t" + addrA + "\n");
        if (corrupt.size() != 1) throw new AssertionError("parse korup: " + corrupt.size());
        if (Contacts.parse(null).size() != 0) throw new AssertionError("parse null");
        // hapus
        if (!back.remove(addrA) || back.size() != 1) throw new AssertionError("hapus kontak");
        if (back.remove(addrA)) throw new AssertionError("hapus dua kali harus false");

        System.out.println("ACCOUNTS+CONTACTS OK");
    }
}
