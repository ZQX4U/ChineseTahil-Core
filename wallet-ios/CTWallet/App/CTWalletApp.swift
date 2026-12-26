// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import SwiftUI

@main
struct CTWalletApp: App {
    @StateObject private var store = WalletStore()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(store)
                .preferredColorScheme(.dark)
                .onChange(of: scenePhase) { newPhase in
                    store.scenePhaseChanged(newPhase)
                }
        }
    }
}

struct RootView: View {
    @EnvironmentObject var store: WalletStore
    @Environment(\.scenePhase) private var scenePhase
    @State private var selectedTab = 0

    var body: some View {
        ZStack {
            GlassBackground()
            switch store.phase {
            case .welcome:
                WelcomeView()
            case .locked:
                LockView()
            case .unlocked:
                TabView(selection: $selectedTab) {
                    HomeView(selectedTab: $selectedTab)
                        .tabItem { Label(store.t("home"), systemImage: "house.fill") }
                        .tag(0)
                    SendView()
                        .tabItem { Label(store.t("send"), systemImage: "arrow.up.circle.fill") }
                        .tag(1)
                    ReceiveView()
                        .tabItem { Label(store.t("receive"), systemImage: "arrow.down.circle.fill") }
                        .tag(2)
                    HistoryView()
                        .tabItem { Label(store.t("history"), systemImage: "clock.arrow.circlepath") }
                        .tag(3)
                }
                .tint(Theme.goldBright)
                .toolbarBackground(.ultraThinMaterial, for: .tabBar)
                .toolbarBackground(.visible, for: .tabBar)
            }
            // Layar privasi saat aplikasi tidak aktif: saldo dan
            // frasa tidak terlihat di pratinjau multitasking.
            if scenePhase != .active {
                ZStack {
                    GlassBackground()
                    VStack(spacing: 18) {
                        LogoView(width: 190)
                        Text("CTWallet")
                            .font(.title2.weight(.semibold))
                            .foregroundStyle(Theme.textPrimary)
                    }
                }
            }
        }
    }
}

// MARK: Selamat datang / buat / pulihkan
struct WelcomeView: View {
    @EnvironmentObject var store: WalletStore
    @State private var showingCreate = false
    @State private var showingImport = false

    var body: some View {
        VStack(spacing: 22) {
            Spacer()
            LogoView(width: 230)
            Text("CTWallet")
                .font(.largeTitle.weight(.bold))
                .foregroundStyle(Theme.textPrimary)
            Text(store.t("sycee_desc"))
                .font(.subheadline)
                .foregroundStyle(Theme.textMuted)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 28)
            Spacer()
            VStack(spacing: 14) {
                GoldButton(title: store.t("create_wallet_btn")) { showingCreate = true }
                GlassButton(title: store.t("restore_seed")) { showingImport = true }
            }
            .padding(.horizontal, 24)
            Text("Versi 1.0.0")
                .font(.footnote)
                .foregroundStyle(Theme.textMuted)
                .padding(.bottom, 18)
        }
        .sheet(isPresented: $showingCreate) { CreateWalletView() }
        .sheet(isPresented: $showingImport) { ImportWalletView() }
    }
}

struct CreateWalletView: View {
    @EnvironmentObject var store: WalletStore
    @Environment(\.dismiss) var dismiss
    @State private var step = 0
    @State private var password = ""
    @State private var confirm = ""
    @State private var mnemonic = ""
    @State private var confirmIndices: [Int] = []
    @State private var answers: [Int: String] = [:]
    @State private var errorKey: String?

    var body: some View {
        ZStack {
            GlassBackground()
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Text(store.t("create_wallet_btn"))
                        .font(.title.weight(.bold))
                        .foregroundStyle(Theme.textPrimary)
                    if step == 0 {
                        Text(store.t("create_password_msg"))
                            .foregroundStyle(Theme.textMuted)
                        GlassField(placeholder: store.t("new_password_hint"),
                                   text: $password, secure: true)
                        GlassField(placeholder: store.t("repeat_password"),
                                   text: $confirm, secure: true)
                        Text("\(store.t("password_strength")): \(strengthText)")
                            .font(.footnote)
                            .foregroundStyle(Theme.textMuted)
                        if let errorKey {
                            Text(store.t(errorKey, String(Vault.minPassword)))
                                .foregroundStyle(.red)
                                .font(.footnote)
                        }
                        GoldButton(title: store.t("save_password_btn")) {
                            if let error = Vault.passwordError(password, confirm: confirm) {
                                errorKey = error
                            } else {
                                mnemonic = Bip39.generate()
                                step = 1
                            }
                        }
                    } else if step == 1 {
                        Text(store.t("write_seed_title"))
                            .font(.headline)
                            .foregroundStyle(Theme.textPrimary)
                        Text(store.t("write_seed_note"))
                            .foregroundStyle(Theme.textMuted)
                        seedGrid
                        GoldButton(title: store.t("recorded_btn")) {
                            confirmIndices = Array(0..<12).shuffled().prefix(2).sorted()
                            answers = [:]
                            step = 2
                        }
                    } else {
                        Text(store.t("confirm_note_title"))
                            .font(.headline)
                            .foregroundStyle(Theme.textPrimary)
                        Text(store.t("seed_confirm_msg"))
                            .foregroundStyle(Theme.textMuted)
                        ForEach(confirmIndices, id: \.self) { index in
                            GlassField(
                                placeholder: store.t("word_n", String(index + 1)),
                                text: Binding(
                                    get: { answers[index] ?? "" },
                                    set: { answers[index] = $0 }))
                        }
                        if let errorKey {
                            Text(store.t(errorKey))
                                .foregroundStyle(.red)
                                .font(.footnote)
                        }
                        GoldButton(title: store.t("create_wallet_btn")) {
                            let words = mnemonic.split(separator: " ").map(String.init)
                            let ok = confirmIndices.allSatisfy {
                                (answers[$0] ?? "").trimmingCharacters(in: .whitespaces)
                                    .lowercased() == words[$0]
                            }
                            if ok {
                                if store.createWallet(mnemonic: mnemonic,
                                                      password: password) {
                                    dismiss()
                                } else {
                                    errorKey = "password_save_failed"
                                }
                            } else {
                                errorKey = "seed_confirm_wrong"
                            }
                        }
                    }
                    GlassButton(title: store.t("cancel")) { dismiss() }
                }
                .padding(24)
            }
        }
        .interactiveDismissDisabled(step > 0)
    }
    private var strengthText: String {
        switch Vault.strengthScore(password) {
        case 5...: return store.t("strength_strong")
        case 3...4: return store.t("strength_medium")
        default: return store.t("strength_weak")
        }
    }
    private var seedGrid: some View {
        let words = mnemonic.split(separator: " ").map(String.init)
        return GlassCard {
            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible()),
                                GridItem(.flexible())], spacing: 12) {
                ForEach(Array(words.enumerated()), id: \.offset) { index, word in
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
        }
    }
}

