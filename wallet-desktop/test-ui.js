// ChineseTahil Core — CTWallet Desktop
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
"use strict";
// Tes statis antarmuka + Electron: tiga bahasa lengkap, tombol mata saldo,
// tulisan tegak, CSP, tanpa handler inline/prompt, salinan Windows sinkron.
const assert=require("assert");
const fs=require("fs");
const path=require("path");
const root=__dirname;
const read=p=>fs.readFileSync(path.join(root,p),"utf8");
const html=read("index.html"),app=read("app.js"),core=read("wallet-core.js");
const main=read("windows-build/app/main.js");
const pkg=JSON.parse(read("windows-build/package.json"));

// tulisan tegak, tanpa miring
assert.ok(html.includes("*{box-sizing:border-box;font-style:normal}"));
assert.ok(!/font-style\s*:\s*italic/.test(html));
assert.ok(!/<(em|i)[\s>]/.test(html));

// CSP ketat + script eksternal saja (tanpa inline)
assert.ok(html.includes("Content-Security-Policy"));
assert.ok(html.includes("default-src 'none'"));
assert.ok(html.includes("script-src 'self'"));
// Deteksi script inline diperkuat (temuan CodeQL js/bad-tag-filter):
// buang hanya tag script eksternal yang persis diizinkan, lalu tolak
// sisa kemunculan "<script" dalam varian apa pun (spasi, tab, newline,
// garis miring, atribut, huruf besar/kecil, tanpa penutup) dan juga
// penutup script liar. Regex lama hanya menangkap "<script>" polos.
function hasInlineScript(source){
 const allowed=new Set([
  '<script src="wallet-core.js"></script>',
  '<script src="app.js"></script>']);
 let rest=source;
 for(const tag of allowed)rest=rest.split(tag).join("");
 return /<\s*\/?\s*script(?=[\s/>])/i.test(rest);
}
assert.ok(!hasInlineScript(html),"script inline terdeteksi");
// Varian jahat wajib tertangkap; tag yang diizinkan wajib lolos.
for(const bad of["<script>alert(1)</script>","<script >alert(1)</script>",
 "<script\n>alert(1)</script>","<SCRIPT SRC=x>alert(1)</SCRIPT>",
 "<script/>","< script>alert(1)</ script>","</script>",
 '<script src="evil.js"></script>',"<script\tsrc = 'x'></script>"])
 assert.ok(hasInlineScript(bad),"varian script lolos: "+bad);
assert.ok(!hasInlineScript(
 '<script src="wallet-core.js"></script><script src="app.js"></script>'));
assert.ok(html.includes('<script src="wallet-core.js"></script>'));
assert.ok(html.includes('<script src="app.js"></script>'));

