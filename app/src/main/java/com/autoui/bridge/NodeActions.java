package com.autoui.bridge;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 将 request.action 映射到 AccessibilityNodeInfo / AccessibilityService 动作。
 */
public final class NodeActions {

    public interface Done {
        void onComplete(boolean ok, String detail);
    }

    /** 通过剪贴板 + ACTION_PASTE 触发真实输入事件（区别于静默 ACTION_SET_TEXT）。 */
    private static final int CUSTOM_INPUT_TEXT = -1001;

    private static final Map<String, Integer> ACTIONS = new HashMap<>();
    private static final Map<Integer, String> ACTION_NAMES = new HashMap<>();
    private static final Map<String, Integer> GLOBAL_ACTIONS = new HashMap<>();

    static {
        put("click", AccessibilityNodeInfo.ACTION_CLICK);
        put("long_click", "longClick", AccessibilityNodeInfo.ACTION_LONG_CLICK);
        put("set_text", AccessibilityNodeInfo.ACTION_SET_TEXT);
        put("setText", AccessibilityNodeInfo.ACTION_SET_TEXT);
        put("input", AccessibilityNodeInfo.ACTION_SET_TEXT);
        put("input_text", CUSTOM_INPUT_TEXT);
        put("type_text", CUSTOM_INPUT_TEXT);
        put("paste_text", CUSTOM_INPUT_TEXT);
        put("append_text", A11yCompat.ACTION_APPEND_TEXT);
        put("appendText", A11yCompat.ACTION_APPEND_TEXT);
        put("focus", AccessibilityNodeInfo.ACTION_FOCUS);
        put("clear_focus", AccessibilityNodeInfo.ACTION_CLEAR_FOCUS);
        put("clearFocus", AccessibilityNodeInfo.ACTION_CLEAR_FOCUS);
        put("select", AccessibilityNodeInfo.ACTION_SELECT);
        put("clear_selection", AccessibilityNodeInfo.ACTION_CLEAR_SELECTION);
        put("clearSelection", AccessibilityNodeInfo.ACTION_CLEAR_SELECTION);
        put("set_selection", AccessibilityNodeInfo.ACTION_SET_SELECTION);
        put("setSelection", AccessibilityNodeInfo.ACTION_SET_SELECTION);
        put("cut", AccessibilityNodeInfo.ACTION_CUT);
        put("copy", AccessibilityNodeInfo.ACTION_COPY);
        put("paste", AccessibilityNodeInfo.ACTION_PASTE);
        put("collapse", AccessibilityNodeInfo.ACTION_COLLAPSE);
        put("expand", AccessibilityNodeInfo.ACTION_EXPAND);
        put("scroll_forward", AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
        put("scroll_backward", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        put("scroll_up", A11yCompat.ACTION_SCROLL_UP);
        put("scrollDown", "scroll_down", A11yCompat.ACTION_SCROLL_DOWN);
        put("scroll_left", A11yCompat.ACTION_SCROLL_LEFT);
        put("scroll_right", A11yCompat.ACTION_SCROLL_RIGHT);
        put("show_context_menu", A11yCompat.ACTION_SHOW_CONTEXT_MENU);
        put("showContextMenu", A11yCompat.ACTION_SHOW_CONTEXT_MENU);
        put("accessibility_focus", AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS);
        put("clear_accessibility_focus", AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS);
        put("next", AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY);
        put("previous", AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY);
        put("set_progress", A11yCompat.ACTION_SET_PROGRESS);
        put("dismiss", AccessibilityNodeInfo.ACTION_DISMISS);
        put("none", 0);
        put("query", 0);
        put("find", 0);
        put("dump", 0);

        GLOBAL_ACTIONS.put("back", AccessibilityService.GLOBAL_ACTION_BACK);
        GLOBAL_ACTIONS.put("home", AccessibilityService.GLOBAL_ACTION_HOME);
        GLOBAL_ACTIONS.put("recents", AccessibilityService.GLOBAL_ACTION_RECENTS);
        GLOBAL_ACTIONS.put("notifications", AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS);
        GLOBAL_ACTIONS.put("quick_settings", AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS);
        GLOBAL_ACTIONS.put("power_dialog", AccessibilityService.GLOBAL_ACTION_POWER_DIALOG);
        GLOBAL_ACTIONS.put("dock_system_bars", A11yCompat.GLOBAL_ACTION_DOCK_SYSTEM_BARS);
        GLOBAL_ACTIONS.put("toggle_split_screen", AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN);
        GLOBAL_ACTIONS.put("accessibility_button", AccessibilityService.GLOBAL_ACTION_ACCESSIBILITY_BUTTON);
        GLOBAL_ACTIONS.put("accessibility_menu", AccessibilityService.GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS);
        GLOBAL_ACTIONS.put("close_system_dialogs", AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
        if (Build.VERSION.SDK_INT >= 26) {
            GLOBAL_ACTIONS.put("lock_screen", AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN);
            GLOBAL_ACTIONS.put("take_screenshot", AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT);
        }
    }

    private NodeActions() {}

    private static void put(String canonical, String alias, int code) {
        ACTIONS.put(norm(canonical), code);
        ACTIONS.put(norm(alias), code);
        ACTIONS.put(norm("ACTION_" + canonical.toUpperCase(Locale.US)), code);
        ACTION_NAMES.putIfAbsent(code, canonical);
    }

    private static void put(String canonical, int code) {
        put(canonical, canonical, code);
    }

    private static String norm(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase(Locale.US).replace("-", "_").replace(" ", "_");
    }

    public static int actionCode(String name) {
        if (name == null) return 0;
        String n = norm(name);
        Integer v = ACTIONS.get(n);
        if (v != null) return v;
        // ACTION_CLICK / ACTION_SET_TEXT 等系统常量名
        if (!n.startsWith("action_")) {
            Integer v2 = ACTIONS.get("action_" + n);
            if (v2 != null) return v2;
        }
        try {
            return Integer.parseInt(n);
        } catch (NumberFormatException ignored) {
            return Integer.MIN_VALUE;
        }
    }

    public static String actionName(int code) {
        return ACTION_NAMES.getOrDefault(code, "ACTION_" + code);
    }

    public static boolean isGlobalAction(String name) {
        return name != null && GLOBAL_ACTIONS.containsKey(norm(name));
    }

    public static int globalActionCode(String name) {
        Integer v = GLOBAL_ACTIONS.get(norm(name));
        return v == null ? -1 : v;
    }

    public static boolean isGestureAction(String name) {
        String n = norm(name);
        return "swipe".equals(n) || "gesture".equals(n) || "tap".equals(n)
                || "click_point".equals(n) || "tap_point".equals(n);
    }

    /** 执行动作；所有回调都保证在调用线程（主线程）返回。 */
    public static void perform(AccessibilityService service, AccessibilityNodeInfo node,
                               JSONObject request, Done done) {
        Object rawAction = request.opt("action");
        String actionName = rawAction == null ? "query" : String.valueOf(rawAction);

        if (isGlobalAction(actionName)) {
            int code = globalActionCode(actionName);
            boolean ok = service.performGlobalAction(code);
            done.onComplete(ok, "globalAction=" + code);
            return;
        }

        if (node == null) {
            done.onComplete(false, "node is null");
            return;
        }

        if (isGestureAction(actionName)) {
            performGesture(service, node, request, actionName, done);
            return;
        }

        int code = actionCode(actionName);
        if (code == Integer.MIN_VALUE) {
            done.onComplete(false, "unsupported action: " + actionName);
            return;
        }
        if (code == CUSTOM_INPUT_TEXT) {
            performTextInput(service, node, request, done);
            return;
        }
        if (code == 0) {
            done.onComplete(true, "query only");
            return;
        }
        Bundle args = buildArguments(request, code);
        boolean ok = node.performAction(code, args);
        done.onComplete(ok, "actionCode=" + code + (ok ? "" : " (performed=false)"));
    }

    /** 聚焦 → 清空 → 逐字符输入，兼容只响应单字符增量的输入控件（如同花顺交易面板）。 */
    private static void performTextInput(AccessibilityService service, AccessibilityNodeInfo node,
                                         JSONObject request, Done done) {
        String value = request.optString("value", request.optString("input", ""));
        try {
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        } catch (Exception ignored) {}
        ClipboardManager cm = (ClipboardManager) service.getSystemService(Context.CLIPBOARD_SERVICE);
        // 先清空已有内容，避免追加
        Bundle clear = new Bundle();
        clear.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "");
        boolean cleared = false;
        try {
            cleared = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clear);
        } catch (Exception ignored) {}
        if (value.isEmpty()) {
            done.onComplete(true, "input_text(cleared=" + cleared + ")");
            return;
        }
        boolean allOk = true;
        int appendCode = A11yCompat.ACTION_APPEND_TEXT;
        for (int i = 0; i < value.length(); i++) {
            String ch = String.valueOf(value.charAt(i));
            boolean step = false;
            try {
                Bundle b = new Bundle();
                b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, ch);
                if (appendCode > 0) step = node.performAction(appendCode, b);
                if (!step && cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("AutoUI", ch));
                    step = node.performAction(AccessibilityNodeInfo.ACTION_PASTE);
                }
            } catch (Exception ignored) {}
            allOk &= step;
            try { Thread.sleep(45); } catch (InterruptedException ignored) {}
        }
        done.onComplete(allOk, "input_text(chars=" + value.length()
                + ",cleared=" + cleared + ",perChar=" + allOk + ")");
    }

    private static Bundle buildArguments(JSONObject r, int code) {
        Bundle b = new Bundle();
        try {
            if (code == AccessibilityNodeInfo.ACTION_SET_TEXT
                    || code == A11yCompat.ACTION_APPEND_TEXT) {
                String value = r.optString("value", r.optString("input", ""));
                b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
            } else if (code == A11yCompat.ACTION_SET_PROGRESS) {
                b.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,
                        (float) r.optDouble("progress", 0.0));
            } else if (code == AccessibilityNodeInfo.ACTION_SET_SELECTION) {
                b.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, r.optInt("start", 0));
                b.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, r.optInt("end", 0));
            } else if (code == AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY
                    || code == AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY) {
                b.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT,
                        r.optInt("granularity", AccessibilityNodeInfo.MOVEMENT_GRANULARITY_CHARACTER));
                b.putBoolean(AccessibilityNodeInfo.ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN,
                        r.optBoolean("extendSelection", false));
            }
        } catch (Exception ignored) {}
        return b;
    }

    // ------------------------------------------------------------------
    // 手势（API 26+）
    // ------------------------------------------------------------------

    private static void performGesture(AccessibilityService service, AccessibilityNodeInfo node,
                                       JSONObject request, String action, Done done) {
        if (Build.VERSION.SDK_INT < 26) {
            done.onComplete(false, "gesture requires Android 8.0 (API 26)");
            return;
        }
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        JSONObject g = request.optJSONObject("gesture");
        if (g == null) g = request;
        boolean relative = g.optBoolean("relative", false);
        long duration = g.optLong("durationMs", "tap".equals(action) || "click_point".equals(action) ? 50 : 300);
        duration = Math.max(10, Math.min(5000, duration));

        float sx, sy, ex, ey;
        if ("tap".equals(action) || "click_point".equals(action) || "tap_point".equals(action)) {
            float[] p = resolvePoint(g, "x", "y", bounds, relative, bounds.centerX(), bounds.centerY());
            sx = ex = p[0];
            sy = ey = p[1];
        } else {
            Object from = optAny(g, "from", "start");
            Object to = optAny(g, "to", "end");
            if (from != null && to != null) {
                float[] p1 = resolveArray(from, bounds, relative);
                float[] p2 = resolveArray(to, bounds, relative);
                sx = p1[0]; sy = p1[1]; ex = p2[0]; ey = p2[1];
            } else {
                float cx = bounds.centerX(), cy = bounds.centerY();
                int distance = g.optInt("distance", 200);
                String dir = g.optString("direction", "up").toLowerCase(Locale.US);
                int dx = 0, dy = 0;
                switch (dir) {
                    case "down": dy = distance; break;
                    case "left": dx = -distance; break;
                    case "right": dx = distance; break;
                    default: dy = -distance; break;
                }
                sx = cx; sy = cy; ex = cx + dx; ey = cy + dy;
            }
        }

        Path path = new Path();
        path.moveTo(sx, sy);
        path.lineTo(ex, ey);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, duration);
        GestureDescription.Builder builder = new GestureDescription.Builder().addStroke(stroke);
        try {
            service.dispatchGesture(builder.build(), new AccessibilityService.GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    done.onComplete(true, "gesture (" + sx + "," + sy + ")->(" + ex + "," + ey + ")");
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    done.onComplete(false, "gesture cancelled");
                }
            }, new Handler(Looper.getMainLooper()));
        } catch (Exception e) {
            done.onComplete(false, "dispatchGesture failed: " + e.getMessage());
        }
    }

    private static float[] resolvePoint(JSONObject g, String xKey, String yKey, Rect bounds,
                                        boolean relative, float defX, float defY) {
        float x = g.has(xKey) ? (float) g.optDouble(xKey, defX) : defX;
        float y = g.has(yKey) ? (float) g.optDouble(yKey, defY) : defY;
        if (relative) {
            x += bounds.left;
            y += bounds.top;
        }
        return new float[]{x, y};
    }

    private static float[] resolveArray(Object v, Rect bounds, boolean relative) {
        float x = 0, y = 0;
        if (v instanceof JSONArray) {
            x = (float) ((JSONArray) v).optDouble(0, 0);
            y = (float) ((JSONArray) v).optDouble(1, 0);
        } else if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            x = (float) o.optDouble("x", 0);
            y = (float) o.optDouble("y", 0);
        } else if (v instanceof String) {
            String[] parts = ((String) v).split(",");
            if (parts.length >= 2) {
                x = Float.parseFloat(parts[0].trim());
                y = Float.parseFloat(parts[1].trim());
            }
        }
        if (relative) {
            x += bounds.left;
            y += bounds.top;
        }
        return new float[]{x, y};
    }

    private static Object optAny(JSONObject o, String... keys) {
        for (String k : keys) if (o.has(k) && !o.isNull(k)) return o.opt(k);
        return null;
    }
}
