// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tes klien enkripsi P2P enc1 wallet Android.
 * Tanpa argumen: unit (HKDF vektor RFC 5869, roundtrip dua pihak,
 * replay/tamper/counter lompat ditolak, peerEpk rusak = teks biasa).
 * Dengan argumen host port: interoperabilitas melawan node C++
 * lokal terisolasi (handshake terenkripsi, ping, get_chain genesis).
 */
public class TestEnc1 {
    public static void main(String[] a) throws Exception {
        unit();
        if (a.length >= 2) interop(a[0], Integer.parseInt(a[1]));
        System.out.println("ENC1 WALLET OK");
    }

    static void unit() throws Exception {
        // HKDF-SHA256 vektor uji RFC 5869 kasus 1 (32 byte pertama)
        byte[] ikm = new byte[22];
        java.util.Arrays.fill(ikm, (byte) 0x0b);
        byte[] salt = P2pClient.EncSession.unhex(
                "000102030405060708090a0b0c");
        byte[] info = P2pClient.EncSession.unhex("f0f1f2f3f4f5f6f7f8f9");
        String okm = P2pClient.EncSession.hexLower(
                P2pClient.EncSession.hkdfSha256(ikm, salt, info));
        check(okm.equals(
                "3cb25f25faacd57a90434f64d0362f2a"
                + "2d2d0a90cf1a5a4c5db02d56ecc4c5bf"),
                "HKDF RFC5869: " + okm);

        P2pClient.EncSession.Ephemeral ea = P2pClient.EncSession.generate();
        P2pClient.EncSession.Ephemeral eb = P2pClient.EncSession.generate();
        check(ea != null && eb != null, "X25519 JCA tersedia");
        check(P2pClient.isLowerHex(ea.pubHex(), 64), "epk hex kecil 64");
        P2pClient.EncSession initiator = ea.derive(
                P2pClient.EncSession.unhex(eb.pubHex()), true);
        P2pClient.EncSession responder = eb.derive(
                P2pClient.EncSession.unhex(ea.pubHex()), false);
        check(initiator != null && responder != null, "derive dua pihak");

        // initiator -> responder counter 0, lalu 1
        String f0 = initiator.encryptFrame("{\"type\":\"ping\"}");
        check(f0.startsWith("{\"type\":\"enc\",\"n\":0,\"ct\":\""),
                "bentuk frame enc: " + f0);
        check(responder.decryptFrame(parse(f0)).equals("{\"type\":\"ping\"}"),
                "roundtrip i2r counter 0");
        // replay frame yang sama ditolak
        expectReject(() -> responder.decryptFrame(parse(f0)), "replay");
        String f1 = initiator.encryptFrame("{\"type\":\"get_mempool\"}");
        check(responder.decryptFrame(parse(f1))
                .equals("{\"type\":\"get_mempool\"}"), "roundtrip i2r 1");

        // responder -> initiator counter 0
        String r0 = responder.encryptFrame(
                "{\"type\":\"verack\",\"magic\":\"CTAHIL\"}");
        check(initiator.decryptFrame(parse(r0))
                .equals("{\"type\":\"verack\",\"magic\":\"CTAHIL\"}"),
                "roundtrip r2i counter 0");

        // tamper ciphertext ditolak, counter tidak maju
        String f2 = initiator.encryptFrame("{\"type\":\"ping\"}");
        Map<String, Object> tampered = parse(f2);
        String ct = (String) tampered.get("ct");
        tampered.put("ct", (ct.charAt(0) == 'A' ? 'B' : 'A')
                + ct.substring(1));
        expectReject(() -> responder.decryptFrame(tampered), "tamper ct");
        check(responder.decryptFrame(parse(f2)).equals("{\"type\":\"ping\"}"),
                "frame sah sesudah tamper tetap diterima");

        // counter lompat, frame teks biasa, field ekstra ditolak
        String f3 = initiator.encryptFrame("{\"type\":\"ping\"}");
        String f4 = initiator.encryptFrame("{\"type\":\"ping\"}");
        expectReject(() -> responder.decryptFrame(parse(f4)),
                "counter lompat");
        check(responder.decryptFrame(parse(f3)).equals("{\"type\":\"ping\"}"),
                "counter urut sesudah lompatan ditolak");
        expectReject(() -> responder.decryptFrame(
                parse("{\"type\":\"ping\"}")), "teks biasa sesudah enc");
        Map<String, Object> extra = parse(f4);
        extra.put("x", 1L);
        expectReject(() -> responder.decryptFrame(extra), "field ekstra");
        check(responder.decryptFrame(parse(f4)).equals("{\"type\":\"ping\"}"),
                "frame sah sesudah field ekstra ditolak");

        // peerEpk: sah hanya caps enc1 + epk hex kecil 64
        check(P2pClient.EncSession.peerEpk(version(
                List.of("range", "enc1"), "a".repeat(64))) != null,
                "peerEpk sah");
        check(P2pClient.EncSession.peerEpk(version(
                List.of("range"), "a".repeat(64))) == null,
                "peerEpk tanpa caps enc1 = teks biasa");
        check(P2pClient.EncSession.peerEpk(version(
                List.of("enc1"), "A".repeat(64))) == null,
                "peerEpk huruf besar = teks biasa");
        check(P2pClient.EncSession.peerEpk(version(
                List.of("enc1"), "abc")) == null,
                "peerEpk pendek = teks biasa");
        Map<String, Object> noEpk = new LinkedHashMap<>();
        noEpk.put("caps", List.of("enc1"));
        check(P2pClient.EncSession.peerEpk(noEpk) == null,
                "peerEpk tanpa epk = teks biasa");
        // epk titik orde rendah (nol) gagal derive -> teks biasa
        check(ea.derive(new byte[32], true) == null,
                "epk nol orde rendah ditolak");
        System.out.println("enc1 unit OK (HKDF, roundtrip, replay, "
                + "tamper, counter, peerEpk)");
    }

    static void interop(String host, int port) throws Exception {
        try (P2pClient peer = new P2pClient(host, port)) {
            peer.connect(0, "0".repeat(64));
            check(peer.encrypted(),
                    "handshake melawan node C++ harus terenkripsi enc1");
            System.out.println("handshake enc1 OK, tinggi peer="
                    + peer.peerHeight);
            check(peer.ping(), "ping/pong terenkripsi");
            List<Object> chain = peer.getChain();
            check(!chain.isEmpty(), "get_chain terenkripsi tidak kosong");
            Map<?, ?> genesis = (Map<?, ?>) chain.get(0);
            check("00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294"
                    .concat("a6c62134ed18").equals(genesis.get("hash")),
                    "genesis cocok lewat enc1");
            check(peer.getMempool() != null, "get_mempool terenkripsi");
            System.out.println("interop node C++ OK: " + chain.size()
                    + " blok lewat enc1");
        }
    }

    static Map<String, Object> version(List<String> caps, String epk) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("caps", caps);
        v.put("epk", epk);
        return v;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> parse(String json) throws Exception {
        return (Map<String, Object>) new P2pClient.Json(json).parse();
    }

    interface Throwing { void run() throws Exception; }

    static void expectReject(Throwing r, String name) throws Exception {
        try {
            r.run();
        } catch (java.io.IOException expected) {
            return;
        }
        throw new AssertionError("harus ditolak: " + name);
    }

    static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("GAGAL: " + name);
    }
}
