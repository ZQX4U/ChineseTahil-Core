// ChineseTahil Core — CTWallet Desktop
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
"use strict";
const NODE="https://node.zqx4u.biz.id";
/* Kamus i18n: semua label dan pesan antarmuka diterjemahkan dari sini. */
const I18N={
id:{docTitle:"CTWallet Desktop — ChineseTahil",brandSub:"Dompet ChineseTahil untuk komputer",
syceeAlt:"Tahil perak ChineseTahil",language:"Bahasa",langAria:"Pilihan bahasa",
navHome:"Beranda",navSend:"Kirim",navReceive:"Terima",navContacts:"Kontak alamat",
navWatch:"Alamat pantauan",navSecurity:"Keamanan",
connecting:"Menghubungkan ke node…",nodeActive:"Node aktif · tinggi blok {height}",
nodeUnreachable:"Node tidak dapat dihubungi",
keyNote:"Kunci privat dibuat dan disimpan terenkripsi kata sandi di perangkat ini, tidak dikirim ke server.",
blockReward:"Imbalan per blok",maxSupply:"suplai maksimum",
subHome:"Saldo dan keadaan jaringan ChineseTahil, ditampilkan apa adanya dari node.",
subSend:"Tanda tangani transaksi secara lokal, lalu kirim melalui API HTTPS node.",
subReceive:"Bagikan alamat dompet ini untuk menerima CT.",
subContacts:"Simpan alamat yang sering digunakan agar pengiriman lebih aman.",
subWatch:"Pantau saldo alamat lain tanpa kunci privatnya.",
subSecurity:"Kata sandi dan kunci privat dompet ini.",
sendTitle:"Kirim CT",receiveTitle:"Terima CT",
spendableBalance:"Saldo dapat digunakan",hideBalance:"Sembunyikan saldo",showBalance:"Tampilkan saldo",balanceHidden:"Saldo disembunyikan.",
balAfterOpen:"Saldo ditampilkan setelah dompet dibuka dan rantai dimuat.",
walletAddress:"Alamat dompet ini",walletNotOpened:"Dompet belum dibuka.",
copyAddress:"Salin alamat",reloadChain:"Muat ulang rantai",
openWallet:"Buka dompet",lockWallet:"Kunci dompet",
networkState:"Keadaan jaringan",
networkNote:"Angka berikut dihitung langsung dari rantai yang dimuat dari node. Apabila node tidak dapat dihubungi, angka tidak ditampilkan.",
blockHeight:"Tinggi blok",circulatingSupply:"Suplai beredar",
totalTransactions:"Total transaksi",nextHalving:"Halving berikutnya",blocksLeft:"blok lagi",
history:"Riwayat transaksi",noData:"Belum ada data.",noTransactions:"Belum ada transaksi.",
block:"Blok #{height}",dirSend:"Kirim",dirReceive:"Terima",dirReward:"Imbalan blok",
balTotal:"Total {total} · belum matang {immature} (imbalan blok, 100 blok).",
balNodeDown:"Node tidak dapat dihubungi; saldo tidak ditampilkan.",
news:"Berita kripto",expandNews:"Buka berita kripto",collapseNews:"Lipat berita kripto",historyShowing:"Menampilkan {shown} dari {total} transaksi",showMoreHistory:"Tampilkan lebih banyak",showAllHistory:"Tampilkan semua riwayat",showLessHistory:"Tampilkan lebih sedikit",newsLoading:"Memuat berita…",
newsFailed:"Berita tidak dapat dimuat dari peramban ini.",newsBack:"Kembali",newsLoadingArticle:"Memuat artikel…",newsArticleFailed:"Artikel lengkap tidak dapat dimuat. Ringkasan dari sumber ditampilkan.",
sendNote:"Transaksi ditandatangani secara lokal, lalu dikirim melalui API HTTPS node. Peramban tidak dapat membuka koneksi P2P TCP mentah seperti aplikasi Android.",
recipientAddress:"Alamat penerima",amount:"Jumlah (CT)",signAndSend:"Tanda tangani dan kirim",
sendingBalance:"Saldo pengiriman",
openToSee:"Buka dompet untuk melihat saldo dapat digunakan.",
availableNow:"Saldo dapat digunakan saat ini.",
receiveNote:"Bagikan alamat berikut untuk menerima CT. Periksa kembali alamat sebelum membagikannya.",
addContact:"Tambah kontak",contactName:"Nama kontak",ctAddress:"Alamat CT",
saveContact:"Simpan kontak",contactList:"Daftar kontak",noContacts:"Belum ada kontak.",
use:"Gunakan",invalidContact:"Nama atau alamat kontak tidak valid.",
addWatchTitle:"Tambah alamat pantauan",
watchNote:"Alamat pantauan hanya dapat dilihat saldonya dan tidak dapat digunakan untuk mengirim.",
watchPlaceholder:"Alamat CT yang dipantau",addWatchBtn:"Tambah pantauan",
watchListTitle:"Alamat yang dipantau",noWatch:"Belum ada alamat pantauan.",
watchBalance:"{spendable} dapat digunakan · {total} total",
invalidWatch:"Alamat pantauan tidak valid.",
createWallet:"Buat dompet",walletUnlocked:"Dompet terbuka",welcomeBack:"Selamat datang kembali",ackPassword:"Saya paham CTWallet tidak dapat memulihkan kata sandi ini untuk saya. Frasa pemulihan 12 kata adalah satu-satunya cara memulihkan wallet.",revealSeed:"Tampilkan frasa pemulihan",hideSeed:"Sembunyikan frasa pemulihan",showPassword:"Tampilkan kata sandi",hidePassword:"Sembunyikan kata sandi",pwStrength:"Kekuatan kata sandi: {level}",strengthWeak:"Lemah",strengthMedium:"Sedang",strengthStrong:"Kuat",
createNote:"Tetapkan kata sandi panjang. Kunci privat dienkripsi PBKDF2 dan AES-GCM di peramban ini.",
openNote:"Masukkan kata sandi untuk membuka dompet yang tersimpan terenkripsi di perangkat ini.",
unlockedNote:"Kunci privat hanya berada di memori tab ini dan tersimpan terenkripsi di perangkat.",
password:"Kata sandi",importKey:"Impor kunci privat",securityRules:"Ketentuan keamanan",
rule1:"Kunci privat tidak pernah dikirim ke server.",
rule2:"Kata sandi yang hilang tidak dapat dipulihkan.",
rule3:"Alamat pantauan tidak dapat mengirim dana.",
rule4:"Imbalan blok beserta fee di dalamnya dapat digunakan setelah matang 100 blok.",
footer:"ChineseTahil Core · Proof of Work · Data ditampilkan langsung dari node jaringan.",
pwTooShort:"Kata sandi minimal 12 karakter.",confirmPassword:"Ulangi kata sandi",pwMismatch:"Kata sandi dan ulangannya tidak sama.",restoreSeed:"Pulihkan dari frasa pemulihan",seedLabel:"Frasa pemulihan 12 kata (sama dengan CTWallet Android)",seedPlaceholder:"dua belas kata bahasa Inggris dipisah spasi",invalidSeed:"Frasa pemulihan tidak valid.",seedTitle:"Frasa pemulihan dompet ini",seedWarning:"Catat 12 kata ini di kertas dan simpan di tempat aman. Siapa pun yang memilikinya dapat mengambil dana Anda. Frasa ini juga memulihkan dompet yang sama di CTWallet Android.",seedSaved:"Sudah saya catat, sembunyikan",showSeed:"Lihat frasa pemulihan",seedNotStored:"Dompet ini dibuat dari kunci privat, jadi tidak ada frasa pemulihan tersimpan.",backupWallet:"Cadangkan berkas dompet terenkripsi",restoreBackup:"Pulihkan dari berkas cadangan",invalidBackup:"Berkas cadangan tidak valid.",restoredBackup:"Dompet dipulihkan dari cadangan. Buka dengan kata sandi cadangan itu.",overwriteConfirm:"Dompet yang tersimpan di perangkat ini akan diganti. Lanjutkan?",delete:"Hapus",copied:"Alamat disalin.",copyFailed:"Alamat tidak dapat disalin otomatis; salin manual.",amountHint:"Titik dan koma sama-sama pemisah desimal (1,5 = 1.5 CT). Pemisah ribuan tidak diterima.",rule5:"Cadangkan frasa pemulihan atau berkas dompet terenkripsi; tanpa itu dompet yang hilang tidak dapat dipulihkan.",
wrongPassword:"Kata sandi salah atau data dompet tidak dapat dibuka.",
invalidKey:"Kunci privat tidak valid.",imported:"Dompet berhasil diimpor.",
unlockFirst:"Buka dompet terlebih dahulu.",
invalidRecipient:"Alamat penerima tidak valid.",invalidAmount:"Jumlah tidak valid.",
insufficient:"Saldo dapat digunakan tidak mencukupi untuk jumlah + fee.",
confirmSend:"Kirim {amount} ({li} li) ke\n{to}?",nodeRejected:"Node menolak transaksi.",
paste:"Tempel",scanQr:"Scan QR",pickContact:"Pilih dari kontak",cancel:"Batal",yesSend:"Ya, kirim",confirmSendTitle:"Konfirmasi kirim",receiveAmount:"Jumlah yang diminta (CT, boleh kosong)",paymentRequest:"Permintaan pembayaran (untuk QR/tempel pengirim)",copyRequest:"Salin permintaan pembayaran",addrOk:"Alamat sah · checksum cocok",addrBad:"Alamat belum sah · periksa setiap karakter",addrInvalidPaste:"Isi papan klip bukan alamat CT atau permintaan pembayaran yang sah, jadi tidak dimasukkan.",clipboardEmpty:"Papan klip kosong atau tidak dapat dibaca. Salin alamat lengkap dari sumber aslinya.",clipboardChanged:"Papan klip berubah: alamat sekarang berbeda dari yang Anda tempel tadi. Pengiriman dibatalkan. Salin ulang dari sumber aslinya lalu tempel lagi.",sourcePaste:"Sumber: papan klip. Bandingkan alamat lengkap ini dengan sumber aslinya.",sourceScan:"Sumber: scan QR. Periksa alamat dan jumlahnya.",sourceContact:"Sumber: kontak {name}.",similarWarn:"PERINGATAN: alamat ini mirip dengan {known} di kontak/riwayat (awal dan akhir sama) tetapi bukan alamat yang sama. Ini pola penipuan address poisoning.",selfSend:"Alamat tujuan adalah alamat dompet Anda sendiri.",scanUnsupported:"Scan QR kamera tidak tersedia di peramban ini. Tempel alamat atau pilih kontak.",scanFailed:"Kamera tidak dapat dibuka. Tempel alamat atau pilih kontak.",confirmFull:"Penerima menerima: {amount} ({li} li)\nBiaya transaksi (fee): {fee} ({feeLi} li)\nTotal dibayar: {total} ({totalLi} li)\n\nKe alamat lengkap:\n{to}\n\n{note}\n\nPeriksa setiap kelompok karakternya. Transaksi blockchain tidak dapat dibatalkan.",requestCopied:"Permintaan pembayaran tersalin.",feeLabel:"Biaya transaksi (fee)",feeMinChip:"fee minimum",maxBtn:"Maks",recipientReceives:"Penerima menerima",totalPaid:"Total dibayar",feeLoading:"Memuat fee rekomendasi dari node…",feeRecommended:"Fee rekomendasi saat ini {fee} ({li} li), menurut isi mempool node.",feeFallback:"Fee rekomendasi tidak dapat dimuat dari node; fee minimum konsensus {fee} ({li} li) digunakan. Apabila mempool sedang ramai, node dapat menolak transaksi ini.",feeNote:"Pengirim membayar jumlah + fee, penerima menerima jumlah penuh. Fee masuk ke penambang bersama imbalan blok. Fee minimum konsensus 0,001 CT (1 li) dan naik bertingkat saat mempool ramai.",receiveFeeNote:"Jumlah yang diminta adalah jumlah yang Anda terima; pengirim membayar fee transaksi di atas jumlah tersebut.",rule6:"Setiap transaksi membayar fee minimal 0,001 CT (1 li) kepada penambang; total yang dibayar pengirim adalah jumlah + fee.",historyFee:"Fee {fee} ({li} li)",txAccepted:"Transaksi diterima node dan masuk mempool. ID transaksi: {txid}",switchAccount:"Ganti Akun",accountN:"Akun {n}",chooseAccountMsg:"Semua akun berasal dari frasa pemulihan yang sama dan memakai kata sandi dompet yang sama. Saldo yang ditampilkan adalah saldo dapat digunakan setiap akun.",newAccount:"+ Akun baru",loadingAccounts:"Memuat daftar akun…",multiAccountNoSeed:"Multi-akun berasal dari satu frasa pemulihan yang sama. Dompet ini dibuat dari kunci privat, jadi buat atau pulihkan dompet dari frasa pemulihan terlebih dahulu.",accountActive:"Akun {n} telah aktif.",verifyPasswordTitle:"Verifikasi kata sandi",verifyPasswordNote:"Masukkan kata sandi dompet untuk menandatangani dan mengirim transaksi ini. Batal tidak mengirim apa pun.",verifyAndSend:"Verifikasi dan kirim",autoLockRule:"Dompet terkunci otomatis setelah 2 menit tidak digunakan, dan saldo disinkronkan otomatis setiap 15 detik.",qrAlt:"Kode QR alamat dompet untuk menerima CT"},
en:{docTitle:"CTWallet Desktop — ChineseTahil",brandSub:"The ChineseTahil wallet for desktop computers",
syceeAlt:"ChineseTahil silver sycee",language:"Language",langAria:"Language selection",
navHome:"Home",navSend:"Send",navReceive:"Receive",navContacts:"Address contacts",
navWatch:"Watch-only addresses",navSecurity:"Security",
connecting:"Connecting to the node…",nodeActive:"Node online · block height {height}",
nodeUnreachable:"The node could not be reached",
keyNote:"Your private key is created and stored password-encrypted on this device. It is never sent to a server.",
blockReward:"Block reward",maxSupply:"maximum supply",
subHome:"Your balance and the state of the ChineseTahil network, shown exactly as reported by the node.",
subSend:"Sign the transaction locally, then submit it through the node's HTTPS API.",
subReceive:"Share this wallet address to receive CT.",
subContacts:"Save frequently used addresses to make sending safer.",
subWatch:"Monitor the balance of another address without its private key.",
subSecurity:"The password and private key for this wallet.",
sendTitle:"Send CT",receiveTitle:"Receive CT",
spendableBalance:"Available balance",hideBalance:"Hide balance",showBalance:"Show balance",balanceHidden:"Balance hidden.",
balAfterOpen:"Your balance will appear after the wallet is unlocked and the chain has loaded.",
walletAddress:"This wallet's address",walletNotOpened:"The wallet is not unlocked.",
copyAddress:"Copy address",reloadChain:"Reload chain",
openWallet:"Unlock wallet",lockWallet:"Lock wallet",
networkState:"Network status",
networkNote:"The figures below are calculated directly from the chain loaded from the node. If the node cannot be reached, no figures are shown.",
blockHeight:"Block height",circulatingSupply:"Circulating supply",
totalTransactions:"Total transactions",nextHalving:"Next halving",blocksLeft:"blocks remaining",
history:"Transaction history",noData:"No data yet.",noTransactions:"No transactions yet.",
block:"Block #{height}",dirSend:"Sent",dirReceive:"Received",dirReward:"Block reward",
balTotal:"Total {total} · {immature} immature (block rewards require 100 blocks to mature).",
balNodeDown:"The node could not be reached, so the balance is not shown.",
news:"Cryptocurrency news",expandNews:"Expand cryptocurrency news",collapseNews:"Collapse cryptocurrency news",historyShowing:"Showing {shown} of {total} transactions",showMoreHistory:"Show more",showAllHistory:"Show all history",showLessHistory:"Show less",newsLoading:"Loading news…",
newsFailed:"News could not be loaded in this browser.",newsBack:"Back",newsLoadingArticle:"Loading article…",newsArticleFailed:"The full article could not be loaded. The source summary is shown.",
sendNote:"Transactions are signed locally and submitted through the node's HTTPS API. A browser cannot open a raw P2P TCP connection like the Android app.",
recipientAddress:"Recipient address",amount:"Amount (CT)",signAndSend:"Sign and send",
sendingBalance:"Available to send",
openToSee:"Unlock the wallet to view your available balance.",
availableNow:"Your currently available balance.",
receiveNote:"Share the address below to receive CT. Please verify the address before sharing it.",
addContact:"Add a contact",contactName:"Contact name",ctAddress:"CT address",
saveContact:"Save contact",contactList:"Contacts",noContacts:"No contacts yet.",
use:"Use",invalidContact:"The contact name or address is invalid.",
addWatchTitle:"Add a watch-only address",
watchNote:"A watch-only address can be viewed but cannot be used to send funds.",
watchPlaceholder:"CT address to watch",addWatchBtn:"Add watch address",
watchListTitle:"Watched addresses",noWatch:"No watch-only addresses yet.",
watchBalance:"{spendable} available · {total} total",
invalidWatch:"The watch-only address is invalid.",
createWallet:"Create wallet",walletUnlocked:"Wallet unlocked",welcomeBack:"Welcome back",ackPassword:"I understand CTWallet cannot recover this password for me. The 12-word recovery phrase is the only way to recover the wallet.",revealSeed:"Reveal recovery phrase",hideSeed:"Hide recovery phrase",showPassword:"Show password",hidePassword:"Hide password",pwStrength:"Password strength: {level}",strengthWeak:"Weak",strengthMedium:"Medium",strengthStrong:"Strong",
createNote:"Set a long password. Your private key is encrypted with PBKDF2 and AES-GCM in this browser.",
openNote:"Enter your password to unlock the wallet stored in encrypted form on this device.",
unlockedNote:"Your private key exists only in this tab's memory and in encrypted form on this device.",
password:"Password",importKey:"Import private key",securityRules:"Security information",
rule1:"Your private key is never sent to a server.",
rule2:"A lost password cannot be recovered.",
rule3:"Watch-only addresses cannot send funds.",
rule4:"Block rewards, including the fees within them, become available after maturing for 100 blocks.",
footer:"ChineseTahil Core · Proof of Work · Data is shown directly from the network node.",
pwTooShort:"Password must be at least 12 characters long.",confirmPassword:"Repeat password",pwMismatch:"The password and its confirmation do not match.",restoreSeed:"Restore from recovery phrase",seedLabel:"12-word recovery phrase (same as CTWallet Android)",seedPlaceholder:"twelve English words separated by spaces",invalidSeed:"The recovery phrase is invalid.",seedTitle:"This wallet's recovery phrase",seedWarning:"Write these 12 words on paper and keep them somewhere safe. Anyone who has them can take your funds. This phrase also restores the same wallet in CTWallet Android.",seedSaved:"I have written it down, hide it",showSeed:"View recovery phrase",seedNotStored:"This wallet was created from a private key, so no recovery phrase is stored.",backupWallet:"Back up encrypted wallet file",restoreBackup:"Restore from backup file",invalidBackup:"The backup file is invalid.",restoredBackup:"Wallet restored from backup. Unlock it with that backup's password.",overwriteConfirm:"The wallet stored on this device will be replaced. Continue?",delete:"Delete",copied:"Address copied.",copyFailed:"The address could not be copied automatically; copy it manually.",amountHint:"Both dot and comma are decimal separators (1,5 = 1.5 CT). Thousands separators are not accepted.",rule5:"Back up your recovery phrase or encrypted wallet file; without one, a lost wallet cannot be recovered.",
wrongPassword:"The password is incorrect or the wallet data could not be opened.",
invalidKey:"The private key is invalid.",imported:"Wallet imported successfully.",
unlockFirst:"Unlock the wallet first.",
invalidRecipient:"The recipient address is invalid.",invalidAmount:"The amount is invalid.",
insufficient:"Insufficient available balance for the amount + fee.",
confirmSend:"Send {amount} ({li} li) to\n{to}?",nodeRejected:"The node rejected the transaction.",
paste:"Paste",scanQr:"Scan QR",pickContact:"Choose from contacts",cancel:"Cancel",yesSend:"Yes, send",confirmSendTitle:"Confirm send",receiveAmount:"Requested amount (CT, optional)",paymentRequest:"Payment request (for the sender to scan/paste)",copyRequest:"Copy payment request",addrOk:"Valid address · checksum matches",addrBad:"Address not valid yet · check every character",addrInvalidPaste:"The clipboard does not contain a valid CT address or payment request, so nothing was entered.",clipboardEmpty:"The clipboard is empty or could not be read. Copy the full address from its original source.",clipboardChanged:"Clipboard changed: the address now differs from the one you pasted earlier. Sending has been cancelled. Copy it again from the original source and paste again.",sourcePaste:"Source: clipboard. Compare this full address with the original source.",sourceScan:"Source: QR scan. Check the address and amount.",sourceContact:"Source: contact {name}.",similarWarn:"WARNING: this address looks like {known} in your contacts/history (same beginning and end) but is not the same address. This is the address-poisoning scam pattern.",selfSend:"The destination is your own wallet address.",scanUnsupported:"Camera QR scanning is not available in this browser. Paste the address or choose a contact.",scanFailed:"The camera could not be opened. Paste the address or choose a contact.",confirmFull:"Recipient receives: {amount} ({li} li)\nTransaction fee: {fee} ({feeLi} li)\nTotal to pay: {total} ({totalLi} li)\n\nTo the full address:\n{to}\n\n{note}\n\nCheck every character group. Blockchain transactions cannot be reversed.",requestCopied:"Payment request copied.",feeLabel:"Transaction fee",feeMinChip:"minimum fee",maxBtn:"Max",recipientReceives:"Recipient receives",totalPaid:"Total to pay",feeLoading:"Loading the recommended fee from the node…",feeRecommended:"Current recommended fee {fee} ({li} li), based on the node's mempool.",feeFallback:"The recommended fee could not be loaded from the node; the consensus minimum fee of {fee} ({li} li) will be used. If the mempool is busy, the node may reject this transaction.",feeNote:"The sender pays the amount + fee, and the recipient receives the full amount. The fee goes to the miner together with the block reward. The consensus minimum fee is 0.001 CT (1 li) and rises in tiers when the mempool is busy.",receiveFeeNote:"The requested amount is the amount you receive; the sender pays the transaction fee on top of it.",rule6:"Every transaction pays a fee of at least 0.001 CT (1 li) to the miner; the sender's total is the amount + fee.",historyFee:"Fee {fee} ({li} li)",txAccepted:"The transaction was accepted by the node and entered the mempool. Transaction ID: {txid}",switchAccount:"Switch Account",accountN:"Account {n}",chooseAccountMsg:"All accounts come from the same recovery phrase and use the same wallet password. The balances shown are each account's available balance.",newAccount:"+ New account",loadingAccounts:"Loading your accounts…",multiAccountNoSeed:"Multiple accounts come from the same recovery phrase. This wallet was created from a private key, so create or restore a wallet from a recovery phrase first.",accountActive:"Account {n} is now active.",verifyPasswordTitle:"Verify password",verifyPasswordNote:"Enter your wallet password to sign and send this transaction. Cancel sends nothing.",verifyAndSend:"Verify and send",autoLockRule:"The wallet locks automatically after 2 minutes of inactivity, and the balance syncs automatically every 15 seconds.",qrAlt:"QR code of the wallet address for receiving CT"},
zh:{docTitle:"CTWallet 桌面版 — ChineseTahil",brandSub:"ChineseTahil 桌面钱包",
syceeAlt:"ChineseTahil 银锭",language:"语言",langAria:"语言选择",
navHome:"首页",navSend:"发送",navReceive:"接收",navContacts:"地址联系人",
navWatch:"观察地址",navSecurity:"安全",
connecting:"正在连接节点…",nodeActive:"节点在线 · 区块高度 {height}",
nodeUnreachable:"无法连接节点",
keyNote:"私钥在本设备上生成，并以密码加密保存，绝不会发送到服务器。",
blockReward:"区块奖励",maxSupply:"最大供应量",
subHome:"您的余额与 ChineseTahil 网络状态，均按节点数据如实显示。",
subSend:"在本地签署交易，然后通过节点的 HTTPS API 提交。",
subReceive:"分享此钱包地址以接收 CT。",
subContacts:"保存常用地址，让发送更安全。",
subWatch:"无需私钥即可查看其他地址的余额。",
subSecurity:"本钱包的密码与私钥。",
sendTitle:"发送 CT",receiveTitle:"接收 CT",
spendableBalance:"可用余额",hideBalance:"隐藏余额",showBalance:"显示余额",balanceHidden:"余额已隐藏。",
balAfterOpen:"解锁钱包并加载区块链后将显示余额。",
walletAddress:"本钱包地址",walletNotOpened:"钱包尚未解锁。",
copyAddress:"复制地址",reloadChain:"重新加载区块链",
openWallet:"解锁钱包",lockWallet:"锁定钱包",
networkState:"网络状态",
networkNote:"以下数据直接根据从节点加载的区块链计算。若无法连接节点，则不显示任何数据。",
blockHeight:"区块高度",circulatingSupply:"流通供应量",
totalTransactions:"交易总数",nextHalving:"下一次减半",blocksLeft:"个区块后",
history:"交易记录",noData:"暂无数据。",noTransactions:"暂无交易。",
block:"区块 #{height}",dirSend:"已发送",dirReceive:"已接收",dirReward:"区块奖励",
balTotal:"总计 {total} · 未成熟 {immature}（区块奖励需 100 个区块后成熟）。",
balNodeDown:"无法连接节点，因此不显示余额。",
news:"加密货币新闻",expandNews:"展开加密货币新闻",collapseNews:"折叠加密货币新闻",historyShowing:"显示 {total} 笔交易中的 {shown} 笔",showMoreHistory:"显示更多",showAllHistory:"显示全部记录",showLessHistory:"显示更少",newsLoading:"正在加载新闻…",
newsFailed:"无法在此浏览器中加载新闻。",newsBack:"返回",newsLoadingArticle:"正在加载文章…",newsArticleFailed:"无法加载完整文章，现显示来源摘要。",
sendNote:"交易在本地签署，并通过节点的 HTTPS API 提交。浏览器无法像 Android 应用那样建立原始 P2P TCP 连接。",
recipientAddress:"收款地址",amount:"金额 (CT)",signAndSend:"签署并发送",
sendingBalance:"可发送余额",
openToSee:"解锁钱包以查看可用余额。",
availableNow:"当前可用余额。",
receiveNote:"分享以下地址以接收 CT。分享前请再次核对地址。",
addContact:"添加联系人",contactName:"联系人名称",ctAddress:"CT 地址",
saveContact:"保存联系人",contactList:"联系人列表",noContacts:"暂无联系人。",
use:"使用",invalidContact:"联系人名称或地址无效。",
addWatchTitle:"添加观察地址",
watchNote:"观察地址只能查看余额，不能用于发送资金。",
watchPlaceholder:"要观察的 CT 地址",addWatchBtn:"添加观察",
watchListTitle:"观察中的地址",noWatch:"暂无观察地址。",
watchBalance:"可用 {spendable} · 总计 {total}",
invalidWatch:"观察地址无效。",
createWallet:"创建钱包",walletUnlocked:"钱包已解锁",welcomeBack:"欢迎回来",ackPassword:"我理解 CTWallet 无法为我恢复此密码。12 词恢复短语是恢复钱包的唯一方式。",revealSeed:"显示恢复短语",hideSeed:"隐藏恢复短语",showPassword:"显示密码",hidePassword:"隐藏密码",pwStrength:"密码强度：{level}",strengthWeak:"弱",strengthMedium:"中",strengthStrong:"强",
createNote:"请设置一个长密码。私钥将在此浏览器中使用 PBKDF2 和 AES-GCM 加密。",
openNote:"输入密码以解锁保存在本设备上的加密钱包。",
unlockedNote:"私钥仅存在于此标签页的内存中，并以加密形式保存在本设备上。",
password:"密码",importKey:"导入私钥",securityRules:"安全须知",
rule1:"私钥绝不会发送到服务器。",
rule2:"密码丢失后无法找回。",
rule3:"观察地址不能发送资金。",
rule4:"区块奖励及其包含的手续费在成熟 100 个区块后可用。",
footer:"ChineseTahil Core · 工作量证明 · 数据直接来自网络节点。",
pwTooShort:"密码至少需要 12 个字符。",confirmPassword:"再次输入密码",pwMismatch:"两次输入的密码不一致。",restoreSeed:"通过恢复短语恢复",seedLabel:"12 词恢复短语（与 CTWallet Android 相同）",seedPlaceholder:"用空格分隔的十二个英文单词",invalidSeed:"恢复短语无效。",seedTitle:"本钱包的恢复短语",seedWarning:"请将这 12 个词写在纸上并妥善保管。任何人获得它都可以取走您的资金。此短语也能在 CTWallet Android 中恢复同一个钱包。",seedSaved:"我已记录，隐藏",showSeed:"查看恢复短语",seedNotStored:"本钱包由私钥创建，未保存恢复短语。",backupWallet:"备份加密钱包文件",restoreBackup:"从备份文件恢复",invalidBackup:"备份文件无效。",restoredBackup:"已从备份恢复钱包。请使用该备份的密码解锁。",overwriteConfirm:"将替换本设备上保存的钱包。继续吗？",delete:"删除",copied:"地址已复制。",copyFailed:"无法自动复制地址，请手动复制。",amountHint:"句点和逗号都是小数点（1,5 = 1.5 CT）。不接受千位分隔符。",rule5:"请备份恢复短语或加密钱包文件；没有备份，丢失的钱包无法恢复。",
wrongPassword:"密码不正确，或无法打开钱包数据。",
invalidKey:"私钥无效。",imported:"钱包导入成功。",
unlockFirst:"请先解锁钱包。",
invalidRecipient:"收款地址无效。",invalidAmount:"金额无效。",
insufficient:"可用余额不足以支付金额 + 手续费。",
confirmSend:"确定向\n{to}\n发送 {amount}（{li} li）吗？",nodeRejected:"节点拒绝了该交易。",
paste:"粘贴",scanQr:"扫码",pickContact:"从联系人中选择",cancel:"取消",yesSend:"是，发送",confirmSendTitle:"确认发送",receiveAmount:"请求金额（CT，可选）",paymentRequest:"付款请求（供发送方扫码/粘贴）",copyRequest:"复制付款请求",addrOk:"地址有效 · 校验和匹配",addrBad:"地址尚无效 · 请逐字核对",addrInvalidPaste:"剪贴板中不是有效的 CT 地址或付款请求，因此未填入任何内容。",clipboardEmpty:"剪贴板为空或无法读取。请从原始来源复制完整地址。",clipboardChanged:"剪贴板已改变：现在的地址与您刚才粘贴的不同。发送已取消。请从原始来源重新复制并再次粘贴。",sourcePaste:"来源：剪贴板。请将此完整地址与原始来源核对。",sourceScan:"来源：扫码。请核对地址和金额。",sourceContact:"来源：联系人 {name}。",similarWarn:"警告：此地址与您联系人/记录中的 {known} 相似（开头和结尾相同），但并非同一地址。这是地址投毒诈骗的典型手法。",selfSend:"目标地址是您自己的钱包地址。",scanUnsupported:"此浏览器不支持相机扫码。请粘贴地址或选择联系人。",scanFailed:"无法打开相机。请粘贴地址或选择联系人。",confirmFull:"收款人收到：{amount}（{li} li）\n交易手续费：{fee}（{feeLi} li）\n支付总额：{total}（{totalLi} li）\n\n发送到完整地址：\n{to}\n\n{note}\n\n请核对每一组字符。区块链交易无法撤销。",requestCopied:"付款请求已复制。",feeLabel:"交易手续费",feeMinChip:"最低手续费",maxBtn:"最大",recipientReceives:"收款人收到",totalPaid:"支付总额",feeLoading:"正在从节点加载推荐手续费…",feeRecommended:"当前推荐手续费为 {fee}（{li} li），根据节点内存池情况确定。",feeFallback:"无法从节点加载推荐手续费；将使用共识最低手续费 {fee}（{li} li）。若内存池繁忙，节点可能会拒绝此交易。",feeNote:"发送方支付金额 + 手续费，收款人收到全额。手续费随区块奖励一同归矿工所有。共识最低手续费为 0.001 CT（1 li），内存池繁忙时按档位上调。",receiveFeeNote:"请求金额即您收到的金额；发送方在此金额之外另付交易手续费。",rule6:"每笔交易至少向矿工支付 0.001 CT（1 li）手续费；发送方支付总额为金额 + 手续费。",historyFee:"手续费 {fee}（{li} li）",txAccepted:"交易已被节点接受并进入内存池。交易 ID：{txid}",switchAccount:"切换账户",accountN:"账户 {n}",chooseAccountMsg:"所有账户都来自同一恢复短语，并使用同一钱包密码。显示的余额为每个账户的可用余额。",newAccount:"+ 新账户",loadingAccounts:"正在加载账户列表…",multiAccountNoSeed:"多账户来自同一恢复短语。本钱包由私钥创建，请先通过恢复短语创建或恢复钱包。",accountActive:"账户 {n} 已启用。",verifyPasswordTitle:"验证密码",verifyPasswordNote:"输入钱包密码以签署并发送此交易。取消不会发送任何内容。",verifyAndSend:"验证并发送",autoLockRule:"钱包在 2 分钟无操作后自动锁定，余额每 15 秒自动同步。",qrAlt:"用于接收 CT 的钱包地址二维码"}};
const LOCALES={id:"id-ID",en:"en-US",zh:"zh-CN"};
let lang=localStorage.getItem("ct_lang");
if(!I18N[lang])lang="id";
function t(key,vars){let text=(I18N[lang]&&I18N[lang][key])||I18N.id[key]||key;
 if(vars)for(const k in vars)text=text.split("{"+k+"}").join(vars[k]);return text;}
