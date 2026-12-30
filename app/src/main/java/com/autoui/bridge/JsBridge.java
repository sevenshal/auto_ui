package com.autoui.bridge;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Locale;

/**
 * 暴露给 WebView 的 js_bridge 对象。
 *
 * JS 侧推荐调用：
 *   ui_auto_call(request, callback)   // callback 为 function / 回调名字符串，省略 callback 返回 Promise
 *   js_bridge.ui_auto_call(request, callback)
 *   ui_auto_dump(options, callback)
 *   ui_auto_status()
 *   ui_auto_ping()
 */
public final class JsBridge {
    private static final String TAG = "AutoUI-Bridge";

    private final WeakReference<HeadlessWebViewService> serviceRef;
    private final WeakReference<WebView> webViewRef;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    JsBridge(HeadlessWebViewService service, WebView webView) {
        this.serviceRef = new WeakReference<>(service);
        this.webViewRef = new WeakReference<>(webView);
    }

    // ------------------------------------------------------------------
    // 核心接口：ui_auto_call(request, callback)
    // ------------------------------------------------------------------

    @JavascriptInterface
    public void ui_auto_call(String requestJson, String callbackId) {
        _ui_auto_call(requestJson, callbackId);
    }

    /** JS shim 使用的内部入口，callbackId 为 shim 注册的回调编号。 */
    @JavascriptInterface
    public void _ui_auto_call(String requestJson, String callbackId) {
        Log.d(TAG, "ui_auto_call " + requestJson);
        final JSONObject request;
        try {
            request = new JSONObject(requestJson == null ? "{}" : requestJson);
        } catch (Exception e) {
            finish(callbackId, error("INVALID_JSON", "request 不是合法 JSON: " + e.getMessage(), null, 0));
            return;
        }
        mainHandler.post(() -> execute(request, callbackId));
    }

    /** 导出当前窗口的无障碍节点树，方便调试选择器。 */
    @JavascriptInterface
    public void ui_auto_dump(String optionsJson, String callbackId) {
        _ui_auto_dump(optionsJson, callbackId);
    }

    @JavascriptInterface
    public void _ui_auto_dump(String optionsJson, String callbackId) {
        final JSONObject options;
        try {
            options = new JSONObject(optionsJson == null ? "{}" : optionsJson);
        } catch (Exception e) {
            finish(callbackId, error("INVALID_JSON", "options 不是合法 JSON: " + e.getMessage(), null, 0));
            return;
        }
        mainHandler.post(() -> dump(options, callbackId));
    }

    @JavascriptInterface
    public String ui_auto_status() {
        HeadlessWebViewService svc = serviceRef.get();
        AutoUiAccessibilityService a11y = AutoUiAccessibilityService.getInstance();
        JSONObject o = new JSONObject();
        try {
            o.put("ok", true);
            o.put("serviceRunning", svc != null);
            o.put("accessibilityEnabled", a11y != null);
            o.put("overlayPermission", svc != null && AppConfig.canDrawOverlays(svc));
            o.put("currentUrl", svc != null ? AppConfig.getCurrentUrl(svc) : "");
            o.put("lastPackage", a11y != null ? a11y.getLastPackage() : "");
            o.put("timestamp", System.currentTimeMillis());
        } catch (Exception ignored) {}
        return o.toString();
    }

