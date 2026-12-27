package com.nexus.genie;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.widget.Toast;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/** Screenshot dan rekam layar (video tanpa suara). */
public class CaptureService extends Service {
    static volatile boolean recording;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private VirtualDisplay display;
    private MediaRecorder recorder;
    private ImageReader reader;
    private ParcelFileDescriptor file;
    private Uri video;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    @SuppressWarnings("deprecation")
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || "stop".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (projection != null) return START_NOT_STICKY;
        boolean record = intent.getBooleanExtra("record", false);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("capture", "Tangkap layar", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, CaptureService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        startForeground(2, new Notification.Builder(this, "capture")
                .setSmallIcon(R.drawable.icon)
                .setContentTitle(record ? "Sedang merekam layar" : "Mengambil screenshot")
                .setContentText(record ? "Ketuk untuk berhenti" : "Tunggu sebentar")
                .setContentIntent(stop)
                .build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        try {
            projection = getSystemService(MediaProjectionManager.class)
                    .getMediaProjection(intent.getIntExtra("code", 0), intent.getParcelableExtra("data"));
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { stopSelf(); }
            }, handler);
            DisplayMetrics metrics = new DisplayMetrics();
            getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(metrics);
            if (record) startRecording(metrics);
            else takeScreenshot(metrics);
        } catch (Exception e) {
            toast("Gagal menangkap layar di HP ini");
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private Uri create(Uri collection, String name, String mime, String folder) {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, folder);
        return getContentResolver().insert(collection, values);
    }

    private void startRecording(DisplayMetrics m) throws Exception {
        float scale = Math.min(1f, 1280f / Math.max(m.widthPixels, m.heightPixels));
        int width = Math.round(m.widthPixels * scale) / 16 * 16;
        int height = Math.round(m.heightPixels * scale) / 16 * 16;
        video = create(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                "nexus-" + System.currentTimeMillis() + ".mp4", "video/mp4", "Movies/NexusGenie");
        file = getContentResolver().openFileDescriptor(video, "rw");
        recorder = new MediaRecorder();
        recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        recorder.setVideoSize(width, height);
        recorder.setVideoFrameRate(30);
        recorder.setVideoEncodingBitRate(6_000_000);
        recorder.setOutputFile(file.getFileDescriptor());
        recorder.prepare();
        display = projection.createVirtualDisplay("nexus", width, height, m.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, recorder.getSurface(), null, handler);
        recorder.start();
        recording = true;
        toast("Merekam layar. Ketuk Rekam lagi untuk berhenti");
    }

    private void takeScreenshot(DisplayMetrics m) {
        reader = ImageReader.newInstance(m.widthPixels, m.heightPixels, PixelFormat.RGBA_8888, 2);
        display = projection.createVirtualDisplay("nexus", m.widthPixels, m.heightPixels, m.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, handler);
        handler.postDelayed(() -> save(m.widthPixels, m.heightPixels), 800);
    }

    private void save(int width, int height) {
        try (Image image = reader.acquireLatestImage()) {
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int padded = plane.getRowStride() / plane.getPixelStride();
            Bitmap full = Bitmap.createBitmap(padded, height, Bitmap.Config.ARGB_8888);
            full.copyPixelsFromBuffer(buffer);
            Uri uri = create(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    "nexus-" + System.currentTimeMillis() + ".png", "image/png", "Pictures/NexusGenie");
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                Bitmap.createBitmap(full, 0, 0, width, height).compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            toast("Screenshot disimpan di Galeri");
        } catch (Exception e) {
            toast("Screenshot gagal, coba lagi");
        }
        stopSelf();
    }

    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (recorder != null) {
            boolean saved = false;
            if (recording) {
                try { recorder.stop(); saved = true; } catch (RuntimeException ignored) { }
            }
            recorder.release();
            recorder = null;
            try { if (file != null) file.close(); } catch (Exception ignored) { }
            if (saved) toast("Video disimpan di Galeri");
            else if (video != null) getContentResolver().delete(video, null, null);
        }
        recording = false;
        if (display != null) display.release();
        if (reader != null) reader.close();
        if (projection != null) {
            MediaProjection old = projection;
            projection = null;
            old.stop();
        }
        super.onDestroy();
    }
}
