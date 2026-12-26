// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;
import java.util.*;

// Kamus antarmuka CTWallet: Bahasa Indonesia, English, dan Mandarin
// sederhana (简体中文). Kelas murni tanpa Android supaya bisa dites di
// JVM; pilihan bahasa disimpan pemanggil di SharedPreferences dengan
// kunci PREF_KEY, lalu diterapkan lewat setLang() saat aplikasi dibuka
// dan setiap kali pengguna mengganti bahasa di menu Keamanan.
// Teks yang bukan antarmuka (alamat, hash, kata frasa pemulihan BIP39,
// judul artikel berita, nama kontak/pantauan buatan pengguna) tidak
// diterjemahkan.
public final class I18n {
    public static final String ID = "id";
    public static final String EN = "en";
    public static final String ZH = "zh";
    public static final String PREF_KEY = "app_language";
    public static final String[] CODES = {ID, EN, ZH};

    private static volatile String lang = ID;
    private static final Map<String, String[]> TEXT = new LinkedHashMap<>();

    private I18n() {}

    private static void add(String key, String id, String en, String zh) {
        if (TEXT.put(key, new String[]{id, en, zh}) != null)
            throw new IllegalStateException("kunci i18n dobel: " + key);
    }

    static {
        add("home", "Beranda", "Home", "首页");
        add("send", "Kirim", "Send", "发送");
        add("receive", "Terima", "Receive", "接收");
        add("history", "Riwayat", "History", "记录");
        add("scan", "Scan", "Scan", "扫码");
        add("copy", "Salin", "Copy", "复制");
        add("cancel", "Batal", "Cancel", "取消");
        add("close", "Tutup", "Close", "关闭");
        add("retry", "Coba lagi", "Try again", "重试");
        add("save", "Simpan", "Save", "保存");
        add("enable", "Aktifkan", "Enable", "启用");
        add("later", "Nanti", "Later", "稍后");
        add("change", "Ganti", "Change", "更改");
        add("security", "Keamanan", "Security", "安全");
        add("language", "Bahasa", "Language", "语言");
        add("language_status", "%1$s · ketuk untuk mengganti", "%1$s · tap to change", "%1$s · 点击更改");
        add("language_msg", "Pilih bahasa tampilan CTWallet. Pilihan tersimpan di perangkat ini.", "Choose the display language for CTWallet. Your choice is saved on this device.", "选择 CTWallet 的显示语言。您的选择将保存在此设备上。");
        add("loading", "memuat…", "loading…", "加载中…");
        add("wait_wallet", "Tunggu hingga wallet selesai dimuat.", "Please wait for the wallet to finish loading.", "请等待钱包加载完成。");
        add("loading_wallet", "Memuat wallet…", "Loading wallet…", "正在加载钱包…");
        add("app_closed", "Aplikasi sempat tertutup (%1$s). Wallet Anda tetap aman.", "The app closed unexpectedly (%1$s). Your wallet remains safe.", "应用曾意外关闭（%1$s）。您的钱包仍然安全。");
        add("balance", "Saldo", "Balance", "余额");
        add("show_balance", "Tampilkan saldo", "Show balance", "显示余额");
        add("hide_balance", "Sembunyikan saldo", "Hide balance", "隐藏余额");
        add("balance_hidden", "Saldo disembunyikan", "Balance hidden", "余额已隐藏");
        add("loading_balance", "Memuat saldo…", "Loading balance…", "正在加载余额…");
        add("active", "Aktif", "Active", "已连接");
        add("offline", "Tidak terhubung", "Offline", "未连接");
        add("sycee_desc", "Logo tahil perak ChineseTahil", "ChineseTahil silver sycee logo", "ChineseTahil 银元宝标志");
        add("copy_wallet_address", "Salin alamat wallet", "Copy wallet address", "复制钱包地址");
        add("address_copied", "Alamat tersalin", "Address copied", "地址已复制");
        add("account_n", "Akun %1$s", "Account %1$s", "账户 %1$s");
        add("choose_account", "Ganti Akun", "Switch Account", "切换账户");
        add("assets", "Aset", "Assets", "资产");
        add("activity", "Aktivitas", "Activity", "动态");
        add("loading_activity", "Memuat aktivitas…", "Loading activity…", "正在加载动态…");
        add("balance_mature_immature", "Matang %1$s · Belum matang %2$s (coinbase, 100 blok)", "Mature %1$s · Immature %2$s (coinbase, 100 blocks)", "已成熟 %1$s · 未成熟 %2$s（coinbase，100 个区块）");
        add("offline_last_synced", "\nTidak terhubung · saldo terakhir yang tersinkron", "\nOffline · last synced balance", "\n未连接 · 显示上次同步的余额");
        add("password_long_status", "Kata sandi panjang aktif · ketuk untuk mengganti kata sandi", "Long password active · tap to change your password", "长密码已启用 · 点击更改密码");
        add("pin_legacy_status", "Masih menggunakan PIN lama · ketuk untuk beralih ke kata sandi panjang", "Still using the old PIN · tap to switch to a long password", "仍在使用旧 PIN · 点击切换为长密码");
        add("sendable_balance", "Saldo matang yang dapat dikirim: %1$s", "Mature balance available to send: %1$s", "可发送的已成熟余额：%1$s");
        add("block_reward", "Reward blok", "Block reward", "区块奖励");
        add("block_n", "Blok #%1$s", "Block #%1$s", "区块 #%1$s");
        add("to_block", "Ke %1$s · Blok #%2$s", "To %1$s · Block #%2$s", "至 %1$s · 区块 #%2$s");
        add("from_block", "Dari %1$s · Blok #%2$s", "From %1$s · Block #%2$s", "来自 %1$s · 区块 #%2$s");
        add("no_activity", "Belum ada aktivitas", "No activity yet", "暂无动态");
        add("no_activity_sub", "Transaksi masuk dan keluar akan muncul di sini.", "Incoming and outgoing transactions will appear here.", "转入和转出交易将显示在这里。");
        add("chain_height", "Tinggi blok %1$s · Rantai %2$s", "Block height %1$s · Chain %2$s", "区块高度 %1$s · 链状态 %2$s");
        add("valid", "valid", "valid", "有效");
        add("invalid", "tidak valid", "invalid", "无效");
        add("node_no_ping", "Node tidak menjawab ping.", "The node did not respond to ping.", "节点未响应 ping。");
        add("node_reorg_rejected", "Node aktif, rantai peer ditolak karena reorganisasi terlalu dalam.", "Node is active; the peer chain was rejected because the reorganization is too deep.", "节点已连接；因重组过深，已拒绝对方的链。");
        add("node_chain_invalid", "Node aktif, rantai peer tidak valid dan ditolak.", "Node is active; the peer chain is invalid and was rejected.", "节点已连接；对方的链无效，已被拒绝。");
        add("node_synced", "Node aktif, rantai tersinkron.", "Node is active and the chain is synced.", "节点已连接，链已同步。");
        add("node_offline_local", "Node tidak terhubung, mode lokal.", "Node is offline; local mode.", "节点未连接，本地模式。");
        add("crypto_news", "Berita kripto", "Crypto news", "加密货币新闻");
        add("news_subtitle", "25 sumber berita · ketuk judul untuk membaca di dalam CTWallet", "25 news sources · tap a headline to read it in CTWallet", "25 个新闻来源 · 点击标题在 CTWallet 内阅读");
        add("expand_news", "Buka berita kripto", "Expand cryptocurrency news", "展开加密货币新闻");
        add("collapse_news", "Lipat berita kripto", "Collapse cryptocurrency news", "折叠加密货币新闻");
        add("history_showing", "Menampilkan %1$s dari %2$s transaksi", "Showing %1$s of %2$s transactions", "显示 %2$s 笔交易中的 %1$s 笔");
        add("show_more_history", "Tampilkan lebih banyak", "Show more", "显示更多");
        add("show_all_history", "Tampilkan semua riwayat", "Show all history", "显示全部记录");
        add("show_less_history", "Tampilkan lebih sedikit", "Show less", "显示更少");
        add("loading_news", "Memuat berita…", "Loading news…", "正在加载新闻…");
        add("news_load_failed", "Berita belum dapat dimuat. Periksa koneksi internet Anda, lalu ketuk di sini untuk mencoba lagi.", "News could not be loaded. Check your internet connection, then tap here to try again.", "新闻加载失败。请检查您的网络连接，然后点击此处重试。");
        add("loading_article", "Memuat artikel…", "Loading article…", "正在加载文章…");
        add("article_source_note", "Dibaca di dalam CTWallet · sumber: %1$s", "Read inside CTWallet · source: %1$s", "在 CTWallet 内阅读 · 来源：%1$s");
        add("article_summary_note", "\n\n(Isi lengkap artikel belum dapat dimuat; teks di atas adalah ringkasan dari %1$s.)", "\n\n(The full article could not be loaded; the text above is the summary from %1$s.)", "\n\n（完整文章未能加载；上文为 %1$s 的摘要。）");
        add("article_load_failed", "Artikel belum dapat dimuat. Periksa koneksi internet Anda, lalu coba lagi.", "The article could not be loaded. Check your internet connection, then try again.", "文章加载失败。请检查您的网络连接，然后重试。");
        add("send_ct", "Kirim CT", "Send CT", "发送 CT");
        add("sendable_loading", "Saldo matang yang dapat dikirim: memuat…", "Mature balance available to send: loading…", "可发送的已成熟余额：加载中…");
        add("destination_address", "Alamat tujuan", "Destination address", "目标地址");
        add("paste", "Tempel", "Paste", "粘贴");
        add("pick_from_contacts", "Pilih dari kontak", "Choose from contacts", "从联系人中选择");
        add("save_as_contact", "Simpan jadi kontak", "Save as contact", "保存为联系人");
        add("clipboard_inserted", "Alamat dari papan klip telah dimasukkan. Periksa kembali sebelum mengirim.", "The address from your clipboard has been entered. Please check it again before sending.", "已填入剪贴板中的地址。发送前请再次核对。");
        add("clipboard_empty", "Papan klip kosong. Salin alamat tujuan terlebih dahulu.", "Your clipboard is empty. Copy the destination address first.", "剪贴板为空。请先复制目标地址。");
        add("amount", "Jumlah", "Amount", "金额");
        add("max", "Maks", "Max", "最大");
        add("scan_qr_address", "Scan QR alamat", "Scan address QR", "扫描地址二维码");
        add("send_now", "Kirim sekarang", "Send now", "立即发送");
        add("amount_invalid", "Masukkan jumlah dalam bentuk angka, maksimal 3 angka di belakang koma.", "Enter the amount as a number with at most 3 decimal places.", "请输入数字金额，小数点后最多 3 位。");
        add("destination_invalid", "Alamat tujuan belum valid. Periksa kembali setiap karakternya.", "The destination address is not valid. Please check every character.", "目标地址无效。请逐字核对。");
        add("insufficient_mature", "Saldo matang tidak cukup. %1$s masih belum matang (coinbase baru dapat dibelanjakan setelah 100 blok).", "Insufficient mature balance. %1$s is still immature (coinbase can only be spent after 100 blocks).", "已成熟余额不足。%1$s 仍未成熟（coinbase 需经过 100 个区块后才能花费）。");
        add("insufficient_balance", "Saldo tidak cukup.", "Insufficient balance.", "余额不足。");
        add("confirm_send", "Konfirmasi kirim", "Confirm send", "确认发送");
        add("confirm_send_msg", "Kirim %1$s CT ke alamat lengkap ini:\n%4$s\n\nBiaya jaringan: %2$s CT. Total dibayar: %3$s CT. Penerima menerima %1$s CT secara utuh.\n\nPeriksa setiap karakternya. Transaksi blockchain tidak dapat dibatalkan.", "Send %1$s CT to this full address:\n%4$s\n\nNetwork fee: %2$s CT. Total paid: %3$s CT. The recipient receives %1$s CT in full.\n\nCheck every character. Blockchain transactions cannot be reversed.", "将 %1$s CT 发送到以下完整地址：\n%4$s\n\n网络费用：%2$s CT。支付总额：%3$s CT。收款方将全额收到 %1$s CT。\n\n请逐字核对。区块链交易无法撤销。");
        add("yes_send", "Ya, kirim", "Yes, send", "是，发送");
        add("recipient_amount", "Jumlah diterima penerima", "Amount received by the recipient", "收款方收到的金额");
        add("total_paid", "Total dibayar", "Total paid", "支付总额");
        add("full_address", "Ke alamat lengkap", "To the full address", "发送到完整地址");
        add("confirm_send_warn", "Periksa setiap kelompok karakternya. Transaksi blockchain tidak dapat dibatalkan.", "Check every character group. Blockchain transactions cannot be reversed.", "请核对每一组字符。区块链交易无法撤销。");
        add("send_password_title", "Verifikasi kirim", "Verify this send", "确认发送");
        add("send_password_msg", "Masukkan kata sandi wallet untuk mengirim %1$s CT. Total dibayar %2$s CT termasuk biaya jaringan. Transaksi blockchain tidak dapat dibatalkan sesudah terkirim.", "Enter your wallet password to send %1$s CT. The total paid is %2$s CT including the network fee. Blockchain transactions cannot be reversed once sent.", "输入钱包密码以发送 %1$s CT。支付总额为 %2$s CT（含网络费用）。区块链交易发送后无法撤销。");
        add("tx_sign_failed", "Transaksi gagal ditandatangani. Coba lagi.", "The transaction could not be signed. Please try again.", "交易签名失败。请重试。");
        add("sending_node", "Mengirim ke node…", "Sending to the node…", "正在发送到节点…");
        add("tx_mempool", "Transaksi telah masuk ke mempool node dan menunggu blok penambang.", "Your transaction is in the node's mempool and is waiting for a miner's block.", "交易已进入节点内存池，正在等待矿工出块。");
        add("tx_rejected", "Node menolak transaksi ini. Periksa alamat dan saldo, lalu coba lagi.", "The node rejected this transaction. Check the address and balance, then try again.", "节点拒绝了此交易。请检查地址和余额，然后重试。");
        add("tx_unreachable", "Pengiriman gagal karena node tidak terjangkau. Periksa koneksi Anda, lalu coba lagi.", "Sending failed because the node could not be reached. Check your connection, then try again.", "因无法连接节点，发送失败。请检查您的网络连接，然后重试。");
        add("qr_inserted", "Alamat dari QR telah dimasukkan ke formulir pengiriman. Periksa kembali sebelum mengirim.", "The address from the QR code has been entered in the send form. Please check it again before sending.", "已将二维码中的地址填入发送表单。发送前请再次核对。");
        add("camera_permission_denied", "Izin kamera ditolak sehingga pemindaian QR tidak dapat dilakukan. Alamat dapat ditempel secara manual pada formulir pengiriman.", "Camera permission was denied, so QR scanning is unavailable. You can paste the address manually in the send form.", "相机权限已被拒绝，无法扫描二维码。您可以将地址手动粘贴到发送表单中。");
        add("scan_hint", "Arahkan kamera ke QR alamat CT", "Point the camera at the CT address QR code", "将相机对准 CT 地址二维码");
        add("camera_failed", "Kamera tidak dapat dibuka.", "The camera could not be opened.", "无法打开相机。");
        add("receive_ct", "Terima CT", "Receive CT", "接收 CT");
        add("receive_address_label", "Alamat penerima", "Recipient address", "收款地址");
        add("qr_desc", "QR alamat penerimaan CT Anda", "QR code for your CT receiving address", "您的 CT 收款地址二维码");
        add("receive_qr_msg", "Tunjukkan QR ini ke pengirim, atau salin alamatnya:\n\n%1$s", "Show this QR code to the sender, or copy the address:\n\n%1$s", "向发送方出示此二维码，或复制地址：\n\n%1$s");
        add("copy_address", "Salin alamat", "Copy address", "复制地址");
        add("qr_failed", "QR gagal dibuat. Salin alamat dari beranda.", "The QR code could not be created. Copy the address from the home screen.", "二维码生成失败。请从首页复制地址。");
        add("seed_phrase_12", "Frasa pemulihan 12 kata", "12-word recovery phrase", "12 词恢复短语");
        add("seed_subtitle", "Cadangan dan pemulihan wallet", "Wallet backup and recovery", "钱包备份与恢复");
        add("private_key", "Kunci privat", "Private key", "私钥");
        add("private_key_sub", "Salin hanya untuk cadangan pribadi", "Copy only for your private backup", "仅为个人备份复制");
        add("contacts_title", "Kontak alamat", "Address contacts", "地址联系人");
        add("contacts_sub", "Simpan nama dan alamat CT tujuan", "Save names and CT destination addresses", "保存名称和 CT 目标地址");
        add("biometric", "Biometrik", "Biometrics", "生物识别");
        add("wallet_password", "Kata sandi wallet", "Wallet password", "钱包密码");
        add("watch_address", "Alamat pantauan", "Watch-only addresses", "观察地址");
        add("watch_sub", "Pantau alamat pihak lain, tidak dapat mengirim", "Monitor other people's addresses; sending is not possible", "查看他人地址，无法发送");
        add("security_warn", "Frasa pemulihan dan kunci privat adalah kunci wallet Anda. Jangan pernah membagikannya kepada siapa pun, termasuk pihak yang mengaku sebagai admin.", "Your recovery phrase and private key are the keys to your wallet. Never share them with anyone, including anyone claiming to be an admin.", "恢复短语和私钥是您钱包的钥匙。切勿与任何人分享，包括自称管理员的人。");
        add("copy_private_key_title", "Salin kunci privat?", "Copy private key?", "复制私钥？");
        add("copy_private_key_msg", "Siapa pun yang memiliki kunci privat ini dapat mengambil isi wallet Anda. Jangan screenshot kunci privat. Papan klip dapat dibaca aplikasi lain. Lanjutkan hanya untuk cadangan pribadi.", "Anyone who has this private key can take the contents of your wallet. Do not take a screenshot of the private key. Other apps may read the clipboard. Continue only for a private backup.", "任何拥有此私钥的人都可以取走您钱包中的资产。不要截图私钥。其他应用可能读取剪贴板。仅在个人备份时继续。");
        add("yes_copy", "Ya, salin", "Yes, copy", "是，复制");
        add("private_key_copied", "Kunci privat tersalin. Jangan dibagikan.", "Private key copied. Do not share it.", "私钥已复制。请勿分享。");
        add("opening_wallet", "Membuka wallet…", "Opening wallet…", "正在打开钱包…");
        add("password_word", "Kata sandi", "Password", "密码");
        add("wrong_locked", "%1$s salah 5 kali. Wallet dikunci 5 menit.", "%1$s was entered incorrectly 5 times. The wallet is locked for 5 minutes.", "%1$s 输入错误 5 次。钱包已锁定 5 分钟。");
        add("wrong_attempts", "%1$s salah. Sisa percobaan: %2$s", "Incorrect %1$s. Attempts remaining: %2$s", "%1$s 不正确。剩余尝试次数：%2$s");
        add("old_pin_hint", "PIN 6 angka lama", "Old 6-digit PIN", "旧的 6 位 PIN");
        add("enter_password_title", "Masukkan kata sandi", "Enter your password", "输入密码");
        add("enter_old_pin_title", "Masukkan PIN lama", "Enter your old PIN", "输入旧 PIN");
        add("unlock_password_msg", "Kata sandi untuk membuka wallet Anda.", "Enter the password to open your wallet.", "输入密码以打开您的钱包。");
        add("unlock_old_pin_msg", "PIN 6 angka ini digunakan satu kali untuk membuka wallet lama Anda, setelah itu langsung diganti dengan kata sandi panjang dan PIN tidak digunakan lagi.", "This 6-digit PIN is used once to open your old wallet. It is then replaced immediately with a long password, and the PIN will no longer be used.", "此 6 位 PIN 仅用于打开您的旧钱包一次，之后将立即替换为长密码，PIN 将不再使用。");
        add("unlock_btn", "Buka", "Unlock", "解锁");
        add("old_pin_must_6", "PIN lama harus 6 angka.", "The old PIN must be 6 digits.", "旧 PIN 必须是 6 位数字。");
        add("enter_password_dot", "Masukkan kata sandi.", "Enter your password.", "请输入密码。");
        add("too_many_attempts", "Terlalu banyak percobaan salah. Coba lagi nanti.", "Too many incorrect attempts. Please try again later.", "错误尝试次数过多。请稍后再试。");
        add("new_password_hint", "Kata sandi baru, minimal 8 karakter", "New password, at least 8 characters", "新密码，至少 8 个字符");
        add("repeat_password", "Ulangi kata sandi", "Repeat the password", "再次输入密码");
        add("repeat_new_password", "Ulangi kata sandi baru", "Repeat the new password", "再次输入新密码");
        add("current_password", "Kata sandi saat ini", "Current password", "当前密码");
        add("create_wallet_password", "Buat kata sandi wallet", "Create a wallet password", "创建钱包密码");
        add("create_password_msg", "Kata sandi panjang ini merupakan kunci utama wallet Anda. Gunakan gabungan beberapa kata yang hanya Anda ketahui. Apabila terlupa, wallet hanya dapat dipulihkan menggunakan frasa pemulihan 12 kata.", "This long password is the main key to your wallet. Use a combination of several words that only you know. If you forget it, the wallet can only be recovered with the 12-word recovery phrase.", "此长密码是您钱包的主密钥。请使用只有您知道的多个词组合。如果忘记，只能使用 12 词恢复短语恢复钱包。");
        add("create_wallet_btn", "Buat wallet", "Create wallet", "创建钱包");
        add("password_saved", "Kata sandi tersimpan sebagai kunci utama wallet. Kekuatan: %1$s.", "Password saved as your wallet's main key. Strength: %1$s.", "密码已保存为钱包主密钥。强度：%1$s。");
        add("pin_to_password_title", "Ganti PIN menjadi kata sandi", "Replace your PIN with a password", "将 PIN 更换为密码");
        add("pin_to_password_msg", "PIN 6 angka dihilangkan. Buat kata sandi panjang sebagai kunci utama wallet Anda: gabungan beberapa kata yang hanya Anda ketahui. Setelah ini, PIN lama tidak dapat digunakan lagi. Apabila kata sandi terlupa, pulihkan menggunakan frasa pemulihan 12 kata.", "The 6-digit PIN is being removed. Create a long password as your wallet's main key: a combination of several words that only you know. After this, the old PIN can no longer be used. If you forget the password, recover the wallet with the 12-word recovery phrase.", "6 位 PIN 将被取消。请创建长密码作为钱包主密钥：使用只有您知道的多个词组合。此后旧 PIN 将无法再使用。如果忘记密码，请使用 12 词恢复短语恢复。");
        add("save_password_btn", "Simpan kata sandi", "Save password", "保存密码");
        add("change_wallet_password", "Ganti kata sandi wallet", "Change wallet password", "更改钱包密码");
        add("change_password_msg", "Masukkan kata sandi saat ini, lalu kata sandi baru. Biometrik dinonaktifkan terlebih dahulu dan dapat diaktifkan kembali setelahnya.", "Enter your current password, then a new password. Biometrics will be turned off first and can be enabled again afterwards.", "输入当前密码，然后输入新密码。生物识别将先被关闭，之后可以重新启用。");
        add("current_password_wrong", "Kata sandi saat ini salah.", "The current password is incorrect.", "当前密码不正确。");
        add("saving_password", "Menyimpan kata sandi baru…", "Saving the new password…", "正在保存新密码…");
        add("password_save_failed", "Kata sandi gagal disimpan. Kunci lama masih berlaku. Coba lagi.", "The password could not be saved. Your old key is still in effect. Please try again.", "密码保存失败。旧密钥仍然有效。请重试。");
        add("password_long_active", "Kata sandi panjang aktif. PIN 6 angka sudah tidak digunakan lagi.", "Long password active. The 6-digit PIN is no longer used.", "长密码已启用。6 位 PIN 不再使用。");
        add("password_changed", "Kata sandi wallet telah diganti.", "Your wallet password has been changed.", "钱包密码已更改。");
        add("password_too_short", "Kata sandi minimal %1$s karakter. Lebih panjang lebih aman, misalnya gabungan beberapa kata yang hanya Anda ketahui.", "Your password must be at least %1$s characters. Longer is safer, for example a combination of several words that only you know.", "密码至少需要 %1$s 个字符。越长越安全，例如使用只有您知道的多个词组合。");
        add("password_too_long", "Kata sandi terlalu panjang, maksimal %1$s karakter.", "Your password is too long; the maximum is %1$s characters.", "密码过长，最多 %1$s 个字符。");
        add("password_spaces_only", "Kata sandi tidak boleh hanya terdiri atas spasi.", "Your password cannot consist only of spaces.", "密码不能仅由空格组成。");
        add("password_digits_only", "Kata sandi tidak boleh hanya terdiri atas angka karena sama lemahnya dengan PIN. Gabungkan huruf dan angka atau gunakan beberapa kata.", "Your password cannot consist only of digits, as that is as weak as a PIN. Combine letters and numbers, or use several words.", "密码不能仅由数字组成，那与 PIN 一样弱。请组合字母和数字，或使用多个词。");
        add("password_mismatch", "Kata sandi dan konfirmasinya tidak sama. Masukkan kembali dengan cermat.", "The password and its confirmation do not match. Please enter them again carefully.", "密码与确认密码不一致。请仔细重新输入。");
        add("strength_weak", "Lemah", "Weak", "弱");
        add("strength_medium", "Sedang", "Medium", "中");
        add("strength_strong", "Kuat", "Strong", "强");
        add("new_password_label", "Kata sandi baru", "New password", "新密码");
        add("password_strength", "Kekuatan kata sandi: %1$s", "Password strength: %1$s", "密码强度：%1$s");
        add("show_secret", "Tampilkan kata sandi", "Show password", "显示密码");
        add("hide_secret", "Sembunyikan kata sandi", "Hide password", "隐藏密码");
        add("accounts_title", "Akun", "Accounts", "账户");
        add("accounts_sub", "Ganti akun atau buat akun baru dari frasa pemulihan yang sama.", "Switch accounts or create a new account from the same recovery phrase.", "切换账户，或使用同一恢复短语创建新账户。");
        add("login_wallet", "Login CTWallet", "Log in to CTWallet", "登录 CTWallet");
        add("welcome_back", "Selamat datang kembali", "Welcome back", "欢迎回来");
        add("ack_password", "Saya paham CTWallet tidak dapat memulihkan kata sandi ini untuk saya. Frasa pemulihan 12 kata adalah satu-satunya cara memulihkan wallet.", "I understand CTWallet cannot recover this password for me. The 12-word recovery phrase is the only way to recover the wallet.", "我理解 CTWallet 无法为我恢复此密码。12 词恢复短语是恢复钱包的唯一方式。");
        add("reveal_seed", "Tampilkan frasa pemulihan", "Reveal recovery phrase", "显示恢复短语");
        add("hide_seed", "Sembunyikan frasa pemulihan", "Hide recovery phrase", "隐藏恢复短语");
        add("copy_seed", "Salin frasa pemulihan", "Copy recovery phrase", "复制恢复短语");
        add("copy_seed_title", "Salin frasa pemulihan?", "Copy recovery phrase?", "复制恢复短语？");
        add("copy_seed_msg", "Siapa pun yang memiliki 12 kata ini dapat mengambil isi wallet Anda. Papan klip dapat dibaca aplikasi lain, jadi jangan menempelkannya ke chat, catatan awan, atau situs apa pun. Frasa akan ditandai sensitif dan dihapus otomatis dari papan klip setelah 60 detik. Lanjutkan hanya untuk cadangan pribadi yang aman.", "Anyone who has these 12 words can take the contents of your wallet. Other apps may read the clipboard, so do not paste it into chat, cloud notes, or any website. The phrase will be marked sensitive and automatically removed from the clipboard after 60 seconds. Continue only for a secure private backup.", "任何拥有这 12 个词的人都可以取走您钱包中的资产。其他应用可能读取剪贴板，因此不要将其粘贴到聊天、云笔记或任何网站。短语将被标记为敏感内容，并在 60 秒后自动从剪贴板中删除。仅在安全的个人备份时继续。");
        add("seed_copied", "Frasa pemulihan tersalin. Jangan dibagikan.", "Recovery phrase copied. Do not share it.", "恢复短语已复制。请勿分享。");
        add("word_n", "Kata ke-%1$s", "Word %1$s", "第 %1$s 个词");
        add("seed_confirm_wrong_retry", "Kata konfirmasi salah. Periksa catatan Anda lalu coba lagi.", "The confirmation words are incorrect. Check your note and try again.", "确认词不正确。请检查您的记录后重试。");
        add("watch_mode_item", "Mode pantauan · %1$s  ·  %2$s  ·  %3$s", "Watch-only · %1$s  ·  %2$s  ·  %3$s", "观察模式 · %1$s  ·  %2$s  ·  %3$s");
        add("add_watch_address", "+ Tambah alamat pantauan", "+ Add watch-only address", "+ 添加观察地址");
        add("add_watch_title", "Tambah alamat pantauan", "Add watch-only address", "添加观察地址");
        add("watch_menu_msg", "Alamat yang hanya dipantau: lihat saldo dan riwayat, tidak dapat mengirim karena kunci privatnya tidak terdapat pada wallet ini.", "Watch-only addresses let you view the balance and history. Sending is not possible because their private keys are not in this wallet.", "观察地址仅用于查看余额和记录。因其私钥不在此钱包中，无法发送。");
        add("watch_none_suffix", "\n\nBelum ada alamat pantauan.", "\n\nNo watch-only addresses yet.", "\n\n暂无观察地址。");
        add("watch_name_hint", "Nama pantauan, misalnya Penambang rekan", "Watch-only name, for example Partner's miner", "观察名称，例如 伙伴的矿机");
        add("other_ct_hint", "Alamat CT orang lain…", "Someone else's CT address…", "他人的 CT 地址…");
        add("add_watch_msg", "Alamat ini hanya dipantau. Saldo dan riwayatnya dapat dilihat, tetapi tidak dapat mengirim dari alamat ini.", "This address is watch-only. Its balance and history can be viewed, but you cannot send from it.", "此地址仅供观察。可以查看其余额和记录，但无法从此地址发送。");
        add("watch_btn", "Pantau", "Watch", "观察");
        add("watch_saved", "Alamat pantauan tersimpan (mode pantauan).", "Watch-only address saved (watch-only mode).", "观察地址已保存（观察模式）。");
        add("watch_detail_header", "MODE PANTAUAN · hanya dipantau, tidak dapat mengirim\n\n", "WATCH-ONLY MODE · viewing only, sending is not possible\n\n", "观察模式 · 仅可查看，无法发送\n\n");
        add("mature_balance_line", "Saldo matang: %1$s", "Mature balance: %1$s", "已成熟余额：%1$s");
        add("immature_line", "\nBelum matang: %1$s (coinbase, 100 blok)", "\nImmature: %1$s (coinbase, 100 blocks)", "\n未成熟：%1$s（coinbase，100 个区块）");
        add("total_line", "\nTotal: %1$s", "\nTotal: %1$s", "\n总计：%1$s");
        add("history_line", "\n\nRiwayat:", "\n\nHistory:", "\n\n记录：");
        add("no_tx_address", "\nBelum ada transaksi di alamat ini.", "\nNo transactions at this address yet.", "\n此地址暂无交易。");
        add("and_more", "\n…dan %1$s lagi", "\n…and %1$s more", "\n…还有 %1$s 条");
        add("from_addr", " · dari %1$s", " · from %1$s", " · 来自 %1$s");
        add("to_addr", " · ke %1$s", " · to %1$s", " · 至 %1$s");
        add("watch_mode_title", "Mode pantauan · %1$s", "Watch-only · %1$s", "观察模式 · %1$s");
        add("delete_watch", "Hapus pantauan", "Remove watch-only address", "删除观察地址");
        add("watch_address_copied", "Alamat pantauan tersalin", "Watch-only address copied", "观察地址已复制");
        add("watch_deleted", "Pantauan %1$s dihapus.", "Watch-only address %1$s removed.", "观察地址 %1$s 已删除。");
        add("watch_name_required", "Masukkan nama pantauan, maksimal %1$s karakter.", "Enter a watch-only name, up to %1$s characters.", "请输入观察名称，最多 %1$s 个字符。");
        add("ct_address_invalid", "Alamat CT tidak valid.", "The CT address is not valid.", "CT 地址无效。");
        add("watch_own_address", "Alamat tersebut adalah alamat wallet Anda sendiri, bukan alamat pantauan. Mode pantauan untuk alamat pihak lain yang hanya dipantau.", "That is your own wallet address, not a watch-only address. Watch-only mode is for other people's addresses that you only monitor.", "这是您自己的钱包地址，不是观察地址。观察模式适用于仅查看的他人地址。");
        add("watch_already", "Alamat ini sudah dipantau sebagai %1$s.", "This address is already watched as %1$s.", "此地址已作为 %1$s 被观察。");
        add("watch_name_taken", "Nama pantauan %1$s sudah dipakai.", "The watch-only name %1$s is already in use.", "观察名称 %1$s 已被使用。");
        add("watch_full", "Pantauan sudah penuh (%1$s).", "Watch-only list is full (%1$s).", "观察列表已满（%1$s）。");
        add("bio_status_active", "Aktif · sentuh sensor untuk membuka, kata sandi tetap dapat digunakan", "Active · touch the sensor to unlock; your password still works", "已启用 · 触摸传感器解锁；密码仍可使用");
        add("bio_status_inactive", "Belum aktif · ketuk untuk mengaktifkan", "Not active · tap to enable", "未启用 · 点击启用");
        add("bio_status_unavailable", "Tidak tersedia pada perangkat ini · gunakan kata sandi", "Not available on this device · use your password", "此设备不支持 · 请使用密码");
        add("bio_enable_title", "Aktifkan biometrik?", "Enable biometrics?", "启用生物识别？");
        add("bio_enable_msg", "Buka wallet menggunakan sidik jari atau wajah tanpa mengetik kata sandi setiap kali. Kata sandi panjang tetap menjadi kunci utama dan selalu dapat digunakan.", "Open your wallet with your fingerprint or face instead of typing your password every time. Your long password remains the main key and can always be used.", "使用指纹或面部打开钱包，无需每次输入密码。长密码仍是主密钥，并且始终可以使用。");
        add("bio_enabled_next", "Biometrik aktif. Buka wallet berikutnya menggunakan sidik jari atau wajah.", "Biometrics enabled. Next time, open your wallet with your fingerprint or face.", "生物识别已启用。下次请使用指纹或面部打开钱包。");
        add("bio_enable_failed", "Biometrik gagal diaktifkan pada perangkat ini. Gunakan kata sandi.", "Biometrics could not be enabled on this device. Use your password.", "此设备无法启用生物识别。请使用密码。");
        add("bio_disable_title", "Matikan biometrik?", "Turn off biometrics?", "关闭生物识别？");
        add("bio_disable_msg", "Wallet hanya dapat dibuka menggunakan kata sandi.", "The wallet can then only be opened with your password.", "之后只能使用密码打开钱包。");
        add("bio_disable_btn", "Matikan", "Turn off", "关闭");
        add("bio_disabled", "Biometrik dimatikan.", "Biometrics turned off.", "生物识别已关闭。");
        add("bio_not_enrolled", "Perangkat ini tidak memiliki biometrik yang terdaftar. Daftarkan sidik jari atau wajah pada Pengaturan perangkat terlebih dahulu. Wallet tetap dapat dibuka menggunakan kata sandi.", "This device has no biometrics enrolled. Enroll a fingerprint or face in your device Settings first. You can still open the wallet with your password.", "此设备未注册生物识别。请先在设备设置中注册指纹或面部。您仍可使用密码打开钱包。");
        add("bio_enabled_short", "Biometrik aktif.", "Biometrics enabled.", "生物识别已启用。");
        add("bio_unavailable", "Biometrik tidak tersedia.", "Biometrics are not available.", "生物识别不可用。");
        add("bio_reenable", "Biometrik perlu diaktifkan ulang dari menu Keamanan.", "Biometrics need to be enabled again from the Security menu.", "需要在安全菜单中重新启用生物识别。");
        add("bio_failed_password", "Biometrik gagal. Gunakan kata sandi.", "Biometric authentication failed. Use your password.", "生物识别失败。请使用密码。");
        add("bio_unlock_failed", "Biometrik gagal membuka wallet. Gunakan kata sandi.", "Biometrics could not open the wallet. Use your password.", "生物识别无法打开钱包。请使用密码。");
        add("bio_prompt_title", "Buka CTWallet", "Open CTWallet", "打开 CTWallet");
        add("bio_prompt_subtitle", "Sentuh sensor sidik jari atau hadapkan wajah", "Touch the fingerprint sensor or look at the camera", "触摸指纹传感器或面向相机");
        add("bio_prompt_password", "Masukkan kata sandi", "Enter password", "输入密码");
        add("bio_fingerprint_msg", "Sentuh sensor sidik jari untuk membuka wallet.", "Touch the fingerprint sensor to open your wallet.", "触摸指纹传感器以打开钱包。");
        add("bio_fingerprint_retry", "Sidik jari tidak dikenali. Coba lagi atau masukkan kata sandi.", "Fingerprint not recognized. Try again or enter your password.", "指纹无法识别。请重试或输入密码。");
        add("add_contact_item", "+ Tambah kontak", "+ Add contact", "+ 添加联系人");
        add("no_contacts_msg", "Belum ada kontak. Simpan alamat CT tujuan untuk menghindari kesalahan pengetikan.", "No contacts yet. Save CT destination addresses to avoid typing mistakes.", "暂无联系人。保存 CT 目标地址可避免输入错误。");
        add("send_to_contact", "Kirim ke kontak ini", "Send to this contact", "发送给此联系人");
        add("delete_contact", "Hapus kontak", "Delete contact", "删除联系人");
        add("address_inserted_name", "Alamat %1$s telah dimasukkan ke formulir pengiriman.", "%1$s's address has been entered in the send form.", "已将 %1$s 的地址填入发送表单。");
        add("address_copied_name", "Alamat %1$s tersalin", "%1$s's address copied", "%1$s 的地址已复制");
        add("contact_deleted", "Kontak %1$s dihapus.", "Contact %1$s deleted.", "联系人 %1$s 已删除。");
        add("no_contacts_send", "Belum ada kontak. Simpan melalui menu Keamanan › Kontak alamat.", "No contacts yet. Save one via Security › Address contacts.", "暂无联系人。请通过 安全 › 地址联系人 保存。");
        add("choose_contact", "Pilih kontak", "Choose a contact", "选择联系人");
        add("contact_name_hint", "Nama kontak", "Contact name", "联系人名称");
        add("ct_address_hint", "Alamat CT…", "CT address…", "CT 地址…");
        add("add_contact", "Tambah kontak", "Add contact", "添加联系人");
        add("contact_saved", "Kontak tersimpan.", "Contact saved.", "联系人已保存。");
        add("contact_name_required", "Masukkan nama kontak, maksimal %1$s karakter.", "Enter a contact name, up to %1$s characters.", "请输入联系人名称，最多 %1$s 个字符。");
        add("contact_address_invalid", "Alamat CT kontak tidak valid.", "The contact's CT address is not valid.", "联系人的 CT 地址无效。");
        add("contact_already", "Alamat ini sudah ada di kontak sebagai %1$s.", "This address is already in your contacts as %1$s.", "此地址已作为联系人 %1$s 存在。");
        add("contact_name_taken", "Nama kontak %1$s sudah dipakai.", "The contact name %1$s is already in use.", "联系人名称 %1$s 已被使用。");
        add("contacts_full", "Kontak sudah penuh (%1$s).", "Contacts are full (%1$s).", "联系人已满（%1$s）。");
        add("multi_account", "Multi-akun", "Multiple accounts", "多账户");
        add("multi_account_msg", "Multi-akun berasal dari satu frasa pemulihan yang sama, setiap akun memiliki alamat yang berbeda. Wallet Anda belum memiliki frasa pemulihan, buat atau pulihkan terlebih dahulu melalui menu Keamanan › Frasa pemulihan.", "Multiple accounts come from the same recovery phrase, and each account has a different address. Your wallet does not have a recovery phrase yet; create or restore one first via Security › Recovery phrase.", "多账户来自同一恢复短语，每个账户的地址不同。您的钱包尚无恢复短语，请先通过 安全 › 恢复短语 创建或恢复。");
        add("go_seed_menu", "Ke menu frasa pemulihan", "Go to recovery phrase", "前往恢复短语");
        add("loading_accounts", "Memuat daftar akun…", "Loading your accounts…", "正在加载账户列表…");
        add("seed_cannot_open", "Frasa pemulihan tidak dapat dibuka.", "The recovery phrase could not be opened.", "无法打开恢复短语。");
        add("wallet_data_damaged", "Data wallet rusak dan tidak dapat dibuka. Pulihkan menggunakan frasa pemulihan 12 kata melalui menu Keamanan › Frasa pemulihan.", "The wallet data is damaged and could not be opened. Restore it with your 12-word recovery phrase via Security › Recovery phrase.", "钱包数据已损坏，无法打开。请通过 安全 › 恢复短语 使用您的 12 词恢复短语恢复。");
        add("new_account_item", "+ Akun baru", "+ New account", "+ 新账户");
        add("choose_account_msg", "Semua akun berasal dari frasa pemulihan yang sama. Saldo yang ditampilkan adalah saldo matang setiap akun.", "All accounts come from the same recovery phrase. The balances shown are each account's mature balance.", "所有账户都来自同一恢复短语。显示的余额为每个账户的已成熟余额。");
        add("switching_account", "Mengaktifkan Akun %1$s…", "Activating Account %1$s…", "正在启用账户 %1$s…");
        add("account_active", "Akun %1$s telah aktif · %2$s", "Account %1$s is now active · %2$s", "账户 %1$s 已启用 · %2$s");
        add("seed_phrase", "Frasa pemulihan", "Recovery phrase", "恢复短语");
        add("view_seed", "Lihat frasa pemulihan", "View recovery phrase", "查看恢复短语");
        add("restore_other_seed", "Pulihkan dari frasa pemulihan lain", "Restore from another recovery phrase", "从其他恢复短语恢复");
        add("create_new_seed", "Buat frasa pemulihan baru (alamat baru)", "Create a new recovery phrase (new address)", "创建新的恢复短语（新地址）");
        add("restore_seed", "Pulihkan dari frasa pemulihan", "Restore from recovery phrase", "从恢复短语恢复");
        add("keep_old_wallet", "Tetap menggunakan wallet lama", "Keep using the old wallet", "继续使用旧钱包");
        add("has_seed_msg", "Wallet ini sudah memiliki frasa pemulihan.", "This wallet already has a recovery phrase.", "此钱包已有恢复短语。");
        add("old_wallet_seed_msg", "Wallet lama Anda tetap dapat digunakan dan dananya tidak hilang. Frasa pemulihan baru membuat alamat baru; dana pada alamat lama tetap berada di alamat tersebut dan dapat Anda kirim sendiri ke alamat baru apabila dikehendaki.", "Your old wallet can still be used and its funds are not lost. A new recovery phrase creates a new address; funds at the old address stay there, and you can send them to the new address yourself if you wish.", "您的旧钱包仍可使用，资金不会丢失。新的恢复短语会创建新地址；旧地址中的资金仍留在旧地址，如有需要您可以自行发送到新地址。");
        add("your_seed_title", "Frasa pemulihan Anda", "Your recovery phrase", "您的恢复短语");
        add("seed_write_note", "\n\nTulis di kertas. Jangan screenshot, jangan bagikan. Siapa pun yang memiliki 12 kata ini dapat mengambil isi wallet.", "\n\nWrite it on paper. Do not take a screenshot and do not share it. Anyone who has these 12 words can take the contents of your wallet.", "\n\n请写在纸上。不要截图，不要分享。任何拥有这 12 个词的人都可以取走钱包中的资产。");
        add("write_seed_title", "Catat 12 kata ini", "Write down these 12 words", "记录这 12 个词");
        add("write_seed_note", "\n\nTulis di kertas sekarang. Jangan screenshot, jangan simpan di chat. Apabila catatan ini hilang dan perangkat rusak, wallet tidak dapat dipulihkan.", "\n\nWrite them on paper now. Do not take a screenshot and do not store them in chat. If this note is lost and the device breaks, the wallet cannot be recovered.", "\n\n请立即写在纸上。不要截图，不要保存在聊天中。如果记录丢失且设备损坏，钱包将无法恢复。");
        add("recorded_btn", "Sudah dicatat", "I have written it down", "已记录");
        add("seed_confirm_hint", "kata ke-%1$s lalu kata ke-%2$s, pisah spasi", "word %1$s then word %2$s, separated by a space", "第 %1$s 个词和第 %2$s 个词，用空格分隔");
        add("confirm_note_title", "Konfirmasi catatan", "Confirm your note", "确认记录");
        add("seed_confirm_msg", "Ketik kata ke-%1$s dan kata ke-%2$s dari catatan Anda.", "Type word %1$s and word %2$s from your note.", "输入您记录中的第 %1$s 个词和第 %2$s 个词。");
        add("seed_confirm_wrong", "Kata konfirmasi salah. Frasa pemulihan belum diaktifkan. Coba lagi melalui menu frasa pemulihan.", "The confirmation words are incorrect. The recovery phrase has not been activated. Try again from the recovery phrase menu.", "确认词不正确。恢复短语尚未启用。请通过恢复短语菜单重试。");
        add("restore_seed_hint", "12 kata frasa pemulihan, pisahkan dengan spasi", "12 recovery phrase words, separated by spaces", "12 个恢复短语词，用空格分隔");
        add("restore_wallet_title", "Pulihkan wallet", "Restore wallet", "恢复钱包");
        add("restore_wallet_msg", "Masukkan 12 kata frasa pemulihan. Alamat wallet akan berganti ke alamat dari frasa pemulihan ini; dana di alamat sebelumnya tetap di alamat itu.", "Enter the 12 recovery phrase words. The wallet address will change to the address from this recovery phrase; funds at the previous address remain there.", "输入 12 个恢复短语词。钱包地址将变更为此恢复短语的地址；原地址中的资金仍留在原地址。");
        add("restore_btn", "Pulihkan", "Restore", "恢复");
        add("seed_invalid", "Frasa pemulihan tidak valid. Periksa kembali kata dan urutannya.", "The recovery phrase is not valid. Please check the words and their order.", "恢复短语无效。请检查词语及其顺序。");
        add("activating_seed", "Mengaktifkan alamat dari frasa pemulihan…", "Activating the recovery phrase address…", "正在启用恢复短语地址…");
        add("seed_active", "Alamat frasa pemulihan aktif: %1$s", "Recovery phrase address active: %1$s", "恢复短语地址已启用：%1$s");
        add("seed_old_address_note", "\nAlamat lama %1$s tetap ada; kirim dananya ke alamat baru bila mau pindah.", "\nYour old address %1$s still exists; send its funds to the new address if you want to move them.", "\n您的旧地址 %1$s 仍然存在；如需转移，请将其资金发送到新地址。");
        add("confirm_password_title", "Konfirmasi kata sandi", "Confirm your password", "确认密码");
        add("confirm_password_msg", "Masukkan kata sandi wallet untuk melanjutkan. Ini mencegah orang yang memegang perangkat yang sedang terbuka melihat frasa pemulihan atau kunci privat Anda.", "Enter your wallet password to continue. This prevents anyone holding your unlocked device from viewing your recovery phrase or private key.", "输入钱包密码以继续。这可以防止任何拿到您已解锁设备的人查看您的恢复短语或私钥。");
        add("seed_replace_title", "Ganti alamat wallet?", "Replace the wallet address?", "更换钱包地址？");
        add("seed_replace_msg", "Alamat aktif akan berganti dari:\n%1$s\n(saldo matang %2$s)\nke alamat frasa pemulihan:\n%3$s\n\nKunci alamat lama akan ditimpa di perangkat ini. Dana di alamat lama hanya dapat dipindahkan apabila Anda sudah mengirimnya ke alamat baru atau sudah mencadangkan kunci privat/frasa pemulihan alamat lama. Lanjutkan hanya apabila Anda sudah melakukannya.", "The active address will change from:\n%1$s\n(mature balance %2$s)\nto the recovery phrase address:\n%3$s\n\nThe old address key will be overwritten on this device. Funds at the old address can only be moved if you have already sent them to the new address or backed up the old address's private key/recovery phrase. Continue only if you have done so.", "当前地址将从：\n%1$s\n（已成熟余额 %2$s）\n变更为恢复短语地址：\n%3$s\n\n旧地址的密钥将在此设备上被覆盖。只有当您已将旧地址资金发送到新地址，或已备份旧地址的私钥/恢复短语时，才能转移旧地址的资金。仅在您已完成上述操作时继续。");
        add("seed_replace_btn", "Ya, ganti alamat", "Yes, replace address", "是，更换地址");
        add("cancelled_no_change", "Dibatalkan. Tidak ada data yang diubah.", "Cancelled. No data was changed.", "已取消。未更改任何数据。");
        add("cancelled_still_locked", "Dibatalkan. Wallet tetap terkunci dan tidak ada data yang diubah. Buka kembali aplikasi untuk mencoba lagi.", "Cancelled. The wallet remains locked and no data was changed. Reopen the app to try again.", "已取消。钱包仍处于锁定状态，未更改任何数据。重新打开应用可再次尝试。");
        add("cancelled_keep_pin", "Dibatalkan. PIN lama tetap berlaku dan tidak ada data yang diubah. Ganti kata sandi dapat dilakukan nanti dari menu Keamanan.", "Cancelled. Your old PIN remains in effect and no data was changed. You can change the password later from the Security menu.", "已取消。旧 PIN 仍然有效，未更改任何数据。之后可从安全菜单更改密码。");
        add("addr_source_paste", "Sumber: papan klip. Bandingkan alamat lengkap ini dengan sumber aslinya sebelum mengirim.", "Source: clipboard. Compare this full address with the original source before sending.", "来源：剪贴板。发送前请将此完整地址与原始来源核对。");
        add("addr_source_scan", "Sumber: scan QR. Periksa alamat dan jumlahnya sebelum mengirim.", "Source: QR scan. Check the address and amount before sending.", "来源：扫码。发送前请核对地址和金额。");
        add("addr_source_contact", "Sumber: kontak %1$s.", "Source: contact %1$s.", "来源：联系人 %1$s。");
        add("addr_invalid_paste", "Isi papan klip bukan alamat CT atau permintaan pembayaran yang sah, jadi tidak dimasukkan. Salin alamat lengkap dari sumber aslinya.", "The clipboard does not contain a valid CT address or payment request, so nothing was entered. Copy the full address from its original source.", "剪贴板中不是有效的 CT 地址或付款请求，因此未填入任何内容。请从原始来源复制完整地址。");
        add("addr_checksum_ok", "Alamat sah · checksum cocok", "Valid address · checksum matches", "地址有效 · 校验和匹配");
        add("addr_checksum_bad", "Alamat belum sah · periksa setiap karakter", "Address not valid yet · check every character", "地址尚无效 · 请逐字核对");
        add("clipboard_changed_title", "Papan klip berubah", "Clipboard changed", "剪贴板已改变");
        add("clipboard_changed_msg", "Alamat di papan klip sekarang berbeda dari alamat yang Anda tempel tadi. Ini bisa berarti aplikasi lain mengganti alamat salinan Anda. Pengiriman dibatalkan. Salin ulang alamat dari sumber aslinya, tempel lagi, lalu periksa alamat lengkapnya.", "The address now on your clipboard is different from the one you pasted earlier. Another app may have replaced your copied address. Sending has been cancelled. Copy the address again from its original source, paste it again, and check the full address.", "剪贴板中现在的地址与您刚才粘贴的不同。可能有其他应用替换了您复制的地址。发送已取消。请从原始来源重新复制地址，再次粘贴，并核对完整地址。");
        add("addr_similar_warn", "PERINGATAN: alamat ini mirip dengan %1$s di kontak/riwayat Anda (awal dan akhir sama) tetapi bukan alamat yang sama. Ini pola penipuan address poisoning. Pastikan ini memang tujuan yang benar.", "WARNING: this address looks like %1$s in your contacts/history (same beginning and end) but is not the same address. This is the address-poisoning scam pattern. Make sure this is really the right destination.", "警告：此地址与您联系人/记录中的 %1$s 相似（开头和结尾相同），但并非同一地址。这是地址投毒诈骗的典型手法。请确认这确实是正确的目标。");
        add("self_send_warn", "Alamat tujuan adalah alamat wallet Anda sendiri. Dana hanya berpindah ke diri sendiri dan tetap tercatat di blockchain.", "The destination is your own wallet address. The funds only move to yourself and are still recorded on the blockchain.", "目标地址是您自己的钱包地址。资金只是转给自己，仍会记录在区块链上。");
        add("confirm_send_full", "Jumlah diterima penerima: %1$s CT (%2$s li)\nBiaya jaringan: %3$s CT (%4$s li)\nTotal dibayar: %5$s CT (%6$s li)\n\nKe alamat lengkap:\n%7$s\n\n%8$s\n\nPeriksa setiap kelompok karakternya. Transaksi blockchain tidak dapat dibatalkan.", "Amount received by the recipient: %1$s CT (%2$s li)\nNetwork fee: %3$s CT (%4$s li)\nTotal paid: %5$s CT (%6$s li)\n\nTo the full address:\n%7$s\n\n%8$s\n\nCheck every character group. Blockchain transactions cannot be reversed.", "收款方收到的金额：%1$s CT（%2$s li）\n网络费用：%3$s CT（%4$s li）\n支付总额：%5$s CT（%6$s li）\n\n发送到完整地址：\n%7$s\n\n%8$s\n\n请核对每一组字符。区块链交易无法撤销。");
        add("receive_amount_hint", "Jumlah yang diminta (CT, boleh kosong)", "Requested amount (CT, optional)", "请求金额（CT，可选）");
        add("receive_make_qr", "Buat QR permintaan", "Create request QR", "生成请求二维码");
        add("receive_qr_amount_msg", "Tunjukkan QR ini ke pengirim. QR berisi alamat Anda dan jumlah %1$s CT yang Anda terima secara utuh; pengirim membayar biaya jaringan di atas jumlah tersebut:\n\n%2$s", "Show this QR code to the sender. It contains your address and the amount %1$s CT, which you receive in full; the sender pays the network fee on top of that amount:\n\n%2$s", "向发送方出示此二维码。其中包含您的地址和金额 %1$s CT，您将全额收到；发送方在此金额基础上另行支付网络费用：\n\n%2$s");
        add("qr_amount_inserted", "Alamat dan jumlah dari QR telah dimasukkan. Jumlah tersebut diterima penerima secara utuh; biaya jaringan ditambahkan di atasnya dan ditampilkan pada formulir. Periksa kembali keduanya sebelum mengirim.", "The address and amount from the QR code have been entered. That amount is received by the recipient in full; the network fee is added on top and shown in the form. Check both again before sending.", "已填入二维码中的地址和金额。该金额将由收款方全额收到；网络费用在其基础上另行添加，并显示在表单中。发送前请再次核对两者。");
        add("send_check_hint", "Tempel, pilih kontak, atau scan QR. Alamat dan jumlah dari QR/tempel selalu divalidasi; alamat yang tidak sah tidak akan dimasukkan.", "Paste, choose a contact, or scan a QR code. Addresses and amounts from QR/paste are always validated; an invalid address will not be entered.", "粘贴、选择联系人或扫码。二维码/粘贴的地址和金额始终会验证；无效地址不会被填入。");
        add("network_fee", "Biaya jaringan", "Network fee", "网络费用");
        add("fee_line", "Biaya jaringan: %1$s (%2$s li), ditambahkan di atas jumlah. Penerima menerima jumlah secara utuh.", "Network fee: %1$s (%2$s li), added on top of the amount. The recipient receives the amount in full.", "网络费用：%1$s（%2$s li），在金额基础上另行添加。收款方将全额收到该金额。");
        add("fee_total_line", "Biaya jaringan: %1$s (%2$s li) · Total dibayar: %3$s. Penerima menerima jumlah secara utuh.", "Network fee: %1$s (%2$s li) · Total paid: %3$s. The recipient receives the amount in full.", "网络费用：%1$s（%2$s li）· 支付总额：%3$s。收款方将全额收到该金额。");
        add("insufficient_balance_fee", "Saldo matang tidak cukup untuk jumlah ditambah biaya jaringan %1$s. Total yang dibutuhkan: %2$s.", "Insufficient mature balance for the amount plus the network fee of %1$s. Total required: %2$s.", "已成熟余额不足以支付金额加网络费用 %1$s。所需总额：%2$s。");
        add("history_fee", "Biaya jaringan %1$s", "Network fee %1$s", "网络费用 %1$s");
        add("fee_changed", "Biaya jaringan naik menjadi %1$s karena mempool node bertambah. Pengiriman dibatalkan agar total tidak berubah tanpa persetujuan Anda. Periksa total terbaru pada formulir, lalu kirim ulang.", "The network fee has risen to %1$s because the node's mempool has grown. Sending was cancelled so the total does not change without your approval. Check the updated total in the form, then send again.", "由于节点内存池增加，网络费用已升至 %1$s。为避免总额未经您批准而改变，发送已取消。请核对表单中的最新总额，然后重新发送。");
    }

