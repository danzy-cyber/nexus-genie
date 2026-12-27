package com.nexus.genie;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/** Panel samping asisten game yang tampil di atas game. */
public class OverlayService extends Service {
    private static final int RED = 0xFFFF1F3D, CYAN = 0xFF35F0FF, TEXT = 0xFFF2F4F8, GREY = 0xFF8D93A3;
    private static final int[] COLORS = {0xFFFF1F3D, 0xFF3DFF9A, 0xFF35F0FF, 0xFFFFE259, 0xFFFFFFFF};
    private static final String[] PROFILES = {"HEMAT", "SEIMBANG", "TURBO"};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private WindowManager wm;
    private View handle, cross, dim, lock;
    private FrameLayout panel;
    private TextView hud, clock, status, watchTile;
    private Gauge tempGauge, batteryGauge, ramGauge;
    private WindowManager.LayoutParams handleParams;
    private int rotation, color, style, size = 1, profile = 1, seconds;
    private long started, breakAt;
    private boolean awake, torch, pinging, smooth;
    private volatile int ping = -1;
    private float brightness = -1;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            seconds++;
            if (breakAt != 0 && SystemClock.elapsedRealtime() >= breakAt) remindBreak();
            if (panel != null || hud != null) refresh();
            handler.postDelayed(this, 1000);
        }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("overlay", "Asisten game",
                NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "overlay")
                .setSmallIcon(R.drawable.icon)
                .setContentTitle("Nexus Genie aktif")
                .setContentText("Geser garis merah di tepi kiri layar")
                .build());
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return; }
        wm = getSystemService(WindowManager.class);
        showHandle();
        handler.post(tick);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_NOT_STICKY; }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        closePanel();
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private WindowManager.LayoutParams params(int width, int height, int extraFlags) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | extraFlags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.CENTER;
        return p;
    }

    /* ---------- pegangan di tepi layar ---------- */
    private void showHandle() {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        handle = new View(this) {
            @Override protected void onDraw(Canvas canvas) {
                float w = getWidth(), h = getHeight();
                Path p = new Path();
                p.moveTo(0, 0);
                p.lineTo(w * .45f, h * .15f);
                p.lineTo(w * .45f, h * .85f);
                p.lineTo(0, h);
                p.close();
                paint.setColor(RED);
                canvas.drawPath(p, paint);
            }
        };
        handleParams = params(dp(20), dp(96), 0);
        handleParams.gravity = Gravity.TOP | Gravity.START;
        handleParams.y = dp(100);
        handle.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private int startY;
            private boolean moved;

            @Override public boolean onTouch(View v, MotionEvent e) {
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    downX = e.getRawX(); downY = e.getRawY(); startY = handleParams.y; moved = false;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    if (Math.abs(dy) > dp(10)) moved = true;
                    if (moved) {
                        handleParams.y = startY + (int) dy;
                        wm.updateViewLayout(handle, handleParams);
                    }
                } else if (e.getAction() == MotionEvent.ACTION_UP && (!moved || dx > dp(30))) {
                    openPanel();
                }
                return true;
            }
        });
        wm.addView(handle, handleParams);
    }

    /* ---------- panel samping ---------- */
    private TextView label(String text, int sp, int colorValue) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(colorValue);
        t.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        return t;
    }

    private void openPanel() {
        if (panel != null) return;
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int width = Math.min(dp(320), (int) (screenWidth * .88f));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(14), dp(34), dp(20));

        TextView title = label("NEXUS GENIE", 20, TEXT);
        title.setLetterSpacing(.18f);
        content.addView(title);
        clock = label("", 12, GREY);
        content.addView(clock);

        LinearLayout gauges = new LinearLayout(this);
        tempGauge = new Gauge(this, "SUHU BATERAI", RED);
        batteryGauge = new Gauge(this, "BATERAI", CYAN);
        ramGauge = new Gauge(this, "RAM TERPAKAI", 0xFFFFB020);
        for (Gauge g : new Gauge[] {tempGauge, batteryGauge, ramGauge}) {
            gauges.addView(g, new LinearLayout.LayoutParams(0, dp(92), 1));
        }
        content.addView(gauges);
        status = label("", 12, GREY);
        status.setGravity(Gravity.CENTER);
        content.addView(status);

        section(content, "PROFIL");
        LinearLayout modes = new LinearLayout(this);
        final Tile[] modeTiles = new Tile[3];
        for (int i = 0; i < 3; i++) {
            final int index = i;
            modeTiles[i] = new Tile(this, PROFILES[i], () -> profile == index);
            modeTiles[i].setOnClickListener(v -> {
                applyProfile(index);
                for (Tile t : modeTiles) t.invalidate();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1);
            lp.setMargins(dp(2), 0, dp(2), 0);
            modes.addView(modeTiles[i], lp);
        }
        content.addView(modes);

        section(content, "ALAT GAME");
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(3);
        int cell = (width - dp(14 + 34 + 12)) / 3;
        tile(grid, cell, "\u2295\nCrosshair", () -> cross != null, this::toggleCross);
        tile(grid, cell, "\u25C8\nBentuk", () -> false, () -> { style = (style + 1) % 3; redrawCross(); });
        tile(grid, cell, "\u25CF\nWarna", () -> false, () -> { color = (color + 1) % COLORS.length; redrawCross(); });
        tile(grid, cell, "\u2922\nUkuran", () -> false, () -> { size = (size + 1) % 3; redrawCross(); });
        tile(grid, cell, "\u25A4\nMonitor", () -> hud != null, this::toggleHud);
        tile(grid, cell, "\u2298\nJgn Ganggu", this::dndOn, () -> setDnd(!dndOn()));
        tile(grid, cell, "\u2600\nLayar nyala", () -> awake, () -> setAwake(!awake));
        tile(grid, cell, "\u2726\nSenter", () -> torch, this::toggleTorch);
        tile(grid, cell, "\u263E\nRedupkan", () -> dim != null, this::toggleDim);
        watchTile = tile(grid, cell, "\u23F1\nStopwatch", () -> started != 0,
                () -> started = started == 0 ? SystemClock.elapsedRealtime() : 0);
        tile(grid, cell, "\u23F3\nIstirahat", () -> breakAt != 0, () -> {
            breakAt = breakAt == 0 ? SystemClock.elapsedRealtime() + 45 * 60_000L : 0;
            toast(breakAt == 0 ? "Pengingat dimatikan" : "Diingatkan istirahat 45 menit lagi");
        });
        tile(grid, cell, "\u2302\nNexus", () -> false, () -> open(new Intent(this, MainActivity.class)));
        content.addView(grid);

        section(content, "LAYAR & REKAM");
        GridLayout media = new GridLayout(this);
        media.setColumnCount(3);
        tile(media, cell, "\u25C9\nScreenshot", () -> false, () -> capture(false));
        tile(media, cell, "\u23FA\nRekam", () -> CaptureService.recording, () -> capture(true));
        tile(media, cell, "\u26D4\nKunci sentuh", () -> false, this::lockTouch);
        tile(media, cell, "\u26A1\nHz maks", () -> smooth, this::toggleRefresh);
        tile(media, cell, "\u21BB\n" + new String[] {"Rotasi auto", "Mendatar", "Tegak"}[rotation],
                () -> rotation != 0, this::cycleRotation);
        content.addView(media);

        section(content, "APLIKASI CEPAT");
        GridLayout apps = new GridLayout(this);
        apps.setColumnCount(3);
        tile(apps, cell, "\u2706\nWhatsApp", () -> false, () -> openApp("com.whatsapp"));
        tile(apps, cell, "\u25B6\nYouTube", () -> false, () -> openApp("com.google.android.youtube"));
        tile(apps, cell, "\u25CE\nChrome", () -> false, () -> openApp("com.android.chrome"));
        content.addView(apps);

        section(content, "KECERAHAN");
        content.addView(slider(100, Math.round((brightness < 0 ? .6f : brightness) * 100), value -> {
            setBrightness(Math.max(.05f, value / 100f));
        }));
        section(content, "VOLUME MEDIA");
        AudioManager audio = getSystemService(AudioManager.class);
        content.addView(slider(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                audio.getStreamVolume(AudioManager.STREAM_MUSIC), value -> {
            try { audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0); } catch (SecurityException ignored) { }
        }));

        Tile off = new Tile(this, "MATIKAN ASISTEN", () -> false);
        off.setOnClickListener(v -> stopSelf());
        LinearLayout.LayoutParams offParams = new LinearLayout.LayoutParams(-1, dp(40));
        offParams.topMargin = dp(14);
        content.addView(off, offParams);

        ScrollView drawer = new ScrollView(this) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void dispatchDraw(Canvas canvas) {
                float w = getWidth(), h = getHeight(), y = getScrollY(), cut = dp(26);
                Path shape = new Path();
                shape.moveTo(0, y);
                shape.lineTo(w - cut, y);
                shape.lineTo(w - dp(4), y + h * .28f);
                shape.lineTo(w - dp(4), y + h * .72f);
                shape.lineTo(w - cut, y + h);
                shape.lineTo(0, y + h);
                shape.close();
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(new LinearGradient(0, y, w, y + h, 0xF5160A10, 0xF507080D, Shader.TileMode.CLAMP));
                canvas.drawPath(shape, paint);
                paint.setShader(null);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2));
                paint.setColor(RED);
                canvas.drawPath(shape, paint);
                paint.setStrokeWidth(1);
                paint.setColor(0x22FF1F3D);
                for (float x = -h; x < w; x += dp(18)) canvas.drawLine(x, y + h, x + h * .5f, y + h * .5f, paint);
                super.dispatchDraw(canvas);
            }
        };
        drawer.setVerticalScrollBarEnabled(false);
        drawer.addView(content);
        drawer.setClickable(true);

        panel = new FrameLayout(this);
        panel.setBackgroundColor(0x55000000);
        panel.setOnClickListener(v -> closePanel());
        panel.addView(drawer, new FrameLayout.LayoutParams(width, -1));
        WindowManager.LayoutParams p = params(-1, -1, 0);
        p.screenBrightness = brightness;
        wm.addView(panel, p);
        handle.setVisibility(View.GONE);
        drawer.setTranslationX(-width);
        drawer.animate().translationX(0).setDuration(220).start();
        refresh();
    }

    private void closePanel() {
        if (panel != null) wm.removeView(panel);
        panel = null;
        watchTile = null;
        if (handle != null) handle.setVisibility(View.VISIBLE);
    }

    private void section(LinearLayout parent, String text) {
        TextView t = label("\u25B8 " + text, 12, RED);
        t.setLetterSpacing(.15f);
        t.setPadding(0, dp(12), 0, dp(6));
        parent.addView(t);
    }

    private Tile tile(GridLayout grid, int cell, String text, BooleanSupplier on, Runnable action) {
        Tile t = new Tile(this, text, on);
        t.setOnClickListener(v -> {
            action.run();
            for (int i = 0; i < grid.getChildCount(); i++) grid.getChildAt(i).invalidate();
            refresh();
        });
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = cell;
        lp.height = dp(62);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        grid.addView(t, lp);
        return t;
    }

    private interface OnValue { void set(int value); }

    private SeekBar slider(int max, int value, OnValue action) {
        SeekBar bar = new SeekBar(this);
        bar.setMax(max);
        bar.setProgress(value);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(RED));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(RED));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean fromUser) { if (fromUser) action.set(v); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        return bar;
    }

    /* Tombol bersudut potong, menyala merah saat aktif. */
    private class Tile extends TextView {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final BooleanSupplier on;

        Tile(Context context, String text, BooleanSupplier on) {
            super(context);
            this.on = on;
            setText(text);
            setTextSize(11);
            setTextColor(TEXT);
            setGravity(Gravity.CENTER);
            setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), c = dp(9);
            Path p = new Path();
            p.moveTo(c, 1); p.lineTo(w - 1, 1); p.lineTo(w - 1, h - c);
            p.lineTo(w - c, h - 1); p.lineTo(1, h - 1); p.lineTo(1, c); p.close();
            boolean active = on.getAsBoolean();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(active ? 0xFFB30F28 : 0xFF151821);
            canvas.drawPath(p, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(active ? RED : 0xFF3A3F4E);
            canvas.drawPath(p, paint);
            super.onDraw(canvas);
        }
    }

    /* Indikator melingkar. */
    private class Gauge extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String name;
        private final int accent;
        private String value = "-";
        private float fraction;

        Gauge(Context context, String name, int accent) {
            super(context);
            this.name = name;
            this.accent = accent;
        }

        void set(String text, float part) {
            value = text;
            fraction = Math.max(0, Math.min(1, part));
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, r = dp(30), cy = r + dp(8);
            RectF oval = new RectF(cx - r, cy - r, cx + r, cy + r);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(5));
            paint.setColor(0xFF272B37);
            canvas.drawArc(oval, 135, 270, false, paint);
            paint.setColor(accent);
            canvas.drawArc(oval, 135, 270 * fraction, false, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setColor(TEXT);
            paint.setTextSize(dp(14));
            canvas.drawText(value, cx, cy + dp(5), paint);
            paint.setColor(GREY);
            paint.setTextSize(dp(9));
            canvas.drawText(name, cx, cy + r + dp(12), paint);
        }
    }

    /* ---------- data langsung ---------- */
    private void refresh() {
        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = 0;
        float temp = 0;
        if (battery != null) {
            level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100
                    / Math.max(1, battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
            temp = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
        }
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        getSystemService(ActivityManager.class).getMemoryInfo(memory);
        float used = 1 - (float) memory.availMem / memory.totalMem;
        if (seconds % 3 == 0) measurePing();
        String latency = ping < 0 ? "-" : ping + " ms";
        if (hud != null) {
            hud.setText(String.format(Locale.US, "%.1f\u00B0C  \u2022  %d%%  \u2022  RAM %d%%  \u2022  %s",
                    temp, level, Math.round(used * 100), latency));
        }
        if (panel == null) return;
        tempGauge.set(String.format(Locale.US, "%.0f\u00B0", temp), temp / 50f);
        batteryGauge.set(level + "%", level / 100f);
        ramGauge.set(Math.round(used * 100) + "%", used);
        clock.setText(new SimpleDateFormat("HH:mm", Locale.US).format(new Date())
                + "  \u2022  sesi " + seconds / 60 + " menit");
        status.setText("Ping internet: " + latency + "  \u2022  Layar " + Math.round(screen().getRefreshRate()) + " Hz");
        if (watchTile != null) {
            long s = started == 0 ? 0 : (SystemClock.elapsedRealtime() - started) / 1000;
            watchTile.setText(started == 0 ? "\u23F1\nStopwatch"
                    : String.format(Locale.US, "\u23F1\n%02d:%02d", s / 60, s % 60));
        }
    }

    /* Waktu sambung ke server publik; bukan ping server game. */
    private void measurePing() {
        if (pinging) return;
        pinging = true;
        network.execute(() -> {
            long start = SystemClock.elapsedRealtime();
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress("1.1.1.1", 443), 1500);
                ping = (int) (SystemClock.elapsedRealtime() - start);
            } catch (Exception e) {
                ping = -1;
            }
            pinging = false;
        });
    }

    /* ---------- fungsi alat ---------- */
    private Display screen() {
        return getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
    }

    private void capture(boolean record) {
        if (record && CaptureService.recording) {
            startService(new Intent(this, CaptureService.class).setAction("stop"));
            closePanel();
            return;
        }
        open(new Intent(this, CaptureActivity.class).putExtra("record", record));
    }

    private void lockTouch() {
        closePanel();
        if (lock != null) return;
        FrameLayout layer = new FrameLayout(this);
        TextView button = label("\uD83D\uDD12 Tahan 1 detik untuk membuka", 13, TEXT);
        button.setBackgroundColor(0xDDB30F28);
        button.setPadding(dp(18), dp(12), dp(18), dp(12));
        final Runnable unlock = () -> {
            if (lock != null) wm.removeView(lock);
            lock = null;
        };
        button.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) handler.postDelayed(unlock, 1000);
            else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(unlock);
            }
            return true;
        });
        FrameLayout.LayoutParams bottom = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        bottom.bottomMargin = dp(40);
        layer.addView(button, bottom);
        layer.setClickable(true);
        lock = layer;
        wm.addView(lock, params(-1, -1, 0));
    }

    private void toggleRefresh() {
        Display.Mode current = screen().getMode();
        Display.Mode best = current;
        for (Display.Mode mode : screen().getSupportedModes()) {
            if (mode.getPhysicalWidth() == current.getPhysicalWidth() && mode.getRefreshRate() > best.getRefreshRate()) {
                best = mode;
            }
        }
        smooth = !smooth;
        handleParams.preferredDisplayModeId = smooth ? best.getModeId() : 0;
        wm.updateViewLayout(handle, handleParams);
        toast(smooth ? "Meminta layar " + Math.round(best.getRefreshRate()) + " Hz" : "Refresh rate kembali otomatis");
    }

    private void cycleRotation() {
        rotation = (rotation + 1) % 3;
        handleParams.screenOrientation = rotation == 1 ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : rotation == 2 ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        wm.updateViewLayout(handle, handleParams);
        closePanel();
    }

    private void openApp(String name) {
        Intent intent = getPackageManager().getLaunchIntentForPackage(name);
        if (intent == null) toast("Aplikasi belum terpasang");
        else open(intent);
    }

    private void applyProfile(int index) {
        profile = index;
        setBrightness(index == 0 ? .3f : index == 2 ? 1f : -1f);
        setAwake(index == 2);
        if (index == 2) setDnd(true);
        else if (dndOn()) setDnd(false);
        toast(index == 0 ? "Hemat: layar diredupkan" : index == 2
                ? "Turbo: layar terang, tetap menyala, notifikasi senyap" : "Seimbang: pengaturan normal");
    }

    private void setBrightness(float value) {
        brightness = value;
        handleParams.screenBrightness = value;
        wm.updateViewLayout(handle, handleParams);
        if (panel != null) {
            WindowManager.LayoutParams p = (WindowManager.LayoutParams) panel.getLayoutParams();
            p.screenBrightness = value;
            wm.updateViewLayout(panel, p);
        }
    }

    private void setAwake(boolean on) {
        awake = on;
        if (on) handleParams.flags |= WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        else handleParams.flags &= ~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        wm.updateViewLayout(handle, handleParams);
    }

    private boolean dndOn() {
        int filter = getSystemService(NotificationManager.class).getCurrentInterruptionFilter();
        return filter != NotificationManager.INTERRUPTION_FILTER_ALL
                && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN;
    }

    private void setDnd(boolean on) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (!nm.isNotificationPolicyAccessGranted()) {
            toast("Izinkan Nexus Genie mengatur Jangan Ganggu");
            open(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
            return;
        }
        nm.setInterruptionFilter(on ? NotificationManager.INTERRUPTION_FILTER_PRIORITY
                : NotificationManager.INTERRUPTION_FILTER_ALL);
    }

    private void toggleTorch() {
        try {
            CameraManager camera = getSystemService(CameraManager.class);
            for (String id : camera.getCameraIdList()) {
                Boolean flash = camera.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (flash != null && flash) {
                    camera.setTorchMode(id, !torch);
                    torch = !torch;
                    return;
                }
            }
        } catch (Exception e) {
            toast("Senter tidak bisa dipakai sekarang");
        }
    }

    private void remindBreak() {
        breakAt = 0;
        toast("Sudah 45 menit. Istirahatkan mata dulu, ya.");
        Vibrator vibrator = getSystemService(Vibrator.class);
        vibrator.vibrate(VibrationEffect.createOneShot(600, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }

    private void open(Intent intent) {
        closePanel();
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) { }
    }

    /* Lapisan tanpa sentuhan. Alpha maksimal 0.8 agar sentuhan tetap tembus di Android 12+. */
    private WindowManager.LayoutParams passThrough(int width, int height) {
        WindowManager.LayoutParams p = params(width, height, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        if (Build.VERSION.SDK_INT >= 30) {
            p.setFitInsetsTypes(0);
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        p.alpha = 0.8f;
        return p;
    }

    private void toggleHud() {
        if (hud != null) { wm.removeView(hud); hud = null; return; }
        hud = label("", 11, CYAN);
        hud.setBackgroundColor(0xB0000000);
        hud.setPadding(dp(10), dp(3), dp(10), dp(3));
        WindowManager.LayoutParams p = passThrough(-2, -2);
        p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        wm.addView(hud, p);
    }

    private void toggleCross() {
        if (cross != null) { wm.removeView(cross); cross = null; return; }
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        cross = new View(this) {
            @Override protected void onDraw(Canvas canvas) {
                float c = getWidth() / 2f, k = dp(1) * (.7f + size * .35f);
                paint.setColor(COLORS[color]);
                paint.setStrokeWidth(dp(2));
                paint.setStyle(Paint.Style.STROKE);
                if (style == 0) canvas.drawCircle(c, c, 9 * k, paint);
                if (style != 2) {
                    canvas.drawLine(c, c - 16 * k, c, c - 5 * k, paint);
                    canvas.drawLine(c, c + 5 * k, c, c + 16 * k, paint);
                    canvas.drawLine(c - 16 * k, c, c - 5 * k, c, paint);
                    canvas.drawLine(c + 5 * k, c, c + 16 * k, c, paint);
                }
                paint.setStyle(Paint.Style.FILL);
                if (style != 1) canvas.drawCircle(c, c, 2.5f * k, paint);
            }
        };
        wm.addView(cross, passThrough(dp(56), dp(56)));
    }

    private void redrawCross() {
        if (cross == null) toggleCross();
        else cross.invalidate();
    }

    private void toggleDim() {
        if (dim != null) { wm.removeView(dim); dim = null; return; }
        dim = new View(this);
        dim.setBackgroundColor(0x70000000);
        wm.addView(dim, passThrough(-1, -1));
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(tick);
        network.shutdownNow();
        if (torch) toggleTorch();
        if (wm != null) {
            for (View view : new View[] {panel, cross, dim, lock, hud, handle}) {
                if (view != null) wm.removeView(view);
            }
        }
        super.onDestroy();
    }
}
