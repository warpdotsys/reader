<template>
  <div id="app">
    <!-- 跳转链接：键盘用户不用按 30 次 Tab 穿过整个侧栏才能到书列表。
         平时跑到屏幕外，第一个 Tab 时出现在左上角。 -->
    <a
      v-if="$route.path === '/'"
      href="#shelf-list"
      class="skip-link"
      @click.prevent="skipToShelfList"
      >跳到书籍列表</a
    >
    <keep-alive>
      <router-view></router-view>
    </keep-alive>
    <el-dialog :visible.sync="showLogin" :width="dialogWidth" :top="dialogTop">
      <div class="custom-dialog-title" slot="title">
        <span class="el-dialog__title"
          >{{ isLogin ? "登录" : "注册" }}
          <span class="float-right span-btn" @click="isLogin = !isLogin">{{
            isLogin ? "注册" : "登录"
          }}</span>
        </span>
      </div>
      <el-form :model="loginForm">
        <!--
          **登录框的两个输入框原来没有可访问名称。**
          实测（`.el-form-item` 里带 label 也不行）：

              label 文字   用户名 / 密码
              label 的 for  null      ← Element 不给 prop 时不生成 for
              input 的 id   ""
              input 的 aria null
              关联成功      false

          **这是全页唯一两个没有名称的输入框**，而登录是入口 ——
          读屏用户在这里就卡住了，后面的界面做得再对也用不上。
        -->
        <el-form-item label="用户名">
          <el-input
            v-model="loginForm.username"
            autocomplete="on"
            aria-label="用户名"
          ></el-input>
        </el-form-item>
        <el-form-item label="密码">
          <el-input
            type="password"
            v-model="loginForm.password"
            autocomplete="on"
            show-password
            aria-label="密码"
            @keyup.enter.native="login"
          ></el-input>
        </el-form-item>
        <el-form-item label="邀请码(没有则不填)" v-if="!isLogin">
          <el-input
            v-model="loginForm.code"
            autocomplete="off"
            aria-label="邀请码，没有就不填"
            @keyup.enter.native="login"
          ></el-input>
        </el-form-item>
        <el-checkbox v-model="remember">记住登录信息</el-checkbox>
      </el-form>
      <div slot="footer" class="dialog-footer">
        <el-button size="medium" @click="cancel">取 消</el-button>
        <el-button size="medium" type="primary" @click="login">确 定</el-button>
      </div>
    </el-dialog>

    <el-dialog
      :title="editorTitle"
      :visible.sync="showEditor"
      :width="dialogWidth"
      :top="$store.state.miniInterface ? '0' : '10vh'"
      :fullscreen="$store.state.miniInterface"
    >
      <div class="code-editor language-json" ref="editorRef"></div>
      <div slot="footer" class="dialog-footer">
        <!--
          只有传了 callback 才有「保存」的意义。
          「生成授权」那个入口（ActiveLicense.vue）只传了标题和内容，是纯展示 ——
          原来照样渲染「保存」按钮，点下去什么都不发生（saveEditor 里
          `if (this.callback)` 直接跳过）。那种按钮比没有更糟：用户会反复点。
        -->
        <el-button size="medium" @click="closeEditor">{{ callback ? "取 消" : "关 闭" }}</el-button>
        <el-button
          v-if="callback"
          size="medium"
          type="primary"
          @click="saveEditor"
          >保 存</el-button
        >
      </div>
    </el-dialog>

    <ImageViewer
      :z-index="3200"
      :initial-index="$store.state.previewImageIndex"
      v-if="$store.state.showImageViewer"
      :on-close="closeViewer"
      :url-list="$store.state.previewImgList"
    />

    <ReplaceRuleForm
      v-model="showReplaceRuleForm"
      :rule="replaceRule"
      :isAdd="isAddReplaceRule"
    />

    <ReplaceRule v-model="showReplaceRuleDialog" />

    <MPCode v-model="showMPCodeDialog" />

    <BookManage v-model="showBookManageDialog" />

    <BookInfo v-model="showBookInfoDialog" />

    <UserManage v-model="showUserManageDialog" />

    <AddUser :user="userForm" v-model="showUserFormDialog" />

    <BookGroup v-model="showBookGroupDialog" :isSet="isSetBookGroup" />

    <HttpTTS v-model="showHttpTTSDialog" />

    <FileManager
      v-model="showFileManagerDialog"
      :home="fileManagerHome"
      :title="fileManagerTitle"
    />

    <BookConfig v-model="showBookConfigDialog" />

    <License v-model="showLicenseDialog" />

    <ActiveLicense v-model="showActiveLicenseDialog" />

    <RemoteBookSourceSub v-model="showRemoteBookSourceSubDialog" />

    <RssSourceList v-model="showRssSourceListDialog" />
    <RssArticleList v-model="showRssArticleListDialog" :rssSource="rssSource" />
    <RssArticle
      v-model="showRssArticleDialog"
      :rssArticleInfo="rssArticleInfo"
    />

    <SearchBookContent
      v-model="showSearchBookContentDialog"
      :book="searchBook"
    />

    <BookmarkForm
      v-model="showBookmarkForm"
      :bookmark="bookmark"
      :isAdd="isAddBookmark"
    />

    <Bookmark v-model="showBookmarkDialog" :book="bookmarkInBook" />

    <BookCover :book="bookCoverBook" v-model="showBookCoverDialog" />
  </div>
</template>

<script>
import Axios from "./plugins/axios";
import eventBus from "./plugins/eventBus";
import { getCache, setCache } from "./plugins/cache";
import ImageViewer from "element-ui/packages/image/src/image-viewer.vue";
import ReplaceRule from "./components/ReplaceRule.vue";
import ReplaceRuleForm from "./components/ReplaceRuleForm.vue";
import MPCode from "./components/MPCode.vue";
import BookManage from "./components/BookManage.vue";
import BookInfo from "./components/BookInfo.vue";
import UserManage from "./components/UserManage.vue";
import AddUser from "./components/AddUser.vue";
import BookCover from "./components/BookCover.vue";
import BookGroup from "./components/BookGroup.vue";
import HttpTTS from "./components/HttpTTS.vue";
import FileManager from "./components/FileManager.vue";
import BookConfig from "./components/BookConfig.vue";
import License from './components/License.vue'
import ActiveLicense from './components/ActiveLicense.vue'
import RemoteBookSourceSub from "./components/RemoteBookSourceSub.vue";
import RssSourceList from "./components/RssSourceList.vue";
import RssArticleList from "./components/RssArticleList.vue";
import RssArticle from "./components/RssArticle.vue";
import SearchBookContent from "./components/SearchBookContent.vue";
import Bookmark from "./components/Bookmark.vue";
import BookmarkForm from "./components/BookmarkForm.vue";
import { CodeJar } from "codejar";
import Prism from "prismjs";
import "prismjs/components/prism-json";
import "prismjs/themes/prism.css";
import "./assets/fonts/iconfont.css";
import { cacheFirstRequest,
  isMiniInterface,
  networkFirstRequest, errText } from "./plugins/helper";

Date.prototype.format = function(fmt) {
  var o = {
    "M+": this.getMonth() + 1, //月份
    "d+": this.getDate(), //日
    "h+": this.getHours(), //小时
    "m+": this.getMinutes(), //分
    "s+": this.getSeconds(), //秒
    "q+": Math.floor((this.getMonth() + 3) / 3), //季度
    S: this.getMilliseconds() //毫秒
  };
  if (/(y+)/.test(fmt)) {
    fmt = fmt.replace(
      RegExp.$1,
      (this.getFullYear() + "").substr(4 - RegExp.$1.length)
    );
  }
  for (var k in o) {
    if (new RegExp("(" + k + ")").test(fmt)) {
      fmt = fmt.replace(
        RegExp.$1,
        RegExp.$1.length == 1 ? o[k] : ("00" + o[k]).substr(("" + o[k]).length)
      );
    }
  }
  return fmt;
};

//字符编码数值对应的存储长度：
//UCS-2编码(16进制) UTF-8 字节流(二进制)
//0000 - 007F       0xxxxxxx （1字节）
//0080 - 07FF       110xxxxx 10xxxxxx （2字节）
//0800 - FFFF       1110xxxx 10xxxxxx 10xxxxxx （3字节）
String.prototype.getBytesLength = function() {
  var totalLength = 0;
  var charCode;
  for (var i = 0; i < this.length; i++) {
    charCode = this.charCodeAt(i);
    if (charCode < 0x007f) {
      totalLength++;
    } else if (0x0080 <= charCode && charCode <= 0x07ff) {
      totalLength += 2;
    } else if (0x0800 <= charCode && charCode <= 0xffff) {
      totalLength += 3;
    } else {
      totalLength += 4;
    }
  }
  return totalLength;
};

