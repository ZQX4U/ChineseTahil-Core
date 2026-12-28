# Spesifikasi Blockchain ChineseTahil-Core

Dokumen ini adalah spesifikasi lengkap ChineseTahil (CT) dalam satu tulisan:
identitas jaringan, aturan konsensus, struktur blok dan transaksi, protokol
antar-node, API, dompet, penambangan, keamanan, serta status pengerjaan setiap
bagian. Dokumen ini ditulis agar pembaca, penguji, dan pengembang dapat
memahami seluruh sistem tanpa harus membuka banyak berkas.

Pembuat proyek dikenal dengan nama samaran **ZQ**. Dompet resmi bernama
**CTWallet**. Kode sumber terbuka di repositori publik
**ChineseTahil-Core**.

Status setiap bagian dinyatakan tegas dalam dokumen ini dengan tiga label:

- **Live** — sudah berjalan di jaringan publik.
- **Lokal** — selesai dibuat dan teruji di lingkungan pengembangan, tetapi
  belum diterbitkan ke jaringan publik.
- **Belum ada** — belum dibuat atau belum terbukti, dan tidak boleh dianggap
  tersedia.

CT **belum memiliki harga pasar**. Dokumen ini tidak menjanjikan harga,
keuntungan, likuiditas, atau pencatatan di bursa mana pun.

## 1. Identitas dan Tujuan

ChineseTahil adalah blockchain **Proof of Work** mandiri dengan implementasi
inti berbahasa **C++17** dan kriptografi **OpenSSL** (secp256k1 dan SHA-256).
Tujuannya adalah jaringan koin yang sederhana, terbuka, dan dapat dijalankan
siapa pun: satu binary node, dompet di Android, desktop, dan iPhone, serta
penambangan CPU yang dapat dimulai dari satu perintah.

Karakter utama jaringan:

- Konsensus Proof of Work dengan **SHA-256 ganda (SHA256d)**.
- **Model akun**, bukan UTXO: setiap alamat memiliki saldo dan nonce sendiri.
- Magic jaringan `CTAHIL`, versi protokol 1.
- Port antar-node (P2P) **8334**; port API HTTP node **8333** yang diterbitkan
  ke publik melalui HTTPS oleh reverse proxy.
- Node seed publik: `node.zqx4u.biz.id:8334`, API publik
  `https://node.zqx4u.biz.id`.
- Situs resmi: `https://zqx4u.biz.id`.

## 2. Satuan dan Suplai

Satuan terkecil adalah **li**. Seluruh jumlah internal dinyatakan dalam li
sebagai bilangan bulat, tanpa pecahan.

| Satuan | Nilai |
|---|---|
| 1 CT | 10 mace |
| 1 mace | 10 candareen |
| 1 candareen | 10 li |
| 1 CT | 1.000 li |

- **Suplai maksimum: 1.000.000 CT** (1.000.000.000 li).
- Jadwal emisi menghasilkan total **999.940 CT**, di bawah batas maksimum.
- Imbalan blok awal **50 CT** (50.000 li), berkurang separuh setiap
  **10.000 blok** dengan pergeseran kanan bilangan bulat atas li:
  50.000, 25.000, 12.500, 6.250, 3.125, 1.562 li, dan seterusnya sampai 0
  pada era ke-16. Karena satuan terkecil adalah li, imbalan era ke-5 adalah
  1,562 CT, bukan 1,5625 CT.
- Imbalan blok tidak boleh melampaui sisa suplai maksimum.
- Fee transaksi adalah daur ulang koin yang sudah beredar, bukan emisi baru;
  suplai maksimum dan jadwal emisi tidak berubah oleh fee.

## 3. Genesis

Blok genesis bersifat tetap dan tidak pernah berubah:

- Cap waktu: 1735689600.
- Nonce: 31900.
- Tingkat kesulitan: 4.
- Hash:
  `00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18`.
- Transaksi coinbase genesis dibayar ke alamat bakar
  `CTGENESISBURNADDRESS00000000000000`, sehingga imbalan genesis tidak dapat
  dibelanjakan siapa pun.

## 4. Blok

### 4.1 Struktur dan hash

Hash blok adalah SHA256d atas JSON kanonik (kunci terurut, tanpa spasi) dari
enam kolom: `index`, `timestamp`, `prev_hash`, `merkle_root`, `nonce`, dan
`difficulty`. Setiap blok memuat daftar transaksi yang diawali tepat satu
transaksi coinbase.

