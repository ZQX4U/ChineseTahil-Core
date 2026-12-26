// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Client P2P ChineseTahil gaya Bitcoin: wallet menyambung langsung ke node
 * lewat TCP port 8334, tanpa URL/HTTPS. Satu pesan JSON per baris.
 *
 * Handshake: kirim version (magic CTAHIL, versi protokol, tinggi blok,
 * hash tip), terima version + verack peer. Sesudah itu get_chain/chain,
 * get_mempool/mempool, tx, ping/pong.
 *
 * Enkripsi opsional "enc1" persis node C++ (src/p2p.h): version
 * menawarkan caps enc1 + epk X25519 ephemeral (hex kecil 64); bila
 * peer membalas enc1+epk sah, kunci per arah diturunkan ECDH +
 * HKDF-SHA256 dan semua frame sesudah version adalah
 * {"type":"enc","n":counter,"ct":base64(ciphertext||tag16)}
 * AES-256-GCM, counter wajib berurutan mulai 0. Peer lama (tanpa
 * enc1/epk sah) dan HP lama tanpa X25519 JCA (Android &lt; 13)
 * jatuh ke teks biasa persis perilaku lama. Ini enkripsi
 * oportunistik tanpa identitas node: melindungi dari penyadap
 * pasif, bukan MITM aktif yang mengganti epk. Kriptografi standar
 * JCA (X25519/AES-GCM/HmacSHA256), bukan algoritma buatan sendiri.
 *
 * Kelas ini murni Java (tanpa Android) supaya bisa dites di desktop
 * melawan node P2P Python lokal. Parser JSON-nya ketat: duplicate key,
 * angka non-bulat, dan sisa sampah sesudah objek ditolak, sama seperti node.
 */
public class P2pClient implements AutoCloseable {
    public static final String SEED_HOST = "node.zqx4u.biz.id";
    public static final int P2P_PORT = 8334;
    static final String MAGIC = "CTAHIL";
    static final int PROTOCOL_VERSION = 1;
    static final int MAX_MSG_BYTES = 10 * 1024 * 1024;
    static final int READ_TIMEOUT_MS = 15000;
    // Batas total satu pesan: peer yang meneteskan byte pelan-pelan
    // (slow-drip) tidak boleh menahan thread sinkronisasi selamanya,
    // karena SoTimeout per-read selalu reset tiap ada byte masuk.
    // Deadline awal 60 detik, lalu diperpanjang sebanding data yang
    // benar-benar mengalir (1 detik per 16 KB), jadi unduhan rantai
    // besar lewat koneksi lambat tapi jalan tetap bisa selesai.
    static final long MSG_DEADLINE_MS = 60000;

    private final String host;
    private final int port;
    private Socket socket;
    private InputStream in;
    private OutputStream out;
    private byte[] pending = new byte[0];
    private EncSession enc;  // null = teks biasa (peer/HP lama)
    private boolean reachedPeer;  // version peer sudah terbaca
    public long peerHeight = -1;
    public String peerTip = null;

    /** True bila sesi P2P ini terenkripsi enc1. */
    public boolean encrypted() { return enc != null; }

