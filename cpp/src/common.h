#pragma once
// Modul: Konstanta konsensus, include bersama, helper alamat/fee/format.
// Kode dipindahkan apa adanya dari main.cpp (refactor struktur,
// tanpa perubahan konsensus/perilaku). Lihat main.cpp untuk urutan include.
// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

// ChineseTahil Core (C++) — blockchain Proof of Work
// Suplai mentok 1.000.000 CT, reward 50 CT/blok, halving tiap 10.000 blok,
// 1 CT = 1000 li, alamat berawalan CT, kesulitan menyesuaikan otomatis.
#include "sha256.h"
#include "logo_png.h"
#include <openssl/bn.h>
#include <openssl/ec.h>
#include <openssl/evp.h>
#include <openssl/obj_mac.h>
#include <openssl/rand.h>
#include <array>
#include <algorithm>
#include <chrono>
#include <ctime>
#include <fstream>
#include <iostream>
#include <map>
#include <sstream>
#include <cstdlib>
#include <cmath>
#include <mutex>
#include <memory>
#include <set>
#include <thread>
#include <atomic>
#include <cerrno>
#include <cstring>
#include <netdb.h>
#include <arpa/inet.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <sys/file.h>
#include <deque>
#include <charconv>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <csignal>
#include <random>
#include <termios.h>
using namespace std;
// Termux/Bionic dan sebagian libc lain tidak selalu mendefinisikan
// MSG_NOSIGNAL; tanpa itu send() ke soket tertutup memicu SIGPIPE yang
// membunuh node, jadi main() juga mengabaikan SIGPIPE.
#ifndef MSG_NOSIGNAL
#define MSG_NOSIGNAL 0
#endif

// Mode regtest lokal terisolasi: HANYA aktif bila CT_REGTEST=1
// eksplisit di lingkungan proses. Genesis, magic P2P, dan kesulitan
// regtest berbeda dari mainnet, sehingga rantai regtest ditolak
// node mainnet dan sebaliknya (fail-closed). Jangan pernah
// menetapkan CT_REGTEST pada node/miner jaringan utama.
static bool regtestMode() {
    static const bool enabled = [] {
        const char* v = getenv("CT_REGTEST");
        return v && string(v) == "1";
    }();
    return enabled;
}
static const long long UNIT = 1000, REWARD = 50 * UNIT, HALVING = 10000;
static const long long MAX_SUPPLY = 1000000LL * UNIT;
static const long long COINBASE_MATURITY = 100;  // reward blok N baru bisa dibelanjakan di blok N+100 (seperti Bitcoin)
static const size_t MAX_BLOCK_BYTES = 256 * 1024;  // sama seperti Python MAX_BLOCK_BYTES
static const long long MEMPOOL_EXPIRY_SECONDS = 72 * 3600;
static const long long MIN_FEE = 1;  // li; fee minimum konsensus tx biasa
// Perbaikan time-warp gaya BIP94: mulai tinggi aktivasi ini, blok pertama tiap periode retarget
// (indeks % 10 == 1) wajib bertimestamp >= timestamp induknya, sehingga
// timestamp awal periode tidak bisa dimundurkan sesudah blok akhir
// periode sebelumnya dilonjakkan ke batas +7200. Blok pertama yang
// terkena aturan ini adalah 10001.
static const long long TIMEWARP_FIX_ACTIVATION_HEIGHT = 10000;
static const long long FEE_TIERS[3][2] = {{100, 2}, {300, 5}, {600, 10}};
// Kebijakan mempool (bukan konsensus): fee rekomendasi menurut keramaian.
static long long recommendedFee(long long mempoolSize) {
    long long fee = MIN_FEE;
    for (auto& tier : FEE_TIERS) if (mempoolSize >= tier[0]) fee = tier[1];
    return fee;
}
// Format li -> CT persis integer (tanpa float: tampilan saldo tidak boleh membulat)
static string fmtCT(long long li) {
    bool neg = li < 0; unsigned long long v = neg ? -(unsigned long long)li : (unsigned long long)li;
    string out = (neg ? "-" : "") + to_string(v / 1000);
    unsigned long long frac = v % 1000;
    if (frac) {
        char b[8]; snprintf(b, sizeof(b), "%03llu", frac);
        string f = b; while (!f.empty() && f.back() == '0') f.pop_back();
        out += "." + f;
    }
    return out;
}
static long long scheduled(long long h) { if (h < 0) return 0; long long x = h / HALVING; return x < 16 ? (REWARD >> x) : 0; }
static long long issuedBefore(long long h) {
    if (h <= 0) return 0;
    long long t = 0;
    // era >= 16 reward-nya 0: batasi loop (sama Python) supaya tinggi
    // raksasa tidak membuat perhitungan berputar tanpa akhir
    for (long long e = 0; e < min(h / HALVING, 16LL); e++) t += (REWARD >> e) * HALVING;
    return t + scheduled(h) * (h % HALVING);
}
static long long blockReward(long long h) {
    if (h < 0) return 0;
    return max(0LL, min(scheduled(h), MAX_SUPPLY - issuedBefore(h)));
}
static string base58(const vector<uint8_t>& in) {
    static const char* A = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
    vector<int> digits(1, 0);
    for (uint8_t b : in) {
        int carry = b;
        for (int& d : digits) { carry += d * 256; d = carry % 58; carry /= 58; }
        while (carry) { digits.push_back(carry % 58); carry /= 58; }
    }
    string out;
    for (uint8_t b : in) { if (b == 0) out += '1'; else break; }
    for (int i = (int)digits.size() - 1; i >= 0; i--) out += A[digits[i]];
    return out;
}
static string addressOf(const vector<uint8_t>& pub) {
    auto h = sha256(pub);
    vector<uint8_t> payload(h.begin(), h.begin() + 20);
    auto chk = sha256d(payload);
    payload.insert(payload.end(), chk.begin(), chk.begin() + 4);
    return "CT" + base58(payload);
}