**Merkle root** dihitung dari ID transaksi. Lapisan dengan jumlah elemen
ganjil menduplikat elemen terakhir, dan setiap pasangan di-hash dengan
SHA256d, sampai tersisa satu hash akar.

### 4.2 Batas blok

- Paling banyak **100 transaksi** per blok.
- Ukuran kanonik paling besar **256 KB**.
- Blok tanpa transaksi, dengan dua coinbase, atau dengan transaksi tidak sah
  ditolak seluruhnya.

### 4.3 Tingkat kesulitan dan penyesuaian

- Target waktu blok adalah **60 detik**.
- Tingkat kesulitan dinyatakan sebagai jumlah digit nol heksadesimal di awal
  hash, dibatasi pada rentang **3–8**.
- Penyesuaian terjadi pada blok yang tingginya habis dibagi 10 ditambah satu
  (blok 11, 21, dan seterusnya), berdasarkan selisih cap waktu blok terakhir
  dan blok sembilan tingkat sebelumnya, yaitu **sembilan interval** dengan
  target 540 detik:
  - selisih kurang dari **270 detik**: kesulitan bertambah satu;
  - selisih lebih dari **1080 detik**: kesulitan berkurang satu;
  - di antara keduanya: kesulitan tetap.
- Nilai kesulitan yang dinyatakan dalam blok wajib sama persis dengan hasil
  aturan ini; blok yang menyatakan kesulitan lebih mudah atau lebih sulit
  ditolak walaupun Proof of Work-nya memenuhi angka yang dinyatakan.

### 4.4 Cap waktu

- Cap waktu blok wajib **melampaui median cap waktu 11 blok sebelumnya**
  (median-time-past, ketat: sama dengan median pun ditolak).
- Cap waktu tidak boleh lebih dari **2 jam di masa depan** dari waktu node
  yang memvalidasi.
- Cap waktu pada umumnya tidak wajib monoton terhadap blok induknya
  selama dua aturan di atas terpenuhi, dengan satu pengecualian: mulai
  blok **10001**, blok awal periode penyesuaian tingkat kesulitan
  (tinggi yang habis dibagi 10 ditambah satu) wajib bertimestamp
  **tidak lebih awal dari blok induknya**, tanpa kelonggaran. Aturan
  ini menutup manipulasi cap waktu (time-warp) yang menahan tingkat
  kesulitan di batas bawah. Blok yang melanggar aturan ini tidak sah
  dan rantai yang memuatnya ditolak oleh node dan dompet 1.0.1.
  Pembaruan wajib dilakukan sebelum blok 10001; node dan dompet versi
  lama tidak menegakkan aturan ini, sehingga dapat menerima rantai
  yang ditolak jaringan 1.0.1 dan terpisah dari rantai utama. Mode
  regtest dikecualikan.

### 4.5 Pemilihan rantai dan reorganisasi

- Pemilihan rantai didasarkan pada **total kerja terbesar**.
- Reorganisasi yang lebih dalam dari **100 blok ditolak**, sehingga riwayat
  yang sudah cukup dalam tidak dapat ditulis ulang oleh rantai saingan.
- Rantai dengan kerja yang sama tidak menggantikan rantai yang sudah diterima.

## 5. Transaksi

### 5.1 Model akun dan nonce

Setiap alamat adalah akun dengan saldo dan **nonce berurutan mulai dari 0**.
Transaksi biasa wajib memakai nonce berikutnya dari pengirim. Aturan ini
mencegah **pemutaran ulang (replay)** dan **pengeluaran ganda
(double-spend)**: dua transaksi dengan nonce sama hanya satu yang dapat masuk
mempool dan blok, dan transaksi yang sudah terkonfirmasi tidak dapat
disiarkan ulang.

ID transaksi wajib unik secara global. Jumlah wajib bilangan bulat positif,
dan saldo matang pengirim wajib mencukupi jumlah ditambah fee.

### 5.2 Skema dan digest

Skema transaksi biasa adalah persis delapan kolom: `sender`, `recipient`,
`amount`, `fee`, `nonce`, `pubkey`, `sig`, dan `txid`. Digest transaksi
adalah SHA256d atas JSON kanonik `sender`, `recipient`, `amount`, `fee`,
`nonce`, dan `pubkey`; ID transaksi sama dengan digest tersebut. Karena fee
termasuk digest, fee terikat tanda tangan dan tidak dapat diubah setelah
transaksi ditandatangani.