    @JavascriptInterface
    public String ui_auto_ping() {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", true);
            o.put("pong", true);
            o.put("timestamp", System.currentTimeMillis());
        } catch (Exception ignored) {}
        return o.toString();
    }

    /** 启动 App / Activity；target 可为包名字符串或 JSON 对象。 */
    @JavascriptInterface
    public void ui_auto_launch_app(String targetJson, String callbackId) {
        _ui_auto_launch_app(targetJson, callbackId);
    }

    @JavascriptInterface
    public void _ui_auto_launch_app(String targetJson, String callbackId) {
        final JSONObject req;
        try {
            if (targetJson != null && targetJson.trim().startsWith("{")) {
                req = new JSONObject(targetJson);
            } else {
                req = new JSONObject();
                req.put("package", targetJson == null ? "" : targetJson.trim());
            }
        } catch (Exception e) {
            finish(callbackId, error("INVALID_JSON", "launch_app 参数错误: " + e.getMessage(), null, 0));
            return;
        }
        HeadlessWebViewService svc = serviceRef.get();
        if (svc == null) {
            finish(callbackId, error("SERVICE_NOT_RUNNING", "HeadlessWebViewService 未运行", req, 0));
            return;
        }
        mainHandler.post(() -> launchApp(svc, req, System.currentTimeMillis(), callbackId));
    }

    /** native 侧定时等待，避免后台/无界面 WebView 的 JS timer 被节流。 */
    @JavascriptInterface
    public void ui_auto_wait(String msJson, String callbackId) {
        _ui_auto_wait(msJson, callbackId);
    }

    @JavascriptInterface
    public void _ui_auto_wait(String msJson, String callbackId) {
        long ms = 0;
        try {
            if (msJson != null && msJson.trim().startsWith("{")) {
                ms = new JSONObject(msJson).optLong("ms", 0);
            } else {
                ms = Long.parseLong(msJson == null ? "0" : msJson.trim());
            }
        } catch (Exception e) {
            finish(callbackId, error("INVALID_ARGS", "wait 参数错误: " + e.getMessage(), null, 0));
            return;
        }
        final long delayMs = Math.max(0, Math.min(60000, ms));
        mainHandler.postDelayed(() -> {
            JSONObject o = new JSONObject();
            try {
                o.put("ok", true);
                o.put("code", "OK");
                o.put("action", "wait");
                o.put("waitedMs", delayMs);
                o.put("timestamp", System.currentTimeMillis());
            } catch (Exception ignored) {}
            finish(callbackId, o);
        }, delayMs);
    }

    // ------------------------------------------------------------------
    // 主线程执行逻辑
    // ------------------------------------------------------------------

    private void execute(JSONObject request, String callbackId) {
        try {
            executeInner(request, callbackId);
        } catch (Throwable t) {
            Log.e(TAG, "execute failed", t);
            finish(callbackId, error("EXCEPTION", "执行异常: " + t, request, System.currentTimeMillis()));
        }
    }

    private void executeInner(JSONObject request, String callbackId) {
        final long start = System.currentTimeMillis();
        HeadlessWebViewService svc = serviceRef.get();
        Context ctx = svc;
        if (ctx == null) {
            finish(callbackId, error("SERVICE_NOT_RUNNING", "HeadlessWebViewService 未运行", request, start));
            return;
        }
        String action = request.optString("action", "query");
        String normAction = action.toLowerCase(Locale.US).replace('-', '_');
        if ("launch_app".equals(normAction) || "start_app".equals(normAction)
                || "start_activity".equals(normAction)) {
            launchApp(ctx, request, start, callbackId);
            return;
        }

        AutoUiAccessibilityService a11y = AutoUiAccessibilityService.getInstance();
        if (a11y == null) {
            finish(callbackId, error("ACCESSIBILITY_DISABLED",
                    "无障碍服务未启用，请在主界面点击「无障碍设置」开启", request, start));
            return;
        }

        boolean global = request.optBoolean("global", false)
                || NodeActions.isGlobalAction(action);

        if (global) {
            NodeActions.perform(a11y, null, request, (ok, detail) -> {
                JSONObject res = baseResult(request, "OK", action, start, ctx);
                try {
                    res.put("performed", ok);
                    res.put("detail", detail);
                    res.put("global", true);
                } catch (Exception ignored) {}
                finish(callbackId, res);
            });
            return;
        }

        JSONObject selector = request.optJSONObject("selector");
        if (selector == null) selector = request; // 扁平写法：{"text":".*买入.*","class":"...","action":"click"}
        boolean matchAll = request.optBoolean("matchAll", false);
        int nth = Math.max(0, request.optInt("index", 0));
        int maxMatches = matchAll ? 500 : Math.min(nth + 1, 50);
        int timeoutMs = request.optInt("timeoutMs", AppConfig.getTimeoutMs(ctx));
        int pollMs = request.optInt("pollIntervalMs", AppConfig.getPollIntervalMs(ctx));
        timeoutMs = Math.max(0, Math.min(60000, timeoutMs));
        pollMs = Math.max(20, Math.min(5000, pollMs));
        // 轮询时 start 会重置，必须使用首次调用设定的绝对 deadline
        long deadline = request.optLong("__deadline", 0L);
        if (deadline <= 0) {
            deadline = System.currentTimeMillis() + timeoutMs;
            try { request.put("__deadline", deadline); } catch (Exception ignored) {}
        }
        final long effectiveStart = deadline - timeoutMs;
        boolean allWindows = request.optBoolean("allWindows", AppConfig.isSearchAllWindows(ctx));

        List<AccessibilityNodeInfo> roots;
        try {
            roots = allWindows ? a11y.allRoots() : singleRoot(a11y.activeRoot());
        } catch (Exception e) {
            finish(callbackId, error("A11Y_EXCEPTION", "获取无障碍根节点失败: " + e.getMessage(), request, effectiveStart));
            return;
        }

        java.util.ArrayList<NodeMatcher.Match> matches = new java.util.ArrayList<>();
        try {
            for (AccessibilityNodeInfo root : roots) {
                try {
                    matches.addAll(NodeMatcher.find(root, selector, maxMatches));
                } catch (java.util.regex.PatternSyntaxException e) {
                    finish(callbackId, error("INVALID_REGEX", "正则表达式错误: " + e.getMessage(), request, effectiveStart));
                    return;
                }
                if (matches.size() >= maxMatches) break;
            }

            if (matches.isEmpty()) {
                recycle(roots);
                if (System.currentTimeMillis() < deadline) {
                    mainHandler.postDelayed(() -> execute(request, callbackId), pollMs);
                } else {
                    JSONObject err = error("NODE_NOT_FOUND", "未找到匹配节点", request, effectiveStart);
                    try {
                        err.put("package", a11y.getLastPackage());
                        err.put("rootCount", roots.size());
                        err.put("timeoutMs", timeoutMs);
                    } catch (Exception ignored) {}
                    finish(callbackId, err);
                }
                return;
            }

            // 执行动作（必须在 root recycle 之前）
            if (matchAll) {
                JSONArray details = new JSONArray();
                int performed = 0;
                for (NodeMatcher.Match m : matches) {
                    final int[] flag = {0};
                    NodeActions.perform(a11y, m.node, request, (ok, detail) -> {
                        flag[0] = ok ? 1 : 0;
                        try {
                            JSONObject d = new JSONObject();
                            d.put("performed", ok);
                            d.put("detail", detail);
                            d.put("node", m.info);
                            details.put(d);
                        } catch (Exception ignored) {}
                    });
                    performed += flag[0];
                }
                JSONObject res = baseResult(request, "OK", action, effectiveStart, ctx);
                try {
                    res.put("matchedCount", matches.size());
                    res.put("performedCount", performed);
                    res.put("results", details);
                } catch (Exception ignored) {}
                finish(callbackId, res);
            } else {
                NodeMatcher.Match chosen = matches.get(Math.min(nth, matches.size() - 1));
                NodeActions.perform(a11y, chosen.node, request, (ok, detail) -> {
                    JSONObject res = baseResult(request, "OK", action, effectiveStart, ctx);
                    try {
                        res.put("performed", ok);
                        res.put("detail", detail);
                        res.put("matchedCount", matches.size());
                        res.put("selectedIndex", Math.min(nth, matches.size() - 1));
                        res.put("node", chosen.info);
                        res.put("package", a11y.getLastPackage());
                    } catch (Exception ignored) {}
                    finish(callbackId, res);
                });
            }
        } finally {
            recycle(roots);
        }
    }

    private void dump(JSONObject options, String callbackId) {
        try {
            dumpInner(options, callbackId);
        } catch (Throwable t) {
            Log.e(TAG, "dump failed", t);
            finish(callbackId, error("EXCEPTION", "导出异常: " + t, options, System.currentTimeMillis()));
        }
    }

    private void dumpInner(JSONObject options, String callbackId) {
        long start = System.currentTimeMillis();
        AutoUiAccessibilityService a11y = AutoUiAccessibilityService.getInstance();
        if (a11y == null) {
            finish(callbackId, error("ACCESSIBILITY_DISABLED", "无障碍服务未启用", options, start));
            return;
        }
        boolean allWindows = options.optBoolean("allWindows", true);
        List<AccessibilityNodeInfo> roots = allWindows ? a11y.allRoots() : singleRoot(a11y.activeRoot());
        JSONArray all = new JSONArray();
        int total = 0;
        boolean truncated = false;
        try {
            for (AccessibilityNodeInfo root : roots) {
                JSONObject one = NodeMatcher.dump(root, options);
                total += one.optInt("total");
                truncated |= one.optBoolean("truncated");
                JSONArray arr = one.optJSONArray("nodes");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) all.put(arr.opt(i));
                }
            }
        } finally {
            recycle(roots);
        }
        JSONObject res = new JSONObject();
        try {
            res.put("ok", true);
            res.put("code", "OK");
            res.put("total", total);
            res.put("truncated", truncated);
            res.put("rootCount", roots.size());
            res.put("durationMs", System.currentTimeMillis() - start);
            res.put("timestamp", System.currentTimeMillis());
            res.put("nodes", all);
        } catch (Exception ignored) {}
        finish(callbackId, res);
    }

    private void launchApp(Context ctx, JSONObject req, long start, String callbackId) {
        String pkg = req.optString("package", req.optString("packageName", req.optString("pkg", "")));
        String activity = req.optString("activity", req.optString("className", ""));
        String intentAction = req.optString("intentAction", req.optString("actionName", ""));
        String uri = req.optString("uri", req.optString("data", ""));
        Intent intent = null;
        try {
            if (!activity.isEmpty()) {
                String componentPkg = pkg;
                String cls = activity;
                if (pkg.contains("/")) {
                    String[] parts = pkg.split("/", 2);
                    componentPkg = parts[0];
                    if (cls.isEmpty()) cls = parts[1];
                }
                if (cls.startsWith(".")) cls = componentPkg + cls;
                intent = new Intent().setComponent(new ComponentName(componentPkg, cls));
            } else if (!intentAction.isEmpty()) {
                intent = new Intent(intentAction);
                if (!uri.isEmpty()) intent.setData(Uri.parse(uri));
                if (!pkg.isEmpty()) intent.setPackage(pkg);
            } else if (!pkg.isEmpty()) {
                PackageManager pm = ctx.getPackageManager();
                intent = pm.getLaunchIntentForPackage(pkg);
                if (intent == null) intent = pm.getLeanbackLaunchIntentForPackage(pkg);
            }
            if (intent == null) {
                finish(callbackId, error("APP_NOT_FOUND",
                        "未找到可启动的应用: " + pkg, req, start));
                return;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (req.optBoolean("clearTop", false)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            }
            if (req.optBoolean("singleTop", false)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            }
            JSONObject extras = req.optJSONObject("extras");
            if (extras != null) {
                Bundle b = new Bundle();
                JSONArray names = extras.names();
                for (int idx = 0; names != null && idx < names.length(); idx++) {
                    String k = names.optString(idx);
                    Object v = extras.opt(k);
                    if (v instanceof Boolean) b.putBoolean(k, (Boolean) v);
                    else if (v instanceof Integer) b.putInt(k, (Integer) v);
                    else if (v instanceof Double) b.putDouble(k, (Double) v);
                    else if (v != null) b.putString(k, String.valueOf(v));
                }
                intent.putExtras(b);
            }
            ctx.startActivity(intent);
            JSONObject res = baseResult(req, "OK", "launch_app", start, ctx);
            res.put("launched", true);
            res.put("package", pkg);
            res.put("intentAction", intent.getAction());
            res.put("component", intent.getComponent() != null
                    ? intent.getComponent().flattenToString() : "");
            finish(callbackId, res);
        } catch (Exception e) {
            Log.e(TAG, "launchApp failed", e);
            finish(callbackId, error("LAUNCH_FAILED", "启动应用失败: " + e.getMessage(), req, start));
        }
    }

    /** 无障碍事件推送给 JS（在配置中开启）。 */
    void onAccessibilityEvent(AccessibilityEvent event) {
        WebView wv = webViewRef.get();
        if (wv == null) return;
        JSONObject json = AutoUiAccessibilityService.eventJson(event);
        final String script = "window.ui_auto_on_event && window.ui_auto_on_event(" + json.toString() + ");";
        mainHandler.post(() -> {
            try { wv.evaluateJavascript(script, null); } catch (Exception ignored) {}
        });
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private static List<AccessibilityNodeInfo> singleRoot(AccessibilityNodeInfo root) {
        java.util.ArrayList<AccessibilityNodeInfo> list = new java.util.ArrayList<>();
        if (root != null) list.add(root);
        return list;
    }

    private static void recycle(List<AccessibilityNodeInfo> roots) {
        for (AccessibilityNodeInfo r : roots) {
            try { r.recycle(); } catch (Exception ignored) {}
        }
    }

    private JSONObject baseResult(JSONObject request, String code, String action,
                                  long start, Context ctx) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", true);
            o.put("code", code);
            o.put("message", "OK");
            o.put("action", action);
            o.put("durationMs", System.currentTimeMillis() - start);
            o.put("timestamp", System.currentTimeMillis());
            o.put("bridgeVersion", "1.0.0");
        } catch (Exception ignored) {}
        return o;
    }

    private JSONObject error(String code, String message, JSONObject request, long start) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("code", code);
            o.put("message", message);
            o.put("durationMs", System.currentTimeMillis() - start);
            o.put("timestamp", System.currentTimeMillis());
            if (request != null) o.put("action", request.optString("action", "query"));
        } catch (Exception ignored) {}
        return o;
    }

    private void finish(String callbackId, JSONObject result) {
        HeadlessWebViewService svc = serviceRef.get();
        WebView wv = webViewRef.get();
        if (svc != null) {
            String summary = result.optBoolean("ok")
                    ? "OK " + result.optString("action", "")
                    : result.optString("code", "ERROR") + " " + result.optString("message", "");
            StatusBus.post(svc, StatusBus.TYPE_BRIDGE, summary, result);
        }
        if (wv == null || callbackId == null || callbackId.isEmpty()) return;
        String script = "window.__uiAutoInvoke(" + JSONObject.quote(callbackId) + ", " + result.toString() + ");";
        mainHandler.post(() -> {
            try {
                wv.evaluateJavascript(script, null);
            } catch (Exception e) {
                Log.w(TAG, "evaluateJavascript failed: " + e.getMessage());
            }
        });
    }
}
