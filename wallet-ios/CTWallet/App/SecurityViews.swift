// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import SwiftUI
import UIKit

struct SecurityView: View {
    @EnvironmentObject var store: WalletStore
    @Environment(\.dismiss) var dismiss
    @State private var sheet: SecuritySheet?

    enum SecuritySheet: String, Identifiable {
        case language, contacts, watch, biometric, changePassword
        case seed, privateKey, restoreOther
        var id: String { rawValue }
    }

    var body: some View {
        ZStack {
            GlassBackground()
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    HStack {
                        Text(store.t("security"))
                            .font(.title.weight(.bold))
                            .foregroundStyle(Theme.textPrimary)
                        Spacer()
                        Button { dismiss() } label: {
                            Image(systemName: "xmark.circle.fill")
                                .font(.title2)
                                .foregroundStyle(Theme.textMuted)
                        }
                    }
                    Text(store.t("security_warn"))
                        .font(.footnote)
                        .foregroundStyle(.orange)
                    securityRow(icon: "globe", title: store.t("language"),
                                subtitle: store.lang.displayName) { sheet = .language }
                    securityRow(icon: "person.crop.circle.badge.plus",
                                title: store.t("contacts_title"),
                                subtitle: store.t("contacts_sub")) { sheet = .contacts }
                    securityRow(icon: "eye.circle",
                                title: store.t("watch_address"),
                                subtitle: store.t("watch_sub")) { sheet = .watch }
                    securityRow(icon: "faceid", title: store.t("biometric"),
                                subtitle: store.t(store.biometricEnabled
                                    ? "bio_status_active" : "bio_status_inactive")) {
                        sheet = .biometric
                    }
                    securityRow(icon: "key.fill", title: store.t("wallet_password"),
                                subtitle: store.t("password_long_status")) {
                        sheet = .changePassword
                    }
                    securityRow(icon: "list.number", title: store.t("seed_phrase"),
                                subtitle: store.t("seed_subtitle")) { sheet = .seed }
                    securityRow(icon: "lock.doc", title: store.t("private_key"),
                                subtitle: store.t("private_key_sub")) {
                        sheet = .privateKey
                    }
                    securityRow(icon: "arrow.counterclockwise.circle",
                                title: store.t("restore_other_seed"),
                                subtitle: store.t("seed_replace_msg")) {
                        sheet = .restoreOther
                    }
                    GlassCard {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("CTWallet 1.0.0")
                                .font(.headline)
                                .foregroundStyle(Theme.textPrimary)
                            Text("\(store.t("chain_height")): \(store.chainHeight) · "
                                 + store.t(store.syncNoteKey))
                                .font(.footnote)
                                .foregroundStyle(Theme.textMuted)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(18)
                    }
                    GoldButton(title: store.lang == .id ? "Kunci wallet"
                               : store.lang == .en ? "Lock wallet" : "锁定钱包") {
                        dismiss()
                        store.lock()
                    }
                }
                .padding(24)
            }
        }
        .sheet(item: $sheet) { item in
            switch item {
            case .language: LanguageView()
            case .contacts: ContactsView()
            case .watch: WatchView()
            case .biometric: BiometricView()
            case .changePassword: ChangePasswordView()
            case .seed: RevealSecretView(kind: .seed)
            case .privateKey: RevealSecretView(kind: .privateKey)
            case .restoreOther: RestoreOtherView()
            }
        }
    }
    private func securityRow(icon: String, title: String, subtitle: String,
                             action: @escaping () -> Void) -> some View {
        Button(action: action) {
            GlassCard(cornerRadius: 22) {
                HStack(spacing: 14) {
                    ZStack {
                        Circle().fill(.ultraThinMaterial)
                        Circle().fill(Color.white.opacity(0.07))
                        Image(systemName: icon)
                            .foregroundStyle(Theme.goldBright)
                    }
                    .frame(width: 46, height: 46)
                    .overlay(Circle().strokeBorder(Color.white.opacity(0.4), lineWidth: 1))
                    VStack(alignment: .leading, spacing: 3) {
                        Text(title)
                            .font(.headline)
                            .foregroundStyle(Theme.textPrimary)
                        Text(subtitle)
                            .font(.caption)
                            .foregroundStyle(Theme.textMuted)
                            .lineLimit(2)
                            .multilineTextAlignment(.leading)
                    }
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(Theme.textMuted)
                }
                .padding(16)
            }
        }
        .buttonStyle(.plain)
    }
}