Skema JSON bersifat persis: kolom tambahan, tipe data yang salah, nilai
boolean atau bilangan pecahan sebagai jumlah, kunci duplikat, serta nilai
NaN dan Infinity ditolak pada seluruh implementasi.

Transaksi coinbase tidak memiliki kolom fee tersendiri; tanda tangan dan
kunci publiknya kosong, dan nonce-nya sama dengan tinggi blok.

### 5.3 Fee

- **Fee minimum konsensus adalah 1 li (0,001 CT)** untuk setiap transaksi
  biasa. Transaksi ber-fee di bawah 1 li, ber-fee bukan bilangan bulat, atau
  dengan jumlah + fee melampaui suplai maksimum adalah tidak sah, dan blok
  yang memuatnya ditolak.
- Pengirim membayar **jumlah + fee**; penerima menerima jumlah penuh.
- Total fee seluruh transaksi biasa dalam satu blok masuk ke coinbase blok
  tersebut bersama imbalan blok.

### 5.4 Coinbase dan kematangan

Coinbase suatu blok adalah imbalan blok ditambah total fee transaksi biasa
di blok itu, dibayar ke satu alamat penambang. Seluruh jumlah coinbase,
termasuk bagian fee-nya, baru dapat digunakan pada blok **N+100** atau
sesudahnya (**coinbase maturity 100 blok**). Dana yang diterima melalui
transaksi biasa dapat digunakan tanpa masa kematangan.

Saldo yang dapat digunakan adalah saldo total dikurangi coinbase yang belum
matang dan transaksi keluar yang masih berada dalam mempool (jumlah + fee
setiap transaksi keluar tersebut).

## 6. Alamat dan Kunci

- Kunci menggunakan kurva **secp256k1**.
- Alamat terdiri atas awalan `CT` dan pengodean **Base58Check** atas 20 byte
  pertama hash SHA-256 kunci publik terkompresi, beserta checksum 4 byte dari
  SHA256d. Representasi alamat yang tidak kanonik ditolak.
- Tanda tangan adalah **ECDSA secp256k1** dengan nonce deterministik
  **RFC 6979** dan kewajiban **low-S**, sehingga tanda tangan yang sama tidak
  dapat diubah bentuknya (malleability tertutup).
- Kunci publik dan tanda tangan ditulis sebagai **hex huruf kecil kanonik**:
  kunci publik terkompresi 66 karakter hex, komponen tanda tangan `r` dan `s`
  masing-masing tepat 64 karakter hex termasuk nol di depan. Hex huruf besar
  ditolak.
- Kunci publik wajib merupakan titik yang sah pada kurva dan wajib sesuai
  dengan alamat pengirim.

### Frasa pemulihan dan multi-akun

CTWallet membuat frasa pemulihan **BIP39 12 kata** dan menurunkan akun dengan
**BIP32** pada jalur `m/44'/8333'/akun'/0/0`, paling banyak **20 akun** dari
satu frasa. Setiap akun memiliki alamat dan nonce sendiri dengan kata sandi
dompet yang sama. Frasa pemulihan dan kunci privat **tidak pernah** diminta,
dikirim, atau disimpan oleh node, server pool, maupun komunitas. Siapa pun
yang meminta frasa pemulihan adalah penipu.

## 7. Mempool

Ketentuan mempool adalah kebijakan node, bukan aturan konsensus:

- Paling banyak **1.000 transaksi**, paling banyak **25 transaksi per
  pengirim**, masa berlaku **72 jam**.
- Tier fee rekomendasi anti-spam menurut isi mempool:

  | Isi mempool | Fee rekomendasi |
  |---|---|
  | di bawah 100 transaksi | 1 li (0,001 CT) |
  | 100–299 transaksi | 2 li (0,002 CT) |
  | 300–599 transaksi | 5 li (0,005 CT) |
  | 600 transaksi atau lebih | 10 li (0,01 CT) |

- Node menolak transaksi masuk mempool dengan fee di bawah tier yang berlaku,
  tetapi blok yang memuat transaksi ber-fee sekurang-kurangnya 1 li tetap sah
  menurut konsensus walaupun fee-nya di bawah tier saat itu.
- Pemeriksaan murah (nonce, saldo, batas) dilakukan sebelum verifikasi tanda
  tangan yang mahal, agar transaksi sampah tidak memaksa node bekerja berat.

## 8. Protokol Antar-Node (P2P)

**Status: live** pada port 8334.

