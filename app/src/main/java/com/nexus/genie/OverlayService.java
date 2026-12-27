package com.nexus.genie;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Tombol mengambang dan panel alat yang tampil di atas game. */
public class OverlayService extends Service {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int[] colors = {0xFFFF3D5A, 0xFF3DFF9A, 0xFF4FE8FF, 0xFFFFE259};
    private WindowManager wm;
    private TextView bubble, info, watch;
    private View panel, cross, dim;
    private WindowManager.LayoutParams bubbleParams;
    private int color = 0;
    private long started = 0;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateInfo();
            handler.postDelayed(this, 1000);
        }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("overlay", "Jendela mengambang",
                NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "overlay")
                .setSmallIcon(R.drawable.icon)
                .setContentTitle("Nexus Genie aktif")
                .setContentText("Jendela mengambang sedang tampil")
                .build());
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return; }
        wm = getSystemService(WindowManager.class);
        showBubble();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_NOT_STICKY; }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private WindowManager.LayoutParams params(int width, int height, int extraFlags) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | extraFlags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.CENTER;
        return p;
    }

    private GradientDrawable shape(int fill, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(2), 0xFF4FE8FF);
        return d;
    }

    private void showBubble() {
        bubble = new TextView(this);
        bubble.setText("\u26A1");
        bubble.setTextSize(22);
        bubble.setGravity(Gravity.CENTER);
        bubble.setBackground(shape(0xDD071A2E, 26));
        bubbleParams = params(dp(52), dp(52), 0);
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = 0;
        bubbleParams.y = dp(120);
        bubble.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private int startX, startY;
            private boolean moved;

            @Override public boolean onTouch(View v, MotionEvent e) {
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    downX = e.getRawX(); downY = e.getRawY();
                    startX = bubbleParams.x; startY = bubbleParams.y;
                    moved = false;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    if (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) moved = true;
                    if (moved) {
                        bubbleParams.x = startX + (int) dx;
                        bubbleParams.y = startY + (int) dy;
                        wm.updateViewLayout(bubble, bubbleParams);
                    }
                } else if (e.getAction() == MotionEvent.ACTION_UP && !moved) {
                    togglePanel();
                }
                return true;
            }
        });
        wm.addView(bubble, bubbleParams);
    }

    private TextView item(LinearLayout list, String text, View.OnClickListener click) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(0xFFCDF6FF);
        view.setTextSize(14);
        view.setPadding(dp(14), dp(9), dp(14), dp(9));
        view.setBackground(shape(0xFF0E4560, 10));
        view.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        list.addView(view, lp);
        return view;
    }

    private void togglePanel() {
        if (panel != null) { closePanel(); return; }
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(12), dp(12), dp(12), dp(12));
        info = new TextView(this);
        info.setTextColor(Color.WHITE);
        list.addView(info);
        item(list, "\u2295 Crosshair hidup/mati", v -> toggleCross());
        item(list, "\u25CF Ganti warna crosshair", v -> {
            color = (color + 1) % colors.length;
            if (cross != null) cross.invalidate();
        });
        item(list, "\u263E Redupkan layar", v -> toggleDim());
        watch = item(list, "\u23F1 Mulai stopwatch",
                v -> { started = started == 0 ? SystemClock.elapsedRealtime() : 0; updateInfo(); });
        item(list, "\u25CC Atur Jangan Ganggu",
                v -> open(new Intent("android.settings.ZEN_MODE_SETTINGS")));
        item(list, "\u25C6 Buka Nexus Genie", v -> open(new Intent(this, MainActivity.class)));
        item(list, "\u2715 Tutup panel", v -> closePanel());
        item(list, "\u23FB Matikan jendela", v -> stopSelf());
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(shape(0xF2071A2E, 16));
        scroll.addView(list);
        panel = scroll;
        int screen = getResources().getDisplayMetrics().heightPixels;
        wm.addView(panel, params(dp(240), Math.min(dp(440), screen - dp(40)), 0));
        handler.post(tick);
    }

    private void open(Intent intent) {
        closePanel();
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) { }
    }

    private void closePanel() {
        handler.removeCallbacks(tick);
        if (panel != null) wm.removeView(panel);
        panel = null;
    }

    private void updateInfo() {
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
        info.setText(String.format(Locale.US, "%s  \u00B7  Baterai %d%%\nSuhu baterai %.1f\u00B0C\nRAM kosong %.1f GB",
                new SimpleDateFormat("HH:mm", Locale.US).format(new Date()), level, temp,
                memory.availMem / 1073741824f));
        if (started == 0) watch.setText("\u23F1 Mulai stopwatch");
        else {
            long s = (SystemClock.elapsedRealtime() - started) / 1000;
            watch.setText(String.format(Locale.US, "\u23F1 %02d:%02d (ketuk untuk reset)", s / 60, s % 60));
        }
    }

    /* Lapisan yang tidak menerima sentuhan. Alpha maksimal 0.8 agar sentuhan tetap tembus di Android 12+. */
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

    private void toggleCross() {
        if (cross != null) { wm.removeView(cross); cross = null; return; }
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2));
        cross = new View(this) {
            @Override protected void onDraw(Canvas canvas) {
                paint.setColor(colors[color]);
                float c = getWidth() / 2f;
                canvas.drawCircle(c, c, dp(9), paint);
                canvas.drawLine(c, c - dp(16), c, c - dp(5), paint);
                canvas.drawLine(c, c + dp(5), c, c + dp(16), paint);
                canvas.drawLine(c - dp(16), c, c - dp(5), c, paint);
                canvas.drawLine(c + dp(5), c, c + dp(16), c, paint);
            }
        };
        wm.addView(cross, passThrough(dp(40), dp(40)));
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
        if (wm != null) {
            for (View view : new View[] {panel, cross, dim, bubble}) {
                if (view != null) wm.removeView(view);
            }
        }
        super.onDestroy();
    }
}
