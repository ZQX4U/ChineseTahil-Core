# CTWallet untuk iPhone

CTWallet adalah dompet resmi jaringan ChineseTahil (CT) untuk iPhone dan
iPad. Versi ini adalah **1.0.1**, pembaruan pemeliharaan untuk iOS, dengan
fitur dan aturan yang sama seperti CTWallet Android dan CTWallet
Desktop. Pembaruan ke 1.0.1 wajib dilakukan sebelum blok 10001:
mulai blok tersebut, blok awal periode penyesuaian tingkat kesulitan
wajib bertimestamp tidak lebih awal dari blok induknya, dan dompet
versi lama tidak menegakkan aturan ini sehingga dapat menerima
rantai yang ditolak jaringan 1.0.1 dan terpisah dari rantai utama. Frasa
pemulihan yang sama menghasilkan alamat yang sama di semua platform.

## Fitur

- Buat wallet baru dengan frasa pemulihan BIP39 12 kata dan konfirmasi
  ulang dua kata acak, atau pulihkan wallet dari frasa yang sudah ada.
- Multi-akun BIP32 jalur `m/44'/8333'/akun'/0/0`, sampai 20 akun dari satu
  frasa, dengan tombol **Ganti Akun**.
- Saldo matang dan belum matang terpisah (coinbase maturity 100 blok),
  tombol mata untuk menyembunyikan saldo, riwayat transaksi lengkap.
- Kirim CT bertanda tangan ECDSA secp256k1 (RFC6979, low-S) dengan biaya
  jaringan minimum 1 li (0,001 CT) mengikuti tier mempool node.
  Konfirmasi kirim menampilkan jumlah, biaya, total, dan alamat lengkap
  berkelompok; pengiriman wajib verifikasi kata sandi ulang.
- Terima CT dengan kode QR permintaan pembayaran
  (`chinesetahil:CT...?amount=...`), pindai QR kamera, salin dan bagikan
  alamat.
- Kontak alamat (maksimal 100) dan alamat pantauan watch-only
  (maksimal 50).
- Berita kripto dari 25 sumber RSS publik yang sama dengan Android dan
  desktop, dilipat di beranda.
- Bahasa Indonesia, English, dan Mandarin sederhana.
- Tampilan kaca bening dengan logo tahil perak yang sama seperti Android,
  komputer, dan web.

## Jaringan

Wallet menyambung langsung ke node ChineseTahil lewat P2P TCP port 8334
(seed `node.zqx4u.biz.id:8334`, handshake `version`/`verack`), mengambil
rantai dan mempool, lalu **memvalidasi seluruh rantai di perangkat**
(proof of work, tanda tangan, nonce, fee, maturity, retarget kesulitan,
median-time-past). Rantai baru hanya diterima bila total work-nya lebih
besar dan reorg tidak lebih dalam dari 100 blok. Sinkronisasi berjalan
otomatis tiap 15 detik selama aplikasi di depan, tanpa perlu masuk ulang.
Enkripsi P2P opsional `enc1` (X25519 ephemeral + HKDF-SHA256 +
AES-256-GCM lewat CryptoKit) dipakai bila node mendukungnya; node lama
tetap dilayani teks biasa. Enkripsi ini oportunistik tanpa identitas
node, jadi melindungi dari penyadap pasif, bukan dari penyerang aktif
di tengah jaringan. Kata sandi adalah gerbang utama wallet; tidak ada
Face ID/Touch ID.

Bila P2P tidak terjangkau, wallet memakai API HTTPS node yang sama
(`GET /chain`, `GET /fee`, `POST /tx`) sebagai cadangan; rantai dari API
pun divalidasi penuh di perangkat sebelum diterima. Transaksi dikirim
lewat P2P dan dibuktikan masuk mempool node, atau lewat API bila P2P
gagal.

Aturan jaringan: suplai maksimum 1.000.000 CT, imbalan awal 50 CT per
blok, halving tiap 10.000 blok, target blok 60 detik, coinbase maturity
100 blok, fee minimum 1 li masuk penambang bersama imbalan blok.
Mining tidak ada di wallet.

## Keamanan

