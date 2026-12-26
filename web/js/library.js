/* 设置面板 / 文件管理 / 用户管理 / 授权管理 */
(function () {
  "use strict";
  const R = window.R, C = R.components;
  const { reactive, computed, ref, watch, onMounted } = Vue;

  /* 通用时间格式化 */
  function fmtMin(ts) {
    if (!ts || Number(ts) === 0 || ts === "0") return "";
    const d = new Date(Number(ts));
    if (isNaN(d.getTime())) return String(ts);
    const p = n => String(n).padStart(2, "0");
    return String(d.getFullYear()).slice(2) + "-" + p(d.getMonth() + 1) + "-" + p(d.getDate()) + " " + p(d.getHours()) + ":" + p(d.getMinutes());
  }
  function dateInputToTs(v) {
    if (v === "" || v === null || v === undefined) return 0;
    if (typeof v === "number") return v;
    const s = String(v).trim();
    if (s === "0") return 0;
    if (s.indexOf("-") >= 0) return new Date(s.replace(/-/g, "/") + " 23:59:59").getTime();
    const n = parseInt(s, 10);
    return isNaN(n) ? 0 : n;
  }
  function tsToDateInput(ts) {
    if (!ts || Number(ts) === 0) return "";
    const d = new Date(Number(ts));
    if (isNaN(d.getTime())) return "";
    const p = n => String(n).padStart(2, "0");
    return d.getFullYear() + "-" + p(d.getMonth() + 1) + "-" + p(d.getDate());
  }
  R.fmtMin = fmtMin;
  R.dateInputToTs = dateInputToTs;
  R.fmHomeLabel = function (home) {
    return ({ "__HOME__": "我的数据", "__STORAGE__": "数据目录", "__WEBDAV__": "WebDAV", "__LOCAL_STORE__": "本地书仓" })[home] || String(home || "目录");
  };

  /* ============ 设置面板 ============ */
  const cacheStats = reactive({ total: 0, loading: false, counts: {} });
  let cacheStatsSeq = 0;
  R.cacheStats = cacheStats;
  R.refreshCacheStats = async function () {
    const seq = ++cacheStatsSeq;
    cacheStats.loading = true;
    try {
      let keys = [];
      try { keys = await R.cacheStore.keys("localCache@"); } catch (e) { keys = []; }
      if (seq !== cacheStatsSeq) return;
      if (!Array.isArray(keys)) keys = [];
      keys = keys.filter(k => typeof k === "string" && k.indexOf("localCache@") === 0);
      const summary = R.summarizeLocalCacheKeys(keys);
      cacheStats.counts = summary.counts;
      cacheStats.total = summary.total;
    } finally {
      if (seq === cacheStatsSeq) cacheStats.loading = false;
    }
  };
  R.clearLocalCache = async function (cat) {
    if (cat === "all") {
      const ok = await R.confirm({ title: "清理本地缓存", message: "将清理全部本地缓存数据（不影响书架与用户配置），确定继续吗？", confirmText: "清理", danger: true });
      if (!ok) return;
      const keys = ["bookSourceList", "rssSources", "chapterList", "chapterContent", "ttsData", "other"];
      let max = 0;
      for (const c of keys) {
        try { const n = await R.clearCacheByKey(c); max += (n || 0); } catch (e) {}
      }
      R.toast("已清理 " + max + " 条缓存", "success");
      R.refreshCacheStats();
      return;
    }
    try {
      const n = await R.clearCacheByKey(cat);
      R.toast("已清理 " + (n || 0) + " 条缓存", "success");
    } catch (e) {
      R.toast("清理失败：" + R.errText(e), "error");
    }
    R.refreshCacheStats();
  };

  C["app-library"] = {
    name: "app-library",
    setup() {
      const store = R.store;
      onMounted(() => R.refreshCacheStats());
      const cardDefs = [
        { t: "书架设置", d: "列表/网格视图、排序方式、封面代理", icon: "list", fn: () => R.openShelfSettings() },
        { t: "书籍管理", d: "编辑、分组、服务器/浏览器缓存、导出与批量移出", icon: "book", fn: () => R.openBookManage() },
        { t: "分组管理", d: "新建、排序、显示/隐藏书籍分组", icon: "tag", fn: () => R.openGroupManage() },
        { t: "导入书籍", d: "从本机导入 TXT / EPUB 等格式书籍", icon: "upload", fn: () => R.pickLocalBooks() },
        { t: "浏览书仓", d: "服务端本地书仓文件浏览与导入", icon: "folder", localStoreOnly: true, fn: () => R.openFileManager("__LOCAL_STORE__", "书仓文件管理") },
        { t: "书签管理", d: "查看、导入、删除全部书籍书签", icon: "bookmark", fn: () => R.openBookmarks() },
        { t: "替换规则", d: "正文替换规则、简繁转换规则管理", icon: "filter", fn: () => R.openReplaceRules() }
      ];
      const cards = computed(() => cardDefs.filter(function (card) {
        if (!card.localStoreOnly) return true;
        return !store.secure || !!(store.userInfo && store.userInfo.enableLocalStore);
      }));
      function refreshAll() { R.init(true); }
      return { store, cards, cacheStats, refreshAll };
    },
    template: `
    <div class="view settings-library-view">
      <div class="view-head">
        <div class="head-line">
          <h1 class="view-title">设置</h1>
        </div>
      </div>
      <div class="stat-row">
        <div class="stat-box"><div class="stat-num">{{ store.shelfBooks.length }}</div><div class="stat-lbl">在架书籍</div></div>
        <div class="stat-box"><div class="stat-num">{{ store.bookSources.length }}</div><div class="stat-lbl">书源</div></div>
        <div class="stat-box"><div class="stat-num">{{ R.displayGroups().length }}</div><div class="stat-lbl">分组</div></div>
      </div>
      <section class="sec-block">
        <h2 class="sec-title">书架与内容</h2>
        <div class="action-grid">
          <button v-for="c in cards" :key="c.t" class="action-card" @click="c.fn()">
            <span class="action-icon" aria-hidden="true"><r-icon :name="c.icon" :size="17" /></span>
            <span class="action-title">{{ c.t }}</span>
            <span class="action-desc">{{ c.d }}</span>
          </button>
        </div>
      </section>
      <section class="sec-block">
        <h2 class="sec-title">本地缓存</h2>
        <div class="cache-bar">
          <span class="muted small">共 {{ cacheStats.total }} 条缓存</span>
          <span class="tag">书源 {{ cacheStats.counts.bookSourceList || 0 }}</span>
          <span class="tag">RSS {{ cacheStats.counts.rssSources || 0 }}</span>
          <span class="tag">目录 {{ cacheStats.counts.chapterList || 0 }}</span>
          <span class="tag">正文 {{ cacheStats.counts.chapterContent || 0 }}</span>
          <span class="tag">朗读 {{ cacheStats.counts.ttsData || 0 }}</span>
          <span class="tag" v-if="cacheStats.counts.other">其他 {{ cacheStats.counts.other || 0 }}</span>
        </div>
        <div class="toolbar">
          <button class="btn ghost small" @click="R.clearLocalCache('bookSourceList')">清理书源缓存</button>
          <button class="btn ghost small" @click="R.clearLocalCache('rssSources')">清理 RSS 缓存</button>
          <button class="btn ghost small" @click="R.clearLocalCache('chapterList')">清理目录缓存</button>
          <button class="btn ghost small" @click="R.clearLocalCache('chapterContent')">清理正文缓存</button>
          <button class="btn ghost small" @click="R.clearLocalCache('ttsData')">清理朗读缓存</button>
          <button class="btn ghost small danger" @click="R.clearLocalCache('all')">全部清理</button>
        </div>
      </section>
      <section class="sec-block">
        <h2 class="sec-title">同步</h2>
        <div class="toolbar">
          <button class="btn ghost" @click="R.restoreUserConfig()">同步我的配置</button>
          <button class="btn ghost" @click="refreshAll()">刷新缓存</button>
        </div>
        <p class="form-hint">配置（阅读方案、书架显示、搜索设置、语音设置）随账号保存在服务端；若本机与服务端不一致，可点「同步我的配置」从服务端恢复。</p>
      </section>
    </div>`
  };

  /* ============ FileManager ============ */
  const dlgFM = R.dlg.fileManager = reactive({
    show: false, home: "__HOME__", title: "文件管理", currentPath: "/", fileList: [],
    keyword: "", resolveMode: false, selection: [], loading: false, working: false, restoringPath: ""
  });

  function fmMark(list) {
    const local = R.store.shelfBooks || [];
    for (const t of list) {
      t.isImported = local.some(b => (b.originName || "").indexOf(t.path) >= 0 || (b.bookUrl || "").indexOf(t.path) >= 0);
      t.canImport = fmCanImport(t);
    }
    return list;
  }
  function fmCanImport(row) {
    if (!row || row.isDirectory) return false;
    const p = String(row.path || "").toLowerCase();
    return [".txt", ".epub", ".umd", ".cbz", ".pdf"].some(x => p.endsWith(x));
  }
  R.fmCanImport = fmCanImport;
  function fmCanEdit(row) {
    if (!row || row.isDirectory) return false;
    return /\.json$/i.test(String(row.path || row.name || ""));
  }
  R.fmCanEdit = fmCanEdit;

  C["dlg-file-manager"] = {
    name: "dlg-file-manager",
    setup() {
      const d = dlgFM;
      const list = computed(() => {
        const kw = (d.keyword || "").trim().toLowerCase();
        let arr = d.fileList.slice();
        if (kw) arr = arr.filter(f => (f.name || "").toLowerCase().indexOf(kw) >= 0);
        return arr;
      });
      const selection = computed({
        get: () => d.fileList.filter(f => d.selection.indexOf(f.path) >= 0),
        set: v => { d.selection = v.map(x => x.path); }
      });
      const selectable = computed(() => list.value.filter(f => !f.toParent));
      const itemCount = computed(() => list.value.filter(f => !f.toParent).length);
      const allChecked = computed(() => selectable.value.length > 0 && selectable.value.every(f => d.selection.includes(f.path)));
      watch(() => d.keyword, () => { d.selection = []; });
      async function load(path) {
        d.loading = true;
        try {
          const res = await R.http.get("/file/list", { path: path || "/", home: d.home }, { silent: true });
          let arr = (res.data || []).map(x => ({ ...x }));
          fmMark(arr);
          const p = path || "/";
          if (p !== "/") {
            let parent = p.replace(/\/+$/, "");
            const i = parent.lastIndexOf("/");
            parent = i <= 0 ? "/" : parent.slice(0, i);
            arr.unshift({ name: "..", isDirectory: true, toParent: true, path: parent, size: 0 });
          }
          arr.sort((a, b) => {
            if (a.toParent) return -1;
            if (b.toParent) return 1;
            if (a.isDirectory !== b.isDirectory) return a.isDirectory ? -1 : 1;
            return String(a.name || "").localeCompare(String(b.name || ""));
          });
          d.fileList = arr;
          d.currentPath = p;
          d.selection = [];
        } catch (e) {
          R.toast("加载文件列表失败：" + R.errText(e), "error");
        } finally {
          d.loading = false;
        }
      }
      function enter(row) {
        if (row.toParent) return load(row.path);
        if (row.isDirectory) return load(row.path);
        return null;
      }
      async function deleteOne(row) {
        const ok = await R.confirm({ title: "删除", message: "确认要删除该" + (row.isDirectory ? "目录" : "文件") + "吗？", confirmText: "删除", danger: true });
        if (!ok) return;
        try {
          await R.http.post("/file/delete", { path: row.path, home: d.home }, {}, { silent: true });
          R.toast("删除成功", "success");
          load(d.currentPath);
        } catch (e) { R.toast("删除失败：" + R.errText(e), "error"); }
      }
      async function deleteSelected() {
        if (!selection.value.length) { R.toast("请选择需要删除的文件", "info"); return; }
        const paths = selection.value.map(x => x.path);
        const ok = await R.confirm({ title: "批量删除", message: "确认要删除所选的 " + paths.length + " 个文件吗？", confirmText: "删除", danger: true });
        if (!ok) return;
        try {
          await R.http.post("/file/deleteMulti", { path: paths, home: d.home }, {}, { silent: true });
          R.toast("删除文件成功", "success");
          load(d.currentPath);
        } catch (e) { R.toast("批量删除失败：" + R.errText(e), "error"); }
      }
      async function editFile(row) {
        try {
          const res = await R.http.get("/file/get", { path: row.path, home: d.home }, { silent: true });
          let content = res.data === undefined || res.data === null ? "" : String(res.data);
          try { content = JSON.stringify(JSON.parse(content), null, 4); } catch (e) {}
          R.openEditor("编辑 " + row.name, content, async (newContent, closeFn) => {
            const ok = await R.confirm({ title: "保存文件", message: "随意修改内容有可能会造成数据错乱，确认要保存编辑后的内容吗？", confirmText: "保存" });
            if (!ok) return;
            try {
              await R.http.post("/file/save", { path: row.path, home: d.home, content: newContent }, {}, { silent: true });
              closeFn();
              R.toast("保存成功", "success");
              load(d.currentPath);
            } catch (e) { R.toast("保存文件内容失败：" + R.errText(e), "error"); }
          });
        } catch (e) { R.toast("读取文件失败：" + R.errText(e), "error"); }
      }
      async function mkdir() {
        const obj = { title: "新建目录", message: "", input: true, value: "", placeholder: "目录名称" };
        const name = await R.confirm(obj);
        if (name === false || name === null || name === undefined) return;
        const nm = String(name || "").trim();
        if (!nm) { R.toast("目录名不能为空", "error"); return; }
        try {
          await R.http.post("/file/mkdir", { path: d.currentPath, name: nm, home: d.home }, {}, { silent: true });
          R.toast("操作成功", "success");
          load(d.currentPath);
        } catch (e) { R.toast("新建目录失败：" + R.errText(e), "error"); }
      }
      function pickUpload() {
        let inp = document.getElementById("global-fm-file");
        if (!inp) {
          inp = document.createElement("input");
          inp.type = "file"; inp.multiple = true; inp.id = "global-fm-file"; inp.style.position = "fixed"; inp.style.left = "-9999px";
          document.body.appendChild(inp);
        }
        inp.value = "";
        inp.onchange = async () => {
          const files = Array.from(inp.files || []);
          if (!files.length) return;
          const fd = new FormData();
          files.forEach((f, i) => fd.append("file" + i, f, f.name));
          fd.append("home", d.home);
          fd.append("path", d.currentPath);
          d.working = true;
          try {
            await R.http.postForm("/file/upload", fd, {}, { timeout: 120000, silent: true });
            R.toast("上传文件成功", "success");
            load(d.currentPath);
          } catch (e) { R.toast("上传失败：" + R.errText(e), "error"); }
          finally { d.working = false; inp.value = ""; }
        };
        inp.click();
      }
      function download(row) {
        const q = R.buildQuery({ home: d.home, path: row.path, accessToken: R.store.token });
        window.open(R.apiUrl("/file/download") + (q ? "?" + q : ""), "_blank");
      }
      async function importFromFile(row) {
        let paths;
        if (row === true) {
          if (!selection.value.length) { R.toast("请选择需要加入书架的书籍", "info"); return; }
          paths = selection.value.map(e => e.path);
        } else paths = [row.path];
        try {
          const res = await R.http.post("/file/importPreview", { path: paths, home: d.home }, {}, { timeout: 300000, silent: true });
          const list = res.data || [];
          if (!list.length) { R.toast("没有选择可导入的书籍", "info"); return; }
          R.importBookQueue(list);
        } catch (e) { R.toast("导入书籍失败：" + R.errText(e), "error"); }
      }
      async function restoreFromFile(row) {
        if (d.working || d.restoringPath) return;
        const ok = await R.confirm({ title: "恢复备份", message: "确认要从该压缩文件恢复书源、书架、分组、RSS订阅、替换规则、书签、用户配置和WebDAV书籍吗？", confirmText: "恢复", danger: true });
        if (!ok) return;
        d.working = true;
        d.restoringPath = row.path;
        try {
          await R.http.post("/file/restore", { path: row.path, home: d.home }, {}, { timeout: 120000, silent: true });
          R.toast("恢复成功", "success");
          try { await R.init(true); }
          catch (e) { R.toast("恢复成功，但刷新页面数据失败：" + R.errText(e), "error"); }
        } catch (e) { R.toast("恢复失败：" + R.errText(e), "error"); }
        finally { d.working = false; d.restoringPath = ""; }
      }
      async function resolveBooks() {
        const ok = await R.confirm({ title: "解析书籍", message: "解析当前目录及子目录的所有书籍耗费资源较多，确认要继续？", confirmText: "解析", danger: true });
        if (!ok) return;
        d.working = true;
        try {
          const res = await R.http.post("/file/parse", { path: d.currentPath, home: d.home }, {}, { timeout: 300000, silent: true });
          let arr = (res.data || []).map(x => ({ ...x, isDirectory: false }));
          fmMark(arr);
          arr.sort((a, b) => String(a.name || "").localeCompare(String(b.name || "")));
          d.fileList = arr;
          d.resolveMode = true;
          d.selection = [];
        } catch (e) { R.toast("解析书籍失败：" + R.errText(e), "error"); }
        finally { d.working = false; }
      }
      async function resolveAndImport() {
        const ok = await R.confirm({ title: "一键导入", message: "一键导入当前目录及子目录的所有书籍耗费资源较多，确认要继续？", confirmText: "导入", danger: true });
        if (!ok) return;
        d.working = true;
        try {
          const res = await R.http.post("/file/parse", { path: d.currentPath, home: d.home, import: 1 }, {}, { timeout: 300000, silent: true });
          const n = res.data && res.data.length !== undefined ? res.data.length : (res.data || 0);
          R.toast("成功导入" + n + "本书", "success");
          R.loadBookshelf(false);
        } catch (e) { R.toast("一键导入书籍失败：" + R.errText(e), "error"); }
        finally { d.working = false; }
      }
      function isDirRow(row) { return !!(row.isDirectory && !row.toParent); }
      function openFile(path) { return load(path); }
      return { d, list, selection, selectable, itemCount, allChecked, load, enter, deleteOne, deleteSelected, editFile, mkdir, pickUpload, download, importFromFile, restoreFromFile, resolveBooks, resolveAndImport, fmCanImport, fmCanEdit, openFile, isDirRow, joinPath };
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" :title="d.title" xwide panel-class="file-manage-modal">
      <div class="fm">
        <div class="toolbar fm-toolbar">
          <span class="path-text" aria-label="当前位置">当前位置：{{ R.fmHomeLabel(d.home) }} · {{ d.currentPath }}</span>
          <button class="btn ghost small" @click="load('/')">根目录</button>
          <span class="spacer"></span>
          <button class="btn ghost small" :disabled="d.working" @click="resolveBooks">{{ d.resolveMode ? '重新解析' : '解析书籍' }}</button>
          <button class="btn ghost small" :disabled="d.working" @click="resolveAndImport">一键导入</button>
          <button class="btn ghost small" @click="mkdir">新建目录</button>
          <button class="btn ghost small" :disabled="d.working" @click="pickUpload">上传文件</button>
        </div>
        <div class="toolbar fm-toolbar2">
          <input class="input small filter-input" v-model="d.keyword" placeholder="按文件名筛选" aria-label="按文件名筛选文件" />
          <span class="muted small" v-if="d.resolveMode">已进入解析模式；可勾选后点「导入所选书籍」</span>
          <span class="badge">共 {{ itemCount }} 项</span>
          <span class="spacer"></span>
          <button class="btn ghost small" @click="importFromFile(true)" :disabled="!selection.length">导入所选书籍 ({{ selection.length }})</button>
          <button class="btn danger small" @click="deleteSelected" :disabled="!selection.length">批量删除 ({{ selection.length }})</button>
        </div>
        <div class="fm-table-wrap" role="region" aria-label="文件列表" tabindex="0" :aria-busy="d.loading || d.working ? 'true' : 'false'">
          <r-loading v-if="d.loading" />
          <table class="fm-table" v-else>
            <thead><tr>
              <th scope="col" style="width:32px" aria-label="选择"><input type="checkbox" aria-label="全选当前页文件" :checked="allChecked" :indeterminate="selection.length > 0 && !allChecked" @change="d.selection = $event.target.checked ? selectable.map(x=>x.path) : []" /></th>
              <th scope="col">{{ d.resolveMode ? '书名' : '名称' }}</th><th scope="col" v-if="d.resolveMode">作者</th><th scope="col" style="width:90px">大小</th><th scope="col" style="width:130px">修改时间</th><th scope="col" style="width:220px">操作</th>
            </tr></thead>
            <tbody>
              <tr v-for="row in list" :key="row.path">
                <td><input v-if="!row.toParent" type="checkbox" :value="row.path" v-model="d.selection" :aria-label="'选择 ' + (row.name || row.path)" /></td>
                <td>
                  <button v-if="row.isDirectory || row.toParent" type="button" class="fm-name fm-dir-link" :aria-label="(row.toParent ? '返回上级目录' : '打开目录 ' + row.name)" @click="enter(row)">{{ row.toParent ? '.. 上级目录' : row.name + '/' }}</button>
                  <span v-else class="fm-name">{{ row.name }}<span v-if="row.isImported" class="tag" style="margin-left:6px">已导入</span></span>
                </td>
                <td v-if="d.resolveMode" class="muted small">{{ (row.book && row.book.author) || row.author || '' }}</td>
                <td class="muted small">{{ row.isDirectory ? '' : R.formatSize(row.size || 0) }}</td>
                <td class="muted small">{{ row.lastModified ? R.fmtTime(row.lastModified) : '' }}</td>
                <td class="fm-ops-cell">
                  <div class="fm-ops">
                    <template v-if="row.toParent"><button class="btn ghost small" type="button" @click="enter(row)">返回上级</button></template>
                    <template v-else>
                      <button v-if="row.isDirectory" class="btn ghost small" type="button" :aria-label="'打开目录 ' + row.name" @click="enter(row)">打开</button>
                      <button v-if="fmCanEdit(row)" class="btn ghost small" type="button" :aria-label="'编辑 ' + row.name" @click="editFile(row)">编辑</button>
                      <button v-if="!row.isDirectory" class="btn ghost small" type="button" :aria-label="'下载 ' + row.name" @click="download(row)">下载</button>
                      <button v-if="fmCanImport(row)" class="btn ghost small" type="button" :aria-label="'导入 ' + row.name" @click="importFromFile(row)">导入</button>
                      <button v-if="!row.isDirectory && row.name && /\.zip$/i.test(row.name)" class="btn ghost small" type="button" :aria-label="'恢复备份 ' + row.name" :disabled="d.working" @click="restoreFromFile(row)">{{ d.restoringPath === row.path ? '恢复中…' : '恢复备份' }}</button>
                      <button class="btn ghost small danger" type="button" :aria-label="(row.isDirectory ? '删除目录 ' : '删除文件 ') + row.name" @click="deleteOne(row)">删除</button>
                    </template>
                  </div>
                </td>
              </tr>
              <tr v-if="!list.length"><td :colspan="d.resolveMode ? 6 : 5"><r-empty title="这个目录是空的" hint="上传文件，或者点上方的「解析书籍」扫描子目录" /></td></tr>
            </tbody>
          </table>
        </div>
      </div>
    </r-modal>`
  };
  function joinPath(a, b) { return (a.replace(/\/+$/, "") + "/" + b).replace(/\/+/g, "/"); }

  R.openFileManager = function (home, title) {
    dlgFM.home = home || "__HOME__";
    dlgFM.title = title || "文件管理";
    dlgFM.show = true;
    dlgFM.resolveMode = false;
    dlgFM.keyword = "";
    dlgFM.fileList = [];
    dlgFM.selection = [];
    dlgFM.currentPath = "/";
    fmLoad("/");
  };
  async function fmLoad(path) {
    const inst = fmStateLoader;
    if (inst) inst(path);
  }
  let fmStateLoader = null;
  /* 用一个浅层挂件把 load 暴露给外部 open */
  C["dlg-file-manager"].setup = (function (orig) {
    return function () {
      const obj = orig();
      fmStateLoader = obj.load;
      return obj;
    };
  })(C["dlg-file-manager"].setup);

  /* ============ 用户管理 ============ */
  const dlgUser = R.dlg.userManage = reactive({
    show: false, list: [], selection: [], keyword: "", page: 1, pageSize: 25,
    sortField: "", sortOrder: "", loading: false
  });

  function mapUserList(arr) {
    return (arr || []).map(v => ({ ...v, userNS: v.username }));
  }
  function applyUserList(raw) {
    const arr = mapUserList(raw || []);
    dlgUser.list = arr;
    R.store.userList = arr.map(v => ({ ...v, userNS: v.username }));
    R.store.userManagerList = arr;
    return arr;
  }
  async function refreshUsers() {
    try {
      const res = await R.http.get("/getUserList", {}, { silent: true });
      return applyUserList(res.data || []);
    } catch (e) {
      R.toast("加载用户列表失败：" + R.errText(e), "error");
      dlgUser.list = (R.store.userList || []).map(v => ({ ...v, userNS: v.username }));
      return dlgUser.list;
    }
  }

  C["dlg-add-user"] = {
    name: "dlg-add-user",
    setup() {
      const d = R.dlg.addUser;
      async function save() {
        const u = d.user;
        if (!String(u.username || "").trim()) { R.toast("用户名不能为空", "error"); return; }
        if (d.isAdd && !String(u.password || "").trim()) { R.toast("密码不能为空", "error"); return; }
        const body = { ...u, username: String(u.username).trim(), bookLimit: parseInt(u.bookLimit, 10) || 0, bookSourceLimit: parseInt(u.bookSourceLimit, 10) || 0 };
        d.saving = true;
        try {
          const res = await R.http.post(d.isAdd ? "/addUser" : "/updateUser", body, {}, { silent: true });
          R.toast("操作成功", "success");
          d.show = false;
          if (Array.isArray(res && res.data)) applyUserList(res.data);
          else if (dlgUser.show || R.store.isManagerMode) await refreshUsers();
          else { try { const r = await R.http.get("/getUserList", {}, { silent: true }); R.store.userList = mapUserList(r.data || []).map(v => ({ ...v, userNS: v.username })); } catch (e) {} }
        } catch (e) { R.toast("保存用户失败：" + R.errText(e), "error"); }
        finally { d.saving = false; }
      }
      return { d, save };
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" :title="d.isAdd ? '新增用户' : '编辑用户'" wide panel-class="user-form-modal">
      <div class="form-grid">
        <label class="field"><span>用户名</span><input class="input" v-model.trim="d.user.username" :disabled="!d.isAdd" /></label>
        <label class="field"><span>密码 {{ d.isAdd ? '' : '（留空则不修改）' }}</span><input class="input" type="password" v-model="d.user.password" autocomplete="new-password" /></label>
        <label class="field"><span>书籍上限</span><input class="input" type="number" v-model="d.user.bookLimit" /></label>
        <label class="field"><span>书源上限</span><input class="input" type="number" v-model="d.user.bookSourceLimit" /></label>
        <label class="check-line span2"><input type="checkbox" v-model="d.user.enableWebdav" /><span>启用 WebDAV</span></label>
        <label class="check-line span2"><input type="checkbox" v-model="d.user.enableLocalStore" /><span>启用本地书仓</span></label>
        <label class="check-line span2"><input type="checkbox" v-model="d.user.enableBookSource" /><span>允许编辑书源</span></label>
        <label class="check-line span2"><input type="checkbox" v-model="d.user.enableRssSource" /><span>允许编辑 RSS 源</span></label>
      </div>
      <template #footer>
        <button class="btn ghost" :disabled="d.saving" @click="d.show = false">取消</button>
        <button class="btn primary" :disabled="d.saving" @click="save">{{ d.saving ? '保存中…' : '保存' }}</button>
      </template>
    </r-modal>`
  };
  const dlgAddUser = R.dlg.addUser = reactive({
    show: false, isAdd: true, saving: false,
    user: { username: "", password: "", bookLimit: 200, bookSourceLimit: 100, enableWebdav: false, enableLocalStore: false, enableBookSource: true, enableRssSource: true }
  });
  R.openAddUser = function (user) {
    if (user && user.username) {
      dlgAddUser.isAdd = false;
      dlgAddUser.user = { ...dlgAddUser.user, ...user, password: "" };
    } else {
      dlgAddUser.isAdd = true;
      dlgAddUser.user = { username: "", password: "", bookLimit: 200, bookSourceLimit: 100, enableWebdav: false, enableLocalStore: false, enableBookSource: true, enableRssSource: true };
    }
    dlgAddUser.show = true;
  };

  C["dlg-user-manage"] = {
    name: "dlg-user-manage",
    setup() {
      const d = dlgUser;
      const filtered = computed(() => {
        const kw = (d.keyword || "").trim().toLowerCase();
        let arr = d.list.slice();
        if (kw) arr = arr.filter(u => String(u.username || "").toLowerCase().indexOf(kw) >= 0);
        if (d.sortField) {
          const f = d.sortField, dir = d.sortOrder === "desc" ? -1 : 1;
          arr.sort((a, b) => {
            const va = a[f], vb = b[f];
            if (va === vb) return 0;
            if (va === undefined || va === null) return 1;
            if (vb === undefined || vb === null) return -1;
            return (va > vb ? 1 : -1) * dir;
          });
        }
        return arr;
      });
      const pages = computed(() => Math.max(1, Math.ceil(filtered.value.length / d.pageSize)));
      const shown = computed(() => {
        if (d.page > pages.value) d.page = pages.value;
        return filtered.value.slice((d.page - 1) * d.pageSize, d.page * d.pageSize);
      });
      const rowPending = reactive({});
      const bulkPending = ref("");
      const currentUsername = computed(() => (typeof R.currentUserName === "function" ? R.currentUserName() : ""));
      function isProtectedUser(u) {
        return !!u && (u.username === "default" || (!!currentUsername.value && u.username === currentUsername.value));
      }
      const selectableShown = computed(() => shown.value.filter(u => !isProtectedUser(u)));
      const allSelected = computed(() => selectableShown.value.length > 0 && selectableShown.value.every(u => d.selection.indexOf(u.username) >= 0));
      const selection = computed({
        get: () => d.list.filter(u => !isProtectedUser(u) && d.selection.indexOf(u.username) >= 0),
        set: v => { d.selection = v.filter(x => !isProtectedUser(x)).map(x => x.username); }
      });
      function toggleSelectAll(checked) {
        const names = selectableShown.value.map(u => u.username);
        if (checked) d.selection = Array.from(new Set(d.selection.concat(names)));
        else d.selection = d.selection.filter(name => names.indexOf(name) < 0);
      }
      function isRowPending(u, action) { return !!rowPending[u.username + ":" + action]; }
      function isUserBusy(u) {
        const prefix = u.username + ":";
        return Object.keys(rowPending).some(key => key.indexOf(prefix) === 0);
      }
      function syncUserFlag(username, field, value) {
        [R.store.userList, R.store.userManagerList].forEach(list => {
          if (!Array.isArray(list)) return;
          const row = list.find(item => item && item.username === username);
          if (row) row[field] = value;
        });
      }
      function open() { d.page = 1; refreshUsers(); }
      function bookCount(u) {
        const bs = (R.store.shelfBooks || []);
        return bs.length;
      }
      function toggleSort(field) {
        if (d.sortField !== field) { d.sortField = field; d.sortOrder = "asc"; }
        else d.sortOrder = d.sortOrder === "asc" ? "desc" : "asc";
      }
      async function toggleUserFlag(u, field, val) {
        const key = u.username + ":" + field;
        if (rowPending[key]) return;
        const previous = !!u[field];
        u[field] = !!val;
        rowPending[key] = true;
        try {
          await R.http.post("/updateUser", { username: u.username, [field]: !!val }, {}, { silent: true });
          syncUserFlag(u.username, field, !!val);
          R.toast("修改成功", "success");
        } catch (e) {
          u[field] = previous;
          R.toast("修改失败：" + R.errText(e), "error");
        } finally {
          delete rowPending[key];
        }
      }
      async function clearInactive() {
        if (bulkPending.value) return;
        const v = await R.prompt("请输入需要清理的未登录天数", "清理不活跃用户", "31");
        if (v === false || v === null || v === undefined) return;
        if (!String(v).trim()) { R.toast("天数不能为空", "error"); return; }
        const inactiveDay = Number(v);
        if (isNaN(inactiveDay)) { R.toast("天数必须是数字", "error"); return; }
        if (!Number.isFinite(inactiveDay) || !Number.isInteger(inactiveDay) || inactiveDay <= 0) {
          R.toast("清理天数必须是大于 0 的整数", "error");
          return;
        }
        bulkPending.value = "clear";
        try {
          const res = await R.http.post("/clearInactiveUsers", { inactiveDay }, {}, { timeout: 0, silent: true });
          R.toast("清理不活跃用户成功", "success");
          const arr = Array.isArray(res && res.data) ? applyUserList(res.data) : await refreshUsers();
          d.selection = d.selection.filter(name => arr.some(user => user.username === name));
        } catch (e) { R.toast("清理失败：" + R.errText(e), "error"); }
        finally { bulkPending.value = ""; }
      }
      async function deleteUsers() {
        if (bulkPending.value) return;
        if (!selection.value.length) { R.toast("请选择需要删除的用户", "info"); return; }
        const names = selection.value.map(x => x.username);
        const ok = await R.confirm({ title: "删除用户", message: "确认要删除所选择的用户吗？", confirmText: "删除", danger: true });
        if (!ok) return;
        bulkPending.value = "delete";
        try {
          const res = await R.http.post("/deleteUsers", names, {}, { timeout: 0, silent: true });
          R.toast("删除用户成功", "success");
          d.selection = d.selection.filter(name => names.indexOf(name) < 0);
          if (Array.isArray(res && res.data)) applyUserList(res.data);
          else await refreshUsers();
        } catch (e) { R.toast("删除失败：" + R.errText(e), "error"); }
        finally { bulkPending.value = ""; }
      }
      async function deleteUserBookSource() {
        if (bulkPending.value) return;
        if (!selection.value.length) { R.toast("请选择需要删除书源的用户", "info"); return; }
        const names = selection.value.map(x => x.username);
        const ok = await R.confirm({ title: "删除用户书源", message: "确认要删除所选择的用户书源吗？", confirmText: "删除", danger: true });
        if (!ok) return;
        bulkPending.value = "bookSource";
        try {
          await R.http.post("/deleteUserBookSource", names, {}, { silent: true });
          R.toast("操作成功", "success");
        } catch (e) { R.toast("操作失败：" + R.errText(e), "error"); }
        finally { bulkPending.value = ""; }
      }
      function editUser(u) { R.openAddUser(u); }
      function addUser() { R.openAddUser(null); }
      async function setDefault(u) {
        if (isRowPending(u, "default")) return;
        const ok = await R.confirm({ title: "设为默认书源", message: "确认要将用户 " + u.username + " 的书源设为默认书源（新用户有效）吗？", confirmText: "设置" });
        if (!ok) return;
        rowPending[u.username + ":default"] = true;
        try {
          await R.http.post("/setAsDefaultBookSources", { username: u.username }, {}, { silent: true });
          R.toast("设置成功", "success");
        } catch (e) { R.toast("设置失败：" + R.errText(e), "error"); }
        finally { delete rowPending[u.username + ":default"]; }
      }
      async function resetPassword(u) {
        if (isRowPending(u, "password")) return;
        const pw = await R.prompt("请输入新密码", "重置密码", "", { inputType: "password", confirmText: "重置" });
        if (pw === false || pw === null || pw === undefined) return;
        if (!pw) { R.toast("密码不能为空", "error"); return; }
        rowPending[u.username + ":password"] = true;
        try {
          await R.http.post("/resetPassword", { username: u.username, password: pw }, {}, { silent: true });
          R.toast("重置密码成功", "success");
        } catch (e) { R.toast("重置密码失败：" + R.errText(e), "error"); }
        finally { delete rowPending[u.username + ":password"]; }
      }
      function fmt(ts) { return ts ? R.fmtTime(ts) : ""; }
      onMounted(() => {});
      return { d, shown, filtered, pages, selection, selectableShown, allSelected, bulkPending, rowPending, currentUsername, isProtectedUser, isRowPending, isUserBusy, toggleSelectAll, toggleUserFlag, open, refreshUsers, toggleSort, clearInactive, deleteUsers, deleteUserBookSource, editUser, addUser, setDefault, resetPassword, fmt, bookCount };
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" title="用户管理" xwide panel-class="user-manage-modal">
      <div class="toolbar">
        <input class="input small filter-input" v-model="d.keyword" placeholder="搜索用户名" aria-label="搜索用户名" :disabled="!!bulkPending" />
        <button class="btn ghost small" @click="addUser" :disabled="!!bulkPending">新增用户</button>
        <button class="btn ghost small" @click="clearInactive" :disabled="!!bulkPending">{{ bulkPending === 'clear' ? '清理中…' : '清理不活跃用户' }}</button>
        <span class="spacer"></span>
        <button class="btn ghost small" @click="deleteUserBookSource" :disabled="!!bulkPending || !selection.length">{{ bulkPending === 'bookSource' ? '删除中…' : '删除用户书源 (' + selection.length + ')' }}</button>
        <button class="btn danger small" @click="deleteUsers" :disabled="!!bulkPending || !selection.length">{{ bulkPending === 'delete' ? '删除中…' : '删除用户 (' + selection.length + ')' }}</button>
      </div>
      <div class="fm-table-wrap um-table-wrap" role="region" aria-label="用户列表" tabindex="0">
        <table class="fm-table um-table">
          <thead><tr>
            <th scope="col" style="width:32px" aria-label="选择"><input type="checkbox" aria-label="全选当前页用户" :disabled="!selectableShown.length || !!bulkPending" :checked="allSelected" :indeterminate.prop="selection.length > 0 && !allSelected" @change="toggleSelectAll($event.target.checked)" /></th>
            <th scope="col" class="sort-th" :aria-sort="d.sortField === 'username' ? (d.sortOrder === 'asc' ? 'ascending' : 'descending') : 'none'">
              <button type="button" class="sort-btn" @click="toggleSort('username')">用户名 <span class="sort-indicator" aria-hidden="true">{{ d.sortField === 'username' ? (d.sortOrder === 'asc' ? '↑' : '↓') : '↕' }}</span></button>
            </th>
            <th scope="col">WebDAV</th><th scope="col">本地书仓</th><th scope="col">编辑书源</th><th scope="col">编辑RSS</th><th scope="col">上限</th>
            <th scope="col" class="sort-th" :aria-sort="d.sortField === 'lastLoginAt' ? (d.sortOrder === 'asc' ? 'ascending' : 'descending') : 'none'">
              <button type="button" class="sort-btn" @click="toggleSort('lastLoginAt')">最近登录 <span class="sort-indicator" aria-hidden="true">{{ d.sortField === 'lastLoginAt' ? (d.sortOrder === 'asc' ? '↑' : '↓') : '↕' }}</span></button>
            </th>
            <th scope="col" style="width:230px">操作</th>
          </tr></thead>
          <tbody>
            <tr v-for="u in shown" :key="u.username">
              <td><input type="checkbox" :value="u.username" v-model="d.selection" :disabled="isProtectedUser(u) || !!bulkPending" :aria-label="'选择用户 ' + u.username" :title="isProtectedUser(u) ? (u.username === 'default' ? '默认用户不能删除' : '当前登录用户不能删除') : ''" /></td>
              <td>{{ u.username }}</td>
              <td><input type="checkbox" :checked="!!u.enableWebdav" :disabled="!!bulkPending || isRowPending(u, 'enableWebdav')" :aria-label="'用户 ' + u.username + ' 启用 WebDAV'" @change="toggleUserFlag(u, 'enableWebdav', $event.target.checked)" /></td>
              <td><input type="checkbox" :checked="!!u.enableLocalStore" :disabled="!!bulkPending || isRowPending(u, 'enableLocalStore')" :aria-label="'用户 ' + u.username + ' 启用本地书仓'" @change="toggleUserFlag(u, 'enableLocalStore', $event.target.checked)" /></td>
              <td>{{ u.enableBookSource === false ? '否' : '是' }}</td>
              <td>{{ u.enableRssSource === false ? '否' : '是' }}</td>
              <td class="muted small">书 {{ u.bookLimit === undefined ? '-' : u.bookLimit }} / 源 {{ u.bookSourceLimit === undefined ? '-' : u.bookSourceLimit }}</td>
              <td class="muted small">{{ fmt(u.lastLoginAt) }}</td>
              <td class="fm-ops-cell">
                <div class="fm-ops">
                  <button class="btn ghost small" :disabled="!!bulkPending || isUserBusy(u)" :aria-label="'编辑用户 ' + u.username" @click="editUser(u)">编辑</button>
                  <button class="btn ghost small" :disabled="u.username === 'default' || !!bulkPending || isUserBusy(u)" :aria-label="'将用户 ' + u.username + ' 的书源设为默认'" @click="setDefault(u)">设为默认书源</button>
                  <button class="btn ghost small" :disabled="u.username === 'default' || !!bulkPending || isRowPending(u, 'password')" :aria-label="'重置用户 ' + u.username + ' 的密码'" :title="u.username === 'default' ? '默认用户不能重置密码' : ''" @click="resetPassword(u)">{{ isRowPending(u, 'password') ? '重置中…' : '重置密码' }}</button>
                </div>
              </td>
            </tr>
            <tr v-if="!shown.length"><td colspan="9"><r-empty title="没有用户" /></td></tr>
          </tbody>
        </table>
      </div>
      <div class="toolbar pager">
        <span class="muted small">共 {{ filtered.length }} 位用户</span>
        <span class="spacer"></span>
        <button class="btn ghost small" :disabled="!!bulkPending || d.page<=1" @click="d.page--">上一页</button>
        <span class="small">{{ d.page }} / {{ pages }}</span>
        <button class="btn ghost small" :disabled="!!bulkPending || d.page>=pages" @click="d.page++">下一页</button>
      </div>
    </r-modal>`
  };

  R.openUserManage = function () {
    dlgUser.show = true;
    dlgUser.keyword = "";
    dlgUser.selection = [];
    dlgUser.page = 1;
    refreshUsers();
  };

  /* ============ 授权管理（RL2 离线许可证） ============ */
  const LICENSE_TABS = ["overview", "binding", "limits", "features", "defaults", "raw"];
  const dlgLicense = R.dlg.license = reactive({
    show: false, loading: false, error: "", busy: "", tab: "overview",
    status: null, updatedAt: 0
  });

  R.licTime = function (ts, emptyText) {
    if (ts === null || ts === undefined || ts === "" || Number(ts) === 0) return emptyText || "—";
    const n = Number(ts);
    if (!isFinite(n)) return String(ts);
    const d = new Date(n);
    if (isNaN(d.getTime())) return String(ts);
    const p = x => String(x).padStart(2, "0");
    return d.getFullYear() + "-" + p(d.getMonth() + 1) + "-" + p(d.getDate()) + " " + p(d.getHours()) + ":" + p(d.getMinutes()) + ":" + p(d.getSeconds());
  };

  function licDuration(seconds) {
    const n = Number(seconds);
    if (!isFinite(n) || n < 0) return "—";
    const total = Math.floor(n);
    const d = Math.floor(total / 86400), h = Math.floor((total % 86400) / 3600), m = Math.floor((total % 3600) / 60), s = total % 60;
    const parts = [];
    if (d > 0) parts.push(d + " 天");
    if (h > 0) parts.push(h + " 小时");
    if (m > 0 && parts.length < 2) parts.push(m + " 分");
    if (s > 0 && parts.length < 2) parts.push(s + " 秒");
    return parts.length ? parts.join(" ") : "0 秒";
  }

  const LICENSE_LIMIT_FIELDS = [
    { key: "userMaxLimit", label: "用户数上限", unit: "人", zero: "不限", desc: "允许创建的用户总数；未授权基线固定最多 15 人" },
    { key: "userBookLimit", label: "单用户书籍上限", unit: "本", zero: "不限", desc: "每个用户书架最多可保存的书籍数" },
    { key: "userBookSourceLimit", label: "单用户书源上限", unit: "条", zero: "不限", desc: "每个用户可保存的书源数量" },
    { key: "rssSourceLimit", label: "单用户 RSS 源上限", unit: "个", zero: "不限", desc: "每个用户可添加的 RSS 订阅源数量" },
    { key: "bookGroupLimit", label: "自定义书籍分组上限", unit: "个", zero: "不限", desc: "不含系统内置分组" },
    { key: "replaceRuleLimit", label: "替换净化规则上限", unit: "条", zero: "不限", desc: "替换净化规则总数" },
    { key: "httpTtsLimit", label: "HTTP TTS 配置上限", unit: "个", zero: "不限", desc: "自定义 HTTP 朗读接口数量" },
    { key: "bookmarkLimit", label: "书签数量上限", unit: "条", zero: "不限", desc: "用户保存的书签总数" },
    { key: "maxUploadSizeMb", label: "单次上传大小上限", unit: "MB", zero: "不限", desc: "书籍文件与普通文件上传的单次大小限制" },
    { key: "maxStorageMb", label: "存储空间上限", unit: "MB", zero: "不限", desc: "上传与文件写入的目录容量限制" },
    { key: "maxSearchResults", label: "搜索结果上限", unit: "条", zero: "不限", desc: "单次搜索 / 书内搜索最多返回的结果数" },
    { key: "searchConcurrency", label: "搜索并发上限", unit: "路", zero: "默认", desc: "并行请求书源的协程数上限" },
    { key: "shelfRefreshConcurrency", label: "书架刷新并发上限", unit: "路", zero: "默认 16", desc: "一次刷新书架时并行的书籍数" },
    { key: "cacheBookConcurrency", label: "服务端缓存并发上限", unit: "路", zero: "默认", desc: "缓存章节正文时的并行章节数" },
    { key: "webdavBackupRetention", label: "WebDAV 备份保留份数", unit: "份", zero: "不自动清理", desc: "保留最新 N 份 backupYYYY-MM-DD.zip，其余自动删除" },
    { key: "maxTtsCharsPerDay", label: "每日朗读字数上限", unit: "字", zero: "不限", desc: "按用户与主机每日累计的朗读文本字数" },
    { key: "maxApiRequestsPerMinute", label: "每分钟 API 请求上限", unit: "次", zero: "不限", desc: "按用户与主机累计的每分钟 /reader3 请求次数" },
    { key: "maxSessionsPerUser", label: "单用户会话上限", unit: "个", zero: "不限", desc: "登录时裁剪超出数量的旧访问令牌" }
  ];

  const LICENSE_FEATURE_FIELDS = [
    { key: "simpleWeb", label: "简易网页版 / Kindle", desc: "允许访问 /simple-web 轻量阅读端" },
    { key: "multiUser", label: "多用户", desc: "关闭时无论上限多少都只允许 1 个用户" },
    { key: "userManagement", label: "用户管理", desc: "新增、编辑、删除与清理用户" },
    { key: "allowSelfRegistration", label: "自助注册", desc: "允许未存在的用户自助创建账号" },
    { key: "inviteRequired", label: "注册需邀请码", desc: "注册时必须校验部署配置的邀请码" },
    { key: "openApi", label: "开放 API 令牌", desc: "允许仅凭 accessToken 访问接口（无会话 Cookie）" },
    { key: "bookSource", label: "书源管理", desc: "读取、保存、删除与同步书源" },
    { key: "bookSourceDebug", label: "书源调试", desc: "调试书源搜索与解析规则" },
    { key: "bookSourceSubscription", label: "远程书源订阅", desc: "从远程链接订阅并导入书源" },
    { key: "rssSource", label: "RSS 订阅源", desc: "RSS 源管理与文章读取" },
    { key: "search", label: "书籍搜索", desc: "单源搜索、全源搜索与 SSE 搜索" },
    { key: "explore", label: "发现 / 探索", desc: "书源发现页与分类浏览" },
    { key: "changeSource", label: "换源", desc: "换源查找、目录刷新与切换" },
    { key: "bookSearchContent", label: "书内搜索", desc: "按关键词检索书籍正文" },
    { key: "coverProxy", label: "封面代理", desc: "服务端代理抓取远程封面" },
    { key: "localBook", label: "本地书籍", desc: "本地书籍导入预览、目录与阅读" },
    { key: "localImport", label: "本地书籍导入", desc: "上传导入本地 TXT/EPUB/PDF/CBZ/UMD" },
    { key: "fileManager", label: "文件管理", desc: "用户数据目录浏览与增删改" },
    { key: "storageManager", label: "存储管理", desc: "浏览 storage 目录（需管理密码）" },
    { key: "localStore", label: "本地书仓", desc: "本地书仓目录与权限" },
    { key: "webdav", label: "WebDAV", desc: "WebDAV 协议读写用户书仓" },
    { key: "webdavBackup", label: "WebDAV 备份", desc: "把用户数据打包备份到 WebDAV" },
    { key: "localBackup", label: "本地备份与恢复", desc: "下载数据备份 ZIP 与从 ZIP 恢复" },
    { key: "autoBackup", label: "自动备份", desc: "定时任务自动生成备份" },
    { key: "mongoBackup", label: "MongoDB 备份", desc: "备份到 MongoDB 与从 MongoDB 恢复" },
    { key: "bookGroups", label: "书籍分组", desc: "新增、排序与批量调整书籍分组" },
    { key: "bookmarks", label: "书签", desc: "阅读书签的增删改查" },
    { key: "replaceRules", label: "替换净化规则", desc: "正文替换净化规则管理" },
    { key: "serverCache", label: "服务端缓存", desc: "在服务器缓存章节正文与图片" },
    { key: "exportTxt", label: "TXT 导出", desc: "把书籍导出为 TXT" },
    { key: "exportEpub", label: "EPUB 导出", desc: "把书籍导出为 EPUB" },
    { key: "formatTxt", label: "TXT / UMD 格式", desc: "导入与解析 TXT、UMD 本地书" },
    { key: "formatEpub", label: "EPUB 格式", desc: "导入与解析 EPUB 本地书" },
    { key: "formatPdf", label: "PDF 格式", desc: "导入与解析 PDF 本地书" },
    { key: "formatCbz", label: "CBZ 漫画格式", desc: "导入与解析 CBZ 本地漫画" },
    { key: "formatAudio", label: "音频书籍", desc: "保存与播放 type=1 音频书" },
    { key: "formatVideo", label: "视频书籍", desc: "保存与播放 type=4 视频书" },
    { key: "tts", label: "朗读总开关", desc: "关闭后所有朗读引擎均不可用" },
    { key: "ttsEdge", label: "Edge 朗读", desc: "type=edge 的系统朗读" },
    { key: "ttsCn", label: "中文在线朗读", desc: "type=textToSpeechCn 云端朗读" },
    { key: "ttsHttp", label: "HTTP TTS 朗读", desc: "自定义 HTTP TTS 引擎与配置管理" },
    { key: "remoteWebview", label: "远程 WebView", desc: "远程渲染服务与实时直通 WebSocket" },
    { key: "autoShelfUpdate", label: "自动更新书架", desc: "定时刷新书架章节缓存任务" },
    { key: "autoSourceSubUpdate", label: "自动更新订阅书源", desc: "定时同步远程书源订阅任务" }
  ];

  const LICENSE_DEFAULT_FIELDS = [
    { key: "defaultUserEnableWebdav", label: "新用户默认开启 WebDAV", kind: "bool", desc: "创建新用户时的默认 enable_webdav" },
    { key: "defaultUserEnableLocalStore", label: "新用户默认开启本地书仓", kind: "bool", desc: "创建新用户时的默认 enable_local_store" },
    { key: "defaultUserEnableBookSource", label: "新用户默认开启书源", kind: "bool", desc: "创建新用户时的默认 enable_book_source" },
    { key: "defaultUserEnableRssSource", label: "新用户默认开启 RSS", kind: "bool", desc: "创建新用户时的默认 enable_rss_source" },
    { key: "defaultUserBookLimit", label: "新用户默认书籍上限", kind: "number", unit: "本", desc: "创建新用户时的 book_limit" },
    { key: "defaultUserBookSourceLimit", label: "新用户默认书源上限", kind: "number", unit: "条", desc: "创建新用户时的 book_source_limit" },
    { key: "minPasswordLength", label: "密码最短长度", kind: "number", unit: "位", desc: "注册与修改密码时的最小长度" }
  ];

  const LICENSE_STATUS_META = {
    missing: { label: "未安装许可证", tone: "muted" },
    valid: { label: "许可证有效", tone: "ok" },
    invalid_signature: { label: "签名校验失败", tone: "bad" },
    invalid_format: { label: "令牌格式错误", tone: "bad" },
    invalid_payload: { label: "字段不合法", tone: "bad" },
    invalid_binding: { label: "实例绑定不一致", tone: "bad" },
    legacy: { label: "旧格式已停用", tone: "bad" },
    unknown_key: { label: "未知签发密钥", tone: "bad" },
    expired: { label: "许可证已过期", tone: "warn" },
    not_yet_valid: { label: "许可证尚未生效", tone: "warn" },
    host_mismatch: { label: "当前主机未授权", tone: "warn" },
    device_mismatch: { label: "当前设备未绑定", tone: "warn" },
    device_key_error: { label: "设备密钥异常", tone: "bad" },
    client_too_old: { label: "客户端版本过低", tone: "warn" }
  };

  C["dlg-license"] = {
    name: "dlg-license",
    setup() {
      const d = dlgLicense;
      const status = computed(() => d.status || null);
      const policy = computed(() => (status.value && status.value.policy) || {});
      const license = computed(() => (status.value && status.value.license) || null);
      const effectiveDoc = computed(() => license.value || policy.value || {});
      const isBaseline = computed(() => !status.value || !status.value.licensed);
      const statusMeta = computed(() => {
        const s = status.value;
        if (!s) return { label: "未知状态", tone: "muted" };
        if (s.licensed && s.inGrace) return { label: "许可证到期 · 宽限期内", tone: "warn" };
        if (s.licensed && s.renewalDue) return { label: "许可证有效 · 即将到期", tone: "warn" };
        if (s.licensed) return { label: "许可证有效", tone: "ok" };
        return LICENSE_STATUS_META[s.status] || { label: s.status || "状态未知", tone: "warn" };
      });
      const rawJson = computed(() => {
        try { return JSON.stringify(d.status || {}, null, 2); } catch (e) { return String(d.status); }
      });

      const overviewRows = computed(() => {
        const s = status.value || {};
        const doc = effectiveDoc.value;
        return [
          { key: "v", label: "协议版本", value: doc.v === undefined ? "—" : String(doc.v) },
          { key: "id", label: "许可证 ID", value: doc.id || "—", mono: !!doc.id },
          { key: "keyId", label: "签发密钥 ID", value: s.keyId || "—", mono: !!s.keyId },
          { key: "type", label: "许可证类型", value: doc.type || "—" },
          { key: "displayName", label: "显示名称", value: doc.displayName || "—" },
          { key: "issuer", label: "签发方", value: doc.issuer || "—" },
          { key: "subject", label: "授权对象", value: doc.subject || "—" },
          { key: "email", label: "联系邮箱", value: doc.email || "—" },
          { key: "orderId", label: "订单号", value: doc.orderId || "—", mono: !!doc.orderId },
          { key: "issuedAt", label: "签发时间", value: R.licTime(doc.issuedAt, "—") },
          { key: "notBefore", label: "生效时间", value: R.licTime(doc.notBefore, "立即生效") },
          { key: "expiresAt", label: "过期时间", value: R.licTime(doc.expiresAt, "永久有效") },
          { key: "graceSeconds", label: "到期宽限", value: doc.graceSeconds ? doc.graceSeconds + " 秒（" + licDuration(doc.graceSeconds) + "）" : "0 秒（无宽限）" },
          { key: "renewalReminderDays", label: "续期提醒", value: (doc.renewalReminderDays === undefined ? "—" : doc.renewalReminderDays + " 天") },
          { key: "renewalUrl", label: "续期链接", value: doc.renewalUrl || "—", link: doc.renewalUrl || "", mono: !!doc.renewalUrl },
          { key: "minClientVersion", label: "最低客户端版本", value: doc.minClientVersion || "不限" },
          { key: "deploymentId", label: "部署标识", value: doc.deploymentId || "—", mono: !!doc.deploymentId }
        ];
      });

      const bindingRows = computed(() => {
        const s = status.value || {};
        const doc = effectiveDoc.value;
        const list = v => Array.isArray(v) ? v : (v ? [v] : []);
        const hosts = list(doc.hosts);
        const devices = list(doc.deviceKeys);
        const origins = list(doc.allowedOrigins);
        const ips = list(doc.allowedIps);
        return [
          { key: "hosts", label: "授权主机", chips: hosts.length ? hosts.map(h => h === "*" ? "不限（*）" : h) : ["不限"], hint: "请求 Host 必须匹配其中之一" },
          { key: "deviceKeys", label: "绑定设备指纹", chips: devices.length ? devices.map(k => k === "*" ? "任意设备（*）" : k) : ["未绑定"], hint: "离线设备指纹必须出现在列表中" },
          { key: "instances", label: "允许设备实例数", value: Number(doc.instances) > 0 ? doc.instances + " 个" : "不限", hint: "绑定的设备数量不得超过该值（0 表示不限）" },
          { key: "allowedOrigins", label: "允许的 Origin", chips: origins.length ? origins.map(o => o === "*" ? "不限（*）" : o) : ["HTTP 不额外限制", "WebSocket 仅同源"], hint: "HTTP API 留空不额外限制；远程 WebView 实时代理留空仍只允许同源，只有显式 * 才完全放行" },
          { key: "allowedIps", label: "允许的 IP / CIDR", chips: ips.length ? ips.map(i => i === "*" ? "不限（*）" : i) : ["不限（未限制）"], hint: "远程访问 IP 校验，支持 CIDR" },
          { key: "requireHttps", label: "强制 HTTPS", value: doc.requireHttps ? "是" : "否", hint: "开启后非 HTTPS 请求返回 426" },
          { key: "host", label: "当前请求主机", value: (s.host || "—") + (s.host ? (s.hostValid ? "（已授权）" : "（未授权）") : ""), hint: "本次读取状态时的 Host" },
          { key: "currentDeviceId", label: "本机设备指纹", value: s.currentDeviceId || "—", mono: !!s.currentDeviceId, hint: s.deviceValid ? "已绑定到当前许可证" : "未绑定到当前许可证" },
          { key: "deviceValid", label: "设备校验", value: s.deviceError || s.deviceKeyError ? ("异常：" + (s.deviceError || s.deviceKeyError)) : (s.deviceValid ? "通过" : "未通过"), hint: "依据本机 Ed25519 设备公钥计算" }
        ];
      });

      const limitItems = computed(() => LICENSE_LIMIT_FIELDS.map(item => {
        const v = policy.value[item.key];
        let display = "—";
        if (v !== undefined && v !== null) {
          const n = Number(v);
          display = n === 0 ? item.zero : String(n);
        }
        return Object.assign({}, item, { display: display });
      }));

      const featureItems = computed(() => {
        const map = policy.value.features || {};
        return LICENSE_FEATURE_FIELDS.map(item => Object.assign({}, item, {
          enabled: map[item.key] !== false
        }));
      });
      const enabledFeatureCount = computed(() => featureItems.value.filter(it => it.enabled).length);

      const defaultPolicyItems = computed(() => LICENSE_DEFAULT_FIELDS.map(item => {
        const v = policy.value[item.key];
        let display = "—";
        if (v !== undefined && v !== null) {
          if (item.kind === "bool") display = v ? "开启" : "关闭";
          else display = String(v) + (item.unit ? " " + item.unit : "");
        }
        return Object.assign({}, item, { display: display });
      }));

      const metadataText = computed(() => {
        try { return JSON.stringify(effectiveDoc.value.metadata || {}, null, 2); } catch (e) { return "{}"; }
      });
      const hasMetadata = computed(() => {
        const m = effectiveDoc.value.metadata;
        return !!(m && typeof m === "object" && Object.keys(m).length);
      });

      async function load() {
        if (d.loading || d.busy) return;
        d.loading = true;
        d.error = "";
        try {
          const res = await R.http.get("/license/status", {}, { silent: true });
          if (res && res.data) {
            d.status = res.data;
            d.updatedAt = Date.now();
          }
        } catch (e) {
          d.error = R.errText(e);
          if (!d.status) R.toast("获取许可证状态失败：" + d.error, "error");
        } finally {
          d.loading = false;
        }
      }

      function openImport() {
        R.openEditor(
          "导入 RL2 离线许可证",
          "",
          async function (content, close) {
            const token = String(content || "").trim();
            if (!token) throw new Error("请输入许可证令牌");
            const res = await R.http.post("/license/import", { content: token }, {}, { silent: true, freshAdmin: true });
            if (res && res.data) d.status = res.data;
            d.error = "";
            d.tab = "overview";
            d.updatedAt = Date.now();
            close();
            R.toast((res && res.errorMsg) || "许可证已更新并生效", "success");
          },
          function (content) {
            const token = String(content || "").trim();
            if (!token) return "请输入许可证令牌";
            if (!/^RL2\./.test(token)) return "这不是 RL2 许可证令牌，请粘贴完整令牌";
            return "";
          },
          { jsonMode: false, confirmText: "导入", placeholder: "粘贴 RL2. 开头的完整离线许可证令牌" }
        );
      }

      async function removeLicense() {
        if (d.busy) return;
        const ok = await R.confirm({
          title: "移除许可证",
          message: "移除后将立即回到未授权公共基线：全部功能仍可用，但最多 15 位用户，配额按公共基线执行。确认移除当前许可证？",
          confirmText: "移除许可证",
          danger: true
        });
        if (!ok) return;
        d.busy = "remove";
        try {
          const res = await R.http.post("/license/remove", {}, {}, { silent: true, freshAdmin: true });
          if (res && res.data) d.status = res.data;
          d.error = "";
          d.tab = "overview";
          d.updatedAt = Date.now();
          R.toast((res && res.errorMsg) || "许可证已移除", "success");
        } catch (e) {
          if (!(e && e.cancelled)) R.toast("移除许可证失败：" + R.errText(e), "error");
        } finally {
          d.busy = "";
        }
      }

      async function copyDevice() {
        const id = status.value && status.value.currentDeviceId;
        if (!id) return;
        try {
          if (navigator.clipboard && navigator.clipboard.writeText) {
            await navigator.clipboard.writeText(id);
          } else {
            const ta = document.createElement("textarea");
            ta.value = id;
            ta.style.position = "fixed";
            ta.style.opacity = "0";
            document.body.appendChild(ta);
            ta.select();
            document.execCommand("copy");
            ta.remove();
          }
          R.toast("设备指纹已复制", "success");
        } catch (e) {
          R.toast("复制失败，请手动选择设备指纹", "error");
        }
      }
      function onLicenseTabKey(e) {
        const key = e.key;
        if (["ArrowLeft", "ArrowRight", "Home", "End"].indexOf(key) < 0) return;
        const current = Math.max(0, LICENSE_TABS.indexOf(d.tab));
        let next = current;
        if (key === "Home") next = 0;
        else if (key === "End") next = LICENSE_TABS.length - 1;
        else if (key === "ArrowLeft") next = (current - 1 + LICENSE_TABS.length) % LICENSE_TABS.length;
        else next = (current + 1) % LICENSE_TABS.length;
        e.preventDefault();
        d.tab = LICENSE_TABS[next];
        const tabs = e.currentTarget ? Array.from(e.currentTarget.querySelectorAll('[role="tab"]')) : [];
        if (tabs[next]) tabs[next].focus();
      }

      return {
        d, status, policy, license, effectiveDoc, isBaseline, statusMeta, rawJson,
        overviewRows, bindingRows, limitItems, featureItems, enabledFeatureCount,
        defaultPolicyItems, metadataText, hasMetadata, licDuration, licTime: R.licTime,
        load, openImport, removeLicense, copyDevice, onLicenseTabKey
      };
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" title="授权管理" xwide panel-class="license-modal">
      <div class="lic-wrap">
        <div v-if="d.error && status" class="lic-inline-error" role="alert">
          <span>刷新许可证状态失败：{{ d.error }}（当前显示上次读取结果）</span>
          <button class="btn ghost small" type="button" :disabled="d.loading || !!d.busy" @click="load">重试</button>
        </div>
        <div v-if="d.loading && !status" class="lic-state-box">
          <r-loading text="正在读取许可证状态…" />
        </div>
        <div v-else-if="d.error && !status" class="lic-state-box lic-state-bad" role="alert">
          <div class="lic-state-title">无法读取许可证状态</div>
          <div class="small muted">{{ d.error }}</div>
          <div class="lic-state-actions"><button class="btn primary" type="button" @click="load">重试</button></div>
        </div>
        <template v-else-if="status">
          <section class="lic-hero" :class="'lic-tone-' + statusMeta.tone">
            <div class="lic-hero-main">
              <div class="lic-hero-badge">{{ statusMeta.label }}</div>
              <div class="lic-hero-title">{{ effectiveDoc.displayName || (isBaseline ? '未授权公共基线' : '许可证') }}</div>
              <div class="lic-hero-msg">{{ status.message }}</div>
              <div class="lic-hero-meta small">
                <span>当前策略：{{ isBaseline ? '未授权公共基线（受限）' : '许可证生效策略' }}</span>
                <span v-if="status.keyId">密钥 ID：<span class="mono">{{ status.keyId }}</span></span>
                <span v-if="status.renewalDue">即将到期 · 剩余 {{ status.daysRemaining }} 天</span>
              </div>
            </div>
            <div class="lic-hero-side">
              <div v-if="status.currentDeviceId" class="lic-device">
                <div class="lic-device-label small muted">本机设备指纹</div>
                <div class="lic-device-id mono">{{ status.currentDeviceId }}</div>
                <button class="btn ghost small" type="button" @click="copyDevice">复制设备指纹</button>
              </div>
              <div v-if="status.licensed && status.daysRemaining >= 0" class="lic-days">
                <span class="lic-days-num">{{ status.daysRemaining }}</span>
                <span class="lic-days-unit">天后到期</span>
              </div>
              <div v-else-if="status.licensed" class="lic-days"><span class="lic-days-unit">永久有效</span></div>
              <a v-if="status.renewalDue && status.renewalUrl" class="btn ghost small" :href="status.renewalUrl" target="_blank" rel="noopener noreferrer">前往续期</a>
            </div>
          </section>

          <nav class="lic-tabs" role="tablist" aria-label="许可证信息分组" @keydown="onLicenseTabKey">
            <button id="lic-tab-overview" type="button" role="tab" aria-controls="lic-panel" :aria-selected="d.tab === 'overview' ? 'true' : 'false'" :tabindex="d.tab === 'overview' ? 0 : -1" class="lic-tab" :class="{active: d.tab === 'overview'}" @click="d.tab = 'overview'">概览</button>
            <button id="lic-tab-binding" type="button" role="tab" aria-controls="lic-panel" :aria-selected="d.tab === 'binding' ? 'true' : 'false'" :tabindex="d.tab === 'binding' ? 0 : -1" class="lic-tab" :class="{active: d.tab === 'binding'}" @click="d.tab = 'binding'">绑定与访问</button>
            <button id="lic-tab-limits" type="button" role="tab" aria-controls="lic-panel" :aria-selected="d.tab === 'limits' ? 'true' : 'false'" :tabindex="d.tab === 'limits' ? 0 : -1" class="lic-tab" :class="{active: d.tab === 'limits'}" @click="d.tab = 'limits'">配额 <span class="lic-tab-num">{{ limitItems.length }}</span></button>
            <button id="lic-tab-features" type="button" role="tab" aria-controls="lic-panel" :aria-selected="d.tab === 'features' ? 'true' : 'false'" :tabindex="d.tab === 'features' ? 0 : -1" class="lic-tab" :class="{active: d.tab === 'features'}" @click="d.tab = 'features'">功能 <span class="lic-tab-num">{{ enabledFeatureCount }}/{{ featureItems.length }}</span></button>
            <button id="lic-tab-defaults" type="button" role="tab" aria-controls="lic-panel" :aria-selected="d.tab === 'defaults' ? 'true' : 'false'" :tabindex="d.tab === 'defaults' ? 0 : -1" class="lic-tab" :class="{active: d.tab === 'defaults'}" @click="d.tab = 'defaults'">默认策略 <span class="lic-tab-num">{{ defaultPolicyItems.length }}</span></button>
            <button id="lic-tab-raw" type="button" role="tab" aria-controls="lic-panel" :aria-selected="d.tab === 'raw' ? 'true' : 'false'" :tabindex="d.tab === 'raw' ? 0 : -1" class="lic-tab" :class="{active: d.tab === 'raw'}" @click="d.tab = 'raw'">原始数据</button>
          </nav>

          <div id="lic-panel" class="lic-panel" role="tabpanel" :aria-labelledby="'lic-tab-' + d.tab">
            <template v-if="d.tab === 'overview'">
              <div class="lic-section-head">
                <h4>{{ license ? '许可证字段' : '当前生效策略（未授权公共基线）' }}</h4>
                <span class="small muted">{{ license ? '全部身份、时间与有效期字段' : '未安装有效许可证时，以下为实际执行的公共基线字段' }}</span>
              </div>
              <div class="lic-kv-grid">
                <div v-for="row in overviewRows" :key="row.key" class="lic-kv">
                  <div class="lic-kv-k"><span>{{ row.label }}</span><code class="lic-key">{{ row.key }}</code></div>
                  <div class="lic-kv-v" :class="{mono: row.mono}">
                    <a v-if="row.link" :href="row.link" target="_blank" rel="noopener noreferrer">{{ row.value }}</a>
                    <template v-else>{{ row.value }}</template>
                  </div>
                </div>
              </div>
              <div class="lic-field-block">
                <div class="lic-kv-k"><span>备注</span><code class="lic-key">notes</code></div>
                <div class="lic-notes">{{ effectiveDoc.notes || '（无备注）' }}</div>
              </div>
              <div class="lic-field-block">
                <div class="lic-kv-k"><span>扩展元数据</span><code class="lic-key">metadata</code></div>
                <pre class="lic-json mono">{{ metadataText }}</pre>
              </div>
              <div class="lic-field-row">
                <span class="small muted">验证状态：{{ status.verified ? '签名验证通过' : '未验证' }}</span>
                <span class="small muted">令牌来源：{{ status.source }}</span>
                <span class="small muted">剩余有效时间：{{ status.expiresInSeconds > 0 ? licDuration(status.expiresInSeconds) : (status.licensed ? '永久 / 不适用' : '—') }}</span>
                <span v-if="status.inGrace" class="small muted">宽限期剩余：{{ licDuration(status.graceRemainingSeconds) }}</span>
                <span v-if="status.license" class="small muted">读取时间：{{ licTime(d.updatedAt) }}</span>
              </div>
            </template>

            <template v-else-if="d.tab === 'binding'">
              <div class="lic-section-head">
                <h4>绑定与访问控制</h4>
                <span class="small muted">主机、设备指纹、实例数、来源与 HTTPS 约束</span>
              </div>
              <div class="lic-binding-list">
                <div v-for="row in bindingRows" :key="row.key" class="lic-binding-row">
                  <div class="lic-binding-label"><span>{{ row.label }}</span><code class="lic-key">{{ row.key }}</code></div>
                  <div class="lic-binding-value">
                    <div v-if="row.chips" class="lic-chips">
                      <span v-for="(chip, ci) in row.chips" :key="ci" class="lic-chip mono">{{ chip }}</span>
                    </div>
                    <div v-else class="lic-binding-text" :class="{mono: row.mono}">{{ row.value }}</div>
                    <div class="small muted">{{ row.hint }}</div>
                  </div>
                </div>
              </div>
            </template>

            <template v-else-if="d.tab === 'limits'">
              <div class="lic-section-head">
                <h4>配额与并发限制</h4>
                <span class="small muted">0 表示不限或使用默认值，具体语义见每项说明</span>
              </div>
              <div class="lic-metric-grid">
                <div v-for="it in limitItems" :key="it.key" class="lic-metric">
                  <div class="lic-metric-head"><span class="lic-metric-label">{{ it.label }}</span><code class="lic-key">{{ it.key }}</code></div>
                  <div class="lic-metric-value">{{ it.display }}<span v-if="it.display !== it.zero && it.display !== '—'" class="lic-unit"> {{ it.unit }}</span></div>
                  <div class="small muted">{{ it.desc }}</div>
                </div>
              </div>
            </template>

            <template v-else-if="d.tab === 'features'">
              <div class="lic-section-head">
                <h4>功能开关</h4>
                <span class="small muted">已开启 {{ enabledFeatureCount }} / {{ featureItems.length }} 项；显示值为当前实际生效策略</span>
              </div>
              <div class="lic-feature-grid">
                <div v-for="it in featureItems" :key="it.key" class="lic-feature" :class="{off: !it.enabled}">
                  <div class="lic-feature-head">
                    <span class="lic-feature-label">{{ it.label }}</span>
                    <span class="lic-pill" :class="it.enabled ? 'on' : 'off'">{{ it.enabled ? '开启' : '关闭' }}</span>
                  </div>
                  <code class="lic-key">{{ it.key }}</code>
                  <div class="small muted">{{ it.desc }}</div>
                </div>
              </div>
            </template>

            <template v-else-if="d.tab === 'defaults'">
              <div class="lic-section-head">
                <h4>新用户默认策略</h4>
                <span class="small muted">创建或注册新用户时写入的默认权限与配额</span>
              </div>
              <div class="lic-default-list">
                <div v-for="it in defaultPolicyItems" :key="it.key" class="lic-default-row">
                  <div class="lic-default-label"><span>{{ it.label }}</span><code class="lic-key">{{ it.key }}</code></div>
                  <div class="lic-default-value">{{ it.display }}</div>
                  <div class="small muted lic-default-desc">{{ it.desc }}</div>
                </div>
              </div>
            </template>

            <template v-else>
              <div class="lic-section-head">
                <h4>原始状态 JSON</h4>
                <span class="small muted">/license/status 返回的完整字段（含 policy 与 license）</span>
              </div>
              <pre class="lic-json lic-json-full mono">{{ rawJson }}</pre>
            </template>
          </div>
        </template>
      </div>
      <template #footer>
        <button class="btn ghost" type="button" :disabled="d.loading || !!d.busy" @click="load">{{ d.loading ? '读取中…' : '刷新状态' }}</button>
        <span class="spacer"></span>
        <button v-if="status && status.license" class="btn ghost danger" type="button" :disabled="!!d.busy" @click="removeLicense">{{ d.busy === 'remove' ? '移除中…' : '移除许可证' }}</button>
        <button class="btn primary" type="button" :disabled="!!d.busy" @click="openImport">导入许可证</button>
        <button class="btn ghost" type="button" :disabled="!!d.busy" @click="d.show = false">关闭</button>
      </template>
    </r-modal>`
  };

  R.openLicense = function () {
    dlgLicense.show = true;
    dlgLicense.tab = "overview";
    C["dlg-license"].setup().load();
  };
  R.openUserManageDialogFor = async function (user) { R.openAddUser(user); };
})();
