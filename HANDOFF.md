# AutoUI Bridge 交接文档：ptrade 下单脚本迁移指南

> 面向接手本项目的 AI Agent。目标是把原有 **ptrade（PC 端同花顺量化交易 Python API）下单脚本**，迁移为运行在 **AutoUI Bridge 无界面 WebView** 里的一个 Web 页面（下称「auto_ui 页面」），通过 `js_bridge` 调用 Android 无障碍服务，驱动手机端同花顺 App 完成自动下单。

---

## 0. 一句话理解迁移的本质

| 维度 | 原 ptrade 脚本 | 迁移后的 auto_ui 页面 |
|---|---|---|
| 运行环境 | PC 端 ptrade Python 环境 | Android App 内的隐藏 WebView（JS 单页） |
| 下单入口 | `buy(security, amount, price)` 等 Python API | `ui_auto_call(request)` 驱动同花顺 App 界面 |
| 账户/交易通道 | ptrade 交易接口 | 手机同花顺 App 的交易页（人肉界面流程自动化） |
| 状态获取 | 接口返回值 / 委托查询 | 无障碍节点快照回读（`action:'query'` / `ui_auto_dump`） |
| 等待方式 | `time.sleep` / 轮询接口 | `ui_auto_wait(ms)`（native 定时）+ 节点条件轮询 |
| 部署方式 | 脚本文件 | 一个 HTML/JS 页面，部署到 HTTP(S) 后把 URL 配进 App |

**Android 端已经实现并真机跑通，不需要重写。** 迁移的核心工作是写这个 auto_ui 页面；只有在页面确实需要而 native 尚无能力时才扩展 Java 侧。

---

## 1. 项目现状与关键文件

```text
/Users/sevenshal/Dev/github/auto_ui/
├── app/src/main/java/com/autoui/bridge/
│   ├── HeadlessWebViewService.java    # 前台 Service：屏幕外模拟窗口 WebView + js_bridge 注入
│   ├── AutoUiAccessibilityService.java# 无障碍服务：事件监听、全部窗口根节点
│   ├── JsBridge.java                  # @JavascriptInterface = js_bridge，全部 API 入口
│   ├── NodeMatcher.java               # 节点选择器匹配、节点快照序列化、树导出
│   ├── NodeActions.java               # action 映射、手势、逐字符文本输入
│   ├── A11yCompat.java                # 反射兼容 OEM/API 差异
│   ├── AppConfig.java                 # 配置持久化（默认 URL、视口、超时、轮询等）
│   ├── MainActivity.java / ConfigActivity.java / StatusBus.java
├── app/src/main/assets/
│   ├── auto_bridge.js                 # JS shim：Promise/callback 封装、回调表
│   └── local_test.html                # App 内置测试页
├── test_web/
│   ├── index.html                     # ★ 同花顺自动买入完整参考实现 + 通用调试器
│   ├── target.html                    # 可视目标页（验证匹配规则）
│   └── start_test_server.sh           # 局域网静态服务脚本
└── README.md                          # 接口字段速查
```

- **默认 WebView URL**：`https://auto_ui.52etf.vip/ths_ptrade_client`（定义在 `AppConfig.DEFAULT_URL`），这正是当前待迁移/待替换的 ptrade 客户端页面地址。本机 `WebFetch` 无法直接访问该域名（可能需手机网络或内网环境），接手时请以真机 App 实际加载效果为准；新页面可部署到同一地址，或在 App「配置」页 / ADB 参数切换到新 URL。
- **已验证真机**：MED-AL00 / Android 10 / EMUI，同花顺包名 `com.hexin.plat.android`。
- **APK**：`app/build/outputs/apk/debug/app-debug.apk`，已安装到当前连接设备并开启无障碍服务。
- **局域网测试台**：`test_web/start_test_server.sh 8765` → `http://<本机局域网IP>:8765/`。

---

## 2. 运行机制（写页面必须理解的约束）

