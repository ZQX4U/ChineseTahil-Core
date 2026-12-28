// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation

/// Model rantai dan aturan konsensus yang dipakai wallet untuk
/// memvalidasi rantai peer secara penuh di perangkat, sama
/// seperti ChainRules Android: PoW SHA-256 ganda, model akun,
/// nonce berurutan, coinbase maturity 100 blok, fee minimum
/// 1 li masuk penambang, retarget kesulitan tiap 10 blok,
/// median-time-past, reorg lebih dari 100 blok ditolak pemanggil.
public struct Tx: Equatable {
    public var sender: String
    public var recipient: String
    public var amountLi: Int64
    public var feeLi: Int64 // 0 untuk coinbase
    public var nonce: Int64
    public var pubkey: String
    public var sigR: String
    public var sigS: String
    public var txid: String
    public var isCoinbase: Bool { sender == "COINBASE" }

    public init(sender: String, recipient: String, amountLi: Int64,
                feeLi: Int64, nonce: Int64, pubkey: String,
                sigR: String, sigS: String, txid: String) {
        self.sender = sender
        self.recipient = recipient
        self.amountLi = amountLi
        self.feeLi = feeLi
        self.nonce = nonce
        self.pubkey = pubkey
        self.sigR = sigR
        self.sigS = sigS
        self.txid = txid
    }
    /// JSON transaksi untuk pesan P2P {"type":"tx","tx":...} dan
    /// POST /tx API node, skema persis delapan field.
    public func jsonString() -> String {
        "{\"sender\":\"\(StrictJSON.escape(sender))\","
            + "\"recipient\":\"\(StrictJSON.escape(recipient))\","
            + "\"amount\":\(amountLi),\"fee\":\(feeLi),\"nonce\":\(nonce),"
            + "\"pubkey\":\"\(pubkey)\",\"sig\":[\"\(sigR)\",\"\(sigS)\"],"
            + "\"txid\":\"\(txid)\"}"
    }
    /// Buat dan tandatangani transaksi kirim.
    public static func signed(priv: BigUInt, recipient: String,
                              amountLi: Int64, feeLi: Int64,
                              nonce: Int64) -> Tx? {
        guard let pub = Crypto.pubHex(priv: priv),
              let sender = Crypto.address(ofPubHex: pub),
              Crypto.validAddress(recipient),
              amountLi > 0, amountLi <= Amount.maxLi,
              Fee.validFee(feeLi), nonce >= 0 else { return nil }
        let digest = Fee.txDigest(sender: sender, recipient: recipient,
                                  amountLi: amountLi, feeLi: feeLi,
                                  nonce: nonce, pubkey: pub)
        guard let sig = Crypto.sign(priv: priv, digest: digest) else { return nil }
        return Tx(sender: sender, recipient: recipient, amountLi: amountLi,
                  feeLi: feeLi, nonce: nonce, pubkey: pub,
                  sigR: sig.r, sigS: sig.s, txid: Hash.hex(digest))
    }
}

public struct Block: Equatable {
    public var index: Int
    public var timestamp: Int64
    public var prevHash: String
    public var hash: String
    public var merkleRoot: String
    public var nonce: Int64
    public var difficulty: Int
    public var txs: [Tx]
}

public struct HistoryItem: Equatable, Identifiable {
    public var id: String { txid + "-\(blockHeight)" }
    public let blockHeight: Int
    public let txid: String
    public let incoming: Bool
    public let isCoinbase: Bool
    public let party: String
    public let amountLi: Int64
    public let feeLi: Int64
}

public struct BalanceInfo: Equatable {
    public var totalLi: Int64 = 0
    public var immatureLi: Int64 = 0
    public var matureLi: Int64 { totalLi - immatureLi }
    public var nextNonce: Int64 = 0
}