export default {
  name: "app",
  components: {
    ImageViewer,
    ReplaceRule,
    ReplaceRuleForm,
    MPCode,
    BookManage,
    BookInfo,
    UserManage,
    AddUser,
    BookCover,
    BookGroup,
    HttpTTS,
    FileManager,
    BookConfig,
    RemoteBookSourceSub,
    RssSourceList,
    RssArticleList,
    RssArticle,
    SearchBookContent,
    Bookmark,
    License,
    ActiveLicense,
    BookmarkForm
  },
  data() {
    return {
      showLicenseDialog: false,
      showActiveLicenseDialog: false,
      remember: true,
      loginForm: {
        username: "",
        password: "",
        code: ""
      },
      showEditor: false,
      editorTitle: "编辑器",
      editorContent: "",
      /*
       * 必须声明在 data 里。
       *
       * 原来是 `this.callback = callback` 直接挂上去 —— Vue 2 里这样赋值**不是响应式的**，
       * 模板里的 `v-if="callback"` 永远不会更新（按钮该藏的时候藏不掉）。
       * 赋值本身能读到（saveEditor 里判断没问题），但视图不会跟着变。
       */
      callback: null,

      showReplaceRuleDialog: false,

      showReplaceRuleForm: false,
      replaceRule: {},
      isAddReplaceRule: true,

      showMPCodeDialog: false,

      showBookManageDialog: false,

      showBookInfoDialog: false,

      showUserManageDialog: false,
      showUserFormDialog: false,
      userForm: {},
      showBookCoverDialog: false,
      bookCoverBook: {},

      showBookGroupDialog: false,
      isSetBookGroup: false,

      showHttpTTSDialog: false,
      showFileManagerDialog: false,
      fileManagerHome: "",
      fileManagerTitle: "文件管理",
      showBookConfigDialog: false,
      showRemoteBookSourceSubDialog: false,

      showRssSourceListDialog: false,
      showRssArticleListDialog: false,
      rssSource: {},
      showRssArticleDialog: false,
      rssArticleInfo: {},

      showSearchBookContentDialog: false,
      searchBook: {},

      isLogin: true,

      showBookmarkDialog: false,

      showBookmarkForm: false,
      bookmark: {},
      isAddBookmark: true,
      bookmarkInBook: {}
    };
  },
  beforeCreate() {
    this.$store.dispatch("init");
    this.$store.dispatch("syncFromLocalStorage");

    this.$store.commit("setMiniInterface", isMiniInterface());

    document.documentElement.style.setProperty(
      "--vh",
      `${window.innerHeight * 0.01}px`
    );

    window.onresize = () => {
      document.documentElement.style.setProperty(
        "--vh",
        `${window.innerHeight * 0.01}px`
      );
      this.$store.commit("setMiniInterface", isMiniInterface());
      this.$store.commit("setWindowSize", {
        width: window.innerWidth,
        height: window.innerHeight
      });
      this.$store.commit("setTouchable", "ontouchstart" in document);
    };

    const api = window.getQueryString("api");
    if (api) {
      this.$store.commit("setApi", api);
    }

    if (
      window.navigator.userAgent.indexOf("iPhone") >= 0 ||
      window.navigator.userAgent.indexOf("iPad") >= 0
    ) {
      document.documentElement.style.setProperty("height", "100vh");
      document.body.style.setProperty("height", "100vh");
    }

    // window.webAppDistance =
    //   window.navigator.userAgent.indexOf("iPhone") >= 0 &&
    //   window.navigator.standalone
    //     ? (window.devicePixelRatio - 1 || 1) * 20
    //     : 0;
    // document.documentElement.style.setProperty(
    //   "--status-bar-height",
    //   `${window.webAppDistance}px`
    // );

    try {
      const docStyle = getComputedStyle(document.documentElement);
      this.$store.commit("setSafeArea", {
        top: docStyle.getPropertyValue("--sat") | 0,
        bottom: docStyle.getPropertyValue("--sab") | 0,
        left: docStyle.getPropertyValue("--sal") | 0,
        right: docStyle.getPropertyValue("--sar") | 0
      });
    } catch (error) {
      //
    }
  },
  created() {
    window
      .matchMedia("(prefers-color-scheme: dark)")
      .addEventListener("change", () => {
        this.autoSetTheme(this.autoTheme);
      });
    this.autoSetTheme(this.autoTheme);

    this.getUserInfo().then(() => {
      this.$store.dispatch("syncFromLocalStorage");
      this.init();
    });
    this.loadTxtTocRules();
  },
  beforeMount() {
    this.setTheme(this.isNight);
    this.setMiniInterfaceClass();
    this.setPageTypeClass();
    this.eventBus = eventBus;
    eventBus.$on("showLicenseDialog", () => { this.showLicenseDialog = true });
    eventBus.$on("showActiveLicenseDialog", () => { this.showActiveLicenseDialog = true });
    eventBus.$on("showEditor", this.showEditorListener);
    eventBus.$on("showReplaceRuleForm", this.showReplaceRuleFormListener);
    eventBus.$on("showReplaceRuleDialog", () => {
      this.showReplaceRuleDialog = true;
    });
    eventBus.$on("showMPCodeDialog", () => {
      this.showMPCodeDialog = true;
    });
    eventBus.$on("showBookManageDialog", () => {
      this.showBookManageDialog = true;
    });
    eventBus.$on("showBookInfoDialog", book => {
      this.showBookInfo = book;
      this.showBookInfoDialog = true;
    });
    eventBus.$on("showUserManageDialog", () => {
      this.showUserManageDialog = true;
    });
    eventBus.$on("showHttpTTSDialog", () => {
      this.showHttpTTSDialog = true;
    });
    eventBus.$on("showFileManagerDialog", (home, title) => {
      this.showFileManagerDialog = true;
      this.fileManagerHome = home || "";
      this.fileManagerTitle = title || "文件管理";
    });
    eventBus.$on("showBookConfigDialog", () => {
      this.showBookConfigDialog = true;
    });
    eventBus.$on("showRemoteBookSourceSubDialog", () => {
      this.showRemoteBookSourceSubDialog = true;
    });
    eventBus.$on("showUserFormDialog", user => {
      this.showUserFormDialog = true;
      this.userForm = user || {};
    });
    eventBus.$on("showBookCoverDialog", book => {
      this.showBookCoverDialog = true;
      this.bookCoverBook = book;
    });
    eventBus.$on("showBookGroupDialog", isSet => {
      this.showBookGroupDialog = true;
      this.isSetBookGroup = !!isSet;
    });
    eventBus.$on("showRssArticleListDialog", rssSource => {
      this.showRssArticleListDialog = true;
      this.rssSource = rssSource;
    });
    eventBus.$on("showRssSourceListDialog", () => {
      this.showRssSourceListDialog = true;
    });
    eventBus.$on("showRssArticleDialog", rssArticleInfo => {
      this.showRssArticleDialog = true;
      this.rssArticleInfo = rssArticleInfo;
    });
    eventBus.$on("showSearchBookContentDialog", searchBook => {
      this.showSearchBookContentDialog = true;
      this.searchBook = searchBook;
    });
    eventBus.$on("showBookmarkForm", (bookmark, isAddBookmark, callback) => {
      this.bookmark = bookmark;
      this.isAddBookmark = isAddBookmark;
      this.bookmarkCallback = callback;
      this.showBookmarkForm = true;
    });
    eventBus.$on("showBookmarkDialog", book => {
      this.showBookmarkDialog = true;
      this.bookmarkInBook = book;
    });
  },
  mounted() {
    /*
     * 焦点陷阱。
     *
     * Element 的对话框声明了 `aria-modal="true"`，但**没有任何焦点陷阱**：
     * 实测打开「书源管理」后从 body 开始按 12 次真实 Tab，焦点落在
     *     .title-btn「书海」
     * —— 已经在对话框外面了（页面上还有 36 个可聚焦元素在对话框外）。
     *
     * 对话框挂在 `#app > .index-wrapper > .el-dialog__wrapper` 里，
     * 遮罩 `.v-modal` 却在 body 下，所以用 inert 挑兄弟节点很容易挑错。
     * 这里直接做键盘层面的陷阱：有打开的模态框时，Tab 只在框内循环。
     */
    /*
     * ===== 背景 inert =====
     *
     * modern-web-guidance 的 dialog 指南指出：原生 <dialog> 由浏览器提供
     * 「inert page」—— 背景对**指针、键盘和读屏虚拟光标**全部失效。
     *
     * 我原来只有一个 Tab 陷阱：Tab / Shift+Tab 会被拦住，但**读屏的虚拟光标
     * 仍然能走到背景去**，鼠标也能点背景（虽然被 .v-modal 挡住了视觉）。
     *
     * 这里补上真正的 inert。结构实测是：
     *
     *     #app > .index-wrapper > [nav.nav-rail, main.stage, .el-dialog__wrapper × N]
     *
     * 所以只要把「可见的那个 wrapper」的兄弟节点标记为 inert 即可，
     * 不用去猜 #app 下面哪一支含对话框。
     *
     * inert 支持 Chrome 102+ / Safari 15.5+ / Firefox 112+。
     * 不支持的浏览器上这整段是空操作 —— Tab 陷阱那条仍然在下面兜底。
     */
    const INERT_OK = typeof HTMLElement !== "undefined" && "inert" in HTMLElement.prototype;
    let inertedEls = [];

    /* 打开对话框前焦点在哪 —— 关闭时要还回去（指南第 287 条第三条） */
    let modalTriggerEl = null;

    const clearInert = () => {
      const had = inertedEls.length > 0;
      inertedEls.forEach(el => {
        try { el.inert = false; } catch (e) { /* 老浏览器 */ }
        el.removeAttribute("inert");
      });
      inertedEls = [];
      /*
       * 关闭后把焦点还给打开它的那个元素。
       * 不还的话焦点掉到 <body>，键盘用户要从页头重新 Tab 一大圈。
       */
      if (had) {
        const a = document.activeElement;
        /*
         * 判据不能只写 `a === document.body`。
         *
         * clearInert 跑的时刻，焦点往往**还停在刚才对话框里的那个按钮上**，
         * 只是那个按钮跟着 wrapper 一起隐藏了 —— 此时 activeElement 既不是
         * body，也不是可见元素。所以加一条「焦点已经不可见」。
         */
        const gone = !a || a === document.body || !a.getClientRects || !a.getClientRects().length;
        if (gone && modalTriggerEl && document.body.contains(modalTriggerEl)) {
          try { modalTriggerEl.focus({ preventScroll: true }); } catch (e) { /* 忽略 */ }
        }
        modalTriggerEl = null;
      }
    };

    const syncInert = () => {
      if (!INERT_OK) return;
      const wraps = Array.from(
        document.querySelectorAll(".el-dialog__wrapper, .el-message-box__wrapper")
      ).filter(w => w.style.display !== "none" && w.getClientRects().length > 0);
      if (!wraps.length) {
        clearInert();
        return;
      }
      const top = wraps[wraps.length - 1];
      const parent = top.parentElement;
      if (!parent) { clearInert(); return; }
      const want = Array.from(parent.children).filter(
        c => c !== top && !c.contains(top) && !c.classList.contains("v-modal")
      );
      // 只在集合变化时改动，避免每次 mutation 都重排
      const same =
        want.length === inertedEls.length && want.every((c, i) => c === inertedEls[i]);
      if (same) return;
      clearInert();
      want.forEach(c => {
        try { c.inert = true; } catch (e) { /* 忽略 */ }
        c.setAttribute("inert", "");
        inertedEls.push(c);
      });

      /*
       * 焦点要**立即**进对话框，而不是等用户按一下 Tab。
       *
       * accessibility 指南第 287 条：
       *   if a dialog box appears on the page, make sure that **focus
       *   immediately moves to the dialog box**, is restricted to the
       *   contents of the dialog box, and (when dismissed) returns to the
       *   element that originally triggered the dialog box.
       *
       * 实测原来打开「书源管理」后 activeElement 还停在 BODY，
       * 按一次真实 Tab 才落到框内的「清空」上。
       */
      const panel = top.querySelector(".el-dialog, .el-message-box");
      if (!panel) return;
      if (panel.contains(document.activeElement)) return; // 已经在里面了，别抢
      /* 先把「谁打开的」记下来，再移焦点 —— 顺序反了就记成对话框内部了 */
      if (document.activeElement && document.activeElement !== document.body) {
        modalTriggerEl = document.activeElement;
      }
      const focusables = panel.querySelectorAll(
        'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'
      );
      for (let i = 0; i < focusables.length; i++) {
        const el = focusables[i];
        if (el.disabled) continue;
        if (!el.getClientRects().length) continue;
        try { el.focus({ preventScroll: true }); } catch (e) { /* 老浏览器 */ }
        if (panel.contains(document.activeElement)) return;
      }
    };

    if (INERT_OK) {
      const mo = new MutationObserver(() => syncInert());
      mo.observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ["style", "class"] });
      this.__inertObserver = mo;
      /*
       * 这里原来是 `Vue.nextTick(syncInert)` —— **App.vue 没有 import Vue**，
       * 于是 mounted() 在这一行抛 ReferenceError，
       * 后面整段（焦点陷阱、控件升级器、el-select 名称转发）全部被跳过。
       *
       * 实测：styles 全对、但 __selectLabelObserver 从来没挂上，
       * 三个 el-select 的可访问名称一直是空的。
       *
       * 用实例自己的 $nextTick。
       */
      this.$nextTick(syncInert);
    }

    /*
     * ===== el-select 的可访问名称 =====
     *
     * Element 的 el-select 会把 aria-label 落在**外层 <div class="el-select">** 上，
     * 而真正可聚焦、真正被读屏当成 combobox 的是内部那个
     * <input class="el-input__inner" readonly>。
     *
     * 给一个没有 role 的 div 加 aria-label 是**无效的** —— ARIA 规定
     * role 为 generic 的元素不暴露 aria-label。实测：三个 el-select 外层
     * 都有 aria-label、内层 input 全是 null，读屏一个都念不出来。
     *
     * accessibility 指南第 473 条（Mandatory）：
     *   Provide a label for all form controls.
     * 第 475 条：
     *   Don't use placeholders as primary labels.
     *
     * 这里把外层的 aria-label 搬到内部 input 上。用 MutationObserver 覆盖
     * 动态渲染出来的下拉框。
     */
    /*
     * ===== Element 自带的英文 aria-label =====
     *
     * 实测全站 30 处英文标签：
     *   `Close`   × 23   （.el-dialog__headerbtn）
     *   `dialog`  × 7    （.el-dialog 本身）
     *
     * 两个都来自 Element 内建：
     *
     * ① 关闭按钮读屏念「Close」—— 一页中文里蹦出一个英文词。
     *
     * ② 更严重的是 `aria-label="dialog"`：对话框的可访问名称应该是**它的标题**
     *    （「搜索正文」「导入本地书籍」），而不是「dialog」这个类别词。
     *    读屏进到对话框只会念「dialog」，用户不知道打开的是哪一个。
     */
    const syncDialogLabels = () => {
      const closers = document.querySelectorAll('.el-dialog__headerbtn[aria-label="Close"]');
      for (let i = 0; i < closers.length; i++) {
        closers[i].setAttribute("aria-label", "关闭");
      }
      const dialogs = document.querySelectorAll('.el-dialog[aria-label="dialog"]');
      for (let i = 0; i < dialogs.length; i++) {
        const d = dialogs[i];
        if (!d.id) d.id = "el-dialog-" + i;
        const t = d.querySelector(".el-dialog__title");
        if (t && !t.id) t.id = d.id + "-title";
        if (t) {
          /* 用 aria-labelledby 指向可见标题：比复制一份字符串更好维护 */
          d.removeAttribute("aria-label");
          d.setAttribute("aria-labelledby", t.id);
        } else {
          d.setAttribute("aria-label", "对话框");
        }
      }
    };

    const syncSelectLabels = () => {
      /* ① el-select：名字在外层 div 上 */
      const selects = document.querySelectorAll(".el-select[aria-label]");
      for (let i = 0; i < selects.length; i++) {
        const outer = selects[i];
        const label = outer.getAttribute("aria-label");
        if (!label) continue;
        const inp = outer.querySelector("input.el-input__inner");
        if (inp && inp.getAttribute("aria-label") !== label) {
          inp.setAttribute("aria-label", label);
        }
      }
      /*
       * ② 普通 el-input：`aria-label` 能进组件实例的 $attrs（实测拿得到
       *    "选择书源"），但 Element 那个 `v-bind="$attrs"` 在某些路径上
       *    没把它落到内部 <input> 上。
       *
       *    这里从实例的 $attrs 读出来，直接写进内部 input。
       *    覆盖 VirtualSelect 那种「看起来是输入框、实际是 popover 触发器」
       *    的控件 —— 它内部只有 placeholder（内容是「📚 梧桐中文」这种当前值），
       *    按指南第 475 条不能当标签。
       */
      const inputs = document.querySelectorAll(".el-input");
      for (let i = 0; i < inputs.length; i++) {
        const wrap = inputs[i];
        const vm = wrap.__vue__;
        const label = vm && vm.$attrs ? vm.$attrs["aria-label"] : null;
        if (!label) continue;
        const inp = wrap.querySelector("input.el-input__inner, textarea.el-textarea__inner");
        if (inp && inp.getAttribute("aria-label") !== label) {
          inp.setAttribute("aria-label", label);
        }
      }
    };
    syncSelectLabels();
    syncDialogLabels();
    this.__selectLabelObserver = new MutationObserver(() => {
      syncSelectLabels();
      syncDialogLabels();
    });
    this.__selectLabelObserver.observe(document.body, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ["aria-label"]
    });

    document.addEventListener(
      "keydown",
      e => {
        if (e.key !== "Tab") {
          return;
        }
        const wraps = Array.from(
          document.querySelectorAll(
            ".el-dialog__wrapper, .el-message-box__wrapper, .el-drawer__wrapper"
          )
        ).filter(w => getComputedStyle(w).display !== "none");
        if (!wraps.length) {
          return;
        }
        const wrap = wraps[wraps.length - 1];
        const focusables = Array.from(
          wrap.querySelectorAll(
            'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'
          )
        ).filter(el => el.getClientRects().length > 0);
        if (!focusables.length) {
          return;
        }
        const first = focusables[0];
        const last = focusables[focusables.length - 1];
        const active = document.activeElement;
        if (!wrap.contains(active)) {
          e.preventDefault();
          (e.shiftKey ? last : first).focus();
          return;
        }
        if (e.shiftKey && active === first) {
          e.preventDefault();
          last.focus();
        } else if (!e.shiftKey && active === last) {
          e.preventDefault();
          first.focus();
        }
      },
      true
    );

    /*
     * 关掉对话框后焦点回到哪？
     *
     * 实测：在「是否保存章节内容?」弹框里按 Esc 关掉，activeElement 变成 `body`
     * —— Element 不恢复焦点。键盘用户关掉一个框之后失去了位置，
     * 得从页首重新 Tab 几十次才能回到刚才那个按钮。
     *
     * 这里记下「模态框出现时焦点在哪」，最后一个模态框关掉时还回去。
     *
     * 用 MutationObserver 而不是 setInterval：只在 DOM 真的变了才算一次，
     * 并且用 rAF 合并同一帧内的多次变化。
     */
    let lastFocusedBeforeModal = null;
    let modalOpen = false;
    let focusCheckQueued = false;
    const checkModalFocus = () => {
      focusCheckQueued = false;
      const anyOpen = Array.from(
        document.querySelectorAll(
          ".el-dialog__wrapper, .el-message-box__wrapper, .el-drawer__wrapper"
        )
      ).some(w => getComputedStyle(w).display !== "none");
      if (anyOpen && !modalOpen) {
        modalOpen = true;
        lastFocusedBeforeModal = document.activeElement;
      } else if (!anyOpen && modalOpen) {
        modalOpen = false;
        const target = lastFocusedBeforeModal;
        lastFocusedBeforeModal = null;
        if (
          target &&
          target !== document.body &&
          typeof target.focus === "function" &&
          document.contains(target)
        ) {
          target.focus();
        }
      }
    };
    const focusObserver = new MutationObserver(() => {
      if (focusCheckQueued) {
        return;
      }
      focusCheckQueued = true;
      requestAnimationFrame(checkModalFocus);
    });
    focusObserver.observe(document.body, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ["style", "class"]
    });

    /*
     * 扫描器报了书架页 12 个「cursor:pointer 但键盘到不了」，逐个核实：
     *
     *   DIV.book × 11  → **假阳性**。书卡外层只是个容器，没有 @click；
     *                    真正可点的是内部的 .cover-img / .info，两者
     *                    早就带 tabindex="0" role="button" 了。
     *                    我一开始也给它加了 tabindex，结果是一个**按了没反应
     *                    的 Tab 停靠点** —— 实测按 Enter 什么都不发生、路由不变。
     *                    已撤销。
     *   .el-notification__closeBtn → **真的**。Element 的通知关闭按钮是 div，
     *                    tabIndex=-1，键盘关不掉一条 45 秒才自己消失的提示。
     *   SPAN.version-text → **真的**，@click="updateForce"，已在模板里改。
     *
     * 所以这里只升级运行时生成的那一个。
     */
    const upgradeClickableBlocks = () => {
      /*
       * 第 123 轮扫「cursor:pointer 但键盘到不了」时，阅读设置里最后剩下 4 个
       * 都指向 el-color-picker。这一轮验清楚了：
       *
       *   .el-color-picker__trigger   DIV   tabindex=null
       *   选择器自己的 input          w=0（隐藏的，拿不到焦点）
       *   input.focus() 之后          activeElement 仍然是 BODY
       *
       * 也就是**真的点不到**，不是误报。
       */
      /*
       * 全项目扫「class 里带 btn + @click，但既没 tabindex 也不是 <button>」，
       * 除阅读页那 6 个已经在模板里改掉的之外，还剩这些：
       *
       *   App.vue:19             .float-right.span-btn   登录/注册切换
       *   BookSource.vue × 3     .span-btn               书源管理
       *   FileManager.vue × 2    .float-right.span-btn   导入 / 解析
       *   License.vue:4          .float-right.span-btn   授权管理（而且在编译产物里）
       *   RssSourceList.vue × 2  .float-right.span-btn   导入 / 编辑
       *   ReadSettings.vue:173   .upload-bg-btn          上传背景图
       *   Index.vue:484          .float-right.span-btn   清空/恢复默认/导出/新增
       *
       * 其中 License.vue 和 Index.vue 那两条是塞在一整行里的 span，
       * 改模板容易改坏；而 ReadSettings 的两个 .span-btn 运行时已经被覆盖。
       * 与其逐个文件改模板，不如把这几类一起纳入这个升级器。
       */
      const sel = [
        ".el-notification__closeBtn",
        ".el-message__closeBtn",
        ".el-color-picker__trigger",
        ".span-btn",
        ".upload-bg-btn"
      ].join(", ");
      Array.from(document.querySelectorAll(sel)).forEach(el => {
        if (el.dataset.kbdReady === "1") {
          return;
        }
        el.dataset.kbdReady = "1";
        if (!el.hasAttribute("tabindex")) {
          el.setAttribute("tabindex", "0");
        }
        if (!el.getAttribute("role")) {
          el.setAttribute("role", "button");
        }
        if (!el.getAttribute("aria-label")) {
          /*
           * **先用自己的文字**。
           *
           * 第一版这里对非颜色选择器一律写 "关闭"，结果：
           *     清空    aria-label="关闭"
           *     新增    aria-label="关闭"
           *     导出    aria-label="关闭"
           * 读屏会念成「清空，关闭」「新增，关闭」——比没有名字更糟。
           * 只有真正没有文字的图标按钮才该落到 "关闭"。
           */
          const own = (el.innerText || "").replace(/\s+/g, " ").trim();
          el.setAttribute(
            "aria-label",
            own
              ? own.slice(0, 30)
              : el.classList.contains("el-color-picker__trigger")
              ? "选择颜色"
              : "关闭"
          );
        }
        el.addEventListener("keydown", e => {
          if (e.key === "Enter" || e.key === " " || e.key === "Spacebar") {
            e.preventDefault();
            el.click();
          }
        });
      });
    };
    /*
     * **把 el-form-item 的 label 真正关联到里面的 input。**
     *
     * Element 只在 `<el-form-item prop="x">` 时才生成 `for` / `id`。
     * 而项目里 28 处表单都只写了 `label="用户名"` 没写 `prop` ——
     * 实测结果：
     *
     *     label 文字   用户名
     *     label 的 for  null
     *     input 的 id   ""
     *     input 的 aria null
     *     关联成功      false
     *
     * 也就是说读屏念到那个输入框时，只会说「文本框，空白」。
     * **登录框也在其中** —— 入口就卡住，后面做得再对也用不上。
     *
     * 逐个手改 28 处不如在这里一次解决：给每个带 label 的 form-item
     * 生成 id、把 for 指过去。以后新加的表单也自动受益。
     */
    const linkFormLabels = () => {
      Array.from(document.querySelectorAll(".el-form-item")).forEach(item => {
        if (item.dataset.labelLinked === "1") {
          return;
        }
        const label = item.querySelector(".el-form-item__label");
        const field = item.querySelector(
          "input:not([type=hidden]):not([type=file]), textarea"
        );
        if (!label || !field) {
          return;
        }
        // 已经有名称的不要动
        if (
          field.getAttribute("aria-label") ||
          field.getAttribute("aria-labelledby") ||
          (field.id && document.querySelector('label[for="' + field.id + '"]'))
        ) {
          item.dataset.labelLinked = "1";
          return;
        }
        const text = (label.innerText || "").trim();
        if (!text) {
          return;
        }
        if (!field.id) {
          field.id = "fi-" + Math.random().toString(36).slice(2, 9);
        }
        field.setAttribute("aria-label", text);
        item.dataset.labelLinked = "1";
      });
    };

    this.$nextTick(upgradeClickableBlocks);
    this.$nextTick(linkFormLabels);
    let upQueued = false;
    this.clickableObserver = new MutationObserver(() => {
      if (upQueued) {
        return;
      }
      upQueued = true;
      requestAnimationFrame(() => {
        upQueued = false;
        upgradeClickableBlocks();
        linkFormLabels();
      });
    });
    this.clickableObserver.observe(document.body, {
      childList: true,
      subtree: true
    });

    /*
     * Element 的分页/滑块是运行时生成的，补名称要跟着 DOM 变化重跑。
     * 用防抖的 MutationObserver，只观察 aria-label 缺失这一个目的，
     * 开销可以接受（数量级：几十个节点）。
     */
    this.decorateA11yControls();
    if (typeof MutationObserver !== "undefined") {
      let pending = null;
      this.__a11yObserver = new MutationObserver(() => {
        if (pending) return;
        pending = setTimeout(() => {
          pending = null;
          this.decorateA11yControls();
        }, 300);
      });
      this.__a11yObserver.observe(document.body, { childList: true, subtree: true });
    }
    document.documentElement.style.setProperty(
      "--vh",
      `${window.innerHeight * 0.01}px`
    );
    window.reader = this;

    /* 键盘激活：.setting-btn / .title-btn 在模板里统一加了
       tabindex="0" role="button"，但它们有的是 el-tag 渲染的 span、
       有的是 div，浏览器不会自己把 Enter/Space 变成 click。
       这里用一个全局监听器统一处理，避免在 50 个元素上各绑一遍。
       （Vue 2 的 @click 是 addEventListener，所以 el.click() 能触发它。） */
    this._kbActivate = (e) => {
      if (e.key !== "Enter" && e.key !== " " && e.key !== "Spacebar") return;
      const t = e.target;
      if (!t || typeof t.matches !== "function") return;
      if (!t.matches(".setting-btn, .title-btn, .tool-icon")) return;
      e.preventDefault();
      e.stopPropagation();
      t.click();
    };
    document.addEventListener("keydown", this._kbActivate);
  },
  beforeDestroy() {
    if (this._kbActivate) {
      document.removeEventListener("keydown", this._kbActivate);
      this._kbActivate = null;
    }
  },
  computed: {
    isNight() {
      return this.$store.getters.isNight;
    },
    autoTheme() {
      return this.$store.getters.config.autoTheme;
    },
    dialogWidth() {
      return this.$store.getters.dialogSmallWidth;
    },
    dialogTop() {
      return this.$store.getters.dialogTop;
    },
    showLogin: {
      get() {
        return this.$store.state.showLogin;
      },
      set(value) {
        this.$store.commit("setShowLogin", value);
      }
    },
    connected() {
      return this.$store.state.connected;
    },
    showBookInfo: {
      get() {
        return this.$store.state.showBookInfo;
      },
      set(val) {
        this.$store.commit("setShowBookInfo", val);
      }
    }
  },
  watch: {
    isNight(val) {
      this.setTheme(val);
    },
    autoTheme(val) {
      this.autoSetTheme(val);
    },
    /* 原来这里写的是 miniInterface()，但 App.vue 里**没有**这个 computed，
       watcher 监视的是一个不存在的属性，永远不会触发。
       结果 body 上的 .mini-interface 类只在 beforeMount 时加过一次
       （那时 store 还没从缓存同步完），而「手机模式」正是靠这个类
       强制移动端布局 —— 宽屏下切过去什么都不变。 */
    "$store.state.miniInterface"() {
      this.setMiniInterfaceClass();
    },
    connected(val) {
      if (val) {
        // 连接后端成功，加载自定义样式
        window.customCSSLoad ||
          window.loadLink(this.$store.getters.customCSSUrl, () => {
            window.customCSSLoad = true;
          });
      }
    },
    "$store.state.config.pageType": function() {
      this.setPageTypeClass();
    },
    showReplaceRuleForm(val) {
      if (!val) {
        if (this.replaceRuleCallback) {
          this.replaceRuleCallback();
          this.replaceRuleCallback = null;
        }
      }
    },
    showBookmarkForm(val) {
      if (!val) {
        if (this.bookmarkCallback) {
          this.bookmarkCallback();
          this.bookmarkCallback = null;
        }
      }
    },
    showLogin(val) {
      if (!val) {
        this.isLogin = true;
      }
    }
  },
  methods: {
    /* 跳转链接的落点：找书列表里第一个可聚焦项并聚焦它。
       不做成 <a href="#id">，因为书架容器有三套模板分支
       （列表视图 / 网格视图 / VirtList），加 id 要改三处且容易改错。 */
    /*
     * 给 Element 自己生成的、没有可访问名称的控件补上名称。
     *
     * 实测（扫描全部 150 个可聚焦元素）发现三类：
     *   1. `.el-pagination .btn-prev` / `.btn-next` —— 只有图标，
     *      aria-label / title / 文本全空，读屏只念「按钮」
     *   2. `.el-slider__button-wrapper` —— tabindex=0 但没有 role，
     *      读屏不知道这是个滑块，也不知道调的是什么
     *   3. `input.el-input__inner` —— 有 placeholder，浏览器会拿它当名称
     *      回退，可以接受，不动
     *
     * 这些都是 Element 组件内部生成的 DOM，改属性比改组件实现安全得多。
     * 幂等：已经有 aria-label 的不覆盖。
     */
    decorateA11yControls() {
      document.querySelectorAll(".el-pagination .btn-prev").forEach(el => {
        if (!el.getAttribute("aria-label")) el.setAttribute("aria-label", "上一页");
      });
      document.querySelectorAll(".el-pagination .btn-next").forEach(el => {
        if (!el.getAttribute("aria-label")) el.setAttribute("aria-label", "下一页");
      });
      document.querySelectorAll(".el-slider__button-wrapper").forEach(el => {
        if (!el.getAttribute("role")) el.setAttribute("role", "slider");
        if (!el.getAttribute("aria-label")) el.setAttribute("aria-label", "调节滑块");
        if (!el.hasAttribute("aria-valuenow")) el.setAttribute("aria-valuenow", "0");
      });
    },
    skipToShelfList() {
      const first =
        document.querySelector(".shelf-wrapper .virt-list__item .info") ||
        document.querySelector(".shelf-wrapper .virt-list__item .cover-img") ||
        document.querySelector(".shelf-wrapper .virt-list__item");
      if (first) {
        if (!first.hasAttribute("tabindex")) first.setAttribute("tabindex", "-1");
        first.focus();
      }
    },
    autoSetTheme(autoTheme) {
      if (autoTheme) {
        if (window.matchMedia("(prefers-color-scheme: dark)").matches) {
          // 是暗色模式
          this.$store.commit("setNightTheme", true);
        } else {
          // 非暗色模式
          this.$store.commit("setNightTheme", false);
        }
      }
    },
    setTheme(isNight) {
      if (isNight) {
        document.body.className =
          (document.body.className || "").replace("night-theme", "") +
          " night-theme";
      } else {
        document.body.className = (document.body.className || "").replace(
          "night-theme",
          ""
        );
      }
      // 把主题同步到 <html> 的 data-theme / data-night。
      // 之前只设了 body.night-theme，而 styles/tokens.css 里那套
      // [data-theme][data-night] 的映射从未被触发——等于 token 的夜间值
      // 一直没生效，夜间全靠 .night-theme 里的硬编码色值在撑。
      // 现在两套并行：旧 class 保留（不影响既有样式），data-* 让 token 生效。
      try {
        const root = document.documentElement;
        root.dataset.theme = root.dataset.theme || "modern";
        root.dataset.night = isNight ? "true" : "false";
      } catch (e) {
        // 极老浏览器不支持 dataset，忽略即可，不影响 .night-theme 那套
      }
    },
    setMiniInterfaceClass() {
      if (this.$store.state.miniInterface) {
        document.body.className =
          (document.body.className || "").replace("mini-interface", "") +
          " mini-interface";
      } else {
        document.body.className = (document.body.className || "").replace(
          "mini-interface",
          ""
        );
      }
    },
    setPageTypeClass() {
      if (this.$store.getters.isKindlePage) {
        document.body.className =
          (document.body.className || "").replace("kindle-page", "") +
          " kindle-page";
      } else {
        document.body.className = (document.body.className || "").replace(
          "kindle-page",
          ""
        );
      }
    },
    cancel() {
      this.showLogin = false;
      this.loginForm = {
        username: "",
        password: "",
        code: ""
      };
    },
    async login() {
      const res = await Axios.post("/login", {
        ...this.loginForm,
        isLogin: this.isLogin
      });
      if (res.data.isSuccess) {
        this.$store.commit("setShowLogin", false);
        this.$nextTick(() => {
          this.$store.commit("setLoginAuth", true);
        });
        if (this.remember && res.data.data && res.data.data.accessToken) {
          this.$store.commit("setToken", res.data.data.accessToken);
        }
        this.getUserInfo().then(() => {
          this.$store.dispatch("syncFromLocalStorage");
          this.init(true);
        });
      }
    },
    async init(refresh) {
      if (this.initing) {
        refresh &&
          setTimeout(() => {
            this.init(refresh);
          }, 100);
        return;
      }
      this.initing = true;
      if (refresh || !this.$store.state.shelfBooks.length) {
        await this.loadBookShelf().catch(() => {
          this.initing = false;
        });
      }
      await Promise.all([
        // 加载书源列表
        this.loadBookSource(refresh),
        // 加载分组列表
        this.loadBookGroup(refresh),
        // 加载RSS订阅列表
        this.loadRssSources(refresh),
        // 加载替换规则
        this.loadReplaceRules(refresh),
        // 加载书签
        this.loadBookmarks(refresh),
        // 加载 HttpTTS 朗读接口列表（缺了这条，HttpTTS 模式永远没有条目可选）
        this.loadHttpTTS(refresh)
      ]);
      // 加载书架
      this.initing = false;
    },
    getUserInfo() {
      return networkFirstRequest(
        () => Axios.get(this.api + "/getUserInfo"),
        "userInfo"
      ).then(
        res => {
          this.$store.commit("setConnected", true);
          if (res.data.isSuccess) {
            this.$store.commit("setIsSecureMode", res.data.data.secure);
            if (res.data.data.secure && res.data.data.secureKey) {
              this.$store.commit("setShowManagerMode", true);
            }
            if (res.data.data.userInfo) {
              this.$store.commit("setUserInfo", res.data.data.userInfo);
            }
          }
        },
        error => {
          this.$message.error(
            "加载用户信息失败 " + errText(error)
          );
        }
      );
    },
    loadTxtTocRules() {
      return cacheFirstRequest(
        () => Axios.get("/getTxtTocRules"),
        "txtTocRules"
      ).then(
        res => {
          const data = res.data.data || [];
          this.$store.commit("setTxtTocRules", data);
        },
        error => {
          this.$message.error(
            "加载txt章节规则失败 " + errText(error)
          );
        }
      );
    },
    showEditorListener(title, content, callback) {
      this.editorTitle = title;
      this.editorContent = content;
      this.showEditor = true;
      this.callback = callback;
      this.$nextTick(() => {
        this.initEditor();
      });
    },
    showReplaceRuleFormListener(replaceRule, isAddReplaceRule, callback) {
      this.replaceRule = replaceRule;
      this.isAddReplaceRule = isAddReplaceRule;
      this.replaceRuleCallback = callback;
      this.showReplaceRuleForm = true;
    },
    loadBookShelf(refresh, api) {
      api = api || this.api;
      return networkFirstRequest(
        () => Axios.get(api + "/getBookshelf?refresh=" + (refresh ? 1 : 0)),
        "getBookshelf@" + this.currentUserName
      )
        .then(response => {
          /*
           * **回退到缓存时不能标「已连接」。**
           *
           * networkFirstRequest 在网络失败时会返回缓存，并带上 __fromCache。
           * 原来这里无条件 setConnected(true)，于是后端停了、界面照样说连上了，
           * 而 .catch() 永远不触发 —— 用户点「刷新」，6 秒内一个提示都没有。
           *
           * 实测（backend 停掉、点刷新）：
           *     每 250ms 采样 24 次   提示 **[]**
           *     connected            **true**
           */
          if (!response.__fromCache) {
            this.$store.commit("setConnected", true);
          }
          if (response.data.isSuccess) {
            this.$store.commit("setShelfBooks", response.data.data);
          }
          /*
           * 用户明确点了「刷新」，却只拿到缓存 —— 这是失败，要说出来。
           * 「失败」判据要求回答三件事：什么失败了、能不能重试、入口在哪。
           */
          if (refresh && response.__fromCache) {
            /*
             * 第二个参数传**字符串**就直接当原因用；传 Error 会走 errText()。
             *
             * 第一版我传的是 new Error("network unreachable")，
             * 结果通知里出现了一句英文「network unreachable」——
             * 中文界面里漏出内部英文串。
             */
            this.$retryableError(
              "刷新书籍信息失败",
              "后端没有响应，现在显示的是上次缓存的数据",
              () => {
                this.loadBookShelf(true).catch(() => {});
              }
            );
          }
        })
        .catch(error => {
          this.$store.commit("setConnected", false);
          this.$retryableError("书架加载失败", error, () => {
            this.loadBookShelf(true).catch(() => {});
          });
          throw error;
        });
    },
    loadBookGroup(refresh) {
      return cacheFirstRequest(
        () => Axios.get(this.api + "/getBookGroups"),
        "bookGroup@" + this.currentUserName,
        refresh
      ).then(
        res => {
          if (res.data.isSuccess) {
            this.$store.commit("setBookGroupList", res.data.data || []);
          }
        },
        error => {
          this.$retryableError("分组列表加载失败", error, () => {
            this.loadBookGroup(true);
          });
        }
      );
    },
    loadRssSources(refresh) {
      return cacheFirstRequest(
        () =>
          Axios.get(this.api + "/getRssSources", {
            params: {
              simple: 1
            }
          }),
        "rssSources@" + this.currentUserName,
        refresh
      ).then(
        res => {
          const data = res.data.data || [];
          this.$store.commit("setRssSourceList", data);
        },
        error => {
          this.$message.error(
            "加载RSS订阅列表失败 " + errText(error)
          );
        }
      );
    },
    loadBookSource(refresh) {
      /*
       * 必须是 networkFirstRequest，不能用 cacheFirstRequest。
       *
       * cacheFirstRequest 先读缓存、不打网络 —— 书源表一旦缓存住就再也不更新。
       * 实测：后端 getBookSources?simple=1 返回 2885 条，界面「书源管理」却一直
       * 显示「共 429 条」（那是早先某次加载留下的缓存），用户会以为自己
       * 两千多条书源丢了。
       *
       * 书签和替换规则之前也是这个毛病（缓存冻结在 0 条），同样改成 network first。
       */
      return networkFirstRequest(
        () =>
          Axios.get(this.api + "/getBookSources", {
            params: {
              simple: 1
            }
          }),
        "bookSourceList@" + this.currentUserName,
        refresh
      ).then(
        res => {
          if (res.data.isSuccess) {
            this.$store.commit("setBookSourceList", res.data.data || []);
          }
        },
        error => {
          this.$retryableError("书源列表加载失败", error, () => {
            this.loadBookSource(true);
          });
        }
      );
    },
    /*
     * HttpTTS（自定义朗读接口）列表。
     *
     * 这个方法是「补」出来的 —— 原来 components/HttpTTS.vue 里有三处
     * `this.$root.$children[0].loadHttpTTS(true)`（保存/编辑/删除之后刷新），
     * 但全项目 **从来没有定义过 loadHttpTTS**，store 里的 setHttpTTS 也一次
     * 没被调用过。结果就是 state.httpTTS 永远是 []：
     *
     *   - 朗读方式切到「HttpTTS」后，语音下拉是空的，无条目可选
     *   - 在「我的 → HttpTTS」里新增了条目，列表也不会刷新
     *   - 保存后那行调用会抛 TypeError，被 .then 吞掉，用户看不到任何异常
     *
     * 也就是说这个功能整个是死的。
     */
    loadHttpTTS(refresh) {
      return cacheFirstRequest(
        () => Axios.get(this.api + "/httpTTS/list"),
        "httpTTSList@" + this.currentUserName,
        refresh
      ).then(
        res => {
          if (!res.data.isSuccess) return;
          const list = res.data.data || [];
          this.$store.commit("setHttpTTS", list);
          /*
           * 选中的 HttpTTS 条目已经被删掉时，回退到浏览器朗读。
           *
           * 否则朗读方式会一直停在 httpTTS 上、voiceName 指向一个不存在的条目 ——
           * 每次打开都会在后台触发一次朗读失败，用户看到的是一条永远弹不完的
           * 「朗读失败 / 格式不支持，或后端返回了空音频」，而且完全不知道
           * 是自己删条目留下的。
           */
          const cfg = this.$store.state.speechVoiceConfig || {};
          if (cfg.ttsType === "httpTTS") {
            const exists = list.some(x => x.name === cfg.voiceName);
            if (!exists) {
              const fallback = (this.$store.state.speechVoiceConfig &&
                (window.speechSynthesis && window.speechSynthesis.getVoices
                  ? (window.speechSynthesis.getVoices()[0] || {}).name
                  : "")) || "";
              this.$store.commit("setSpeechVoiceConfig", {
                ...cfg,
                ttsType: "local",
                voiceName: fallback || cfg.voiceName
              });
              this.$message.info("原来选的朗读接口已被删除，已切回浏览器朗读");
            }
          }
        },
        error => {
          this.$retryableError("朗读接口列表加载失败", error, () => {
            this.loadHttpTTS(true);
          });
        }
      );
    },
    loadReplaceRules(refresh) {
      /*
       * 用 networkFirstRequest 而不是 cacheFirstRequest。
       *
       * cacheFirstRequest 命中缓存就直接返回、**永远不打网络**。对「书源列表」
       * 这种只在导入时变的大数据可以接受，但书签和替换规则是**用户随时会改**的
       * 小数据：在另一台设备上加了一条，这边永远看不到。
       *
       * 实测踩到：接口加了一条书签，页面上书签列表一直是 0 条，点无可点。
       *
       * networkFirst 会先打网络、失败才退回缓存 —— 离线仍然能用，在线时是新的。
       */
      return networkFirstRequest(
        () => Axios.get(this.api + "/getReplaceRules"),
        "replaceRule@" + this.currentUserName
      ).then(
        res => {
          if (res.data.isSuccess) {
            this.$store.commit("setFilterRules", res.data.data || []);
          }
        },
        error => {
          this.$message.error(
            "加载替换规则失败 " + errText(error)
          );
        }
      );
    },
    loadBookmarks(refresh) {
      /*
       * 用 networkFirstRequest 而不是 cacheFirstRequest。
       *
       * cacheFirstRequest 命中缓存就直接返回、**永远不打网络**。对「书源列表」
       * 这种只在导入时变的大数据可以接受，但书签和替换规则是**用户随时会改**的
       * 小数据：在另一台设备上加了一条，这边永远看不到。
       *
       * 实测踩到：接口加了一条书签，页面上书签列表一直是 0 条，点无可点。
       *
       * networkFirst 会先打网络、失败才退回缓存 —— 离线仍然能用，在线时是新的。
       */
      return networkFirstRequest(
        () => Axios.get(this.api + "/getBookmarks"),
        "bookmark@" + this.currentUserName
      ).then(
        res => {
          if (res.data.isSuccess) {
            this.$store.commit("setBookmarks", res.data.data || []);
          }
        },
        error => {
          this.$message.error("加载书签失败 " + errText(error));
        }
      );
    },
    async isInShelf(book, addTip) {
      if (!book || !book.bookUrl || !book.origin) {
        this.$message.error("书籍信息错误");
        return false;
      }
      // 判断是否加入了书架
      const isInShelf = this.$store.getters.shelfBooks.find(
        v => v.bookUrl === book.bookUrl
      );
      if (!isInShelf) {
        if (addTip) {
          const res = await this.$confirm(addTip, "提示", {
            confirmButtonText: "确定",
            cancelButtonText: "取消",
            type: "warning"
          }).catch(() => {
            return false;
          });
          if (!res) {
            return false;
          }
          // 加入书架
          return Axios.post(this.api + "/saveBook", book).then(
            res => {
              if (res.data.isSuccess) {
                return true;
              }
            },
            /*
             * 原来这个拒绝回调连参数都没接：
             *     () => { this.$message.error("导入书籍失败"); return false; }
             * 错误对象就在手边，却被直接丢掉。
             * errText 已经把这个文件里十几处都覆盖了，唯独这里没跟上。
             */
            error => {
              this.$message.error("导入书籍失败 · " + errText(error));
              return false;
            }
          );
        }
      }
      return !!isInShelf;
    },
    getBookContent(chapterIndex, options, refresh, cache, book) {
      book = book || {
        name: this.$store.getters.readingBook.name,
        author: this.$store.getters.readingBook.author,
        bookUrl: this.$store.getters.readingBook.bookUrl
      };
      const params = {
        url: book.bookUrl,
        index: chapterIndex
      };
      if (refresh) {
        params.refresh = 1;
      }
      if (cache) {
        params.cache = 1;
      }
      return cacheFirstRequest(
        () =>
          Axios.post(this.api + "/getBookContent", params, {
            timeout: 30000,
            ...options
          }),
        book.name +
          "_" +
          book.author +
          "@" +
          book.bookUrl +
          "@chapterContent-" +
          chapterIndex,
        refresh
      );
    },
    initEditor() {
      const editor = this.$refs.editorRef;
      if (!editor) {
        /*
         * 这里原来**没有 return**：排了一次重试之后继续往下跑，
         * 拿 editor=undefined 去建 CodeJar，必抛异常，而下面那个 catch 是空的 ——
         * 于是「编辑器没初始化成功」这件事被完全吞掉。
         *
         * 后果：用户打开编辑对话框，看到的是一块**不能编辑的静态文本**，
         * 点保存只会得到「书源链接不能为空」，完全不知道是编辑器坏了。
         */
        setTimeout(() => {
          this.initEditor();
        }, 10);
        return;
      }
      try {
        this.jar = CodeJar(editor, Prism.highlightElement, { tab: "\t" });

        // Update code
        this.jar.updateCode(this.editorContent);

        // Listen to updates
        this.jar.onUpdate(code => {
          // console.log(code);
          this.editorContent = code;
        });
      } catch (e) {
        // 编辑器初始化失败要让人知道，不能静默 —— 否则用户面对一块不能编辑的文本
        console.error("[editor] 初始化失败：", e);
        this.$message.error("编辑器没加载起来，这个对话框现在不能改内容。可以关掉重开一次");
      }
    },
    closeEditor() {
      this.jar && this.jar.destroy && this.jar.destroy();
      this.showEditor = false;
      this.editorTitle = "";
      this.editorContent = "";
      this.callback = null;
    },
    saveEditor() {
      /*
       * 保存时必须以**界面上显示的文本**为准，不能用缓存的 this.editorContent。
       *
       * CodeJar 的 onUpdate 在两种情况下会漏：初始化竞态、以及「选中一段再整体替换」
       * 这类一次性修改。一旦漏掉，this.editorContent 就停在旧内容上 ——
       * 用户看到的和发出去的完全是两份东西，改的会被静默丢弃。
       *
       * 实测：界面上显示 `{"bookSourceUrl":"https://no.invalid/e2e",…}`（124 字），
       * 而 this.editorContent 还是 806 字的旧模板；直接保存会把旧模板发出去。
       */
      const editor = this.$refs.editorRef;
      const live = editor && typeof editor.innerText === "string"
        ? editor.innerText
        : this.editorContent;
      if (editor && typeof editor.innerText === "string") {
        this.editorContent = live;   // 顺手把模型校准回界面
      }
      if (this.callback) {
        this.callback(live, () => {
          this.closeEditor();
        });
      }
    },
    closeViewer() {
      this.$store.commit("setPreviewImgList", false);
    },
    async deleteBook(book) {
      if (!(book && (book.name || book.bookUrl))) {
        this.$message.error("书籍信息错误");
        return;
      }
      const res = await this.$confirm(
        "此操作将删除书籍信息以及阅读进度, 是否继续?",
        "提示",
        {
          confirmButtonText: "确定",
          cancelButtonText: "取消",
          type: "warning"
        }
      ).catch(() => {
        return false;
      });
      if (!res) {
        return;
      }
      Axios.post(this.api + "/deleteBook", book).then(
        res => {
          if (res.data.isSuccess) {
            /*
             * 删掉的如果正是「当前在读」的那本书，要把阅读状态一起收掉。
             *
             * 否则 readingBook 还指着这本已经不存在于书架的书：目录加载会失败、
             * 存进度会 404，而阅读页又是 keep-alive 的，看起来就是「书还在、
             * 但怎么点都不对」。和「删书源 / 删分组 / 删朗读接口」是同一类
             * —— 配置里留着一个已经不存在的东西。
             */
            const reading = this.$store.getters.readingBook || {};
            const sameBook =
              reading.bookUrl && book.bookUrl && reading.bookUrl === book.bookUrl;
            if (sameBook) {
              this.$store.commit("clearReadingBook");
              if (this.$route && this.$route.path !== "/") {
                this.$router.push("/").catch(() => {});
              }
              this.$message.info("正在读的这本书已删除，已退回书架");
            } else {
              this.$message.success("删除成功");
            }
            this.loadBookShelf();
          }
        },
        error => {
          this.$message.error("删除失败 " + errText(error));
        }
      );
    },
    // 与 JAR (reader-pro 3.2.14) App.vue 一致：阅读设置里的"保存/同步"依赖 $root.$children[0].saveUserConfig/restoreUserConfig
    async saveUserConfig(skipConfirm) {
      if (!window.localStorage) {
        this.$message.error("当前终端不支持localStorage");
        return;
      }
      if (!skipConfirm) {
        const res = await this.$confirm(
          "确认要备份当前终端的阅读配置、书架设置、搜索设置、自定义配置方案、朗读配置吗?",
          "提示"
        ).catch(() => {
          return false;
        });
        if (!res) {
          return;
        }
      }
      const userConfig = {};
      [
        "config",
        "shelfConfig",
        "searchConfig",
        "customConfigList",
        "speechVoiceConfig"
      ].forEach(key => {
        const val = getCache(key);
        if (val) {
          userConfig[key] = val;
        }
      });
      Axios.post(this.api + "/saveUserConfig", userConfig).then(
        res => {
          if (res.data.isSuccess) {
            this.$message.success("备份配置成功");
          }
        },
        error => {
          this.$message.error("备份配置失败 " + errText(error));
        }
      );
    },
    async restoreUserConfig(skipConfirm) {
      if (!window.localStorage) {
        this.$message.error("当前终端不支持localStorage");
        return;
      }
      if (!skipConfirm) {
        const res = await this.$confirm(
          "确认要从备份文件中恢复当前终端的阅读配置、书架设置、搜索设置、自定义配置方案、朗读方案吗?",
          "提示"
        ).catch(() => {
          return false;
        });
        if (!res) {
          return;
        }
      }
      Axios.get(this.api + "/getUserConfig").then(
        res => {
          if (res.data.isSuccess) {
            for (const key in res.data.data) {
              if (Object.hasOwnProperty.call(res.data.data, key)) {
                setCache(key, res.data.data[key]);
              }
            }
            this.$store.dispatch("syncFromLocalStorage");
            this.$message.success("同步配置成功");
          }
        },
        error => {
          this.$message.error("同步配置失败 " + errText(error));
        }
      );
    }
  }
};
</script>

