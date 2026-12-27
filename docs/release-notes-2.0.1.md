# Catatan Rilis ChineseTahil Core 2.0.1

Rilis pemeliharaan ini menerapkan perbaikan dari tinjauan keamanan
eksternal atas kode sumber. Aturan ekonomi tidak berubah: suplai
maksimum 1.000.000 CT, imbalan awal 50 CT per blok, pengurangan
imbalan setiap 10.000 blok, kematangan coinbase 100 blok, dan fee
minimum 1 li (0,001 CT).

## Perubahan

- Node: respons `GET /chain` memakai snapshot dan cache serialisasi di
  luar mutex utama; endpoint ringkasan `GET /summary` ditambahkan untuk
  situs dan penjelajah blok.
- Node: beban `GET /balance`, `POST /tx`, dan `POST /block` tidak lagi
  menahan mutex selama pemrosesan; respons `get_chain` antar-node
  dibatasi ukuran dan lajunya.
- Node: asal CORS `null` tidak lagi diberi izin CORS.
- CTWallet Android dan iPhone: timestamp blok harus lebih besar dari
  median-time-past dan ukuran blok kanonik dibatasi 256 KB, sama
  seperti node.
- CTWallet Desktop: versi Electron diperbarui dan akses jaringan ke
  node resmi melalui jembatan IPC terbatas.
- Dokumentasi kesulitan disamakan dengan kode yang berjalan.
- `install-miner.sh` memeriksa commit yang dipin sebelum kompilasi.
- Vault CTWallet iPhone diperbarui secara atomik.

## Tanda tangan CTWallet Android

APK rilis ditandatangani kunci rilis pemilik proyek. Sidik jari
sertifikat SHA-256:

`A0:B8:42:2C:5C:33:63:F0:7E:BC:79:CF:DF:91:CA:33:57:0A:29:6F:54:C9:E6:19:36:6C:CC:79:3A:AB:5B:A5`

Pengguna versi lama yang bertanda tangan kunci debug harus mencadangkan
frasa pemulihan, menghapus aplikasi lama, memasang versi ini, lalu
memulihkan dompet dari frasa pemulihan. Alamat dan koin tidak berubah.

## Batasan yang masih berlaku

CT belum memiliki harga pasar, likuiditas, atau pencatatan bursa.
Jaringan masih kecil; risiko serangan mayoritas dan eclipse tetap ada
selama jumlah node dan penambang independen sedikit. Audit manusia
independen belum selesai. Jangan menyimpan nilai besar dan jangan
membagikan frasa pemulihan, kunci privat, atau kata sandi kepada siapa
pun.
