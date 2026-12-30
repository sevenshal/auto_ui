package com.autoui.bridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.text.TextUtils;

/**
 * 持久化配置。所有字段均可在「配置」页面修改。
 */
public final class AppConfig {
    public static final String DEFAULT_URL = "https://auto_ui.52etf.vip/ths_ptrade_client";
    public static final String LOCAL_TEST_URL = "file:///android_asset/local_test.html";

    private static final String PREFS = "auto_ui_prefs";
    private static final String KEY_URL = "webview_url";
    private static final String KEY_VIEWPORT_W = "viewport_width_dp";
    private static final String KEY_VIEWPORT_H = "viewport_height_dp";
    private static final String KEY_TIMEOUT = "search_timeout_ms";
    private static final String KEY_POLL = "poll_interval_ms";
    private static final String KEY_ALL_WINDOWS = "search_all_windows";
    private static final String KEY_EVENT_PUSH = "enable_event_push";
    private static final String KEY_CURRENT_URL = "current_url";

    private AppConfig() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String getUrl(Context c) {
        String v = prefs(c).getString(KEY_URL, DEFAULT_URL);
        return TextUtils.isEmpty(v) ? DEFAULT_URL : v.trim();
    }

    public static void setUrl(Context c, String url) {
        prefs(c).edit().putString(KEY_URL, url == null ? "" : url.trim()).apply();
    }

    public static String getCurrentUrl(Context c) {
        String v = prefs(c).getString(KEY_CURRENT_URL, "");
        return TextUtils.isEmpty(v) ? getUrl(c) : v;
    }

    public static void setCurrentUrl(Context c, String url) {
        prefs(c).edit().putString(KEY_CURRENT_URL, url == null ? "" : url).apply();
    }

    public static int getViewportWidthDp(Context c) {
        return prefs(c).getInt(KEY_VIEWPORT_W, 360);
    }

    public static void setViewportWidthDp(Context c, int v) {
        prefs(c).edit().putInt(KEY_VIEWPORT_W, clamp(v, 50, 4096)).apply();
    }

    public static int getViewportHeightDp(Context c) {
        return prefs(c).getInt(KEY_VIEWPORT_H, 640);
    }

    public static void setViewportHeightDp(Context c, int v) {
        prefs(c).edit().putInt(KEY_VIEWPORT_H, clamp(v, 50, 4096)).apply();
    }

    public static int getTimeoutMs(Context c) {
        return prefs(c).getInt(KEY_TIMEOUT, 3000);
    }

    public static void setTimeoutMs(Context c, int v) {
        prefs(c).edit().putInt(KEY_TIMEOUT, clamp(v, 100, 60000)).apply();
    }

    public static int getPollIntervalMs(Context c) {
        return prefs(c).getInt(KEY_POLL, 100);
    }

    public static void setPollIntervalMs(Context c, int v) {
        prefs(c).edit().putInt(KEY_POLL, clamp(v, 20, 5000)).apply();
    }

    public static boolean isSearchAllWindows(Context c) {
        return prefs(c).getBoolean(KEY_ALL_WINDOWS, true);
    }

    public static void setSearchAllWindows(Context c, boolean v) {
        prefs(c).edit().putBoolean(KEY_ALL_WINDOWS, v).apply();
    }

    public static boolean isEventPushEnabled(Context c) {
        return prefs(c).getBoolean(KEY_EVENT_PUSH, false);
    }

    public static void setEventPushEnabled(Context c, boolean v) {
        prefs(c).edit().putBoolean(KEY_EVENT_PUSH, v).apply();
    }

    public static void resetToDefault(Context c) {
        prefs(c).edit()
                .putString(KEY_URL, DEFAULT_URL)
                .putInt(KEY_VIEWPORT_W, 360)
                .putInt(KEY_VIEWPORT_H, 640)
                .putInt(KEY_TIMEOUT, 3000)
                .putInt(KEY_POLL, 100)
                .putBoolean(KEY_ALL_WINDOWS, true)
                .putBoolean(KEY_EVENT_PUSH, false)
                .apply();
    }

    public static boolean isAccessibilityEnabled(Context c) {
        try {
            int enabled = Settings.Secure.getInt(c.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 0);
            if (enabled != 1) return false;
            String services = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (TextUtils.isEmpty(services)) return false;
            String expected = c.getPackageName() + "/" + AutoUiAccessibilityService.class.getName();
            String expectedShort = c.getPackageName() + "/.AutoUiAccessibilityService";
            for (String item : services.split(":")) {
                String s = item.trim();
                if (s.equalsIgnoreCase(expected) || s.equalsIgnoreCase(expectedShort)) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    public static boolean canDrawOverlays(Context c) {
        return Settings.canDrawOverlays(c);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
