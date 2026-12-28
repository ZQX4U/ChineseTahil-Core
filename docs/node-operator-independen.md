# Menjalankan Node ChineseTahil sebagai Operator Independen

Jaringan ChineseTahil (CT) saat ini masih bertumpu pada infrastruktur
utama proyek. **Seed node independen dari operator lain belum ada.**
Dokumen ini adalah panduan bagi operator yang ingin menjalankan node
penuh sendiri dan, bila bersedia, mendaftarkannya sebagai seed publik
agar jaringan tidak bergantung pada satu titik kegagalan.

Menjalankan node tidak memberi imbalan dan tidak menjanjikan
keuntungan. CT belum memiliki harga pasar.

## Syarat

- Mesin Linux milik Anda sendiri atau server yang Anda sewa, dengan
  kompiler C++17, OpenSSL, dan `make`.
- Satu port TCP publik yang dapat dibuka: **8334** (antar-node).
- Jangan menjalankan node sebagai root. Buat pengguna khusus.
- Perangkat lunak versi **1.0.1 atau lebih baru**. Versi lama dapat
  terpisah dari jaringan utama sesudah blok 10001 karena aturan cap
  waktu anti-time-warp.

## Satu perintah menjalankan node

Dari kode sumber di repositori ini:

```bash
git clone https://github.com/ZQX4U/ChineseTahil-Core.git
cd ChineseTahil-Core/cpp && make && cd ..
mkdir -p ~/ct-node && cd ~/ct-node
/path/ke/ChineseTahil-Core/cpp/chinesetahild node \
  --port 8334 --api-port 8333 --peer node.zqx4u.biz.id:8334
```

Node mengunduh dan memvalidasi seluruh rantai sendiri dari peer awal,
termasuk proof-of-work dan tanda tangan setiap transaksi, sebelum
menerima blok baru. Berkas data tersimpan di direktori kerja saat ini
(`data/`). Hentikan dengan Ctrl+C; jalankan lagi dari direktori yang
sama untuk melanjutkan dari rantai yang sudah tersimpan. Berkas rantai
yang korup ditolak dan dipertahankan, tidak pernah di-reset diam-diam.

Periksa sinkronisasi dari mesin yang sama:

```bash
curl -s http://127.0.0.1:8333/summary
curl -s http://127.0.0.1:8333/fee
```

Tinggi dan hash tip pada `/summary` harus sama dengan node publik
resmi sesudah sinkronisasi selesai. Genesis wajib
`00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18`;
node dengan genesis berbeda bukan jaringan ChineseTahil.

## Aturan port dan keamanan operator

- Buka **8334** untuk antar-node. Itulah satu-satunya port yang perlu
  publik agar node lain dapat terhubung ke Anda.
- Port API **8333 hanya mendengarkan 127.0.0.1** dan tidak boleh
  diteruskan langsung ke publik. Bila Anda menerbitkan API, letakkan
  di belakang reverse proxy HTTPS Anda sendiri, atur nama host Anda
  lewat `CT_ALLOWED_HOSTS`, dan pahami batas laju API pada
  `docs/rpc-api-pool-integrasi.md`.
- `CT_TRUST_XFF=1` hanya boleh dinyalakan bila API berada di belakang
  reverse proxy tepercaya milik Anda yang menimpa header
  `X-Forwarded-For` klien dengan IP klien asli. Tanpa proxy seperti
  itu, jangan nyalakan.
- Node tidak membutuhkan kunci privat, frasa pemulihan, atau dompet
  untuk melayani jaringan. Jangan simpan rahasia dompet di mesin node
  publik.
- Perbarui perangkat lunak sebelum batas aktivasi aturan konsensus
  yang diumumkan. Pengumuman wajib update diterbitkan di GitHub
  Discussions, Discord, dan Telegram resmi.

## Mendaftarkan seed independen

Seed adalah node publik stabil yang alamatnya dicantumkan agar node
baru dapat menemukan jaringan. Saat ini satu-satunya seed resmi
adalah `node.zqx4u.biz.id:8334`. Belum ada seed independen; daftar di
bawah ini adalah tata cara pendaftarannya, bukan daftar yang sudah
terisi.

Syarat yang diminta dari calon seed:

1. Node penuh versi terbaru, tersinkronisasi, genesis cocok, dan
   port 8334 dapat dihubungi dari internet publik (bukan hanya dari
   jaringan lokal Anda).
2. Nama host atau IP publik yang stabil. Nama host lebih dianjurkan
   agar alamat dapat berpindah mesin tanpa mengubah daftar seed.
3. Kesediaan menjaga node tetap hidup dan memperbaruinya sebelum
   batas aktivasi aturan konsensus. Seed yang mati lama atau
   tertinggal versi akan dikeluarkan dari daftar.
4. Tidak ada imbalan, pembayaran, atau janji apa pun dari proyek
   untuk menjalankan seed.

Cara mendaftar: buka diskusi baru di
https://github.com/ZQX4U/ChineseTahil-Core/discussions dengan judul
"Pendaftaran seed node independen" dan isi:

- nama host/IP dan port (misalnya `seed.contoh.org:8334`),
- versi perangkat lunak node,
- tinggi blok dan hash tip saat pendaftaran,
- negara/wilayah server secara umum (tanpa alamat pribadi),
- kontak publik operator (nama pengguna GitHub/Discord/Telegram).

Jangan pernah menyertakan kunci privat, frasa pemulihan, kata sandi,
atau alamat dompet yang tidak perlu. Operator proyek akan memeriksa
seed dari jaringan luar (handshake antar-node, genesis, tinggi)
sebelum mencantumkannya di dokumentasi dan, pada rilis berikutnya, di
daftar seed bawaan. Pencantuman dapat dicabut bila seed tidak lagi
memenuhi syarat.

## Menambang dari node sendiri (opsional)

Operator node dapat menambang ke alamat CT-nya sendiri dengan miner
bawaan dari direktori data node yang tersinkronisasi. Imbalan coinbase
matang sesudah 100 blok. Penambangan hanya boleh pada perangkat atau
server milik Anda sendiri atau dengan izin tertulis pemilik layanan.
Gateway pool non-kustodian untuk penambang lain dijelaskan di
`docs/pool-mining.md`; menjalankannya berarti membuka port 8335 dan
memikul kewajiban menjaga template tetap segar.
