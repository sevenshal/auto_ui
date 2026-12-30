package com.autoui.bridge;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import org.json.JSONObject;

/**
 * 服务 -> 主界面 的状态/日志广播（仅发往本包名，避免泄露）。
 */
public final class StatusBus {
    public static final String ACTION = "com.autoui.bridge.STATUS";
    public static final String EXTRA_TYPE = "type";
    public static final String EXTRA_MESSAGE = "message";
    public static final String EXTRA_JSON = "json";

    public static final String TYPE_SERVICE = "service";
    public static final String TYPE_ACCESSIBILITY = "accessibility";
    public static final String TYPE_URL = "url";
    public static final String TYPE_BRIDGE = "bridge";
    public static final String TYPE_CONSOLE = "console";
    public static final String TYPE_EVENT = "event";

    private StatusBus() {}

    public static void post(Context c, String type, String message) {
        post(c, type, message, null);
    }

    public static void post(Context c, String type, String message, JSONObject data) {
        try {
            Log.d("AutoUI-Status", type + ": " + message);
            Intent i = new Intent(ACTION).setPackage(c.getPackageName());
            i.putExtra(EXTRA_TYPE, type);
            i.putExtra(EXTRA_MESSAGE, message == null ? "" : message);
            if (data != null) i.putExtra(EXTRA_JSON, data.toString());
            c.sendBroadcast(i);
        } catch (Exception e) {
            Log.w("AutoUI", "StatusBus.post failed", e);
        }
    }
}
