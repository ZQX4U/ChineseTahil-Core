// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import SwiftUI
import UIKit

struct SendView: View {
    @EnvironmentObject var store: WalletStore
    @State private var destination = ""
    @State private var amountText = ""
    @State private var sourceKey: String?
    @State private var pastedAddress: String?
    @State private var showingScanner = false
    @State private var showingContacts = false
    @State private var showingConfirm = false
    @State private var showingPassword = false
    @State private var password = ""
    @State private var sending = false
    @State private var resultKey: String?
    @State private var resultSuccess = false

    private var amountLi: Int64? { Amount.parseLi(amountText) }
    private var destinationValid: Bool {
        Crypto.validAddress(destination.trimmingCharacters(in: .whitespaces))
    }
    private var warnings: [String] {
        var list: [String] = []
        let dest = destination.trimmingCharacters(in: .whitespaces)
        guard destinationValid else { return list }
        if dest == store.address { list.append(store.t("self_send_warn")) }
        let known = store.contacts.map { $0.address }
            + store.history.map { $0.party }
        if known.contains(where: { SendGuard.looksSimilar(dest, $0) }) {
            list.append(store.t("addr_similar_warn"))
        }
        if let pastedAddress,
           SendGuard.clipboardHijacked(pastedAddress: pastedAddress,
                                       clipboardNow: UIPasteboard.general.string) {
            list.append(store.t("clipboard_changed_msg"))
        }
        return list
    }