<style>
#app {
  font-family: "Avenir", Helvetica, Arial, sans-serif;
  -webkit-font-smoothing: antialiased;
  -moz-osx-font-smoothing: grayscale;
  color: var(--c-text);
  margin: 0;
  height: 100%;
  /* height: calc(100% + var(--status-bar-height, 0px)); */
  position: relative;
}

@font-face {
  font-family: "reader-st";
  src: local("Songti SC"), local("Noto Serif CJK SC"),
    local("Source Han Serif SC"), local("Source Han Serif CN"), local("STSong"),
    local("宋体"), local("明体"), local("明朝"), local("Songti"),
    local("Songti TC"), /*iOS6+iBooks3*/ local("Song S"), local("Song T"),
    local("STBShusong"), local("TBMincho"), local("HYMyeongJo"),
    /*Kindle Paperwihite*/ local("DK-SONGTI");
}

@font-face {
  font-family: "reader-fs";
  src: local("STFangsong"), local("FangSong"), local("FangSong_GB2312"),
    local("amasis30"), local("仿宋"), local("仿宋_GB2312"), local("Yuanti"),
    local("Yuanti SC"), local("Yuanti TC"),
    /*iOS6+iBooks3*/ local("DK-FANGSONG");
}

@font-face {
  font-family: "reader-kt";
  src: local("Kaiti SC"), local("STKaiti"), local("Caecilia"), local("楷体"),
    local("楷体_GB2312"), local("Kaiti"), local("Kaiti SC"), local("Kaiti TC"),
    /*iOS6+iBooks3*/ local("MKai PRC"), local("MKaiGB18030C-Medium"),
    local("MKaiGB18030C-Bold"), /*Kindle Paperwihite*/ local("DK-KAITI");
}

