// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation
import SwiftUI

/// Keadaan wallet dan seluruh alur keamanan:
/// - frasa pemulihan hanya hidup di memori selama wallet terbuka,
///   tersimpan terenkripsi kata sandi di Keychain perangkat ini;
/// - salah kata sandi 5 kali mengunci 5 menit;
/// - kunci otomatis setelah 2 menit di latar belakang;
/// - sinkron otomatis tiap 15 detik selama aplikasi di depan;
/// - kirim wajib verifikasi kata sandi ulang sebelum tanda tangan.
@MainActor
final class WalletStore: ObservableObject {
    enum Phase: Equatable {
        case welcome          // belum ada wallet
        case locked           // ada wallet, menunggu kata sandi
        case unlocked
    }
    @Published var phase: Phase
    @Published var lang: I18n.Lang {
        didSet { UserDefaults.standard.set(lang.rawValue, forKey: "app_language") }
    }
    @Published var accountIndex: Int {
        didSet { UserDefaults.standard.set(accountIndex, forKey: "account_index") }
    }
    @Published var blocks: [Block] = []
    @Published var nodeOnline = false
    @Published var syncNoteKey = "node_offline_local"
    @Published var mempoolSize = 0
    @Published var hideBalance: Bool {
        didSet { UserDefaults.standard.set(hideBalance, forKey: "hide_balance") }
    }
    @Published var contacts: [AddressBookEntry] {
        didSet {
            UserDefaults.standard.set(AddressBook.serialize(contacts),
                                      forKey: "contacts")
        }
    }
    @Published var watchList: [AddressBookEntry] {
        didSet {
            UserDefaults.standard.set(AddressBook.serialize(watchList),
                                      forKey: "watch_only")
        }
    }
    @Published var newsItems: [NewsItem] = []
    @Published var newsLoading = false
    @Published var biometricEnabled: Bool {
        didSet { UserDefaults.standard.set(biometricEnabled, forKey: "biometric_enabled") }
    }
    @Published var isSyncing = false
    @Published var accountAddresses: [Int: String] = [:]

    private var mnemonic: String?
    private var pendingNonce: Int64 = -1
    private var pollTask: Task<Void, Never>?
    private var backgroundedAt: Date?

    init() {
        let defaults = UserDefaults.standard
        lang = I18n.Lang(rawValue: defaults.string(forKey: "app_language") ?? "id") ?? .id
        accountIndex = min(max(defaults.integer(forKey: "account_index"), 0),
                           Bip39.maxAccounts - 1)
        hideBalance = defaults.bool(forKey: "hide_balance")
        contacts = AddressBook.parse(defaults.string(forKey: "contacts") ?? "",
                                     max: AddressBook.maxContacts)
        watchList = AddressBook.parse(defaults.string(forKey: "watch_only") ?? "",
                                      max: AddressBook.maxWatch)
        biometricEnabled = defaults.bool(forKey: "biometric_enabled")
        phase = KeychainStore.hasVault ? .locked : .welcome
        blocks = Self.loadChainCache()
    }

    func t(_ key: String, _ args: String...) -> String {
        I18n.t(key, lang: lang, args: args)
    }

    // MARK: Akun aktif
    var priv: BigUInt? {
        guard let mnemonic else { return nil }
        return Bip39.derivePriv(mnemonic: mnemonic, account: accountIndex)
    }
    var address: String {
        if let cached = accountAddresses[accountIndex] { return cached }
        guard let priv, let address = Crypto.address(priv: priv) else { return "" }
        return address
    }
    var balance: BalanceInfo {
        ChainRules.balance(of: address, blocks: blocks)
    }
    var history: [HistoryItem] {
        ChainRules.history(of: address, blocks: blocks)
    }
    var recommendedFeeLi: Int64 {
        Fee.recommendedFeeLi(mempoolSize: mempoolSize)
    }
    var chainHeight: Int { max(0, blocks.count - 1) }

    func addressForAccount(_ index: Int) -> String {
        if let cached = accountAddresses[index] { return cached }
        guard let mnemonic,
              let priv = Bip39.derivePriv(mnemonic: mnemonic, account: index),
              let address = Crypto.address(priv: priv) else { return "" }
        accountAddresses[index] = address
        return address
    }
    /// Turunkan alamat semua akun di latar belakang agar dialog
    /// Ganti Akun langsung muncul dengan tampilan pemuatan kaca.
    func loadAllAccountAddresses() async {
        guard let mnemonic else { return }
        let addresses = await Task.detached(priority: .userInitiated) {
            var result: [Int: String] = [:]
            for index in 0..<Bip39.maxAccounts {
                if let priv = Bip39.derivePriv(mnemonic: mnemonic, account: index),
                   let address = Crypto.address(priv: priv) {
                    result[index] = address
                }
            }
            return result
        }.value
        for (index, address) in addresses { accountAddresses[index] = address }
    }
    func switchAccount(_ index: Int) {
        guard (0..<Bip39.maxAccounts).contains(index) else { return }
        accountIndex = index
        _ = addressForAccount(index)
        pendingNonce = -1
        Task { await syncNow() }
    }

