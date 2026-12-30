package com.autoui.bridge;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.method.ScrollingMovementMethod;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_POST_NOTIFICATIONS = 2001;
    private static final String ACTION_STATUS = StatusBus.ACTION;

    private TextView tvService, tvA11y, tvOverlay, tvUrl, tvLog;
    private Button btnToggleService;
    private final StringBuilder logBuffer = new StringBuilder();
    private boolean userStopped = false;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String type = intent.getStringExtra(StatusBus.EXTRA_TYPE);
            String message = intent.getStringExtra(StatusBus.EXTRA_MESSAGE);
            String json = intent.getStringExtra(StatusBus.EXTRA_JSON);
            appendLog("[" + type + "] " + message + (json != null ? " " + compact(json) : ""));
            updateStatus();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        tvService = findViewById(R.id.tv_service);
        tvA11y = findViewById(R.id.tv_a11y);
        tvOverlay = findViewById(R.id.tv_overlay);
        tvUrl = findViewById(R.id.tv_url);
        tvLog = findViewById(R.id.tv_log);
        tvLog.setMovementMethod(new ScrollingMovementMethod());
        btnToggleService = findViewById(R.id.btn_toggle_service);

        findViewById(R.id.btn_toggle_service).setOnClickListener(v -> {
            if (HeadlessWebViewService.isRunning()) {
                userStopped = true;
                HeadlessWebViewService.stop(this);
                appendLog("[ui] 已请求停止服务");
            } else {
                userStopped = false;
                HeadlessWebViewService.start(this, AppConfig.getUrl(this));
                appendLog("[ui] 已请求启动服务");
            }
            updateStatus();
        });

        findViewById(R.id.btn_config).setOnClickListener(v ->
                startActivity(new Intent(this, ConfigActivity.class)));

        findViewById(R.id.btn_a11y).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Exception e) {
                Toast.makeText(this, "无法打开无障碍设置: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });

        findViewById(R.id.btn_overlay).setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 23) {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            }
        });

        findViewById(R.id.btn_reload).setOnClickListener(v -> {
            userStopped = false;
            HeadlessWebViewService.reload(this, AppConfig.getUrl(this));
        });

        findViewById(R.id.btn_local).setOnClickListener(v -> {
            userStopped = false;
            HeadlessWebViewService.reload(this, AppConfig.LOCAL_TEST_URL);
        });

        findViewById(R.id.btn_clear_log).setOnClickListener(v -> {
            logBuffer.setLength(0);
            tvLog.setText("");
        });

        handleIntent(getIntent());
        requestNotificationPermissionIfNeeded();
        appendLog("[ui] 主界面已启动");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent != null && intent.hasExtra("url")) {
            String url = intent.getStringExtra("url");
            if (url != null && !url.isEmpty()) {
                String old = AppConfig.getUrl(this);
                AppConfig.setUrl(this, url);
                if (!url.equals(old) || !HeadlessWebViewService.isRunning()) {
                    userStopped = false;
                    HeadlessWebViewService.reload(this, url);
                }
                appendLog("[ui] 通过 Intent 设置地址: " + url);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        registerReceiver(receiver, new IntentFilter(ACTION_STATUS));
        if (!userStopped && !HeadlessWebViewService.isRunning()) {
            HeadlessWebViewService.start(this);
        }
        updateStatus();
    }

    @Override
    protected void onPause() {
        unregisterReceiver(receiver);
        super.onPause();
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_POST_NOTIFICATIONS);
        }
    }

    private void updateStatus() {
        boolean running = HeadlessWebViewService.isRunning();
        boolean a11y = AppConfig.isAccessibilityEnabled(this);
        boolean overlay = AppConfig.canDrawOverlays(this);

        setStatus(tvService, running ? "运行中" : "未运行", running);
        setStatus(tvA11y, a11y ? "已开启" : "未开启（需手动授权）", a11y);
        setStatus(tvOverlay, overlay ? "已授予" : "未授予（建议授权）", overlay);
        tvUrl.setText(AppConfig.getCurrentUrl(this));
        btnToggleService.setText(running ? "停止服务" : "启动服务");
    }

    private void setStatus(TextView tv, String text, boolean ok) {
        tv.setText(text);
        tv.setTextColor(getResources().getColor(ok ? R.color.ok : R.color.err, null));
    }

    private void appendLog(String line) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        logBuffer.append(ts).append(" ").append(line).append('\n');
        if (logBuffer.length() > 12000) {
            logBuffer.delete(0, logBuffer.length() - 12000);
        }
        tvLog.setText(logBuffer.toString());
        int scrolling = tvLog.getBottom() - tvLog.getHeight() + tvLog.getPaddingBottom();
        if (scrolling > 0) tvLog.scrollTo(0, scrolling);
    }

    private static String compact(String json) {
        try {
            JSONObject o = new JSONObject(json);
            StringBuilder sb = new StringBuilder();
            sb.append("{ok=").append(o.optBoolean("ok"));
            if (o.has("code")) sb.append(", code=").append(o.optString("code"));
            if (o.has("action")) sb.append(", action=").append(o.optString("action"));
            if (o.has("matchedCount")) sb.append(", matched=").append(o.optInt("matchedCount"));
            if (o.has("performed")) sb.append(", performed=").append(o.optBoolean("performed"));
            if (o.has("message") && !"OK".equals(o.optString("message")))
                sb.append(", msg=").append(o.optString("message"));
            sb.append('}');
            return sb.toString();
        } catch (Exception e) {
            return json.length() > 160 ? json.substring(0, 160) + "..." : json;
        }
    }
}