struct ImportWalletView: View {
    @EnvironmentObject var store: WalletStore
    @Environment(\.dismiss) var dismiss
    /// Diisi bila memulihkan menggantikan wallet yang terbuka.
    var replacingPassword: String? = nil
    @State private var mnemonic = ""
    @State private var password = ""
    @State private var confirm = ""
    @State private var errorKey: String?

    var body: some View {
        ZStack {
            GlassBackground()
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Text(store.t("restore_wallet_title"))
                        .font(.title.weight(.bold))
                        .foregroundStyle(Theme.textPrimary)
                    Text(store.t("restore_wallet_msg"))
                        .foregroundStyle(Theme.textMuted)
                    GlassCard {
                        TextEditor(text: $mnemonic)
                            .frame(height: 110)
                            .scrollContentBackground(.hidden)
                            .foregroundStyle(Theme.textPrimary)
                            .autocorrectionDisabled()
                            .textInputAutocapitalization(.never)
                            .padding(12)
                    }
                    GlassField(placeholder: store.t("new_password_hint"),
                               text: $password, secure: true)
                    GlassField(placeholder: store.t("repeat_password"),
                               text: $confirm, secure: true)
                    if let errorKey {
                        Text(store.t(errorKey, String(Vault.minPassword)))
                            .foregroundStyle(.red)
                            .font(.footnote)
                    }
                    GoldButton(title: store.t("restore_btn")) {
                        guard Bip39.valid(mnemonic) else {
                            errorKey = "seed_invalid"
                            return
                        }
                        if let error = Vault.passwordError(password, confirm: confirm) {
                            errorKey = error
                            return
                        }
                        if store.createWallet(mnemonic: mnemonic, password: password) {
                            dismiss()
                        } else {
                            errorKey = "password_save_failed"
                        }
                    }
                    GlassButton(title: store.t("cancel")) { dismiss() }
                }
                .padding(24)
            }
        }
    }
}

// MARK: Login
struct LockView: View {
    @EnvironmentObject var store: WalletStore
    @State private var password = ""
    @State private var errorKey: String?
    @State private var unlocking = false

    var body: some View {
        VStack(spacing: 20) {
            Spacer()
            LogoView(width: 210)
            Text(store.t("login_wallet"))
                .font(.title.weight(.bold))
                .foregroundStyle(Theme.textPrimary)
            Text(store.t("unlock_password_msg"))
                .font(.subheadline)
                .foregroundStyle(Theme.textMuted)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 28)
            GlassField(placeholder: store.t("enter_password_dot"),
                       text: $password, secure: true)
                .padding(.horizontal, 24)
                .onSubmit(unlock)
            if store.lockRemainingSeconds > 0 {
                Text(store.t("too_many_attempts"))
                    .font(.footnote)
                    .foregroundStyle(.red)
            } else if let errorKey {
                Text(store.t(errorKey))
                    .font(.footnote)
                    .foregroundStyle(.red)
            }
            VStack(spacing: 14) {
                GoldButton(title: unlocking ? store.t("opening_wallet")
                                            : store.t("unlock_btn"),
                           enabled: !unlocking && !password.isEmpty) { unlock() }
                if store.biometricEnabled, KeychainStore.biometricAvailable {
                    GlassButton(title: "\(store.t("biometric")) · \(KeychainStore.biometricTypeName)") {
                        unlocking = true
                        Task { @MainActor in
                            errorKey = store.unlockWithBiometrics()
                            unlocking = false
                        }
                    }
                }
            }
            .padding(.horizontal, 24)
            Spacer()
        }
    }
    private func unlock() {
        guard !unlocking else { return }
        unlocking = true
        let candidate = password
        if store.lockRemainingSeconds > 0 {
            unlocking = false
            errorKey = "too_many_attempts"
            return
        }
        // Derivasi PBKDF2 di luar utas utama agar antarmuka hidup.
        Task.detached(priority: .userInitiated) {
            let plain = WalletStore.decryptVault(password: candidate)
            await MainActor.run {
                unlocking = false
                if let plain {
                    store.applyUnlocked(mnemonic: plain)
                    password = ""
                    errorKey = nil
                } else {
                    store.registerFailedUnlock()
                    errorKey = "wrong_locked"
                }
            }
        }
    }
}
