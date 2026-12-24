# ChineseTahil Core
# Copyright (c) 2026 The ChineseTahil developers
# Distributed under the MIT software license, see the accompanying
# file LICENSE or https://opensource.org/licenses/MIT.
"""Tes explorer.html lewat Node: XSS dari node jahat, reorg (detail/tx yatim
tidak boleh tetap tampil), bentuk data rusak, reward halving era akhir.
Script diekstrak dari explorer.html dan dijalankan dengan stub DOM/fetch,
tanpa browser dan tanpa jaringan hidup."""
import json, os, shutil, subprocess, tempfile, unittest

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

HARNESS = r"""
const fs = require('fs'), vm = require('vm');
const html = fs.readFileSync(process.argv[2], 'utf8');
const script = html.split('<script>')[1].split('</script>')[0];
class El {
  constructor(id){ this.id=id; this._text=''; this._html='';
    this.value=''; this.placeholder=''; this.alt='';
    this.classList={toggle(){}}; }
  // setia DOM asli: textContent dan innerHTML saling menggantikan isi
  get textContent(){ return this._text; }
  set textContent(v){ this._text=String(v); this._html=''; }
  get innerHTML(){ return this._html; }
  set innerHTML(v){ this._html=String(v); if(v) this._text=''; }
  setAttribute(){} getAttribute(){return null} addEventListener(){}
  scrollIntoView(){}
}
const els = {};
let fetchQueue = [];
const sandbox = {
  console, setInterval: () => 0, setTimeout,
  localStorage: { getItem: () => null, setItem: () => {} },
  document: {
    documentElement: {}, title: '',
    getElementById: id => els[id] || (els[id] = new El(id)),
    querySelectorAll: () => [],
  },
  fetch: async url => {
    const data = fetchQueue.length ? fetchQueue.shift() : {blocks: []};
    return { json: async () => data };
  },
};
vm.createContext(sandbox);
vm.runInContext(script, sandbox);
const flush = () => new Promise(r => setTimeout(r, 20));
const out = {};
(async () => {
  const payload = '<script>alert(1)</script><img src=x onerror=alert(2)>';
  const txA = {sender: payload, recipient: payload, amount: 1000,
               txid: '9'.repeat(64), nonce: 0};
  const blockA = {index: 1, timestamp: 1735689660, hash: 'a'.repeat(64),
                  prev_hash: '0'.repeat(64), merkle_root: '8'.repeat(64),
                  nonce: 5, difficulty: 4, txs: [txA]};
  const genesis = {index: 0, timestamp: 1735689600, hash: '0'.repeat(64),
                   prev_hash: '0'.repeat(64), merkle_root: 'b'.repeat(64),
                   nonce: 31900, difficulty: 4,
                   txs: [{sender: 'COINBASE', recipient: 'CTBURN', amount: 50000,
                          txid: 'c'.repeat(64)}]};
  fetchQueue = [{blocks: [genesis, blockA]}];
  await sandbox.load(); await flush();
  out.chainviz = els.chainviz.innerHTML;
  out.blocksHtml = els.blocks.innerHTML;
  sandbox.showBlock(1);
  out.detailA = els.detail.innerHTML;
  // cari tx A lewat txid-nya (prefix payload tidak cocok hash/txid -> alamat)
  els.q.value = 'a'.repeat(10); await sandbox.cari(); await flush();
  out.resultA = els.result.innerHTML;
  // --- reorg: blok 1 diganti hash lain, tx A yatim ---
  const blockB = {index: 1, timestamp: 1735689720, hash: 'd'.repeat(64),
                  prev_hash: '0'.repeat(64), merkle_root: 'e'.repeat(64),
                  nonce: 7, difficulty: 4,
                  txs: [{sender: 'COINBASE', recipient: 'CTMINER', amount: 50000,
                         txid: 'f'.repeat(64)}]};
  fetchQueue = [{blocks: [genesis, blockB]}];
  await sandbox.load(); await flush();
  out.detailAfterReorg = els.detail.innerHTML;
  out.resultAfterReorg = els.result.innerHTML + '|' + els.result.textContent;
  out.blocksAfterReorg = els.blocks.innerHTML;
  // --- bentuk rusak dari node jahat: tidak crash, status error ---
  fetchQueue = [{blocks: [{index: payload, txs: 'bukanarray'}, null, 42]}];
  await sandbox.load(); await flush();
  out.livetxtMalformed = els.livetxt.textContent;
  out.chainvizMalformed = els.chainviz.innerHTML;
  // --- reward era 5 (tinggi 50000): core 1562 li = 1,562 CT, bukan 1,563 ---
  const many = [];
  for (let i = 0; i <= 50000; i++) {
    many.push({index: i, timestamp: 1735689600 + i * 60,
      hash: i.toString(16).padStart(64, '0'),
      prev_hash: i === 0 ? '0'.repeat(64) : (i - 1).toString(16).padStart(64, '0'),
      merkle_root: '3'.repeat(64), nonce: 1, difficulty: 3,
      txs: [{sender: 'COINBASE', recipient: 'CTMINER',
             amount: i === 50000 ? 1562 : 50000, txid: '4'.repeat(64)}]});
  }
  fetchQueue = [{blocks: many}];
  await sandbox.load(); await flush();
  out.rewardEra5 = els.reward.textContent;
  console.log(JSON.stringify(out));
})().catch(e => { console.error('HARNESS ERROR', e); process.exit(1); });
"""


