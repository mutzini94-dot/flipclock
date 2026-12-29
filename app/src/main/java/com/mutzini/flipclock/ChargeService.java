package com.mutzini.flipclock;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.TextClock;

/**
 * Runs while "open the flip clock when charging" or the floating clock is on.
 * Power-connected broadcasts only reach receivers registered at run time, so this service
 * keeps one registered; when the charger goes in it opens the full-screen clock.
 */
public class ChargeService extends Service {
    static final String CH_RUN = "watch", CH_CLOCK = "charge_clock";
    static final int NID_RUN = 1, NID_CLOCK = 2;

    private WindowManager wm;
    private View floatView;

    private final BroadcastReceiver power = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_POWER_CONNECTED.equals(i.getAction())) {
                if (Prefs.auto(c)) openClock(c);
            } else if (Intent.ACTION_POWER_DISCONNECTED.equals(i.getAction())) {
                c.getSystemService(NotificationManager.class).cancel(NID_CLOCK);
            }
        }
    };

    /** Starts or stops the service to match the settings. */
    static void sync(Context c) {
        Intent i = new Intent(c, ChargeService.class);
        if (Prefs.auto(c) || Prefs.floating(c)) {
            try {
                c.startForegroundService(i);
            } catch (Exception ignored) {
            }
        } else {
            c.stopService(i);
        }
    }

    static boolean charging(Context c) {
        Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return b != null && b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel run = new NotificationChannel(CH_RUN, "충전 감지", NotificationManager.IMPORTANCE_MIN);
        run.setDescription("충전기를 꽂으면 시계를 띄우려고 대기 중이에요. 이 알림은 숨겨도 돼요");
        run.setShowBadge(false);
        nm.createNotificationChannel(run);
        NotificationChannel clock = new NotificationChannel(CH_CLOCK, "충전 시계", NotificationManager.IMPORTANCE_HIGH);
        clock.setDescription("충전기를 꽂으면 플립 시계를 띄워요");
        clock.setSound(null, null);
        clock.enableVibration(false);
        clock.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(clock);
    }

    /**
     * With "display over other apps" the clock can be started straight away. Without it,
     * a full-screen notification opens it when the screen is off or locked, and shows a
     * banner to tap otherwise.
     */
    static void openClock(Context c) {
        Intent a = new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra(MainActivity.EXTRA_CHARGE, true);
        if (Settings.canDrawOverlays(c)) {
            try {
                c.startActivity(a);
                return;
            } catch (Exception ignored) {
            }
        }
        PendingIntent pi = PendingIntent.getActivity(c, 1, a,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, CH_CLOCK)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("충전 중 · 플립 시계")
                .setContentText("눌러서 시계 보기")
                .setCategory(Notification.CATEGORY_ALARM)
                .setFullScreenIntent(pi, true)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setTimeoutAfter(60_000)
                .build();
        c.getSystemService(NotificationManager.class).notify(NID_CLOCK, n);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        channels(this);
        wm = getSystemService(WindowManager.class);
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(power, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(power, f);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
        String text = Prefs.auto(this) ? "충전기를 꽂으면 플립 시계를 띄워요" : "떠 있는 시계를 보여 주는 중";
        Notification n = new Notification.Builder(this, CH_RUN)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("플립 시계")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(NID_RUN, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(NID_RUN, n);

        if (!Prefs.auto(this) && !Prefs.floating(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (Prefs.floating(this) && Settings.canDrawOverlays(this)) showFloat();
        else hideFloat();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        try {
            unregisterReceiver(power);
        } catch (Exception ignored) {
        }
        hideFloat();
        super.onDestroy();
    }

    // ---------- floating clock ----------

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @SuppressLint("ClickableViewAccessibility")
    private void showFloat() {
        if (floatView != null) return;
        TextClock t = new TextClock(this);
        t.setFormat24Hour("HH:mm");
        t.setFormat12Hour("h:mm");
        t.setTextColor(0xFFECECEC);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        t.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        t.setFontFeatureSettings("tnum");
        t.setBackgroundResource(R.drawable.float_bg);
        t.setPadding(dp(14), dp(6), dp(14), dp(6));
        t.setElevation(dp(6));
        t.setContentDescription("떠 있는 시계. 탭하면 플립 시계 열기");

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        lp.x = Prefs.sp(this).getInt("fx", dm.widthPixels - dp(110));
        lp.y = Prefs.sp(this).getInt("fy", dp(80));

        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        t.setOnTouchListener(new View.OnTouchListener() {
            float dx0, dy0;
            int x0, y0;
            boolean drag;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        dx0 = e.getRawX();
                        dy0 = e.getRawY();
                        x0 = lp.x;
                        y0 = lp.y;
                        drag = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - dx0, dy = e.getRawY() - dy0;
                        if (!drag && Math.hypot(dx, dy) > slop) drag = true;
                        if (drag) {
                            lp.x = x0 + (int) dx;
                            lp.y = y0 + (int) dy;
                            try {
                                wm.updateViewLayout(v, lp);
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (drag) {
                            Prefs.sp(ChargeService.this).edit().putInt("fx", lp.x).putInt("fy", lp.y).apply();
                        } else {
                            v.performClick();
                            startActivity(new Intent(ChargeService.this, MainActivity.class)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
        try {
            wm.addView(t, lp);
            floatView = t;
        } catch (Exception ignored) {
        }
    }

    private void hideFloat() {
        if (floatView != null) {
            try {
                wm.removeView(floatView);
            } catch (Exception ignored) {
            }
            floatView = null;
        }
    }
}