- Jabat tangan `version` memuat magic jaringan, versi protokol, tinggi blok,
  hash blok terakhir, dan port, kemudian dibalas `version` dan `verack`.
- Jenis pesan: `get_chain`, `chain`, `get_blocks` (batch 200 blok),
  `get_mempool`, `mempool`, `tx`, `block`, `get_peers`, `peers`, `ping`,
  dan `pong`.
- Blok yatim (orphan) yang induknya belum dikenal ditampung terbatas dan
  disambungkan bila induknya tiba.
- Alamat peer dari gossip hanya diterima bila berupa IP publik literal; peer
  eksplisit operator dan alamat sumber jabat tangan langsung boleh berupa
  alamat privat untuk jaringan lokal.

### Batas anti-penyalahgunaan

- Ukuran pesan paling besar **10 MB**; pesan lebih besar memutus koneksi.
- Paling banyak **4 koneksi per alamat IP** dan **32 peer bersamaan**.
- **60 pesan umum per menit per IP**; permintaan sinkronisasi `get_blocks`
  memakai bucket terpisah **600 per menit** agar rantai besar tetap dapat
  disinkronkan.
- Permintaan rantai penuh `get_chain` dibatasi lebih ketat daripada pesan
  umum.
- Orphan pool paling banyak **64 blok**.
- Peer yang berulang kali mengirim data tidak valid diblokir sementara
  setelah **tiga pelanggaran**.
- Batas waktu per pesan memutus koneksi lambat yang tidak menyelesaikan
  pesannya (slowloris).

### Enkripsi antar-node enc1

**Status: live, opsional, bukan aturan konsensus.**

Pihak yang mendukung menawarkan kemampuan `enc1` beserta kunci publik
ephemeral **X25519** pada pesan `version`. Bila kedua pihak menawarkan `enc1`
dan kunci yang sah, pesan sesudah jabat tangan dikirim sebagai bingkai
terenkripsi **AES-256-GCM** dengan kunci turunan **HKDF-SHA256** dan
penghitung berurutan per arah sebagai anti-replay. Peer lama yang tidak
menawarkan `enc1` tetap dilayani jalur teks biasa selama masa peralihan.

Batasan yang dinyatakan jujur: enkripsi ini **oportunistik tanpa pinning
identitas node**. Ia melindungi dari penyadap pasif, tetapi **bukan** TLS 1.3
dan **bukan** perlindungan terhadap penyerang aktif di tengah koneksi
(MITM). Migrasi ke protokol Noise dipertimbangkan untuk masa mendatang dan
belum dikerjakan.

## 9. API Node dan Penjelajah Blok

**Status: live** di `https://node.zqx4u.biz.id` (API HTTP node pada port 8333
di belakang reverse proxy HTTPS; port 8333 tidak dibuka langsung ke publik).

| Endpoint | Kegunaan |
|---|---|
| `GET /summary` | Ringkasan rantai: tinggi, hash terakhir, suplai beredar, total transaksi, kesulitan, status. |
| `GET /fee` | `min_fee`, `recommended_fee`, isi mempool, dan daftar tier fee. |
| `GET /chain` | Seluruh rantai, atau irisan blok dengan `offset` dan `limit` (1–500) beserta metadata `total_blocks`, `offset`, `limit`, `returned`, `next_offset`. |
| `GET /explorer` | Penjelajah blok berbasis web. |
| `POST /tx` | Menyiarkan transaksi biasa bertanda tangan ke mempool. |
| `POST /block` | Menyiarkan blok hasil tambang untuk divalidasi. |

Ketentuan API adalah kebijakan layanan, bukan aturan konsensus. Dompet
mengambil fee rekomendasi dari `GET /fee` sebelum mengirim. Situs resmi
menampilkan statistik jaringan dari data node asli; tidak ada angka contoh
atau status karangan di permukaan publik.

## 10. Dompet CTWallet

Versi dompet yang berlaku adalah **1.0.1** di semua permukaan. Versi
percobaan sebelumnya yang ditandatangani kunci debug telah ditarik dari
rilis publik dan diarsipkan secara pribadi; dompet resmi Android
ditandatangani **kunci rilis** milik pembuat, dengan sidik jari sertifikat
SHA-256 yang dapat diverifikasi siapa pun dari berkas APK-nya:

`A0:B8:42:2C:5C:33:63:F0:7E:BC:79:CF:DF:91:CA:33:57:0A:29:6F:54:C9:E6:19:36:6C:CC:79:3A:AB:5B:A5`

