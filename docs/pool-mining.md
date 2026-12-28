# Gateway Mining Non-Kustodian ChineseTahil

Dokumen ini menjelaskan gateway mining ("pool") versi pertama
ChineseTahil dan cara menggunakannya. Bahasa pada dokumen ini adalah
Bahasa Indonesia profesional; istilah teknis yang sudah baku dalam
ekosistem penambangan (template, share, coinbase) dipertahankan.

## Desain: non-kustodian, coinbase langsung ke penambang

Server pool adalah node ChineseTahil yang tersinkronisasi dan memberi
template blok kepada penambang. Coinbase pada template dibayar
**langsung ke alamat penambang yang menemukan blok**, sebesar imbalan
blok ditambah total fee transaksi yang masuk blok tersebut. Server
tidak memegang kunci privat, frasa pemulihan, atau koin penambang,
dan tidak ada saldo maupun pembagian hasil yang disimpan di server.

Konsekuensi desain ini perlu dipahami sebelum bergabung:

- Ini setara solo mining yang di-hosting. Penambang tidak perlu
  menjalankan node sendiri, tetapi imbalan hanya datang apabila ia
  sendiri yang menemukan blok. Tidak ada pembayaran berkala, tidak ada
  pembagian hasil antarpenambang, dan tidak ada imbalan yang
  dijanjikan.
- Share berkesulitan rendah hanya umpan balik statistik bahwa
  perangkat bekerja. Share bukan hak atas pembayaran.
- Pool bersama dengan pembagian hasil (misalnya PPS atau PPLNS)
  mengharuskan operator memegang coinbase lalu membayar penambang dari
  dompet operator. Model kustodian seperti itu **tidak** dipakai pada
  versi ini dan hanya boleh dipertimbangkan sesudah ada keputusan
  eksplisit, karena penambang harus mempercayai operator untuk
  membayar.
- Imbalan coinbase baru dapat digunakan sesudah 100 blok
  (coinbase maturity), sama seperti penambangan solo.
- Tingkat kesulitan jaringan menentukan peluang menemukan blok.
  Perangkat yang lambat dapat menambang lama tanpa menemukan blok;
  itu sifat proof-of-work, bukan kerusakan.

Klien miner memverifikasi setiap template sebelum menambang: coinbase
wajib dibayar ke alamat penambang sendiri, jumlah coinbase wajib sama
dengan imbalan blok ditambah total fee, dan Merkle root wajib cocok
dengan daftar transaksi yang diberikan. Template yang tidak lolos
verifikasi ditolak dan tidak ditambang, sehingga operator pool tidak
dapat diam-diam mengalihkan coinbase ke alamat lain.

## Menjalankan server pool

Server pool adalah node penuh dengan listener pool tambahan. Jalankan
di direktori data tersendiri (bukan direktori node yang sudah berjalan
di mesin yang sama, karena port dan berkas datanya akan bertabrakan),
dan sinkronkan dari seed node publik:

    mkdir poolserver && cd poolserver
    /path/ke/chinesetahild pool --port 8335 --peer node.zqx4u.biz.id:8334

Pilihan:

- `--port` — port listener pool (bawaan 8335, dibuka untuk penambang).
- `--p2p-port` — port antar-node (bawaan 8334; `0` mematikan listener
  antar-node, sinkronisasi awal dan berkala tetap berjalan).
- `--api-port` — port API HTTP lokal (bawaan 8333, hanya `127.0.0.1`;
  `0` mematikan API).
- `--peer host:8334` — peer awal untuk sinkronisasi rantai.

Pada server publik, port yang dibuka adalah 8334 (antar-node) dan
8335 (pool). Port 8333 tidak boleh dibuka langsung ke publik. Server
tidak boleh dijalankan sebagai root. Operator wajib menjaga node tetap
tersinkronisasi; template dari node yang tertinggal akan ditolak
jaringan sebagai blok basi dan kerja penambang terbuang.

## Bergabung sebagai penambang

