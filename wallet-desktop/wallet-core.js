// ChineseTahil Core — CTWallet Desktop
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
// --- Biaya transaksi (fee): aturan konsensus minimum 1 li (0,001 CT).
// Pengirim membayar amount+fee, penerima menerima amount, dan fee masuk
// ke penambang bersama imbalan blok melalui coinbase (imbalan + total fee
// blok, matang 100 blok untuk seluruhnya). Fee adalah daur ulang koin yang
// sudah beredar, bukan emisi baru; suplai maksimum tetap 1.000.000 CT.
// Tier rekomendasi menurut isi mempool adalah kebijakan node (anti-spam),
// bukan konsensus: transaksi di bawah tier ditolak mempool, tetapi blok
// yang memuat transaksi ber-fee >= 1 li tetap sah.
const MIN_FEE_LI=1;
const FEE_TIERS=[{minMempool:0,fee:1},{minMempool:100,fee:2},
 {minMempool:300,fee:5},{minMempool:600,fee:10}];
function recommendedFeeForMempool(mempool){
 if(!Number.isSafeInteger(mempool)||mempool<0)return null;
 let fee=MIN_FEE_LI;
 for(const tier of FEE_TIERS)if(mempool>=tier.minMempool)fee=tier.fee;
 return fee;}
// Validasi jawaban GET /fee node: {min_fee,recommended_fee,mempool,tiers}.
// Mengembalikan recommended_fee yang sah atau null; pemanggil jatuh ke
// MIN_FEE_LI dan menampilkan keadaan itu apa adanya.
function parseFeeQuote(data){
 if(!data||typeof data!=="object"||Array.isArray(data))return null;
 if(data.min_fee!==MIN_FEE_LI)return null;
 if(!Number.isSafeInteger(data.mempool)||data.mempool<0)return null;
 if(!Number.isSafeInteger(data.recommended_fee)
  ||data.recommended_fee<MIN_FEE_LI||data.recommended_fee>MAX_SUPPLY_LI)
  return null;
 if(data.recommended_fee!==recommendedFeeForMempool(data.mempool))return null;
 if(data.tiers!==undefined){
  if(!Array.isArray(data.tiers))return null;
  // Bentuk tier yang dikenali wajib cocok dengan tier yang mengikat;
  // bentuk lain diabaikan karena recommended_fee sudah diperiksa persis
  // terhadap isi mempool di atas.
  for(const tier of data.tiers){
   let min=null,fee=null;
   if(Array.isArray(tier)&&tier.length===2){min=tier[0];fee=tier[1];}
   else if(tier&&typeof tier==="object"){
    min=tier.min_mempool!==undefined?tier.min_mempool:tier.mempool;
    fee=tier.fee;}
   if(Number.isSafeInteger(min)&&Number.isSafeInteger(fee)
    &&recommendedFeeForMempool(min)!==fee)return null;}}
 return data.recommended_fee;}
function validFee(fee,amount){
 return Number.isSafeInteger(fee)&&fee>=MIN_FEE_LI&&fee<=MAX_SUPPLY_LI
  &&(amount===undefined||amount+fee<=MAX_SUPPLY_LI);}
function canonicalTx(tx){return enc.encode(JSON.stringify(
 {amount:tx.amount,fee:tx.fee,nonce:tx.nonce,pubkey:tx.pubkey,
  recipient:tx.recipient,sender:tx.sender}));}
const MAX_SUPPLY_LI=1000000000; // 1.000.000 CT x 1000 li
async function makeTx(wallet,recipient,amount,nonce,fee=MIN_FEE_LI){
 if(!wallet||typeof wallet.address!=="string")throw Error("dompet tidak valid");
 if(!await validAddress(recipient))throw Error("alamat penerima tidak valid");
 if(!Number.isSafeInteger(amount)||amount<=0||amount>MAX_SUPPLY_LI)
  throw Error("jumlah tidak valid");
 if(!validFee(fee,amount))throw Error("biaya transaksi tidak valid");
 if(!Number.isSafeInteger(nonce)||nonce<0)throw Error("nonce tidak valid");
 const tx={sender:wallet.address,recipient,amount,fee,nonce,pubkey:wallet.pubHex};
 const digest=await sha256d(canonicalTx(tx));
 const[r,s]=await sign(wallet.priv,digest);
 tx.sig=[r.toString(16).padStart(64,"0"),s.toString(16).padStart(64,"0")];
 tx.txid=hex(digest);return tx;}
// Vault: PBKDF2-HMAC-SHA256 600.000 iterasi (rekomendasi OWASP) + AES-GCM-256,
// kunci privat tidak pernah dikirim ke server. Blob v1 lama (210.000 iterasi,
// tanpa kolom iter) tetap dapat dibuka; blob baru selalu v2.
const VAULT_ITERATIONS=600000;
async function vaultKey(password,salt,iterations){
 const base=await subtle.importKey("raw",enc.encode(password),"PBKDF2",false,["deriveKey"]);
 return subtle.deriveKey({name:"PBKDF2",salt,iterations,hash:"SHA-256"},
  base,{name:"AES-GCM",length:256},false,["encrypt","decrypt"]);}
const b64=b=>btoa(String.fromCharCode(...new Uint8Array(b)));
const unb64=s=>Uint8Array.from(atob(s),c=>c.charCodeAt(0));
// Validasi struktur blob SEBELUM derivasi: blob hasil utak-atik tidak boleh
// memaksa iterasi raksasa (DoS) atau salt/IV berukuran aneh.
function parseVaultBlob(blob){
 if(typeof blob!=="string"||blob.length>8192)throw Error("data dompet tidak valid");
 const o=JSON.parse(blob);
 if(!o||typeof o!=="object"||(o.v!==1&&o.v!==2))throw Error("data dompet tidak valid");
 const iterations=o.v===1?210000:o.iter;
 if(!Number.isSafeInteger(iterations)||iterations<100000||iterations>2000000)
  throw Error("data dompet tidak valid");
 for(const k of["salt","iv","ct"])if(typeof o[k]!=="string")throw Error("data dompet tidak valid");
 const salt=unb64(o.salt),iv=unb64(o.iv),ct=unb64(o.ct);
 if(salt.length!==16||iv.length!==12||ct.length<17||ct.length>4096)
  throw Error("data dompet tidak valid");
 return{salt,iv,ct,iterations};}
async function encryptPriv(plaintext,password){
 if(typeof plaintext!=="string"||!plaintext||plaintext.length>1024)
  throw Error("data dompet tidak valid");
 if(typeof password!=="string"||password.length<12)
  throw Error("kata sandi minimal 12 karakter");
 const salt=crypto.getRandomValues(new Uint8Array(16));
 const iv=crypto.getRandomValues(new Uint8Array(12));
 const ct=await subtle.encrypt({name:"AES-GCM",iv},
  await vaultKey(password,salt,VAULT_ITERATIONS),enc.encode(plaintext));
 return JSON.stringify({v:2,iter:VAULT_ITERATIONS,salt:b64(salt),iv:b64(iv),ct:b64(ct)});}