    // MARK: Buat / pulihkan / buka / kunci
    /// Simpan wallet baru (frasa sudah dikonfirmasi pengguna).
    func createWallet(mnemonic newMnemonic: String, password: String) -> Bool {
        let blob = Vault.encrypt(secret: password,
                                 plaintext: Bip39.normalize(newMnemonic))
        guard KeychainStore.save(blob, account: KeychainStore.vaultAccount)
        else { return false }
        mnemonic = Bip39.normalize(newMnemonic)
        accountIndex = 0
        accountAddresses = [:]
        _ = addressForAccount(0)
        phase = .unlocked
        startPolling()
        Task { await syncNow() }
        return true
    }

    var lockRemainingSeconds: Int {
        let until = UserDefaults.standard.double(forKey: "pin_lock_until")
        return max(0, Int(until - Date().timeIntervalSince1970))
    }
    /// Dekripsi vault di luar utas utama (PBKDF2 210.000 iterasi).
    nonisolated static func decryptVault(password: String) -> String? {
        guard let blob = KeychainStore.load(account: KeychainStore.vaultAccount),
              let plain = Vault.decrypt(secret: password, stored: blob),
              Bip39.valid(plain) else { return nil }
        return Bip39.normalize(plain)
    }
    /// Terapkan hasil dekripsi yang sudah terbukti benar.
    func applyUnlocked(mnemonic plain: String) {
        UserDefaults.standard.set(0, forKey: "pin_fails")
        mnemonic = plain
        accountAddresses = [:]
        _ = addressForAccount(accountIndex)
        phase = .unlocked
        startPolling()
        Task { await syncNow() }
    }
    func registerFailedUnlock() { registerFailedAttempt() }

    /// null bila berhasil; kunci pesan kesalahan bila gagal.
    func unlock(password: String) -> String? {
        if lockRemainingSeconds > 0 { return "too_many_attempts" }
        guard let blob = KeychainStore.load(account: KeychainStore.vaultAccount)
        else { return "wallet_data_damaged" }
        guard let plain = Vault.decrypt(secret: password, stored: blob),
              Bip39.valid(plain) else {
            registerFailedAttempt()
            return "wrong_locked"
        }
        UserDefaults.standard.set(0, forKey: "pin_fails")
        mnemonic = Bip39.normalize(plain)
        accountAddresses = [:]
        _ = addressForAccount(accountIndex)
        phase = .unlocked
        startPolling()
        Task { await syncNow() }
        return nil
    }
    private func registerFailedAttempt() {
        let defaults = UserDefaults.standard
        let fails = defaults.integer(forKey: "pin_fails") + 1
        if fails >= 5 {
            defaults.set(Date().timeIntervalSince1970 + 5 * 60,
                         forKey: "pin_lock_until")
            defaults.set(0, forKey: "pin_fails")
        } else {
            defaults.set(fails, forKey: "pin_fails")
        }
    }
    func unlockWithBiometrics() -> String? {
        guard biometricEnabled,
              let password = KeychainStore.loadBiometricPassword(
                reason: t("bio_prompt_title")) else {
            return "bio_unlock_failed"
        }
        return unlock(password: password)
    }
    func lock() {
        mnemonic = nil
        accountAddresses = [:]
        pendingNonce = -1
        stopPolling()
        phase = KeychainStore.hasVault ? .locked : .welcome
    }
    /// Verifikasi kata sandi tanpa mengubah keadaan (kirim,
    /// lihat frasa/kunci privat, ganti kata sandi).
    func verifyPassword(_ password: String) -> Bool {
        guard let blob = KeychainStore.load(account: KeychainStore.vaultAccount),
              let plain = Vault.decrypt(secret: password, stored: blob),
              let mnemonic else { return false }
        return Bip39.normalize(plain) == mnemonic
    }
    func changePassword(current: String, new: String) -> String? {
        guard let blob = KeychainStore.load(account: KeychainStore.vaultAccount),
              let fresh = Vault.reencrypt(oldSecret: current, newSecret: new,
                                          stored: blob),
              KeychainStore.save(fresh, account: KeychainStore.vaultAccount)
        else { return "current_password_wrong" }
        if biometricEnabled {
            _ = KeychainStore.saveBiometricPassword(new)
        }
        return nil
    }
    func enableBiometrics(password: String) -> Bool {
        guard verifyPassword(password),
              KeychainStore.saveBiometricPassword(password) else { return false }
        biometricEnabled = true
        return true
    }
    func disableBiometrics() {
        KeychainStore.deleteBiometricPassword()
        biometricEnabled = false
    }
    /// Frasa pemulihan hanya sesudah verifikasi kata sandi.
    func revealMnemonic(password: String) -> String? {
        verifyPassword(password) ? mnemonic : nil
    }
    func revealPrivateKeyHex(password: String) -> String? {
        guard verifyPassword(password), let priv else { return nil }
        return priv.hex64
    }

