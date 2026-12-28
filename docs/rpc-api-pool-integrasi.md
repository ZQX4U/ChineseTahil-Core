# Dokumentasi RPC/API dan Integrasi Pool ChineseTahil

Dokumen ini menjelaskan antarmuka HTTP node ChineseTahil (CT) dan
protokol pool CTPOOL/1 untuk pengembang, operator pool pihak ketiga,
dan layanan yang ingin mengintegrasikan CT. Semua endpoint di bawah
adalah endpoint yang benar-benar dilayani binary node `chinesetahild`
(lihat `cpp/src/http.h`); tidak ada endpoint lain yang dijanjikan.

CT belum memiliki harga pasar dan tidak menjanjikan likuiditas atau
pencatatan di bursa mana pun. Integrasi dilakukan atas risiko
pengintegrasi sendiri.

## Dasar

- Node melayani API HTTP pada port 8333, hanya di `127.0.0.1`.
  Pada node publik resmi, API diterbitkan melalui reverse proxy HTTPS
  di `https://node.zqx4u.biz.id`. Port 8333 tidak boleh dibuka
  langsung ke publik oleh operator mana pun.
- Semua respons API adalah JSON (`Content-Type: application/json`),
  kecuali aset logo. Jumlah uang selalu bilangan bulat **li**
  (1 CT = 1.000 li). Tidak ada pecahan di API.
- Permintaan `POST` wajib `Content-Type: application/json`
  (parameter charset diperbolehkan); selain itu ditolak `415`.
- Metode yang diterima: `GET`, `HEAD`, `POST`, `OPTIONS`. Metode lain
  ditolak `405`. Jalur tidak dikenal ditolak `404`.
- Batas laju per IP per menit: `GET /chain` 120, GET lain 300,
  `POST /tx` 60, `POST /block` 30, ditambah batas global yang lebih
  longgar. Melebihi batas dibalas `429` dengan badan `{"ok":false}`.
- CORS hanya diberikan untuk origin yang terdaftar operator node;
  klien server-ke-server tidak memerlukan CORS.
- Tidak ada autentikasi API. Karena itu API hanya boleh diterbitkan
  di belakang reverse proxy HTTPS milik operator, dan layanan yang
  membutuhkan jaminan sebaiknya menjalankan node sendiri lalu membaca
  API lokalnya, bukan bergantung pada node publik pihak lain.

## Endpoint

### GET / dan GET /explorer

Pemeriksaan hidup layanan.

```json
{"height": 3905, "service": "ChineseTahil"}
```

Pada mode regtest terisolasi, respons menambah `"regtest": true` dan
`"chain_id": "CT-REGTEST-1"`. Rantai regtest tidak pernah bercampur
dengan jaringan utama.

### GET /summary

Ringkasan rantai untuk statistik dan pemeriksaan sinkronisasi.

```json
{
  "circulating_li": 195250000,
  "difficulty": 6,
  "height": 3905,
  "tip": "<hash blok terakhir, hex 64>",
  "total_blocks": 3906,
  "total_txs": 3909
}
```

`circulating_li` adalah total coinbase yang dibayarkan ke alamat
selain alamat bakar genesis, dikurangi fee transaksi biasa yang
belum kembali sebagai coinbase matang menurut rumus ringkasan node.
Angka contoh di atas ilustrasi bentuk, bukan data jaringan saat ini.

### GET /fee

Fee minimum konsensus dan rekomendasi mempool saat ini.

```json
{
  "mempool": 0,
  "min_fee": 1,
  "recommended_fee": 1,
  "tiers": [[100, 2], [300, 5], [600, 10]]
}
```

- `min_fee` selalu 1 li (0,001 CT). Transaksi ber-fee di bawah 1 li
  tidak sah menurut konsensus dan blok yang memuatnya ditolak.
- `recommended_fee` naik menurut isi mempool: di bawah 100 transaksi
  1 li, 100–299 transaksi 2 li, 300–599 transaksi 5 li, 600 transaksi
  atau lebih 10 li. Node menolak transaksi masuk mempool dengan fee
  di bawah tier yang berlaku, tetapi blok berisi fee sekurang-kurangnya
  1 li tetap sah.
- Pengirim membayar jumlah + fee; penerima menerima jumlah penuh.
  Total fee blok masuk coinbase penambang dan matang 100 blok.

Klien wajib mengambil `GET /fee` sebelum menyusun transaksi dan tidak
mengarang fee sendiri.

### GET /chain dan GET /chain?offset=&limit=

Tanpa parameter: seluruh rantai.

```json
{"blocks": [ ... ], "height": 3905}
```

Dengan `offset` dan/atau `limit` (limit 1–500): irisan blok
`blocks[offset, offset+limit)`.