```text
auto_ui 页面 (JS)
   │  ui_auto_call / ui_auto_dump / ui_auto_launch_app / ui_auto_wait
   ▼
auto_bridge.js shim (注入在 onPageFinished，维护 callbacks 表)
   │  生成 callbackId，调用 nativeBridge._ui_auto_call(json, cbId)
   ▼
JsBridge (@JavascriptInterface = js_bridge)
   │  切到主线程执行；无障碍操作可能带 timeoutMs 轮询
   ▼
AutoUiAccessibilityService + NodeMatcher + NodeActions
   │  执行动作后 evaluateJavascript("window.__uiAutoInvoke(cbId, result)")
   ▼
JS 回调 / Promise resolve
```

**四条硬约束（违反会导致流程卡死或误操作）：**

1. **后台 WebView 的 JS `setTimeout` / `setInterval` 会被系统节流甚至冻结。** 一切等待必须用 `window.ui_auto_wait(ms)`（native Handler 定时），不要用 `new Promise(r => setTimeout(r, ms))`。
2. **Node 查找本身已内置超时轮询**（`timeoutMs` + `pollIntervalMs`，默认 3000ms / 100ms），所以「等某个控件出现」优先用 `ui_auto_call({..., timeoutMs: 10000})`，而不是「wait + query」。
3. **页面重载会冲掉 JS 回调表。** native 侧已对同一 URL 去重加载，页面侧也不要在流程执行中 `location.reload()` 或重复 `loadUrl`。
4. **所有回调走 `window.__uiAutoInvoke`**。页面不要覆盖 `window.__uiAutoInvoke`、`window.js_bridge`、`window.onUiAutoReady`；入口用 `window.onUiAutoReady = fn` 或检测 `window.__uiAutoBridgeReady === true`。

---

## 3. JS 接口契约（完整）

WebView 注入对象 `js_bridge`，shim 同时挂到 `window`：

| 方法 | 签名 | 说明 |
|---|---|---|
| `ui_auto_call` | `(request, callback?) → Promise\|cbId` | 核心：按选择器找节点并执行动作；省略 callback 返回 Promise（失败时 reject 结果对象） |
| `ui_auto_dump` | `(options, callback?) → Promise\|cbId` | 导出无障碍树；`options`: `maxDepth`(40)、`maxNodes`(400)、`package`、`allWindows`(true) |
| `ui_auto_launch_app` | `(target, callback?) → Promise\|cbId` | 启动 App；`target` 可为包名字符串或 `{package, activity, intentAction, uri, extras, clearTop, singleTop}` |
| `ui_auto_wait` | `(ms, callback?) → Promise\|cbId` | native 侧等待，范围 0~60000ms |
| `ui_auto_status` | `() → object` | `{ok, serviceRunning, accessibilityEnabled, overlayPermission, currentUrl, lastPackage, timestamp}` |
| `ui_auto_ping` | `() → object` | 心跳 |
| `window.ui_auto_on_event` | `(eventJson) => void` | 开启「事件推送」后接收无障碍事件 |
| `window.onUiAutoReady` | `() => void` | shim 注入完成后调用，页面应在此启动流程 |

`callback` 支持三种写法：function、全局函数名字符串、省略（Promise）。也可直接调原生 `js_bridge.ui_auto_call(jsonString, "globalCallbackName")`。

### 3.1 `request` 字段（多条件 AND，字符串默认正则 find）

