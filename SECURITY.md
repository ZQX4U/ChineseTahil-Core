# Keamanan ChineseTahil Core

Dokumen ini merangkum langkah pengerasan keamanan dan risiko yang masih
tersisa pada ChineseTahil Core, project yang dikembangkan oleh ZQ. Pengerasan kode dilaksanakan secara bertahap sejak 24 Desember 2026. Blok genesis dan aturan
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
  lebih dalam dari 100 blok ditolak. Aturan yang sama berlaku untuk
  rantai yang dimuat ulang dari berkas lokal: rantai disk dengan total
  kerja yang sama tetapi berbeda ditolak, dan reorganisasi dari disk
  yang lebih dalam dari 100 blok ditolak.
- Cap waktu blok wajib melampaui median cap waktu 11 blok sebelumnya
  (median-time-past) dan tidak boleh lebih dari 2 jam di masa depan.
  Mulai blok 10001, blok awal periode penyesuaian tingkat kesulitan
  (tinggi yang habis dibagi 10 ditambah satu) juga wajib
  bertimestamp tidak lebih awal dari blok induknya, tanpa kelonggaran.
  Aturan ini menutup manipulasi cap waktu (time-warp) yang melompatkan
  cap waktu blok akhir periode ke batas masa depan lalu memundurkan
  blok awal periode berikutnya untuk menahan tingkat kesulitan di
  batas bawah. Node, penambang, dan dompet wajib diperbarui ke 1.0.1
  sebelum blok 10001; perangkat lunak versi lama tidak menegakkan
  aturan ini, sehingga dapat menerima rantai yang ditolak jaringan
  1.0.1 dan terpisah dari rantai utama.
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
  sesudahnya, ditegakkan dalam validasi rantai dan mempool node C++
  (implementasi Python hanya referensi lokal pemilik proyek dan
  tidak disertakan dalam repositori publik).
- Penyimpanan rantai dilakukan secara atomik melalui berkas sementara,
  fsync, dan penggantian nama, dengan izin berkas 600.
- CTWallet terpisah dari node. Frasa pemulihan BIP39 12 kata dengan
  derivasi BIP32 `m/44'/8333'/0'/0/0`; kunci privat disimpan terenkripsi
  kata sandi pada perangkat, dengan penguncian otomatis dan autentikasi
  biometrik opsional pada Android.
- API publik hanya menyediakan pembacaan data serta pengiriman transaksi
  bertanda tangan dan blok Proof of Work. Tidak terdapat endpoint
  administrasi. API menerapkan pembatasan laju per alamat IP ditambah
  batas agregat global dan batas waktu koneksi; `POST /block`
  berjatah lebih ketat daripada `POST /tx`. Header `Host` HTTP/1.1
  wajib dikenal (host resmi/loopback atau `CT_ALLOWED_HOSTS`);
  Host kosong/asing ditolak.
- `X-Forwarded-For` hanya dipercaya bila operator menetapkan
  `CT_TRUST_XFF=1`, yang berarti API berada di belakang reverse
  proxy tepercaya di loopback. Proxy itu wajib menimpa
  `X-Forwarded-For` dari klien dengan IP klien asli (pada Caddy:
  `header_up X-Forwarded-For {remote_host}` di dalam
  `reverse_proxy`, tanpa `trusted_proxies` longgar yang meneruskan
  XFF klien). Tanpa `CT_TRUST_XFF=1`, XFF diabaikan seluruhnya,
  sehingga proses lokal tidak dapat memutar XFF untuk melewati
  pembatasan laju. Port API tidak boleh diekspos langsung.
- Protokol antar-node menerapkan jabat tangan bermagic jaringan, batas
  koneksi dan laju pesan per alamat IP, orphan pool terbatas, serta
  pemblokiran sementara bagi peer yang berulang kali mengirim data tidak
  valid.
- Enkripsi antar-node bersifat opsional (`enc1`): kunci ephemeral X25519
  dipertukarkan pada pesan `version`, kunci sesi per arah diturunkan
  dengan HKDF-SHA256, dan pesan sesudah jabat tangan dienkripsi dengan
  AES-256-GCM beserta penghitung berurutan untuk menolak pemutaran ulang
  bingkai. Peer lama tanpa `enc1` tetap dilayani melalui jalur teks
  biasa selama masa peralihan. Enkripsi ini belum memakai pinning
  identitas node, sehingga sifatnya oportunistik: menghalangi penyadapan
  pasif, tetapi penyerang aktif di tengah jaringan masih dapat
  menelanjangi negosiasi enkripsi.
- `GET /chain` mendukung parameter `offset` dan `limit` (1–500) untuk
  mengambil rantai secara bertahap dan klien baru wajib memakainya;
  tanpa parameter, perilaku lama yang mengembalikan seluruh rantai
  dipertahankan demi kompatibilitas, dengan serialisasi cache per
  tip yang dibangun single-flight di luar mutex, dikirim tanpa
  salinan, dan konkurensi respons penuh dibatasi. `GET /balance`
  memakai peta saldo cache per tip. Respons `get_chain` antar-node
  dibatasi ukuran, laju per IP, dan konkurensi global.
- CTWallet Desktop memverifikasi sendiri seluruh rantai yang diterima
  melalui API HTTPS sebelum saldo dipercaya, termasuk blok genesis,
  hash dan proof-of-work setiap blok, Merkle root, jadwal tingkat
  kesulitan, tanda tangan, nonce, saldo, dan kematangan coinbase.
  Verifikasi ini menjamin kesahihan rantai yang diterima, bukan bahwa
  rantai tersebut adalah yang terpanjang di jaringan.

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
- Implementasi ECDSA pada Java (Android) dan JavaScript (desktop)
  ditulis secara mandiri dan belum
  setara dengan pustaka kriptografi yang telah diaudit secara luas,
  termasuk dalam ketahanan terhadap serangan saluran samping.
- Tingkat kesulitan dinyatakan dalam digit nol heksadesimal sehingga
  penyesuaiannya kasar dibandingkan target 256-bit penuh.
- Validasi rantai secara menyeluruh memerlukan waktu yang bertambah seiring
  panjang rantai; mekanisme checkpoint belum tersedia. Indeks saldo
  berupa peta cache per tip di memori, bukan indeks persisten.
- Wallet CLI node (`data/wallet.txt`, izin 0600) dapat dienkripsi
  kata sandi dengan perintah `wallet encrypt`
  (PBKDF2-HMAC-SHA256 + AES-256-GCM); berkas polos lama tetap dibaca
  demi kompatibilitas miner, jadi operator wajib menjalankan
  enkripsi itu sendiri. Bentuk `send <kunci-privat>` sudah dihapus.
- Mode regtest (`CT_REGTEST=1`, hanya direktori data lokal
  terpisah) memakai genesis, magic P2P, dan chain ID transaksi yang
  berbeda dari mainnet dan saling ditolak antar-jaringan; jangan
  pernah mengaktifkannya pada node/miner jaringan utama.

Tidak terdapat klaim bahwa sistem ini tidak dapat diretas. ChineseTahil
layak digunakan sebagai jaringan berskala kecil dan sarana pembelajaran,
tetapi tidak layak menyimpan nilai yang besar sebelum audit independen dan
distribusi node yang nyata tercapai.