// tanpa handler inline / prompt (prompt tidak jalan di Electron) / eval
assert.ok(!/\son\w+\s*=\s*"/.test(html),"handler inline di html");
assert.ok(!/onclick\s*=\s*["'`]/.test(app),"onclick string di app.js");
assert.ok(!/\bprompt\s*\(/.test(app));
assert.ok(!/\beval\s*\(|new Function/.test(app+core));

// tombol mata saldo di Beranda + Kirim, persisten, menyembunyikan riwayat
for(const id of["eyeBtn","eyeBtnSend"])assert.ok(html.includes(`id="${id}"`),id);
assert.ok(app.includes('localStorage.getItem("ct_hide_balance")'));
assert.ok(app.includes('hideBalance?"****** CT"'));
assert.ok(app.includes('hideBalance?"****** CT":fmt(h.amount)'),"riwayat ikut disembunyikan");

// tiga bahasa: tombol, kamus lengkap dan set kunci identik
for(const lang of["id","en","zh"])
 assert.ok(html.includes(`data-lang="${lang}"`),lang);
function dictKeys(lang){
 const start=app.indexOf("\n"+lang+":{");
 assert.ok(start>=0,lang);
 const rest=app.slice(start+1);
 const end=lang==="zh"?rest.indexOf("}};"):rest.search(/\n(?:en|zh):\{/);
 const body=rest.slice(0,end);
 return new Set([...body.matchAll(/(?:^|[,{]\s*)([A-Za-z][A-Za-z0-9]*):"/gm)].map(m=>m[1]));
}
const keys={id:dictKeys("id"),en:dictKeys("en"),zh:dictKeys("zh")};
assert.ok(keys.id.size>90,"kamus id "+keys.id.size);
for(const lang of["en","zh"]){
 assert.deepStrictEqual([...keys[lang]].sort(),[...keys.id].sort(),
  "kunci i18n "+lang+" harus sama persis dengan id");
}
// semua kunci data-i18n* di HTML ada di kamus
for(const m of html.matchAll(/data-i18n(?:-ph|-alt|-aria)?="([A-Za-z]+)"/g))
 assert.ok(keys.id.has(m[1]),"kunci html hilang: "+m[1]);
// kunci dinamis penting ada di tiga bahasa
for(const k of["hideBalance","showBalance","restoreSeed","invalidSeed","seedWarning",
 "confirmPassword","pwMismatch","backupWallet","restoreBackup","amountHint","delete",
 "feeLabel","feeRecommended","feeFallback","feeNote","totalPaid","recipientReceives",
 "maxBtn","receiveFeeNote","rule6","historyFee"])
 for(const lang of["id","en","zh"])assert.ok(keys[lang].has(k),lang+"."+k);

// restore seed + cadangan + konfirmasi kata sandi terhubung di UI
for(const id of["seedInput","doSeedBtn","seedBox","seedWords","confirmPassword",
 "importPriv","backupBtn","backupFile","showSeedBtn"])
 assert.ok(html.includes(`id="${id}"`),id);
assert.ok(app.includes("derivePrivFromMnemonic"));
assert.ok(app.includes("generateMnemonic"));
assert.ok(app.includes("parseAmountLi"));
assert.ok(app.includes("validateChain"));
assert.ok(app.includes("isSafeHttpsUrl"));
// fee: diambil dari GET /fee node sebelum kirim, jatuh ke 1 li apa adanya,
// total amount+fee di formulir + konfirmasi, Maks = saldo - fee, riwayat fee
assert.ok(app.includes('NODE+"/fee"'),"fee dari endpoint node");
assert.ok(app.includes("parseFeeQuote"),"jawaban /fee divalidasi");
assert.ok(app.includes("feeFallback"),"keadaan jatuh ke fee minimum ditampilkan");
assert.ok(app.includes("amount+fee>state.spendable"),"cek saldo amount+fee");
assert.ok(app.includes("makeTx(wallet,to,amount,state.nonce,fee)"),"fee masuk transaksi");
assert.ok(app.includes("maxSendableLi(state.spendable,fee)"),"Maks = saldo - fee");
assert.ok(app.includes("h.fee"),"riwayat menampilkan fee");
assert.ok(core.includes("fee:tx.fee"),"digest memuat fee");
for(const id of["feeSummary","maxBtn"])assert.ok(html.includes(`id="${id}"`),id);
assert.ok(html.includes('data-i18n="rule6"'));
assert.ok(html.includes('data-i18n="receiveFeeNote"'));

// Electron: isolasi, navigasi dikunci, webview ditolak, izin ditolak
for(const needle of["contextIsolation: true","nodeIntegration: false","sandbox: true",
 "webSecurity: true","will-attach-webview","setPermissionRequestHandler",
 "setPermissionCheckHandler","requestSingleInstanceLock","will-download"])
 assert.ok(main.includes(needle),needle);
assert.ok(main.includes("url !== INDEX_URL"),"navigasi hanya index sendiri");
assert.ok(!main.includes("startsWith('file://')"),"file:// bebas harus hilang");

// salinan Windows sinkron persis dengan sumber + app.js ikut paket
assert.strictEqual(read("windows-build/app/index.html"),html,"index.html windows basi");
assert.strictEqual(read("windows-build/app/app.js"),app,"app.js windows basi");
assert.strictEqual(read("windows-build/app/wallet-core.js"),core,"wallet-core windows basi");
assert.ok(pkg.build.files.includes("app/app.js"));

// fitur setara Android: Ganti Akun, sinkron 15 detik, verifikasi kata
// sandi kirim, auto-lock 2 menit, QR terima panel putih
for(const id of["accountBtn","accountModal","accountList","accountCancel",
 "passwordModal","sendPassword","passwordYes","passwordCancel","recvQr"])
 assert.ok(html.includes(`id="${id}"`),id);
assert.ok(html.includes(".qrpanel{background:#fff"),"panel QR putih pekat");
for(const k of["switchAccount","accountN","chooseAccountMsg","newAccount",
 "loadingAccounts","multiAccountNoSeed","accountActive","verifyPasswordTitle",
 "verifyPasswordNote","verifyAndSend","autoLockRule","qrAlt"])
 for(const lang of["id","en","zh"])assert.ok(keys[lang].has(k),lang+"."+k);
assert.ok(app.includes("derivePrivFromMnemonic(sessionSeed,index)"),"turunan akun dari frasa sesi");
assert.ok(app.includes("accountCount<20"),"maks 20 akun");
assert.ok(app.includes("setInterval(syncChain,15000)"),"sinkron otomatis 15 detik");
assert.ok(app.includes('NODE+"/summary"'),"cek ringkasan sebelum muat rantai penuh");
assert.ok(app.includes("AUTO_LOCK_MS=120000"),"auto-lock 2 menit");
assert.ok(app.includes("sessionSeed=null"),"sesi dibersihkan saat kunci");
assert.ok(app.includes("await verifySendPassword()"),"verifikasi kata sandi sebelum kirim");
assert.ok(app.indexOf("await verifySendPassword()")<app.indexOf("makeTx(wallet,to,amount,state.nonce,fee)"),
 "verifikasi mendahului tanda tangan");
assert.ok(app.includes("qrMatrix(uri)"),"QR digambar dari matriks lokal");
assert.ok(core.includes("function qrMatrix"),"encoder QR lokal di inti");

console.log("DESKTOP WALLET UI OK ("+keys.id.size+" kunci i18n x3 bahasa)");