- **文本类**：`text`、`contentDescription`/`desc`、`class`/`className`、`package`、`resourceId`/`id`、`hint`、`tooltip`、`stateDescription`、`errorText`、`roleDescription`（及 `XxxRegex`/`XxxMatches` 别名）
- **布尔状态**：`clickable`、`longClickable`、`contextClickable`、`enabled`、`focusable`、`focused`、`accessibleFocused`、`selected`、`checkable`、`checked`、`visibleToUser`、`password`、`scrollable`、`editable`、`dismissable`、`multiLine`
- **数值/枚举**：`windowId`、`windowType`、`taskId`、`drawingOrder`、`importantForAccessibility`、`liveRegion`、`inputType`、`maxTextLength`、`textSelectionStart/End`、`itemIndex`、`itemCount`、`columnIndex`、`columnCount`、`rowIndex`、`rowCount`、`childCount`、`textLength`、`width`/`height`、`minWidth`/`maxWidth`/`minHeight`/`maxHeight`
- **位置**：`bounds`/`boundsInScreen`/`boundsInParent`（`[l,t,r,b]` 或 `{left,top,right,bottom}`）、`x`/`y`、`tolerance`
- **结构**：`actions`（动作名/码数组、`anyAction`）、`parent`、`child`、`descendant`、`not`/`exclude`（可嵌套选择器）
- **控制**：`selector`（嵌套写法）、`index`（第 N 个匹配）、`matchAll`、`timeoutMs`、`pollIntervalMs`、`allWindows`、`global`、`exact`、`ignoreCase`、`literal`
- **动作参数**：`action`、`value`（`set_text`/`input_text`）、`start`/`end`、`progress`、`granularity`、`gesture`/`from`/`to`/`direction`/`distance`/`durationMs`/`relative`

`class` 兼容三种写法：`com.android.TextView`、`android.widget.TextView`、`TextView`。

### 3.2 常用 `action`

| 动作 | 用途 |
|---|---|
| `query` / `none` | 只查找并回读 `node`，不执行动作 |
| `click` | `ACTION_CLICK`，要求节点 `clickable=true` |
| `tap` / `click_point` | API 26+ 手势点击节点中心（**适合不可点击的 TextView，如同花顺底部 Tab**），支持 `x`/`y`/`relative` |
| `input_text` / `type_text` | **下单输入框首选**：聚焦 → 清空 → 逐字符 APPEND_TEXT（失败回退逐字符剪贴板粘贴），能触发 App 输入回调 |
| `set_text` / `append_text` | 直接 `ACTION_SET_TEXT` / `ACTION_APPEND_TEXT`（同花顺代码框不触发解析，勿单独依赖） |
| `swipe` | 手势滑动，配 `from`/`to` 或 `direction`/`distance`/`durationMs` |
| `back`、`home`、`recents` | 全局动作，无需匹配节点 |
| 数字 action code | 直接传系统码 |

### 3.3 返回结构

成功：
```json
{
  "ok": true, "code": "OK", "action": "click", "performed": true,
  "detail": "actionCode=16", "matchedCount": 1, "selectedIndex": 0,
  "node": { "class": "...", "text": "...", "resourceId": "...", "boundsInScreen": [0,0,0,0], "actions": [] },
  "package": "com.hexin.plat.android", "durationMs": 73, "timestamp": 1735489000000
}
```
失败时 `ok=false`，`code` 为 `ACCESSIBILITY_DISABLED`、`NODE_NOT_FOUND`、`INVALID_REGEX`、`INVALID_JSON`、`APP_NOT_FOUND`、`A11Y_EXCEPTION`、`EXCEPTION` 等。`matchAll:true` 时返回 `matchedCount`/`performedCount`/`results[]` 而不是单个 `node`。

---

## 4. auto_ui 页面应该怎么实现（核心）

### 4.1 页面形态与部署

- 一个**自包含单页 HTML**（可内嵌 CSS/JS，也可拆成同目录几个 `.js`），无需框架、无需构建工具；只要能被 WebView 通过 HTTP(S) 加载即可。
- App 加载方式三选一：
  1. 配置页把「WebView 地址」改成页面 URL；
  2. ADB 临时指定：`adb shell am start -n com.autoui.bridge/.MainActivity --es url http://192.168.71.81:8765/`；
  3. 部署回默认地址 `https://auto_ui.52etf.vip/ths_ptrade_client`（需服务端替换静态文件）。
