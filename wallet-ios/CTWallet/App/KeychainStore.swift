// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import Foundation
import Security
import LocalAuthentication

/// Penyimpanan rahasia di Keychain perangkat ini saja
/// (WhenUnlockedThisDeviceOnly, tidak ikut cadangan iCloud).
/// Yang disimpan hanya blob vault terenkripsi kata sandi;
/// frasa pemulihan tidak pernah ditulis polos ke penyimpanan.
/// Kata sandi untuk buka biometrik, bila diaktifkan pengguna,
/// disimpan sebagai item Keychain terpisah yang dilindungi
/// kontrol akses biometrik perangkat.
enum KeychainStore {
    private static let service = "com.chinesetahil.wallet"
    static let vaultAccount = "vault"
    static let biometricPasswordAccount = "biometric-password"

    static func save(_ value: String, account: String) -> Bool {
        let data = Data(value.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
        var attributes = query
        attributes[kSecValueData as String] = data
        attributes[kSecAttrAccessible as String] =
            kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        return SecItemAdd(attributes as CFDictionary, nil) == errSecSuccess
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

    // MARK: Buka biometrik (opsional, atas pilihan pengguna)
    static var biometricAvailable: Bool {
        let context = LAContext()
        var error: NSError?
        return context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics,
                                         error: &error)
    }
    static var biometricTypeName: String {
        let context = LAContext()
        _ = context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics,
                                      error: nil)
        switch context.biometryType {
        case .faceID: return "Face ID"
        case .touchID: return "Touch ID"
        case .opticID: return "Optic ID"
        default: return "Biometrik"
        }
    }
    static func saveBiometricPassword(_ password: String) -> Bool {
        var error: Unmanaged<CFError>?
        guard let access = SecAccessControlCreateWithFlags(
            nil, kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
            [.biometryCurrentSet], &error) else { return false }
        delete(account: biometricPasswordAccount)
        let attributes: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: biometricPasswordAccount,
            kSecValueData as String: Data(password.utf8),
            kSecAttrAccessControl as String: access,
        ]
        return SecItemAdd(attributes as CFDictionary, nil) == errSecSuccess
    }
    /// Membaca item ini memicu prompt Face ID/Touch ID sistem.
    static func loadBiometricPassword(reason: String) -> String? {
        let context = LAContext()
        context.localizedReason = reason
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: biometricPasswordAccount,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
            kSecUseAuthenticationContext as String: context,
        ]
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess,
              let data = item as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }
    static func deleteBiometricPassword() {
        delete(account: biometricPasswordAccount)
    }
}