    var body: some View {
        NavigationStack {
            ZStack {
                GlassBackground()
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        Text(store.t("send_ct"))
                            .font(.title.weight(.bold))
                            .foregroundStyle(Theme.textPrimary)
                        Text(store.t("sendable_balance",
                                     Amount.formatCTGrouped(store.balance.matureLi) + " CT"))
                            .font(.subheadline)
                            .foregroundStyle(Theme.textMuted)
                        GlassField(placeholder: store.t("destination_address"),
                                   text: $destination)
                        if !destination.isEmpty {
                            Text(store.t(destinationValid ? "addr_checksum_ok"
                                                          : "addr_checksum_bad"))
                                .font(.caption)
                                .foregroundStyle(destinationValid ? .green : .red)
                            if let sourceKey {
                                Text(store.t(sourceKey))
                                    .font(.caption)
                                    .foregroundStyle(Theme.textMuted)
                            }
                        }
                        HStack(spacing: 10) {
                            smallGlassButton(store.t("paste")) { paste() }
                            smallGlassButton(store.t("scan_qr_address")) {
                                showingScanner = true
                            }
                            smallGlassButton(store.t("pick_from_contacts")) {
                                showingContacts = true
                            }
                        }
                        HStack(spacing: 10) {
                            GlassField(placeholder: store.t("amount"),
                                       text: $amountText, keyboard: .decimalPad)
                            Button(store.t("max")) {
                                let maxLi = Fee.maxAmountLi(
                                    matureLi: store.balance.matureLi,
                                    feeLi: store.recommendedFeeLi)
                                amountText = Amount.formatCT(maxLi)
                            }
                            .font(.headline)
                            .foregroundStyle(Theme.goldBright)
                            .frame(width: 72, height: 54)
                            .background(RoundedRectangle(cornerRadius: 18)
                                .fill(.ultraThinMaterial)
                                .overlay(RoundedRectangle(cornerRadius: 18)
                                    .strokeBorder(Color.white.opacity(0.35), lineWidth: 1)))
                        }
                        Text(store.t("fee_line",
                                     Amount.formatCT(store.recommendedFeeLi) + " CT",
                                     String(store.recommendedFeeLi)))
                            .font(.footnote)
                            .foregroundStyle(Theme.textMuted)
                        ForEach(warnings, id: \.self) { warning in
                            GlassCard {
                                HStack(spacing: 10) {
                                    Image(systemName: "exclamationmark.triangle.fill")
                                        .foregroundStyle(.orange)
                                    Text(warning)
                                        .font(.footnote)
                                        .foregroundStyle(Theme.textPrimary)
                                }
                                .padding(16)
                            }
                        }
                        if let resultKey {
                            Text(store.t(resultKey))
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(resultSuccess ? .green : .red)
                        }
                        GoldButton(title: store.t("send_now"),
                                   enabled: destinationValid && amountLi != nil) {
                            showingConfirm = true
                        }
                    }
                    .padding(24)
                }
            }
            .navigationBarHidden(true)
        }
        .fullScreenCover(isPresented: $showingScanner) {
            QRScannerView(onScan: { text in
                showingScanner = false
                applyRequest(text, source: "addr_source_scan")
            }, onCancel: { showingScanner = false })
            .ignoresSafeArea()
        }
        .sheet(isPresented: $showingContacts) {
            ContactPickerView { entry in
                destination = entry.address
                sourceKey = "addr_source_contact"
                pastedAddress = nil
                showingContacts = false
            }
        }
        .sheet(isPresented: $showingConfirm) { confirmSheet }
        .sheet(isPresented: $showingPassword) { passwordSheet }
        .onReceive(NotificationCenter.default.publisher(
            for: .ctWalletPaymentRequest)) { note in
            if let request = note.object as? SendGuard.Request {
                destination = request.address
                if let amount = request.amountLi {
                    amountText = Amount.formatCT(amount)
                }
                sourceKey = "addr_source_scan"
            }
        }
        .task { await store.syncNow() }
    }

    private func smallGlassButton(_ title: String,
                                  action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(Theme.textPrimary)
                .frame(maxWidth: .infinity)
                .frame(height: 44)
                .background(Capsule().fill(.ultraThinMaterial)
                    .overlay(Capsule().fill(Color.white.opacity(0.07)))
                    .overlay(Capsule().strokeBorder(Color.white.opacity(0.4), lineWidth: 1)))
        }
    }
    private func paste() {
        guard let text = UIPasteboard.general.string, !text.isEmpty else {
            resultKey = "clipboard_empty"
            resultSuccess = false
            return
        }
        applyRequest(text, source: "addr_source_paste")
    }
    private func applyRequest(_ text: String, source: String) {
        guard let request = SendGuard.parse(text) else {
            resultKey = "addr_invalid_paste"
            resultSuccess = false
            return
        }
        destination = request.address
        if let amount = request.amountLi {
            amountText = Amount.formatCT(amount)
        }
        sourceKey = source
        pastedAddress = source == "addr_source_paste" ? request.address : nil
        resultKey = source == "addr_source_scan" ? "qr_inserted" : "clipboard_inserted"
        resultSuccess = true
    }

    private var confirmSheet: some View {
        ZStack {
            GlassBackground()
            VStack(alignment: .leading, spacing: 16) {
                Text(store.t("confirm_send"))
                    .font(.title2.weight(.bold))
                    .foregroundStyle(Theme.textPrimary)
                GlassCard(goldTint: true) {
                    VStack(alignment: .leading, spacing: 12) {
                        confirmRow(store.t("recipient_amount"),
                                   "\(Amount.formatCT(amountLi ?? 0)) CT "
                                   + "(\(amountLi ?? 0) li)")
                        confirmRow(store.t("network_fee"),
                                   "\(Amount.formatCT(store.recommendedFeeLi)) CT "
                                   + "(\(store.recommendedFeeLi) li)")
                        confirmRow(store.t("total_paid"),
                                   "\(Amount.formatCT((amountLi ?? 0) + store.recommendedFeeLi)) CT")
                        Divider().overlay(Color.white.opacity(0.25))
                        Text(store.t("full_address"))
                            .font(.caption)
                            .foregroundStyle(Theme.textMuted)
                        Text(SendGuard.grouped(destination.trimmingCharacters(in: .whitespaces)))
                            .font(.system(.subheadline, design: .monospaced))
                            .foregroundStyle(Theme.textPrimary)
                        if let sourceKey {
                            Text(store.t(sourceKey))
                                .font(.caption)
                                .foregroundStyle(Theme.goldBright)
                        }
                    }
                    .padding(20)
                }
                Text(store.t("confirm_send_warn"))
                    .font(.footnote)
                    .foregroundStyle(.orange)
                GoldButton(title: store.t("yes_send")) {
                    showingConfirm = false
                    password = ""
                    showingPassword = true
                }
                GlassButton(title: store.t("cancel")) { showingConfirm = false }
            }
            .padding(24)
        }
        .presentationDetents([.medium, .large])
    }
    private func confirmRow(_ label: String, _ value: String) -> some View {
        HStack {
            Text(label)
                .font(.subheadline)
                .foregroundStyle(Theme.textMuted)
            Spacer()
            Text(value)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Theme.textPrimary)
        }
    }

    private var passwordSheet: some View {
        ZStack {
            GlassBackground()
            VStack(alignment: .leading, spacing: 16) {
                Text(store.t("send_password_title"))
                    .font(.title2.weight(.bold))
                    .foregroundStyle(Theme.textPrimary)
                Text(store.t("send_password_msg"))
                    .font(.subheadline)
                    .foregroundStyle(Theme.textMuted)
                GlassField(placeholder: store.t("enter_password_dot"),
                           text: $password, secure: true)
                GoldButton(title: sending ? store.t("sending_node")
                                          : store.t("yes_send"),
                           enabled: !sending && !password.isEmpty) {
                    Task { await performSend() }
                }
                GlassButton(title: store.t("cancel")) {
                    showingPassword = false
                    password = ""
                }
            }
            .padding(24)
        }
        .presentationDetents([.medium])
        .interactiveDismissDisabled(sending)
    }
    private func performSend() async {
        guard let amountLi else { return }
        sending = true
        let error = await store.send(
            recipient: destination.trimmingCharacters(in: .whitespaces),
            amountLi: amountLi, password: password)
        sending = false
        password = ""
        showingPassword = false
        if let error {
            resultKey = error
            resultSuccess = false
        } else {
            resultKey = "tx_mempool"
            resultSuccess = true
            amountText = ""
        }
    }
}