let wallet=null,chain=null,state=null,curPage="beranda",nodeState="connecting",newsState="loading";
let sessionSeed=null;
let accountCount=Math.max(1,Math.min(20,Number(localStorage.getItem("ct_account_count"))||1));
let accountIndex=Math.max(0,Math.min(accountCount-1,Number(localStorage.getItem("ct_account_index"))||0));
function persistAccount(){localStorage.setItem("ct_account_count",String(accountCount));
 localStorage.setItem("ct_account_index",String(accountIndex));}
let hideBalance=localStorage.getItem("ct_hide_balance")==="1";
let newsExpanded=localStorage.getItem("ct_news_expanded")==="1";
let historyLimit=20;
function syncNewsFold(){const b=document.getElementById("newsToggle"),body=document.getElementById("newsBody");
 if(!b||!body)return;b.setAttribute("aria-expanded",newsExpanded?"true":"false");
 const label=t(newsExpanded?"collapseNews":"expandNews");b.setAttribute("aria-label",label);b.title=label;
 body.classList.toggle("open",newsExpanded);}
const EYE_OPEN="<svg viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><path d=\"M2 12s3.5-6.5 10-6.5S22 12 22 12s-3.5 6.5-10 6.5S2 12 2 12Z\"/><circle cx=\"12\" cy=\"12\" r=\"3\"/></svg>";
const EYE_CLOSED="<svg viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><path d=\"M2 12s3.5-6.5 10-6.5S22 12 22 12s-3.5 6.5-10 6.5S2 12 2 12Z\"/><path d=\"M4 20 20 4\"/></svg>";
const maskBal=txt=>hideBalance?"****** CT":txt;
function syncEye(){
 for(const id of ["eyeBtn","eyeBtnSend"]){const b=document.getElementById(id);if(!b)continue;
  b.innerHTML=hideBalance?EYE_CLOSED:EYE_OPEN;
  const label=t(hideBalance?"showBalance":"hideBalance");
  b.setAttribute("aria-label",label);b.title=label;}}
