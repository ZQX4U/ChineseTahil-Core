// ChineseTahil Core — ZQWallet Desktop
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
"use strict";
const P=0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2Fn;
const N=0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141n;
const G=[0x79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798n,0x483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8n];
const B58="123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
const enc=new TextEncoder();
const subtle=globalThis.crypto.subtle;
function mod(a,m){a%=m;return a<0n?a+m:a;}
function inv(a,m){let [or,r]=[mod(a,m),m],[os,s]=[1n,0n];while(r){const q=or/r;[or,r]=[r,or-q*r];[os,s]=[s,os-q*s];}return mod(os,m);}
function add(a,b){if(!a)return b;if(!b)return a;const[x1,y1]=a,[x2,y2]=b;
 if(x1===x2&&mod(y1+y2,P)===0n)return null;
 const m=a===b?mod(3n*x1*x1*inv(2n*y1,P),P):mod((y2-y1)*inv(x2-x1,P),P);
 const x=mod(m*m-x1-x2,P);return[x,mod(m*(x1-x)-y1,P)];}
function mul(k,pt=G){let r=null;while(k){if(k&1n)r=add(r,pt);pt=add(pt,pt);k>>=1n;}return r;}
const hex=b=>[...new Uint8Array(b)].map(x=>x.toString(16).padStart(2,"0")).join("");
const unhex=h=>Uint8Array.from(h.match(/../g).map(x=>parseInt(x,16)));
const big32=n=>unhex(n.toString(16).padStart(64,"0"));
async function sha256(b){return new Uint8Array(await subtle.digest("SHA-256",b));}
async function sha256d(b){return sha256(await sha256(b));}
function b58encode(bytes){let n=0n;for(const c of bytes)n=n*256n+BigInt(c);let s="";
 while(n){s=B58[Number(n%58n)]+s;n/=58n;}
 let pad=0;while(pad<bytes.length&&bytes[pad]===0)pad++;return"1".repeat(pad)+s;}
function b58decode(s){if(typeof s!=="string"||s.length>64)throw Error("base58 tidak valid");
 let n=0n;for(const c of s){const i=B58.indexOf(c);if(i<0)throw Error("base58 tidak valid");n=n*58n+BigInt(i);}
 let pad=0;while(pad<s.length&&s[pad]==="1")pad++;
 const body=[];while(n){body.unshift(Number(n%256n));n/=256n;}
 return Uint8Array.from([...Array(pad).fill(0),...body]);}
async function addressFromPub(pub){const payload=(await sha256(pub)).slice(0,20);
 const chk=(await sha256d(payload)).slice(0,4);
 return"CT"+b58encode(Uint8Array.from([...payload,...chk]));}
async function validAddress(addr){try{
 if(typeof addr!=="string"||!addr.startsWith("CT")||addr.length>40)return false;
 const raw=b58decode(addr.slice(2));
 if(raw.length!==24)return false;
 const chk=(await sha256d(raw.slice(0,20))).slice(0,4);
 return chk.every((v,i)=>v===raw[20+i])&&addr==="CT"+b58encode(raw);
}catch(e){return false;}}
async function walletFromPriv(priv){
 if(!(priv>=1n&&priv<N))throw Error("Kunci privat di luar rentang secp256k1");
 const[x,y]=mul(priv);
 const pub=Uint8Array.from([y%2n===0n?2:3,...big32(x)]);
 return{priv,pub,pubHex:hex(pub),address:await addressFromPub(pub)};}
function newPriv(){const b=new Uint8Array(32);crypto.getRandomValues(b);
 return mod(BigInt("0x"+hex(b)),N-1n)+1n;}
async function hmac(key,data){const k=await subtle.importKey("raw",key,{name:"HMAC",hash:"SHA-256"},false,["sign"]);
 return new Uint8Array(await subtle.sign("HMAC",k,data));}