    public P2pClient(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public static P2pClient seed() {
        return new P2pClient(SEED_HOST, P2P_PORT);
    }

    /** Sambung + handshake version/verack. Lempar IOException bila gagal/nakal. */
    public void connect(long myHeight, String myTip) throws IOException {
        try {
            doConnect(myHeight, myTip, true);
        } catch (IOException | RuntimeException e) {
            boolean retryPlain = reachedPeer;
            close();  // jangan tinggalkan socket terbuka bila handshake gagal
            // Peer terjangkau tetapi negosiasi enc1 gagal (mis. epk
            // orde rendah / frame verack rusak): satu kali ulang teks
            // biasa persis perilaku lama, jangan gagal sinkron total.
            // Peer tidak terjangkau tidak diulang (timeout dobel).
            if (!retryPlain) throw e;
            try {
                doConnect(myHeight, myTip, false);
            } catch (IOException | RuntimeException e2) {
                close();
                throw e2;
            }
        }
    }

    private void doConnect(long myHeight, String myTip, boolean offerEnc)
            throws IOException {
        reachedPeer = false;
        enc = null;
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), 8000);
        socket.setSoTimeout(READ_TIMEOUT_MS);
        socket.setTcpNoDelay(true);
        in = socket.getInputStream();
        out = socket.getOutputStream();
        pending = new byte[0];
        EncSession.Ephemeral mine = offerEnc ? EncSession.generate() : null;
        // port 0: wallet tidak mendengarkan, jangan diiklankan sebagai peer
        String versionJson = "{\"type\":\"version\",\"magic\":\"" + MAGIC
                + "\",\"version\":" + PROTOCOL_VERSION + ",\"height\":" + myHeight
                + ",\"tip\":\"" + myTip + "\",\"port\":0";
        if (mine != null)
            versionJson += ",\"caps\":[\"range\",\"peers\",\"orphan\",\"enc1\"]"
                    + ",\"epk\":\"" + mine.pubHex() + "\"";
        sendRaw(versionJson + "}");
        Map<String, Object> version = readRawMsg();
        if (!validVersion(version)) throw new IOException("handshake peer tidak valid");
        reachedPeer = true;
        peerHeight = (Long) version.get("height");
        peerTip = (String) version.get("tip");
        if (mine != null) {
            byte[] peerEpk = EncSession.peerEpk(version);
            if (peerEpk != null) enc = mine.derive(peerEpk, true);
            // derive gagal: enc tetap null -> verack dibaca teks biasa,
            // sama node C++ initiatorHandshake.
        }
        Map<String, Object> verack = readMsg();
        if (!"verack".equals(verack.get("type")) || !MAGIC.equals(verack.get("magic")))
            throw new IOException("verack peer tidak valid");
    }

    static boolean validVersion(Map<String, Object> msg) {
        if (msg == null || !"version".equals(msg.get("type"))) return false;
        if (!MAGIC.equals(msg.get("magic"))) return false;
        Object v = msg.get("version"), h = msg.get("height"), tip = msg.get("tip");
        if (!(v instanceof Long) || (Long) v < 1) return false;
        if (!(h instanceof Long) || (Long) h < 0) return false;
        return tip instanceof String && isHex((String) tip, 64);
    }

    static boolean isHex(String s, int chars) {
        if (s == null || s.length() != chars) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')))
                return false;
        }
        return true;
    }

    /** Encoding konsensus pubkey/sig: hex huruf kecil saja. */
    static boolean isLowerHex(String s, int chars) {
        if (s == null || s.length() != chars) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')))
                return false;
        }
        return true;
    }

    public boolean ping() {
        try {
            send("{\"type\":\"ping\"}");
            return "pong".equals(readMsg().get("type"));
        } catch (Exception e) {
            return false;
        }
    }

    /** Ambil seluruh rantai peer. Validasi penuh tanggung jawab pemanggil. */
    @SuppressWarnings("unchecked")
    public List<Object> getChain() throws IOException {
        send("{\"type\":\"get_chain\"}");
        Map<String, Object> reply = readMsg();
        if (!"chain".equals(reply.get("type"))) throw new IOException("balasan peer bukan chain");
        Object blocks = reply.get("blocks");
        if (!(blocks instanceof List)) throw new IOException("chain peer bukan daftar blok");
        return (List<Object>) blocks;
    }

    @SuppressWarnings("unchecked")
    public List<Object> getMempool() throws IOException {
        send("{\"type\":\"get_mempool\"}");
        Map<String, Object> reply = readMsg();
        if (!"mempool".equals(reply.get("type"))) throw new IOException("balasan peer bukan mempool");
        Object txs = reply.get("txs");
        if (!(txs instanceof List)) throw new IOException("mempool peer bukan daftar tx");
        return (List<Object>) txs;
    }

    /**
     * Kirim transaksi bertanda tangan lewat pesan tx, lalu buktikan diterima
     * dengan membaca mempool peer (protokol tidak punya ack tx). True hanya
     * bila txid kita benar-benar ada di mempool node.
     */
    public boolean sendTx(String txJson, String txid) throws IOException {
        send("{\"type\":\"tx\",\"tx\":" + txJson + "}");
        for (Object o : getMempool()) {
            if (o instanceof Map && txid.equals(((Map<?, ?>) o).get("txid"))) return true;
        }
        return false;
    }

    void sendRaw(String json) throws IOException {
        out.write((json + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    void send(String json) throws IOException {
        if (enc == null) { sendRaw(json); return; }
        sendRaw(enc.encryptFrame(json));
    }

    private static int indexOfNewline(byte[] b, int off, int len) {
        for (int i = off; i < off + len; i++)
            if (b[i] == (byte) '\n') return i;
        return -1;
    }

    private Map<String, Object> parseLine(byte[] data, int len) throws IOException {
        String text = new String(data, 0, len, StandardCharsets.UTF_8);
        Object parsed = new Json(text).parse();
        if (!(parsed instanceof Map)) throw new IOException("pesan peer bukan objek");
        @SuppressWarnings("unchecked")
        Map<String, Object> msg = (Map<String, Object>) parsed;
        return msg;
    }

    Map<String, Object> readMsg() throws IOException {
        Map<String, Object> raw = readRawMsg();
        if (enc == null) return raw;
        // Sesudah enc1 disepakati, frame teks biasa / counter salah /
        // tag rusak semuanya ditolak (sama node C++ PeerConn::readMsg).
        String plaintext = enc.decryptFrame(raw);
        Object parsed = new Json(plaintext).parse();
        if (!(parsed instanceof Map))
            throw new IOException("pesan terenkripsi peer bukan objek");
        @SuppressWarnings("unchecked")
        Map<String, Object> msg = (Map<String, Object>) parsed;
        return msg;
    }

    Map<String, Object> readRawMsg() throws IOException {
        // Pindai hanya chunk yang baru datang. Versi lama menyalin dan
        // memindai ulang seluruh pesan tiap chunk 64 KB (toByteArray di
        // dalam loop), jadi pesan rantai besar biayanya kuadratik dan
        // membebani GC HP lama persis saat sinkronisasi.
        long deadline = System.nanoTime() + MSG_DEADLINE_MS * 1000000L;
        ByteArrayOutputStream line =
            new ByteArrayOutputStream(Math.max(8192, pending.length));
        int nl = indexOfNewline(pending, 0, pending.length);
        if (nl >= 0) {
            line.write(pending, 0, nl);
            byte[] rest = new byte[pending.length - nl - 1];
            System.arraycopy(pending, nl + 1, rest, 0, rest.length);
            pending = rest;
            return parseLine(line.toByteArray(), line.size());
        }
        line.write(pending, 0, pending.length);
        pending = new byte[0];
        if (line.size() > MAX_MSG_BYTES) throw new IOException("pesan peer terlalu besar");
        byte[] buf = new byte[65536];
        while (true) {
            long remainMs = (deadline - System.nanoTime()) / 1000000L;
            if (remainMs <= 0)
                throw new SocketTimeoutException("peer terlalu lambat mengirim pesan");
            socket.setSoTimeout((int) Math.min(READ_TIMEOUT_MS, Math.max(1, remainMs)));
            int n = in.read(buf);
            if (n < 0) throw new IOException("koneksi peer tertutup");
            // Perpanjangan deadline sebanding aliran data (lihat
            // MSG_DEADLINE_MS): tetesan byte tidak memperpanjang apa pun.
            deadline += n * 61035L;  // ~1 detik per 16 KB
            int idx = indexOfNewline(buf, 0, n);
            if (idx >= 0) {
                line.write(buf, 0, idx);
                pending = new byte[n - idx - 1];
                System.arraycopy(buf, idx + 1, pending, 0, pending.length);
                return parseLine(line.toByteArray(), line.size());
            }
            line.write(buf, 0, n);
            if (line.size() > MAX_MSG_BYTES) throw new IOException("pesan peer terlalu besar");
        }
    }

    @Override
    public void close() {
        if (enc != null) { enc.wipe(); enc = null; }
        try { if (socket != null) socket.close(); } catch (Exception ignored) {}
    }

    /**
     * Sesi enc1 sisi initiator (wallet selalu initiator), format
     * persis node C++ src/p2p.h: salt HKDF = SHA256("CTAHIL" || 0x00
     * || epkInitiator || epkResponder), info = "CTAHIL enc1
     * initiator->responder" / "responder->initiator" || 0x00 || kedua
     * epk urutan yang sama, nonce GCM 4 byte nol || counter BE64,
     * AAD "CTAHIL|i2r|"/"CTAHIL|r2i|" || counter BE64.
     */
    static final class EncSession {
        private final byte[] sendKey;
        private final byte[] recvKey;
        private final boolean initiator;
        private long sendCtr;
        private long recvCtr;

        private EncSession(byte[] sendKey, byte[] recvKey, boolean initiator) {
            this.sendKey = sendKey;
            this.recvKey = recvKey;
            this.initiator = initiator;
        }

        void wipe() {
            Arrays.fill(sendKey, (byte) 0);
            Arrays.fill(recvKey, (byte) 0);
        }

        /** Kunci ephemeral X25519 satu koneksi; null bila JCA tidak
         *  mendukung (Android lama) sehingga pemanggil teks biasa. */
        static final class Ephemeral {
            private final PrivateKey priv;
            private final byte[] pub;  // 32 byte mentah

            private Ephemeral(PrivateKey priv, byte[] pub) {
                this.priv = priv;
                this.pub = pub;
            }

            String pubHex() { return hexLower(pub); }

            EncSession derive(byte[] peerEpk, boolean initiator) {
                try {
                    if (peerEpk == null || peerEpk.length != 32) return null;
                    // SPKI X25519: awalan DER tetap + kunci mentah 32 byte
                    byte[] spki = new byte[44];
                    byte[] prefix = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03,
                            0x2b, 0x65, 0x6e, 0x03, 0x21, 0x00};
                    System.arraycopy(prefix, 0, spki, 0, prefix.length);
                    System.arraycopy(peerEpk, 0, spki, prefix.length, 32);
                    PublicKey peer = KeyFactory.getInstance("X25519")
                            .generatePublic(new X509EncodedKeySpec(spki));
                    KeyAgreement ka = KeyAgreement.getInstance("X25519");
                    ka.init(priv);
                    ka.doPhase(peer, true);
                    byte[] shared = ka.generateSecret();
                    try {
                        if (shared.length != 32) return null;
                        boolean allZero = true;
                        for (byte b : shared) if (b != 0) allZero = false;
                        if (allZero) return null;  // titik orde rendah
                        byte[] initEpk = initiator ? pub : peerEpk;
                        byte[] respEpk = initiator ? peerEpk : pub;
                        byte[] saltIn = concat(
                                MAGIC.getBytes(StandardCharsets.UTF_8),
                                new byte[1], initEpk, respEpk);
                        byte[] salt = MessageDigest.getInstance("SHA-256")
                                .digest(saltIn);
                        byte[] kI2R = hkdfSha256(shared, salt, info(
                                "initiator->responder", initEpk, respEpk));
                        byte[] kR2I = hkdfSha256(shared, salt, info(
                                "responder->initiator", initEpk, respEpk));
                        return new EncSession(
                                initiator ? kI2R : kR2I,
                                initiator ? kR2I : kI2R, initiator);
                    } finally {
                        Arrays.fill(shared, (byte) 0);
                    }
                } catch (Exception e) {
                    return null;
                }
            }

            private static byte[] info(String dir, byte[] initEpk,
                                       byte[] respEpk) {
                return concat((MAGIC + " enc1 " + dir)
                                .getBytes(StandardCharsets.UTF_8),
                        new byte[1], initEpk, respEpk);
            }
        }

        static Ephemeral generate() {
            try {
                KeyPair kp = KeyPairGenerator.getInstance("X25519")
                        .generateKeyPair();
                byte[] spki = kp.getPublic().getEncoded();
                if (spki == null || spki.length != 44) return null;
                byte[] pub = Arrays.copyOfRange(spki, 12, 44);
                return new Ephemeral(kp.getPrivate(), pub);
            } catch (Throwable e) {
                // NoSuchAlgorithmException di Android < 13: teks biasa
                return null;
            }
        }

        /** epk peer sah hanya bila caps memuat enc1 dan epk hex
         *  huruf kecil persis 64; selain itu null (teks biasa). */
        static byte[] peerEpk(Map<String, Object> version) {
            Object caps = version.get("caps");
            Object epk = version.get("epk");
            if (!(caps instanceof List) || !(epk instanceof String))
                return null;
            boolean has = false;
            for (Object c : (List<?>) caps)
                if ("enc1".equals(c)) has = true;
            if (!has || !isLowerHex((String) epk, 64)) return null;
            return unhex((String) epk);
        }

        String encryptFrame(String plaintext) throws IOException {
            byte[] pt = plaintext.getBytes(StandardCharsets.UTF_8);
            if (pt.length > MAX_MSG_BYTES || sendCtr < 0)
                throw new IOException("pesan terlalu besar untuk frame enc");
            byte[] ctTag;
            try {
                ctTag = aesGcm(Cipher.ENCRYPT_MODE, sendKey, sendCtr,
                        initiator, pt);
            } catch (Exception e) {
                throw new IOException("enkripsi frame gagal", e);
            }
            String frame = "{\"type\":\"enc\",\"n\":" + sendCtr
                    + ",\"ct\":\"" + b64Encode(ctTag) + "\"}";
            if (frame.length() > MAX_MSG_BYTES)
                throw new IOException("frame enc melebihi batas pesan");
            sendCtr++;
            return frame;
        }

        String decryptFrame(Map<String, Object> frame) throws IOException {
            if (frame.size() != 3 || !"enc".equals(frame.get("type"))
                    || !(frame.get("n") instanceof Long)
                    || (Long) frame.get("n") != recvCtr
                    || !(frame.get("ct") instanceof String))
                throw new IOException("frame enc peer tidak valid");
            byte[] ctTag = b64DecodeStrict((String) frame.get("ct"));
            if (ctTag == null || ctTag.length < 16
                    || ctTag.length - 16 > MAX_MSG_BYTES)
                throw new IOException("frame enc peer tidak valid");
            byte[] pt;
            try {
                pt = aesGcm(Cipher.DECRYPT_MODE, recvKey, recvCtr,
                        !initiator, ctTag);
            } catch (Exception e) {
                throw new IOException("dekripsi frame peer gagal", e);
            }
            recvCtr++;
            return new String(pt, StandardCharsets.UTF_8);
        }

        private static byte[] aesGcm(int mode, byte[] key, long ctr,
                                     boolean initiatorToResponder,
                                     byte[] input) throws Exception {
            byte[] nonce = new byte[12];
            byte[] ctrBe = new byte[8];
            for (int i = 0; i < 8; i++) {
                ctrBe[i] = (byte) (ctr >>> (56 - 8 * i));
                nonce[4 + i] = ctrBe[i];
            }
            byte[] aad = concat((MAGIC + (initiatorToResponder
                            ? "|i2r|" : "|r2i|"))
                    .getBytes(StandardCharsets.UTF_8), ctrBe);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad);
            return cipher.doFinal(input);
        }

        /** HKDF-SHA256 RFC 5869 di atas HmacSHA256 JCA. */
        static byte[] hkdfSha256(byte[] ikm, byte[] salt, byte[] info)
                throws Exception {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(
                    salt.length == 0 ? new byte[32] : salt, "HmacSHA256"));
            byte[] prk = mac.doFinal(ikm);
            try {
                byte[] out = new byte[32];
                mac.init(new SecretKeySpec(prk, "HmacSHA256"));
                mac.update(info);
                mac.update((byte) 1);
                System.arraycopy(mac.doFinal(), 0, out, 0, 32);
                return out;
            } finally {
                Arrays.fill(prk, (byte) 0);
            }
        }

        private static byte[] concat(byte[]... parts) {
            int len = 0;
            for (byte[] p : parts) len += p.length;
            byte[] out = new byte[len];
            int off = 0;
            for (byte[] p : parts) {
                System.arraycopy(p, 0, out, off, p.length);
                off += p.length;
            }
            return out;
        }

        static String hexLower(byte[] data) {
            StringBuilder sb = new StringBuilder(data.length * 2);
            for (byte b : data)
                sb.append(Character.forDigit((b >> 4) & 15, 16))
                  .append(Character.forDigit(b & 15, 16));
            return sb.toString();
        }

        static byte[] unhex(String s) {
            byte[] out = new byte[s.length() / 2];
            for (int i = 0; i < out.length; i++)
                out[i] = (byte) Integer.parseInt(
                        s.substring(2 * i, 2 * i + 2), 16);
            return out;
        }

        // Base64 standar (RFC 4648) manual: java.util.Base64 baru
        // ada Android API 26, wallet minSdk 24. Dekode ketat kanonik
        // sama node C++ b64DecodeStrict.
        private static final String B64 =
                "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
                + "0123456789+/";

        static String b64Encode(byte[] in) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < in.length; i += 3) {
                int rem = in.length - i;
                int v = (in[i] & 255) << 16;
                if (rem > 1) v |= (in[i + 1] & 255) << 8;
                if (rem > 2) v |= in[i + 2] & 255;
                sb.append(B64.charAt((v >> 18) & 63));
                sb.append(B64.charAt((v >> 12) & 63));
                sb.append(rem > 1 ? B64.charAt((v >> 6) & 63) : '=');
                sb.append(rem > 2 ? B64.charAt(v & 63) : '=');
            }
            return sb.toString();
        }

        static byte[] b64DecodeStrict(String s) {
            if (s.isEmpty() || s.length() % 4 != 0) return null;
            int pad = 0;
            if (s.charAt(s.length() - 1) == '=') pad++;
            if (s.length() >= 2 && s.charAt(s.length() - 2) == '=') pad++;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int i = 0; i < s.length(); i += 4) {
                int[] v = new int[4];
                for (int k = 0; k < 4; k++) {
                    char c = s.charAt(i + k);
                    if (c == '=') {
                        if (i + 4 != s.length() || k < 2) return null;
                        v[k] = 0;
                    } else {
                        v[k] = B64.indexOf(c);
                        if (v[k] < 0) return null;
                    }
                }
                int x = (v[0] << 18) | (v[1] << 12) | (v[2] << 6) | v[3];
                out.write((x >> 16) & 255);
                out.write((x >> 8) & 255);
                out.write(x & 255);
            }
            byte[] bytes = out.toByteArray();
            bytes = Arrays.copyOf(bytes, bytes.length - pad);
            return b64Encode(bytes).equals(s) ? bytes : null;
        }
    }

    /** Parser JSON ketat: objek/array/string/integer/true/false/null saja. */
    static final class Json {
        // Anggaran simpul total: pesan 10 MB berisi jutaan angka
        // kecil tidak boleh meledakkan memori HP lama. Rantai sah
        // dalam batas 10 MB jauh di bawah anggaran ini.
        static final int MAX_NODES = 2000000;
        private final String s;
        private int pos;
        private int nodes;

        Json(String s) { this.s = s; }

        Object parse() throws IOException {
            Object v = value(0);
            ws();
            if (pos != s.length()) throw new IOException("sisa sampah sesudah JSON");
            return v;
        }

        private void ws() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++;
                else break;
            }
        }

        private char peek() throws IOException {
            ws();
            if (pos >= s.length()) throw new IOException("JSON terpotong");
            return s.charAt(pos);
        }

        private Object value(int depth) throws IOException {
            if (depth > 64) throw new IOException("JSON terlalu dalam");
            if (++nodes > MAX_NODES) throw new IOException("JSON terlalu banyak simpul");
            char c = peek();
            if (c == '{') return object(depth);
            if (c == '[') return array(depth);
            if (c == '"') return string();
            if (c == 't') { literal("true"); return Boolean.TRUE; }
            if (c == 'f') { literal("false"); return Boolean.FALSE; }
            if (c == 'n') { literal("null"); return null; }
            return number();
        }

        private void literal(String lit) throws IOException {
            if (!s.startsWith(lit, pos)) throw new IOException("literal JSON tidak valid");
            pos += lit.length();
        }

        private Map<String, Object> object(int depth) throws IOException {
            pos++; // {
            Map<String, Object> map = new LinkedHashMap<>();
            if (peek() == '}') { pos++; return map; }
            while (true) {
                if (peek() != '"') throw new IOException("kunci objek harus string");
                String key = string();
                if (map.containsKey(key)) throw new IOException("duplicate key JSON");
                if (peek() != ':') throw new IOException("titik dua hilang di objek");
                pos++;
                map.put(key, value(depth + 1));
                char c = peek();
                if (c == ',') { pos++; continue; }
                if (c == '}') { pos++; return map; }
                throw new IOException("objek JSON rusak");
            }
        }

        private List<Object> array(int depth) throws IOException {
            pos++; // [
            List<Object> list = new ArrayList<>();
            if (peek() == ']') { pos++; return list; }
            while (true) {
                list.add(value(depth + 1));
                char c = peek();
                if (c == ',') { pos++; continue; }
                if (c == ']') { pos++; return list; }
                throw new IOException("array JSON rusak");
            }
        }

        private String string() throws IOException {
            pos++; // "
            // Jalur cepat: string tanpa escape (hampir semua string di
            // pesan rantai) cukup substring, tanpa StringBuilder yang
            // di-append per karakter lalu disalin lagi di toString().
            int start = pos;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == '"') {
                    String out = s.substring(start, pos);
                    pos++;
                    return out;
                }
                if (c == '\\' || c < 0x20) break;
                pos++;
            }
            StringBuilder sb = new StringBuilder();
            sb.append(s, start, pos);
            while (true) {
                if (pos >= s.length()) throw new IOException("string JSON terpotong");
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c < 0x20) throw new IOException("karakter kontrol di string JSON");
                if (c != '\\') { sb.append(c); continue; }
                if (pos >= s.length()) throw new IOException("escape JSON terpotong");
                char e = s.charAt(pos++);
                switch (e) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u': {
                        int cp = hex4();
                        if (cp >= 0xD800 && cp <= 0xDBFF) {
                            // Surrogate tinggi wajib berpasangan.
                            if (pos + 6 > s.length() || s.charAt(pos) != '\\'
                                    || s.charAt(pos + 1) != 'u')
                                throw new IOException("surrogate JSON tidak berpasangan");
                            pos += 2;
                            int lo = hex4();
                            if (lo < 0xDC00 || lo > 0xDFFF)
                                throw new IOException("surrogate JSON tidak berpasangan");
                            sb.append((char) cp).append((char) lo);
                        } else if (cp >= 0xDC00 && cp <= 0xDFFF) {
                            throw new IOException("surrogate JSON tidak berpasangan");
                        } else {
                            sb.append((char) cp);
                        }
                        break;
                    }
                    default: throw new IOException("escape JSON tidak dikenal");
                }
            }
        }

        private int hex4() throws IOException {
            if (pos + 4 > s.length()) throw new IOException("escape unicode rusak");
            try {
                int v = Integer.parseInt(s.substring(pos, pos + 4), 16);
                pos += 4;
                return v;
            } catch (NumberFormatException ex) {
                throw new IOException("escape unicode rusak");
            }
        }

        private Long number() throws IOException {
            int start = pos;
            if (pos < s.length() && s.charAt(pos) == '-') pos++;
            // Tata bahasa JSON ketat: tanpa nol di depan ("01").
            if (pos < s.length() && s.charAt(pos) == '0') {
                pos++;
                if (pos < s.length() && Character.isDigit(s.charAt(pos)))
                    throw new IOException("angka JSON tidak valid");
            } else {
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            }
            if (pos == start || (pos == start + 1 && s.charAt(start) == '-'))
                throw new IOException("angka JSON tidak valid");
            if (pos < s.length() && (s.charAt(pos) == '.' || s.charAt(pos) == 'e' || s.charAt(pos) == 'E'))
                throw new IOException("angka non-bulat ditolak");
            try {
                return Long.parseLong(s.substring(start, pos));
            } catch (NumberFormatException ex) {
                throw new IOException("angka JSON di luar rentang");
            }
        }
    }
}
