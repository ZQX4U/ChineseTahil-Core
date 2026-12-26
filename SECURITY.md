# Keamanan ChineseTahil Core

Dokumen ini merangkum langkah pengerasan keamanan dan risiko yang masih
tersisa pada ChineseTahil Core, project yang dikembangkan oleh ZQ. Audit dan
pengerasan kode dilaksanakan pada 24 Desember 2026. Blok genesis dan aturan
ekonomi tidak berubah selama proses tersebut: hash genesis
`00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18`,
suplai maksimum 1.000.000 CT, imbalan blok awal 50 CT, dan pengurangan
imbalan separuh setiap 10.000 blok.

## Pengamanan yang diterapkan

- Validasi ketat atas seluruh masukan yang tidak tepercaya, meliputi skema
  JSON yang persis, tipe bilangan bulat yang ketat dengan penolakan nilai
  boolean dan bilangan pecahan, batas 100 transaksi per blok, mempool
  1.000 transaksi dengan paling banyak 25 transaksi per pengirim, batas
  pesan antar-node 10 MB, dan batas isi permintaan API 256 KB.
- Pemilihan rantai berdasarkan total kerja terbesar; reorganisasi yang
  lebih dalam dari 100 blok ditolak.
- Cap waktu blok wajib melampaui median cap waktu 11 blok sebelumnya
  (median-time-past) dan tidak boleh lebih dari 2 jam di masa depan.
- Penyesuaian tingkat kesulitan merupakan bagian dari aturan validasi dan
  dibatasi pada rentang 3–8 digit nol heksadesimal.
- Tanda tangan ECDSA secp256k1 dengan nonce deterministik RFC 6979 dan
  kewajiban low-S; kunci publik diverifikasi berada pada kurva.
- Nonce pengirim yang berurutan mencegah pemutaran ulang dan pengeluaran
  ganda; ID transaksi wajib unik secara global.
- Setiap transaksi biasa wajib membayar fee minimal 1 li (0,001 CT)
  menurut aturan konsensus; fee termasuk dalam digest yang ditandatangani,
  sehingga tidak dapat diubah pihak lain. Pengirim membayar jumlah + fee,
  penerima menerima jumlah penuh, dan fee masuk ke penambang melalui
  coinbase (imbalan + total fee blok, matang 100 blok untuk seluruhnya).
  Fee adalah daur ulang koin beredar, bukan emisi baru. Di atas minimum
  konsensus tersebut, node menerapkan tier rekomendasi menurut isi
  mempool sebagai kebijakan anti-spam (di bawah 100 transaksi 1 li,
  100–299 transaksi 2 li, 300–599 transaksi 5 li, 600 transaksi atau
  lebih 10 li) dan menolak transaksi mempool di bawah tier yang berlaku;
  tier ini bukan aturan konsensus, sehingga blok yang memuat transaksi
  ber-fee minimal 1 li tetap sah.
- Imbalan coinbase blok N baru dapat digunakan pada blok N+100 atau
  sesudahnya, ditegakkan dalam validasi rantai dan mempool pada implementasi
  Python dan C++.
- Penyimpanan rantai dilakukan secara atomik melalui berkas sementara,
  fsync, dan penggantian nama, dengan izin berkas 600.
- CTWallet terpisah dari node. Frasa pemulihan BIP39 12 kata dengan
  derivasi BIP32 `m/44'/8333'/0'/0/0`; kunci privat disimpan terenkripsi
  kata sandi pada perangkat, dengan penguncian otomatis dan autentikasi
  biometrik opsional pada Android.
- API publik hanya menyediakan pembacaan data serta pengiriman transaksi
  bertanda tangan dan blok Proof of Work. Tidak terdapat endpoint
  administrasi. API menerapkan pembatasan laju per alamat IP dan batas
  waktu koneksi.
- Protokol antar-node menerapkan jabat tangan bermagic jaringan, batas
  koneksi dan laju pesan per alamat IP, orphan pool terbatas, serta
  pemblokiran sementara bagi peer yang berulang kali mengirim data tidak
  valid.

## Keputusan desain

- Model saldo yang digunakan adalah model akun. Penggantian ke model UTXO
  akan membentuk rantai baru dan tidak dilakukan.
- Fee transaksi bersifat tetap bertingkat, bukan pasar lelang fee:
  minimum konsensus 1 li (0,001 CT) dengan tier rekomendasi mempool
  1/2/5/10 li menurut kepadatan mempool. Pencegahan spam bertumpu pada
  fee minimum tersebut bersama batas mempool.
- Tanda tangan belum memuat pengenal rantai (chain ID) karena penambahannya
  akan memutus kompatibilitas dompet dan node yang telah beroperasi.
  Pemutaran ulang lintas jaringan hanya relevan apabila terdapat jaringan
  uji publik dengan blok genesis yang sama.