struct LanguageView: View {
    @EnvironmentObject var store: WalletStore
    @Environment(\.dismiss) var dismiss
    var body: some View {
        ZStack {
            GlassBackground()
            VStack(alignment: .leading, spacing: 16) {
                Text(store.t("language"))
                    .font(.title2.weight(.bold))
                    .foregroundStyle(Theme.textPrimary)
                Text(store.t("language_msg"))
                    .font(.subheadline)
                    .foregroundStyle(Theme.textMuted)
                ForEach(I18n.Lang.allCases, id: \.self) { lang in
                    Button {
                        store.lang = lang
                        dismiss()
                    } label: {
                        HStack {
                            Text(lang.displayName)
                                .font(.headline)
                                .foregroundStyle(Theme.textPrimary)
                            Spacer()
                            if lang == store.lang {
                                Image(systemName: "checkmark.circle.fill")
                                    .foregroundStyle(Theme.goldBright)
                            }
                        }
                        .padding(18)
                        .background(RoundedRectangle(cornerRadius: 20)
                            .fill(.ultraThinMaterial)
                            .overlay(RoundedRectangle(cornerRadius: 20)
                                .strokeBorder(Color.white.opacity(0.35), lineWidth: 1)))
                    }
                }
                GlassButton(title: store.t("cancel")) { dismiss() }
            }
            .padding(24)
        }
        .presentationDetents([.medium])
    }
}

struct ContactsView: View {
    @EnvironmentObject var store: WalletStore
    @Environment(\.dismiss) var dismiss
    @State private var name = ""
    @State private var address = ""
    @State private var errorKey: String?
    var body: some View {
        ZStack {
            GlassBackground()
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(store.t("contacts_title"))
                        .font(.title2.weight(.bold))
                        .foregroundStyle(Theme.textPrimary)
                    if store.contacts.isEmpty {
                        Text(store.t("no_contacts_msg"))
                            .foregroundStyle(Theme.textMuted)
                    }
                    ForEach(store.contacts) { entry in
                        HStack {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(entry.name)
                                    .font(.headline)
                                    .foregroundStyle(Theme.textPrimary)
                                Text(SendGuard.short(entry.address))
                                    .font(.system(.caption, design: .monospaced))
                                    .foregroundStyle(Theme.textMuted)
                            }
                            Spacer()
                            Button(role: .destructive) {
                                store.contacts.removeAll { $0.address == entry.address }
                            } label: {
                                Image(systemName: "trash")
                                    .foregroundStyle(.red)
                            }
                            .accessibilityLabel(store.t("delete_contact"))
                        }
                        .padding(16)
                        .background(RoundedRectangle(cornerRadius: 18)
                            .fill(.ultraThinMaterial)
                            .overlay(RoundedRectangle(cornerRadius: 18)
                                .strokeBorder(Color.white.opacity(0.3), lineWidth: 1)))
                    }
                    Divider().overlay(Color.white.opacity(0.25))
                    Text(store.t("add_contact_item"))
                        .font(.headline)
                        .foregroundStyle(Theme.textPrimary)
                    GlassField(placeholder: store.t("contact_name_hint"), text: $name)
                    GlassField(placeholder: store.t("ct_address_hint"), text: $address)
                    if let errorKey {
                        Text(store.t(errorKey, String(AddressBook.maxName)))
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                    GoldButton(title: store.t("add_contact")) {
                        var list = store.contacts
                        if let error = AddressBook.add(
                            to: &list, name: name, address: address,
                            max: AddressBook.maxContacts) {
                            errorKey = error
                        } else {
                            store.contacts = list
                            name = ""
                            address = ""
                            errorKey = nil
                        }
                    }
                    GlassButton(title: store.t("close")) { dismiss() }
                }
                .padding(24)
            }
        }
    }
}