function toggleBalance(){hideBalance=!hideBalance;
 localStorage.setItem("ct_hide_balance",hideBalance?"1":"0");syncEye();render();}
let authMode=localStorage.getItem("ct_vault")?"open":"create";
const $=id=>document.getElementById(id);
const fmt=li=>(li/1000).toLocaleString(LOCALES[lang],{maximumFractionDigits:3})+" CT";
const num=n=>n.toLocaleString(LOCALES[lang]);
const esc=s=>String(s).replace(/[&<>"']/g,c=>({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]));
const store=(k,v)=>{if(v!==undefined)return localStorage.setItem(k,JSON.stringify(v));
 try{const parsed=JSON.parse(localStorage.getItem(k)||"[]");
  return Array.isArray(parsed)?parsed:[];}catch(e){return[];}};
const PAGES={beranda:["navHome","subHome"],kirim:["sendTitle","subSend"],
 terima:["receiveTitle","subReceive"],kontak:["navContacts","subContacts"],
 pantauan:["navWatch","subWatch"],keamanan:["navSecurity","subSecurity"]};
function go(p){curPage=p;
 document.querySelectorAll("nav button").forEach(b=>b.classList.toggle("on",b.dataset.p===p));
 document.querySelectorAll(".panel").forEach(s=>s.classList.toggle("on",s.id==="p-"+p));
 $("pageTitle").textContent=t(PAGES[p][0]);$("pageSub").textContent=t(PAGES[p][1]);}
document.querySelectorAll("nav button").forEach(b=>b.onclick=()=>go(b.dataset.p));
$("gotoAuth").onclick=()=>go("keamanan");
function renderStatus(){
 $("dot").className="dot"+(nodeState==="ok"?" ok":nodeState==="bad"?" bad":"");
 $("status").textContent=nodeState==="ok"?t("nodeActive",{height:chain.length-1})
  :nodeState==="bad"?t("nodeUnreachable"):t("connecting");}
function refreshAuth(){
 $("authTitle").textContent=t(authMode==="unlocked"?"walletUnlocked"
  :authMode==="open"?"welcomeBack":"createWallet");
 $("authNote").textContent=t(authMode==="unlocked"?"unlockedNote"
  :authMode==="open"?"openNote":"createNote");
 $("authBtn").textContent=t(authMode==="unlocked"?"lockWallet"
  :authMode==="open"?"openWallet":"createWallet");
 const hasVault=!!localStorage.getItem("ct_vault");
 $("confirmWrap").hidden=hasVault&&$("importWrap").hidden&&$("seedWrap").hidden;
 const newPw=!$("confirmWrap").hidden&&authMode!=="unlocked";
 $("ackWrap").hidden=!newPw;$("pwMeter").hidden=!newPw;
 if(!newPw)$("pwStrength").textContent="";
 updateAuthGate();
 $("showSeedBtn").hidden=!hasVault;$("backupBtn").hidden=!hasVault;}
function updateAuthGate(){
 const needAck=!$("ackWrap").hidden;
 $("authBtn").disabled=needAck&&!$("ackPassword").checked;}
function pwLevel(pw){let s=0;
 if(pw.length>=12)s++;if(pw.length>=16)s++;if(pw.length>=20)s++;
 if(/[a-z]/.test(pw)&&/[A-Z]/.test(pw))s++;
 if(/[0-9]/.test(pw))s++;if(/[^A-Za-z0-9]/.test(pw))s++;
 if(pw.includes(" "))s++;
 return s>=5?3:s>=3?2:1;}
function renderPwStrength(){
 if($("pwMeter").hidden)return;
 const pw=$("password").value;
 const bars=$("pwMeter").children;
 if(!pw){for(const b of bars)b.className="";$("pwStrength").textContent="";return;}
 const lvl=pwLevel(pw);
 for(let i=0;i<3;i++)bars[i].className=i<lvl?"on"+lvl:"";
 $("pwStrength").textContent=t("pwStrength",{level:t(
  lvl===3?"strengthStrong":lvl===2?"strengthMedium":"strengthWeak")});}
function applyLang(){
 document.documentElement.lang=lang==="zh"?"zh-CN":lang;
 document.title=t("docTitle");
 document.querySelectorAll("[data-i18n]").forEach(el=>el.textContent=t(el.dataset.i18n));
 document.querySelectorAll("[data-i18n-ph]").forEach(el=>el.placeholder=t(el.dataset.i18nPh));
 document.querySelectorAll("[data-i18n-alt]").forEach(el=>el.alt=t(el.dataset.i18nAlt));
 document.querySelectorAll("[data-i18n-aria]").forEach(el=>el.setAttribute("aria-label",t(el.dataset.i18nAria)));
 document.querySelectorAll("#langRow button").forEach(b=>{
  const on=b.dataset.lang===lang;b.classList.toggle("on",on);b.setAttribute("aria-pressed",on);});
 $("chip").innerHTML=esc(t("blockReward"))+" <b>50 CT</b> · "+esc(t("maxSupply"))
  +" <b>"+num(1000000)+" CT</b> · "+esc(t("feeMinChip"))+" <b>"+esc(fmt(MIN_FEE_LI))+"</b>";
 if(newsState!=="loaded")$("news").innerHTML='<li class="muted">'
  +esc(t(newsState==="failed"?"newsFailed":"newsLoading"))+"</li>";
 go(curPage);refreshAuth();renderStatus();syncNewsFold();render();
 if(seedShown)renderSeedGrid();renderPwStrength();}
document.querySelectorAll("#langRow button").forEach(b=>b.onclick=()=>{
 lang=b.dataset.lang;localStorage.setItem("ct_lang",lang);
 $("authMsg").textContent="";$("sendMsg").textContent="";applyLang();});
async function fetchCapped(url,options,maxBytes){
 // Di Electron, API node lewat proses utama (Origin file:// "null"
 // tidak dipercaya CORS). Di peramban biasa, sajikan dari localhost.
 if(window.ctNode&&url.startsWith(NODE+"/")){
  return window.ctNode.fetch(url.slice(NODE.length),
   {...options,maxBytes});}
 const ctl=new AbortController();const timer=setTimeout(()=>ctl.abort(),20000);
 try{const r=await fetch(url,{...options,signal:ctl.signal});
  if(!r.ok)throw Error("http "+r.status);
  const reader=r.body.getReader();const chunks=[];let size=0;
  while(true){const{done,value}=await reader.read();if(done)break;
   size+=value.length;if(size>maxBytes){await reader.cancel();throw Error("respons terlalu besar");}
   chunks.push(value);}
  const buf=new Uint8Array(size);let off=0;
  for(const c of chunks){buf.set(c,off);off+=c.length;}
  return new TextDecoder().decode(buf);
 }finally{clearTimeout(timer);}}
// Fee rekomendasi diambil dari GET /fee node sebelum pengiriman. Apabila
// node tidak terjangkau atau jawabannya tidak sah, fee minimum konsensus
// 1 li digunakan dan keadaan itu ditampilkan apa adanya di formulir.
let feeQuote={fee:MIN_FEE_LI,source:"loading"};
async function fetchFee(){
 try{const data=JSON.parse(await fetchCapped(NODE+"/fee",{},65536));
  const fee=parseFeeQuote(data);
  feeQuote=fee===null?{fee:MIN_FEE_LI,source:"fallback"}:{fee,source:"node"};
 }catch(e){feeQuote={fee:MIN_FEE_LI,source:"fallback"};}
 renderFeeSummary();return feeQuote.fee;}
function renderFeeSummary(){
 const box=$("feeSummary");if(!box)return;
 const fee=feeQuote.fee;
 const status=feeQuote.source==="node"
  ?t("feeRecommended",{fee:fmt(fee),li:num(fee)})
  :feeQuote.source==="loading"?t("feeLoading")
  :t("feeFallback",{fee:fmt(fee),li:num(fee)});
 const amount=parseAmountLi($("amount").value);
 let lines="";
 if(amount!==null)lines='<div class="row" style="justify-content:space-between"><span>'
  +esc(t("recipientReceives"))+'</span><b>'+esc(fmt(amount))+'</b></div>'
  +'<div class="row" style="justify-content:space-between"><span>'
  +esc(t("feeLabel"))+'</span><b>'+esc(fmt(fee))+'</b></div>'
  +'<div class="row" style="justify-content:space-between"><span>'
  +esc(t("totalPaid"))+'</span><b>'+esc(fmt(amount+fee))+'</b></div>';
 else lines='<div class="row" style="justify-content:space-between"><span>'
  +esc(t("feeLabel"))+'</span><b>'+esc(fmt(fee))+'</b></div>';
 box.innerHTML=lines+'<div class="muted small" style="margin-top:8px;line-height:1.55">'
  +esc(status)+'</div><div class="muted small" style="margin-top:4px;line-height:1.55">'
  +esc(t("feeNote"))+"</div>";}
let chainLoadPromise=null;
function loadChain(){
 if(chainLoadPromise)return chainLoadPromise;
 chainLoadPromise=(async()=>{
  try{const blocks=parseChainJson(await fetchCapped(NODE+"/chain",{},67108864));
   if(!blocks||!await validateChainFull(blocks))throw Error("rantai tidak valid");
   chain=blocks;nodeState="ok";
  }catch(e){chain=null;nodeState="bad";}
  renderStatus();render();fetchFee();})();
 chainLoadPromise.finally(()=>{chainLoadPromise=null;});
 return chainLoadPromise;}
// Sinkron otomatis 15 detik: ringkasan node dicek lebih dulu, rantai penuh
// hanya dimuat ulang dan diverifikasi ulang bila tip berubah. Status node
// dan saldo selalu dari data asli; kegagalan ditampilkan apa adanya.
async function syncChain(){
 if(chain){
  try{const summary=JSON.parse(await fetchCapped(NODE+"/summary",{},65536));
   if(summary&&Number.isSafeInteger(summary.height)
    &&summary.total_blocks===summary.height+1
    &&typeof summary.tip==="string"&&/^[0-9a-f]{64}$/.test(summary.tip)
    &&summary.height===chain.length-1
    &&summary.tip===chain[chain.length-1].hash){
    nodeState="ok";renderStatus();fetchFee();return;}
  }catch(e){/* jatuh ke muat rantai penuh di bawah */}
 }
 await loadChain();}
function renderStats(){
 if(!chain){["stHeight","stSupply","stTxs","stHalving"].forEach(i=>$(i).textContent="—");return;}
 const h=chain.length-1;let supply=0,txs=0;
 for(const b of chain)for(const tx of b.txs){txs++;
  // Coinbase memuat imbalan + fee daur ulang; suplai beredar hanya
  // menghitung emisi imbalan, jadi fee dikurangkan kembali.
  if(tx.sender==="COINBASE"&&b.index>0)supply+=tx.amount;
  else if(tx.sender!=="COINBASE")supply-=tx.fee;}
 $("stHeight").textContent="#"+h;
 $("stSupply").innerHTML=fmt(supply).replace(" CT","")+" <small>CT</small>";
 $("stTxs").textContent=num(txs);
 $("stHalving").innerHTML=num((Math.floor(h/10000)+1)*10000-h)
  +" <small>"+esc(t("blocksLeft"))+"</small>";}
const DIR_KEYS={"Kirim":"dirSend","Terima":"dirReceive","Imbalan blok":"dirReward"};
function syncHistoryFoot(total){const shown=Math.min(historyLimit,total);
 const c=$("histCount"),more=$("histMore"),all=$("histAll"),less=$("histLess");
 if(!c)return;
 c.textContent=total?t("historyShowing",{shown:shown,total:total}):"";
 more.hidden=!(shown<total);more.textContent=t("showMoreHistory");
 all.hidden=!(shown<total);all.textContent=t("showAllHistory");
 less.hidden=!(total>20&&shown>=total);less.textContent=t("showLessHistory");}
function render(){
 syncEye();
 renderStats();renderFeeSummary();
 if(wallet&&chain){state=balancesFromChain(chain,wallet.address);
  $("bal").textContent=maskBal(fmt(state.spendable));
  $("balDetail").textContent=hideBalance?t("balanceHidden")
   :t("balTotal",{total:fmt(state.total),immature:fmt(state.immature)});
  $("balSend").textContent=maskBal(fmt(state.spendable));
  $("balSendDetail").textContent=hideBalance?t("balanceHidden"):t("availableNow");
  $("history").innerHTML=state.history.length?state.history.slice(0,historyLimit).map(h=>
   `<li><div class="row"><span><span class="pill">${esc(t(DIR_KEYS[h.dir]||h.dir))}</span> <b>${hideBalance?"****** CT":fmt(h.amount)}</b></span>
    <span class="muted small">${esc(t("block",{height:h.height}))}</span></div>
    <div class="addr" style="margin-top:5px">${esc(h.party)}</div>${h.fee?`<div class="muted small" style="margin-top:3px">${esc(hideBalance?"****** CT":t("historyFee",{fee:fmt(h.fee),li:num(h.fee)}))}</div>`:""}</li>`).join("")
   :'<li class="muted">'+esc(t("noTransactions"))+"</li>";
  syncHistoryFoot(state.history.length);
 }else if(wallet){state=null;$("bal").textContent="— CT";
  $("balDetail").textContent=t("balNodeDown");
  $("balSend").textContent="— CT";$("balSendDetail").textContent=t("nodeUnreachable");
  $("history").innerHTML='<li class="muted">'+esc(t("nodeUnreachable"))+"</li>";syncHistoryFoot(0);
 }else{state=null;$("bal").textContent="— CT";$("balSend").textContent="— CT";
  $("balDetail").textContent=t("balAfterOpen");
  $("balSendDetail").textContent=t("openToSee");
  $("history").innerHTML='<li class="muted">'+esc(t("noData"))+"</li>";syncHistoryFoot(0);}
 $("accountBtn").textContent=t("switchAccount")+" · "+t("accountN",{n:accountIndex+1})+" ›";
 if(wallet){$("addr").textContent=groupedAddress(wallet.address);$("recvAddr").textContent=groupedAddress(wallet.address);updateRecvUri();
  $("gotoAuth").textContent=t("lockWallet");}
 else{$("addr").textContent=t("walletNotOpened");$("recvAddr").textContent=t("walletNotOpened");
  $("recvUri").textContent="—";drawReceiveQr(null);
  $("gotoAuth").textContent=t("openWallet");}
 const contacts=store("ct_contacts").filter(c=>c&&typeof c.name==="string"
  &&typeof c.addr==="string"&&c.addr.length<=40);
 $("contacts").innerHTML=contacts.map((c,i)=>
  `<li><div class="row"><b>${esc(c.name)}</b><span class="row">
   <button class="ghost" data-use="${i}">${esc(t("use"))}</button>
   <button class="ghost" data-del-contact="${i}">${esc(t("delete"))}</button></span></div>
   <div class="addr" style="margin-top:5px">${esc(c.addr)}</div></li>`).join("")
  ||'<li class="muted">'+esc(t("noContacts"))+"</li>";
 document.querySelectorAll("[data-use]").forEach(b=>b.onclick=()=>{
  const c=contacts[Number(b.dataset.use)];
  pastedAddress=null;addrSourceNote=t("sourceContact",{name:c.name});
  $("to").value=c.addr;go("kirim");updateAddrCheck();});
 const pick=$("contactPick");
 if(pick){pick.innerHTML='<option value="">'+esc(t("pickContact"))+"</option>"
  +contacts.map((c,i)=>'<option value="'+i+'">'+esc(c.name)+" · "+esc(c.addr.slice(0,7))+"…"+esc(c.addr.slice(-5))+"</option>").join("");
  pick.onchange=()=>{if(pick.value==="")return;const c=contacts[Number(pick.value)];
   pastedAddress=null;addrSourceNote=t("sourceContact",{name:c.name});
   $("to").value=c.addr;updateAddrCheck();};}
 document.querySelectorAll("[data-del-contact]").forEach(b=>b.onclick=()=>{
  contacts.splice(Number(b.dataset.delContact),1);store("ct_contacts",contacts);render();});
 const watch=store("ct_watch").filter(a=>typeof a==="string"&&a.length<=40);
 $("watchList").innerHTML=watch.map((a,i)=>{
  const s=chain?balancesFromChain(chain,a):null;
  const bal=!s?'<span class="muted">'+esc(t("nodeUnreachable"))+"</span>"
   :hideBalance?"<b>****** CT</b>"
   :"<b>"+esc(t("watchBalance",{spendable:fmt(s.spendable),total:fmt(s.total)}))+"</b>";
  return `<li><div class="row"><div class="addr">${esc(a)}</div>
   <button class="ghost" data-del-watch="${i}">${esc(t("delete"))}</button></div>
   <div style="margin-top:5px">${bal}</div></li>`;}).join("")
  ||'<li class="muted">'+esc(t("noWatch"))+"</li>";
 document.querySelectorAll("[data-del-watch]").forEach(b=>b.onclick=()=>{
  watch.splice(Number(b.dataset.delWatch),1);store("ct_watch",watch);render();});}
let walletHasSeed=false;
function parseVaultPlaintext(text){
 if(/^[0-9a-f]{64}$/.test(text))return{priv:text,seed:null};
 const o=JSON.parse(text);
 if(!o||!/^[0-9a-f]{64}$/.test(o.priv||""))throw Error("data dompet tidak valid");
 return{priv:o.priv,seed:typeof o.seed==="string"?o.seed:null};}
async function openWallet(privHex,password,save,seed,account){
 if(seed){
  sessionSeed=seed;
  if(account!==undefined){accountIndex=account;accountCount=Math.max(accountCount,account+1);}
  accountIndex=Math.max(0,Math.min(accountCount-1,accountIndex));
  const derived=await derivePrivFromMnemonic(seed,accountIndex);
  wallet=await walletFromPriv(derived);
 }else{
  sessionSeed=null;accountIndex=0;accountCount=1;
  wallet=await walletFromPriv(BigInt("0x"+privHex));}
 persistAccount();lastActivity=Date.now();
 walletHasSeed=!!seed;
 if(save)localStorage.setItem("ct_vault",
  await encryptPriv(JSON.stringify({priv:privHex,seed:seed||null}),password));
 authMode="unlocked";$("password").value="";$("confirmPassword").value="";
 $("importPriv").value="";$("seedInput").value="";
 $("importWrap").hidden=true;$("seedWrap").hidden=true;
 refreshAuth();render();}
let seedShown=null,seedRevealed=false;
let lastActivity=Date.now();
const AUTO_LOCK_MS=120000;
function lockWallet(){
 if(!wallet)return;
 wallet=null;state=null;sessionSeed=null;walletHasSeed=false;hideSeedBox();
 stopScan();$("accountModal").hidden=true;$("passwordModal").hidden=true;
 $("password").value="";$("confirmPassword").value="";$("sendPassword").value="";
 authMode="open";refreshAuth();render();go("keamanan");}
for(const eventName of["pointerdown","keydown","touchstart","wheel"])
 document.addEventListener(eventName,()=>{lastActivity=Date.now();},
  {capture:true,passive:true});
setInterval(()=>{if(wallet&&Date.now()-lastActivity>=AUTO_LOCK_MS)lockWallet();},1000);
function renderSeedGrid(){
 const words=(seedShown||"").split(" ").filter(Boolean);
 $("seedWords").innerHTML=words.map((w,i)=>
  '<div class="seedchip"><b>'+(i+1)+'</b><span>'
  +esc(seedRevealed?w:"••••••")+"</span></div>").join("");
 $("seedToggle").textContent=t(seedRevealed?"hideSeed":"revealSeed");}
function showSeedBox(seed){seedShown=seed;seedRevealed=false;
 renderSeedGrid();$("seedBox").hidden=false;}
function hideSeedBox(){seedShown=null;seedRevealed=false;
 $("seedWords").innerHTML="";$("seedBox").hidden=true;}
$("seedToggle").onclick=()=>{seedRevealed=!seedRevealed;renderSeedGrid();};
$("seedSavedBtn").onclick=()=>{hideSeedBox();go("beranda");};
for(const [btn,input] of [["eyePassword","password"],["eyeConfirm","confirmPassword"]]){
 $(btn).onclick=()=>{const el=$(input);const show=el.type==="password";
  el.type=show?"text":"password";
  $(btn).setAttribute("aria-label",t(show?"hidePassword":"showPassword"));el.focus();};}
$("ackPassword").onchange=updateAuthGate;
$("password").addEventListener("input",renderPwStrength);
function checkedNewPassword(){
 if(!$("ackWrap").hidden&&!$("ackPassword").checked)throw Error(t("ackPassword"));
 const pw=$("password").value;
 if(pw.length<12)throw Error(t("pwTooShort"));
 if(pw!==$("confirmPassword").value)throw Error(t("pwMismatch"));
 return pw;}
function confirmOverwrite(){
 return !localStorage.getItem("ct_vault")||confirm(t("overwriteConfirm"));}
$("authBtn").onclick=async()=>{
 if(wallet){lockWallet();return;}
 try{
  if(localStorage.getItem("ct_vault")){
   const opened=parseVaultPlaintext(
    await decryptPriv(localStorage.getItem("ct_vault"),$("password").value));
   await openWallet(opened.priv,$("password").value,false,opened.seed);
   go("beranda");
  }else{
   const pw=checkedNewPassword();
   const seed=await generateMnemonic();
   const priv=await derivePrivFromMnemonic(seed);
   accountCount=1;
   await openWallet(priv.toString(16).padStart(64,"0"),pw,true,seed,0);
   showSeedBox(seed); // tetap di Keamanan sampai pengguna mencatat frasa
  }
  $("authMsg").textContent="";
 }catch(e){$("authMsg").textContent=
  localStorage.getItem("ct_vault")&&authMode!=="unlocked"
   ?t("wrongPassword"):e.message;}};
$("importBtn").onclick=()=>{$("importWrap").hidden=!$("importWrap").hidden;
 $("seedWrap").hidden=true;refreshAuth();};
$("seedBtn").onclick=()=>{$("seedWrap").hidden=!$("seedWrap").hidden;
 $("importWrap").hidden=true;refreshAuth();};
$("doImportBtn").onclick=async()=>{
 try{const pw=checkedNewPassword();const priv=$("importPriv").value.trim().toLowerCase();
  if(!/^[0-9a-f]{64}$/.test(priv))throw Error(t("invalidKey"));
  if(!confirmOverwrite())return;
  await openWallet(priv,pw,true,null);
  $("authMsg").textContent=t("imported");go("beranda");
 }catch(e){$("authMsg").textContent=e.message;}};
$("doSeedBtn").onclick=async()=>{
 try{const pw=checkedNewPassword();const seed=$("seedInput").value;
  if(!await validMnemonic(seed))throw Error(t("invalidSeed"));
  if(!confirmOverwrite())return;
  const priv=await derivePrivFromMnemonic(seed);
  const normalized=seed.trim().toLowerCase().split(/\s+/).join(" ");
  accountCount=1;
  await openWallet(priv.toString(16).padStart(64,"0"),pw,true,normalized,0);
  $("authMsg").textContent=t("imported");go("beranda");
 }catch(e){$("authMsg").textContent=e.message;}};
$("showSeedBtn").onclick=async()=>{
 try{const opened=parseVaultPlaintext(
   await decryptPriv(localStorage.getItem("ct_vault"),$("password").value));
  $("password").value="";
  if(!opened.seed){$("authMsg").textContent=t("seedNotStored");return;}
  showSeedBox(opened.seed);$("authMsg").textContent="";
 }catch(e){$("authMsg").textContent=t("wrongPassword");}};
$("backupBtn").onclick=()=>{
 const blob=new Blob([localStorage.getItem("ct_vault")||""],
  {type:"application/json"});
 const a=document.createElement("a");a.href=URL.createObjectURL(blob);
 a.download="ctwallet-backup.json";a.click();
 setTimeout(()=>URL.revokeObjectURL(a.href),5000);};
$("restoreBackupBtn").onclick=()=>$("backupFile").click();
$("backupFile").onchange=async()=>{
 const file=$("backupFile").files[0];$("backupFile").value="";
 if(!file)return;
 try{if(file.size>65536)throw Error(t("invalidBackup"));
  const text=await file.text();parseVaultBlob(text);
  if(!confirmOverwrite())return;
  localStorage.setItem("ct_vault",text);
  wallet=null;state=null;sessionSeed=null;walletHasSeed=false;
  accountIndex=0;accountCount=1;persistAccount();hideSeedBox();authMode="open";
  refreshAuth();render();$("authMsg").textContent=t("restoredBackup");
 }catch(e){$("authMsg").textContent=t("invalidBackup");}};
const copyAddr=async()=>{if(!wallet)return;
 try{await navigator.clipboard.writeText(wallet.address);
  $("balDetail").textContent=t("copied");}
 catch(e){$("balDetail").textContent=t("copyFailed");}};
$("copyAddr").onclick=copyAddr;$("copyRecv").onclick=copyAddr;
$("refresh").onclick=loadChain;
$("eyeBtn").onclick=toggleBalance;
$("newsToggle").onclick=()=>{newsExpanded=!newsExpanded;
 localStorage.setItem("ct_news_expanded",newsExpanded?"1":"0");syncNewsFold();};
$("histMore").onclick=()=>{historyLimit+=20;render();};
$("histAll").onclick=()=>{historyLimit=Number.MAX_SAFE_INTEGER;render();};
$("histLess").onclick=()=>{historyLimit=20;render();};
syncNewsFold();
$("eyeBtnSend").onclick=toggleBalance;
syncEye();
let pastedAddress=null,addrSourceNote="";
function contactNameFor(addr){const c=store("ct_contacts")
 .find(c=>c&&c.addr===addr);return c?c.name:null;}
function similarKnown(addr){
 for(const c of store("ct_contacts"))
  if(c&&looksSimilar(addr,c.addr))return c.name+" ("+c.addr.slice(0,7)+"…"+c.addr.slice(-5)+")";
 if(state)for(const h of state.history)
  if(looksSimilar(addr,h.party))return h.party.slice(0,7)+"…"+h.party.slice(-5);
 return null;}
async function updateAddrCheck(){
 const box=$("addrCheck");if(!box)return;
 const to=$("to").value.trim();
 if(!to){box.textContent="";return;}
 if(!await validAddress(to)){box.style.color="#ff9678";box.textContent=t("addrBad");return;}
 let note=t("addrOk")+"\n"+groupedAddress(to);
 const name=contactNameFor(to);
 if(name)note+="\n"+t("sourceContact",{name});
 else if(addrSourceNote)note+="\n"+addrSourceNote;
 const sim=similarKnown(to);
 if(sim)note+="\n"+t("similarWarn",{known:sim});
 if(wallet&&to===wallet.address)note+="\n"+t("selfSend");
 box.style.color=sim?"#ff9678":"";box.style.whiteSpace="pre-wrap";box.textContent=note;}
$("to").addEventListener("input",updateAddrCheck);
async function applyPaymentRequest(text,source){
 const req=await parsePaymentRequest(text||"");
 if(!req){$("sendMsg").textContent=t("addrInvalidPaste");return false;}
 pastedAddress=source==="paste"?req.address:null;
 addrSourceNote=t(source==="paste"?"sourcePaste":"sourceScan");
 $("to").value=req.address;
 if(req.amountLi!==null)$("amount").value=(req.amountLi/1000)+"."
  +String(req.amountLi%1000).padStart(3,"0");
 $("sendMsg").textContent="";updateAddrCheck();return true;}
$("pasteBtn").onclick=async()=>{
 let text="";
 try{text=await navigator.clipboard.readText();}catch(e){}
 if(!text||!text.trim()){$("sendMsg").textContent=t("clipboardEmpty");return;}
 await applyPaymentRequest(text,"paste");};
let scanStream=null;
$("scanBtn").onclick=async()=>{
 const video=$("scanVideo");
 if(!("BarcodeDetector" in window)||!navigator.mediaDevices){
  $("sendMsg").textContent=t("scanUnsupported");return;}
 try{
  scanStream=await navigator.mediaDevices.getUserMedia({video:{facingMode:"environment"}});
  video.srcObject=scanStream;video.hidden=false;await video.play();
  const detector=new BarcodeDetector({formats:["qr_code"]});
  const tick=async()=>{
   if(!scanStream)return;
   try{const codes=await detector.detect(video);
    if(codes.length){stopScan();await applyPaymentRequest(codes[0].rawValue,"scan");return;}
   }catch(e){}
   requestAnimationFrame(tick);};
  tick();
 }catch(e){$("sendMsg").textContent=t("scanFailed");}};
function stopScan(){if(scanStream)scanStream.getTracks().forEach(tr=>tr.stop());
 scanStream=null;$("scanVideo").hidden=true;}
function drawReceiveQr(uri){
 const canvas=$("recvQr");if(!canvas)return;
 canvas.setAttribute("aria-label",t("qrAlt"));
 const ctx=canvas.getContext("2d");
 ctx.fillStyle="#ffffff";ctx.fillRect(0,0,canvas.width,canvas.height);
 if(!uri)return;
 const matrix=qrMatrix(uri);if(!matrix)return;
 const quiet=4,moduleSize=Math.floor(canvas.width/(matrix.length+quiet*2));
 const offset=Math.floor((canvas.width-moduleSize*matrix.length)/2);
 ctx.fillStyle="#000000";
 for(let y=0;y<matrix.length;y++)for(let x=0;x<matrix.length;x++)
  if(matrix[y][x])ctx.fillRect(offset+x*moduleSize,offset+y*moduleSize,
   moduleSize,moduleSize);}
function updateRecvUri(){
 const box=$("recvUri");if(!box)return;
 if(!wallet){box.textContent="—";drawReceiveQr(null);return;}
 const raw=$("recvAmount").value.trim();
 if(!raw){const uri=paymentUri(wallet.address,null);
  box.textContent=uri;drawReceiveQr(uri);return;}
 const li=parseAmountLi(raw);
 if(li===null){box.textContent=t("invalidAmount");
  drawReceiveQr(paymentUri(wallet.address,null));return;}
 const uri=paymentUri(wallet.address,li);
 box.textContent=uri;drawReceiveQr(uri);}
$("recvAmount").addEventListener("input",updateRecvUri);
$("amount").addEventListener("input",renderFeeSummary);
$("maxBtn").onclick=async()=>{
 if(!wallet||!state){$("sendMsg").textContent=t(wallet?"nodeUnreachable":"unlockFirst");return;}
 const fee=await fetchFee(); // Maks = saldo dapat digunakan - fee terkini
 const max=maxSendableLi(state.spendable,fee);
 if(max<=0){$("sendMsg").textContent=t("insufficient");return;}
 $("amount").value=Math.floor(max/1000)+"."+String(max%1000).padStart(3,"0");
 $("sendMsg").textContent="";renderFeeSummary();};
$("copyRecvUri").onclick=async()=>{
 if(!wallet)return;updateRecvUri();
 try{await navigator.clipboard.writeText($("recvUri").textContent);
  $("recvMsg").textContent=t("requestCopied");}
 catch(e){$("recvMsg").textContent=t("copyFailed");}};
async function switchAccount(index){
 if(!sessionSeed||index<0||index>=accountCount)return;
 const derived=await derivePrivFromMnemonic(sessionSeed,index);
 wallet=await walletFromPriv(derived);
 accountIndex=index;persistAccount();lastActivity=Date.now();
 historyLimit=20;pastedAddress=null;addrSourceNote="";
 $("accountModal").hidden=true;render();
 $("balDetail").textContent=t("accountActive",{n:index+1});}
$("accountBtn").onclick=async()=>{
 if(!wallet){go("keamanan");$("authMsg").textContent=t("unlockFirst");return;}
 $("accountModal").hidden=false;
 const list=$("accountList");
 if(!sessionSeed){
  list.innerHTML='<div class="muted" style="line-height:1.6">'
   +esc(t("multiAccountNoSeed"))+"</div>";return;}
 list.innerHTML='<div class="muted">'+esc(t("loadingAccounts"))+"</div>";
 const rows=[];
 for(let i=0;i<accountCount;i++){
  const derived=await derivePrivFromMnemonic(sessionSeed,i);
  const accountWallet=await walletFromPriv(derived);
  const accountState=chain?balancesFromChain(chain,accountWallet.address):null;
  const balance=accountState?(hideBalance?"****** CT":fmt(accountState.spendable))
   :t("nodeUnreachable");
  rows.push('<button type="button" data-account="'+i+'"'
   +(i===accountIndex?' class="on"':"")+'><span>'
   +(i===accountIndex?"✓ ":"")+esc(t("accountN",{n:i+1}))
   +'<br><span class="addr">'+esc(groupedAddress(accountWallet.address))
   +'</span></span><b>'+esc(balance)+"</b></button>");}
 if(accountCount<20)rows.push('<button type="button" data-new-account="1"><span>'
  +esc(t("newAccount"))+"</span></button>");
 list.innerHTML=rows.join("");};
$("accountList").onclick=async event=>{
 const button=event.target.closest("button");if(!button)return;
 if(button.dataset.newAccount){
  if(accountCount>=20)return;
  accountCount++;persistAccount();
  await switchAccount(accountCount-1);return;}
 const index=Number(button.dataset.account);
 if(Number.isSafeInteger(index))await switchAccount(index);};
$("accountCancel").onclick=()=>{$("accountModal").hidden=true;};
function verifySendPassword(){
 return new Promise(resolve=>{
  $("sendPassword").value="";$("passwordMsg").textContent="";
  $("passwordModal").hidden=false;$("sendPassword").focus();
  const done=value=>{$("passwordModal").hidden=true;
   $("sendPassword").value="";
   $("passwordYes").onclick=null;$("passwordCancel").onclick=null;
   $("sendPassword").onkeydown=null;resolve(value);};
  $("passwordCancel").onclick=()=>done(false);
  $("sendPassword").onkeydown=event=>{
   if(event.key==="Enter")$("passwordYes").click();};
  $("passwordYes").onclick=async()=>{
   $("passwordYes").disabled=true;
   try{
    const opened=parseVaultPlaintext(await decryptPriv(
     localStorage.getItem("ct_vault"),$("sendPassword").value));
    const matches=sessionSeed?opened.seed===sessionSeed
     :opened.priv===wallet.priv.toString(16).padStart(64,"0");
    if(!matches)throw Error("kata sandi tidak cocok");
    done(true);
   }catch(e){$("passwordMsg").textContent=t("wrongPassword");
    $("sendPassword").select();}
   finally{$("passwordYes").disabled=false;}};});}
function confirmSendModal(body){
 return new Promise(resolve=>{
  $("confirmBody").textContent=body;
  $("confirmModal").hidden=false;
  const done=v=>{$("confirmModal").hidden=true;
   $("confirmYes").onclick=null;$("confirmCancel").onclick=null;resolve(v);};
  $("confirmYes").onclick=()=>done(true);
  $("confirmCancel").onclick=()=>done(false);});}
let sending=false;
$("sendBtn").onclick=async()=>{
 if(sending)return;
 try{if(!wallet)throw Error(t("unlockFirst"));
  if(!chain||!state)throw Error(t("nodeUnreachable"));
  const to=$("to").value.trim();if(!await validAddress(to))throw Error(t("invalidRecipient"));
  const amount=parseAmountLi($("amount").value);
  if(amount===null)throw Error(t("invalidAmount"));
  const fee=await fetchFee(); // fee rekomendasi segar dari node sebelum kirim
  if(amount+fee>state.spendable)throw Error(t("insufficient"));
  if(pastedAddress&&pastedAddress===to){
   let now="";try{now=await navigator.clipboard.readText();}catch(e){}
   if(await clipboardHijacked(pastedAddress,now)){
    pastedAddress=null;addrSourceNote="";updateAddrCheck();
    throw Error(t("clipboardChanged"));}}
  let note="";const cname=contactNameFor(to);
  if(cname)note=t("sourceContact",{name:cname});
  else if(addrSourceNote)note=addrSourceNote;
  const sim=similarKnown(to);
  if(sim)note+=(note?"\n\n":"")+t("similarWarn",{known:sim});
  if(to===wallet.address)note+=(note?"\n\n":"")+t("selfSend");
  if(!await confirmSendModal(t("confirmFull",{amount:fmt(amount),
   li:num(amount),fee:fmt(fee),feeLi:num(fee),total:fmt(amount+fee),
   totalLi:num(amount+fee),to:groupedAddress(to),note})))return;
  if(!await verifySendPassword())return;
  sending=true;$("sendBtn").disabled=true;
  const tx=await makeTx(wallet,to,amount,state.nonce,fee);
  const text=await fetchCapped(NODE+"/tx",{method:"POST",
   headers:{"Content-Type":"application/json"},body:JSON.stringify(tx)},65536)
   .catch(async e=>{throw Error(t("nodeRejected"));});
  $("sendMsg").textContent=t("txAccepted",{txid:tx.txid});
  $("amount").value="";
  await loadChain(); // nonce segar, cegah replay dari keadaan lama
 }catch(e){$("sendMsg").textContent=e.message;}
 finally{sending=false;$("sendBtn").disabled=false;}};
$("addContact").onclick=async()=>{
 const name=$("contactName").value.trim(),addr=$("contactAddr").value.trim();
 if(!name||!await validAddress(addr)){alert(t("invalidContact"));return;}
 const c=store("ct_contacts");c.push({name,addr});store("ct_contacts",c);
 $("contactName").value="";$("contactAddr").value="";render();};
$("addWatch").onclick=async()=>{
 const addr=$("watchAddr").value.trim();
 if(!await validAddress(addr)){alert(t("invalidWatch"));return;}
 const w=store("ct_watch");if(!w.includes(addr))w.push(addr);store("ct_watch",w);
 $("watchAddr").value="";render();};
const NEWS_SOURCES=[
 ["Cointelegraph","https://cointelegraph.com/rss"],["Decrypt","https://decrypt.co/feed"],
 ["The Block","https://www.theblock.co/rss.xml"],["CryptoSlate","https://cryptoslate.com/feed/"],
 ["BeInCrypto","https://beincrypto.com/feed/"],["AMBCrypto","https://ambcrypto.com/feed/"],
 ["Bitcoin Magazine","https://bitcoinmagazine.com/feed"],
 ["DL News","https://www.dlnews.com/arc/outboundfeeds/rss/"],
 ["The Defiant","https://thedefiant.io/api/feed"],["Blockworks","https://blockworks.com/feed"],
 ["CoinGape","https://coingape.com/feed/"],["Bitcoinist","https://bitcoinist.com/feed/"],
 ["CoinJournal","https://coinjournal.net/feed/"],["Daily Hodl","https://dailyhodl.com/feed/"],
 ["CryptoNews","https://cryptonews.com/news/feed/"],["Finbold","https://finbold.com/feed/"],
 ["Unchained","https://unchainedcrypto.com/feed/"],["Protos","https://protos.com/feed/"],
 ["CoinEdition","https://coinedition.com/feed/"],["CryptoDaily","https://cryptodaily.co.uk/feed"],
 ["Blockonomi","https://blockonomi.com/feed/"],
 ["Coinspeaker","https://www.coinspeaker.com/news/feed/"],
 ["Bitcoin News","https://news.bitcoin.com/feed/"],
 ["TrustNodes","https://www.trustnodes.com/feed"],
 ["Live Bitcoin News","https://www.livebitcoinnews.com/feed/"]];
let newsItems=[];
function stripHtml(x){const d=new DOMParser().parseFromString(x||"","text/html");
 return (d.body?d.body.textContent:"").replace(/\s+/g," ").trim();}
async function loadNews(){
 const results=await Promise.allSettled(NEWS_SOURCES.map(async([source,url])=>{
  const text=await fetchCapped(url,{},358400);
  const doc=new DOMParser().parseFromString(text,"text/xml");
  const nodes=[...doc.querySelectorAll("item,entry")].slice(0,4);
  return nodes.map(i=>{
   const link=(i.querySelector("link")?.textContent||"").trim()
    ||i.querySelector("link")?.getAttribute("href")||"";
   const title=(i.querySelector("title")?.textContent||"").trim();
   const date=i.querySelector("pubDate,published,updated")?.textContent||"";
   const summary=stripHtml(i.querySelector("description,summary")?.textContent||"").slice(0,1200);
   const time=Date.parse(date)||0;
   return isSafeHttpsUrl(link)&&title?{source,link,title,date,time,summary}:null;
  }).filter(Boolean);
 }));
 const seen=new Set();
 newsItems=results.flatMap(r=>r.status==="fulfilled"?r.value:[])
  .sort((a,b)=>b.time-a.time)
  .filter(i=>{const k=i.link.toLowerCase(),tk="t:"+i.title.toLowerCase();
   if(seen.has(k)||seen.has(tk))return false;seen.add(k);seen.add(tk);return true;})
  .slice(0,40);
 if(!newsItems.length)throw Error("berita kosong");
 $("news").innerHTML=newsItems.map((i,n)=>
  `<li><a href="#" data-news="${n}">${esc(i.title)}</a><br><span class="muted small">${esc(i.source)} · ${esc(i.date)}</span></li>`).join("");
 document.querySelectorAll("[data-news]").forEach(a=>a.onclick=e=>{
  e.preventDefault();openNewsReader(newsItems[Number(a.dataset.news)]);});
 newsState="loaded";
}
async function openNewsReader(item){
 let box=document.getElementById("newsReader");
 if(!box){box=document.createElement("div");box.id="newsReader";
  $("news").parentNode.appendChild(box);}
 box.innerHTML=`<p><a href="#" id="newsBack">‹ ${esc(t("newsBack"))}</a></p>
  <p class="muted small">${esc(item.source)} · ${esc(item.date)}</p>
  <h3>${esc(item.title)}</h3><p class="muted">${esc(t("newsLoadingArticle"))}</p>`;
 document.getElementById("newsBack").onclick=e=>{e.preventDefault();box.innerHTML="";};
 box.scrollIntoView({behavior:"smooth"});
 let paras=[];
 try{
  const html=await fetchCapped(item.link,{},1572864);
  const doc=new DOMParser().parseFromString(html,"text/html");
  doc.querySelectorAll("script,style,noscript,iframe,svg,form,nav,header,footer")
   .forEach(el=>el.remove());
  const seen=new Set();
  paras=[...doc.querySelectorAll("p")].map(p=>p.textContent.replace(/\s+/g," ").trim())
   .filter(x=>x.length>=40&&!seen.has(x)&&seen.add(x)).slice(0,80);
 }catch(e){}
 const body=paras.length>=2?paras
  :(item.summary?[item.summary,t("newsArticleFailed")]:[t("newsArticleFailed")]);
 box.innerHTML=`<p><a href="#" id="newsBack">‹ ${esc(t("newsBack"))}</a></p>
  <p class="muted small">${esc(item.source)} · ${esc(item.date)}</p>
  <h3>${esc(item.title)}</h3>`+body.map(x=>`<p>${esc(x)}</p>`).join("");
 document.getElementById("newsBack").onclick=e=>{e.preventDefault();box.innerHTML="";};
}
(async()=>{try{await loadNews();}catch(e){newsState="failed";
 $("news").innerHTML='<li class="muted">'+esc(t("newsFailed"))+"</li>";}})();
applyLang();
loadChain();
setInterval(syncChain,15000);
document.addEventListener("visibilitychange",()=>{
 if(!document.hidden)syncChain();});
