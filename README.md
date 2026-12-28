# ChineseTahil Core

ChineseTahil Core adalah jaringan blockchain Proof of Work mandiri (CT)
yang dikembangkan oleh ZQ. ChineseTahil dibuat pada tahun 2026 dan dibangun
ulang menjadi ChineseTahil Core pada 24 Desember 2026. Hak cipta (c) 2026
ZQ dan para pengembang ChineseTahil. Lisensi MIT; lihat berkas `LICENSE`.

English version: [README.en.md](README.en.md)

## Keadaan jaringan

- Node utama jaringan publik berjalan dengan implementasi **C++ murni**
  (`cpp/`, biner `chinesetahild`).
- Penambangan (mining) jaringan publik sedang berjalan. Blok genesis
  bersifat tetap dan imbalan blok dibayarkan kepada penambang yang
  menemukan blok yang sah.
- Seed node publik: `node.zqx4u.biz.id:8334` (protokol antar-node).
- Penjelajah blok: https://node.zqx4u.biz.id
- Situs web: https://zqx4u.biz.id
- Dompet: CTWallet untuk Android 1.0.1 (`wallet/`), CTWallet Desktop 1.0.1
  (`wallet-desktop/`), dan sumber CTWallet untuk iPhone 1.0.1
  (`wallet-ios/`, dibangun dengan Xcode di macOS). Dompet tidak
  menambang; penambang adalah program terpisah.
- Biaya transaksi (fee) minimum 1 li sudah aktif pada node publik;
  endpoint `GET /fee` pada node melaporkan fee yang direkomendasikan
  saat ini.

## Ringkasan protokol

- Mekanisme konsensus Proof of Work dengan fungsi hash SHA-256 ganda.
- Setiap blok terhubung ke blok sebelumnya melalui hash dan memuat Merkle
  root atas transaksi di dalamnya.
- Suplai maksimum 1.000.000 CT. Jadwal emisi menghasilkan total 999.940 CT.
- Imbalan blok awal 50 CT, berkurang separuh (halving) setiap 10.000 blok.
- Imbalan coinbase blok N baru dapat digunakan pada blok N+100 atau
  sesudahnya (coinbase maturity 100 blok).
- Satuan terkecil: 1 CT = 10 mace = 100 candareen = 1.000 li. Seluruh jumlah
  internal dinyatakan dalam li sebagai bilangan bulat.
- Alamat diawali `CT` dan menggunakan pengodean Base58Check atas hash kunci
  publik terkompresi beserta checksum.
- Kunci menggunakan kurva eliptik secp256k1. Transaksi ditandatangani dengan
  ECDSA, nonce deterministik RFC 6979, dan tanda tangan low-S.
- Nonce pengirim yang berurutan mencegah pemutaran ulang transaksi dan
  pengeluaran ganda. Model saldo yang digunakan adalah model akun.
- Setiap transaksi biasa membayar biaya transaksi (fee) minimal 1 li
  (0,001 CT) menurut aturan konsensus. Pengirim membayar jumlah + fee,
  penerima menerima jumlah penuh, dan fee masuk ke penambang bersama
  imbalan blok: coinbase suatu blok adalah imbalan + total fee blok
  tersebut dan matang 100 blok untuk seluruhnya. Fee adalah daur ulang
  koin yang sudah beredar, bukan emisi baru, sehingga suplai maksimum
  tetap 1.000.000 CT. Rekomendasi fee naik bertingkat menurut isi
  mempool (kebijakan node anti-spam, bukan konsensus): di bawah
  100 transaksi 1 li, 100–299 transaksi 2 li, 300–599 transaksi 5 li,
  dan 600 transaksi atau lebih 10 li.
- Mempool, validasi rantai secara menyeluruh, dan penyimpanan persisten.
- Node antar-node melakukan sinkronisasi berdasarkan total kerja (total work)
  terbesar yang sah serta meneruskan transaksi dan blok yang valid.
- Target waktu blok 60 detik; tingkat kesulitan disesuaikan setiap 10 blok
  dan dibatasi pada rentang 3–8 digit nol heksadesimal.
- Mulai blok 10001, blok awal periode penyesuaian tingkat kesulitan
  (tinggi yang habis dibagi 10 ditambah satu) wajib bertimestamp tidak
  lebih awal dari blok induknya, tanpa kelonggaran. Aturan ini menutup
  manipulasi cap waktu (time-warp) yang menahan tingkat kesulitan di
  batas bawah. Pembaruan node, penambang, dan dompet ke 1.0.1 wajib
  dilakukan sebelum blok 10001; perangkat lunak versi lama tidak
  menegakkan aturan ini, sehingga dapat menerima rantai yang ditolak
  jaringan 1.0.1 dan terpisah dari rantai utama.

Spesifikasi konsensus yang mengikat seluruh implementasi tercantum dalam
`docs/consensus-spec.md`.

## Menjalankan node

Pembangunan memerlukan g++ dan OpenSSL (`libssl-dev`).

    cd cpp
    make
    ./chinesetahild node --port 8334 --api-port 8333 --peer node.zqx4u.biz.id:8334

