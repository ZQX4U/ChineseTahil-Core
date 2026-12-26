// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation
import Network

/// Klien node ChineseTahil. Jalur utama sama dengan Android:
/// P2P langsung TCP 8334 ke seed node, handshake version/verack,
/// satu pesan JSON per baris, rantai divalidasi penuh lokal.
/// Enkripsi opsional enc1 (lihat Enc1.swift) ditawarkan pada
/// version; node lama tanpa enc1/epk sah dilayani teks biasa
/// persis perilaku lama, dan kegagalan negosiasi sesudah version
/// peer terbaca diulang sekali teks biasa.
/// Cadangan baca/kirim lewat API HTTPS node yang sama
/// (GET /chain, GET /fee, POST /tx) bila P2P tidak terjangkau;
/// rantai dari API pun divalidasi penuh lokal sebelum diterima,
/// jadi node tidak dipercaya buta untuk saldo.
enum NodeClient {
    static let seedHost = "node.zqx4u.biz.id"
    static let p2pPort: UInt16 = 8334
    static let apiBase = "https://node.zqx4u.biz.id"
    static let magic = "CTAHIL"
    static let protocolVersion = 1
    static let maxMessageBytes = 10 * 1024 * 1024

    struct SyncResult {
        var blocks: [Block]? = nil   // rantai baru yang sah, bila berubah
        var mempoolSize: Int = 0
        var pendingNonce: Int64 = -1
        var online = false
        var noteKey = "node_offline_local"
    }

    // MARK: Sinkronisasi
    static func sync(localBlocks: [Block], address: String) async -> SyncResult {
        do {
            return try await syncP2P(localBlocks: localBlocks, address: address)
        } catch {
            // P2P gagal: coba API HTTPS, tetap validasi penuh.
            if let result = try? await syncAPI(localBlocks: localBlocks,
                                               address: address) {
                return result
            }
            return SyncResult()
        }
    }

    private static func acceptFresh(_ fresh: [Block], local: [Block],
                                    result: inout SyncResult) {
        guard ChainRules.work(of: fresh) > ChainRules.work(of: local) else {
            result.noteKey = "node_synced"
            return
        }
        guard ChainRules.reorgDepth(local: local, fresh: fresh)
                <= ChainRules.maxReorg else {
            result.noteKey = "node_reorg_rejected"
            return
        }
        guard ChainRules.validate(blocks: fresh) else {
            result.noteKey = "node_chain_invalid"
            return
        }
        result.blocks = fresh
        result.noteKey = "node_synced"
    }

    private static func applyMempool(_ txs: [JSONValue], address: String,
                                     blocks: [Block],
                                     result: inout SyncResult) {
        result.mempoolSize = txs.count
        let chainNonce = ChainRules.balance(of: address, blocks: blocks).nextNonce
        var pending: Int64 = -1
        for tx in txs {
            guard tx.field("sender")?.stringValue == address,
                  let nonce = tx.field("nonce")?.intValue,
                  nonce >= chainNonce, nonce < chainNonce + 1000
            else { continue }
            pending = max(pending, nonce + 1)
        }
        result.pendingNonce = pending
    }

    /// Sambung + handshake, menawarkan enc1; bila negosiasi gagal
    /// sesudah version peer terbaca, ulang sekali teks biasa.
    private static func handshake(height: Int, tip: String)
        async throws -> (P2PConnection, JSONValue) {
        for offerEnc in [true, false] {
            let connection = P2PConnection(host: seedHost, port: p2pPort,
                                           offerEnc: offerEnc)
            do {
                try await connection.connect()
                let version = try await connection.handshake(
                    height: height, tip: tip)
                return (connection, version)
            } catch {
                let retryPlain = offerEnc && connection.offeredEnc
                    && connection.reachedPeer
                connection.close()
                if !retryPlain { throw error }
            }
        }
        throw NodeError.invalid
    }

