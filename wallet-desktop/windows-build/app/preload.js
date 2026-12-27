// ChineseTahil Core — CTWallet Desktop
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.
"use strict";
const { contextBridge, ipcRenderer } = require("electron");

// Jembatan sempit khusus API node ChineseTahil. Renderer file://
// ber-Origin "null" yang tidak lagi dipercaya CORS node; permintaan
// node dijalankan proses utama dengan daftar jalur yang ketat.
contextBridge.exposeInMainWorld("ctNode", {
  fetch: (path, options) => ipcRenderer.invoke("ct-node-fetch", path, options),
});