@font-face {
  font-family: "reader-ht";
  src: local("Noto Sans CJK SC"), local("Source Han Sans SC"),
    local("Source Han Sans CN"), local("Microsoft YaHei"), local("PingFang SC"),
    local("Hiragino Sans GB"), local("黑体"), local("微软雅黑"), local("Heiti"),
    local("Heiti SC"), local("Heiti TC"), /*iOS6+iBooks3*/ local("MYing Hei S"),
    local("MYing Hei T"), local("TBGothic"),
    /*Kindle Paperwihite*/ local("DK-HEITI");
}
/*
 * 全站隐藏滚动条。
 *
 * modern-web-guidance 的 legacy-scan 扫出 13 条 ::-webkit-scrollbar，
 * 标准写法（scrollbar-width / scrollbar-color）全项目只有 2 处 —— 都在
 * Reader.vue 里，全局这条没有。
 *
 * 后果：Firefox 上滚动条照常显示，和 Chrome/Safari 观感不一致。
 *
 * 按指南的 Keep/Drop 判据：vendor 伪元素这条**保留**（墨水屏那台 WebView
 * 就是 Blink，只认这个），但旁边补上标准属性 —— 新版 Chromium 115+ 和
 * Firefox 都认 scrollbar-width，旧浏览器忽略它，退回 vendor 那条。
 */
* {
  scrollbar-width: none; /* Firefox 64+ / Chromium 121+ */
}

/*
 * ===== 表格体的滚动条要显出来 =====
 *
 * 全局把滚动条藏了（阅读页要清爽），但**表格不是阅读页**。
 *
 * 实测「书源管理」对话框：
 *   DOM 里 25 行（分页 25 条/页）
 *   .el-table__body-wrapper 高 257，scrollHeight 1225 → **968px 在下面**
 *   overflow-y: auto，能滚
 *   **scrollbarWidth: 0** —— 滚动条宽度为零
 *
 * 用户看到 5 行 + 一条横线，没有任何线索说明下面还有 20 行。
 * 这是「能用但不知道能用」——和判据里「能读、能点」是两回事。
 */
.el-table__body-wrapper {
  scrollbar-width: thin;
  /*
   * 用 token 而不是写死 rgba(255,255,255,…)：白色 thumb 在浅色主题的
   * 白底上完全看不见 —— 写死颜色等于只修了夜间那一半。
   * --c-text-tertiary 在深浅两个主题下都是「比正文淡、但仍可见」的一档。
   */
  scrollbar-color: var(--c-text-tertiary) transparent;
}

.el-table__body-wrapper::-webkit-scrollbar {
  display: block !important;
  width: 8px !important;
  height: 8px !important;
}

.el-table__body-wrapper::-webkit-scrollbar-thumb {
  background: var(--c-text-tertiary);
  border-radius: var(--radius-md);
}

.el-table__body-wrapper::-webkit-scrollbar-thumb:hover {
  background: var(--c-text-secondary);
}

.el-table__body-wrapper::-webkit-scrollbar-track {
  background: transparent;
}

/*
 * ===== 三个浮窗的滚动容器同样要显出来 =====
 *
 * 「切换书籍」「目录」「换源」用的都是 `.data-wrapper`：
 *
 *   实测「切换书籍」：
 *     .shelfbook-list   168 个 option，自身 12473px 高（不裁）
 *     .data-wrapper     clientH **300** / scrollH **12473** → 12173px 在下面
 *                       overflow-y: auto，**gutter 0**（滚动条被藏）
 *
 * 用户打开「切换书籍」只看到 4 本，不知道下面还有 164 本。
 * 和表格那个是同一个病 —— 全局隐藏滚动条误伤了所有 `overflow: auto` 的容器。
 *
 * 目录和换源共用同一个 `.data-wrapper`，所以一条规则修三个浮窗。
 */
.data-wrapper {
  scrollbar-width: thin;
  scrollbar-color: var(--c-text-tertiary) transparent;
}

.data-wrapper::-webkit-scrollbar {
  display: block !important;
  width: 6px !important;
  height: 6px !important;
}

.data-wrapper::-webkit-scrollbar-thumb {
  background: var(--c-text-tertiary);
  border-radius: var(--radius-sm);
}

.data-wrapper::-webkit-scrollbar-thumb:hover {
  background: var(--c-text-secondary);
}

.data-wrapper::-webkit-scrollbar-track {
  background: transparent;
}

*::-webkit-scrollbar {
  display: none;
  width: 0 !important;
  height: 0 !important;
}
/* 原来写的是 *:focus { outline: none !important } ——
   这一条把全站的焦点环全干掉了，键盘用户按 Tab 完全看不到焦点在哪。
   那是 2010 年代的做法（为了去掉鼠标点击后的虚线框）。

   现在拆成两条：
     :focus          → 不显示（鼠标点击时的观感还是干净的）
     :focus-visible  → 显示（键盘导航时给出清晰焦点）
   浏览器会自己判断是哪种输入方式。 */
/*
 * **默认给焦点环，只在支持 :focus-visible 的浏览器上把「鼠标点出来的」去掉。**
 *
 * 写成 `*:focus { outline: none }` + `*:focus-visible { outline: ... }` 是错的：
 * `:focus-visible` 是 Chrome 86+ 才有的。在更老的 WebView 上，
 * **后一条规则会因为选择器不认识被整条丢弃**，
 * 而前一条照样生效 —— 结果是**全站没有焦点环**。
 *
 * 这台设备是墨水屏低端 WebView，正好是「更老」那一档。
 *
 * 正确的顺序是反过来：
 *     *:focus                  → 有环（所有浏览器都能用）
 *     *:focus:not(:focus-visible) → 去掉环（只有认识的浏览器才跟这条）
 *
 * 不认识 :focus-visible 的浏览器会把第二条当作无效选择器丢弃，
 * 于是保留第一条的环 —— 鼠标点击时也显示环，这是可接受的降级。
 */
*:focus {
  outline: 2px solid var(--c-primary);
  outline-offset: 2px;
}

*:focus:not(:focus-visible) {
  outline: none;
}
.el-dialog .el-dialog__header {
  padding: 18px 44px 12px 20px;
  border-bottom: 1px solid var(--c-border-soft);
}
.el-dialog__header .el-dialog__headerbtn {
  margin: 0;
  font-size: 20px;
  line-height: 24px;
  width: 30px;
  height: 30px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-md);
  color: var(--c-text-tertiary);
  transition: background-color 0.14s ease, color 0.14s ease;
}
.el-dialog__header .el-dialog__headerbtn:hover {
  background-color: var(--c-surface-hover);
  color: var(--c-text);
}

/* 标题：18px/400 太弱，跟面板的 19px/600 对齐 */
.el-dialog__header .el-dialog__title {
  font-size: 16px;
  font-weight: 600;
  letter-spacing: -0.01em;
  color: var(--c-text);
}

