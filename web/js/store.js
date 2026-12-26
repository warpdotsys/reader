/* Reader 新前端 · 状态与配置（保持旧 localStorage 键名与服务端契约） */
(function () {
  "use strict";
  const R = window.R;
  const V = window.Vue;

  R.THEME_DEFS = [
    { label: "羊皮纸 0", body: { backgroundColor: "#eadfca", backgroundImage: "url(/static/themes/body_0.png)" }, content: { backgroundColor: "#fff", backgroundImage: "url(/static/themes/content_0.png)" }, popup: { backgroundColor: "#ede7da", backgroundImage: "url(/static/themes/popup_0.png)" } },
    { label: "纸纹 1", body: { backgroundColor: "#e7e1d3", backgroundImage: "url(/static/themes/body_1.png)" }, content: { backgroundColor: "#fffef9", backgroundImage: "url(/static/themes/content_1.png)" }, popup: { backgroundColor: "#efe9dc", backgroundImage: "url(/static/themes/popup_1.png)" } },
    { label: "浅绿 2", body: { backgroundColor: "#dce8d8", backgroundImage: "url(/static/themes/body_2.png)" }, content: { backgroundColor: "#f7fbf3", backgroundImage: "url(/static/themes/content_2.png)" }, popup: { backgroundColor: "#e6f0e0", backgroundImage: "url(/static/themes/popup_2.png)" } },
    { label: "青灰 3", body: { backgroundColor: "#dde3e6", backgroundImage: "url(/static/themes/body_3.png)" }, content: { backgroundColor: "#f6fafb", backgroundImage: "url(/static/themes/content_3.png)" }, popup: { backgroundColor: "#e6edf0", backgroundImage: "url(/static/themes/popup_3.png)" } },
    { label: "藕粉 4", body: { backgroundColor: "#ebcece" }, content: { backgroundColor: "#f5e4e4" }, popup: { backgroundColor: "#faeceb" } },
    { label: "暖沙 5", body: { backgroundColor: "#e9dcc4", backgroundImage: "url(/static/themes/body_5.png)" }, content: { backgroundColor: "#fbf4e6", backgroundImage: "url(/static/themes/content_5.png)" }, popup: { backgroundColor: "#f0e5d1", backgroundImage: "url(/static/themes/popup_5.png)" } },
    { label: "黑夜 6", body: { backgroundColor: "#121212", backgroundImage: "url(/static/themes/body_6.png)" }, content: { backgroundColor: "#171717", backgroundImage: "url(/static/themes/content_6.png)" }, popup: { backgroundColor: "#121212", backgroundImage: "url(/static/themes/popup_6.png)" } },
    { label: "素白 7", body: { backgroundColor: "#f7f7f7" }, content: { backgroundColor: "#ffffff" }, popup: { backgroundColor: "#f7f7f7" } }
  ];

  R.FONTS = [
    { label: "系统默认", family: "\"custom-system\", system-ui, -apple-system, \"PingFang SC\", \"Microsoft YaHei\", sans-serif" },
    { label: "黑体", family: "\"custom-ht\", \"reader-ht\", \"PingFang SC\", \"Microsoft YaHei\", sans-serif" },
    { label: "楷体", family: "\"custom-kt\", \"reader-kt\", \"KaiTi\", \"STKaiti\", serif" },
    { label: "宋体", family: "\"custom-st\", \"reader-st\", \"SimSun\", \"Songti SC\", serif" },
    { label: "仿宋", family: "\"custom-fs\", \"reader-fs\", \"FangSong\", \"STFangsong\", serif" },
    { label: "思源宋体", family: "\"Noto Serif SC\", \"Songti SC\", \"SimSun\", serif" }
  ];

  R.DEFAULT_CONFIG = {
    configDefaultType: "白天默认", name: "内置白天", customConfig: "内置白天",
    theme: 0, font: 0, chineseFont: "简体", fontSize: 18, fontWeight: 400,
    fontColor: "#262626", bodyColor: "#eadfca", contentColor: "#fff", popupColor: "#ede7da",
    themeType: "day", readMethod: "上下滑动", clickMethod: "自动", animateMSTime: 300,
    readWidth: 800, lineHeight: 1.8, paragraphSpace: 0.2,
    autoReadingMethod: "像素滚动", autoReadingPixel: 10, autoReadingLineTime: 1000,
    pageMode: "自适应", selectionAction: "操作弹窗", topPadding: 0, bottomPadding: 0,
    horizontalPadding: 0, epubMode: "iframe", chapterRequestTimeout: 10,
    quickKeyMode: "默认",
    quickKey: { ArrowUp: "上一页", ArrowDown: "下一页", ArrowLeft: "上一章", ArrowRight: "下一章", Escape: "返回", Space: "下半页", PageUp: "下一页", PageDown: "上一页", Home: "首页", End: "尾页" },
    autoTheme: true, pageType: "正常", keepScreenOn: true, customFontsMap: {}, customBGImgList: []
  };
  R.DEFAULT_NIGHT_CONFIG = Object.assign({}, R.DEFAULT_CONFIG, {
    name: "内置黑夜", configDefaultType: "黑夜默认", customConfig: "内置黑夜",
    theme: 6, font: 0, fontColor: "#c0c0c0", bodyColor: "#121212", contentColor: "#171717", popupColor: "#121212", themeType: "night"
  });
  R.DEFAULT_SHELF_CONFIG = { showBookGroup: -1, viewCate: "list", bookOrder: "durChapterTime", imageProxy: "noProxy", virtualOptimize: "yes" };
  /* 原版 3.2.14 的显示视图契约：list / column-3/4/5/6（列数）/ column-100/150/200（最小宽度 px） */
  R.SHELF_VIEWS = [
    { value: "list", label: "列表" },
    { value: "column-3", label: "网格3列" },
    { value: "column-4", label: "网格4列" },
    { value: "column-5", label: "网格5列" },
    { value: "column-6", label: "网格6列" },
    { value: "column-100", label: "网格(小)" },
    { value: "column-150", label: "网格(中)" },
    { value: "column-200", label: "网格(大)" }
  ];
  R.normalizeShelfConfig = function (cfg, fallback) {
    const out = Object.assign({}, fallback || R.DEFAULT_SHELF_CONFIG, cfg || {});
    let v = String(out.viewCate || "list");
    /* 旧版重构前端曾写入 grid；映射为原版「网格(中)」，排版与旧网格一致 */
    if (v === "grid") v = "column-150";
    if (!R.SHELF_VIEWS.some(function (x) { return x.value === v; })) v = "list";
    out.viewCate = v;
    let p = String(out.imageProxy || "noProxy");
    if (p === "proxy") p = "serverProxy";
    if (p !== "serverProxy") p = "noProxy";
    out.imageProxy = p;
    if (!out.bookOrder) out.bookOrder = "durChapterTime";
    if (out.showBookGroup == null) out.showBookGroup = -1;
    if (out.virtualOptimize !== "yes" && out.virtualOptimize !== "no") out.virtualOptimize = "yes";
    return out;
  };
  R.DEFAULT_SEARCH_CONFIG = { searchType: "multi", bookSourceGroup: "", bookSourceUrl: "", concurrentCount: 64, keepScreenOn: true, exactMatch: false };
  R.DEFAULT_SPEECH_CONFIG = { ttsType: "local", cacheTTSAudio: false, voiceName: "", speechRate: 1, speechPitch: 1 };
  R.DEFAULT_REPLACE_RULE = { name: "", pattern: "", replacement: "", scope: "", isRegex: false, isEnabled: true };
  R.DEFAULT_BOOKMARK = { bookName: "", bookAuthor: "", chapterIndex: 0, chapterPos: 0, chapterName: "", bookText: "", content: "" };

  const BUILTIN_GROUPS = [
    { groupId: -1, groupName: "全部", order: -10, show: true },
    { groupId: -2, groupName: "本地", order: -9, show: true },
    { groupId: -3, groupName: "音频", order: -8, show: true },
    { groupId: -4, groupName: "未分组", order: -7, show: true },
    { groupId: -5, groupName: "更新错误", order: -6, show: true }
  ];
  R.BUILTIN_GROUPS = BUILTIN_GROUPS;

  function initialApi() {
    const prefix = R.getCache("api_prefix");
    if (prefix) return String(prefix).replace(/\/+$/, "");
    return location.origin + location.pathname.replace(/index\.html?$/, "").replace(/\/+$/, "") + "/reader3";
  }

  const cachedSecureMode = R.getCache("known_secure");
  const hasCachedSecureMode = cachedSecureMode === true || cachedSecureMode === false;
  let sessionEpoch = 0;
  const store = V.reactive({
    ready: false,
    connected: false,
    browserOnline: typeof navigator === "undefined" || navigator.onLine !== false,
    networkError: false,
    networkRetrying: false,
    token: R.getCache("api_token") || "",
    api: initialApi(),
    showLogin: false,
    userInfo: null,
    secure: cachedSecureMode === true,
    secureLoaded: hasCachedSecureMode,
    secureKey: "",
    isManagerMode: false,
    userNS: "default",
    userList: [],
    showManagerMode: false,
    config: Object.assign({}, R.DEFAULT_CONFIG),
    customConfigList: [],
    shelfConfig: Object.assign({}, R.DEFAULT_SHELF_CONFIG),
    searchConfig: Object.assign({}, R.DEFAULT_SEARCH_CONFIG),
    speechVoiceConfig: Object.assign({}, R.DEFAULT_SPEECH_CONFIG),
    filterRules: [],
    httpTTS: [],
    txtTocRules: [],
    bookGroups: [],
    shelfBooks: [],
    bookSources: [],
    rssSources: [],
    bookmarks: [],
    readingBook: null,
    recent: null,
    failureSources: [],
    failureIncludeTimeout: false,
    miniInterface: window.innerWidth <= 750,
    version: "v3.2.29"
  });
  R.store = store;

  R.setBrowserOnline = function (online) {
    store.browserOnline = online !== false;
    if (!store.browserOnline) {
      store.networkError = true;
      store.connected = false;
    }
    return store.browserOnline;
  };
  R.markNetworkFailure = function () {
    store.networkError = true;
    store.connected = false;
  };
  R.markNetworkSuccess = function () {
    store.networkError = false;
    store.connected = true;
  };
  R.checkConnection = async function () {
    if (store.networkRetrying) return false;
    R.setBrowserOnline(typeof navigator === "undefined" || navigator.onLine !== false);
    if (!store.browserOnline) return false;
    store.networkRetrying = true;
    try {
      const res = await R.fetchUserInfo();
      if (!res || res.isSuccess === false) {
        return false;
      }
      R.markNetworkSuccess();
      if (store.ready && (!store.secure || store.token)) {
        try { await R.loadBookshelf(false); } catch (e) {}
        if (!store.networkError && !store.bookSources.length) {
          try {
            const sources = await R.loadBookSources(true);
            if (sources && sources.isSuccess) store.bookSources = sources.data || [];
          } catch (e) {}
        }
      }
      return !store.networkError;
    } finally {
      store.networkRetrying = false;
    }
  };

  R.currentUserName = function () {
    if (store.isManagerMode) return store.userNS || "default";
    /* 公开运行模式固定使用 default，旧 token 不能把缓存命名空间带到新用户。 */
    if (store.secureLoaded && !store.secure) return "default";
    if (store.userInfo && store.userInfo.username) return store.userInfo.username;
    if (store.token) return String(store.token).split(":")[0];
    return "default";
  };

  function invalidateUserData() {
    sessionEpoch++;
    R._shelfLoadSeq = (R._shelfLoadSeq || 0) + 1;
    if (serverSaveTimer) { clearTimeout(serverSaveTimer); serverSaveTimer = null; }
    [
      "filterRules", "httpTTS", "txtTocRules", "bookGroups", "shelfBooks",
      "bookSources", "rssSources", "bookmarks", "failureSources"
    ].forEach(function (key) { store[key] = []; });
    store.readingBook = null;
    store.recent = null;
    store.failureIncludeTimeout = false;
    (R.__sessionResetHooks || []).forEach(function (fn) { try { fn(); } catch (e) {} });
  }
  R.invalidateUserData = invalidateUserData;

  R.resetSessionState = function (options) {
    const preserveSecurity = !!(options && options.preserveSecurity);
    const previousSecurity = { secure: store.secure, secureLoaded: store.secureLoaded };
    invalidateUserData();
    store.token = "";
    store.userInfo = null;
    if (preserveSecurity && previousSecurity.secureLoaded) {
      /* 注销只结束账号会话，不改变当前实例是否需要登录。 */
      store.secure = previousSecurity.secure;
      store.secureLoaded = true;
      R.setCache("known_secure", store.secure);
    } else {
      store.secure = false;
      store.secureLoaded = false;
      R.removeCache("known_secure");
    }
    store.secureKey = "";
    store.isManagerMode = false;
    store.userNS = "default";
    store.userList = [];
    store.showManagerMode = false;
    store.showLogin = false;
    store.connected = false;
  };
  R.onSessionReset = function (fn) {
    if (typeof fn !== "function") return function () {};
    const hooks = R.__sessionResetHooks || (R.__sessionResetHooks = []);
    hooks.push(fn);
    return function () {
      const index = hooks.indexOf(fn);
      if (index >= 0) hooks.splice(index, 1);
    };
  };
  R.sessionGeneration = function () {
    return sessionEpoch;
  };
  R.isSessionCurrent = function (epoch) {
    return epoch === sessionEpoch;
  };

  R.clearResponseCaches = async function () {
    const categories = ["bookSourceList", "rssSources", "chapterList", "chapterContent", "ttsData", "other"];
    for (const category of categories) {
      try { await R.clearCacheByKey(category); } catch (e) {}
    }
  };

  R.applyPageMode = function () {
    const mode = store.config.pageMode || "自适应";
    const narrow = typeof window !== "undefined" && Number(window.innerWidth) <= 750;
    store.miniInterface = mode === "手机模式" || (mode === "自适应" && narrow);
    try {
      document.documentElement.classList.toggle("mini-interface", store.miniInterface);
      if (document.body) document.body.classList.toggle("mini-interface", store.miniInterface);
    } catch (e) {}
  };

  R.applyPageTypeClass = function () {
    const kindle = store.config.pageType === "Kindle";
    try {
      document.documentElement.classList.toggle("kindle-page", kindle);
      if (document.body) document.body.classList.toggle("kindle-page", kindle);
    } catch (e) {}
  };

  R.applyThemeClass = function () {
    const night = store.config.themeType === "night";
    try {
      document.documentElement.classList.toggle("night", night);
      document.documentElement.style.colorScheme = night ? "dark" : "light";
      const meta = document.querySelector('meta[name="theme-color"]');
      if (meta) meta.setAttribute("content", night ? "#171614" : "#faf9f6");
    } catch (e) {}
    R.applyPageMode();
    R.applyPageTypeClass();
  };

  /* ---------- 配置读写 ---------- */
  function normalizeConfig(cfg, fallback) {
    const base = Object.assign({}, fallback || R.DEFAULT_CONFIG);
    const out = Object.assign(base, cfg || {});
    out.quickKey = Object.assign({}, (fallback || R.DEFAULT_CONFIG).quickKey, (cfg && cfg.quickKey) || {});
    if (out.fontWeight == null) out.fontWeight = 400;
    if (!out.quickKeyMode) out.quickKeyMode = "默认";
    if (out.configDefaultType === "自定义白天") out.configDefaultType = "白天默认";
    else if (out.configDefaultType === "自定义黑夜") out.configDefaultType = "黑夜默认";
    if (out.configDefaultType !== "" && out.configDefaultType !== "白天默认" && out.configDefaultType !== "黑夜默认") {
      out.configDefaultType = out.themeType === "night" ? "黑夜默认" : "白天默认";
    }
    if (out.pageMode === "Kindle") {
      out.pageType = "Kindle";
      out.pageMode = "手机模式";
    } else if (out.pageMode === "正常") {
      out.pageMode = "自适应";
    } else if (out.pageMode !== "手机模式") {
      out.pageMode = "自适应";
    }
    out.pageType = out.pageType === "Kindle" ? "Kindle" : "正常";
    if (["下一页", "自动", "不翻页", "固定模式"].indexOf(out.clickMethod) < 0) {
      const legacy = {
        "点击左边上一页": "固定模式",
        "点击中间显示菜单": "不翻页",
        "点击右边下一页": "固定模式",
        "轻触翻页": "下一页"
      };
      out.clickMethod = legacy[out.clickMethod] || "自动";
    }
    if (out.selectionAction === "关闭") out.selectionAction = "忽略";
    else if (out.selectionAction === "过滤弹窗") out.selectionAction = "操作弹窗";
    if (["操作弹窗", "忽略"].indexOf(out.selectionAction) < 0) out.selectionAction = "操作弹窗";
    /* 兼容原 JAR 3.2.14 保存/方案中的旧枚举行；对外仍沿用当前设置页文案。 */
    if (out.autoReadingMethod === "段落滚动") out.autoReadingMethod = "按行";
    if (["像素滚动", "按行"].indexOf(out.autoReadingMethod) < 0) out.autoReadingMethod = "像素滚动";
    if (out.chineseFont === "繁体") out.chineseFont = "繁體";
    else if (out.chineseFont === "原文") out.chineseFont = "原文字";
    if (["简体", "繁體", "原文字"].indexOf(out.chineseFont) < 0) out.chineseFont = "简体";
    /* 原版 Wake Lock 契约：字段缺失时按“开”处理，只有显式 false 才关闭。 */
    if (out.keepScreenOn == null) out.keepScreenOn = true;
    if (!out.customFontsMap || typeof out.customFontsMap !== "object" || Array.isArray(out.customFontsMap)) out.customFontsMap = {};
    if (!Array.isArray(out.customBGImgList)) out.customBGImgList = [];
    return out;
  }

  R.normalizeConfig = normalizeConfig;

  if (typeof window !== "undefined" && !R.__pageModeResizeBound) {
    R.__pageModeResizeBound = true;
    window.addEventListener("resize", function () {
      try { R.applyPageMode(); } catch (e) {}
    });
  }

  R.loadLocalState = function () {
    const savedCfg = R.getCache("config");
    const scheme = R.getCache("customConfigList");
    let list = Array.isArray(scheme) && scheme.length ? scheme.map(function (c) { return normalizeConfig(c, c && c.themeType === "night" ? R.DEFAULT_NIGHT_CONFIG : R.DEFAULT_CONFIG); }) : [];
    if (!list.length) {
      list = [Object.assign({}, R.DEFAULT_CONFIG), Object.assign({}, R.DEFAULT_NIGHT_CONFIG)];
    } else {
      if (!list.some(function (c) { return c.name === "内置白天"; })) list.unshift(Object.assign({}, R.DEFAULT_CONFIG));
      if (!list.some(function (c) { return c.name === "内置黑夜"; })) list.push(Object.assign({}, R.DEFAULT_NIGHT_CONFIG));
    }
    store.customConfigList = list;
    store.config = normalizeConfig(savedCfg, R.DEFAULT_CONFIG);
    const sc = R.getCache("shelfConfig");
    /* 兼容原版 3.2.14 的列网格 / 图片代理配置值，并保留旧重构值 grid、proxy */
    store.shelfConfig = R.normalizeShelfConfig(sc, R.DEFAULT_SHELF_CONFIG);
    const searchCfg = R.getCache("searchConfig");
    store.searchConfig = Object.assign({}, R.DEFAULT_SEARCH_CONFIG, searchCfg || {});
    const speech = R.getCache("speechVoiceConfig");
    store.speechVoiceConfig = Object.assign({}, R.DEFAULT_SPEECH_CONFIG, speech || {});
    const fr = R.getCache("filterRules");
    if (Array.isArray(fr)) store.filterRules = fr;
    R.restoreCustomFonts(store.config);
    R.applyThemeClass();
    /* 仅对明确开启 autoTheme 的新配置自动切方案；旧版缺失该字段的配置保持原样，避免启动时被默认方案覆盖字体/字号。 */
    if (!savedCfg || typeof savedCfg !== "object" || savedCfg.autoTheme === true) R.autoSetTheme();
    R.loadRecent();
  };

  R.loadRecent = function () {
    try {
      store.recent = R.getCache(R.currentUserName() + "@readingRecent") || null;
    } catch (e) { store.recent = null; }
  };

  let serverSaveTimer = null;
  R.scheduleServerConfigSave = function () {
    if (!store.connected || R.getCache("notAutoSync")) return;
    clearTimeout(serverSaveTimer);
    serverSaveTimer = setTimeout(function () {
      R.syncUserConfig(true).catch(function () {});
    }, 1200);
  };

  R.persistConfig = function () {
    R.setCache("config", store.config);
    R.setCache("customConfigList", store.customConfigList);
    R.persistShelfConfig();
    R.applyThemeClass();
  };

  R.persistShelfConfig = function () { R.setCache("shelfConfig", store.shelfConfig); };
  R.persistSearchConfig = function () {
    R.setCache("searchConfig", store.searchConfig);
    R.scheduleServerConfigSave();
  };
  R.persistSpeechConfig = function () {
    R.setCache("speechVoiceConfig", store.speechVoiceConfig);
    R.scheduleServerConfigSave();
  };

  function syncCurrentScheme(next) {
    const idx = store.customConfigList.findIndex(function (c) { return c.name === next.customConfig; });
    if (idx < 0) return;
    const m = Object.assign({}, store.customConfigList[idx], next);
    m.name = store.customConfigList[idx].name;
    m.configDefaultType = store.customConfigList[idx].configDefaultType;
    store.customConfigList.splice(idx, 1, m);
    R.setCache("customConfigList", store.customConfigList);
  }

  R.setConfig = function (patch, quiet) {
    const changes = patch || {};
    const next = normalizeConfig(Object.assign({}, store.config, changes), store.config);
    if (!("themeType" in changes) && ("theme" in changes)) {
      if (next.theme === 6) next.themeType = "night";
      else if (typeof next.theme === "number") next.themeType = "day";
    }
    if (next.theme === 6) next.themeType = "night";
    const defaultTypeChanged = Object.prototype.hasOwnProperty.call(changes, "configDefaultType");
    store.config = next;
    R.restoreCustomFonts(store.config);
    if (defaultTypeChanged) {
      store.customConfigList.forEach(function (c) {
        if (c.name === next.customConfig) c.configDefaultType = next.configDefaultType;
        else if (next.configDefaultType && c.configDefaultType === next.configDefaultType) c.configDefaultType = "";
      });
      R.setCache("customConfigList", store.customConfigList);
    }
    /* 同步到当前方案 */
    syncCurrentScheme(next);
    R.setCache("config", store.config);
    R.setCache("customConfigList", store.customConfigList);
    R.applyThemeClass();
    R.scheduleServerConfigSave();
    /*
     * 只有用户单独切换“自动切换主题”时才立即跟随系统。
     * 恢复默认/切换日夜时会携带整份默认配置，不能把其中的 autoTheme 当成一次新启用，
     * 否则手动选择的日间主题会被系统深色立即改回夜间。
     */
    const autoThemeToggle = Object.keys(changes).length === 1 &&
      Object.prototype.hasOwnProperty.call(changes, "autoTheme");
    if (!quiet && autoThemeToggle && next.autoTheme) {
      try { R.autoSetTheme(); } catch (e) {}
    }
    if (!quiet && R.onConfigChange) {
      try { R.onConfigChange(); } catch (e) {}
    }
  };

  R.applyScheme = function (name) {
    const c = store.customConfigList.find(function (x) { return x.name === name; });
    if (!c) return;
    const next = normalizeConfig(c, R.DEFAULT_CONFIG);
    next.customConfig = c.name;
    store.config = next;
    R.restoreCustomFonts(store.config);
    R.setCache("customConfigList", store.customConfigList);
    R.setCache("config", store.config);
    R.applyThemeClass();
    R.scheduleServerConfigSave();
    if (R.onConfigChange) { try { R.onConfigChange(); } catch (e) {} }
  };

  R.newScheme = function (name) {
    const n = (name || "").trim();
    if (!n) { R.toast("请输入方案名称", "error"); return; }
    if (store.customConfigList.some(function (c) { return c.name === n; })) { R.toast("已有同名方案", "error"); return; }
    const c = Object.assign({}, store.config, {
      name: n,
      configDefaultType: "",
      customConfig: n
    });
    store.customConfigList.push(c);
    R.applyScheme(n);
  };

  R.deleteScheme = async function (name) {
    if (name === "内置白天" || name === "内置黑夜") { R.toast("内置方案不能删除", "error"); return false; }
    const ok = await R.confirm("确认删除自定义方案「" + name + "」吗?", "删除方案", { danger: true });
    if (!ok) return false;
    const i = store.customConfigList.findIndex(function (c) { return c.name === name; });
    if (i >= 0) store.customConfigList.splice(i, 1);
    R.setCache("customConfigList", store.customConfigList);
    if (store.config.customConfig === name) R.applyScheme("内置白天");
    else R.scheduleServerConfigSave();
    return true;
  };

  /* 夜间切换：保留白天方案，回来时恢复 */
  R.toggleNight = function () {
    const cur = store.config;
    if (cur.themeType !== "night") {
      store.__lastDayConfig = Object.assign({}, cur);
      R.setCache("__lastDayConfig", store.__lastDayConfig);
      const nightScheme = store.customConfigList.find(function (c) { return c.themeType === "night"; });
      if (nightScheme && nightScheme.name !== "内置黑夜") {
        R.applyScheme(nightScheme.name);
      } else {
        R.setConfig(Object.assign({}, R.DEFAULT_NIGHT_CONFIG, { customConfig: "内置黑夜", themeType: "night", theme: 6 }));
      }
    } else {
      const last = store.__lastDayConfig || R.getCache("__lastDayConfig");
      if (last && last.themeType !== "night") {
        store.config = normalizeConfig(last, R.DEFAULT_CONFIG);
        R.restoreCustomFonts(store.config);
        R.setCache("config", store.config);
        R.applyThemeClass();
        R.scheduleServerConfigSave();
        if (R.onConfigChange) { try { R.onConfigChange(); } catch (e) {} }
      } else {
        R.setConfig(Object.assign({}, R.DEFAULT_CONFIG, { customConfig: "内置白天", theme: 0, themeType: "day" }));
      }
    }
  };

  /* 原版自动主题：跟随系统深浅色选择默认白天/黑夜方案。自动切换只写本地缓存，不额外触发服务端配置保存。 */
  R.autoSetTheme = function () {
    if (!store.config.autoTheme) return false;
    if (typeof window === "undefined" || typeof window.matchMedia !== "function") return false;
    let dark = false;
    try { dark = !!window.matchMedia("(prefers-color-scheme: dark)").matches; } catch (e) { return false; }
    const want = dark ? "黑夜默认" : "白天默认";
    const scheme = (store.customConfigList || []).find(function (c) { return c && c.configDefaultType === want; });
    if (!scheme) return false;
    if (store.config.customConfig === scheme.name && store.config.themeType === (dark ? "night" : "day")) return true;
    const next = normalizeConfig(Object.assign({}, store.config, scheme, { customConfig: scheme.name }), store.config);
    next.autoTheme = true;
    /* 原版方案对象不含页面类型/常亮/自定义字体背景等附加字段，自动换方案时必须保留。 */
    ["pageType", "keepScreenOn", "customFontsMap", "customFontName", "customBGImgList", "contentBGImg"].forEach(function (key) {
      if (store.config[key] !== undefined) next[key] = store.config[key];
    });
    store.config = next;
    R.restoreCustomFonts(store.config);
    R.setCache("config", store.config);
    R.applyThemeClass();
    if (R.onConfigChange) { try { R.onConfigChange(); } catch (e) {} }
    return true;
  };

  if (typeof window !== "undefined" && typeof window.matchMedia === "function" && !R.__autoThemeMediaBound) {
    R.__autoThemeMediaBound = true;
    try {
      const mq = window.matchMedia("(prefers-color-scheme: dark)");
      const onSystemThemeChange = function () {
        if (!store.config.autoTheme) return;
        try { R.autoSetTheme(); } catch (e) {}
      };
      if (mq.addEventListener) mq.addEventListener("change", onSystemThemeChange);
      else if (mq.addListener) mq.addListener(onSystemThemeChange);
      R.__autoThemeMediaQuery = mq;
    } catch (e) {}
  }

  R.setPageType = function (type) {
    const nextType = type === "Kindle" ? "Kindle" : "正常";
    if (store.config.pageType === nextType) return;
    const prev = Object.assign({}, store.config);
    let next;
    if (nextType === "Kindle") {
      R.setCache("lastNormalConfig", prev);
      const saved = R.getCache("lastKindleConfig");
      const preset = saved && typeof saved === "object" && !Array.isArray(saved) ? saved : {
        animateMSTime: 0,
        fontSize: Math.min(Number(prev.fontSize) || 18, 20),
        theme: 7,
        fontColor: "#262626",
        readMethod: "左右滑动",
        selectionAction: "忽略",
        pageMode: "手机模式"
      };
      const merged = Object.assign({}, prev, preset, { pageType: "Kindle" });
      /* 页面类型切换只应用 Kindle/Normal 预设，不把之前使用过的方案身份带回当前方案。 */
      merged.customConfig = prev.customConfig;
      merged.name = prev.name;
      merged.configDefaultType = prev.configDefaultType;
      next = normalizeConfig(merged, prev);
    } else {
      R.setCache("lastKindleConfig", prev);
      const saved = R.getCache("lastNormalConfig");
      next = normalizeConfig(Object.assign({}, prev, saved && typeof saved === "object" && !Array.isArray(saved) ? saved : {}, { pageType: "正常" }), prev);
    }
    if (next.theme === 6) next.themeType = "night";
    else if (typeof next.theme === "number") next.themeType = "day";
    store.config = next;
    syncCurrentScheme(next);
    R.restoreCustomFonts(store.config);
    R.setCache("config", store.config);
    R.setCache("customConfigList", store.customConfigList);
    R.applyThemeClass();
    R.scheduleServerConfigSave();
    if (R.onConfigChange) {
      try { R.onConfigChange(); } catch (e) {}
    }
  };

  R.resetConfig = async function () {
    const ok = await R.confirm("确认把当前阅读配置恢复为默认值吗?", "重置配置", { danger: true });
    if (!ok) return false;
    const base = store.config.themeType === "night" ? R.DEFAULT_NIGHT_CONFIG : R.DEFAULT_CONFIG;
    R.setConfig(Object.assign({}, base, {
      customConfig: base.name, autoTheme: store.config.autoTheme, pageType: store.config.pageType,
      quickKeyMode: store.config.quickKeyMode
    }));
    return true;
  };

  R.setFilterRules = function (list, silent) {
    store.filterRules = Array.isArray(list) ? list : [];
    R.setCache("filterRules", store.filterRules);
    if (!silent) R.scheduleServerConfigSave();
  };

  R.setShelfConfig = function (patch) {
    store.shelfConfig = R.normalizeShelfConfig(Object.assign({}, store.shelfConfig, patch || {}), R.DEFAULT_SHELF_CONFIG);
    R.persistShelfConfig();
  };
  R.setSearchConfig = function (patch) {
    store.searchConfig = Object.assign({}, store.searchConfig, patch || {});
    R.persistSearchConfig();
  };
  R.setSpeechConfig = function (patch) {
    store.speechVoiceConfig = Object.assign({}, store.speechVoiceConfig, patch || {});
    R.persistSpeechConfig();
  };

  /* 字体加载（用户上传字体） */
  R.loadFont = function (fontName, fontUrl) {
    if (!fontName || !fontUrl) return;
    let el = document.getElementById("custom-font-" + fontName);
    if (!el) {
      el = document.createElement("style");
      el.id = "custom-font-" + fontName;
      document.head.appendChild(el);
    }
    el.textContent = "@font-face{font-family:'" + String(fontName).replace(/'/g, "") + "';src:url('" + fontUrl + "');font-display:swap;}";
  };
  R.restoreCustomFonts = function (cfg) {
    const map = cfg && cfg.customFontsMap;
    if (!map || typeof map !== "object") return;
    Object.keys(map).forEach(function (name) {
      const url = map[name];
      if (name && typeof url === "string" && url) R.loadFont(name, url);
    });
  };
  R.removeFont = function (fontName) {
    const el = document.getElementById("custom-font-" + fontName);
    if (el) el.remove();
  };

  /* ---------- 用户配置备份 / 恢复（与服务端一致） ---------- */
  R.syncUserConfig = async function (silent, skipConfirm) {
    const epoch = sessionEpoch;
    if (!skipConfirm && !silent) {
      const ok = await R.confirm("确认要备份当前终端的阅读配置、书架设置、搜索设置、自定义配置方案、朗读配置吗?", "备份我的配置");
      if (!ok || epoch !== sessionEpoch) return false;
    }
    const userConfig = {};
    ["config", "shelfConfig", "searchConfig", "customConfigList", "speechVoiceConfig"].forEach(function (k) {
      const v = R.getCache(k);
      if (v !== null && v !== undefined) userConfig[k] = v;
    });
    try {
      await R.http.post("/saveUserConfig", userConfig, {}, { silent: true });
      if (epoch !== sessionEpoch) return false;
      if (!silent) R.toast("备份配置成功", "success");
      return true;
    } catch (e) {
      if (epoch !== sessionEpoch) return false;
      if (!silent) R.toast("备份配置失败：" + R.errText(e), "error");
      else throw e;
      return false;
    }
  };

  R.restoreUserConfig = async function (silent) {
    const epoch = sessionEpoch;
    if (!silent) {
      const ok = await R.confirm("确认要从备份文件中恢复当前终端的阅读配置、书架设置、搜索设置、自定义配置方案、朗读方案吗?", "同步我的配置");
      if (!ok || epoch !== sessionEpoch) return false;
    }
    try {
      const res = await R.http.get("/getUserConfig", {}, { silent: true });
      if (epoch !== sessionEpoch) return false;
      const data = res.data || {};
      for (const key in data) {
        if (!Object.prototype.hasOwnProperty.call(data, key)) continue;
        if (key === "@updateTime") continue;
        if (["config", "shelfConfig", "searchConfig", "customConfigList", "speechVoiceConfig"].includes(key)) {
          R.setCache(key, data[key]);
        }
      }
      R.loadLocalState();
      if (R.onConfigChange) { try { R.onConfigChange(); } catch (e) {} }
      if (!silent) R.toast("同步配置成功", "success");
      return true;
    } catch (e) {
      if (epoch !== sessionEpoch) return false;
      if (!silent) R.toast("同步配置失败：" + R.errText(e), "error");
      return false;
    }
  };

  /* ---------- 数据加载器（network-first / cache-first） ---------- */
  function cacheKey(name) {
    return "localCache@" + name + "@" + R.currentUserName();
  }
  async function networkFirst(name, params, fetcher, opts) {
    const key = cacheKey(name);
    const epoch = sessionEpoch;
    try {
      const res = await fetcher();
      if (epoch !== sessionEpoch) return null;
      if (res && res.isSuccess) {
        await R.cacheStore.set(key, res);
        if (epoch !== sessionEpoch) return null;
      }
      return res;
    } catch (e) {
      if (epoch !== sessionEpoch) return null;
      const cached = await R.cacheStore.get(key);
      if (epoch !== sessionEpoch) return null;
      if (cached && cached.isSuccess) {
        const out = Object.assign({}, cached, { __fromCache: true });
        return out;
      }
      throw e;
    }
  }
  async function cacheFirst(name, params, fetcher, refresh, opts) {
    const key = cacheKey(name);
    const epoch = sessionEpoch;
    if (!refresh) {
      const cached = await R.cacheStore.get(key);
      if (cached && cached.isSuccess) {
        if (epoch !== sessionEpoch) return null;
        const localCached = Object.assign({}, cached, { __fromCache: true });
        /* 后台静默更新 */
        fetcher().then(function (res) {
          if (epoch === sessionEpoch && res && res.isSuccess) R.cacheStore.set(key, res);
        }).catch(function () {});
        return localCached;
      }
    }
    try {
      const res = await fetcher();
      if (epoch !== sessionEpoch) return null;
      if (res && res.isSuccess) {
        await R.cacheStore.set(key, res);
        if (epoch !== sessionEpoch) return null;
      }
      return res;
    } catch (e) {
      if (epoch !== sessionEpoch) return null;
      const cached = await R.cacheStore.get(key);
      if (epoch !== sessionEpoch) return null;
      if (cached && cached.isSuccess) return Object.assign({}, cached, { __fromCache: true });
      throw e;
    }
  }

  R.loadBookshelf = async function (refresh) {
    const cacheKeyName = cacheKey("getBookshelf");
    const seq = (R._shelfLoadSeq || 0) + 1;
    R._shelfLoadSeq = seq;
    const epoch = sessionEpoch;
    async function fetchShelf(doRefresh, timeout) {
      return R.http.get("/getBookshelf", { refresh: doRefresh ? 1 : 0 }, { timeout: timeout, silent: true });
    }
    try {
      let res;
      if (refresh) {
        try {
          // 刷新会触发后端联网检查更新，可能很慢；给较宽的时间，失败则退回普通读取
          res = await fetchShelf(true, 300000);
        } catch (eRefresh) {
          if (seq !== R._shelfLoadSeq) return false;
          res = await fetchShelf(false, 30000);
          R.toast("刷新书籍信息超时，已改为读取当前书架", "info");
        }
      } else {
        res = await fetchShelf(false, 30000);
      }
      if (epoch !== sessionEpoch) return false;
      if (res && res.isSuccess) {
        /* 慢刷新若晚于更新的加载返回，不得用旧快照覆盖当前书架或缓存。 */
        if (seq !== R._shelfLoadSeq) return false;
        store.shelfBooks = res.data || [];
        await R.cacheStore.set(cacheKeyName, res);
        if (epoch !== sessionEpoch || seq !== R._shelfLoadSeq) return false;
        store.connected = true;
        return true;
      }
      throw new Error((res && res.errorMsg) || "加载书架失败");
    } catch (e) {
      if (epoch !== sessionEpoch) return false;
      if (seq !== R._shelfLoadSeq) return false;
      const cached = await R.cacheStore.get(cacheKeyName);
      if (epoch !== sessionEpoch || seq !== R._shelfLoadSeq) return false;
      if (cached && cached.isSuccess) {
        store.shelfBooks = cached.data || [];
        if (refresh) R.notifyRetry("刷新书籍信息失败", "后端没有响应，现在显示的是上次缓存的数据", function () { R.loadBookshelf(true); });
        return false;
      }
      store.connected = false;
      if (refresh) R.notifyRetry("书架加载失败", e, function () { R.loadBookshelf(true); });
      throw e;
    }
  };

  R.loadBookSources = async function (refresh) {
    try {
      return await networkFirst("bookSourceList", null, function () {
        return R.http.get("/getBookSources", { simple: 1 }, { timeout: 60000, silent: true, onRetry: function () { R.loadBookSources(true); } });
      });
    } catch (e) {
      R.notifyRetry("书源列表加载失败", e, function () { R.loadBookSources(true); });
      throw e;
    }
  };

  R.loadBookGroups = async function (refresh) {
    try {
      const res = await cacheFirst("bookGroup", null, function () {
        return R.http.get("/getBookGroups", {}, { silent: true, onRetry: function () { R.loadBookGroups(true); } });
      }, refresh);
      if (res && res.isSuccess) store.bookGroups = res.data || [];
    } catch (e) {
      R.notifyRetry("分组列表加载失败", e, function () { R.loadBookGroups(true); });
    }
  };

  R.loadRssSources = async function (refresh) {
    try {
      const res = await cacheFirst("rssSources", null, function () {
        return R.http.get("/getRssSources", { simple: 1 }, { silent: true });
      }, refresh);
      if (res && res.isSuccess) store.rssSources = res.data || [];
    } catch (e) { R.toast("加载 RSS 订阅列表失败：" + R.errText(e), "error"); }
  };

  R.writeListCache = async function (name, data) {
    try {
      await R.cacheStore.set(cacheKey(name), { isSuccess: true, data: R.clone(data) });
    } catch (e) {}
  };

  R.loadReplaceRules = async function (refresh) {
    const epoch = sessionEpoch;
    try {
      const res = await networkFirst("replaceRule", null, function () {
        return R.http.get("/getReplaceRules", {}, { silent: true });
      });
      if (epoch !== sessionEpoch) return;
      if (res && res.isSuccess && Array.isArray(res.data)) {
        store.filterRules = res.data;
        R.setCache("filterRules", res.data);
      } else if (!res || !res.isSuccess) {
        const local = R.getCache("filterRules");
        if (Array.isArray(local)) store.filterRules = local;
      }
    } catch (e) {
      if (epoch !== sessionEpoch) return;
      const local = R.getCache("filterRules");
      if (Array.isArray(local)) store.filterRules = local;
    }
  };

  R.loadBookmarks = async function (refresh) {
    try {
      const res = await networkFirst("bookmark", null, function () {
        return R.http.get("/getBookmarks", {}, { silent: true });
      });
      if (res && res.isSuccess) store.bookmarks = res.data || [];
    } catch (e) {}
  };

  R.loadHttpTTS = async function (refresh) {
    try {
      const res = await cacheFirst("httpTTSList", null, function () {
        return R.http.get("/httpTTS/list", {}, { silent: true });
      }, refresh);
      if (res && res.isSuccess) {
        store.httpTTS = res.data || [];
        const cfg = store.speechVoiceConfig;
        if (cfg.ttsType === "httpTTS" && cfg.voiceName && !store.httpTTS.some(function (x) { return x.name === cfg.voiceName; })) {
          R.setSpeechConfig({ ttsType: "local", voiceName: "" });
        }
      }
    } catch (e) {}
  };

  R.loadTxtTocRules = async function () {
    try {
      const res = await cacheFirst("txtTocRules", null, function () {
        return R.http.get("/getTxtTocRules", {}, { silent: true });
      });
      if (res && res.isSuccess) store.txtTocRules = res.data || [];
    } catch (e) {}
  };

  R.fetchUserInfo = async function () {
    const epoch = sessionEpoch;
    try {
      const res = await R.http.get("/getUserInfo", {}, { silent: true });
      if (epoch !== sessionEpoch) return null;
      if (res && res.data && typeof res.data === "object" && !Array.isArray(res.data)) {
        store.connected = true;
        store.secureLoaded = true;
        store.secure = !!res.data.secure;
        R.setCache("known_secure", store.secure);
        if (res.data.secure && res.data.secureKey) store.showManagerMode = true;
        if (res.data.userInfo) {
          store.userInfo = res.data.userInfo;
          if (!store.isManagerMode) store.userNS = res.data.userInfo.username || "default";
        }
        if (Array.isArray(res.data.fonts)) store.serverFonts = res.data.fonts;
      }
      return res;
    } catch (e) {
      return null;
    }
  };

  R.init = async function (refresh, forceSources) {
    const epoch = sessionEpoch;
    await R.fetchUserInfo();
    if (epoch !== sessionEpoch) return;
    /*
     * secure=false 是原版公开运行模式：没有登录令牌也必须继续加载书架。
     * secure=true 且未登录时停在登录页；服务暂时不可达且无令牌时沿用保守的
     * 登录提示，避免离线状态误把受保护实例当公开实例。
     */
    if (!store.token && (!store.secureLoaded || store.secure)) {
      store.ready = true;
      return;
    }
    R.loadLocalState();
    const jobs = [
      R.loadBookshelf(refresh).catch(function () {}),
      R.loadBookGroups(refresh),
      R.loadRssSources(refresh),
      R.loadReplaceRules(refresh),
      R.loadBookmarks(refresh),
      R.loadHttpTTS(refresh),
      R.loadTxtTocRules()
    ];
    if (refresh || forceSources || !store.bookSources.length) {
      jobs.push(R.loadBookSources(refresh || forceSources).then(function (res) {
        if (res && res.isSuccess) store.bookSources = res.data || [];
      }).catch(function () {}));
    }
    await Promise.all(jobs);
    if (epoch === sessionEpoch) store.ready = true;
  };

  /* ---------- 登录 / 登出 ---------- */
  R.doLogin = async function (form, remember, isLogin) {
    const epoch = sessionEpoch;
    const payload = {
      username: (form.username || "").trim(),
      password: form.password || "",
      code: form.code || "",
      isLogin: isLogin !== false
    };
    const res = await R.http.post("/login", payload, {}, { silent: true });
    if (epoch !== sessionEpoch) throw new Error("会话已切换，请重新登录");
    if (res.isSuccess && res.data) {
      store.showLogin = false;
      const token = res.data.accessToken || "";
      const keepLogin = remember !== false;
      store.remember = keepLogin;
      if (token) {
        store.token = token;
        if (keepLogin) R.setCache("api_token", token);
        else R.removeCache("api_token");
      } else {
        /* 部分模式下 token 已保存在本地，退回本地 */
        store.token = keepLogin ? (R.getCache("api_token") || "") : "";
      }
      store.userInfo = res.data;
      store.userNS = res.data.username || "default";
      await R.fetchUserInfo();
      R.loadLocalState();
      await R.init(false);
      R.toast("登录成功", "success");
      return true;
    }
    throw new Error(res.errorMsg || "登录失败");
  };

  R.logout = async function () {
    if (!store.secure) {
      R.toast("当前运行在无账号模式", "info");
      return;
    }
    const ok = await R.confirm("确认注销当前账号吗?", "注销");
    if (!ok) return;
    try { await R.http.post("/logout", {}, {}, { silent: true }); } catch (e) {}
    R.removeCache("api_token");
    R.resetSessionState({ preserveSecurity: true });
    await R.clearResponseCaches();
    /* 注销只清除会话，不等于后端失联；重新探测后保持正确的连接状态。 */
    await R.fetchUserInfo();
    store.ready = true;
    store.showLogin = true;
    R.toast("已注销", "success");
  };

  R.loadUserList = async function () {
    if (!store.connected) { R.toast("后端未连接", "error"); return; }
    const epoch = sessionEpoch;
    const res = await R.http.get("/getUserList", {}, { silent: false });
    if (epoch !== sessionEpoch) return;
    const list = res.data || [];
    R.invalidateUserData();
    store.userList = list.map(function (v) { return Object.assign({}, v, { userNS: v.username }); });
    store.isManagerMode = true;
    store.userNS = (store.userInfo && store.userInfo.username) || "default";
    await R.init(false, true);
  };

  R.switchUserNS = async function (ns) {
    R.invalidateUserData();
    store.userNS = ns || "default";
    await R.init(false, true);
  };

  R.exitManagerMode = async function () {
    R.invalidateUserData();
    store.isManagerMode = false;
    store.secureKey = "";
    store.userNS = (store.userInfo && store.userInfo.username) || "default";
    await R.init(false, true);
  };

  /* ---------- 书架数据助手 ---------- */
  R.findInShelf = function (bookUrl) {
    return store.shelfBooks.find(function (b) { return b.bookUrl === bookUrl; });
  };

  /* 浏览器章节缓存键（保持原版 3.2.14 格式，兼容旧缓存与书籍管理统计/清理） */
  R.chapterCachePrefix = function (book) {
    book = book || {};
    return "localCache@" + (book.name || "") + "_" + (book.author || "") + "@" + (book.bookUrl || "") + "@chapterContent-";
  };
  R.chapterCacheKey = function (book, index) {
    return R.chapterCachePrefix(book) + String(Number(index) || 0);
  };
  R.chapterCacheKeys = async function (book) {
    const prefix = R.chapterCachePrefix(book);
    const keys = await R.cacheStore.keys(prefix);
    return (keys || []).filter(function (k) { return String(k).indexOf(prefix) === 0; });
  };
  R.deleteChapterCache = async function (book) {
    const keys = await R.chapterCacheKeys(book);
    for (const k of keys) await R.cacheStore.remove(k);
    return keys.length;
  };

  R.bookProgressPct = function (book) {
    if (!book || (!book.durChapterTitle && !(Number(book.durChapterIndex) > 0))) return null;
    const total = Number(book.totalChapterNum || 0);
    if (!(total > 0)) return null;
    const cur = Math.min(total, Math.max(1, Number(book.durChapterIndex || 0) + 1));
    return Math.max(1, Math.min(100, Math.round((cur / total) * 100)));
  };

  R.saveBookToShelfCache = function (book) {
    const simple = {
      author: book.author, bookUrl: book.bookUrl, coverUrl: book.coverUrl, tocUrl: book.tocUrl,
      charset: book.charset, customCoverUrl: book.customCoverUrl, canUpdate: book.canUpdate,
      durChapterIndex: book.durChapterIndex, durChapterPos: book.durChapterPos,
      durVolumeIndex: book.durVolumeIndex, chapterInVolumeIndex: book.chapterInVolumeIndex,
      durChapterTime: book.durChapterTime, durChapterTitle: book.durChapterTitle,
      kind: book.kind, intro: book.intro, lastCheckTime: book.lastCheckTime,
      lastCheckError: book.lastCheckError,
      latestChapterTitle: book.latestChapterTitle, name: book.name, origin: book.origin,
      originName: book.originName, totalChapterNum: book.totalChapterNum, type: book.type,
      group: book.group, lastReadError: book.lastReadError, wordCount: book.wordCount,
      order: book.order, originOrder: book.originOrder, readConfig: book.readConfig
    };
    const patch = {};
    Object.keys(simple).forEach(function (k) {
      if (simple[k] !== undefined) patch[k] = simple[k];
    });
    const list = store.shelfBooks;
    const i = list.findIndex(function (b) { return b.bookUrl === book.bookUrl; });
    if (i >= 0) {
      if (!(Number(patch.totalChapterNum) > 0) && Number(list[i].totalChapterNum) > 0) delete patch.totalChapterNum;
      list.splice(i, 1, Object.assign({}, list[i], patch));
    } else {
      list.unshift(Object.assign({ full: book }, patch));
    }
  };
})();
