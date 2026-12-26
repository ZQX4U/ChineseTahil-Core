// ChineseTahil Core — CTWallet Desktop
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
"use strict";
// Uji ketahanan: RFC6979/low-S, vault tamper, fuzz parser (PRNG berbenih
// tetap agar kegagalan dapat direproduksi persis).
const assert=require("assert");
const c=require("./wallet-core.js");
let seed=0xC0FFEE;
const rnd=()=>{seed=(seed*1664525+1013904223)>>>0;return seed/4294967296;};
const pick=a=>a[Math.floor(rnd()*a.length)];
const randStr=(chars,max)=>Array.from({length:Math.floor(rnd()*max)},
 ()=>pick(chars)).join("");
// Verifikasi ECDSA independen untuk memeriksa tanda tangan core.
const P=0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2Fn;
const N=0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141n;
const G=[0x79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798n,
 0x483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8n];
const mod=(a,m)=>{a%=m;return a<0n?a+m:a;};
function inv(a,m){let[or,r]=[mod(a,m),m],[os,s]=[1n,0n];
 while(r){const q=or/r;[or,r]=[r,or-q*r];[os,s]=[s,os-q*s];}return mod(os,m);}
function add(a,b){if(!a)return b;if(!b)return a;const[x1,y1]=a,[x2,y2]=b;
 if(x1===x2&&mod(y1+y2,P)===0n)return null;
 const m=a===b?mod(3n*x1*x1*inv(2n*y1,P),P):mod((y2-y1)*inv(x2-x1,P),P);
 const x=mod(m*m-x1-x2,P);return[x,mod(m*(x1-x)-y1,P)];}
function mul(k,pt=G){let r=null;while(k){if(k&1n)r=add(r,pt);pt=add(pt,pt);k>>=1n;}return r;}
function verify(pubHex,digestHex,r,s){
 const x=BigInt("0x"+pubHex.slice(2));
 const y2=mod(x*x*x+7n,P);
 let y=1n,base=y2,exp=(P+1n)/4n;
 while(exp){if(exp&1n)y=y*base%P;base=base*base%P;exp>>=1n;}
 if(Number(y%2n)!==(pubHex.startsWith("02")?0:1))y=P-y;
 const z=BigInt("0x"+digestHex),w=inv(s,N);
 const pt=add(mul(mod(z*w,N)),mul(mod(r*w,N),[x,y]));
 return pt!==null&&mod(pt[0],N)===r;}
