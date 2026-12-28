# ChineseTahil Core

ChineseTahil Core is a standalone Proof of Work blockchain network (CT)
developed by ZQ. ChineseTahil was created in 2026 and rebuilt as
ChineseTahil Core on 24 December 2026. Copyright (c) 2026 ZQ and the
ChineseTahil developers. MIT license; see the `LICENSE` file.

Versi Bahasa Indonesia: [README.md](README.md)

## Network status

- The public network's main node runs the **pure C++ implementation**
  (`cpp/`, binary `chinesetahild`).
- Mining on the public network is live. The genesis block is fixed, and
  the block reward is paid to the miner who finds a valid block.
- Public seed node: `node.zqx4u.biz.id:8334` (peer-to-peer protocol).
- Block explorer: https://node.zqx4u.biz.id
- Website: https://zqx4u.biz.id
- Wallets: CTWallet for Android 1.0.1 (`wallet/`), CTWallet Desktop 1.0.1
  (`wallet-desktop/`), and CTWallet for iPhone 1.0.1 source
  (`wallet-ios/`, built with Xcode on macOS). The wallets do not mine;
  the miner is a separate program.
- The minimum transaction fee of 1 li is live on the public node;
  the node's `GET /fee` endpoint reports the currently recommended fee.

## Protocol summary

- Proof of Work consensus using double SHA-256 hashing.
- Each block links to the previous block by hash and contains a Merkle
  root over its transactions.
- Maximum supply 1,000,000 CT. The emission schedule produces a total of
  999,940 CT.
- Initial block reward 50 CT, halving every 10,000 blocks.
- The coinbase reward of block N becomes spendable at block N+100 or
  later (100-block coinbase maturity).
- Smallest unit: 1 CT = 10 mace = 100 candareen = 1,000 li. All internal
  amounts are integers denominated in li.
- Addresses start with `CT` and use Base58Check encoding of the
  compressed public key hash with a checksum.
- Keys use the secp256k1 elliptic curve. Transactions are signed with
  ECDSA, RFC 6979 deterministic nonces, and low-S signatures.
- Sequential sender nonces prevent transaction replay and double
  spending. Balances use an account model.
- Every regular transaction pays a fee of at least 1 li (0.001 CT) under
  the consensus rules. The sender pays amount + fee, the recipient
  receives the full amount, and the fee goes to the miner together with
  the block reward: a block's coinbase is the reward plus the block's
  total fees, maturing after 100 blocks in full. Fees recycle existing
  coins rather than issuing new ones, so the maximum supply remains
  1,000,000 CT. The recommended fee rises in tiers with mempool size
  (node anti-spam policy, not consensus): below 100 transactions 1 li,
  100–299 transactions 2 li, 300–599 transactions 5 li, and 600 or more
  transactions 10 li.
- Mempool, full chain validation, and persistent storage.
- Peer nodes synchronise by the greatest valid total work and relay
  valid transactions and blocks.
- Target block time is 60 seconds; difficulty retargets every 10 blocks
  and is bounded to 3–8 leading hexadecimal zeros.
- From block 10001, the first block of each difficulty retarget period
  (height divisible by 10, plus one) must carry a timestamp no earlier
  than its parent block, with no allowance. This rule closes the
  timestamp manipulation (time-warp) that pins difficulty at its
  floor. Updating nodes, miners, and wallets to 1.0.1 is mandatory
  before block 10001; older software does not enforce this rule, so
  it can accept a chain that the 1.0.1 network rejects and split away
  from the main chain.

The binding consensus specification is in `docs/consensus-spec.md`.

## Running a node

Building requires g++ and OpenSSL (`libssl-dev`).

    cd cpp
    make
    ./chinesetahild node --port 8334 --api-port 8333 --peer node.zqx4u.biz.id:8334

The node will synchronise the chain from the public seed node. On a
public server, only port 8334 needs to be open for the peer-to-peer
protocol. Port 8333 (HTTP API) binds to `127.0.0.1` only and is published
over HTTPS by a reverse proxy; it must not be opened directly to the
public, and the node must not run as root.

## Mining to your own address

Create an address with CTWallet (Android or Desktop) and back up your
recovery phrase somewhere safe. The recovery phrase and private key are
never sent to a server. Then run the separate miner with your own
address:

    cd cpp
    ./chinesetahild miner <your-CT-address>

The miner must connect to a synchronised node (your own node or the
public seed node). Block rewards and transaction fees are paid to the
miner's address and become spendable after 100 blocks. Mine only on
devices or servers you own, or with the written permission of the
service owner.

## Wallets

- **CTWallet (Android)** connects directly to the network over the
  peer-to-peer protocol on port 8334 and offers optional `enc1`
  encryption where the platform supports X25519.
- **CTWallet Desktop** signs transactions locally and submits them
  through the node's HTTPS API, because browsers cannot open raw
  peer-to-peer connections. Before trusting a balance, the desktop wallet
  verifies the full received chain itself, including the genesis block,
  every block hash and proof of work, Merkle roots, the difficulty
  schedule, transaction signatures, nonces, balances, and coinbase
  maturity.
- Private keys are created and stored password-encrypted on the user's
  device. Losing the recovery phrase means losing access to the funds
  at that address.

## Testing

    cd cpp && ./tests/run_tests.sh

All tests run on temporary data or local test chains, not on the live
network.

## Network ports

- **8334 — peer-to-peer.** `version`/`verack` handshake with network
  magic `CTAHIL`, block and mempool transaction exchange,
  synchronisation by greatest total work, message rate limiting,
  per-IP connection limits, and temporary bans for peers that repeatedly
  send invalid data. Peer encryption is optional (`enc1`): when both
  sides offer the `enc1` capability and a valid ephemeral X25519 public
  key in the `version` message, post-handshake messages are encrypted
  with HKDF-SHA256-derived keys and AES-256-GCM. Older peers that do not
  offer `enc1` are still served over the plaintext path during the
  transition. This encryption is opportunistic without node identity
  pinning, so it prevents passive eavesdropping but does not yet prevent
  an active man-in-the-middle from stripping the negotiation.
- **8333 — HTTP API.** Service for CTWallet and the block explorer,
  including `GET /chain`, `GET /balance/<address>`, and `GET /fee`.
  `GET /chain` without parameters returns the full chain; the `offset`
  and `limit` parameters (1–500) return a slice of blocks with
  `total_blocks`, `offset`, `limit`, `returned`, and `next_offset`
  metadata. The API binds to `127.0.0.1` only and is published over
  HTTPS by a reverse proxy.

## Contributing

Future commits must use a project email address or a GitHub noreply
address as the author and committer identity, not a personal email
address.

## Limitations and risks

ChineseTahil is a small network with real, tested consensus rules. It
has not undergone an independent security audit. CT has no market
price, no liquidity, and no exchange listing, and there is no promise
of profit, price appreciation, or a future listing. Network security
depends on the distribution of nodes and miners; while their numbers
remain small, the network is not suitable for storing large value.
