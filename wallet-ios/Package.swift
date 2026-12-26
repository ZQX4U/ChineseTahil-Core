// swift-tools-version: 5.9
// CTWallet iOS 1.0.0 — inti wallet murni Swift tanpa dependensi
// eksternal, dapat dites dengan `swift test` di macOS/Linux.
// Aplikasi iOS dibangun dari CTWallet.xcodeproj (butuh Mac/Xcode).
import PackageDescription

let package = Package(
    name: "CTWalletCore",
    platforms: [.iOS(.v16), .macOS(.v13)],
    products: [
        .library(name: "CTWalletCore", targets: ["CTWalletCore"])
    ],
    targets: [
        .target(name: "CTWalletCore", path: "Sources/CTWalletCore"),
        .testTarget(name: "CTWalletCoreTests",
                    dependencies: ["CTWalletCore"],
                    path: "Tests/CTWalletCoreTests"),
    ]
)