- Jaringan tidak memiliki sistem skrip, sehingga mekanisme seperti SegWit
  dan Taproot tidak diterapkan.

## Risiko yang masih tersisa

- Serangan mayoritas daya komputasi dan serangan eclipse atau Sybil tetap
  mungkin selama jumlah node dan penambang masih sedikit. Satu server
  merupakan titik kegagalan tunggal.
- Kode belum diaudit oleh pihak independen, dan CT belum memiliki nilai
  pasar maupun likuiditas.
- Frasa pemulihan merupakan kunci utama dompet dan harus dicatat secara
  luring. Kebocoran berkas dompet beserta kata sandinya memberikan akses
  penuh atas dana.
- Implementasi ECDSA pada Python dan Java ditulis secara mandiri dan belum
  setara dengan pustaka kriptografi yang telah diaudit secara luas,
  termasuk dalam ketahanan terhadap serangan saluran samping.
- Tingkat kesulitan dinyatakan dalam digit nol heksadesimal sehingga
  penyesuaiannya kasar dibandingkan target 256-bit penuh.
- Validasi rantai secara menyeluruh memerlukan waktu yang bertambah seiring
  panjang rantai; mekanisme checkpoint dan indeks saldo belum tersedia.

Tidak terdapat klaim bahwa sistem ini tidak dapat diretas. ChineseTahil
layak digunakan sebagai jaringan berskala kecil dan sarana pembelajaran,
tetapi tidak layak menyimpan nilai yang besar sebelum audit independen dan
distribusi node yang nyata tercapai.

## Riwayat audit

Audit adversarial pada 24 Desember 2026 menemukan dan menutup sejumlah
celah, antara lain penghentian validator akibat transaksi rusak, penyimpanan
blok tidak valid dari mempool yang kedaluwarsa setelah reorganisasi,
penghitungan ulang genesis yang dapat dimanfaatkan untuk menguras CPU,
penerimaan kunci JSON duplikat dan nilai NaN, penyelundupan permintaan HTTP,
penerimaan alamat tidak kanonik pada implementasi C++, ketiadaan pembatasan
laju pada protokol antar-node, pengeluaran coinbase sebelum matang pada
dompet, penerimaan rantai saingan tanpa pemeriksaan total kerja, serta
kerentanan XSS pada penjelajah blok melalui kolom numerik dari node yang
tidak tepercaya. Setelah perbaikan, pengujian Python, C++, dan vektor BIP39
lulus, dan serangan langsung terhadap API ditolak tanpa menghentikan node.

Audit lanjutan pada tanggal yang sama menambahkan sinkronisasi per batch
200 blok, orphan pool, pemblokiran peer yang mengirim tanda tangan atau
Proof of Work tidak valid, pembatasan penyebaran alamat peer, penghapusan
duplikasi penerusan pesan, kedaluwarsa mempool 72 jam, batas ukuran blok
256 KB, dan penerapan coinbase maturity 100 blok pada seluruh implementasi.

## Audit checklist Gemini Helium + putaran ketiga (2026-12-24 malam)
Tes baru `tests/test_gemini_checklist.py`, `tests/test_explorer.py`,
`tests/test_api_cli.py`, dan `tests/shadow_node_test.py` dinaikkan ke
501 blok: paritas Python/C++ (seluruh 502 blok identik, saldo 3 alamat,
sinkron balik C++ ke Python), halving/suplai sampai era akhir
(total 999.940 CT), maturity generik H+99 ditolak/H+100 diterima,
reorg rollback nonce/saldo/maturity + mempool konflik, difficulty
stress (batas persis retarget, clamp 3-8, osilasi), negatif/nol/
overflow/replay, payload P2P rusak, genesis sama Python/golden/C++,
explorer reorg (detail/tx yatim dibersihkan) dan XSS.
Celah yang ditemukan dan ditutup di Python:
- Timestamp sama dengan median-time-past diterima; spec mewajibkan
  lebih besar dari median (seperti Bitcoin). C++ masih memakai `<`
  saat audit ini ditulis dan wajib disamakan ke `<=` sebelum cutover,
  kalau tidak blok timestamp=median diterima C++ tapi ditolak Python.
- Reload rantai dari disk menerima fork equal-work berbeda dan reorg
  lebih dalam dari 100 blok, melewati fork-choice P2P; sekarang disk
  tunduk aturan yang sama, dan save proses basi tidak menimpa rantai
  disk yang lebih berat/equal-divergen/ter-reorg dalam.