- 页面通过 URL 参数控制运行模式，例如 `?autorun=1&code=588000&qty=100&dryRun=1`，也允许在页面上表单填写。`?autorun=1` 时 `onUiAutoReady` 后自动开跑。
- **页面必须能独立运行于普通浏览器做静态预览**：没有 `window.ui_auto_call` 时给出明确提示，不报错崩溃。

### 4.2 推荐代码结构

以 `test_web/index.html` 为样板（它已经是完整可运行的同花顺买入页），迁移时建议拆成/保留以下职责：

```text
config.js     参数解析（URL query / 表单 / 服务端配置），默认 dryRun=true
bridge.js     Promise 封装：apiCall(req,label)、wait(ms)、dump(opts)、abort 检查、统一日志
selectors.js  所有节点选择器集中定义（PKG、resourceId、text 正则）
flow.js       下单步骤状态机：步骤数组 + Promise 链 + 每步校验与回滚提示
ui.js         可选：步骤进度、实时日志、通用调试器、无障碍树导出与「填入选择器」
```

`bridge.js` 的最小可用封装（直接照抄即可）：

```js
function apiCall(req, label) {
  log('→ ' + label + ' ' + JSON.stringify(req));
  return window.ui_auto_call(req).then(function (res) {
    log('← ' + label + ' ' + (res.ok ? 'OK' : res.code) + ' performed=' + res.performed);
    return res;
  }, function (res) {
    throw new Error((res && res.code || 'ERROR') + ': ' + (res && res.message || '未知错误'));
  });
}
function wait(ms) { return window.ui_auto_wait(ms); }   // 禁止用 setTimeout
function checkAbort() { if (state.abort) throw new Error('用户已停止流程'); }
```

### 4.3 标准下单流程模板（同花顺实机已验证，平移即可）

以下是 auto_ui 页面应当实现的步骤骨架；每一步的 `request` 都是真机实测可用的写法。接手 Agent 应把它抽象成「启动 → 导航 → 选股 → 填单 → 复核 → 提交」的通用状态机，再把参数从原 ptrade 脚本映射进来。

```js
var PKG = 'com.hexin.plat.android';
var RID = 'com.hexin.plat.android:id/';

var SEL = {
  code:     { resourceId: RID + 'auto_stockcode', package: PKG, allWindows: true, timeoutMs: 8000 },
  name:     { resourceId: RID + 'stockname',      package: PKG, allWindows: true, timeoutMs: 3000 },
  qty:      { class: 'EditText', parent: { resourceId: RID + 'stockvolume' },
              package: PKG, allWindows: true, timeoutMs: 8000 },
  price:    { class: 'EditText', parent: { resourceId: RID + 'stockprice' },
              package: PKG, allWindows: true, timeoutMs: 8000 },
  couldBuy: { resourceId: RID + 'couldbuy',       package: PKG, allWindows: true, timeoutMs: 3000 },
  submit:   { text: '^买 入$', package: PKG, clickable: true, allWindows: true, timeoutMs: 8000 }
};
```

