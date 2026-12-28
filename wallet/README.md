# CTWallet untuk Android

Versi 1.0.1.

Pembaruan ke 1.0.1 wajib dilakukan sebelum blok 10001: mulai blok
tersebut, blok awal periode penyesuaian tingkat kesulitan wajib
bertimestamp tidak lebih awal dari blok induknya. Dompet versi lama
tidak menegakkan aturan ini, sehingga dapat menerima rantai yang
ditolak jaringan 1.0.1 dan terpisah dari rantai utama.

CTWallet adalah dompet resmi jaringan ChineseTahil (CT) untuk Android,
dikembangkan oleh ZQ sebagai bagian dari project ChineseTahil Core.
ChineseTahil dibuat pada tahun 2026 dan dibangun ulang menjadi ChineseTahil
Core pada 24 Desember 2026. Hak cipta (c) 2026 ZQ dan para pengembang
ChineseTahil. Lisensi MIT; lihat berkas `LICENSE`.

## Fitur

- Pembuatan dan pemulihan dompet menggunakan frasa pemulihan BIP39 12 kata
  dengan derivasi BIP32 `m/44'/8333'/0'/0/0`, serta dukungan beberapa akun
  dari frasa pemulihan yang sama.
- Kunci privat dan frasa pemulihan disimpan terenkripsi kata sandi pada
  perangkat dan tidak pernah dikirim ke server.
- Koneksi langsung ke node melalui protokol antar-node pada port 8334,
  dengan validasi rantai secara menyeluruh sebelum saldo ditampilkan.
  Enkripsi P2P opsional `enc1` (X25519 ephemeral + HKDF-SHA256 +
  AES-256-GCM) dipakai bila node mendukungnya; node lama dan perangkat
  Android lama tanpa X25519 tetap dilayani teks biasa. Enkripsi ini
  oportunistik tanpa identitas node, jadi melindungi dari penyadap
  pasif, bukan dari penyerang aktif di tengah jaringan.
- Saldo yang dapat digunakan dan saldo coinbase yang belum matang
  ditampilkan terpisah. Imbalan blok baru dapat digunakan setelah matang
  100 blok.
- Setiap pengiriman membayar fee transaksi minimal 0,001 CT (1 li) di
  atas jumlah yang diterima penerima; fee rekomendasi diambil dari node
  dan naik bertingkat saat mempool ramai (0,002/0,005/0,01 CT), masuk ke
  penambang bersama imbalan blok. Jumlah pada permintaan pembayaran QR
  adalah jumlah yang diterima penerima, fee dibayar pengirim di atasnya.
- Pengiriman CT dengan konfirmasi alamat dan jumlah, penerimaan melalui kode
  QR, pemindaian kode QR, kontak alamat, alamat pantauan (watch-only),
  riwayat transaksi, dan tombol untuk menyembunyikan saldo.
- Autentikasi biometrik opsional, penguncian otomatis, dan antarmuka dalam
  Bahasa Indonesia, Inggris, dan Mandarin.
- Berita kripto ditampilkan di dalam aplikasi tanpa WebView.

Penambangan tidak dilakukan di dalam CTWallet. Penambangan merupakan program
terpisah yang dijalankan pada komputer atau server, dengan imbalan blok
dikirim ke alamat CT pemilik dompet.

## Keamanan

Frasa pemulihan merupakan kunci utama dompet dan harus dicatat secara
luring di tempat yang aman. Kehilangan kata sandi dan frasa pemulihan
berarti kehilangan akses dompet secara permanen. CTWallet tidak menyediakan
cadangan awan dan tidak meminta frasa pemulihan melalui layanan apa pun.

## Ketahanan dan pemulihan

Rantai yang tersimpan di perangkat divalidasi penuh setiap wallet
dibuka. Apabila salinan rantai tersebut rusak, salinan itu dibuang
dan wallet menyinkronkan ulang dari node, bukan gagal dibuka
berulang kali. Apabila kunci privat tersimpan rusak tetapi frasa
pemulihan masih tersedia, kunci akun aktif diturunkan ulang dari
frasa pemulihan tersebut. Data tersimpan yang diubah (tamper)
ditolak, termasuk perubahan bentuk penulisan yang tidak mengubah
isi. Berita dan pesan antar-node diuraikan dengan batas ukuran dan
pemindaian linear, sehingga masukan rusak yang sangat besar tidak
menggantung aplikasi.

Tanda tangan transaksi menggunakan nonce deterministik RFC6979 dan
aturan low-S. Perkalian skalar rahasia memakai pola operasi tetap,
tetapi aritmetika `BigInteger` Java tidak constant-time secara
penuh, sehingga pengukuran waktu lokal yang sangat presisi masih
merupakan risiko sisa yang diketahui.

## Batasan

ChineseTahil merupakan jaringan berskala kecil yang belum melalui audit
keamanan oleh pihak independen, dan CT belum memiliki nilai pasar maupun
likuiditas. Dompet ini tidak layak digunakan untuk menyimpan nilai yang
besar selama distribusi node dan penambang jaringan masih terbatas.