/* 对话框里的输入框在浅色底上几乎没有边界（实测边框 #dcdfe6 但只有 1px
   且没有内阴影），给一个可读的表面色 */
.el-dialog .el-input__inner {
  background-color: var(--c-surface);
  border-color: var(--c-border);
}

/* 表格表头：Element 默认 #909399，在白底上只有 3.1:1，
   而表头是要被扫读的，提到次要文字色并加粗一档。
   注意选择器必须带 body 和 .el-table__cell —— 原来写的是
   `.el-table th > .cell`（特异性 0,2,1），会被 Element 自己的
   同名规则压掉，实测白天表头一直是 #909399。夜间那条之所以生效，
   是因为它用了 `.night-theme .el-table th.el-table__cell`（0,3,1）。 */
body .el-table th.el-table__cell > .cell {
  color: var(--c-text-secondary);
  font-weight: 600;
}

body .el-table td.el-table__cell > .cell {
  color: var(--c-text);
}

/* 空数据提示同样偏淡，同理加特异性 */
body .el-table__empty-text {
  color: var(--c-text-tertiary);
}

/* ------------------------------------------------------------------ */
/* Element UI 圆角统一                                                  */
/*                                                                     */
/* 这套界面大量依赖 Element 的默认组件（el-input / el-select /         */
/* el-button / el-tag / el-dialog），它们默认 4px 圆角、且各自为政。   */
/* 统一走 --radius token，换主题时能一起变（电纸书主题是 0/2/4px）。  */
/*                                                                     */
/* 只改圆角与过渡，不动尺寸、颜色、布局，风险最低。                    */
/* ------------------------------------------------------------------ */
/* 用 body 前缀而不是 #app：
   - #app 匹配不到 append-to-body 的弹窗（WebviewLogin 等挂在 body 上）
   - 单类选择器和 Element 自带的同名规则同特异性，而 Element 的样式
     注入在 App.vue 之后，平手时它赢（实测按钮还是 3px、输入框 4px）
   body 前缀给到 (0,2,0)，稳定压过 Element，又不会盖住组件的 scoped 规则。 */
body .el-input__inner,
body .el-textarea__inner,
body .el-select .el-input__inner {
  border-radius: var(--radius-md);
  transition: border-color 0.14s ease, background-color 0.14s ease;
}

body .el-button {
  border-radius: var(--radius-md);
  transition: transform 0.12s ease, border-color 0.12s ease,
    background-color 0.12s ease;
}

/* 原则 1：按下瞬间给反馈，不等 click */
body .el-button:active {
  transform: scale(0.97);
}

body .el-button--mini {
  border-radius: var(--radius-sm);
}

body .el-tag {
  border-radius: var(--radius-sm);
}

/* el-alert 之前压根没注册（Setting.vue 用了但 plugins/element.js 里没引），
   补注册后用的是 Element 默认的 4px 圆角 + 灰底，对齐到全站语言。 */
/* Element 的 .el-alert--info.is-light 是 (0,2,0)，压过 body .el-alert 的 (0,1,1)。
   加回 .is-light 到 (0,2,1) 才盖得住。 */
body .el-alert,
body .el-alert.is-light {
  border-radius: var(--radius-lg);
  background-color: var(--c-surface);
  border: 1px solid var(--c-border-soft);
  color: var(--c-text);
}

body .el-alert .el-alert__title {
  color: var(--c-text);
  font-weight: 600;
}

body .el-alert .el-alert__description {
  color: var(--c-text-secondary);
}

/* 注意：这里**不能**加 #app 前缀。WebviewLogin 这类对话框用的是
   append-to-body，挂在 body 上而不是 #app 里 —— 加了前缀就匹配不到，
   实测它的 900px 宽度会溢出 767 视口（max-width 算出来是 none）。 */
.el-dialog {
  border-radius: var(--radius-lg);
  overflow: hidden;
  /* 弹窗宽度都是组件里写死的（500 / 750 / 1000...），不随视口收口。
     实测 767px 视口下授权管理是 750 宽（两侧各剩 8px），
     书源管理的 1000 宽会直接溢出。这里统一加一个上限。 */
  max-width: calc(100vw - 32px);
  box-sizing: border-box;
}

/* 下拉/浮层都是 append-to-body（实测 parentTag 是 BODY、inApp 是 false），
   加 #app 前缀等于没写。去掉前缀，并补齐选项配色 ——
   原来选项文字还是 Element 默认的蓝 #409eff。 */
.el-popover,
.el-dropdown-menu,
.el-select-dropdown {
  border-radius: var(--radius-lg);
}

/* 单类选择器和 Element 自带的 .el-select-dropdown__item 是同一特异性，
   谁靠后谁赢 —— 实测还是 Element 的蓝 #409eff。用 .el-popper 前缀抬一档。 */
.el-popper.el-select-dropdown {
  border-radius: var(--radius-lg);
  border: 1px solid var(--c-border);
  box-shadow: var(--shadow-lg);
}

.el-popper.el-select-dropdown .el-select-dropdown__item {
  color: var(--c-text);
  font-size: 13px;
}

.el-popper.el-select-dropdown .el-select-dropdown__item.hover,
.el-popper.el-select-dropdown .el-select-dropdown__item:hover {
  background-color: var(--c-surface-hover);
  color: var(--c-text);
}

.el-popper.el-select-dropdown .el-select-dropdown__item.selected {
  color: var(--c-primary);
  font-weight: 600;
  background-color: transparent;
}

.el-dropdown-menu__item {
  color: var(--c-text);
  font-size: 13px;
}

.el-dropdown-menu__item:hover {
  background-color: var(--c-surface-hover);
  color: var(--c-text);
}

#app .el-card {
  border-radius: var(--radius-lg);
}

body .el-message {
  border-radius: var(--radius-pill);
}

/* 减弱动态：所有 Element 过渡压到几乎瞬时 */
@media (prefers-reduced-motion: reduce) {
  #app .el-button,
  #app .el-input__inner,
  #app .el-textarea__inner,
  #app .el-select .el-input__inner {
    transition-duration: 0.01ms !important;
  }
  #app .el-button:active {
    transform: none !important;
  }
}


/* ------------------------------------------------------------------ */
/* Element 组件的夜间补丁                                              */
/*                                                                     */
/* Element 的 message / notification / dialog 默认是浅色底，           */
/* 在 body.night-theme 下不会自动变深 —— 实测夜间弹出的              */
/* 「请登录后使用」还是一片白底粉红边框，非常突兀。                    */
/*                                                                     */
/* 这里只补最常出现的几个组件，颜色全部走 token。                      */
/* ------------------------------------------------------------------ */
.night-theme .el-message,
.night-theme .el-message-box,
.night-theme .el-notification {
  background-color: var(--c-bg-elevated);
  border-color: var(--c-border);
  color: var(--c-text);
}

.night-theme .el-message__content,
.night-theme .el-notification__content,
.night-theme .el-message-box__message,
.night-theme .el-message-box__title {
  color: var(--c-text);
}

.night-theme .el-message-box__headerbtn .el-message-box__close {
  color: var(--c-text-tertiary);
}

.night-theme .el-message--success {
  background-color: color-mix(in srgb, var(--c-success) 12%, var(--c-bg-elevated));
  border-color: color-mix(in srgb, var(--c-success) 30%, transparent);
}
.night-theme .el-message--warning {
  background-color: color-mix(in srgb, var(--c-warning) 12%, var(--c-bg-elevated));
  border-color: color-mix(in srgb, var(--c-warning) 30%, transparent);
}
.night-theme .el-message--error {
  background-color: color-mix(in srgb, var(--c-danger) 12%, var(--c-bg-elevated));
  border-color: color-mix(in srgb, var(--c-danger) 30%, transparent);
}
.night-theme .el-message--info {
  background-color: var(--c-bg-elevated);
  border-color: var(--c-border);
}

/* 夜间下 select / dropdown / popover 的浮层也是浅色 */
.night-theme .el-select-dropdown,
.night-theme .el-dropdown-menu,
.night-theme .el-popover {
  background-color: var(--c-bg-elevated);
  border-color: var(--c-border);
}
.night-theme .el-select-dropdown__item,
.night-theme .el-dropdown-menu__item {
  color: var(--c-text);
}
.night-theme .el-select-dropdown__item.hover,
.night-theme .el-select-dropdown__item:hover,
.night-theme .el-dropdown-menu__item:not(.is-disabled):hover {
  background-color: var(--c-bg-soft);
}

/* 夜间下的 popper 箭头 */
.night-theme .el-popper[x-placement^="bottom"] .popper__arrow,
.night-theme .el-popper[x-placement^="bottom"] .popper__arrow::after {
  border-bottom-color: var(--c-bg-elevated);
}
.night-theme .el-popper[x-placement^="top"] .popper__arrow,
.night-theme .el-popper[x-placement^="top"] .popper__arrow::after {
  border-top-color: var(--c-bg-elevated);
}

/* 夜间下的表格 */
.night-theme .el-table,
.night-theme .el-table tr,
.night-theme .el-table th.el-table__cell,
.night-theme .el-table td.el-table__cell {
  background-color: var(--c-bg);
  color: var(--c-text);
  border-bottom-color: var(--c-border-soft);
}
.night-theme .el-table th.el-table__cell {
  background-color: var(--c-bg-soft);
}
.night-theme .el-table--enable-row-hover .el-table__body tr:hover > td.el-table__cell {
  background-color: var(--c-bg-soft);
}


/* 夜间下的对话框、抽屉、折叠面板、标签页 —— 这几个在设置与书源管理里高频出现 */
.night-theme .el-dialog,
.night-theme .el-drawer {
  background-color: var(--c-bg-elevated);
  border-color: var(--c-border);
}

.night-theme .el-dialog__title,
.night-theme .el-dialog__body,
.night-theme .el-drawer__header {
  color: var(--c-text);
}

.night-theme .el-dialog__headerbtn .el-dialog__close {
  color: var(--c-text-tertiary);
}

.night-theme .el-collapse,
.night-theme .el-collapse-item__header,
.night-theme .el-collapse-item__wrap,
.night-theme .el-collapse-item__content {
  background-color: transparent;
  color: var(--c-text);
  border-bottom-color: var(--c-border-soft);
}

.night-theme .el-tabs__item {
  color: var(--c-text-secondary);
}
.night-theme .el-tabs__item.is-active {
  color: var(--c-primary);
}
.night-theme .el-tabs__nav-wrap::after {
  background-color: var(--c-border-soft);
}

.night-theme .el-form-item__label {
  color: var(--c-text-secondary);
}

.night-theme .el-checkbox__label,
.night-theme .el-radio__label,
.night-theme .el-switch__label {
  color: var(--c-text);
}

.night-theme .el-pagination,
.night-theme .el-pagination button,
.night-theme .el-pagination .el-pager li {
  background-color: transparent;
  color: var(--c-text-secondary);
}

.night-theme .el-loading-mask {
  background-color: color-mix(in srgb, var(--c-bg) 82%, transparent);
}

.night-theme .el-empty__description p {
  color: var(--c-text-tertiary);
}


/* ------------------------------------------------------------------ */
/* 输入框的 hover 与焦点反馈                                          */
/*                                                                     */
/* Element 的 el-input 默认只有 focus 时变蓝边框，鼠标悬停没有任何   */
/* 反馈。按 apple-design 原则 1（即时反馈），悬停时也该有可感知的     */
/* 变化，但要比 focus 弱一档，形成「预备 → 就位」两级。               */
/* ------------------------------------------------------------------ */
#app .el-input__inner:hover,
#app .el-textarea__inner:hover {
  border-color: var(--c-border-strong);
}

#app .el-input__inner:focus,
#app .el-textarea__inner:focus {
  border-color: var(--c-primary);
  box-shadow: 0 0 0 3px var(--c-primary-weak);
}

/* 搜索框是胶囊形（Index.vue 里 50px），这里只补焦点光晕，不改圆角 */
#app .search-input .el-input__inner:focus {
  box-shadow: 0 0 0 3px var(--c-primary-weak);
}

/* select 的下拉触发框跟 input 保持一致 */
#app .el-select .el-input.is-focus .el-input__inner {
  border-color: var(--c-primary);
}

/* 表格行悬停：给一个极轻的背景变化，而不是只有光标变手型 */
#app .el-table--enable-row-hover .el-table__body tr:hover > td.el-table__cell {
  background-color: var(--c-bg-soft);
}

/* 减弱动态 */
@media (prefers-reduced-motion: reduce) {
  #app .el-input__inner:hover,
  #app .el-input__inner:focus,
  #app .el-textarea__inner:hover,
  #app .el-textarea__inner:focus {
    box-shadow: none !important;
  }
}


/* ------------------------------------------------------------------ */
/* el-tag 的交互反馈                                                   */
/*                                                                     */
/* 侧栏里那些设置入口（书源管理/探索书源/导入书源…）全是 el-tag，      */
/* 默认是扁平灰块，既没有 hover 也没有 active，按下去像按在一块布上。 */
/* 这里补一圈边框 + hover 提亮 + 按下缩放。                            */
/* ------------------------------------------------------------------ */
#app .el-tag {
  border: 1px solid var(--c-border);
  transition: border-color 0.14s ease, background-color 0.14s ease,
    transform 0.12s ease;
  cursor: pointer;
}

#app .el-tag:hover {
  border-color: var(--c-primary);
  background-color: var(--c-primary-weak);
}

#app .el-tag:active {
  transform: scale(0.95);
}

/* 禁用态不要给指针手型 */
#app .el-tag.is-disabled,
#app .el-tag--disabled {
  cursor: default;
  opacity: 0.5;
}
#app .el-tag.is-disabled:hover,
#app .el-tag--disabled:hover {
  border-color: var(--c-border);
  background-color: inherit;
}

/* ------------------------------------------------------------------ */
/* 滚动条统一                                                          */
/* ------------------------------------------------------------------ */
#app ::-webkit-scrollbar {
  width: 8px;
  height: 8px;
}
#app ::-webkit-scrollbar-thumb {
  background: var(--c-border-strong);
  border-radius: var(--radius-pill);
}
#app ::-webkit-scrollbar-thumb:hover {
  background: var(--c-text-tertiary);
}
#app ::-webkit-scrollbar-track {
  background: transparent;
}

@media (prefers-reduced-motion: reduce) {
  #app .el-tag:active {
    transform: none !important;
  }
}


/* ------------------------------------------------------------------ */
/* 材质应用（原则 12）                                                  */
/*                                                                     */
/* 只给「真的覆盖在内容之上」的层用毛玻璃 —— 那样下方滚动的文字     */
/* 会变成一层透光的纹理，材质才读得出是材质。                          */
/* 固定不动的区块（侧栏）用它等于白花 GPU 时间，不做。                */
/* ------------------------------------------------------------------ */

/* 模态遮罩：iOS 的标准做法是背景虚化 + 压暗，而不是单纯压暗 */
.v-modal {
  /* Element 自带的 `.v-modal{background:#000;opacity:.5}` 优先级更高，
     实测 --material-heavy-bg 在元素上能解析出 rgba(20,22,26,.55)，
     但 background 的计算值仍是纯黑 rgb(0,0,0) —— 结果对话框一弹出来
     背后整片实心黑。这里必须 !important 才压得住。 */
  background: var(--material-heavy-bg) !important;
  backdrop-filter: blur(var(--material-heavy-blur));
  -webkit-backdrop-filter: blur(var(--material-heavy-blur));
  opacity: 1 !important;
}

/* 消息提示：浮在内容上，用轻材质 */
body .el-message {
  background: var(--material-light-bg);
  backdrop-filter: blur(var(--material-light-blur)) var(--material-saturate);
  -webkit-backdrop-filter: blur(var(--material-light-blur)) var(--material-saturate);
  border: 1px solid var(--material-edge);
}

/* 夜间下 message 的材质色要单独给，因为 --material-light-bg 已经带了透明度 */
.night-theme .el-message {
  background: var(--material-light-bg);
  border-color: var(--material-edge);
}

/* 下拉浮层也用轻材质 */
.el-select-dropdown,
.el-dropdown-menu,
.el-popover {
  background: var(--material-light-bg);
  backdrop-filter: blur(var(--material-light-blur)) var(--material-saturate);
  -webkit-backdrop-filter: blur(var(--material-light-blur)) var(--material-saturate);
}

/* 原则 11：提示即将运动的元素，让合成器提前分层 */
.el-dialog,
.el-message,
.el-select-dropdown {
  will-change: transform, opacity;
}

/* 原则 7：进出用互为反转的缓动 */
body .el-dialog {
  transition: opacity 0.22s var(--ease-out-soft),
    transform 0.22s var(--ease-out-soft);
}

/* 原则 14：降透明度与高对比度下把材质做实 */
/* 注意：这两段原来都带 `#app` 前缀，而 .el-message（toast）是 append-to-body、
   挂在 body 下的 —— `#app .el-message` 永远不匹配。结果就是：
   用户在系统里开了「降低透明度」或「提高对比度」，别的界面都变实了，
   **唯独提示条还留着毛玻璃**。去掉前缀让它们真的生效。
   （.el-message / .el-select-dropdown / .el-dropdown-menu / .el-popover
     都是 Element 的专属类名，去掉 #app 不会误伤别处。） */
@media (prefers-reduced-transparency: reduce) {
  .v-modal,
  .el-message,
  .el-select-dropdown,
  .el-dropdown-menu,
  .el-popover {
    backdrop-filter: none;
    -webkit-backdrop-filter: none;
  }
  .el-message,
  .el-select-dropdown,
  .el-dropdown-menu,
  .el-popover {
    background: var(--c-bg-elevated);
    border-color: var(--c-border);
  }
}

