#!/usr/bin/env python3
# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

"""CLI ChineseTahil: wallet, mine, send, balance, explorer, node."""
import argparse, json, os
from chinesetahil import Chain, Node, Wallet, make_tx, UNIT
def fmt(li): return f"{li / UNIT:.3f}".rstrip("0").rstrip(".")

DATA = os.path.join(os.path.dirname(os.path.abspath(__file__)), "data")
os.makedirs(DATA, exist_ok=True)
CHAIN_FILE = os.path.join(DATA, "chain.json")
WALLET_FILE = os.path.join(DATA, "wallet.json")

def load_wallet():
    if os.path.exists(WALLET_FILE):
        with open(WALLET_FILE) as f: return Wallet.from_hex(json.load(f)["priv"])
    w = Wallet()
    with open(WALLET_FILE, "w") as f: json.dump({"priv": w.priv_hex, "address": w.address}, f)
    os.chmod(WALLET_FILE, 0o600)
    print("Wallet baru telah dibuat. Kunci privat tersimpan di data/wallet.json dan tidak boleh dibagikan.")
    return w

def main():
    p = argparse.ArgumentParser(description="ChineseTahil Core")
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("wallet")
    sub.add_parser("mine")
    s = sub.add_parser("send"); s.add_argument("to"); s.add_argument("amount", type=float)
    b = sub.add_parser("balance"); b.add_argument("address", nargs="?")
    sub.add_parser("explorer")
    sub.add_parser("validate")
    n = sub.add_parser("node"); n.add_argument("--port", type=int, default=8334)
    n.add_argument("--peer", help="host:port peer untuk sinkronisasi awal")
    args = p.parse_args()
    chain = Chain(CHAIN_FILE)
    wallet = load_wallet()
    if args.cmd == "wallet":
        print("Alamat:", wallet.address)
        print("Saldo:", fmt(chain.balance(wallet.address)), "CT")
    elif args.cmd == "mine":
        block = chain.mine(wallet.address)
        print(f"Blok #{block['index']} ditemukan: {block['hash']}")
        print("Imbalan 50 CT untuk", wallet.address)
    elif args.cmd == "send":
        tx = make_tx(wallet, args.to, int(round(args.amount * UNIT)), chain.next_nonce(wallet.address))
        if not chain.add_tx(tx):
            print("Transaksi ditolak: saldo matang tidak mencukupi (coinbase matang setelah 100 blok), alamat tidak valid, atau nonce tidak sesuai.")
            return
        block = chain.mine(wallet.address)
        print(f"Telah terkirim {args.amount} CT ke {args.to}, terkonfirmasi di blok #{block['index']}")
    elif args.cmd == "balance":
        addr = args.address or wallet.address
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
            host, port = args.peer.rsplit(":", 1)
            node.peers.add((host, int(port)))
            print("Sinkronisasi dari peer:", node.sync_from(host, int(port)))
        node.serve()

if __name__ == "__main__":
    main()
