// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import SwiftUI
import UIKit

struct HomeView: View {
    @EnvironmentObject var store: WalletStore
    @Binding var selectedTab: Int
    @State private var showingAccounts = false
    @State private var showingSecurity = false
    @State private var showingScanner = false
    @State private var scannedRequest: SendGuard.Request?
    @State private var showTokenTab = true
    @State private var newsExpanded = false
    @State private var copiedNote: String?

    var body: some View {
        NavigationStack {
            ZStack {
                GlassBackground()
                ScrollView {
                    VStack(spacing: 18) {
                        header
                        balanceCard
                        accountAndAddress
                        actions
                        segmented
                        if showTokenTab {
                            assetCard
                            newsSection
                        } else {
                            activityPreview
                        }
                        securityRow
                        if let copiedNote {
                            Text(copiedNote)
                                .font(.footnote)
                                .foregroundStyle(Theme.goldBright)
                        }
                    }
                    .padding(.horizontal, 20)
                    .padding(.bottom, 28)
                }
                .refreshable { await store.syncNow() }
            }
            .navigationBarHidden(true)
        }
        .sheet(isPresented: $showingAccounts) { AccountSwitchView() }
        .sheet(isPresented: $showingSecurity) { SecurityView() }
        .fullScreenCover(isPresented: $showingScanner) {
            QRScannerView(onScan: { text in
                showingScanner = false
                if let request = SendGuard.parse(text) {
                    scannedRequest = request
                    selectedTab = 1
                }
            }, onCancel: { showingScanner = false })
            .ignoresSafeArea()
        }
        .onChange(of: scannedRequest) { request in
            if let request {
                NotificationCenter.default.post(
                    name: .ctWalletPaymentRequest, object: request)
                scannedRequest = nil
            }
        }
        .task {
            await store.syncNow()
            if store.newsItems.isEmpty { await store.loadNews() }
        }
    }

    private var header: some View {
        HStack {
            LogoView(width: 92)
            Spacer()
            HStack(spacing: 7) {
                Circle()
                    .fill(store.nodeOnline ? Color.green : Color.red)
                    .frame(width: 9, height: 9)
                Text(store.nodeOnline
                     ? "\(store.t("active")) · \(store.t("block_n", String(store.chainHeight)))"
                     : store.t("offline"))
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(Theme.textPrimary)
            }
            .padding(.horizontal, 14)
            .frame(height: 36)
            .background(Capsule().fill(.ultraThinMaterial)
                .overlay(Capsule().fill(Color.white.opacity(0.07)))
                .overlay(Capsule().strokeBorder(Color.white.opacity(0.4), lineWidth: 1)))
        }
        .padding(.top, 10)
    }