(async()=>{
 // RFC6979 deterministik + low-S + tanda tangan terverifikasi, banyak kunci
 for(let i=0;i<40;i++){
  const priv=BigInt("0x"+Buffer.from(crypto.getRandomValues(new Uint8Array(32))).toString("hex"))%(N-1n)+1n;
  const w=await c.walletFromPriv(priv);
  const amount=1+Math.floor(rnd()*1000000),nonce=Math.floor(rnd()*1000);
  const fee=pick([1,2,5,10,1+Math.floor(rnd()*1000)]);
  const a=await c.makeTx(w,w.address,amount,nonce,fee);
  const b=await c.makeTx(w,w.address,amount,nonce,fee);
  assert.strictEqual(a.fee,fee);
  const otherFee=await c.makeTx(w,w.address,amount,nonce,fee+1);
  assert.notStrictEqual(a.txid,otherFee.txid,"fee lain, digest lain");
  assert.ok(!verify(w.pubHex,otherFee.txid,BigInt("0x"+a.sig[0]),
   BigInt("0x"+a.sig[1])),"tanda tangan tidak berlaku untuk fee lain");
  assert.deepStrictEqual(a.sig,b.sig,"RFC6979 harus deterministik");
  const other=await c.makeTx(w,w.address,amount,nonce+1);
  assert.notDeepStrictEqual(a.sig,other.sig);
  const r=BigInt("0x"+a.sig[0]),s=BigInt("0x"+a.sig[1]);
  assert.ok(r>=1n&&r<N&&s>=1n&&s<=N/2n,"low-S dan rentang r/s");
  assert.ok(verify(w.pubHex,a.txid,r,s),"tanda tangan harus terverifikasi");
  assert.ok(!verify(w.pubHex,other.txid,r,s),"tanda tangan tx lain harus gagal");
 }
 // vault tamper: setiap kolom diubah/dipotong/tipe salah -> ditolak, tidak crash
 const blob=await c.encryptPriv(JSON.stringify({priv:"a".repeat(64),seed:null}),
  "kata-sandi-tamper-123");
 const orig=JSON.parse(blob);
 const mutations=[];
 for(const k of["salt","iv","ct"]){
  const o={...orig};o[k]=(o[k][0]==="A"?"B":"A")+o[k].slice(1);mutations.push(o);
  const o2={...orig};o2[k]=o2[k].slice(0,-4);mutations.push(o2);
  const o3={...orig};o3[k]=12345;mutations.push(o3);
  const o4={...orig};delete o4[k];mutations.push(o4);
 }
 mutations.push({...orig,v:3},{...orig,v:"2"},{...orig,iter:1},
  {...orig,iter:2000001},{...orig,iter:600000.5},{...orig,iter:"600000"},
  null,42,"teks",[],{});
 for(const m of mutations)
  await assert.rejects(()=>c.decryptPriv(JSON.stringify(m),"kata-sandi-tamper-123"));
 for(const bad of["","{","null","[]","x".repeat(9000),blob.slice(0,40)])
  await assert.rejects(()=>c.decryptPriv(bad,"kata-sandi-tamper-123"));
 // fuzz blob acak: parseVaultBlob hanya boleh melempar Error biasa
 for(let i=0;i<2000;i++){
  try{c.parseVaultBlob(randStr('{}[]",:0123456789abcsaltivctv',120));}
  catch(e){assert.ok(e instanceof Error);}
 }
 // fuzz parser jumlah: tidak pernah melempar, hasil selalu sah atau null
 for(let i=0;i<20000;i++){
  const text=randStr("0123456789.,+-eExX abc\t",16);
  const li=c.parseAmountLi(text);
  assert.ok(li===null||(Number.isSafeInteger(li)&&li>0&&li<=c.MAX_SUPPLY_LI),text);
 }
 for(const bad of[null,undefined,42,{},[],true])
  assert.strictEqual(c.parseAmountLi(bad),null);
 // fuzz alamat: tidak crash, yang sah hanya alamat asli
 const w=await c.walletFromPriv(7n);
 for(let i=0;i<3000;i++){
  const addr="CT"+randStr("123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz0OIl+/=",40);
  assert.strictEqual(await c.validAddress(addr),false,addr);
 }
 for(const bad of[null,undefined,42,{},[],"","CT","ct"+w.address.slice(2)])
  assert.strictEqual(await c.validAddress(bad),false);
 // fuzz rantai termutasi: validateChain/balances tidak crash tak terkendali
 const coinbase={sender:"COINBASE",recipient:w.address,amount:50000,nonce:0,
  pubkey:"",sig:[],txid:"0".repeat(63)+"1"};
 for(let i=0;i<3000;i++){
  const tx={...coinbase};
  const field=pick(["sender","recipient","amount","fee","nonce","pubkey","sig","txid"]);
  tx[field]=pick([null,-1,0,1,5,1.5,"x",[],{},2**60,undefined]);
  const chain=[{index:pick([0,0,0,1,-1,"0"]),txs:[tx]}];
  assert.strictEqual(typeof c.validateChain(chain),"boolean");
  try{c.balancesFromChain(chain,w.address);}catch(e){assert.ok(e instanceof Error);}
 }
 for(const bad of[null,undefined,"x",42,{},[null],[{}],[{index:0}],[{index:0,txs:"x"}]])
  assert.strictEqual(c.validateChain(bad),false);
 // fuzz mnemonic: kata acak dari daftar pun checksum hampir selalu gagal,
 // yang penting tidak crash dan derivasi menolak yang tidak sah
 const words=("abandon ability able about above absent absorb abstract absurd abuse "
  +"access accident account accuse achieve acid acoustic acquire across act").split(" ");
 for(let i=0;i<200;i++){
  const m=Array.from({length:12},()=>pick(words)).join(" ");
  assert.strictEqual(typeof await c.validMnemonic(m),"boolean");
 }
 // fuzz fee + kutipan /fee: tidak pernah melempar, hasil sah atau null
 for(let i=0;i<2000;i++){
  const fee=pick([null,undefined,"1",1.5,-1,0,1,2,5,10,2**60,[],{}]);
  assert.strictEqual(typeof c.validFee(fee,1000),"boolean");
  const quote={min_fee:pick([0,1,2,"1"]),mempool:pick([-1,0,99,100,600,1.5]),
   recommended_fee:pick([0,1,2,5,10,99]),
   tiers:pick([undefined,[],[[0,1]],"x",[{min_mempool:100,fee:2}]])};
  const parsed=c.parseFeeQuote(quote);
  assert.ok(parsed===null||[1,2,5,10].includes(parsed),JSON.stringify(quote));
 }
 await assert.rejects(()=>c.derivePrivFromMnemonic("abandon ".repeat(12).trim()));
 for(const bad of["",null,undefined,42,"satu dua tiga"])
  assert.strictEqual(await c.validMnemonic(bad),false);
 console.log("DESKTOP WALLET FUZZ OK");
})().catch(e=>{console.error(e);process.exit(1);});
