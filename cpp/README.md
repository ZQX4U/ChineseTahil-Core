# ChineseTahil Core — Implementasi C++

ChineseTahil Core adalah implementasi jaringan ChineseTahil (CT) yang
dikembangkan oleh ZQ. ChineseTahil dibuat pada tahun 2026 dan dibangun ulang
menjadi ChineseTahil Core pada 24 Desember 2026. Hak cipta (c) 2026 ZQ dan
para pengembang ChineseTahil. Lisensi MIT; lihat berkas `LICENSE`.

Dokumen ini menjelaskan implementasi C++. Satu berkas biner, `chinesetahild`,
menyediakan node antar-node, API HTTP, penambang, dan dompet antarmuka baris
perintah. Fungsi SHA-256 diimplementasikan dalam `src/sha256.h`; operasi
kurva secp256k1 menggunakan OpenSSL. Tidak terdapat dependensi lain.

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
  unik secara global. Model saldo yang digunakan adalah model akun dan
  jaringan belum menerapkan biaya transaksi.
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
  dan ZQWallet dapat terhubung ke jaringan yang sama.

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
- **Port 8333 — API HTTP.** Layanan untuk ZQWallet dan penjelajah blok,
  hanya terikat pada `127.0.0.1` dan diterbitkan melalui HTTPS oleh reverse
  proxy.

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
    GET  /chain               -> {"blocks": [...], "height": N}
    GET  /balance/<alamat>    -> {"balance": <li>, "spendable": <li>,
                                  "immature": <li>, "maturity_blocks": 100,
                                  "height": N}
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
sesudah proses dimatikan paksa, dan beban konkurensi). Seluruh pengujian
berjalan secara lokal tanpa penambangan pada jaringan yang aktif.
Untuk transaksi bernilai besar, tunggu paling sedikit 6 konfirmasi;
peluang pembalikan turun tajam dengan jumlah konfirmasi, tetapi tidak
pernah nol selama penyerang menguasai sebagian daya komputasi.

## Batasan dan risiko

ChineseTahil merupakan jaringan berskala kecil dengan aturan konsensus yang
nyata dan teruji. Jaringan ini belum melalui audit keamanan oleh pihak
independen, belum menerapkan biaya transaksi, dan komunikasi antar-node
belum terenkripsi. Ketahanan terhadap serangan mayoritas daya komputasi
bergantung pada distribusi penambang. Selama jumlah penambang masih sedikit,
jaringan ini tidak layak digunakan untuk menyimpan nilai yang besar. CT belum
memiliki nilai pasar maupun likuiditas.