- Addr gossip P2P menerima hostname/IP privat (node bisa diarahkan
  menyambung layanan internal/SSRF); gossip sekarang hanya IP publik
  literal, peer eksplisit/handshake lokal tetap boleh privat.
- Balasan sinkron peer tidak dibatasi batch/total/tinggi klaim
  (penelanan memori), blok/rantai invalid yang sama divalidasi ulang
  berulang (bakar ECDSA), relay menyambung semua peer berurutan,
  rate limit pesan umum memutus sinkron rantai besar; semuanya
  dibatasi (batch 200, cache penolakan, fanout relay 8, bucket
  sinkron terpisah, skip unduh bila tip sama).
- Validator crash oleh struktur bersarang sangat dalam, perhitungan
  reward berputar untuk tinggi raksasa, `_mempool_seen` tumbuh tanpa
  batas, mempool antar-proses saling menimpa.
- API di belakang Caddy melihat semua klien sebagai 127.0.0.1 sehingga
  rate limit jadi global (satu penyerang mengunci semua pengguna);
  sekarang IP asli dari X-Forwarded-For entri terakhir hanya bila peer
  loopback. Ditambah header CSP/X-Frame-Options/Referrer-Policy,
  ETag 304 untuk /chain, 405 untuk HEAD/TRACE/dll, batas 64 koneksi
  bersamaan, dan CT_DATA_DIR untuk tes terisolasi.
- CLI membuat wallet untuk perintah baca, menulis kunci privat sebelum
  chmod 600, crash pada jumlah nan, dan selalu mencetak imbalan 50 CT;
  sekarang wallet lazy + O_EXCL 600, jumlah Decimal persis per li,
  imbalan aktual sesudah halving.
- Explorer menampilkan detail/tx yatim sesudah reorg, reward era 5
  salah (1,563 vs 1,562 CT core), dan crash pada bentuk data rusak;
  sekarang detail terikat hash, tx dicari ulang per txid, saldo basi
  ditandai, bentuk rantai divalidasi, reward floor seperti core.
Sisa risiko jujur: 51%/eclipse selagi node dan penambang sedikit,
satu VPS titik tunggal, ECDSA Python murni lambat (~200 ms/verify,
timing side-channel), model akun dengan fee minimum 1 li dan tier
mempool anti-spam, difficulty nol-hex kasar, validasi rantai O(n),
/chain mengembalikan seluruh rantai (ETag membantu, pagination belum),
belum audit manusia luar. Tidak ada klaim 100% aman.

## Uji ketahanan lanjutan (lab lokal, 2026-12-25)
`tests/test_resilience.py` dan `tests/test_features.py` menjalankan
simulasi di lab terisolasi pada rantai uji, bukan jaringan hidup:
serangan mayoritas work dan selfish mining (fork lebih berat memang
mereorganisasi blok jujur; fork minoritas ditolak; batas reorganisasi
tepat 100 blok diterima dan 101 ditolak), fuzz validator 1.500 mutasi
dan parser JSON, eclipse/Sybil (diversitas peer, cap 256, fanout relay
8), slowloris dan pesan raksasa P2P, RFC 6979 deterministik dan low-S,
ekuivalensi perkalian skalar Jacobian terhadap affine, crash recovery,
persistensi restart, skala 1.000 blok, serta seluruh fitur CLI/API/
dispatch P2P dan paritas tiga bahasa explorer. Serangan yang tidak
relevan untuk PoW model akun tanpa kontrak (MEV, flash loan,
reentrancy) disaring keluar.
Temuan putaran ini yang ditutup: berkas rantai korup sebelumnya dapat
direset diam-diam ke genesis lalu ditimpa mining berikutnya; sekarang
penyimpanan menolak menimpa berkas korup/tidak valid dan keadaan memori
di-rollback. Parser JSON kini membatasi kedalaman nesting 64 tingkat,
berkas sementara penulisan atomik unik dan anti-symlink, socket
handshake yang gagal selalu ditutup, pencarian explorer untuk awalan
hash/txid yang semua digit tidak lagi disangka nomor blok, dan ECDSA
Python dipercepat dari sekitar 200 ms menjadi belasan ms per verifikasi
tanpa mengubah hasil tanda tangan.
Sisa risiko yang tidak dapat ditutup kode saja tetap sama: mayoritas
daya komputasi dan eclipse/Sybil selama node dan penambang sedikit,
satu server sebagai titik tunggal, ECDSA buatan sendiri yang tidak
konstan-waktu, fee tetap bertingkat yang belum berupa pasar fee,
kesulitan nol-heksadesimal yang
kasar, validasi dan saldo O(n) terhadap panjang rantai, serta belum
adanya audit independen. Simulasi membuktikan perilaku aturan, bukan
keamanan jaringan yang sudah terdistribusi.