@media (prefers-contrast: more) {
  .el-message,
  .el-select-dropdown,
  .el-dropdown-menu,
  .el-popover {
    backdrop-filter: none;
    -webkit-backdrop-filter: none;
    background: var(--c-bg);
    border: 1px solid var(--c-border-strong);
  }
}


/* ------------------------------------------------------------------ */
/* 图片占位与加载失败（含夜间）                                        */
/*                                                                     */
/* el-image 的 error / placeholder 默认是浅灰底 + 灰字，在深色界面里  */
/* 会变成一块刺眼的白斑 —— 书架里 169 本书只要封面源挂了就一片白。    */
/* ------------------------------------------------------------------ */
#app .el-image__error,
#app .el-image__placeholder {
  background: var(--c-bg-soft);
  color: var(--c-text-tertiary);
  font-size: var(--type-micro-size);
  letter-spacing: var(--type-micro-ls);
  border-radius: var(--radius-md);
}

.night-theme .el-image__error,
.night-theme .el-image__placeholder {
  background: var(--c-bg-elevated);
  color: var(--c-text-tertiary);
}

/* ------------------------------------------------------------------ */
/* 标签页（书架顶部的 全部/本地/未分组/更新错误）                      */
/*                                                                     */
/* 默认 el-tabs 会让 4 个标签平分整行，看起来像四个孤立的按钮。        */
/* 改成左对齐、紧凑排布，更像一组筛选而不是主导航。                    */
/* ------------------------------------------------------------------ */
#app .el-tabs__nav-wrap {
  display: flex;
  justify-content: flex-start;
}

#app .el-tabs__nav {
  display: flex;
  gap: 4px;
}

#app .el-tabs__item {
  padding: 0 14px;
  /*
   * 原来写死 height: 34px。实测 mini 布局下标签只有 54×34，
   * 低于手机上常用的 44×44 点击区下限。
   *
   * 同一个手法（和书架顶栏那四个按钮一致）：min-height 撑到 44，
   * 再用上下各 -5 的负 margin 把布局高度还原成 34 —— 视觉一行不差，
   * 可点范围大了 10px。
   */
  min-height: 44px;
  height: 34px;
  line-height: 34px;
  margin-top: -5px;
  margin-bottom: -5px;
  font-size: var(--type-caption-size);
  letter-spacing: var(--type-caption-ls);
  color: var(--c-text-secondary);
  transition: color 0.14s var(--ease-out-soft);
}

#app .el-tabs__item:hover {
  color: var(--c-text);
}

#app .el-tabs__item.is-active {
  color: var(--c-primary);
  font-weight: 600;
}

/* 激活指示条收窄到标签自身宽度，而不是铺满 */
#app .el-tabs__active-bar {
  height: 2px;
  border-radius: var(--radius-pill);
  background-color: var(--c-primary);
}


/* ------------------------------------------------------------------ */
/* 浮层的阴影（原则 12：用材质重量编码层级）                          */
/*                                                                     */
/* 之前 el-popover / el-dialog 都是 box-shadow: none，在深色背景下    */
/* 与页面完全平铺，看不出「浮在上面」。                                */
/* 阅读器的设置面板（791x498 的 popover）尤其明显。                    */
/* ------------------------------------------------------------------ */
/* 原来这三条前缀不统一：#app .el-popover / #app .el-dropdown-menu / body .el-select-dropdown。
   同一个「给浮层加阴影」的意图，写法却三种。统一去掉前缀 —— 这几个都是
   Element 专属类名，不会误伤；而且 Element 可能把其中任何一个 append-to-body
   挂到 body 下，带 #app 就漏。 */
.el-popover,
.el-dropdown-menu,
.el-select-dropdown {
  box-shadow: var(--shadow-md);
}

/* 用 .el-dialog.el-dialog 是为了压过 Element 自己的 `border-radius: 2px`
   —— 同优先级时它后加载，单写 .el-dialog 会被它盖掉（实测过：header 生效、
   本体仍是 2px）。 */
/*
 * 表格里的文字按钮太高 —— 这条必须放在**全局**（非 scoped）样式里。
 *
 * Element 的 .el-button 是 `padding: 12px 20px`（size=medium 默认值）；
 * `el-button--text` 只把**横向** padding 清零，纵向 12px 还在 ——
 * 于是每个文字按钮 40px 高（14 行高 + 24 纵向 padding + 2 边框）。
 * 实测：书源表格每行 65px、容器 257px、一屏只有 3 行；收掉之后每行 49px、一屏 5 行。
 *
 * 第一版写在 Index.vue 的 scoped 样式里（`>>> .el-table ...`）——
 * 验证时发现 ReplaceRule 的表格**没受影响**（按钮仍 40px、行仍 65~71px）：
 * 它是 App.vue 直接挂的，不在 Index 的 scoped 树里。
 * 全局规则就得放全局。
 */
/*
 * 链接颜色：Element 的 `el-link--primary` 用的是它自己的 #409EFF，
 * 白天模式白底上实测 **2.78:1** —— 远低于 4.5。项目其实已经定义了
 * `--c-link: #185798`，只是从来没接到 el-link 上。
 * 实测书源表格里有 25 个这样的链接（书源链接列 + 书名列）。
 */
.el-link.el-link--primary,
.el-link.el-link--primary .el-link--inner,
.el-link.el-link--primary:hover,
.el-link.el-link--primary .el-link--inner:hover {
  color: var(--c-link);
  border-color: var(--c-link);
}

.el-table .el-button--text {
  padding: 4px 0;
}

.el-dialog.el-dialog {
  box-shadow: var(--shadow-lg);
  /* 浮窗（.popper-component）已经是 12px，对话框还是 2px，
     同一个产品里两种圆角语言。统一。 */
  border-radius: var(--radius-xl, 12px);
  overflow: hidden;
}

.el-dialog__header {
  /* 圆角要真的看得出来，头部不能是方的 */
  border-radius: var(--radius-xl, 12px) var(--radius-xl, 12px) 0 0;
}

/* 卡片类也抬一档，与背景区分 */
#app .el-card {
  box-shadow: var(--shadow-sm);
}


/* ------------------------------------------------------------------ */
/* 焦点可见性（无障碍的关键项）                                        */
/*                                                                     */
/* 全项目有 6 处 outline: none，键盘用户按 Tab 完全看不到焦点在哪。    */
/* 用 :focus-visible 区分输入方式：                                    */
/*   键盘导航 → 显示清晰的焦点环                                       */
/*   鼠标点击 → 不显示（那是桌面软件的惯例，也没必要）                */
/* 这样既保留了「点击时 outline 不好看」的观感，又不牺牲键盘可达性。  */
/* ------------------------------------------------------------------ */
#app *:focus-visible,
body > *:focus-visible {
  outline: 2px solid var(--c-primary);
  outline-offset: 2px;
  border-radius: var(--radius-sm);
}

/* ------------------------------------------------------------------
 * Element 的 append-to-body 弹层也要有焦点环。
 *
 * 上面那条只覆盖 `#app *` 和 `body > *`，而 Element 把一些弹层直接挂在
 * body 下：
 *     body > .el-message-box__wrapper > .el-message-box > … > button
 * 这些按钮既不是 #app 的后代，也不是 body 的直接子元素 —— 两条都不匹配。
 *
 * 实测 $confirm 弹出来的确认框：
 *     盒子 matches('#app *')      → false
 *     盒子 parentElement === body → false
 *     按钮 outline                → none
 * 键盘用户 Tab 进确认框，**看不见焦点在哪**。
 *
 * 这里把这类弹层单独列出来，不再依赖 #app 前缀。
 * ------------------------------------------------------------------ */
.el-message-box *:focus-visible,
.el-message-box__wrapper *:focus-visible,
.el-dialog__wrapper *:focus-visible,
.el-drawer *:focus-visible,
.el-popover *:focus-visible,
.el-select-dropdown *:focus-visible,
.el-dropdown-menu *:focus-visible,
.el-picker-panel *:focus-visible {
  outline: 2px solid var(--c-primary);
  outline-offset: 2px;
  border-radius: var(--radius-sm);
}

/* 输入框/文本域有自己更明显的焦点样式（前面加过 box-shadow），
   不要再叠一层 outline */
#app .el-input__inner:focus-visible,
#app .el-textarea__inner:focus-visible {
  outline: none;
}

/* Element 的 el-button 内部是 button 元素，走同一条规则即可，
   但它的 blur 可能来自 wrap，这里补一层保险 */
#app .el-button:focus-visible {
  outline: 2px solid var(--c-primary);
  outline-offset: 2px;
}

/* 高对比度下焦点环更粗更实 */
@media (prefers-contrast: more) {
  #app *:focus-visible,
  #app .el-button:focus-visible {
    outline-width: 3px;
    outline-color: currentColor;
  }
}


/* ------------------------------------------------------------------ */
/* 对比度修正：彩色实底 + 白字在深色界面上不达标                      */
/*                                                                     */
/* 实测 Element 的 el-tag「dark」效果在夜间的问题：                    */
/*   warning 白字 / #e6a23c 橙 → 2.19:1  （AA 要 4.5）                */
/*   success 白字 / #67c23a 绿 → 2.24:1                               */
/*   info    白字 / #909399 灰 → 3.08:1                               */
/*   badge   白字 / #f56c6c 红 → 2.90:1                               */
/*                                                                     */
/* 深色模式的标准做法是反过来：暗色底 + 该色系的亮色文字。             */
/* 实测这样能到 5-8:1，而且比实色块更耐看（不会在深背景上刺眼）。     */
/* ------------------------------------------------------------------ */
body.night-theme #app .el-tag.el-tag--warning,
body.night-theme #app .el-tag.el-tag--warning.el-tag--dark {
  background-color: rgba(230, 162, 60, 0.16);
  border-color: rgba(230, 162, 60, 0.45);
  color: var(--c-warning-text);
}

body.night-theme #app .el-tag.el-tag--success,
body.night-theme #app .el-tag.el-tag--success.el-tag--dark {
  background-color: rgba(103, 194, 58, 0.16);
  border-color: rgba(103, 194, 58, 0.45);
  color: var(--c-success-text);
}

body.night-theme #app .el-tag.el-tag--info,
body.night-theme #app .el-tag.el-tag--info.el-tag--dark {
  background-color: rgba(144, 147, 153, 0.14);
  border-color: rgba(144, 147, 153, 0.4);
  color: var(--c-info-text);
}

body.night-theme #app .el-tag.el-tag--danger,
body.night-theme #app .el-tag.el-tag--danger.el-tag--dark {
  background-color: rgba(245, 108, 108, 0.16);
  border-color: rgba(245, 108, 108, 0.45);
  color: var(--c-danger-text);
}

/* 进度角标：默认 #f56c6c 配白字只有 2.9:1。换成更深的红。 */
body.night-theme #app .el-badge__content {
  background-color: var(--c-badge-bg);
  border-color: var(--c-badge-bg);
  color: var(--c-text-inverse);
}

/* 日间保持原样，只把角标略微加深以保证 AA */
#app .el-badge__content {
  background-color: var(--c-badge-bg);
  border-color: var(--c-badge-bg);
}

/* 图片占位文字：原来 #7a7a7a on #1c1c1c 是 3.97:1 */
body.night-theme #app .el-image__error,
body.night-theme #app .el-image__placeholder {
  color: var(--c-text-secondary);
}


/* 「清除」「设置」「注销」这类行内动作链接。
   Index.vue 里 .right-text 只定义在 .setting-title 内部，
   而 .recent-title 里的那个匹配不到，于是继承了父级的 tertiary 色（3.97:1）。
   这里给一个 id 级优先级的兜底，全局统一。 */
#app .right-text {
  color: var(--c-text-secondary);
  transition: color 0.14s var(--ease-out-soft);
}

#app .right-text:hover {
  color: var(--c-primary);
}


/* ------------------------------------------------------------------ */
/* 把 Element 的默认主色统一成项目主色                                  */
/*                                                                     */
/* Element 的 @color-primary 是 #409EFF（蓝），而项目自己的主色是      */
/* #ed4259（红）。两者同时出现的结果是：标题、选中态、边框用红，      */
/* 主按钮和文字按钮用蓝 —— 一个界面里两种「主色」。                    */
/*                                                                     */
/* 实测对比度：                                                        */
/*   白字 / #409EFF = 2.88:1   ← 不达 AA                              */
/*   白字 / #ed4259 = 3.85:1   ← 仍不达 AA                            */
/*   白字 / #d33549 = 4.84:1   ← 达 AA（--c-primary-active）           */
/*                                                                     */
/* 所以主按钮底色用 --c-primary-active，hover 时提亮到 --c-primary。    */
/* ------------------------------------------------------------------ */
#app .el-button--primary {
  background-color: var(--c-primary-active);
  border-color: var(--c-primary-active);
  color: var(--c-text-inverse);
}

#app .el-button--primary:hover,
#app .el-button--primary:focus {
  background-color: var(--c-primary);
  border-color: var(--c-primary);
}

#app .el-button--primary:active {
  background-color: var(--c-primary-active);
  border-color: var(--c-primary-active);
}

/* 文字按钮：Element 用蓝色，统一成项目的 link 色 */
#app .el-button--text {
  color: var(--c-link);
}

#app .el-button--text:hover,
#app .el-button--text:focus {
  color: var(--c-link-hover);
}

/* 夜间的主色本身偏亮（#ed4259），在深底上做文字只有 4.08:1，
   用 hover 档 #f26579 才能过 AA */
body.night-theme #app .el-tabs__item.is-active,
body.night-theme .el-tabs__item.is-active {
  color: var(--c-primary-hover);
}

/* ------------------------------------------------------------------ */
/* 分页（夜间漏掉了，实测「共 2885 条」是 #606266 on #222 = 2.54:1） */
/* ------------------------------------------------------------------ */
.night-theme .el-pagination,
.night-theme .el-pagination button,
.night-theme .el-pagination span,
.night-theme .el-pagination .el-pager li {
  color: var(--c-text-secondary);
  background-color: transparent;
}

/* 日间这一档原来从来没写过 —— 于是用了 Element 默认蓝 #409EFF，
   白底上 **2.78:1**（13px 粗体，要求 4.5）。
   和上面那条「夜间漏掉了」正好反着：这次漏的是白天。 */
#app .el-pagination .el-pager li.active {
  color: var(--c-primary-text);
}

.night-theme .el-pagination .el-pager li.active {
  color: var(--c-primary-hover);
}

.night-theme .el-pagination .el-pager li:hover {
  color: var(--c-text);
}

.night-theme .el-pagination button:disabled {
  color: var(--c-text-disabled);
}

/* 加载更多 / 空状态这类 Element 内建文案 */
.night-theme .el-table__empty-text,
.night-theme .el-select-dropdown__empty {
  color: var(--c-text-tertiary);
}


/* ------------------------------------------------------------------ */
/* 日间模式的对比度修正                                                */
/*                                                                     */
/* Element 的 light 型 tag 是「浅色底 + 该色系的中间调文字」，实测：    */
/*   warning #e6a23c on #fdf6ec = 2.04:1                              */
/*   success #67c23a on #f0f9eb = 2.08:1                              */
/*   info    #909399 on #f4f4f5 = 2.80:1                              */
/*                                                                     */
/* 都不达 AA。修法：保留浅色底（那是它的语义色），把文字压深一到两档。 */
/* 这些规则不带 .night-theme，所以夜间会被上面那批覆盖，互不干扰。     */
/* ------------------------------------------------------------------ */
#app .el-tag.el-tag--warning {
  color: var(--c-warning-text);
}

#app .el-tag.el-tag--success {
  color: var(--c-success-text);
}

#app .el-tag.el-tag--info {
  color: var(--c-info-text);
}

#app .el-tag.el-tag--danger {
  color: var(--c-danger-text);
}

/* 日间激活的标签页：#ed4259 在 #fff 上是 3.80，压到 #c9182f = 5.36 */
#app .el-tabs__item.is-active {
  color: var(--c-primary-text);
}

/* 图片占位文字：日间 #909399 在 #f7f7f7 上 2.87 → #606266 = 5.7 */
#app .el-image__error,
#app .el-image__placeholder {
  color: var(--c-text-secondary);
}

/* 日间的主文字按钮（Element 蓝 #409EFF on #fff = 2.9） */
#app .el-button--text {
  color: var(--c-link-strong);
}

#app .el-button--text:hover,
#app .el-button--text:focus {
  color: var(--c-link);
}


/* 书籍列表里的作者名。
   Index.vue 的模板里有 .author 这个 class，但样式表里从来没有对应规则 ——
   它一直继承父级的颜色，日间继承了 #909399（3.08:1，不达标）。
   这里给它一个明确的两主题通吃的颜色：日间 #606266（5.7:1），
   夜间 #a8a8a8（6.0:1）。 */
#app .wrapper .book .author {
  color: var(--c-text-secondary);
}


/* ------------------------------------------------------------------ */
/* 阅读器设置面板的文字对比度                                          */
/*                                                                     */
/* ReadSettings 面板里这几个类用的是日间色，夜间没跟上：               */
/*   .span-item（特殊模式 正常/简洁）  #606266 on #222 = 2.67:1       */
/*   .span-item.selected              #ed4259 = 4.29:1（差一点）       */
/*   .small-tip（开启简洁模式的提示）  #606266 = 3.07:1                */
/*   .lang（字号档位数字）             #858585 = 4.42:1                */
/*                                                                     */
/* 注意不动 .chapter-content —— 那是用户在 ReadSettings 里自己配的      */
/* 正文颜色，覆盖它会破坏用户的设置。                                  */
/* ------------------------------------------------------------------ */
body.night-theme .span-item {
  color: var(--c-text-secondary) !important;
}

body.night-theme .span-item.selected {
  color: var(--c-primary-hover) !important;
}

