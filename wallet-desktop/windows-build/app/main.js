// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
const { app, BrowserWindow, shell, session, dialog, ipcMain } = require('electron');
const path = require('path');
const { pathToFileURL } = require('url');

const INDEX_FILE = path.join(__dirname, 'index.html');
const INDEX_URL = pathToFileURL(INDEX_FILE).href;

// Nama tampilan berubah menjadi CTWallet, tetapi folder data lama
// dipertahankan agar dompet yang sudah tersimpan tetap terbuka.
app.setPath('userData', path.join(app.getPath('appData'), 'ZQWallet Desktop'));

// Satu instans saja: dua jendela menulis penyimpanan dompet yang sama
// dapat saling menimpa vault terenkripsi.
if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', () => {
    const win = BrowserWindow.getAllWindows()[0];
    if (win) { if (win.isMinimized()) win.restore(); win.focus(); }
  });

  function guardWebContents(contents) {
    // Tautan eksternal (misalnya berita) dibuka di peramban sistem,
    // bukan di dalam jendela dompet. Hanya https yang diteruskan.
    contents.setWindowOpenHandler(({ url }) => {
      if (/^https:\/\//i.test(url)) shell.openExternal(url);
      return { action: 'deny' };
    });
    // Navigasi hanya boleh ke index.html aplikasi ini sendiri;
    // file:// lain dan http(s) tidak dimuat di jendela dompet.
    contents.on('will-navigate', (event, url) => {
      if (url !== INDEX_URL) {
        event.preventDefault();
        if (/^https:\/\//i.test(url)) shell.openExternal(url);
      }
    });
    contents.on('will-attach-webview', (event) => event.preventDefault());
  }

  function createWindow() {
    const win = new BrowserWindow({
      width: 1180,
      height: 800,
      minWidth: 900,
      minHeight: 620,
      backgroundColor: '#12100c',
      autoHideMenuBar: true,
      title: 'CTWallet Desktop — ChineseTahil',
      webPreferences: {
        contextIsolation: true,
        nodeIntegration: false,
        sandbox: true,
        preload: path.join(__dirname, 'preload.js'),
        webSecurity: true,
        allowRunningInsecureContent: false,
      },
    });
    win.loadFile(INDEX_FILE); // penjaga dipasang via web-contents-created
  }

  app.on('web-contents-created', (_event, contents) => guardWebContents(contents));

  // API node hanya lewat proses utama: jalur dan metode dibatasi
  // persis kebutuhan wallet, ukuran respons dibatasi pemanggil.
  ipcMain.handle('ct-node-fetch', async (_event, reqPath, options) => {
    const allowed = {
      '/chain': ['GET'], '/summary': ['GET'], '/fee': ['GET'],
      '/tx': ['POST'],
    };
    const method = (options && options.method) || 'GET';
    if (!allowed[reqPath] || !allowed[reqPath].includes(method)) {
      throw new Error('jalur node tidak diizinkan');
    }
    const maxBytes = Math.min(
      Math.max(Number(options && options.maxBytes) || 65536, 1024),
      67108864);
    const ctl = new AbortController();
    const timer = setTimeout(() => ctl.abort(), 20000);
    try {
      const res = await fetch('https://node.zqx4u.biz.id' + reqPath, {
        method,
        headers: method === 'POST'
          ? { 'Content-Type': 'application/json' } : undefined,
        body: method === 'POST' ? String(options.body || '') : undefined,
        signal: ctl.signal,
      });
      if (!res.ok) throw new Error('http ' + res.status);
      const reader = res.body.getReader();
      const chunks = []; let size = 0;
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        size += value.length;
        if (size > maxBytes) {
          await reader.cancel();
          throw new Error('respons terlalu besar');
        }
        chunks.push(Buffer.from(value));
      }
      return Buffer.concat(chunks).toString('utf8');
    } finally {
      clearTimeout(timer);
    }
  });

  app.whenReady().then(() => {
    // Dompet tidak memerlukan izin perangkat apa pun.
    session.defaultSession.setPermissionRequestHandler((_wc, _permission, callback) => callback(false));
    session.defaultSession.setPermissionCheckHandler(() => false);
    // Unduhan hanya untuk berkas cadangan dompet terenkripsi, lewat
    // dialog simpan sistem agar pengguna tahu persis lokasinya.
    session.defaultSession.on('will-download', (event, item) => {
      if (!/^(ct|zq)wallet-backup\.json$/i.test(item.getFilename())) {
        event.preventDefault();
        return;
      }
      const win = BrowserWindow.getAllWindows()[0];
      const target = dialog.showSaveDialogSync(win, {
        title: 'CTWallet Desktop',
        defaultPath: 'ctwallet-backup.json',
        filters: [{ name: 'JSON', extensions: ['json'] }],
      });
      if (!target) { event.preventDefault(); return; }
      item.setSavePath(target);
    });
    createWindow();
    app.on('activate', () => {
      if (BrowserWindow.getAllWindows().length === 0) createWindow();
    });
  });

  app.on('window-all-closed', () => {
    if (process.platform !== 'darwin') app.quit();
  });
}