```json
{
  "blocks": [ ... ],
  "height": 3905,
  "total_blocks": 3906,
  "offset": 0,
  "limit": 500,
  "returned": 500,
  "next_offset": 500
}
```

`next_offset` bernilai `null` bila irisan sudah mencapai ujung rantai.
Parameter tidak sah (bukan bilangan bulat tak negatif, limit di luar
1–500, parameter ganda) dibalas `400` dengan `{"ok":false}`. Klien baru
dianjurkan memakai pagination; respons rantai penuh dibatasi
konkurensinya.

Setiap blok berbentuk:

```json
{
  "index": 1,
  "timestamp": 1735689660,
  "prev_hash": "<hex 64>",
  "hash": "<hex 64>",
  "merkle_root": "<hex 64>",
  "nonce": 12345,
  "difficulty": 4,
  "txs": [ ... ]
}
```

Transaksi biasa berbentuk persis delapan kolom:

```json
{
  "sender": "CT...",
  "recipient": "CT...",
  "amount": 1000,
  "fee": 1,
  "nonce": 0,
  "pubkey": "<hex kecil 66>",
  "sig": ["<r hex kecil 64>", "<s hex kecil 64>"],
  "txid": "<hex 64>"
}
```

Transaksi coinbase: `sender` adalah `"COINBASE"`, tanpa kolom `fee`,
`pubkey` kosong, `sig` daftar kosong, `nonce` sama dengan tinggi blok.
Digest transaksi adalah SHA-256 ganda atas JSON kanonik (kunci terurut,
tanpa spasi) dari `sender`, `recipient`, `amount`, `fee`, `nonce`, dan
`pubkey`; `txid` sama dengan digest tersebut. Tanda tangan ECDSA
secp256k1 RFC 6979 low-S atas digest; pubkey dan komponen tanda tangan
wajib hex huruf kecil kanonik.

### GET /balance/<alamat>

Saldo satu alamat menurut rantai dan mempool node ini.

```json
{
  "balance": 50000,
  "spendable": 49999,
  "immature": 0,
  "maturity_blocks": 100,
  "height": 3905
}
```

- `balance`: total li alamat pada rantai.
- `spendable`: yang dapat dibelanjakan sekarang, sesudah mengurangi
  coinbase belum matang dan transaksi keluar yang masih di mempool
  (jumlah + fee).
- `immature`: coinbase yang belum matang.
- Alamat tidak sah dibalas `400` dengan `{"ok":false}`.

Layanan yang mengkreditkan setoran tidak boleh hanya percaya endpoint
ini pada node pihak lain; jalankan node sendiri dan hitung dari rantai
yang divalidasi sendiri.

### POST /tx

Menyiarkan transaksi biasa bertanda tangan ke mempool. Badan permintaan
adalah satu objek transaksi persis seperti bentuk pada `GET /chain`.
Respons selalu `200` untuk JSON yang dapat dibaca:

```json
{"ok": true}
```

`{"ok": false}` berarti transaksi ditolak: tanda tangan tidak sah,
nonce tidak berurutan, saldo matang tidak cukup untuk jumlah + fee,
fee di bawah tier mempool, txid sudah ada, atau skema JSON tidak persis
(kolom tambahan, tipe salah, bilangan pecahan, kunci duplikat ditolak).
Alasan rinci sengaja tidak dibocorkan ke pemanggil publik.

Contoh:

```bash
curl -s https://node.zqx4u.biz.id/fee
curl -s -X POST https://node.zqx4u.biz.id/tx \
  -H 'Content-Type: application/json' \
  -d '{"sender":"CT...","recipient":"CT...","amount":1000,"fee":1,"nonce":0,"pubkey":"<hex66>","sig":["<r>","<s>"],"txid":"<hex64>"}'
```

### POST /block

Menyiarkan blok hasil tambang untuk divalidasi penuh terhadap rantai
node ini, aturan yang sama dengan blok dari antar-node. Badan
permintaan adalah satu objek blok persis seperti bentuk pada
`GET /chain`. Respons:

```json
{"height": 3906, "ok": true}
```

`ok: false` berarti blok ditolak (proof-of-work, difficulty, cap waktu,
Merkle root, coinbase, atau transaksi di dalamnya tidak sah, atau blok
tidak memperpanjang rantai dengan kerja terbesar). `height` adalah
tinggi rantai node sesudah permintaan diproses.

### Aset

`GET /assets/ct-sycee.png` dan `GET /favicon.ico` menyajikan logo
penjelajah blok (PNG). Bukan bagian dari API integrasi.

## Alamat, konfirmasi, dan kematangan

- Alamat adalah `"CT"` + Base58Check atas 20 byte pertama SHA-256
  kunci publik terkompresi secp256k1, dengan checksum 4 byte.
  Representasi tidak kanonik (misalnya awalan `1` berlebih) ditolak.