struct ContactPickerView: View {
    @EnvironmentObject var store: WalletStore
    @Environment(\.dismiss) var dismiss
    var onPick: (AddressBookEntry) -> Void
    var body: some View {
        ZStack {
            GlassBackground()
            VStack(alignment: .leading, spacing: 16) {
                Text(store.t("choose_contact"))
                    .font(.title2.weight(.bold))
                    .foregroundStyle(Theme.textPrimary)
                if store.contacts.isEmpty {
                    Text(store.t("no_contacts_send"))
                        .foregroundStyle(Theme.textMuted)
                } else {
                    ScrollView {
                        VStack(spacing: 10) {
                            ForEach(store.contacts) { entry in
                                Button { onPick(entry) } label: {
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
                                        Image(systemName: "chevron.right")
                                            .foregroundStyle(Theme.textMuted)
                                    }
                                    .padding(16)
                                    .background(RoundedRectangle(cornerRadius: 18)
                                        .fill(.ultraThinMaterial)
                                        .overlay(RoundedRectangle(cornerRadius: 18)
                                            .strokeBorder(Color.white.opacity(0.3), lineWidth: 1)))
                                }
                            }
                        }
                    }
                }
                GlassButton(title: store.t("cancel")) { dismiss() }
            }
            .padding(24)
        }
    }
}

// MARK: Terima
struct ReceiveView: View {
    @EnvironmentObject var store: WalletStore
    @State private var amountText = ""
    @State private var qrAmountLi: Int64?
    @State private var copied = false

