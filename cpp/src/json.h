#pragma once
// Modul: Parser/serializer JSON minimal dan konversi tx/blok/rantai.
// Kode dipindahkan apa adanya dari main.cpp (refactor struktur,
// tanpa perubahan konsensus/perilaku).
#include "block.h"
// ---- JSON minimal (parser + serializer, kompatibel Python) ----
struct Json {
    enum Type{NUL,BOOL,NUM,STR,ARR,OBJ} type=NUL;
    bool b=false; long long n=0; string s;
    vector<Json> a; map<string,Json> o;
    static Json str(const string& v){Json j;j.type=STR;j.s=v;return j;}
    static Json num(long long v){Json j;j.type=NUM;j.n=v;return j;}
    static Json boolean(bool v){Json j;j.type=BOOL;j.b=v;return j;}
    const Json* get(const string& k) const { auto it=o.find(k); return it==o.end()?nullptr:&it->second; }
    string dump() const {
        ostringstream out;
        if(type==NUL) out<<"null";
        else if(type==BOOL) out<<(b?"true":"false");
        else if(type==NUM) out<<n;
        else if(type==STR){ out<<'"'<<Tx::esc(s)<<'"'; }
        else if(type==ARR){ out<<'['; for(size_t i=0;i<a.size();i++) out<<(i?",":"")<<a[i].dump(); out<<']'; }
        else { out<<'{'; bool f=true; for(auto&kv:o){ out<<(f?"":",")<<Json::str(kv.first).dump()<<": "<<kv.second.dump(); f=false; } out<<'}'; }
        return out.str();
    }
};
struct JsonParser {
    string s; size_t i=0;
    void ws(){ while(i<s.size() && (s[i]==' '||s[i]=='\t'||s[i]=='\n'||s[i]=='\r')) i++; }
    bool parse(Json& out){ return parseDepth(out, 0); }
    bool parseDepth(Json& out, int depth){
        if(depth>32) return false;  // anti stack-overflow nesting
        ws(); if(i>=s.size()) return false;
        char c=s[i];
        if(c=='{'){ i++; out.type=Json::OBJ; ws();
            if(i<s.size()&&s[i]=='}'){i++;return true;}
            while(true){ Json k; if(!parseDepth(k,depth+1)||k.type!=Json::STR) return false; ws();
                if(i>=s.size()||s[i]!=':') return false;
                i++; Json v; if(!parseDepth(v,depth+1)) return false;
                if(out.o.count(k.s)) return false;  // duplicate key ditolak
                out.o[k.s]=v; ws(); if(i<s.size()&&s[i]==','){i++;continue;}
                if(i<s.size()&&s[i]=='}'){i++;return true;} return false; }
        }
        if(c=='['){ i++; out.type=Json::ARR; ws();
            if(i<s.size()&&s[i]==']'){i++;return true;}
            while(true){ Json v; if(!parseDepth(v,depth+1)) return false; out.a.push_back(v); ws();
                if(out.a.size()>100000) return false;
                if(i<s.size()&&s[i]==','){i++;continue;}
                if(i<s.size()&&s[i]==']'){i++;return true;} return false; }
        }
        if(c=='"'){ i++; out.type=Json::STR;
            while(i<s.size()&&s[i]!='"'){
                unsigned char ch=s[i];
                if(ch<0x20) return false;
                if(ch=='\\'){
                    if(i+1>=s.size()) return false;
                    char e=s[++i];
                    if(e=='"'||e=='\\'||e=='/') out.s+=e;
                    else if(e=='b') out.s+='\b';
                    else if(e=='f') out.s+='\f';
                    else if(e=='n') out.s+='\n';
                    else if(e=='r') out.s+='\r';
                    else if(e=='t') out.s+='\t';
                    else if(e=='u'){
                        if(i+4>=s.size()) return false;
                        string hex=s.substr(i+1,4);
                        if(!isHex(hex,4)) return false;
                        unsigned cp=(unsigned)stoul(hex,nullptr,16); i+=4;
                        if(cp>=0xD800&&cp<=0xDBFF){  // surrogate pair sah -> satu codepoint
                            if(i+6>=s.size()||s[i+1]!='\\'||s[i+2]!='u') return false;
                            string hex2=s.substr(i+3,4);
                            if(!isHex(hex2,4)) return false;
                            unsigned lo=(unsigned)stoul(hex2,nullptr,16);
                            if(lo<0xDC00||lo>0xDFFF) return false;
                            cp=0x10000+((cp-0xD800)<<10)+(lo-0xDC00); i+=6;
                        } else if(cp>=0xDC00&&cp<=0xDFFF) return false;  // lone surrogate ditolak
                        if(cp<0x80) out.s+=(char)cp;
                        else if(cp<0x800){ out.s+=(char)(0xC0|(cp>>6)); out.s+=(char)(0x80|(cp&63)); }
                        else if(cp<0x10000){ out.s+=(char)(0xE0|(cp>>12)); out.s+=(char)(0x80|((cp>>6)&63)); out.s+=(char)(0x80|(cp&63)); }
                        else { out.s+=(char)(0xF0|(cp>>18)); out.s+=(char)(0x80|((cp>>12)&63)); out.s+=(char)(0x80|((cp>>6)&63)); out.s+=(char)(0x80|(cp&63)); }
                    } else return false;
                    i++;
                } else if(ch>=0x80){
                    // UTF-8 ketat persis Python: tolak overlong, surrogate, >U+10FFFF
                    int need = (ch>=0xF0&&ch<=0xF4)?3:(ch>=0xE0)?2:(ch>=0xC2)?1:-1;
                    if(need<0 || i+need>=s.size()) return false;
                    unsigned cp = need==3?(ch&7):need==2?(ch&15):(ch&31);
                    for(int k=1;k<=need;k++){
                        unsigned char cc=(unsigned char)s[i+k];
                        if((cc&0xC0)!=0x80) return false;
                        cp=(cp<<6)|(cc&63);
                    }
                    unsigned mincp = need==3?0x10000:need==2?0x800:0x80;
                    if(cp<mincp||cp>0x10FFFF||(cp>=0xD800&&cp<=0xDFFF)) return false;
                    out.s+=s.substr(i,need+1); i+=need+1;
                } else out.s+=s[i++];
                if(out.s.size()>1024*1024) return false;
            }
            if(i>=s.size()) return false;
            i++; return true;
        }
        if(s.compare(i,4,"true")==0){i+=4;out=Json::boolean(true);return true;}
        if(s.compare(i,5,"false")==0){i+=5;out=Json::boolean(false);return true;}
        if(s.compare(i,4,"null")==0){i+=4;out.type=Json::NUL;return true;}
        // angka: hanya integer desimal ketat (float/eksponen ditolak, anti beda konsensus)
        size_t start=i; if(i<s.size()&&s[i]=='-') i++;
        if(i>=s.size()||!isdigit((unsigned char)s[i])) return false;
        if(s[i]=='0') i++;
        else while(i<s.size()&&isdigit((unsigned char)s[i])) i++;
        if(i<s.size()&&(s[i]=='.'||s[i]=='e'||s[i]=='E')) return false;
        long long v;
        if(!parseLL(s.substr(start,i-start),v)) return false;
        out=Json::num(v); return true;
    }
};
static bool parseJson(const string& s, Json& out){
    out = Json();  // objek bekas tidak boleh memicu duplicate-key palsu
    if(s.size()>10*1024*1024) return false;
    JsonParser p{s,0};
    if(!p.parse(out)) return false;
    p.ws(); return p.i==s.size();  // tolak sampah sesudah JSON
}
static Json txToJson(const Tx& t){
    Json j; j.type=Json::OBJ;
    j.o["sender"]=Json::str(t.sender); j.o["recipient"]=Json::str(t.recipient);
    j.o["amount"]=Json::num(t.amount);
    if (t.sender != "COINBASE") j.o["fee"]=Json::num(t.fee);
    j.o["nonce"]=Json::num(t.nonce);
    j.o["pubkey"]=Json::str(t.pubkey);
    Json sig; sig.type=Json::ARR; for(auto&x:t.sig) sig.a.push_back(Json::str(x));
    j.o["sig"]=sig; j.o["txid"]=Json::str(t.txid());
    return j;
}
static bool txFromJson(const Json& j, Tx& t){
    if(j.type!=Json::OBJ) return false;
    auto *se=j.get("sender"),*re=j.get("recipient"),*am=j.get("amount"),*fe=j.get("fee"),*no=j.get("nonce"),
         *pk=j.get("pubkey"),*sg=j.get("sig"),*id=j.get("txid");
    if(!se||se->type!=Json::STR) return false;
    bool isCoinbase = se->s == "COINBASE";
    // coinbase 7 kunci tanpa fee (genesis identik); tx biasa 8 kunci ber-fee.
    // fee float/bool sudah ditolak parser JSON (hanya integer ketat).
    if(j.o.size() != (isCoinbase ? 7u : 8u)) return false;
    if(!re||!am||!no||!pk||!sg||!id) return false;
    if(!isCoinbase && (!fe || fe->type!=Json::NUM)) return false;
    if(isCoinbase && fe) return false;
    if(re->type!=Json::STR||pk->type!=Json::STR||id->type!=Json::STR) return false;
    if(am->type!=Json::NUM||no->type!=Json::NUM||sg->type!=Json::ARR) return false;
    if(se->s.size()>40||re->s.size()>40||pk->s.size()>66||sg->a.size()>2) return false;
    t.sender=se->s; t.recipient=re->s; t.amount=am->n; t.fee=isCoinbase?0:fe->n;
    t.nonce=no->n; t.pubkey=pk->s; t.sig.clear();
    for(auto&x:sg->a){ if(x.type!=Json::STR||x.s.size()!=64) return false; t.sig.push_back(x.s); }
    if(!isHex(id->s,64) || id->s!=t.txid()) return false;
    return true;
}
static Json blockToJson(const Block& b){
    Json j; j.type=Json::OBJ;
    j.o["index"]=Json::num(b.index); j.o["timestamp"]=Json::num(b.timestamp);
    j.o["prev_hash"]=Json::str(b.prevHash); j.o["merkle_root"]=Json::str(b.merkle);
    j.o["nonce"]=Json::num(b.nonce); j.o["difficulty"]=Json::num(b.difficulty);
    j.o["hash"]=Json::str(b.hash);
    Json txs; txs.type=Json::ARR; for(auto&t:b.txs) txs.a.push_back(txToJson(t));
    j.o["txs"]=txs; return j;
}
static bool blockFromJson(const Json& j, Block& b){
    if(j.type!=Json::OBJ || j.o.size()!=8) return false;
    auto *ix=j.get("index"),*ts=j.get("timestamp"),*ph=j.get("prev_hash"),*mr=j.get("merkle_root"),
         *no=j.get("nonce"),*df=j.get("difficulty"),*ha=j.get("hash"),*tx=j.get("txs");
    if(!ix||!ts||!ph||!mr||!no||!df||!ha||!tx) return false;
    if(ix->type!=Json::NUM||ts->type!=Json::NUM||no->type!=Json::NUM||df->type!=Json::NUM) return false;
    if(ph->type!=Json::STR||mr->type!=Json::STR||ha->type!=Json::STR||tx->type!=Json::ARR) return false;
    if(df->n<3||df->n>8||ix->n<0||no->n<0||tx->a.empty()||tx->a.size()>100) return false;
    if(!isHex(ph->s,64)||!isHex(mr->s,64)||!isHex(ha->s,64)) return false;
    b.index=ix->n;b.timestamp=ts->n;b.prevHash=ph->s;b.merkle=mr->s;b.nonce=no->n;
    b.difficulty=(int)df->n;b.hash=ha->s;b.txs.clear();
    for(auto&tj:tx->a){ Tx t; if(!txFromJson(tj,t)) return false; b.txs.push_back(t); }
    return true;
}
static bool chainFromJson(const Json& j, vector<Block>& blocks){
    if(j.type!=Json::ARR || j.a.empty() || j.a.size()>1000000) return false;
    blocks.clear();
    for(auto&bj:j.a){ Block b; if(!blockFromJson(bj,b)) return false; blocks.push_back(b); }
    return true;
}
// Array blok JSON terserialisasi, di-cache per tip+ukuran rantai dan
// dibangun di luar g_mu dari snapshot. Polling GET /chain dan P2P
// get_chain memakai string yang sama sampai tip berubah.
struct CachedChainJson {
    shared_ptr<const string> blocksJson;
    long long height = -1;
};
static CachedChainJson blocksJsonCached() {
    // Single-flight: kunci pembangunan dipegang selama cek+build+store,
    // tetapi g_mu hanya dipegang singkat untuk snapshot/store, jadi
    // validasi blok dan mempool tidak ikut terblokir serialisasi.
    lock_guard<mutex> buildLock(g_cacheBuildMu);
    shared_ptr<const vector<Block>> snap;
    {
        lock_guard<mutex> lock(g_mu);
        reloadLocked();
        snap = chainSnapLocked();
        if (g_blocksJsonCache && g_cacheSize == snap->size()
            && !snap->empty() && g_cacheTip == snap->back().hash)
            return {g_blocksJsonCache, snap->back().index};
    }
    string out;
    out.reserve(snap->size() * 512 + 2);
    out = "[";
    for (size_t i = 0; i < snap->size(); i++) {
        if (i) out += ",";
        out += blockToJson((*snap)[i]).dump();
    }
    out += "]";
    auto built = make_shared<const string>(std::move(out));
    {
        lock_guard<mutex> lock(g_mu);
        if (!snap->empty() && g_chain.size() == snap->size()
            && g_chain.back().hash == snap->back().hash) {
            g_blocksJsonCache = built;
            g_cacheTip = snap->back().hash;
            g_cacheSize = snap->size();
        }
    }
    return {built, snap->empty() ? -1 : snap->back().index};
}
// Ringkasan rantai JSON terserialisasi dengan cache yang sama.
static shared_ptr<const string> summaryJsonCached() {
    lock_guard<mutex> buildLock(g_cacheBuildMu);
    shared_ptr<const vector<Block>> snap;
    {
        lock_guard<mutex> lock(g_mu);
        reloadLocked();
        snap = chainSnapLocked();
        if (g_summaryJsonCache && g_cacheSize == snap->size()
            && !snap->empty() && g_cacheTip == snap->back().hash)
            return g_summaryJsonCache;
    }
    ChainSummary sum = computeChainSummary(*snap);
    Json r; r.type = Json::OBJ;
    r.o["circulating_li"] = Json::num(sum.circulatingLi);
    r.o["difficulty"] = Json::num(sum.difficulty);
    r.o["height"] = Json::num(sum.height);
    r.o["tip"] = Json::str(sum.tip);
    r.o["total_blocks"] = Json::num(sum.totalBlocks);
    r.o["total_txs"] = Json::num(sum.totalTxs);
    auto built = make_shared<const string>(r.dump());
    {
        lock_guard<mutex> lock(g_mu);
        if (!snap->empty() && g_chain.size() == snap->size()
            && g_chain.back().hash == snap->back().hash) {
            g_summaryJsonCache = built;
            g_cacheTip = snap->back().hash;
            g_cacheSize = snap->size();
        }
    }
    return built;
}
// Peta saldo seluruh alamat untuk tip saat ini, dibangun sekali per
// tip (single-flight yang sama) di luar g_mu. Nilai spendableChain
// memakai spendableAt = tinggi tip + 1, persis jalur GET /balance
// sebelumnya; efek mempool tetap dihitung pemanggil per permintaan.
static shared_ptr<const map<string, AddrBalance>> balanceCacheCached(
        long long& heightOut) {
    lock_guard<mutex> buildLock(g_cacheBuildMu);
    shared_ptr<const vector<Block>> snap;
    {
        lock_guard<mutex> lock(g_mu);
        reloadLocked();
        snap = chainSnapLocked();
        heightOut = snap->empty() ? -1 : snap->back().index;
        if (g_balanceCache && g_cacheSize == snap->size()
            && !snap->empty() && g_cacheTip == snap->back().hash)
            return g_balanceCache;
    }
    auto built = make_shared<map<string, AddrBalance>>();
    long long spendableAt = heightOut + 1;
    for (auto& b : *snap) for (auto& t : b.txs) {
        if (t.sender != "COINBASE") {
            auto& s = (*built)[t.sender];
            s.total -= t.amount + t.fee;
            s.spendableChain -= t.amount + t.fee;
        }
        auto& r = (*built)[t.recipient];
        r.total += t.amount;
        if (t.sender != "COINBASE"
            || b.index + COINBASE_MATURITY <= spendableAt)
            r.spendableChain += t.amount;
    }
    {
        lock_guard<mutex> lock(g_mu);
        if (!snap->empty() && g_chain.size() == snap->size()
            && g_chain.back().hash == snap->back().hash) {
            g_balanceCache = built;
            g_cacheTip = snap->back().hash;
            g_cacheSize = snap->size();
        }
    }
    return built;
}