APK yang sidik jarinya tidak sama dengan nilai di atas bukan rilis resmi.

### Android — live

- Terhubung **langsung ke jaringan P2P** pada port 8334, tanpa URL perantara.
- Buat dan pulihkan dompet dari frasa BIP39, ganti akun sampai 20 akun,
  kirim dan terima dengan QR, pindai QR, riwayat, kontak alamat, alamat
  pantauan, berita, keamanan (frasa pemulihan, kata sandi, biometrik, kunci
  otomatis), tiga bahasa (Indonesia, Inggris, Mandarin).
- Saldo matang dan belum matang ditampilkan terpisah; sinkronisasi otomatis;
  verifikasi kata sandi sebelum mengirim; tombol batal tidak pernah
  melewati kata sandi.
- Tidak ada penambangan di dalam dompet.

### Desktop — live sebagai kode sumber dan installer

- Aplikasi Electron dengan jembatan preload sempit; memvalidasi seluruh
  rantai sendiri sebelum menampilkan saldo.
- Jalur jaringan melalui API HTTPS node, karena peramban dan Electron tidak
  membuka soket TCP mentah ke P2P; batasan ini dinyatakan di dalam aplikasi.
- Ganti akun, sinkronisasi otomatis 15 detik, verifikasi kata sandi sebelum
  kirim, kunci otomatis 2 menit, QR terima gambar penuh, tiga bahasa.
- Installer Windows, macOS (zip Intel dan Apple Silicon), dan Linux
  (AppImage, deb, tar.gz). Installer **belum ditandatangani code signing**
  dan belum dinotarisasi; berkas DMG macOS **belum ada**.

### iPhone — kode sumber, belum IPA

- Kode sumber Swift tersedia di repositori, versi 1.0.1, logika dompet
  teruji di lingkungan pengembangan.
- **Belum ada berkas IPA** dan belum terbukti berjalan di iPhone fisik;
  pemasangan resmi menunggu penandatanganan Apple. Dompet iPhone memakai kata
  sandi, tanpa Face ID.

## 11. Penambangan

### Solo

**Status: live.** Penambang menjalankan node yang tersinkronisasi dan
menambang ke alamat CT-nya sendiri. Imbalan blok ditambah fee masuk coinbase
ke alamat penambang dan matang sesudah 100 blok. Instalasi miner tersedia
dari repositori dengan skrip yang dipin ke commit terverifikasi.

### Gateway pool non-kustodian

**Status: selesai lokal dan teruji, belum diterbitkan ke server publik.**

Server pool adalah node tersinkronisasi yang memberi template blok kepada
penambang pada port **8335**. Coinbase pada template dibayar **langsung ke
alamat penambang yang menemukan blok**; server tidak memegang kunci privat,
frasa, atau koin penambang, dan tidak ada saldo di server. Penambang cukup
menjalankan satu perintah dengan alamat CT publiknya, tanpa node sendiri:

    ./chinesetahild pool-miner <host-pool>:8335 <alamat-CT-Anda>

Klien miner memverifikasi setiap template sebelum menambang: coinbase wajib
ke alamatnya sendiri, jumlahnya wajib imbalan ditambah total fee, dan Merkle
root wajib cocok. Template yang dialihkan operator ditolak. Share
berkesulitan rendah hanya umpan balik statistik, bukan hak pembayaran:
penambang dibayar hanya bila ia sendiri yang menemukan blok, sama seperti
solo mining yang di-hosting.

**Pool bersama dengan pembagian hasil (PPS/PPLNS) belum ada.** Model itu
mengharuskan operator memegang coinbase lalu membayar penambang, sehingga
penambang harus mempercayai operator; model kustodian tersebut hanya boleh
dipertimbangkan sesudah ada keputusan eksplisit.

Protokol pool versi pertama belum terenkripsi dan belum terautentikasi;
alamat publik penambang terlihat pengamat jaringan, tetapi coinbase tidak
dapat dialihkan karena klien memverifikasi template.

## 12. Menjalankan Node

Node dibangun dari kode sumber C++ di repositori. Secara garis besar:

1. Siapkan kompiler C++17 dan OpenSSL.
2. Bangun binary `chinesetahild` dari folder `cpp/`.
3. Jalankan node di direktori data tersendiri dan sinkronkan dari seed
   `node.zqx4u.biz.id:8334`.
