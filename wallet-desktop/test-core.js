// ChineseTahil Core — ZQWallet Desktop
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
 const tx=await c.makeTx(w,w.address,1000,0);
 assert.deepStrictEqual(tx.sig,[
  "e4207c88f8375c86d2b755e0a2f144eb2c6ceb5b43d46ce2fb544d75eb788812",
  "1ad87e0bb569759a49c419196587709f063b3d59ee653538bb60f2fbd2a73261"]);
 assert.strictEqual(tx.txid,"656fd0fd282003075e83d3d10aa6efcbfd9303cddd38ceb22e14910d225185d2");
 assert.strictEqual(await c.validAddress(w.address),true);
 assert.strictEqual(await c.validAddress("CTtidakvalid"),false);
 assert.strictEqual(await c.validAddress(w.address.toLowerCase()),false);

 // --- makeTx menolak negatif/nol/overflow/pecahan/nonce buruk/alamat buruk ---
 for(const bad of[0,-1,-1000,1.5,NaN,Infinity,c.MAX_SUPPLY_LI+1,2**53])
  await assert.rejects(()=>c.makeTx(w,w.address,bad,0),/jumlah/,"amount "+bad);
 for(const bad of[-1,1.5,NaN])
  await assert.rejects(()=>c.makeTx(w,w.address,1000,bad),/nonce/,"nonce "+bad);
 await assert.rejects(()=>c.makeTx(w,"CTtidakvalid",1000,0),/penerima/);
 const maxTx=await c.makeTx(w,w.address,c.MAX_SUPPLY_LI,0);
 assert.strictEqual(maxTx.amount,c.MAX_SUPPLY_LI);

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
 const coinbase={sender:"COINBASE",recipient:"X",amount:50000,nonce:0,txid:txid(1)};
 const chainAt=h=>Array.from({length:h+1},(_,i)=>({index:i,txs:i===0?[coinbase]:
  [{sender:"COINBASE",recipient:"Y",amount:50000,nonce:0,txid:txid(100+i)}]}));
 let s=c.balancesFromChain(chainAt(0),"X");
 assert.strictEqual(s.spendable,0);assert.strictEqual(s.immature,50000);
 s=c.balancesFromChain(chainAt(98),"X"); // blok berikutnya 99: belum matang
 assert.strictEqual(s.spendable,0);assert.strictEqual(s.immature,50000);
 s=c.balancesFromChain(chainAt(99),"X"); // blok berikutnya 100: matang
 assert.strictEqual(s.spendable,50000);assert.strictEqual(s.immature,0);
 s=c.balancesFromChain(chainAt(150),"X");
 assert.strictEqual(s.spendable,50000);

 // --- replay + jumlah buruk di rantai ditolak ---
 const spend=(nonce,id,amount=1000)=>({sender:"X",recipient:"Z",amount,nonce,txid:txid(id)});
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
 assert.strictEqual(c.validateChain([]),false);
 assert.strictEqual(c.validateChain([{index:1,txs:[coinbase]}]),false);
 assert.strictEqual(c.validateChain([{index:0,txs:[]}]),false);
 assert.strictEqual(c.validateChain([{index:0,txs:[{...coinbase,amount:-1}]}]),false);
 assert.strictEqual(c.validateChain([{index:0,txs:[{...coinbase,txid:"xyz"}]}]),false);
 assert.strictEqual(c.validateChain(
  [{index:0,txs:[coinbase]},{index:1,txs:[spend(0,2),spend(0,3)]}]),false);
 assert.strictEqual(c.validateChain("bukan array"),false);
 assert.strictEqual(c.validateChain([{index:0,txs:[{...coinbase,nonce:-1}]}]),false);

 // --- tautan berita hanya https ---
 assert.strictEqual(c.isSafeHttpsUrl("https://cointelegraph.com/news/x"),true);
 for(const bad of["javascript:alert(1)","http://cointelegraph.com","data:text/html,x",
  "file:///etc/passwd","//evil.example","bukan url",""])
  assert.strictEqual(c.isSafeHttpsUrl(bad),false,bad);

 console.log("DESKTOP WALLET CORE OK");
})().catch(e=>{console.error(e);process.exit(1);});
