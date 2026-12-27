# ChineseTahil Core — Implementasi C++

ChineseTahil Core adalah implementasi jaringan ChineseTahil (CT) yang
dikembangkan oleh ZQ. ChineseTahil dibuat pada tahun 2026 dan dibangun ulang
menjadi ChineseTahil Core pada 24 Desember 2026. Hak cipta (c) 2026 ZQ dan
para pengembang ChineseTahil. Lisensi MIT; lihat berkas `LICENSE`.

Dokumen ini menjelaskan implementasi C++. Satu berkas biner, `chinesetahild`,
menyediakan node antar-node, API HTTP, penambang, dan dompet antarmuka baris
perintah. Fungsi SHA-256 diimplementasikan dalam `src/sha256.h`; operasi
kurva secp256k1 menggunakan OpenSSL. Tidak terdapat dependensi lain.

Kode sumber terbagi dalam modul header di `src/` yang di-include berurutan
oleh `src/main.cpp` (satu unit translasi, sehingga pembangunan satu berkas
tetap bekerja): `common.h` (konstanta konsensus), `transaction.h`,
`block.h`, `transaction_sign.h`, `chain.h` (validasi rantai),
`json.h`, `mempool.h`, `p2p.h`, `http.h`, `server.h`, dan `miner.h`.
`src/main.cpp` hanya berisi daftar include modul dan fungsi `main()`
antarmuka baris perintah.

## Aturan konsensus

Spesifikasi yang mengikat tercantum dalam
`../chinesetahil/docs/consensus-spec.md` dan nilai ujinya dalam
`../chinesetahil/tests/golden_vectors.json`. Implementasi C++ dan Python
wajib menghasilkan perilaku konsensus yang identik.

- Suplai maksimum **1.000.000 CT**. Jadwal emisi menghasilkan total
  999.940 CT dan tidak pernah melampaui batas tersebut.
- Imbalan blok awal **50 CT per blok**, berkurang separuh setiap
  **10.000 blok** (50, 25, 12,5, 6,25, dan seterusnya, dihitung dengan
  pergeseran bilangan bulat; imbalan menjadi nol mulai blok 160.000).
- Imbalan coinbase blok N baru dapat digunakan pada blok N+100 atau
  sesudahnya (coinbase maturity **100 blok**).
- Satuan terkecil: **1 CT = 10 mace = 100 candareen = 1.000 li**. Seluruh
  jumlah internal dinyatakan dalam li sebagai bilangan bulat.
- Alamat diawali **CT** dan menggunakan pengodean Base58Check atas 20 byte
  pertama hash SHA-256 kunci publik terkompresi beserta checksum 4 byte.
  Representasi alamat yang tidak kanonik ditolak.
- Proof of Work menggunakan SHA-256 ganda. Tingkat kesulitan awal adalah
  4 digit nol heksadesimal, disesuaikan setiap 10 blok menuju target
  **60 detik per blok**, dan dibatasi pada rentang 3–8 digit nol
  heksadesimal.
- Transaksi ditandatangani dengan ECDSA secp256k1, nonce deterministik
  **RFC 6979**, dan tanda tangan **low-S**. Nonce pengirim yang berurutan
  mencegah pemutaran ulang dan pengeluaran ganda. Setiap ID transaksi wajib
  unik secara global. Model saldo yang digunakan adalah model akun.
- Setiap transaksi biasa membayar fee minimal **1 li (0,001 CT)** menurut
  aturan konsensus, termasuk dalam digest yang ditandatangani. Pengirim
  membayar jumlah + fee, penerima menerima jumlah penuh, dan fee masuk ke
  penambang melalui coinbase (imbalan + total fee blok, matang 100 blok
  untuk seluruhnya). Fee adalah daur ulang koin beredar, bukan emisi
  baru, sehingga suplai maksimum tetap 1.000.000 CT. Tier rekomendasi
  menurut isi mempool (di bawah 100 transaksi 1 li, 100–299 transaksi
  2 li, 300–599 transaksi 5 li, 600 transaksi atau lebih 10 li) adalah
  kebijakan node anti-spam, bukan konsensus; node menolak transaksi
  mempool di bawah tier yang berlaku.