Penambang hanya membutuhkan alamat CT publik dari CTWallet. Frasa
pemulihan dan kunci privat tidak pernah diminta, tidak dikirim, dan
tidak disimpan oleh klien miner maupun server pool.

    ./chinesetahild pool-miner <host-pool>:8335 <alamat-CT-Anda>

Pilihan tambahan: `--threads N` membatasi jumlah thread CPU
(bawaan: jumlah core yang terdeteksi, maks 64) dan `--worker nama`
memberi label pekerja pada template. Klien menampilkan template yang
sedang ditambang, hashrate, share yang diterima/ditolak, dan blok yang
ditemukan. Ctrl+C menghentikan penambangan dengan bersih dan
menampilkan ringkasan. Koneksi yang terputus disambung ulang secara
otomatis; template diperbarui berkala dan setiap kali blok baru
ditemukan atau template dinyatakan basi oleh server.

Penambangan hanya boleh dilakukan pada perangkat atau server milik
Anda sendiri, atau dengan izin tertulis pemilik layanan yang
digunakan. Penambangan CPU mengonsumsi daya dan menghasilkan panas;
perhatikan baterai dan pendinginan perangkat.

## Protokol CTPOOL/1

JSON satu baris per pesan melalui TCP. Pesan klien dibatasi 64 KB,
koneksi dibatasi 64 secara global dan 8 per alamat IP, dan permintaan
template serta submit dibatasi laju per IP.

Klien ke server:

    {"type":"get_template","address":"CT...","worker":"nama"}
    {"type":"submit","job_id":"...","nonce":123,"hash":"<hex64>"}
    {"type":"ping"}

Server ke klien adalah satu baris JSON dengan `ok` bernilai boolean.
Template memuat `job_id`, `height`, `prev_hash`, `timestamp`,
`difficulty`, `share_difficulty`, `merkle_root`,
`coinbase_recipient`, `coinbase_amount`, `total_fees`, `expires_at`,
dan daftar `txs` lengkap (coinbase pada posisi pertama, diikuti
transaksi mempool terpilih dengan fee tertinggi terlebih dahulu).
Job berlaku 180 detik. Mulai blok 10001, cap waktu template untuk blok
awal periode penyesuaian tingkat kesulitan tidak boleh lebih awal dari
cap waktu blok induknya; server pool 1.0.1 menyesuaikan cap waktu
template secara otomatis, dan pembaruan wajib dilakukan sebelum blok
10001.

Submit yang memenuhi kesulitan share diterima sebagai share. Submit
yang memenuhi kesulitan jaringan divalidasi penuh terhadap rantai —
aturan yang sama dengan blok dari antar-node dan API HTTP — lalu
diteruskan ke jaringan. Penolakan memakai kode `error` yang stabil:
`invalid_address`, `unknown_job`, `expired_job`, `stale_template`,
`replay`, `bad_nonce`, `hash_mismatch`, `pow_invalid`,
`block_invalid`, `rate_limited`, `malformed`, `too_large`, dan
`unknown_type`. Nonce yang sama tidak dapat dikirim dua kali pada job
yang sama.

## Batasan dan risiko

- Belum ada pool bersama dengan pembagian hasil; lihat penjelasan
  desain di atas. Share tidak dibayar.
- Protokol pool versi ini tidak terenkripsi dan tidak
  terautentikasi. Alamat CT yang dikirim adalah alamat publik, tetapi
  pengamat jaringan dapat melihat alamat dan aktivitas penambangan,
  dan penyerang di tengah jalur dapat mengganggu koneksi (klien tetap
  menolak template yang coinbase-nya bukan ke alamat penambang).
  Enkripsi dan autentikasi server adalah pekerjaan lanjutan.
- Operator dapat menolak memberi template atau menolak meneruskan
  blok; operator tidak dapat mengambil coinbase penambang karena
  coinbase terkunci pada template yang diverifikasi klien.
- Jaringan ChineseTahil masih kecil. Selama jumlah penambang dan node
  independen sedikit, ketahanan terhadap serangan mayoritas daya
  komputasi terbatas, dan CT belum memiliki nilai pasar maupun
  likuiditas. Jangan menambang dengan harapan keuntungan.