async function decryptPriv(blob,password){
 const{salt,iv,ct,iterations}=parseVaultBlob(blob);
 const pt=await subtle.decrypt({name:"AES-GCM",iv},
  await vaultKey(password,salt,iterations),ct);
 return new TextDecoder().decode(pt);}
const COINBASE_MATURITY=100;
// Encoding konsensus pubkey/sig kanonik: hex huruf kecil saja.
// Coinbase wajib pubkey kosong dan sig kosong; transaksi biasa wajib
// pubkey 66 hex kecil dan sig [r,s] masing-masing 64 hex kecil.
function validTxEncoding(tx){
 if(!tx||typeof tx!=="object")return false;
 if(tx.sender==="COINBASE")return tx.pubkey===""&&Array.isArray(tx.sig)&&tx.sig.length===0;
 return typeof tx.pubkey==="string"&&/^[0-9a-f]{66}$/.test(tx.pubkey)
  &&Array.isArray(tx.sig)&&tx.sig.length===2
  &&tx.sig.every(x=>typeof x==="string"&&/^[0-9a-f]{64}$/.test(x));}
function balancesFromChain(blocks,address){
 if(!Array.isArray(blocks)||!blocks.length)throw Error("rantai tidak valid");
 const height=blocks.length-1;let total=0,immature=0,nonce=0;const history=[];
 const seenNonce=new Set(),seenTxid=new Set();
 for(const b of blocks)for(const tx of b.txs){
  if(!validTxEncoding(tx))
   throw Error("pubkey/sig di rantai non-kanonik");
  if(!Number.isSafeInteger(tx.amount)||tx.amount<=0||tx.amount>MAX_SUPPLY_LI)
   throw Error("jumlah transaksi di rantai tidak valid");
  if(tx.txid){if(seenTxid.has(tx.txid))throw Error("transaksi duplikat di rantai");
   seenTxid.add(tx.txid);}
  const coinbase=tx.sender==="COINBASE";
  // Coinbase tidak memuat fee: imbalan + total fee blok sudah termasuk di
  // dalam amount coinbase dan matang 100 blok untuk seluruhnya.
  if(coinbase){if(tx.fee!==undefined&&tx.fee!==0)
    throw Error("fee coinbase di rantai tidak valid");}
  else if(!validFee(tx.fee,tx.amount))
   throw Error("fee transaksi di rantai tidak valid");
  if(!coinbase){
   if(!Number.isSafeInteger(tx.nonce)||tx.nonce<0)throw Error("nonce di rantai tidak valid");
   const key=tx.sender+"#"+tx.nonce;
   if(seenNonce.has(key))throw Error("replay nonce di rantai");
   seenNonce.add(key);}
  if(tx.sender===address){total-=tx.amount+tx.fee;nonce=Math.max(nonce,tx.nonce+1);
   history.push({height:b.index,dir:"Kirim",amount:tx.amount,fee:tx.fee,
    party:tx.recipient,txid:tx.txid});}
  if(tx.recipient===address){total+=tx.amount;
   if(coinbase&&b.index+COINBASE_MATURITY>height+1)immature+=tx.amount;
   history.push({height:b.index,dir:coinbase?"Imbalan blok":"Terima",
    amount:tx.amount,fee:coinbase?0:tx.fee,party:tx.sender,txid:tx.txid});}}
 return{height,total,immature,spendable:total-immature,nonce,history:history.reverse()};}

// --- Jumlah kirim: pemisah desimal '.' DAN ',' sama-sama berarti desimal di
// ketiga bahasa, pemisah ribuan ditolak. "1,5" = "1.5" = 1500 li di bahasa
// apa pun; "1.000" = 1 CT (bukan 1000); ganti bahasa tidak mengubah jumlah.
function parseAmountLi(text){
 if(typeof text!=="string")return null;
 const m=/^(0|[1-9][0-9]{0,12})(?:[.,]([0-9]{1,3}))?$/.exec(text.trim());
 if(!m)return null;
 const li=Number(m[1])*1000+(m[2]?Number(m[2].padEnd(3,"0")):0);
 if(!Number.isSafeInteger(li)||li<=0||li>MAX_SUPPLY_LI)return null;
 return li;}
function isSafeHttpsUrl(u){
 try{const url=new URL(u);return url.protocol==="https:";}catch(e){return false;}}
// Validasi struktur rantai dari node sebelum saldo dihitung: indeks berurutan,
// jumlah positif dalam batas suplai, pubkey/sig hex huruf kecil kanonik,
// fee transaksi biasa minimal 1 li dan
// coinbase tanpa fee, nonce sah, tanpa txid/nonce duplikat
// (replay). Ini hanya pemeriksaan struktur; jalur muat rantai memakai
// validateChainFull di bawah yang memverifikasi seluruh rantai secara
// mandiri setara aturan node sebelum saldo dipercaya.
function validateChain(blocks){
 if(!Array.isArray(blocks)||!blocks.length||blocks.length>1000000)return false;
 const seenTxid=new Set(),seenNonce=new Set();
 for(let i=0;i<blocks.length;i++){const b=blocks[i];
  if(!b||typeof b!=="object"||b.index!==i||!Array.isArray(b.txs)||!b.txs.length
   ||b.txs.length>10000)return false;
  for(const tx of b.txs){
   if(!tx||typeof tx!=="object")return false;
   if(typeof tx.sender!=="string"||typeof tx.recipient!=="string"
    ||tx.sender.length>40||tx.recipient.length>40||!tx.recipient)return false;
   if(!Number.isSafeInteger(tx.amount)||tx.amount<=0||tx.amount>MAX_SUPPLY_LI)return false;
   if(!validTxEncoding(tx))return false;
   if(tx.sender==="COINBASE"){if(tx.fee!==undefined&&tx.fee!==0)return false;}
   else if(!validFee(tx.fee,tx.amount))return false;
   if(!Number.isSafeInteger(tx.nonce)||tx.nonce<0)return false;
   if(typeof tx.txid!=="string"||!/^[0-9a-f]{64}$/.test(tx.txid))return false;
   if(seenTxid.has(tx.txid))return false;seenTxid.add(tx.txid);
   if(tx.sender!=="COINBASE"){const key=tx.sender+"#"+tx.nonce;
    if(seenNonce.has(key))return false;seenNonce.add(key);}}}
 return true;}
