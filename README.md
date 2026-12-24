# ChineseTahil Core

> ChineseTahil dibuat pada tahun 2026 dan dibangun ulang menjadi ChineseTahil Core pada 24 Desember 2026. Hak cipta (c) 2026 The ChineseTahil developers. Lisensi MIT, lihat file `LICENSE`.

Blockchain edukasi yang berfungsi penuh, ditulis Python murni tanpa dependensi.
Dibangun ulang dari prototipe ChineseTahil lama supaya benar-benar bekerja
seperti blockchain sungguhan dalam skala belajar.

## Yang nyata di dalamnya
- Blok terhubung lewat hash blok sebelumnya, isi blok dikunci Merkle root
- Proof-of-work SHA256, reward awal 50 CT per blok, halving tiap 10.000 blok, coinbase maturity 100 blok (reward blok N baru bisa dibelanjakan di blok N+100)
- Suplai mentok 1 juta CT; 1 CT = 10 mace = 100 candareen = 1000 li
- Wallet ECDSA secp256k1 asli: private key, public key, alamat Base58Check
- Transaksi bertanda tangan digital, nonce anti-replay dan anti-double-spend
- Mempool, validasi rantai penuh, saldo berkurang saat mengirim
- Penyimpanan persisten di data/chain.json, private key di data/wallet.json (izin 600)
- Node P2P TCP: sinkronisasi rantai terpanjang yang valid, terima tx dan blok

## Cara pakai
    python3 cli.py wallet
    python3 cli.py mine
    python3 cli.py send <alamat> <jumlah>
    python3 cli.py balance
    python3 cli.py explorer
    python3 cli.py validate
    python3 p2p.py --port 8334 --peer <host:8334>   # node P2P antar-node
    python3 api.py                                   # API HTTP 127.0.0.1:8333

## Tes
    python3 -m unittest discover -s tests

## Batas jujur
Ini blockchain belajar: model akun (bukan UTXO seperti Bitcoin),
tanpa fee, dan koinnya tidak punya nilai pasar.
Jangan pakai untuk uang sungguhan dan jangan mining di layanan gratis orang lain.

## Port & keamanan node publik
Seperti Bitcoin, port dipisah:
- **8334 P2P** antar-node (`p2p.py`, service `chinesetahil-p2p.service`):
  handshake `version`/`verack` dengan network magic `CTAHIL` + versi protokol
  + tinggi blok, tukar blok dan tx mempool, sinkronisasi rantai work terberat,
  ban sementara peer nakal (3 strike = 600 detik), maks 4 koneksi/IP,
  32 peer, rate limit 60 pesan/menit/IP, timeout handshake 10 detik.
- **8333 API HTTP** wallet/explorer (`api.py`, service `chinesetahil.service`):
  bind `127.0.0.1` saja, publik lewat Caddy HTTPS `node.zqx4u.biz.id`.
Keduanya berbagi `data/chain.json` yang sama dengan aman: flock antar-proses,
tulis atomik, anti-timpa rantai lebih berat, dan reload bila file berubah
(mempool ikut tersimpan di `chain.json.mempool.json`).
Di VPS buka hanya 8334 (dan 80/443 untuk Caddy) di firewall, jangan
jalankan node sebagai root. Inti C++ sama: `node --port 8334 --api-port 8333`.
