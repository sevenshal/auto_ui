package com.autoui.bridge;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 无障碍节点选择器与节点快照序列化。
 *
 * request 中每个匹配条件都是可选的，多个条件之间为 AND 关系；
 * 字符串条件默认按正则表达式（find）匹配，可用 exact/literal/ignoreCase 调整。
 * 所有 AccessibilityNodeInfo 属性均通过 A11yCompat 安全读取，避免 OEM 裁剪 framework 导致崩溃。
 */
public final class NodeMatcher {

    public static final class Match {
        public final AccessibilityNodeInfo node;
        public final JSONObject info;
        public final int index;
        public final int depth;

        Match(AccessibilityNodeInfo node, JSONObject info, int index, int depth) {
            this.node = node;
            this.info = info;
            this.index = index;
            this.depth = depth;
        }
    }

    private NodeMatcher() {}

    // 安全读取器
    private static String s(Object node, String method) {
        return A11yCompat.callString(node, method);
    }
    private static int i(Object node, String method, int def) {
        return A11yCompat.callInt(node, method, def);
    }
    private static boolean b(Object node, String method, boolean def) {
        return A11yCompat.callBool(node, method, def);
    }

    // ------------------------------------------------------------------
    // 查找
    // ------------------------------------------------------------------

    public static List<Match> find(AccessibilityNodeInfo root, JSONObject selector, int maxMatches)
            throws PatternSyntaxException {
        List<Match> out = new ArrayList<>();
        if (root == null || maxMatches <= 0) return out;
        final int[] counter = {0};
        dfs(root, selector, 0, 40, maxMatches, counter, out);
        return out;
    }

    private static void dfs(AccessibilityNodeInfo node, JSONObject selector, int depth,
                            int maxDepth, int maxMatches, int[] counter, List<Match> out)
            throws PatternSyntaxException {
        if (node == null || depth > maxDepth || out.size() >= maxMatches) return;
        int idx = counter[0]++;
        if (matches(node, selector)) {
            out.add(new Match(node, snapshot(node, idx, depth), idx, depth));
            if (out.size() >= maxMatches) return;
        }
        int n = i(node, "getChildCount", 0);
        for (int k = 0; k < n && out.size() < maxMatches; k++) {
            // 不主动 recycle 子节点：返回的 Match.node 需要在本次调用结束前保持有效。
            dfs(A11yCompat.childAt(node, k),
                    selector, depth + 1, maxDepth, maxMatches, counter, out);
        }
    }

    /** 导出整棵无障碍树（用于调试选择器）。 */
    public static JSONObject dump(AccessibilityNodeInfo root, JSONObject options) {
        JSONArray nodes = new JSONArray();
        if (options == null) options = new JSONObject();
        int maxDepth = options.optInt("maxDepth", 40);
        int maxNodes = options.optInt("maxNodes", 400);
        JSONObject pkgFilter = optSelector(options, "package", "packageName", "package_name", "pkg");
        final int[] count = {0};
        final boolean[] truncated = {false};
        dumpDfs(root, options, 0, maxDepth, maxNodes, count, truncated, pkgFilter, nodes);
        JSONObject res = new JSONObject();
        try {
            res.put("total", count[0]);
            res.put("truncated", truncated[0]);
            res.put("nodes", nodes);
        } catch (Exception ignored) {}
        return res;
    }

    private static void dumpDfs(AccessibilityNodeInfo node, JSONObject options, int depth,
                                int maxDepth, int maxNodes, int[] count, boolean[] truncated,
                                JSONObject pkgFilter, JSONArray out) {
        if (node == null || depth > maxDepth || count[0] >= maxNodes) {
            if (count[0] >= maxNodes) truncated[0] = true;
            return;
        }
        if (pkgFilter != null) {
            try {
                if (!matchesText(pkgFilter, "package", s(node, "getPackageName"))) return;
            } catch (PatternSyntaxException ignored) {}
        }
        out.put(snapshot(node, count[0], depth));
        count[0]++;
        if (count[0] >= maxNodes) {
            truncated[0] = true;
            return;
        }
        int n = i(node, "getChildCount", 0);
        for (int k = 0; k < n; k++) {
            dumpDfs(A11yCompat.childAt(node, k),
                    options, depth + 1, maxDepth, maxNodes, count, truncated, pkgFilter, out);
        }
    }

