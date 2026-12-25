#!/data/data/com.termux/files/usr/bin/bash
# Miner ChineseTahil untuk Termux (HP Android).
# Pakai: bash install-miner.sh ALAMAT_CT_KAMU
# Script ini hanya memakai alamat publik CT. Frasa pemulihan dan
# kunci privat tidak diminta, tidak disimpan, dan tidak dikirim ke mana pun.
set -eu

ADDR="${1:-}"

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

echo "Memasang alat yang dibutuhkan..."
mkdir -p /data/data/com.termux/cache/apt/archives/partial "$PREFIX/var/cache/apt/archives/partial" "$PREFIX/tmp" 2>/dev/null || true
pkg update -y
pkg install -y git clang openssl curl

REPO_DIR="$HOME/ChineseTahil-Core"

if [ -d "$REPO_DIR/.git" ]; then
  echo "Memperbarui kode ChineseTahil..."
  git -C "$REPO_DIR" pull --ff-only
else
  echo "Mengunduh kode ChineseTahil..."
  git clone https://github.com/ZQX4U/ChineseTahil-Core.git "$REPO_DIR"
fi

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
  fi
  if command -v termux-wake-unlock >/dev/null 2>&1; then
    termux-wake-unlock || true
  fi
}
trap cleanup EXIT INT TERM

echo "Menjalankan node dan menyinkronkan rantai dari node.zqx4u.biz.id:8334..."
./chinesetahild node --peer node.zqx4u.biz.id:8334 > node.log 2>&1 &
NODE_PID=$!

echo "Menunggu sinkronisasi rantai..."
for i in $(seq 1 60); do
  if ! kill -0 "$NODE_PID" 2>/dev/null; then
    echo "Node gagal jalan. Isi node.log:"
    cat node.log
    exit 1
  fi
  H=$(curl -s http://127.0.0.1:8333/chain | grep -o '"height":[0-9]*' | head -1 | cut -d: -f2)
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