    private var balanceCard: some View {
        GlassCard(goldTint: true) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 8) {
                        Text(store.t("balance"))
                            .font(.subheadline)
                            .foregroundStyle(Theme.textMuted)
                        Button {
                            store.hideBalance.toggle()
                        } label: {
                            Image(systemName: store.hideBalance ? "eye.slash" : "eye")
                                .foregroundStyle(Theme.goldBright)
                        }
                        .accessibilityLabel(store.t(store.hideBalance
                            ? "show_balance" : "hide_balance"))
                    }
                    Text(store.hideBalance ? "••••••"
                         : "\(Amount.formatCTGrouped(store.balance.totalLi)) CT")
                        .font(.system(size: 34, weight: .bold, design: .rounded))
                        .foregroundStyle(Theme.textPrimary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.6)
                    Text(store.hideBalance ? store.t("balance_hidden")
                         : store.t("balance_mature_immature",
                                   Amount.formatCTGrouped(store.balance.matureLi),
                                   Amount.formatCTGrouped(store.balance.immatureLi)))
                        .font(.footnote)
                        .foregroundStyle(Theme.textMuted)
                    Text(store.t(store.syncNoteKey))
                        .font(.caption)
                        .foregroundStyle(store.nodeOnline ? Theme.goldBright : .orange)
                }
                Spacer()
                LogoView(width: 104)
            }
            .padding(22)
        }
    }

    private var accountAndAddress: some View {
        VStack(spacing: 12) {
            Button { showingAccounts = true } label: {
                HStack {
                    Image(systemName: "person.crop.circle")
                        .foregroundStyle(Theme.goldBright)
                    Text("\(store.t("choose_account")) · \(store.t("account_n", String(store.accountIndex + 1)))")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Theme.textPrimary)
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(Theme.textMuted)
                }
                .padding(.horizontal, 18)
                .frame(height: 52)
            }
            .background(glassChipBackground)
            Button {
                UIPasteboard.general.string = store.address
                copiedNote = store.t("address_copied")
            } label: {
                HStack {
                    Text(SendGuard.short(store.address))
                        .font(.system(.subheadline, design: .monospaced))
                        .foregroundStyle(Theme.textPrimary)
                    Spacer()
                    Image(systemName: "doc.on.doc")
                        .foregroundStyle(Theme.goldBright)
                }
                .padding(.horizontal, 18)
                .frame(height: 52)
            }
            .background(glassChipBackground)
            .accessibilityLabel(store.t("copy_wallet_address"))
        }
    }
    private var glassChipBackground: some View {
        RoundedRectangle(cornerRadius: 20, style: .continuous)
            .fill(.ultraThinMaterial)
            .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous)
                .fill(Color.white.opacity(0.07)))
            .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous)
                .strokeBorder(LinearGradient(
                    colors: [Color.white.opacity(0.7), Color.white.opacity(0.15),
                             Theme.gold.opacity(0.45)],
                    startPoint: .topLeading, endPoint: .bottomTrailing),
                    lineWidth: 1))
    }

    private var actions: some View {
        HStack {
            Spacer()
            RoundAction(kind: .send, label: store.t("send")) { selectedTab = 1 }
            Spacer()
            RoundAction(kind: .receive, label: store.t("receive")) { selectedTab = 2 }
            Spacer()
            RoundAction(kind: .scan, label: store.t("scan")) { showingScanner = true }
            Spacer()
            RoundAction(kind: .copy, label: store.t("copy")) {
                UIPasteboard.general.string = store.address
                copiedNote = store.t("address_copied")
            }
            Spacer()
        }
        .padding(.vertical, 4)
    }

    private var segmented: some View {
        HStack(spacing: 6) {
            segmentButton(title: store.t("assets"), selected: showTokenTab) {
                showTokenTab = true
            }
            segmentButton(title: store.t("activity"), selected: !showTokenTab) {
                showTokenTab = false
            }
        }
        .padding(6)
        .background(RoundedRectangle(cornerRadius: 24, style: .continuous)
            .fill(.ultraThinMaterial)
            .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous)
                .fill(Color.white.opacity(0.06)))
            .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous)
                .strokeBorder(Color.white.opacity(0.35), lineWidth: 1)))
    }
    private func segmentButton(title: String, selected: Bool,
                               action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(selected ? Theme.goldBright : Theme.textMuted)
                .frame(maxWidth: .infinity)
                .frame(height: 42)
                .background {
                    if selected {
                        RoundedRectangle(cornerRadius: 18, style: .continuous)
                            .fill(Color.white.opacity(0.12))
                            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous)
                                .strokeBorder(Color.white.opacity(0.5), lineWidth: 1))
                    }
                }
        }
    }

    private var assetCard: some View {
        GlassCard {
            HStack(spacing: 16) {
                LogoView(width: 78)
                VStack(alignment: .leading, spacing: 4) {
                    Text("ChineseTahil")
                        .font(.headline)
                        .foregroundStyle(Theme.textPrimary)
                    Text("CT")
                        .font(.subheadline)
                        .foregroundStyle(Theme.textMuted)
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 4) {
                    Text(store.hideBalance ? "••••••"
                         : "\(Amount.formatCTGrouped(store.balance.totalLi)) CT")
                        .font(.headline)
                        .foregroundStyle(Theme.textPrimary)
                    Text(store.t("sendable_balance",
                                 Amount.formatCTGrouped(store.balance.matureLi)))
                        .font(.caption)
                        .foregroundStyle(Theme.textMuted)
                }
            }
            .padding(18)
        }
    }

    private var activityPreview: some View {
        VStack(spacing: 12) {
            if store.history.isEmpty {
                GlassCard {
                    VStack(spacing: 6) {
                        Text(store.t("no_activity"))
                            .font(.headline)
                            .foregroundStyle(Theme.textPrimary)
                        Text(store.t("no_activity_sub"))
                            .font(.footnote)
                            .foregroundStyle(Theme.textMuted)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(22)
                }
            } else {
                ForEach(store.history.prefix(5)) { item in
                    HistoryRow(item: item)
                }
                GlassButton(title: store.t("history")) { selectedTab = 3 }
            }
        }
    }

    private var newsSection: some View {
        GlassCard {
            VStack(alignment: .leading, spacing: 12) {
                Button {
                    withAnimation(.spring(response: 0.45, dampingFraction: 0.85)) {
                        newsExpanded.toggle()
                    }
                    if newsExpanded, store.newsItems.isEmpty {
                        Task { await store.loadNews() }
                    }
                } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(store.t("crypto_news"))
                                .font(.headline)
                                .foregroundStyle(Theme.textPrimary)
                            Text(store.t("news_subtitle"))
                                .font(.caption)
                                .foregroundStyle(Theme.textMuted)
                        }
                        Spacer()
                        Text(store.t(newsExpanded ? "collapse_news" : "expand_news"))
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(Theme.goldBright)
                        Image(systemName: newsExpanded ? "chevron.up" : "chevron.down")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(Theme.goldBright)
                    }
                }
                if newsExpanded {
                    if store.newsLoading, store.newsItems.isEmpty {
                        HStack(spacing: 10) {
                            ProgressView().tint(Theme.goldBright)
                            Text(store.t("loading_news"))
                                .foregroundStyle(Theme.textMuted)
                        }
                    } else if store.newsItems.isEmpty {
                        Text(store.t("news_load_failed"))
                            .foregroundStyle(Theme.textMuted)
                        GlassButton(title: store.t("retry")) {
                            Task { await store.loadNews() }
                        }
                    } else {
                        ForEach(store.newsItems.prefix(12)) { item in
                            NewsRow(item: item)
                        }
                    }
                }
            }
            .padding(18)
        }
    }

    private var securityRow: some View {
        Button { showingSecurity = true } label: {
            HStack {
                Image(systemName: "lock.shield.fill")
                    .foregroundStyle(Theme.goldBright)
                Text(store.t("security"))
                    .font(.headline)
                    .foregroundStyle(Theme.textPrimary)
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(Theme.textMuted)
            }
            .padding(.horizontal, 18)
            .frame(height: 58)
        }
        .background(glassChipBackground)
    }
}

