# AutoUI Bridge（Android）

一个「无界面 WebView + 无障碍服务」桥接 App：前台 Service 在屏幕外以模拟窗口尺寸加载 WebView，页面可通过 `js_bridge` 调用 Android 无障碍服务查找节点并执行点击、输入、滚动、手势等动作。

## 快速开始

1. 用 Android Studio 打开本目录（Gradle 9.1 / AGP 9.0 / Java 17，compileSdk 36，minSdk 24），编译 `app-debug.apk` 安装到手机：
   ```bash
   ./gradlew assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
2. 打开 App，在「无障碍设置」中开启 **AutoUI 无障碍桥接**，并在「悬浮窗权限」中授予悬浮窗权限（用于挂载屏幕外模拟窗口；未授予时退化为无窗口模式）。
3. 「配置」中可修改 WebView 地址（默认 `https://auto_ui.52etf.vip/ths_ptrade_client`）、模拟视口宽高（dp）、节点查找超时、轮询间隔、是否搜索所有窗口、是否向 JS 推送无障碍事件。也可通过 adb 直接指定地址：
   ```bash
   adb shell am start -n com.autoui.bridge/.MainActivity --es url http://192.168.71.81:8765/
   ```
4. 主页面实时显示：服务状态、无障碍状态、悬浮窗权限、当前地址、调用日志。

## 局域网测试页

```bash
cd test_web
./start_test_server.sh 8765
# 测试台：http://<本机局域网IP>:8765/
# 目标页：http://<本机局域网IP>:8765/target.html
```

- `index.html`：同花顺自动买入流程测试页 + 通用 `ui_auto_call` 调试器（含无障碍树导出与节点选择器填充）。
  - 流程：启动同花顺（`com.hexin.plat.android`）→ 点击底部「交易」Tab → 点击「买入」入口 → 输入代码 `588000` → 点击股票名打开选股弹窗并点选结果（触发同花顺初始化股票名/价格/可买数量）→ 输入数量 `100` → 复核代码/数量/价格/可买 → 点击「买 入」提交委托。
  - **默认开启「演练模式（不提交委托）」**：仅执行到填单并探测提交按钮，不会真实下单；取消勾选后才点击「买 入」。提交后如需交易密码/确认弹窗仍由用户本人确认。
  - 追加 `?autorun=1` 可在页面加载后自动执行演练流程。
- `target.html`：手机浏览器打开的可视目标页（含「买入」「确认买入」、输入框、可滚动列表），用于验证正则匹配与点击/输入动作。
- App「内置测试页」按钮可直接加载 `assets/local_test.html`。

## JS 接口

WebView 注入对象 `js_bridge`，并同时提供全局别名：

| 方法 | 说明 |
|---|---|
| `ui_auto_call(request, callback)` | 查找节点并执行动作；`callback` 可为 function 或全局函数名字符串，省略时返回 Promise |
| `js_bridge.ui_auto_call(jsonString, "callbackName")` | 原生方法直调（字符串为全局回调函数名） |
| `ui_auto_dump(options, callback)` | 导出当前无障碍树（支持 `maxDepth` / `maxNodes` / `package` / `allWindows`） |
| `ui_auto_launch_app(target, callback)` | 启动 App / Activity；`target` 可为包名字符串或 `{package, activity, intentAction, uri, extras, clearTop, singleTop}`；省略 callback 返回 Promise |
| `ui_auto_wait(ms, callback)` | native 侧定时等待（不受后台 WebView 的 JS timer 节流影响）；省略 callback 返回 Promise |
| `ui_auto_status()` | 返回服务与权限状态 JSON |
| `ui_auto_ping()` | 心跳 |
| `window.ui_auto_on_event` | 配置开启事件推送后，无障碍事件回调 |

也可通过 `ui_auto_call({ action: 'launch_app', package: 'com.hexin.plat.android' })` 启动应用。

示例：

```js
ui_auto_call({ text: '.*买入.*', class: 'com.android.TextView', action: 'click' },
  function (res) { console.log(res.ok, res.performed, res.node); });
```

### request 字段

所有匹配条件可选，多条件为 AND；字符串条件默认正则 `find` 匹配（可用 `exact`、`literal`、`ignoreCase` 调整）。`class` 支持 `com.android.TextView`、`android.widget.TextView`、`TextView` 等写法。

