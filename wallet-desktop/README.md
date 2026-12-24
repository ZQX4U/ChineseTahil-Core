# ZQWallet Desktop

ChineseTahil dibuat pada tahun 2026 dan dibangun ulang menjadi ChineseTahil Core pada 24 Desember 2026. Hak cipta (c) 2026 The ChineseTahil developers. Lisensi MIT, lihat berkas `LICENSE`.

Dompet ChineseTahil versi komputer. Buka `index.html` di peramban komputer, atau sajikan folder ini dengan server lokal, misalnya `python3 -m http.server`.

- Kunci privat dibuat di perangkat pengguna dan disimpan terenkripsi kata sandi (PBKDF2-HMAC-SHA256 210.000 iterasi + AES-GCM) di penyimpanan lokal peramban. Kunci privat tidak dikirim ke server.
- Saldo, riwayat, dan alamat pantauan dihitung dari rantai asli node. Apabila node tidak dapat dihubungi, status ditampilkan apa adanya dan saldo tidak dikarang.
- Transaksi ditandatangani secara lokal (ECDSA secp256k1, RFC6979, low-S), lalu dikirim melalui API HTTPS node. Peramban tidak dapat membuka koneksi P2P TCP mentah seperti aplikasi Android; jalur pengiriman ini dinyatakan terus terang di tampilan.
- Fitur: saldo dapat digunakan dan belum matang (coinbase maturity 100 blok), kirim, terima, kontak alamat, alamat pantauan, riwayat, berita kripto Cointelegraph.
- Cadangkan kunci privat secara aman. Kehilangan kata sandi dan kunci privat berarti kehilangan akses dompet.