4. Buka port **8334** untuk antar-node. Port API **8333** hanya untuk lokal
   atau di belakang reverse proxy HTTPS, tidak dibuka langsung ke publik.
5. Jangan menjalankan node sebagai root.

Node yang baru bergabung mengunduh dan memvalidasi seluruh rantai sendiri,
termasuk Proof of Work dan tanda tangan setiap transaksi, sebelum menerima
blok baru.

## 13. Keamanan dan Pengujian

Pengujian yang sudah dilakukan pada salinan terisolasi lokal, bukan pada node
publik:

- Suite unit node, paritas implementasi Python referensi, dan ketahanan
  jaringan; seluruhnya lolos pada rilis terakhir yang diuji.
- Sanitasi memori dan perilaku tak terdefinisi (ASan/UBSan) serta pemeriksaan
  data race (TSan) bersih pada cakupan yang diuji.
- Fuzzing parser, API, dan pesan P2P ratusan ribu mutasi tanpa crash pada
  cakupan yang diuji.
- Uji serangan lokal: pengeluaran ganda, replay, tanda tangan palsu dan
  high-S, overflow jumlah dan fee, coinbase belum matang, manipulasi cap
  waktu dan kesulitan, Merkle salah, blok tanpa Proof of Work, dua coinbase,
  reorganisasi lebih dari 100 blok, input P2P dan HTTP rusak, slowloris, dan
  batas koneksi. Serangan-serangan tersebut ditolak sesuai aturan.
- Audit kode berputaran dengan bantuan AI independen, dengan temuan yang
  diverifikasi satu per satu dan diperbaiki beserta tes regresi.

Batasan yang dinyatakan jujur:

- Audit yang sudah dilakukan adalah **audit AI, bukan audit manusia
  independen**. Audit manusia luar **belum ada**.
- Selagi jumlah node dan penambang independen masih sedikit, jaringan rentan
  terhadap serangan mayoritas hashrate (51%), selfish mining, dan eclipse.
  Keamanan konsensus menguat seiring bertambahnya penambang dan node
  independen; tidak ada klaim aman sempurna.
- Enkripsi enc1 oportunistik, bukan anti-MITM aktif.
- Installer desktop belum code-signed; iPhone belum IPA.
- Perbaikan lanjutan dari audit ulang, uji serangan lokal, dan pengujian
  differential selesai dan teruji secara lokal; statusnya **lokal** sampai
  diterbitkan ke repositori dan node publik, dokumen ini tidak
  mengklaimnya sudah live.

## 14. Status Ringkas

| Bagian | Status |
|---|---|
| Node C++ dan rantai utama | Live |
| P2P 8334 dan enkripsi enc1 opsional | Live |
| API HTTPS dan penjelajah blok | Live |
| Situs resmi dan statistik jaringan asli | Live |
| CTWallet Android 1.0.1 | Kode sumber selesai lokal; APK rilis belum dibangun dan belum diterbitkan |
| CTWallet Desktop 1.0.1 | Kode sumber selesai lokal; installer 1.0.1 belum dibangun, belum code-signed, DMG belum ada |
| CTWallet iPhone 1.0.1 | Kode sumber; IPA belum ada |
| Miner solo | Live |
| Gateway pool non-kustodian | Selesai lokal, belum diterbitkan |
| Pool pembagian hasil PPS/PPLNS | Belum ada |
| Audit manusia independen | Belum ada |
| Harga pasar dan pencatatan bursa | Belum ada |

## 15. Komunitas dan Tautan Resmi

- Situs: https://zqx4u.biz.id
- Node dan API: https://node.zqx4u.biz.id
- Kode sumber: https://github.com/ZQX4U/ChineseTahil-Core
- Diskusi: https://github.com/ZQX4U/ChineseTahil-Core/discussions/1
- Discord: https://discord.gg/peMh7HpeFp
- Telegram: https://t.me/ChineseTahil
- Surel: admin@zqx4u.biz.id

Penguji awal diterima melalui kanal komunitas di atas. Penguji hanya perlu
membagikan nama pengguna dan alamat publik CT; **frasa pemulihan, kunci
privat, dan kata sandi tidak pernah diminta**. Promosi dilakukan tanpa spam
dan tanpa janji harga atau keuntungan.

---

*Spesifikasi ini mengikuti kode yang berlaku. Apabila ditemukan perbedaan
antara dokumen ini dan implementasi, perbedaan tersebut adalah cacat yang
harus dilaporkan melalui kanal resmi di atas.*
