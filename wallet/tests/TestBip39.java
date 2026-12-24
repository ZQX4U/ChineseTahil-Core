// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

import com.chinesetahil.wallet.*;
import java.math.BigInteger;
public class TestBip39 {
    public static void main(String[] a) {
        String m = Bip39.fromEntropy(new byte[16]);
        assertEq(m, "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about");
        if (!Bip39.valid(m)) throw new AssertionError("valid");
        if (Bip39.valid(m.replace("about", "zoo"))) throw new AssertionError("checksum harus gagal");
        // vektor BIP39: seed dari mnemonic di atas, passphrase kosong
        String seedHex = Crypto.hex(Bip39.seed(m));
        assertEq(seedHex, "5eb00bbddcf069084889a8ab9155568165f5c453ccb85e70811aaed6f6da5fc19a5ac40b389cd370d086206dec8aa6c43daea6690f20ad3d8d48b2d2ce9e38e4");
        BigInteger p1 = Bip39.derivePriv(m), p2 = Bip39.derivePriv(m);
        if (!p1.equals(p2)) throw new AssertionError("derivasi harus deterministik");
        if (p1.signum() <= 0 || p1.bitLength() > 256) throw new AssertionError("rentang kunci");
        System.out.println("alamat turunan seed tes: " + Crypto.addressOf(Crypto.pubHex(p1)));
        // PBKDF2-HMAC-SHA256 manual diuji di Python terhadap hashlib (vektor RFC 7914)
        System.out.println("BIP39 OK");
    }
    static void assertEq(String a, String b) {
        if (!a.equals(b)) throw new AssertionError(a + " != " + b);
    }
}
