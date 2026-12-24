// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Tes client P2P wallet melawan node P2P Python lokal.
 * Argumen: host port alamatPenerima. Wallet tes memakai private key = 1
 * (kunci tes publik) yang sudah dibiayai blok lokal oleh skrip tes.
 */
public class TestP2p {
    public static void main(String[] a) throws Exception {
        String host = a[0];
        int port = Integer.parseInt(a[1]);
        String recipient = a[2];

        // parser ketat: duplicate key dan float harus ditolak
        expectReject("{\"a\":1,\"a\":2}");
        expectReject("{\"a\":1.5}");
        expectReject("{\"a\":1} sampah");
        System.out.println("parser ketat OK (duplicate key, float, sampah ditolak)");

        BigInteger priv = BigInteger.ONE;
        String pub = Crypto.pubHex(priv);
        String address = Crypto.addressOf(pub);
        System.out.println("alamat wallet tes: " + address);

        if (host.equals("offline")) {
            // Mode tanpa socket: cetak tx bertanda tangan persis seperti yang
            // dikirim wallet, untuk dibuktikan diterima node P2P Python asli.
            long amount = 12345, nonce = 0;
            String canon = "{\"amount\":" + amount + ",\"nonce\":" + nonce + ",\"pubkey\":\"" + pub
                    + "\",\"recipient\":\"" + recipient + "\",\"sender\":\"" + address + "\"}";
            byte[] digest = Crypto.sha256(Crypto.sha256(canon.getBytes(StandardCharsets.UTF_8)));
            String[] sig = Crypto.sign(priv, digest);
            System.out.println("TXID=" + Crypto.hex(digest));
            System.out.println("TXJSON={\"sender\":\"" + address + "\",\"recipient\":\"" + recipient
                    + "\",\"amount\":" + amount + ",\"nonce\":" + nonce + ",\"pubkey\":\"" + pub
                    + "\",\"sig\":[\"" + sig[0] + "\",\"" + sig[1] + "\"],\"txid\":\""
                    + Crypto.hex(digest) + "\"}");
            System.out.println("P2P WALLET OFFLINE OK");
            return;
        }

        try (P2pClient peer = new P2pClient(host, port)) {
            peer.connect(0, "0".repeat(64));
            System.out.println("handshake OK, tinggi peer=" + peer.peerHeight + " tip=" + peer.peerTip);
            if (!peer.ping()) throw new AssertionError("ping/pong gagal");
            System.out.println("ping/pong OK");

            List<Object> chain = peer.getChain();
            if (chain.size() < 2) throw new AssertionError("rantai lokal harus >= 2 blok");
            Map<?, ?> genesis = (Map<?, ?>) chain.get(0);
            if (!"00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18"
                    .equals(genesis.get("hash")))
                throw new AssertionError("hash genesis tidak cocok");
            System.out.println("get_chain OK, " + chain.size() + " blok, genesis cocok");

            // saldo lokal dari rantai: coinbase blok 1 ke wallet tes = 50000 li
            long balance = 0;
            for (Object bo : chain) {
                for (Object to : (List<?>) ((Map<?, ?>) bo).get("txs")) {
                    Map<?, ?> t = (Map<?, ?>) to;
                    long amt = (Long) t.get("amount");
                    if (address.equals(t.get("sender"))) balance -= amt;
                    if (address.equals(t.get("recipient"))) balance += amt;
                }
            }
            if (balance != 50000) throw new AssertionError("saldo lokal harus 50000, dapat " + balance);
            System.out.println("saldo lokal OK: " + balance + " li");

            long amount = 12345, nonce = 0;
            String canon = "{\"amount\":" + amount + ",\"nonce\":" + nonce + ",\"pubkey\":\"" + pub
                    + "\",\"recipient\":\"" + recipient + "\",\"sender\":\"" + address + "\"}";
            byte[] digest = Crypto.sha256(Crypto.sha256(canon.getBytes(StandardCharsets.UTF_8)));
            String txid = Crypto.hex(digest);
            String[] sig = Crypto.sign(priv, digest);
            String txJson = "{\"sender\":\"" + address + "\",\"recipient\":\"" + recipient
                    + "\",\"amount\":" + amount + ",\"nonce\":" + nonce + ",\"pubkey\":\"" + pub
                    + "\",\"sig\":[\"" + sig[0] + "\",\"" + sig[1] + "\"],\"txid\":\"" + txid + "\"}";
            if (!peer.sendTx(txJson, txid))
                throw new AssertionError("tx tidak masuk mempool node");
            System.out.println("kirim tx P2P OK, txid " + txid + " ada di mempool node");

            // tx yang sama dikirim ulang tidak boleh dobel di mempool
            peer.sendTx(txJson, txid);
            int count = 0;
            for (Object o : peer.getMempool())
                if (txid.equals(((Map<?, ?>) o).get("txid"))) count++;
            if (count != 1) throw new AssertionError("tx dobel di mempool: " + count);
            System.out.println("anti-dobel mempool OK");
        }
        System.out.println("P2P WALLET OK");
    }

    static void expectReject(String json) throws Exception {
        try {
            new P2pClient.Json(json).parse();
            throw new AssertionError("harus ditolak: " + json);
        } catch (java.io.IOException expected) {
            // ditolak seperti yang diharapkan
        }
    }
}