public enum ChainRules {
    public static let rewardLi: Int64 = 50_000
    public static let zero64 = String(repeating: "0", count: 64)
    public static let genesisHash =
        "00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18"
    public static let genesisTimestamp: Int64 = 1_735_689_600
    public static let genesisBurnAddress = "CTGENESISBURNADDRESS00000000000000"
    public static let maxTxPerBlock = 100
    /// Batas ukuran blok konsensus (JSON kanonik), sama node C++.
    public static let maxBlockBytes = 256 * 1024
    public static let maxReorg = 100
    /// Aktivasi anti-time-warp gaya BIP94:
    /// mulai tinggi ini blok awal periode retarget (indeks % 10 == 1)
    /// wajib bertimestamp >= induknya. Blok pertama terkena: 10001.
    public static let timewarpFixActivationHeight = 10000

    static func timewarpRuleOk(index: Int, timestamp: Int64,
                               parentTimestamp: Int64) -> Bool {
        index < timewarpFixActivationHeight || index % 10 != 1
            || timestamp >= parentTimestamp
    }

    public static func scheduledReward(height: Int) -> Int64 {
        let era = height / 10_000
        return era < 16 ? rewardLi >> Int64(era) : 0
    }
    static func issuedBefore(height: Int) -> Int64 {
        var total: Int64 = 0
        for era in 0..<(height / 10_000) {
            total += (era < 16 ? rewardLi >> Int64(era) : 0) * 10_000
        }
        return total + scheduledReward(height: height) * Int64(height % 10_000)
    }
    public static func blockReward(height: Int) -> Int64 {
        let remaining = Amount.maxLi - issuedBefore(height: height)
        return max(0, min(scheduledReward(height: height), remaining))
    }

    static func isHex(_ s: String, chars: Int) -> Bool {
        s.count == chars && s.allSatisfy {
            ($0 >= "0" && $0 <= "9") || ($0 >= "a" && $0 <= "f")
                || ($0 >= "A" && $0 <= "F")
        }
    }
    /// Encoding konsensus pubkey/sig: hex huruf kecil saja.
    static func isLowerHex(_ s: String, chars: Int) -> Bool {
        s.count == chars && s.allSatisfy {
            ($0 >= "0" && $0 <= "9") || ($0 >= "a" && $0 <= "f")
        }
    }
    public static func computedTxid(_ tx: Tx) -> String {
        if tx.isCoinbase {
            return Fee.coinbaseTxid(recipient: tx.recipient,
                                    amountLi: tx.amountLi, nonce: tx.nonce)
        }
        return Fee.txid(sender: tx.sender, recipient: tx.recipient,
                        amountLi: tx.amountLi, feeLi: tx.feeLi,
                        nonce: tx.nonce, pubkey: tx.pubkey)
    }
    public static func merkleRoot(txs: [Tx]) -> String {
        var layer = txs.map { Hash.unhex($0.txid) ?? [] }
        while layer.count > 1 {
            if layer.count % 2 == 1 { layer.append(layer[layer.count - 1]) }
            var next: [[UInt8]] = []
            for i in stride(from: 0, to: layer.count, by: 2) {
                next.append(Hash.sha256d(layer[i] + layer[i + 1]))
            }
            layer = next
        }
        return layer.first.map(Hash.hex) ?? zero64
    }
    public static func blockHash(index: Int, prevHash: String, nonce: Int64,
                                 merkleRoot: String, timestamp: Int64,
                                 difficulty: Int) -> String {
        let head = "{\"difficulty\":\(difficulty),\"index\":\(index),"
            + "\"merkle_root\":\"\(merkleRoot)\",\"nonce\":\(nonce),"
            + "\"prev_hash\":\"\(prevHash)\",\"timestamp\":\(timestamp)}"
        return Hash.hex(Hash.sha256d(Array(head.utf8)))
    }

    static let blockKeys: Set<String> = ["index", "timestamp", "prev_hash",
        "txs", "merkle_root", "nonce", "difficulty", "hash"]
    static let txKeys: Set<String> = ["sender", "recipient", "amount", "fee",
        "nonce", "pubkey", "sig", "txid"]
    static let coinbaseKeys: Set<String> = ["sender", "recipient", "amount",
        "nonce", "pubkey", "sig", "txid"]