body.night-theme .small-tip {
  color: var(--c-text-secondary) !important;
}

body.night-theme .lang {
  color: var(--c-text-secondary) !important;
}

/* 日间也补一遍（它们默认继承到 #606266 已经够，但 .lang 的 #858585 不够） */
body .lang {
  color: var(--c-text-secondary);
}


/* ------------------------------------------------------------------ */
/* 封面缺失时的替代：把书名做成一本「真书」                            */
/*                                                                     */
/* 之前封面加载失败是一块灰底 + 「加载失败」五个字，书架里 169 本      */
/* 只要有封面源挂了就一片灰块。                                        */
/*                                                                     */
/* 现在改成用书名本身当封面：竖排宋体 + 烫金效果 + 书脊受光 + 细噪点。 */
/* 目的一是好看，二是信息密度 —— 至少还能读出这是哪本书。              */
/* ------------------------------------------------------------------ */
/*
 * 书名垫在封面下面：图片加载出来就盖住它。
 *
 * 起因：书架 9 张卡里有 3 张永久卡在 el-image 的 loading:true
 * —— `v-if="loading"` 显示占位、<img> 在 v-else 里，于是 <img> 永不创建、
 * load/error 永不触发，死锁成一个纯黑空盒。去掉 lazy 也没用。
 * `slot="error"` 的兜底在这种情况下永远不出现。
 *
 * 改成不依赖 el-image 内部状态：书名永远在下面。
 */
.cover-img {
  position: relative;
  overflow: hidden;
}

.cover-img .cover-fallback.behind {
  z-index: 0;
}

.cover-img .el-image.cover {
  position: relative;
  z-index: 1;
  background: transparent;
}

/*
 * Element 的两个占位块都是不透明的，会挡住下面的书名兜底。
 *
 * 之前只修了 `__placeholder`（加载中），**漏了 `__error`（加载失败）** ——
 * 于是一张封面源挂掉的卡会显示成这样：
 *
 *   <div class="cover-fallback behind">书名</div>   z-index 0
 *   <div class="el-image__error">加载失败</div>     z-index 1  ← 盖住了
 *
 * 实测：书架里那张卡的 innerText 是「这个诅咒太棒了 加载失败 99+ …」——
 * 兜底在，但用户在视觉上看到的是「加载失败」四个字。
 *
 * 两个都设成透明。兜底本身已经能读出书名，不需要 Element 再喊一遍。
 */
/*
 * 特异性要压过前面那 4 条 `#app .el-image__error`（(1,1,0)）。
 *
 * 第一次写成 `.cover-img .el-image__error`（(0,2,0)）—— **没生效**，
 * 实测 `color` 还是 rgb(208,214,224)、`background` 还是 rgb(15,16,17)。
 *
 * 那四条是为了「占位文字能读」加的，对封面兜底这个场景不适用：
 * 书名已经在下面垫着了，不需要 Element 再喊一句「加载失败」。
 */
#app .cover-img .el-image__placeholder,
#app .cover-img .el-image__error {
  /*
   * !important 在这里是必要的，不是偷懒。
   *
   * 前面那 4 条里有一条是 `body.night-theme #app .el-image__error`
   * —— 1 个 ID + 2 个类 + 1 个元素 = (1,2,1)，
   * 而 `#app .cover-img .el-image__error` 是 (1,2,0)，
   * **元素计数少一个，输了**。实测：background 变透明了，color 还是 rgb(208,214,224)。
   *
   * 再往上堆 body 只是打平，与其继续比长度，不如直接声明优先级。
   */
  /*
   * 只把颜色设成透明是治标 —— 元素仍在 DOM、仍占位、**读屏仍会念**。
   *
   * 实测：书架 9 张卡里有 6 个 `.el-image__error`，
   * color 是 rgba(0,0,0,0)、肉眼看不见，但 `display: flex`、
   * `getClientRects().length > 0`、文字还在无障碍树里。
   * 读屏用户进书架会听到 6 遍「加载失败」。
   *
   * 改成 display: none —— 同时从布局和无障碍树里移除。
   * 视觉上由下面的书名兜底承担，不需要 Element 再喊一句。
   */
  display: none !important;
}

.cover-fallback {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  /* 横向 4 → 2：内宽 76 → 80px。这一个数字决定书名断行位置，见 .cf-title。 */
  padding: 10px 2px;
  box-sizing: border-box;
  overflow: hidden;
  /*
   * 纸色压淡。
   *
   * 原来 #f5eee3 → #e7ddcc 是明显的暖米色，而页面底色是近白的 #faf9f7。
   * 五块米色方块排下来像五张旧便签贴在屏幕左侧 —— 而且这本书的封面
   * 全部 404 走了兜底，**它不是例外，是主视觉**。
   *
   * 现在降到只比页面底色暖一档，保留「纸」的暗示但不抢戏。
   * 夜间同样降一档（见 .night-theme）。
   */
  /* 上一版压过头了，封面几乎融进页面。收回一档：比页面底色明显暖、明显深，
     但仍然不足以「抢戏」。 */
  background: linear-gradient(158deg, #f2ece1 0%, #e8e0d0 100%);
  /* 左侧一道书脊：暗线 + 极细亮边 */
  /*
   * 书脊：暗线 + 极细亮边。
   * 原来 0.16 在 #f2ece1 上几乎看不见 —— 实测截图里那块就是一片纯色方块，
   * 没有任何「这是一本书」的暗示。加到 0.24，亮边也从 0.55 提到 0.7。
   */
  box-shadow:
    inset 3px 0 0 rgba(0, 0, 0, 0.24),
    inset 4px 0 0 rgba(255, 255, 255, 0.7);
}

/* 细噪点：布面质感，压到几乎看不见 */
.cover-fallback::after {
  content: '';
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  opacity: 0.5;
  background-image:
    repeating-linear-gradient(0deg, rgba(255, 255, 255, 0.018) 0 1px, transparent 1px 2px),
    repeating-linear-gradient(90deg, rgba(0, 0, 0, 0.016) 0 1px, transparent 1px 3px);
  pointer-events: none;
}

.cover-fallback .cf-title {
  /*
   * **原来是竖排（writing-mode: vertical-rl）。**
   *
   * 想法是对的 —— 中文书脊确实竖排。但实测执行不了：
   * 竖排下 `line-height` 控制的是**列宽**，沿行方向的步进由字体度量决定。
   * 回退到的衬线字体每个 CJK 字实际占 **14.5px**（不是我以为的 11×1.12=12.32），
   * 于是 92px 高的封面一列只放得下 6 个字：
   *
   *     这个诅咒太棒了（7 字）  →  6 + **1 个孤字**在第二列
   *     赛博朋克：夜之城的寰宇巨企（13 字）→ 6 + 6 + 1
   *
   * **每本书名的最后一列都只有一个字**，五本书排下来就是五处参差。
   * 靠缩字号迁就字体度量不可靠（换字体就变），而且 9.5px 已经小到不好认。
   *
   * 改成横排：书名的可读性优先于「书脊」这个造型。
   * 纸质底色、书脊暗线、衬线字体都保留 —— 材质的暗示还在，只是排版老实了。
   */
  font-family: "Songti SC", "STSong", "Noto Serif CJK SC",
    "Source Han Serif SC", "SimSun", serif;
  /*
   * 11px / 500 在 84px 宽的封面上读不出是书名，像一块灰糊。
   * 提到 12px / 600：小字号靠字重补可读性，这是缩略图里的常规做法。
   */
  /*
   * **11px 是「一行放 7 个字」这个目标的解。**
   *
   * 内宽 80px ÷ 11px = 7.27 字/行，于是：
   *     7 字  「这个诅咒太棒了」        → 一行放完
   *     13 字「赛博朋克：夜之城的寰宇巨企」→ 7 + 6，两行都不孤
   *     9 字 「巨企：从赛博到群星」     → 7 + 2
   * 而 12px 时是 6.3 字/行，7 字书名会断成 **6 + 1 个孤字** —— 就是上一版难看的根源。
   *
   * 小字号用 700 补回可读性，这是缩略图里的常规做法。
   */
  font-size: 11px;
  font-weight: 700;
  line-height: 1.35;
  letter-spacing: 0;
  /*
   * 半透明改成实色。
   *
   * 截图里 11px + rgba(...,0.9) 的组合读起来像水印，而不是书名 ——
   * 因为它和旁边 18px 粗体的真书名摆在一起时，前者明显「退到后面」了。
   * 小字号本来就更难读，不该再叠一层透明度。
   */
  color: #3b3021;
  text-shadow: 0 1px 0 rgba(255, 255, 255, 0.6);
  text-align: center;
  word-break: break-word;
  max-width: 100%;
  max-height: 100%;
  overflow: hidden;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 3;
  position: relative;
  z-index: 1;
}

/* 减弱动态的偏好下这一块本来就无动画，无需额外处理；
   但高对比度模式下把烫金换成纯白，保证能读清 */
/* 夜间：回退封面用深色卡片 + 浅字 */
.night-theme .cover-fallback {
  /* 同步降一档：原来 #23201c→#1a1815 比夜间底 #121212 亮太多，
     五块排下来像发光的砖。收到只比页面底亮一档。 */
  background: linear-gradient(158deg, #211e1a 0%, #191714 100%);
  box-shadow:
    inset 3px 0 0 rgba(0, 0, 0, 0.5),
    inset 4px 0 0 rgba(255, 255, 255, 0.07);
}

.night-theme .cover-fallback .cf-title {
  /* 白天那处已经改实色，这里同步 —— 半透明的 11px 小字读起来像水印 */
  color: #ddd0b4;
  text-shadow: 0 1px 0 rgba(0, 0, 0, 0.5);
}

@media (prefers-contrast: more) {
  .cover-fallback {
    background: #1a1512;
  }
  .cover-fallback .cf-title {
    color: #fff;
    text-shadow: none;
  }
}


/* 真实封面也加一点书脊感：左侧一道内阴影模拟书脊折角，
   右侧极淡的一道模拟背面收光。不加这两道的话，封面就是一张贴图。 */
#app .cover-img .el-image__inner,
#app .wrapper .book .el-image__inner {
  box-shadow:
    inset 7px 0 12px -8px rgba(0, 0, 0, 0.6),
    inset -2px 0 6px -3px rgba(0, 0, 0, 0.35);
}

/* 封面悬停时极轻微提亮，作为可点击的暗示（原则 1） */
#app .cover-img:hover .el-image__inner {
  filter: brightness(1.06);
}

#app .cover-img .el-image__inner {
  transition: filter 0.16s var(--ease-out-soft);
}

@media (prefers-reduced-motion: reduce) {
  #app .cover-img .el-image__inner {
    transition-duration: 0.01ms !important;
  }
}


/* 搜索框是胶囊形（.search-input 的 border-radius 是 --radius-pill），
   但内层 .el-input__inner 被上面那条 #app .el-input__inner 的统一规则
   压成了 --radius-md（6px）—— 胶囊里嵌一个方角输入框，聚焦时圆角会打架。
   这里给搜索框内层提一档优先级，跟着容器一起圆。 */
#app .search-input .el-input__inner {
  border-radius: var(--radius-pill);
}


/* ------------------------------------------------------------------ */
/* 空状态提示（纯 CSS，不动 template）                                 */
/*                                                                     */
/* 实测：RSS 订阅为 0 时，弹窗正文是一个完全空的 div                    */
/*   <div class="rss-source-list-container"></div>                     */
/* bodyText 为空、没有任何提示 —— 用户打开会以为界面坏了。             */
/* 操作入口其实在标题栏（新增/导入），但正文全空太像报错。             */
/*                                                                     */
/* 容器在无内容时完全没有子元素，所以 :empty 能精确命中，               */
/* 有数据时自动不生效。                                                */
/* ------------------------------------------------------------------ */
.rss-source-list-container:empty::after {
  content: '还没有 RSS 订阅\A 点击右上角「新增」或「导入」开始';
  display: block;
  padding: 56px 16px;
  text-align: center;
  white-space: pre-line;
  line-height: 2;
  font-size: 13px;
  color: var(--c-text-tertiary);
}

/* RSS 文章列表同理 */
.rss-article-list-container:empty::after {
  content: '这里还没有文章';
  display: block;
  padding: 48px 16px;
  text-align: center;
  font-size: 13px;
  color: var(--c-text-tertiary);
}


/* ------------------------------------------------------------------ */
/* 书架空结果提示                                                      */
/*                                                                     */
/* 实测：编辑模式里输入一个匹配不到的词，标题变成「书架 (0)」，        */
/* 下面的 .virt-list__inner 变成空的 <div>，没有任何提示 ——            */
/* 用户会以为搜索还在进行、或者界面卡住了。                            */
/*                                                                     */
/* 用 :empty 命中，但有个坑：虚拟列表在首次渲染、切换分组、恢复输入时  */
/* 都会短暂出现空的 .virt-list__inner，直接显示提示会闪一下。          */
/* 所以用 animation-delay 延后 0.35s 再出现 —— 如果列表在这期间渲染出来， */
/* :empty 就不再匹配，伪元素自然消失，不会闪。                         */
/* ------------------------------------------------------------------ */
/* 加载中不要同时显示「没有符合条件的书籍」——
   后端慢或挂掉时，页面上会同时出现「正在获取书籍信息」和
   「没有符合条件的书籍」，两句互相矛盾。Element 在加载时给容器加
   .el-loading-parent--relative，用它把空态提示压掉。 */
.shelf-wrapper .el-loading-parent--relative .virt-list__inner:empty::after,
.shelf-wrapper .el-loading-parent--relative .virt-list__inner:empty::before {
  content: none !important;
  animation: none !important;
}

#app .shelf-wrapper .virt-list__inner:empty::after {
  content: '没有符合条件的书籍\A换个关键词，或点「书海」导入';
  display: block;
  padding: 96px 24px;
  text-align: center;
  white-space: pre-line;
  line-height: 2;
  font-size: 13px;
  color: var(--c-text-tertiary);
  animation: reader-empty-hint 0.24s var(--ease-out-soft) 0.35s both;
}

@keyframes reader-empty-hint {
  from { opacity: 0; transform: translateY(4px); }
  to   { opacity: 1; transform: none; }
}

@media (prefers-reduced-motion: reduce) {
  #app .shelf-wrapper .virt-list__inner:empty::after {
    animation: none;
    opacity: 1;
  }
}


/* ------------------------------------------------------------------ */
/* 跳转链接（skip link）                                               */
/*                                                                     */
/* 键盘可达性补完之后有个顺序问题：侧栏 30 个按钮全排在书列表前面，   */
/* 要按约 37 次 Tab 才能到第一本书。标准做法是在页首放一个跳转链接，  */
/* 第一个 Tab 就出现，回车直接跳到书列表。                             */
/*                                                                     */
/* 平时跑到屏幕外（left: -9999px），只在意时可见 —— 用的是      */
/* 「视觉隐藏但仍在可访问性树里」的写法，不是 display:none。          */
/* ------------------------------------------------------------------ */
.skip-link {
  position: absolute;
  left: -9999px;
  top: 0;
  z-index: 10000;
  padding: 10px 18px;
  background-color: var(--c-primary-active);
  color: var(--c-text-inverse);
  font-size: 13px;
  font-weight: 600;
  letter-spacing: 0.02em;
  text-decoration: none;
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-md);
  transition: none;
}

.skip-link:focus,
.skip-link:focus-visible {
  left: 12px;
  top: 12px;
  outline: 2px solid var(--c-text-inverse);
  outline-offset: 2px;
}

</style>
<style lang="stylus">
/* 注意：这里原来有一条 `.popper-component { top: 0 !important }`，
   给全站所有浮窗强制 top:0 —— 结果触发控件在底栏（y≈855）时，
   浮窗也会被钉到屏幕顶端，出现「点底部的目录、面板却弹在右上角」。
   移动端真正需要的前面板布局在下面的 .mini-interface 块里已经完整定义
   （top/left/width 100vw/margin 0），所以全局这条是多余且有害的，移除。
   Element 自己会按 placement 计算 top。 */
.code-editor {
  max-height: calc(var(--vh, 1vh) * 80 - 54px - 60px - 66px);
  overflow-y: auto;
}
.mini-interface {
  /* 移动端把浮窗面板铺满全屏是对的（目录、设置这些本来就是整块面板）。
     但「更多」只是个九项小菜单，被撑成 351 宽、钉在屏幕左上角，
     还会盖住顶栏。给它加了 rmenu-popover 类，这里排除掉，
     让它按 Element 的 placement 正常挂在下拉按钮下面。 */
  .popper-component:not(.rmenu-popover) {
    top: 0 !important;
    left: 0 !important;
    width: 100vw !important;
    box-sizing: border-box;
    margin: 0 !important;
    overflow-x: hidden;
  }
  .code-editor {
    max-height: calc(var(--vh, 1vh) * 100 - 54px - 40px - 66px);
  }
}
/* 白天没有等效的 .night-theme 规则，页面背景一直是透明的，
   全靠浏览器默认白撑着（实测 body 的 backgroundColor 是 rgba(0,0,0,0)）。
   这里给一个显式的基础底色，夜间再由 .night-theme 覆盖。 */
body {
  background-color: var(--c-bg);
}

/* ------------------------------------------------------------------
   确认框（el-message-box）
   所有 "确认删除 / 是否保存" 都用它。原来：
     圆角 4px（对话框是 10px，不一致）
     标题 18px/400 + #8a8f98（比正文大却更淡）
     按钮 3px 圆角
     主按钮是 Element 默认的蓝 #4d9fe0（全站主色是红 #ed4259）
   ------------------------------------------------------------------ */
