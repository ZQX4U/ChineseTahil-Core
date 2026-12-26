// ChineseTahil Core — CTWallet Desktop
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
"use strict";
const assert=require("assert");
const c=require("./wallet-core.js");
const txid=n=>n.toString(16).padStart(64,"0");
(async()=>{
 // --- vektor lama: alamat + tanda tangan identik implementasi Python node ---
 const w=await c.walletFromPriv(1n);
 assert.strictEqual(w.address,"CT2Qew9628up4XwNAGWsP66GfaBhicW973g");
 // vektor fee: digest SHA256d JSON kanonik memuat fee (dihitung ulang
 // independen dengan Python hashlib), skema persis sender, recipient,
 // amount, fee, nonce, pubkey, sig, txid; fee bawaan = minimum 1 li
 const tx=await c.makeTx(w,w.address,1000,0);
 assert.strictEqual(tx.fee,1);
 assert.deepStrictEqual(Object.keys(tx),
  ["sender","recipient","amount","fee","nonce","pubkey","sig","txid"]);
 assert.strictEqual(new TextDecoder().decode(c.canonicalTx(tx)),
  '{"amount":1000,"fee":1,"nonce":0,"pubkey":"'+w.pubHex
  +'","recipient":"'+w.address+'","sender":"'+w.address+'"}');
 assert.deepStrictEqual(tx.sig,[
  "c20f99267fbe0c6ab09e25c9d175dc0710e64664829ea90bda6009913a32ea1e",
  "5497d33aa8547d068388a7d31c7aaf48076a9f24f4a3bb80a26b8fc7b49b2b60"]);
 assert.strictEqual(tx.txid,"b0b37f3a89cc4783dee872588b12f03faeacdae0ac97757bba2cce0b7b9fd32b");
 const txFee10=await c.makeTx(w,w.address,1000,0,10);
 assert.strictEqual(txFee10.fee,10);
 assert.deepStrictEqual(txFee10.sig,[
  "1101ebe0be2ae44cbeffd82bc35ddeabb2ce0f08ac12dc5bc610bd2b9750b01f",
  "48f8d4ab3d3daeeba83f551d6e09df7b4fe6119a3cd91b9756f8b42c3a45fef2"]);
 assert.strictEqual(txFee10.txid,"8d783f89ca8e776a88f994292bcf39eec7de4b804f67fc3c905c436e80b349f6");
 assert.notStrictEqual(tx.txid,txFee10.txid,"fee mengubah digest/txid");
 assert.strictEqual(await c.validAddress(w.address),true);
 assert.strictEqual(await c.validAddress("CTtidakvalid"),false);
 assert.strictEqual(await c.validAddress(w.address.toLowerCase()),false);

 // --- makeTx menolak negatif/nol/overflow/pecahan/nonce buruk/alamat buruk ---
 for(const bad of[0,-1,-1000,1.5,NaN,Infinity,c.MAX_SUPPLY_LI+1,2**53])
  await assert.rejects(()=>c.makeTx(w,w.address,bad,0),/jumlah/,"amount "+bad);
 for(const bad of[-1,1.5,NaN])
  await assert.rejects(()=>c.makeTx(w,w.address,1000,bad),/nonce/,"nonce "+bad);
 await assert.rejects(()=>c.makeTx(w,"CTtidakvalid",1000,0),/penerima/);
 const maxTx=await c.makeTx(w,w.address,c.MAX_SUPPLY_LI-1,0,1);
 assert.strictEqual(maxTx.amount+maxTx.fee,c.MAX_SUPPLY_LI);
 // fee buruk ditolak: di bawah minimum konsensus 1 li, pecahan, overflow,
 // dan amount+fee melampaui suplai maksimum
 for(const bad of[0,-1,-1000,1.5,NaN,Infinity,c.MAX_SUPPLY_LI+1,"1",null])
  await assert.rejects(()=>c.makeTx(w,w.address,1000,0,bad),/biaya/,"fee "+bad);
 await assert.rejects(()=>c.makeTx(w,w.address,c.MAX_SUPPLY_LI,0,1),/biaya/);
 // tier rekomendasi menurut isi mempool (kebijakan node, bukan konsensus)
 for(const [mempool,fee]of[[0,1],[1,1],[99,1],[100,2],[299,2],[300,5],
  [599,5],[600,10],[601,10],[1000,10],[100000,10]])
  assert.strictEqual(c.recommendedFeeForMempool(mempool),fee,"mempool "+mempool);
 for(const bad of[-1,1.5,NaN,"100",null])
  assert.strictEqual(c.recommendedFeeForMempool(bad),null,"mempool buruk "+bad);
 assert.strictEqual(c.MIN_FEE_LI,1);
 // jawaban GET /fee yang sah diterima, yang menyimpang ditolak (jatuh ke 1 li)
 const tiers=[{min_mempool:0,fee:1},{min_mempool:100,fee:2},
  {min_mempool:300,fee:5},{min_mempool:600,fee:10}];
 assert.strictEqual(c.parseFeeQuote(
  {min_fee:1,recommended_fee:1,mempool:0,tiers}),1);
 assert.strictEqual(c.parseFeeQuote(
  {min_fee:1,recommended_fee:5,mempool:350,tiers}),5);
 assert.strictEqual(c.parseFeeQuote(
  {min_fee:1,recommended_fee:10,mempool:600,tiers:[[0,1],[100,2],[300,5],[600,10]]}),10);
 for(const bad of[null,42,"x",[],{ok:false},
  {min_fee:0,recommended_fee:1,mempool:0,tiers},
  {min_fee:1,recommended_fee:0,mempool:0,tiers},
  {min_fee:1,recommended_fee:1,mempool:700,tiers},
  {min_fee:1,recommended_fee:10,mempool:0,tiers},
  {min_fee:1,recommended_fee:2.5,mempool:100,tiers},
  {min_fee:1,recommended_fee:2,mempool:-1,tiers},
  {min_fee:1,recommended_fee:2,mempool:100,tiers:"bukan array"},
  {min_fee:1,recommended_fee:2,mempool:100,
   tiers:[{min_mempool:100,fee:99}]}])
  assert.strictEqual(c.parseFeeQuote(bad),null,JSON.stringify(bad));
 // Maks = saldo dapat digunakan - fee
 assert.strictEqual(c.maxSendableLi(50000,1),49999);
 assert.strictEqual(c.maxSendableLi(50000,10),49990);
 assert.strictEqual(c.maxSendableLi(1,1),0);
 assert.strictEqual(c.maxSendableLi(0,1),0);
 assert.strictEqual(c.maxSendableLi(50000,0),0);

 // --- pemisah desimal tiga bahasa: '.' dan ',' selalu desimal, jumlah sama ---
 for(const [text,li]of[["1,5",1500],["1.5",1500],["1.000",1000],["1,000",1000],
  ["0,001",1],["0.001",1],["2,25",2250],[" 2.25 ",2250],["50",50000],
  ["1000000",1000000000],["999999,999",999999999],["0,5",500]])
  assert.strictEqual(c.parseAmountLi(text),li,text);
 for(const bad of["0","0,0","0.000","-1","-0,5","+1","1.000.000","1,000,000",
  "1,000.5","1.000,5","1e3","0x10","1.",".5",",5","01","1 000","1.2345",
  "1000000.001","1000001","9999999999999","","abc","1..5","1,,5","NaN","Infinity"])
  assert.strictEqual(c.parseAmountLi(bad),null,JSON.stringify(bad));

 // --- seed BIP39 sama persis Android (vektor TestBip39.java) ---
 const m=await c.mnemonicFromEntropy(new Uint8Array(16));
 assert.strictEqual(m,"abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about");
 assert.strictEqual(await c.validMnemonic(m),true);
 assert.strictEqual(await c.validMnemonic(m.toUpperCase()),true);
 assert.strictEqual(await c.validMnemonic("  "+m.replace(/ /g,"  ")+" "),true);
 assert.strictEqual(await c.validMnemonic(m.replace("about","zoo")),false);
 assert.strictEqual(await c.validMnemonic(m+" abandon"),false);
 assert.strictEqual(await c.validMnemonic("bukan kata seed sama sekali ini hanya dua belas kata saja ya"),false);
 assert.strictEqual(Buffer.from(await c.seedFromMnemonic(m)).toString("hex"),
  "5eb00bbddcf069084889a8ab9155568165f5c453ccb85e70811aaed6f6da5fc19a5ac40b389cd370d086206dec8aa6c43daea6690f20ad3d8d48b2d2ce9e38e4");
 // alamat turunan dicetak TestBip39 Android: harus identik
 const derived=await c.walletFromPriv(await c.derivePrivFromMnemonic(m));
 assert.strictEqual(derived.address,"CTLjFxptfmpCxiMnYSQXxuyjP9evTL4iU94");
 const acct1=await c.walletFromPriv(await c.derivePrivFromMnemonic(m,1));
 assert.notStrictEqual(acct1.address,derived.address);
 await assert.rejects(()=>c.derivePrivFromMnemonic(m,20));
 await assert.rejects(()=>c.derivePrivFromMnemonic(m.replace("about","zoo")));
 const generated=await c.generateMnemonic();
 assert.strictEqual(await c.validMnemonic(generated),true);

 // --- vault v2 600k + blob v1 lama 210k tetap terbuka + utak-atik ditolak ---
 const blob=await c.encryptPriv("0".repeat(63)+"1","kata-sandi-uji-panjang");
 assert.strictEqual(JSON.parse(blob).v,2);
 assert.strictEqual(JSON.parse(blob).iter,600000);
 assert.strictEqual(await c.decryptPriv(blob,"kata-sandi-uji-panjang"),"0".repeat(63)+"1");
 await assert.rejects(()=>c.decryptPriv(blob,"kata-sandi-salah-panjang"));
 await assert.rejects(()=>c.encryptPriv("x","pendek"),/12/);
 const tampered=JSON.parse(blob);
 tampered.ct=(tampered.ct[0]==="A"?"B":"A")+tampered.ct.slice(1);
 await assert.rejects(()=>c.decryptPriv(JSON.stringify(tampered),"kata-sandi-uji-panjang"));
 const dos=JSON.parse(blob);dos.iter=999999999;
 await assert.rejects(()=>c.decryptPriv(JSON.stringify(dos),"kata-sandi-uji-panjang"),/tidak valid/);
 const badSalt=JSON.parse(blob);badSalt.salt=Buffer.from("pendek").toString("base64");
 await assert.rejects(()=>c.decryptPriv(JSON.stringify(badSalt),"kata-sandi-uji-panjang"),/tidak valid/);
 // blob v1 persis format lama
 const subtle=globalThis.crypto.subtle,enc=new TextEncoder();
 const salt=crypto.getRandomValues(new Uint8Array(16));
 const iv=crypto.getRandomValues(new Uint8Array(12));
 const base=await subtle.importKey("raw",enc.encode("kata-sandi-lama-123"),"PBKDF2",false,["deriveKey"]);
 const key=await subtle.deriveKey({name:"PBKDF2",salt,iterations:210000,hash:"SHA-256"},
  base,{name:"AES-GCM",length:256},false,["encrypt"]);
 const ct=await subtle.encrypt({name:"AES-GCM",iv},key,enc.encode("f".repeat(64)));
 const b64=b=>Buffer.from(b).toString("base64");
 const legacy=JSON.stringify({v:1,salt:b64(salt),iv:b64(iv),ct:b64(new Uint8Array(ct))});
 assert.strictEqual(await c.decryptPriv(legacy,"kata-sandi-lama-123"),"f".repeat(64));

 // --- maturity: coinbase blok 0 matang untuk dibelanjakan di blok 100 ---
 const coinbase={sender:"COINBASE",recipient:"X",amount:50000,nonce:0,pubkey:"",sig:[],txid:txid(1)};
 const chainAt=h=>Array.from({length:h+1},(_,i)=>({index:i,txs:i===0?[coinbase]:
  [{sender:"COINBASE",recipient:"Y",amount:50000,nonce:0,pubkey:"",sig:[],txid:txid(100+i)}]}));
 let s=c.balancesFromChain(chainAt(0),"X");
 assert.strictEqual(s.spendable,0);assert.strictEqual(s.immature,50000);
 s=c.balancesFromChain(chainAt(98),"X"); // blok berikutnya 99: belum matang
 assert.strictEqual(s.spendable,0);assert.strictEqual(s.immature,50000);
 s=c.balancesFromChain(chainAt(99),"X"); // blok berikutnya 100: matang
 assert.strictEqual(s.spendable,50000);assert.strictEqual(s.immature,0);
 s=c.balancesFromChain(chainAt(150),"X");
 assert.strictEqual(s.spendable,50000);

 // --- replay + jumlah buruk di rantai ditolak ---
 const spend=(nonce,id,amount=1000,fee=1)=>({sender:"X",recipient:"Z",amount,fee,nonce,pubkey:w.pubHex,sig:tx.sig,txid:txid(id)});
 assert.throws(()=>c.balancesFromChain(
  [{index:0,txs:[coinbase]},{index:1,txs:[spend(0,2),spend(0,3)]}],"X"),/replay/);
 assert.throws(()=>c.balancesFromChain(
  [{index:0,txs:[coinbase]},{index:1,txs:[spend(0,2),spend(1,2)]}],"X"),/duplikat/);
 for(const bad of[0,-5,1.5,c.MAX_SUPPLY_LI+1])
  assert.throws(()=>c.balancesFromChain(
   [{index:0,txs:[{...coinbase,amount:bad}]}],"X"),/jumlah/,"chain amount "+bad);
 const okChain=[{index:0,txs:[coinbase]},{index:1,txs:[spend(0,2),spend(1,3)]}];
 assert.strictEqual(c.validateChain(okChain),true);
 assert.strictEqual(c.balancesFromChain(okChain,"X").nonce,2);
 // encoding konsensus pubkey/sig kanonik huruf kecil saja
 assert.strictEqual(c.validTxEncoding(tx),true);
 for(const badTx of[
  {...spend(0,70),pubkey:w.pubHex.toUpperCase()},
  {...spend(0,71),sig:[tx.sig[0].toUpperCase(),tx.sig[1]]},
  {...spend(0,72),sig:[tx.sig[0],tx.sig[1].toUpperCase()]},
  {...spend(0,73),pubkey:undefined},
  {...spend(0,74),sig:undefined},
  {...coinbase,pubkey:w.pubHex},
  {...coinbase,sig:tx.sig}]){
  assert.strictEqual(c.validTxEncoding(badTx),false);
  assert.strictEqual(c.validateChain([{index:0,txs:[coinbase]},
   {index:1,txs:[badTx]}]),false);
  assert.throws(()=>c.balancesFromChain([{index:0,txs:[coinbase]},
   {index:1,txs:[badTx]}],"X"),/non-kanonik/);}
 assert.strictEqual(c.validateChain([]),false);
 assert.strictEqual(c.validateChain([{index:1,txs:[coinbase]}]),false);
 assert.strictEqual(c.validateChain([{index:0,txs:[]}]),false);
 assert.strictEqual(c.validateChain([{index:0,txs:[{...coinbase,amount:-1}]}]),false);
 assert.strictEqual(c.validateChain([{index:0,txs:[{...coinbase,txid:"xyz"}]}]),false);
 assert.strictEqual(c.validateChain(
  [{index:0,txs:[coinbase]},{index:1,txs:[spend(0,2),spend(0,3)]}]),false);
 assert.strictEqual(c.validateChain("bukan array"),false);
 assert.strictEqual(c.validateChain([{index:0,txs:[{...coinbase,nonce:-1}]}]),false);
 // fee di rantai: transaksi biasa wajib fee >= 1 li, coinbase tanpa fee
 const noFee=spend(0,9);delete noFee.fee;
 assert.strictEqual(c.validateChain([{index:0,txs:[coinbase]},{index:1,txs:[noFee]}]),false);
 for(const badFee of[0,-1,1.5,"1",null])
  assert.strictEqual(c.validateChain(
   [{index:0,txs:[coinbase]},{index:1,txs:[spend(0,9,1000,badFee)]}]),false,"fee rantai "+badFee);
 assert.strictEqual(c.validateChain(
  [{index:0,txs:[{...coinbase,fee:5}]}]),false,"coinbase ber-fee ditolak");
 assert.strictEqual(c.validateChain(
  [{index:0,txs:[{...coinbase,fee:0}]}]),true,"coinbase fee 0 eksplisit diterima");
 assert.throws(()=>c.balancesFromChain(
  [{index:0,txs:[coinbase]},{index:1,txs:[noFee]}],"X"),/fee/);
 assert.throws(()=>c.balancesFromChain(
  [{index:0,txs:[{...coinbase,fee:5}]}],"X"),/fee/);
 // pengirim membayar amount+fee, penerima amount, coinbase penambang
 // memuat imbalan + total fee dan seluruhnya belum matang 100 blok
 const feeChain=[{index:0,txs:[coinbase]},
  {index:1,txs:[{sender:"COINBASE",recipient:"M",amount:50005,nonce:1,pubkey:"",sig:[],txid:txid(50)},
   spend(0,51,1000,5)]}];
 s=c.balancesFromChain(feeChain,"X");
 assert.strictEqual(s.total,50000-1005);
 assert.strictEqual(s.history[0].fee,5);
 assert.strictEqual(s.history[0].amount,1000);
 s=c.balancesFromChain(feeChain,"Z");
 assert.strictEqual(s.total,1000);assert.strictEqual(s.history[0].fee,5);
 s=c.balancesFromChain(feeChain,"M");
 assert.strictEqual(s.total,50005);assert.strictEqual(s.immature,50005);
 assert.strictEqual(s.spendable,0);assert.strictEqual(s.history[0].fee,0);
 // kirim ke diri sendiri: bersih hanya kehilangan fee
 const selfChain=[{index:0,txs:[coinbase]},
  {index:1,txs:[{sender:"X",recipient:"X",amount:1000,fee:3,nonce:0,pubkey:w.pubHex,sig:tx.sig,txid:txid(60)}]}];
 assert.strictEqual(c.balancesFromChain(selfChain,"X").total,50000-3);

 // --- tautan berita hanya https ---
 assert.strictEqual(c.isSafeHttpsUrl("https://cointelegraph.com/news/x"),true);
 for(const bad of["javascript:alert(1)","http://cointelegraph.com","data:text/html,x",
  "file:///etc/passwd","//evil.example","bukan url",""])
  assert.strictEqual(c.isSafeHttpsUrl(bad),false,bad);

 console.log("DESKTOP WALLET CORE OK");
})().catch(e=>{console.error(e);process.exit(1);});
