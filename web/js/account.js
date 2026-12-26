/* 我的 / 账号 / 备份 / 后端连接 */
(function () {
  "use strict";
  const R = window.R, C = R.components;
  const { computed, reactive } = Vue;
  const backupBusy = R.backupBusy = reactive({ download: false, webdav: false });

  R.setIP = async function () {
    function normalizeApi(v) {
      try {
        const u = new URL(String(v || ""), location.href);
        return (u.origin + u.pathname).replace(/\/+$/, "");
      } catch (e) {
        return String(v || "").replace(/\/+$/, "");
      }
    }
    const cur = R.store.api || "";
    const val = await R.prompt("请输入后端地址（例如 http://127.0.0.1:4396/reader3）。留空可恢复默认地址。", "设置后端地址", cur, { placeholder: R.apiUrl("") });
    if (val === false || val === null || val === undefined) return;
    let v = String(val).trim().replace(/\/+$/, "");
    let nextApi = "";
    if (!v) {
      R.removeCache("api_prefix");
      const base = location.protocol + "//" + location.host + location.pathname.replace(/index\.html$/, "").replace(/\/+$/, "");
      nextApi = base + "/reader3";
    } else {
      if (!/^(https?:)?\/\//i.test(v) && v.indexOf("/") !== 0) v = "http://" + v;
      if (v.charAt(0) === "/") v = location.protocol + "//" + location.host + v.replace(/\/+$/, "");
      R.setCache("api_prefix", v);
      nextApi = v;
    }
    if (normalizeApi(nextApi) === normalizeApi(cur)) {
      R.toast("后端地址未变化", "info");
      return;
    }
    R.removeCache("api_token");
    R.store.api = nextApi;
    R.resetSessionState();
    await R.clearResponseCaches();
    R.store.ready = false;
    R.toast("后端地址已更新", "success");
    try { await R.init(true); } catch (e) {}
    R.store.showLogin = !!R.store.secure && !R.store.token;
  };

  R.downloadServerBackup = async function () {
    if (backupBusy.download) return;
    if (R.store.secure && !R.store.token) { R.toast("请先登录", "info"); return; }
    const params = { v: Date.now() };
    if (R.store.token) params.accessToken = R.store.token;
    if (R.store.isManagerMode && R.store.secureKey) { params.secureKey = R.store.secureKey; params.userNS = R.store.userNS; }
    const url = R.apiUrl("/user/downloadBackupFile") + "?" + R.buildQuery(params);
    backupBusy.download = true;
    try {
      R.toast("正在生成数据备份，请稍候…", "info");
      const resp = await fetch(url, { credentials: "include" });
      if (!resp.ok) {
        let detail = "";
        try { detail = await resp.text(); } catch (e) {}
        let serverMsg = "";
        if (detail) {
          try { const j = JSON.parse(detail); if (j && j.errorMsg) serverMsg = R.javaErrText(j.errorMsg); } catch (e) {}
        }
        const err = new Error(serverMsg || R.errText({ response: { status: resp.status, data: {} } }));
        err.response = { status: resp.status, data: {} };
        throw err;
      }
      const ct = resp.headers.get("content-type") || "";
      if (ct.indexOf("application/json") >= 0 && ct.indexOf("octet-stream") < 0) {
        let j = null;
        try { j = await resp.json(); } catch (e) {}
        if (j && j.isSuccess === false) { R.toast(R.javaErrText(j.errorMsg || "下载备份失败"), "error"); return; }
      }
      const blob = await resp.blob();
      const cd = resp.headers.get("content-disposition") || "";
      let filename = "reader-backup-" + new Date().toISOString().slice(0, 10) + ".zip";
      const m = /filename\*?=(?:UTF-8'')?["']?([^"';\r\n]+)/i.exec(cd);
      if (m && m[1]) { try { filename = decodeURIComponent(m[1].trim()); } catch (e) { filename = m[1].trim(); } }
      const a = document.createElement("a");
      const objUrl = URL.createObjectURL(blob);
      a.href = objUrl; a.download = filename;
      document.body.appendChild(a); a.click(); a.remove();
      setTimeout(() => { try { URL.revokeObjectURL(objUrl); } catch (e) {} }, 5000);
      R.toast("备份已开始下载：" + filename, "success");
    } catch (e) {
      R.toast("下载数据备份失败：" + R.errText(e), "error");
    } finally {
      backupBusy.download = false;
    }
  };

  R.backupToWebdav = async function () {
    if (backupBusy.webdav) return;
    if (!R.store.connected) { R.toast("后端未连接", "error"); return; }
    const ok = await R.confirm({
      title: "备份到 WebDAV",
      message: "确认要用当前数据覆盖备份文件中的书源、书架、分组、RSS 订阅数据、替换规则、书签、用户配置和 WebDAV 书籍吗？",
      confirmText: "备份"
    });
    if (!ok) return;
    backupBusy.webdav = true;
    try {
      await R.http.post("/backupToWebdav", {}, {}, { timeout: 300000, silent: true });
      R.toast("备份成功", "success");
    } catch (e) { R.toast("备份失败：" + R.errText(e), "error"); }
    finally { backupBusy.webdav = false; }
  };

  R.enterManagerMode = async function () {
    if (!R.store.connected) { R.toast("后端未连接", "error"); return; }
    try {
      await R.loadUserList();
      R.toast("已进入管理模式", "success");
    } catch (e) { R.toast("进入管理模式失败：" + R.errText(e), "error"); }
  };

  C["app-account"] = {
    name: "app-account",
    setup() {
      const store = R.store;
      const online = computed(() => !!store.connected);
      const canLogout = computed(() => store.secure && (!!store.token || !!(store.userInfo && store.userInfo.username)));
      const canLogin = computed(() => store.secure && !canLogout.value);
      const canEnterManagerMode = computed(() => store.connected && store.showManagerMode && !store.isManagerMode);
      function openSetting() { if (R.isTauri()) R.go("/setting"); else R.setIP(); }
      function changeNS(e) {
        const v = e.target.value;
        if (v) R.switchUserNS(v);
      }
      async function doExitManager() {
        await R.exitManagerMode();
        R.toast("已退出管理模式", "success");
      }
      return { store, online, canLogout, canLogin, canEnterManagerMode, openSetting, changeNS, doExitManager };
    },
    template: `
    <div class="view account-view">
      <div class="view-head">
        <div class="head-line">
          <h1 class="view-title">我的</h1>
        </div>
      </div>

      <section class="panel-card">
        <div class="panel-title-line">
          <h2 class="panel-sub">后端连接</h2>
          <span class="conn-status" :class="{ ok: online }"><span class="dot"></span>{{ online ? '已连接' : '未连接' }}</span>
        </div>
        <div class="kv-row"><span class="kv-k">地址</span><span class="kv-v mono ellipsis">{{ store.api }}</span></div>
        <div class="toolbar">
          <button class="btn ghost small" @click="openSetting">设置后端地址</button>
          <button v-if="R.isTauri()" class="btn ghost small" @click="R.go('/setting')">桌面端启动设置</button>
        </div>
      </section>

      <section class="panel-card me-section">
        <div class="panel-title-line">
          <h2 class="panel-sub">用户空间</h2>
          <span class="small muted" v-if="store.userInfo">{{ store.userInfo.username }}</span>
        </div>
        <div class="toolbar" v-if="store.isManagerMode">
          <label class="field inline-field">
            <span>当前用户</span>
            <select class="select" :value="store.userNS" @change="changeNS">
              <option v-for="u in (store.userList.length ? store.userList : [{username:'默认',userNS:'default'}])" :key="u.userNS || u.username" :value="u.userNS || u.username">{{ u.username }}</option>
            </select>
          </label>
        </div>
        <div class="action-grid">
          <button class="action-card" @click="R.syncUserConfig()">
            <span class="action-icon" aria-hidden="true"><r-icon name="save" :size="17" /></span>
            <span class="action-title">备份我的配置</span>
            <span class="action-desc">把阅读方案、书架/搜索/语音设置保存到服务端</span>
          </button>
          <button class="action-card" @click="R.restoreUserConfig()">
            <span class="action-icon" aria-hidden="true"><r-icon name="refresh" :size="17" /></span>
            <span class="action-title">同步我的配置</span>
            <span class="action-desc">从服务端恢复配置到本机并按当前方案生效</span>
          </button>
          <button class="action-card" @click="R.openFileManager('__HOME__', '我的数据管理')">
            <span class="action-icon" aria-hidden="true"><r-icon name="folder" :size="17" /></span>
            <span class="action-title">我的数据管理</span>
            <span class="action-desc">浏览、编辑、恢复服务端数据目录里的文件</span>
          </button>
          <button class="action-card" :disabled="R.backupBusy.download" @click="R.downloadServerBackup()">
            <span class="action-icon" aria-hidden="true"><r-icon name="download" :size="17" /></span>
            <span class="action-title">{{ R.backupBusy.download ? '正在生成备份…' : '下载数据备份' }}</span>
            <span class="action-desc">备份书源、书架、分组、订阅、规则、书签与配置等数据</span>
          </button>
        </div>
      </section>

      <section class="panel-card me-section">
        <h2 class="panel-sub">授权与用户</h2>
        <div class="action-grid">
          <button class="action-card" @click="R.openLicense()">
            <span class="action-icon" aria-hidden="true"><r-icon name="key" :size="17" /></span>
            <span class="action-title">授权管理</span>
            <span class="action-desc">查看离线许可证状态与全部字段，导入或移除 RL2 许可证</span>
          </button>
          <button v-if="canEnterManagerMode" class="action-card" @click="R.enterManagerMode()">
            <span class="action-icon" aria-hidden="true"><r-icon name="key" :size="17" /></span>
            <span class="action-title">进入管理模式</span>
            <span class="action-desc">输入管理密码后可管理用户与数据目录</span>
          </button>
          <template v-if="store.isManagerMode">
            <button class="action-card" @click="R.openUserManage()">
              <span class="action-icon" aria-hidden="true"><r-icon name="user" :size="17" /></span>
              <span class="action-title">用户权限管理</span>
              <span class="action-desc">新增/编辑用户，控制 WebDAV、书仓与编辑权限</span>
            </button>
            <button class="action-card" @click="R.openFileManager('__STORAGE__', '数据目录管理')">
              <span class="action-icon" aria-hidden="true"><r-icon name="folder" :size="17" /></span>
              <span class="action-title">数据目录管理</span>
              <span class="action-desc">管理 storage 下的数据库、备份与缓存文件</span>
            </button>
            <button class="action-card" @click="doExitManager()">
              <span class="action-icon" aria-hidden="true"><r-icon name="back" :size="17" /></span>
              <span class="action-title">退出管理模式</span>
              <span class="action-desc">返回普通用户视角，清除管理密码</span>
            </button>
          </template>
        </div>
      </section>

      <section class="panel-card me-section" v-if="!store.secure || (store.userInfo && store.userInfo.enableWebdav)">
        <h2 class="panel-sub">WebDAV</h2>
        <div class="action-grid">
          <button class="action-card" @click="R.openFileManager('__WEBDAV__', 'WebDAV 文件管理')">
            <span class="action-icon" aria-hidden="true"><r-icon name="globe" :size="17" /></span>
            <span class="action-title">文件管理</span>
            <span class="action-desc">浏览 WebDAV 上的备份与书籍文件</span>
          </button>
          <button class="action-card" :disabled="R.backupBusy.webdav" @click="R.backupToWebdav()">
            <span class="action-icon" aria-hidden="true"><r-icon name="save" :size="17" /></span>
            <span class="action-title">{{ R.backupBusy.webdav ? '正在备份…' : '保存备份' }}</span>
            <span class="action-desc">把当前服务器数据备份到 WebDAV</span>
          </button>
        </div>
      </section>

      <section class="panel-card me-footer">
        <div class="toolbar">
          <button v-if="canLogout" class="btn ghost danger" @click="R.logout()">注销当前账号</button>
          <button v-if="canLogin" class="btn primary" @click="store.showLogin = true">登录</button>
          <span class="spacer"></span>
          <span class="small muted">版本 {{ store.version }}</span>
        </div>
      </section>
    </div>`
  };
})();