- Model akun: setiap alamat memiliki nonce berurutan mulai 0. Dua
  transaksi dengan nonce sama tidak dapat sama-sama terkonfirmasi.
- Target blok 60 detik. Transaksi biasa yang masuk blok dapat dianggap
  terkonfirmasi sesudah kedalaman yang dipilih pengintegrasi sendiri;
  reorganisasi lebih dalam dari 100 blok ditolak node, tetapi selama
  jaringan kecil, risiko reorganisasi dan serangan mayoritas nyata.
  Pengintegrasi wajib memilih kedalaman konfirmasi sendiri dan tidak
  menganggap satu konfirmasi sebagai final untuk nilai besar.
- Coinbase (imbalan + fee) baru dapat dibelanjakan pada blok N+100.
  Dana dari transaksi biasa tidak mempunyai masa kematangan.
- Aturan cap waktu 1.0.1: mulai blok 10001, blok awal periode
  penyesuaian difficulty wajib cap waktu tidak lebih awal dari blok
  induknya. Perangkat lunak lama dapat terpisah dari jaringan utama
  sesudah blok tersebut; pengintegrasi wajib memakai versi 1.0.1 atau
  lebih baru.

## Integrasi pool pihak ketiga: protokol CTPOOL/1

Gateway pool bawaan adalah pool **non-kustodian**: coinbase template
dibayar langsung ke alamat penambang yang menemukan blok. Server tidak
memegang kunci privat, frasa pemulihan, atau koin penambang, dan share
berkesulitan rendah hanya statistik, bukan hak pembayaran. Pool bersama
dengan pembagian hasil (PPS/PPLNS) tidak disediakan karena model itu
mengharuskan operator memegang coinbase; operator pihak ketiga yang
menjalankannya memikul kewajiban kustodian dan kepercayaan penambang
sendiri.

Protokol CTPOOL/1 adalah JSON satu baris per pesan melalui TCP,
bawaan port 8335. Pesan klien maksimum 64 KB; koneksi maksimum 64
global dan 8 per IP; permintaan template maksimum 60/menit/IP dan
submit 600/menit/IP; job berlaku 180 detik, maksimum 4096 job aktif
dan 64 per alamat. Tidak ada extraNonce.

Klien ke server:

```json
{"type":"get_template","address":"CT...","worker":"nama"}
{"type":"submit","job_id":"...","nonce":123,"hash":"<hex64>"}
{"type":"ping"}
```

Server membalas satu baris JSON dengan `ok` boolean. Template memuat
`job_id`, `height`, `prev_hash`, `timestamp`, `difficulty`,
`share_difficulty`, `merkle_root`, `coinbase_recipient`,
`coinbase_amount`, `total_fees`, `expires_at`, dan `txs` lengkap
(coinbase pertama, diikuti transaksi mempool terpilih fee tertinggi
terlebih dahulu).

Klien miner yang benar wajib memverifikasi sebelum menambang:
coinbase ke alamatnya sendiri, `coinbase_amount` sama dengan imbalan
blok ditambah `total_fees`, dan Merkle root cocok dengan `txs`.
Template yang tidak lolos ditolak, sehingga operator tidak dapat
mengalihkan coinbase.

Submit yang memenuhi `share_difficulty` diterima sebagai share. Submit
yang memenuhi difficulty jaringan divalidasi penuh lalu diteruskan ke
jaringan. Kode penolakan stabil: `invalid_address`, `unknown_job`,
`expired_job`, `stale_template`, `replay`, `bad_nonce`,
`hash_mismatch`, `pow_invalid`, `block_invalid`, `rate_limited`,
`malformed`, `too_large`, `unknown_type`. Nonce yang sama tidak dapat
dikirim dua kali pada job yang sama.

Protokol pool versi ini belum terenkripsi dan belum terautentikasi:
alamat publik penambang terlihat pengamat jaringan, tetapi coinbase
tidak dapat dialihkan karena klien memverifikasi template. Penjelasan
lengkap menjalankan server pool ada di `docs/pool-mining.md`.

## Yang tidak disediakan

- Tidak ada JSON-RPC gaya Bitcoin, tidak ada endpoint dompet, tidak ada
  endpoint pembuatan transaksi bertanda tangan. Penandatanganan selalu
  di sisi klien; kunci privat dan frasa pemulihan tidak pernah dikirim
  ke node, pool, atau layanan mana pun. Siapa pun yang memintanya
  adalah penipu.
- Tidak ada jaminan ketersediaan node publik resmi. Pengintegrasi
  serius menjalankan node sendiri; panduan operator independen ada di
  `docs/node-operator-independen.md`.