    public enum ChainError: Error { case invalid }

    /// Urai rantai dari peer/API. Skema tiap blok/transaksi harus
    /// persis; txid dan merkle root harus sama dengan hitungan
    /// lokal. Validasi konsensus penuh ada di validate().
    public static func parseChain(_ value: JSONValue) throws -> [Block] {
        guard let arr = value.arrayValue, !arr.isEmpty, arr.count <= 1_000_000
        else { throw ChainError.invalid }
        var blocks: [Block] = []
        for blockValue in arr {
            guard blockValue.objectKeys == blockKeys,
                  let index = blockValue.field("index")?.intValue,
                  let timestamp = blockValue.field("timestamp")?.intValue,
                  let prevHash = blockValue.field("prev_hash")?.stringValue,
                  let hash = blockValue.field("hash")?.stringValue,
                  let root = blockValue.field("merkle_root")?.stringValue,
                  let nonce = blockValue.field("nonce")?.intValue,
                  let difficulty = blockValue.field("difficulty")?.intValue,
                  let txValues = blockValue.field("txs")?.arrayValue,
                  !txValues.isEmpty, txValues.count <= maxTxPerBlock,
                  isHex(prevHash, chars: 64), isHex(hash, chars: 64),
                  isHex(root, chars: 64)
            else { throw ChainError.invalid }
            var txs: [Tx] = []
            for txValue in txValues {
                guard let sender = txValue.field("sender")?.stringValue,
                      let recipient = txValue.field("recipient")?.stringValue,
                      let amount = txValue.field("amount")?.intValue,
                      let txNonce = txValue.field("nonce")?.intValue,
                      let pubkey = txValue.field("pubkey")?.stringValue,
                      let txid = txValue.field("txid")?.stringValue,
                      let sig = txValue.field("sig")?.arrayValue,
                      isHex(txid, chars: 64)
                else { throw ChainError.invalid }
                let coinbase = sender == "COINBASE"
                guard txValue.objectKeys == (coinbase ? coinbaseKeys : txKeys),
                      coinbase ? pubkey.isEmpty
                               : isLowerHex(pubkey, chars: 66)
                else { throw ChainError.invalid }
                var fee: Int64 = 0
                if !coinbase {
                    guard let f = txValue.field("fee")?.intValue
                    else { throw ChainError.invalid }
                    fee = f
                }
                var sigR = "", sigS = ""
                if sig.count == 2 {
                    guard !coinbase,
                          let r = sig[0].stringValue, let s = sig[1].stringValue,
                          isLowerHex(r, chars: 64), isLowerHex(s, chars: 64)
                    else { throw ChainError.invalid }
                    sigR = r
                    sigS = s
                } else if !sig.isEmpty {
                    throw ChainError.invalid
                }
                let tx = Tx(sender: sender, recipient: recipient,
                            amountLi: amount, feeLi: fee, nonce: txNonce,
                            pubkey: pubkey, sigR: sigR, sigS: sigS, txid: txid)
                guard computedTxid(tx) == txid else { throw ChainError.invalid }
                txs.append(tx)
            }
            guard merkleRoot(txs: txs) == root else { throw ChainError.invalid }
            blocks.append(Block(index: Int(index), timestamp: timestamp,
                                prevHash: prevHash, hash: hash,
                                merkleRoot: root, nonce: nonce,
                                difficulty: Int(difficulty), txs: txs))
        }
        return blocks
    }

    /// Total work rantai (jumlah 16^difficulty) untuk fork choice.
    public static func work(of blocks: [Block]) -> BigUInt {
        var total = BigUInt()
        for block in blocks where (3...8).contains(block.difficulty) {
            total = total + BigUInt(1).shiftedLeft(bits: block.difficulty * 4)
        }
        return total
    }
    /// Kedalaman reorg dari rantai lokal ke rantai baru.
    public static func reorgDepth(local: [Block], fresh: [Block]) -> Int {
        var common = 0
        while common < local.count, common < fresh.count,
              local[common].hash == fresh[common].hash {
            common += 1
        }
        return local.count - common
    }