    private static func syncP2P(localBlocks: [Block],
                                address: String) async throws -> SyncResult {
        let myHeight = localBlocks.isEmpty ? 0 : localBlocks.count - 1
        let myTip = localBlocks.last?.hash ?? ChainRules.zero64
        let (connection, version) = try await handshake(
            height: myHeight, tip: myTip)
        defer { connection.close() }
        guard let peerHeight = version.field("height")?.intValue,
              peerHeight >= 0,
              let peerTip = version.field("tip")?.stringValue,
              peerTip.count == 64
        else { throw NodeError.invalid }

        var result = SyncResult(online: true, noteKey: "node_synced")
        try await connection.send("{\"type\":\"ping\"}")
        let pong = try await connection.readMessage()
        guard pong.field("type")?.stringValue == "pong" else {
            result.online = false
            result.noteKey = "node_no_ping"
            return result
        }
        // Tip sama: lewati unduhan rantai penuh, polling tetap ringan.
        let sameTip = !localBlocks.isEmpty
            && peerHeight == Int64(myHeight) && peerTip == myTip
        var effectiveBlocks = localBlocks
        if !sameTip {
            try await connection.send("{\"type\":\"get_chain\"}")
            let reply = try await connection.readMessage()
            guard reply.field("type")?.stringValue == "chain",
                  let blocksValue = reply.field("blocks")
            else { throw NodeError.invalid }
            let fresh = try ChainRules.parseChain(blocksValue)
            acceptFresh(fresh, local: localBlocks, result: &result)
            if let accepted = result.blocks { effectiveBlocks = accepted }
        }
        try await connection.send("{\"type\":\"get_mempool\"}")
        let mempoolReply = try await connection.readMessage()
        if mempoolReply.field("type")?.stringValue == "mempool",
           let txs = mempoolReply.field("txs")?.arrayValue {
            applyMempool(txs, address: address, blocks: effectiveBlocks,
                         result: &result)
        }
        return result
    }

    private static func syncAPI(localBlocks: [Block],
                                address: String) async throws -> SyncResult {
        var result = SyncResult(online: true, noteKey: "node_synced")
        let chainData = try await fetchCapped("\(apiBase)/chain",
                                              maxBytes: 64 * 1024 * 1024)
        let value = try StrictJSON.parse([UInt8](chainData))
        // API mengembalikan {"blocks":[...]} atau daftar langsung.
        let blocksValue = value.field("blocks") ?? value
        let fresh = try ChainRules.parseChain(blocksValue)
        acceptFresh(fresh, local: localBlocks, result: &result)
        if let feeData = try? await fetchCapped("\(apiBase)/fee", maxBytes: 65_536),
           let feeValue = try? StrictJSON.parse([UInt8](feeData)),
           let mempool = feeValue.field("mempool")?.intValue, mempool >= 0 {
            result.mempoolSize = Int(mempool)
        }
        return result
    }

    // MARK: Kirim transaksi
    /// True hanya bila txid terbukti ada di mempool node (P2P)
    /// atau API menerima transaksi (POST /tx).
    static func sendTx(_ tx: Tx) async -> Bool {
        if await sendTxP2P(tx) { return true }
        return await sendTxAPI(tx)
    }
    private static func sendTxP2P(_ tx: Tx) async -> Bool {
        do {
            let (connection, _) = try await handshake(
                height: 0, tip: ChainRules.zero64)
            defer { connection.close() }
            try await connection.send("{\"type\":\"tx\",\"tx\":\(tx.jsonString())}")
            try await connection.send("{\"type\":\"get_mempool\"}")
            let reply = try await connection.readMessage()
            guard reply.field("type")?.stringValue == "mempool",
                  let txs = reply.field("txs")?.arrayValue else { return false }
            return txs.contains { $0.field("txid")?.stringValue == tx.txid }
        } catch {
            return false
        }
    }
    private static func sendTxAPI(_ tx: Tx) async -> Bool {
        guard let url = URL(string: "\(apiBase)/tx") else { return false }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data(tx.jsonString().utf8)
        request.timeoutInterval = 20
        do {
            let (_, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse else { return false }
            return (200..<300).contains(http.statusCode)
        } catch {
            return false
        }
    }

    // MARK: HTTP terbatas
    static func fetchCapped(_ urlString: String, maxBytes: Int) async throws -> Data {
        guard let url = URL(string: urlString), url.scheme == "https"
        else { throw NodeError.invalid }
        var request = URLRequest(url: url)
        request.timeoutInterval = 30
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse,
              (200..<300).contains(http.statusCode),
              data.count <= maxBytes else { throw NodeError.invalid }
        return data
    }
}

enum NodeError: Error { case invalid, timeout, closed }

/// Satu koneksi TCP P2P: pesan JSON per baris, batas ukuran dan
/// tenggat total agar peer lambat tidak menahan sinkronisasi.
final class P2PConnection: @unchecked Sendable {
    private let connection: NWConnection
    private var buffer = Data()
    private let queue = DispatchQueue(label: "ctwallet.p2p")
    private let offerEnc: Bool
    private var session: Enc1.Session?  // nil = teks biasa
    private(set) var offeredEnc = false
    private(set) var reachedPeer = false
    var encrypted: Bool { session != nil }

    init(host: String, port: UInt16, offerEnc: Bool = true) {
        self.offerEnc = offerEnc
        connection = NWConnection(
            host: NWEndpoint.Host(host),
            port: NWEndpoint.Port(rawValue: port)!,
            using: .tcp)
    }

