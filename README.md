# ChineseTahil Core

Blockchain edukasi yang berfungsi penuh, ditulis Python murni tanpa dependensi.
Dibangun ulang dari prototipe ChineseTahil lama supaya benar-benar bekerja
seperti blockchain sungguhan dalam skala belajar.

## Yang nyata di dalamnya
- Blok terhubung lewat hash blok sebelumnya, isi blok dikunci Merkle root
- Proof-of-work SHA256, reward awal 50 CT per blok, halving tiap 10.000 blok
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
    python3 cli.py node --port 8333 --peer <host:port>

## Tes
    python3 -m unittest discover -s tests

## Batas jujur
Ini blockchain belajar: model akun (bukan UTXO seperti Bitcoin),
tanpa fee, dan koinnya tidak punya nilai pasar.
Jangan pakai untuk uang sungguhan dan jangan mining di layanan gratis orang lain.

## Keamanan node publik
Node mendengarkan 0.0.0.0:8333 secara sengaja agar peer bisa menyambung.
Di VPS, buka hanya port 8333 di firewall dan jangan jalankan node sebagai root.