    private var paymentURI: String {
        SendGuard.paymentURI(address: store.address, amountLi: qrAmountLi)
            ?? store.address
    }
    var body: some View {
        NavigationStack {
            ZStack {
                GlassBackground()
                ScrollView {
                    VStack(spacing: 18) {
                        Text(store.t("receive_ct"))
                            .font(.title.weight(.bold))
                            .foregroundStyle(Theme.textPrimary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        GlassCard {
                            VStack(spacing: 16) {
                                // Panel QR putih pekat agar mudah dipindai.
                                ZStack {
                                    RoundedRectangle(cornerRadius: 22)
                                        .fill(Color.white)
                                    if let image = QRCode.image(for: paymentURI) {
                                        Image(uiImage: image)
                                            .interpolation(.none)
                                            .resizable()
                                            .scaledToFit()
                                            .padding(18)
                                    } else {
                                        Text(store.t("qr_failed"))
                                            .foregroundStyle(.black)
                                    }
                                }
                                .frame(width: 264, height: 264)
                                Text(store.t("receive_address_label"))
                                    .font(.caption)
                                    .foregroundStyle(Theme.textMuted)
                                Text(SendGuard.grouped(store.address))
                                    .font(.system(.subheadline, design: .monospaced))
                                    .foregroundStyle(Theme.textPrimary)
                                    .multilineTextAlignment(.center)
                                Text(store.t("qr_desc"))
                                    .font(.footnote)
                                    .foregroundStyle(Theme.textMuted)
                                    .multilineTextAlignment(.center)
                            }
                            .padding(22)
                        }
                        HStack(spacing: 10) {
                            GlassField(placeholder: store.t("receive_amount_hint"),
                                       text: $amountText, keyboard: .decimalPad)
                            Button(store.t("receive_make_qr")) {
                                qrAmountLi = Amount.parseLi(amountText)
                            }
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(Theme.goldBright)
                            .frame(height: 54)
                            .padding(.horizontal, 16)
                            .background(RoundedRectangle(cornerRadius: 18)
                                .fill(.ultraThinMaterial)
                                .overlay(RoundedRectangle(cornerRadius: 18)
                                    .strokeBorder(Color.white.opacity(0.35), lineWidth: 1)))
                        }
                        if qrAmountLi != nil {
                            Text(store.t("receive_qr_amount_msg",
                                         Amount.formatCT(qrAmountLi ?? 0)))
                                .font(.footnote)
                                .foregroundStyle(Theme.goldBright)
                        }
                        GoldButton(title: store.t("copy_address")) {
                            UIPasteboard.general.string = store.address
                            copied = true
                        }
                        ShareLink(item: paymentURI) {
                            Text(store.t("receive_qr_msg"))
                                .font(.headline)
                                .foregroundStyle(Theme.textPrimary)
                                .frame(maxWidth: .infinity)
                                .frame(height: 54)
                                .background(Capsule().fill(.ultraThinMaterial)
                                    .overlay(Capsule().fill(Color.white.opacity(0.07)))
                                    .overlay(Capsule().strokeBorder(
                                        Color.white.opacity(0.4), lineWidth: 1)))
                        }
                        if copied {
                            Text(store.t("address_copied"))
                                .font(.footnote)
                                .foregroundStyle(Theme.goldBright)
                        }
                    }
                    .padding(24)
                }
            }
            .navigationBarHidden(true)
        }
    }
}

// MARK: Riwayat
struct HistoryView: View {
    @EnvironmentObject var store: WalletStore
    @State private var limit = 20
    var body: some View {
        NavigationStack {
            ZStack {
                GlassBackground()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        Text(store.t("history"))
                            .font(.title.weight(.bold))
                            .foregroundStyle(Theme.textPrimary)
                        Text("\(store.t("chain_height")): \(store.chainHeight)")
                            .font(.subheadline)
                            .foregroundStyle(Theme.textMuted)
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
                            Text(store.t("history_showing",
                                         String(min(limit, store.history.count)),
                                         String(store.history.count)))
                                .font(.caption)
                                .foregroundStyle(Theme.textMuted)
                            ForEach(store.history.prefix(limit)) { item in
                                HistoryRow(item: item)
                            }
                            if limit < store.history.count {
                                HStack(spacing: 10) {
                                    GlassButton(title: store.t("show_more_history")) {
                                        limit += 20
                                    }
                                    GlassButton(title: store.t("show_all_history")) {
                                        limit = store.history.count
                                    }
                                }
                            } else if store.history.count > 20 {
                                GlassButton(title: store.t("show_less_history")) {
                                    limit = 20
                                }
                            }
                        }
                    }
                    .padding(24)
                }
                .refreshable { await store.syncNow() }
            }
            .navigationBarHidden(true)
        }
    }
}

