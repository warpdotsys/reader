/* Reader 新前端 · 请求层：保持与旧前端一致的参数与错误处理 */
(function () {
  "use strict";
  const R = window.R;

  R.apiUrl = function (path) {
    const base = R.store && R.store.api ? R.store.api : location.origin + "/reader3";
    return base.replace(/\/+$/, "") + path;
  };
  R.apiRoot = function () {
    return R.apiUrl("").replace(/\/reader3\/?$/, "");
  };

  /* 封面地址解析：保持原版 3.2.14 的 imageProxy 契约（noProxy 直连 / serverProxy 走 /reader3/cover?path=） */
  R.coverImageUrl = function (url, direct, bookOrOrigin) {
    const s = String(url == null ? "" : url).trim();
    if (!s) return "";
    if (/^data:image\//i.test(s)) return s;
    if (/^(https?:)?\/\//i.test(s)) {
      const sc = (R.store && R.store.shelfConfig) || {};
      const proxied = sc.imageProxy === "serverProxy" && !(direct && window.serviceWorkerReady);
      if (!proxied) return s;
      const book = bookOrOrigin && typeof bookOrOrigin === "object" ? bookOrOrigin : null;
      const origin = String(
        typeof bookOrOrigin === "string" ? bookOrOrigin : ((book && book.origin) || "")
      ).trim();
      const bookUrl = String((book && book.bookUrl) || "").trim();
      const parts = ["path=" + encodeURIComponent(s)];
      if (origin) parts.push("origin=" + encodeURIComponent(origin));
      if (bookUrl) parts.push("bookUrl=" + encodeURIComponent(bookUrl));
      return R.apiUrl("/cover?" + parts.join("&"));
    }
    return R.apiRoot().replace(/\/+$/, "") + (s.charAt(0) === "/" ? s : "/" + s);
  };

  /*
   * 书源事件回调是增强能力，失败不能反过来打断阅读、保存进度或书架操作。
   * 后端会先检查 eventListener；未启用的源直接返回 ran=false。
   */
  R.dispatchSourceEvent = function (book, event, chapter, result, opts) {
    const b = book || {};
    const payload = { event: String(event || "").trim() };
    const bookUrl = String(b.bookUrl || "").trim();
    const sourceUrl = String(b.origin || b.bookSourceUrl || "").trim();
    if (
      b.origin === "loc_book" ||
      /^storage[\\/]/i.test(bookUrl) ||
      /^(file|content|local)/i.test(bookUrl)
    ) {
      return Promise.resolve(null);
    }
    if (bookUrl) payload.url = bookUrl;
    if (sourceUrl) payload.bookSourceUrl = sourceUrl;
    const chapterIndex = chapter && chapter.index !== undefined && chapter.index !== null
      ? Number(chapter.index)
      : (chapter && chapter.chapterIndex !== undefined && chapter.chapterIndex !== null
        ? Number(chapter.chapterIndex)
        : NaN);
    if (isFinite(chapterIndex) && chapterIndex >= 0) payload.index = Math.floor(chapterIndex);
    if (result !== undefined && result !== null) payload.result = String(result);
    if (!payload.event || (!payload.url && !payload.bookSourceUrl)) return Promise.resolve(null);
    const queues = R._sourceEventQueues || (R._sourceEventQueues = new Map());
    const queueKey = payload.url || payload.bookSourceUrl;
    const previous = queues.get(queueKey) || Promise.resolve();
    const run = previous.catch(function () {}).then(function () {
      return R.http.post(
        "/callBack",
        payload,
        {},
        Object.assign({ silent: true, retry: false, timeout: 15000 }, opts || {})
      );
    }).then(function (res) {
      return res && res.isSuccess ? res.data : null;
    }).catch(function () {
      return null;
    });
    queues.set(queueKey, run);
    run.finally(function () {
      if (queues.get(queueKey) === run) queues.delete(queueKey);
    });
    return run;
  };

  R.copyText = async function (text, okMessage) {
    const value = String(text == null ? "" : text).trim();
    if (!value) {
      R.toast("没有可复制的内容", "info");
      return false;
    }
    let copied = false;
    try {
      if (navigator.clipboard && navigator.clipboard.writeText) {
        await navigator.clipboard.writeText(value);
        copied = true;
      }
    } catch (e) {}
    if (!copied) {
      try {
        const area = document.createElement("textarea");
        area.value = value;
        area.setAttribute("readonly", "");
        area.style.position = "fixed";
        area.style.opacity = "0";
        document.body.appendChild(area);
        area.select();
        copied = document.execCommand("copy");
        area.remove();
      } catch (e) {
        copied = false;
      }
    }
    R.toast(copied ? (okMessage || "已复制") : "复制失败，请手动选择文本", copied ? "success" : "error");
    return copied;
  };

  function buildQuery(params) {
    const parts = [];
    for (const k in params) {
      if (!Object.prototype.hasOwnProperty.call(params, k)) continue;
      const v = params[k];
      if (v === undefined || v === null) continue;
      parts.push(encodeURIComponent(k) + "=" + encodeURIComponent(v));
    }
    return parts.join("&");
  }
  R.buildQuery = buildQuery;

  /* 记录/更新失效书源（失效书源管理面板、单源校验、批量检测共用；按 URL 去重并以最近时间为准） */
  R.addFailureBookSource = function (item) {
    try {
      const st = R.store;
      if (!st || !item || !item.bookSourceUrl) return;
      if (!Array.isArray(st.failureSources)) st.failureSources = [];
      const i = st.failureSources.findIndex(function (f) { return f.bookSourceUrl === item.bookSourceUrl; });
      if (i >= 0) st.failureSources.splice(i, 1);
      st.failureSources.unshift({
        bookSourceUrl: item.bookSourceUrl,
        errorMsg: item.errorMsg || "",
        rawError: item.rawError == null ? "" : String(item.rawError),
        time: Date.now()
      });
      if (st.failureSources.length > 200) st.failureSources.length = 200;
    } catch (e) {}
  };

  function recordFailure(params, message) {
    try {
      if (!params || !params.bookSourceUrl) return;
      const st = R.store;
      if (!st) return;
      if (!st.failureSources) st.failureSources = [];
      const i = st.failureSources.findIndex(function (f) { return f.bookSourceUrl === params.bookSourceUrl; });
      if (i >= 0) st.failureSources.splice(i, 1);
      st.failureSources.unshift({
        bookSourceUrl: params.bookSourceUrl,
        errorMsg: R.javaErrText(message),
        time: Date.now()
      });
      if (st.failureSources.length > 200) st.failureSources.length = 200;
    } catch (e) {}
  }

  R.request = async function (path, opts) {
    opts = opts || {};
    const method = (opts.method || (opts.data !== undefined && opts.data !== null ? "POST" : "GET")).toUpperCase();
    const params = Object.assign({}, opts.params || {});
    params.accessToken = (R.store && R.store.token) || "";
    params.v = Date.now();
    const st = R.store;
    /* freshAdmin：许可证等高敏感操作每次都必须重新输入管理密码，不复用管理模式的缓存凭据。 */
    const freshAdmin = !!opts.freshAdmin && !opts._secureRetry;
    if (st && st.isManagerMode && st.secureKey && !freshAdmin) {
      params.secureKey = st.secureKey;
      params.userNS = st.userNS;
    }
    let url = (path.indexOf("http") === 0 ? path : R.apiUrl(path));
    const q = buildQuery(params);
    if (q) url += (url.indexOf("?") >= 0 ? "&" : "?") + q;

    const headers = Object.assign({}, opts.headers || {});
    let body;
    if (opts.form) {
      body = opts.form;
    } else if (opts.data !== undefined && opts.data !== null && method !== "GET") {
      headers["Content-Type"] = "application/json";
      body = JSON.stringify(opts.data);
    }

    const timeout = opts.timeout === 0 ? 0 : (opts.timeout || 30000);
    const externalSignal = opts.signal || null;
    const makeAbortError = function () {
      const err = new Error("请求已取消");
      err.name = "AbortError";
      err.isAbort = true;
      return err;
    };
    if (externalSignal && externalSignal.aborted) throw makeAbortError();

    const ctrl = typeof AbortController !== "undefined" ? new AbortController() : null;
    let timer = null;
    let timedOut = false;
    let externalAborted = false;
    let onExternalAbort = null;
    const cleanupAbort = function () {
      if (timer) { clearTimeout(timer); timer = null; }
      if (externalSignal && onExternalAbort) {
        externalSignal.removeEventListener("abort", onExternalAbort);
        onExternalAbort = null;
      }
    };
    if (externalSignal && ctrl) {
      onExternalAbort = function () {
        externalAborted = true;
        try { ctrl.abort(); } catch (e) {}
      };
      externalSignal.addEventListener("abort", onExternalAbort, { once: true });
    }
    const fin = { signal: ctrl ? ctrl.signal : undefined, method: method, headers: headers, body: body, credentials: "same-origin" };
    if (timeout) {
      timer = setTimeout(function () { timedOut = true; if (ctrl) ctrl.abort(); }, timeout);
    }

    let resp;
    try {
      resp = await fetch(url, fin);
    } catch (e) {
      cleanupAbort();
      if (externalAborted || (externalSignal && externalSignal.aborted)) throw makeAbortError();
      const isTimeout = timedOut || (e && e.name === "AbortError");
      const rawNetworkError = String((e && e.message) || "").trim();
      const browserNetworkError = !rawNetworkError || /Failed to fetch|NetworkError|Load failed|fetch failed|net::ERR_|ERR_CONNECTION|ERR_NETWORK/i.test(rawNetworkError);
      const msg = isTimeout
        ? "请求超时（等了 " + Math.round(timeout / 1000) + " 秒后端没有响应）"
        : browserNetworkError
          ? "连不上后端，检查服务是否在运行"
          : "连不上后端：" + rawNetworkError;
      if (params.bookSourceUrl) recordFailure(params, msg);
      if (!opts.silent && !opts.noNetworkToast) {
        if (method === "GET" && opts.retry !== false) R.notifyRetry(opts.title || "请求失败", msg, opts.onRetry || null);
        else R.toast(msg, "error");
      }
      const err = new Error(msg);
      err.isNetwork = true;
      if (R.markNetworkFailure) R.markNetworkFailure();
      throw err;
    }
    cleanupAbort();
    if (R.markNetworkSuccess) R.markNetworkSuccess();
    if (externalSignal && externalSignal.aborted) {
      try { if (resp.body && resp.body.cancel) resp.body.cancel(); } catch (e) {}
      throw makeAbortError();
    }

    if (!resp.ok) {
      let detail = "";
      try { detail = await resp.text(); } catch (e) {}
      const msg = R.errText({ response: { status: resp.status, data: {} } }) +
        (detail && detail.length < 160 && !/^\s*</.test(detail) ? "：" + detail : "");
      if (/login/i.test(path) || (!opts.silent)) {
        if (!opts.silent) R.toast(msg, "error");
      }
      throw new Error(msg);
    }

    let json;
    try {
      json = await resp.json();
    } catch (e) {
      const msg = "后端返回的不是合法 JSON";
      if (!opts.silent) R.toast(msg, "error");
      throw new Error(msg);
    }

    if (json && json.isSuccess === false) {
      const rawMsg = json.errorMsg || "";
      const code = json.data;
      if (code === "NEED_LOGIN") {
        if (R.store) R.store.showLogin = true;
        if (!opts.silent) R.toast(rawMsg || "请先登录", "error");
        const err = new Error("NEED_LOGIN");
        err.needLogin = true;
        throw err;
      }
      if (code === "NEED_SECURE_KEY") {
        if (!opts._secureRetry) {
          const val = await R.prompt("请输入管理密码后继续操作", "操作确认", "", { inputType: "password", confirmText: "确定" });
          if (typeof val === "string" && val !== "") {
            const before = R.store ? { secureKey: R.store.secureKey, isManagerMode: R.store.isManagerMode, userNS: R.store.userNS } : null;
            if (R.store) { R.store.secureKey = val; R.store.isManagerMode = true; }
            const restore = function () {
              if (!before || !R.store) return;
              R.store.secureKey = before.secureKey;
              R.store.isManagerMode = before.isManagerMode;
              R.store.userNS = before.userNS;
            };
            try {
              const out = await R.request(path, Object.assign({}, opts, { _secureRetry: true }));
              if (opts.freshAdmin) restore();
              return out;
            } catch (e) {
              if (opts.freshAdmin || (e && e.needSecureKey)) restore();
              throw e;
            }
          }
          const cancelErr = new Error("已取消输入管理密码");
          cancelErr.needSecureKey = true;
          cancelErr.cancelled = true;
          throw cancelErr;
        }
        const err = new Error("管理密码错误");
        err.needSecureKey = true;
        err.serverMessage = "管理密码验证失败";
        throw err;
      }
      const msg = R.javaErrText(rawMsg || "请求失败");
      if (params.bookSourceUrl) recordFailure(params, rawMsg || msg);
      if (!opts.silent) {
        if (method === "GET" && opts.retry !== false) {
          R.notifyRetry(opts.title || "请求失败", msg, opts.onRetry || null);
        } else {
          R.toast(msg, "error");
        }
      }
      const err = new Error(msg);
      err.serverMessage = msg;
      err.raw = json;
      throw err;
    }

    if (opts.alert && json && json.errorMsg) R.toast(json.errorMsg, "success");
    return json;
  };

  R.http = {
    get(path, params, opts) {
      return R.request(path, Object.assign({ method: "GET", params: params || {} }, opts || {}));
    },
    post(path, data, params, opts) {
      return R.request(path, Object.assign({ method: "POST", data: data == null ? {} : data, params: params || {} }, opts || {}));
    },
    postForm(path, form, params, opts) {
      return R.request(path, Object.assign({ method: "POST", form: form, params: params || {} }, opts || {}));
    }
  };

  /* 上传（FormData，多文件） */
  R.uploadFiles = async function (files, formKey, path, params, opts) {
    const fd = new FormData();
    for (let i = 0; i < files.length; i++) fd.append(formKey || ("file" + i), files[i]);
    return R.http.postForm(path || "/uploadFile", fd, params || {}, opts || {});
  };
})();