    // ------------------------------------------------------------------
    // 条件匹配
    // ------------------------------------------------------------------

    public static boolean matches(AccessibilityNodeInfo node, JSONObject sel) throws PatternSyntaxException {
        if (node == null || sel == null || sel.length() == 0) return true;
        boolean exact = sel.optBoolean("exact", false);

        // 1. 文本类正则条件
        if (!matchesText(sel, "text", s(node, "getText"))) return false;
        if (!matchesText(sel, "contentDescription", s(node, "getContentDescription"))) return false;
        if (!matchesClass(sel, s(node, "getClassName"), exact)) return false;
        if (!matchesText(sel, "package", s(node, "getPackageName"))) return false;
        if (!matchesText(sel, "resourceId", s(node, "getViewIdResourceName"))) return false;
        if (!matchesText(sel, "hint", s(node, "getHintText"))) return false;
        if (!matchesText(sel, "tooltip", s(node, "getTooltipText"))) return false;
        if (!matchesText(sel, "stateDescription", s(node, "getStateDescription"))) return false;
        if (!matchesText(sel, "errorText", errorText(node))) return false;
        if (!matchesText(sel, "roleDescription", s(node, "getRoleDescription"))) return false;

        // 2. 布尔状态条件
        if (!matchesBool(sel, node, "clickable")) return false;
        if (!matchesBool(sel, node, "longClickable", "long_clickable")) return false;
        if (!matchesBool(sel, node, "contextClickable", "context_clickable")) return false;
        if (!matchesBool(sel, node, "enabled")) return false;
        if (!matchesBool(sel, node, "focusable")) return false;
        if (!matchesBool(sel, node, "focused")) return false;
        if (!matchesBool(sel, node, "accessibleFocused", "accessibility_focused", "a11yFocused")) return false;
        if (!matchesBool(sel, node, "selected")) return false;
        if (!matchesBool(sel, node, "checkable")) return false;
        if (!matchesBool(sel, node, "checked")) return false;
        if (!matchesBool(sel, node, "visibleToUser", "visible", "visible_to_user")) return false;
        if (!matchesBool(sel, node, "password")) return false;
        if (!matchesBool(sel, node, "scrollable")) return false;
        if (!matchesBool(sel, node, "editable")) return false;
        if (!matchesBool(sel, node, "dismissable")) return false;
        if (!matchesBool(sel, node, "multiLine", "multi_line")) return false;

        // 3. 整数/枚举条件
        if (!matchesInt(sel, "windowId", "window_id", i(node, "getWindowId", -1))) return false;
        if (!matchesInt(sel, "windowType", "window_type", i(node, "getWindowType", -1))) return false;
        if (!matchesInt(sel, "taskId", "task_id", i(node, "getTaskId", -1))) return false;
        if (!matchesInt(sel, "drawingOrder", "drawing_order", i(node, "getDrawingOrder", -1))) return false;
        if (!matchesInt(sel, "importantForAccessibility", "important", importantForA11y(node))) return false;
        if (!matchesInt(sel, "liveRegion", "live_region", i(node, "getLiveRegion", -1))) return false;
        if (!matchesInt(sel, "inputType", "input_type", i(node, "getInputType", -1))) return false;
        if (!matchesInt(sel, "maxTextLength", "max_text_length", i(node, "getMaxTextLength", -1))) return false;
        if (!matchesInt(sel, "textSelectionStart", "text_selection_start", i(node, "getTextSelectionStart", -1))) return false;
        if (!matchesInt(sel, "textSelectionEnd", "text_selection_end", i(node, "getTextSelectionEnd", -1))) return false;
        if (!matchesInt(sel, "itemIndex", "item_index", i(node, "getItemIndex", -1))) return false;
        if (!matchesInt(sel, "itemCount", "item_count", i(node, "getItemCount", -1))) return false;
        if (!matchesInt(sel, "columnIndex", "column_index", i(node, "getColumnIndex", -1))) return false;
        if (!matchesInt(sel, "columnCount", "column_count", i(node, "getColumnCount", -1))) return false;
        if (!matchesInt(sel, "rowIndex", "row_index", i(node, "getRowIndex", -1))) return false;
        if (!matchesInt(sel, "rowCount", "row_count", i(node, "getRowCount", -1))) return false;
        if (!matchesInt(sel, "childCount", "child_count", i(node, "getChildCount", -1))) return false;
        if (!matchesInt(sel, "textLength", "text_length", safeText(s(node, "getText")).length())) return false;

        Rect screen = rect(node, "getBoundsInScreen");
        Rect parentBounds = rect(node, "getBoundsInParent");
        if (!matchesSize(sel, screen)) return false;

        // 4. 位置/矩形条件
        Object bounds = opt(sel, "bounds", "boundsInScreen", "bounds_in_screen", "rect");
        if (bounds != null && !matchesRect(bounds, screen, sel)) return false;
        Object pb = opt(sel, "boundsInParent", "bounds_in_parent");
        if (pb != null && !matchesRect(pb, parentBounds, sel)) return false;
        Object px = opt(sel, "x", "centerX", "center_x");
        Object py = opt(sel, "y", "centerY", "center_y");
        if (px != null || py != null) {
            int tol = sel.optInt("tolerance", 0);
            if (px != null) {
                int x = asInt(px);
                if (x < screen.left - tol || x > screen.right + tol) return false;
            }
            if (py != null) {
                int y = asInt(py);
                if (y < screen.top - tol || y > screen.bottom + tol) return false;
            }
        }

        // 5. 支持的操作
        Object actions = opt(sel, "actions", "supportedActions", "supported_actions");
        if (actions != null && !matchesActions(actions, node, sel.optBoolean("anyAction", false))) return false;

        // 6. 父子/后代条件
        Object parentSel = opt(sel, "parent");
        if (parentSel != null) {
            AccessibilityNodeInfo parent = (AccessibilityNodeInfo) A11yCompat.call(node, "getParent", null);
            if (parent == null || !matchesRelative(parentSel, parent)) return false;
        }
        Object childSel = opt(sel, "child", "children");
        if (childSel != null && !matchesDescendant(childSel, node, true, 0)) return false;
        Object descSel = opt(sel, "descendant", "descendants", "hasDescendant");
        if (descSel != null && !matchesDescendant(descSel, node, false, 0)) return false;

        // 7. 排除条件
        Object notSel = opt(sel, "not", "exclude");
        if (notSel instanceof JSONObject && matches(node, (JSONObject) notSel)) return false;
        return true;
    }

