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
    boolean done = false;
    long lastTry = 0;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        preview = new TextureView(this);
        setContentView(preview);
        thread = new HandlerThread("scan");
        thread.start();
        handler = new Handler(thread.getLooper());
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { openCamera(st, w, h); }
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {}
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
            public void onSurfaceTextureUpdated(SurfaceTexture st) {}
        });
    }

    void openCamera(SurfaceTexture st, int w, int h) {
        try {
            CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
            String id = cm.getCameraIdList()[0];
            st.setDefaultBufferSize(1280, 720);
            reader = ImageReader.newInstance(1280, 720, ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(r -> {
                Image img = r.acquireLatestImage();
                if (img == null) return;
                try { decode(img); } finally { img.close(); }
            }, handler);
            cm.openCamera(id, new CameraDevice.StateCallback() {
                public void onOpened(CameraDevice cam) {
                    camera = cam;
                    try {
                        List<Surface> surfaces = Arrays.asList(new Surface(st), reader.getSurface());
                        cam.createCaptureSession(surfaces, new CameraCaptureSession.StateCallback() {
                            public void onConfigured(CameraCaptureSession session) {
                                try {
                                    CaptureRequest.Builder b = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                                    b.addTarget(new Surface(st));
                                    b.addTarget(reader.getSurface());
                                    b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                                    session.setRepeatingRequest(b.build(), null, handler);
                                } catch (Exception e) { fail(); }
                            }
                            public void onConfigureFailed(CameraCaptureSession session) { fail(); }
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
        byte[] data = new byte[w * h];
        byte[] row = new byte[rowStride];
        for (int y = 0; y < h; y++) {
            buf.position(y * rowStride);
            buf.get(row, 0, Math.min(rowStride, buf.remaining()));
            System.arraycopy(row, 0, data, y * w, w);
        }
        LuminanceSource source = new PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false);
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
        try {
            Result result = new MultiFormatReader().decode(bitmap);
            done = true;
            Intent out = new Intent();
            out.putExtra("result", result.getText());
            setResult(RESULT_OK, out);
            finish();
        } catch (NotFoundException e) {
            // belum ketemu, lanjut frame berikutnya
        }
    }

    void fail() {
        runOnUiThread(() -> {
            Toast.makeText(this, "Kamera tidak bisa dibuka.", Toast.LENGTH_LONG).show();
            finish();
        });
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (camera != null) camera.close();
        if (reader != null) reader.close();
        if (thread != null) thread.quitSafely();
    }
}