    // Kode tidak dikenal/kosong jatuh ke Bahasa Indonesia (bahasa asal
    // wallet), tidak pernah membuat antarmuka kosong.
    public static String normalize(String code) {
        if (EN.equals(code) || ZH.equals(code)) return code;
        return ID;
    }
    public static void setLang(String code) { lang = normalize(code); }
    public static String getLang() { return lang; }
    public static int indexOf(String code) {
        String c = normalize(code);
        for (int i = 0; i < CODES.length; i++) if (CODES[i].equals(c)) return i;
        return 0;
    }
    // Nama bahasa ditulis dalam bahasanya sendiri agar selalu dikenali
    // pengguna, apa pun bahasa yang sedang aktif.
    public static String nativeName(String code) {
        switch (normalize(code)) {
            case EN: return "English";
            case ZH: return "简体中文";
            default: return "Bahasa Indonesia";
        }
    }
    public static Locale locale() {
        switch (lang) {
            case EN: return Locale.US;
            case ZH: return Locale.SIMPLIFIED_CHINESE;
            default: return new Locale("id", "ID");
        }
    }
    public static Set<String> keys() { return Collections.unmodifiableSet(TEXT.keySet()); }
    public static String[] entry(String key) {
        String[] v = TEXT.get(key);
        return v == null ? null : v.clone();
    }
    public static String t(String key) {
        String[] v = TEXT.get(key);
        if (v == null) return key;
        String s = v[indexOf(lang)];
        return s == null || s.isEmpty() ? v[0] : s;
    }
    // Templat memakai %1$s, %2$s, ... supaya urutan kata tiap bahasa
    // bebas; argumen yang kurang tidak boleh menjatuhkan antarmuka.
    public static String t(String key, Object... args) {
        String template = t(key);
        if (args == null || args.length == 0) return template;
        try {
            return String.format(locale(), template, args);
        } catch (Exception e) {
            return template;
        }
    }
}