- 文本类：`text`、`contentDescription`/`desc`、`class`/`className`、`package`、`resourceId`/`id`、`hint`、`tooltip`、`stateDescription`、`errorText`、`roleDescription`（及各自 `Regex`/`Matches` 别名）
- 布尔状态：`clickable`、`longClickable`、`contextClickable`、`enabled`、`focusable`、`focused`、`accessibleFocused`、`selected`、`checkable`、`checked`、`visibleToUser`、`password`、`scrollable`、`editable`、`dismissable`、`multiLine`
- 数值/枚举：`windowId`、`windowType`、`taskId`、`drawingOrder`、`importantForAccessibility`、`liveRegion`、`inputType`、`maxTextLength`、`textSelectionStart/End`、`itemIndex`、`itemCount`、`columnIndex`、`columnCount`、`rowIndex`、`rowCount`、`childCount`、`textLength`、`width`/`height`、`minWidth`/`maxWidth`、`minHeight`/`maxHeight`
- 位置：`bounds`/`boundsInScreen`/`boundsInParent`（`[l,t,r,b]`、`[x,y]` 或 `{left,top,right,bottom}`）、`x`、`y`、`tolerance`
- 结构与能力：`actions`（动作名/码数组、`anyAction`）、`parent`、`child`、`descendant`、`not`/`exclude`（支持嵌套选择器）
- 控制：`selector`（嵌套对象，扁平写法时可省略）、`index`（第 N 个匹配）、`matchAll`、`timeoutMs`、`pollIntervalMs`、`allWindows`、`global`、`exact`、`ignoreCase`、`literal`
- 动作：`action`、`value`（set_text/append_text/input_text）、`start`/`end`（set_selection）、`progress`（set_progress）、`granularity`、`gesture`/`from`/`to`/`direction`/`distance`/`durationMs`/`relative`（swipe/tap）

支持动作：`query`/`none`、`click`、`long_click`、`set_text`/`append_text`、`input_text`/`type_text`/`paste_text`（清空后逐字符 APPEND_TEXT/剪贴板粘贴，用于需要逐字符输入回调的控件）、`focus`/`clear_focus`、`select`/`clear_selection`/`set_selection`、`cut`/`copy`/`paste`、`collapse`/`expand`、`scroll_forward`/`scroll_backward`/`scroll_up`/`scroll_down`/`scroll_left`/`scroll_right`、`show_context_menu`、`accessibility_focus`/`clear_accessibility_focus`、`next`/`previous`、`set_progress`、`dismiss`、`tap`/`click_point`/`swipe`（API 26+ 手势）、全局 `back`/`home`/`recents`/`notifications`/`quick_settings`/`power_dialog`/`lock_screen` 等，也可直接传数字 action code。

### 回调结果

```json
{
  "ok": true, "code": "OK", "action": "click", "performed": true,
  "detail": "actionCode=16", "matchedCount": 1, "selectedIndex": 0,
  "node": { "class": "android.widget.Button", "text": "买入", "boundsInScreen": [0,0,0,0], "actions": [] },
  "durationMs": 73, "timestamp": 1735489000000
}
```

失败时 `ok=false`，`code` 为 `ACCESSIBILITY_DISABLED`、`NODE_NOT_FOUND`、`INVALID_REGEX`、`INVALID_JSON`、`ACTION_UNSUPPORTED`、`EXCEPTION` 等。

## 实现说明

- `HeadlessWebViewService`：前台服务，通过 `WindowManager` 在屏幕外（`x = 屏幕宽 + 40`、`alpha = 0`、`FLAG_NOT_FOCUSABLE|FLAG_NOT_TOUCHABLE`）挂载按配置尺寸渲染的 WebView，不遮挡用户操作；未授予悬浮窗权限时退化为无窗口模式。
- `AutoUiAccessibilityService`：无障碍服务；节点属性读取统一走 `A11yCompat` 反射封装，兼容不同 OEM/API 的 framework 差异。
- `NodeMatcher` / `NodeActions`：选择器匹配、节点快照序列化、动作执行；查找支持超时轮询直到节点出现。
- `JsBridge`：`@JavascriptInterface` 名为 `js_bridge`，所有无障碍操作切到主线程执行，结果通过 `evaluateJavascript` 回传 JS 回调；`launchApp` 支持 `PackageManager` 启动 Intent 与显式组件。
- WebView 对同一 URL 去重加载，避免重复重建 JS 上下文冲掉进行中的回调；并通过 `setRendererPriorityPolicy` 保持后台渲染进程优先级。

仅用于自有设备与合规自动化测试场景。