struct WatchView: View {
    @EnvironmentObject var store: WalletStore
    @Environment(\.dismiss) var dismiss
    @State private var name = ""
    @State private var address = ""
    @State private var errorKey: String?
    var body: some View {
        ZStack {
            GlassBackground()
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(store.t("watch_mode_title"))
                        .font(.title2.weight(.bold))
                        .foregroundStyle(Theme.textPrimary)
                    Text(store.t("add_watch_msg"))
                        .font(.subheadline)
                        .foregroundStyle(Theme.textMuted)
                    ForEach(store.watchList) { entry in
                        watchRow(entry)
                    }
                    Divider().overlay(Color.white.opacity(0.25))
                    Text(store.t("add_watch_title"))
                        .font(.headline)
                        .foregroundStyle(Theme.textPrimary)
                    GlassField(placeholder: store.t("watch_name_hint"), text: $name)
                    GlassField(placeholder: store.t("other_ct_hint"), text: $address)
                    if let errorKey {
                        Text(store.t(errorKey, String(AddressBook.maxName)))
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                    GoldButton(title: store.t("watch_btn")) {
                        var list = store.watchList
                        if let error = AddressBook.add(
                            to: &list, name: name, address: address,
                            max: AddressBook.maxWatch,
                            ownAddress: store.address) {
                            errorKey = error
                        } else {
                            store.watchList = list
                            name = ""
                            address = ""
                            errorKey = nil
                        }
                    }
                    GlassButton(title: store.t("close")) { dismiss() }
                }
                .padding(24)
            }
        }
    }
    private func watchRow(_ entry: AddressBookEntry) -> some View {
        let balance = ChainRules.balance(of: entry.address, blocks: store.blocks)
        let history = ChainRules.history(of: entry.address, blocks: store.blocks)
        return GlassCard(cornerRadius: 22) {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(entry.name)
                            .font(.headline)
                            .foregroundStyle(Theme.textPrimary)
                        Text(SendGuard.short(entry.address))
                            .font(.system(.caption, design: .monospaced))
                            .foregroundStyle(Theme.textMuted)
                    }
                    Spacer()
                    Button {
                        UIPasteboard.general.string = entry.address
                    } label: {
                        Image(systemName: "doc.on.doc")
                            .foregroundStyle(Theme.goldBright)
                    }
                    Button(role: .destructive) {
                        store.watchList.removeAll { $0.address == entry.address }
                    } label: {
                        Image(systemName: "trash").foregroundStyle(.red)
                    }
                    .accessibilityLabel(store.t("delete_watch"))
                }
                Text(store.t("total_line", Amount.formatCTGrouped(balance.totalLi)))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Theme.goldBright)
                Text(store.t("mature_balance_line",
                             Amount.formatCTGrouped(balance.matureLi))
                     + " · " + store.t("immature_line",
                                       Amount.formatCTGrouped(balance.immatureLi)))
                    .font(.caption)
                    .foregroundStyle(Theme.textMuted)
                Text(store.t("history_line", String(history.count)))
                    .font(.caption)
                    .foregroundStyle(Theme.textMuted)
            }
            .padding(16)
        }
    }
}

struct BiometricView: View {
    @EnvironmentObject var store: WalletStore
    @Environment(\.dismiss) var dismiss
    @State private var password = ""
    @State private var errorKey: String?
    var body: some View {
        ZStack {
            GlassBackground()
            VStack(alignment: .leading, spacing: 16) {
                Text(store.t("biometric"))
                    .font(.title2.weight(.bold))
                    .foregroundStyle(Theme.textPrimary)
                if !KeychainStore.biometricAvailable {
                    Text(store.t("bio_unavailable"))
                        .foregroundStyle(Theme.textMuted)
                } else if store.biometricEnabled {
                    Text(store.t("bio_status_active"))
                        .foregroundStyle(Theme.goldBright)
                    GoldButton(title: store.t("bio_disable_btn")) {
                        store.disableBiometrics()
                        dismiss()
                    }
                } else {
                    Text(store.t("bio_enable_msg"))
                        .font(.subheadline)
                        .foregroundStyle(Theme.textMuted)
                    GlassField(placeholder: store.t("current_password"),
                               text: $password, secure: true)
                    if let errorKey {
                        Text(store.t(errorKey))
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                    GoldButton(title: store.t("bio_enable_title")) {
                        if store.enableBiometrics(password: password) {
                            dismiss()
                        } else {
                            errorKey = "bio_enable_failed"
                        }
                    }
                }
                GlassButton(title: store.t("cancel")) { dismiss() }
            }
            .padding(24)
        }
        .presentationDetents([.medium])
    }
}

struct ChangePasswordView: View {
    @EnvironmentObject var store: WalletStore
    @Environment(\.dismiss) var dismiss
    @State private var current = ""
    @State private var new = ""
    @State private var confirm = ""
    @State private var errorKey: String?
    @State private var done = false
    var body: some View {
        ZStack {
            GlassBackground()
            VStack(alignment: .leading, spacing: 16) {
                Text(store.t("change_wallet_password"))
                    .font(.title2.weight(.bold))
                    .foregroundStyle(Theme.textPrimary)
                Text(store.t("change_password_msg"))
                    .font(.subheadline)
                    .foregroundStyle(Theme.textMuted)
                if done {
                    Text(store.t("password_changed"))
                        .foregroundStyle(.green)
                    GoldButton(title: store.t("close")) { dismiss() }
                } else {
                    GlassField(placeholder: store.t("current_password"),
                               text: $current, secure: true)
                    GlassField(placeholder: store.t("new_password_label"),
                               text: $new, secure: true)
                    GlassField(placeholder: store.t("repeat_new_password"),
                               text: $confirm, secure: true)
                    if let errorKey {
                        Text(store.t(errorKey, String(Vault.minPassword)))
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                    GoldButton(title: store.t("save_password_btn")) {
                        if let error = Vault.passwordError(new, confirm: confirm) {
                            errorKey = error
                        } else if let error = store.changePassword(
                            current: current, new: new) {
                            errorKey = error
                        } else {
                            done = true
                        }
                    }
                    GlassButton(title: store.t("cancel")) { dismiss() }
                }
            }
            .padding(24)
        }
        .presentationDetents([.medium, .large])
    }
}

struct RevealSecretView: View {
    enum Kind { case seed, privateKey }
    @EnvironmentObject var store: WalletStore
    @Environment(\.dismiss) var dismiss
    let kind: Kind
    @State private var password = ""
    @State private var revealed: String?
    @State private var errorKey: String?
    @State private var copied = false