const cat=(...a)=>Uint8Array.from(a.flatMap(x=>[...x]));
async function sign(priv,digest){
 const z=BigInt("0x"+hex(digest));
 const bx=cat(big32(priv),big32(mod(z,N)));
 let v=new Uint8Array(32).fill(1),kk=new Uint8Array(32);
 kk=await hmac(kk,cat(v,[0],bx));v=await hmac(kk,v);
 kk=await hmac(kk,cat(v,[1],bx));v=await hmac(kk,v);
 while(true){v=await hmac(kk,v);const k=BigInt("0x"+hex(v));
  if(k<1n||k>=N){kk=await hmac(kk,cat(v,[0]));v=await hmac(kk,v);continue;}
  const r=mod(mul(k)[0],N);if(!r)continue;
  let s=mod(inv(k,N)*(z+r*priv),N);if(!s)continue;
  if(s>N/2n)s=N-s;return[r,s];}}
function canonicalTx(tx){return enc.encode(JSON.stringify(
 {amount:tx.amount,nonce:tx.nonce,pubkey:tx.pubkey,recipient:tx.recipient,sender:tx.sender}));}
async function makeTx(wallet,recipient,amount,nonce){
 const tx={sender:wallet.address,recipient,amount,nonce,pubkey:wallet.pubHex};
 const digest=await sha256d(canonicalTx(tx));
 const[r,s]=await sign(wallet.priv,digest);
 tx.sig=[r.toString(16).padStart(64,"0"),s.toString(16).padStart(64,"0")];
 tx.txid=hex(digest);return tx;}
// Vault: PBKDF2-HMAC-SHA256 210.000 iterasi + AES-GCM, kunci privat tidak pernah dikirim ke server.
async function vaultKey(password,salt){
 const base=await subtle.importKey("raw",enc.encode(password),"PBKDF2",false,["deriveKey"]);
 return subtle.deriveKey({name:"PBKDF2",salt,iterations:210000,hash:"SHA-256"},
  base,{name:"AES-GCM",length:256},false,["encrypt","decrypt"]);}
const b64=b=>btoa(String.fromCharCode(...new Uint8Array(b)));
const unb64=s=>Uint8Array.from(atob(s),c=>c.charCodeAt(0));
async function encryptPriv(privHex,password){
 const salt=crypto.getRandomValues(new Uint8Array(16));
 const iv=crypto.getRandomValues(new Uint8Array(12));
 const ct=await subtle.encrypt({name:"AES-GCM",iv},await vaultKey(password,salt),enc.encode(privHex));
 return JSON.stringify({v:1,salt:b64(salt),iv:b64(iv),ct:b64(ct)});}
async function decryptPriv(blob,password){
 const o=JSON.parse(blob);
 const pt=await subtle.decrypt({name:"AES-GCM",iv:unb64(o.iv)},
  await vaultKey(password,unb64(o.salt)),unb64(o.ct));
 return new TextDecoder().decode(pt);}
const COINBASE_MATURITY=100;
function balancesFromChain(blocks,address){
 const height=blocks.length-1;let total=0,immature=0,nonce=0;const history=[];
 for(const b of blocks)for(const tx of b.txs){
  if(tx.sender===address){total-=tx.amount;nonce=Math.max(nonce,tx.nonce+1);
   history.push({height:b.index,dir:"Kirim",amount:tx.amount,party:tx.recipient,txid:tx.txid});}
  if(tx.recipient===address){total+=tx.amount;
   if(tx.sender==="COINBASE"&&b.index+COINBASE_MATURITY>height+1)immature+=tx.amount;
   history.push({height:b.index,dir:tx.sender==="COINBASE"?"Imbalan blok":"Terima",
    amount:tx.amount,party:tx.sender,txid:tx.txid});}}
 return{height,total,immature,spendable:total-immature,nonce,history:history.reverse()};}
if(typeof module!=="undefined")module.exports={walletFromPriv,makeTx,validAddress,
 encryptPriv,decryptPriv,balancesFromChain,newPriv};