// --- Verifikasi rantai penuh, setara validateChain node C++
// (chinesetahil-cpp/src/chain.h, block.h, transaction.h,
// transaction_sign.h, common.h, json.h). Dompet tidak lagi percaya isi
// rantai dari API HTTPS: genesis harus persis, hash blok dan merkle root
// dihitung ulang, PoW dan jadwal difficulty diperiksa, median-time-past
// 11 blok ditegakkan, coinbase harus imbalan blok + total fee, dan setiap
// transaksi biasa diperiksa alamat, nonce berurutan, saldo dengan
// kematangan coinbase 100 blok, pubkey menurunkan alamat pengirim, serta
// tanda tangan ECDSA secp256k1 low-S atas digest txid. Rantai yang gagal
// satu pemeriksaan pun ditolak seluruhnya (false), tidak pernah sebagian.
const GENESIS_TIMESTAMP=1735689600;
// Aktivasi anti-time-warp gaya BIP94:
// mulai tinggi ini blok awal periode retarget (indeks %10==1) wajib
// bertimestamp >= induknya. Blok pertama terkena: 10001.
const TIMEWARP_FIX_ACTIVATION_HEIGHT=10000;
function timewarpRuleOk(index,timestamp,parentTimestamp){
 return index<TIMEWARP_FIX_ACTIVATION_HEIGHT||index%10!==1
  ||timestamp>=parentTimestamp;}
const GENESIS_HASH="00008232b2b7a2b4ed7372a14a84c8764a3abd511c0733123294a6c62134ed18";
const GENESIS_MERKLE="773270f853acde2b9d5bce2801ceb37420f73a6546bc2f35ef160abaf2858896";
const GENESIS_BURN="CTGENESISBURNADDRESS00000000000000";
const MAX_BLOCK_BYTES=256*1024;
const isLowerHex64=s=>typeof s==="string"&&/^[0-9a-f]{64}$/.test(s);
// Imbalan emisi: 50.000 li, halving tiap 10.000 blok, dibatasi suplai
// maksimum 1.000.000.000 li (scheduled/issuedBefore/blockReward C++).
function scheduledReward(h){const era=Math.floor(h/10000);
 return era<16?50000>>era:0;}
function issuedBefore(h){if(h<=0)return 0;let t=0;
 for(let e=0;e<Math.min(Math.floor(h/10000),16);e++)t+=(50000>>e)*10000;
 return t+scheduledReward(h)*(h%10000);}
function blockReward(h){if(h<0)return 0;
 return Math.max(0,Math.min(scheduledReward(h),MAX_SUPPLY_LI-issuedBefore(h)));}
// Jadwal difficulty nextDifficulty C++: retarget hanya saat count%10==1
// dan count>=11, berdasarkan selisih timestamp blok count-1 dan count-10.
function nextDifficulty(blocks,count){
 const n=Math.min(count,blocks.length);
 if(n===0)return 4;
 if(n<11||n%10!==1)return blocks[n-1].difficulty;
 const elapsed=blocks[n-1].timestamp-blocks[n-10].timestamp;
 let d=blocks[n-1].difficulty;
 if(elapsed<270)d++;else if(elapsed>1080)d--;
 return Math.max(3,Math.min(8,d));}
// Kanonik coinbase untuk txid memuat sig (kosong) dan tanpa fee; transaksi
// biasa memakai canonicalTx (memuat fee, tanpa sig). Sama Tx::canonical C++.
function canonicalCoinbaseTx(tx){return enc.encode(JSON.stringify(
 {amount:tx.amount,nonce:tx.nonce,pubkey:tx.pubkey,recipient:tx.recipient,
  sender:tx.sender,sig:tx.sig}));}
// Kanonik tx utuh termasuk sig dan txid, untuk batas ukuran blok
// (Tx::canonicalFull C++).
function canonicalTxFull(tx){
 const o={amount:tx.amount};
 if(tx.sender!=="COINBASE")o.fee=tx.fee;
 o.nonce=tx.nonce;o.pubkey=tx.pubkey;o.recipient=tx.recipient;
 o.sender=tx.sender;o.sig=tx.sig;o.txid=tx.txid;
 return JSON.stringify(o);}
async function merkleRootFromTxids(txids){
 let layer=txids.map(unhex);
 while(layer.length>1){
  if(layer.length%2)layer.push(layer[layer.length-1]);
  const next=[];
  for(let i=0;i<layer.length;i+=2)
   next.push(await sha256d(cat(layer[i],layer[i+1])));
  layer=next;}
 return hex(layer[0]);}
function powMod(base,exp,modulus){let r=1n,b=mod(base,modulus);
 while(exp){if(exp&1n)r=r*b%modulus;b=b*b%modulus;exp>>=1n;}return r;}
// Dekompresi pubkey 33 byte; null bila prefix salah, x di luar lapangan,
// atau titik tidak pada kurva secp256k1 (EC_POINT_oct2point +
// EC_POINT_is_on_curve C++).
function pubPoint(pub){
 if(pub.length!==33||(pub[0]!==2&&pub[0]!==3))return null;
 const x=BigInt("0x"+hex(pub.slice(1)));
 if(x>=P)return null;
 const y2=mod(x*x*x+7n,P);
 let y=powMod(y2,(P+1n)/4n,P);
 if(mod(y*y,P)!==y2||y===0n)return null;
 if(Number(y&1n)!==(pub[0]&1))y=P-y;
 return[x,y];}
// Verifikasi tanda tangan setara verifyTx C++: r dalam [1,N), s low-S
// dalam [1,N/2], pubkey menurunkan alamat pengirim, dan
// (z/s)*G + (r/s)*Q ber-x kongruen r mod N.
async function verifyTxSignature(tx,digest){
 const r=BigInt("0x"+tx.sig[0]),s=BigInt("0x"+tx.sig[1]);
 if(r<1n||r>=N||s<1n||s>N/2n)return false;
 const pub=unhex(tx.pubkey);
 if(await addressFromPub(pub)!==tx.sender)return false;
 const q=pubPoint(pub);if(!q)return false;
 const z=BigInt("0x"+hex(digest)),w=inv(s,N);
 const pt=add(mul(mod(z*w,N)),mul(mod(r*w,N),q));
 return!!pt&&mod(pt[0],N)===r;}
// Nonce blok adalah long long 64-bit di node dan penambang dapat memakai
// nilai di atas 2^53 (rantai live memuat nonce sekitar 10^18), yang tidak
// dapat diwakili persis oleh Number JavaScript. Bentuk desimal kanoniknya
// diterima sebagai integer aman, string desimal, atau BigInt, selalu
// dalam rentang int64 non-negatif; header kanonik memakai desimal itu
// persis seperti node menuliskannya.
function blockNonceDecimal(nonce){
 if(typeof nonce==="bigint")
  return nonce>=0n&&nonce<=9223372036854775807n?nonce.toString():null;
 if(Number.isSafeInteger(nonce)&&nonce>=0)return String(nonce);
 if(typeof nonce==="string"&&/^(0|[1-9][0-9]{0,18})$/.test(nonce)
  &&BigInt(nonce)<=9223372036854775807n)return nonce;
 return null;}
