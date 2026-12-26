// ChineseTahil Core — CTWallet iOS
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
import SwiftUI
import UIKit

/// Tema kaca bening CTWallet: latar gelap, kartu kaca tembus
/// dengan kilau gelembung di kiri atas, rim terang dua lapis,
/// pantulan emas tepi bawah. Sama dengan Android, komputer,
/// dan web. Ikon aksi bulat; panah Kirim putih di lingkaran emas.
enum Theme {
    static let gold = Color(red: 0.85, green: 0.64, blue: 0.25)
    static let goldBright = Color(red: 0.98, green: 0.80, blue: 0.42)
    static let background = Color(red: 0.03, green: 0.03, blue: 0.04)
    static let textPrimary = Color.white
    static let textMuted = Color.white.opacity(0.62)
}

struct GlassBackground: View {
    var body: some View {
        ZStack {
            Theme.background.ignoresSafeArea()
            // Gelembung cahaya lembut di belakang kaca.
            Circle()
                .fill(Theme.gold.opacity(0.20))
                .frame(width: 340, height: 340)
                .blur(radius: 90)
                .offset(x: -130, y: -280)
            Circle()
                .fill(Color.white.opacity(0.10))
                .frame(width: 280, height: 280)
                .blur(radius: 80)
                .offset(x: 150, y: 240)
            Circle()
                .fill(Theme.gold.opacity(0.12))
                .frame(width: 200, height: 200)
                .blur(radius: 70)
                .offset(x: 120, y: -60)
        }
    }
}

struct GlassCard<Content: View>: View {
    var cornerRadius: CGFloat = 28
    var goldTint = false
    @ViewBuilder var content: Content

    var body: some View {
        content
            .background(
                ZStack {
                    RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                        .fill(.ultraThinMaterial)
                    RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                        .fill(LinearGradient(
                            colors: [Color.white.opacity(goldTint ? 0.16 : 0.10),
                                     Color.white.opacity(0.03),
                                     Theme.gold.opacity(goldTint ? 0.14 : 0.05)],
                            startPoint: .topLeading, endPoint: .bottomTrailing))
                    // Kilau gelembung specular kiri atas.
                    Ellipse()
                        .fill(LinearGradient(
                            colors: [Color.white.opacity(0.35), Color.white.opacity(0)],
                            startPoint: .top, endPoint: .bottom))
                        .frame(height: 54)
                        .padding(.horizontal, 18)
                        .offset(y: -6)
                        .frame(maxHeight: .infinity, alignment: .top)
                        .clipShape(RoundedRectangle(cornerRadius: cornerRadius,
                                                    style: .continuous))
                }
            )
            .overlay(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .strokeBorder(
                        LinearGradient(
                            colors: [Color.white.opacity(0.75),
                                     Color.white.opacity(0.18),
                                     Theme.gold.opacity(0.55)],
                            startPoint: .topLeading, endPoint: .bottomTrailing),
                        lineWidth: 1)
            )
            .shadow(color: Color.black.opacity(0.35), radius: 18, y: 8)
    }
}

struct GoldButton: View {
    let title: String
    var enabled = true
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.headline)
                .foregroundStyle(Color.black.opacity(0.85))
                .frame(maxWidth: .infinity)
                .frame(height: 54)
                .background(
                    ZStack {
                        Capsule().fill(LinearGradient(
                            colors: [Theme.goldBright, Theme.gold],
                            startPoint: .top, endPoint: .bottom))
                        Capsule().fill(LinearGradient(
                            colors: [Color.white.opacity(0.45), Color.white.opacity(0)],
                            startPoint: .top, endPoint: .center))
                    }
                )
                .overlay(Capsule().strokeBorder(Color.white.opacity(0.65), lineWidth: 1))
                .shadow(color: Theme.gold.opacity(0.35), radius: 12, y: 5)
        }
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.45)
    }
}

struct GlassButton: View {
    let title: String
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.headline)
                .foregroundStyle(Theme.textPrimary)
                .frame(maxWidth: .infinity)
                .frame(height: 54)
        }
        .background(
            Capsule().fill(.ultraThinMaterial)
                .overlay(Capsule().fill(Color.white.opacity(0.07)))
                .overlay(Capsule().strokeBorder(
                    LinearGradient(colors: [Color.white.opacity(0.7),
                                            Color.white.opacity(0.15)],
                                   startPoint: .top, endPoint: .bottom),
                    lineWidth: 1))
        )
    }
}

