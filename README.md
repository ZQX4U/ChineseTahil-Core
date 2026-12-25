# ChineseTahil Core

- Situs resmi: https://zqx4u.biz.id
- Seed node: `node.zqx4u.biz.id:8334`
- English: [README.en.md](README.en.md)

ChineseTahil Core adalah implementasi referensi jaringan ChineseTahil (CT),
dikembangkan oleh ZQ. ChineseTahil dibuat pada tahun 2026 dan dibangun ulang
menjadi ChineseTahil Core pada 24 Desember 2026. Hak cipta (c) 2026 ZQ dan
para pengembang ChineseTahil. Lisensi MIT; lihat berkas `LICENSE`.

Implementasi ini ditulis dalam Python murni tanpa dependensi eksternal dan
berisi node, penambang, antarmuka baris perintah, API HTTP, penjelajah blok,
serta protokol antar-node (peer-to-peer).

## Ringkasan protokol

- Mekanisme konsensus Proof of Work dengan fungsi hash SHA-256 ganda.
- Setiap blok terhubung ke blok sebelumnya melalui hash dan memuat Merkle
  root atas transaksi di dalamnya.
- Suplai maksimum 1.000.000 CT. Jadwal emisi menghasilkan total 999.940 CT.
- Imbalan blok awal 50 CT, berkurang separuh (halving) setiap 10.000 blok.
- Imbalan coinbase blok N baru dapat digunakan pada blok N+100 atau
  sesudahnya (coinbase maturity 100 blok).
- Satuan terkecil: 1 CT = 10 mace = 100 candareen = 1.000 li. Seluruh jumlah
  internal dinyatakan dalam li sebagai bilangan bulat.
- Alamat diawali `CT` dan menggunakan pengodean Base58Check atas hash kunci
  publik terkompresi beserta checksum.
- Kunci menggunakan kurva eliptik secp256k1. Transaksi ditandatangani dengan
  ECDSA, nonce deterministik RFC 6979, dan tanda tangan low-S.
- Nonce pengirim yang berurutan mencegah pemutaran ulang transaksi dan
  pengeluaran ganda. Model saldo yang digunakan adalah model akun.
- Mempool, validasi rantai secara menyeluruh, dan penyimpanan persisten.
- Node antar-node melakukan sinkronisasi berdasarkan total kerja (total work)
  terbesar yang sah serta meneruskan transaksi dan blok yang valid.

Spesifikasi konsensus yang mengikat seluruh implementasi tercantum dalam
`docs/consensus-spec.md`, dengan nilai uji dalam
`tests/golden_vectors.json`.

## Penggunaan

    python3 cli.py wallet
    python3 cli.py mine
    python3 cli.py send <alamat> <jumlah>
    python3 cli.py balance
    python3 cli.py explorer
    python3 cli.py validate
    python3 p2p.py --port 8334 --peer <host:8334>
    python3 api.py

Rantai disimpan dalam `data/chain.json`. Kunci privat antarmuka baris
perintah disimpan dalam `data/wallet.json` dengan izin berkas 600 dan tidak
boleh dibagikan.

## Pengujian

    python3 -m unittest discover -s tests
    python3 tests/aggressive_security_test.py
    python3 tests/api_flood_test.py
    python3 tests/shadow_node_test.py

Pengujian manual terakhir memeriksa paritas implementasi Python dan C++
pada rantai uji lokal setinggi 501 blok. Seluruh pengujian berjalan pada
data sementara atau rantai uji lokal, bukan jaringan yang sedang berjalan.

## Port jaringan

- **8334 — antar-node.** Protokol peer-to-peer dengan jabat tangan
  `version`/`verack`, magic jaringan `CTAHIL`, pertukaran blok dan transaksi
  mempool, sinkronisasi berdasarkan total kerja terbesar, pembatasan laju
  pesan, batas koneksi per alamat IP, dan pemblokiran sementara bagi peer
  yang berulang kali mengirim data tidak valid.
- **8333 — API HTTP.** Layanan untuk CTWallet dan penjelajah blok. API hanya
  terikat pada `127.0.0.1` dan diterbitkan melalui HTTPS oleh reverse proxy.

Kedua layanan berbagi berkas rantai yang sama dengan penguncian antar-proses,
penulisan atomik, dan pemuatan ulang apabila berkas berubah.

## Batasan dan risiko

ChineseTahil merupakan jaringan berskala kecil dengan aturan konsensus yang
nyata dan teruji. Jaringan ini belum melalui audit keamanan oleh pihak
independen, belum memiliki biaya transaksi, dan CT belum memiliki nilai
pasar maupun likuiditas. Keamanan jaringan bergantung pada distribusi node
dan penambang; selama jumlahnya masih sedikit, jaringan ini tidak layak
digunakan untuk menyimpan nilai yang besar. Penambangan tidak boleh
dilakukan pada layanan pihak lain tanpa izin pemilik layanan tersebut.
