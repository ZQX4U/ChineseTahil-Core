# CTWallet untuk Komputer

Versi 1.0.0.

CTWallet adalah dompet resmi jaringan ChineseTahil (CT), dikembangkan oleh
ZQ sebagai bagian dari project ChineseTahil Core. ChineseTahil dibuat pada
tahun 2026 dan dibangun ulang menjadi ChineseTahil Core pada 24 Desember
2026. Hak cipta (c) 2026 ZQ dan para pengembang ChineseTahil. Lisensi MIT;
lihat berkas `LICENSE`.

Dokumen ini menjelaskan CTWallet versi komputer. Aplikasi dapat dibuka
melalui berkas `index.html` pada peramban komputer atau disajikan dari
folder ini menggunakan server lokal, misalnya `python3 -m http.server`.
Paket aplikasi Windows berbasis Electron tersedia dalam `windows-build/`.

## Fitur dan keamanan

- Dompet dibuat dari frasa pemulihan BIP39 12 kata dengan derivasi BIP32
  `m/44'/8333'/0'/0/0`, identik dengan CTWallet untuk Android. Frasa
  pemulihan yang sama memulihkan alamat yang sama pada kedua aplikasi.
  Frasa pemulihan ditampilkan satu kali saat pembuatan dan harus dicatat
  secara luring.
- Kunci privat dan frasa pemulihan disimpan terenkripsi kata sandi
  (PBKDF2-HMAC-SHA256 600.000 iterasi dan AES-GCM-256; kata sandi paling
  sedikit 12 karakter) pada penyimpanan lokal perangkat. Kunci privat tidak
  dikirim ke server. Berkas cadangan terenkripsi dapat diunduh dan
  dipulihkan melalui menu Keamanan.
- Saldo, riwayat, dan alamat pantauan dihitung dari rantai node setelah
  struktur rantai divalidasi, termasuk urutan indeks, batas jumlah dalam
  suplai maksimum, serta ketiadaan ID transaksi dan nonce duplikat. Apabila
  node tidak dapat dihubungi, status koneksi ditampilkan apa adanya dan
  saldo tidak ditampilkan seolah-olah mutakhir. Dompet versi komputer tidak
  memverifikasi Proof of Work dan tanda tangan seluruh rantai secara
  mandiri; isi rantai diperoleh dari node HTTPS `node.zqx4u.biz.id`.
- Transaksi ditandatangani secara lokal dengan ECDSA secp256k1, nonce
  deterministik RFC 6979, dan tanda tangan low-S, kemudian dikirim melalui
  API HTTPS node. Peramban tidak dapat membuka koneksi TCP mentah untuk
  protokol antar-node sebagaimana aplikasi Android; jalur pengiriman
  tersebut dinyatakan secara terbuka pada antarmuka aplikasi.
- Titik dan koma sama-sama diterima sebagai pemisah desimal dalam ketiga
  bahasa antarmuka, sedangkan pemisah ribuan ditolak. Dengan demikian,
  `1,5` selalu berarti 1,5 CT dan perubahan bahasa tidak mengubah jumlah
  yang dikirim. Jumlah negatif, nol, pecahan di bawah 1 li, dan jumlah yang
  melampaui suplai maksimum ditolak. Imbalan blok baru dapat digunakan
  setelah matang 100 blok.
- Setiap pengiriman membayar fee transaksi di atas jumlah yang diterima
  penerima. Fee rekomendasi diambil dari `GET /fee` node sebelum
  pengiriman dan naik bertingkat menurut isi mempool (minimum konsensus
  0,001 CT atau 1 li; 0,002/0,005/0,01 CT saat mempool ramai), masuk ke
  penambang bersama imbalan blok. Apabila node tidak terjangkau, fee
  minimum 1 li digunakan dan keadaan itu ditampilkan apa adanya pada
  formulir. Formulir dan konfirmasi menampilkan fee serta total yang
  dibayar (jumlah + fee), tombol Maks mengisi saldo dapat digunakan
  dikurangi fee, dan riwayat menampilkan fee setiap transaksi. Jumlah
  pada URI permintaan pembayaran adalah jumlah yang diterima penerima.
- Fitur yang tersedia meliputi saldo yang dapat digunakan dan saldo yang
  belum matang, tombol untuk menyembunyikan saldo dan riwayat, pengiriman,
  penerimaan, kontak alamat, alamat pantauan, riwayat transaksi, berita
  kripto, serta antarmuka dalam Bahasa Indonesia, Inggris, dan Mandarin.
- Frasa pemulihan harus dicadangkan secara aman. Kehilangan kata sandi dan
  frasa pemulihan berarti kehilangan akses dompet secara permanen.
- Paket pemasangan Windows belum ditandatangani sertifikat penandatanganan
  kode, sehingga Windows SmartScreen dapat menampilkan peringatan saat
  aplikasi pertama kali dijalankan.

## Pengujian

    node test-core.js
    node test-ui.js
    node test-fuzz.js

Pengujian asap Electron tersedia dalam `test-smoke.js`; lihat keterangan
pada bagian awal berkas tersebut.

## Paket pemasangan

- Windows: `CTWallet-Desktop-Setup-1.0.0.exe` (installer NSIS per-pengguna,
  tanpa hak administrator; bahasa installer Indonesia, Inggris, dan Mandarin
  sederhana). Belum ditandatangani sertifikat code-signing, jadi SmartScreen
  dapat menampilkan peringatan "Windows protected your PC" — pilih
  "More info" lalu "Run anyway" hanya bila berkas berasal dari sumber resmi.
- macOS: `CTWallet-Desktop-1.0.0-mac-x64.zip` (Intel) dan
  `CTWallet-Desktop-1.0.0-mac-arm64.zip` (Apple Silicon); belum dinotarisasi
  Apple, jadi Gatekeeper dapat menolak
  pembukaan pertama — buka lewat klik kanan aplikasi lalu "Open").
- Linux: `CTWallet-Desktop-1.0.0-linux-x64.AppImage` (beri izin eksekusi
  `chmod +x` lalu jalankan), paket `.deb` untuk Debian/Ubuntu, atau arsip
  `.tar.gz`.

Semua paket berisi aplikasi yang sama persis (antarmuka tiga bahasa, tombol
mata saldo, tulisan tegak, kunci privat terenkripsi di perangkat). Data
dompet tersimpan di profil pengguna sistem operasi masing-masing; memindahkan
dompet antarperangkat dilakukan dengan frasa pemulihan atau berkas cadangan
terenkripsi, bukan menyalin folder aplikasi.

## Sisa risiko yang diketahui

- Electron 33 sudah tidak menerima pembaruan keamanan Chromium; naikkan ke
  versi Electron yang masih didukung sebelum rilis publik luas.
- Isi rantai dipercaya dari node HTTPS (lihat bagian fitur dan keamanan);
  node yang jahat dapat menampilkan saldo palsu, tetapi tidak dapat mengambil
  kunci privat atau memalsukan tanda tangan pengguna.
- Kata sandi adalah satu-satunya pelindung berkas vault yang dicuri dari
  perangkat; gunakan kata sandi panjang yang unik.