/// Tombol aksi bulat kaca. Kirim memakai lingkaran emas dengan
/// panah putih; Scan dan Salin ikon bulat, bukan kotak.
struct RoundAction: View {
    enum Kind { case send, receive, scan, copy }
    let kind: Kind
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 8) {
                ZStack {
                    if kind == .send {
                        Circle().fill(LinearGradient(
                            colors: [Theme.goldBright, Theme.gold],
                            startPoint: .top, endPoint: .bottom))
                        Ellipse()
                            .fill(Color.white.opacity(0.4))
                            .frame(width: 44, height: 22)
                            .offset(y: -14)
                            .clipShape(Circle())
                        Image(systemName: "arrow.up")
                            .font(.system(size: 24, weight: .bold))
                            .foregroundStyle(.white)
                            .shadow(color: Color.black.opacity(0.3), radius: 2, y: 1)
                    } else {
                        Circle().fill(.ultraThinMaterial)
                        Circle().fill(Color.white.opacity(0.07))
                        Ellipse()
                            .fill(Color.white.opacity(0.28))
                            .frame(width: 44, height: 22)
                            .offset(y: -14)
                            .clipShape(Circle())
                        icon
                    }
                }
                .frame(width: 62, height: 62)
                .overlay(Circle().strokeBorder(
                    LinearGradient(colors: [Color.white.opacity(0.8),
                                            Color.white.opacity(0.15),
                                            Theme.gold.opacity(0.5)],
                                   startPoint: .topLeading,
                                   endPoint: .bottomTrailing),
                    lineWidth: 1))
                .shadow(color: Color.black.opacity(0.3), radius: 10, y: 5)
                Text(label)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(Theme.textPrimary)
            }
        }
        .buttonStyle(.plain)
    }
    @ViewBuilder private var icon: some View {
        switch kind {
        case .receive:
            Image(systemName: "arrow.down")
                .font(.system(size: 24, weight: .bold))
                .foregroundStyle(Theme.goldBright)
        case .scan:
            // Mata pindai bulat: busur mengelilingi lensa.
            ZStack {
                Circle()
                    .trim(from: 0.06, to: 0.31)
                    .stroke(Theme.goldBright, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                    .frame(width: 36, height: 36)
                Circle()
                    .trim(from: 0.56, to: 0.81)
                    .stroke(Theme.goldBright, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                    .frame(width: 36, height: 36)
                Circle()
                    .stroke(Theme.goldBright, lineWidth: 2.5)
                    .frame(width: 18, height: 18)
                Circle().fill(Theme.goldBright).frame(width: 5, height: 5)
                Capsule().fill(Theme.goldBright).frame(width: 24, height: 2)
            }
        case .copy:
            // Dua lingkaran tumpang diagonal.
            ZStack {
                Circle()
                    .stroke(Theme.goldBright, lineWidth: 2.5)
                    .frame(width: 24, height: 24)
                    .offset(x: -6, y: -6)
                Circle()
                    .fill(Theme.background.opacity(0.55))
                    .frame(width: 24, height: 24)
                    .offset(x: 7, y: 7)
                Circle()
                    .stroke(Theme.goldBright, lineWidth: 2.5)
                    .frame(width: 24, height: 24)
                    .offset(x: 7, y: 7)
                Image(systemName: "plus")
                    .font(.system(size: 11, weight: .bold))
                    .foregroundStyle(Theme.goldBright)
                    .offset(x: 7, y: 7)
            }
        case .send:
            EmptyView()
        }
    }
}

struct GlassField: View {
    let placeholder: String
    @Binding var text: String
    var keyboard: UIKeyboardType = .default
    var secure = false
    var body: some View {
        Group {
            if secure {
                SecureField(placeholder, text: $text)
            } else {
                TextField(placeholder, text: $text)
                    .keyboardType(keyboard)
                    .autocorrectionDisabled()
                    .textInputAutocapitalization(.never)
            }
        }
        .font(.body)
        .foregroundStyle(Theme.textPrimary)
        .tint(Theme.goldBright)
        .padding(.horizontal, 18)
        .frame(height: 54)
        .background(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .fill(.ultraThinMaterial)
                .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .fill(Color.white.opacity(0.06)))
                .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .strokeBorder(Color.white.opacity(0.35), lineWidth: 1))
        )
    }
}

struct LogoView: View {
    var width: CGFloat = 180
    var body: some View {
        Image("Logo")
            .resizable()
            .scaledToFit()
            .frame(width: width)
            .shadow(color: Color.black.opacity(0.45), radius: 14, y: 7)
            .accessibilityLabel("ChineseTahil")
    }
}
