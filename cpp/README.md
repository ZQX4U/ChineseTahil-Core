# ChineseTahil Core (C++)

> ChineseTahil dibuat pada tahun 2026 dan dibangun ulang menjadi ChineseTahil Core pada 24 Desember 2026. Hak cipta (c) 2026 The ChineseTahil developers. Lisensi MIT, lihat file `LICENSE`.

Blockchain Proof of Work yang ditulis C++, keluarga yang sama dengan
Bitcoin Core, dengan aturan konsensusnya sendiri. Satu binary
`chinesetahild` berisi node P2P, API HTTP, penambang, dan wallet CLI.
SHA256 ditulis sendiri di `src/sha256.h`, secp256k1 lewat OpenSSL,
tanpa dependensi lain.

## Aturan konsensus

- Suplai mentok **1.000.000 CT**, tidak akan pernah lebih.
- Reward awal **50 CT/blok**, halving tiap **10.000 blok**, coinbase maturity **100 blok** (reward blok N baru bisa dibelanjakan di blok N+100)
  (50, 25, 12,5, 6,25, ... CT).
- Satuan kecil ala tael kuno: **1 CT = 10 mace = 100 candareen = 1.000 li**.
  Semua jumlah internal dalam li.
- Alamat berawalan **CT** + Base58Check (20 byte pertama SHA256 public
  key + checksum 4 byte), kunci ECDSA secp256k1.
- Proof of Work SHA256 ganda, kesulitan awal 4 nol hex, menyesuaikan
  otomatis tiap 10 blok menuju **60 detik/blok**, dibatasi 3-8 nol hex.
- Transaksi bertanda tangan ECDSA nonce deterministik **RFC6979**,
  wajib **low-S** (anti-malleability), nonce anti-replay/double-spend,
  model akun (bukan UTXO).
- Fork choice berdasarkan total work tertinggi; reorg lebih dalam dari
  100 blok ditolak. Maksimal 100 transaksi/blok, mempool 1.000,
  pesan node maksimal 10 MB, peer maksimal 32, timeout 10 detik.
- Genesis tetap: hash
  `00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18`,
  nonce 31900, timestamp 1735689600. Identik dengan implementasi
  Python di `../chinesetahil/`, jadi node C++ dan Python saling
  kompatibel dan ZQWallet Android tetap bisa tersambung.

## Build

Butuh g++ dan OpenSSL (`libssl-dev`).

    make

## Pakai

    ./chinesetahild genesis
    ./chinesetahild wallet
    ./chinesetahild mine [alamat] [jumlah blok]
    ./chinesetahild miner [alamat]              # penambang terus-menerus, ambil mempool
    ./chinesetahild send <privhex> <tujuan> <CT> # transaksi bertanda tangan ke mempool
    ./chinesetahild balance <alamat>
    ./chinesetahild explorer

Rantai tersimpan di `data/chain.txt`, mempool di `data/mempool.txt`.

## Node P2P + API HTTP

Satu perintah, satu port, dua protokol: koneksi yang diawali
`GET`/`POST` dilayani sebagai HTTP, sisanya protokol P2P JSON per baris
yang sama dengan node Python (`get_chain`, `chain`, `tx`, `block`).

    ./chinesetahild node --port 8333
    ./chinesetahild node --port 8333 --peer 203.0.113.10:8333   # sinkron awal dari peer
    ./chinesetahild api --port 8333                              # alias yang sama

Di VPS, buka hanya port 8333 di firewall dan jangan jalankan sebagai
root. Node mendengarkan 0.0.0.0 secara sengaja agar peer dan wallet
bisa menyambung.

### API HTTP (format sama dengan api.py, untuk ZQWallet)

    GET  /                    -> {"service": "ChineseTahil", "height": N}
    GET  /chain               -> {"blocks": [...], "height": N}
    GET  /balance/<alamat>    -> {"balance": <li>}
    POST /tx     (JSON tx)    -> {"ok": true/false}
    POST /block  (JSON blok)  -> {"ok": true/false, "height": N}

## Tes

    ./tests/run_tests.sh

Menguji build, genesis tetap, mining singkat, kirim + mempool +
konfirmasi, validasi menolak blok rusak, reward digelembungkan, dan
tanda tangan palsu, API HTTP, serta sinkronisasi dua node lokal.

## Batas jujur

Ini blockchain belajar/jaringan kecil yang aturannya nyata dan teruji,
bukan uang sungguhan: belum ada audit manusia luar, belum ada fee,
transport antar-node belum terenkripsi, dan keamanan 51% bergantung
pada seberapa tersebar penambangnya. Selama penambang masih sedikit,
jangan pakai untuk uang besar. CT tidak punya nilai pasar atau
likuiditas sampai ada jaringan dan pengguna nyata yang memakainya.