    /// Ukuran byte JSON kanonik blok utuh, persis
    /// Block::canonicalSize node C++: kunci terurut, tanpa spasi,
    /// tx memuat txid dan sig. Semua string ASCII tervalidasi.
    public static func canonicalBlockSize(_ block: Block) -> Int {
        var out = "{\"difficulty\":\(block.difficulty)"
            + ",\"hash\":\"\(block.hash)\""
            + ",\"index\":\(block.index)"
            + ",\"merkle_root\":\"\(block.merkleRoot)\""
            + ",\"nonce\":\(block.nonce)"
            + ",\"prev_hash\":\"\(block.prevHash)\""
            + ",\"timestamp\":\(block.timestamp),\"txs\":["
        for (j, tx) in block.txs.enumerated() {
            if j > 0 { out += "," }
            out += "{\"amount\":\(tx.amountLi)"
            if !tx.isCoinbase { out += ",\"fee\":\(tx.feeLi)" }
            out += ",\"nonce\":\(tx.nonce)"
                + ",\"pubkey\":\"\(tx.pubkey)\""
                + ",\"recipient\":\"\(tx.recipient)\""
                + ",\"sender\":\"\(tx.sender)\",\"sig\":["
            if !tx.sigR.isEmpty {
                out += "\"\(tx.sigR)\",\"\(tx.sigS)\""
            }
            out += "],\"txid\":\"\(tx.txid)\"}"
        }
        out += "]}"
        return out.utf8.count
    }

    /// Validasi konsensus penuh, termasuk fee dan maturity.
    public static func validate(blocks: [Block],
                                now: Int64 = Int64(Date().timeIntervalSince1970)) -> Bool {
        guard !blocks.isEmpty else { return false }
        var balances: [String: Int64] = [:]
        var nonces: [String: Int64] = [:]
        var lots: [String: [(unlockHeight: Int, amount: Int64)]] = [:]
        var locked: [String: Int64] = [:]
        var seenTxids = Set<String>()
        for (i, block) in blocks.enumerated() {
            guard block.index == i, (3...8).contains(block.difficulty),
                  block.nonce >= 0, block.timestamp >= genesisTimestamp,
                  block.timestamp <= now + 7200 else { return false }
            if i == 0, block.hash != genesisHash { return false }
            if i > 0 {
                guard block.prevHash == blocks[i - 1].hash else { return false }
                let previous = blocks[max(0, i - 11)..<i]
                    .map { $0.timestamp }.sorted()
                guard block.timestamp > previous[previous.count / 2]
                else { return false }
                guard timewarpRuleOk(index: i, timestamp: block.timestamp,
                                     parentTimestamp: blocks[i - 1].timestamp)
                else { return false }
                var expected = blocks[i - 1].difficulty
                if i >= 11, i % 10 == 1 {
                    let elapsed = blocks[i - 1].timestamp - blocks[i - 10].timestamp
                    if elapsed < 270 { expected += 1 }
                    else if elapsed > 1080 { expected -= 1 }
                    expected = max(3, min(8, expected))
                }
                guard block.difficulty == expected else { return false }
            }
            guard blockHash(index: i, prevHash: block.prevHash,
                            nonce: block.nonce, merkleRoot: block.merkleRoot,
                            timestamp: block.timestamp,
                            difficulty: block.difficulty) == block.hash,
                  block.hash.hasPrefix(String(repeating: "0", count: block.difficulty))
            else { return false }
            // Lot coinbase yang sudah matang di blok ini terbuka.
            for address in Array(lots.keys) {
                var remaining: [(unlockHeight: Int, amount: Int64)] = []
                for lot in lots[address] ?? [] {
                    if lot.unlockHeight <= i {
                        locked[address, default: 0] -= lot.amount
                    } else {
                        remaining.append(lot)
                    }
                }
                lots[address] = remaining
            }
            guard !block.txs.isEmpty, block.txs.count <= maxTxPerBlock
            else { return false }
            guard canonicalBlockSize(block) <= maxBlockBytes
            else { return false }
            var totalFees: Int64 = 0
            for (j, tx) in block.txs.enumerated() {
                guard seenTxids.insert(tx.txid).inserted else { return false }
                if j == 0 {
                    guard tx.isCoinbase, tx.nonce == Int64(i),
                          tx.pubkey.isEmpty, tx.sigR.isEmpty, tx.sigS.isEmpty
                    else { return false }
                    if i > 0, !Crypto.validAddress(tx.recipient) { return false }
                } else {
                    guard !tx.isCoinbase,
                          Crypto.validAddress(tx.sender),
                          Crypto.validAddress(tx.recipient),
                          tx.amountLi > 0, tx.amountLi <= Amount.maxLi,
                          tx.nonce >= 0, Fee.validFee(tx.feeLi),
                          isLowerHex(tx.pubkey, chars: 66),
                          isLowerHex(tx.sigR, chars: 64),
                          isLowerHex(tx.sigS, chars: 64),
                          Crypto.address(ofPubHex: tx.pubkey) == tx.sender,
                          Crypto.verify(pubHex: tx.pubkey,
                                        digest: Hash.unhex(tx.txid) ?? [],
                                        rHex: tx.sigR, sHex: tx.sigS),
                          tx.nonce == (nonces[tx.sender] ?? 0)
                    else { return false }
                    let spendable = (balances[tx.sender] ?? 0)
                        - (locked[tx.sender] ?? 0)
                    guard spendable >= tx.amountLi + tx.feeLi else { return false }
                    balances[tx.sender, default: 0] -= tx.amountLi + tx.feeLi
                    balances[tx.recipient, default: 0] += tx.amountLi
                    nonces[tx.sender] = tx.nonce + 1
                    totalFees += tx.feeLi
                }
            }
            let coinbase = block.txs[0]
            guard coinbase.amountLi == blockReward(height: i) + totalFees
            else { return false }
            balances[coinbase.recipient, default: 0] += coinbase.amountLi
            lots[coinbase.recipient, default: []]
                .append((i + Maturity.coinbaseMaturity, coinbase.amountLi))
            locked[coinbase.recipient, default: 0] += coinbase.amountLi
        }
        return true
    }

