/* Reader 新前端 · 基础层：DOM 工具、消息、对话框、缓存、错误文案 */
(function () {
  "use strict";
  const R = (window.R = window.R || {});

  /* ---------- 基础函数 ---------- */
  R.esc = function (s) {
    return String(s == null ? "" : s).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  };
  R.clone = function (o) {
    return o == null ? o : JSON.parse(JSON.stringify(o));
  };
  R.sleep = function (ms) {
    return new Promise(function (r) { setTimeout(r, ms); });
  };
  R.pad = function (n) { return n < 10 ? "0" + n : "" + n; };
  R.fmtTime = function (ts, withTime) {
    if (!ts) return "—";
    const d = new Date(ts);
    if (isNaN(d.getTime())) return "—";
    const base = d.getFullYear() + "-" + R.pad(d.getMonth() + 1) + "-" + R.pad(d.getDate());
    return withTime === false ? base : base + " " + R.pad(d.getHours()) + ":" + R.pad(d.getMinutes());
  };
  R.fmtClock = function () {
    const d = new Date();
    return R.pad(d.getHours()) + ":" + R.pad(d.getMinutes());
  };
  R.relTime = function (ts) {
    if (!ts) return "";
    const diff = Date.now() - ts;
    if (diff < 0) return R.fmtTime(ts, false);
    if (diff < 60000) return "刚刚";
    if (diff < 3600000) return Math.floor(diff / 60000) + " 分钟前";
    if (diff < 86400000) return Math.floor(diff / 3600000) + " 小时前";
    if (diff < 86400000 * 7) return Math.floor(diff / 86400000) + " 天前";
    return R.fmtTime(ts, false);
  };
  R.formatSize = function (value) {
    const v = Number(value) || 0;
    if (v < 1024) return v + " B";
    if (v < 1024 * 1024) return (v / 1024).toFixed(1) + " KB";
    if (v < 1024 * 1024 * 1024) return (v / 1024 / 1024).toFixed(1) + " MB";
    return (v / 1024 / 1024 / 1024).toFixed(2) + " GB";
  };
  R.debounce = function (fn, ms) {
    let t = null;
    return function () {
      const a = arguments, self = this;
      clearTimeout(t);
      t = setTimeout(function () { fn.apply(self, a); }, ms);
    };
  };

  /*
   * 原版 3.2.14 的 String.prototype.MD5 兼容实现（UTF-16 code unit，按 32 位字打包）。
   * 朗读缓存键使用它生成；不能用 Web Crypto / UTF-8 MD5 替代，否则无法命中旧缓存。
   */
  R.legacyMD5 = function (input) {
    const sMessage = String(input == null ? "" : input);
    function rotateLeft(lValue, iShiftBits) {
      return (lValue << iShiftBits) | (lValue >>> (32 - iShiftBits));
    }
    function addUnsigned(lX, lY) {
      const lX8 = lX & 0x80000000, lY8 = lY & 0x80000000;
      const lX4 = lX & 0x40000000, lY4 = lY & 0x40000000;
      let lResult = (lX & 0x3fffffff) + (lY & 0x3fffffff);
      if (lX4 & lY4) return lResult ^ 0x80000000 ^ lX8 ^ lY8;
      if (lX4 | lY4) {
        if (lResult & 0x40000000) return lResult ^ 0xc0000000 ^ lX8 ^ lY8;
        return lResult ^ 0x40000000 ^ lX8 ^ lY8;
      }
      return lResult ^ lX8 ^ lY8;
    }
    function F(x, y, z) { return (x & y) | (~x & z); }
    function G(x, y, z) { return (x & z) | (y & ~z); }
    function H(x, y, z) { return x ^ y ^ z; }
    function I(x, y, z) { return y ^ (x | ~z); }
    function FF(a, b, c, d, x, s, ac) {
      a = addUnsigned(a, addUnsigned(addUnsigned(F(b, c, d), x), ac));
      return addUnsigned(rotateLeft(a, s), b);
    }
    function GG(a, b, c, d, x, s, ac) {
      a = addUnsigned(a, addUnsigned(addUnsigned(G(b, c, d), x), ac));
      return addUnsigned(rotateLeft(a, s), b);
    }
    function HH(a, b, c, d, x, s, ac) {
      a = addUnsigned(a, addUnsigned(addUnsigned(H(b, c, d), x), ac));
      return addUnsigned(rotateLeft(a, s), b);
    }
    function II(a, b, c, d, x, s, ac) {
      a = addUnsigned(a, addUnsigned(addUnsigned(I(b, c, d), x), ac));
      return addUnsigned(rotateLeft(a, s), b);
    }
    function convertToWordArray(str) {
      const lMessageLength = str.length;
      const lNumberOfWords = (Math.floor((lMessageLength + 8) / 64) + 1) * 16;
      const lWordArray = Array(lNumberOfWords - 1);
      let lByteCount = 0, lWordCount, lBytePosition;
      while (lByteCount < lMessageLength) {
        lWordCount = (lByteCount - (lByteCount % 4)) / 4;
        lBytePosition = (lByteCount % 4) * 8;
        lWordArray[lWordCount] = lWordArray[lWordCount] | (str.charCodeAt(lByteCount) << lBytePosition);
        lByteCount++;
      }
      lWordCount = (lByteCount - (lByteCount % 4)) / 4;
      lBytePosition = (lByteCount % 4) * 8;
      lWordArray[lWordCount] = lWordArray[lWordCount] | (0x80 << lBytePosition);
      lWordArray[lNumberOfWords - 2] = lMessageLength << 3;
      lWordArray[lNumberOfWords - 1] = lMessageLength >>> 29;
      return lWordArray;
    }
    function wordToHex(lValue) {
      let out = "";
      for (let lCount = 0; lCount <= 3; lCount++) {
        const lByte = (lValue >>> (lCount * 8)) & 255;
        out += ("0" + lByte.toString(16)).slice(-2);
      }
      return out;
    }
    const x = convertToWordArray(sMessage);
    let a = 0x67452301, b = 0xefcdab89, c = 0x98badcfe, d = 0x10325476;
    for (let k = 0; k < x.length; k += 16) {
      const AA = a, BB = b, CC = c, DD = d;
      a = FF(a, b, c, d, x[k + 0], 7, 0xd76aa478);
      d = FF(d, a, b, c, x[k + 1], 12, 0xe8c7b756);
      c = FF(c, d, a, b, x[k + 2], 17, 0x242070db);
      b = FF(b, c, d, a, x[k + 3], 22, 0xc1bdceee);
      a = FF(a, b, c, d, x[k + 4], 7, 0xf57c0faf);
      d = FF(d, a, b, c, x[k + 5], 12, 0x4787c62a);
      c = FF(c, d, a, b, x[k + 6], 17, 0xa8304613);
      b = FF(b, c, d, a, x[k + 7], 22, 0xfd469501);
      a = FF(a, b, c, d, x[k + 8], 7, 0x698098d8);
      d = FF(d, a, b, c, x[k + 9], 12, 0x8b44f7af);
      c = FF(c, d, a, b, x[k + 10], 17, 0xffff5bb1);
      b = FF(b, c, d, a, x[k + 11], 22, 0x895cd7be);
      a = FF(a, b, c, d, x[k + 12], 7, 0x6b901122);
      d = FF(d, a, b, c, x[k + 13], 12, 0xfd987193);
      c = FF(c, d, a, b, x[k + 14], 17, 0xa679438e);
      b = FF(b, c, d, a, x[k + 15], 22, 0x49b40821);
      a = GG(a, b, c, d, x[k + 1], 5, 0xf61e2562);
      d = GG(d, a, b, c, x[k + 6], 9, 0xc040b340);
      c = GG(c, d, a, b, x[k + 11], 14, 0x265e5a51);
      b = GG(b, c, d, a, x[k + 0], 20, 0xe9b6c7aa);
      a = GG(a, b, c, d, x[k + 5], 5, 0xd62f105d);
      d = GG(d, a, b, c, x[k + 10], 9, 0x02441453);
      c = GG(c, d, a, b, x[k + 15], 14, 0xd8a1e681);
      b = GG(b, c, d, a, x[k + 4], 20, 0xe7d3fbc8);
      a = GG(a, b, c, d, x[k + 9], 5, 0x21e1cde6);
      d = GG(d, a, b, c, x[k + 14], 9, 0xc33707d6);
      c = GG(c, d, a, b, x[k + 3], 14, 0xf4d50d87);
      b = GG(b, c, d, a, x[k + 8], 20, 0x455a14ed);
      a = GG(a, b, c, d, x[k + 13], 5, 0xa9e3e905);
      d = GG(d, a, b, c, x[k + 2], 9, 0xfcefa3f8);
      c = GG(c, d, a, b, x[k + 7], 14, 0x676f02d9);
      b = GG(b, c, d, a, x[k + 12], 20, 0x8d2a4c8a);
      a = HH(a, b, c, d, x[k + 5], 4, 0xfffa3942);
      d = HH(d, a, b, c, x[k + 8], 11, 0x8771f681);
      c = HH(c, d, a, b, x[k + 11], 16, 0x6d9d6122);
      b = HH(b, c, d, a, x[k + 14], 23, 0xfde5380c);
      a = HH(a, b, c, d, x[k + 1], 4, 0xa4beea44);
      d = HH(d, a, b, c, x[k + 4], 11, 0x4bdecfa9);
      c = HH(c, d, a, b, x[k + 7], 16, 0xf6bb4b60);
      b = HH(b, c, d, a, x[k + 10], 23, 0xbebfbc70);
      a = HH(a, b, c, d, x[k + 13], 4, 0x289b7ec6);
      d = HH(d, a, b, c, x[k + 0], 11, 0xeaa127fa);
      c = HH(c, d, a, b, x[k + 3], 16, 0xd4ef3085);
      b = HH(b, c, d, a, x[k + 6], 23, 0x04881d05);
      a = HH(a, b, c, d, x[k + 9], 4, 0xd9d4d039);
      d = HH(d, a, b, c, x[k + 12], 11, 0xe6db99e5);
      c = HH(c, d, a, b, x[k + 15], 16, 0x1fa27cf8);
      b = HH(b, c, d, a, x[k + 2], 23, 0xc4ac5665);
      a = II(a, b, c, d, x[k + 0], 6, 0xf4292244);
      d = II(d, a, b, c, x[k + 7], 10, 0x432aff97);
      c = II(c, d, a, b, x[k + 14], 15, 0xab9423a7);
      b = II(b, c, d, a, x[k + 5], 21, 0xfc93a039);
      a = II(a, b, c, d, x[k + 12], 6, 0x655b59c3);
      d = II(d, a, b, c, x[k + 3], 10, 0x8f0ccc92);
      c = II(c, d, a, b, x[k + 10], 15, 0xffeff47d);
      b = II(b, c, d, a, x[k + 1], 21, 0x85845dd1);
      a = II(a, b, c, d, x[k + 8], 6, 0x6fa87e4f);
      d = II(d, a, b, c, x[k + 15], 10, 0xfe2ce6e0);
      c = II(c, d, a, b, x[k + 6], 15, 0xa3014314);
      b = II(b, c, d, a, x[k + 13], 21, 0x4e0811a1);
      a = II(a, b, c, d, x[k + 4], 6, 0xf7537e82);
      d = II(d, a, b, c, x[k + 11], 10, 0xbd3af235);
      c = II(c, d, a, b, x[k + 2], 15, 0x2ad7d2bb);
      b = II(b, c, d, a, x[k + 9], 21, 0xeb86d391);
      a = addUnsigned(a, AA);
      b = addUnsigned(b, BB);
      c = addUnsigned(c, CC);
      d = addUnsigned(d, DD);
    }
    return wordToHex(a) + wordToHex(b) + wordToHex(c) + wordToHex(d);
  };

  /* ---------- 缓存（localStorage，保持旧键名契约） ---------- */
  R.getCache = function (key, defaultVal) {
    let s = null;
    try { s = localStorage.getItem(key); } catch (e) {}
    if (s === null || s === undefined) return defaultVal === undefined ? null : defaultVal;
    try { return JSON.parse(s); } catch (e) { return s; }
  };
  R.setCache = function (key, value) {
    if (value === undefined) return;
    try {
      localStorage.setItem(key, typeof value === "string" ? value : JSON.stringify(value));
    } catch (e) {}
  };
  R.removeCache = function (key) {
    try { localStorage.removeItem(key); } catch (e) {}
  };
  window.getCache = R.getCache;
  window.setCache = R.setCache;
  window.removeCache = R.removeCache;

  /* ---------- 大体积阅读辅助脚本按需加载 ---------- */
  /*
   * chinese.js（简繁词典约 1.1 MB）、voices.js 与 whitespace.js 只有阅读器才用。
   * 从首屏脚本列表中移出，首次进入阅读器前并行加载一次，保留原有全局 API 与全部功能。
   */
  const lazyScriptCache = {};
  R.loadScriptOnce = function (src) {
    if (!src) return Promise.resolve(false);
    if (lazyScriptCache[src]) return lazyScriptCache[src];
    lazyScriptCache[src] = new Promise(function (resolve, reject) {
      const existing = document.querySelector('script[data-lazy-src="' + src + '"]');
      if (existing && existing.dataset.loaded === "1") { resolve(true); return; }
      const s = document.createElement("script");
      s.src = src;
      s.async = true;
      s.dataset.lazySrc = src;
      s.onload = function () { s.dataset.loaded = "1"; resolve(true); };
      s.onerror = function () {
        delete lazyScriptCache[src];
        try { s.remove(); } catch (e) {}
        reject(new Error("阅读辅助脚本加载失败：" + src));
      };
      document.head.appendChild(s);
    });
    return lazyScriptCache[src];
  };
  const readerDataVer = window.__READER_ASSET_VER__ ? "?v=" + encodeURIComponent(window.__READER_ASSET_VER__) : "";
  const READER_DATA_SCRIPTS = ["/js/data/chinese.js", "/js/data/voices.js", "/js/data/whitespace.js"].map(function (src) {
    return src + readerDataVer;
  });
  let readerDataPromise = null;
  R.ensureReaderData = function () {
    if (readerDataPromise) return readerDataPromise;
    readerDataPromise = Promise.all(READER_DATA_SCRIPTS.map(function (src) {
      return R.loadScriptOnce(src);
    })).then(function () { return true; }).catch(function (e) {
      readerDataPromise = null;
      throw e;
    });
    return readerDataPromise;
  };
  R.isReaderDataLoaded = function () { return !!readerDataPromise; };

  /* ---------- IndexedDB 缓存（对应旧 localforage 的 $cacheStorage） ---------- */
  const mem = new Map();
  let dbp = null;
  function openDB() {
    if (!dbp) {
      dbp = new Promise(function (resolve, reject) {
        if (!window.indexedDB) return reject(new Error("no indexedDB"));
        const rq = indexedDB.open("readerCache", 1);
        rq.onupgradeneeded = function () {
          const db = rq.result;
          if (!db.objectStoreNames.contains("kv")) db.createObjectStore("kv");
        };
        rq.onsuccess = function () { resolve(rq.result); };
        rq.onerror = function () { reject(rq.error); };
      }).catch(function (e) { dbp = null; throw e; });
    }
    return dbp;
  }
  function store(mode) {
    return openDB().then(function (db) { return db.transaction("kv", mode).objectStore("kv"); });
  }
  const cacheStore = {
    async get(key) {
      try {
        const st = await store("readonly");
        return await new Promise(function (res, rej) {
          const q = st.get(key);
          q.onsuccess = function () { res(q.result); };
          q.onerror = function () { rej(q.error); };
        });
      } catch (e) {
        return mem.has(key) ? mem.get(key) : R.getCache("idb_" + key);
      }
    },
    async set(key, value) {
      try {
        const st = await store("readwrite");
        await new Promise(function (res, rej) {
          const q = st.put(value, key);
          q.onsuccess = function () { res(); };
          q.onerror = function () { rej(q.error); };
        });
      } catch (e) {
        mem.set(key, value);
        R.setCache("idb_" + key, value);
      }
    },
    async remove(key) {
      mem.delete(key);
      R.removeCache("idb_" + key);
      try {
        const st = await store("readwrite");
        await new Promise(function (res) {
          const q = st.delete(key);
          q.onsuccess = function () { res(); };
          q.onerror = function () { res(); };
        });
      } catch (e) {}
    },
    async keys(prefix) {
      try {
        const st = await store("readonly");
        const all = await new Promise(function (res, rej) {
          const q = st.getAllKeys();
          q.onsuccess = function () { res(q.result || []); };
          q.onerror = function () { rej(q.error); };
        });
        return (prefix ? all.filter(function (k) { return String(k).indexOf(prefix) === 0; }) : all).map(String);
      } catch (e) {
        let out = [];
        try {
          for (let i = 0; i < localStorage.length; i++) {
            const k = localStorage.key(i);
            if (k && k.indexOf("idb_") === 0) out.push(k.slice(4));
          }
        } catch (err) {}
        return out.filter(function (k) { return !prefix || k.indexOf(prefix) === 0; });
      }
    }
  };
  R.cacheStore = cacheStore;
  R.cacheKeyCategory = function (key) {
    const k = String(key || "");
    if (k.indexOf("localCache@ttsData@") === 0) return "ttsData";
    if (/@chapterContent-\d+$/.test(k)) return "chapterContent";
    if (k.indexOf("localCache@") === 0) {
      const rest = k.slice("localCache@".length);
      const name = rest.split("@")[0];
      if (["bookSourceList", "rssSources", "chapterList", "chapterContent", "ttsData"].indexOf(name) >= 0) return name;
    }
    return "other";
  };
  R.summarizeLocalCacheKeys = function (keys) {
    const counts = { bookSourceList: 0, rssSources: 0, chapterList: 0, chapterContent: 0, ttsData: 0, other: 0 };
    const list = Array.isArray(keys) ? keys : [];
    for (const key of list) {
      const category = R.cacheKeyCategory(key);
      counts[category] = (counts[category] || 0) + 1;
    }
    return { total: list.length, counts: counts };
  };
  R.cacheKeysForCategory = async function (category) {
    const all = await cacheStore.keys("localCache@");
    return all.filter(function (key) { return R.cacheKeyCategory(key) === category; });
  };
  R.clearCacheByKey = async function (category) {
    const keys = await R.cacheKeysForCategory(category);
    for (const k of keys) await cacheStore.remove(k);
    return keys.length;
  };
  R.cachePrefix = "localCache@";

  /* ---------- 错误文案：把 Java 异常翻成人话（沿用旧版映射） ---------- */
  R.javaErrText = function (raw) {
    let s = String(raw == null ? "" : raw).trim();
    if (!s) return "请求失败，请重试";
    if (/UnknownHostException|无法解析|Name or service not known|nodename nor servname/i.test(s))
      return "域名解析失败：找不到这个网站。检查网络，或这个书源/接口地址已失效";
    if (/SocketTimeoutException|Read timed out|connect timed out|timeout|timed out|超时/i.test(s))
      return "连接超时：对方网站太久没有响应";
    if (/ConnectException|Failed to connect|Connection refused|拒绝连接/i.test(s))
      return "连不上这个网站（连接被拒绝）";
    if (/SSLHandshakeException|certificate|PKIX|SSLHandshake/i.test(s))
      return "HTTPS 证书校验失败：这个网站的证书无效或已过期";
    if (/SocketException|Connection reset|Broken pipe|连接断开|Connection reset by peer/i.test(s))
      return "连接被对方中断了（可能是网络不稳定，或对方封了请求）";
    const m = s.match(/responseCode:\s*(\d{3})/);
    if (m) {
      const code = m[1];
      if (code === "403") return "网站拒绝访问（403），可能需要登录或本书源已被封锁";
      if (code === "404") return "页面不存在（404）";
      if (code === "429") return "请求太频繁被限制了（429），稍后再试";
      if (code === "307") return "网站返回跳转（307），书源可能已失效";
      return "网站返回异常状态码 " + code;
    }
    const st = Number(s);
    if (st === 401 || st === 403) return "登录已失效，请重新登录";
    if (st === 404) return "这个接口不存在（404）";
    if (st === 429) return "请求太频繁（429），稍后再试";
    if (st >= 500) return "后端出错了（" + st + "），可稍后重试";
    if (/脚本出错|SyntaxError|ReferenceError|TypeError|null|undefined/i.test(s)) return "脚本执行出错：" + s.slice(0, 160);
    if (/empty|空内容|空字符串/i.test(s)) return "没有取到内容：对方返回了空内容";
    return s.length > 220 ? s.slice(0, 220) + "…" : s;
  };
  R.errText = function (err) {
    if (!err) return "未知错误";
    if (typeof err === "string") return R.javaErrText(err);
    if (err.response && err.response.data && err.response.data.errorMsg)
      return R.javaErrText(err.response.data.errorMsg);
    const st = err.response && err.response.status;
    if (st) {
      if (st === 401 || st === 403) return "登录已失效（" + st + "），请重新登录";
      if (st === 404) return "这个接口不存在（404）";
      if (st === 429) return "请求太频繁（429），稍后再试";
      if (st >= 500) return "后端出错了（" + st + "），可稍后重试";
      return "请求失败（" + st + "）";
    }
    const msg = err.message || String(err);
    if (/timeout|超时/i.test(msg)) return "后端响应超时，请重试";
    if (/Failed to fetch|NetworkError|Load failed|fetch/i.test(msg)) return "连不上后端，检查服务是否在运行";
    if (/abort/i.test(msg)) return "请求已取消";
    return R.javaErrText(msg);
  };

  /* ---------- 全局 UI 状态：toast / 通知 / 确认框 / 登录 / 编辑器 / 看图 ---------- */
  const V = window.Vue;
  R.ui = V.reactive({
    toasts: [],
    notice: null,
    confirm: null,
    imageViewer: null
  });
  let toastSeq = 0;
  R.toast = function (message, type, duration) {
    if (!message) return;
    while (R.ui.toasts.length >= 3) R.ui.toasts.shift();
    const id = ++toastSeq;
    R.ui.toasts.push({ id: id, message: String(message), type: type || "info" });
    const d = duration === undefined ? (type === "error" ? 4200 : 2400) : duration;
    setTimeout(function () {
      const i = R.ui.toasts.findIndex(function (t) { return t.id === id; });
      if (i >= 0) R.ui.toasts.splice(i, 1);
    }, d);
  };
  R.closeToast = function (id) {
    const i = R.ui.toasts.findIndex(function (t) { return t.id === id; });
    if (i >= 0) R.ui.toasts.splice(i, 1);
  };
  let noticeTimer = null;
  R.notifyRetry = function (title, error, retry) {
    R.ui.notice = {
      title: title || "请求失败",
      message: R.errText(error),
      retry: typeof retry === "function" ? retry : null,
      id: Date.now()
    };
    clearTimeout(noticeTimer);
    noticeTimer = setTimeout(function () {
      R.ui.notice = null;
    }, 45000);
  };
  R.dismissNotice = function () {
    clearTimeout(noticeTimer);
    R.ui.notice = null;
  };

  R.confirm = function (opts, title, extra) {
    if (typeof opts === "string") opts = Object.assign({ message: opts, title: title || "提示" }, extra || {});
    const o = Object.assign(
      {
        title: "提示", message: "", confirmText: "确定", cancelText: "取消",
        danger: false, input: false, value: "", placeholder: "", inputType: "text", showCancel: true
      },
      opts || {}
    );
    return new Promise(function (resolve) {
      R.ui.confirm = Object.assign({}, o, {
        resolve: function (val) {
          R.ui.confirm = null;
          resolve(val);
        }
      });
    });
  };
  R.confirmAsk = function (message, title, opts) {
    return R.confirm(Object.assign({ message: message, title: title || "提示" }, opts || {}));
  };
  R.prompt = function (message, title, value, opts) {
    return R.confirm(Object.assign({
      message: message, title: title || "提示", input: true, value: value == null ? "" : String(value)
    }, opts || {}));
  };

  /* 把 RSS 条目的图片地址转为可安全渲染的绝对 URL（相对地址按当前 RSS 源地址解析） */
  R.imageUrl = function (u) {
    const s = String(u == null ? "" : u).trim();
    if (!s) return "";
    if (/^data:image\//i.test(s)) return s;
    let abs = s;
    if (!/^[a-z][a-z0-9+.-]*:/i.test(s)) {
      let base = "";
      try {
        base = (R.dlg && R.dlg.rssArticles && R.dlg.rssArticles.sourceUrl) || (R.store && R.store.rssSources && R.store.rssSources[0] && R.store.rssSources[0].sourceUrl) || location.href;
      } catch (e) { base = location.href; }
      try { abs = new URL(s, base).href; } catch (e2) { abs = s; }
    }
    return /^https?:\/\//i.test(abs) ? abs : "";
  };

  R.isTauri = function () {
    return !!(window.__TAURI__ || window.__TAURI_INTERNALS__);
  };

  R.toTop = function (smooth) {
    try { window.scrollTo({ top: 0, behavior: smooth === false ? "auto" : "smooth" }); } catch (e) {}
  };
})();
