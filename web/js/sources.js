/* Reader 新前端 · 书源 / 探索 / RSS / 订阅 / 替换规则 / 书签 / HttpTTS */
(function () {
  "use strict";
  const R = window.R;
  const C = R.components;
  const store = R.store;
  R.dlg = R.dlg || Vue.reactive({});

  const $ = (sel, root) => (root || document).querySelector(sel);
  const pad2 = (n) => String(n).padStart(2, "0");
  function stamp() {
    const d = new Date();
    return d.getFullYear() + pad2(d.getMonth() + 1) + pad2(d.getDate()) + pad2(d.getHours()) + pad2(d.getMinutes()) + pad2(d.getSeconds());
  }
  function downloadText(filename, text) {
    const blob = new Blob([text], { type: "application/json;charset=utf-8" });
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    setTimeout(() => { URL.revokeObjectURL(a.href); a.remove(); }, 500);
  }
  R.downloadText = downloadText;
  R.pickFile = function (accept) {
    return new Promise((resolve) => {
      const input = document.createElement("input");
      input.type = "file";
      if (accept) input.accept = accept;
      input.style.display = "none";
      document.body.appendChild(input);
      input.onchange = () => {
        const f = input.files && input.files[0];
        input.remove();
        resolve(f || null);
      };
      input.click();
    });
  };
  function readText(file) {
    return new Promise((resolve, reject) => {
      const fr = new FileReader();
      fr.onload = () => resolve(String(fr.result || ""));
      fr.onerror = () => reject(new Error("文件读取失败"));
      fr.readAsText(file, "utf-8");
    });
  }

  /* ============ 列表刷新（与后端契约对齐） ============ */
  R.refreshBookSources = async function (refresh) {
    try {
      const res = await R.loadBookSources(refresh !== false);
      if (res && Array.isArray(res.data)) store.bookSources = res.data;
      return store.bookSources;
    } catch (e) {
      return store.bookSources;
    }
  };
  R.refreshRssSources = async function (refresh) {
    try {
      const res = await R.loadRssSources(refresh !== false);
      if (res && Array.isArray(res.data)) store.rssSources = res.data;
    } catch (e) { /* 加载器已提示 */ }
    return store.rssSources;
  };

  /* ============ 导入书源/RSS 源 ============ */
  const importDlg = R.dlg.importSource = Vue.reactive({
    show: false, isRss: false, list: [], selected: [], filter: "all",
    importing: false, elapsed: 0, _timer: null
  });
  const JS_RE = /["']?@js:|["']*webView["']*:/i;
  function sourceTag(src) {
    const s = JSON.stringify(src || {});
    const out = [];
    if (/["']*webView["']*:/i.test(s)) out.push("WebView");
    if (/@js:/i.test(s)) out.push("JavaScript");
    return out.join(" / ");
  }
  R.sourceTag = sourceTag;
  function openImportDialog(list, isRss) {
    importDlg.isRss = !!isRss;
    importDlg.list = list;
    importDlg.selected = [];
    importDlg.filter = "all";
    importDlg.importing = false;
    importDlg.elapsed = 0;
    importDlg.show = true;
  }
  R.openImportPreview = function (list, isRss) { openImportDialog(list || [], isRss); };
  function parseSourceText(text, isRss) {
    const label = isRss ? "RSS源" : "书源";
    let data;
    try { data = JSON.parse(text); }
    catch (e) {
      R.toast(label + "文件不是合法 JSON，没法读。检查一下是不是复制时被截断了", "error");
      return null;
    }
    if (!Array.isArray(data)) {
      if (data && typeof data === "object") {
        R.toast("这个文件里是单个" + label + "，不是列表。用「新增」手工加，或者把它包在 [ ] 里再导入", "error");
      } else {
        R.toast(label + "文件格式不对：里面应该是一个数组", "error");
      }
      return null;
    }
    if (!data.length) { R.toast("这个文件里没有任何" + label + "（空列表）", "error"); return null; }
    data.forEach((v) => {
      if (v && v.headerMap !== undefined) {
        if (!v.header) v.header = typeof v.headerMap === "string" ? v.headerMap : JSON.stringify(v.headerMap);
        delete v.headerMap;
      }
    });
    return data;
  }
  R.handleSourceFileChange = function (event, isRss) {
    const input = event && event.target;
    const file = input && input.files && input.files[0];
    if (!file) return;
    const label = isRss ? "RSS源" : "书源";
    const fr = new FileReader();
    fr.onload = () => {
      try {
        const data = parseSourceText(String(fr.result || ""), isRss);
        if (data) openImportDialog(data, isRss);
      } finally {
        if (input) input.value = "";
      }
    };
    fr.onerror = () => { if (input) input.value = ""; R.toast("读取" + label + "文件失败", "error"); };
    fr.readAsText(file, "utf-8");
  };
  R.pickSourceFile = async function (isRss) {
    const file = await R.pickFile(".json,application/json,text/plain");
    if (!file) return;
    try {
      const text = await readText(file);
      const data = parseSourceText(text, isRss);
      if (data) openImportDialog(data, isRss);
    } catch (e) { R.toast("读取文件失败：" + R.errText(e), "error"); }
  };
  function importFiltered() {
    if (importDlg.filter === "webview") return importDlg.list.filter((s) => /["']*webView["']*:/i.test(JSON.stringify(s || {})));
    if (importDlg.filter === "js") return importDlg.list.filter((s) => /@js:/i.test(JSON.stringify(s || {})));
    return importDlg.list;
  }
  C["dlg-import-source"] = {
    computed: {
      d: () => importDlg,
      filtered() { return importFiltered(); },
      allChecked() {
        const f = this.filtered;
        return f.length > 0 && f.every((s) => importDlg.selected.includes(s));
      },
      someChecked() { return importDlg.selected.length > 0 && !this.allChecked; }
    },
    methods: {
      tag(s) { return sourceTag(s); },
      toggleAll(e) {
        if (importDlg.importing) return;
        const checked = e.target.checked;
        const f = this.filtered;
        if (checked) {
          f.forEach((s) => {
            if (!importDlg.selected.includes(s)) {
              if (JS_RE.test(JSON.stringify(s || {})) && importDlg.filter === "all") {
                R.toast("部分使用了Javascript和Webview的书源未勾选", "info");
              } else importDlg.selected.push(s);
            }
          });
        } else {
          importDlg.selected = importDlg.selected.filter((s) => !f.includes(s));
        }
      },
      toggle(s, e) {
        if (importDlg.importing) return;
        if (e.target.checked) { if (!importDlg.selected.includes(s)) importDlg.selected.push(s); }
        else importDlg.selected = importDlg.selected.filter((x) => x !== s);
      },
      close() { if (!importDlg.importing) importDlg.show = false; },
      async saveSourceList() {
        if (importDlg.importing) return;
        if (!importDlg.selected.length) { R.toast("请先勾选需要导入的源", "info"); return; }
        const selected = importDlg.selected.slice();
        const label = importDlg.isRss ? "RSS源" : "书源";
        importDlg.importing = true;
        importDlg.elapsed = 0;
        const start = Date.now();
        importDlg._timer = setInterval(() => { importDlg.elapsed = Math.floor((Date.now() - start) / 1000); }, 1000);
        try {
          await R.http.post(importDlg.isRss ? "/saveRssSources" : "/saveBookSources", selected, {}, { timeout: 300000, silent: true });
          if (!importDlg.isRss) {
            let next = (store.bookSources || []).slice();
            selected.forEach((s) => { next = upsertBookSource(next, s); });
            const importedUrls = new Set(selected.map((s) => s && (s.bookSourceUrl || "")));
            store.failureSources = (store.failureSources || []).filter((f) => !importedUrls.has(f.bookSourceUrl));
            await projectBookSources(next);
          }
          R.toast("导入" + label + "成功", "success");
          importDlg.show = false;
          if (importDlg.isRss) await R.refreshRssSources(true);
        } catch (e) {
          if (!importDlg.isRss && e && e.raw) await R.refreshBookSources(true);
          R.toast("导入" + label + "失败：" + R.errText(e), "error");
        } finally {
          clearInterval(importDlg._timer);
          importDlg.importing = false;
        }
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="close" :title="d.isRss ? '导入 RSS 源' : '导入书源'" wide panel-class="import-source-modal">
      <div class="toolbar wrap">
        <div class="seg">
          <button type="button" class="seg-btn" :disabled="d.importing" :class="{on:d.filter==='all'}" @click="d.filter='all'">全部</button>
          <button type="button" class="seg-btn" :disabled="d.importing" :class="{on:d.filter==='webview'}" @click="d.filter='webview'">WebView 源</button>
          <button type="button" class="seg-btn" :disabled="d.importing" :class="{on:d.filter==='js'}" @click="d.filter='js'">JavaScript 源</button>
        </div>
        <span class="spacer"/>
        <label class="check-line"><input type="checkbox" :disabled="d.importing" :checked="allChecked" :indeterminate="someChecked" @change="toggleAll"> 全选</label>
        <span class="badge">已选择 {{ d.selected.length }} 个</span>
      </div>
      <div class="list-box tall">
        <div v-for="(s, i) in filtered" :key="i" class="check-row" @click="toggle(s, {target:{checked: !d.selected.includes(s)}})">
          <input type="checkbox" :disabled="d.importing" :checked="d.selected.includes(s)" :aria-label="'选择导入源 ' + (s.bookSourceName || s.sourceName || s.bookSourceUrl || s.sourceUrl || '')" @click.stop="toggle(s, $event)">
          <div class="grow">
            <div class="ellipsis"><b>{{ s.bookSourceName || s.sourceName || '（未命名）' }}</b>
              <span v-if="tag(s)" class="tag warn">{{ tag(s) }}</span>
            </div>
            <div class="small muted ellipsis">{{ s.bookSourceUrl || s.sourceUrl || '' }}</div>
          </div>
        </div>
        <r-empty v-if="!filtered.length" title="没有符合筛选的源"/>
      </div>
      <template #footer>
        <span v-if="d.importing" class="small muted">导入中… {{ d.elapsed }} 秒</span>
        <span class="spacer"/>
        <button class="btn" :disabled="d.importing" @click="close">取消</button>
        <button class="btn primary" :disabled="d.importing || !d.selected.length" @click="saveSourceList">{{ d.importing ? '导入中…' : '确定' }}</button>
      </template>
    </r-modal>`
  };

  /* ============ 书源管理（含失效书源） ============ */
  const srcMgr = R.dlg.sourceManage = Vue.reactive({
    show: false, mode: "normal", keyword: "", group: "", page: 1, pageSize: 25,
    selected: [], busy: "", checking: false, checkDone: 0, checkTotal: 0,
    checkKeyword: "", checkTimeout: 3000, checkConcurrent: 8,
    checkStartedAt: 0, nowTick: 0, _checkCancel: false
  });
  R.openSourceManage = function (mode) {
    srcMgr.mode = mode === "failure" ? "failure" : "normal";
    srcMgr.keyword = ""; srcMgr.group = ""; srcMgr.page = 1; srcMgr.selected = [];
    srcMgr.busy = "";
    srcMgr.checking = false;
    srcMgr.show = true;
    if (srcMgr.mode === "failure") R.getInvalidBookSources(true);
  };
  function shelfOriginCount() {
    const map = {};
    (store.shelfBooks || []).forEach((b) => {
      const origin = b.origin || "";
      if (origin) map[origin] = (map[origin] || 0) + 1;
    });
    return map;
  }
  function sourceGroupOf(s) { return String(s.bookSourceGroup || "").trim(); }
  function allSourceGroups() {
    const set = {};
    (store.bookSources || []).forEach((s) => { const g = sourceGroupOf(s); if (g) set[g] = 1; });
    return Object.keys(set).sort();
  }
  function sourceSummary(s) {
    const src = s || {};
    return {
      bookSourceGroup: src.bookSourceGroup || "",
      bookSourceName: src.bookSourceName || "",
      bookSourceUrl: src.bookSourceUrl || "",
      enabled: src.enabled !== false,
      exploreUrl: !!(src.exploreUrl && String(src.exploreUrl).trim()),
      customButton: !!src.customButton,
      eventListener: !!src.eventListener
    };
  }
  function sourceListForManage() {
    if (srcMgr.mode === "failure") {
      return (store.failureSources || []).map((f) => {
        const src = (store.bookSources || []).find((s) => s.bookSourceUrl === f.bookSourceUrl) || { bookSourceUrl: f.bookSourceUrl, bookSourceName: f.bookSourceUrl };
        return Object.assign({}, src, { errorMsg: f.errorMsg, rawError: f.rawError });
      });
    }
    return store.bookSources || [];
  }
  async function projectBookSources(next) {
    const list = Array.isArray(next) ? next.slice() : [];
    store.bookSources = list;
    const urls = new Set(list.map((s) => s && s.bookSourceUrl).filter(Boolean));
    if (urls.size) srcMgr.selected = srcMgr.selected.filter((s) => s && urls.has(s.bookSourceUrl));
    else srcMgr.selected = [];
    if (R.writeListCache) await R.writeListCache("bookSourceList", list);
  }
  function pruneSourceSelection() {
    const urls = new Set(sourceListForManage().map((s) => s && s.bookSourceUrl).filter(Boolean));
    srcMgr.selected = srcMgr.selected.filter((s) => s && urls.has(s.bookSourceUrl));
  }
  function upsertBookSource(list, source) {
    const next = (list || []).slice();
    const summary = sourceSummary(source);
    if (!summary.bookSourceUrl) return next;
    const idx = next.findIndex((s) => s && s.bookSourceUrl === summary.bookSourceUrl);
    if (idx >= 0) next[idx] = summary;
    else next.push(summary);
    return next;
  }
  R.deleteBookSourceList = async function (targetRows) {
    if (srcMgr.busy) return;
    const items = (Array.isArray(targetRows) ? targetRows : srcMgr.selected).filter((s) => s && s.bookSourceUrl).slice();
    if (!items.length) { R.toast("请选择需要删除的源", "info"); return; }
    const ok = await R.confirm({ title: "删除书源", message: "确认要删除所选择的 " + items.length + " 个书源吗?", danger: true, confirmText: "删除" });
    if (!ok || srcMgr.busy) return;
    const urls = new Set(items.map((s) => s.bookSourceUrl));
    srcMgr.busy = "bulk";
    try {
      await R.http.post("/deleteBookSources", items, {}, { silent: true });
      const next = (store.bookSources || []).filter((s) => !urls.has(s.bookSourceUrl));
      store.failureSources = (store.failureSources || []).filter((f) => !urls.has(f.bookSourceUrl));
      await projectBookSources(next);
      srcMgr.selected = [];
      R.toast("删除书源成功", "success");
    } catch (e) { R.toast("删除书源失败：" + R.errText(e), "error"); }
    finally { srcMgr.busy = ""; }
  };
  R.deleteBookSourceFile = async function () {
    if (srcMgr.busy) return;
    const ok = await R.confirm({ title: "恢复默认书源", message: "确认要恢复默认书源吗?", confirmText: "恢复默认" });
    if (!ok || srcMgr.busy) return;
    srcMgr.busy = "restore";
    try {
      await R.http.post("/deleteBookSourcesFile", {}, {}, { silent: true });
      store.failureSources = [];
      srcMgr.selected = [];
      await R.refreshBookSources(true);
      if (R.writeListCache) await R.writeListCache("bookSourceList", store.bookSources || []);
      R.toast("恢复默认书源成功", "success");
    } catch (e) { R.toast("恢复默认书源失败：" + R.errText(e), "error"); }
    finally { srcMgr.busy = ""; }
  };
  R.deleteAllBookSource = async function () {
    if (srcMgr.busy) return;
    const ok = await R.confirm({ title: "清空书源", message: "确认要清空所有书源吗?", danger: true, confirmText: "清空" });
    if (!ok || srcMgr.busy) return;
    srcMgr.busy = "clear";
    try {
      await R.http.post("/deleteAllBookSources", {}, {}, { silent: true });
      store.failureSources = [];
      await projectBookSources([]);
      srcMgr.selected = [];
      R.toast("清空书源成功", "success");
    } catch (e) { R.toast("清空书源失败：" + R.errText(e), "error"); }
    finally { srcMgr.busy = ""; }
  };
  R.exportBookSource = async function () {
    if (srcMgr.busy) return;
    srcMgr.busy = "export";
    try {
      const res = await R.http.get("/getBookSources", {}, { silent: true });
      downloadText("reader书源-" + stamp() + ".json", JSON.stringify(res.data || [], null, 4));
    } catch (e) { R.toast("导出书源失败：" + R.errText(e), "error"); }
    finally { srcMgr.busy = ""; }
  };
  R.editBookSource = async function (bookSource) {
    if (srcMgr.busy) return;
    const isNew = !bookSource;
    let full = null;
    if (!isNew) {
      const url = String(bookSource.bookSourceUrl || "").trim();
      if (!url) { R.toast("书源链接不能为空", "error"); return; }
      const pending = "read:" + url;
      srcMgr.busy = pending;
      try {
        const res = await R.http.post("/getBookSource", { bookSourceUrl: url }, {}, { silent: true });
        full = res && res.data;
        if (!full || typeof full !== "object" || Array.isArray(full)) throw new Error("书源内容格式错误");
      } catch (e) {
        R.toast("读取书源失败：" + R.errText(e), "error");
        return;
      } finally { if (srcMgr.busy === pending) srcMgr.busy = ""; }
    }
    const obj = isNew ? {
      bookSourceUrl: "", bookSourceName: "", bookSourceGroup: "", bookSourceType: 0,
      enabled: true, enabledExplore: true, searchUrl: "", exploreUrl: ""
    } : R.clone(full);
    R.openEditor("编辑书源", JSON.stringify(obj, null, 4), async (content, close) => {
      let data;
      try { data = JSON.parse(content); }
      catch (e) { R.toast("书源必须是JSON格式", "error"); return; }
      if (!data || typeof data !== "object" || Array.isArray(data)) { R.toast("书源必须是JSON对象", "error"); return; }
      if (!String(data.bookSourceName || "").trim()) { R.toast("书源名称不能为空", "error"); return; }
      if (!String(data.bookSourceUrl || "").trim()) { R.toast("书源链接不能为空", "error"); return; }
      try {
        await R.http.post("/saveBookSource", data, {}, { silent: true });
        const next = upsertBookSource(store.bookSources, data);
        store.failureSources = (store.failureSources || []).filter((f) => f.bookSourceUrl !== data.bookSourceUrl);
        await projectBookSources(next);
        close();
        R.toast("保存书源成功", "success");
      } catch (e) { R.toast("保存书源失败：" + R.errText(e), "error"); }
    });
  };
  R.editBookSourceHeader = async function (bookSource) {
    if (srcMgr.busy) return;
    const url = String(bookSource && bookSource.bookSourceUrl || "").trim();
    if (!url) { R.toast("书源链接不能为空", "error"); return; }
    let full;
    const pending = "read:" + url;
    srcMgr.busy = pending;
    try {
      const res = await R.http.post("/getBookSource", { bookSourceUrl: url }, {}, { silent: true });
      full = res.data || {};
    } catch (e) { R.toast("读取书源失败：" + R.errText(e), "error"); return; }
    finally { if (srcMgr.busy === pending) srcMgr.busy = ""; }
    const initial = full.header || JSON.stringify({ Cookie: "" }, null, 4);
    R.openEditor("编辑书源请求头 header", initial, async (content, close) => {
      const trimmed = content.trim();
      if (!trimmed.startsWith("@js:") && !trimmed.startsWith("<js>")) {
        try { JSON.parse(content); }
        catch (e) { R.toast("书源请求头必须是JSON格式或脚本格式", "error"); return; }
      }
      full.header = content;
      try {
        await R.http.post("/saveBookSource", full, {}, { silent: true });
        close();
        R.toast("保存书源请求头成功", "success");
      } catch (e) { R.toast("保存失败：" + R.errText(e), "error"); }
    });
  };
  R.debugBookSource = function () {
    const url = location.origin + location.pathname.replace(/index\.html$/, "") + "bookSourceDebug/#domain=" + store.api;
    window.open(url, "_blank");
  };  R.openWebviewLoginPrompt = async function (source) {
    let url = source && (source.bookSourceUrl || source.loginUrl);
    if (!url) {
      const v = await R.prompt("输入要登录的站点地址。打开后可在远端真实浏览器里完成登录，登录态会保留给书源使用。", "浏览器直通登录", "", { placeholder: "https://...", confirmText: "打开" });
      if (v === false || v === null || v === undefined) return;
      url = String(v || "").trim();
      if (!url) { R.toast("请输入站点地址", "info"); return; }
    }
    const hit = (store.bookSources || []).find((s) => s.bookSourceUrl === url);
    R.openWebviewLogin({ bookSourceUrl: url, bookSourceName: (hit && hit.bookSourceName) || url });
  };
  R.openWebviewLogin = function (source) {
    const w = R.dlg.webviewLogin;
    w.url = source.bookSourceUrl || source.loginUrl || "";
    w.name = source.bookSourceName || w.url;
    w.ns = store.userNS || "default";
    w.show = true;
  };
  R.getInvalidBookSources = async function (silent) {
    if (srcMgr.busy || srcMgr.checking) return [];
    try {
      const res = await R.http.post("/getInvalidBookSources", {}, {}, { silent: true });
      const list = Array.isArray(res.data) ? res.data : [];
      store.failureSources = list.filter((v) => v && v.sourceUrl).map((v) => ({
        bookSourceUrl: v.sourceUrl,
        errorMsg: R.errText(v.error),
        rawError: v.error == null ? "" : String(v.error),
        time: Date.now()
      })).slice(0, 200);
      if (!silent) R.toast("失效书源检测完成，共 " + list.length + " 个失效", list.length ? "info" : "success");
      return list;
    } catch (e) {
      if (!silent) R.toast("获取失效书源失败：" + R.errText(e), "error");
      return [];
    }
  };
  R.checkBookSources = async function () {
    if (srcMgr.busy) return;
    if (srcMgr.checking) {
      const stop = await R.confirm({ title: "检测失效书源", message: "正在检测失效书源, 是否终止?", confirmText: "终止" });
      if (stop) srcMgr._checkCancel = true;
      return;
    }
    const keyword = String(srcMgr.checkKeyword || "").trim();
    if (!keyword) { R.toast("请输入要检测的关键词", "info"); return; }
    const timeout = Math.max(1000, Math.min(15000, Number(srcMgr.checkTimeout) || 3000));
    const concurrent = Math.max(3, Math.min(15, Number(srcMgr.checkConcurrent) || 8));
    const list = (store.bookSources || []).slice();
    if (!list.length) { R.toast("书源列表为空", "info"); return; }
    srcMgr.checking = true;
    srcMgr._checkCancel = false;
    srcMgr.checkDone = 0;
    srcMgr.checkTotal = list.length;
    srcMgr.checkStartedAt = Date.now();
    R.store.failureSources = [];
    let idx = 0;
    const worker = async () => {
      while (idx < list.length && !srcMgr._checkCancel) {
        const src = list[idx++];
        try {
          const res = await R.http.post("/searchBook", { key: keyword, bookSourceUrl: src.bookSourceUrl }, {}, { silent: true, timeout, retry: false });
          const data = res && res.data;
          const empty = !data || (Array.isArray(data) && !data.length) || (data.list && !data.list.length);
          if (empty) R.addFailureBookSource({ bookSourceUrl: src.bookSourceUrl, errorMsg: "没有搜索到任何书籍", rawError: "" });
        } catch (e) {
          if (e && e.isNetwork) R.addFailureBookSource({ bookSourceUrl: src.bookSourceUrl, errorMsg: R.errText(e), rawError: String(e.message || "") });
          else if (!(e && (e.needLogin || e.needSecureKey))) R.addFailureBookSource({ bookSourceUrl: src.bookSourceUrl, errorMsg: R.errText(e), rawError: String((e && e.serverMessage) || (e && e.message) || "") });
        }
        srcMgr.checkDone++;
      }
    };
    try {
      await Promise.all(Array.from({ length: concurrent }, worker));
      if (srcMgr._checkCancel) R.toast("已终止检测", "info");
      else R.toast("检测完成，发现 " + (store.failureSources || []).length + " 个失效书源", "success");
      if (store.failureSources && store.failureSources.length) srcMgr.mode = "failure";
    } finally {
      srcMgr.checking = false;
      srcMgr._checkCancel = false;
    }
  };
  C["dlg-source-manage"] = {
    data() { return { tick: 0, timer: null }; },
    computed: {
      d: () => srcMgr,
      allList() { return sourceListForManage(); },
      groups() { return allSourceGroups(); },
      filtered() {
        const kw = String(srcMgr.keyword || "").trim().toLowerCase();
        const grp = srcMgr.group;
        return this.allList.filter((s) => {
          if (srcMgr.mode === "normal") {
            const g = sourceGroupOf(s);
            if (grp === "__none__" ? !!g : (grp && !g.split(/[,，;；]/).map((x) => x.trim()).includes(grp))) return false;
          }
          if (kw) return String(s.bookSourceName || "").toLowerCase().includes(kw) || String(s.bookSourceUrl || "").toLowerCase().includes(kw);
          return true;
        });
      },
      pageCount() { return Math.max(1, Math.ceil(this.filtered.length / srcMgr.pageSize)); },
      pageList() {
        const n = this.pageCount, cur = Math.min(srcMgr.page, n), out = [];
        const from = Math.max(1, cur - 2), to = Math.min(n, from + 4);
        for (let i = from; i <= to; i++) out.push(i);
        return out;
      },
      paged() {
        const page = Math.min(Math.max(1, srcMgr.page), this.pageCount);
        const s = (page - 1) * srcMgr.pageSize;
        return this.filtered.slice(s, s + srcMgr.pageSize);
      },
      shelfCount() { return shelfOriginCount(); },
      allChecked() { const p = this.paged; return p.length > 0 && p.every((s) => this.isSel(s)); },
      someChecked() {
        const p = this.paged;
        return p.some((s) => this.isSel(s)) && !p.every((s) => this.isSel(s));
      },
      checkEta() {
        if (!srcMgr.checking || !srcMgr.checkDone) return "";
        const elapsed = (Date.now() - srcMgr.checkStartedAt) / 1000;
        if (srcMgr.checkDone < 30 || elapsed < 15) return srcMgr.checkDone + "/" + srcMgr.checkTotal;
        const remain = elapsed / srcMgr.checkDone * (srcMgr.checkTotal - srcMgr.checkDone);
        if (remain > 7200) return srcMgr.checkDone + "/" + srcMgr.checkTotal;
        return srcMgr.checkDone + "/" + srcMgr.checkTotal + "，约还剩 " + (remain >= 90 ? Math.ceil(remain / 60) + " 分钟" : Math.ceil(remain) + " 秒");
      }
    },
    watch: {
      "d.show"(v) {
        if (v) { this.tick = Date.now(); this.timer = setInterval(() => { this.tick = Date.now(); if (srcMgr.checking) srcMgr.nowTick = this.tick; }, 1000); }
        else { clearInterval(this.timer); this.timer = null; }
      },
      "d.pageSize"() { srcMgr.page = 1; },
      "d.keyword"() { srcMgr.page = 1; },
      "d.group"() { srcMgr.page = 1; },
      pageCount(n) {
        const page = Math.min(Math.max(1, srcMgr.page), n);
        if (page !== srcMgr.page) srcMgr.page = page;
      }
    },
    methods: {
      isSel(s) { return srcMgr.selected.some((x) => x && x.bookSourceUrl === s.bookSourceUrl); },
      toggleSel(s, e) {
        if (e.target.checked) { if (!srcMgr.selected.some((x) => x.bookSourceUrl === s.bookSourceUrl)) srcMgr.selected.push(s); }
        else srcMgr.selected = srcMgr.selected.filter((x) => x.bookSourceUrl !== s.bookSourceUrl);
      },
      togglePage(e) {
        const urls = new Set(this.paged.map((s) => s.bookSourceUrl));
        if (e.target.checked) this.paged.forEach((s) => { if (!srcMgr.selected.some((x) => x.bookSourceUrl === s.bookSourceUrl)) srcMgr.selected.push(s); });
        else srcMgr.selected = srcMgr.selected.filter((x) => !urls.has(x.bookSourceUrl));
      },
      booksCount(s) { return this.shelfCount[s.bookSourceUrl] || 0; },
      edit(s) { R.editBookSource(s); },
      editHeader(s) { R.editBookSourceHeader(s); },
      removeOne(s) { R.deleteBookSourceList([s]); },
      modeSwitch(m) {
        if (srcMgr.busy || srcMgr.checking || srcMgr.mode === m) return;
        srcMgr.mode = m; srcMgr.page = 1; srcMgr.selected = [];
      },
      close() { if (!srcMgr.busy) srcMgr.show = false; }
    },
    template: `
    <r-modal :show="d.show" @update:show="close" :title="d.mode === 'failure' ? '失效书源管理' : '书源管理'" :closable="!d.busy" xwide panel-class="source-manage-modal">
      <div class="toolbar wrap">
        <div class="seg">
          <button type="button" class="seg-btn" :class="{on:d.mode==='normal'}" :disabled="!!d.busy || d.checking" @click="modeSwitch('normal')">全部书源</button>
          <button type="button" class="seg-btn" :class="{on:d.mode==='failure'}" :disabled="!!d.busy || d.checking" @click="modeSwitch('failure')">失效书源 ({{ (R.store.failureSources || []).length }})</button>
        </div>
        <span class="spacer"/>
        <template v-if="d.mode==='normal'">
          <button class="btn small primary" :disabled="!!d.busy" @click="edit(null)">新增</button>
          <button class="btn small" :disabled="!!d.busy" @click="R.exportBookSource()">{{ d.busy === 'export' ? '导出中…' : '导出' }}</button>
          <button class="btn small" :disabled="!!d.busy" @click="R.deleteBookSourceFile()">{{ d.busy === 'restore' ? '恢复中…' : '恢复默认' }}</button>
          <button class="btn small danger" :disabled="!!d.busy" @click="R.deleteAllBookSource()">{{ d.busy === 'clear' ? '清空中…' : '清空' }}</button>
        </template>
        <template v-else>
          <button class="btn small" :disabled="!!d.busy || d.checking" @click="R.getInvalidBookSources(false)">刷新失效列表</button>
        </template>
      </div>
      <div v-if="d.mode==='failure'" class="toolbar wrap check-form">
        <input class="input small" :disabled="d.checking || !!d.busy" v-model="d.checkKeyword" placeholder="检测用搜索词（必填）" aria-label="检测用搜索词" @keyup.enter="R.checkBookSources()">
        <label class="small muted">超时 <input class="input small num" :disabled="d.checking || !!d.busy" type="number" min="1000" max="15000" step="500" v-model.number="d.checkTimeout"> ms</label>
        <label class="small muted">并发 <input class="input small num" :disabled="d.checking || !!d.busy" type="number" min="3" max="15" v-model.number="d.checkConcurrent"></label>
        <button class="btn small primary" :disabled="!!d.busy" @click="R.checkBookSources()">{{ d.checking ? '终止检测' : '检测书源' }}</button>
        <span v-if="d.checking" class="small muted">{{ checkEta }}</span>
      </div>
      <div class="toolbar wrap">
        <input class="input small grow" :disabled="!!d.busy" v-model="d.keyword" placeholder="按名称或链接搜索书源" aria-label="按名称或链接搜索书源">
        <select v-if="d.mode==='normal'" class="select small" :disabled="!!d.busy" v-model="d.group" aria-label="按分组筛选">
          <option value="">全部分组</option>
          <option value="__none__">未分组</option>
          <option v-for="g in groups" :key="g" :value="g">{{ g }}</option>
        </select>
        <span class="badge">共 {{ filtered.length }} 个</span>
      </div>
      <div class="table-wrap" role="region" aria-label="书源列表" tabindex="0">
        <table class="rtable src-table" :class="{ 'src-table-normal': d.mode==='normal' }">
          <thead>
            <tr>
              <th scope="col" style="width:32px" aria-label="选择"><input type="checkbox" :disabled="!!d.busy" :checked="allChecked" :indeterminate.prop="someChecked" @change="togglePage" aria-label="全选本页"></th>
              <th scope="col">书源名称</th>
              <th scope="col" class="source-link-col">书源链接</th>
              <th scope="col" v-if="d.mode==='failure'">错误信息</th>
              <th scope="col" v-if="d.mode==='normal'" class="source-count-col" style="width:90px">书架书籍</th>
              <th scope="col" class="source-action-col" style="width:150px">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="s in paged" :key="s.bookSourceUrl">
              <td><input type="checkbox" :disabled="!!d.busy" :checked="isSel(s)" @change="toggleSel(s, $event)" :aria-label="'选择书源 ' + (s.bookSourceName || s.bookSourceUrl)"></td>
              <td>
                <div class="ellipsis"><b>{{ s.bookSourceName || '（未命名）' }}</b><span v-if="s.enabled === false" class="tag" style="margin-left:6px">已停用</span></div>
                <div v-if="s.bookSourceGroup" class="small muted ellipsis">{{ s.bookSourceGroup }}</div>
                <a v-if="s.bookSourceUrl" class="small link ellipsis src-mobile-link" :href="s.bookSourceUrl" target="_blank" rel="noopener">{{ s.bookSourceUrl }}</a>
              </td>
              <td class="source-link-col"><a class="small link ellipsis" :href="s.bookSourceUrl" target="_blank" rel="noopener" :title="s.bookSourceUrl">{{ s.bookSourceUrl }}</a></td>
              <td v-if="d.mode==='failure'"><span class="small danger-text">{{ s.errorMsg || '—' }}</span></td>
              <td v-if="d.mode==='normal'" class="small source-count-col">{{ booksCount(s) ? booksCount(s) + ' 本' : '—' }}</td>
              <td class="source-action-col">
                <button class="btn small" :disabled="!!d.busy" :aria-label="'编辑书源 ' + (s.bookSourceName || s.bookSourceUrl)" @click="edit(s)">{{ d.busy === 'read:' + s.bookSourceUrl ? '读取中…' : '编辑' }}</button>
                <button class="btn small" :disabled="!!d.busy" @click="editHeader(s)" title="编辑请求头" :aria-label="'编辑请求头 ' + (s.bookSourceName || s.bookSourceUrl)">请求头</button>
              </td>
            </tr>
          </tbody>
        </table>
        <r-empty v-if="!paged.length" :title="d.mode==='failure' ? '暂无失效书源' : '没有匹配的书源'"/>
      </div>
      <div class="pager">
        <button class="btn small" :disabled="!!d.busy || d.page<=1" aria-label="上一页书源" @click="d.page--">上一页</button>
        <button v-for="p in pageList" :key="p" class="btn small" :disabled="!!d.busy" :class="{primary:p===d.page}" :aria-current="p===d.page ? 'page' : null" :aria-label="'第 ' + p + ' 页'" @click="d.page=p">{{ p }}</button>
        <button class="btn small" :disabled="!!d.busy || d.page>=pageCount" aria-label="下一页书源" @click="d.page++">下一页</button>
        <span class="small muted">每页</span>
        <select class="select small" :disabled="!!d.busy" v-model.number="d.pageSize" aria-label="每页条数">
          <option v-for="n in [25,50,100,200,300,400]" :key="n" :value="n">{{ n }}</option>
        </select>
      </div>
      <template #footer>
        <span class="small muted">已选 {{ d.selected.length }} 个</span>
        <span class="spacer"/>
        <button class="btn danger" :disabled="!!d.busy || !d.selected.length" @click="R.deleteBookSourceList()">{{ d.busy === 'bulk' ? '删除中…' : '批量删除 (' + d.selected.length + ')' }}</button>
        <button class="btn" :disabled="!!d.busy" @click="close">关闭</button>
      </template>
    </r-modal>`
  };
  /* ============ 探索书海 ============ */
  R.parseExploreGroups = function (exploreUrl) {
    if (!exploreUrl) return [];
    let data = null;
    if (Array.isArray(exploreUrl)) data = exploreUrl;
    else if (typeof exploreUrl === "string") {
      const raw = exploreUrl.trim();
      if (!raw) return [];
      try { data = JSON.parse(raw); } catch (e) { data = raw; }
    }
    const groups = [];
    if (Array.isArray(data)) {
      let cur = [], percent = 0;
      data.forEach((v) => {
        if (!v) return;
        cur.push({ name: v.title || v.name || v.url || "", url: v.url || "" });
        const w = Number(v.style && v.style.layout_flexBasisPercent);
        percent += isFinite(w) && w > 0 ? w : 0.25;
        if (percent >= 0.999) { if (cur.length) groups.push(cur); cur = []; percent = 0; }
      });
      if (cur.length) groups.push(cur);
      return groups;
    }
    if (typeof data === "string") {
      let cur = [];
      data.replace(/\r\n/g, "\n").split("\n").forEach((line) => {
        const t = line.trim();
        if (!t) { if (cur.length) { groups.push(cur); cur = []; } return; }
        const parts = t.split("::");
        if (parts.length >= 2) cur.push({ name: parts[0].trim(), url: parts.slice(1).join("::").trim() });
        else if (/^https?:\/\//i.test(t)) cur.push({ name: t, url: t });
      });
      if (cur.length) groups.push(cur);
      return groups;
    }
    return [];
  };  const explore = R.dlg.explore = Vue.reactive({
    show: false, keyword: "", group: "", expanded: [], active: null,
    details: {}, loadingDetails: {}, detailErrors: {},
    results: [], loading: false, page: 1, loadingMore: false, error: "",
    requestSeq: 0, adding: {}
  });
  function exploreDetailKey(s) { return s && s.bookSourceUrl || ""; }
  function hasExploreDetail(key) { return Object.prototype.hasOwnProperty.call(explore.details, key); }
  function exploreUrlValue(s) {
    const key = exploreDetailKey(s);
    if (hasExploreDetail(key)) return explore.details[key] || "";
    return typeof s.exploreUrl === "string" ? s.exploreUrl : "";
  }
  function exploreGroupsOf(source) {
    return R.parseExploreGroups(exploreUrlValue(source));
  }
  async function loadExploreDetail(source, force) {
    const key = exploreDetailKey(source);
    if (!key || explore.loadingDetails[key]) return;
    if (!force && (hasExploreDetail(key) || typeof source.exploreUrl === "string")) return;
    explore.loadingDetails[key] = true;
    delete explore.detailErrors[key];
    try {
      const res = await R.http.post("/getBookSource", { bookSourceUrl: key }, {}, { silent: true });
      if (!explore.show) return;
      const full = res && res.data || {};
      explore.details[key] = typeof full.exploreUrl === "string" ? full.exploreUrl : "";
      if (!String(explore.details[key] || "").trim()) explore.detailErrors[key] = "这个书源没有可用的探索入口";
    } catch (e) {
      if (!explore.show) return;
      explore.detailErrors[key] = R.errText(e);
    } finally { delete explore.loadingDetails[key]; }
  }
  R.exploreBookSource = async function (ruleFindUrl, bookSourceUrl, sourceName, page) {
    if (!ruleFindUrl || !bookSourceUrl) return;
    const targetPage = Math.max(1, Number(page) || 1);
    const seq = ++explore.requestSeq;
    explore.page = targetPage;
    explore.error = "";
    if (targetPage === 1) {
      explore.results = [];
      explore.active = { ruleFindUrl, bookSourceUrl, sourceName: sourceName || "" };
      explore.loading = true;
      explore.loadingMore = false;
    } else {
      explore.loadingMore = true;
    }
    try {
      const res = await R.http.post("/exploreBook", { ruleFindUrl, bookSourceUrl, page: targetPage }, {}, { timeout: 60000, silent: true });
      if (seq !== explore.requestSeq) return;
      const data = Array.isArray(res.data) ? res.data : [];
      if (targetPage === 1) explore.results = data;
      else {
        const have = {};
        explore.results.forEach((b) => { have[b.bookUrl] = 1; });
        const add = data.filter((b) => b && !have[b.bookUrl]);
        explore.results = explore.results.concat(add);
        if (!add.length) R.toast("没有更多啦", "info");
      }
    } catch (e) {
      if (seq !== explore.requestSeq) return;
      const msg = R.errText(e);
      if (targetPage === 1) explore.error = msg;
      R.toast("探索失败 " + msg, "error");
    } finally {
      if (seq === explore.requestSeq) {
        explore.loading = false;
        explore.loadingMore = false;
      }
    }
  };
  R.openExplore = function () {
    explore.expanded = [];
    explore.active = null;
    explore.details = {};
    explore.loadingDetails = {};
    explore.detailErrors = {};
    explore.results = [];
    explore.keyword = "";
    explore.group = "";
    explore.error = "";
    explore.loading = false;
    explore.loadingMore = false;
    explore.adding = {};
    explore.requestSeq++;
    explore.show = true;
  };
  C["dlg-explore"] = {
    watch: {
      "d.show"(v) {
        if (!v) {
          explore.requestSeq++;
          explore.loading = false;
          explore.loadingMore = false;
          explore.loadingDetails = {};
        }
      }
    },
    computed: {
      d: () => explore,
      groups() {
        const set = {};
        (store.bookSources || []).forEach((s) => {
          const g = String(s.bookSourceGroup || "").trim();
          if (g) set[g] = 1;
        });
        return Object.keys(set).sort();
      },
      sources() {
        const kw = String(explore.keyword || "").trim().toLowerCase();
        return (store.bookSources || []).filter((s) => {
          if (s.enabled === false) return false;
          if (!s.exploreUrl) return false;
          if (explore.group) {
            const gl = String(s.bookSourceGroup || "").split(/[,，;；]/).map((x) => x.trim());
            if (!gl.includes(explore.group)) return false;
          }
          if (kw && !String(s.bookSourceName || "").toLowerCase().includes(kw) && !String(s.bookSourceUrl || "").toLowerCase().includes(kw)) return false;
          return true;
        });
      }
    },
    methods: {
      groupsOf(s) { return exploreGroupsOf(s); },
      detailLoading(s) { return !!explore.loadingDetails[exploreDetailKey(s)]; },
      detailError(s) { return explore.detailErrors[exploreDetailKey(s)] || ""; },
      retryDetail(s) { loadExploreDetail(s, true); },
      isOpen(s) { return explore.expanded.includes(s.bookSourceUrl); },
      toggle(s) {
        if (this.detailLoading(s)) return;
        const k = s.bookSourceUrl;
        if (explore.expanded.includes(k)) explore.expanded = explore.expanded.filter((x) => x !== k);
        else {
          explore.expanded = explore.expanded.concat([k]);
          const known = hasExploreDetail(k) || (typeof s.exploreUrl === "string" && s.exploreUrl.trim());
          if (!known) loadExploreDetail(s, false);
        }
      },
      go(item, s) {
        if (!item || !item.url) { R.toast("这个探索入口没有链接", "info"); return; }
        R.exploreBookSource(item.url, s.bookSourceUrl, s.bookSourceName, 1);
        R.toTop(true);
      },
      back() {
        explore.requestSeq++;
        explore.active = null; explore.results = []; explore.error = "";
        explore.loading = false; explore.loadingMore = false;
      },
      retry() {
        if (!explore.active) return;
        R.exploreBookSource(explore.active.ruleFindUrl, explore.active.bookSourceUrl, explore.active.sourceName, 1);
      },
      more() {
        if (!explore.active || explore.loading || explore.loadingMore) return;
        R.exploreBookSource(explore.active.ruleFindUrl, explore.active.bookSourceUrl, explore.active.sourceName, explore.page + 1);
      },
      openInfo(b) { R.openBookInfo(b); },
      async addShelf(b) {
        const key = b && b.bookUrl || "";
        if (!key || explore.adding[key]) return;
        const existed = R.findInShelf(key);
        if (existed) return existed;
        explore.adding[key] = true;
        try {
          const res = await R.http.post("/saveBook", Object.assign({}, b, { isInShelf: true }), {}, {});
          const saved = (res && res.data) || b;
          R.saveBookToShelfCache(saved);
          await R.loadBookshelf(false);
          R.toast("已加入书架", "success");
          return saved;
        } catch (e) { R.toast("加入书架失败：" + R.errText(e), "error"); return null; }
        finally { delete explore.adding[key]; }
      },
      async read(b) {
        const local = R.findInShelf(b.bookUrl);
        if (local) { explore.show = false; R.openReader(local); }
        else {
          const saved = await this.addShelf(b);
          if (saved) {
            explore.show = false;
            R.openReader(R.findInShelf(saved.bookUrl) || saved);
          }
        }
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="v => d.show = v" title="探索书源" xwide panel-class="explore-modal">
      <template v-if="!d.active">
        <div class="toolbar wrap">
          <input class="input small grow" v-model="d.keyword" placeholder="搜索有探索入口的书源" aria-label="搜索有探索入口的书源">
          <select class="select small" v-model="d.group" aria-label="按分组筛选">
            <option value="">全部分组</option>
            <option v-for="g in groups" :key="g" :value="g">{{ g }}</option>
          </select>
          <span class="badge">共 {{ sources.length }} 个可用书源</span>
        </div>
        <div class="explore-list">
          <div v-for="s in sources" :key="s.bookSourceUrl" class="explore-source">
            <button type="button" class="explore-head" :disabled="detailLoading(s)" @click="toggle(s)" :aria-expanded="isOpen(s)">
              <r-icon :name="isOpen(s) ? 'down' : 'right'" :size="14"/>
              <span class="grow ellipsis"><b>{{ s.bookSourceName || s.bookSourceUrl }}</b></span>
              <span v-if="detailLoading(s)" class="small muted">读取中…</span>
              <span v-else-if="detailError(s)" class="small danger-text">读取失败</span>
              <span v-else-if="isOpen(s)" class="small muted">{{ groupsOf(s).length }} 组</span>
              <span v-else class="small muted">展开查看</span>
            </button>
            <div v-if="isOpen(s)" class="explore-entries">
              <div v-if="detailLoading(s)" class="small muted">正在读取探索入口…</div>
              <div v-else-if="detailError(s)" class="lic-inline-error" role="alert">
                <span>读取探索入口失败：{{ detailError(s) }}</span>
                <button type="button" class="btn small" @click="retryDetail(s)">重试</button>
              </div>
              <template v-else-if="groupsOf(s).length">
                <template v-for="(grp, gi) in groupsOf(s)" :key="gi">
                  <button v-for="(it, ii) in grp" :key="gi + '_' + ii" type="button" class="tag link-tag" @click="go(it, s)">{{ it.name || it.url }}</button>
                </template>
              </template>
              <div v-else class="small muted">没有解析到探索入口</div>
            </div>
          </div>
          <r-empty v-if="!sources.length" title="没有带探索入口的书源" hint="在书源编辑里填写 exploreUrl 后，就会出现在这里"/>
        </div>
      </template>
      <template v-else>
        <div class="toolbar wrap">
          <button type="button" class="btn small" @click="back">返回书源</button>
          <span class="ellipsis"><b>{{ d.active.sourceName }}</b> <span class="small muted">/ {{ d.active.ruleFindUrl }}</span></span>
          <span class="spacer"/>
          <span class="badge">{{ d.results.length }} 本</span>
        </div>
        <r-loading v-if="d.loading" text="探索中…"/>
        <div v-else-if="d.error" class="lic-inline-error" role="alert">
          <span>探索失败：{{ d.error }}</span>
          <button type="button" class="btn small" @click="retry">重试</button>
        </div>
        <div v-else-if="d.results.length" class="explore-grid">
          <div v-for="(b, i) in d.results" :key="b.bookUrl || i" class="explore-book">
            <div class="explore-cover" @click="openInfo(b)"><r-cover :book="b"/></div>
            <div class="grow">
              <div class="ellipsis"><b>{{ b.name || '未命名' }}</b></div>
              <div class="small muted ellipsis">{{ b.author || '' }}</div>
              <div class="small muted ellipsis">{{ b.latestChapterTitle || b.intro || '' }}</div>
              <div class="row-inline">
                <button type="button" class="btn small" @click="openInfo(b)">详情</button>
                <button type="button" class="btn small primary" @click="read(b)">阅读</button>
                <button v-if="!R.findInShelf(b.bookUrl)" type="button" class="btn small" :disabled="!!d.adding[b.bookUrl]" @click="addShelf(b)">{{ d.adding[b.bookUrl] ? '加入中…' : '加入书架' }}</button>
                <span v-else class="tag">已在书架</span>
              </div>
            </div>
          </div>
        </div>
        <r-empty v-else title="没有探索到书籍" hint="可能是书源规则失效或网络失败"/>
        <div v-if="d.results.length && !d.error" class="center" style="margin-top:12px">
          <button type="button" class="btn" :disabled="d.loadingMore" @click="more">{{ d.loadingMore ? '加载中…' : '加载更多' }}</button>
        </div>
      </template>
    </r-modal>`
  };
  /* ============ 书源订阅（远程） ============ */
  const remote = R.dlg.remoteSub = Vue.reactive({
    show: false, list: [], selected: [], loading: false, loadError: "", busy: "", seq: 0,
    form: { show: false, isEdit: false, item: null, name: "", link: "", saving: false, error: "" }
  });
  const REMOTE_PATH = "remoteBookSourceSub.json";
  const REMOTE_HOME = "__HOME__";
  function isMissingRemoteSubscriptionFile(message) {
    return /(?:路径不存在|文件不存在|no such file|not found)/i.test(String(message || ""));
  }
  function remotePayload(list) {
    return (list || []).map((it) => {
      const row = {};
      Object.keys(it || {}).forEach((key) => {
        if (!key.startsWith("_")) row[key] = it[key];
      });
      return row;
    });
  }
  function pruneRemoteSelection() {
    const links = new Set((remote.list || []).map((it) => it.link));
    remote.selected = remote.selected.map((it) => remote.list.find((row) => row.link === it.link)).filter(Boolean);
    if (!links.size) remote.selected = [];
  }
  async function remoteLoad(silent) {
    const seq = ++remote.seq;
    remote.loading = true;
    remote.loadError = "";
    try {
      const res = await R.http.get("/file/get", { path: REMOTE_PATH, home: REMOTE_HOME }, { silent: true });
      if (seq !== remote.seq) return;
      const raw = res && res.data;
      const text = typeof raw === "string" ? raw : (raw && typeof raw === "object" ? (raw.data !== undefined ? raw.data : JSON.stringify(raw)) : "[]");
      let arr = [];
      try { arr = JSON.parse(text || "[]"); } catch (e) { arr = []; }
      remote.list = Array.isArray(arr)
        ? arr.filter((it) => it && typeof it === "object").map((it) => Object.assign({}, it, { _syncing: false }))
        : [];
      pruneRemoteSelection();
    } catch (e) {
      if (seq !== remote.seq) return;
      const message = R.errText(e);
      if (isMissingRemoteSubscriptionFile(message)) {
        remote.list = [];
        pruneRemoteSelection();
        return;
      }
      remote.loadError = message;
      if (!silent) R.toast("读取书源订阅失败：" + remote.loadError, "error");
    } finally { if (seq === remote.seq) remote.loading = false; }
  }
  async function remoteSave(list, silent) {
    try {
      await R.http.post("/file/save", { path: REMOTE_PATH, content: JSON.stringify(remotePayload(list), null, 4), home: REMOTE_HOME }, {}, { silent: true });
      remote.loadError = "";
      return { ok: true };
    } catch (e) {
      const message = R.errText(e);
      if (!silent) R.toast("保存书源订阅失败：" + message, "error");
      return { ok: false, message };
    }
  }
  R.openRemoteSub = function () { remote.selected = []; remote.loadError = ""; remote.show = true; remoteLoad(false); };
  R.reloadRemoteSub = function () { if (!remote.busy) remoteLoad(false); };
  async function remoteSync(item) {
    if (!item || remote.busy) return;
    const link = String(item.link || "").trim();
    if (!link) { R.toast("订阅链接不能为空", "error"); return; }
    remote.busy = "sync:" + link;
    item._syncing = true;
    try {
      await R.http.post("/saveFromRemoteSource", { url: link }, {}, { timeout: 15000, silent: true });
      const stamp = Date.now();
      const candidate = remote.list.map((it) => it === item ? Object.assign({}, it, { lastSyncTime: stamp, _syncing: false }) : Object.assign({}, it));
      const saved = await remoteSave(candidate, true);
      if (saved.ok) {
        remote.list = candidate;
        pruneRemoteSelection();
        R.toast("同步成功", "success");
      } else {
        R.toast("书源已导入，但订阅时间保存失败：" + saved.message, "error");
      }
      await R.refreshBookSources(true);
    } catch (e) { R.toast("同步失败：" + R.errText(e), "error"); }
    finally { item._syncing = false; remote.busy = ""; }
  }
  C["dlg-remote-sub"] = {
    computed: {
      d: () => remote,
      f: () => remote.form,
      allChecked() { return remote.list.length > 0 && remote.list.every((it) => remote.selected.includes(it)); }
    },
    methods: {
      fmt(t) { return t ? R.fmtTime(t, true) : "从未同步"; },
      toggleAll(e) { if (!remote.busy) remote.selected = e.target.checked ? remote.list.slice() : []; },
      showAdd() { if (remote.busy) return; remote.form = { show: true, isEdit: false, item: null, name: "", link: "", saving: false, error: "" }; },
      showEdit(it) { if (remote.busy || it._syncing) return; remote.form = { show: true, isEdit: true, item: it, name: it.name || "", link: it.link || "", saving: false, error: "" }; },
      closeForm() { if (!remote.form.saving) remote.form.show = false; },
      async saveForm() {
        const f = remote.form;
        if (f.saving || remote.busy) return;
        f.error = "";
        const name = String(f.name || "").trim();
        const link = String(f.link || "").trim();
        if (!name) { R.toast("请输入名称", "info"); return; }
        if (!link) { R.toast("请输入链接", "info"); return; }
        const oldList = remote.list.slice();
        let candidate;
        let nextSelected;
        if (f.isEdit && f.item) {
          const idx = oldList.indexOf(f.item);
          if (idx < 0) { f.error = "订阅已不存在，请刷新后重试"; return; }
          candidate = oldList.map((it, i) => {
            if (i !== idx) return Object.assign({}, it);
            const row = Object.assign({}, it, { name, link });
            delete row._syncing;
            return row;
          });
          nextSelected = remote.selected.map((it) => {
            const selectedIndex = oldList.indexOf(it);
            return selectedIndex >= 0 ? candidate[selectedIndex] : null;
          }).filter(Boolean);
        } else {
          candidate = [{ name, link, lastSyncTime: 0 }].concat(oldList.map((it) => Object.assign({}, it)));
          nextSelected = remote.selected.map((it) => {
            const selectedIndex = oldList.indexOf(it);
            return selectedIndex >= 0 ? candidate[selectedIndex + 1] : null;
          }).filter(Boolean);
        }
        f.saving = true;
        remote.busy = "form";
        try {
          const saved = await remoteSave(candidate, true);
          if (!saved.ok) {
            f.error = saved.message;
            R.toast("保存书源订阅失败：" + saved.message, "error");
            return;
          }
          remote.list = candidate;
          remote.selected = nextSelected;
          f.show = false;
          R.toast("操作成功", "success");
        } finally {
          f.saving = false;
          remote.busy = "";
        }
      },
      sync(it) { remoteSync(it); },
      async deleteSelected() {
        if (remote.busy) return;
        if (!remote.selected.length) { R.toast("请选择需要删除的订阅", "info"); return; }
        const ok = await R.confirm({ title: "删除订阅", message: "确认删除选中的 " + remote.selected.length + " 条订阅吗?", danger: true, confirmText: "删除" });
        if (!ok || remote.busy) return;
        const selected = new Set(remote.selected);
        const candidate = remote.list.filter((it) => !selected.has(it)).map((it) => Object.assign({}, it));
        remote.busy = "delete";
        try {
          const saved = await remoteSave(candidate, true);
          if (!saved.ok) { R.toast("删除订阅失败：" + saved.message, "error"); return; }
          remote.list = candidate;
          remote.selected = [];
          R.toast("操作成功", "success");
        } finally { remote.busy = ""; }
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="v => { if (!d.busy) d.show = v; }" title="书源订阅管理" :closable="!d.busy" xwide panel-class="remote-sub-modal">
      <div class="toolbar wrap">
        <button class="btn small primary" :disabled="!!d.busy" @click="showAdd">新增</button>
        <button class="btn small danger" :disabled="!!d.busy || !d.selected.length" @click="deleteSelected">{{ d.busy === 'delete' ? '删除中…' : '批量删除 (' + d.selected.length + ')' }}</button>
        <span class="spacer"/>
        <button class="btn small" :disabled="!!d.busy || d.loading" @click="R.reloadRemoteSub()">{{ d.loading ? '刷新中…' : '刷新列表' }}</button>
      </div>
      <div v-if="d.loadError" class="lic-inline-error" role="alert" style="margin-bottom:10px">
        <span>{{ d.list.length ? '刷新订阅失败，显示的是上次结果：' : '读取书源订阅失败：' }}{{ d.loadError }}</span>
        <button type="button" class="btn small" :disabled="d.loading || !!d.busy" @click="R.reloadRemoteSub()">重试</button>
      </div>
      <r-loading v-if="d.loading && !d.list.length" text="读取订阅中…"/>
      <div v-else-if="d.list.length" class="list-box">
        <div v-for="(it, i) in d.list" :key="it.link + '_' + i" class="list-row">
          <input type="checkbox" :checked="d.selected.includes(it)" :disabled="!!d.busy" :aria-label="'选择订阅 ' + (it.name || it.link || '')" @change="e => { if (e.target.checked) d.selected.push(it); else d.selected = d.selected.filter(x => x !== it); }">
          <div class="grow">
            <div class="ellipsis"><b>{{ it.name || '未命名' }}</b></div>
            <div class="small muted ellipsis">{{ it.link || '' }}</div>
            <div class="small muted">上次同步：{{ fmt(it.lastSyncTime) }}</div>
          </div>
          <div class="row-inline">
            <button class="btn small" :disabled="!!d.busy || it._syncing" :aria-label="'修改订阅 ' + (it.name || it.link || '')" @click="showEdit(it)">修改</button>
            <button class="btn small primary" :disabled="!!d.busy || it._syncing" :aria-label="'同步订阅 ' + (it.name || it.link || '')" @click="sync(it)">{{ it._syncing ? '同步中…' : '同步' }}</button>
          </div>
        </div>
      </div>
      <r-empty v-else-if="!d.loading" title="还没有书源订阅" hint="新增一个远程 link，点同步即可拉取书源"/>
      <r-modal :show="f.show" @update:show="v => { if (!f.saving) f.show = v; }" :title="f.isEdit ? '修改订阅' : '新增订阅'" :closable="!f.saving" narrow panel-class="remote-sub-form-modal">
        <div class="form-grid">
          <div class="field span2"><label>名称</label><input class="input" :disabled="f.saving" v-model="f.name" placeholder="订阅名称" aria-label="订阅名称"></div>
          <div class="field span2"><label>链接</label><input class="input" :disabled="f.saving" v-model="f.link" placeholder="https://..." aria-label="订阅链接"></div>
        </div>
        <div v-if="f.error" class="lic-inline-error" role="alert" style="margin-top:10px"><span>保存失败：{{ f.error }}</span></div>
        <template #footer>
          <button class="btn" :disabled="f.saving" @click="closeForm">取消</button>
          <button class="btn primary" :disabled="f.saving" @click="saveForm">{{ f.saving ? '保存中…' : '保存' }}</button>
        </template>
      </r-modal>
    </r-modal>`
  };
  /* ============ 浏览器直通登录（WebView） ============ */
  const webv = R.dlg.webviewLogin = Vue.reactive({
    show: false, url: "", name: "", ns: "default", status: "idle", errorMsg: "", currentUrl: "", reused: false, fps: 0, frames: 0
  });
  let wvWs = null;
  let wvFrameW = 0, wvFrameH = 0;
  let wvSaveTimer = null;
  C["dlg-webview-login"] = {
    data() { return { text: "" }; },
    computed: { d: () => webv },
    watch: {
      "d.show"(v) { if (v) this.$nextTick(() => { this.connect(); this.drawFrame = this.drawFrame.bind(this); }); else this.disconnect(); }
    },
    mounted() { this.drawFrame = this.drawFrame.bind(this); window.addEventListener("resize", this.resize); },
    beforeUnmount() { this.disconnect(); window.removeEventListener("resize", this.resize); },
    methods: {
      resize() { this.drawLast && this.drawLast(); },
      connect() {
        this.disconnect();
        webv.status = "connecting"; webv.errorMsg = ""; webv.currentUrl = ""; webv.reused = false; webv.frames = 0; webv.fps = 0;
        const proto = location.protocol === "https:" ? "wss:" : "ws:";
        const params = new URLSearchParams();
        params.set("userNS", webv.ns || "default");
        params.set("url", webv.url || "");
        const ws = new WebSocket(proto + "//" + location.host + "/api/webview/live?" + params.toString());
        wvWs = ws;
        let lastFrameAt = Date.now(), frames = 0;
        this._fpsTimer && clearInterval(this._fpsTimer);
        this._fpsTimer = setInterval(() => { frames++; if (frames > 1) webv.fps = Math.round((frames - 1) * 1000 / (Date.now() - lastFrameAt)); }, 1000);
        ws.onopen = () => { if (wvWs === ws) webv.status = "waiting"; };
        ws.onerror = () => { if (wvWs === ws) { webv.status = "error"; webv.errorMsg = "连接远端浏览器失败"; } };
        ws.onclose = () => { if (wvWs === ws) { webv.status = "closed"; clearInterval(this._fpsTimer); } };
        ws.onmessage = (ev) => {
          if (wvWs !== ws) return;
          let msg;
          try { msg = JSON.parse(ev.data); } catch (e) { return; }
          if (msg.t === "ready") {
            wvFrameW = Number(msg.w) || 0; wvFrameH = Number(msg.h) || 0;
            webv.currentUrl = msg.url || webv.url; webv.reused = !!msg.reused; webv.status = "live";
            if (msg.reused) R.toast("已复用该站点此前保存的登录态", "info");
          } else if (msg.t === "frame") {
            this.lastFrame = msg;
            if (msg.w) wvFrameW = Number(msg.w) || wvFrameW;
            if (msg.h) wvFrameH = Number(msg.h) || wvFrameH;
            webv.frames++;
            webv.status = "live";
            this.drawFrame();
          } else if (msg.t === "saved") {
            clearTimeout(wvSaveTimer);
            if (msg.ok) R.toast("登录态已保存（" + ((msg.cookies && msg.cookies.length) || 0) + " 条 cookie）", "success");
            else R.toast("保存登录态失败", "error");
          } else if (msg.t === "err") {
            webv.errorMsg = msg.msg || "远端浏览器出错"; webv.status = "error";
          } else if (msg.t === "timeout") {
            clearTimeout(wvSaveTimer);
            webv.errorMsg = msg.msg || "连接超时"; webv.status = "error";
          }
        };
      },
      disconnect() {
        this._fpsTimer && clearInterval(this._fpsTimer);
        clearTimeout(wvSaveTimer);
        if (wvWs) { try { wvWs.onclose = null; wvWs.close(); } catch (e) {} wvWs = null; }
        webv.status = "idle";
      },
      drawFrame() {
        const msg = this.lastFrame;
        const canvas = this.$refs.canvas;
        if (!msg || !canvas || !canvas.getContext) return;
        const img = new Image();
        img.onload = () => {
          const wrap = canvas.parentElement;
          const maxW = wrap ? wrap.clientWidth : 800;
          const w = Number(msg.w) || img.width, h = Number(msg.h) || img.height;
          if (!w || !h) return;
          const scale = Math.min(1, maxW / w);
          canvas.width = Math.max(1, Math.round(w * scale));
          canvas.height = Math.max(1, Math.round(h * scale));
          const ctx = canvas.getContext("2d");
          ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
        };
        img.src = "data:image/jpeg;base64," + msg.d;
      },
      send(obj) { if (wvWs && wvWs.readyState === 1) wvWs.send(JSON.stringify(obj)); },
      pt(e) {
        const r = this.$refs.canvas.getBoundingClientRect();
        const x = Math.max(0, Math.min(1, (e.clientX - r.left) / Math.max(1, r.width)));
        const y = Math.max(0, Math.min(1, (e.clientY - r.top) / Math.max(1, r.height)));
        return { x: Math.round(x * wvFrameW), y: Math.round(y * wvFrameH) };
      },
      onDown(e) { const p = this.pt(e); this.send({ t: "move", x: p.x, y: p.y }); this.send({ t: "down", button: e.button === 2 ? "right" : "left" }); },
      onUp(e) { const p = this.pt(e); this.send({ t: "move", x: p.x, y: p.y }); this.send({ t: "up", button: e.button === 2 ? "right" : "left" }); },
      onMove(e) { const p = this.pt(e); this.send({ t: "move", x: p.x, y: p.y }); },
      onClick(e) { e.preventDefault(); const p = this.pt(e); this.send({ t: "click", x: p.x, y: p.y }); },
      onWheel(e) { e.preventDefault(); this.send({ t: "wheel", dy: e.deltaY }); },
      onKey(e) {
        const allowed = ["Enter", "Tab", "Backspace", "Delete", "Escape", "ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight", "F5"];
        if (allowed.includes(e.key)) { e.preventDefault(); this.send({ t: "key", k: e.key }); }
      },
      sendText() {
        if (!this.text) return;
        this.send({ t: "text", s: this.text });
        this.text = "";
      },
      reload() { this.send({ t: "key", k: "F5" }); },
      goBack() { this.send({ t: "back" }); },
      save() {
        if (!wvWs || wvWs.readyState !== 1) { R.toast("尚未连接远端浏览器", "error"); return; }
        this.send({ t: "save" });
        clearTimeout(wvSaveTimer);
        wvSaveTimer = setTimeout(() => R.toast("保存超时，请重试", "error"), 15000);
      },
      close() { webv.show = false; }
    },
    template: `
    <r-modal :show="d.show" @update:show="v => d.show = v" :title="'登录「' + (d.name || d.url) + '」'" xwide panel-class="webview-login-modal">
      <div class="wv-top small muted">
        在下面的浏览器里操作，完成后点「保存登录」
        <span class="spacer"/>
        <span class="ellipsis" v-if="d.currentUrl">{{ d.currentUrl }}</span>
        <span class="badge">{{ d.fps }} fps / {{ d.frames }} 帧</span>
      </div>
      <div class="wv-canvas-wrap" tabindex="0" @keydown="onKey">
        <canvas ref="canvas" class="wv-canvas" @mousedown="onDown" @mouseup="onUp" @mousemove="onMove" @click="onClick" @wheel="onWheel" @contextmenu.prevent/>
        <div v-if="d.status !== 'live'" class="wv-mask">
          <span v-if="d.status === 'error'" class="danger-text">{{ d.errorMsg || '连接失败' }}</span>
          <span v-else>正在连接远端浏览器…</span>
        </div>
      </div>
      <div class="wv-zh row-inline">
        <span class="small muted">画布上可直接点击与输入英文；中文请用左边这个框</span>
        <input class="input small grow" v-model="text" placeholder="输入中文后回车发送" aria-label="发送中文文本到远端浏览器" @keyup.enter="sendText">
        <button class="btn small" @click="sendText">发送</button>
      </div>
      <template #footer>
        <button class="btn small" @click="reload">刷新页面</button>
        <button class="btn small" @click="goBack">后退</button>
        <span class="spacer"/>
        <button class="btn" @click="close">关闭</button>
        <button class="btn primary" @click="save">保存登录</button>
      </template>
    </r-modal>`
  };

  /* ============ RSS 源管理 ============ */
  const rssMgr = R.dlg.rssManage = Vue.reactive({ show: false, keyword: "", selected: [], busy: "" });
  R.openRssManage = function () { rssMgr.keyword = ""; rssMgr.selected = []; rssMgr.show = true; };
  function pruneRssSelection() {
    const current = store.rssSources || [];
    rssMgr.selected = rssMgr.selected.map(s => current.find(item => item.sourceUrl === s.sourceUrl)).filter(Boolean);
  }
  R.editRssSource = function (source) {
    const obj = source ? R.clone(source) : { sourceName: "", sourceUrl: "", enable: true, singleUrl: false, sortUrl: "" };
    R.openEditor("编辑 RSS 源", JSON.stringify(obj, null, 4), async (content, close) => {
      let data;
      try { data = JSON.parse(content); }
      catch (e) { R.toast("RSS源必须是JSON格式", "error"); return; }
      if (!String(data.sourceName || "").trim()) { R.toast("RSS源名称不能为空", "error"); return; }
      if (!String(data.sourceUrl || "").trim()) { R.toast("RSS源链接不能为空", "error"); return; }
      try {
        await R.http.post("/saveRssSource", data, {}, { silent: true });
        close();
        R.toast("保存RSS源成功", "success");
        await R.refreshRssSources(true);
      } catch (e) { R.toast("保存RSS源失败：" + R.errText(e), "error"); }
    });
  };
  C["dlg-rss-manage"] = {
    computed: {
      d: () => rssMgr,
      list() {
        const kw = String(rssMgr.keyword || "").trim().toLowerCase();
        return (store.rssSources || []).filter((s) => !kw || String(s.sourceName || "").toLowerCase().includes(kw) || String(s.sourceUrl || "").toLowerCase().includes(kw));
      },
      allChecked() { return this.list.length > 0 && this.list.every((s) => rssMgr.selected.includes(s)); }
    },
    methods: {
      async remove(s) {
        if (rssMgr.busy) return;
        const ok = await R.confirm({ title: "删除 RSS 源", message: "确认删除「" + (s.sourceName || s.sourceUrl) + "」吗?", danger: true, confirmText: "删除" });
        if (!ok) return;
        rssMgr.busy = "row:" + s.sourceUrl;
        try {
          await R.http.post("/deleteRssSource", s, {}, { silent: true });
          rssMgr.selected = rssMgr.selected.filter(item => item.sourceUrl !== s.sourceUrl);
          R.toast("删除成功", "success");
          await R.refreshRssSources(true);
          pruneRssSelection();
        } catch (e) { R.toast("删除失败：" + R.errText(e), "error"); }
        finally { rssMgr.busy = ""; }
      },
      async removeSelected() {
        if (rssMgr.busy) return;
        if (!rssMgr.selected.length) { R.toast("请选择需要删除的 RSS 源", "info"); return; }
        const ok = await R.confirm({ title: "删除 RSS 源", message: "确认删除选中的 " + rssMgr.selected.length + " 个 RSS 源吗?", danger: true, confirmText: "删除" });
        if (!ok) return;
        rssMgr.busy = "bulk";
        try {
          let failed = 0;
          for (const s of rssMgr.selected.slice()) {
            try {
              await R.http.post("/deleteRssSource", s, {}, { silent: true });
              rssMgr.selected = rssMgr.selected.filter(item => item.sourceUrl !== s.sourceUrl);
            } catch (e) {
              failed += 1;
              R.toast("删除「" + (s.sourceName || s.sourceUrl) + "」失败：" + R.errText(e), "error");
            }
          }
          if (!failed) R.toast("删除成功", "success");
          await R.refreshRssSources(true);
          pruneRssSelection();
        } finally { rssMgr.busy = ""; }
      },
      toggleAll(e) { rssMgr.selected = e.target.checked ? this.list.slice() : []; },
      openArticles(s) { R.openRssArticles(s); }
    },
    template: `
    <r-modal :show="d.show" @update:show="v => d.show = v" title="RSS 源管理" xwide panel-class="rss-manage-modal">
      <div class="toolbar wrap mg-toolbar">
        <button class="btn small primary" :disabled="!!d.busy" @click="R.editRssSource(null)">新增</button>
        <button class="btn small" :disabled="!!d.busy" @click="R.pickSourceFile(true)">导入</button>
        <button class="btn small danger" :disabled="!!d.busy || !d.selected.length" @click="removeSelected">{{ d.busy === 'bulk' ? '删除中…' : '批量删除 (' + d.selected.length + ')' }}</button>
        <input class="input small grow" v-model="d.keyword" placeholder="搜索 RSS 源" aria-label="搜索 RSS 源" :disabled="!!d.busy">
        <span class="badge">共 {{ list.length }} 个</span>
      </div>
      <div v-if="list.length" class="list-box tall mg-list">
        <div v-for="(s, i) in list" :key="s.sourceUrl + i" class="list-row">
          <input type="checkbox" :checked="d.selected.includes(s)" :disabled="!!d.busy" :aria-label="'选择 RSS 源 ' + (s.sourceName || s.sourceUrl || '')" @change="e => { if (e.target.checked) d.selected.push(s); else d.selected = d.selected.filter(x => x !== s); }">
          <div class="grow">
            <div class="ellipsis"><b>{{ s.sourceName || '未命名' }}</b><span v-if="s.enable === false" class="tag">已停用</span></div>
            <div class="small muted ellipsis">{{ s.sourceUrl || '' }}</div>
          </div>
          <div class="row-inline">
            <button class="btn small" :disabled="!!d.busy" :aria-label="'编辑 RSS 源 ' + (s.sourceName || s.sourceUrl || '')" @click="R.editRssSource(s)">编辑</button>
            <button class="btn small primary" :disabled="!!d.busy" :aria-label="'查看文章 ' + (s.sourceName || s.sourceUrl || '')" @click="openArticles(s)">文章</button>
            <button class="btn small danger" :disabled="!!d.busy" :aria-label="'删除 RSS 源 ' + (s.sourceName || s.sourceUrl || '')" @click="remove(s)">{{ d.busy === 'row:' + s.sourceUrl ? '删除中…' : '删除' }}</button>
          </div>
        </div>
      </div>
      <r-empty v-else title="还没有 RSS 源" hint="点新增，或导入 JSON 文件"/>
    </r-modal>`
  };

  /* ============ RSS 文章列表 / 文章详情 ============ */
  const rssArt = R.dlg.rssArticles = Vue.reactive({
    show: false, source: null, sourceUrl: "", sortUrls: [], sortName: "", sortUrl: "",
    list: [], page: 1, hasMore: true, loading: false, requestSeq: 0
  });
  function parseRssSorts(source) {
    const out = [];
    if (!source || source.singleUrl || !source.sortUrl) return out;
    String(source.sortUrl || "").replace(/\r\n/g, "\n").split("\n").forEach((line) => {
      const t = line.trim();
      if (!t) return;
      const parts = t.split("::");
      if (parts.length >= 2) out.push({ name: parts[0].trim(), url: parts[1].trim() });
    });
    return out;
  }
  R.openRssArticles = function (source) {
    if (!source) return;
    rssArt.source = source;
    rssArt.sourceUrl = source.sourceUrl || "";
    rssArt.sortUrls = parseRssSorts(source);
    if (rssArt.sortUrls.length) { rssArt.sortName = rssArt.sortUrls[0].name; rssArt.sortUrl = rssArt.sortUrls[0].url; }
    else { rssArt.sortName = ""; rssArt.sortUrl = ""; }
    rssArt.list = []; rssArt.page = 1; rssArt.hasMore = true;
    rssArt.show = true;
    loadRssArticles(1);
  };
  async function loadRssArticles(page) {
    if (!rssArt.source) return;
    page = page || 1;
    const seq = ++rssArt.requestSeq;
    rssArt.loading = true;
    try {
      const res = await R.http.post("/getRssArticles", {
        sourceUrl: rssArt.sourceUrl, sortName: rssArt.sortName, sortUrl: rssArt.sortUrl, page
      }, {}, { timeout: 60000 });
      if (seq !== rssArt.requestSeq) return;
      const data = res && res.data;
      const articles = Array.isArray(data) ? data : (data && Array.isArray(data.first) ? data.first : []);
      if (!articles.length) {
        R.toast(page === 1 ? "没有数据" : "没有更多文章", "info");
        rssArt.hasMore = false;
      } else {
        rssArt.list = page > 1 ? rssArt.list.concat(articles) : articles;
        rssArt.page = page;
        rssArt.hasMore = true;
      }
    } catch (e) {
      if (seq !== rssArt.requestSeq) return;
      R.toast("加载RSS文章列表失败 " + R.errText(e), "error");
    } finally {
      if (seq === rssArt.requestSeq) rssArt.loading = false;
    }
  }
  R.getRssArticles = loadRssArticles;
  const rssArticle = R.dlg.rssArticle = Vue.reactive({ show: false, article: null, loading: false, error: "", requestSeq: 0 });
  R.openRssArticleDialog = function (article) {
    const seq = ++rssArticle.requestSeq;
    rssArticle.article = Object.assign({}, article || {});
    rssArticle.loading = false;
    rssArticle.error = "";
    rssArticle.show = true;
    return seq;
  };
  R.getRssArticleContent = async function (article) {
    const source = article || {};
    const hasFeed = source.content && String(source.content).trim();
    const seq = R.openRssArticleDialog(Object.assign({}, source));
    if (hasFeed) return;
    rssArticle.loading = true;
    try {
      const res = await R.http.post("/getRssContent", { sourceUrl: rssArt.sourceUrl || source.origin || "", link: source.link || "", origin: source.origin || "" }, {}, { silent: true, timeout: 60000 });
      if (seq !== rssArticle.requestSeq || !rssArticle.show) return;
      const fetched = res && res.data;
      const text = typeof fetched === "string" ? fetched : (fetched && fetched.content) || "";
      if (String(text).trim()) rssArticle.article = Object.assign({}, source, { content: text });
      else rssArticle.error = "没有获取到文章正文";
    } catch (e) {
      if (seq !== rssArticle.requestSeq || !rssArticle.show) return;
      rssArticle.error = R.errText(e);
    } finally {
      if (seq === rssArticle.requestSeq) rssArticle.loading = false;
    }
  };
  R.retryRssArticleContent = function () {
    if (rssArticle.article) return R.getRssArticleContent(Object.assign({}, rssArticle.article));
  };
  function isUnsafeRssUrl(value) {
    const cleaned = String(value || "").replace(/[\u0000-\u0020]+/g, "").toLowerCase();
    return cleaned.startsWith("javascript:") ||
      cleaned.startsWith("vbscript:") ||
      cleaned.startsWith("data:text/html") ||
      cleaned.startsWith("data:application/xhtml+xml");
  }
  function sanitizeHtml(html) {
    if (!html) return "";
    try {
      const doc = new DOMParser().parseFromString(String(html), "text/html");
      doc.querySelectorAll("script,style,iframe,object,embed,form,link,meta,base,noscript,foreignobject").forEach((n) => n.remove());
      doc.querySelectorAll("*").forEach((el) => {
        Array.from(el.attributes).forEach((a) => {
          const n = a.name.toLowerCase();
          if (n.startsWith("on") || n === "srcdoc") el.removeAttribute(a.name);
          else if ((n === "href" || n === "xlink:href" || n === "src" || n === "action" || n === "formaction") && isUnsafeRssUrl(a.value)) {
            el.removeAttribute(a.name);
          }
        });
      });
      return doc.body.innerHTML;
    } catch (e) { return R.esc(html).replace(/\n/g, "<br>"); }
  }
  C["dlg-rss-article-list"] = {
    computed: {
      d: () => rssArt,
      images() { return (rssArt.list || []).filter((v) => v && v.image).map((v) => R.imageUrl(v.image)); }
    },
    methods: {
      chooseTab(t) {
        rssArt.sortName = t.name; rssArt.sortUrl = t.url;
        rssArt.page = 1; rssArt.hasMore = true; rssArt.list = [];
        loadRssArticles(1);
      },
      pub(t) { return t ? R.fmtTime(t, true) : ""; },
      open(article) { R.getRssArticleContent(article); },
      more() { if (!rssArt.loading && rssArt.hasMore) loadRssArticles(rssArt.page + 1); },
      viewImage(url) { const list = this.images; const i = Math.max(0, list.indexOf(url)); R.openImages(list, i); }
    },
    template: `
    <r-modal :show="d.show" @update:show="v => d.show = v" :title="'RSS 文章 · ' + ((d.source && d.source.sourceName) || '')" xwide panel-class="rss-art-list-modal">
      <div v-if="d.sortUrls.length" class="group-tabs" role="tablist" aria-label="RSS 分类">
        <button v-for="(t, i) in d.sortUrls" :key="i" type="button" role="tab" class="group-tab" :class="{active: d.sortUrl === t.url}" :aria-selected="d.sortUrl === t.url ? 'true' : 'false'" @click="chooseTab(t)">{{ t.name }}</button>
      </div>
      <div v-if="images.length" class="rss-images">
        <button type="button" class="rss-image-btn" v-for="(u, i) in images" :key="i" :aria-label="'查看 RSS 图片 ' + (i + 1)" @click="viewImage(u)">
          <img :src="u" loading="lazy" :alt="'RSS 图片 ' + (i + 1)">
        </button>
      </div>
      <div class="rss-article-list">
        <button v-for="(a, i) in d.list" :key="a.link || i" type="button" class="rss-article-row" @click="open(a)">
          <span class="grow ellipsis">{{ a.title || '（无标题）' }}</span>
          <span class="small muted">{{ pub(a.pubDate) }}</span>
        </button>
      </div>
      <r-loading v-if="d.loading" text="加载文章中…"/>
      <r-empty v-else-if="!d.list.length" title="没有文章"/>
      <div v-if="d.list.length" class="center" style="margin-top:10px">
        <button class="btn" :disabled="!d.hasMore || d.loading" @click="more">{{ !d.hasMore ? '没有更多啦' : (d.loading ? '加载中…' : '加载更多') }}</button>
      </div>
    </r-modal>`
  };
  C["dlg-rss-article"] = {
    computed: {
      d: () => rssArticle,
      html() {
        const safe = sanitizeHtml(this.d.article && this.d.article.content);
        try {
          const doc = new DOMParser().parseFromString(safe, "text/html");
          Array.from(doc.body.querySelectorAll("img")).forEach(function (img, i) {
            img.setAttribute("tabindex", "0");
            img.setAttribute("role", "button");
            img.setAttribute("aria-label", "查看正文图片 " + (i + 1));
          });
          return doc.body.innerHTML;
        } catch (e) { return safe; }
      }
    },
    methods: {
      pub(t) { return t ? R.fmtTime(t, true) : ""; },
      onClick(e) {
        const a = e.target && e.target.closest ? e.target.closest("a") : null;
        if (a && a.href) {
          e.preventDefault();
          window.open(a.href, "_blank", "noopener");
        }
        const img = e.target && e.target.tagName === "IMG" ? e.target : null;
        if (img && img.src) R.openImages([img.src], 0);
      },
      onKey(e) {
        if (!e.target || e.target.tagName !== "IMG" || (e.key !== "Enter" && e.key !== " ")) return;
        e.preventDefault();
        if (e.target.src) R.openImages([e.target.src], 0);
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="v => d.show = v" :title="(d.article && d.article.title) || '文章'" xwide panel-class="rss-article-modal">
      <div v-if="d.loading && !(d.article && d.article.content)" class="rss-article-state" aria-live="polite">
        <r-loading text="加载文章正文…" />
      </div>
      <div v-else-if="d.error && !(d.article && d.article.content)" class="rss-article-state bad" role="alert">
        <div class="rss-article-state-title">文章正文加载失败</div>
        <div class="small muted">{{ d.error }}</div>
        <button class="btn primary small" type="button" @click="R.retryRssArticleContent()">重试</button>
      </div>
      <div v-else-if="d.article" class="rss-article-body">
        <div class="small muted">{{ d.article.pubDate ? pub(d.article.pubDate) : '' }} <a v-if="d.article.link" class="link" :href="d.article.link" target="_blank" rel="noopener">查看原文</a></div>
        <div class="rss-content" v-html="html" @click="onClick" @keydown="onKey"/>
      </div>
    </r-modal>`
  };

  /* ============ 替换规则 ============ */
  const ruleDlg = R.dlg.replaceRule = Vue.reactive({
    show: false, selected: [], busy: "",
    form: { show: false, isAdd: true, rule: null, data: {}, saving: false }
  });
  R.openReplaceRules = function () { ruleDlg.selected = []; ruleDlg.show = true; };
  function replaceRuleKey(r) { return String((r && r.name) || ""); }
  function syncReplaceRuleCache() {
    const snapshot = R.clone(store.filterRules || []);
    R.setCache("filterRules", snapshot);
    if (R.writeListCache) R.writeListCache("replaceRule", snapshot);
  }
  function pruneRuleSelection() {
    const byName = new Map((store.filterRules || []).map(r => [replaceRuleKey(r), r]));
    ruleDlg.selected = ruleDlg.selected.map(r => byName.get(replaceRuleKey(r))).filter(Boolean);
  }
  C["dlg-replace-rule-form"] = {
    computed: {
      f: () => ruleDlg.form,
      data() { return ruleDlg.form.data; }
    },
    methods: {
      close() { ruleDlg.form.show = false; },
      async save() {
        const f = ruleDlg.form, d = f.data;
        if (f.saving) return;
        const name = String(d.name || "").trim();
        if (!name) { R.toast("请输入规则名称", "info"); return; }
        if ((store.filterRules || []).some((r) => r.name === name && (!f.rule || r.name !== f.rule.name))) {
          R.toast("规则名不能重复", "error");
          return;
        }
        if (!d.isRegex && !String(d.pattern || "")) { R.toast("请输入替换内容（pattern）", "info"); return; }
        if (d.isRegex) {
          try { new RegExp(d.pattern); }
          catch (e) { R.toast("正则表达式无效：" + e.message, "error"); return; }
        }
        const payload = Object.assign({}, f.isAdd ? {} : f.rule, {
          name, group: d.group || "", pattern: d.pattern || "", replacement: d.replacement || "",
          scope: d.scope || "", isRegex: !!d.isRegex, isEnabled: !!d.isEnabled
        });
        delete payload.id;
        f.saving = true;
        try {
          await R.http.post("/saveReplaceRule", payload, {}, { silent: true });
          const list = (store.filterRules || []).slice();
          const oldName = f.rule ? replaceRuleKey(f.rule) : "";
          const sameNameIndex = f.isAdd ? -1 : list.findIndex(r => replaceRuleKey(r) === oldName);
          if (sameNameIndex >= 0 && name === oldName) list[sameNameIndex] = payload;
          else list.push(payload);
          store.filterRules = list;
          syncReplaceRuleCache();
          pruneRuleSelection();
          f.show = false;
          R.toast((f.isAdd ? "新增" : "编辑") + "替换规则成功", "success");
        } catch (e) { R.toast("保存替换规则失败：" + R.errText(e), "error"); }
        finally { f.saving = false; }
      }
    },
    template: `
    <r-modal :show="f.show" @update:show="v => f.show = v" :title="f.isAdd ? '新增替换规则' : '编辑替换规则'" wide panel-class="rule-form-modal">
      <div class="form-grid">
        <div class="field"><label>规则名称</label><input class="input" v-model="data.name" placeholder="例如：去除广告" aria-label="替换规则名称"></div>
        <div class="field"><label>分组</label><input class="input" v-model="data.group" placeholder="可留空" aria-label="替换规则分组"></div>
        <div class="field span2"><label>生效范围 scope（* 表示全部；格式：书名;书链接）</label><input class="input" v-model="data.scope" placeholder="* 或 书名;书籍链接" aria-label="替换规则生效范围"></div>
        <div class="field span2"><label>匹配内容 pattern（普通文本或正则）</label><textarea class="input textarea" rows="3" v-model="data.pattern" aria-label="替换规则匹配内容"></textarea></div>
        <div class="field span2"><label>替换为 replacement（支持 @js: 脚本前缀）</label><textarea class="input textarea" rows="2" v-model="data.replacement" aria-label="替换规则替换为"></textarea></div>
        <div class="field"><label class="check-line"><input type="checkbox" v-model="data.isRegex"> 使用正则表达式</label></div>
        <div class="field"><label class="check-line"><input type="checkbox" v-model="data.isEnabled"> 启用</label></div>
      </div>
      <template #footer>
        <button class="btn" :disabled="f.saving" @click="close">取消</button>
        <button class="btn primary" :disabled="f.saving" @click="save">{{ f.saving ? '保存中…' : '保存' }}</button>
      </template>
    </r-modal>`
  };
  function openRuleForm(rule, isAdd) {
    const r = Object.assign({}, R.DEFAULT_REPLACE_RULE || {}, rule || {});
    ruleDlg.form = { show: true, isAdd, rule: isAdd ? null : rule, data: R.clone(r), saving: false };
  }
  C["dlg-replace-rule"] = {
    computed: {
      d: () => ruleDlg,
      list() { return store.filterRules || []; },
      allChecked() { return this.list.length > 0 && this.list.every((r) => ruleDlg.selected.includes(r)); }
    },
    methods: {
      openAdd() { openRuleForm(null, true); },
      openEdit(r) { openRuleForm(r, false); },
      async toggleEnabled(r, e) {
        if (ruleDlg.busy) return;
        const previous = r.isEnabled !== false;
        const enabled = !!e.target.checked;
        ruleDlg.busy = "toggle:" + replaceRuleKey(r);
        r.isEnabled = enabled;
        try {
          await R.http.post("/saveReplaceRule", Object.assign({}, r, { isEnabled: enabled }), {}, { silent: true });
          syncReplaceRuleCache();
          R.toast("修改成功", "success");
        } catch (err) {
          r.isEnabled = previous;
          if (e && e.target) e.target.checked = previous;
          R.toast("修改失败：" + R.errText(err), "error");
        } finally { ruleDlg.busy = ""; }
      },
      async remove(r) {
        if (ruleDlg.busy) return;
        const ok = await R.confirm({ title: "删除替换规则", message: "确认删除规则「" + (r.name || r.pattern) + "」吗?", danger: true, confirmText: "删除" });
        if (!ok) return;
        ruleDlg.busy = "row:" + replaceRuleKey(r);
        try {
          await R.http.post("/deleteReplaceRules", [r], {}, { silent: true });
          store.filterRules = (store.filterRules || []).filter(x => replaceRuleKey(x) !== replaceRuleKey(r));
          ruleDlg.selected = ruleDlg.selected.filter(x => replaceRuleKey(x) !== replaceRuleKey(r));
          syncReplaceRuleCache();
          R.toast("删除替换规则成功", "success");
        } catch (e) { R.toast("删除替换规则失败：" + R.errText(e), "error"); }
        finally { ruleDlg.busy = ""; }
      },
      async removeSelected() {
        if (ruleDlg.busy) return;
        if (!ruleDlg.selected.length) { R.toast("请选择需要删除的规则", "info"); return; }
        const ok = await R.confirm({ title: "删除替换规则", message: "确认删除选中的 " + ruleDlg.selected.length + " 条规则吗?", danger: true, confirmText: "删除" });
        if (!ok) return;
        const names = new Set(ruleDlg.selected.map(replaceRuleKey));
        ruleDlg.busy = "bulk";
        try {
          await R.http.post("/deleteReplaceRules", ruleDlg.selected.slice(), {}, { silent: true });
          store.filterRules = (store.filterRules || []).filter(r => !names.has(replaceRuleKey(r)));
          ruleDlg.selected = [];
          syncReplaceRuleCache();
          R.toast("删除替换规则成功", "success");
        } catch (e) { R.toast("删除替换规则失败：" + R.errText(e), "error"); }
        finally { ruleDlg.busy = ""; }
      },
      async importRules() {
        if (ruleDlg.busy) return;
        const file = await R.pickFile(".json,application/json");
        if (!file) return;
        let list;
        try { list = JSON.parse(await readText(file)); }
        catch (e) { R.toast("规则文件不是合法 JSON", "error"); return; }
        if (!Array.isArray(list)) { R.toast("规则文件格式不对：里面应该是一个数组", "error"); return; }
        ruleDlg.busy = "import";
        try {
          await R.http.post("/saveReplaceRules", list, {}, { timeout: 120000, silent: true });
          const merged = (store.filterRules || []).slice();
          for (const item of list) {
            const idx = merged.findIndex(r => replaceRuleKey(r) === replaceRuleKey(item));
            if (idx >= 0) merged[idx] = item;
            else merged.push(item);
          }
          store.filterRules = merged;
          syncReplaceRuleCache();
          pruneRuleSelection();
          R.toast("导入替换规则成功", "success");
        } catch (e) { R.toast("导入替换规则失败：" + R.errText(e), "error"); }
        finally { ruleDlg.busy = ""; }
      },
      toggleAll(e) { ruleDlg.selected = e.target.checked ? this.list.slice() : []; },
      scopeText(r) { return r.scope || "*"; }
    },
    template: `
    <r-modal :show="d.show" @update:show="v => d.show = v" title="替换规则" xwide panel-class="replace-rule-modal">
      <div class="toolbar wrap mg-toolbar">
        <button class="btn small primary" :disabled="!!d.busy" @click="openAdd">新增</button>
        <button class="btn small" :disabled="!!d.busy" @click="importRules">{{ d.busy === 'import' ? '导入中…' : '导入' }}</button>
        <button class="btn small danger" :disabled="!!d.busy || !d.selected.length" @click="removeSelected">{{ d.busy === 'bulk' ? '删除中…' : '批量删除 (' + d.selected.length + ')' }}</button>
        <span class="spacer"/>
        <span class="badge">共 {{ list.length }} 条</span>
      </div>
      <div v-if="list.length" class="list-box tall mg-list">
        <div v-for="(r, i) in list" :key="r.id || i" class="list-row rule-row">
          <input type="checkbox" :checked="d.selected.includes(r)" :disabled="!!d.busy" :aria-label="'选择规则 ' + (r.name || r.pattern || '')" @change="e => { if (e.target.checked) d.selected.push(r); else d.selected = d.selected.filter(x => x !== r); }">
          <label class="check-line rule-enable-toggle" title="启用/停用"><input type="checkbox" :checked="r.isEnabled !== false" :disabled="!!d.busy" :aria-label="'启用或停用规则 ' + (r.name || '')" @change="toggleEnabled(r, $event)"><span>启用</span></label>
          <div class="grow">
            <div class="ellipsis"><b>{{ r.name || '（未命名）' }}</b> <span v-if="r.group" class="tag">{{ r.group }}</span> <span v-if="r.isRegex" class="tag">正则</span></div>
            <div class="small muted ellipsis mono">{{ r.pattern }}</div>
            <div class="small muted ellipsis">范围：{{ scopeText(r) }} → {{ r.replacement || '（清空）' }}</div>
          </div>
          <div class="row-inline">
            <button class="btn small" :disabled="!!d.busy" :aria-label="'编辑规则 ' + (r.name || r.pattern || '')" @click="openEdit(r)">编辑</button>
            <button class="btn small danger" :disabled="!!d.busy" :aria-label="'删除规则 ' + (r.name || r.pattern || '')" @click="remove(r)">{{ d.busy === 'row:' + r.name ? '删除中…' : '删除' }}</button>
          </div>
        </div>
      </div>
      <r-empty v-else title="还没有替换规则"/>
    </r-modal>`
  };

  /* ============ 书签管理 ============ */
  const bmDlg = R.dlg.bookmarkManage = Vue.reactive({
    show: false, keyword: "", selected: [], busy: "",
    form: { show: false, isAdd: true, old: null, data: {}, saving: false }
  });
  R.openBookmarks = function () { bmDlg.keyword = ""; bmDlg.selected = []; bmDlg.show = true; };
  function bookmarkKey(b) { return String((b && b.time) || ""); }
  function syncBookmarkCache() {
    if (R.writeListCache) R.writeListCache("bookmark", R.clone(store.bookmarks || []));
  }
  function pruneBookmarkSelection() {
    const byTime = new Map((store.bookmarks || []).map(b => [bookmarkKey(b), b]));
    bmDlg.selected = bmDlg.selected.map(b => byTime.get(bookmarkKey(b))).filter(Boolean);
  }
  R.openBookmarkForm = function (bookmark, isAdd) {
    const d = Object.assign({}, R.DEFAULT_BOOKMARK || {}, bookmark || {});
    if (!isAdd && !d.chapterIndex) d.chapterIndex = 0;
    if (!isAdd && !d.chapterPos) d.chapterPos = 0;
    bmDlg.form = { show: true, isAdd: isAdd !== false, old: isAdd === false ? bookmark : null, data: R.clone(d), saving: false };
  };
  C["dlg-bookmark-form"] = {
    computed: { f: () => bmDlg.form, data() { return bmDlg.form.data; } },
    methods: {
      close() { bmDlg.form.show = false; },
      async save() {
        const f = bmDlg.form, d = f.data;
        if (f.saving) return;
        if (!String(d.bookText || "").trim()) { R.toast("书籍内容不能为空", "error"); return; }
        const time = f.isAdd ? (Number(d.time) || Date.now()) : (Number(f.old && f.old.time) || Number(d.time) || Date.now());
        const payload = Object.assign({}, f.isAdd ? {} : f.old, {
          time,
          bookName: d.bookName || "", bookAuthor: d.bookAuthor || "", chapterIndex: Number(d.chapterIndex) || 0,
          chapterPos: Number(d.chapterPos) || 0, chapterName: d.chapterName || "", bookText: d.bookText || "", content: d.content || ""
        });
        delete payload.id;
        f.saving = true;
        try {
          await R.http.post("/saveBookmark", payload, {}, { silent: true });
          const list = (store.bookmarks || []).slice();
          const idx = list.findIndex(b => bookmarkKey(b) === bookmarkKey(payload));
          if (idx >= 0) list[idx] = payload;
          else list.push(payload);
          store.bookmarks = list;
          syncBookmarkCache();
          pruneBookmarkSelection();
          f.show = false;
          R.toast((f.isAdd ? "新增" : "编辑") + "书签成功", "success");
        } catch (e) { R.toast("保存书签失败：" + R.errText(e), "error"); }
        finally { f.saving = false; }
      }
    },
    template: `
    <r-modal :show="f.show" @update:show="v => f.show = v" :title="f.isAdd ? '新增书签' : '编辑书签'" wide panel-class="bookmark-form-modal">
      <div class="form-grid">
        <div class="field"><label>书名</label><input class="input" v-model="data.bookName" aria-label="书签书名"></div>
        <div class="field"><label>作者</label><input class="input" v-model="data.bookAuthor" aria-label="书签作者"></div>
        <div class="field"><label>章节名</label><input class="input" v-model="data.chapterName" aria-label="书签章节名"></div>
        <div class="field"><label>章节序号</label><input class="input" type="number" v-model.number="data.chapterIndex" aria-label="书签章节序号"></div>
        <div class="field"><label>章节内位置</label><input class="input" type="number" v-model.number="data.chapterPos" aria-label="书签章节内位置"></div>
        <div class="field span2"><label>书签内容（bookText，必填）</label><textarea class="input textarea" rows="4" v-model="data.bookText" aria-label="书签内容"></textarea></div>
        <div class="field span2"><label>备注 / 定位内容（content）</label><input class="input" v-model="data.content" aria-label="书签备注或定位内容"></div>
      </div>
      <template #footer>
        <button class="btn" :disabled="f.saving" @click="close">取消</button>
        <button class="btn primary" :disabled="f.saving" @click="save">{{ f.saving ? '保存中…' : '保存' }}</button>
      </template>
    </r-modal>`
  };
  C["dlg-bookmark-manage"] = {
    computed: {
      d: () => bmDlg,
      list() {
        const kw = String(bmDlg.keyword || "").trim().toLowerCase();
        return (store.bookmarks || []).filter((b) => !kw || String(b.bookName || "").toLowerCase().includes(kw) || String(b.chapterName || "").toLowerCase().includes(kw) || String(b.bookText || "").toLowerCase().includes(kw));
      },
      allChecked() { return this.list.length > 0 && this.list.every((b) => bmDlg.selected.includes(b)); }
    },
    methods: {
      openAdd() { R.openBookmarkForm(null, true); },
      openEdit(b) { R.openBookmarkForm(b, false); },
      async remove(b) {
        if (bmDlg.busy) return;
        const ok = await R.confirm({ title: "删除书签", message: "确认删除这条书签吗?", danger: true, confirmText: "删除" });
        if (!ok) return;
        const key = bookmarkKey(b);
        bmDlg.busy = "row:" + key;
        try {
          await R.http.post("/deleteBookmarks", [b], {}, { silent: true });
          store.bookmarks = (store.bookmarks || []).filter(x => bookmarkKey(x) !== key);
          bmDlg.selected = bmDlg.selected.filter(x => bookmarkKey(x) !== key);
          syncBookmarkCache();
          R.toast("删除书签成功", "success");
        } catch (e) { R.toast("删除书签失败：" + R.errText(e), "error"); }
        finally { bmDlg.busy = ""; }
      },
      async removeSelected() {
        if (bmDlg.busy) return;
        if (!bmDlg.selected.length) { R.toast("请选择需要删除的书签", "info"); return; }
        const ok = await R.confirm({ title: "删除书签", message: "确认删除选中的 " + bmDlg.selected.length + " 条书签吗?", danger: true, confirmText: "删除" });
        if (!ok) return;
        const keys = new Set(bmDlg.selected.map(bookmarkKey));
        bmDlg.busy = "bulk";
        try {
          await R.http.post("/deleteBookmarks", bmDlg.selected.slice(), {}, { silent: true });
          store.bookmarks = (store.bookmarks || []).filter(b => !keys.has(bookmarkKey(b)));
          bmDlg.selected = [];
          syncBookmarkCache();
          R.toast("删除书签成功", "success");
        } catch (e) { R.toast("删除书签失败：" + R.errText(e), "error"); }
        finally { bmDlg.busy = ""; }
      },
      async importBookmarks() {
        if (bmDlg.busy) return;
        const file = await R.pickFile(".json,application/json");
        if (!file) return;
        let list;
        try { list = JSON.parse(await readText(file)); }
        catch (e) { R.toast("书签文件不是合法 JSON", "error"); return; }
        if (!Array.isArray(list)) { R.toast("书签文件格式不对：里面应该是一个数组", "error"); return; }
        bmDlg.busy = "import";
        try {
          await R.http.post("/saveBookmarks", list, {}, { silent: true });
          R.toast("导入书签成功", "success");
          try { await R.loadBookmarks(true); pruneBookmarkSelection(); } catch (e) {}
        } catch (e) { R.toast("导入书签失败：" + R.errText(e), "error"); }
        finally { bmDlg.busy = ""; }
      },
      toggleAll(e) { bmDlg.selected = e.target.checked ? this.list.slice() : []; },
      jump(b) {
        bmDlg.show = false;
        const local = R.findInShelf(b.bookUrl || "");
        R.openReader(Object.assign({}, b, { bookUrl: b.bookUrl || "", name: b.bookName || (local && local.name) || "", author: b.bookAuthor || (local && local.author) || "" }), { chapterIndex: Number(b.chapterIndex) || 0, chapterPos: Number(b.chapterPos) || 0 });
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="v => d.show = v" title="书签管理" xwide panel-class="bookmark-manage-modal">
      <div class="toolbar wrap bm-toolbar mg-toolbar">
        <button class="btn small primary" :disabled="!!d.busy" @click="openAdd">新增</button>
        <button class="btn small" :disabled="!!d.busy" @click="importBookmarks">{{ d.busy === 'import' ? '导入中…' : '导入' }}</button>
        <button class="btn small danger" :disabled="!!d.busy || !d.selected.length" @click="removeSelected">{{ d.busy === 'bulk' ? '删除中…' : '批量删除 (' + d.selected.length + ')' }}</button>
        <input class="input small grow" v-model="d.keyword" placeholder="搜索书名 / 章节 / 内容" aria-label="搜索书签" :disabled="!!d.busy">
        <span class="badge">共 {{ list.length }} 条</span>
      </div>
      <div v-if="list.length" class="list-box tall mg-list">
        <div v-for="(b, i) in list" :key="b.time || b.id || i" class="list-row">
          <input type="checkbox" :checked="d.selected.includes(b)" :disabled="!!d.busy" :aria-label="'选择书签 ' + (b.bookName || '') + ' ' + (b.chapterName || '')" @change="e => { if (e.target.checked) d.selected.push(b); else d.selected = d.selected.filter(x => x !== b); }">
          <div class="grow">
            <div class="ellipsis"><b>{{ b.bookName || '（未命名）' }}</b> <span class="small muted">· {{ b.chapterName || ('第 ' + ((Number(b.chapterIndex) || 0) + 1) + ' 章') }}</span></div>
            <div class="small muted clamp2">{{ b.bookText || b.content || '' }}</div>
          </div>
          <div class="row-inline">
            <button class="btn small primary" :disabled="!!d.busy" :aria-label="'跳转到书签 ' + (b.bookName || '') + ' ' + (b.chapterName || '')" @click="jump(b)">跳转</button>
            <button class="btn small" :disabled="!!d.busy" :aria-label="'编辑书签 ' + (b.bookName || '') + ' ' + (b.chapterName || '')" @click="openEdit(b)">编辑</button>
            <button class="btn small danger" :disabled="!!d.busy" :aria-label="'删除书签 ' + (b.bookName || '') + ' ' + (b.chapterName || '')" @click="remove(b)">{{ d.busy === 'row:' + b.time ? '删除中…' : '删除' }}</button>
          </div>
        </div>
      </div>
      <r-empty v-else title="还没有书签" hint="阅读时在菜单里添加书签，或在划词弹窗里添加"/>
    </r-modal>`
  };

  /* ============ HttpTTS 管理 ============ */
  const ttsDlg = R.dlg.httptts = Vue.reactive({ show: false, selected: [], busy: "" });
  R.openHttpTTS = function () { ttsDlg.selected = []; ttsDlg.show = true; };
  function ttsKey(t) { return String((t && t.name) || ""); }
  function syncTtsCache() {
    if (R.writeListCache) R.writeListCache("httpTTSList", R.clone(store.httpTTS || []));
  }
  function pruneTtsSelection() {
    const byName = new Map((store.httpTTS || []).map(t => [ttsKey(t), t]));
    ttsDlg.selected = ttsDlg.selected.map(t => byName.get(ttsKey(t))).filter(Boolean);
  }
  R.editHttpTTS = function (item) {
    const obj = item ? R.clone(item) : { name: "新增HttpTTS", url: "", contentType: "", header: "" };
    R.openEditor("编辑 HttpTTS", JSON.stringify(obj, null, 4), async (content, close) => {
      let data;
      try { data = JSON.parse(content); }
      catch (e) { R.toast("HttpTTS必须是JSON格式", "error"); return; }
      if (!data || typeof data !== "object" || Array.isArray(data)) {
        R.toast("HttpTTS必须是JSON对象", "error");
        return;
      }
      try {
        await R.http.post("/httpTTS/save", data, {}, { silent: true });
        const list = (store.httpTTS || []).slice();
        const idx = list.findIndex(t => ttsKey(t) === ttsKey(data));
        if (idx >= 0) list[idx] = data;
        else list.push(data);
        store.httpTTS = list;
        syncTtsCache();
        pruneTtsSelection();
        close();
        R.toast("保存成功", "success");
      } catch (e) { R.toast("保存失败：" + R.errText(e), "error"); }
    });
  };
  C["dlg-httptts"] = {
    computed: {
      d: () => ttsDlg,
      list() { return store.httpTTS || []; },
      allChecked() { return this.list.length > 0 && this.list.every((t) => ttsDlg.selected.includes(t)); }
    },
    methods: {
      openAdd() { R.editHttpTTS(null); },
      async removeSelected() {
        if (ttsDlg.busy) return;
        if (!ttsDlg.selected.length) { R.toast("请选择需要删除的HttpTTS", "info"); return; }
        const ok = await R.confirm({ title: "删除 HttpTTS", message: "确认删除选中的 " + ttsDlg.selected.length + " 项吗?", danger: true, confirmText: "删除" });
        if (!ok) return;
        const names = new Set(ttsDlg.selected.map(ttsKey));
        ttsDlg.busy = "bulk";
        try {
          await R.http.post("/httpTTS/deleteMulti", ttsDlg.selected.slice(), {}, { silent: true });
          store.httpTTS = (store.httpTTS || []).filter(t => !names.has(ttsKey(t)));
          ttsDlg.selected = [];
          syncTtsCache();
          R.toast("删除HttpTTS成功", "success");
        } catch (e) { R.toast("删除HttpTTS失败：" + R.errText(e), "error"); }
        finally { ttsDlg.busy = ""; }
      },
      async importTts() {
        if (ttsDlg.busy) return;
        const file = await R.pickFile(".json,application/json");
        if (!file) return;
        let list;
        try { list = JSON.parse(await readText(file)); }
        catch (e) { R.toast("HttpTTS文件不是合法 JSON", "error"); return; }
        if (!Array.isArray(list)) { R.toast("HttpTTS文件格式不对：里面应该是一个数组", "error"); return; }
        const ok = await R.confirm({ title: "导入 HttpTTS", message: "确认导入 " + list.length + " 项 HttpTTS 配置吗?", confirmText: "导入" });
        if (!ok) return;
        ttsDlg.busy = "import";
        try {
          await R.http.post("/httpTTS/saveMulti", list, {}, { timeout: 120000, silent: true });
          R.toast("导入HttpTTS成功", "success");
          try { await R.loadHttpTTS(true); pruneTtsSelection(); } catch (e) {}
        } catch (e) { R.toast("导入HttpTTS失败：" + R.errText(e), "error"); }
        finally { ttsDlg.busy = ""; }
      },
      toggleAll(e) { ttsDlg.selected = e.target.checked ? this.list.slice() : []; }
    },
    template: `
    <r-modal :show="d.show" @update:show="v => d.show = v" title="HttpTTS 管理" wide panel-class="tts-manage-modal">
      <div class="toolbar wrap mg-toolbar">
        <button class="btn small primary" :disabled="!!d.busy" @click="openAdd">新增</button>
        <button class="btn small" :disabled="!!d.busy" @click="importTts">{{ d.busy === 'import' ? '导入中…' : '导入' }}</button>
        <button class="btn small danger" :disabled="!!d.busy || !d.selected.length" @click="removeSelected">{{ d.busy === 'bulk' ? '删除中…' : '删除 (' + d.selected.length + ')' }}</button>
        <span class="spacer"/>
        <span class="badge">共 {{ list.length }} 项</span>
      </div>
      <div v-if="list.length" class="list-box mg-list">
        <div v-for="(t, i) in list" :key="t.name || i" class="list-row">
          <input type="checkbox" :checked="d.selected.includes(t)" :disabled="!!d.busy" :aria-label="'选择 HttpTTS ' + (t.name || t.url || '')" @change="e => { if (e.target.checked) d.selected.push(t); else d.selected = d.selected.filter(x => x !== t); }">
          <div class="grow">
            <div class="ellipsis"><b>{{ t.name || '未命名' }}</b></div>
            <div class="small muted ellipsis mono">{{ t.url || '' }}</div>
          </div>
          <button class="btn small" :disabled="!!d.busy" :aria-label="'编辑 HttpTTS ' + (t.name || t.url || '')" @click="R.editHttpTTS(t)">编辑</button>
        </div>
      </div>
      <r-empty v-else title="还没有 HttpTTS 配置"/>
    </r-modal>`
  };

  /* ============ 书源面板 ============ */
  C["app-sources"] = {
    computed: {
      count() { return (store.bookSources || []).length; },
      rssCount() { return (store.rssSources || []).length; },
      failureCount() { return (store.failureSources || []).length; },
      invalidCount() { return (store.failureSources || []).length; }
    },
    methods: {
      openManage(mode) { R.openSourceManage(mode); }
    },
    template: `
    <section class="view app-sources">
      <header class="view-head">
        <div class="head-line">
          <h1 class="view-title">书源</h1>
        </div>
      </header>
      <div class="stat-row">
        <div class="stat-box"><div class="stat-num">{{ count }}</div><div class="stat-lbl">书源</div></div>
        <div class="stat-box"><div class="stat-num">{{ rssCount }}</div><div class="stat-lbl">RSS 源</div></div>
        <div class="stat-box"><div class="stat-num">{{ failureCount }}</div><div class="stat-lbl">失效标记</div></div>
      </div>
      <section class="sec-block">
        <h2 class="sec-title">管理</h2>
        <div class="action-grid">
          <button type="button" class="action-card" @click="R.openSourceManage('normal')">
            <span class="action-icon" aria-hidden="true"><r-icon name="source" :size="17" /></span>
            <span class="action-title">书源管理</span>
            <span class="action-desc">查看、编辑、删除、导出与恢复默认书源</span>
          </button>
          <button type="button" class="action-card" @click="R.pickSourceFile(false)">
            <span class="action-icon" aria-hidden="true"><r-icon name="upload" :size="17" /></span>
            <span class="action-title">导入书源</span>
            <span class="action-desc">从本地 JSON 文件导入或合并书源</span>
          </button>
          <button type="button" class="action-card" @click="R.openExplore()">
            <span class="action-icon" aria-hidden="true"><r-icon name="compass" :size="17" /></span>
            <span class="action-title">探索书源</span>
            <span class="action-desc">按分组打开书海与发现入口</span>
          </button>
          <button type="button" class="action-card" @click="R.openRemoteSub()">
            <span class="action-icon" aria-hidden="true"><r-icon name="link" :size="17" /></span>
            <span class="action-title">书源订阅</span>
            <span class="action-desc">管理远程书源订阅并同步更新</span>
          </button>
          <button type="button" class="action-card" @click="openManage('failure')">
            <span class="action-icon" aria-hidden="true"><r-icon name="alert" :size="17" /></span>
            <span class="action-title">失效书源</span>
            <span class="action-desc">查看检测失败的书源并批量清理</span>
          </button>
          <button type="button" class="action-card" @click="R.debugBookSource()">
            <span class="action-icon" aria-hidden="true"><r-icon name="wrench" :size="17" /></span>
            <span class="action-title">调试书源</span>
            <span class="action-desc">在新标签打开书源调试页面</span>
          </button>
          <button type="button" class="action-card" @click="R.openWebviewLoginPrompt()">
            <span class="action-icon" aria-hidden="true"><r-icon name="key" :size="17" /></span>
            <span class="action-title">直通登录</span>
            <span class="action-desc">在远端浏览器完成登录并保存登录态</span>
          </button>
        </div>
      </section>
      <section class="sec-block">
        <h2 class="sec-title">RSS</h2>
        <div class="action-grid">
          <button type="button" class="action-card" @click="R.openRssManage()">
            <span class="action-icon" aria-hidden="true"><r-icon name="rss" :size="17" /></span>
            <span class="action-title">RSS 源管理</span>
            <span class="action-desc">订阅、编辑并阅读 RSS 文章</span>
          </button>
          <button type="button" class="action-card" @click="R.pickSourceFile(true)">
            <span class="action-icon" aria-hidden="true"><r-icon name="upload" :size="17" /></span>
            <span class="action-title">导入 RSS 源</span>
            <span class="action-desc">从本地 JSON 文件导入 RSS 订阅</span>
          </button>
        </div>
      </section>
      <section class="sec-block">
        <h2 class="sec-title">其他</h2>
        <div class="action-grid">
          <button type="button" class="action-card" @click="R.openReplaceRules()">
            <span class="action-icon" aria-hidden="true"><r-icon name="filter" :size="17" /></span>
            <span class="action-title">替换规则</span>
            <span class="action-desc">正文净化与正则替换规则管理</span>
          </button>
          <button type="button" class="action-card" @click="R.openHttpTTS()">
            <span class="action-icon" aria-hidden="true"><r-icon name="speech" :size="17" /></span>
            <span class="action-title">HttpTTS 管理</span>
            <span class="action-desc">配置在线朗读接口</span>
          </button>
        </div>
      </section>
    </section>`
  };
})();
