import Vue from "vue";
import Vuex from "vuex";
import settings, { customFonts, syncConfigFiled } from "./config";
import { setCache, getCache, removeCache } from "../plugins/cache";
import { Message } from "element-ui";

const defaultNS = [{ username: "默认", userNS: "default" }];
const builtInBookGroup = [
  { groupId: -1, groupName: "全部", order: -10, show: true },
  { groupId: -2, groupName: "本地", order: -9, show: true },
  { groupId: -3, groupName: "音频", order: -8, show: true },
  { groupId: -4, groupName: "未分组", order: -7, show: true },
  { groupId: -5, groupName: "更新错误", order: -6, show: true }
];
Vue.use(Vuex);

const getCurrentUserName = state => {
  if (state.isManagerMode) return state.userNS;
  const fromInfo = (state.userInfo || {}).username;
  if (fromInfo) return fromInfo;
  /* userInfo 为空时（比如 /getUserInfo 失败或超时），原来直接回落到
     "default" —— 那是内置管理员的命名空间。于是缓存键变成
     `...@default`，去读**别的用户**的缓存数据，可能显示出不属于当前
     账号的书架/书源。
     token 的格式是 `用户名:哈希`，从它取用户名比用 "default" 可靠得多。 */
  const fromToken = (state.token || "").split(":")[0];
  return fromToken || "default";
};

