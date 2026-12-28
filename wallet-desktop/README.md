# CTWallet untuk Komputer

Versi 1.0.1.

Pembaruan ke 1.0.1 wajib dilakukan sebelum blok 10001: mulai blok
tersebut, blok awal periode penyesuaian tingkat kesulitan wajib
bertimestamp tidak lebih awal dari blok induknya. Dompet versi lama
tidak menegakkan aturan ini, sehingga dapat menerima rantai yang
ditolak jaringan 1.0.1 dan terpisah dari rantai utama.

CTWallet adalah dompet resmi jaringan ChineseTahil (CT), dikembangkan oleh
ZQ sebagai bagian dari project ChineseTahil Core. ChineseTahil dibuat pada
tahun 2026 dan dibangun ulang menjadi ChineseTahil Core pada 24 Desember
2026. Hak cipta (c) 2026 ZQ dan para pengembang ChineseTahil. Lisensi MIT;
lihat berkas `LICENSE`.

Dokumen ini menjelaskan CTWallet versi komputer. Aplikasi disajikan dari
folder ini menggunakan server lokal, misalnya `python3 -m http.server`,
lalu dibuka melalui `http://localhost`. Membuka `index.html` langsung
sebagai berkas (`file://`) tidak dapat mengakses API node karena Origin
`null` tidak dipercaya CORS. Paket aplikasi Windows berbasis Electron
tersedia dalam `windows-build/` dan mengakses API node melalui proses
utama Electron.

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
- Saldo, riwayat, dan alamat pantauan dihitung dari rantai node hanya
  setelah seluruh rantai diverifikasi secara mandiri setara aturan node:
  genesis persis, hash blok dan merkle root dihitung ulang, Proof of Work
  dan jadwal difficulty, median-time-past, coinbase sebesar imbalan blok
  ditambah total fee, serta setiap transaksi biasa diperiksa alamat, nonce
  berurutan, saldo dengan kematangan coinbase 100 blok, dan tanda tangan
  ECDSA low-S. Rantai yang gagal satu pemeriksaan pun ditolak seluruhnya.
  Apabila node tidak dapat dihubungi atau rantainya tidak sah, status
  koneksi ditampilkan apa adanya dan saldo tidak ditampilkan seolah-olah
  mutakhir. Isi rantai diperoleh dari node HTTPS `node.zqx4u.biz.id`,
  tetapi tidak dipercaya sebelum verifikasi tersebut lulus.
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
- Multi-akun setara Android: hingga 20 akun diturunkan dari frasa
  pemulihan yang sama melalui jalur BIP32 `m/44'/8333'/akun'/0/0`, setiap
  akun beralamat berbeda dan memakai kata sandi dompet yang sama. Menu
  Ganti Akun menampilkan saldo dapat digunakan setiap akun.
- Saldo disinkronkan otomatis setiap 15 detik tanpa membuka ulang dompet;
  ringkasan node dicek terlebih dahulu dan rantai penuh hanya dimuat serta
  diverifikasi ulang apabila tip berubah. Pengiriman meminta verifikasi
  kata sandi dompet sesudah konfirmasi, dan dompet terkunci otomatis
  setelah 2 menit tidak digunakan. Halaman Terima menampilkan kode QR
  penuh permintaan pembayaran pada panel putih, dibuat secara lokal.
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

Nama berkas paket mengikuti nomor versi 1.0.1; paket pemasangan
1.0.1 diterbitkan terpisah dari kode sumber ini.

- Windows: `CTWallet-Desktop-Setup-1.0.1.exe` (installer NSIS per-pengguna,
  tanpa hak administrator; bahasa installer Indonesia, Inggris, dan Mandarin
  sederhana) atau `CTWallet-Desktop-1.0.1-portable.exe` (portabel, tanpa
  pemasangan). Belum ditandatangani sertifikat code-signing, jadi SmartScreen
  dapat menampilkan peringatan "Windows protected your PC" — pilih
  "More info" lalu "Run anyway" hanya bila berkas berasal dari sumber resmi.
- macOS: `CTWallet-Desktop-1.0.1-mac-x64.zip` (Intel) dan
  `CTWallet-Desktop-1.0.1-mac-arm64.zip` (Apple Silicon); belum dinotarisasi
  Apple, jadi Gatekeeper dapat menolak
  pembukaan pertama — buka lewat klik kanan aplikasi lalu "Open").
- Linux: `CTWallet-Desktop-1.0.1-linux-x64.AppImage` (beri izin eksekusi
  `chmod +x` lalu jalankan), `CTWallet-Desktop-1.0.1-linux-x64.deb` untuk
  Debian/Ubuntu, atau arsip `CTWallet-Desktop-1.0.1-linux-x64.tar.gz`.

### Membangun Setup Windows secara manual (NSIS)

Skrip installer NSIS tersedia di `windows-build/installer.nsi`
(versi 1.0.1, installer per-pengguna tanpa hak administrator, bahasa
Indonesia, Inggris, dan Mandarin sederhana). Skrip ini mengemas folder
`win-unpacked` hasil electron-builder, jadi bangun folder tersebut
terlebih dahulu, lalu jalankan makensis dari folder `windows-build/`:

    cd windows-build
    npm install
    npx electron-builder --win dir
    makensis installer.nsi

Hasilnya adalah `dist/CTWallet-Desktop-Setup-1.0.1.exe`. Lokasi folder
hasil dapat diganti dengan `makensis -DDISTDIR=<folder> installer.nsi`;
folder tersebut harus berisi `win-unpacked/` dan menjadi tempat berkas
Setup ditulis. Jalur otomatis `npm run dist:win` (electron-builder
target NSIS dan portabel) tetap tersedia dan menghasilkan aplikasi
yang sama.

Semua paket berisi aplikasi yang sama persis (antarmuka tiga bahasa, tombol
mata saldo, tulisan tegak, kunci privat terenkripsi di perangkat). Data
dompet tersimpan di profil pengguna sistem operasi masing-masing; memindahkan
dompet antarperangkat dilakukan dengan frasa pemulihan atau berkas cadangan
terenkripsi, bukan menyalin folder aplikasi.

## Sisa risiko yang diketahui

- Paket 1.0.1 dibangun dengan Electron 45.8.2 (didukung hingga 27 April
  2027) dan electron-builder 26.18.0. Paket Windows belum ditandatangani
  sertifikat code-signing dan paket macOS belum dinotarisasi Apple;
  penandatanganan kode ditunda. Paket 1.0.1 belum diuji pada Windows dan
  macOS asli. Electron hanya mendukung tiga versi mayor terbaru, jadi
  naikkan versi secara berkala.
- Isi rantai dari node HTTPS diverifikasi penuh secara mandiri sebelum
  dipercaya (lihat bagian fitur dan keamanan), jadi node yang jahat tidak
  dapat menampilkan saldo dari rantai yang tidak sah. Node tetap dapat
  menahan rantai terbaru atau menyajikan rantai sah yang lebih pendek
  (eclipse), karena dompet versi komputer hanya terhubung ke satu node
  HTTPS dan tidak membandingkan total work antar-node.
- Kata sandi adalah satu-satunya pelindung berkas vault yang dicuri dari
  perangkat; gunakan kata sandi panjang yang unik.