| 步骤 | 实现 | 关键校验 |
|---|---|---|
| 1 启动 App | `ui_auto_launch_app({package: PKG})` → `wait(1200)` | `res.launched === true` |
| 2 交易 Tab | `{text:'^交易$', package:PKG, action:'tap', timeoutMs:10000, allWindows:true}` → `wait(700)` | 命中 `boundsInScreen` |
| 3 买入入口 | `{text:'^买入$', package:PKG, action:'tap', timeoutMs:10000, allWindows:true}` → `wait(800)`；随后 `query SEL.code`，若未出现则点二级 `{text:'^买入$', clickable:true, action:'click'}` | 能查到 `@auto_stockcode` |
| 4 输入代码 | `Object.assign({}, SEL.code, {action:'input_text', value:code})` → `wait(500)` → `query` 回读 | `node.text === code` |
| 5 **选股初始化** | `Object.assign({}, SEL.name, {action:'tap'})` → `wait(400)` → `{class:'TextView', text:'^'+escapeRegExp(code)+'$', package:PKG, action:'tap', timeoutMs:10000, allWindows:true}` → `wait(900)` → `query SEL.name` | `@stockname` 不再是「股票名称」/「股票代码/简拼」；同步初始化价格/可买数量 |
| 6 输入数量 | `Object.assign({}, SEL.qty, {action:'input_text', value:qty})` → `wait(500)` → `query` 回读 | `node.text === qty` |
| 7 可选价格 | `Object.assign({}, SEL.price, {action:'input_text', value:price})`（留空则保持默认价） | 回读一致 |
| 8 **提交前复核** | 依次 `query` 代码 / 数量 / 股票名 / 价格 / `@couldbuy` | 代码、数量必须严格等于入参；股票名/价格/可买数量非空且合理 |
| 9 提交委托 | 演练模式：仅 `query SEL.submit`，**不点击**；真实模式：`Object.assign({}, SEL.submit, {action:'click'})` | `performed === true` |

文本输入通用函数（含回退与回读校验，直接从 `test_web/index.html` 复用）：

```js
function setTextAndVerify(sel, value, label) {
  var req = Object.assign({}, sel, { action:'input_text', value:value, timeoutMs:8000 });
  return apiCall(req, label + ' input_text').then(function (res) {
    if (res.performed) return res;
    return apiCall(Object.assign({}, sel, { action:'click', timeoutMs:3000 }), label + ' 聚焦')
      .catch(function () {})
      .then(function () { return wait(250); })
      .then(function () { return apiCall(req, label + ' input_text 重试'); });
  }).then(function (res) {
    if (!res.performed) throw new Error(label + ' 输入未执行');
    return wait(500).then(function () {
      return apiCall(Object.assign({}, sel, { action:'query', timeoutMs:3000 }), label + ' 回读');
    });
  }).then(function (check) {
    var actual = check.node && check.node.text != null ? String(check.node.text) : '';
    if (actual !== value) throw new Error(label + ' 回读不一致：期望 ' + value + '，实际 ' + actual);
    return actual;
  });
}
```

### 4.4 原 ptrade 脚本 → auto_ui 页面的映射规则

接手 Agent 拿到原 ptrade 脚本后，按此表逐项翻译：

| ptrade 中的概念 | auto_ui 页面实现 |
|---|---|
| 初始化/连接交易账户（`get_trade()`） | `ui_auto_status()` 检查服务与无障碍；`ui_auto_launch_app()` 启动同花顺；如需登录，按界面节点补充登录步骤 |
| `buy(security, amount, price, ...)` | 第 3~9 步状态机：导航到买入页 → 选股初始化 → 填数量/价格 → 复核 → 点提交 |
| `sell(...)` / 撤单 / 查询委托 | 同样模式：先用 `ui_auto_dump` 导出对应交易页节点，建立 `SEL` 表，再复用同一套 `setTextAndVerify` / `apiCall` |
| `security` 代码格式（如 `588000.SS`） | 传入同花顺代码框前做格式化（去掉 `.SS`/`.SZ` 后缀，提交前用 `@stockname` 校验标的是否正确） |
| 价格类型（限价/市价） | 先 dump 交易页定位对应单选/下拉控件，加入显式选择和校验；不要假设默认价 |
| 委托状态轮询 | `ui_auto_call({..., action:'query', timeoutMs: ...})` 轮询，或开启事件推送后用 `window.ui_auto_on_event` 触发；等待仍用 `ui_auto_wait` |
| 脚本的 `try/except`、重试 | Promise 链 + `state.abort` + 每个失败步骤记录 `err` 并终止后续；**不要在提交步骤做自动重试**（可能重复下单） |
| 定时/批量任务 | 页面自身不要依赖 JS 定时器做长时调度；由外部（服务端网页、URL 参数触发、或 native 事件）驱动单次任务，等待用 `ui_auto_wait` |
| 脚本参数/配置文件 | 页面参数区（URL query 或表单），并保留 `dryRun` 开关 |