struct NewsRow: View {
    @EnvironmentObject var store: WalletStore
    let item: NewsItem
    @State private var showingReader = false
    var body: some View {
        Button { showingReader = true } label: {
            VStack(alignment: .leading, spacing: 5) {
                Text(item.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Theme.textPrimary)
                    .multilineTextAlignment(.leading)
                Text("\(item.source) · \(dateText)")
                    .font(.caption)
                    .foregroundStyle(Theme.goldBright)
                if !item.summary.isEmpty {
                    Text(item.summary)
                        .font(.caption)
                        .foregroundStyle(Theme.textMuted)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 18, style: .continuous)
                .fill(Color.white.opacity(0.05))
                .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .strokeBorder(Color.white.opacity(0.22), lineWidth: 1)))
        }
        .sheet(isPresented: $showingReader) {
            NewsReaderView(item: item)
        }
    }
    private var dateText: String {
        guard item.time > 0 else { return "" }
        return Date(timeIntervalSince1970: TimeInterval(item.time))
            .formatted(date: .abbreviated, time: .shortened)
    }
}

struct NewsReaderView: View {
    @EnvironmentObject var store: WalletStore
    @Environment(\.dismiss) var dismiss
    let item: NewsItem
    var body: some View {
        ZStack {
            GlassBackground()
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(item.source)
                        .font(.caption.weight(.bold))
                        .foregroundStyle(Theme.goldBright)
                    Text(item.title)
                        .font(.title2.weight(.bold))
                        .foregroundStyle(Theme.textPrimary)
                    if !item.summary.isEmpty {
                        Text(item.summary)
                            .foregroundStyle(Theme.textMuted)
                    }
                    Text(store.t("article_summary_note"))
                        .font(.footnote)
                        .foregroundStyle(Theme.textMuted)
                    if let url = URL(string: item.link) {
                        Link(destination: url) {
                            Text(store.t("article_source_note"))
                                .font(.headline)
                                .foregroundStyle(Theme.goldBright)
                        }
                    }
                    GlassButton(title: store.t("close")) { dismiss() }
                }
                .padding(24)
            }
        }
    }
}

