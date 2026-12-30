package com.autoui.bridge;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 前台 Service：在「模拟真实窗口大小但不显示」的窗口中承载 WebView。
 *
 * 窗口通过 WindowManager 以 1x1 alpha / 屏幕外坐标挂载，WebSettings 和布局按配置的
 * 模拟视口尺寸（宽 x 高 dp）渲染，因此页面能获得真实窗口尺寸，却不会遮挡用户操作。
 * 若未授予 SYSTEM_ALERT_WINDOW，退化为不挂窗口模式（仍可执行 JS 与桥接调用）。
 */
public class HeadlessWebViewService extends Service {
    private static final String TAG = "AutoUI-Headless";
    private static final String CHANNEL_ID = "auto_ui_headless";
    private static final int NOTIFICATION_ID = 1001;
    public static final String EXTRA_URL = "url";

    private static volatile HeadlessWebViewService instance;

    private WebView webView;
    private String currentUrl;
    private FrameLayout container;
    private WindowManager windowManager;
    private WindowManager.LayoutParams windowParams;
    private JsBridge jsBridge;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public static boolean isRunning() {
        return instance != null;
    }

    public static void start(Context context) {
        start(context, null);
    }

    public static void start(Context context, String url) {
        Intent i = new Intent(context, HeadlessWebViewService.class);
        if (url != null && !url.isEmpty()) i.putExtra(EXTRA_URL, url);
        if (Build.VERSION.SDK_INT >= 26) {
            context.startForegroundService(i);
        } else {
            context.startService(i);
        }
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, HeadlessWebViewService.class));
    }

    public static void reload(Context context, String url) {
        if (instance != null) {
            instance.loadUrl(url);
        } else {
            start(context, url);
        }
    }

    public static void reattachIfRunning(Context context) {
        if (instance != null) instance.reattachWindow();
    }

    public static void pushAccessibilityEvent(Context context, AccessibilityEvent event) {
        HeadlessWebViewService svc = instance;
        if (svc != null && svc.jsBridge != null && AppConfig.isEventPushEnabled(context)) {
            svc.jsBridge.onAccessibilityEvent(event);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification());
        initWebView();
        attachInvisibleWindow();
        StatusBus.post(this, StatusBus.TYPE_SERVICE,
                container != null ? "无界面 WebView 服务已启动（模拟窗口已挂载）"
                        : "无界面 WebView 服务已启动（无窗口模式）");
        Log.i(TAG, "onCreate");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String url = intent != null ? intent.getStringExtra(EXTRA_URL) : null;
        if (url == null || url.isEmpty()) url = AppConfig.getUrl(this);
        loadUrl(url);
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "onDestroy");
        detachWindow();
        try {
            if (webView != null) {
                webView.removeJavascriptInterface("js_bridge");
                webView.destroy();
            }
        } catch (Exception ignored) {}
        webView = null;
        jsBridge = null;
        instance = null;
        StatusBus.post(this, StatusBus.TYPE_SERVICE, "无界面 WebView 服务已停止");
        super.onDestroy();
    }

    // ------------------------------------------------------------------
    // WebView 初始化与窗口挂载
    // ------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private void initWebView() {
        webView = new WebView(this);
        webView.setBackgroundColor(Color.TRANSPARENT);
        webView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (Build.VERSION.SDK_INT >= 26) {
            // 提升后台渲染进程优先级，避免无界面 WebView 的 JS 回调被系统挂起
            webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        }
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        if (Build.VERSION.SDK_INT >= 21) {
            s.setUserAgentString(s.getUserAgentString() + " AutoUiBridge/1.0");
        }
        WebView.setWebContentsDebuggingEnabled(true);

        jsBridge = new JsBridge(this, webView);
        webView.addJavascriptInterface(jsBridge, "js_bridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                AppConfig.setCurrentUrl(getApplicationContext(), url);
                injectBridgeScript();
                StatusBus.post(HeadlessWebViewService.this, StatusBus.TYPE_URL, "页面已加载: " + url);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    String msg = "页面加载失败(" + error.getErrorCode() + "): " + error.getDescription();
                    StatusBus.post(HeadlessWebViewService.this, StatusBus.TYPE_URL, msg);
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage cm) {
                String msg = "JS " + cm.messageLevel() + ": " + cm.message();
                Log.i("AutoUI-JS", msg);
                StatusBus.post(HeadlessWebViewService.this, StatusBus.TYPE_CONSOLE, msg);
                return true;
            }
        });
    }

    private void attachInvisibleWindow() {
        if (!AppConfig.canDrawOverlays(this)) {
            StatusBus.post(this, StatusBus.TYPE_SERVICE,
                    "提示：未授予悬浮窗权限，WebView 以无窗口模式运行（建议开启以获得完整渲染）");
            return;
        }
        try {
            windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            int w = (int) (AppConfig.getViewportWidthDp(this) * dm.density);
            int h = (int) (AppConfig.getViewportHeightDp(this) * dm.density);
            int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            windowParams = new WindowManager.LayoutParams(
                    w, h,
                    dm.widthPixels + 40, 0, // 放在屏幕外，绝不显示/拦截触摸
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
                    PixelFormat.TRANSLUCENT);
            windowParams.gravity = Gravity.TOP | Gravity.LEFT;
            windowParams.alpha = 0f;

            container = new FrameLayout(this);
            container.setAlpha(0f);
            container.addView(webView, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            windowManager.addView(container, windowParams);
        } catch (Exception e) {
            StatusBus.post(this, StatusBus.TYPE_SERVICE, "挂载模拟窗口失败: " + e.getMessage());
            container = null;
            Log.w(TAG, "attachInvisibleWindow failed", e);
        }
    }

    private void detachWindow() {
        if (container != null && windowManager != null) {
            try {
                windowManager.removeViewImmediate(container);
            } catch (Exception ignored) {}
        }
        container = null;
    }

    private void loadUrl(String url) {
        WebView wv = webView;
        if (wv == null || url == null || url.isEmpty()) return;
        // 去重：同一 URL 重复加载会重建 JS 上下文并冲掉进行中的回调
        if (url.equals(currentUrl)) return;
        currentUrl = url;
        mainHandler.post(() -> {
            if (!url.equals(currentUrl)) return;
            try {
                wv.loadUrl(url);
                StatusBus.post(this, StatusBus.TYPE_URL, "正在加载: " + url);
            } catch (Exception e) {
                StatusBus.post(this, StatusBus.TYPE_URL, "loadUrl 失败: " + e.getMessage());
            }
        });
    }

    /** 重新挂载窗口（配置修改视口尺寸后调用）。 */
    public void reattachWindow() {
        mainHandler.post(() -> {
            detachWindow();
            if (webView != null && container == null) {
                attachInvisibleWindow();
            }
        });
    }

    private void injectBridgeScript() {
        String script = readAsset("auto_bridge.js");
        if (script == null || webView == null) return;
        mainHandler.post(() -> {
            try {
                webView.evaluateJavascript(script, value -> {
                    StatusBus.post(this, StatusBus.TYPE_BRIDGE, "js_bridge 已注入");
                });
                if (AppConfig.isEventPushEnabled(this)) {
                    webView.evaluateJavascript("window.ui_auto_on_event = window.ui_auto_on_event || null;", null);
                }
            } catch (Exception e) {
                StatusBus.post(this, StatusBus.TYPE_BRIDGE, "注入 js_bridge 失败: " + e.getMessage());
            }
        });
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.e(TAG, "readAsset " + name, e);
            return null;
        }
    }

    // ------------------------------------------------------------------
    // 前台服务通知
    // ------------------------------------------------------------------

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                    getString(R.string.channel_name), NotificationManager.IMPORTANCE_MIN);
            ch.setDescription("无界面 WebView 后台运行");
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), flags);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return b.setSmallIcon(R.drawable.ic_stat_notify)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(getString(R.string.notification_text))
                .setContentIntent(pi)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setPriority(Notification.PRIORITY_MIN)
                .build();
    }
}