// Urai jawaban GET /chain tanpa kehilangan presisi nonce blok besar:
// token angka "nonce" berdigit 16 atau lebih diubah menjadi string
// desimal sebelum JSON.parse, karena JSON.parse akan membulatkannya dan
// hash blok hasil hitung ulang tidak akan pernah cocok. Nonce transaksi
// sebesar itu tetap ditolak validateChainFull sebagai nonce tidak sah.
// Mengembalikan array blocks atau null bila bentuknya bukan jawaban node.
function parseChainJson(text){
 if(typeof text!=="string")return null;
 try{
  const preserved=text.replace(/"nonce"\s*:\s*(\d{16,})/g,'"nonce":"$1"');
  const data=JSON.parse(preserved);
  return data&&typeof data==="object"&&Array.isArray(data.blocks)
   ?data.blocks:null;
 }catch(e){return null;}}
async function validateChainFull(blocks){
 try{
  if(!Array.isArray(blocks)||!blocks.length||blocks.length>1000000)return false;
  const now=Math.floor(Date.now()/1000);
  const bal=new Map(),nonces=new Map(),seenTxids=new Set();
  const addrCache=new Map();
  const validAddr=async a=>{
   if(!addrCache.has(a))addrCache.set(a,await validAddress(a));
   return addrCache.get(a);};
  // Antrean coinbase belum matang, urut menurut tinggi kematangan
  // (blok N matang di blok N+100), sama daftar immature C++.
  const immature=[];let immHead=0;
  for(let i=0;i<blocks.length;i++){
   const b=blocks[i];
   if(!b||typeof b!=="object"||Array.isArray(b))return false;
   // Bentuk blok persis blockFromJson C++: tepat 8 kunci.
   if(Object.keys(b).length!==8||b.index!==i)return false;
   if(!Number.isSafeInteger(b.timestamp)||b.timestamp<GENESIS_TIMESTAMP
    ||b.timestamp>now+7200)return false;
   const nonceDec=blockNonceDecimal(b.nonce);
   if(nonceDec===null)return false;
   if(!Number.isSafeInteger(b.difficulty)||b.difficulty<3||b.difficulty>8)
    return false;
   if(!isLowerHex64(b.prev_hash)||!isLowerHex64(b.merkle_root)
    ||!isLowerHex64(b.hash))return false;
   if(!Array.isArray(b.txs)||!b.txs.length||b.txs.length>100)return false;
   if(i===0){
    // Genesis persis: tidak ada genesis lain yang diterima.
    if(b.timestamp!==GENESIS_TIMESTAMP||nonceDec!=="31900"||b.difficulty!==4
     ||b.prev_hash!=="0".repeat(64)||b.hash!==GENESIS_HASH
     ||b.merkle_root!==GENESIS_MERKLE||b.txs.length!==1)return false;
    const g=b.txs[0];
    if(!g||typeof g!=="object"||g.sender!=="COINBASE"
     ||g.recipient!==GENESIS_BURN||g.amount!==50000||g.nonce!==0
     ||g.pubkey!==""||!Array.isArray(g.sig)||g.sig.length!==0
     ||g.txid!==GENESIS_MERKLE)return false;
   }else{
    if(b.prev_hash!==blocks[i-1].hash)return false;
    if(b.difficulty!==nextDifficulty(blocks,i))return false;
    // Median-time-past 11 blok: timestamp wajib > median 11 blok
    // sebelumnya (atau seluruh blok sebelumnya bila kurang dari 11).
    const ts=blocks.slice(Math.max(0,i-11),i).map(x=>x.timestamp)
     .sort((a,c)=>a-c);
    if(b.timestamp<=ts[Math.floor(ts.length/2)])return false;
    if(!timewarpRuleOk(i,b.timestamp,blocks[i-1].timestamp))return false;
   }
   // Struktur tiap transaksi persis txFromJson C++: coinbase tepat
   // 7 kunci tanpa fee, transaksi biasa tepat 8 kunci ber-fee.
   let totalFees=0;
   for(let j=0;j<b.txs.length;j++){
    const tx=b.txs[j];
    if(!tx||typeof tx!=="object"||Array.isArray(tx))return false;
    if(typeof tx.sender!=="string"||typeof tx.recipient!=="string"
     ||!tx.sender||!tx.recipient||tx.sender.length>40
     ||tx.recipient.length>40)return false;
    const coinbase=tx.sender==="COINBASE";
    if(coinbase!==(j===0))return false;
    if(Object.keys(tx).length!==(coinbase?7:8))return false;
    if(!Number.isSafeInteger(tx.amount)||!Number.isSafeInteger(tx.nonce)
     ||tx.nonce<0)return false;
    if(!validTxEncoding(tx)||!isLowerHex64(tx.txid))return false;
    if(coinbase){if(tx.fee!==undefined)return false;}
    else{
     if(tx.amount<=0||tx.amount>MAX_SUPPLY_LI)return false;
     if(!validFee(tx.fee,tx.amount))return false;
     totalFees+=tx.fee;}}
   // txid dihitung ulang dan wajib cocok serta unik di seluruh rantai.
   const txids=[],digests=[];
   for(const tx of b.txs){
    const digest=await sha256d(tx.sender==="COINBASE"
     ?canonicalCoinbaseTx(tx):canonicalTx(tx));
    const id=hex(digest);
    if(id!==tx.txid||seenTxids.has(id))return false;
    seenTxids.add(id);txids.push(id);digests.push(digest);}
   if(await merkleRootFromTxids(txids)!==b.merkle_root)return false;
   // Hash blok dihitung ulang dari JSON kanonik header, lalu PoW:
   // awalan nol hex sebanyak difficulty.
   const header='{"difficulty":'+b.difficulty+',"index":'+b.index
    +',"merkle_root":"'+b.merkle_root+'","nonce":'+nonceDec
    +',"prev_hash":"'+b.prev_hash+'","timestamp":'+b.timestamp+'}';
   if(hex(await sha256d(enc.encode(header)))!==b.hash)return false;
   if(!b.hash.startsWith("0".repeat(b.difficulty)))return false;
   // Batas ukuran blok 256 KB atas JSON kanonik blok utuh
   // (Block::canonicalSize C++; semua string di sini ASCII tervalidasi,
   // jadi panjang string sama dengan panjang byte).
   const full='{"difficulty":'+b.difficulty+',"hash":"'+b.hash
    +'","index":'+b.index+',"merkle_root":"'+b.merkle_root
    +'","nonce":'+nonceDec+',"prev_hash":"'+b.prev_hash
    +'","timestamp":'+b.timestamp+',"txs":['
    +b.txs.map(canonicalTxFull).join(",")+"]}";
   if(full.length>MAX_BLOCK_BYTES)return false;
   // Coinbase: nonce = tinggi blok, amount = imbalan emisi + total fee,
   // penerima alamat sah (kecuali alamat bakar genesis).
   const cb=b.txs[0];
   if(cb.nonce!==i||cb.amount!==blockReward(i)+totalFees)return false;
   if(i>0&&!await validAddr(cb.recipient))return false;
   // Coinbase yang matang di blok ini masuk saldo bisa dibelanjakan
   // sebelum transaksi blok ini diproses, sama urutan C++.
   while(immHead<immature.length&&immature[immHead].at<=i){
    const im=immature[immHead++];
    bal.set(im.to,(bal.get(im.to)||0)+im.amount);}
   for(let j=1;j<b.txs.length;j++){
    const tx=b.txs[j];
    if(!await validAddr(tx.sender)||!await validAddr(tx.recipient))
     return false;
    // Pemeriksaan murah (nonce berurutan, saldo cukup) sebelum ECDSA.
    if(tx.nonce!==(nonces.get(tx.sender)||0))return false;
    if((bal.get(tx.sender)||0)<tx.amount+tx.fee)return false;
    if(!await verifyTxSignature(tx,digests[j]))return false;
    bal.set(tx.sender,bal.get(tx.sender)-tx.amount-tx.fee);
    bal.set(tx.recipient,(bal.get(tx.recipient)||0)+tx.amount);
    nonces.set(tx.sender,tx.nonce+1);}
   immature.push({at:i+COINBASE_MATURITY,to:cb.recipient,amount:cb.amount});
  }
  return true;
 }catch(e){return false;}}