- Frasa pemulihan hanya hidup di memori selama wallet terbuka dan
  tersimpan terenkripsi kata sandi (format vault v2 yang sama dengan
  Android: PBKDF2-HMAC-SHA256 210.000 iterasi, AES-256-CBC, HMAC-SHA256
  encrypt-then-MAC) di Keychain perangkat ini saja
  (`WhenUnlockedThisDeviceOnly`, tidak ikut cadangan iCloud).
- Salah kata sandi lima kali mengunci wallet lima menit. Wallet terkunci
  otomatis setelah dua menit di latar belakang, dan layar privasi
  menutupi isi wallet di pratinjau multitasking.
- Membuka wallet wajib menggunakan kata sandi panjang; kata sandi
  tidak pernah disimpan polos di perangkat.
- Melihat frasa pemulihan atau kunci privat wajib kata sandi ulang;
  salinan rahasia di papan klip kedaluwarsa dalam 60 detik dan hanya
  lokal.
- Penjaga kirim menolak format QR/tempel yang tidak sah, memperingatkan
  alamat mirip (address poisoning), perubahan papan klip, dan kirim ke
  alamat sendiri.
- Tidak ada saldo, harga, atau status dummy. Bila node tidak terhubung,
  keadaan itu ditampilkan apa adanya.

Jaga frasa pemulihan di kertas. Siapa pun yang memilikinya dapat
mengambil seluruh CT Anda, dan tidak ada pihak yang dapat
memulihkannya untuk Anda.

## Struktur

```text
ct-wallet-ios/
  Package.swift                  inti wallet untuk swift test
  Sources/CTWalletCore/          kriptografi, BIP39/BIP32, aturan rantai,
                                 vault, berita, bahasa (murni Swift)
  Tests/CTWalletCoreTests/       tes vektor emas inti
  CTWallet.xcodeproj/            proyek aplikasi iOS
  CTWallet/
    App/                         antarmuka SwiftUI, P2P/API, Keychain
    Assets.xcassets/             ikon aplikasi dan logo tahil perak 2K
    Info.plist
    CTWallet.entitlements
    PrivacyInfo.xcprivacy
  tools/test_logic.py            tes logika yang berjalan di Linux
  scripts/build-macos.sh         build dan tes di Mac
```

Inti wallet tidak memakai dependensi eksternal: secp256k1, SHA-256/512,
HMAC, PBKDF2, AES-256, Base58, dan parser JSON ketat ditulis dalam Swift
agar dapat diaudit dan dites apa adanya. Di iOS, PBKDF2 memakai jalur
cepat CommonCrypto dengan hasil yang identik.

## Build

Build aplikasi iOS **wajib memakai Mac dengan Xcode** (disarankan Xcode
15 atau lebih baru, target iOS 16). Di Linux tidak ada Xcode, Swift
toolchain iOS, simulator, atau penandatanganan kode Apple, sehingga
berkas `.ipa` tidak dapat dibuat di mesin Linux.

Di Mac:

```bash
cd ct-wallet-ios
./scripts/build-macos.sh
```

Skrip itu menjalankan `swift test` untuk inti wallet, lalu
`xcodebuild` untuk simulator. Untuk memasang di iPhone asli, buka
`CTWallet.xcodeproj` di Xcode, pilih tim pengembang Anda pada target
CTWallet (Signing & Capabilities), lalu Run. Untuk TestFlight/App Store
dibutuhkan akun Apple Developer berbayar dan arsip yang ditandatangani
dengan sertifikat distribusi.

Tes logika tanpa Mac:

```bash
python3 tools/test_logic.py
```

Tes itu memvalidasi vektor protokol yang sama dengan inti Swift
(alamat kunci tes, akun turunan frasa, transaksi bertanda tangan contoh,
genesis, jumlah/fee/maturity) dan struktur proyek. Tes itu bukan
pengganti `swift test` dan build Xcode; keduanya tetap wajib dijalankan
di Mac sebelum rilis, termasuk tes di iPhone asli (kamera QR,
Keychain, P2P, dan tampilan kaca).

## Lisensi

MIT. Lihat berkas `LICENSE`.