export default new Vuex.Store({
  state: {
    connected: false,
    /*
     * 默认接口地址 = 当前 host + 去掉 index.html 和尾部斜杠的路径 + /reader3
     *
     * **原来只去掉一个尾斜杠**（`/\/$/`），而页面以 `/index.html/` 这种
     * 带尾斜杠的形式打开时：
     *
     *     "/index.html/".replace("index.html","")   →  "//"
     *              .replace(/\/$/,"")               →  "/"
     *              + "/reader3"                     →  **"//reader3"**
     *
     * 实测：http://localhost:4396/index.html/ 下 store.state.api
     * 就是 "localhost:4396//reader3"。
     *
     * 这里能跑（Vert.x 会把 // 归一成 /），但换个反代/Nginx 就未必 ——
     * 而封面的 src 也带这个前缀，`//assets/...` 在浏览器里会被当成
     * **协议相对 URL** 解析到 http://assets/… 这个不存在的主机。
     *
     * 改成 `/\/+$/`：去掉**所有**尾部斜杠。
     */
    api:
      getCache("api_prefix") ||
      location.host +
        location.pathname.replace("index.html", "").replace(/\/+$/, "") +
        "/reader3",
    shelfBooks: [],
    readingBook: {},
    config: { ...settings.config },
    miniInterface: false,
    windowSize: {
      width: window.innerWidth,
      height: window.innerHeight
    },
    touchable: "ontouchstart" in document,
    showLogin: false,
    loginAuth: true,
    token: getCache("api_token") || "",
    bookSourceList: [],
    isSecureMode: false,
    isManagerMode: false,
    secureKey: "",
    userInfo: {},
    userList: [].concat(defaultNS),
    userNS: "default",
    showManagerMode: false,
    version: process.env.VUE_APP_APP_VERSION || "v3.2.29",
    filterRules: [],
    speechVoiceConfig: { ...settings.speechVoiceConfig },
    safeArea: {
      top: 0,
      bottom: 0,
      left: 0,
      right: 0
    },
    autoPlay: false,
    failureIncludeTimeout: false,
    failureBookSource: [],
    /* 内置分组（全部/本地/音频/未分组/更新错误）默认就要在。
       原来这里是空数组，只靠 setBookGroupList 在 /getBookGroups 成功时
       把它们并进来 —— 接口一失败或超时，书架顶部的分组 tab 整个消失，
       用户连「全部」都没得选（实测这台机器上就因为接口超时出现过）。 */
    bookGroupList: builtInBookGroup.map(v => ({ ...v })),
    rssSourceList: [],
    shelfConfig: { ...settings.shelfConfig },
    showImageViewer: false,
    previewImageIndex: 0,
    previewImgList: [],
    searchConfig: { ...settings.searchConfig },
    txtTocRules: [],
    customConfigList: [],
    showBookInfo: {},
    cachingBookList: [],
    bookmarks: [],
    httpTTS: [],
    notAutoSync: false
  },
  mutations: {
    setShelfBooks(state, books) {
      // 过滤一下不用的字段，省点内存
      window.shelfBooks = books;
      state.shelfBooks = books.map(v => {
        return {
          author: v.author,
          bookUrl: v.bookUrl,
          coverUrl: v.coverUrl,
          tocUrl: v.tocUrl,
          charset: v.charset,
          customCoverUrl: v.customCoverUrl,
          canUpdate: v.canUpdate,
          durChapterIndex: v.durChapterIndex,
          durChapterPos: v.durChapterPos,
          durChapterTime: v.durChapterTime,
          durChapterTitle: v.durChapterTitle,
          kind: v.kind,
          intro: v.intro,
          lastCheckTime: v.lastCheckTime,
          latestChapterTitle: v.latestChapterTitle,
          name: v.name,
          origin: v.origin,
          originName: v.originName,
          totalChapterNum: v.totalChapterNum,
          type: v.type,
          group: v.group,
          lastCheckError: v.lastCheckError,
          wordCount: v.wordCount,
          readConfig: v.readConfig
        };
      });
    },
    updateShelfBook(state, book) {
      const index = state.shelfBooks.findIndex(v => v.bookUrl === book.bookUrl);
      if (index >= 0) {
        state.shelfBooks[index] = {
          ...state.shelfBooks[index],
          ...{
            author: book.author || state.shelfBooks[index].author,
            bookUrl: book.bookUrl || state.shelfBooks[index].bookUrl,
            coverUrl: book.coverUrl || state.shelfBooks[index].coverUrl,
            tocUrl: book.tocUrl || state.shelfBooks[index].tocUrl,
            charset: book.charset || state.shelfBooks[index].charset,
            customCoverUrl:
              book.customCoverUrl || state.shelfBooks[index].customCoverUrl,
            canUpdate:
              typeof book.canUpdate === "undefined"
                ? state.shelfBooks[index].canUpdate
                : book.canUpdate,
            durChapterIndex:
              book.durChapterIndex || state.shelfBooks[index].durChapterIndex,
            durChapterPos:
              book.durChapterPos || state.shelfBooks[index].durChapterPos,
            durChapterTime:
              book.durChapterTime || state.shelfBooks[index].durChapterTime,
            durChapterTitle:
              book.durChapterTitle || state.shelfBooks[index].durChapterTitle,
            kind: book.kind || state.shelfBooks[index].kind,
            intro: book.intro || state.shelfBooks[index].intro,
            lastCheckTime:
              book.lastCheckTime || state.shelfBooks[index].lastCheckTime,
            latestChapterTitle:
              book.latestChapterTitle ||
              state.shelfBooks[index].latestChapterTitle,
            name: book.name || state.shelfBooks[index].name,
            origin: book.origin || state.shelfBooks[index].origin,
            originName: book.originName || state.shelfBooks[index].originName,
            totalChapterNum:
              book.totalChapterNum || state.shelfBooks[index].totalChapterNum,
            type: book.type || state.shelfBooks[index].type,
            group: book.group || state.shelfBooks[index].group,
            readConfig: book.readConfig || state.shelfBooks[index].readConfig
          }
        };
        state.shelfBooks = [].concat(state.shelfBooks);
      }
    },
    setReadingBook(state, readingBook, isCache) {
      if (!isCache && state.shelfBooks && state.shelfBooks.length) {
        for (let i = 0; i < state.shelfBooks.length; i++) {
          if (state.shelfBooks[i].bookUrl === readingBook.bookUrl) {
            const title = ((readingBook.catalog || [])[readingBook.index] || {})
              .title;
            state.shelfBooks[i] = {
              ...state.shelfBooks[i],
              durChapterTime: new Date().getTime(),
              durChapterIndex: readingBook.index,
              ...(title
                ? {
                    durChapterTitle: title
                  }
                : {})
            };
            break;
          }
        }
        state.shelfBooks = [].concat(state.shelfBooks);
      }
      state.readingBook = readingBook;
      // eslint-disable-next-line no-unused-vars
      const { catalog, latestChapterTitle, intro, ...info } = readingBook;
      setCache(
        getCurrentUserName(state) + "@readingRecent",
        JSON.stringify(info)
      );
    },
    clearReadingBook(state) {
      state.readingBook = {};
      removeCache(getCurrentUserName(state) + "@readingRecent");
    },
    /* 一次性迁移：早期版本的内置黑夜主题把正文色写死成 #666666，
       在 bodyColor #121212 上只有 3.3:1（低于正文 AA 的 4.5:1）。
       这个值从来不是用户能"选"出来的——它就是出厂默认，所以看到它
       就说明是旧数据，直接提到 #c0c0c0（约 9.2:1）。
       用户自己调过的颜色不会被这条命中。 */
    /* 一次性迁移：自动阅读的像素速度默认值原来是 1。
       1px/1000ms 意味着一屏 900px 要滚 15 分钟 —— 这个功能等于不可用。
       默认值已改成 10（约 90 秒一屏），但老用户的 localStorage 里还存着 1。
       1 从来不是用户能"选"出来的（设置页的步长是 5，从 1 起步的人
       手动调也只会调到 5、10…），所以看到 1 就说明是旧默认值，直接升到 10。
       用户自己调过的其它值不会被这条命中。 */
    migrateAutoReadingPixel(state, config) {
      if (config && Number(config.autoReadingPixel) === 1) {
        config.autoReadingPixel = 10;
      }
      return config;
    },
    migrateNightFontColor(state, config) {
      if (config && config.fontColor === "#666666" && config.themeType === "night") {
        config.fontColor = "#c0c0c0";
      }
      return config;
    },
    setConfig(state, config) {
      delete config.name;
      delete config.configDefaultType;
      if (
        config.theme !== settings.defaultNightTheme &&
        config.theme !== "custom"
      ) {
        config.themeType = "day";
      } else if (config.theme === settings.defaultNightTheme) {
        config.themeType = "night";
      }
      state.config = config;
      // 同步设置到 customConfig
      if (config.customConfig) {
        const index = state.customConfigList.findIndex(
          v => v.name === config.customConfig
        );
        if (index >= 0) {
          const oldCustomConfig = { ...state.customConfigList[index] };
          syncConfigFiled.forEach(field => {
            if (
              typeof config[field] !== "undefined" &&
              field !== "name" &&
              field !== "configDefaultType"
            ) {
              oldCustomConfig[field] = config[field];
            }
          });
          state.customConfigList[index] = oldCustomConfig;
          state.customConfigList = [].concat(state.customConfigList);
          setCache("customConfigList", JSON.stringify(state.customConfigList));
        }
      }
      setCache("config", JSON.stringify(config));
    },
    setMiniInterface(state, mini) {
      if (state.config.pageMode === "自适应") {
        state.miniInterface = mini;
      } else {
        state.miniInterface = true;
      }
    },
    setWindowSize(state, size) {
      state.windowSize = size;
    },
    setTouchable(state, touchable) {
      state.touchable = touchable;
    },
    setApi(state, api) {
      state.api = api;
    },
    setConnected(state, connected) {
      state.connected = connected;
    },
    setShowLogin(state, showLogin) {
      state.showLogin = showLogin;
      if (showLogin) {
        state.loginAuth = false;
      }
    },
    setLoginAuth(state, loginAuth) {
      state.loginAuth = loginAuth;
    },
    setToken(state, token) {
      state.token = token;
      setCache("api_token", token);
    },
    setBookSourceList(state, list) {
      // 过滤一下不用的字段，省点内存
      state.bookSourceList = list.map(v => {
        return {
          bookSourceGroup: v.bookSourceGroup,
          bookSourceName: v.bookSourceName,
          bookSourceType: v.bookSourceType,
          bookSourceUrl: v.bookSourceUrl,
          exploreUrl: v.exploreUrl
        };
      });
    },
    setUserNS(state, userNS) {
      state.userNS = userNS;
    },
    setIsSecureMode(state, isSecureMode) {
      state.isSecureMode = isSecureMode;
    },
    setSecureKey(state, secureKey) {
      state.secureKey = secureKey;
    },
    setIsManagerMode(state, isManagerMode) {
      state.isManagerMode = isManagerMode;
    },
    setShowManagerMode(state, showManagerMode) {
      state.showManagerMode = showManagerMode;
    },
    setUserInfo(state, userInfo) {
      state.userInfo = userInfo;
    },
    setUserList(state, userList) {
      if (userList.length) {
        state.userList = []
          .concat([{ username: "系统默认", userNS: "default" }])
          .concat(userList);
      } else {
        state.userList = [].concat(defaultNS);
      }
    },
    setFilterRules(state, filterRules) {
      state.filterRules = filterRules;
      setCache("filterRules", JSON.stringify(filterRules));
    },
    addFilterRule(state, rule) {
      let filterRules = [].concat(state.filterRules);
      if (typeof rule.index !== "undefined" && rule.index >= 0) {
        filterRules[rule.index] = rule;
        state.filterRules = filterRules;
      } else {
        filterRules = filterRules.concat([rule]);
        state.filterRules = filterRules;
      }
      // setCache("filterRules", JSON.stringify(filterRules));
    },
    setNightTheme(state, isNight) {
      let config = { ...state.config };
      let themeConfig;
      if (isNight) {
        // 设置为默认黑夜方案
        themeConfig = state.customConfigList.find(
          v => v.configDefaultType === "黑夜默认"
        );
      } else {
        // 设置为默认白天方案
        themeConfig = state.customConfigList.find(
          v => v.configDefaultType === "白天默认"
        );
      }
      if (!themeConfig) {
        Message.error("未配置" + (isNight ? "黑夜默认" : "白天默认") + "方案");
        return;
      }
      config = { ...config, ...themeConfig };
      config.customConfig = themeConfig.name;
      // let config = { ...state.config };
      // if (config.theme !== "custom") {
      //   config.theme = parseInt(config.theme);
      // }
      // if (isNight) {
      //   if (
      //     config.theme !== settings.defaultNightTheme &&
      //     config.themeType !== "night"
      //   ) {
      //     setCache("lastDayTheme", config.theme);
      //   }
      //   const lastNightTheme = getCache("lastNightTheme") || 6;
      //   config.themeType = "night";
      //   config.theme = lastNightTheme;
      // } else if (
      //   config.theme === settings.defaultNightTheme ||
      //   config.themeType === "night"
      // ) {
      //   setCache("lastNightTheme", config.theme);
      //   const lastDayTheme = getCache("lastDayTheme") || 0;
      //   config.themeType = "day";
      //   config.theme = lastDayTheme;
      // }
      // if (config.theme !== "custom") {
      //   config.theme = parseInt(config.theme);
      // }
      state.config = config;
      setCache("config", JSON.stringify(config));
    },
    setSpeechVoiceConfig(state, voiceConfig) {
      state.speechVoiceConfig = voiceConfig;
      setCache("speechVoiceConfig", JSON.stringify(voiceConfig));
    },
    setSafeArea(state, safeArea) {
      state.safeArea = { ...state.safeArea, ...safeArea };
    },
    setAutoPlay(state, autoPlay) {
      state.autoPlay = autoPlay;
    },
    addFailureBookSource(state, { bookSourceUrl, errorMsg }) {
      const index = state.failureBookSource.findIndex(
        v => v.bookSourceUrl === bookSourceUrl
      );
      if (index >= 0) {
        return;
      }
      const bookSource = state.bookSourceList.find(
        v => v.bookSourceUrl === bookSourceUrl
      );
      if (bookSource) {
        state.failureBookSource = state.failureBookSource.concat([
          { ...bookSource, errorMsg }
        ]);
      }
    },
    removeFailureBookSource(state, bookSourceList) {
      for (let i = 0; i < bookSourceList.length; i++) {
        const index = state.failureBookSource.findIndex(
          v => v.bookSourceUrl === bookSourceList[i].bookSourceUrl
        );
        if (index >= 0) {
          state.failureBookSource.splice(index, 1);
        }
      }
    },
    setFailureIncludeTimeout(state, failureIncludeTimeout) {
      state.failureIncludeTimeout = failureIncludeTimeout;
    },
    setBookGroupList(state, bookGroupList) {
      const _bookGroupList = [];

      builtInBookGroup.forEach(group => {
        if (!bookGroupList.some(v => v.groupId === group.groupId)) {
          _bookGroupList.push(group);
        }
      });
      state.bookGroupList = _bookGroupList
        .concat(bookGroupList)
        .sort((a, b) => a.order - b.order);
    },
    setRssSourceList(state, rssSources) {
      state.rssSourceList = [].concat(rssSources);
    },
    setShelfConfig(state, shelfConfig) {
      state.shelfConfig = shelfConfig;
      setCache("shelfConfig", JSON.stringify(shelfConfig));
    },
    setPreviewImageIndex(state, previewImageIndex) {
      state.previewImageIndex = previewImageIndex;
    },
    setPreviewImgList(state, previewImgList) {
      if (previewImgList === false) {
        state.showImageViewer = false;
        state.previewImgList = [];
        state.previewImageIndex = 0;
      } else {
        state.previewImgList = previewImgList;
        state.showImageViewer = true;
      }
    },
    setSearchConfig(state, searchConfig) {
      state.searchConfig = searchConfig;
      setCache("searchConfig", JSON.stringify(searchConfig));
    },
    setTxtTocRules(state, tocRules) {
      state.txtTocRules = [].concat(tocRules);
    },
    setCustomConfigList(state, customConfigList) {
      state.customConfigList = [].concat(customConfigList);
      setCache("customConfigList", JSON.stringify(customConfigList));
    },
    setCustomConfig(state, customConfig) {
      const config = state.customConfigList.find(v => v.name === customConfig);
      if (config) {
        const nextConfig = { ...state.config, ...config };
        nextConfig.customConfig = config.name;
        state.config = nextConfig;
        setCache("config", JSON.stringify(nextConfig));
      }
    },
    setShowBookInfo(state, book) {
      state.showBookInfo = book;
    },
    setCachingBookList(state, cachingBookList) {
      state.cachingBookList = [].concat(cachingBookList);
    },
    setBookmarks(state, bookmarks) {
      state.bookmarks = bookmarks;
    },
    setHttpTTS(state, httpTTS) {
      state.httpTTS = httpTTS;
    },
    setNotAutoSync(state, notAutoSync) {
      state.notAutoSync = notAutoSync;
      setCache("notAutoSync", notAutoSync);
    }
  },
  getters: {
    api: state => {
      if (
        state.api.startsWith("http://") ||
        state.api.startsWith("https://")
      ) {
        return state.api;
      }
      if (state.api.startsWith("//")) {
        return window.location.protocol.startsWith("http")
          ? state.api
          : "http:" + state.api;
      }
      return window.location.protocol.startsWith("http")
        ? "//" + state.api
        : "http://" + state.api;
    },
    apiRoot: (state, getters) => {
      return getters.api.replace(/\/reader3\/?/, "");
    },
    isSlideRead: state => {
      return state.miniInterface && state.config.readMethod === "左右滑动";
    },
    isSystemNight: state => {
      return state.config.theme === settings.defaultNightTheme;
    },
    isNight: state => {
      return state.config.themeType === "night";
    },
    isKindlePage: state => {
      return state.config.pageType === "Kindle";
    },
    isNormalPage: state => {
      return state.config.pageType === "正常";
    },
    currentContentBGImg: (state, getters) => {
      if (state.config.contentBGImg) {
        return state.config.contentBGImg.startsWith("bg/") ||
          state.config.contentBGImg.startsWith("http://") ||
          state.config.contentBGImg.startsWith("https://") ||
          state.config.contentBGImg.startsWith("//")
          ? state.config.contentBGImg
          : getters.apiRoot + state.config.contentBGImg;
      }
      return undefined;
    },
    customCSSUrl: (_, getters) => {
      if (getters.api) {
        return getters.apiRoot + "/assets/reader.css";
      }
      return false;
    },
    currentFontFamily: state => {
      return settings.fonts[state.config.font];
    },
    currentCustomFontFamily: (state, getters) => {
      const customFontName = customFonts[state.config.font];
      if (
        state.config.customFontsMap &&
        state.config.customFontsMap[customFontName]
      ) {
        let url = state.config.customFontsMap[customFontName];
        return {
          name: customFontName,
          url:
            url.startsWith("http://") ||
            url.startsWith("https://") ||
            url.startsWith("//")
              ? url
              : getters.apiRoot + url
        };
      }
      return null;
    },
    currentThemeConfig: (state, getters) => {
      if (state.config.theme === "custom") {
        return {
          body:
            (state.miniInterface && state.config.isNormalPage
              ? "linear-gradient(to bottom,rgba(0,0,0,.2) 0,transparent 56px), "
              : "") + (state.config.bodyColor || "#eadfca"),
          content: {
            backgroundImage: getters.currentContentBGImg
              ? `${
                  state.miniInterface && state.config.isNormalPage
                    ? "linear-gradient(to bottom,rgba(0,0,0,.2) 0,transparent 56px), "
                    : ""
                }url(${getters.currentContentBGImg})`
              : null,
            backgroundPosition: "center",
            backgroundRepeat: "no-repeat",
            backgroundAttachment: "fixed",
            backgroundColor: state.config.contentColor || "#ede7da",
            backgroundSize: "cover"
          },
          popupPure: state.config.popupColor || "#ede7da",
          popup:
            (state.miniInterface && state.config.isNormalPage
              ? "linear-gradient(to bottom,rgba(0,0,0,.2) 0,transparent 36px), "
              : "") + (state.config.popupColor || "#ede7da")
        };
      } else {
        const config = {
          ...settings.themes[state.config.theme]
        };
        config.popupPure = config.popup;
        if (state.miniInterface && state.config.isNormalPage) {
          config.body =
            "linear-gradient(to bottom,rgba(0,0,0,.2) 0,transparent 36px), " +
            config.body;
          config.content =
            "linear-gradient(to bottom,rgba(0,0,0,.2) 0,transparent 36px), " +
            config.content;
          config.popup =
            "linear-gradient(to bottom,rgba(0,0,0,.2) 0,transparent 36px), " +
            config.popup;
        }
        return config;
      }
    },
    shelfBooks: state => {
      return state.shelfBooks.sort(function(a, b) {
        var x = a["durChapterTime"] || 0;
        var y = b["durChapterTime"] || 0;
        return y - x;
      });
    },
    bookSourceGroupList: state => {
      const groupsMap = {};
      state.bookSourceList.forEach(v => {
        if (v.bookSourceGroup)
          v.bookSourceGroup.split(",").forEach(group => {
            groupsMap[group] = (groupsMap[group] | 0) + 1;
          });
      });
      const groups = [
        {
          name: "全部分组",
          value: "",
          count: state.bookSourceList.length
        }
      ];
      for (const i in groupsMap) {
        if (Object.hasOwnProperty.call(groupsMap, i)) {
          groups.push({
            name: i,
            value: i,
            count: groupsMap[i]
          });
        }
      }
      return groups;
    },
    builtInBookGroupMap: () => {
      return builtInBookGroup.reduce((c, v) => {
        c[v.groupId] = v.groupName;
        return c;
      }, {});
    },
    config: state => {
      return state.config;
    },
    shelfConfig: state => {
      return state.shelfConfig;
    },
    collapseMenu: state => {
      return state.miniInterface;
    },
    dialogWidth: state => {
      return state.miniInterface
        ? "85%"
        : Math.min(Math.max(state.windowSize.width * 0.7, 750), 1000) + "px";
    },
    dialogSmallWidth: state => {
      return state.miniInterface ? "85%" : "500px";
    },
    dialogTop: (state, getters) => {
      return (
        (state.windowSize.height - getters.dialogContentHeight - 70 - 54 - 60) /
          2 +
        "px"
      );
    },
    dialogContentHeight: state => {
      if (state.miniInterface) {
        return state.windowSize.height - 54 - 60 - 70;
      }
      return Math.min(0.7 * state.windowSize.height - 70 - 54 - 60, 400);
    },
    popupWidth: state => {
      return state.miniInterface ? state.windowSize.width : "600";
    },
    currentUserName: state => {
      return getCurrentUserName(state);
    },
    currentChapter: state => {
      return state.readingBook && state.readingBook.catalog
        ? state.readingBook.catalog[state.readingBook.index]
        : {};
    },
    readingBook: state => {
      return {
        ...state.readingBook,
        ...(state.shelfBooks.find(
          v => v.bookUrl === state.readingBook.bookUrl
        ) || {})
      };
    },
    hasLogin: state => {
      return !state.isSecureMode || (state.isSecureMode && state.userInfo.username);
    }
  },
  actions: {
    init({ commit }) {
      try {
        const notAutoSync = getCache("notAutoSync");
        if (notAutoSync !== null) {
          commit("setNotAutoSync", notAutoSync);
        }
      } catch (error) {
        // Ignore unavailable local storage.
      }
    },
    syncFromLocalStorage({ commit, getters }) {
      try {
        // 获取配置
        const config = getCache("config");
        if (config && typeof config === "object") {
          const merged = { ...settings.config, ...config };
          /* 旧数据的夜间正文色 #666666 在 #121212 上只有 3.3:1，
             这里在落库前先迁移掉（只命中出厂默认值，不动用户自选色）。 */
          commit("migrateNightFontColor", merged);
          commit("migrateAutoReadingPixel", merged);
          commit("setConfig", merged);
        }
      } catch (error) {
        //
      }
      try {
        // 获取最近阅读书籍
        const readingRecent = getCache(
          getters.currentUserName + "@readingRecent"
        );
        if (readingRecent && typeof readingRecent === "object") {
          if (typeof readingRecent.index == "undefined") {
            readingRecent.index = 0;
          }
          commit("setReadingBook", readingRecent, true);
        }
      } catch (error) {
        //
      }
      // try {
      //   // 获取过滤规则
      //   const filterRules = getCache("filterRules");
      //   if (filterRules && Array.isArray(filterRules)) {
      //     commit("setFilterRules", filterRules);
      //   }
      // } catch (error) {
      //   //
      // }
      try {
        // 获取自定义配置方案
        const customConfigList = getCache("customConfigList");
        if (customConfigList && Array.isArray(customConfigList)) {
          commit("setCustomConfigList", customConfigList);
        } else {
          commit("setCustomConfigList", [].concat(settings.customConfigList));
        }
        if (getters.config && getters.config.customConfig) {
          commit("setCustomConfig", getters.config.customConfig);
        }
      } catch (error) {
        //
      }
      try {
        // 获取听书配置
        const speechVoiceConfig = getCache("speechVoiceConfig");
        if (speechVoiceConfig && typeof speechVoiceConfig === "object") {
          commit("setSpeechVoiceConfig", {
            ...settings.speechVoiceConfig,
            ...speechVoiceConfig
          });
        }
      } catch (error) {
        //
      }
      try {
        // 获取书架设置
        const shelfConfig = getCache("shelfConfig");
        if (shelfConfig && typeof shelfConfig === "object") {
          commit("setShelfConfig", {
            ...settings.shelfConfig,
            ...shelfConfig
          });
        }
      } catch (error) {
        //
      }
      try {
        // 获取搜索设置
        const searchConfig = getCache("searchConfig");
        if (searchConfig && typeof searchConfig === "object") {
          commit("setSearchConfig", {
            ...settings.searchConfig,
            ...searchConfig
          });
        }
      } catch (error) {
        //
      }
    }
  }
});
