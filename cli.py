#!/usr/bin/env python3
# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

"""CLI ChineseTahil: wallet, mine, send, balance, explorer, node."""
import argparse, json, os, sys
from decimal import Decimal, InvalidOperation
from chinesetahil import Chain, Node, Wallet, make_tx, valid_address, UNIT
def fmt(li): return f"{li / UNIT:.3f}".rstrip("0").rstrip(".")

BASE = os.path.dirname(os.path.abspath(__file__))
DATA = os.environ.get("CT_DATA_DIR") or os.path.join(BASE, "data")
CHAIN_FILE = os.path.join(DATA, "chain.json")
WALLET_FILE = os.path.join(DATA, "wallet.json")

def load_wallet(create=True):
    """Muat wallet; buat baru hanya bila create. File kunci privat dibuat
    atomik dengan izin 600 sejak byte pertama (O_EXCL), bukan tulis dulu
    baru chmod. Perintah baca tidak memanggil ini sama sekali."""
    os.makedirs(DATA, exist_ok=True)
    if os.path.exists(WALLET_FILE):
        try:
            os.chmod(WALLET_FILE, 0o600)
        except OSError:
            pass
        with open(WALLET_FILE) as f:
            return Wallet.from_hex(json.load(f)["priv"])
    if not create:
        return None
    w = Wallet()
    fd = os.open(WALLET_FILE, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w") as f:
        json.dump({"priv": w.priv_hex, "address": w.address}, f)
    print("Wallet baru telah dibuat. Kunci privat tersimpan di data/wallet.json dan tidak boleh dibagikan.")
    return w

def parse_amount(text):
    """Jumlah CT -> li integer persis. Tolak nan/inf/negatif/nol dan
    pecahan di bawah 1 li (0,0001 CT) tanpa traceback."""
    try:
        value = Decimal(text)
    except InvalidOperation:
        raise ValueError("jumlah bukan angka")
    if not value.is_finite() or value <= 0:
        raise ValueError("jumlah harus positif")
    li = value * UNIT
    if li != li.to_integral_value():
        raise ValueError("jumlah terkecil 0.001 CT (1 li)")
    return int(li)

def main():
    p = argparse.ArgumentParser(description="ChineseTahil Core")
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("wallet")
    sub.add_parser("mine")
    s = sub.add_parser("send"); s.add_argument("to"); s.add_argument("amount")
    b = sub.add_parser("balance"); b.add_argument("address", nargs="?")
    sub.add_parser("explorer")
    sub.add_parser("validate")
    n = sub.add_parser("node"); n.add_argument("--port", type=int, default=8334)
    n.add_argument("--peer", help="host:port peer untuk sinkronisasi awal")
    args = p.parse_args()
    os.makedirs(DATA, exist_ok=True)
    chain = Chain(CHAIN_FILE)
    # wallet hanya dimuat/dibuat untuk perintah yang memang membutuhkannya
    wallet = load_wallet() if args.cmd in ("wallet", "mine", "send") \
        or (args.cmd == "balance" and not args.address) else None
    if args.cmd == "wallet":
        print("Alamat:", wallet.address)
        print("Saldo:", fmt(chain.balance(wallet.address)), "CT")
    elif args.cmd == "mine":
        try:
            block = chain.mine(wallet.address)
        except ValueError as e:
            print(f"Mining gagal: {e}", file=sys.stderr); return 1
        print(f"Blok #{block['index']} ditemukan: {block['hash']}")
        print(f"Imbalan {fmt(block['txs'][0]['amount'])} CT untuk", wallet.address)
    elif args.cmd == "send":
        if not valid_address(args.to):
            print("Alamat tujuan tidak valid.", file=sys.stderr); return 1
        try:
            amount_li = parse_amount(args.amount)
        except ValueError as e:
            print(f"Jumlah tidak valid: {e}", file=sys.stderr); return 1
        tx = make_tx(wallet, args.to, amount_li, chain.next_nonce(wallet.address))
        if not chain.add_tx(tx):
            print("Transaksi ditolak: saldo matang tidak mencukupi (coinbase matang setelah 100 blok), alamat tidak valid, atau nonce tidak sesuai.")
            return 1
        try:
            block = chain.mine(wallet.address)
        except ValueError as e:
            print(f"Pengiriman gagal disimpan: {e}", file=sys.stderr); return 1
        print(f"Telah terkirim {fmt(amount_li)} CT ke {args.to}, terkonfirmasi di blok #{block['index']}")
    elif args.cmd == "balance":
        addr = args.address or wallet.address
        if not valid_address(addr):
            print("Alamat tidak valid.", file=sys.stderr); return 1
        d = chain.balance_detail(addr)
        print(addr, "=", fmt(d["balance"]), "CT (matang", fmt(d["spendable"]),
              "CT, belum matang", fmt(d["immature"]), "CT)")
    elif args.cmd == "explorer":
        for b in chain.blocks:
            print(f"#{b['index']} {b['hash'][:16]}... prev {b['prev_hash'][:16]}... tx {len(b['txs'])} nonce {b['nonce']}")
        print("Total blok:", len(chain.blocks), "| Valid:", chain.validate(chain.blocks))
    elif args.cmd == "validate":
        print("Rantai valid:", chain.validate(chain.blocks))
    elif args.cmd == "node":
        node = Node(chain, args.port)
        if args.peer:
            host, _, port = args.peer.rpartition(":")
            if not host or not port.isdigit() or not node._add_peer(host, int(port)):
                print("Peer tidak valid, format host:port.", file=sys.stderr); return 1
            print("Sinkronisasi dari peer:", node.sync_from(host, int(port)))
        node.serve()
    return 0

if __name__ == "__main__":
    sys.exit(main())