    private static boolean matchesBool(JSONObject sel, AccessibilityNodeInfo node, String... keys) {
        Object v = opt(sel, keys);
        if (v == null) return true;
        String method = "is" + Character.toUpperCase(keys[0].charAt(0)) + keys[0].substring(1);
        return asBool(v) == b(node, method, false);
    }

    private static boolean matchesRelative(Object spec, AccessibilityNodeInfo node)
            throws PatternSyntaxException {
        if (spec instanceof JSONObject) return matches(node, (JSONObject) spec);
        if (spec instanceof String) return matchesClassSimple((String) spec, s(node, "getClassName"));
        return false;
    }

    private static boolean matchesDescendant(Object spec, AccessibilityNodeInfo parent,
                                             boolean directOnly, int depth) throws PatternSyntaxException {
        if (depth > 25) return false;
        int n = i(parent, "getChildCount", 0);
        for (int k = 0; k < n; k++) {
            AccessibilityNodeInfo child = A11yCompat.childAt(parent, k);
            if (child == null) continue;
            if (matchesRelative(spec, child)) return true;
            if (!directOnly && matchesDescendant(spec, child, false, depth + 1)) return true;
        }
        return false;
    }

    private static boolean matchesSize(JSONObject sel, Rect r) {
        return matchesInt(sel, "width", "exactWidth", r.width())
                && matchesRange(sel, "minWidth", "maxWidth", r.width())
                && matchesInt(sel, "height", "exactHeight", r.height())
                && matchesRange(sel, "minHeight", "maxHeight", r.height());
    }

    private static boolean matchesInt(JSONObject sel, String key, String alias, int actual) {
        Object v = opt(sel, key, alias);
        return v == null || asInt(v) == actual;
    }

