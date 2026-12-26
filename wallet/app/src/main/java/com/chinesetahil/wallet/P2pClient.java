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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Client P2P ChineseTahil gaya Bitcoin: wallet menyambung langsung ke node
 * lewat TCP port 8334, tanpa URL/HTTPS. Satu pesan JSON per baris.
 *
 * Handshake: kirim version (magic CTAHIL, versi protokol, tinggi blok,
 * hash tip), terima version + verack peer. Sesudah itu get_chain/chain,
 * get_mempool/mempool, tx, ping/pong.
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
    public long peerHeight = -1;
    public String peerTip = null;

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
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), 8000);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            socket.setTcpNoDelay(true);
            in = socket.getInputStream();
            out = socket.getOutputStream();
            // port 0: wallet tidak mendengarkan, jangan diiklankan sebagai peer
            send("{\"type\":\"version\",\"magic\":\"" + MAGIC + "\",\"version\":"
                    + PROTOCOL_VERSION + ",\"height\":" + myHeight
                    + ",\"tip\":\"" + myTip + "\",\"port\":0}");
            Map<String, Object> version = readMsg();
            if (!validVersion(version)) throw new IOException("handshake peer tidak valid");
            peerHeight = (Long) version.get("height");
            peerTip = (String) version.get("tip");
            Map<String, Object> verack = readMsg();
            if (!"verack".equals(verack.get("type")) || !MAGIC.equals(verack.get("magic")))
                throw new IOException("verack peer tidak valid");
        } catch (IOException | RuntimeException e) {
            close();  // jangan tinggalkan socket terbuka bila handshake gagal
            throw e;
        }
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

    void send(String json) throws IOException {
        out.write((json + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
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
        try { if (socket != null) socket.close(); } catch (Exception ignored) {}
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