Node akan menyinkronkan rantai dari seed node publik. Pada server publik,
hanya port 8334 yang perlu dibuka untuk protokol antar-node. Port 8333
(API HTTP) hanya terikat pada `127.0.0.1` dan diterbitkan melalui HTTPS
oleh reverse proxy; port tersebut tidak boleh dibuka langsung ke publik,
dan node tidak boleh dijalankan sebagai root.

## Menambang ke alamat sendiri

Buat alamat dengan CTWallet (Android atau Desktop) dan cadangkan frasa
pemulihan Anda di tempat yang aman. Frasa pemulihan dan kunci privat tidak
pernah dikirim ke server. Kemudian jalankan penambang terpisah dengan
alamat Anda sendiri:

    cd cpp
    ./chinesetahild miner <alamat-CT-Anda>

Penambang harus terhubung ke node yang tersinkronisasi (node Anda sendiri
atau seed node publik). Imbalan blok dan fee transaksi dibayarkan ke
alamat penambang dan baru dapat digunakan sesudah 100 blok. Penambangan
hanya boleh dilakukan pada perangkat atau server milik Anda sendiri, atau
dengan izin tertulis pemilik layanan yang digunakan.

Alternatif tanpa menjalankan node sendiri adalah gateway mining
non-kustodian: server pool memberi template blok dan coinbase dibayar
langsung ke alamat penambang yang menemukan blok, tanpa server
memegang kunci atau koin penambang. Ini setara solo mining yang
di-hosting; share tidak dibayar dan tidak ada pembagian hasil.

    ./chinesetahild pool-miner <host-pool>:8335 <alamat-CT-Anda>

Dokumentasi lengkap ada di [docs/pool-mining.md](docs/pool-mining.md).

## Dompet

- **CTWallet (Android)** terhubung langsung ke jaringan melalui protokol
  antar-node pada port 8334 dan menawarkan enkripsi opsional `enc1`
  apabila platform mendukung X25519.
- **CTWallet Desktop** menandatangani transaksi secara lokal dan
  mengirimkannya melalui API HTTPS node, karena peramban tidak dapat
  membuka koneksi antar-node mentah. Sebelum saldo dipercaya, dompet
  desktop memverifikasi sendiri seluruh rantai yang diterima, termasuk
  blok genesis, hash dan proof-of-work setiap blok, Merkle root, jadwal
  tingkat kesulitan, tanda tangan transaksi, nonce, saldo, dan
  kematangan coinbase.
- Kunci privat dibuat dan disimpan terenkripsi kata sandi pada perangkat
  pengguna. Kehilangan frasa pemulihan berarti kehilangan akses atas dana
  pada alamat terkait.

## Pengujian

    cd cpp && ./tests/run_tests.sh

Seluruh pengujian berjalan pada data sementara atau rantai uji lokal,
bukan jaringan yang sedang berjalan.

## Port jaringan

- **8334 — antar-node.** Protokol peer-to-peer dengan jabat tangan
  `version`/`verack`, magic jaringan `CTAHIL`, pertukaran blok dan transaksi
  mempool, sinkronisasi berdasarkan total kerja terbesar, pembatasan laju
  pesan, batas koneksi per alamat IP, dan pemblokiran sementara bagi peer
  yang berulang kali mengirim data tidak valid. Enkripsi antar-node
  bersifat opsional (`enc1`): bila kedua pihak menawarkan kemampuan
  `enc1` dan kunci publik ephemeral X25519 yang sah pada pesan `version`,
  pesan sesudah jabat tangan dienkripsi dengan kunci turunan HKDF-SHA256
  dan AES-256-GCM. Peer lama yang tidak menawarkan `enc1` tetap dilayani
  dengan jalur teks biasa selama masa peralihan. Enkripsi ini bersifat
  oportunistik tanpa pinning identitas node, sehingga menghalangi
  penyadapan pasif tetapi belum menghalangi penyerang aktif di tengah
  jaringan yang menelanjangi negosiasi.
- **8333 — API HTTP.** Layanan untuk CTWallet dan penjelajah blok, termasuk
  `GET /chain`, `GET /balance/<alamat>`, dan `GET /fee`. `GET /chain`
  tanpa parameter mengembalikan seluruh rantai; parameter `offset` dan
  `limit` (1–500) mengembalikan irisan blok beserta metadata
  `total_blocks`, `offset`, `limit`, `returned`, dan `next_offset`.
  API hanya terikat pada `127.0.0.1` dan diterbitkan melalui HTTPS oleh
  reverse proxy.

## Kontribusi

Commit berikutnya wajib memakai alamat surel proyek atau alamat
noreply GitHub sebagai identitas author dan committer, bukan alamat
surel pribadi.

## Batasan dan risiko

ChineseTahil merupakan jaringan berskala kecil dengan aturan konsensus yang
nyata dan teruji. Jaringan ini belum melalui audit keamanan oleh pihak
independen. CT belum memiliki harga pasar, likuiditas, maupun pencatatan
(listing) di bursa mana pun, dan tidak ada janji keuntungan, kenaikan
harga, atau pencatatan di masa mendatang. Keamanan jaringan bergantung
pada distribusi node dan penambang; selama jumlahnya masih sedikit,
jaringan ini tidak layak digunakan untuk menyimpan nilai yang besar.
