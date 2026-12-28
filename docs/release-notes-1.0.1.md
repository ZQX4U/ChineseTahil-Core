# Catatan Rilis ChineseTahil Core dan CTWallet 1.0.1

Versi 1.0.1 adalah rilis pemeliharaan ChineseTahil Core dan CTWallet
untuk Android, Desktop, dan iPhone. Seluruh permukaan memakai nomor
versi yang sama, 1.0.1.

## Pembaruan wajib sebelum blok 10001

Mulai blok 10001 berlaku aturan cap waktu baru: blok awal periode
penyesuaian tingkat kesulitan (tinggi yang habis dibagi 10 ditambah
satu) wajib bertimestamp tidak lebih awal dari blok induknya, tanpa
kelonggaran. Aturan ini menutup manipulasi cap waktu (time-warp) yang
melompatkan cap waktu blok akhir periode ke batas masa depan lalu
memundurkan cap waktu blok awal periode berikutnya, sehingga tingkat
kesulitan dapat ditahan di batas bawah walaupun blok ditambang jauh
lebih cepat dari target.

Pembaruan node, penambang, server pool, dan dompet ke 1.0.1 wajib
dilakukan sebelum blok 10001. Perangkat lunak versi lama tidak menegakkan aturan ini, sehingga
dapat menerima rantai yang ditolak jaringan 1.0.1; node dan dompet
yang tidak diperbarui dapat terpisah dari rantai utama. Penambang dan template pool 1.0.1 menyesuaikan cap waktu
blok awal periode secara otomatis; penambang tidak perlu mengubah
pengaturan apa pun selain memperbarui perangkat lunak.

Blok genesis dan aturan ekonomi tidak berubah: suplai maksimum
1.000.000 CT, imbalan awal 50 CT per blok, pengurangan imbalan setiap
10.000 blok, kematangan coinbase 100 blok, dan fee minimum 1 li
(0,001 CT). Mode regtest dikecualikan dari aturan cap waktu baru.

## Isi rilis

- Node C++: validasi rantai menolak blok awal periode sesudah aktivasi
  yang bertimestamp lebih awal dari induknya; penambang dan template
  pool menyesuaikan cap waktu secara otomatis.
- CTWallet Android 1.0.1 (versionCode 70): validasi rantai menerapkan
  aturan cap waktu yang sama sebelum saldo ditampilkan.
- CTWallet Desktop 1.0.1: validasi rantai penuh menerapkan aturan cap
  waktu yang sama sebelum saldo dipercaya.
- CTWallet iPhone 1.0.1: kode sumber tersedia di repositori dan
  dibangun dengan Xcode di macOS; validasi rantai menerapkan aturan
  cap waktu yang sama.
- Dokumentasi konsensus, spesifikasi, dan keamanan diperbarui dengan
  aturan aktivasi blok 10001.
- `install-miner.sh` tetap memeriksa commit yang dipin sebelum
  kompilasi; pin tersebut diperbarui pada commit terpisah sesudah kode
  1.0.1 diterbitkan, sesuai pola rilis sebelumnya.

## Tanda tangan CTWallet Android

Aset 1.0.1 sudah dibangun secara lokal, tetapi rilis ini belum
diterbitkan. APK Android hasil build lokal masih belum ditandatangani
(unsigned) dan menunggu tanda tangan kunci rilis pemilik proyek;
berkas APK yang belum ditandatangani bukan rilis dan tidak untuk
dipasang. APK `CTWallet.apk` yang diterbitkan pada rilis ini wajib
ditandatangani kunci rilis pemilik proyek. Sidik jari sertifikat SHA-256 yang wajib
cocok pada APK rilis:

`A0:B8:42:2C:5C:33:63:F0:7E:BC:79:CF:DF:91:CA:33:57:0A:29:6F:54:C9:E6:19:36:6C:CC:79:3A:AB:5B:A5`

Jangan memasang APK dari sumber lain. Frasa pemulihan dan alamat yang
sudah ada tidak berubah oleh pembaruan ini.

## Batasan yang masih berlaku

CT belum memiliki harga pasar, likuiditas, atau pencatatan bursa, dan
tidak ada janji keuntungan, kenaikan harga, atau pencatatan di masa
mendatang. Jaringan masih kecil; risiko serangan mayoritas dan
eclipse tetap ada selama jumlah node dan penambang independen sedikit.
Audit manusia independen belum selesai, dan tidak ada klaim bahwa
sistem ini aman sepenuhnya. Paket desktop belum ditandatangani kode
dan belum diuji pada Windows dan macOS asli. Jangan menyimpan nilai
besar dan jangan membagikan frasa pemulihan, kunci privat, atau kata
sandi kepada siapa pun.
