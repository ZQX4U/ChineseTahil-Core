// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation
import Security

/// Penyimpanan rahasia di Keychain perangkat ini saja
/// (WhenUnlockedThisDeviceOnly, tidak ikut cadangan iCloud).
/// Yang disimpan hanya blob vault terenkripsi kata sandi;
/// frasa pemulihan tidak pernah ditulis polos ke penyimpanan.
enum KeychainStore {
    private static let service = "com.chinesetahil.wallet"
    static let vaultAccount = "vault"

    static func save(_ value: String, account: String) -> Bool {
        let data = Data(value.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        // Perbarui di tempat secara atomik: item lama tidak pernah
        // dihapus sebelum nilai baru berhasil ditulis, jadi kegagalan
        // simpan tidak menghilangkan vault yang masih berlaku.
        let update: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String:
                kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
        ]
        let status = SecItemUpdate(query as CFDictionary,
                                   update as CFDictionary)
        if status == errSecSuccess { return true }
        guard status == errSecItemNotFound else { return false }
        var attributes = query
        attributes[kSecValueData as String] = data
        attributes[kSecAttrAccessible as String] =
            kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        let added = SecItemAdd(attributes as CFDictionary, nil)
        if added == errSecSuccess { return true }
        // Balapan dengan penulis lain: item kini ada, perbarui saja.
        return added == errSecDuplicateItem
            && SecItemUpdate(query as CFDictionary,
                             update as CFDictionary) == errSecSuccess
    }
    static func load(account: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess,
              let data = item as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }
    static func delete(account: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
    }
    static var hasVault: Bool { load(account: vaultAccount) != nil }
}