// --- BIP39 12 kata + BIP32 m/44'/8333'/akun'/0/0, SAMA PERSIS dengan
// Android (Bip39.java): seed PBKDF2-HMAC-SHA512(mnemonic NFKD,"mnemonic",2048).
const BIP39_WORDS="abandon ability able about above absent absorb abstract absurd abuse access accident account accuse achieve acid acoustic acquire across act action actor actress actual adapt add addict address adjust admit adult advance advice aerobic affair afford afraid again age agent agree ahead aim air airport aisle alarm album alcohol alert alien all alley allow almost alone alpha already also alter always amateur amazing among amount amused analyst anchor ancient anger angle angry animal ankle announce annual another answer antenna antique anxiety any apart apology appear apple approve april arch arctic area arena argue arm armed armor army around arrange arrest arrive arrow art artefact artist artwork ask aspect assault asset assist assume asthma athlete atom attack attend attitude attract auction audit august aunt author auto autumn average avocado avoid awake aware away awesome awful awkward axis baby bachelor bacon badge bag balance balcony ball bamboo banana banner bar barely bargain barrel base basic basket battle beach bean beauty because become beef before begin behave behind believe below belt bench benefit best betray better between beyond bicycle bid bike bind biology bird birth bitter black blade blame blanket blast bleak bless blind blood blossom blouse blue blur blush board boat body boil bomb bone bonus book boost border boring borrow boss bottom bounce box boy bracket brain brand brass brave bread breeze brick bridge brief bright bring brisk broccoli broken bronze broom brother brown brush bubble buddy budget buffalo build bulb bulk bullet bundle bunker burden burger burst bus business busy butter buyer buzz cabbage cabin cable cactus cage cake call calm camera camp can canal cancel candy cannon canoe canvas canyon capable capital captain car carbon card cargo carpet carry cart case cash casino castle casual cat catalog catch category cattle caught cause caution cave ceiling celery cement census century cereal certain chair chalk champion change chaos chapter charge chase chat cheap check cheese chef cherry chest chicken chief child chimney choice choose chronic chuckle chunk churn cigar cinnamon circle citizen city civil claim clap clarify claw clay clean clerk clever click client cliff climb clinic clip clock clog close cloth cloud clown club clump cluster clutch coach coast coconut code coffee coil coin collect color column combine come comfort comic common company concert conduct confirm congress connect consider control convince cook cool copper copy coral core corn correct cost cotton couch country couple course cousin cover coyote crack cradle craft cram crane crash crater crawl crazy cream credit creek crew cricket crime crisp critic crop cross crouch crowd crucial cruel cruise crumble crunch crush cry crystal cube culture cup cupboard curious current curtain curve cushion custom cute cycle dad damage damp dance danger daring dash daughter dawn day deal debate debris decade december decide decline decorate decrease deer defense define defy degree delay deliver demand demise denial dentist deny depart depend deposit depth deputy derive describe desert design desk despair destroy detail detect develop device devote diagram dial diamond diary dice diesel diet differ digital dignity dilemma dinner dinosaur direct dirt disagree discover disease dish dismiss disorder display distance divert divide divorce dizzy doctor document dog doll dolphin domain donate donkey donor door dose double dove draft dragon drama drastic draw dream dress drift drill drink drip drive drop drum dry duck dumb dune during dust dutch duty dwarf dynamic eager eagle early earn earth easily east easy echo ecology economy edge edit educate effort egg eight either elbow elder electric elegant element elephant elevator elite else embark embody embrace emerge emotion employ empower empty enable enact end endless endorse enemy energy enforce engage engine enhance enjoy enlist enough enrich enroll ensure enter entire entry envelope episode equal equip era erase erode erosion error erupt escape essay essence estate eternal ethics evidence evil evoke evolve exact example excess exchange excite exclude excuse execute exercise exhaust exhibit exile exist exit exotic expand expect expire explain expose express extend extra eye eyebrow fabric face faculty fade faint faith fall false fame family famous fan fancy fantasy farm fashion fat fatal father fatigue fault favorite feature february federal fee feed feel female fence festival fetch fever few fiber fiction field figure file film filter final find fine finger finish fire firm first fiscal fish fit fitness fix flag flame flash flat flavor flee flight flip float flock floor flower fluid flush fly foam focus fog foil fold follow food foot force forest forget fork fortune forum forward fossil foster found fox fragile frame frequent fresh friend fringe frog front frost frown frozen fruit fuel fun funny furnace fury future gadget gain galaxy gallery game gap garage garbage garden garlic garment gas gasp gate gather gauge gaze general genius genre gentle genuine gesture ghost giant gift giggle ginger giraffe girl give glad glance glare glass glide glimpse globe gloom glory glove glow glue goat goddess gold good goose gorilla gospel gossip govern gown grab grace grain grant grape grass gravity great green grid grief grit grocery group grow grunt guard guess guide guilt guitar gun gym habit hair half hammer hamster hand happy harbor hard harsh harvest hat have hawk hazard head health heart heavy hedgehog height hello helmet help hen hero hidden high hill hint hip hire history hobby hockey hold hole holiday hollow home honey hood hope horn horror horse hospital host hotel hour hover hub huge human humble humor hundred hungry hunt hurdle hurry hurt husband hybrid ice icon idea identify idle ignore ill illegal illness image imitate immense immune impact impose improve impulse inch include income increase index indicate indoor industry infant inflict inform inhale inherit initial inject injury inmate inner innocent input inquiry insane insect inside inspire install intact interest into invest invite involve iron island isolate issue item ivory jacket jaguar jar jazz jealous jeans jelly jewel job join joke journey joy judge juice jump jungle junior junk just kangaroo keen keep ketchup key kick kid kidney kind kingdom kiss kit kitchen kite kitten kiwi knee knife knock know lab label labor ladder lady lake lamp language laptop large later latin laugh laundry lava law lawn lawsuit layer lazy leader leaf learn leave lecture left leg legal legend leisure lemon lend length lens leopard lesson letter level liar liberty library license life lift light like limb limit link lion liquid list little live lizard load loan lobster local lock logic lonely long loop lottery loud lounge love loyal lucky luggage lumber lunar lunch luxury lyrics machine mad magic magnet maid mail main major make mammal man manage mandate mango mansion manual maple marble march margin marine market marriage mask mass master match material math matrix matter maximum maze meadow mean measure meat mechanic medal media melody melt member memory mention menu mercy merge merit merry mesh message metal method middle midnight milk million mimic mind minimum minor minute miracle mirror misery miss mistake mix mixed mixture mobile model modify mom moment monitor monkey monster month moon moral more morning mosquito mother motion motor mountain mouse move movie much muffin mule multiply muscle museum mushroom music must mutual myself mystery myth naive name napkin narrow nasty nation nature near neck need negative neglect neither nephew nerve nest net network neutral never news next nice night noble noise nominee noodle normal north nose notable note nothing notice novel now nuclear number nurse nut oak obey object oblige obscure observe obtain obvious occur ocean october odor off offer office often oil okay old olive olympic omit once one onion online only open opera opinion oppose option orange orbit orchard order ordinary organ orient original orphan ostrich other outdoor outer output outside oval oven over own owner oxygen oyster ozone pact paddle page pair palace palm panda panel panic panther paper parade parent park parrot party pass patch path patient patrol pattern pause pave payment peace peanut pear peasant pelican pen penalty pencil people pepper perfect permit person pet phone photo phrase physical piano picnic picture piece pig pigeon pill pilot pink pioneer pipe pistol pitch pizza place planet plastic plate play please pledge pluck plug plunge poem poet point polar pole police pond pony pool popular portion position possible post potato pottery poverty powder power practice praise predict prefer prepare present pretty prevent price pride primary print priority prison private prize problem process produce profit program project promote proof property prosper protect proud provide public pudding pull pulp pulse pumpkin punch pupil puppy purchase purity purpose purse push put puzzle pyramid quality quantum quarter question quick quit quiz quote rabbit raccoon race rack radar radio rail rain raise rally ramp ranch random range rapid rare rate rather raven raw razor ready real reason rebel rebuild recall receive recipe record recycle reduce reflect reform refuse region regret regular reject relax release relief rely remain remember remind remove render renew rent reopen repair repeat replace report require rescue resemble resist resource response result retire retreat return reunion reveal review reward rhythm rib ribbon rice rich ride ridge rifle right rigid ring riot ripple risk ritual rival river road roast robot robust rocket romance roof rookie room rose rotate rough round route royal rubber rude rug rule run runway rural sad saddle sadness safe sail salad salmon salon salt salute same sample sand satisfy satoshi sauce sausage save say scale scan scare scatter scene scheme school science scissors scorpion scout scrap screen script scrub sea search season seat second secret section security seed seek segment select sell seminar senior sense sentence series service session settle setup seven shadow shaft shallow share shed shell sheriff shield shift shine ship shiver shock shoe shoot shop short shoulder shove shrimp shrug shuffle shy sibling sick side siege sight sign silent silk silly silver similar simple since sing siren sister situate six size skate sketch ski skill skin skirt skull slab slam sleep slender slice slide slight slim slogan slot slow slush small smart smile smoke smooth snack snake snap sniff snow soap soccer social sock soda soft solar soldier solid solution solve someone song soon sorry sort soul sound soup source south space spare spatial spawn speak special speed spell spend sphere spice spider spike spin spirit split spoil sponsor spoon sport spot spray spread spring spy square squeeze squirrel stable stadium staff stage stairs stamp stand start state stay steak steel stem step stereo stick still sting stock stomach stone stool story stove strategy street strike strong struggle student stuff stumble style subject submit subway success such sudden suffer sugar suggest suit summer sun sunny sunset super supply supreme sure surface surge surprise surround survey suspect sustain swallow swamp swap swarm swear sweet swift swim swing switch sword symbol symptom syrup system table tackle tag tail talent talk tank tape target task taste tattoo taxi teach team tell ten tenant tennis tent term test text thank that theme then theory there they thing this thought three thrive throw thumb thunder ticket tide tiger tilt timber time tiny tip tired tissue title toast tobacco today toddler toe together toilet token tomato tomorrow tone tongue tonight tool tooth top topic topple torch tornado tortoise toss total tourist toward tower town toy track trade traffic tragic train transfer trap trash travel tray treat tree trend trial tribe trick trigger trim trip trophy trouble truck true truly trumpet trust truth try tube tuition tumble tuna tunnel turkey turn turtle twelve twenty twice twin twist two type typical ugly umbrella unable unaware uncle uncover under undo unfair unfold unhappy uniform unique unit universe unknown unlock until unusual unveil update upgrade uphold upon upper upset urban urge usage use used useful useless usual utility vacant vacuum vague valid valley valve van vanish vapor various vast vault vehicle velvet vendor venture venue verb verify version very vessel veteran viable vibrant vicious victory video view village vintage violin virtual virus visa visit visual vital vivid vocal voice void volcano volume vote voyage wage wagon wait walk wall walnut want warfare warm warrior wash wasp waste water wave way wealth weapon wear weasel weather web wedding weekend weird welcome west wet whale what wheat wheel when where whip whisper wide width wife wild will win window wine wing wink winner winter wire wisdom wise wish witness wolf woman wonder wood wool word work world worry worth wrap wreck wrestle wrist write wrong yard year yellow you young youth zebra zero zone zoo".split(" ");
const BIP39_INDEX=new Map(BIP39_WORDS.map((w,i)=>[w,i]));
async function mnemonicFromEntropy(entropy){
 if(!(entropy instanceof Uint8Array)||entropy.length!==16)
  throw Error("entropi harus 16 byte");
 const hash=await sha256(entropy);
 let bits="";for(const b of entropy)bits+=b.toString(2).padStart(8,"0");
 bits+=hash[0].toString(2).padStart(8,"0").slice(0,4);
 const out=[];for(let i=0;i<12;i++)
  out.push(BIP39_WORDS[parseInt(bits.slice(i*11,i*11+11),2)]);
 return out.join(" ");}