- Pemilihan rantai (fork choice) didasarkan pada total kerja terbesar.
  Reorganisasi yang lebih dalam dari 100 blok ditolak. Setiap blok memuat
  paling banyak 100 transaksi dan berukuran paling besar 256 KB. Mempool
  menampung paling banyak 1.000 transaksi, paling banyak 25 transaksi per
  pengirim, dengan masa berlaku 72 jam. Ukuran pesan antar-node paling besar
  10 MB, jumlah peer paling banyak 32, dan batas waktu koneksi 10 detik.
- Blok genesis bersifat tetap: hash
  `00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18`,
  nonce 31900, dan cap waktu 1735689600. Nilai tersebut identik dengan
  implementasi Python sehingga kedua implementasi dapat saling beroperasi
  dan CTWallet dapat terhubung ke jaringan yang sama.

## Pembangunan

Pembangunan memerlukan g++ dan OpenSSL (`libssl-dev`).

    make

## Penggunaan

    ./chinesetahild genesis
    ./chinesetahild wallet
    ./chinesetahild mine [alamat] [jumlah]
    ./chinesetahild miner [alamat]
    ./chinesetahild send wallet <tujuan> <jumlah CT>
    ./chinesetahild balance [alamat]
    ./chinesetahild explorer

Rantai disimpan dalam `data/chain.txt`, mempool dalam `data/mempool.txt`,
dan dompet dalam `data/wallet.txt` dengan izin berkas 0600. Berkas dompet
memuat kunci privat; berkas tersebut tidak boleh dibagikan, dan kehilangan
berkas tersebut berarti kehilangan akses atas dana pada alamat terkait.
Node, penambang, dan perintah pengiriman dapat berjalan bersamaan dengan
penguncian antar-proses dan penulisan atomik. Berkas rantai yang rusak
menyebabkan program berhenti dan mempertahankan berkas untuk pemulihan;
program tidak mengembalikan rantai ke genesis secara diam-diam.

Bentuk perintah `send <kunci-privat-heksadesimal> <tujuan> <jumlah CT>` juga
diterima untuk kunci di luar dompet tersimpan, tetapi kunci privat akan
terlihat dalam riwayat shell dan daftar proses. Bentuk `send wallet ...`
merupakan cara yang dianjurkan.

## Node antar-node dan API HTTP

- **Port 8334 — antar-node.** Jabat tangan `version`/`verack` dengan magic
  jaringan `CTAHIL`; pesan `get_blocks` (batch 200 blok), `get_chain`,
  `get_mempool`, `get_peers`, `tx`, `block`, serta `ping`/`pong`. Blok dan
  transaksi yang sah diteruskan ke peer. Blok yang induknya belum diterima
  disimpan dalam orphan pool. Peer yang berulang kali mengirim data tidak
  valid diblokir sementara selama 600 detik.
  Enkripsi antar-node bersifat opsional (`enc1`): node menawarkan caps
  `enc1` dan kunci publik ephemeral X25519 (`epk`) pada pesan `version`.
  Bila kedua pihak menawarkan `enc1` dan `epk` yang sah, pesan sesudah
  `version` (mulai `verack`) dienkripsi AES-256-GCM dengan kunci arah
  terpisah hasil HKDF-SHA256 atas rahasia ECDH ephemeral; frame berbentuk
  `{"type":"enc","n":counter,"ct":base64}` dan counter wajib berurutan.
  Peer yang tidak menawarkan `enc1`/`epk` sah — termasuk wallet lama —
  tetap dilayani teks biasa persis seperti sebelumnya. Enkripsi ini
  oportunistik tanpa identitas node (ephemeral, tanpa pinning): ia
  melindungi dari penyadap pasif, tetapi **bukan** dari MITM aktif yang
  mengganti `epk` di tengah jalan, dan tidak boleh disebut
  terautentikasi. Frame terenkripsi tetap dibatasi 10 MB.
