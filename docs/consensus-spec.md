# Spesifikasi Konsensus ChineseTahil (CT)

Dokumen ini mengunci aturan yang harus sama persis di implementasi Python
(`chinesetahil.py`) dan C++ (`chinesetahil-cpp/src/main.cpp`). Nilai uji
persisnya ada di `tests/golden_vectors.json`; bila code dan dokumen ini
berbeda, itu bug yang harus diperbaiki sebelum migrasi node.

## Jaringan dan satuan

- Proof of Work SHA-256 ganda (SHA256d), model akun (bukan UTXO), tanpa fee.
- Magic jaringan `CTAHIL`, versi protokol 1.
- Port P2P antar-node 8334; API HTTP wallet/explorer 8333 (di belakang HTTPS).
- 1 CT = 10 mace = 100 candareen = 1.000 li. Semua jumlah internal dalam li
  (integer, bukan float).
- Suplai mentok 1.000.000 CT (1.000.000.000 li). Jadwal reward menghasilkan
  total 999.940 CT (999.940.000 li), di bawah batas keras.

## Reward dan maturity

- Reward awal 50 CT/blok (50.000 li), halving tiap 10.000 blok:
  50, 25, 12,5, 6,25, 3,125, 1,5625 CT, dan seterusnya (geser kanan integer).
- Reward blok tidak boleh melebihi sisa suplai.
- Coinbase maturity 100 blok: reward coinbase blok N baru bisa dibelanjakan
  di blok N+100 atau sesudahnya. Koin dari transaksi biasa langsung matang.
- Saldo bisa-dibelanjakan = total − coinbase belum matang − mempool keluar.

## Blok dan kesulitan

- Genesis tetap: timestamp 1735689600, nonce 31900, difficulty 4, hash
  `00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18`,
  coinbase ke alamat bakar `CTGENESISBURNADDRESS00000000000000`.
- Hash blok = SHA256d JSON kanonik (kunci terurut, tanpa spasi) dari
  `index, timestamp, prev_hash, merkle_root, nonce, difficulty`.
- Merkle root dari txid; lapisan ganjil menduplikat elemen terakhir;
  pasangan di-hash SHA256d.
- Target 60 detik/blok. Retarget tiap 10 blok: jendela 10 blok terakhir
  lebih cepat dari separuh target → difficulty +1; lebih lambat dari dua
  kali target → difficulty −1; dibatasi 3–8 nol hex. Difficulty yang
  dinyatakan blok wajib sama dengan hasil aturan ini.
- Maks 100 transaksi/blok, ukuran blok maks 256 KB.
- Timestamp wajib lebih besar dari median-time-past 11 blok dan tidak
  lebih dari 2 jam di masa depan.
- Fork choice: total work terbesar; reorg lebih dari 100 blok ditolak.

## Transaksi dan alamat

- Alamat: `CT` + Base58Check(20 byte pertama SHA256(pubkey terkompresi)
  + checksum 4 byte SHA256d). Representasi non-kanonik ditolak.
- Tanda tangan ECDSA secp256k1, nonce RFC6979, low-S wajib, pubkey wajib
  titik sah di kurva dan cocok dengan alamat pengirim.
- Digest tx = SHA256d JSON kanonik `sender, recipient, amount, nonce,
  pubkey`; txid sama dengan digest itu. Coinbase txid = SHA256d JSON
  kanonik seluruh tx coinbase (sig kosong, pubkey kosong, nonce = tinggi).
- Nonce pengirim berurutan mulai 0 (anti-replay/double-spend), txid unik
  global, jumlah integer positif, saldo matang pengirim wajib cukup.
- Skema JSON persis: field ekstra, tipe salah, float/bool sebagai angka,
  duplicate key, dan NaN/Infinity ditolak di semua implementasi.

## Mempool dan P2P (kebijakan, bukan konsensus)

- Mempool maks 1.000 tx, maks 25 per pengirim, kedaluwarsa 72 jam.
- Handshake `version` (magic, versi, tinggi, hash tip, port) dibalas
  `version` + `verack`; pesan `get_chain`/`chain`, `get_blocks` batch 200,
  `get_mempool`/`mempool`, `tx`, `block`, `get_peers`/`peers`, `ping`/`pong`.
- Peer nakal: 3 strike = ban 600 detik, maks 4 koneksi/IP, 32 peer,
  60 pesan/menit/IP, batas pesan 10 MB, orphan pool 64.

## Shadow node C++

Shadow node adalah node C++ yang jalan paralel, menyinkronkan rantai yang
sama dari node Python lewat P2P 8334, **tanpa mining**. Cutover hanya
boleh sesudah tinggi blok, hash tip, dan saldo alamat contoh cocok
100 persen dengan node Python, dibuktikan `tests/shadow_node_test.py`.