### 4.5 选择器编写规范（先 dump，再写代码）

**不要凭空猜节点。** 标准调试流程：

1. 手机打开目标页，页面调用 `ui_auto_dump({maxNodes:400, maxDepth:40, package:PKG})` 导出树；
2. 从 `node` 里挑最稳定的标识，优先级：`resource-id` > `text` 精确正则 > `content-desc` > `parent`/`child` 组合 > `bounds` 坐标 > `class`；
3. 用 `{...sel, action:'query'}` 验证命中唯一节点（`matchedCount`），再用 `tap` 或 `click` 验证动作；
4. 把验证过的选择器收进 `selectors.js`，每个步骤都要有回读校验。

常见写法：

```js
// 精确文本（^ $ 锚定，避免「买入」误命中「买入价」）
{ text: '^买入$', package: PKG, clickable: true, action: 'click' }
// 不可点击的 TextView 用手势点中心
{ text: '^交易$', package: PKG, action: 'tap' }
// 子控件没有 id，用父容器定位
{ class: 'EditText', parent: { resourceId: RID + 'stockvolume' }, action: 'input_text', value: '100' }
// 同文本多个节点时用 index 或 matchAll
{ text: '.*买入.*', index: 1, action: 'click' }
// 正则特殊字符必须转义
{ text: '^' + code.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '$' }
```

### 4.6 安全与幂等（必须遵守）

- **默认演练模式 `dryRun=true`**：页面打开默认只走到「填单 + 复核 + 探测提交按钮」，不点击最终提交按钮。只有显式关闭演练开关才允许 `click` 提交。
- **提交前强制复核**：代码、数量、价格、股票名、可买数量五项回读校验通过后才允许进入提交步骤。
- **提交步骤禁止自动重试**：`performed=false` 不代表委托未成交，必须停下发人工确认提示。
- **交易密码/二次确认弹窗不自动处理**，由用户本人确认；页面应提示「请在手机确认委托/密码」。
- **日志脱敏**：账户、密码、委托金额等敏感信息不要写入远端日志；`console.log` 会经 logcat 的 `AutoUI-JS` 标签输出。

---

## 5. 真机实测要点与已知坑（务必阅读，避免重复踩坑）

1. **同花顺代码框不响应无障碍文本注入的解析**：`ACTION_SET_TEXT` / `ACTION_APPEND_TEXT` / `ACTION_PASTE` 都不能触发股票名称、价格、可买数量的解析；只有真实 `KeyEvent` 能触发，而普通 App 没有 `INJECT_EVENTS` 权限。**解决方案**：走原生选股弹窗——先在代码框填代码，再 `tap @stockname` 打开弹窗，点选 `TextView(^588000$)` 结果项，由同花顺自己初始化股票信息。
2. **解析是异步的且会重置数量框**：必须先完成「代码 → 选股初始化 → 校验 `@stockname`」，再填数量；反过来会被清空。
3. **底部「交易」Tab 是不可点击的 TextView**：`click` 会返回 `performed=false`，要用 `action:'tap'` 手势点其中心。
4. **数量框/价格框 EditText 没有 resource-id**：外层容器分别是 `@stockvolume`、`@stockprice`，用 `parent` 选择器精确定位。
5. **后台 WebView 的 JS timer 被节流**：所有 sleep 换 `ui_auto_wait`。
6. **重复加载同一 URL 会冲掉进行中的 JS 回调表**：native 已去重，页面侧不要 reload；若回调丢失，检查 logcat 是否出现多次 `js_bridge 已注入`。
7. **OEM framework 差异**：华为 EMUI 缺失部分 `AccessibilityNodeInfo` 方法，native 侧已统一走 `A11yCompat` 反射；页面侧无需关心，但遇到 `EXCEPTION` 先看 logcat `AutoUI-Bridge`。
8. **UI 自动化不是 ptrade API**：没有「委托回报」结构化回调，所有状态靠节点回读；页面要对控件文案变化做容错（如「买 入」中间可能有空格）。