- **Port 8333 — API HTTP.** Layanan untuk CTWallet dan penjelajah blok,
  hanya terikat pada `127.0.0.1` dan diterbitkan melalui HTTPS oleh reverse
  proxy. `GET /summary` mengembalikan ringkasan rantai (tinggi, tip,
  kesulitan, total transaksi, dan jumlah beredar dalam li) untuk polling
  situs dan penjelajah. `GET /chain` mendukung `offset`/`limit` untuk
  halaman blok; tanpa parameter, seluruh rantai dikembalikan demi
  kompatibilitas cadangan dan wallet lama, dengan serialisasi yang
  di-cache per tip. Respons `get_chain` antar-node dibatasi 10 MB dan
  tiga permintaan per menit per IP; rantai yang lebih besar wajib
  disinkronkan per batch `get_blocks`.

    ./chinesetahild node
    ./chinesetahild node --peer <host:8334>
    ./chinesetahild node --port 8334 --api-port 8333
    ./chinesetahild node --api-port 0   # P2P saja, API dimatikan
    ./chinesetahild api --port 8333

Pada server publik, hanya port 8334 yang perlu dibuka untuk protokol
antar-node. Port 8333 tidak boleh dibuka langsung ke publik, dan node tidak
boleh dijalankan sebagai root.

### API HTTP

    GET  /                    -> {"service": "ChineseTahil", "height": N}
    GET  /assets/ct-sycee.png -> logo penjelajah blok (PNG tertanam di binary)
    GET  /favicon.ico         -> logo yang sama (ikon tab browser)
    GET  /chain               -> {"blocks": [...], "height": N}
    GET  /balance/<alamat>    -> {"balance": <li>, "spendable": <li>,
                                  "immature": <li>, "maturity_blocks": 100,
                                  "height": N}
    GET  /fee                 -> {"min_fee": <li>,
                                  "recommended_fee": <li>,
                                  "mempool": <jumlah transaksi>,
                                  "tiers": [...]}
    POST /tx     (JSON transaksi) -> {"ok": true/false}
    POST /block  (JSON blok)      -> {"ok": true/false, "height": N}

## Pengujian

    ./tests/run_tests.sh

Pengujian mencakup pembangunan, unit inti (genesis dan golden vectors,
jadwal imbalan dan suplai hingga era akhir, penyesuaian tingkat kesulitan,
batas coinbase maturity, penolakan jumlah negatif, nol, dan melampaui batas,
pemutaran ulang, tanda tangan high-S, reorganisasi beserta pemulihan nonce,
saldo, dan kematangan coinbase), penambangan dan pengiriman melalui mempool,
penolakan blok dan tanda tangan tidak valid, API HTTP, sinkronisasi dua node
lokal, ketahanan parser dan API terhadap masukan tidak valid, persistensi
dompet dan penambangan, penanganan berkas rusak, serta kesetaraan perilaku
implementasi Python dan C++ pada rantai uji 520 blok, serta uji ketahanan
(`tests/resilience_tests.py`: simulasi serangan mayoritas dan selfish
mining, fuzzing parser dan validator, batas peer per subnet, slowloris,
relay tiga node, node dan penambang yang berjalan bersamaan, pemulihan
sesudah proses dimatikan paksa, dan beban konkurensi), serta enkripsi
P2P opsional `enc1` (`tests/enc_p2p_tests.py`: sinkron dua node
terenkripsi dibuktikan lewat proxy pencatat, fallback teks biasa untuk
klien lama dan `epk` rusak, fork/reorg lewat koneksi terenkripsi, dan
penolakan frame rusak/replay). Seluruh pengujian
berjalan secara lokal tanpa penambangan pada jaringan yang aktif.
Untuk transaksi bernilai besar, tunggu paling sedikit 6 konfirmasi;
peluang pembalikan turun tajam dengan jumlah konfirmasi, tetapi tidak
pernah nol selama penyerang menguasai sebagian daya komputasi.

## Batasan dan risiko

ChineseTahil merupakan jaringan berskala kecil dengan aturan konsensus yang
nyata dan teruji. Jaringan ini belum melalui audit keamanan oleh pihak
independen. Komunikasi antar-node terenkripsi secara oportunistik bila
kedua pihak mendukung `enc1` (lihat bagian node antar-node), tetapi tanpa
identitas node sehingga tidak melindungi dari MITM aktif; peer dan wallet
lama tetap berkomunikasi teks biasa. Ketahanan terhadap serangan
mayoritas daya komputasi bergantung pada distribusi penambang. Selama jumlah penambang masih sedikit,
jaringan ini tidak layak digunakan untuk menyimpan nilai yang besar. CT belum
memiliki nilai pasar maupun likuiditas.
