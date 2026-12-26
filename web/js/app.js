/* 根应用 / 路由 / 导航 / 桌面端设置 */
(function () {
  "use strict";
  const R = window.R, C = R.components;
  /*
   * 首次访问时旧控制器不存在：新安装的 SW 在 activate 里 clients.claim() 也会触发
   * controllerchange，但它不是版本升级。此时若照常 location.reload()，会在用户刚登录、
   * 搜索或输入时突然刷新并清空页面状态，所以只对“加载时已有 controller”的接管重载。
   */
  const hadServiceWorkerController = (function () {
    try { return !!(navigator.serviceWorker && navigator.serviceWorker.controller); } catch (e) { return false; }
  })();

  R.go = function (path) {
    let p = String(path || "/");
    if (p.charAt(0) !== "/") p = "/" + p;
    const h = "#" + p;
    if (location.hash === h) return;
    location.hash = h;
  };

  function bindServiceWorkerReload() {
    if (!("serviceWorker" in navigator) || window.__readerSwControllerBound) return;
    window.__readerSwControllerBound = true;
    navigator.serviceWorker.addEventListener("controllerchange", function () {
      if (!window.__readerSwReloadEnabled || window.__readerSwReloading) return;
      if (!hadServiceWorkerController && !window.__readerSwForceReloadOnControlChange) return;
      window.__readerSwReloading = true;
      location.reload();
    });
  }

  R.registerServiceWorker = function () {
    window.serviceWorkerReady = false;
    if (!("serviceWorker" in navigator)) return;
    try {
      if (new URLSearchParams(location.search).has("nopwa")) return;
    } catch (e) {}
    navigator.serviceWorker.register("/sw.js?v=" + encodeURIComponent(R.store.version || "3"), { scope: "/" })
      .then(async function (registration) {
        window.readerServiceWorkerRegistration = registration;
        await navigator.serviceWorker.ready;
        window.serviceWorkerReady = true;
        bindServiceWorkerReload();
        window.__readerSwReloadEnabled = true;
        registration.addEventListener("updatefound", function () {
          const worker = registration.installing;
          if (!worker) return;
          worker.addEventListener("statechange", function () {
            if (worker.state === "installed" && navigator.serviceWorker.controller) {
              R.toast("发现 Reader 新版本，可点击左下角版本号更新", "info", 5000);
            }
          });
        });
      })
      .catch(function (e) { console.warn("Reader service worker 注册失败", e); });
  };

  R.updateServiceWorker = async function () {
    if (!("serviceWorker" in navigator)) { R.toast("当前浏览器不支持离线缓存", "info"); return; }
    try {
      const registration = window.readerServiceWorkerRegistration || await navigator.serviceWorker.getRegistration("/");
      if (!registration) { R.registerServiceWorker(); R.toast("已重新请求启用离线缓存", "info"); return; }
      if (!navigator.serviceWorker.controller) await navigator.serviceWorker.ready;
      bindServiceWorkerReload();
      window.__readerSwReloadEnabled = true;
      const activeBefore = registration.active;
      if (registration.waiting) {
        window.__readerSwForceReloadOnControlChange = true;
        registration.waiting.postMessage({ type: "SKIP_WAITING" });
        R.toast("正在启用新版本…", "info");
        return;
      }
      window.__readerSwForceReloadOnControlChange = true;
      await registration.update();
      if (registration.waiting) {
        registration.waiting.postMessage({ type: "SKIP_WAITING" });
        R.toast("新版本已就绪，正在启用…", "info");
      } else if (registration.active && activeBefore && registration.active !== activeBefore) {
        if (!window.__readerSwReloading) {
          window.__readerSwReloading = true;
          location.reload();
        }
      } else if (navigator.onLine && registration.active) {
        window.__readerSwForceReloadOnControlChange = false;
        registration.active.postMessage({ type: "CLEAR_RUNTIME_CACHE" });
        R.toast("正在刷新离线缓存…", "info");
        setTimeout(function () { location.reload(); }, 300);
      } else {
        window.__readerSwForceReloadOnControlChange = false;
        R.toast("当前离线，将继续使用已缓存版本", "info");
      }
    } catch (e) {
      window.__readerSwForceReloadOnControlChange = false;
      R.toast("检查离线版本失败：" + R.errText(e), "error");
    }
  };

  function parseRoute() {
    let h = location.hash || "#/";
    h = h.replace(/^#/, "");
    if (!h) h = "/";
    if (h.charAt(0) !== "/") h = "/" + h;
    const q = h.indexOf("?");
    if (q >= 0) h = h.slice(0, q);
    return h.replace(/\/+$/, "") || "/";
  }

  /* ---------- 桌面端启动设置（Tauri v1/v2 + 浏览器降级） ---------- */
  function tauriCanInvoke() {
    const t = window.__TAURI__;
    return !!((t && typeof t.invoke === "function") ||
      (t && t.core && typeof t.core.invoke === "function") ||
      (window.__TAURI_INTERNALS__ && typeof window.__TAURI_INTERNALS__.invoke === "function"));
  }
  function tauriInvoke(cmd, args) {
    const t = window.__TAURI__;
    if (t && typeof t.invoke === "function") return t.invoke(cmd, args || {});
    if (t && t.core && typeof t.core.invoke === "function") return t.core.invoke(cmd, args || {});
    if (window.__TAURI_INTERNALS__ && typeof window.__TAURI_INTERNALS__.invoke === "function") {
      return window.__TAURI_INTERNALS__.invoke(cmd, args || {});
    }
    return Promise.reject(new Error("必须在 Tauri 桌面客户端中打开"));
  }
  function tauriRelaunch() {
    const t = window.__TAURI__;
    if (t && t.process && typeof t.process.relaunch === "function") {
      try {
        return Promise.resolve(t.process.relaunch()).catch(function () {
          return tauriInvoke("relaunch_app");
        });
      } catch (e) {}
    }
    if (window.__TAURI_PLUGIN_PROCESS__ && typeof window.__TAURI_PLUGIN_PROCESS__.relaunch === "function") {
      try {
        return Promise.resolve(window.__TAURI_PLUGIN_PROCESS__.relaunch()).catch(function () {
          return tauriInvoke("relaunch_app");
        });
      } catch (e) {}
    }
    if (tauriCanInvoke()) return Promise.resolve(tauriInvoke("relaunch_app"));
    return Promise.reject(new Error("当前桌面端未提供自动重启接口"));
  }
  function defaultLauncherForm() {
    return {
      javaPath: "", serverPort: "8080", serverConfig: "{}", jvmConfig: "[]",
      setWindowSize: false, rememberSize: false, width: "1280", height: "800",
      setWindowPosition: false, rememberPosition: false, positionX: "0", positionY: "0",
      windowUrl: "", debug: false
    };
  }
  function pickLauncherField(cfg, camel, snake, fallback) {
    if (cfg && Object.prototype.hasOwnProperty.call(cfg, camel) && cfg[camel] !== undefined) return cfg[camel];
    if (cfg && Object.prototype.hasOwnProperty.call(cfg, snake) && cfg[snake] !== undefined) return cfg[snake];
    return fallback;
  }
  function launcherToForm(cfg) {
    cfg = cfg || {};
    let serverConfig = pickLauncherField(cfg, "serverConfig", "server_config", {});
    let jvmConfig = pickLauncherField(cfg, "jvmConfig", "jvm_config", []);
    try { if (typeof serverConfig === "string") serverConfig = JSON.parse(serverConfig); } catch (e) {}
    try { if (typeof jvmConfig === "string") jvmConfig = JSON.parse(jvmConfig); } catch (e) {}
    return {
      javaPath: String(pickLauncherField(cfg, "javaPath", "java_path", "") || ""),
      serverPort: String(pickLauncherField(cfg, "serverPort", "server_port", 8080)),
      serverConfig: JSON.stringify(serverConfig == null ? {} : serverConfig, null, 4),
      jvmConfig: JSON.stringify(jvmConfig == null ? [] : jvmConfig, null, 4),
      setWindowSize: !!pickLauncherField(cfg, "setWindowSize", "set_window_size", false),
      rememberSize: !!pickLauncherField(cfg, "rememberSize", "remember_size", false),
      width: String(pickLauncherField(cfg, "width", "width", 1280)),
      height: String(pickLauncherField(cfg, "height", "height", 800)),
      setWindowPosition: !!pickLauncherField(cfg, "setWindowPosition", "set_window_position", false),
      rememberPosition: !!pickLauncherField(cfg, "rememberPosition", "remember_position", false),
      positionX: String(pickLauncherField(cfg, "positionX", "position_x", 0)),
      positionY: String(pickLauncherField(cfg, "positionY", "position_y", 0)),
      windowUrl: String(pickLauncherField(cfg, "windowUrl", "window_url", "") || ""),
      debug: !!pickLauncherField(cfg, "debug", "debug", false)
    };
  }
  function buildLauncherConfig(form) {
    const rawServer = String(form.serverConfig || "").trim();
    if (rawServer.charAt(0) !== "{") throw new Error("服务配置必须是 JSON 对象格式");
    const rawJvm = String(form.jvmConfig || "").trim();
    if (rawJvm.charAt(0) !== "[") throw new Error("jvm配置必须是 JSON 数组格式");
    let serverConfig, jvmConfig;
    try { serverConfig = JSON.parse(rawServer); } catch (e) { throw new Error("服务配置必须是 JSON 对象格式"); }
    if (!serverConfig || typeof serverConfig !== "object" || Array.isArray(serverConfig)) throw new Error("服务配置必须是 JSON 对象格式");
    try { jvmConfig = JSON.parse(rawJvm); } catch (e) { throw new Error("jvm配置必须是 JSON 数组格式"); }
    if (!Array.isArray(jvmConfig)) throw new Error("jvm配置必须是 JSON 数组格式");
    const port = Number(form.serverPort);
    if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error("服务端口必须是 1–65535 的整数");
    const intOr = function (v, d) { const n = Number(v); return Number.isFinite(n) ? Math.trunc(n) : d; };
    const camel = {
      javaPath: String(form.javaPath || "").trim(),
      serverPort: port,
      serverConfig: serverConfig,
      jvmConfig: jvmConfig,
      setWindowSize: !!form.setWindowSize,
      width: Math.max(400, intOr(form.width, 1280)),
      height: Math.max(300, intOr(form.height, 800)),
      rememberSize: !!form.rememberSize,
      setWindowPosition: !!form.setWindowPosition,
      positionX: intOr(form.positionX, 0),
      positionY: intOr(form.positionY, 0),
      rememberPosition: !!form.rememberPosition,
      windowUrl: String(form.windowUrl || "").trim(),
      debug: !!form.debug
    };
    /* 同时携带 camelCase / snake_case：兼容旧 Tauri 启动器与当前仓库 Rust serde 字段。 */
    return Object.assign({}, camel, {
      java_path: camel.javaPath,
      server_port: camel.serverPort,
      server_config: camel.serverConfig,
      jvm_config: camel.jvmConfig,
      set_window_size: camel.setWindowSize,
      remember_size: camel.rememberSize,
      set_window_position: camel.setWindowPosition,
      position_x: camel.positionX,
      position_y: camel.positionY,
      remember_position: camel.rememberPosition,
      window_url: camel.windowUrl
    });
  }
  const DOWNLOAD_JAVA_URL = "https://www.123pan.com/s/Xcl8Vv-Vjkxv.html";

  C["app-setting"] = {
    name: "app-setting",
    setup() {
      const store = R.store;
      const form = Vue.reactive(defaultLauncherForm());
      const state = Vue.reactive({ isDesktop: tauriCanInvoke(), loading: false, saving: false, loadError: "" });
      async function loadConfig() {
        if (!state.isDesktop) return;
        state.loading = true;
        state.loadError = "";
        try {
          const cfg = await tauriInvoke("get_config");
          if (cfg && typeof cfg === "object") Object.assign(form, launcherToForm(cfg));
        } catch (e) {
          state.loadError = R.errText(e);
          R.toast("读取桌面端启动配置失败：" + state.loadError, "error");
        } finally {
          state.loading = false;
        }
      }
      async function saveConfig() {
        if (state.saving) return;
        if (!state.isDesktop) { R.toast("必须使用桌面客户端打开此页面", "error"); return; }
        let cfg;
        try { cfg = buildLauncherConfig(form); }
        catch (e) { R.toast(e.message || String(e), "error"); return; }
        state.saving = true;
        try {
          let javaOk = false;
          try { javaOk = !!(await tauriInvoke("check_java", { javaPath: cfg.javaPath })); }
          catch (e) { R.toast("检测 Java 失败：" + R.errText(e), "error"); return; }
          if (!javaOk) {
            const prefix = cfg.javaPath
              ? "未检测到 Java 运行环境，请确认 Java 路径设置是否正确。"
              : "未检测到 Java 运行环境，请确认是否已安装 Java 8 及以上环境。";
            const ok = await R.confirm({
              title: "提示", message: prefix,
              confirmText: "我已安装 Java 8 及以上环境",
              cancelText: "我未安装，去下载安装"
            });
            if (!ok) { try { window.open(DOWNLOAD_JAVA_URL, "__blank"); } catch (e) {} }
            return;
          }
          let saved = false;
          try { saved = !!(await tauriInvoke("save_config", { config: cfg })); }
          catch (e) { R.toast("配置保存失败：" + R.errText(e), "error"); return; }
          if (!saved) { R.toast("配置保存失败，请检查启动参数", "error"); return; }
          let stopped = false;
          try { stopped = !!(await tauriInvoke("stop_server", { config: cfg })); }
          catch (e) { R.toast("Reader 服务停止失败，请手动重启软件：" + R.errText(e), "error"); return; }
          if (!stopped) { R.toast("Reader 服务未能停止，请手动重启软件", "error"); return; }
          try { await tauriRelaunch(); }
          catch (e) { R.toast("配置已保存，请手动重启客户端", "info"); }
        } finally {
          state.saving = false;
        }
      }
      function cancelConfig() {
        /* 取消只会丢弃未保存的表单，不需要重启桌面壳或打断正在运行的本地服务。 */
        R.go("/");
      }
      Vue.onMounted(function () { loadConfig(); });
      return { store, form, state, saveConfig, cancelConfig, reload: loadConfig, DOWNLOAD_JAVA_URL };
    },
    template: `
    <div class="view setting-launcher">
      <div class="view-head">
        <div class="head-line">
          <h1 class="view-title">桌面端启动设置</h1>
          <div class="head-actions"><button class="btn ghost" type="button" @click="R.go('/')">返回书架</button></div>
        </div>
      </div>

      <section class="panel-card">
        <h2 class="panel-sub">运行环境</h2>
        <p class="form-hint" v-if="!state.isDesktop">这些是本机桌面客户端的启动参数；当前在浏览器中打开，表单仅作只读展示。要调整服务端，请修改下方环境变量并重启进程。</p>
        <p class="form-error" v-if="state.loadError">{{ state.loadError }}</p>
        <r-loading v-if="state.loading" text="正在读取启动配置…" />
        <fieldset v-else class="plain-fieldset" :disabled="!state.isDesktop || state.saving">
          <div class="form-grid">
            <label class="field"><span>Java 路径</span>
              <input class="input mono" v-model="form.javaPath" placeholder="留空使用 PATH 中的 java，如 C:\\jdk\\bin\\java.exe" autocomplete="off" />
              <small class="form-hint">需要 Java 8 及以上环境；留空会检测系统 PATH。</small>
            </label>
            <label class="field"><span>服务端口</span>
              <input class="input" type="number" min="1" max="65535" v-model="form.serverPort" placeholder="8080" />
            </label>
            <label class="field span2"><span>服务配置（JSON 对象）</span>
              <textarea class="input setting-textarea" rows="5" v-model="form.serverConfig" spellcheck="false"></textarea>
              <small class="form-hint">JSON 对象格式，注意不要使用中文符号“，”等。</small>
            </label>
            <label class="field span2"><span>JVM 配置（JSON 数组）</span>
              <textarea class="input setting-textarea" rows="4" v-model="form.jvmConfig" spellcheck="false"></textarea>
              <small class="form-hint">JSON 数组格式，例如 ["-Xmx512m"]。</small>
            </label>
          </div>
        </fieldset>
      </section>

      <section class="panel-card">
        <h2 class="panel-sub">窗口与启动</h2>
        <fieldset class="plain-fieldset" :disabled="!state.isDesktop || state.saving">
          <div class="form-grid">
            <div class="field span2"><span>窗口大小</span>
              <div class="check-row">
                <label class="check-line"><input type="checkbox" v-model="form.setWindowSize" /><span>启动时设置窗口大小</span></label>
                <label class="check-line"><input type="checkbox" v-model="form.rememberSize" /><span>自动记住窗口大小</span></label>
              </div>
            </div>
            <label class="field"><span>窗口宽度（px）</span><input class="input" type="number" min="400" v-model="form.width" /></label>
            <label class="field"><span>窗口高度（px）</span><input class="input" type="number" min="300" v-model="form.height" /></label>
            <div class="field span2"><span>窗口位置</span>
              <div class="check-row">
                <label class="check-line"><input type="checkbox" v-model="form.setWindowPosition" /><span>启动时设置窗口位置</span></label>
                <label class="check-line"><input type="checkbox" v-model="form.rememberPosition" /><span>自动记住窗口位置</span></label>
              </div>
            </div>
            <label class="field"><span>横坐标（px）</span><input class="input" type="number" v-model="form.positionX" /></label>
            <label class="field"><span>纵坐标（px）</span><input class="input" type="number" v-model="form.positionY" /></label>
            <label class="field span2"><span>页面链接</span><input class="input" v-model="form.windowUrl" placeholder="如无必要，请勿设置" autocomplete="off" /></label>
            <label class="check-line span2"><input type="checkbox" v-model="form.debug" /><span>打开调试页面（DevTools）</span></label>
          </div>
        </fieldset>
        <div class="setting-actions">
          <button class="btn ghost" type="button" :disabled="state.saving" @click="cancelConfig">{{ state.isDesktop ? '取消' : '返回书架' }}</button>
          <button class="btn primary" type="button" :disabled="!state.isDesktop || state.saving" @click="saveConfig">{{ state.saving ? '正在保存…' : '保存并重启' }}</button>
        </div>
      </section>

      <section class="panel-card">
        <h2 class="panel-sub">后端连接与其他设置</h2>
        <div class="kv-row"><span class="kv-k">接口地址</span><span class="kv-v mono ellipsis">{{ store.api }}</span></div>
        <div class="toolbar">
          <button class="btn ghost" type="button" @click="R.setIP()">修改后端地址</button>
          <button class="btn ghost" type="button" @click="R.toggleNight()">切换日间 / 夜间</button>
          <button class="btn ghost" type="button" @click="R.openReadSettings()">阅读设置</button>
        </div>
      </section>

      <section class="panel-card setting-env">
        <h2 class="panel-sub">服务端环境变量参考</h2>
        <div class="kv-grid">
          <div class="kv"><span class="kv-k">WORKDIR</span><span class="kv-v mono">READER_APP_WORKDIR · 数据目录父路径</span></div>
          <div class="kv"><span class="kv-k">SECURE</span><span class="kv-v mono">READER_APP_SECURE · 是否开启登录</span></div>
          <div class="kv"><span class="kv-k">KEY</span><span class="kv-v mono">READER_APP_SECUREKEY · 管理密码</span></div>
          <div class="kv"><span class="kv-k">PORT</span><span class="kv-v mono">READER_SERVER_PORT · 监听端口</span></div>
          <div class="kv"><span class="kv-k">REMOTE</span><span class="kv-v mono">READER_APP_REMOTEWEBVIEWAPI · 直通服务地址</span></div>
          <div class="kv"><span class="kv-k">CACHE</span><span class="kv-v mono">READER_APP_CACHECHAPTERCONTENT · 服务端章节缓存</span></div>
        </div>
      </section>
    </div>`
  };

  const VIEW_MAP = {
    "/": "app-shelf",
    "/search": "app-search",
    "/sources": "app-sources",
    "/settings": "app-library",
    "/me": "app-account",
    "/reader": "app-reader",
    "/setting": "app-setting"
  };
  const TITLES = {
    "/": "书架", "/search": "搜索", "/sources": "书源", "/settings": "设置",
    "/me": "我的", "/reader": "阅读", "/setting": "桌面端设置"
  };
  const NAV = [
    { path: "/", label: "书架", icon: "shelf" },
    { path: "/search", label: "搜索", icon: "search" },
    { path: "/sources", label: "书源", icon: "source" },
    { path: "/settings", label: "设置", icon: "settings" },
    { path: "/me", label: "我的", icon: "user" }
  ];

  const RootApp = {
    name: "RootApp",
    setup() {
      const route = Vue.ref(parseRoute());
      let prev = route.value;
      const store = R.store;
      const dialogs = Object.keys(R.components).filter(n => n.indexOf("dlg-") === 0);
      const view = Vue.computed(() => VIEW_MAP[route.value] || "app-shelf");
      const isReader = Vue.computed(() => route.value === "/reader");
      const isNight = Vue.computed(() => store.config.themeType === "night");
      const showNetworkBanner = Vue.computed(() =>
        !isReader.value && store.ready && (!store.browserOnline || store.networkError)
      );
      const networkTitle = Vue.computed(() => {
        if (!store.browserOnline) return "当前离线";
        if (store.networkRetrying) return "正在重新连接后端";
        return "后端暂时无法连接";
      });
      const networkDescription = Vue.computed(() => {
        if (!store.browserOnline) return "正在使用已缓存的书架与阅读内容";
        if (store.networkRetrying) return "正在确认服务是否恢复，请稍候";
        return "当前内容已保留，恢复后可继续同步";
      });
      function onBrowserOffline() { R.setBrowserOnline(false); }
      function onBrowserOnline() {
        R.setBrowserOnline(true);
        R.checkConnection();
      }
      function retryConnection() { R.checkConnection(); }
  const lastRead = Vue.computed(() => {
    const list = (store.shelfBooks || []).filter((b) => b && (Number(b.durChapterTime) > 0 || b.durChapterTitle || Number(b.durChapterIndex) > 0));
    list.sort((a, b) => (Number(b.durChapterTime) || 0) - (Number(a.durChapterTime) || 0));
    return list[0] || null;
  });
      function onHash() {
        let p = parseRoute();
        if (!VIEW_MAP[p]) {
          p = "/";
          try { history.replaceState(null, "", "#/"); } catch (e) { location.hash = "#/"; }
        }
        if (p === prev) { if (p === "/reader") R.onReaderRoute(); return; }
        const wasReader = prev === "/reader";
        prev = p;
        route.value = p;
        document.title = (TITLES[p] || "Reader") + " · Reader";
        if (p === "/reader") R.onReaderRoute();
        else if (wasReader) R.leaveReader();
      }
      Vue.onMounted(async () => {
        window.addEventListener("hashchange", onHash);
        window.addEventListener("offline", onBrowserOffline);
        window.addEventListener("online", onBrowserOnline);
        document.title = (TITLES[route.value] || "Reader") + " · Reader";
        try {
          await R.init(false);
        } catch (e) { R.toast("初始化失败：" + R.errText(e), "error"); }
        if (!store.token && (!store.secureLoaded || store.secure)) store.showLogin = true;
        if (route.value === "/reader") R.onReaderRoute();
      });
      Vue.onBeforeUnmount(() => {
        window.removeEventListener("hashchange", onHash);
        window.removeEventListener("offline", onBrowserOffline);
        window.removeEventListener("online", onBrowserOnline);
      });
      return {
        route, view, store, dialogs, NAV, isReader, isNight, lastRead,
        showNetworkBanner, networkTitle, networkDescription, retryConnection, R, onHash
      };
    },
    template: `
    <div class="app-shell" :class="{ 'reader-mode': isReader, loading: !store.ready }">
      <template v-if="!store.ready">
        <div class="boot-screen">
          <div class="boot-logo">R</div>
          <p class="boot-text">正在加载书架…</p>
        </div>
      </template>
      <template v-else>
        <aside class="nav-rail" v-if="!isReader">
          <button type="button" class="rail-logo" aria-label="返回书架" @click="R.go('/')">
            <span class="rail-mark">书</span>
            <span class="rail-name">Reader</span>
          </button>
          <nav class="rail-nav" aria-label="主导航">
            <button v-for="n in NAV" :key="n.path" class="rail-item" :class="{ active: route === n.path }" :title="n.label" :aria-current="route === n.path ? 'page' : null" @click="R.go(n.path)">
              <r-icon :name="n.icon" :size="20" />
              <span>{{ n.label }}</span>
            </button>
          </nav>
          <div v-if="lastRead" class="rail-now" role="button" tabindex="0" :title="'继续阅读《' + lastRead.name + '》'" @click="R.openReader(lastRead)" @keydown.enter.prevent="R.openReader(lastRead)" @keydown.space.prevent="R.openReader(lastRead)">
            <span class="rail-now-label">继续阅读</span>
            <div class="rail-now-body">
              <div class="rail-now-cover"><r-cover :book="lastRead" /></div>
              <div class="rail-now-main">
                <b>{{ lastRead.name }}</b>
                <span>{{ lastRead.durChapterTitle || lastRead.latestChapterTitle || '从头开始' }}</span>
              </div>
            </div>
          </div>
          <div class="rail-foot">
            <button class="rail-item small-btn" :title="isNight ? '切换到日间' : '切换到夜间'" @click="R.toggleNight()">
              <r-icon :name="isNight ? 'sun' : 'moon'" :size="18" />
              <span>{{ isNight ? '日间' : '夜间' }}</span>
            </button>
            <button class="rail-version" type="button" title="检查离线缓存更新" @click="R.updateServiceWorker()">{{ store.version }}</button>
          </div>
        </aside>

        <main class="app-main" :class="{ 'no-rail': isReader }">
          <div v-if="showNetworkBanner" class="connection-banner" :class="{ offline: !store.browserOnline, retrying: store.networkRetrying }" role="status" aria-live="polite">
            <span class="connection-dot" aria-hidden="true"></span>
            <span class="connection-copy">
              <strong>{{ networkTitle }}</strong>
              <span>{{ networkDescription }}</span>
            </span>
            <button v-if="store.browserOnline" class="connection-retry" type="button" :disabled="store.networkRetrying" @click="retryConnection">{{ store.networkRetrying ? '连接中…' : '重试' }}</button>
            <span v-else class="connection-wait">恢复联网后自动重连</span>
          </div>
          <component :is="view" :key="route" />
        </main>

        <nav class="tabbar" v-if="!isReader" aria-label="底部导航">
          <button v-for="n in NAV" :key="n.path" class="tab-item" :class="{ active: route === n.path }" :aria-current="route === n.path ? 'page' : null" @click="R.go(n.path)">
            <r-icon :name="n.icon" :size="22" />
            <span>{{ n.label }}</span>
          </button>
          <button class="tab-item" @click="R.toggleNight()">
            <r-icon :name="isNight ? 'sun' : 'moon'" :size="22" />
            <span>{{ isNight ? '日间' : '夜间' }}</span>
          </button>
        </nav>
      </template>

      <r-feedback />
      <r-login />
      <r-editor />
      <r-image-viewer />
      <r-media-player />
      <component v-for="n in dialogs" :key="n" :is="n" />
    </div>`
  };

  const app = Vue.createApp(RootApp);
  app.config.globalProperties.R = R;
  Object.keys(R.components).forEach(function (name) {
    try { app.component(name, R.components[name]); } catch (e) { console.error("register component failed", name, e); }
  });
  app.mount("#app");
  R.__app = app;
  window.__readerReady = true;
  R.registerServiceWorker();
})();
