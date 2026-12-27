#!/data/data/com.termux/files/usr/bin/bash
# Miner ChineseTahil untuk Termux (HP Android).
# Pakai: bash install-miner.sh ALAMAT_CT_KAMU
# Script ini hanya memakai alamat publik CT. Frasa pemulihan dan
# kunci privat tidak diminta, tidak disimpan, dan tidak dikirim ke mana pun.
set -eu

ADDR="${1:-}"
if [ "$#" -gt 1 ]; then
  echo "Terlalu banyak argumen. Pakai: bash install-miner.sh ALAMAT_CT_KAMU"
  exit 1
fi

if [ -z "$ADDR" ]; then
  echo "Alamat CT kosong. Contoh:"
  echo "bash install-miner.sh CTxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"
  exit 1
fi

case "$ADDR" in
  CT*) ;;
  *)
    echo "Alamat tidak valid: alamat ChineseTahil harus diawali CT."
    exit 1
    ;;
esac

case "$ADDR" in
  *[!123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz]*)
    echo "Alamat tidak valid: ada huruf di luar Base58, spasi, atau tanda lain."
    exit 1
    ;;
esac

# Alamat sah = "CT" + Base58Check 24 byte (umumnya 34-35 karakter).
# Cek panjang di sini supaya alamat kepotong tidak baru ditolak miner
# sesudah unduh dan bangun selesai; checksum tetap divalidasi miner.
if [ "${#ADDR}" -lt 30 ] || [ "${#ADDR}" -gt 40 ]; then
  echo "Alamat tidak valid: panjang alamat CT umumnya 34-35 karakter."
  exit 1
fi

echo "Memasang alat yang dibutuhkan..."
PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"
export TMPDIR="${TMPDIR:-$PREFIX/tmp}"
mkdir -p /data/data/com.termux/cache/apt/archives/partial "$PREFIX/var/cache/apt/archives/partial" "$TMPDIR" 2>/dev/null || true
pkg update -y
pkg install -y git clang openssl curl

REPO_DIR="$HOME/ChineseTahil-Core"
# Pin commit: script hanya membangun kode pada commit persis ini,
# bukan branch bergerak. Perbarui pin ini pada commit terpisah sesudah
# kode baru ter-push (script yang diunduh dari main menunjuk commit
# kode terakhir yang sudah terverifikasi).
PINNED_COMMIT="7409e561f2165ffd74009488ee93ab4cd36e8f81"

if [ -d "$REPO_DIR/.git" ]; then
  echo "Memperbarui kode ChineseTahil..."
  git -C "$REPO_DIR" fetch origin
else
  echo "Mengunduh kode ChineseTahil..."
  git clone https://github.com/ZQX4U/ChineseTahil-Core.git "$REPO_DIR"
fi
# Checkout terpisah (detached) pada commit terpin; perubahan lokal
# yang belum ter-commit membuat langkah ini gagal dengan aman.
git -C "$REPO_DIR" checkout --detach "$PINNED_COMMIT"
HEAD_NOW="$(git -C "$REPO_DIR" rev-parse HEAD)"
if [ "$HEAD_NOW" != "$PINNED_COMMIT" ]; then
  echo "Verifikasi commit gagal: HEAD $HEAD_NOW, diharapkan $PINNED_COMMIT"
  exit 1
fi
echo "Kode terverifikasi pada commit $PINNED_COMMIT"

cd "$REPO_DIR/cpp"

echo "Membangun chinesetahild..."
clang++ -O2 -std=c++17 -o chinesetahild src/main.cpp -lcrypto -pthread

mkdir -p data

# Jaga HP tetap bangun selama mining, bila perintahnya tersedia di Termux.
if command -v termux-wake-lock >/dev/null 2>&1; then
  termux-wake-lock || true
fi

cleanup() {
  if [ -n "${NODE_PID:-}" ]; then
    kill "$NODE_PID" 2>/dev/null || true
    wait "$NODE_PID" 2>/dev/null || true
    NODE_PID=""
  fi
  if command -v termux-wake-unlock >/dev/null 2>&1; then
    termux-wake-unlock || true
  fi
}
trap cleanup EXIT
trap 'cleanup; exit 130' INT
trap 'cleanup; exit 143' TERM

echo "Menjalankan node dan menyinkronkan rantai dari node.zqx4u.biz.id:8334..."
./chinesetahild node --peer node.zqx4u.biz.id:8334 > node.log 2>&1 &
NODE_PID=$!

echo "Menunggu sinkronisasi rantai..."
H=0
for i in $(seq 1 60); do
  if ! kill -0 "$NODE_PID" 2>/dev/null; then
    echo "Node gagal jalan. Isi node.log:"
    cat node.log
    exit 1
  fi
  # JSON node menulis "height": 684 (ada spasi sesudah titik dua),
  # jadi pola harus mengizinkan spasi atau hasilnya selalu kosong.
  # Ringkasan ringan; node lama tanpa /summary jatuh ke /chain.
  H=$(curl -s --max-time 10 http://127.0.0.1:8333/summary | grep -o '"height": *[0-9]*' | head -1 | grep -o '[0-9]*$' || true)
  if [ -z "${H:-}" ]; then
    H=$(curl -s --max-time 10 http://127.0.0.1:8333/chain | grep -o '"height": *[0-9]*' | head -1 | grep -o '[0-9]*$' || true)
  fi
  echo "Tinggi blok lokal: ${H:-0}"
  if [ "${H:-0}" -gt 0 ] 2>/dev/null; then break; fi
  sleep 5
done
if [ "${H:-0}" -eq 0 ] 2>/dev/null; then
  echo "Belum sinkron. Cek internet, lalu coba lagi. Isi node.log:"
  cat node.log
  exit 1
fi

echo "Node jalan. Mining ke alamat: $ADDR"
echo "HP akan panas dan baterai boros. Colok charger."
echo "Berhenti: tekan Ctrl+C."
./chinesetahild miner "$ADDR"