    /// Handshake initiator: kirim version (+caps enc1/epk bila
    /// CryptoKit tersedia), baca version teks biasa peer, turunkan
    /// sesi bila peer sepakat enc1+epk sah, lalu baca verack
    /// terenkripsi/teks biasa sesuai kesepakatan. Mengembalikan
    /// version peer yang sudah divalidasi dasar.
    func handshake(height: Int, tip: String) async throws -> JSONValue {
        let ephemeral = offerEnc ? Enc1.Ephemeral.generate() : nil
        offeredEnc = ephemeral != nil
        var versionJson = "{\"type\":\"version\",\"magic\":"
            + "\"\(NodeClient.magic)\",\"version\":"
            + "\(NodeClient.protocolVersion),\"height\":\(height),"
            + "\"tip\":\"\(tip)\",\"port\":0"
        if let ephemeral {
            versionJson += ",\"caps\":[\"range\",\"peers\",\"orphan\","
                + "\"enc1\"],\"epk\":\"\(ephemeral.publicKeyHex)\""
        }
        try await sendRaw(versionJson + "}")
        let version = try await readRawMessage()
        guard version.field("type")?.stringValue == "version",
              version.field("magic")?.stringValue == NodeClient.magic,
              let peerVersion = version.field("version")?.intValue,
              peerVersion >= 1,
              let peerHeight = version.field("height")?.intValue,
              peerHeight >= 0,
              let peerTip = version.field("tip")?.stringValue,
              peerTip.count == 64
        else { throw NodeError.invalid }
        reachedPeer = true
        if let ephemeral, let peerEpk = Enc1.peerEpk(version: version) {
            session = ephemeral.derive(peerEpk: peerEpk, initiator: true)
            // derive gagal: session tetap nil -> verack teks biasa,
            // sama node C++ initiatorHandshake.
        }
        let verack = try await readMessage()
        guard verack.field("type")?.stringValue == "verack",
              verack.field("magic")?.stringValue == NodeClient.magic
        else { throw NodeError.invalid }
        return version
    }
    func connect() async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            var resumed = false
            connection.stateUpdateHandler = { state in
                guard !resumed else { return }
                switch state {
                case .ready:
                    resumed = true
                    continuation.resume()
                case .failed(let error):
                    resumed = true
                    continuation.resume(throwing: error)
                case .cancelled:
                    resumed = true
                    continuation.resume(throwing: NodeError.closed)
                default:
                    break
                }
            }
            connection.start(queue: queue)
            queue.asyncAfter(deadline: .now() + 8) {
                guard !resumed else { return }
                resumed = true
                self.connection.cancel()
                continuation.resume(throwing: NodeError.timeout)
            }
        }
    }
    func send(_ line: String) async throws {
        if let session {
            guard let frame = session.encryptFrame(line) else {
                throw NodeError.invalid
            }
            try await sendRaw(frame)
            return
        }
        try await sendRaw(line)
    }
    func sendRaw(_ line: String) async throws {
        let data = Data((line + "\n").utf8)
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            connection.send(content: data, completion: .contentProcessed { error in
                if let error { continuation.resume(throwing: error) }
                else { continuation.resume() }
            })
        }
    }
    func readMessage() async throws -> JSONValue {
        let raw = try await readRawMessage()
        guard let session else { return raw }
        // Sesudah enc1 disepakati, frame teks biasa/counter salah/
        // tag rusak ditolak (sama node C++ PeerConn::readMsg).
        guard let plaintext = session.decryptFrame(raw) else {
            throw NodeError.invalid
        }
        return try StrictJSON.parse(plaintext)
    }
    func readRawMessage() async throws -> JSONValue {
        let deadline = Date().addingTimeInterval(60)
        while true {
            if let newline = buffer.firstIndex(of: 0x0a) {
                let line = buffer[buffer.startIndex..<newline]
                buffer.removeSubrange(buffer.startIndex...newline)
                guard line.count <= NodeClient.maxMessageBytes else {
                    throw NodeError.invalid
                }
                return try StrictJSON.parse([UInt8](line))
            }
            guard buffer.count <= NodeClient.maxMessageBytes else {
                throw NodeError.invalid
            }
            guard Date() < deadline else { throw NodeError.timeout }
            let chunk = try await receiveChunk()
            guard let chunk, !chunk.isEmpty else { throw NodeError.closed }
            buffer.append(chunk)
        }
    }
    private func receiveChunk() async throws -> Data? {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Data?, Error>) in
            var resumed = false
            connection.receive(minimumIncompleteLength: 1,
                               maximumLength: 65_536) { data, _, isComplete, error in
                guard !resumed else { return }
                resumed = true
                if let error { continuation.resume(throwing: error) }
                else if let data, !data.isEmpty { continuation.resume(returning: data) }
                else if isComplete { continuation.resume(returning: nil) }
                else { continuation.resume(returning: Data()) }
            }
            queue.asyncAfter(deadline: .now() + 15) {
                guard !resumed else { return }
                resumed = true
                continuation.resume(throwing: NodeError.timeout)
            }
        }
    }
    func close() {
        connection.cancel()
    }
}