async function generateMnemonic(){
 return mnemonicFromEntropy(crypto.getRandomValues(new Uint8Array(16)));}
function normalizeMnemonic(m){
 return typeof m==="string"?m.trim().toLowerCase().split(/\s+/).join(" "):"";}
async function validMnemonic(mnemonic){
 const words=normalizeMnemonic(mnemonic).split(" ");
 if(words.length!==12)return false;
 let bits="";for(const w of words){const i=BIP39_INDEX.get(w);
  if(i===undefined)return false;bits+=i.toString(2).padStart(11,"0");}
 const entropy=new Uint8Array(16);
 for(let i=0;i<16;i++)entropy[i]=parseInt(bits.slice(i*8,i*8+8),2);
 return await mnemonicFromEntropy(entropy)===words.join(" ");}
async function seedFromMnemonic(mnemonic){
 const norm=normalizeMnemonic(mnemonic).normalize("NFKD");
 const base=await subtle.importKey("raw",enc.encode(norm),"PBKDF2",false,["deriveBits"]);
 return new Uint8Array(await subtle.deriveBits(
  {name:"PBKDF2",salt:enc.encode("mnemonic"),iterations:2048,hash:"SHA-512"},base,512));}
async function hmacSha512(key,data){
 const k=await subtle.importKey("raw",key,{name:"HMAC",hash:"SHA-512"},false,["sign"]);
 return new Uint8Array(await subtle.sign("HMAC",k,data));}
