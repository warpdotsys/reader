/* Reader 新前端 · 通用 UI 组件（图标、模态框、toast、登录、编辑器、看图） */
(function () {
  "use strict";
  const R = window.R;
  R.components = R.components || {};

  const ICONS = {
    shelf: "M4 5h5v14H4zM11 5h4v14h-4zM17 6l3 12",
    search: "M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM20 20l-3.5-3.5",
    source: "M4 6c0-1 .9-2 2-2h6l2 2h6a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM8 12h8M8 15h5",
    settings: "M12 8.5a3.5 3.5 0 1 0 0 7 3.5 3.5 0 0 0 0-7zM19 12l2-1.2-2-3.4-2.2.8a7.4 7.4 0 0 0-1.8-1L14.6 5h-5.2l-.4 2.2a7.4 7.4 0 0 0-1.8 1L5 7.4 3 10.8 5 12l-2 1.2 2 3.4 2.2-.8a7.4 7.4 0 0 0 1.8 1l.4 2.2h5.2l.4-2.2a7.4 7.4 0 0 0 1.8-1l2.2.8 2-3.4z",
    compass: "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM15.5 8.5l-2 5-5 2 2-5z",
    rss: "M5 19a1 1 0 1 0 0-2 1 1 0 0 0 0 2zM5 12a7 7 0 0 1 7 7M5 5a14 14 0 0 1 14 14",
    wrench: "M14.5 6.5a4 4 0 0 0-5.2 5.2L4 17l3 3 5.3-5.3a4 4 0 0 0 5.2-5.2l-2.6 2.6-2.5-.5-.5-2.5z",
    alert: "M12 4l9 16H3zM12 10v4M12 17h.01",
    user: "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 20c1-3.5 4-5 8-5s7 1.5 8 5",
    moon: "M20 14.5A8 8 0 0 1 9.5 4 8 8 0 1 0 20 14.5z",
    sun: "M12 7a5 5 0 1 0 0 10 5 5 0 0 0 0-10zM12 2v2M12 20v2M2 12h2M20 12h2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M19.1 4.9l-1.4 1.4M6.3 17.7l-1.4 1.4",
    back: "M15 5l-7 7 7 7",
    close: "M6 6l12 12M18 6L6 18",
    menu: "M4 7h16M4 12h16M4 17h16",
    bookmark: "M6 4h12v16l-6-4-6 4z",
    book: "M4 5.5c2.8-.8 5.5-.4 8 1.2 2.5-1.6 5.2-2 8-1.2V19c-2.8-.8-5.5-.4-8 1.2-2.5-1.6-5.2-2-8-1.2zM12 6.7V20",
    tag: "M4 5h7l9 9-6 6-9-9zM8.5 8.5h.01",
    list: "M8 6h12M8 12h12M8 18h12M4 6h.01M4 12h.01M4 18h.01",
    grid: "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z",
    plus: "M12 5v14M5 12h14",
    edit: "M4 20l4.5-1 10-10-3.5-3.5-10 10zM13 7l3.5 3.5",
    trash: "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v6M14 11v6",
    refresh: "M20 11a8 8 0 1 0-2.3 5.7M20 5v6h-6",
    download: "M12 4v11M7 11l5 5 5-5M4 20h16",
    upload: "M12 16V5M7 9l5-5 5 5M4 20h16",
    play: "M7 5l12 7-12 7z",
    pause: "M7 5h4v14H7zM13 5h4v14h-4z",
    prev: "M16 6l-7 6 7 6zM5 5v14",
    next: "M8 6l7 6-7 6zM19 5v14",
    volume: "M4 10v4h4l5 4V6L8 10zM16 9a4 4 0 0 1 0 6M18.5 6.5a8 8 0 0 1 0 11",
    volumeOff: "M4 10v4h4l5 4V6L8 10zM17 9l4 6M21 9l-4 6",
    rewind15: "M12 5a7 7 0 1 0 6.3 4M17 4v5h-5",
    forward15: "M12 5a7 7 0 1 1-6.3 4M7 4v5h5",
    more: "M5 12h.01M12 12h.01M19 12h.01",
    check: "M5 12l4.5 4.5L19 7",
    eye: "M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7zM12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6z",
    globe: "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM3 12h18M12 3c3 3.5 3 14 0 18M12 3c-3 3.5-3 14 0 18",
    save: "M5 4h11l3 3v13H5zM8 4v5h7V4M8 20v-6h8v6",
    info: "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 8h.01M11 11h2v6h-2z",
    clock: "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 7v5l3 2",
    folder: "M4 6c0-1 .9-2 2-2h5l2 2h5a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2z",
    file: "M6 3h8l4 4v14H6zM14 3v4h4",
    left: "M15 5l-7 7 7 7",
    right: "M9 5l7 7-7 7",
    down: "M6 9l6 6 6-6",
    up: "M6 15l6-6 6 6",
    bookmarkAdd: "M6 4h12v16l-6-4-6 4zM12 7v4M10 9h4",
    speech: "M4 10v4h4l5 4V6L8 10zM16 9a4 4 0 0 1 0 6M18.5 6.5a8 8 0 0 1 0 11",
    catalog: "M5 6h14M5 12h14M5 18h14",
    filter: "M4 5h16l-6 8v6l-4-2v-4z",
    image: "M4 5h16v14H4zM4 16l4-4 4 4 3-3 5 5M9 9h.01",
    key: "M14 8a4 4 0 1 1-3.5 5.9L5 19.5V21H3v-2l1.5-1.5M11 13l8-8M16 5l3 3",
    link: "M10 14a4 4 0 0 1 0-6l2-2a4 4 0 0 1 6 6l-1 1M14 10a4 4 0 0 1 0 6l-2 2a4 4 0 0 1-6-6l1-1"
    ,modeListEnd: "M4 7h9M4 12h9M4 17h6M17 7v10M14 10l3-3 3 3"
    ,repeat: "M17 4l3 3-3 3M4 11V9a2 2 0 0 1 2-2h14M7 20l-3-3 3-3M20 13v2a2 2 0 0 1-2 2H4"
    ,repeatOne: "M17 4l3 3-3 3M4 11V9a2 2 0 0 1 2-2h14M7 20l-3-3 3-3M20 13v2a2 2 0 0 1-2 2H4M11 10h2v5"
    ,shuffle: "M4 7h3c5 0 5 10 10 10h3M4 17h3c1.8 0 3-1.2 4-2.8M14 8.8c.9-1 2-1.8 3-1.8h3M17 4l3 3-3 3M17 14l3 3-3 3"
    ,speed: "M4 16a8 8 0 1 1 16 0M12 13l4-4M7 16h.01M12 17h.01M17 16h.01"
    ,skipCredits: "M4 7h10M4 12h6M4 17h10M16 7l5 5-5 5M16 7v10"
    ,episodes: "M4 6h16v12H4zM8 10l3 2-3 2zM14 10h3M14 14h3"
    ,danmaku: "M4 5h16v11H9l-5 3zM8 9h8M8 12h5"
    ,lyrics: "M6 17V7l11-2v10M6 17a3 3 0 1 1-3-3h3M17 15a3 3 0 1 1-3-3h3"
  };
  R.icons = ICONS;

  R.components["r-icon"] = {
    props: { name: String, size: { type: [Number, String], default: 18 } },
    computed: {
      d() { return ICONS[this.name] || ICONS.info; }
    },
    template: '<svg class="ricon" :width="size" :height="size" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path :d="d"/></svg>'
  };

  /* ---------- 模态框 ---------- */
  /* 弹窗层级：每次打开分配递增 z-index，后打开的弹窗始终位于上层（编辑器/看图/登录/二级弹窗不会被先打开的 dialogs 遮住） */
  let modalLayerZ = 2000;
  function nextModalLayerZ() {
    modalLayerZ += 1;
    if (modalLayerZ >= 3900) modalLayerZ = 2001;
    return modalLayerZ;
  }
  /* 当前打开的弹窗集合：用于 no-scroll 锁定计数、ESC/Tab 只作用于最顶层、关闭后焦点归还 */
  const openModals = new Set();
  function topmostOpenModal() {
    let top = null, maxZ = -1;
    openModals.forEach(function (m) {
      if (m && m.show && (Number(m.layerZ) || 0) > maxZ) {
        maxZ = Number(m.layerZ) || 0;
        top = m;
      }
    });
    return top;
  }
  R.components["r-modal"] = {
    props: {
      show: Boolean, title: String, wide: Boolean, xwide: Boolean, full: Boolean,
      closable: { type: Boolean, default: true }, bodyClass: String, panelClass: String
    },
    emits: ["update:show", "close"],
    data() { return { layerZ: 0, prevFocus: null }; },
    methods: {
      topmostOpenModal() {
        return topmostOpenModal();
      },
      close() {
        if (!this.closable) return;
        this.$emit("update:show", false);
        this.$emit("close");
      },
      onKey(e) {
        if (!this.show) return;
        if (e.key === "Escape" && this.closable) {
          if (document.querySelector(".confirm-mask")) return;
          const top = this.topmostOpenModal();
          if (top && top !== this) return;
          /* 同一 window 上注册了多个 r-modal 的 keydown：仅 stopPropagation 不会阻止同节点后续监听器，
             且每个监听器返回后浏览器会执行一次微任务检查点，让已关闭弹窗的 show 变为 false，导致后面的
             监听器误判自己是最顶层而把下层也一起关掉。必须用 stopImmediatePropagation 阻断同节点后续监听器。 */
          e.stopImmediatePropagation();
          this.close();
          return;
        }
        if (e.key === "Tab") {
          const top = this.topmostOpenModal();
          if (top && top !== this) return;
          e.stopImmediatePropagation();
          const el = this.$refs.panel;
          if (!el) return;
          const f = el.querySelectorAll('button:not([disabled]),[href],input:not([disabled]),select:not([disabled]),textarea:not([disabled]),[tabindex]:not([tabindex="-1"])');
          if (!f.length) return;
          const first = f[0], last = f[f.length - 1];
          if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
          else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
        }
      }
    },
    watch: {
      show(v) {
        if (v) {
          this.layerZ = nextModalLayerZ();
          openModals.add(this);
          if (
            R.ui && Array.isArray(R.ui.toasts) && R.ui.toasts.length > 1 &&
            typeof window.matchMedia === "function" &&
            window.matchMedia("(max-width: 640px)").matches
          ) {
            /* 窄屏全高弹窗顶部空间有限，只保留最新反馈，避免连续操作遮住标题。 */
            R.ui.toasts.splice(0, R.ui.toasts.length - 1);
          }
          const ae = document.activeElement;
          this.prevFocus = (ae && ae !== document.body) ? ae : null;
          document.body.classList.add("no-scroll");
          this.$nextTick(() => {
            const el = this.$refs.panel;
            if (!el) return;
            const target = el.querySelector("[autofocus]") || el.querySelector("input:not([type=checkbox]):not([disabled]),textarea,select") || el.querySelector("button");
            if (target) try { target.focus(); } catch (e) {}
          });
        } else {
          openModals.delete(this);
          if (!openModals.size) document.body.classList.remove("no-scroll");
          const prev = this.prevFocus;
          this.prevFocus = null;
          /* 关闭瞬间记录自身遮罩（同步阶段 DOM 尚未被移除；不能等到 nextTick 再读 $refs.panel，那时已为 null，
             会把仍停留在本弹窗内的 activeElement 误判成别的弹窗而拒绝归还焦点）。 */
          const ownMaskEl = this.$refs.panel ? this.$refs.panel.closest(".modal-mask") : null;
          if (prev) {
            this.$nextTick(() => {
              if (!prev.isConnected) return;
              const a = document.activeElement;
              const aMask = a && a.closest ? a.closest(".modal-mask") : null;
              /* 仅当焦点已位于另一个仍然挂载的弹窗内才不抢焦点；焦点在自己残留遮罩或已断开的旧节点时照常归还。 */
              if (aMask && aMask.isConnected && aMask !== ownMaskEl) return;
              try { prev.focus({ preventScroll: true }); } catch (e) { try { prev.focus(); } catch (e2) {} }
            });
          }
        }
      }
    },
    mounted() { window.addEventListener("keydown", this.onKey, true); },
    unmounted() {
      window.removeEventListener("keydown", this.onKey, true);
      openModals.delete(this);
      if (!openModals.size) document.body.classList.remove("no-scroll");
    },
    template: `
    <teleport to="body">
      <div v-if="show" class="modal-mask" :style="layerZ ? { zIndex: layerZ } : null" @mousedown.self="close">
        <div class="modal-panel" :class="[{ wide: wide, xwide: xwide, full: full }, panelClass]" ref="panel" role="dialog" aria-modal="true" :aria-label="title || '对话框'">
          <header class="modal-head">
            <h3 class="modal-title">{{ title }}</h3>
            <button v-if="closable" class="icon-btn" type="button" @click="close" aria-label="关闭"><r-icon name="close" :size="18"/></button>
          </header>
          <div class="modal-body" :class="bodyClass"><slot/></div>
          <footer class="modal-foot" v-if="$slots.footer"><slot name="footer"/></footer>
        </div>
      </div>
    </teleport>`
  };

  /* ---------- 全局反馈层 ---------- */
  R.components["r-feedback"] = {
    data() {
      return { confirmWasOpen: false, confirmPreviousFocus: null };
    },
    computed: {
      ui() { return R.ui; },
      readerActive() { return !!(R.reader && R.reader.active); }
    },
    methods: {
      closeToast(id) { R.closeToast(id); },
      dismissNotice() { R.dismissNotice(); },
      retryNotice() {
        const n = R.ui.notice;
        if (n && n.retry) { const f = n.retry; R.dismissNotice(); try { f(); } catch (e) {} }
        else R.dismissNotice();
      },
      confirmOk() {
        const c = R.ui.confirm;
        if (!c) return;
        if (c.input) {
          const val = this.$refs.confirmInput ? this.$refs.confirmInput.value : c.value;
          c.resolve(val);
        } else c.resolve(true);
      },
      confirmCancel() { if (R.ui.confirm) R.ui.confirm.resolve(false); },
      onConfirmKey(e) {
        if (!this.ui.confirm) return;
        if (e.key === "Enter" && !this.ui.confirm.input) this.confirmOk();
        if (e.key === "Escape" && R.ui.confirm) this.confirmCancel();
        if (e.key === "Tab" && this.ui.confirm) {
          const box = this.$refs.confirmBox;
          if (!box) return;
          const focusable = Array.from(box.querySelectorAll("button:not([disabled]),input:not([disabled]),select:not([disabled]),textarea:not([disabled]),[tabindex]:not([tabindex='-1'])"))
            .filter(function (el) { return el.offsetParent !== null; });
          if (!focusable.length) return;
          const first = focusable[0], last = focusable[focusable.length - 1];
          if (e.shiftKey && document.activeElement === first) {
            e.preventDefault(); last.focus();
          } else if (!e.shiftKey && document.activeElement === last) {
            e.preventDefault(); first.focus();
          }
        }
      }
    },
    updated() {
      const open = !!this.ui.confirm;
      if (open && !this.confirmWasOpen) {
        this.confirmPreviousFocus = document.activeElement;
        this.$nextTick(() => {
          const target = this.$refs.confirmInput ||
            (this.$refs.confirmBox && this.$refs.confirmBox.querySelector(".confirm-actions .btn:not(.ghost)"));
          if (target && target.focus) target.focus();
        });
      } else if (!open && this.confirmWasOpen) {
        const previous = this.confirmPreviousFocus;
        this.confirmPreviousFocus = null;
        this.$nextTick(() => { try { if (previous && previous.focus) previous.focus(); } catch (e) {} });
      }
      this.confirmWasOpen = open;
    },
    mounted() { window.addEventListener("keydown", this.onConfirmKey); },
    unmounted() { window.removeEventListener("keydown", this.onConfirmKey); },
    template: `
    <div class="feedback-layer" :class="{ 'reader-open': readerActive }">
      <div class="toast-stack" aria-live="polite">
        <transition-group name="toast">
          <div v-for="t in ui.toasts" :key="t.id" class="toast" :class="t.type" role="status">
            <span>{{ t.message }}</span>
            <button class="toast-x" @click="closeToast(t.id)" aria-label="关闭提示">×</button>
          </div>
        </transition-group>
      </div>
      <div v-if="ui.notice" class="notice-bar" role="alert">
        <div class="notice-text"><strong>{{ ui.notice.title }}</strong><span>{{ ui.notice.message }}</span></div>
        <button v-if="ui.notice.retry" class="btn small primary" @click="retryNotice">重试</button>
        <button class="icon-btn" @click="dismissNotice" aria-label="关闭通知"><r-icon name="close" :size="16"/></button>
      </div>
      <teleport to="body">
        <div v-if="ui.confirm" class="modal-mask confirm-mask" role="dialog" aria-modal="true" aria-labelledby="reader-confirm-title" aria-describedby="reader-confirm-message">
          <div class="confirm-box" ref="confirmBox" tabindex="-1">
            <h3 class="confirm-title" id="reader-confirm-title">{{ ui.confirm.title }}</h3>
            <p class="confirm-msg" id="reader-confirm-message">{{ ui.confirm.message }}</p>
            <input v-if="ui.confirm.input" ref="confirmInput" class="input" :type="ui.confirm.inputType || 'text'" :value="ui.confirm.value" :placeholder="ui.confirm.placeholder || ''" :aria-label="ui.confirm.title || '确认输入'" :autocomplete="ui.confirm.inputType === 'password' ? 'new-password' : 'off'" :spellcheck="ui.confirm.inputType === 'password' ? false : null" @keydown.enter.stop="confirmOk" />
            <div class="confirm-actions">
              <button v-if="ui.confirm.showCancel !== false" class="btn ghost" type="button" @click="confirmCancel">{{ ui.confirm.cancelText }}</button>
              <button class="btn" :class="ui.confirm.danger ? 'danger' : 'primary'" type="button" @click="confirmOk">{{ ui.confirm.confirmText }}</button>
            </div>
          </div>
        </div>
      </teleport>
    </div>`
  };

  /* ---------- 登录 / 注册 ---------- */
  R.components["r-login"] = {
    data() {
      return { tab: "login", username: "", password: "", code: "", remember: R.getCache("remember_login") !== false, loading: false, error: "" };
    },
    computed: {
      show: {
        get() { return R.store.showLogin; },
        set(v) { R.store.showLogin = v; }
      }
    },
    watch: {
      show(v) {
        if (v) {
          this.error = "";
          /* 每次重新打开都从登录页签开始；注销后不能沿用上一次注册状态的页签。 */
          this.tab = "login";
          const last = R.getCache("last_login_username");
          if (last && !this.username) this.username = last;
        }
      }
    },
    methods: {
      switchTab(t) { this.tab = t; this.error = ""; },
      async submit() {
        if (this.loading) return;
        this.error = "";
        if (!this.username.trim()) { this.error = "请输入用户名"; return; }
        if (!this.password) { this.error = "请输入密码"; return; }
        this.loading = true;
        try {
          const isLogin = this.tab === "login";
          const keepLogin = isLogin ? this.remember : true;
          await R.doLogin({ username: this.username, password: this.password, code: this.code }, keepLogin, isLogin);
          if (isLogin) {
            R.setCache("remember_login", keepLogin);
            if (keepLogin) R.setCache("last_login_username", this.username.trim());
            else R.removeCache("last_login_username");
          }
          this.password = ""; this.code = "";
        } catch (e) {
          this.error = R.errText(e);
        } finally {
          this.loading = false;
        }
      }
    },
    template: `
    <r-modal :show="show" @update:show="show = $event" :title="tab === 'login' ? '登录 Reader' : '注册账号'" :closable="true" panel-class="login-modal">
      <div class="login-tabs">
        <button type="button" class="login-tab" :class="{active: tab==='login'}" @click="switchTab('login')">登录</button>
        <button type="button" class="login-tab" :class="{active: tab==='register'}" @click="switchTab('register')">注册</button>
      </div>
      <form class="form-col" @submit.prevent="submit">
        <label class="field"><span>用户名</span><input class="input" v-model="username" autocomplete="username" placeholder="用户名" /></label>
        <label class="field"><span>密码</span><input class="input" v-model="password" type="password" :autocomplete="tab==='login' ? 'current-password' : 'new-password'" placeholder="密码" /></label>
        <label class="field" v-if="tab === 'register'"><span>邀请码（可选）</span><input class="input" v-model="code" placeholder="邀请码" /></label>
        <label class="check-line" v-if="tab === 'login'"><input type="checkbox" v-model="remember" /> <span>记住登录信息</span></label>
        <p v-if="error" class="form-error" role="alert">{{ error }}</p>
        <p class="form-hint">数据只保存在你自己的 Reader 服务上。</p>
      </form>
      <template #footer>
        <button class="btn ghost" type="button" @click="show = false">取消</button>
        <button class="btn primary" type="button" :disabled="loading" @click="submit">{{ loading ? '请稍候…' : (tab === 'login' ? '登录' : '注册并登录') }}</button>
      </template>
    </r-modal>`
  };

  /* ---------- 代码/JSON 编辑器 ---------- */
  R.editor = Vue.reactive({ show: false, title: "", content: "", onSave: null, validate: null, saving: false, jsonMode: "auto", confirmText: "保存", placeholder: "" });
  R.openEditor = function (title, content, onSave, validate, options) {
    R.editor.title = title || "编辑";
    R.editor.content = content == null ? "" : String(content);
    R.editor.onSave = onSave || null;
    R.editor.validate = validate || null;
    R.editor.jsonMode = options && typeof options.jsonMode === "boolean" ? options.jsonMode : "auto";
    R.editor.confirmText = (options && options.confirmText) || "保存";
    R.editor.placeholder = (options && options.placeholder) || "";
    R.editor.saving = false;
    R.editor.show = true;
  };
  R.components["r-editor"] = {
    data() { return { focusReset: false }; },
    computed: {
      ed() { return R.editor; },
      isJsonMode() {
        if (this.ed.jsonMode === true || this.ed.jsonMode === false) return this.ed.jsonMode;
        return /^[\[{]/.test(String(this.ed.content || "").trim());
      },
      statusInfo() {
        const raw = String(this.ed.content || "");
        const s = raw.trim();
        if (this.isJsonMode) {
          if (!s) return { state: "neutral", text: "输入 JSON 内容", canFormat: false };
          try { JSON.parse(s); return { state: "ok", text: "JSON 格式有效", canFormat: true }; }
          catch (e) { return { state: "bad", text: "JSON 错误：" + String(e.message || e).slice(0, 90), canFormat: false }; }
        }
        if (this.ed.validate) {
          if (!s) return { state: "neutral", text: "等待粘贴许可证令牌", canFormat: false };
          const err = this.ed.validate(raw);
          if (err) return { state: "bad", text: err, canFormat: false };
          return { state: "ok", text: "RL2 令牌格式有效", canFormat: false };
        }
        return { state: "neutral", text: "纯文本内容", canFormat: false };
      },
      lineCount() { return String(this.ed.content || "").split("\n").length; },
      charCount() { return String(this.ed.content || "").length; }
    },
    watch: {
      "ed.show"(v) {
        if (!v) return;
        this.focusReset = true;
        this.$nextTick(() => {
          const reset = () => {
            const t = this.$refs.area;
            if (!t) return;
            try { t.setSelectionRange(0, 0); } catch (e) {}
            t.scrollTop = 0;
            t.scrollLeft = 0;
          };
          reset();
          if (typeof requestAnimationFrame === "function") requestAnimationFrame(reset);
        });
      }
    },
    methods: {
      onAreaFocus() {
        if (!this.focusReset) return;
        this.focusReset = false;
        const t = this.$refs.area;
        if (t) {
          try { t.setSelectionRange(0, 0); } catch (e) {}
          t.scrollTop = 0;
        }
      },
      formatJson() {
        try {
          this.ed.content = JSON.stringify(JSON.parse(this.ed.content), null, 2);
          R.toast("已格式化 JSON", "success");
        } catch (e) {
          R.toast("JSON 有误，无法格式化：" + (e.message || e), "error");
        }
      },
      copyContent() { if (R.copyText) R.copyText(this.ed.content, "内容已复制"); },
      async save() {
        if (this.ed.saving) return;
        if (this.ed.validate) {
          const err = this.ed.validate(this.ed.content);
          if (err) { R.toast(err, "error"); return; }
        }
        const cb = this.ed.onSave;
        if (!cb) { this.ed.show = false; return; }
        this.ed.saving = true;
        try { await cb(this.ed.content, () => { this.ed.show = false; }); }
        catch (e) { if (!(e && e.cancelled)) R.toast("保存失败：" + R.errText(e), "error"); }
        finally { this.ed.saving = false; }
      },
      close() { this.ed.show = false; }
    },
    template: `
    <r-modal :show="ed.show" @update:show="ed.show = $event" :title="ed.title" :closable="!ed.saving" wide panel-class="editor-modal">
      <div class="editor-toolbar">
        <div class="editor-status-wrap">
          <span class="editor-status" :class="[statusInfo.state]" role="status"><i aria-hidden="true"></i><span>{{ statusInfo.text }}</span></span>
          <span class="editor-meta muted small">{{ lineCount }} 行 · {{ charCount }} 字符</span>
        </div>
        <div class="editor-tools">
          <button v-if="isJsonMode" type="button" class="btn ghost small" :disabled="!statusInfo.canFormat || ed.saving" @click="formatJson">格式化 JSON</button>
          <button type="button" class="btn ghost small" :disabled="ed.saving" @click="copyContent">{{ isJsonMode ? '复制 JSON' : '复制内容' }}</button>
        </div>
      </div>
      <textarea ref="area" class="editor-area" v-model="ed.content" @focus="onAreaFocus" :placeholder="ed.placeholder" spellcheck="false" aria-label="内容编辑器"></textarea>
      <template #footer>
        <button v-if="!ed.onSave" class="btn primary" @click="close">关闭</button>
        <template v-else>
          <button class="btn ghost" :disabled="ed.saving" @click="close">取消</button>
          <button class="btn primary" :disabled="ed.saving" @click="save">{{ ed.saving ? '保存中…' : (ed.confirmText || '保存') }}</button>
        </template>
      </template>
    </r-modal>`
  };

  /* ---------- 看图 ---------- */
  R.imageViewer = Vue.reactive({ show: false, urls: [], index: 0 });
  R.openImages = function (urls, index) {
    R.imageViewer.urls = (urls || []).slice();
    R.imageViewer.index = index || 0;
    R.imageViewer.show = R.imageViewer.urls.length > 0;
  };
  R.components["r-image-viewer"] = {
    computed: {
      iv() { return R.imageViewer; },
      show() { return this.iv.show; },
      current() { return this.iv.urls[this.iv.index] || ""; }
    },
    data() { return { layerZ: 0, prevFocus: null }; },
    watch: {
      show: {
        immediate: true,
        handler(v) {
          if (v) {
            this.layerZ = nextModalLayerZ();
            openModals.add(this);
            const ae = document.activeElement;
            this.prevFocus = (ae && ae !== document.body) ? ae : null;
            document.body.classList.add("no-scroll");
            this.$nextTick(() => {
              const el = this.$refs.root;
              const target = el && el.querySelector("button:not([disabled])");
              if (target) { try { target.focus(); } catch (e) {} }
            });
          } else {
            openModals.delete(this);
            if (!openModals.size) document.body.classList.remove("no-scroll");
            const prev = this.prevFocus;
            this.prevFocus = null;
            const ownRoot = this.$refs.root;
            if (prev) {
              this.$nextTick(() => {
                if (!prev.isConnected) return;
                const active = document.activeElement;
                const activeLayer = active && active.closest ? active.closest(".modal-mask,.img-viewer") : null;
                if (activeLayer && activeLayer.isConnected && activeLayer !== ownRoot) return;
                try { prev.focus({ preventScroll: true }); } catch (e) { try { prev.focus(); } catch (e2) {} }
              });
            }
          }
        }
      }
    },
    methods: {
      step(d) {
        const n = this.iv.urls.length;
        if (!n) return;
        this.iv.index = (this.iv.index + d + n) % n;
      },
      close() { this.iv.show = false; },
      onKey(e) {
        if (!this.iv.show) return;
        if (topmostOpenModal() !== this) return;
        const handled = ["Escape", "ArrowLeft", "ArrowRight", "Tab"].indexOf(e.key) >= 0;
        if (!handled) return;
        e.preventDefault();
        e.stopImmediatePropagation();
        if (e.key === "Escape") { this.close(); return; }
        if (e.key === "ArrowLeft") { this.step(-1); return; }
        if (e.key === "ArrowRight") { this.step(1); return; }
        if (e.key === "Tab") {
          const root = this.$refs.root;
          const items = root ? root.querySelectorAll('button:not([disabled]),[href],input:not([disabled]),[tabindex]:not([tabindex="-1"])') : [];
          if (!items.length) return;
          const first = items[0], last = items[items.length - 1];
          if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
          else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
        }
      }
    },
    mounted() { window.addEventListener("keydown", this.onKey, true); },
    unmounted() {
      window.removeEventListener("keydown", this.onKey, true);
      openModals.delete(this);
      if (!openModals.size) document.body.classList.remove("no-scroll");
    },
    template: `
    <teleport to="body">
      <div v-if="iv.show" class="img-viewer" ref="root" :style="layerZ ? { zIndex: layerZ } : null" @click.self="close" role="dialog" aria-modal="true" aria-label="图片查看">
        <button type="button" class="icon-btn iv-close" @click="close" aria-label="关闭"><r-icon name="close" :size="26"/></button>
        <button type="button" class="icon-btn iv-prev" v-if="iv.urls.length > 1" @click.stop="step(-1)" aria-label="上一张"><r-icon name="left" :size="28"/></button>
        <img :src="current" alt="图片预览" />
        <button type="button" class="icon-btn iv-next" v-if="iv.urls.length > 1" @click.stop="step(1)" aria-label="下一张"><r-icon name="right" :size="28"/></button>
        <div class="iv-count" v-if="iv.urls.length > 1">{{ iv.index + 1 }} / {{ iv.urls.length }}</div>
      </div>
    </teleport>`
  };

  /* ---------- 小工具组件 ---------- */
  R.components["r-empty"] = {
    props: { title: String, hint: String },
    template: '<div class="empty-state"><div class="empty-mark"><r-icon name="shelf" :size="34"/></div><p class="empty-title">{{ title }}</p><p class="empty-hint" v-if="hint">{{ hint }}</p><div class="empty-actions"><slot/></div></div>'
  };
  R.components["r-loading"] = {
    props: { text: { type: String, default: "加载中…" } },
    template: '<div class="loading-line" role="status"><span class="spinner"></span><span>{{ text }}</span></div>'
  };
  R.components["r-cover"] = {
    props: { book: Object, big: Boolean },
    data() { return { failed: false }; },
    computed: {
      rawSrc() { const b = this.book || {}; return b.customCoverUrl || b.coverUrl || ""; },
      src() { return this.rawSrc ? R.coverImageUrl(this.rawSrc, false, this.book) : ""; },
      initial() { const n = (this.book && this.book.name) || "书"; return n.trim().slice(0, 1); },
      tone() {
        const b = this.book || {};
        const key = String(b.bookUrl || b.name || b.author || "book");
        let h = 0;
        for (let i = 0; i < key.length; i++) h = (h * 31 + key.charCodeAt(i)) >>> 0;
        return h % 6;
      },
      authorText() {
        const b = this.book || {};
        const a = String(b.author || "").trim();
        const pathLike = !!a && (/[\\/]/.test(a) || /\.(txt|epub|mobi|azw3|fb2|cbz|pdf)$/i.test(a));
        if (a && !pathLike && a.length <= 18) return a;
        const origin = String(b.originName || "").split("##")[0].trim();
        if (origin && !/[\\/]/.test(origin) && origin.length <= 12) return origin;
        const src = String(b.bookUrl || b.tocUrl || "");
        const m = src.match(/\.([a-z0-9]{2,5})(?:$|[?#])/i);
        if (pathLike || (R.isLocalBook && R.isLocalBook(b))) return m ? "本地 · " + m[1].toUpperCase() : "本地藏书";
        return "Reader 藏书";
      }
    },
    watch: { src() { this.failed = false; } },
    methods: {
      onErr() { this.failed = true; }
    },
    template: `<div class="cover" :class="[{ big: big, empty: !src || failed }, 'cv-t' + tone]" :data-initial="initial">
      <span class="cover-deco" aria-hidden="true"></span>
      <span class="cover-title">{{ (book && book.name) || '未命名' }}</span>
      <span class="cover-rule" aria-hidden="true"></span>
      <span class="cover-author">{{ authorText }}</span>
      <img v-if="src && !failed" :src="src" :alt="(book && book.name) + ' 封面'" loading="lazy" @error="onErr" />
    </div>`
  };
})();
