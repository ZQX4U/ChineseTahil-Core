// ChineseTahil Core — ZQWallet Desktop
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
"use strict";
const assert=require("assert");
const c=require("./wallet-core.js");
(async()=>{
 const w=await c.walletFromPriv(1n);
 assert.strictEqual(w.address,"CT2Qew9628up4XwNAGWsP66GfaBhicW973g");
 const tx=await c.makeTx(w,w.address,1000,0);
 // Nilai acuan dari implementasi Python node; tanda tangan harus identik.
 assert.deepStrictEqual(tx.sig,[
  "e4207c88f8375c86d2b755e0a2f144eb2c6ceb5b43d46ce2fb544d75eb788812",
  "1ad87e0bb569759a49c419196587709f063b3d59ee653538bb60f2fbd2a73261"]);
 assert.strictEqual(tx.txid,"656fd0fd282003075e83d3d10aa6efcbfd9303cddd38ceb22e14910d225185d2");
 assert.strictEqual(await c.validAddress(w.address),true);
 assert.strictEqual(await c.validAddress("CTtidakvalid"),false);
 const blob=await c.encryptPriv("0".repeat(63)+"1","kata-sandi-uji-panjang");
 assert.strictEqual(await c.decryptPriv(blob,"kata-sandi-uji-panjang"),"0".repeat(63)+"1");
 await assert.rejects(()=>c.decryptPriv(blob,"kata-sandi-salah"));
 const s=c.balancesFromChain([{index:0,txs:[
  {sender:"COINBASE",recipient:"X",amount:50000,nonce:0,txid:"a"}]}],"X");
 assert.strictEqual(s.spendable,0);assert.strictEqual(s.immature,50000);
 console.log("DESKTOP WALLET CORE OK");
})();
