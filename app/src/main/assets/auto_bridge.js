/* AutoUI Bridge JS shim - 由 HeadlessWebViewService 在 onPageFinished 时注入 */
(function () {
  var nativeBridge = window.js_bridge;
  if (!nativeBridge) return;

  var callbacks = {};
  var seq = 1;

  // Native 完成回调后统一从此处分发
  window.__uiAutoInvoke = function (id, result) {
    var entry = callbacks[id];
    if (!entry) {
      // 兼容直接调用 Java 原生方法：js_bridge.ui_auto_call(json, "callbackFnName")
      if (id) {
        var fn = null;
        try { fn = (new Function('return (' + id + ')'))(); } catch (e) {}
        if (typeof fn === 'function') {
          try { fn(result); } catch (e) { console.error('[ui_auto_call]', e); }
        }
      }
      return;
    }
    delete callbacks[id];
    if (entry.kind === 'function' && typeof entry.fn === 'function') {
      try { entry.fn(result); } catch (e) { console.error('[ui_auto_call]', e); }
    } else if (entry.kind === 'name') {
      var cb = null;
      try { cb = (new Function('return (' + entry.name + ')'))(); } catch (e) {}
      if (typeof cb === 'function') {
        try { cb(result); } catch (e) { console.error('[ui_auto_call]', e); }
      }
    }
  };

  function invokeCall(request, callback) {
    var reqStr = typeof request === 'string' ? request : JSON.stringify(request || {});
    var cbId = null;
    if (typeof callback === 'function') {
      cbId = 'cb_' + (seq++);
      callbacks[cbId] = { kind: 'function', fn: callback };
    } else if (typeof callback === 'string' && callback.length > 0) {
      cbId = 'cb_' + (seq++);
      callbacks[cbId] = { kind: 'name', name: callback };
    }
    nativeBridge._ui_auto_call(reqStr, cbId || '');
    return cbId;
  }

  function invokeDump(options, callback) {
    var optStr = typeof options === 'string' ? options : JSON.stringify(options || {});
    var cbId = 'cb_' + (seq++);
    callbacks[cbId] = { kind: 'function', fn: callback || function () {} };
    nativeBridge._ui_auto_dump(optStr, cbId);
    return cbId;
  }

  function call(request, callback) {
    if (callback === undefined) {
      return new Promise(function (resolve, reject) {
        invokeCall(request, function (res) {
          if (res && res.ok) resolve(res); else reject(res);
        });
      });
    }
    return invokeCall(request, callback);
  }

  function invokeNative(method, arg, callback) {
    var argStr = typeof arg === 'string' ? arg : JSON.stringify(arg == null ? {} : arg);
    var cbId = 'cb_' + (seq++);
    callbacks[cbId] = { kind: 'function', fn: callback || function () {} };
    nativeBridge[method](argStr, cbId);
    return cbId;
  }

  function launchApp(target, callback) {
    if (callback === undefined) {
      return new Promise(function (resolve, reject) {
        invokeNative('_ui_auto_launch_app', target, function (res) {
          if (res && res.ok) resolve(res); else reject(res);
        });
      });
    }
    return invokeNative('_ui_auto_launch_app', target, callback);
  }

  function wait(ms, callback) {
    if (callback === undefined) {
      return new Promise(function (resolve) {
        invokeNative('_ui_auto_wait', String(ms || 0), resolve);
      });
    }
    return invokeNative('_ui_auto_wait', String(ms || 0), callback);
  }

  function dump(options, callback) {
    if (callback === undefined) {
      return new Promise(function (resolve) {
        invokeDump(options || {}, function (res) { resolve(res); });
      });
    }
    return invokeDump(options || {}, callback);
  }

  // 让 js_bridge.ui_auto_call(request, callbackFn) 也能直接工作
  try {
    nativeBridge.ui_auto_call = call;
    nativeBridge.ui_auto_dump = dump;
    nativeBridge.ui_auto_launch_app = launchApp;
    nativeBridge.ui_auto_wait = wait;
  } catch (e) {
    // 某些 WebView 不允许覆盖 Java 桥接对象属性，此时使用 window.ui_auto_call
  }

  window.ui_auto_call = call;
  window.ui_auto_dump = dump;
  window.ui_auto_launch_app = launchApp;
  window.ui_auto_wait = wait;
  window.ui_auto_status = function () {
    return JSON.parse(nativeBridge.ui_auto_status());
  };
  window.ui_auto_ping = function () {
    return JSON.parse(nativeBridge.ui_auto_ping());
  };
  window.__uiAutoBridgeReady = true;

  if (typeof window.onUiAutoReady === 'function') {
    try { window.onUiAutoReady(); } catch (e) {}
  }
})();