struct HistoryRow: View {
    @EnvironmentObject var store: WalletStore
    let item: HistoryItem
    @State private var showingDetail = false
    var body: some View {
        Button { showingDetail = true } label: {
            GlassCard(cornerRadius: 22) {
                HStack(spacing: 14) {
                    ZStack {
                        Circle().fill(.ultraThinMaterial)
                        Circle().fill(Color.white.opacity(0.07))
                        Image(systemName: item.isCoinbase ? "hammer.fill"
                              : item.incoming ? "arrow.down" : "arrow.up")
                            .font(.system(size: 17, weight: .bold))
                            .foregroundStyle(item.incoming ? .green : Theme.goldBright)
                    }
                    .frame(width: 46, height: 46)
                    .overlay(Circle().strokeBorder(Color.white.opacity(0.4), lineWidth: 1))
                    VStack(alignment: .leading, spacing: 3) {
                        Text(item.isCoinbase ? store.t("block_reward")
                             : item.incoming ? store.t("receive") : store.t("send"))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(Theme.textPrimary)
                        Text("\(store.t("block_n", String(item.blockHeight))) · \(SendGuard.short(item.party))")
                            .font(.caption)
                            .foregroundStyle(Theme.textMuted)
                    }
                    Spacer()
                    VStack(alignment: .trailing, spacing: 3) {
                        Text("\(item.incoming ? "+" : "-")\(Amount.formatCTGrouped(item.amountLi)) CT")
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(item.incoming ? .green : Theme.textPrimary)
                        if item.feeLi > 0 {
                            Text(store.t("history_fee", Amount.formatCT(item.feeLi)))
                                .font(.caption2)
                                .foregroundStyle(Theme.textMuted)
                        }
                    }
                }
                .padding(16)
            }
        }
        .buttonStyle(.plain)
        .sheet(isPresented: $showingDetail) {
            ZStack {
                GlassBackground()
                VStack(alignment: .leading, spacing: 16) {
                    Text(item.isCoinbase ? store.t("block_reward")
                         : item.incoming ? store.t("receive") : store.t("send"))
                        .font(.title2.weight(.bold))
                        .foregroundStyle(Theme.textPrimary)
                    GlassCard {
                        VStack(alignment: .leading, spacing: 12) {
                            Text("\(Amount.formatCT(item.amountLi)) CT (\(item.amountLi) li)")
                                .font(.title3.weight(.bold))
                                .foregroundStyle(Theme.textPrimary)
                            Text(store.t(item.incoming ? "from_addr" : "to_addr",
                                         SendGuard.grouped(item.party)))
                                .font(.system(.footnote, design: .monospaced))
                                .foregroundStyle(Theme.textMuted)
                            Text("\(store.t("block_n", String(item.blockHeight)))")
                                .font(.footnote)
                                .foregroundStyle(Theme.textMuted)
                            Text("txid")
                                .font(.caption)
                                .foregroundStyle(Theme.textMuted)
                            Text(SendGuard.grouped(item.txid))
                                .font(.system(.caption, design: .monospaced))
                                .foregroundStyle(Theme.textPrimary)
                        }
                        .padding(20)
                    }
                    GoldButton(title: store.t("copy")) {
                        UIPasteboard.general.string = item.txid
                    }
                    GlassButton(title: store.t("close")) { showingDetail = false }
                }
                .padding(24)
            }
            .presentationDetents([.medium, .large])
        }
    }
}