    private static boolean matchesRange(JSONObject sel, String minKey, String maxKey, int actual) {
        Object mn = sel.opt(minKey);
        Object mx = sel.opt(maxKey);
        if (mn != null && actual < asInt(mn)) return false;
        if (mx != null && actual > asInt(mx)) return false;
        return true;
    }

    private static boolean matchesRect(Object spec, Rect rect, JSONObject sel) {
        int tol = sel.optInt("tolerance", 0);
        if (spec instanceof JSONObject) {
            JSONObject o = (JSONObject) spec;
            if (o.has("left") && Math.abs(o.optInt("left") - rect.left) > tol) return false;
            if (o.has("top") && Math.abs(o.optInt("top") - rect.top) > tol) return false;
            if (o.has("right") && Math.abs(o.optInt("right") - rect.right) > tol) return false;
            if (o.has("bottom") && Math.abs(o.optInt("bottom") - rect.bottom) > tol) return false;
            if (o.has("width") && Math.abs(o.optInt("width") - rect.width()) > tol) return false;
            if (o.has("height") && Math.abs(o.optInt("height") - rect.height()) > tol) return false;
            return true;
        }
        if (spec instanceof JSONArray) {
            JSONArray a = (JSONArray) spec;
            if (a.length() == 4) {
                return Math.abs(a.optInt(0) - rect.left) <= tol
                        && Math.abs(a.optInt(1) - rect.top) <= tol
                        && Math.abs(a.optInt(2) - rect.right) <= tol
                        && Math.abs(a.optInt(3) - rect.bottom) <= tol;
            }
            if (a.length() == 2) {
                int x = a.optInt(0), y = a.optInt(1);
                return x >= rect.left - tol && x <= rect.right + tol
                        && y >= rect.top - tol && y <= rect.bottom + tol;
            }
        }
        return false;
    }

    private static boolean matchesActions(Object spec, AccessibilityNodeInfo node, boolean any) {
        Object raw = A11yCompat.call(node, "getActions", null);
        int available = raw instanceof Number ? ((Number) raw).intValue() : 0;
        Object list = A11yCompat.call(node, "getActionList", null);
        if (list instanceof List) {
            for (Object a : (List<?>) list) {
                Integer aid = (Integer) A11yCompat.call(a, "getId", null);
                if (aid != null) available |= aid;
            }
        }
        if (spec instanceof Number) return (available & ((Number) spec).intValue()) != 0;
        if (spec instanceof String) return (available & NodeActions.actionCode((String) spec)) != 0;
        if (spec instanceof JSONArray) {
            JSONArray arr = (JSONArray) spec;
            if (arr.length() == 0) return true;
            for (int k = 0; k < arr.length(); k++) {
                Object item = arr.opt(k);
                int code = item instanceof Number ? ((Number) item).intValue()
                        : NodeActions.actionCode(String.valueOf(item));
                boolean has = (available & code) != 0;
                if (any && has) return true;
                if (!any && !has) return false;
            }
            return !any;
        }
        return false;
    }

    // ------------------------------------------------------------------
    // 文本/类正则匹配
    // ------------------------------------------------------------------

    private static boolean matchesText(JSONObject sel, String canonicalKey, CharSequence value) {
        String[] aliases;
        switch (canonicalKey) {
            case "contentDescription":
                aliases = new String[]{"contentDescription", "content_description",
                        "content_desc", "contentDesc", "desc", "description"};
                break;
            case "package":
                aliases = new String[]{"package", "packageName", "package_name", "pkg"};
                break;
            case "resourceId":
                aliases = new String[]{"resourceId", "resource_id", "viewId", "view_id", "id", "rid"};
                break;
            case "hint":
                aliases = new String[]{"hint", "hintText", "hint_text"};
                break;
            case "tooltip":
                aliases = new String[]{"tooltip", "tooltipText", "tooltip_text"};
                break;
            case "stateDescription":
                aliases = new String[]{"stateDescription", "state_description", "state"};
                break;
            case "errorText":
                aliases = new String[]{"errorText", "error_text", "error"};
                break;
            case "roleDescription":
                aliases = new String[]{"roleDescription", "role_description", "role"};
                break;
            default:
                aliases = new String[]{canonicalKey, snake(canonicalKey)};
        }
        List<String> keys = new ArrayList<>(Arrays.asList(aliases));
        for (String a : aliases) {
            keys.add(a + "Regex");
            keys.add(a + "_regex");
            keys.add(a + "Matches");
            keys.add(a + "_matches");
        }
        Object spec = opt(sel, keys.toArray(new String[0]));
        if (spec == null) return true;
        if (!(spec instanceof String)) return asString(spec).equals(safeText(value));
        return regexMatch((String) spec, safeText(value), sel);
    }