@unittest.skipUnless(shutil.which("node"), "node tidak tersedia")
class TestExplorer(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as td:
            harness = os.path.join(td, "harness.js")
            with open(harness, "w") as f:
                f.write(HARNESS)
            r = subprocess.run(
                ["node", harness, os.path.join(BASE, "explorer.html")],
                capture_output=True, text=True, timeout=60)
            assert r.returncode == 0, r.stderr
            cls.out = json.loads(r.stdout.strip().splitlines()[-1])

    def test_xss_dari_node_jahat_dinetralkan(self):
        for key in ("chainviz", "blocksHtml", "detailA"):
            html = self.out[key]
            self.assertNotIn("<script>alert", html, key)
            self.assertNotIn("<img src=x onerror", html, key)
        self.assertIn("&lt;script&gt;", self.out["blocksHtml"])

    def test_reorg_detail_dan_hasil_yatim_dibersihkan(self):
        # detail blok lama (hash a...) tidak boleh tampil sebagai blok baru
        self.assertNotIn("a" * 64, self.out["detailAfterReorg"])
        self.assertNotIn("a" * 64, self.out["resultAfterReorg"])
        self.assertIn("d" * 64, self.out["blocksAfterReorg"])

    def test_bentuk_rusak_tidak_crash(self):
        self.assertTrue(self.out["livetxtMalformed"])
        self.assertNotIn("<script>", self.out["chainvizMalformed"])

    def test_reward_era5_sama_dengan_core(self):
        self.assertIn("1,562", self.out["rewardEra5"])


if __name__ == "__main__":
    unittest.main()


FEATURE_HARNESS = r"""
const fs = require('fs'), vm = require('vm');
const html = fs.readFileSync(process.argv[2], 'utf8');
const script = html.split('<script>')[1].split('</script>')[0];
class El {
  constructor(id){ this.id=id; this._t=''; this._h=''; this.value='';
    this.classList={toggle(){}}; }
  get textContent(){ return this._t; }
  set textContent(v){ this._t=String(v); this._h=''; }
  get innerHTML(){ return this._h; }
  set innerHTML(v){ this._h=String(v); if(v) this._t=''; }
  setAttribute(){} getAttribute(){return null} addEventListener(){}
  scrollIntoView(){}
}
const els = {}; let queue = []; let intervalMs = null; const store = {};
const sandbox = { console, setTimeout,
  setInterval: (fn, ms) => { intervalMs = ms; return 1; },
  localStorage: { getItem: k => store[k] || null,
                  setItem: (k, v) => store[k] = v },
  document: { documentElement: {}, title: '',
    getElementById: id => els[id] || (els[id] = new El(id)),
    querySelectorAll: () => [] },
  fetch: async url => { const d = queue.length ? queue.shift() : {error: 'x'};
                        return { json: async () => d }; } };
vm.createContext(sandbox); vm.runInContext(script, sandbox);
const flush = () => new Promise(r => setTimeout(r, 10));
const H = c => c.repeat(64);
const chain = [
 {index:0,timestamp:1735689600,hash:H('a'),prev_hash:H('0'),merkle_root:H('b'),
  nonce:31900,difficulty:4,
  txs:[{sender:'COINBASE',recipient:'CTBURN',amount:50000,txid:H('1')}]},
 {index:1,timestamp:1735689660,hash:H('c'),prev_hash:H('a'),merkle_root:H('d'),
  nonce:5,difficulty:4,
  txs:[{sender:'COINBASE',recipient:'CTMINER',amount:50000,txid:H('2')},
       {sender:'CTA',recipient:'CTB',amount:1500,txid:H('3')}]},
 {index:2,timestamp:1735689720,hash:H('e'),prev_hash:H('c'),merkle_root:H('f'),
  nonce:6,difficulty:4,
  txs:[{sender:'COINBASE',recipient:'CTMINER',amount:50000,txid:H('4')}]}];
const out = {};
(async () => {
  queue = [{blocks: chain}]; await sandbox.load(); await flush();
  out.interval = intervalMs; out.height = els.height.textContent;
  out.supply = els.supply.textContent; out.txcount = els.txcount.textContent;
  out.reward = els.reward.textContent; out.halving = els.halving.textContent;
  out.live = {};
  for (const lang of ['en','zh','id']) {
    sandbox.setLang(lang); await flush();
    out.live[lang] = els.livetxt.textContent;
    out['title_' + lang] = sandbox.document.title;
  }
  out.storedLang = store['ct-explorer-lang'];
  els.q.value = '1'; await sandbox.cari();
  out.searchNum = els.result.innerHTML.includes('Blok #1');
  els.q.value = 'eeeeeeee'; await sandbox.cari();
  out.searchHash = els.result.innerHTML.includes('Blok #2');
  els.q.value = '33333333'; await sandbox.cari();
  out.searchTx = els.result.innerHTML.includes('Transaksi di blok #1');
  els.q.value = '999'; await sandbox.cari();
  out.searchMissing = els.result.textContent;
  queue = [{balance:12345,spendable:10000,immature:2345}];
  els.q.value = 'CTSomeAddress'; await sandbox.cari(); await flush();
  out.searchBalance = els.result.innerHTML;
  queue = [{blocks:'rusak'}]; await sandbox.load(); await flush();
  out.errorLive = els.livetxt.textContent;
  queue = [{blocks: chain}]; await sandbox.load(); await flush();
  out.recoveryLive = els.livetxt.textContent;
  queue = [{blocks: [chain[0]]}]; await sandbox.load(); await flush();
  out.genesisSupply = els.supply.textContent;
  out.genesisNote = els.txnote.textContent;
  console.log(JSON.stringify(out));
})().catch(e => { console.error('HARNESS ERROR', e); process.exit(1); });
"""


@unittest.skipUnless(shutil.which("node"), "node tidak tersedia")
class TestExplorerFitur(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as td:
            harness = os.path.join(td, "harness.js")
            with open(harness, "w") as f:
                f.write(FEATURE_HARNESS)
            r = subprocess.run(
                ["node", harness, os.path.join(BASE, "explorer.html")],
                capture_output=True, text=True, timeout=60)
            assert r.returncode == 0, r.stderr
            cls.out = json.loads(r.stdout.strip().splitlines()[-1])

    def test_statistik_dan_polling(self):
        o = self.out
        self.assertEqual(o["interval"], 15000)
        self.assertEqual(o["height"], "#2")
        self.assertEqual(o["supply"], "100 CT")  # genesis dibakar, tak dihitung
        self.assertEqual(o["txcount"], "4")
        self.assertEqual(o["reward"], "50 CT")
        self.assertIn("9.998", o["halving"])

    def test_tiga_bahasa_render(self):
        o = self.out
        self.assertIn("Block #2", o["live"]["en"])
        self.assertIn("区块 #2", o["live"]["zh"])
        self.assertIn("Blok #2", o["live"]["id"])
        self.assertEqual(o["storedLang"], "id")

    def test_pencarian_semua_jenis(self):
        o = self.out
        self.assertTrue(o["searchNum"])
        self.assertTrue(o["searchHash"])
        self.assertTrue(o["searchTx"])
        self.assertIn("#999", o["searchMissing"])
        self.assertIn("12,345 CT", o["searchBalance"])

    def test_error_pulih_dan_genesis_saja(self):
        o = self.out
        self.assertIn("tidak dapat dihubungi", o["errorLive"])
        self.assertIn("Node aktif", o["recoveryLive"])
        self.assertEqual(o["genesisSupply"], "0 CT")
        self.assertIn("genesis", o["genesisNote"].lower())