    public static func balance(of address: String, blocks: [Block]) -> BalanceInfo {
        var info = BalanceInfo()
        let height = blocks.count - 1
        for block in blocks {
            for tx in block.txs {
                if tx.sender == address {
                    info.totalLi -= tx.amountLi + tx.feeLi
                    info.nextNonce = max(info.nextNonce, tx.nonce + 1)
                }
                if tx.recipient == address {
                    info.totalLi += tx.amountLi
                    if tx.isCoinbase,
                       !Maturity.isMature(coinbaseHeight: block.index,
                                          spendHeight: height + 1) {
                        info.immatureLi += tx.amountLi
                    }
                }
            }
        }
        return info
    }
    public static func history(of address: String, blocks: [Block]) -> [HistoryItem] {
        var out: [HistoryItem] = []
        for block in blocks.reversed() {
            for tx in block.txs.reversed() {
                if tx.isCoinbase, tx.recipient == address {
                    out.append(HistoryItem(blockHeight: block.index,
                        txid: tx.txid, incoming: true, isCoinbase: true,
                        party: "COINBASE", amountLi: tx.amountLi, feeLi: 0))
                } else if tx.sender == address {
                    out.append(HistoryItem(blockHeight: block.index,
                        txid: tx.txid, incoming: false, isCoinbase: false,
                        party: tx.recipient, amountLi: tx.amountLi,
                        feeLi: tx.feeLi))
                } else if tx.recipient == address {
                    out.append(HistoryItem(blockHeight: block.index,
                        txid: tx.txid, incoming: true, isCoinbase: false,
                        party: tx.sender, amountLi: tx.amountLi,
                        feeLi: tx.feeLi))
                }
            }
        }
        return out
    }
}