    var body: some View {
        ZStack {
            GlassBackground()
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(store.t(kind == .seed ? "seed_phrase" : "private_key"))
                        .font(.title2.weight(.bold))
                        .foregroundStyle(Theme.textPrimary)
                    Text(store.t(kind == .seed ? "seed_write_note"
                                               : "copy_private_key_msg"))
                        .font(.subheadline)
                        .foregroundStyle(.orange)
                    if let revealed {
                        GlassCard {
                            if kind == .seed {
                                let words = revealed.split(separator: " ").map(String.init)
                                LazyVGrid(columns: [GridItem(.flexible()),
                                                    GridItem(.flexible()),
                                                    GridItem(.flexible())],
                                          spacing: 12) {
                                    ForEach(Array(words.enumerated()),
                                            id: \.offset) { index, word in
                                        VStack(spacing: 2) {
                                            Text("\(index + 1)")
                                                .font(.caption2)
                                                .foregroundStyle(Theme.goldBright)
                                            Text(word)
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(Theme.textPrimary)
                                        }
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 8)
                                        .background(RoundedRectangle(cornerRadius: 14)
                                            .fill(Color.white.opacity(0.06)))
                                    }
                                }
                                .padding(18)
                            } else {
                                Text(SendGuard.grouped(revealed))
                                    .font(.system(.footnote, design: .monospaced))
                                    .foregroundStyle(Theme.textPrimary)
                                    .padding(18)
                            }
                        }
                        GoldButton(title: store.t(kind == .seed ? "copy_seed"
                                                                : "yes_copy")) {
                            // Salinan rahasia kedaluwarsa 60 detik.
                            UIPasteboard.general.setItems(
                                [[UIPasteboard.typeAutomatic: revealed]],
                                options: [.expirationDate:
                                            Date().addingTimeInterval(60),
                                          .localOnly: true])
                            copied = true
                        }
                        if copied {
                            Text(store.t(kind == .seed ? "seed_copied"
                                                       : "private_key_copied"))
                                .font(.footnote)
                                .foregroundStyle(Theme.goldBright)
                        }
                    } else {
                        GlassField(placeholder: store.t("current_password"),
                                   text: $password, secure: true)
                        if let errorKey {
                            Text(store.t(errorKey))
                                .font(.footnote)
                                .foregroundStyle(.red)
                        }
                        GoldButton(title: store.t(kind == .seed ? "reveal_seed"
                                                                : "show_secret")) {
                            revealed = kind == .seed
                                ? store.revealMnemonic(password: password)
                                : store.revealPrivateKeyHex(password: password)
                            if revealed == nil { errorKey = "wrong_locked" }
                            password = ""
                        }
                    }
                    GlassButton(title: store.t("close")) {
                        revealed = nil
                        dismiss()
                    }
                }
                .padding(24)
            }
        }
    }
}

struct RestoreOtherView: View {
    @EnvironmentObject var store: WalletStore
    @Environment(\.dismiss) var dismiss
    @State private var currentPassword = ""
    @State private var verified = false
    @State private var errorKey: String?
    var body: some View {
        if verified {
            ImportWalletView(replacingPassword: currentPassword)
        } else {
            ZStack {
                GlassBackground()
                VStack(alignment: .leading, spacing: 16) {
                    Text(store.t("seed_replace_title"))
                        .font(.title2.weight(.bold))
                        .foregroundStyle(Theme.textPrimary)
                    Text(store.t("seed_replace_msg"))
                        .font(.subheadline)
                        .foregroundStyle(.orange)
                    GlassField(placeholder: store.t("current_password"),
                               text: $currentPassword, secure: true)
                    if let errorKey {
                        Text(store.t(errorKey))
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                    GoldButton(title: store.t("seed_replace_btn")) {
                        if store.verifyPassword(currentPassword) {
                            verified = true
                        } else {
                            errorKey = "current_password_wrong"
                        }
                    }
                    GlassButton(title: store.t("cancel")) { dismiss() }
                }
                .padding(24)
            }
            .presentationDetents([.medium])
        }
    }
}
