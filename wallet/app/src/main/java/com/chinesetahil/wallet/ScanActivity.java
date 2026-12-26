// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

package com.chinesetahil.wallet;
import android.app.Activity;
import android.content.Intent;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;
import android.widget.Toast;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import java.nio.ByteBuffer;
import java.util.*;

public class ScanActivity extends Activity {
    TextureView preview;
    CameraDevice camera;
    ImageReader reader;
    HandlerThread thread;
    Handler handler;
    volatile boolean done = false;
    final java.util.concurrent.atomic.AtomicBoolean failed =
        new java.util.concurrent.atomic.AtomicBoolean(false);
    long lastTry = 0;
    SurfaceTexture surfaceTexture;
    // Buffer frame dan reader QR dipakai ulang: dulu tiap percobaan
    // decode mengalokasi byte[w*h] + baris + MultiFormatReader baru,
    // beberapa kali per detik di HP lama. Decode hanya jalan di satu
    // handler thread, jadi pemakaian ulang ini aman.
    byte[] dataBuf, rowBuf;
    final MultiFormatReader qrReader = new MultiFormatReader();

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        I18n.setLang(getSharedPreferences("ctwallet", MODE_PRIVATE)
            .getString(I18n.PREF_KEY, I18n.ID));
        // Yang dicari memang QR alamat CT: batasi format supaya decoder
        // tidak ikut mencoba barcode 1D dan format lain tiap frame.
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS,
                  Collections.singletonList(BarcodeFormat.QR_CODE));
        qrReader.setHints(hints);
        preview = new TextureView(this);
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.addView(preview);
        android.view.View guide = new android.view.View(this) {
            // Paint/Path sekali buat, bukan alokasi baru tiap onDraw.
            final android.graphics.Paint dim = new android.graphics.Paint();
            final android.graphics.Paint stroke =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            final android.graphics.Path path = new android.graphics.Path();
            {
                dim.setColor(android.graphics.Color.argb(105, 8, 8, 10));
                stroke.setColor(android.graphics.Color.argb(235, 255, 226, 140));
                stroke.setStyle(android.graphics.Paint.Style.STROKE);
                stroke.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            }
            @Override protected void onDraw(android.graphics.Canvas c) {
                super.onDraw(c);
                float d = getResources().getDisplayMetrics().density;
                float size = Math.min(getWidth(), getHeight()) * 0.72f;
                float left = (getWidth() - size) / 2f, top = (getHeight() - size) / 2f;
                c.drawRect(0, 0, getWidth(), top, dim);
                c.drawRect(0, top + size, getWidth(), getHeight(), dim);
                c.drawRect(0, top, left, top + size, dim);
                c.drawRect(left + size, top, getWidth(), top + size, dim);
                stroke.setStrokeWidth(3 * d);
                float k = size * 0.16f;
                path.reset();
                path.moveTo(left, top + k); path.lineTo(left, top); path.lineTo(left + k, top);
                path.moveTo(left + size - k, top); path.lineTo(left + size, top); path.lineTo(left + size, top + k);
                path.moveTo(left + size, top + size - k); path.lineTo(left + size, top + size); path.lineTo(left + size - k, top + size);
                path.moveTo(left + k, top + size); path.lineTo(left, top + size); path.lineTo(left, top + size - k);
                c.drawPath(path, stroke);
            }
        };
        frame.addView(guide);
        float density = getResources().getDisplayMetrics().density;
        java.util.function.IntUnaryOperator dp =
            v -> Math.round(v * density);
        // Petunjuk dan tombol tutup dalam pil kaca bening yang sama
        // dengan CTWallet: tint tipis, kilau atas, rim terang.
        android.widget.TextView hint = new android.widget.TextView(this);
        hint.setText(I18n.t("scan_hint"));
        hint.setTextColor(android.graphics.Color.rgb(245, 242, 235));
        hint.setTextSize(15);
        hint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        hint.setGravity(android.view.Gravity.CENTER);
        hint.setLineSpacing(0, 1.3f);
        hint.setPadding(dp.applyAsInt(18), dp.applyAsInt(14),
                        dp.applyAsInt(18), dp.applyAsInt(14));
        hint.setBackground(glassPill(density, false));
        android.widget.FrameLayout.LayoutParams hintLp =
            new android.widget.FrameLayout.LayoutParams(-1, -2,
                android.view.Gravity.TOP);
        hintLp.setMargins(dp.applyAsInt(20), dp.applyAsInt(36),
                          dp.applyAsInt(20), 0);
        frame.addView(hint, hintLp);
        android.widget.Button close = new android.widget.Button(this);
        close.setText(I18n.t("close"));
        close.setAllCaps(false);
        close.setTextSize(15);
        close.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        close.setTextColor(android.graphics.Color.rgb(245, 242, 235));
        close.setGravity(android.view.Gravity.CENTER);
        close.setMinHeight(dp.applyAsInt(54));
        close.setPadding(dp.applyAsInt(20), dp.applyAsInt(12),
                         dp.applyAsInt(20), dp.applyAsInt(12));
        close.setBackground(glassPill(density, true));
        close.setStateListAnimator(null);
        close.setOnClickListener(v -> finish());
        android.widget.FrameLayout.LayoutParams closeLp =
            new android.widget.FrameLayout.LayoutParams(-1, -2,
                android.view.Gravity.BOTTOM);
        closeLp.setMargins(dp.applyAsInt(20), 0,
                           dp.applyAsInt(20), dp.applyAsInt(28));
        frame.addView(close, closeLp);
        setContentView(frame);
        thread = new HandlerThread("scan");
        thread.start();
        handler = new Handler(thread.getLooper());
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                surfaceTexture = st;
                openCamera(st);
            }
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {}
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                surfaceTexture = null;
                closeCamera();
                return true;
            }
            public void onSurfaceTextureUpdated(SurfaceTexture st) {}
        });
    }

    android.graphics.drawable.LayerDrawable glassPill(float density,
                                                       boolean highlighted) {
        int r = Math.round(26 * density);
        android.graphics.drawable.GradientDrawable tint =
            new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                highlighted
                    ? new int[]{android.graphics.Color.argb(72, 212, 175, 55),
                                android.graphics.Color.argb(44, 20, 20, 24),
                                android.graphics.Color.argb(52, 255, 255, 255)}
                    : new int[]{android.graphics.Color.argb(58, 255, 255, 255),
                                android.graphics.Color.argb(30, 16, 17, 20),
                                android.graphics.Color.argb(42, 212, 175, 55)});
        tint.setCornerRadius(r);
        android.graphics.drawable.GradientDrawable sheen =
            new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{android.graphics.Color.argb(56, 255, 255, 255),
                          android.graphics.Color.argb(0, 255, 255, 255)});
        sheen.setCornerRadius(r);
        android.graphics.drawable.GradientDrawable rim =
            new android.graphics.drawable.GradientDrawable();
        rim.setColor(android.graphics.Color.TRANSPARENT);
        rim.setCornerRadius(r);
        rim.setStroke(1, android.graphics.Color.argb(190, 255, 255, 255));
        return new android.graphics.drawable.LayerDrawable(
            new android.graphics.drawable.Drawable[]{tint, sheen, rim});
    }

    // Kamera belakang (dulu asal ambil id pertama, di sebagian HP itu
    // kamera depan), dan ukuran frame yang benar-benar didukung
    // perangkat, maks 1280x720 supaya decode tetap ringan. HP lama yang
    // tidak mendukung 1280x720 YUV dulu gagal membuka kamera sama sekali.
    String backCameraId(CameraManager cm) throws Exception {
        String fallback = null;
        for (String id : cm.getCameraIdList()) {
            if (fallback == null) fallback = id;
            Integer facing = cm.getCameraCharacteristics(id)
                .get(CameraCharacteristics.LENS_FACING);
            if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK)
                return id;
        }
        return fallback;
    }

    Size pickSize(CameraManager cm, String id) {
        try {
            android.hardware.camera2.params.StreamConfigurationMap map =
                cm.getCameraCharacteristics(id)
                  .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map != null) {
                Size[] sizes = map.getOutputSizes(ImageFormat.YUV_420_888);
                if (sizes == null || sizes.length == 0)
                    sizes = map.getOutputSizes(SurfaceTexture.class);
                if (sizes != null && sizes.length > 0) {
                    Size best = null, smallest = null;
                    for (Size s : sizes) {
                        long area = (long) s.getWidth() * s.getHeight();
                        if (smallest == null || area < (long) smallest.getWidth()
                                * smallest.getHeight())
                            smallest = s;
                        if (area <= 1280L * 720L && (best == null || area
                                > (long) best.getWidth() * best.getHeight()))
                            best = s;
                    }
                    return best != null ? best : smallest;
                }
            }
        } catch (Exception ignored) {}
        return new Size(1280, 720);
    }

    void closeCamera() {
        if (camera != null) { camera.close(); camera = null; }
        if (reader != null) { reader.close(); reader = null; }
    }

    void openCamera(SurfaceTexture st) {
        if (done || failed.get()) return;
        closeCamera();  // permukaan bisa tersedia lagi sesudah pause/rotasi
        try {
            CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
            String id = backCameraId(cm);
            if (id == null) { fail(); return; }
            Size size = pickSize(cm, id);
            st.setDefaultBufferSize(size.getWidth(), size.getHeight());
            reader = ImageReader.newInstance(size.getWidth(), size.getHeight(),
                                             ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(r -> {
                Image img = r.acquireLatestImage();
                if (img == null) return;
                try { decode(img); } finally { img.close(); }
            }, handler);
            final ImageReader thisReader = reader;
            cm.openCamera(id, new CameraDevice.StateCallback() {
                public void onOpened(CameraDevice cam) {
                    // Sudah pause/diganti sesi baru selagi kamera dibuka:
                    // tutup diam-diam, jangan jadikan kegagalan.
                    if (reader != thisReader || done || failed.get()) {
                        cam.close();
                        return;
                    }
                    camera = cam;
                    try {
                        List<Surface> surfaces = Arrays.asList(new Surface(st), thisReader.getSurface());
                        cam.createCaptureSession(surfaces, new CameraCaptureSession.StateCallback() {
                            public void onConfigured(CameraCaptureSession session) {
                                if (reader != thisReader || done || failed.get()) return;
                                try {
                                    CaptureRequest.Builder b = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                                    b.addTarget(new Surface(st));
                                    b.addTarget(thisReader.getSurface());
                                    b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                                    session.setRepeatingRequest(b.build(), null, handler);
                                } catch (Exception e) { fail(); }
                            }
                            public void onConfigureFailed(CameraCaptureSession session) {
                                if (reader == thisReader) fail();
                            }
                        }, handler);
                    } catch (Exception e) { fail(); }
                }
                public void onDisconnected(CameraDevice cam) { cam.close(); }
                public void onError(CameraDevice cam, int error) { cam.close(); fail(); }
            }, handler);
        } catch (Exception e) { fail(); }
    }

    void decode(Image img) {
        if (done || System.currentTimeMillis() - lastTry < 250) return;
        lastTry = System.currentTimeMillis();
        Image.Plane plane = img.getPlanes()[0];
        ByteBuffer buf = plane.getBuffer();
        int w = img.getWidth(), h = img.getHeight();
        int rowStride = plane.getRowStride();
        if (dataBuf == null || dataBuf.length < w * h) dataBuf = new byte[w * h];
        if (rowStride == w && plane.getPixelStride() == 1
                && buf.remaining() >= w * h) {
            buf.position(0);
            buf.get(dataBuf, 0, w * h);
        } else {
            if (rowBuf == null || rowBuf.length < rowStride)
                rowBuf = new byte[rowStride];
            for (int y = 0; y < h; y++) {
                buf.position(y * rowStride);
                buf.get(rowBuf, 0, Math.min(rowStride, buf.remaining()));
                System.arraycopy(rowBuf, 0, dataBuf, y * w, w);
            }
        }
        LuminanceSource source = new PlanarYUVLuminanceSource(dataBuf, w, h, 0, 0, w, h, false);
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
        try {
            Result result = qrReader.decodeWithState(bitmap);
            done = true;
            String text = result.getText();
            // setResult/finish dari UI thread, bukan handler kamera.
            runOnUiThread(() -> {
                if (isFinishing()) return;
                Intent out = new Intent();
                out.putExtra("result", text);
                setResult(RESULT_OK, out);
                finish();
            });
        } catch (NotFoundException e) {
            // belum ketemu, lanjut frame berikutnya
        } finally {
            qrReader.reset();
        }
    }

    void fail() {
        if (done || !failed.compareAndSet(false, true)) return;
        runOnUiThread(() -> {
            if (isFinishing()) return;
            Toast.makeText(this, I18n.t("camera_failed"), Toast.LENGTH_LONG).show();
            finish();
        });
    }

    @Override protected void onPause() {
        super.onPause();
        // Lepas kamera saat aplikasi ke latar: dulu kamera tetap
        // streaming ke permukaan yang sudah tidak tampil sampai
        // onDestroy, memboroskan baterai dan menahan kamera aplikasi lain.
        closeCamera();
    }

    @Override protected void onResume() {
        super.onResume();
        if (surfaceTexture != null && camera == null && !done && !failed.get())
            openCamera(surfaceTexture);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        closeCamera();
        if (thread != null) thread.quitSafely();
    }
}