const ser32=i=>Uint8Array.from([(i>>>24)&255,(i>>>16)&255,(i>>>8)&255,i&255]);
async function derivePrivFromMnemonic(mnemonic,account=0){
 if(!Number.isSafeInteger(account)||account<0||account>=20)
  throw Error("nomor akun di luar rentang");
 if(!await validMnemonic(mnemonic))throw Error("frasa pemulihan tidak valid");
 const master=await hmacSha512(enc.encode("Bitcoin seed"),
  await seedFromMnemonic(mnemonic));
 let priv=BigInt("0x"+hex(master.slice(0,32)));
 if(priv===0n||priv>=N)throw Error("master key BIP32 tidak valid");
 let chain=master.slice(32,64);
 const path=[44+0x80000000,8333+0x80000000,account+0x80000000,0,0];
 for(const index of path){
  let data;
  if(index>=0x80000000)data=cat([0],big32(priv),ser32(index));
  else{const[x,y]=mul(priv);
   data=cat(Uint8Array.from([y%2n===0n?2:3,...big32(x)]),ser32(index));}
  const out=await hmacSha512(chain,data);
  const il=BigInt("0x"+hex(out.slice(0,32)));
  if(il>=N)throw Error("derivasi BIP32 tidak valid");
  priv=mod(il+priv,N);
  if(priv===0n)throw Error("derivasi menghasilkan kunci nol");
  chain=out.slice(32,64);}
 return priv;}

// Jumlah maksimum yang dapat dikirim: saldo dapat digunakan dikurangi fee,
// karena pengirim membayar amount+fee. Nol bila saldo tidak menutup fee.
function maxSendableLi(spendable,fee){
 if(!Number.isSafeInteger(spendable)||spendable<0||!validFee(fee))return 0;
 return Math.max(0,spendable-fee);}