    private static boolean matchesClass(JSONObject sel, CharSequence classNameCs, boolean exact) {
        Object spec = opt(sel, "class", "className", "class_name", "type");
        if (spec == null) return true;
        String className = safeText(classNameCs);
        if (className == null) return false;
        String simple = className.substring(className.lastIndexOf('.') + 1);
        List<String> candidates = new ArrayList<>(Arrays.asList(
                className, simple,
                "com.android." + simple,
                "android.widget." + simple,
                "android.view." + simple
        ));
        if (!(spec instanceof String)) return asString(spec).equals(className);
        String pattern = (String) spec;
        if (exact) {
            for (String c : candidates) if (asString(pattern).equals(c)) return true;
            return false;
        }
        for (String c : candidates) if (regexMatch(pattern, c, sel)) return true;
        return false;
    }

    private static boolean matchesClassSimple(String pattern, CharSequence classNameCs) {
        String className = safeText(classNameCs);
        if (className == null) return false;
        String simple = className.substring(className.lastIndexOf('.') + 1);
        return regexMatch(pattern, className, new JSONObject())
                || regexMatch(pattern, simple, new JSONObject())
                || regexMatch(pattern, "com.android." + simple, new JSONObject());
    }

    private static boolean regexMatch(String pattern, String value, JSONObject sel) {
        if (value == null) return false;
        int flags = sel.optBoolean("ignoreCase", false)
                ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0;
        String p = sel.optBoolean("literal", false) ? Pattern.quote(pattern) : pattern;
        Pattern compiled = Pattern.compile(p, flags);
        return sel.optBoolean("exact", false)
                ? compiled.matcher(value).matches()
                : compiled.matcher(value).find();
    }

    // ------------------------------------------------------------------
    // 节点快照：尽量覆盖 AccessibilityNodeInfo 可获取的全部属性
    // ------------------------------------------------------------------

