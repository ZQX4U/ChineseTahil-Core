# Dependensi pihak ketiga: ZXing Core

`core.jar` adalah pustaka ZXing Core untuk pemindaian dan pembuatan
kode QR, dipakai oleh `wallet/build.sh` saat mengompilasi CTWallet
Android. Berkas ini dibundel di repositori agar build dapat dilakukan
dari salinan bersih tanpa mengunduh dependensi secara terpisah.

- Nama: ZXing Core (`com.google.zxing:core`)
- Versi: 3.5.3, sesuai `Bundle-Version` pada `META-INF/MANIFEST.MF`
  dan `META-INF/maven/com.google.zxing/core/pom.properties` di dalam jar
- Lisensi: Apache License 2.0
  (https://www.apache.org/licenses/LICENSE-2.0.txt), sesuai
  `Bundle-License` pada manifest jar
- Sumber: https://github.com/zxing/zxing (folder `core`)
- Ukuran: 607650 byte
- SHA-256:
  `8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82`

ZXing adalah karya para pengembang ZXing (ZXing Authors) dan bukan
bagian dari kode ChineseTahil; lisensi MIT proyek ini tidak mengubah
lisensi Apache-2.0 atas berkas tersebut. Apabila jar diperbarui,
perbarui versi, ukuran, dan SHA-256 di atas pada perubahan yang sama.
