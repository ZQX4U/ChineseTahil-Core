# Keamanan ChineseTahil

Audit dan pengerasan code 2026-12-24. Genesis dan aturan ekonomi tidak
berubah: hash genesis
`00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18`,
suplai mentok 1.000.000 CT, reward 50 CT, halving tiap 10.000 blok.

## Prinsip Bitcoin yang diterapkan
- Validasi ketat semua input tak tepercaya (skema persis, tipe integer
  ketat menolak bool/float, batas ukuran blok 100 tx, mempool 1.000,
  per-pengirim 25, pesan 10 MB, body API 256 KB).
- Fork choice total work, reorg >100 blok ditolak.
- Timestamp median-time-past (median 11 blok) dan maks +2 jam.
- Difficulty retarget terkunci di validasi, dibatasi 3-8 nol hex.
- ECDSA secp256k1 RFC6979, wajib low-S, pubkey diverifikasi di kurva.
- Nonce berurutan anti-replay/double-spend, txid unik global.
- Penyimpanan atomik write-temp + fsync + rename, izin 600.
- Wallet terpisah dari node; seed BIP39 12 kata + derivasi BIP32
  m/44'/8333'/0'/0/0; PIN PBKDF2 60.000 iterasi, AES-CBC+HMAC
  encrypt-then-MAC kunci terpisah, auto-lock, FLAG_SECURE.
- API publik hanya baca + POST tx bertanda tangan/blok PoW, tanpa
  endpoint admin, rate limit per IP, timeout koneksi.

## Sengaja tidak diterapkan
- Model UTXO (ChineseTahil model akun; mengganti = rantai baru).
- Fee transaksi (belum ada pasar fee; anti-spam lewat batas mempool).
- Chain-id di tanda tangan (akan memutus kompatibilitas wallet/node
  yang hidup; replay lintas jaringan hanya relevan bila ada testnet
  publik dengan genesis sama).
- SegWit/Taproot/script (tidak ada script system).

## Risiko sisa yang tidak bisa ditutup code saja
- Serangan 51% selagi penambang/node sedikit; satu VPS = titik tunggal.
- Eclipse/Sybil terhadap node dan wallet yang menunjuk satu node HTTP.
- Belum diaudit manusia luar; belum ada nilai pasar/likuiditas.
- PIN 6 angka lemah bila file wallet bocor; seed phrase adalah kunci
  utama dan harus dicatat offline.
- Transport wallet-node masih HTTP sampai domain+HTTPS dipasang.

Tidak ada klaim 100% tidak bisa dihack. Layak untuk jaringan kecil
dan belajar; jangan simpan nilai besar sebelum audit luar dan
desentralisasi node nyata.

## Audit adversarial putaran kedua (2026-12-24)
Celah baru yang ditemukan dan ditutup:
- Validator Python crash oleh tx rusak (merkle dihitung sebelum skema tx).
- Miner Python bisa menyimpan blok invalid dari mempool basi sesudah reorg.
- Genesis dihitung ulang tiap validasi (amplifikasi DoS CPU) di Python & C++.
- JSON duplicate key / NaN diterima Python (beda tafsir dengan C++).
- API Python: request smuggling (chunked, Content-Length ganda).
- C++: alamat non-kanonik diterima, UB referensi rate-limit, node bisa
  mati oleh SIGPIPE, P2P tanpa rate limit, UTF-8 invalid di JSON.
- Wallet: coinbase bisa dibelanjakan di blok sama (beda konsensus node),
  sinkronisasi menerima fork tanpa cek total work/reorg, angka float node
  dipotong diam-diam, private key bisa tertulis polos bila PIN belum ada.
- Explorer: XSS lewat field numerik dari node jahat.
Tes sesudah perbaikan: Python 30 hijau, C++ 15/15, vektor BIP39 lolos,
serangan API langsung (duplicate key, NaN, smuggling, blok tx rusak)
semuanya ditolak dan node tetap hidup.

## Audit melawan Bitcoin (2026-12-24 malam)
Sudah seperti Bitcoin: PoW SHA256d, fork choice total work, MTP 11 blok,
retarget terkunci, low-S RFC6979, txid unik, batas blok 100 tx +
256 KB, mempool terbatas + kedaluwarsa 72 jam, P2P handshake
version/verack bermagic, ban peer nakal (magic/pesan asing/sig rusak/
PoW rusak), batas koneksi+rate per IP, sinkron per-batch 200 blok,
orphan block pool, addr gossip dengan cap 256 peer + maks 8 per /24,
dedup relay, wallet BIP39/BIP32, coinbase maturity 100 blok
(reward blok N baru bisa dibelanjakan di blok N+100, ditegakkan di
validasi rantai + mempool Python dan C++; saldo API membedakan
matang/belum matang).
Belum seperti Bitcoin dan sengaja ditunda: model akun (bukan UTXO),
tanpa fee/RBF/package relay,
difficulty nol-hex kasar (langkah 16x, bukan target 256-bit),
headers-first/compact blocks/inv-getdata penuh belum ada,
satu alamat wallet dipakai ulang (privasi), tanpa multisig/PSBT/
watch-only/hardware wallet/Android Keystore, ECDSA Python/Java buatan
sendiri (bukan libsecp256k1), tanpa Schnorr/Taproot/script/CoinJoin,
checkpoint/assumevalid belum ada, validasi rantai penuh O(n) tiap
sinkron. Risiko terbesar tetap desentralisasi: satu node/penambang =
51% dan eclipse tidak bisa ditutup code.