// --- Penjaga kirim: parser permintaan pembayaran QR/tempel yang ketat,
// sama persis dengan SendGuard.java Android. Format diterima:
//   CT... | chinesetahil:CT... | chinesetahil:CT...?amount=1.5
// Parameter lain/dobel, fragmen, persen-encoding, skema lain ditolak.
async function parsePaymentRequest(text){
 if(typeof text!=="string")return null;
 const s=text.trim();
 if(!s||s.length>128||/[\u0000-\u0020%#"< >]/.test(s))return null;
 let rest=s;
 if(rest.startsWith("chinesetahil:"))rest=rest.slice("chinesetahil:".length);
 else if(rest.includes(":"))return null;
 let address=rest,amountLi=null;
 const q=rest.indexOf("?");
 if(q>=0){address=rest.slice(0,q);const query=rest.slice(q+1);
  if(!query.startsWith("amount=")||query.includes("&")||query.includes("?"))return null;
  amountLi=parseAmountLi(query.slice("amount=".length));
  if(amountLi===null)return null;}
 if(!await validAddress(address))return null;
 return{address,amountLi};}
// Jumlah pada URI permintaan pembayaran adalah jumlah yang diterima
// penerima; fee transaksi dibayar pengirim di atas jumlah tersebut.
function paymentUri(address,amountLi){
 if(typeof address!=="string"||!address.startsWith("CT"))return null;
 if(amountLi===null||amountLi===undefined)return"chinesetahil:"+address;
 if(!Number.isSafeInteger(amountLi)||amountLi<=0||amountLi>MAX_SUPPLY_LI)return null;
 return"chinesetahil:"+address+"?amount="+Math.floor(amountLi/1000)+"."
  +String(amountLi%1000).padStart(3,"0");}
const groupedAddress=a=>typeof a==="string"?a.replace(/(.{4})/g,"$1 ").trim():"";
// --- Kode QR terima, dibuat lokal tanpa pustaka luar. Versi tetap 8,
// tingkat koreksi kesalahan M, mode byte: kapasitas 152 byte, cukup untuk
// URI permintaan pembayaran CT terpanjang. Matriks dikembalikan tanpa
// zona tenang; pemanggil wajib menggambar zona tenang putih di sekelilingnya.
const QR_SIZE=49,QR_DATA_CODEWORDS=154,QR_EC_PER_BLOCK=22;
const QR_BLOCK_SIZES=[38,38,39,39];
const GF_EXP=new Uint8Array(512),GF_LOG=new Uint8Array(256);
{let x=1;for(let i=0;i<255;i++){GF_EXP[i]=x;GF_LOG[x]=i;
  x<<=1;if(x&0x100)x^=0x11d;}
 for(let i=255;i<512;i++)GF_EXP[i]=GF_EXP[i-255];}
const gfMul=(a,b)=>a&&b?GF_EXP[GF_LOG[a]+GF_LOG[b]]:0;
function qrErrorCorrection(data){
 // Polinomial generator Reed-Solomon derajat QR_EC_PER_BLOCK.
 let gen=[1];
 for(let i=0;i<QR_EC_PER_BLOCK;i++){
  const next=new Array(gen.length+1).fill(0);
  for(let j=0;j<gen.length;j++){
   next[j]^=gfMul(gen[j],GF_EXP[i]);
   next[j+1]^=gen[j];}
  gen=next;}
 const rem=new Array(QR_EC_PER_BLOCK).fill(0);
 for(const byte of data){
  const factor=byte^rem.shift();rem.push(0);
  for(let i=0;i<QR_EC_PER_BLOCK;i++)
   rem[i]^=gfMul(gen[QR_EC_PER_BLOCK-1-i],factor);}
 return rem;}
function qrDataCodewords(bytes){
 const bits=[];
 const push=(value,length)=>{
  for(let i=length-1;i>=0;i--)bits.push((value>>>i)&1);};
 push(0b0100,4);push(bytes.length,8);
 for(const byte of bytes)push(byte,8);
 const capacity=QR_DATA_CODEWORDS*8;
 push(0,Math.min(4,capacity-bits.length));
 while(bits.length%8)bits.push(0);
 const out=[];
 for(let i=0;i<bits.length;i+=8){
  let byte=0;for(let j=0;j<8;j++)byte=(byte<<1)|bits[i+j];out.push(byte);}
 for(let pad=0;out.length<QR_DATA_CODEWORDS;pad++)
  out.push(pad%2?0x11:0xec);
 return out;}
function qrMatrix(text){
 if(typeof text!=="string"||!text)return null;
 const bytes=enc.encode(text);
 if(bytes.length>152)return null;
 const data=qrDataCodewords(bytes);
 const blocks=[];let offset=0;
 for(const size of QR_BLOCK_SIZES){
  const block=data.slice(offset,offset+size);offset+=size;
  blocks.push({data:block,ec:qrErrorCorrection(block)});}
 const codewords=[];
 for(let i=0;i<39;i++)for(const block of blocks)
  if(i<block.data.length)codewords.push(block.data[i]);
 for(let i=0;i<QR_EC_PER_BLOCK;i++)for(const block of blocks)
  codewords.push(block.ec[i]);
 const modules=Array.from({length:QR_SIZE},()=>new Array(QR_SIZE).fill(false));
 const isFunction=Array.from({length:QR_SIZE},()=>new Array(QR_SIZE).fill(false));
 const set=(x,y,value)=>{
  if(x>=0&&x<QR_SIZE&&y>=0&&y<QR_SIZE){
   modules[y][x]=!!value;isFunction[y][x]=true;}};
 // Pola waktu digambar lebih dulu, lalu ditimpa pola penemu/penyelarasan
 // di tempat keduanya bersinggungan.
 for(let i=0;i<QR_SIZE;i++){set(6,i,i%2===0);set(i,6,i%2===0);}
 // Pola penemu beserta pemisah di tiga sudut.
 for(const[cx,cy]of[[3,3],[QR_SIZE-4,3],[3,QR_SIZE-4]])
  for(let dy=-4;dy<=4;dy++)for(let dx=-4;dx<=4;dx++){
   const dist=Math.max(Math.abs(dx),Math.abs(dy));
   set(cx+dx,cy+dy,dist!==2&&dist!==4);}
 // Pola penyelarasan versi 8: pusat 6, 24, 42.
 for(const cy of[6,24,42])for(const cx of[6,24,42]){
  if((cx===6&&cy===6)||(cx===6&&cy===42)||(cx===42&&cy===6))continue;
  for(let dy=-2;dy<=2;dy++)for(let dx=-2;dx<=2;dx++)
   set(cx+dx,cy+dy,Math.max(Math.abs(dx),Math.abs(dy))!==1);}
 // Cadangkan area informasi format persis posisinya, tanpa menimpa
 // modul pola waktu di (8,6) dan (6,8).
 for(let i=0;i<=5;i++)set(8,i,false);
 set(8,7,false);set(8,8,false);set(7,8,false);
 for(let i=9;i<15;i++)set(14-i,8,false);
 for(let i=0;i<8;i++)set(QR_SIZE-1-i,8,false);
 for(let i=8;i<15;i++)set(8,QR_SIZE-15+i,false);
 for(let i=0;i<6;i++)for(let j=0;j<3;j++){
  set(QR_SIZE-11+j,i,false);set(i,QR_SIZE-11+j,false);}
 // Tempatkan bit data zigzag dari kanan bawah, lewati kolom waktu 6.
 let bitIndex=0;
 const totalBits=codewords.length*8;
 for(let right=QR_SIZE-1;right>=1;right-=2){
  if(right===6)right=5;
  for(let vertical=0;vertical<QR_SIZE;vertical++){
   for(let j=0;j<2;j++){
    const x=right-j;
    const upward=((right+1)&2)===0;
    const y=upward?QR_SIZE-1-vertical:vertical;
    if(!isFunction[y][x]){
     let bit=false;
     if(bitIndex<totalBits)
      bit=((codewords[bitIndex>>>3]>>>(7-(bitIndex&7)))&1)===1;
     bitIndex++;
     // Masker 0: balik modul data bila (baris + kolom) genap.
     if((x+y)%2===0)bit=!bit;
     modules[y][x]=bit;}}}}
 // Informasi format: tingkat M (00) + masker 0, BCH, masker format tetap.
 let formatData=0,formatRem=formatData;
 for(let i=0;i<10;i++)
  formatRem=(formatRem<<1)^(((formatRem>>>9)&1)*0x537);
 const formatBits=((formatData<<10)|formatRem)^0x5412;
 const formatBit=i=>((formatBits>>>i)&1)===1;
 for(let i=0;i<=5;i++)set(8,i,formatBit(i));
 set(8,7,formatBit(6));set(8,8,formatBit(7));set(7,8,formatBit(8));
 for(let i=9;i<15;i++)set(14-i,8,formatBit(i));
 for(let i=0;i<8;i++)set(QR_SIZE-1-i,8,formatBit(i));
 for(let i=8;i<15;i++)set(8,QR_SIZE-15+i,formatBit(i));
 set(8,QR_SIZE-8,true); // modul gelap selalu
 // Informasi versi 8, BCH 18 bit.
 let versionRem=8;
 for(let i=0;i<12;i++)
  versionRem=(versionRem<<1)^(((versionRem>>>11)&1)*0x1f25);
 const versionBits=(8<<12)|versionRem;
 for(let i=0;i<18;i++){
  const bit=((versionBits>>>i)&1)===1;
  set(QR_SIZE-11+(i%3),Math.floor(i/3),bit);
  set(Math.floor(i/3),QR_SIZE-11+(i%3),bit);}
 return modules;}
function looksSimilar(a,b){
 if(typeof a!=="string"||typeof b!=="string"||a===b)return false;
 if(a.length<12||b.length<12)return false;
 return a.slice(0,6)===b.slice(0,6)&&a.slice(-4)===b.slice(-4);}
async function clipboardHijacked(pastedAddress,clipboardNow){
 if(!pastedAddress||typeof clipboardNow!=="string")return false;
 const now=await parsePaymentRequest(clipboardNow);
 return!!now&&now.address!==pastedAddress;}
if(typeof module!=="undefined")module.exports={walletFromPriv,makeTx,validAddress,
 encryptPriv,decryptPriv,parseVaultBlob,balancesFromChain,newPriv,parseAmountLi,
 isSafeHttpsUrl,validateChain,validateChainFull,parseChainJson,validTxEncoding,mnemonicFromEntropy,generateMnemonic,validMnemonic,
 seedFromMnemonic,derivePrivFromMnemonic,parsePaymentRequest,paymentUri,groupedAddress,qrMatrix,looksSimilar,clipboardHijacked,MAX_SUPPLY_LI,VAULT_ITERATIONS,MIN_FEE_LI,FEE_TIERS,
 recommendedFeeForMempool,parseFeeQuote,validFee,maxSendableLi,canonicalTx};
