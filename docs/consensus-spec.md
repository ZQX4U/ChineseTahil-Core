# Spesifikasi Konsensus ChineseTahil Core

Dokumen ini menetapkan aturan konsensus yang wajib identik pada
implementasi C++ (`cpp/`), CTWallet Android, CTWallet Desktop, dan
CTWallet iPhone. Perbedaan antara kode dan dokumen ini merupakan cacat
yang harus diperbaiki.

Project: ChineseTahil Core. Pembuat: ZQ. Dompet: CTWallet.

## Jaringan dan satuan

- Mekanisme konsensus Proof of Work dengan SHA-256 ganda (SHA256d), model
  akun, dan biaya transaksi (fee) minimum 1 li (0,001 CT) untuk setiap
  transaksi biasa.
- Magic jaringan `CTAHIL`, versi protokol 1.
- Port antar-node 8334; port API HTTP untuk CTWallet dan penjelajah blok
  8333, diterbitkan melalui HTTPS oleh reverse proxy.
- Satuan terkecil: 1 CT = 10 mace = 100 candareen = 1.000 li. Seluruh
  jumlah internal dinyatakan dalam li sebagai bilangan bulat.
- Suplai maksimum 1.000.000 CT (1.000.000.000 li). Jadwal emisi
  menghasilkan total 999.940 CT (999.940.000 li), di bawah batas maksimum
  tersebut.

## Imbalan blok dan kematangan coinbase

- Imbalan blok awal 50 CT per blok (50.000 li), berkurang separuh setiap
  10.000 blok dengan pergeseran kanan bilangan bulat atas li:
  50.000, 25.000, 12.500, 6.250, 3.125, 1.562 li, dan seterusnya
  sampai 0 pada era ke-16. Karena satuan terkecil adalah li, imbalan
  era ke-5 adalah 1,562 CT, bukan 1,5625 CT.
- Imbalan blok tidak boleh melampaui sisa suplai maksimum.
- Imbalan coinbase blok N baru dapat digunakan pada blok N+100 atau
  sesudahnya. Dana yang diterima melalui transaksi biasa dapat digunakan
  tanpa masa kematangan.
- Coinbase suatu blok adalah imbalan blok ditambah total fee seluruh
  transaksi biasa di blok tersebut, dan masa kematangan 100 blok berlaku
  untuk seluruh jumlah coinbase itu, termasuk bagian fee-nya. Coinbase
  tidak memuat kolom fee tersendiri. Fee merupakan daur ulang koin yang
  sudah beredar, bukan emisi baru: suplai maksimum tetap 1.000.000 CT dan
  jadwal emisi imbalan tidak berubah.
- Saldo yang dapat digunakan adalah saldo total dikurangi imbalan coinbase
  yang belum matang dan transaksi keluar yang masih berada dalam mempool
  (jumlah + fee setiap transaksi keluar tersebut).

## Blok dan tingkat kesulitan

- Blok genesis bersifat tetap: cap waktu 1735689600, nonce 31900, tingkat
  kesulitan 4, hash
  `00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18`,
  dengan transaksi coinbase ke alamat bakar
  `CTGENESISBURNADDRESS00000000000000`.
- Hash blok adalah SHA256d atas JSON kanonik (kunci terurut, tanpa spasi)
  dari `index`, `timestamp`, `prev_hash`, `merkle_root`, `nonce`, dan
  `difficulty`.
- Merkle root dihitung dari ID transaksi. Lapisan dengan jumlah elemen
  ganjil menduplikat elemen terakhir, dan setiap pasangan di-hash dengan
  SHA256d.
- Target waktu blok adalah 60 detik. Tingkat kesulitan disesuaikan pada
  blok yang tingginya habis dibagi 10 ditambah satu (blok 11, 21, dan
  seterusnya), berdasarkan selisih cap waktu blok terakhir dan blok
  sembilan tingkat sebelumnya, yaitu sembilan interval dengan target
  540 detik: apabila selisih itu kurang dari 270 detik, tingkat kesulitan
  bertambah satu; apabila lebih dari 1080 detik, tingkat kesulitan
  berkurang satu. Tingkat kesulitan dibatasi pada rentang 3–8 digit nol
  heksadesimal, dan nilai yang dinyatakan dalam blok wajib sama dengan
  hasil aturan ini.
- Setiap blok memuat paling banyak 100 transaksi dan berukuran paling besar
  256 KB.
- Cap waktu blok wajib melampaui median cap waktu 11 blok sebelumnya dan
  tidak boleh lebih dari 2 jam di masa depan. Mulai blok 10001, blok
  awal periode penyesuaian tingkat kesulitan (tinggi yang habis dibagi
  10 ditambah satu) juga wajib bertimestamp tidak lebih awal dari blok
  induknya, tanpa kelonggaran; blok yang melanggar aturan ini tidak sah
  dan rantai yang memuatnya ditolak. Aturan ini berlaku sama pada node
  C++, penambang, template pool, dan validasi dompet Android, Desktop,
  serta iPhone. Mode regtest dikecualikan. Pembaruan ke 1.0.1 wajib
  dilakukan sebelum blok 10001; perangkat lunak versi lama tidak
  menegakkan aturan ini, sehingga dapat menerima rantai yang ditolak
  jaringan 1.0.1 dan terpisah dari rantai utama.
- Pemilihan rantai didasarkan pada total kerja terbesar. Reorganisasi yang
  lebih dalam dari 100 blok ditolak.

## Transaksi dan alamat

- Alamat terdiri atas awalan `CT` dan pengodean Base58Check atas 20 byte
  pertama hash SHA-256 kunci publik terkompresi beserta checksum 4 byte
  dari SHA256d. Representasi alamat yang tidak kanonik ditolak.