    public static JSONObject snapshot(AccessibilityNodeInfo n, int index, int depth) {
        JSONObject o = new JSONObject();
        try {
            Rect sr = rect(n, "getBoundsInScreen");
            Rect pr = rect(n, "getBoundsInParent");
            o.put("index", index);
            o.put("depth", depth);
            o.put("class", s(n, "getClassName"));
            o.put("package", s(n, "getPackageName"));
            o.put("resourceId", s(n, "getViewIdResourceName"));
            o.put("text", s(n, "getText"));
            o.put("contentDescription", s(n, "getContentDescription"));
            o.put("hintText", s(n, "getHintText"));
            o.put("tooltipText", s(n, "getTooltipText"));
            o.put("stateDescription", s(n, "getStateDescription"));
            o.put("errorText", errorText(n));
            o.put("roleDescription", s(n, "getRoleDescription"));
            o.put("windowId", i(n, "getWindowId", -1));
            o.put("windowType", i(n, "getWindowType", -1));
            o.put("taskId", i(n, "getTaskId", -1));
            o.put("sourceNodeId", A11yCompat.nodeSourceId(n));
            o.put("drawingOrder", i(n, "getDrawingOrder", -1));
            o.put("boundsInScreen", rectToJson(sr));
            o.put("boundsInParent", rectToJson(pr));
            o.put("width", sr.width());
            o.put("height", sr.height());
            o.put("centerX", sr.centerX());
            o.put("centerY", sr.centerY());
            o.put("clickable", b(n, "isClickable", false));
            o.put("longClickable", b(n, "isLongClickable", false));
            o.put("contextClickable", b(n, "isContextClickable", false));
            o.put("enabled", b(n, "isEnabled", false));
            o.put("focusable", b(n, "isFocusable", false));
            o.put("focused", b(n, "isFocused", false));
            o.put("accessibilityFocused", b(n, "isAccessibilityFocused", false));
            o.put("selected", b(n, "isSelected", false));
            o.put("checkable", b(n, "isCheckable", false));
            o.put("checked", b(n, "isChecked", false));
            o.put("visibleToUser", b(n, "isVisibleToUser", false));
            o.put("password", b(n, "isPassword", false));
            o.put("scrollable", b(n, "isScrollable", false));
            o.put("editable", b(n, "isEditable", false));
            o.put("dismissable", b(n, "isDismissable", false));
            o.put("multiLine", b(n, "isMultiLine", false));
            o.put("importantForAccessibility", importantForA11y(n));
            o.put("liveRegion", i(n, "getLiveRegion", -1));
            o.put("inputType", i(n, "getInputType", -1));
            o.put("maxTextLength", i(n, "getMaxTextLength", -1));
            o.put("textSelectionStart", i(n, "getTextSelectionStart", -1));
            o.put("textSelectionEnd", i(n, "getTextSelectionEnd", -1));
            o.put("itemIndex", i(n, "getItemIndex", -1));
            o.put("itemCount", i(n, "getItemCount", -1));
            o.put("columnIndex", i(n, "getColumnIndex", -1));
            o.put("columnCount", i(n, "getColumnCount", -1));
            o.put("rowIndex", i(n, "getRowIndex", -1));
            o.put("rowCount", i(n, "getRowCount", -1));
            o.put("childCount", i(n, "getChildCount", 0));
            JSONArray actions = new JSONArray();
            Object list = A11yCompat.call(n, "getActionList", null);
            if (list instanceof List) {
                for (Object a : (List<?>) list) {
                    JSONObject aj = new JSONObject();
                    Integer aid = (Integer) A11yCompat.call(a, "getId", null);
                    aj.put("id", aid == null ? -1 : aid.intValue());
                    aj.put("name", aid == null ? "" : NodeActions.actionName(aid));
                    aj.put("label", s(a, "getLabel"));
                    actions.put(aj);
                }
            }
            o.put("actions", actions);
            AccessibilityNodeInfo parent = (AccessibilityNodeInfo) A11yCompat.call(n, "getParent", null);
            if (parent != null) {
                o.put("parentClass", s(parent, "getClassName"));
                o.put("parentResourceId", s(parent, "getViewIdResourceName"));
            }
        } catch (Throwable ignored) {}
        return o;
    }

    private static Rect rect(AccessibilityNodeInfo n, String method) {
        Rect r = new Rect();
        try {
            java.lang.reflect.Method m = n.getClass().getMethod(method, Rect.class);
            m.invoke(n, r);
        } catch (Throwable ignored) {}
        return r;
    }

    private static String errorText(AccessibilityNodeInfo node) {
        String s1 = s(node, "getErrorText");
        return s1 != null ? s1 : s(node, "getError");
    }

    private static int importantForA11y(AccessibilityNodeInfo node) {
        int v = i(node, "getImportantForAccessibility", -1);
        if (v >= 0) return v;
        return b(node, "isImportantForAccessibility", false) ? 1 : 0;
    }

    private static JSONArray rectToJson(Rect r) {
        return new JSONArray(Arrays.asList(r.left, r.top, r.right, r.bottom));
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private static Object opt(JSONObject o, String... keys) {
        if (o == null) return null;
        for (String k : keys) {
            if (k != null && o.has(k) && !o.isNull(k)) return o.opt(k);
        }
        return null;
    }

    private static JSONObject optSelector(JSONObject o, String... keys) {
        Object v = opt(o, keys);
        return v instanceof JSONObject ? (JSONObject) v : null;
    }

    private static String snake(String camel) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < camel.length(); k++) {
            char c = camel.charAt(k);
            if (Character.isUpperCase(c)) sb.append('_').append(Character.toLowerCase(c));
            else sb.append(c);
        }
        return sb.toString();
    }

    private static String safeText(CharSequence cs) {
        return cs == null ? "" : cs.toString();
    }

    private static String asString(Object v) {
        return v instanceof String ? (String) v : String.valueOf(v);
    }

    private static boolean asBool(Object v) {
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        return Boolean.parseBoolean(asString(v));
    }

    private static int asInt(Object v) {
        if (v instanceof Number) return ((Number) v).intValue();
        try { return Integer.parseInt(asString(v).trim()); } catch (Exception e) { return Integer.MIN_VALUE; }
    }
}
