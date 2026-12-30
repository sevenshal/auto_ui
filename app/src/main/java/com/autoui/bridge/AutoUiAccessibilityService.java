package com.autoui.bridge;

import android.accessibilityservice.AccessibilityService;
import android.os.Build;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 系统无障碍服务：供 HeadlessWebViewService 中的 js_bridge 查找节点、执行动作。
 */
public class AutoUiAccessibilityService extends AccessibilityService {
    private static final String TAG = "AutoUI-A11y";
    private static volatile AutoUiAccessibilityService instance;

    private volatile String lastPackage = "";
    private volatile long lastEventTime = 0;
    private long lastBroadcastTime = 0;

    public static AutoUiAccessibilityService getInstance() {
        return instance;
    }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        StatusBus.post(this, StatusBus.TYPE_ACCESSIBILITY, "无障碍服务已连接");
        Log.i(TAG, "onServiceConnected");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        lastPackage = event.getPackageName() == null ? "" : event.getPackageName().toString();
        lastEventTime = System.currentTimeMillis();

        if (AppConfig.isEventPushEnabled(this)) {
            HeadlessWebViewService.pushAccessibilityEvent(this, event);
        }
        // 节流广播，避免主界面日志被事件洪泛
        long now = lastEventTime;
        if (now - lastBroadcastTime > 1500) {
            lastBroadcastTime = now;
            StatusBus.post(this, StatusBus.TYPE_EVENT,
                    "a11y event: " + event.getEventType() + " / " + lastPackage);
        }
    }

    @Override
    public void onInterrupt() {
        StatusBus.post(this, StatusBus.TYPE_ACCESSIBILITY, "无障碍服务被中断");
    }

    @Override
    public void onDestroy() {
        instance = null;
        StatusBus.post(this, StatusBus.TYPE_ACCESSIBILITY, "无障碍服务已断开");
        super.onDestroy();
    }

    public String getLastPackage() {
        return lastPackage;
    }

    public long getLastEventTime() {
        return lastEventTime;
    }

    /** 返回当前活动窗口的根；调用方负责 recycle。 */
    public AccessibilityNodeInfo activeRoot() {
        return getRootInActiveWindow();
    }

    /**
     * 返回所有可检索窗口的根节点列表；调用方负责 recycle 每个根节点。
     */
    public List<AccessibilityNodeInfo> allRoots() {
        List<AccessibilityNodeInfo> roots = new ArrayList<>();
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active != null) roots.add(active);
        if (Build.VERSION.SDK_INT >= 21 && getWindows() != null) {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w == null) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r == null) continue;
                boolean duplicate = false;
                for (AccessibilityNodeInfo existing : roots) {
                    if (existing.equals(r)) {
                        duplicate = true;
                        break;
                    }
                }
                if (duplicate) {
                    try { r.recycle(); } catch (Exception ignored) {}
                } else {
                    roots.add(r);
                }
            }
        }
        return roots;
    }

    /** 供 js_bridge 上报自身事件用（可选）。 */
    public static JSONObject eventJson(AccessibilityEvent event) {
        JSONObject o = new JSONObject();
        try {
            o.put("eventType", event.getEventType());
            o.put("eventTypeName", AccessibilityEvent.eventTypeToString(event.getEventType()));
            o.put("package", event.getPackageName());
            o.put("className", event.getClassName());
            o.put("text", event.getText());
            o.put("contentDescription", event.getContentDescription());
            o.put("sourceNodeId", A11yCompat.nodeSourceId(event));
            o.put("timestamp", System.currentTimeMillis());
        } catch (Exception ignored) {}
        return o;
    }
}