- Tanda tangan menggunakan ECDSA secp256k1 dengan nonce deterministik
  RFC 6979 dan kewajiban low-S. Kunci publik wajib merupakan titik yang sah
  pada kurva dan wajib sesuai dengan alamat pengirim.
- Skema transaksi biasa adalah persis `sender`, `recipient`, `amount`,
  `fee`, `nonce`, `pubkey`, `sig`, dan `txid`, dengan `fee` bilangan bulat
  dalam li. Digest transaksi adalah SHA256d atas JSON kanonik `sender`,
  `recipient`, `amount`, `fee`, `nonce`, dan `pubkey`; ID transaksi sama
  dengan digest tersebut, sehingga fee terikat tanda tangan dan tidak
  dapat diubah setelah transaksi ditandatangani. ID transaksi coinbase adalah SHA256d atas JSON kanonik seluruh
  transaksi coinbase, dengan tanda tangan dan kunci publik kosong serta
  nonce sama dengan tinggi blok.
- Nonce pengirim berurutan mulai dari 0 untuk mencegah pemutaran ulang dan
  pengeluaran ganda. ID transaksi wajib unik secara global, jumlah wajib
  berupa bilangan bulat positif, dan saldo matang pengirim wajib mencukupi.
- Fee minimum konsensus adalah 1 li (0,001 CT). Transaksi biasa dengan
  fee di bawah 1 li, fee bukan bilangan bulat, atau jumlah + fee melampaui
  suplai maksimum adalah tidak sah dan blok yang memuatnya ditolak.
  Pengirim membayar jumlah + fee dan penerima menerima jumlah penuh.
  Blok genesis tidak berubah oleh aturan fee ini.
- Skema JSON bersifat persis. Kolom tambahan, tipe data yang salah, nilai
  boolean atau bilangan pecahan sebagai jumlah, kunci duplikat, serta nilai
  NaN dan Infinity ditolak pada seluruh implementasi.

## Mempool dan protokol antar-node

Ketentuan pada bagian ini merupakan kebijakan node, bukan aturan konsensus.

- Mempool menampung paling banyak 1.000 transaksi, paling banyak 25
  transaksi per pengirim, dengan masa berlaku 72 jam.
- Tier fee rekomendasi menurut isi mempool adalah kebijakan node
  anti-spam, bukan aturan konsensus: isi mempool di bawah 100 transaksi
  merekomendasikan fee 1 li (0,001 CT), 100–299 transaksi 2 li
  (0,002 CT), 300–599 transaksi 5 li (0,005 CT), dan 600 transaksi atau
  lebih 10 li (0,01 CT). Node menolak transaksi yang masuk mempool
  dengan fee di bawah tier yang berlaku, tetapi blok yang memuat
  transaksi ber-fee sekurang-kurangnya 1 li tetap sah menurut konsensus
  walaupun fee-nya di bawah tier saat itu.
- Node menyediakan `GET /fee` yang mengembalikan `min_fee` (fee minimum
  konsensus dalam li), `recommended_fee` (fee tier yang berlaku dalam
  li), `mempool` (jumlah transaksi dalam mempool), dan `tiers` (daftar
  tier rekomendasi). Dompet mengambil fee rekomendasi dari endpoint ini
  sebelum mengirim.
- Jabat tangan `version` memuat magic jaringan, versi protokol, tinggi
  blok, hash blok terakhir, dan port, kemudian dibalas dengan `version` dan
  `verack`. Jenis pesan yang didukung adalah `get_chain`, `chain`,
  `get_blocks` dengan batch 200 blok, `get_mempool`, `mempool`, `tx`,
  `block`, `get_peers`, `peers`, `ping`, dan `pong`.
- Enkripsi antar-node bersifat opsional (`enc1`) dan bukan aturan
  konsensus. Pihak yang mendukungnya menawarkan kemampuan `enc1` beserta
  kunci publik ephemeral X25519 (`epk`) pada pesan `version`; bila kedua
  pihak menawarkan `enc1` dan `epk` yang sah, pesan sesudah jabat tangan
  dikirim sebagai bingkai terenkripsi AES-256-GCM dengan kunci turunan
  HKDF-SHA256 dan penghitung berurutan per arah. Peer yang tidak
  menawarkan `enc1` tetap dilayani dengan jalur teks biasa selama masa
  peralihan. Enkripsi ini belum memakai pinning identitas node.
- `GET /chain` pada API HTTP mengembalikan seluruh rantai tanpa
  parameter, atau irisan blok dengan parameter `offset` dan `limit`
  (1–500) beserta metadata `total_blocks`, `offset`, `limit`,
  `returned`, dan `next_offset`. Ketentuan ini merupakan kebijakan API,
  bukan aturan konsensus.
- Peer yang berulang kali mengirim data tidak valid diblokir sementara
  setelah tiga pelanggaran. Batas yang berlaku adalah paling banyak
  4 koneksi per alamat IP, 32 peer bersamaan, 60 pesan umum per menit
  per alamat IP (permintaan sinkronisasi `get_blocks` memakai bucket
  terpisah 600 per menit agar rantai besar dapat disinkronkan), ukuran
  pesan paling besar 10 MB, dan orphan pool paling banyak 64 blok.
  Alamat peer dari gossip hanya diterima bila berupa IP publik literal;
  peer eksplisit operator dan alamat sumber jabat tangan langsung boleh
  berupa alamat privat untuk jaringan lokal.

## Implementasi node utama

Node utama jaringan adalah implementasi C++ (`cpp/`), yang melayani
protokol antar-node pada port 8334 dan API HTTP pada port 8333.