// MARK: Ganti Akun
struct AccountSwitchView: View {
    @EnvironmentObject var store: WalletStore
    @Environment(\.dismiss) var dismiss
    @State private var loaded = false

    var body: some View {
        ZStack {
            GlassBackground()
            VStack(alignment: .leading, spacing: 16) {
                Text(store.t("choose_account"))
                    .font(.title2.weight(.bold))
                    .foregroundStyle(Theme.textPrimary)
                Text(store.t("accounts_sub"))
                    .font(.subheadline)
                    .foregroundStyle(Theme.textMuted)
                if !loaded {
                    // Tampilan pemuatan kaca langsung muncul.
                    GlassCard {
                        HStack(spacing: 14) {
                            ProgressView().tint(Theme.goldBright)
                            Text(store.t("loading_accounts"))
                                .foregroundStyle(Theme.textPrimary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(22)
                    }
                } else {
                    ScrollView {
                        VStack(spacing: 10) {
                            ForEach(0..<Bip39.maxAccounts, id: \.self) { index in
                                accountRow(index)
                            }
                        }
                    }
                }
                GlassButton(title: store.t("cancel")) { dismiss() }
            }
            .padding(24)
        }
        .task {
            await store.loadAllAccountAddresses()
            loaded = true
        }
    }
    private func accountRow(_ index: Int) -> some View {
        let address = store.accountAddresses[index] ?? ""
        let balance = ChainRules.balance(of: address, blocks: store.blocks)
        return Button {
            store.switchAccount(index)
            dismiss()
        } label: {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text(store.t("account_n", String(index + 1)))
                        .font(.headline)
                        .foregroundStyle(Theme.textPrimary)
                    Text(SendGuard.short(address))
                        .font(.system(.caption, design: .monospaced))
                        .foregroundStyle(Theme.textMuted)
                }
                Spacer()
                Text("\(Amount.formatCTGrouped(balance.totalLi)) CT")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Theme.goldBright)
                if index == store.accountIndex {
                    Image(systemName: "checkmark.circle.fill")
                        .foregroundStyle(Theme.goldBright)
                }
            }
            .padding(.horizontal, 18)
            .frame(height: 64)
            .background(RoundedRectangle(cornerRadius: 20, style: .continuous)
                .fill(.ultraThinMaterial)
                .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .fill(Color.white.opacity(index == store.accountIndex ? 0.12 : 0.05)))
                .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .strokeBorder(index == store.accountIndex
                        ? Theme.gold.opacity(0.7) : Color.white.opacity(0.25),
                        lineWidth: 1)))
        }
    }
}

extension Notification.Name {
    static let ctWalletPaymentRequest =
        Notification.Name("ctWalletPaymentRequest")
}
