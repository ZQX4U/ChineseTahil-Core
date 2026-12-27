# Catatan Rilis CTWallet 1.0.0

CTWallet 1.0.0 adalah rilis dompet resmi pertama ChineseTahil untuk
Android, Desktop, dan iPhone. Seluruh dompet memakai nomor versi yang
sama, 1.0.0. Versi percobaan sebelumnya yang ditandatangani kunci
debug tidak lagi didukung dan tidak boleh dipasang.

Aturan ekonomi jaringan tidak berubah: suplai maksimum 1.000.000 CT,
imbalan awal 50 CT per blok, pengurangan imbalan setiap 10.000 blok,
kematangan coinbase 100 blok, dan fee minimum 1 li (0,001 CT).

## Isi rilis

- CTWallet Android 1.0.0: dompet terhubung langsung ke jaringan
  antar-node, sinkronisasi otomatis, verifikasi kata sandi sebelum
  mengirim, ganti akun, pemindaian QR, kontak alamat, alamat pantauan,
  dan tiga bahasa.
- CTWallet Desktop 1.0.0: ganti akun, sinkronisasi otomatis,
  verifikasi kata sandi sebelum mengirim, kunci otomatis, kode QR
  terima, dan validasi rantai penuh sebelum saldo dipercaya.
- CTWallet iPhone 1.0.0: kode sumber tersedia di repositori dan
  dibangun dengan Xcode di macOS.
- Node: endpoint ringkasan `GET /summary`, respons `GET /chain`
  memakai snapshot dan cache single-flight di luar mutex utama,
  `/balance` dan `/block` memakai indeks, header `Host` divalidasi,
  header `X-Forwarded-For` hanya dipercaya bila operator menetapkan
  `CT_TRUST_XFF=1` di belakang reverse proxy tepercaya yang menimpa
  XFF klien, beban API dan antar-node dibatasi, dan asal CORS `null`
  tidak diberi izin CORS.
- Gateway pool non-kustodian CTPOOL/1 selesai dan teruji secara
  lokal; belum diterbitkan ke jaringan publik pada rilis ini.
- `install-miner.sh` memeriksa commit yang dipin sebelum kompilasi.

## Tanda tangan CTWallet Android

APK `CTWallet.apk` pada rilis ini ditandatangani kunci rilis
pemilik proyek; berkas APK yang belum ditandatangani (unsigned)
bukan rilis dan tidak untuk dipasang. Script pembangunan tidak lagi
menandatangani dengan kunci debug secara bawaan: tanpa keystore
rilis dari lingkungan pemilik proyek, hasil pembangunan berhenti
sebagai APK unsigned berlabel jelas. Sidik jari sertifikat SHA-256
yang wajib cocok pada APK rilis:

`A0:B8:42:2C:5C:33:63:F0:7E:BC:79:CF:DF:91:CA:33:57:0A:29:6F:54:C9:E6:19:36:6C:CC:79:3A:AB:5B:A5`

Pengguna versi lama yang bertanda tangan kunci debug harus
mencadangkan frasa pemulihan, menghapus aplikasi lama, memasang versi
ini, lalu memulihkan dompet dari frasa pemulihan. Alamat dan koin
tidak berubah. Jangan memasang APK dari sumber lain.

## Batasan yang masih berlaku

CT belum memiliki harga pasar, likuiditas, atau pencatatan bursa.
Jaringan masih kecil; risiko serangan mayoritas dan eclipse tetap ada
selama jumlah node dan penambang independen sedikit. Audit manusia
independen belum selesai. Paket desktop belum ditandatangani kode
dan belum diuji pada Windows dan macOS asli. Jangan menyimpan nilai
besar dan jangan membagikan frasa pemulihan, kunci privat, atau kata
sandi kepada siapa pun.