---

## 6. 调试与验收命令速查

```bash
ADB=~/Library/Android/sdk/platform-tools/adb

# 1. 编译安装
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
ANDROID_HOME="$HOME/Library/Android/sdk" ./gradlew assembleDebug --offline
$ADB push app/build/outputs/apk/debug/app-debug.apk /data/local/tmp/autoui.apk
$ADB shell pm install -r /data/local/tmp/autoui.apk

# 2. 开启无障碍并加载指定页面
$ADB shell settings put secure enabled_accessibility_services \
  "com.autoui.bridge/com.autoui.bridge.AutoUiAccessibilityService"
$ADB shell settings put secure accessibility_enabled 1
$ADB shell am start -n com.autoui.bridge/.MainActivity \
  --es url "http://192.168.71.81:8765/?autorun=1"

# 3. 观察流程（JS console 经 onConsoleMessage 转发到 logcat）
$ADB logcat -c
$ADB logcat -d -v time | grep "AutoUI-JS" | tail -40
$ADB logcat -d -v time | grep -E "AutoUI-Bridge|AutoUI-Status.*bridge:" | tail -30

# 4. 独立核对手机当前界面（uiautomator dump，不依赖 js_bridge）
$ADB shell uiautomator dump /sdcard/ui.xml
$ADB pull /sdcard/ui.xml /tmp/ui.xml

# 5. 查看当前前台窗口
$ADB shell dumpsys window | grep -m2 "mCurrentFocus"
```

logcat 标签说明：`AutoUI-JS` = 页面 `console.log`；`AutoUI-Bridge` = `ui_auto_call` 原始请求与异常；`AutoUI-Status` = 服务/桥接摘要。

---

## 7. 给接手 Agent 的执行清单与验收标准

1. **拿到原 ptrade 下单脚本**，逐行列出：标的/数量/价格/方向/价格类型/账户与交易时段判断/委托查询与撤单逻辑/异常规则。
2. **建立节点选择器表**：在真机打开同花顺对应交易页，用 `ui_auto_dump` 导出并逐项 `query` 验证；把残留的 OCR/固定坐标逻辑尽量替换为 `resourceId` + `text` + `parent` 选择器。
3. **实现 auto_ui 页面**：以 `test_web/index.html` 为样板复制改造，保留演练模式、步骤状态机、实时日志、提交前复核与通用调试器；参数映射自 ptrade 脚本。
4. **部署并切换 URL**：`test_web/start_test_server.sh` 起本地服务快速迭代；确认无误后部署到目标地址（`https://auto_ui.52etf.vip/ths_ptrade_client` 或 App 配置页指定地址）。
5. **演练验收**：`?autorun=1&dryRun=1` 跑通全链路，日志中出现「演练完成：未提交委托」，且最终 UI 的代码/数量/股票名/价格与入参一致。
6. **真实验收（需用户授权）**：关闭演练模式，使用小额/可撤单委托验证提交与委托查询；密码与二次确认弹窗由用户手动完成。
7. **如需新增 native 能力**：在 `JsBridge` 增加 `@JavascriptInterface` 方法 + `auto_bridge.js` 暴露同名 Promise 包装 + 更新 `README.md`；不要破坏现有 `ui_auto_call` 契约。

**完成标准**：auto_ui 页面能在 AutoUI Bridge 中独立加载，接受与 ptrade 脚本等价的下单参数，完成「启动 App → 交易页 → 买入 → 代码/选股 → 数量/价格 → 复核 → 提交」全流程，且默认演练模式不会触发真实委托。
