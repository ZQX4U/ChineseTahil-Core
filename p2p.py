#!/usr/bin/env python3
# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.

"""Entrypoint node P2P ChineseTahil (service systemd terpisah).

Port: P2P 8334 antar-node (gaya Bitcoin), API HTTP wallet/explorer tetap
8333 di localhost belakang Caddy HTTPS. Keduanya berbagi data/chain.json
yang sama dengan aman lewat flock + reload bila file berubah.

Contoh: python3 p2p.py --port 8334 --peer 203.0.113.7:8334
"""
import argparse, os, time
from chinesetahil import Chain, Node, P2P_PORT

BASE = os.path.dirname(os.path.abspath(__file__))

def main():
    ap = argparse.ArgumentParser(description="Node P2P ChineseTahil")
    ap.add_argument("--port", type=int, default=P2P_PORT)
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--data-dir", default=os.path.join(BASE, "data"))
    ap.add_argument("--peer", action="append", default=[],
                    help="host:port peer awal, boleh diulang")
    args = ap.parse_args()
    os.makedirs(args.data_dir, exist_ok=True)
    chain = Chain(os.path.join(args.data_dir, "chain.json"))
    node = Node(chain, args.port, host=args.host)
    for peer in args.peer:
        host, _, port = peer.rpartition(":")
        if host and port.isdigit() and node._add_peer(host, int(port)):
            try:
                print("Sinkron dari peer", peer, ":", node.sync_from(host, int(port)), flush=True)
            except Exception as e:
                print("Sinkron dari peer", peer, "gagal:", e, flush=True)
    # sinkron berkala dari peer dikenal (peer baru dari handshake ikut)
    def periodic():
        cycle = 0
        while True:
            time.sleep(60)
            chain.reload_if_changed()
            # bergilir maks 8 peer/siklus: sinkron ke 256 peer tiap menit
            # adalah beban sendiri + amplifikasi ke jaringan
            peers = sorted(node.peers)
            if peers:
                start = (cycle * 8) % len(peers)
                batch = (peers[start:] + peers[:start])[:8]
                for host, port in batch:
                    try: node.sync_from(host, port)
                    except Exception: pass
            cycle += 1
    import threading
    threading.Thread(target=periodic, daemon=True).start()
    node.serve()

if __name__ == "__main__":
    main()
