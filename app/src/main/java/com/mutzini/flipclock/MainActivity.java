package com.mutzini.flipclock;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.NotificationManager;
import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONException;
import org.json.JSONObject;

/** Full-screen clock (assets/index.html). Opened by the charger, it closes again when unplugged. */
public class MainActivity extends Activity {
    static final String EXTRA_CHARGE = "charge";

    private WebView web;
    private boolean byCharger, plugged, timers, loaded;
    private int level = -1;
    private String orient = "charge";

    private final BroadcastReceiver battery = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            boolean was = plugged;
            plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            int l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            level = l < 0 ? -1 : Math.round(l * 100f / s);
            // unplugged while the clock was showing: close it, unless a timer is running
            if (was && !plugged && Prefs.autoClose(MainActivity.this) && !timers) {
                finishAndRemoveTask();
                return;
            }
            updateKeep();
            applyOrientation(orient);
            if (loaded) web.evaluateJavascript("window.__power&&window.__power(" + plugged + "," + level + ")", null);
        }
    };

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ChargeService.channels(this);
        byCharger = getIntent().getBooleanExtra(EXTRA_CHARGE, false);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setTextZoom(100);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                loaded = true;
                v.evaluateJavascript("window.__native&&window.__native()", null);
                if (byCharger) v.evaluateJavascript("window.__charged&&window.__charged()", null);
            }
        });
        web.addJavascriptInterface(new Bridge(), "ClockApp");
        web.loadUrl("file:///android_asset/index.html");
        setContentView(web);
        applyOrientation(Prefs.state(this).optString("orient", "charge"));

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        ChargeService.sync(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra(EXTRA_CHARGE, false)) {
            byCharger = true;
            if (loaded) web.evaluateJavascript("window.__charged&&window.__charged()", null);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        Intent sticky = registerReceiver(battery, f);
        if (sticky != null) battery.onReceive(this, sticky);
        getSystemService(NotificationManager.class).cancel(ChargeService.NID_CLOCK);
        immersive();
        if (loaded) web.evaluateJavascript("window.__native&&window.__native()", null);
    }

    @Override
    protected void onPause() {
        try {
            unregisterReceiver(battery);
        } catch (Exception ignored) {
        }
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.__back?window.__back():false", v -> {
            if (!"true".equals(v)) finish();
        });
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }

    private void immersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(0x1000 | 0x0400 | 0x0200 | 0x0004 | 0x0002 | 0x0100);
        }
    }

    /** Screen stays on while charging (if set) or while a timer runs. */
    private void updateKeep() {
        boolean on = timers || (plugged && Prefs.keep(this));
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    /** "charge": landscape while charging, portrait otherwise. */
    private void applyOrientation(String o) {
        orient = o == null ? "charge" : o;
        if ("charge".equals(orient)) {
            o = plugged || ChargeService.charging(this) ? "land" : "port";
        }
        int v = "land".equals(o) ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : "port".equals(o) ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_FULL_USER;
        if (getRequestedOrientation() != v) setRequestedOrientation(v);
    }

    private void open(Intent i) {
        try {
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {
            }
        }
    }

    final class Bridge {
        @JavascriptInterface
        public String getState() {
            return Prefs.raw(MainActivity.this);
        }

        @JavascriptInterface
        public void save(String json) {
            String before = Prefs.raw(MainActivity.this);
            Prefs.save(MainActivity.this, json);
            runOnUiThread(() -> {
                updateKeep();
                if (!before.equals(json)) ChargeService.sync(MainActivity.this);
            });
        }

        @JavascriptInterface
        public String battery() {
            return "{\"charging\":" + plugged + ",\"level\":" + level + "}";
        }

        @JavascriptInterface
        public void setOrientation(String o) {
            runOnUiThread(() -> applyOrientation(o));
        }

        @JavascriptInterface
        public void setBg(String color) {
            runOnUiThread(() -> {
                try {
                    int c = Color.parseColor(color);
                    getWindow().getDecorView().setBackgroundColor(c);
                    web.setBackgroundColor(c);
                } catch (Exception ignored) {
                }
            });
        }

        @JavascriptInterface
        public void keepAwake(boolean on) {
            if (timers == on) return;
            timers = on;
            runOnUiThread(MainActivity.this::updateKeep);
        }

        @JavascriptInterface
        public void vibrate() {
            Vibrator v = getSystemService(Vibrator.class);
            try {
                if (v != null) v.vibrate(VibrationEffect.createWaveform(new long[]{0, 400, 200, 400, 200, 600}, -1));
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public boolean floating(boolean on) {
            if (on && !Settings.canDrawOverlays(MainActivity.this)) {
                runOnUiThread(() -> open(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
                return false;
            }
            runOnUiThread(() -> {
                stopService(new Intent(MainActivity.this, ChargeService.class));
                ChargeService.sync(MainActivity.this);
            });
            return true;
        }

        @JavascriptInterface
        public boolean addWidget() {
            AppWidgetManager m = getSystemService(AppWidgetManager.class);
            if (m == null || !m.isRequestPinAppWidgetSupported()) return false;
            return m.requestPinAppWidget(new ComponentName(MainActivity.this, FlipWidget.class), null, null);
        }

        @JavascriptInterface
        public String perms() {
            JSONObject o = new JSONObject();
            try {
                o.put("overlay", Settings.canDrawOverlays(MainActivity.this));
                o.put("notif", Build.VERSION.SDK_INT < 33
                        || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED);
                o.put("full", Build.VERSION.SDK_INT < 34
                        || getSystemService(NotificationManager.class).canUseFullScreenIntent());
                o.put("battery", getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()));
            } catch (JSONException ignored) {
            }
            return o.toString();
        }

        @JavascriptInterface
        public void openPerm(String which) {
            runOnUiThread(() -> {
                Uri pkg = Uri.parse("package:" + getPackageName());
                switch (which == null ? "" : which) {
                    case "overlay":
                        open(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg));
                        break;
                    case "notif":
                        open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
                        break;
                    case "full":
                        if (Build.VERSION.SDK_INT >= 34) open(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg));
                        break;
                    case "battery":
                        open(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg));
                        break;
                    default:
                        open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg));
                }
            });
        }
    }
}
