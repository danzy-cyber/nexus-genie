package com.nexus.genie;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Environment;
import android.os.StatFs;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.animation.DecelerateInterpolator;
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
    private static final int[][] THEMES = {{0xFF35E0FF, 0xFF6A7BFF}, {0xFFC77DFF, 0xFFFF6FB5},
            {0xFF3DF2A0, 0xFF35D6FF}, {0xFFFFD166, 0xFFFF8A3D}, {0xFFFF4D6D, 0xFFFF9A5A}};
    private static final String[] SENSI = {"Umum", "Red Dot", "Scope 2x", "Scope 4x", "Sniper", "Free Look"};
    private static final int[][] PRESETS = {{150, 140, 130, 120, 80, 110}, {180, 170, 150, 140, 70, 150},
            {130, 120, 110, 100, 60, 90}};
    private static final int CYAN = 0xFF35F0FF, TEXT = 0xFFF2F4F8, GREY = 0xFF8D93A3;
    private static final int[] COLORS = {0xFFFF1F3D, 0xFF3DFF9A, 0xFF35F0FF, 0xFFFFE259, 0xFFFFFFFF};
    private static final String[] PROFILES = {"HEMAT", "SEIMBANG", "TURBO"};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private WindowManager wm;
    private View handle, cross, dim, lock;
    private FrameLayout panel;
    private TextView hud, clock, status, watchTile, device, sensiNote;
    private int tab, cell, offsetX, offsetY;
    private String game;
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

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String pkg = intent == null ? null : intent.getStringExtra("pkg");
        if (pkg != null && wm != null) {
            game = pkg;
            loadGameProfile();
        }
        return START_NOT_STICKY;
    }

    /* Setelan tersimpan per game, dipasang otomatis saat game dibuka dari Nexus Genie. */
    private void saveGameProfile() {
        if (game == null) {
            toast("Buka game dari menu Game Saya dulu");
            return;
        }
        prefs().edit().putString("game:" + game, profile + "," + (cross != null ? 1 : 0) + "," + style + ","
                + color + "," + size + "," + offsetX + "," + offsetY + "," + (hud != null ? 1 : 0)).apply();
        toast("Profil game ini disimpan");
    }

    private void loadGameProfile() {
        String saved = prefs().getString("game:" + game, null);
        if (saved == null) return;
        closePanel();
        String[] part = saved.split(",");
        int[] v = new int[part.length];
        for (int i = 0; i < part.length; i++) v[i] = Integer.parseInt(part[i]);
        style = v[2]; color = v[3]; size = v[4]; offsetX = v[5]; offsetY = v[6];
        if (cross != null) toggleCross();
        if (v[1] == 1) toggleCross();
        if ((hud != null) != (v[7] == 1)) toggleHud();
        applyProfile(v[0]);
    }

    private void moveCross(int dx, int dy) {
        offsetX = dx == 0 && dy == 0 ? 0 : offsetX + dx;
        offsetY = dx == 0 && dy == 0 ? 0 : offsetY + dy;
        if (cross == null) {
            toggleCross();
            return;
        }
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) cross.getLayoutParams();
        p.x = offsetX;
        p.y = offsetY;
        wm.updateViewLayout(cross, p);
    }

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
                paint.setColor(accent());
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
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private SharedPreferences prefs() { return getSharedPreferences("genie", MODE_PRIVATE); }

    private int accent() { return THEMES[prefs().getInt("theme", 0)][0]; }

    private int accent2() { return THEMES[prefs().getInt("theme", 0)][1]; }

    private GradientDrawable box(int radius, int stroke, int... colors) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                colors.length > 1 ? colors : new int[] {colors[0], colors[0]});
        d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /* Kartu kaca berisi satu kelompok alat. */
    private LinearLayout card(LinearLayout parent, String title) {
        LinearLayout c = column();
        c.setBackground(box(18, 0x26FFFFFF, 0x1FFFFFFF, 0x0AFFFFFF));
        c.setPadding(dp(10), dp(10), dp(10), dp(12));
        TextView t = label(title, 12, accent());
        t.setLetterSpacing(.12f);
        t.setPadding(dp(4), 0, 0, dp(8));
        c.addView(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(10);
        parent.addView(c, lp);
        return c;
    }

    private GridLayout grid(LinearLayout parent) {
        GridLayout g = new GridLayout(this);
        g.setColumnCount(3);
        parent.addView(g);
        return g;
    }

    private Tile button(LinearLayout row, String text, BooleanSupplier on, Runnable action) {
        Tile t = new Tile(this, text, on);
        t.setOnClickListener(v -> {
            action.run();
            for (int i = 0; i < row.getChildCount(); i++) row.getChildAt(i).invalidate();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1);
        lp.setMargins(dp(3), 0, dp(3), 0);
        row.addView(t, lp);
        return t;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout r = new LinearLayout(this);
        parent.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    private void openPanel() {
        if (panel != null) return;
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int width = Math.min(dp(340), (int) (screenWidth * .9f));
        cell = (width - dp(14 * 2 + 10 * 2 + 18)) / 3;

        LinearLayout content = column();
        content.setPadding(dp(14), dp(16), dp(14), dp(20));

        LinearLayout header = new LinearLayout(this);
        LinearLayout titles = column();
        TextView title = label("NEXUS GENIE", 20, TEXT);
        title.setTypeface(Typeface.create("sans-serif-black", Typeface.ITALIC));
        title.setLetterSpacing(.08f);
        title.getPaint().setShader(new LinearGradient(0, 0, dp(190), 0, accent(), accent2(), Shader.TileMode.CLAMP));
        titles.addView(title);
        clock = label("", 12, GREY);
        titles.addView(clock);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = label("\u2715", 16, TEXT);
        close.setGravity(Gravity.CENTER);
        close.setBackground(box(18, 0x33FFFFFF, 0x22FFFFFF));
        close.setOnClickListener(v -> closePanel());
        header.addView(close, new LinearLayout.LayoutParams(dp(36), dp(36)));
        content.addView(header);

        LinearLayout monitor = card(content, "PERFORMA LANGSUNG");
        LinearLayout gauges = new LinearLayout(this);
        tempGauge = new Gauge(this, "SUHU", 0xFFFF6B5E);
        batteryGauge = new Gauge(this, "BATERAI", 0xFF3DF2A0);
        ramGauge = new Gauge(this, "RAM", accent());
        for (Gauge g : new Gauge[] {tempGauge, batteryGauge, ramGauge}) {
            gauges.addView(g, new LinearLayout.LayoutParams(0, dp(92), 1));
        }
        monitor.addView(gauges);
        status = label("", 11, GREY);
        status.setGravity(Gravity.CENTER);
        monitor.addView(status);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setBackground(box(14, 0, 0x22FFFFFF));
        tabs.setPadding(dp(3), dp(3), dp(3), dp(3));
        LinearLayout.LayoutParams tabsParams = new LinearLayout.LayoutParams(-1, dp(44));
        tabsParams.topMargin = dp(10);
        content.addView(tabs, tabsParams);

        String[] names = {"GAME", "SENSI", "MEDIA", "INFO"};
        LinearLayout[] pages = {column(), column(), column(), column()};
        TextView[] heads = new TextView[4];
        for (int i = 0; i < 4; i++) {
            final int index = i;
            heads[i] = label(names[i], 12, TEXT);
            heads[i].setGravity(Gravity.CENTER);
            heads[i].setOnClickListener(v -> showTab(index, pages, heads));
            tabs.addView(heads[i], new LinearLayout.LayoutParams(0, -1, 1));
            content.addView(pages[i]);
        }
        buildGame(pages[0]);
        buildSensi(pages[1]);
        buildMedia(pages[2]);
        buildInfo(pages[3]);
        showTab(tab, pages, heads);

        ScrollView drawer = new ScrollView(this);
        GradientDrawable back = box(0, 0, 0xF7101526, 0xF70A0D18, 0xF7151030);
        float r = dp(26);
        back.setCornerRadii(new float[] {0, 0, r, r, r, r, 0, 0});
        back.setStroke(dp(1), accent());
        drawer.setBackground(back);
        drawer.setClipToOutline(true);
        drawer.setVerticalScrollBarEnabled(false);
        drawer.addView(content);
        drawer.setClickable(true);

        panel = new FrameLayout(this);
        panel.setBackgroundColor(0x66000000);
        panel.setOnClickListener(v -> closePanel());
        panel.addView(drawer, new FrameLayout.LayoutParams(width, -1));
        WindowManager.LayoutParams p = params(-1, -1, 0);
        p.screenBrightness = brightness;
        wm.addView(panel, p);
        handle.setVisibility(View.GONE);
        drawer.setTranslationX(-width);
        drawer.animate().translationX(0).setDuration(240).setInterpolator(new DecelerateInterpolator()).start();
        refresh();
    }

    private void showTab(int index, LinearLayout[] pages, TextView[] heads) {
        tab = index;
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == index ? View.VISIBLE : View.GONE);
            heads[i].setBackground(i == index ? box(12, 0, accent(), accent2()) : null);
            heads[i].setTextColor(i == index ? 0xFF05070D : TEXT);
        }
    }

    private void buildGame(LinearLayout page) {
        LinearLayout modes = row(card(page, "PROFIL"));
        for (int i = 0; i < 3; i++) {
            final int index = i;
            button(modes, PROFILES[i], () -> profile == index, () -> applyProfile(index));
        }
        GridLayout cross = grid(card(page, "CROSSHAIR"));
        tile(cross, cell, "\uD83C\uDFAF\nCrosshair", () -> this.cross != null, this::toggleCross);
        tile(cross, cell, "\uD83D\uDD37\nBentuk", () -> false, () -> { style = (style + 1) % 3; redrawCross(); });
        tile(cross, cell, "\uD83C\uDFA8\nWarna", () -> false, () -> { color = (color + 1) % COLORS.length; redrawCross(); });
        tile(cross, cell, "\uD83D\uDD0D\nUkuran", () -> false, () -> { size = (size + 1) % 3; redrawCross(); });

        LinearLayout position = row(card(page, "POSISI CROSSHAIR"));
        button(position, "\u25C0", () -> false, () -> moveCross(-3, 0));
        button(position, "\u25B2", () -> false, () -> moveCross(0, -3));
        button(position, "\u25BC", () -> false, () -> moveCross(0, 3));
        button(position, "\u25B6", () -> false, () -> moveCross(3, 0));
        button(position, "Tengah", () -> false, () -> moveCross(0, 0));

        LinearLayout save = row(card(page, "PROFIL OTOMATIS PER GAME"));
        button(save, "Simpan setelan untuk game ini", () -> false, this::saveGameProfile);

        GridLayout tools = grid(card(page, "ALAT GAME"));
        tile(tools, cell, "\uD83D\uDCCA\nMonitor", () -> hud != null, this::toggleHud);
        tile(tools, cell, "\uD83D\uDD15\nJgn Ganggu", this::dndOn, () -> setDnd(!dndOn()));
        tile(tools, cell, "\uD83D\uDD12\nKunci sentuh", () -> false, this::lockTouch);
        tile(tools, cell, "\u26A1\nHz maks", () -> smooth, this::toggleRefresh);
        tile(tools, cell, "\uD83D\uDD04\n" + new String[] {"Rotasi auto", "Mendatar", "Tegak"}[rotation],
                () -> rotation != 0, this::cycleRotation);
        tile(tools, cell, "\uD83D\uDD06\nLayar nyala", () -> awake, () -> setAwake(!awake));
        watchTile = tile(tools, cell, "\u23F1\nStopwatch", () -> started != 0,
                () -> started = started == 0 ? SystemClock.elapsedRealtime() : 0);
        tile(tools, cell, "\u23F3\nIstirahat", () -> breakAt != 0, () -> {
            breakAt = breakAt == 0 ? SystemClock.elapsedRealtime() + 45 * 60_000L : 0;
            toast(breakAt == 0 ? "Pengingat dimatikan" : "Diingatkan istirahat 45 menit lagi");
        });
        tile(tools, cell, "\uD83C\uDF19\nRedupkan", () -> dim != null, this::toggleDim);
    }

    /* Catatan sensitivitas. Angkanya harus disalin sendiri ke pengaturan Free Fire. */
    private void buildSensi(LinearLayout page) {
        LinearLayout c = card(page, "SENSITIVITAS FREE FIRE (0-200)");
        TextView note = label("Atur di sini, lalu salin ke Pengaturan > Sensitivitas di Free Fire. "
                + "Nexus tidak mengubah game.", 11, GREY);
        note.setPadding(dp(4), 0, dp(4), dp(6));
        c.addView(note);
        SeekBar[] bars = new SeekBar[SENSI.length];
        TextView[] values = new TextView[SENSI.length];
        for (int i = 0; i < SENSI.length; i++) {
            final int index = i;
            LinearLayout line = row(c);
            line.addView(label(SENSI[i], 13, TEXT), new LinearLayout.LayoutParams(0, -2, 1));
            values[i] = label(String.valueOf(sensi(i)), 14, accent());
            line.addView(values[i]);
            bars[i] = slider(200, sensi(i), v -> {
                prefs().edit().putInt("sensi" + index, v).apply();
                values[index].setText(String.valueOf(v));
                redrawNote();
            });
            c.addView(bars[i], new LinearLayout.LayoutParams(-1, dp(34)));
        }
        LinearLayout presets = row(card(page, "CONTOH AWAL (sesuaikan sendiri)"));
        String[] names = {"Seimbang", "Jarak dekat", "Sniper"};
        for (int i = 0; i < names.length; i++) {
            final int preset = i;
            button(presets, names[i], () -> false, () -> {
                SharedPreferences.Editor edit = prefs().edit();
                for (int k = 0; k < SENSI.length; k++) {
                    edit.putInt("sensi" + k, PRESETS[preset][k]);
                    bars[k].setProgress(PRESETS[preset][k]);
                    values[k].setText(String.valueOf(PRESETS[preset][k]));
                }
                edit.apply();
                redrawNote();
            });
        }
        LinearLayout show = row(card(page, "BANTUAN SALIN"));
        button(show, "Tampilkan angka di layar", () -> sensiNote != null, this::toggleNote);
    }

    private void buildMedia(LinearLayout page) {
        GridLayout capture = grid(card(page, "TANGKAP LAYAR"));
        tile(capture, cell, "\uD83D\uDCF8\nScreenshot", () -> false, () -> capture(false));
        tile(capture, cell, "\uD83C\uDFA5\nRekam", () -> CaptureService.recording, () -> capture(true));

        AudioManager audio = getSystemService(AudioManager.class);
        LinearLayout music = row(card(page, "MUSIK"));
        button(music, "\u23EE", () -> false, () -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS));
        button(music, "\u23EF", () -> false, () -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        button(music, "\u23ED", () -> false, () -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT));

        LinearLayout sound = card(page, "VOLUME MEDIA");
        sound.addView(slider(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                audio.getStreamVolume(AudioManager.STREAM_MUSIC), value -> {
            try { audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0); } catch (SecurityException ignored) { }
        }));
        LinearLayout light = card(page, "KECERAHAN");
        light.addView(slider(100, Math.round((brightness < 0 ? .6f : brightness) * 100),
                value -> setBrightness(Math.max(.05f, value / 100f))));
        GridLayout extra = grid(card(page, "LAINNYA"));
        tile(extra, cell, "\uD83D\uDD26\nSenter", () -> torch, this::toggleTorch);
        tile(extra, cell, "\uD83D\uDCAC\nWhatsApp", () -> false, () -> openApp("com.whatsapp"));
        tile(extra, cell, "\u25B6\nYouTube", () -> false, () -> openApp("com.google.android.youtube"));
        tile(extra, cell, "\uD83C\uDF10\nChrome", () -> false, () -> openApp("com.android.chrome"));
    }

    private void buildInfo(LinearLayout page) {
        LinearLayout c = card(page, "PERANGKAT");
        device = label("", 13, TEXT);
        device.setLineSpacing(dp(5), 1);
        device.setPadding(dp(4), 0, dp(4), 0);
        c.addView(device);

        LinearLayout themes = row(card(page, "WARNA TEMA"));
        for (int i = 0; i < THEMES.length; i++) {
            final int index = i;
            View dot = new View(this);
            dot.setBackground(box(20, prefs().getInt("theme", 0) == i ? TEXT : 0, THEMES[i][0], THEMES[i][1]));
            dot.setOnClickListener(v -> {
                prefs().edit().putInt("theme", index).apply();
                closePanel();
                handle.invalidate();
                openPanel();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1);
            lp.setMargins(dp(4), 0, dp(4), 0);
            themes.addView(dot, lp);
        }
        LinearLayout actions = row(card(page, "ASISTEN"));
        button(actions, "Buka Nexus", () -> false, () -> open(new Intent(this, MainActivity.class)));
        button(actions, "Matikan", () -> false, this::stopSelf);
    }

    private int sensi(int index) { return prefs().getInt("sensi" + index, PRESETS[0][index]); }

    private void toggleNote() {
        if (sensiNote != null) { wm.removeView(sensiNote); sensiNote = null; return; }
        sensiNote = label("", 12, TEXT);
        sensiNote.setBackground(box(12, accent(), 0xE6101526));
        sensiNote.setPadding(dp(10), dp(8), dp(10), dp(8));
        redrawNote();
        WindowManager.LayoutParams p = passThrough(-2, -2);
        p.gravity = Gravity.TOP | Gravity.END;
        p.y = dp(60);
        wm.addView(sensiNote, p);
    }

    private void redrawNote() {
        if (sensiNote == null) return;
        StringBuilder text = new StringBuilder("SENSI FF");
        for (int i = 0; i < SENSI.length; i++) text.append('\n').append(SENSI[i]).append(": ").append(sensi(i));
        sensiNote.setText(text);
    }

    private void mediaKey(int code) {
        AudioManager audio = getSystemService(AudioManager.class);
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    private void closePanel() {
        if (panel != null) wm.removeView(panel);
        panel = null;
        watchTile = null;
        device = null;
        if (handle != null) handle.setVisibility(View.VISIBLE);
    }

    private Tile tile(GridLayout grid, int cellWidth, String text, BooleanSupplier on, Runnable action) {
        Tile t = new Tile(this, text, on);
        t.setOnClickListener(v -> {
            action.run();
            for (int i = 0; i < grid.getChildCount(); i++) grid.getChildAt(i).invalidate();
            refresh();
        });
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = cellWidth;
        lp.height = dp(66);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        grid.addView(t, lp);
        return t;
    }

    private interface OnValue { void set(int value); }

    private SeekBar slider(int max, int value, OnValue action) {
        SeekBar bar = new SeekBar(this);
        bar.setMax(max);
        bar.setProgress(value);
        bar.setProgressTintList(ColorStateList.valueOf(accent()));
        bar.setThumbTintList(ColorStateList.valueOf(accent()));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean fromUser) { if (fromUser) action.set(v); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        return bar;
    }

    /* Tombol membulat; menyala dengan gradasi warna tema saat aktif. */
    private class Tile extends TextView {
        private final BooleanSupplier on;

        Tile(Context context, String text, BooleanSupplier on) {
            super(context);
            this.on = on;
            setText(text);
            setTextSize(11);
            setGravity(Gravity.CENTER);
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }

        @Override protected void onDraw(Canvas canvas) {
            boolean active = on.getAsBoolean();
            GradientDrawable back = active ? box(14, 0, accent(), accent2())
                    : box(14, 0x22FFFFFF, 0x2EFFFFFF, 0x12FFFFFF);
            back.setBounds(0, 0, getWidth(), getHeight());
            back.draw(canvas);
            int wanted = active ? 0xFF05070D : TEXT;
            if (getCurrentTextColor() != wanted) setTextColor(wanted);
            super.onDraw(canvas);
        }
    }

    /* Indikator melingkar dengan cahaya. */
    private class Gauge extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String name;
        private final int tint;
        private String value = "-";
        private float fraction;

        Gauge(Context context, String name, int tint) {
            super(context);
            this.name = name;
            this.tint = tint;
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
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(6));
            paint.setColor(0x22FFFFFF);
            canvas.drawArc(oval, 135, 270, false, paint);
            paint.setStrokeWidth(dp(11));
            paint.setColor(tint & 0x40FFFFFF);
            canvas.drawArc(oval, 135, 270 * fraction, false, paint);
            paint.setStrokeWidth(dp(6));
            paint.setColor(tint);
            canvas.drawArc(oval, 135, 270 * fraction, false, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setColor(TEXT);
            paint.setTextSize(dp(15));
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
        tempGauge.set(String.format(Locale.US, "%.0f\u00B0C", temp), temp / 50f);
        batteryGauge.set(level + "%", level / 100f);
        ramGauge.set(Math.round(used * 100) + "%", used);
        clock.setText(new SimpleDateFormat("HH:mm", Locale.US).format(new Date())
                + "  \u2022  sesi " + seconds / 60 + " menit");
        status.setText("Ping internet: " + latency + "  \u2022  Layar " + Math.round(screen().getRefreshRate()) + " Hz");
        if (device != null) {
            StatFs disk = new StatFs(Environment.getDataDirectory().getPath());
            DisplayMetrics m = getResources().getDisplayMetrics();
            boolean charging = battery != null && battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            float volt = battery == null ? 0 : battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) / 1000f;
            device.setText(String.format(Locale.US,
                    "Model: %s %s\nAndroid: %s\nLayar: %d x %d, %d Hz\nRAM kosong: %.1f dari %.1f GB\n"
                    + "Penyimpanan kosong: %.1f GB\nBaterai: %s, %.2f V",
                    Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, m.widthPixels, m.heightPixels,
                    Math.round(screen().getRefreshRate()), memory.availMem / 1073741824f,
                    memory.totalMem / 1073741824f, disk.getAvailableBytes() / 1073741824f,
                    charging ? "mengisi daya" : "tidak mengisi", volt));
        }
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
        WindowManager.LayoutParams p = passThrough(dp(56), dp(56));
        p.x = offsetX;
        p.y = offsetY;
        wm.addView(cross, p);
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
            for (View view : new View[] {panel, cross, dim, lock, hud, sensiNote, handle}) {
                if (view != null) wm.removeView(view);
            }
        }
        super.onDestroy();
    }
}
