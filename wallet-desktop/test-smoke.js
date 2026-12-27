// ChineseTahil Core — CTWallet Desktop
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
// Smoke test UI di Electron sungguhan (bukan node):
//   xvfb-run -a windows-build/node_modules/electron/dist/electron --no-sandbox --disable-gpu test-smoke.js
"use strict";
const {app,BrowserWindow}=require('electron');
const assert=require('assert');
app.whenReady().then(async()=>{
 const win=new BrowserWindow({show:false,webPreferences:{contextIsolation:true,nodeIntegration:false,sandbox:true}});
 const errors=[];
 win.webContents.on('console-message',(e,l,m)=>{if(l>=2)errors.push(m);});
 await win.loadFile(require('path').join(__dirname,'index.html'));
 const run=s=>win.webContents.executeJavaScript(s);
 await new Promise(r=>setTimeout(r,1500));
 const out=await run(`(async()=>{
  const $=id=>document.getElementById(id);const res={};
  localStorage.clear();location.reload();return 'reloaded';})()`);
 await new Promise(r=>setTimeout(r,1500));
 const res=await run(`(async()=>{
  const $=id=>document.getElementById(id);const r={};
  window.confirm=()=>true;
  // buat dompet dari seed
  document.querySelector('[data-p="keamanan"]').click();
  $('password').value='kata-sandi-panjang-123';
  $('confirmPassword').value='kata-sandi-panjang-123';
  $('ackPassword').checked=true;$('ackPassword').dispatchEvent(new Event('change'));
  $('authBtn').click();
  await new Promise(x=>setTimeout(x,2500));
  r.seedWords=$('seedWords').children.length;
  r.seedVisible=!$('seedBox').hidden;
  r.addr1=$('addr').textContent;
  $('seedSavedBtn').click();
  r.seedHiddenAfter=$('seedBox').hidden;
  // mata saldo
  $('eyeBtn').click();r.balMasked=$('bal').textContent;
  r.eyeLabel=$('eyeBtn').getAttribute('aria-label');
  $('eyeBtn').click();
  // tiga bahasa + jumlah tidak berubah
  document.querySelector('[data-p="kirim"]').click();
  $('amount').value='1,5';
  document.querySelector('[data-lang="en"]').click();
  r.navEn=document.querySelector('[data-p="beranda"]').textContent.trim();
  r.amountAfterEn=$('amount').value;
  document.querySelector('[data-lang="zh"]').click();
  r.navZh=document.querySelector('[data-p="beranda"]').textContent.trim();
  r.amountAfterZh=$('amount').value;
  r.hintZh=document.querySelector('[data-i18n="amountHint"]').textContent;
  document.querySelector('[data-lang="id"]').click();
  r.navId=document.querySelector('[data-p="beranda"]').textContent.trim();
  // kunci lalu buka salah/benar
  document.querySelector('[data-p="keamanan"]').click();
  $('authBtn').click(); // kunci
  $('password').value='salah-salah-salah';
  $('authBtn').click();
  await new Promise(x=>setTimeout(x,2500));
  r.wrongMsg=$('authMsg').textContent;
  $('password').value='kata-sandi-panjang-123';
  $('authBtn').click();
  await new Promise(x=>setTimeout(x,2500));
  r.addrUnlocked=$('addr').textContent;
  // pulihkan seed Android (abandon...about) menimpa
  document.querySelector('[data-p="keamanan"]').click();
  $('seedBtn').click();
  $('password').value='kata-sandi-baru-456';
  $('confirmPassword').value='kata-sandi-baru-456';
  $('ackPassword').checked=true;$('ackPassword').dispatchEvent(new Event('change'));
  $('seedInput').value='abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about';
  $('doSeedBtn').click();
  await new Promise(x=>setTimeout(x,2500));
  r.addrRestored=$('addr').textContent.split(' ').join('');
  r.fontStyle=getComputedStyle(document.body).fontStyle;
  r.vaultV=JSON.parse(localStorage.getItem('ct_vault')).v;
  r.vaultIter=JSON.parse(localStorage.getItem('ct_vault')).iter;
  return r;})()`);
 console.log(JSON.stringify(res,null,1));
 console.log('console errors:',errors);
 assert.strictEqual(res.seedWords,12);
 assert.strictEqual(res.seedVisible,true);
 assert.strictEqual(res.seedHiddenAfter,true);
 assert.ok(['****** CT','— CT'].includes(res.balMasked));assert.strictEqual(res.eyeLabel,'Tampilkan saldo');
 assert.strictEqual(res.amountAfterEn,'1,5');
 assert.strictEqual(res.amountAfterZh,'1,5');
 assert.strictEqual(res.addrUnlocked,res.addr1);
 assert.strictEqual(res.addrRestored,'CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94');
 assert.strictEqual(res.fontStyle,'normal');
 assert.strictEqual(res.vaultV,2);assert.strictEqual(res.vaultIter,600000);
 assert.ok(res.wrongMsg.length>0);

 // Fase 2: semua fitur dengan rantai fixture valid (genesis asli,
 // PoW difficulty 4, coinbase blok 1 ke alamat abandon...about matang
 // di tinggi 100) + pemulihan dari data rusak. Fixture diverifikasi
 // validateChainFull=true; dibuat sekali, bukan data jaringan live.
 await run('window.__ctFixtureBlocks='+JSON.stringify(
  JSON.parse(require('fs').readFileSync(
   require('path').join(__dirname,'test-chain-fixture.json'),'utf8')).blocks)+';true');
 const res2=await run(`(async()=>{
  const $=id=>document.getElementById(id);const r={};
  window.confirm=()=>true;window.alert=()=>{};
  const addr=$('addr').textContent.split(' ').join('');
  const blocks=window.__ctFixtureBlocks;
  let sentTx=null;
  window.fetch=async(url,opts)=>{
   if(String(url).endsWith('/tx')){sentTx=JSON.parse(opts.body);
    return new Response(JSON.stringify({ok:true}),{status:200});}
   if(String(url).endsWith('/chain'))
    return new Response(JSON.stringify({blocks}),{status:200});
   return new Response('<rss><channel></channel></rss>',{status:200});};
  $('refresh').click();
  await new Promise(x=>setTimeout(x,800));
  r.balance=$('bal').textContent;               // 50 CT matang (blok 0 di tinggi 100)
  r.height=$('stHeight').textContent;
  r.historyRows=document.querySelectorAll('#history li').length;
  // Ganti Akun: buat Akun 2 dari frasa sama, alamat beda, saldo sendiri,
  // lalu kembali ke Akun 1 (saldo fixture ada di Akun 1)
  $('accountBtn').click();
  await new Promise(x=>setTimeout(x,1500));
  r.accountRows=document.querySelectorAll('#accountList button').length;
  document.querySelector('[data-new-account]').click();
  await new Promise(x=>setTimeout(x,1500));
  r.account2Addr=$('addr').textContent.split(' ').join('');
  r.account2Btn=$('accountBtn').textContent;
  r.account2Bal=$('bal').textContent;
  $('accountBtn').click();
  await new Promise(x=>setTimeout(x,1500));
  document.querySelector('[data-account="0"]').click();
  await new Promise(x=>setTimeout(x,1500));
  r.backAccount1Addr=$('addr').textContent.split(' ').join('');
  r.backAccount1Bal=$('bal').textContent;
  // QR terima: kanvas panel putih berisi modul hitam, alamat berkelompok
  document.querySelector('[data-p="terima"]').click();
  $('recvAmount').value='1,5';$('recvAmount').dispatchEvent(new Event('input'));
  const qrCtx=$('recvQr').getContext('2d');
  const qrData=qrCtx.getImageData(0,0,570,570).data;
  let qrBlack=0,qrWhite=0;
  for(let i=0;i<qrData.length;i+=4){
   if(qrData[i]<40)qrBlack++;else if(qrData[i]>240)qrWhite++;}
  r.qrBlack=qrBlack;r.qrWhite=qrWhite;
  r.recvAddrGrouped=$('recvAddr').textContent;
  r.recvUri=$('recvUri').textContent;
  // kontak: tambah, pakai, hapus
  document.querySelector('[data-p="kontak"]').click();
  $('contactName').value='Uji <b>XSS</b>';
  $('contactAddr').value='CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94';
  $('addContact').click();
  await new Promise(x=>setTimeout(x,500));
  r.contactEscaped=!document.querySelector('#contacts b').innerHTML.includes('<b>XSS');
  document.querySelector('[data-use]').click();
  r.contactUsedTo=$('to').value;
  document.querySelector('[data-p="kontak"]').click();
  document.querySelector('[data-del-contact]').click();
  r.contactsAfterDelete=JSON.parse(localStorage.getItem('ct_contacts')).length;
  // pantauan: tambah + hapus
  document.querySelector('[data-p="pantauan"]').click();
  $('watchAddr').value='CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94';
  $('addWatch').click();
  await new Promise(x=>setTimeout(x,500));
  r.watchRows=document.querySelectorAll('#watchList li').length;
  document.querySelector('[data-del-watch]').click();
  r.watchAfterDelete=JSON.parse(localStorage.getItem('ct_watch')).length;
  // kirim 1,5 dalam bahasa Mandarin: harus 1500 li, nonce 0, low-S
  document.querySelector('[data-lang="zh"]').click();
  document.querySelector('[data-p="kirim"]').click();
  $('to').value='CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94';
  $('amount').value='1,5';
  $('sendBtn').click();
  await new Promise(x=>setTimeout(x,800));
  r.confirmShown=!$('confirmModal').hidden;
  $('confirmYes').click();
  await new Promise(x=>setTimeout(x,500));
  r.passwordShown=!$('passwordModal').hidden;
  $('passwordCancel').click();
  await new Promise(x=>setTimeout(x,500));
  r.cancelSent=sentTx!==null;
  // kirim lagi: kata sandi salah tidak mengirim, kata sandi benar mengirim
  $('sendBtn').click();
  await new Promise(x=>setTimeout(x,800));
  $('confirmYes').click();
  await new Promise(x=>setTimeout(x,500));
  $('sendPassword').value='salah-salah-salah';
  $('passwordYes').click();
  await new Promise(x=>setTimeout(x,3500));
  r.wrongPwSent=sentTx!==null;
  r.wrongPwMsg=$('passwordMsg').textContent;
  r.wrongPwModalOpen=!$('passwordModal').hidden;
  $('sendPassword').value='kata-sandi-baru-456';
  $('passwordYes').click();
  await new Promise(x=>setTimeout(x,3500));
  r.sentAmount=sentTx&&sentTx.amount;r.sentNonce=sentTx&&sentTx.nonce;
  r.sentLowS=sentTx&&BigInt('0x'+sentTx.sig[1])<=
   0x7FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF5D576E7357A4501DDFE92F46681B20A0n;
  r.sendMsg=$('sendMsg').textContent;
  // jumlah buruk ditolak di UI
  $('amount').value='1.000.000';sentTx=null;
  $('sendBtn').click();
  await new Promise(x=>setTimeout(x,500));
  r.badAmountSent=sentTx!==null;r.badAmountMsg=$('sendMsg').textContent;
  document.querySelector('[data-lang="id"]').click();
  // auto-lock 2 menit: majukan jam, sesi harus bersih ke layar kunci,
  // lalu buka lagi dengan kata sandi yang sama (akun tetap Akun 1)
  const realNow=Date.now;
  Date.now=()=>realNow()+121000;
  await new Promise(x=>setTimeout(x,1600));
  Date.now=realNow;
  r.autoLockedAddr=$('addr').textContent;
  r.autoLockedTitle=$('authTitle').textContent;
  $('password').value='kata-sandi-baru-456';
  $('authBtn').click();
  await new Promise(x=>setTimeout(x,2500));
  r.afterAutoLockAddr=$('addr').textContent.split(' ').join('');
  // lihat frasa: kata sandi salah ditolak, benar menampilkan 12 kata
  document.querySelector('[data-p="keamanan"]').click();
  $('password').value='salah-salah-salah';$('showSeedBtn').click();
  await new Promise(x=>setTimeout(x,7000));
  r.showSeedWrongHidden=$('seedBox').hidden;
  $('password').value='kata-sandi-baru-456';$('showSeedBtn').click();
  await new Promise(x=>setTimeout(x,7000));
  r.showSeedWords=$('seedWords').children.length;r.showSeedMsg=$('authMsg').textContent;r.showSeedHidden=$('seedBox').hidden;
  $('seedSavedBtn').click();
  return r;})()`);
 console.log(JSON.stringify(res2,null,1));
 assert.ok(res2.balance.includes('50'),res2.balance);
 assert.strictEqual(res2.height,'#100');
 assert.ok(res2.historyRows>=1);
 assert.strictEqual(res2.contactEscaped,true);
 assert.strictEqual(res2.contactUsedTo,'CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94');
 assert.strictEqual(res2.contactsAfterDelete,0);
 assert.strictEqual(res2.watchRows,1);
 assert.strictEqual(res2.watchAfterDelete,0);
 assert.strictEqual(res2.accountRows,2); // Akun 1 + tombol akun baru
 assert.notStrictEqual(res2.account2Addr,'CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94');
 assert.ok(res2.account2Btn.includes('2'),res2.account2Btn);
 assert.ok(res2.account2Bal.includes('0'),res2.account2Bal);
 assert.strictEqual(res2.backAccount1Addr,'CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94');
 assert.ok(res2.backAccount1Bal.includes('50'),res2.backAccount1Bal);
 assert.ok(res2.qrBlack>20000,'modul QR hitam '+res2.qrBlack);
 assert.ok(res2.qrWhite>100000,'panel QR putih '+res2.qrWhite);
 assert.ok(res2.recvAddrGrouped.includes(' '),'alamat berkelompok');
 assert.strictEqual(res2.recvUri,
  'chinesetahil:CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94?amount=1.500');
 assert.strictEqual(res2.confirmShown,true);
 assert.strictEqual(res2.passwordShown,true);
 assert.strictEqual(res2.cancelSent,false);
 assert.strictEqual(res2.wrongPwSent,false);
 assert.ok(res2.wrongPwMsg.length>0);
 assert.strictEqual(res2.wrongPwModalOpen,true);
 assert.ok(!res2.autoLockedAddr.includes('CTLj'),res2.autoLockedAddr);
 assert.strictEqual(res2.afterAutoLockAddr,'CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94');
 assert.strictEqual(res2.sentAmount,1500);
 assert.strictEqual(res2.sentNonce,0);
 assert.strictEqual(res2.sentLowS,true);
 assert.strictEqual(res2.badAmountSent,false);
 assert.ok(res2.badAmountMsg.length>0);
 assert.strictEqual(res2.showSeedWrongHidden,true);
 assert.strictEqual(res2.showSeedWords,12);
 // Fase 3: crash recovery — penyimpanan rusak tidak boleh membuat aplikasi
 // blank; jalur pulihkan seed harus tetap bisa dipakai.
 await run(`localStorage.setItem('ct_contacts','{rusak');
  localStorage.setItem('ct_watch','bukan json');
  localStorage.setItem('ct_lang','xx');
  localStorage.setItem('ct_vault','{"v":2,"iter":999999999}');
  location.reload();'ok'`);
 await new Promise(r=>setTimeout(r,1800));
 const res3=await run(`(async()=>{
  const $=id=>document.getElementById(id);const r={};
  window.confirm=()=>true;
  r.navRendered=document.querySelector('[data-p="beranda"]').textContent.trim();
  document.querySelector('[data-p="keamanan"]').click();
  $('password').value='kata-sandi-apa-saja';$('authBtn').click();
  await new Promise(x=>setTimeout(x,600));
  r.corruptVaultMsg=$('authMsg').textContent;
  $('seedBtn').click();
  $('password').value='kata-sandi-pulih-789';
  $('confirmPassword').value='kata-sandi-pulih-789';
  $('ackPassword').checked=true;$('ackPassword').dispatchEvent(new Event('change'));
  $('seedInput').value='abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about';
  $('doSeedBtn').click();
  await new Promise(x=>setTimeout(x,2500));
  r.recoveredAddr=$('addr').textContent.split(' ').join('');
  return r;})()`);
 console.log(JSON.stringify(res3,null,1));
 assert.ok(res3.navRendered.length>0);
 assert.ok(res3.corruptVaultMsg.length>0);
 assert.strictEqual(res3.recoveredAddr,'CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94');
 console.log('console errors fase 2-3:',errors);
 console.log('SMOKE UI OK');
 app.exit(0);
}).catch(e=>{console.error(e);app.exit(1);});
