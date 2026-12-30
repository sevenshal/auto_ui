package com.autoui.bridge;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityNodeInfo;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/**
 * 兼容不同 Android 版本与 OEM 裁剪的 framework：
 * 编译时 stub 有、但运行时 framework 缺失的方法/常量一律通过反射安全读取。
 */
public final class A11yCompat {
    public static final int ACTION_APPEND_TEXT = nodeInt("ACTION_APPEND_TEXT", 0x0100000A);
    public static final int ACTION_SCROLL_UP = nodeInt("ACTION_SCROLL_UP", 0x01000003);
    public static final int ACTION_SCROLL_DOWN = nodeInt("ACTION_SCROLL_DOWN", 0x01000004);
    public static final int ACTION_SCROLL_LEFT = nodeInt("ACTION_SCROLL_LEFT", 0x01000005);
    public static final int ACTION_SCROLL_RIGHT = nodeInt("ACTION_SCROLL_RIGHT", 0x01000006);
    public static final int ACTION_SHOW_CONTEXT_MENU = nodeInt("ACTION_SHOW_CONTEXT_MENU", 0x0100000B);
    public static final int ACTION_SET_PROGRESS = nodeInt("ACTION_SET_PROGRESS", 0x01000008);
    public static final int GLOBAL_ACTION_DOCK_SYSTEM_BARS = globalInt("GLOBAL_ACTION_DOCK_SYSTEM_BARS", 9);

    private static final Map<String, Method> METHODS = new HashMap<>();

    private A11yCompat() {}

    public static int nodeInt(String field, int fallback) {
        return constInt(AccessibilityNodeInfo.class, field, fallback);
    }

    public static int globalInt(String field, int fallback) {
        return constInt(AccessibilityService.class, field, fallback);
    }

    private static int constInt(Class<?> clazz, String field, int fallback) {
        try {
            return clazz.getField(field).getInt(null);
        } catch (Throwable e) {
            return fallback;
        }
    }

    /** 调用无参方法；方法不存在或抛异常时返回 fallback，绝不导致崩溃。 */
    public static Object call(Object target, String method, Object fallback) {
        if (target == null) return fallback;
        Method m = find(target.getClass(), method);
        if (m == null) return fallback;
        try {
            Object v = m.invoke(target);
            return v == null ? fallback : v;
        } catch (Throwable e) {
            return fallback;
        }
    }

    public static int callInt(Object target, String method, int fallback) {
        Object v = call(target, method, null);
        return v instanceof Number ? ((Number) v).intValue() : fallback;
    }

    public static boolean callBool(Object target, String method, boolean fallback) {
        Object v = call(target, method, null);
        return v instanceof Boolean ? (Boolean) v : fallback;
    }

    public static String callString(Object target, String method) {
        Object v = call(target, method, null);
        return v == null ? null : String.valueOf(v);
    }

    public static String nodeSourceId(Object nodeOrEvent) {
        Long v = (Long) call(nodeOrEvent, "getSourceNodeId", null);
        return v == null ? null : Long.toHexString(v);
    }

    /** 调用 getChild(int) 等带单个 int 参数的方法。 */
    public static Object callIntArg(Object target, String method, int arg) {
        if (target == null) return null;
        String key = target.getClass().getName() + "#" + method + "(int)";
        Method m;
        synchronized (METHODS) {
            if (METHODS.containsKey(key)) {
                m = METHODS.get(key);
            } else {
                m = null;
                try { m = target.getClass().getMethod(method, int.class); } catch (Throwable ignored) {}
                METHODS.put(key, m);
            }
        }
        if (m == null) return null;
        try { return m.invoke(target, arg); } catch (Throwable e) { return null; }
    }

    @SuppressWarnings("unchecked")
    public static <T> T childAt(AccessibilityNodeInfo node, int index) {
        return (T) callIntArg(node, "getChild", index);
    }

    private static Method find(Class<?> clazz, String name) {
        String key = clazz.getName() + "#" + name;
        synchronized (METHODS) {
            if (METHODS.containsKey(key)) return METHODS.get(key);
            Method m = null;
            try { m = clazz.getMethod(name); } catch (Throwable ignored) {}
            METHODS.put(key, m);
            return m;
        }
    }
}
