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
