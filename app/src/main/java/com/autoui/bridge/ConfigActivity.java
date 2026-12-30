package com.autoui.bridge;

import android.app.Activity;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Toast;

public class ConfigActivity extends Activity {

    private EditText etUrl, etWidth, etHeight, etTimeout, etPoll;
    private CheckBox cbAllWindows, cbEventPush;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_config);
        setTitle(R.string.config_title);

        etUrl = findViewById(R.id.et_url);
        etWidth = findViewById(R.id.et_width);
        etHeight = findViewById(R.id.et_height);
        etTimeout = findViewById(R.id.et_timeout);
        etPoll = findViewById(R.id.et_poll);
        cbAllWindows = findViewById(R.id.cb_all_windows);
        cbEventPush = findViewById(R.id.cb_event_push);

        loadFields();

        findViewById(R.id.btn_save).setOnClickListener(v -> save(true));
        findViewById(R.id.btn_reset).setOnClickListener(v -> {
            AppConfig.resetToDefault(this);
            loadFields();
            Toast.makeText(this, "已恢复默认配置", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btn_local).setOnClickListener(v -> {
            save(false);
            HeadlessWebViewService.reload(this, AppConfig.LOCAL_TEST_URL);
            Toast.makeText(this, "已加载内置测试页", Toast.LENGTH_SHORT).show();
            finish();
        });
    }

    private void loadFields() {
        etUrl.setText(AppConfig.getUrl(this));
        etWidth.setText(String.valueOf(AppConfig.getViewportWidthDp(this)));
        etHeight.setText(String.valueOf(AppConfig.getViewportHeightDp(this)));
        etTimeout.setText(String.valueOf(AppConfig.getTimeoutMs(this)));
        etPoll.setText(String.valueOf(AppConfig.getPollIntervalMs(this)));
        cbAllWindows.setChecked(AppConfig.isSearchAllWindows(this));
        cbEventPush.setChecked(AppConfig.isEventPushEnabled(this));
    }

    private void save(boolean reload) {
        String url = etUrl.getText().toString().trim();
        if (TextUtils.isEmpty(url)) {
            etUrl.setError("地址不能为空");
            return;
        }
        if (!(url.startsWith("http://") || url.startsWith("https://") || url.startsWith("file://"))) {
            etUrl.setError("请输入 http://、https:// 或 file:// 地址");
            return;
        }
        AppConfig.setUrl(this, url);
        AppConfig.setViewportWidthDp(this, parseInt(etWidth, 360));
        AppConfig.setViewportHeightDp(this, parseInt(etHeight, 640));
        AppConfig.setTimeoutMs(this, parseInt(etTimeout, 3000));
        AppConfig.setPollIntervalMs(this, parseInt(etPoll, 100));
        AppConfig.setSearchAllWindows(this, cbAllWindows.isChecked());
        AppConfig.setEventPushEnabled(this, cbEventPush.isChecked());

        if (reload) {
            HeadlessWebViewService.reload(this, url);
            HeadlessWebViewService.reattachIfRunning(this);
            Toast.makeText(this, "配置已保存，正在重新加载 " + url, Toast.LENGTH_SHORT).show();
        }
        finish();
    }

    private static int parseInt(EditText et, int def) {
        try {
            return Integer.parseInt(et.getText().toString().trim());
        } catch (Exception e) {
            return def;
        }
    }
}
