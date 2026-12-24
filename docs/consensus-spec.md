# Spesifikasi Konsensus ChineseTahil Core

Dokumen ini menetapkan aturan konsensus yang wajib identik pada implementasi
Python (`chinesetahil.py`), implementasi C++
(`chinesetahil-cpp/src/main.cpp`), dan CTWallet. Nilai uji yang mengikat
tercantum dalam `tests/golden_vectors.json`. Perbedaan antara kode dan
dokumen ini merupakan cacat yang harus diperbaiki sebelum migrasi node.

Project: ChineseTahil Core. Pembuat: ZQ. Dompet: CTWallet.

## Jaringan dan satuan

- Mekanisme konsensus Proof of Work dengan SHA-256 ganda (SHA256d), model
  akun, dan tanpa biaya transaksi.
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
- Saldo yang dapat digunakan adalah saldo total dikurangi imbalan coinbase
  yang belum matang dan transaksi keluar yang masih berada dalam mempool.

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
- Target waktu blok adalah 60 detik. Tingkat kesulitan disesuaikan setiap
  10 blok: apabila 10 blok terakhir terbentuk lebih cepat dari separuh
  target, tingkat kesulitan bertambah satu; apabila lebih lambat dari dua
  kali target, tingkat kesulitan berkurang satu. Tingkat kesulitan dibatasi
  pada rentang 3–8 digit nol heksadesimal, dan nilai yang dinyatakan dalam
  blok wajib sama dengan hasil aturan ini.
- Setiap blok memuat paling banyak 100 transaksi dan berukuran paling besar
  256 KB.
- Cap waktu blok wajib melampaui median cap waktu 11 blok sebelumnya dan
  tidak boleh lebih dari 2 jam di masa depan.
- Pemilihan rantai didasarkan pada total kerja terbesar. Reorganisasi yang
  lebih dalam dari 100 blok ditolak.

## Transaksi dan alamat

- Alamat terdiri atas awalan `CT` dan pengodean Base58Check atas 20 byte
  pertama hash SHA-256 kunci publik terkompresi beserta checksum 4 byte
  dari SHA256d. Representasi alamat yang tidak kanonik ditolak.
- Tanda tangan menggunakan ECDSA secp256k1 dengan nonce deterministik
  RFC 6979 dan kewajiban low-S. Kunci publik wajib merupakan titik yang sah
  pada kurva dan wajib sesuai dengan alamat pengirim.
- Digest transaksi adalah SHA256d atas JSON kanonik `sender`, `recipient`,
  `amount`, `nonce`, dan `pubkey`; ID transaksi sama dengan digest
  tersebut. ID transaksi coinbase adalah SHA256d atas JSON kanonik seluruh
  transaksi coinbase, dengan tanda tangan dan kunci publik kosong serta
  nonce sama dengan tinggi blok.
- Nonce pengirim berurutan mulai dari 0 untuk mencegah pemutaran ulang dan
  pengeluaran ganda. ID transaksi wajib unik secara global, jumlah wajib
  berupa bilangan bulat positif, dan saldo matang pengirim wajib mencukupi.
- Skema JSON bersifat persis. Kolom tambahan, tipe data yang salah, nilai
  boolean atau bilangan pecahan sebagai jumlah, kunci duplikat, serta nilai
  NaN dan Infinity ditolak pada seluruh implementasi.

## Mempool dan protokol antar-node

Ketentuan pada bagian ini merupakan kebijakan node, bukan aturan konsensus.

- Mempool menampung paling banyak 1.000 transaksi, paling banyak 25
  transaksi per pengirim, dengan masa berlaku 72 jam.
- Jabat tangan `version` memuat magic jaringan, versi protokol, tinggi
  blok, hash blok terakhir, dan port, kemudian dibalas dengan `version` dan
  `verack`. Jenis pesan yang didukung adalah `get_chain`, `chain`,
  `get_blocks` dengan batch 200 blok, `get_mempool`, `mempool`, `tx`,
  `block`, `get_peers`, `peers`, `ping`, dan `pong`.
- Peer yang berulang kali mengirim data tidak valid diblokir sementara
  setelah tiga pelanggaran. Batas yang berlaku adalah paling banyak
  4 koneksi per alamat IP, 32 peer bersamaan, 60 pesan umum per menit
  per alamat IP (permintaan sinkronisasi `get_blocks` memakai bucket
  terpisah 600 per menit agar rantai besar dapat disinkronkan), ukuran
  pesan paling besar 10 MB, dan orphan pool paling banyak 64 blok.
  Alamat peer dari gossip hanya diterima bila berupa IP publik literal;
  peer eksplisit operator dan alamat sumber jabat tangan langsung boleh
  berupa alamat privat untuk jaringan lokal.

## Node bayangan C++

Node bayangan adalah node C++ yang berjalan sejajar dengan node Python dan
menyinkronkan rantai yang sama melalui protokol antar-node pada port 8334
tanpa melakukan penambangan. Peralihan node utama ke implementasi C++ hanya
boleh dilakukan setelah tinggi blok, hash blok terakhir, dan saldo alamat
uji terbukti identik dengan node Python melalui
`tests/shadow_node_test.py`.
