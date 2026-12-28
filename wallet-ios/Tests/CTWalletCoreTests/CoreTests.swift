// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import XCTest
@testable import CTWalletCore

/// Vektor emas yang sama dengan Android, desktop, dan node:
/// frasa yang sama harus menghasilkan alamat yang sama, dan
/// transaksi contoh harus menghasilkan txid/tanda tangan sama.
final class CoreTests: XCTestCase {
    let testMnemonic = "abandon abandon abandon abandon abandon abandon "
        + "abandon abandon abandon abandon abandon about"

    func testHashVectors() {
        XCTAssertEqual(Hash.hex(Hash.sha256(Array("abc".utf8))),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        XCTAssertEqual(Hash.hex(Hash.sha512(Array("abc".utf8))),
            "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a"
            + "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f")
    }
    func testAESVector() {
        // Vektor FIPS 197 AES-256.
        let key = Hash.unhex("000102030405060708090a0b0c0d0e0f"
            + "101112131415161718191a1b1c1d1e1f")!
        let plain = Hash.unhex("00112233445566778899aabbccddeeff")!
        let cipher = AES256.encryptBlock(key: key, block: plain)
        XCTAssertEqual(Hash.hex(cipher), "8ea2b7ca516745bfeafc49904b496089")
        XCTAssertEqual(AES256.decryptBlock(key: key, block: cipher), plain)
    }
    func testPrivOneAddress() {
        XCTAssertEqual(Crypto.pubHex(priv: BigUInt(1)),
            "0279be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798")
        XCTAssertEqual(Crypto.address(priv: BigUInt(1)),
            "CT2Qew9628up4XwNAGWsP66GfaBhicW973g")
        XCTAssertTrue(Crypto.validAddress("CT2Qew9628up4XwNAGWsP66GfaBhicW973g"))
        XCTAssertFalse(Crypto.validAddress("CT2Qew9628up4XwNAGWsP66GfaBhicW973h"))
        XCTAssertFalse(Crypto.validAddress("CTGENESISBURNADDRESS00000000000000"))
    }
    func testBip39GoldenAccounts() {
        XCTAssertEqual(Bip39.fromEntropy([UInt8](repeating: 0, count: 16)),
                       testMnemonic)
        XCTAssertTrue(Bip39.valid(testMnemonic))
        XCTAssertTrue(Bip39.valid("  ABANDON  abandon\tabandon abandon\n"
            + "abandon abandon abandon abandon abandon abandon abandon ABOUT  "))
        XCTAssertFalse(Bip39.valid(testMnemonic.replacingOccurrences(
            of: "about", with: "zoo")))
        let goldenPriv = [
            "0a8773a6941f6c6917ea9ca80700989e9349e4dfe52f9f00516b4d9426984fd6",
            "860a7181303604c4c3417596da65bf1866fae7945a0e790c7fffec5ce495d4db",
            "d9747a599925b07e066037889919c0844e6aab03c084d78e4946dc1f7859dbc0"]
        let goldenAddr = ["CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94",
                          "CT9ryhFLHAUErENQYkcLQAnnqiMDX7YyidM"]
        for account in 0..<3 {
            let priv = Bip39.derivePriv(mnemonic: testMnemonic, account: account)
            XCTAssertEqual(priv?.hex64, goldenPriv[account])
            if account < goldenAddr.count {
                XCTAssertEqual(priv.flatMap { Crypto.address(priv: $0) },
                               goldenAddr[account])
            }
        }
        XCTAssertNil(Bip39.derivePriv(mnemonic: testMnemonic, account: 20))
        XCTAssertNil(Bip39.derivePriv(mnemonic: testMnemonic, account: -1))
    }
    func testSignedTxGolden() {
        // Contoh transaksi bertanda tangan dari golden_vectors.json.
        let tx = Tx.signed(priv: BigUInt(1),
                           recipient: "CTLoDDFaA7ynCsR28K4XgTRQVnkPUxcmzQ6",
                           amountLi: 12345, feeLi: 1, nonce: 0)
        XCTAssertEqual(tx?.sender, "CT2Qew9628up4XwNAGWsP66GfaBhicW973g")
        XCTAssertEqual(tx?.txid,
            "4a6ed49267d114a5ddca2a1c8f60c4d0b898071d05f448ed103fff77df450889")
        XCTAssertEqual(tx?.sigR,
            "0c976cbf5e8b798101a1f3f74c3fd4931fcc7f6e84bb69332f908722809bff03")
        XCTAssertEqual(tx?.sigS,
            "421d57b866dee979c104c713292fddf03b47ee3150964889640b454ac2596902")
        guard let tx else { return }
        XCTAssertTrue(Crypto.verify(pubHex: tx.pubkey,
                                    digest: Hash.unhex(tx.txid)!,
                                    rHex: tx.sigR, sHex: tx.sigS))
        // Hex huruf besar dan high-S ditolak.
        XCTAssertFalse(Crypto.verify(pubHex: tx.pubkey.uppercased(),
                                     digest: Hash.unhex(tx.txid)!,
                                     rHex: tx.sigR, sHex: tx.sigS))
        XCTAssertFalse(Crypto.verify(pubHex: tx.pubkey,
                                     digest: Hash.unhex(tx.txid)!,
                                     rHex: tx.sigR.uppercased(), sHex: tx.sigS))
        XCTAssertFalse(Crypto.verify(pubHex: tx.pubkey,
                                     digest: Hash.unhex(tx.txid)!,
                                     rHex: tx.sigR, sHex: tx.sigS.uppercased()))
        XCTAssertNil(Crypto.address(ofPubHex: tx.pubkey.uppercased()))
        let sHigh = (Crypto.n - BigUInt(hex: tx.sigS)!).hex64
        XCTAssertFalse(Crypto.verify(pubHex: tx.pubkey,
                                     digest: Hash.unhex(tx.txid)!,
                                     rHex: tx.sigR, sHex: sHigh))
    }
    func testAmountFeeMaturity() {
        XCTAssertEqual(Amount.parseLi("1,5"), 1500)
        XCTAssertEqual(Amount.parseLi("1.500"), 1500)
        XCTAssertEqual(Amount.parseLi("0,001"), 1)
        XCTAssertEqual(Amount.parseLi(",5"), 500)
        for bad in ["-1", "0", "+1", "1e3", "1 000", "1.500.000",
                    "1,500.25", "0,0001", "abc", "1000001"] {
            XCTAssertNil(Amount.parseLi(bad), bad)
        }
        XCTAssertEqual(Fee.recommendedFeeLi(mempoolSize: 0), 1)
        XCTAssertEqual(Fee.recommendedFeeLi(mempoolSize: 100), 2)
        XCTAssertEqual(Fee.recommendedFeeLi(mempoolSize: 300), 5)
        XCTAssertEqual(Fee.recommendedFeeLi(mempoolSize: 600), 10)
        XCTAssertFalse(Fee.validFee(0))
        XCTAssertEqual(Fee.maxAmountLi(matureLi: 50000, feeLi: 1), 49999)
        XCTAssertFalse(Maturity.isMature(coinbaseHeight: 5, spendHeight: 104))
        XCTAssertTrue(Maturity.isMature(coinbaseHeight: 5, spendHeight: 105))
        XCTAssertEqual(ChainRules.blockReward(height: 0), 50000)
        XCTAssertEqual(ChainRules.blockReward(height: 9999), 50000)
        XCTAssertEqual(ChainRules.blockReward(height: 10000), 25000)
        XCTAssertEqual(ChainRules.blockReward(height: 160000), 0)
    }
    func testSendGuard() {
        let address = "CT2Qew9628up4XwNAGWsP66GfaBhicW973g"
        XCTAssertEqual(SendGuard.parse(address)?.address, address)
        XCTAssertEqual(SendGuard.parse("chinesetahil:\(address)?amount=1.5")?.amountLi,
                       1500)
        XCTAssertNil(SendGuard.parse("chinesetahil:\(address)?amount=1&x=2"))
        XCTAssertNil(SendGuard.parse("bitcoin:\(address)"))
        XCTAssertNil(SendGuard.parse("\(address)#fragmen"))
        XCTAssertEqual(SendGuard.paymentURI(address: address, amountLi: 1500),
                       "chinesetahil:\(address)?amount=1.500")
        XCTAssertTrue(SendGuard.looksSimilar(
            address, "CT2Qew" + String(repeating: "1", count: 24) + "W973g"))
        XCTAssertFalse(SendGuard.looksSimilar(address, address))
    }
    func testVaultRoundTripAndTamper() {
        let blob = Vault.encrypt(secret: "kata sandi yang panjang",
                                 plaintext: testMnemonic)
        XCTAssertTrue(blob.hasPrefix("v3:210000:"))
        XCTAssertEqual(Vault.decrypt(secret: "kata sandi yang panjang",
                                     stored: blob), testMnemonic)
        XCTAssertNil(Vault.decrypt(secret: "kata sandi salah sekali",
                                   stored: blob))
        var tampered = Array(blob)
        tampered[tampered.count - 5] = tampered[tampered.count - 5] == "A" ? "B" : "A"
        XCTAssertNil(Vault.decrypt(secret: "kata sandi yang panjang",
                                   stored: String(tampered)))
        XCTAssertNotNil(Vault.passwordError("pendek"))
        XCTAssertNotNil(Vault.passwordError("12345678"))
        XCTAssertNil(Vault.passwordError("kata sandi panjang"))
        // Fixture v2 lama (AES/CBC + HMAC) wajib tetap terbuka.
        let v2Fixture = "v2:210000:AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=:"
            + "AAECAwQFBgcICQoLDA0ODw==:"
            + "00pKU0x0VqOzsy+XhzgBo7Qko+5viDF/d08HCBah539fDJb+4KsMr2ExIkyJzblGl5921X42LC849LrOgDCesxcuNbah5UXhoe0eRD8BFzAXrqDKP7HD23Fl8JEe+99Q:"
            + "8p9hk/hOODT3pYRIBDRe//m2xEL4aJdCAunTC47oYik="
        XCTAssertEqual(Vault.decrypt(secret: "kata sandi fixture lama",
                                     stored: v2Fixture), testMnemonic)
        XCTAssertNil(Vault.decrypt(secret: "kata sandi fixture salah",
                                   stored: v2Fixture))
        // Fixture v3 deterministik yang sama dipakai tes Android:
        // membuktikan GCM Swift membuka blob buatan Java.
        let v3Fixture = "v3:210000:AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=:"
            + "ICEiIyQlJicoKSor:"
            + "vRxOi5aKnXhhdMmu5+XYZi08fcaXPoijxmnzKJTSGHxxiBtkoKk5BKK/yci5UnwMHUwo7ztZkWx/ZgNp9FwyUqD/qDMyuQNuNlWbQSxtY1UzSvi+TBQUJgZIyGBKrr7FlA8o3L/98sNLZZBz5w=="
        XCTAssertEqual(Vault.decrypt(secret: "kata sandi fixture v3",
                                     stored: v3Fixture), testMnemonic)
        XCTAssertNil(Vault.decrypt(secret: "kata sandi fixture v3",
                                   stored: v3Fixture.replacingOccurrences(
                                       of: "v3:210000:", with: "v3:10000:")))
        let fresh = Vault.reencrypt(oldSecret: "kata sandi yang panjang",
                                    newSecret: "kata sandi baru yang panjang",
                                    stored: blob)
        XCTAssertEqual(fresh.flatMap {
            Vault.decrypt(secret: "kata sandi baru yang panjang", stored: $0)
        }, testMnemonic)
    }
    func testGenesisBlock() throws {
        let coinbase = Tx(sender: "COINBASE",
                          recipient: ChainRules.genesisBurnAddress,
                          amountLi: 50000, feeLi: 0, nonce: 0,
                          pubkey: "", sigR: "", sigS: "",
                          txid: Fee.coinbaseTxid(
                            recipient: ChainRules.genesisBurnAddress,
                            amountLi: 50000, nonce: 0))
        XCTAssertEqual(coinbase.txid,
            "773270f853acde2b9d5bce2801ceb37420f73a6546bc2f35ef160abaf2858896")
        let root = ChainRules.merkleRoot(txs: [coinbase])
        XCTAssertEqual(root, coinbase.txid)
        let hash = ChainRules.blockHash(
            index: 0, prevHash: ChainRules.zero64, nonce: 31900,
            merkleRoot: root, timestamp: ChainRules.genesisTimestamp,
            difficulty: 4)
        XCTAssertEqual(hash, ChainRules.genesisHash)
        let genesis = Block(index: 0, timestamp: ChainRules.genesisTimestamp,
                            prevHash: ChainRules.zero64, hash: hash,
                            merkleRoot: root, nonce: 31900, difficulty: 4,
                            txs: [coinbase])
        XCTAssertTrue(ChainRules.validate(blocks: [genesis],
                                          now: ChainRules.genesisTimestamp))
        // Ukuran kanonik genesis persis node C++/Python: 496 byte.
        XCTAssertEqual(ChainRules.canonicalBlockSize(genesis), 496)
        XCTAssertEqual(ChainRules.maxBlockBytes, 256 * 1024)
        // Median-time-past ketat: blok 1 bertimestamp sama dengan
        // genesis (median satu blok sebelumnya) ditolak, sama node.
        let miner = "CT2Qew9628up4XwNAGWsP66GfaBhicW973g"
        let cb1 = Tx(sender: "COINBASE", recipient: miner,
                     amountLi: 50000, feeLi: 0, nonce: 1,
                     pubkey: "", sigR: "", sigS: "",
                     txid: Fee.coinbaseTxid(recipient: miner,
                                            amountLi: 50000, nonce: 1))
        let root1 = ChainRules.merkleRoot(txs: [cb1])
        var nonce: Int64 = 0
        var hash1 = ""
        while true {
            hash1 = ChainRules.blockHash(
                index: 1, prevHash: genesis.hash, nonce: nonce,
                merkleRoot: root1,
                timestamp: ChainRules.genesisTimestamp, difficulty: 4)
            if hash1.hasPrefix("0000") { break }
            nonce += 1
        }
        let equalMtp = Block(index: 1,
                             timestamp: ChainRules.genesisTimestamp,
                             prevHash: genesis.hash, hash: hash1,
                             merkleRoot: root1, nonce: nonce,
                             difficulty: 4, txs: [cb1])
        XCTAssertFalse(ChainRules.validate(
            blocks: [genesis, equalMtp],
            now: ChainRules.genesisTimestamp + 3600))
    }
    func testStrictJSON() throws {
        let value = try StrictJSON.parse("{\"a\":1,\"b\":[true,null,\"x\"]}")
        XCTAssertEqual(value.field("a")?.intValue, 1)
        XCTAssertThrowsError(try StrictJSON.parse("{\"a\":1,\"a\":2}"))
        XCTAssertThrowsError(try StrictJSON.parse("{\"a\":1.5}"))
        XCTAssertThrowsError(try StrictJSON.parse("{\"a\":1} sampah"))
        XCTAssertThrowsError(try StrictJSON.parse("[1e3]"))
    }
    func testI18nAndNews() {
        XCTAssertEqual(I18n.table.count, 314)
        XCTAssertEqual(I18n.t("choose_account", lang: .id), "Ganti Akun")
        XCTAssertEqual(I18n.t("choose_account", lang: .en), "Switch Account")
        XCTAssertEqual(News.sources.count, 25)
        let xml = """
        <rss><channel><item><title>Judul &amp; Uji</title>
        <link>https://cointelegraph.com/news/uji</link>
        <description>Ringkasan</description>
        <pubDate>Fri, 26 Dec 2026 03:00:00 +0700</pubDate></item></channel></rss>
        """
        let items = News.parse(xml: xml, sourceName: "Cointelegraph")
        XCTAssertEqual(items.first?.title, "Judul & Uji")
        XCTAssertEqual(items.first?.link, "https://cointelegraph.com/news/uji")
    }
    func testAddressBook() {
        var list: [AddressBookEntry] = []
        let address = "CT2Qew9628up4XwNAGWsP66GfaBhicW973g"
        XCTAssertNil(AddressBook.add(to: &list, name: "Uji", address: address,
                                     max: AddressBook.maxContacts))
        XCTAssertNotNil(AddressBook.add(to: &list, name: "Lain",
                                        address: address,
                                        max: AddressBook.maxContacts))
        XCTAssertEqual(AddressBook.parse(AddressBook.serialize(list),
                                         max: AddressBook.maxContacts), list)
    }
    func testEnc1PeerEpk() throws {
        // Sah hanya caps enc1 + epk hex huruf kecil 64; selain itu
        // nil sehingga wallet jatuh ke teks biasa (node lama).
        let good = try StrictJSON.parse(
            "{\"caps\":[\"range\",\"enc1\"],\"epk\":\""
            + String(repeating: "a", count: 64) + "\"}")
        XCTAssertEqual(Enc1.peerEpk(version: good)?.count, 32)
        for bad in [
            "{\"caps\":[\"range\"],\"epk\":\""
                + String(repeating: "a", count: 64) + "\"}",
            "{\"caps\":[\"enc1\"],\"epk\":\""
                + String(repeating: "A", count: 64) + "\"}",
            "{\"caps\":[\"enc1\"],\"epk\":\"abc\"}",
            "{\"caps\":[\"enc1\"]}",
        ] {
            XCTAssertNil(Enc1.peerEpk(
                version: try StrictJSON.parse(bad)), bad)
        }
    }
    #if canImport(CryptoKit)
    func testEnc1RoundTripAndReject() throws {
        let ea = try XCTUnwrap(Enc1.Ephemeral.generate())
        let eb = try XCTUnwrap(Enc1.Ephemeral.generate())
        XCTAssertEqual(ea.publicKeyHex.count, 64)
        XCTAssertEqual(ea.publicKeyHex, ea.publicKeyHex.lowercased())
        let initiator = try XCTUnwrap(
            ea.derive(peerEpk: eb.publicKey, initiator: true))
        let responder = try XCTUnwrap(
            eb.derive(peerEpk: ea.publicKey, initiator: false))
        let f0 = try XCTUnwrap(
            initiator.encryptFrame("{\"type\":\"ping\"}"))
        XCTAssertTrue(f0.hasPrefix("{\"type\":\"enc\",\"n\":0,\"ct\":\""))
        XCTAssertEqual(
            responder.decryptFrame(try StrictJSON.parse(f0)),
            "{\"type\":\"ping\"}")
        // Replay frame yang sama ditolak.
        XCTAssertNil(responder.decryptFrame(try StrictJSON.parse(f0)))
        let r0 = try XCTUnwrap(responder.encryptFrame(
            "{\"type\":\"verack\",\"magic\":\"CTAHIL\"}"))
        XCTAssertEqual(
            initiator.decryptFrame(try StrictJSON.parse(r0)),
            "{\"type\":\"verack\",\"magic\":\"CTAHIL\"}")
        // Tamper ciphertext ditolak, frame sah tetap diterima.
        let f1 = try XCTUnwrap(
            initiator.encryptFrame("{\"type\":\"get_mempool\"}"))
        var tampered = f1
        let ctStart = try XCTUnwrap(
            tampered.range(of: "\"ct\":\"")?.upperBound)
        let first = tampered[ctStart]
        tampered.replaceSubrange(
            ctStart...ctStart, with: first == "A" ? "B" : "A")
        XCTAssertNil(responder.decryptFrame(
            try StrictJSON.parse(tampered)))
        XCTAssertEqual(
            responder.decryptFrame(try StrictJSON.parse(f1)),
            "{\"type\":\"get_mempool\"}")
        // Frame teks biasa sesudah enc ditolak; epk nol ditolak.
        XCTAssertNil(responder.decryptFrame(
            try StrictJSON.parse("{\"type\":\"ping\"}")))
        XCTAssertNil(ea.derive(peerEpk: [UInt8](repeating: 0, count: 32),
                               initiator: true))
    }
    #endif
}