    // MARK: Sinkronisasi
    func syncNow() async {
        guard phase == .unlocked, !isSyncing else { return }
        isSyncing = true
        defer { isSyncing = false }
        let result = await NodeClient.sync(localBlocks: blocks, address: address)
        nodeOnline = result.online
        syncNoteKey = result.noteKey
        mempoolSize = result.mempoolSize
        pendingNonce = result.pendingNonce
        if let fresh = result.blocks {
            blocks = fresh
            Self.saveChainCache(fresh)
        }
    }
    private func startPolling() {
        stopPolling()
        pollTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 15_000_000_000)
                guard let self, self.phase == .unlocked else { return }
                await self.syncNow()
            }
        }
    }
    private func stopPolling() {
        pollTask?.cancel()
        pollTask = nil
    }
    func scenePhaseChanged(_ scenePhase: ScenePhase) {
        switch scenePhase {
        case .background:
            backgroundedAt = Date()
            stopPolling()
        case .active:
            if phase == .unlocked {
                if let backgroundedAt,
                   Date().timeIntervalSince(backgroundedAt) > 2 * 60 {
                    lock()
                } else {
                    startPolling()
                    Task { await syncNow() }
                }
            }
            backgroundedAt = nil
        default:
            break
        }
    }

    // MARK: Kirim
    /// Alur kirim: verifikasi kata sandi, tanda tangan lokal,
    /// kirim ke node, buktikan masuk mempool, sinkron ulang.
    func send(recipient: String, amountLi: Int64, password: String) async -> String? {
        guard verifyPassword(password) else { return "wrong_locked" }
        await syncNow()
        let fee = recommendedFeeLi
        guard Fee.canAfford(matureLi: balance.matureLi,
                            amountLi: amountLi, feeLi: fee)
        else { return "insufficient_balance_fee" }
        let nonce = max(balance.nextNonce, pendingNonce)
        guard let priv,
              let tx = Tx.signed(priv: priv, recipient: recipient,
                                 amountLi: amountLi, feeLi: fee, nonce: nonce)
        else { return "tx_sign_failed" }
        let accepted = await NodeClient.sendTx(tx)
        await syncNow()
        return accepted ? nil : "tx_rejected"
    }

    // MARK: Berita
    func loadNews() async {
        guard !newsLoading else { return }
        newsLoading = true
        defer { newsLoading = false }
        let groups = await withTaskGroup(of: [NewsItem].self) { group in
            for source in News.sources {
                group.addTask {
                    guard let data = try? await NodeClient.fetchCapped(
                            source.feed, maxBytes: 2_000_000),
                          let xml = String(data: data, encoding: .utf8)
                    else { return [] }
                    return News.parse(xml: xml, sourceName: source.name)
                }
            }
            var all: [[NewsItem]] = []
            for await items in group { all.append(items) }
            return all
        }
        let merged = News.merged(groups)
        if !merged.isEmpty { newsItems = merged }
    }

    // MARK: Cache rantai (data publik, dikecualikan dari cadangan)
    private static var chainCacheURL: URL? {
        FileManager.default.urls(for: .applicationSupportDirectory,
                                 in: .userDomainMask).first?
            .appendingPathComponent("chain-cache.json")
    }
    private static func saveChainCache(_ blocks: [Block]) {
        guard let url = chainCacheURL else { return }
        let jsonBlocks = blocks.map { block -> String in
            let txs = block.txs.map { tx -> String in
                if tx.isCoinbase {
                    return "{\"sender\":\"COINBASE\",\"recipient\":\"\(tx.recipient)\","
                        + "\"amount\":\(tx.amountLi),\"nonce\":\(tx.nonce),"
                        + "\"pubkey\":\"\",\"sig\":[],\"txid\":\"\(tx.txid)\"}"
                }
                return tx.jsonString()
            }.joined(separator: ",")
            return "{\"index\":\(block.index),\"timestamp\":\(block.timestamp),"
                + "\"prev_hash\":\"\(block.prevHash)\",\"txs\":[\(txs)],"
                + "\"merkle_root\":\"\(block.merkleRoot)\",\"nonce\":\(block.nonce),"
                + "\"difficulty\":\(block.difficulty),\"hash\":\"\(block.hash)\"}"
        }.joined(separator: ",")
        let text = "{\"blocks\":[\(jsonBlocks)]}"
        try? FileManager.default.createDirectory(
            at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? Data(text.utf8).write(to: url, options: .atomic)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        var mutableURL = url
        try? mutableURL.setResourceValues(values)
    }
    private static func loadChainCache() -> [Block] {
        guard let url = chainCacheURL,
              let data = try? Data(contentsOf: url),
              let value = try? StrictJSON.parse([UInt8](data)),
              let blocksValue = value.field("blocks"),
              let blocks = try? ChainRules.parseChain(blocksValue),
              ChainRules.validate(blocks: blocks) else { return [] }
        return blocks
    }
}
