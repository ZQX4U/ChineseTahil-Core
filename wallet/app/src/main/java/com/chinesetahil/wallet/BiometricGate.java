// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

// Buka wallet pakai biometrik (sidik jari/wajah) tanpa menyimpan kunci
// polos: password panjang (kunci utama wallet) dienkripsi kunci AES-GCM
// AndroidKeyStore yang hanya bisa dipakai sesudah autentikasi biometrik
// berhasil (CryptoObject). Biometrik cuma jalan cepat; password tetap
// kunci utamanya dan selalu jadi fallback. Semua kegagalan biometrik
// jatuh ke password, tidak pernah crash, termasuk HP lama (minSdk 24).
public class BiometricGate {
    public interface Callback {
        void onPin(String pin);
        void onFallback(String reason);
    }
    public interface EnrollCallback { void onDone(boolean ok); }
    interface PromptCallback {
        void onSuccess(Cipher cipher);
        void onFallback(String reason);
    }

    static final String ALIAS = "zq_bio_pin";
    static final String PREFS = "ctwallet";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) {
        try {
            SharedPreferences p = prefs(c);
            return p.getBoolean("bio_on", false)
                && p.getString("bio_ct", null) != null
                && p.getString("bio_iv", null) != null;
        } catch (Throwable t) { return false; }
    }

    // Ada perangkat biometrik dan sudah ada sidik jari/wajah terdaftar?
    public static boolean available(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                android.hardware.biometrics.BiometricManager bm =
                    (android.hardware.biometrics.BiometricManager)
                        c.getSystemService(Context.BIOMETRIC_SERVICE);
                return bm != null && bm.canAuthenticate()
                    == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS;
            }
            if (Build.VERSION.SDK_INT >= 23) {
                android.hardware.fingerprint.FingerprintManager fm =
                    (android.hardware.fingerprint.FingerprintManager)
                        c.getSystemService(Context.FINGERPRINT_SERVICE);
                return fm != null && fm.isHardwareDetected() && fm.hasEnrolledFingerprints();
            }
            return false;
        } catch (Throwable t) { return false; }
    }

    // Dipanggil sesudah password benar dimasukkan dan pengguna
    // menyetujui. Kunci KeyStore mensyaratkan autentikasi biometrik
    // untuk SETIAP pemakaian, jadi enkripsi password saat pendaftaran
    // pun wajib lewat prompt biometrik dengan CryptoObject; mengenkripsi
    // tanpa prompt akan ditolak Android (UserNotAuthenticatedException)
    // dan biometrik tidak pernah benar-benar aktif.
    public static void enroll(Activity act, String secret, EnrollCallback cb) {
        I18n.setLang(prefs(act).getString(I18n.PREF_KEY, I18n.ID));
        final Cipher cipher;
        try {
            if (!available(act) || secret == null || secret.isEmpty()
                    || secret.length() > Vault.MAX_PASSWORD) {
                cb.onDone(false); return;
            }
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS);
            android.security.keystore.KeyGenParameterSpec.Builder spec =
                new android.security.keystore.KeyGenParameterSpec.Builder(
                    ALIAS,
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT
                        | android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(
                        android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setUserAuthenticationRequired(true);
            if (Build.VERSION.SDK_INT >= 24) spec.setInvalidatedByBiometricEnrollment(true);
            KeyGenerator kg = KeyGenerator.getInstance(
                android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(spec.build());
            SecretKey key = kg.generateKey();
            cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
        } catch (Throwable t) {
            disable(act);
            cb.onDone(false);
            return;
        }
        PromptCallback pc = new PromptCallback() {
            @Override public void onSuccess(Cipher c) { finishEnroll(act, c, secret, cb); }
            @Override public void onFallback(String reason) {
                disable(act);  // batal/gagal: jangan tinggalkan kunci setengah jadi
                cb.onDone(false);
            }
        };
        try {
            if (Build.VERSION.SDK_INT >= 28)
                prompt28(act, cipher, I18n.t("cancel"), pc);
            else
                promptFingerprint(act, cipher, pc);
        } catch (Throwable t) {
            disable(act);
            cb.onDone(false);
        }
    }

    static void finishEnroll(Activity act, Cipher cipher, String secret,
                             EnrollCallback cb) {
        try {
            byte[] ct = cipher.doFinal(secret.getBytes("UTF-8"));
            prefs(act).edit()
                .putString("bio_iv", Base64.encodeToString(cipher.getIV(), 2))
                .putString("bio_ct", Base64.encodeToString(ct, 2))
                .putBoolean("bio_on", true)
                .apply();
            cb.onDone(true);
        } catch (Throwable t) {
            disable(act);
            cb.onDone(false);
        }
    }

    public static void disable(Context c) {
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS);
        } catch (Throwable ignored) {}
        try {
            prefs(c).edit().remove("bio_iv").remove("bio_ct")
                .putBoolean("bio_on", false).apply();
        } catch (Throwable ignored) {}
    }

    static Cipher decryptCipher(Context c) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey key = (SecretKey) ks.getKey(ALIAS, null);
        if (key == null) throw new IllegalStateException("kunci biometrik tidak ada");
        byte[] iv = Base64.decode(prefs(c).getString("bio_iv", ""), 2);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        return cipher;
    }

    public static void unlock(Activity act, Callback cb) {
        I18n.setLang(prefs(act).getString(I18n.PREF_KEY, I18n.ID));
        final Cipher cipher;
        try {
            if (!enabled(act) || !available(act)) {
                cb.onFallback(I18n.t("bio_unavailable"));
                return;
            }
            cipher = decryptCipher(act);
        } catch (Throwable t) {
            // Kunci batal (sidik jari baru didaftarkan dll): matikan, pakai password.
            disable(act);
            cb.onFallback(I18n.t("bio_reenable"));
            return;
        }
        PromptCallback pc = new PromptCallback() {
            @Override public void onSuccess(Cipher c) { finishDecrypt(act, c, cb); }
            @Override public void onFallback(String reason) { cb.onFallback(reason); }
        };
        try {
            if (Build.VERSION.SDK_INT >= 28)
                prompt28(act, cipher, I18n.t("bio_prompt_password"), pc);
            else
                promptFingerprint(act, cipher, pc);
        } catch (Throwable t) {
            cb.onFallback(I18n.t("bio_failed_password"));
        }
    }

    static void finishDecrypt(Activity act, Cipher cipher, Callback cb) {
        try {
            byte[] ct = Base64.decode(prefs(act).getString("bio_ct", ""), 2);
            String secret = new String(cipher.doFinal(ct), "UTF-8");
            // Password panjang (atau PIN lama sebelum migrasi): terima
            // kunci apa pun yang masuk akal, kebenarannya dibuktikan
            // dekripsi vault di MainActivity.
            if (secret.isEmpty() || secret.length() > Vault.MAX_PASSWORD)
                throw new IllegalStateException("kunci rusak");
            cb.onPin(secret);
        } catch (Throwable t) {
            disable(act);
            cb.onFallback(I18n.t("bio_unlock_failed"));
        }
    }

    // Android 9+: prompt sistem (sidik jari / wajah).
    static void prompt28(final Activity act, final Cipher cipher,
                         String negativeText, final PromptCallback cb) {
        android.hardware.biometrics.BiometricPrompt prompt =
            new android.hardware.biometrics.BiometricPrompt.Builder(act)
                .setTitle(I18n.t("bio_prompt_title"))
                .setSubtitle(I18n.t("bio_prompt_subtitle"))
                .setNegativeButton(negativeText, act.getMainExecutor(),
                    (d, w) -> cb.onFallback(null))
                .build();
        prompt.authenticate(
            new android.hardware.biometrics.BiometricPrompt.CryptoObject(cipher),
            new android.os.CancellationSignal(),
            act.getMainExecutor(),
            new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(
                        android.hardware.biometrics.BiometricPrompt.AuthenticationResult r) {
                    Cipher c = r.getCryptoObject() != null
                        ? r.getCryptoObject().getCipher() : cipher;
                    cb.onSuccess(c);
                }
                @Override public void onAuthenticationError(int code, CharSequence msg) {
                    cb.onFallback(null);  // batal / terlalu banyak gagal: password saja
                }
                @Override public void onAuthenticationFailed() {
                    // satu sentuhan tidak dikenali: prompt sistem tetap terbuka
                }
            });
    }

    // Android 6-8: FingerprintManager + dialog petunjuk sendiri.
    @SuppressWarnings("deprecation")
    static void promptFingerprint(final Activity act, final Cipher cipher, final PromptCallback cb) {
        android.hardware.fingerprint.FingerprintManager fm =
            (android.hardware.fingerprint.FingerprintManager)
                act.getSystemService(Context.FINGERPRINT_SERVICE);
        if (fm == null) { cb.onFallback(I18n.t("bio_unavailable")); return; }
        final android.os.CancellationSignal cancel = new android.os.CancellationSignal();
        final AlertDialog dlg = new AlertDialog.Builder(act,
                android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(I18n.t("bio_prompt_title"))
            .setMessage(I18n.t("bio_fingerprint_msg"))
            .setNegativeButton(I18n.t("bio_prompt_password"), (d, w) -> { cancel.cancel(); cb.onFallback(null); })
            .setCancelable(false)
            .create();
        dlg.show();
        if (dlg.getWindow() != null)
            dlg.getWindow().setFlags(
                android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE);
        fm.authenticate(
            new android.hardware.fingerprint.FingerprintManager.CryptoObject(cipher),
            cancel, 0,
            new android.hardware.fingerprint.FingerprintManager.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(
                        android.hardware.fingerprint.FingerprintManager.AuthenticationResult r) {
                    dlg.dismiss();
                    Cipher c = r.getCryptoObject() != null
                        ? r.getCryptoObject().getCipher() : cipher;
                    cb.onSuccess(c);
                }
                @Override public void onAuthenticationError(int code, CharSequence msg) {
                    dlg.dismiss();
                    cb.onFallback(null);
                }
                @Override public void onAuthenticationFailed() {
                    dlg.setMessage(I18n.t("bio_fingerprint_retry"));
                }
            }, null);
    }
}