/* ------------------------------------------------------------------
   Toast（el-message）
   App.vue 里原本有一条 `body .el-message { border-radius: var(--radius-pill) }`，
   但 el-message 是 append-to-body 的，**不在 #app 里**，那条规则从来没生效过。
   实测 toast 一直是 4px 圆角、没有阴影 —— 浮在内容上像一块贴纸。
   ------------------------------------------------------------------ */
.el-message {
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-md);
  -webkit-backdrop-filter: blur(var(--material-light-blur));
  backdrop-filter: blur(var(--material-light-blur));
}

/* 夜间已经是深色毛玻璃（.night-theme .el-message），白天却还是 Element
   默认的浅蓝底 #edf2fc —— 两套观感不一致。统一成材质色，
   类型仍由左侧图标的绿/红/灰区分。 */
.el-message.el-message--info,
.el-message.el-message--success,
.el-message.el-message--warning,
.el-message.el-message--error {
  background-color: var(--material-light-bg);
  border-color: var(--c-border-soft);
}

/* 文字用正文色，类型交给左侧图标。
   Element 默认把「类型色」同时用在文字上，而它那四个颜色在白底上都不达标：
       #F56C6C 红 → 2.9:1
       #E6A23C 橙 → 2.2:1
       #67C23A 绿 → 2.5:1
       #909399 灰 → 3.1:1
   全在 AA（4.5）以下。上面那条注释本来就写着「类型仍由左侧图标的
   绿/红/灰区分」，只是没把文字色一并改掉 —— 这里补上。
   图标 `.el-message__icon` 保持原色，所以类型仍然一眼可辨。 */
body .el-message .el-message__content {
  color: var(--c-text);
}

/* 书籍信息用的是自定义标题槽（.book-info-title），吃不到
   `.el-dialog__title` 那条 16px/600，实测是 16px/400。 */
.book-info-title {
  font-size: 16px;
  font-weight: 600;
  letter-spacing: -0.01em;
  color: var(--c-text);
}

/* 全屏对话框（手机）的 body 是 overflow: visible —— 内容比屏幕高时
   会被直接裁掉，且没有任何滚动条，下面的内容够不到。 */
.el-dialog.is-fullscreen .el-dialog__body {
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
}

/* 下面几条原来写成 `#app .el-xxx`，但这几个组件都是 append-to-body 的，
   #app 前缀永远匹配不到 —— 等于白写。改成 body 前缀后主题阴影才真正生效。 */
/* el-notification（可重试的错误通知）
   背景和正文都被主题接管了，唯独标题还是 Element 默认的 #303133 ——
   夜间 #191a1b 背景上算出来只有 1.3:1，等于看不见。
   通知是「出事了」才出现的，标题恰恰是最该一眼看到的那行。 */
body .el-notification .el-notification__title {
  color: var(--c-text);
  font-weight: 600;
}

body .el-notification .el-notification__closeBtn {
  color: var(--c-text-secondary);
}

body .el-notification .el-notification__closeBtn:hover {
  color: var(--c-text);
}

/* 开关（el-switch）：关闭态原来是 inactive-color="#ff4949"，
   亮红色 —— 读起来像「出错了」，而不是「关着」。
   那几个 prop 已从组件里移除，这里给关闭态一个中性色。 */
.el-switch:not(.is-checked) .el-switch__core {
  background-color: var(--c-border);
  border-color: var(--c-border);
}

.el-message-box {
  border-radius: var(--radius-lg);
  padding: 20px;
}

.el-message-box__title {
  font-size: 16px;
  font-weight: 600;
  letter-spacing: -0.01em;
  color: var(--c-text);
}

.el-message-box__message {
  color: var(--c-text-secondary);
}

.el-message-box__headerbtn:hover .el-message-box__close {
  color: var(--c-text);
}

.el-message-box__btns .el-button {
  border-radius: var(--radius-md);
}

/* 白字配 --c-primary (#ed4259) 只有 3.9:1，配 --c-primary-hover (#f26579) 更是 3.0:1，
   都在 AA 之下。项目里本来就有更深的一档 --c-primary-active (#d33549)，白字 4.89:1。
   填充式主按钮统一用它，hover 再压暗一档到 --c-primary-text (#c9182f, 白字 5.5:1) —— 
   「hover 变暗」也是常见的可交互暗示。 */
.el-message-box__btns .el-button--primary {
  background-color: var(--c-primary-active);
  border-color: var(--c-primary-active);
  color: var(--c-text-inverse);
}

/* 上一轮只改了基色，hover 仍走 Element 默认蓝 #66b1ff。
   白天弹出的 $prompt 里鼠标一放上去就变蓝，必须一起覆盖。 */
/* 注意：不能拿 --c-primary-text 当背景色 —— 它是**文字色** token，
   夜间那一档故意是 #f26579（配深底可读），拿来当按钮底色白字只有 3.0:1。
   背景要走 --c-primary-active（两套模式同值 #d33549，白字 4.89:1），
   hover 用固定的 #c9182f（白字 5.5:1，两套模式都成立）。 */
.el-message-box__btns .el-button--primary:hover,
.el-message-box__btns .el-button--primary:focus,
.el-message-box__btns .el-button--primary:active {
  background-color: #c9182f;
  border-color: #c9182f;
  color: var(--c-text-inverse);
}

/* $prompt 里的输入框还是 Element 默认的 4px 圆角，和其他输入框的 6px 不一致 */
.el-message-box .el-input__inner {
  border-radius: var(--radius-md);
  background-color: var(--c-surface);
  border-color: var(--c-border);
}

.night-theme {
  background-color: var(--c-bg-elevated);

  .el-message-box {
    background: var(--c-bg-elevated);
    border: 1px solid var(--c-border);
    .el-message-box__title {
      color: var(--c-text);
    }
    .el-message-box__content {
      color: var(--c-text-tertiary);
    }
  }
  .el-button--default {
    background: var(--c-bg-elevated);
    color: var(--c-text);
    border: 1px solid var(--c-border);
  }
  .el-button:focus, .el-button:hover {
      color: var(--c-text);
      border-color: var(--c-text-secondary);
      background-color: var(--c-text-secondary);
  }
  .el-button--text:focus, .el-button--text:hover {
      color: var(--c-link);
      border-color: transparent;
      background-color: transparent;
  }
  .el-button.is-disabled, .el-button.is-disabled:focus, .el-button.is-disabled:hover {
      color: var(--c-text-tertiary);
  }
  /* 主按钮原来用的是 --c-link（蓝色 #4d9fe0），而全站主色是
     --c-primary（红 #ed4259）。结果夜间弹出的确认框里「保存」是蓝的，
     和别处的红按钮对不上。统一回品牌色。 */
  /* 白字配 --c-primary (#ed4259) 3.9:1、配 --c-primary-hover (#f26579) 3.0:1，
     都在 AA 之下。和白天那条一样，统一到更深的两档：
     静止 --c-primary-active (#d33549, 4.89:1)，hover/焦点 --c-primary-text (#c9182f, 5.5:1)。 */
  .el-button--primary {
    background: var(--c-primary-active);
    border: 1px solid var(--c-primary-active);
    color: var(--c-text-inverse);
  }
  .el-button--primary:focus, .el-button--primary:hover {
      background: #c9182f;
      border-color: #c9182f;
      color: var(--c-text-inverse);
  }
  .el-input-number__increase, .el-input-number__decrease {
      background-color: var(--c-info);
      border-color: var(--c-info);
      color: var(--c-text-inverse);
  }
  .el-checkbox__inner {
    background: var(--c-text-secondary);
  }
  .el-input__inner {
    background-color: var(--c-border);
    border: 1px solid var(--c-border) !important;
    color: var(--c-text);
  }
  .el-textarea__inner {
    background-color: var(--c-border);
    border: 1px solid var(--c-border) !important;
    color: var(--c-text);
  }
  .el-tabs__item {
    color: var(--c-text);
  }
  .el-tabs__nav-next, .el-tabs__nav-prev {
    color: var(--c-text-secondary);
  }
  .el-tabs__nav-wrap::after {
    background-color: var(--c-border);
  }
  .el-select-dropdown {
    /* 原来这里拿 --c-border（夜间是 rgba(255,255,255,.1)）当背景，
       下拉浮层会透出下面的正文，读不清。浮层要用实色底。 */
    background-color: var(--c-bg-elevated);
    border: 1px solid var(--c-border) !important;
  }
  .el-select-dropdown__item {
    color: var(--c-text);
  }
  .el-select-dropdown__item.hover, .el-select-dropdown__item:hover {
    background-color: var(--c-border);
  }
  .el-select .el-tag.el-tag--info {
    /* 原来是「文字色当背景」：--c-text-tertiary(#858585) 配 #e0e0e0 文字
       只有 2.59:1。多选框里显示已选项的标签应该用标准暗色底。 */
    background-color: var(--c-bg-soft);
    border-color: var(--c-border);
    color: var(--c-text);
  }
  .el-select-dropdown.is-multiple .el-select-dropdown__item.selected.hover,
  .el-select-dropdown.is-multiple .el-select-dropdown__item.hover {
    background-color: var(--c-text-disabled);
  }
  .el-select-dropdown.is-multiple .el-select-dropdown__item.selected {
    background-color: var(--c-border);
  }
  .el-popper[x-placement^="bottom"] .popper__arrow, .el-popper[x-placement^="bottom"] .popper__arrow::after {
    border-bottom-color: var(--c-border) !important;
  }
  .el-popper[x-placement^="top"] .popper__arrow, .el-popper[x-placement^="top"] .popper__arrow::after {
    border-top-color: var(--c-border) !important;
  }
  .el-dialog {
    background-color: var(--c-bg-elevated);
  }
  .el-dialog__title {
    color: var(--c-text-secondary);
  }
  .el-pagination .btn-next, .el-pagination .btn-prev {
    background: center center no-repeat var(--c-bg-elevated);
    color: var(--c-text);
  }
  .el-pager li {
    background: var(--c-border);
    color: var(--c-text);
  }
  .el-pager li.btn-quicknext, .el-pager li.btn-quickprev {
    color: var(--c-text);
  }
  .el-pager li.active {
    color: var(--c-primary);
  }
  .code-editor {
    .token.operator,
    .token.entity,
    .token.url,
    .language-css .token.string,
    .style .token.string {
      /* This background color was intended by the author of this theme. */
      background: inherit;
    }

    /* Prism 只引入了浅色主题（prism.css），token 全是深色值。
       夜间对话框背景是 #191a1b，实测 property #990055 的对比度只有 1.5:1，
       string #669900 约 3.4:1 —— JSON 基本看不清。这里补一套夜间配色。 */
    .token.property,
    .token.tag,
    .token.boolean,
    .token.number,
    .token.constant,
    .token.symbol,
    .token.deleted {
      color: #79b8ff;
    }

    .token.string,
    .token.attr-value,
    .token.inserted {
      color: #85e89d;
    }

    .token.operator,
    .token.entity,
    .token.url {
      color: #ffab70;
      background: inherit;
    }

    .token.punctuation {
      color: #8b949e;
    }

    .token.keyword,
    .token.atrule {
      color: #f97583;
    }

    .token.function,
    .token.class-name {
      color: #b392f0;
    }
  }

  .el-table {
    background-color: transparent;
  }
  .el-table__expanded-cell {
    background-color: transparent;
  }
  .el-table th, .el-table tr{
    background-color: var(--c-bg-elevated) !important;
  }
  .el-table td {
    border-bottom: 1px solid var(--c-border-strong);
  }
  .el-table th.is-leaf {
    border-bottom: 1px solid var(--c-border-strong);
  }
  .el-table td.el-table__cell, .el-table th.el-table__cell.is-leaf {
    border-bottom: 1px solid var(--c-border-strong);
  }
  .el-dropdown-menu {
    background-color: var(--c-border) !important;
    border-color: var(--c-border);
  }
  .el-dropdown-menu__item:focus, .el-dropdown-menu__item:not(.is-disabled):hover {
    background-color: var(--c-text-tertiary) !important;
    border-color: var(--c-text-tertiary);
  }
  .el-dropdown-menu__item {
    color: var(--c-text-secondary);
  }
  .el-table--border::after {
    background-color: transparent;
  }
  .el-table--group::after {
    background-color: transparent;
  }
  .el-table::before {
    background-color: transparent;
  }
  .el-table {
    color: var(--c-text-secondary);
    background-color: transparent;
  }
  .el-table--enable-row-hover .el-table__body tr:hover>td {
    background-color: var(--c-border);
  }
  .el-table__fixed-right::before, .el-table__fixed::before {
    background-color: var(--c-border);
  }
  .el-table__body tr.hover-row.current-row>td,
  .el-table__body tr.hover-row.el-table__row--striped.current-row>td,
  .el-table__body tr.hover-row.el-table__row--striped>td,
  .el-table__body tr.hover-row>td {
    background-color: var(--c-border);
  }
  .el-table__body tr.hover-row.current-row>td.el-table__cell,
  .el-table__body tr.hover-row.el-table__row--striped.current-row>td.el-table__cell,
  .el-table__body tr.hover-row.el-table__row--striped>td.el-table__cell,
  .el-table__body tr.hover-row>td.el-table__cell {
    background-color: var(--c-border);
    color: var(--c-text);
  }
  .el-table--enable-row-hover .el-table__body tr:hover>td.el-table__cell {
    background-color: var(--c-border);
    color: var(--c-text);
  }
  .el-table__body-wrapper::-webkit-scrollbar {
    background-color: var(--c-border) !important;
  }

  .el-dialog__wrapper::-webkit-scrollbar {
    background-color: var(--c-border) !important;
  }

  .check-tip {
    color: var(--c-text-secondary);
  }
}
.el-popover:focus, .el-popover:focus:active, .el-popover__reference:focus:hover, .el-popover__reference:focus:not(.focusing) {
  outline: none;
}
.el-message-box {
  max-width: 85vw;
}
.el-dialog__header {
  position: relative;
}
.el-dialog.is-fullscreen {
  padding-top: 0;
  padding-top: constant(safe-area-inset-top) !important;
  padding-top: env(safe-area-inset-top) !important;
}
.popper-component.el-popover {
  border: none;
  /*
   * 这里原来是 `box-shadow: none` —— 一条旧设计残留。
   * 它把上面「浮层要用材质重量编码层级」那条 .el-popover 的阴影**直接覆盖掉**，
   * 结果阅读器的四个浮窗（切换书籍 / 书源 / 目录 / 阅读设置）在深色背景上
   * 和页面完全平铺，看不出是浮在上面的。
   *
   * 实测改前：box-shadow: none；border-radius: 4px（Element 默认值）。
   */
  box-shadow: var(--shadow-lg);
  border-radius: var(--radius-xl, 12px);
}

/* ------------------------------------------------------------------
   浮窗面板的标题
   .popup-wrapper 被目录 / 书架切换 / 书源 / 探索四个组件共用，
   标题原来一律是 18px + --c-primary 红 + 红色下划线，和新的胶囊语言脱节。
   这些面板挂在 body 上（不在 #app 里），且各组件用的是 scoped 样式，
   所以这里用 !important 保证覆盖。
   ------------------------------------------------------------------ */
.popper-component .popup-wrapper .title {
  font-size: 14px !important;
  font-weight: 600 !important;
  letter-spacing: -0.01em;
  color: var(--c-text) !important;
  border-bottom: 0 !important;
  width: auto !important;
}
.kindle-page {
  -webkit-tap-highlight-color: rbga(255, 255, 255, 0);
  -webkit-user-select: none;
}
.check-tip {
  display: inline-block;
  float: left;
  line-height: 40px;
  margin-left: 10px;
  font-size: 14px;
}
.float-left {
  float: left;
}
.float-right {
  float: right;
}
.custom-dialog-title {
  /*
   * 标题里的操作按钮原来是 `.float-right`（= float: right）。
   *
   * float:right 的规则是「DOM 里第一个浮到最右」，于是「书源管理」那个对话框：
   *   DOM   清空 → 恢复默认 → 导出 → 新增
   *   视觉  新增 → 导出 → 恢复默认 → 清空
   * **Tab 跟 DOM 走，等于从右往左跳。**
   *
   * 改成 flex 正常流：DOM 顺序 = 视觉顺序 = Tab 顺序。
   * 四个按钮的 DOM 已在 Index.vue 里按视觉从左到右重排。
   *
   * 注意：只反 DOM 不换布局是不行的 —— float:right 下反 DOM 会把视觉也翻过来。
   */
  .el-dialog__title {
    display: flex;
    align-items: center;
    gap: 8px;
  }

  .el-dialog__title .float-right {
    float: none;
  }

  /* 标题文字是直接文字节点（匿名 flex item），没法给它 margin，
     让第一个按钮负责把整组推到右边。 */
  .el-dialog__title .float-right:first-of-type {
    margin-left: auto;
  }

  /* 原来是一排 15px 裸文字，没有底色和圆角，跟新外壳的胶囊语言脱节。
     这个类被书源管理、登录注册切换等多处共用，一次改全部统一。 */
  .span-btn {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    height: 26px;
    padding: 0 10px;
    margin-left: 8px;
    box-sizing: border-box;
    border-radius: var(--radius-pill);
    border: 1px solid var(--c-border-soft);
    background-color: var(--c-surface);
    font-size: 12px;
    font-weight: 500;
    line-height: 1;
    color: var(--c-text-secondary);
    cursor: pointer;
    white-space: nowrap;
    transition: background-color 0.14s ease, color 0.14s ease,
      border-color 0.14s ease, transform 0.1s ease;
  }

  .span-btn:hover {
    background-color: var(--c-surface-hover);
    border-color: var(--c-border);
    color: var(--c-text);
  }

  .span-btn:active {
    transform: scale(0.96);
  }
}
</style>
