/* Reader 新前端 · 书架视图与书籍相关弹窗 */
(function () {
  "use strict";
  const R = window.R;
  R.dlg = R.dlg || Vue.reactive({});
  const C = R.components;

  /* ---------- 分组位掩码工具 ---------- */
  R.groupMask = function (ids) {
    let mask = 0n;
    try {
      (ids || []).forEach(function (id) { mask = mask | BigInt(Number(id) || 0); });
      if (mask <= 9007199254740991n) return Number(mask);
      return mask.toString();
    } catch (e) {
      return (ids || []).reduce(function (a, b) { return a | (Number(b) || 0); }, 0);
    }
  };
  R.bookInGroupMask = function (book, gid) {
    try {
      return (BigInt(Number(book.group) || 0) & BigInt(Number(gid) || 0)) !== 0n;
    } catch (e) {
      return ((Number(book.group) || 0) & (Number(gid) || 0)) !== 0;
    }
  };
  R.isLocalBook = function (b) {
    const u = String(b.bookUrl || "");
    return b.origin === "loc_book" || /^storage[\\/]/i.test(u) || /^(file|content|local)/i.test(u);
  };
  R.isAudioBook = function (b) { return !!b && Number(b.type) === 1; };
  R.groupBookFilter = function (book, gid) {
    gid = Number(gid);
    if (gid === -1) return true;
    if (gid === -2) return R.isLocalBook(book);
    if (gid === -3) return R.isAudioBook(book);
    if (gid === -4) return !(Number(book.group) || 0);
    if (gid === -5) return !!(book.lastReadError || book.lastCheckError);
    return R.bookInGroupMask(book, gid);
  };
  R.customGroups = function () {
    return (R.store.bookGroups || []).filter(function (g) { return Number(g.groupId) > 0; }).sort(function (a, b) { return (a.order || 0) - (b.order || 0); });
  };
  R.displayGroups = function () {
    const list = (R.store.bookGroups || []).filter(function (g) { return g.show !== false; });
    return list.length ? list.slice().sort(function (a, b) { return (a.order || 0) - (b.order || 0); }) : R.BUILTIN_GROUPS;
  };
  R.bookGroupNames = function (book) {
    const out = [];
    R.customGroups().forEach(function (g) { if (R.bookInGroupMask(book, g.groupId)) out.push(g.groupName); });
    return out;
  };
  function dispatchBookEvent(book, event, result) {
    if (!book || R.isLocalBook(book) || !book.bookUrl) return;
    R.dispatchSourceEvent(book, event, null, result);
  }
  function dispatchShelfRefreshEvent(event) {
    const origins = [];
    (R.store.shelfBooks || []).forEach(function (b) {
      if (!b || R.isLocalBook(b)) return;
      const origin = String((b && b.origin) || "").trim();
      if (origin && origins.indexOf(origin) < 0) {
        origins.push(origin);
      }
    });
    origins.forEach(function (origin) {
      R.dispatchSourceEvent({ bookSourceUrl: origin }, event, null, null);
    });
  }

  /* ---------- 书架 ---------- */
  C["app-shelf"] = {
    data() { return { editMode: false, selected: [], keyword: "", refreshing: false, updatingBooks: false, bookFilter: "" }; },
    computed: {
      st() { return R.store; },
      groups() {
        const custom = R.displayGroups().filter(g => Number(g.groupId) > 0);
        const all = { groupId: -1, groupName: "全部", order: -10, show: true };
        const extras = (R.BUILTIN_GROUPS || []).filter(g => {
          const id = Number(g.groupId);
          return id !== -1 && g.show !== false && this.countIn(id) > 0;
        });
        return [all].concat(custom, extras).filter((g, i, arr) =>
          arr.findIndex(x => Number(x.groupId) === Number(g.groupId)) === i
        );
      },
      currentGid() { return Number(this.st.shelfConfig.showBookGroup) || -1; },
      books() {
        let list = this.st.shelfBooks.slice();
        const kw = (this.editMode ? this.bookFilter : this.keyword).trim().toLowerCase();
        if (kw) list = list.filter(function (b) { return ((b.name || "") + " " + (b.author || "")).toLowerCase().indexOf(kw) >= 0; });
        list = list.filter((b) => R.groupBookFilter(b, this.currentGid));
        const order = this.st.shelfConfig.bookOrder;
        list.sort(function (a, b) {
          if (order === "latestChapterTime") return (b.latestChapterTime || 0) - (a.latestChapterTime || 0);
          if (order === "lastCheckTime") return (b.lastCheckTime || 0) - (a.lastCheckTime || 0);
          if (order === "name") return String(a.name || "").localeCompare(String(b.name || ""), "zh");
          if (order === "author") return String(a.author || "").localeCompare(String(b.author || ""), "zh");
          if (order === "customOrder") return (a.order || 0) - (b.order || 0);
          return (b.durChapterTime || 0) - (a.durChapterTime || 0);
        });
        return list;
      },
      viewCate() { return this.st.shelfConfig.viewCate === "list" ? "list" : "grid"; },
      viewStyle() {
        const m = /^column-(\d+)$/.exec(String(this.st.shelfConfig.viewCate || ""));
        if (!m) return {};
        const n = Number(m[1]);
        return { "--shelf-grid": n < 10 ? "repeat(" + n + ", minmax(0, 1fr))" : "repeat(auto-fill, minmax(" + n + "px, 1fr))" };
      },
      allChecked() { return this.books.length > 0 && this.books.every((b) => this.selected.includes(b.bookUrl)); }
    },
    watch: {
      currentGid() { this.selected = []; },
      editMode() { this.selected = []; }
    },
    methods: {
      coverSrc(b) { return R.coverImageUrl(b.customCoverUrl || b.coverUrl || "", false, b); },
      countIn(gid) { return this.st.shelfBooks.filter(function (b) { return R.groupBookFilter(b, gid); }).length; },
      open(b) {
        if (this.editMode) { this.toggleSelect(b); return; }
        R.openReader(b);
      },
      toggleSelect(b) {
        const i = this.selected.indexOf(b.bookUrl);
        if (i >= 0) this.selected.splice(i, 1); else this.selected.push(b.bookUrl);
      },
      selectAll() {
        if (this.allChecked) this.selected = [];
        else this.selected = this.books.map(function (b) { return b.bookUrl; });
      },
      setGroup(gid) { this.st.shelfConfig.showBookGroup = gid; R.persistShelfConfig(); },
      setView(v) {
        const cur = String(this.st.shelfConfig.viewCate || "list");
        if (v === "list") this.st.shelfConfig.viewCate = "list";
        else this.st.shelfConfig.viewCate = /^column-\d+$/.test(cur) ? cur : "column-150";
        R.persistShelfConfig();
      },
      setOrder(e) { this.st.shelfConfig.bookOrder = e.target.value; R.persistShelfConfig(); },
      async refresh() {
        if (this.refreshing) return;
        this.refreshing = true;
        try {
          const ok = await R.loadBookshelf(false);
          if (ok !== false) R.toast("书架已刷新", "success");
          else R.toast("后端未就绪，现显示缓存书架", "info");
        } catch (e) {
          R.toast("刷新失败：" + R.errText(e), "error");
        } finally { this.refreshing = false; }
      },
      async checkBookUpdates() {
        if (this.updatingBooks) return;
        this.updatingBooks = true;
        R.toast("正在检查全部书籍更新，可能需要一会儿…", "info");
        dispatchShelfRefreshEvent("startShelfRefresh");
        try {
          const ok = await R.loadBookshelf(true);
          if (ok !== false) R.toast("书籍更新检查完成", "success");
          else R.toast("更新检查未完成，已保留当前书架", "info");
        } catch (e) {
          R.toast("检查更新失败：" + R.errText(e), "error");
        } finally { this.updatingBooks = false; }
        dispatchShelfRefreshEvent("endShelfRefresh");
      },
      async removeSelected() {
        if (!this.selected.length) return;
        const ok = await R.confirm("确认把选中的 " + this.selected.length + " 本书移出书架吗?（不会删除服务端缓存与书源）", "移出书架", { danger: true, confirmText: "移出" });
        if (!ok) return;
        let failed = 0;
        const urls = this.selected.slice();
        for (const url of urls) {
          const book = this.st.shelfBooks.find(function (b) { return b.bookUrl === url; });
          if (!book) continue;
          try {
            await R.http.post("/deleteBook", book, {}, { silent: true });
            dispatchBookEvent(book, "delBookShelf");
          }
          catch (e) { failed++; }
        }
        this.selected = [];
        this.editMode = false;
        await R.loadBookshelf(false);
        R.toast(failed ? "已处理，失败 " + failed + " 本" : "已移出书架", failed ? "error" : "success");
      },
      async setGroupSelected() {
        if (!this.selected.length) return;
        const groups = R.customGroups();
        if (!groups.length) { R.toast("还没有自定义分组，请先到「书籍分组管理」里新建", "error"); return; }
        R.openGroupSet(
          { bookUrl: "__MULTI__", name: "选中的 " + this.selected.length + " 本书", multi: true },
          () => this.onBookGroupSaved()
        );
      },
      openInfo(b) { R.openBookInfo(b); },
      async onBookGroupSaved() {
        if (R.dlg.groupSet && R.dlg.groupSet.multi) {
          const ids = R.dlg.groupSet.savedIds || [];
          let failed = 0;
          for (const url of this.selected) {
            try { await R.http.post("/saveBookGroupId", { bookUrl: url, groupId: R.groupMask(ids) }, {}, { silent: true }); }
            catch (e) { failed++; }
          }
          await R.loadBookshelf(false);
          this.selected = [];
          R.toast(failed ? "分组已处理，失败 " + failed + " 本" : "已设置分组", failed ? "error" : "success");
        }
      },
      authorLine(b) {
        const out = [];
        const a = String(b.author || "").trim();
        const on = String(b.originName || "").trim();
        const isPath = !!a && (/[\\/]/.test(a) || /\.(txt|epub|mobi|azw3|fb2|cbz|pdf)$/i.test(a));
        const originIsPath = /[\\/]/.test(on) || /^storage[\\/]/i.test(on);
        if (a && !isPath && a.length <= 24) out.push(a);
        const nonHttp = !/^https?:/i.test(String(b.bookUrl || ""));
        const local = isPath || originIsPath || (R.isLocalBook && R.isLocalBook(b)) || (nonHttp && !b.originName);
        if (local) {
          const src = String(isPath ? a : (b.author || b.bookUrl || b.tocUrl || b.name || ""));
          const m = src.match(/\.([a-z0-9]{2,5})(?:$|[?#])/i) || String(b.bookUrl || "").match(/\.([a-z0-9]{2,5})(?:$|[?#])/i);
          if (!out.length || out[0] !== (m ? "本地 · " + m[1].toUpperCase() : "本地书籍")) out.push(m ? "本地 · " + m[1].toUpperCase() : "本地书籍");
        } else {
          const o = on.split("##")[0].trim();
          if (o && !/[\\/]/.test(o) && o.length <= 24) out.push(o);
        }
        return out.join(" · ") || "来源未知";
      },
      progressText(b) {
        if (b.durChapterTitle) return "读到 " + b.durChapterTitle;
        if (b.latestChapterTitle) return b.latestChapterTitle;
        return "还没开始读";
      },
      progressPct(b) { return R.bookProgressPct(b); },
      errorLabel(b) {
        if (!b) return "";
        if (b.lastCheckError) return "更新异常";
        if (b.lastReadError) return "读取异常";
        return "";
      }
    },
    template: `
    <section class="view shelf-view">
      <header class="view-head">
        <div class="head-line">
          <h1 class="view-title">书架 <span class="count-pill">{{ st.shelfBooks.length }}</span></h1>
          <div class="head-actions">
            <button v-if="!editMode" class="btn ghost small" type="button" @click="refresh" :disabled="refreshing">
              <r-icon name="refresh" :size="15"/><span>{{ refreshing ? '刷新中…' : '刷新' }}</span>
            </button>
            <button v-if="!editMode" class="btn ghost small" type="button" @click="checkBookUpdates" :disabled="updatingBooks" aria-label="检查全部书籍更新" title="联网检查全部书籍更新，可能较慢">
              <r-icon name="refresh" :size="15"/><span>{{ updatingBooks ? '检查中…' : '检查更新' }}</span>
            </button>
            <button class="btn ghost small" type="button" :aria-label="editMode ? '完成编辑' : '管理书架'" @click="editMode = !editMode"><r-icon :name="editMode ? 'check' : 'settings'" :size="15" /><span>{{ editMode ? '完成' : '管理' }}</span></button>
          </div>
        </div>
        <div class="toolbar" v-if="!editMode">
          <div class="group-tabs" role="tablist" aria-label="书籍分组">
            <button v-for="g in groups" :key="g.groupId" type="button" role="tab" :aria-selected="currentGid === Number(g.groupId)" class="group-tab" :class="{ active: currentGid === Number(g.groupId) }" @click="setGroup(Number(g.groupId))">{{ g.groupName }}<span class="tab-n">{{ countIn(g.groupId) }}</span></button>
          </div>
          <div class="tool-right">
            <input class="input small filter-input" v-model="keyword" placeholder="筛选书架…" aria-label="筛选书架" />
            <div class="seg" role="group" aria-label="视图切换">
              <button type="button" :class="{active: viewCate==='list'}" @click="setView('list')" title="列表视图"><r-icon name="list" :size="15"/></button>
              <button type="button" :class="{active: viewCate==='grid'}" @click="setView('grid')" title="网格视图"><r-icon name="grid" :size="15"/></button>
            </div>
            <select class="select small" :value="st.shelfConfig.bookOrder" @change="setOrder" aria-label="排序">
              <option value="durChapterTime">最近阅读</option>
              <option value="lastCheckTime">最近检查</option>
              <option value="latestChapterTime">最近更新</option>
              <option value="name">书名</option>
              <option value="author">作者</option>
              <option value="customOrder">自定义排序</option>
            </select>
          </div>
        </div>
        <div class="toolbar edit-toolbar" v-else>
          <input class="input small filter-input" v-model="bookFilter" placeholder="搜索书名/作者…" aria-label="搜索书架" />
          <button class="btn ghost small" type="button" @click="selectAll">{{ allChecked ? '取消全选' : '全选' }}</button>
          <span class="edit-count">已选 {{ selected.length }} 本</span>
          <div class="spacer"></div>
          <button class="btn ghost small" type="button" @click="setGroupSelected" :disabled="!selected.length">设置分组</button>
          <button class="btn danger small" type="button" @click="removeSelected" :disabled="!selected.length">移出书架</button>
        </div>
      </header>

      <div v-if="!st.shelfBooks.length" class="empty-wrap">
        <r-empty title="书架还是空的" hint="按书名搜索网络书源，或者导入本地 TXT / EPUB 文件。">
          <button class="btn primary" @click="R.go('/search')">去搜索</button>
          <button class="btn ghost" @click="R.pickLocalBooks()">导入本地书籍</button>
        </r-empty>
      </div>
      <div v-else-if="!books.length" class="empty-wrap">
        <r-empty :title="keyword ? '没有匹配「' + keyword + '」的书' : '这个分组里还没有书'" hint="换个分组看看，或清除筛选条件。">
          <button class="btn ghost" v-if="keyword" @click="keyword = ''">清除筛选</button>
        </r-empty>
      </div>

      <div v-else class="book-zone" :class="viewCate" :style="viewStyle">
        <template v-if="viewCate === 'list'">
          <article v-for="b in books" :key="b.bookUrl" class="shelf-row" :class="{ selected: editMode && selected.includes(b.bookUrl) }" @click="open(b)" tabindex="0" @keydown.enter.self="open(b)" @keydown.space.self.prevent="open(b)">
            <span v-if="editMode" class="sel-box" :class="{on: selected.includes(b.bookUrl)}"><r-icon v-if="selected.includes(b.bookUrl)" name="check" :size="14"/></span>
            <div class="row-cover"><r-cover :book="b" /></div>
            <div class="row-main">
              <div class="row-title-line">
                <h2 class="row-title" :title="b.name">{{ b.name }}</h2>
                <span v-if="errorLabel(b)" class="row-badge tag-error" :title="b.lastCheckError || b.lastReadError">{{ errorLabel(b) }}</span>
                <span v-for="(gn, gi) in R.bookGroupNames(b).slice(0, 2)" :key="gi" class="row-group-chip">{{ gn }}</span>
              </div>
              <p class="row-author" :title="(authorLine(b) || '') + (b.durChapterTitle || b.latestChapterTitle ? ' · ' + (b.durChapterTitle || b.latestChapterTitle) : '')">{{ authorLine(b) }}<template v-if="b.durChapterTitle || b.latestChapterTitle"> · {{ b.durChapterTitle || b.latestChapterTitle }}</template></p>
            </div>
            <div class="row-side">
              <div class="row-side-prog" v-if="progressPct(b) !== null">
                <div class="row-pct-line"><span class="row-pct">{{ progressPct(b) }}%</span><span class="row-time" v-if="b.durChapterTime">{{ R.relTime(b.durChapterTime) }}</span></div>
                <div class="row-bar" aria-hidden="true"><i :style="{ width: progressPct(b) + '%' }"></i></div>
              </div>
              <span class="row-time row-time-solo" v-else-if="b.durChapterTime">{{ R.relTime(b.durChapterTime) }}</span>
              <button v-if="!editMode" class="icon-btn row-more" type="button" title="书籍详情" aria-label="书籍详情" @click.stop="openInfo(b)"><r-icon name="more" :size="18"/></button>
            </div>
          </article>
        </template>
        <template v-else>
          <article v-for="b in books" :key="b.bookUrl" class="shelf-card" :class="{ selected: editMode && selected.includes(b.bookUrl) }" @click="open(b)" tabindex="0" @keydown.enter.self="open(b)" @keydown.space.self.prevent="open(b)">
            <span v-if="editMode" class="sel-box card-sel" :class="{on: selected.includes(b.bookUrl)}"><r-icon v-if="selected.includes(b.bookUrl)" name="check" :size="14"/></span>
            <div class="card-cover-wrap">
              <r-cover :book="b" />
              <span v-if="progressPct(b) !== null" class="card-prog-bar" aria-hidden="true"><i :style="{ width: progressPct(b) + '%' }"></i></span>
              <button v-if="!editMode" class="icon-btn card-more" type="button" title="书籍详情" aria-label="书籍详情" @click.stop="openInfo(b)"><r-icon name="more" :size="16"/></button>
            </div>
            <h2 class="card-title" :title="b.name">{{ b.name }}</h2>
            <p class="card-author" :title="authorLine(b)">{{ authorLine(b) }}</p>
            <p class="card-progress" v-if="b.durChapterTitle || b.latestChapterTitle" :title="b.durChapterTitle || b.latestChapterTitle">{{ b.durChapterTitle || b.latestChapterTitle }}</p>
            <p class="card-error" v-if="errorLabel(b)" :title="b.lastCheckError || b.lastReadError">{{ errorLabel(b) }}</p>
          </article>
        </template>
        <button v-if="!editMode" class="add-card" type="button" @click="R.pickLocalBooks()"><r-icon name="plus" :size="22"/><span>导入本地书</span></button>
      </div>
    </section>`
  };

  /* ---------- 书籍详情 ---------- */
  const dlgBook = R.dlg.bookInfo = Vue.reactive({ show: false, book: null, canUpdateSaving: false });
  R.openBookInfo = function (book) {
    if (!book) return;
    const latest = R.store.shelfBooks.find(function (b) { return b.bookUrl === book.bookUrl; });
    dlgBook.book = Object.assign({}, book, latest || {});
    dlgBook.show = true;
  };
  C["dlg-book-info"] = {
    data() {
      return { customPressTimer: null, customLongPressFired: false };
    },
    computed: {
      d: () => dlgBook,
      inShelf() { return !!(this.d.book && R.store.shelfBooks.some((b) => b.bookUrl === this.d.book.bookUrl)); },
      trackingEnabled() { return !this.d.book || this.d.book.canUpdate !== false; },
      customButtonSource() {
        const b = this.d.book;
        if (!b || R.isLocalBook(b)) return null;
        const origin = String(b.origin || b.bookSourceUrl || "").trim();
        if (!origin) return null;
        return (R.store.bookSources || []).find(function (s) {
          return s && s.bookSourceUrl === origin;
        }) || null;
      },
      canCustomButton() {
        return !!(this.customButtonSource && this.customButtonSource.customButton);
      },
      pct() { return R.bookProgressPct(this.d.book); }
    },
    methods: {
      read() {
        const b = this.d.book;
        dlgBook.show = false;
        if (!this.inShelf) { this.addAndRead(b); return; }
        R.openReader(b);
      },
      async addAndRead(b) {
        try {
          const res = await R.http.post("/saveBook", b, {}, { silent: true });
          const saved = (res && res.data) || b;
          R.saveBookToShelfCache(saved);
          dispatchBookEvent(saved, "addBookShelf");
          await R.loadBookshelf(false);
          R.openReader(b);
        } catch (e) { R.toast("加入书架失败：" + R.errText(e), "error"); }
      },
      async addOnly() {
        try {
          const res = await R.http.post("/saveBook", this.d.book, {}, { silent: true });
          const saved = (res && res.data) || this.d.book;
          R.saveBookToShelfCache(saved);
          dispatchBookEvent(saved, "addBookShelf");
          await R.loadBookshelf(false);
          R.toast("已加入书架", "success");
          dlgBook.show = false;
        } catch (e) { R.toast("加入书架失败：" + R.errText(e), "error"); }
      },
      edit() { const b = this.d.book; dlgBook.show = false; R.openBookForm(b, false, () => {}); },
      config() { const b = this.d.book; dlgBook.show = false; R.openBookConfig(b); },
      setGroup() { const b = this.d.book; R.openGroupSet(b); },
      cover() { const b = this.d.book; R.openBookCover(b); },
      async triggerCustomButton(longPress) {
        const b = this.d.book;
        if (!b) return;
        const source = this.customButtonSource;
        const res = await R.dispatchSourceEvent(
          b,
          longPress ? "longClickCustomButton" : "clickCustomButton",
          null,
          null
        );
        if (res && res.ran) {
          R.toast(longPress ? "已执行书源长按操作" : "已执行书源操作", "success");
        } else if (res && res.ran === false) {
          R.toast(source && source.eventListener ? "书源未配置回调脚本" : "书源未启用事件监听", "info");
        }
      },
      onCustomPointerDown(ev) {
        if (!ev || ev.pointerType === "mouse") return;
        this.customLongPressFired = false;
        clearTimeout(this.customPressTimer);
        this.customPressTimer = setTimeout(() => {
          this.customLongPressFired = true;
          this.triggerCustomButton(true);
        }, 650);
      },
      onCustomPointerUp() {
        clearTimeout(this.customPressTimer);
        this.customPressTimer = null;
      },
      onCustomClick() {
        if (this.customLongPressFired) {
          this.customLongPressFired = false;
          return;
        }
        this.triggerCustomButton(false);
      },
      async copyBookUrl() {
        const b = this.d.book;
        if (!b) return;
        if (await R.copyText(b.bookUrl, "书籍链接已复制")) dispatchBookEvent(b, "clickCopyBookUrl", b.bookUrl);
      },
      async copyTocUrl() {
        const b = this.d.book;
        if (!b) return;
        const toc = String(b.tocUrl || b.bookUrl || "").trim();
        if (await R.copyText(toc, "目录链接已复制")) dispatchBookEvent(b, "clickCopyTocUrl", toc);
      },
      async toggleTracking(enabled) {
        if (!this.d.book || this.d.canUpdateSaving) return;
        const previous = this.d.book.canUpdate !== false;
        const next = Object.assign({}, this.d.book, { canUpdate: !!enabled });
        this.d.canUpdateSaving = true;
        this.d.book = next;
        try {
          const res = await R.http.post("/saveBook", next, {}, { silent: true });
          const saved = (res && res.data) || next;
          const merged = Object.assign({}, next, saved);
          this.d.book = merged;
          R.saveBookToShelfCache(merged);
          R.toast(merged.canUpdate === false ? "已暂停追更" : "已开启追更", "success");
        } catch (e) {
          this.d.book = Object.assign({}, this.d.book, { canUpdate: previous });
          R.toast("保存追更设置失败：" + R.errText(e), "error");
        } finally {
          this.d.canUpdateSaving = false;
        }
      },
      async refreshLocal() {
        try {
          await R.http.post("/refreshLocalBook", { bookUrl: this.d.book.bookUrl }, {}, {});
          R.toast("已刷新本地书籍", "success");
          await R.loadBookshelf(false);
        } catch (e) {}
      },
      async remove() {
        const b = this.d.book;
        const ok = await R.confirm("确认把《" + b.name + "》移出书架吗?", "移出书架", { danger: true, confirmText: "移出" });
        if (!ok) return;
        try {
          await R.http.post("/deleteBook", b, {}, {});
          dispatchBookEvent(b, "delBookShelf");
          await R.loadBookshelf(false);
          dlgBook.show = false;
          R.toast("已移出书架", "success");
        } catch (e) {}
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" :title="d.book ? d.book.name : '书籍详情'" wide panel-class="book-info-modal">
      <div v-if="d.book" class="book-info">
        <div class="book-info-left">
          <r-cover :book="d.book" big />
          <button class="btn ghost small bi-cover-btn" type="button" @click="cover">修改封面</button>
          <div v-if="inShelf" class="bi-tracking">
            <label class="bi-track-toggle">
              <input type="checkbox" aria-label="追更" :checked="trackingEnabled" :disabled="d.canUpdateSaving" @change="toggleTracking($event.target.checked)" />
              <span>{{ trackingEnabled ? '追更开启' : '追更暂停' }}</span>
            </label>
          </div>
        </div>
        <div class="book-info-main">
          <p class="bi-author"><strong class="bi-author-name">{{ d.book.author || '佚名' }}</strong><span class="bi-kind-text" v-if="d.book.kind && R.bookGroupNames(d.book).indexOf(d.book.kind) < 0">· {{ d.book.kind }}</span><span class="bi-group-tag" v-for="g in R.bookGroupNames(d.book)" :key="g">{{ g }}</span></p>
          <div class="bi-progress" v-if="d.book.durChapterTitle || d.book.latestChapterTitle">
            <div class="bi-progress-top"><span class="bi-progress-label">{{ d.book.durChapterTitle ? '阅读进度' : '最新进度' }}</span><span class="bi-progress-pct" v-if="pct !== null">{{ pct }}%</span></div>
            <div class="bi-progress-ch ellipsis" :title="d.book.durChapterTitle || d.book.latestChapterTitle">{{ d.book.durChapterTitle || d.book.latestChapterTitle }}</div>
            <div class="bi-prog-track" v-if="pct !== null" aria-hidden="true"><i :style="{ width: pct + '%' }"></i></div>
            <div class="bi-progress-sub muted small" v-if="d.book.durChapterTime">{{ R.relTime(d.book.durChapterTime) }}<template v-if="d.book.latestChapterTitle && d.book.durChapterTitle && d.book.latestChapterTitle !== d.book.durChapterTitle"> · 最新：{{ d.book.latestChapterTitle }}</template></div>
          </div>
          <dl class="bi-meta">
            <div class="bi-kv" v-if="d.book.originName || d.book.origin"><dt>来源</dt><dd class="ellipsis" :title="d.book.originName || d.book.origin">{{ d.book.originName || d.book.origin }}</dd></div>
            <div class="bi-kv" v-if="d.book.totalChapterNum"><dt>章节数</dt><dd>{{ d.book.totalChapterNum }} 章</dd></div>
            <div class="bi-kv" v-if="Number(d.book.wordCount) > 0"><dt>字数</dt><dd>{{ d.book.wordCount }}</dd></div>
            <div class="bi-kv bi-kv-wide"><dt>书链</dt><dd class="bi-url-row"><span class="mono ellipsis" :title="d.book.bookUrl">{{ d.book.bookUrl }}</span><button class="icon-btn bi-inline-btn" type="button" title="复制书链" aria-label="复制书链" @click="copyBookUrl"><r-icon name="link" :size="14"/></button></dd></div>
          </dl>
          <div class="bi-error" v-if="d.book.lastCheckError || d.book.lastReadError" role="alert" aria-label="书籍错误提示">
            <strong>这本书遇到了问题</strong>
            <p v-if="d.book.lastCheckError"><span>更新错误</span>{{ d.book.lastCheckError }}</p>
            <p v-if="d.book.lastReadError"><span>读取错误</span>{{ d.book.lastReadError }}</p>
          </div>
          <div class="bi-intro" v-if="d.book.intro" tabindex="0" role="region" aria-label="书籍简介">{{ d.book.intro }}</div>
        </div>
      </div>
      <template #footer>
        <div class="bi-foot">
          <div class="bi-foot-tools">
            <button class="btn ghost small" v-if="inShelf && R.isLocalBook(d.book)" @click="refreshLocal">刷新本地</button>
            <button class="btn ghost small" v-if="inShelf && canCustomButton" type="button"
              @click="onCustomClick" @contextmenu.prevent="triggerCustomButton(true)"
              @pointerdown="onCustomPointerDown" @pointerup="onCustomPointerUp" @pointercancel="onCustomPointerUp"
              title="点击执行书源定制按钮，右键或长按执行长按事件">定制按钮</button>
            <button class="btn ghost small" v-if="inShelf" @click="config">阅读配置</button>
            <button class="btn ghost small" v-if="inShelf" @click="setGroup">设置分组</button>
            <button class="btn ghost small" v-if="inShelf" @click="edit">编辑</button>
          </div>
          <div class="bi-foot-side">
            <button class="btn ghost small bi-remove-btn" v-if="inShelf" type="button" @click="remove" title="移出书架" aria-label="移出书架"><r-icon name="trash" :size="15"/></button>
            <button class="btn ghost" v-if="!inShelf" @click="addOnly">加入书架</button>
            <button class="btn primary bi-read-btn" @click="read">{{ inShelf ? '继续阅读' : '加入并阅读' }}</button>
          </div>
        </div>
      </template>
    </r-modal>`
  };

  /* ---------- 书籍编辑 / 手动添加 ---------- */
  const dlgForm = R.dlg.bookForm = Vue.reactive({ show: false, isNew: true, multi: false, onDone: null, book: {}, groupIds: [], saving: false });
  R.openBookForm = function (book, isNew, onDone) {
    dlgForm.book = Object.assign({
      name: "", author: "", bookUrl: "", tocUrl: "", origin: "", originName: "", coverUrl: "", kind: "", intro: "", type: 0, group: 0, charset: "", customCoverUrl: ""
    }, R.clone(book || {}));
    const g = dlgForm.book.group;
    dlgForm.groupIds = R.customGroups().filter(function (cg) { return R.bookInGroupMask({ group: g }, cg.groupId); }).map(function (cg) { return cg.groupId; });
    dlgForm.isNew = !!isNew;
    dlgForm.onDone = onDone || null;
    dlgForm.show = true;
  };
  C["dlg-book-form"] = {
    computed: {
      d: () => dlgForm,
      groups() { return R.customGroups(); },
      title() { return this.d.isNew ? (this.d.book.bookUrl ? "加入书架" : "手动添加书籍") : "编辑书籍"; }
    },
    methods: {
      save() {
        if (this.d.saving) return;
        const b = Object.assign({}, this.d.book, { group: R.groupMask(this.d.groupIds) });
        if (!String(b.name || "").trim()) { R.toast("书名不能为空", "error"); return; }
        if (!String(b.bookUrl || "").trim()) { R.toast("书籍链接不能为空", "error"); return; }
        this.d.saving = true;
        R.http.post("/saveBook", b, {}, {}).then((res) => {
          if (res.isSuccess) {
            const saved = res.data || b;
            if (dlgForm.isNew) dispatchBookEvent(saved, "addBookShelf");
            R.toast("保存成功", "success");
            dlgForm.show = false;
            R.loadBookshelf(false).catch(function () {});
            if (dlgForm.onDone) { try { dlgForm.onDone(saved); } catch (e) {} }
          }
        }).catch(function () {}).finally(function () { dlgForm.saving = false; });
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" :title="title" wide panel-class="book-form-modal">
      <div class="form-grid">
        <label class="field"><span>书名</span><input class="input" v-model="d.book.name" /></label>
        <label class="field"><span>作者</span><input class="input" v-model="d.book.author" /></label>
        <label class="field span2"><span>书籍链接</span><input class="input mono" v-model="d.book.bookUrl" placeholder="书源里的详情页链接" /></label>
        <label class="field"><span>目录链接</span><input class="input mono" v-model="d.book.tocUrl" /></label>
        <label class="field"><span>书源链接</span><input class="input mono" v-model="d.book.origin" /></label>
        <label class="field"><span>书源名称</span><input class="input" v-model="d.book.originName" /></label>
        <label class="field"><span>分类</span><input class="input" v-model="d.book.kind" /></label>
        <label class="field span2"><span>封面地址</span><input class="input mono" v-model="d.book.coverUrl" /></label>
        <div class="field span2"><span>分组</span>
          <div class="check-list" v-if="groups.length">
            <label class="check-line" v-for="g in groups" :key="g.groupId"><input type="checkbox" :value="g.groupId" v-model="d.groupIds" /> <span>{{ g.groupName }}</span></label>
          </div>
          <span class="muted" v-else>还没有自定义分组</span>
        </div>
        <label class="field span2"><span>简介</span><textarea class="input" rows="3" v-model="d.book.intro"></textarea></label>
      </div>
      <template #footer>
        <button class="btn ghost" :disabled="d.saving" @click="d.show = false">取消</button>
        <button class="btn primary" :disabled="d.saving" @click="save">{{ d.saving ? '保存中…' : '保存' }}</button>
      </template>
    </r-modal>`
  };

  /* ---------- 书籍单独配置 ---------- */
  const PDF_IMAGE_WIDTHS = [750, 800, 850, 900, 950, 1000, 1100, 1200, 1300, 1400, 1500, 1600];
  function configBookExt(book) {
    const name = String((book && book.originName) || "").split(/[?#]/)[0].toLowerCase();
    const match = /\.([a-z0-9]+)$/.exec(name);
    return match ? match[1] : "";
  }
  function configBookKind(book) {
    const ext = configBookExt(book);
    if (ext === "pdf") return "pdf";
    if (R.isLocalBook(book) && ext === "epub") return "epub";
    if (R.isLocalBook(book) && ext === "txt") return "txt";
    return "other";
  }
  function bookConfigSnapshot(kind, cfg) {
    const c = cfg || {};
    const reverse = !!c.reverseToc;
    if (kind === "txt") return reverse + "|" + !!c.splitLongChapter;
    if (kind === "pdf") return reverse + "|" + (Number(c.pdfImageWidth) || 0);
    if (kind === "epub") {
      const mask = ((Number(c.extraDelTagBits) >>> 0) |
        (c.removeHeadings ? 2 : 0) |
        (c.removeRuby ? 4 : 0)) >>> 0;
      return reverse + "|" + mask;
    }
    return String(reverse);
  }
  const dlgBookCfg = R.dlg.bookConfig = Vue.reactive({
    show: false,
    book: null,
    cfg: {
      reverseToc: false,
      pdfImageWidth: 800,
      splitLongChapter: true,
      removeHeadings: false,
      removeRuby: false,
      extraDelTagBits: 0
    },
    savedCfg: null,
    saving: false
  });
  R.openBookConfig = function (book) {
    dlgBookCfg.book = book;
    const config = book && book.readConfig && typeof book.readConfig === "object" ? book.readConfig : {};
    const saved = Number(book && book.readConfig && book.readConfig.pdfImageWidth);
    const delTag = Number(book && book.readConfig && book.readConfig.delTag) || 0;
    dlgBookCfg.cfg = {
      reverseToc: !!config.reverseToc,
      pdfImageWidth: PDF_IMAGE_WIDTHS.includes(saved) ? saved : 800,
      splitLongChapter: !book || !book.readConfig || book.readConfig.splitLongChapter !== false,
      removeHeadings: (delTag & 2) === 2,
      removeRuby: (delTag & 4) === 4,
      extraDelTagBits: (delTag & ~6) >>> 0
    };
    dlgBookCfg.savedCfg = Object.assign({}, dlgBookCfg.cfg);
    dlgBookCfg.saving = false;
    dlgBookCfg.show = true;
  };
  C["dlg-book-config"] = {
    computed: {
      d: () => dlgBookCfg,
      widths: () => PDF_IMAGE_WIDTHS,
      kind() { return configBookKind(this.d.book); },
      kindLabel() {
        return this.kind === "txt" ? "TXT" : this.kind === "pdf" ? "PDF" : this.kind === "epub" ? "EPUB" : "网络书籍";
      },
      dirty() {
        return bookConfigSnapshot(this.kind, this.d.cfg) !==
          bookConfigSnapshot(this.kind, this.d.savedCfg || this.d.cfg);
      }
    },
    methods: {
      async save() {
        if (!this.d.book || !this.d.book.bookUrl || this.d.saving || !this.dirty) return;
        const payload = {
          bookUrl: this.d.book.bookUrl,
          reverseToc: !!this.d.cfg.reverseToc
        };
        if (this.kind === "txt") {
          payload.splitLongChapter = !!this.d.cfg.splitLongChapter;
        } else if (this.kind === "epub") {
          const extra = Number(this.d.cfg.extraDelTagBits) >>> 0;
          payload.delTag = (extra | (this.d.cfg.removeHeadings ? 2 : 0) | (this.d.cfg.removeRuby ? 4 : 0)) >>> 0;
        } else if (this.kind === "pdf") {
          const width = Number(this.d.cfg.pdfImageWidth);
          if (!width) {
            R.toast("请选择 PDF 图片宽度", "error");
            return;
          }
          payload.pdfImageWidth = width;
        }
        this.d.saving = true;
        try {
          const res = await R.http.post("/book/saveBookConfig", payload, {}, {});
          if (!res || res.isSuccess === false) throw new Error((res && res.errorMsg) || "保存失败");
          const saved = res.data || this.d.book;
          R.toast("书籍阅读配置已保存", "success");
          this.d.savedCfg = Object.assign({}, this.d.cfg);
          this.d.show = false;
          if (R.saveBookToShelfCache) R.saveBookToShelfCache(saved);
          if (R.invalidateReaderCache) await R.invalidateReaderCache(saved);
          if (R.onBookConfigSaved) {
            try { await R.onBookConfigSaved(saved); } catch (e) {}
          }
          await R.loadBookshelf(false);
        } catch (e) {
          R.toast("保存失败：" + R.errText(e), "error");
        } finally {
          this.d.saving = false;
        }
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" :title="'阅读配置 · ' + (d.book ? d.book.name : '')" panel-class="book-config-modal">
      <div class="book-config">
        <section class="book-config-row">
          <div class="book-config-copy">
            <span class="book-config-kicker">目录</span>
            <strong class="book-config-title">倒序显示目录</strong>
            <p>最新章节排在目录顶部；切换后会保持当前正在阅读的章节和进度。</p>
          </div>
          <label class="r-switch" :class="{ on: d.cfg.reverseToc, disabled: d.saving }">
            <input class="r-switch-input" type="checkbox" v-model="d.cfg.reverseToc" :disabled="d.saving" aria-label="倒序显示目录" />
            <span class="r-switch-track" aria-hidden="true"><span class="r-switch-thumb"></span></span>
          </label>
        </section>

        <section v-if="kind === 'txt'" class="book-config-row">
          <div class="book-config-copy">
            <span class="book-config-kicker">TXT</span>
            <strong class="book-config-title">拆分超长章节</strong>
            <p>把过大的章节拆成带「(1)」「(2)」编号的分片；关闭后按原始章节读取。</p>
          </div>
          <label class="r-switch" :class="{ on: d.cfg.splitLongChapter, disabled: d.saving }">
            <input class="r-switch-input" type="checkbox" v-model="d.cfg.splitLongChapter" :disabled="d.saving" aria-label="拆分超长章节" />
            <span class="r-switch-track" aria-hidden="true"><span class="r-switch-thumb"></span></span>
          </label>
        </section>

        <section v-else-if="kind === 'pdf'" class="book-config-row book-config-row-select">
          <div class="book-config-copy">
            <span class="book-config-kicker">PDF</span>
            <strong class="book-config-title">页面图片宽度</strong>
            <p>修改后，已生成的页面图片会自动清除并按新宽度重新渲染。</p>
          </div>
          <select class="select book-config-select" v-model.number="d.cfg.pdfImageWidth" :disabled="d.saving" aria-label="PDF 页面图片宽度">
            <option v-for="w in widths" :key="'pdf-w-' + w" :value="w">{{ w }} px</option>
          </select>
        </section>

        <section v-if="kind === 'epub'" class="book-config-section">
          <div class="book-config-copy">
            <span class="book-config-kicker">EPUB</span>
            <strong class="book-config-title">正文清理</strong>
            <p>只影响当前书籍；保存后会清除旧的章节正文缓存，再重新读取时生效。</p>
          </div>
          <div class="book-config-checks">
            <label class="book-config-check">
              <input type="checkbox" v-model="d.cfg.removeHeadings" :disabled="d.saving" />
              <span><strong>移除正文一级至六级标题</strong><small>h1–h6 标签会从正文中移除。</small></span>
            </label>
            <label class="book-config-check">
              <input type="checkbox" v-model="d.cfg.removeRuby" :disabled="d.saving" />
              <span><strong>移除注音标注</strong><small>清理 ruby、rp、rt 标注结构。</small></span>
            </label>
          </div>
        </section>

        <p class="book-config-scope">{{ kindLabel }} · 配置仅保存到当前书籍，不会修改全局阅读设置。</p>
      </div>
      <template #footer>
        <button class="btn ghost" :disabled="d.saving" @click="d.show = false">{{ d.saving ? '保存中…' : '取消' }}</button>
        <button class="btn primary" :disabled="!dirty || d.saving" @click="save">{{ d.saving ? '保存中…' : '保存设置' }}</button>
      </template>
    </r-modal>`
  };

  /* ---------- 分组管理 / 设置某书分组 ---------- */
  const dlgGroup = R.dlg.groupManage = Vue.reactive({ show: false, editing: null, editName: "", newName: "" });
  R.openGroupManage = function () { dlgGroup.editing = null; dlgGroup.editName = ""; dlgGroup.newName = ""; dlgGroup.show = true; };
  const dlgGroupSet = R.dlg.groupSet = Vue.reactive({ show: false, book: null, ids: [], multi: false, savedIds: [], onDone: null, saving: false });
  R.openGroupSet = function (book, onDone) {
    dlgGroupSet.book = book;
    dlgGroupSet.multi = !!book.multi;
    dlgGroupSet.ids = R.customGroups().filter(function (g) { return R.bookInGroupMask(book, g.groupId); }).map(function (g) { return g.groupId; });
    dlgGroupSet.onDone = typeof onDone === "function" ? onDone : null;
    dlgGroupSet.saving = false;
    dlgGroupSet.show = true;
  };
  C["dlg-group-manage"] = {
    computed: {
      d: () => dlgGroup,
      groups() { return R.customGroups(); }
    },
    methods: {
      groupBookCount(g) {
        return (R.store.shelfBooks || []).filter(function (b) {
          return b && R.bookInGroupMask(b, g.groupId);
        }).length;
      },
      async add() {
        const name = this.d.newName.trim();
        if (!name) { R.toast("请输入分组名称", "error"); return; }
        try {
          const order = (R.store.bookGroups.reduce(function (m, g) { return Math.max(m, g.order || 0); }, 0) || 0) + 1;
          await R.http.post("/saveBookGroup", { groupId: 0, groupName: name, show: true, order: order }, {}, {});
          this.d.newName = "";
          R.toast("添加成功", "success");
          await R.loadBookGroups(true);
        } catch (e) {}
      },
      startEdit(g) { this.d.editing = g; this.d.editName = g.groupName; },
      async saveEdit() {
        const name = this.d.editName.trim();
        if (!name) { R.toast("名称不能为空", "error"); return; }
        try {
          await R.http.post("/saveBookGroup", Object.assign({}, this.d.editing, { groupName: name }), {}, {});
          this.d.editing = null;
          R.toast("修改成功", "success");
          await R.loadBookGroups(true);
        } catch (e) {}
      },
      async toggleShow(g, ev) {
        try {
          await R.http.post("/saveBookGroup", Object.assign({}, g, { show: !(g.show !== false) }), {}, {});
          await R.loadBookGroups(true);
        } catch (e) {
          if (ev && ev.target) ev.target.checked = g.show !== false;
        }
      },
      async remove(g) {
        if (this.groupBookCount(g) > 0) {
          R.toast("分组内还有书籍，请先移出后再删除", "info");
          return;
        }
        const ok = await R.confirm("确认删除分组「" + g.groupName + "」吗？分组里的书不会被删除。", "删除分组", { danger: true, confirmText: "删除" });
        if (!ok) return;
        try {
          await R.http.post("/deleteBookGroup", { groupId: g.groupId }, {}, {});
          if (Number(R.store.shelfConfig.showBookGroup) === Number(g.groupId)) {
            R.setShelfConfig({ showBookGroup: -1 });
          }
          await R.loadBookGroups(true);
          R.toast("已删除分组", "success");
        } catch (e) {}
      },
      async move(g, dir) {
        const list = this.groups.slice();
        const i = list.findIndex(function (x) { return x.groupId === g.groupId; });
        const j = i + dir;
        if (j < 0 || j >= list.length) return;
        const tmp = list[i]; list[i] = list[j]; list[j] = tmp;
        try {
          await R.http.post("/saveBookGroupOrder", { order: list.map(function (x, idx) { return { groupId: x.groupId, order: idx }; }) }, {}, {});
          await R.loadBookGroups(true);
        } catch (e) {}
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" title="书籍分组管理" wide panel-class="group-manage-modal">
      <div class="row-inline">
        <input class="input" v-model="d.newName" placeholder="新分组名称" aria-label="新分组名称" @keydown.enter="add" />
        <button class="btn primary" @click="add">添加分组</button>
      </div>
      <p class="form-hint">内置分组（全部 / 本地 / 音频 / 未分组 / 更新错误）由系统自动维护，这里管理自定义分组。</p>
      <div class="list-box">
        <div class="list-row" v-for="(g, i) in groups" :key="g.groupId">
          <template v-if="d.editing && d.editing.groupId === g.groupId">
            <input class="input small" v-model="d.editName" aria-label="编辑分组名称" @keydown.enter="saveEdit" />
            <button class="btn small primary" @click="saveEdit">保存</button>
            <button class="btn small ghost" @click="d.editing = null">取消</button>
          </template>
          <template v-else>
            <span class="grow">{{ g.groupName }} <span class="badge" v-if="groupBookCount(g)">书 {{ groupBookCount(g) }}</span></span>
            <button class="icon-btn" title="上移" :aria-label="'上移分组 ' + g.groupName" @click="move(g, -1)" :disabled="i === 0"><r-icon name="up" :size="15"/></button>
            <button class="icon-btn" title="下移" :aria-label="'下移分组 ' + g.groupName" @click="move(g, 1)" :disabled="i === groups.length - 1"><r-icon name="down" :size="15"/></button>
            <label class="check-line"><input type="checkbox" :checked="g.show !== false" :aria-label="'显示分组 ' + g.groupName" @change="toggleShow(g, $event)" /> <span class="muted">显示</span></label>
            <button class="btn ghost small" @click="startEdit(g)">改名</button>
            <button class="icon-btn" :aria-label="'删除分组 ' + g.groupName + (groupBookCount(g) > 0 ? '（分组内还有 ' + groupBookCount(g) + ' 本书）' : '')" :disabled="groupBookCount(g) > 0"
              :title="groupBookCount(g) > 0 ? '分组内还有 ' + groupBookCount(g) + ' 本书，先移出后再删除' : '删除'" @click="remove(g)"><r-icon name="trash" :size="15"/></button>
          </template>
        </div>
        <p class="muted center" v-if="!groups.length">还没有自定义分组，在上方添加一个。</p>
      </div>
      <template #footer><button class="btn primary" @click="d.show = false">完成</button></template>
    </r-modal>`
  };
  C["dlg-group-set"] = {
    computed: { d: () => dlgGroupSet, groups() { return R.customGroups(); } },
    methods: {
      async save() {
        if (this.d.saving) return;
        this.d.saving = true;
        if (this.d.multi) {
          this.d.savedIds = this.d.ids.slice();
          this.d.show = false;
          const doneMulti = this.d.onDone;
          this.d.onDone = null;
          if (doneMulti) {
            try { await doneMulti(this.d.savedIds.slice()); } catch (e) {}
          }
          this.d.saving = false;
          return;
        }
        try {
          await R.http.post("/saveBookGroupId", { bookUrl: this.d.book.bookUrl, groupId: R.groupMask(this.d.ids) }, {}, {});
          R.toast("设置成功", "success");
          this.d.show = false;
          await R.loadBookshelf(false);
          const done = this.d.onDone;
          this.d.onDone = null;
          if (done) { try { await done(this.d.book); } catch (e) {} }
        } catch (e) {} finally { this.d.saving = false; }
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" :title="'设置分组 · ' + (d.book ? d.book.name : '')" panel-class="group-set-modal">
      <div v-if="groups.length" class="check-list">
        <label class="check-line" v-for="g in groups" :key="g.groupId"><input type="checkbox" :value="g.groupId" v-model="d.ids" /> <span>{{ g.groupName }}</span></label>
      </div>
      <p v-else class="muted">还没有自定义分组。先到「设置 → 分组管理」里新建。</p>
      <p class="form-hint">一本书可以同时属于多个分组。</p>
      <template #footer>
        <button class="btn ghost" :disabled="d.saving" @click="d.show = false">取消</button>
        <button class="btn primary" :disabled="d.saving" @click="save">{{ d.saving ? '保存中…' : '保存' }}</button>
      </template>
    </r-modal>`
  };

  /* ---------- 书架设置 ---------- */
  const dlgShelfSet = R.dlg.shelfSettings = Vue.reactive({ show: false, cfg: {} });
  R.openShelfSettings = function () { dlgShelfSet.cfg = Object.assign({}, R.DEFAULT_SHELF_CONFIG, R.store.shelfConfig); dlgShelfSet.show = true; };
  C["dlg-shelf-settings"] = {
    computed: { d: () => dlgShelfSet, groups() { return R.displayGroups(); } },
    methods: {
      save() {
        R.setShelfConfig(this.d.cfg);
        this.d.show = false;
        R.toast("书架设置已保存", "success");
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" title="书架设置" panel-class="shelf-settings-modal">
      <div class="form-col">
        <label class="field"><span>默认显示分组</span>
          <select class="select" v-model.number="d.cfg.showBookGroup"><option v-for="g in groups" :key="g.groupId" :value="Number(g.groupId)">{{ g.groupName }}</option></select>
        </label>
        <label class="field"><span>视图</span>
          <select class="select" v-model="d.cfg.viewCate"><option v-for="v in R.SHELF_VIEWS" :key="v.value" :value="v.value">{{ v.label }}</option></select>
        </label>
        <label class="field"><span>排序方式</span>
          <select class="select" v-model="d.cfg.bookOrder"><option value="durChapterTime">最近阅读</option><option value="lastCheckTime">最近检查</option><option value="latestChapterTime">最近更新</option><option value="name">书名</option><option value="author">作者</option><option value="customOrder">自定义</option></select>
        </label>
        <label class="field"><span>封面代理</span>
          <select class="select" v-model="d.cfg.imageProxy"><option value="noProxy">不使用代理</option><option value="serverProxy">服务器代理</option></select>
        </label>
        <label class="field"><span>虚拟列表优化</span>
          <select class="select" v-model="d.cfg.virtualOptimize"><option value="yes">开启（书多时更流畅）</option><option value="no">关闭</option></select>
        </label>
      </div>
      <template #footer><button class="btn ghost" @click="d.show=false">取消</button><button class="btn primary" @click="save">保存</button></template>
    </r-modal>`
  };

  /* ---------- 书籍管理（编辑 / 分组 / 缓存 / 导出 / 移出） ---------- */
  const manageSseLive = new Map();
  const manageLocalLive = new Map();
  let manageBatchRun = null;
  let manageBatchSeq = 0;
  const MANAGED_JOB_ACTIVE = { queued: true, running: true, deleting: true };

  const dlgManage = R.dlg.bookManage = Vue.reactive({
    show: false,
    list: [],
    selected: [],
    keyword: "",
    groupFilter: "all",
    sortBy: "default",
    page: 1,
    pageSize: 25,
    loading: false,
    working: "",
    progress: "",
    cacheMap: {},
    infoLoaded: false,
    openUrl: "",
    openPanel: "",
    batchPanel: "",
    jobs: {},
    batch: { running: false, id: 0, action: "", label: "", done: 0, total: 0, failed: 0, skipped: 0, canceled: false }
  });

  const dlgManageGroup = R.dlg.manageGroup = Vue.reactive({
    show: false, mode: "add", groupId: "", books: [], busy: false
  });

  function manageBookPayload(b) {
    const out = Object.assign({}, b);
    delete out.localCacheCount;
    delete out.cachedChapterCount;
    delete out.cacheChapterCount;
    return out;
  }
  function manageIsLocal(b) { return !!(b && R.isLocalBook(b)); }
  function manageTotal(b) { return Math.max(0, Number(b && b.totalChapterNum) || 0); }
  function manageJobActive(job) { return !!(job && MANAGED_JOB_ACTIVE[job.status]); }
  function manageSetJob(url, patch) {
    const cur = dlgManage.jobs[url] || {};
    dlgManage.jobs[url] = Object.assign({}, cur, patch);
  }
  function manageDropJob(url) {
    try { delete dlgManage.jobs[url]; } catch (e) {}
  }
  function manageParseEventData(ev) {
    if (!ev || !ev.data) return null;
    try { return JSON.parse(ev.data); } catch (e) { return null; }
  }
  function manageExtractProgress(data) {
    if (!data || typeof data !== "object") return {};
    const inner = data.data && typeof data.data === "object" ? data.data : data;
    const out = {};
    if (inner.cachedCount !== undefined) out.cachedCount = Math.max(0, Number(inner.cachedCount) || 0);
    if (inner.successCount !== undefined) out.successCount = Math.max(0, Number(inner.successCount) || 0);
    if (inner.failedCount !== undefined) out.failedCount = Math.max(0, Number(inner.failedCount) || 0);
    return out;
  }

  async function manageDecorateCache(list) {
    let keys = [];
    try { keys = (await R.cacheStore.keys("localCache@")) || []; } catch (e) { keys = []; }
    const entries = list.map(function (book) {
      return { book: book, prefix: R.chapterCachePrefix(book), count: 0 };
    });
    for (let i = 0; i < keys.length; i++) {
      const key = String(keys[i] || "");
      for (let j = 0; j < entries.length; j++) {
        if (key.indexOf(entries[j].prefix) === 0) {
          entries[j].count++;
          break;
        }
      }
    }
    entries.forEach(function (entry) { entry.book.localCacheCount = entry.count; });
    return list;
  }

  function manageSseUrl(book) {
    const st = R.store || {};
    const params = {
      url: book.bookUrl,
      refresh: 0,
      concurrentCount: 24,
      accessToken: st.token || "",
      v: Date.now()
    };
    if (st.isManagerMode && st.secureKey) {
      params.secureKey = st.secureKey;
      params.userNS = st.userNS;
    }
    return R.apiUrl("/cacheBookSSE") + "?" + R.buildQuery(params);
  }

  function runManageSse(book, opts) {
    opts = opts || {};
    return new Promise(function (resolve) {
      if (manageIsLocal(book)) {
        if (!opts.quiet) R.toast("本地书籍无需服务器缓存", "info");
        resolve({ ok: false, skipped: true });
        return;
      }
      if (typeof EventSource === "undefined") {
        if (!opts.quiet) R.toast("当前环境不支持实时缓存", "error");
        resolve({ ok: false, error: "EventSource unavailable" });
        return;
      }
      const batchId = Number(opts.batchId) || 0;
      const total = manageTotal(book);
      const initial = Math.max(0, Number(book.cachedChapterCount) || 0);
      const job = {
        type: "sse", status: "running", done: initial, total: total,
        failedCount: 0, startedAt: Date.now(), batchId: batchId
      };
      manageSetJob(book.bookUrl, job);
      let es = null, timer = null, settled = false;
      const entry = { es: null, timer: null, job: job, batchId: batchId, close: null };

      function clearStall() {
        if (timer) { clearTimeout(timer); timer = null; }
        entry.timer = null;
      }
      function closeSocket() {
        clearStall();
        try { if (es && es.readyState !== 2) es.close(); } catch (e) {}
        if (manageSseLive.get(book.bookUrl) === entry) manageSseLive.delete(book.bookUrl);
      }
      function settle(result) {
        if (settled) return;
        settled = true;
        closeSocket();
        resolve(result);
      }
      function armStall() {
        clearStall();
        const ms = Number(R.BOOK_CACHE_STALL_MS) > 0 ? Number(R.BOOK_CACHE_STALL_MS) : 120000;
        timer = setTimeout(function () {
          if (settled || job.canceled) return;
          closeSocket();
          manageDropJob(book.bookUrl);
          if (!opts.quiet) {
            const seconds = Math.max(1, Math.round(ms / 1000));
            R.notifyRetry(
              "缓存「" + (book.name || "未命名") + "」停滞了",
              "连续 " + seconds + " 秒没有收到章节进展，任务已停止。可以点这里重试。",
              function () { runManageSse(book, { quiet: false }); }
            );
          }
          settle({ ok: false, error: "stalled" });
        }, ms);
        entry.timer = timer;
      }

      entry.close = function () {
        job.canceled = true;
        job.status = "canceled";
        try { if (es) es.close(); } catch (e) {}
        clearStall();
        if (manageSseLive.get(book.bookUrl) === entry) manageSseLive.delete(book.bookUrl);
        manageDropJob(book.bookUrl);
        if (!settled) {
          settled = true;
          resolve({ ok: false, canceled: true });
        }
      };

      try {
        es = new EventSource(manageSseUrl(book), { withCredentials: true });
        entry.es = es;
        manageSseLive.set(book.bookUrl, entry);
        armStall();

        es.addEventListener("message", function (ev) {
          if (settled || job.canceled) return;
          armStall();
          const progress = manageExtractProgress(manageParseEventData(ev));
          if (progress.cachedCount !== undefined) job.done = Math.max(job.done, progress.cachedCount);
          if (progress.failedCount !== undefined) job.failedCount = progress.failedCount;
          if (total <= 0 && progress.cachedCount !== undefined) job.total = progress.cachedCount;
          book.cachedChapterCount = job.done;
          manageSetJob(book.bookUrl, {
            done: job.done, total: job.total, failedCount: job.failedCount,
            successCount: progress.successCount
          });
        });

        es.addEventListener("end", function (ev) {
          if (settled || job.canceled) return;
          const progress = manageExtractProgress(manageParseEventData(ev));
          if (progress.cachedCount !== undefined) job.done = progress.cachedCount;
          if (progress.failedCount !== undefined) job.failedCount = progress.failedCount;
          book.cachedChapterCount = Math.max(Number(book.cachedChapterCount) || 0, job.done);
          manageDropJob(book.bookUrl);
          settle({ ok: true, job: job, failedCount: job.failedCount });
          if (!opts.quiet) {
            if (job.failedCount > 0) {
              R.toast("《" + book.name + "》缓存完成，" + job.failedCount + " 章失败", "info");
            } else {
              R.toast("《" + book.name + "》已缓存到服务器", "success");
            }
            if (dlgManage.show) R.loadBookManageInfo().catch(function () {});
          }
        });

        es.addEventListener("error", function (ev) {
          if (settled || job.canceled) return;
          const data = manageParseEventData(ev);
          const rawMsg = data && (data.errorMsg || (data.data && data.data.errorMsg));
          const msg = rawMsg || "连接中断，未能完成缓存";
          manageDropJob(book.bookUrl);
          settle({ ok: false, error: msg });
          if (!opts.quiet) {
            if (ev && ev.data) R.toast("缓存失败：" + R.errText(msg), "error");
            else R.notifyRetry("缓存《" + book.name + "》时连接中断", msg, function () {
              runManageSse(book, { quiet: false });
            });
          }
        });
      } catch (e) {
        manageDropJob(book.bookUrl);
        settle({ ok: false, error: R.errText(e) });
        if (!opts.quiet) R.toast("实时缓存启动失败：" + R.errText(e), "error");
      }
    });
  }

  function runManageLocalCache(book, opts) {
    opts = opts || {};
    return new Promise(function (resolve) {
      const total = manageTotal(book);
      if (total <= 0) {
        if (!opts.quiet) R.toast("这本书没有可缓存的章节信息，请先刷新目录", "info");
        resolve({ ok: true, skipped: true, done: Number(book.localCacheCount) || 0 });
        return;
      }
      const batchId = Number(opts.batchId) || 0;
      const job = {
        type: "local", status: "running", done: Math.max(0, Number(book.localCacheCount) || 0),
        total: total, failedCount: 0, startedAt: Date.now(), batchId: batchId
      };
      const entry = { job: job, batchId: batchId, canceled: false, close: null };
      manageLocalLive.set(book.bookUrl, entry);
      manageSetJob(book.bookUrl, job);

      entry.close = function () {
        entry.canceled = true;
        job.canceled = true;
        job.status = "canceled";
        if (manageLocalLive.get(book.bookUrl) === entry) manageLocalLive.delete(book.bookUrl);
        manageDropJob(book.bookUrl);
        resolve({ ok: false, canceled: true });
      };

      (async function () {
        let keys = [];
        try { keys = await R.chapterCacheKeys(book); } catch (e) { keys = []; }
        if (entry.canceled) return;
        const prefix = R.chapterCachePrefix(book);
        const existing = new Set();
        keys.forEach(function (key) {
          const tail = String(key).slice(prefix.length);
          if (/^\d+$/.test(tail)) existing.add(Number(tail));
        });
        const cachedSet = new Set(existing);
        let cursor = 0, failed = 0;
        const timeout = Math.max(1, Number((R.store.config && R.store.config.chapterRequestTimeout) || 30)) * 1000;
        job.done = cachedSet.size;
        book.localCacheCount = cachedSet.size;
        manageSetJob(book.bookUrl, { done: job.done });

        async function worker() {
          while (!entry.canceled && !job.canceled) {
            const i = cursor++;
            if (i >= total) break;
            if (existing.has(i)) continue;
            try {
              /* cache=1：只缓存，不修改书架中的当前阅读章节/进度 */
              const res = await R.http.post(
                "/getBookContent",
                { url: book.bookUrl, index: i, cache: 1 },
                {},
                { timeout: timeout, silent: true, retry: false }
              );
              if (res && res.isSuccess !== false) {
                await R.cacheStore.set(R.chapterCacheKey(book, i), res);
                cachedSet.add(i);
                job.done = cachedSet.size;
                book.localCacheCount = job.done;
                if (!entry.canceled) manageSetJob(book.bookUrl, { done: job.done });
              } else {
                failed++;
              }
            } catch (e) {
              failed++;
            }
          }
        }

        await Promise.all([worker(), worker()]);
        if (manageLocalLive.get(book.bookUrl) === entry) manageLocalLive.delete(book.bookUrl);
        manageDropJob(book.bookUrl);
        const canceled = !!(entry.canceled || job.canceled);
        if (!canceled) {
          job.failedCount = failed;
          if (!opts.quiet) {
            if (failed > 0) {
              R.toast("《" + book.name + "》浏览器缓存完成：" + job.done + " 章，失败 " + failed + " 章", "info");
            } else {
              R.toast("《" + book.name + "》已缓存到浏览器（" + job.done + " 章）", "success");
            }
          }
        }
        resolve({ ok: !canceled, canceled: canceled, failed: failed, done: job.done });
      })().catch(function (e) {
        if (manageLocalLive.get(book.bookUrl) === entry) manageLocalLive.delete(book.bookUrl);
        manageDropJob(book.bookUrl);
        if (!opts.quiet) R.toast("浏览器缓存失败：" + R.errText(e), "error");
        resolve({ ok: false, error: R.errText(e) });
      });
    });
  }

  function manageCancelBook(bookUrl) {
    const sse = manageSseLive.get(bookUrl);
    if (sse && sse.close) { sse.close(); return true; }
    const local = manageLocalLive.get(bookUrl);
    if (local && local.close) { local.close(); return true; }
    return false;
  }

  if (R.onSessionReset) R.onSessionReset(function () {
    if (manageBatchRun) manageBatchRun.canceled = true;
    manageBatchRun = null;
    Array.from(manageSseLive.values()).forEach(function (entry) { try { entry.close(); } catch (e) {} });
    Array.from(manageLocalLive.values()).forEach(function (entry) { try { entry.close(); } catch (e) {} });
    manageSseLive.clear();
    manageLocalLive.clear();
    dlgManage.batch.running = false;
    dlgManage.jobs = {};
  });

  async function manageCacheOnServer(books) {
    const eligible = books.filter(function (b) { return !manageIsLocal(b); });
    if (!eligible.length) {
      R.toast("所选书籍均为本地书籍，无需服务器缓存", "info");
      return { ok: false, skipped: true };
    }
    await R.http.post("/cacheBookOnServer", {
      bookUrlList: eligible.map(function (b) { return b.bookUrl; })
    }, {}, {});
    return { ok: true, count: eligible.length, skipped: books.length - eligible.length };
  }

  async function manageDeleteServerCache(book) {
    if (manageIsLocal(book)) {
      R.toast("本地书籍没有服务器缓存", "info");
      return false;
    }
    await R.http.post("/deleteBookCache", { bookUrl: book.bookUrl }, {}, { silent: true });
    book.cachedChapterCount = 0;
    dispatchBookEvent(book, "clickClearCache", "server");
    return true;
  }

  async function manageDeleteBrowserCache(book) {
    const removed = await R.deleteChapterCache(book);
    book.localCacheCount = 0;
    return removed;
  }

  R.openBookManage = async function () {
    dlgManage.show = true;
    dlgManage.selected = [];
    dlgManage.keyword = "";
    dlgManage.groupFilter = "all";
    dlgManage.sortBy = "default";
    dlgManage.page = 1;
    dlgManage.openUrl = "";
    dlgManage.openPanel = "";
    dlgManage.batchPanel = "";
    dlgManage.working = "";
    dlgManage.progress = "";
    await R.loadBookManageInfo();
  };

  R.loadBookManageInfo = async function () {
    dlgManage.loading = true;
    try {
      const res = await R.http.get("/getShelfBookWithCacheInfo", {}, { silent: true });
      const rows = (Array.isArray(res.data) ? res.data : []).map(function (b) { return Object.assign({}, b); });
      dlgManage.list = await manageDecorateCache(rows);
      dlgManage.infoLoaded = true;
    } catch (e) {
      const rows = R.store.shelfBooks.map(function (b) { return Object.assign({}, b); });
      dlgManage.list = await manageDecorateCache(rows);
    } finally {
      dlgManage.loading = false;
      const live = new Set(dlgManage.list.map(function (b) { return b.bookUrl; }));
      dlgManage.selected = dlgManage.selected.filter(function (url) { return live.has(url); });
      const maxPage = Math.max(1, Math.ceil(dlgManage.list.length / Math.max(1, Number(dlgManage.pageSize) || 25)));
      if (dlgManage.page > maxPage) dlgManage.page = maxPage;
    }
  };

  C["dlg-book-manage"] = {
    computed: {
      d: () => dlgManage,
      groups() { return R.customGroups(); },
      rows() {
        const kw = this.d.keyword.trim().toLowerCase();
        const gf = String(this.d.groupFilter || "all");
        let list = this.d.list.filter(function (b) {
          if (kw) {
            const hay = ((b.name || "") + " " + (b.author || "") + " " + (b.bookUrl || "")).toLowerCase();
            if (hay.indexOf(kw) < 0) return false;
          }
          if (gf === "all") return true;
          if (gf === "ungrouped") return !(Number(b.group) || 0);
          return R.bookInGroupMask(b, Number(gf));
        }).slice();
        const sort = this.d.sortBy;
        if (sort === "name") list.sort(function (a, b) { return String(a.name || "").localeCompare(String(b.name || ""), "zh"); });
        else if (sort === "author") list.sort(function (a, b) { return String(a.author || "").localeCompare(String(b.author || ""), "zh"); });
        else if (sort === "cached") {
          const ratio = function (b) {
            const total = Number(b.totalChapterNum) || 0;
            if (!total) return (Number(b.cachedChapterCount) || 0) ? 1 : 0;
            return (Number(b.cachedChapterCount) || 0) / total;
          };
          list.sort(function (a, b) { return ratio(b) - ratio(a); });
        }
        return list;
      },
      pageCount() { return Math.max(1, Math.ceil(this.rows.length / Math.max(1, Number(this.d.pageSize) || 25))); },
      pagedRows() {
        const size = Math.max(1, Number(this.d.pageSize) || 25);
        const page = Math.min(Math.max(1, Number(this.d.page) || 1), this.pageCount);
        const offset = (page - 1) * size;
        return this.rows.slice(offset, offset + size);
      },
      rowStart() { return this.rows.length ? ((Math.min(this.d.page, this.pageCount) - 1) * this.d.pageSize) + 1 : 0; },
      rowEnd() { return this.rows.length ? Math.min(this.rows.length, this.d.page * this.d.pageSize) : 0; },
      allChecked() { return this.rows.length > 0 && this.rows.every((b) => this.d.selected.includes(b.bookUrl)); },
      activeJobs() {
        const jobs = this.d.jobs || {};
        return Object.keys(jobs).map(function (k) { return jobs[k]; }).filter(manageJobActive);
      },
      busySummary() {
        if (this.d.batch.running) {
          return {
            text: this.d.batch.label + "中 · " + this.d.batch.done + "/" + this.d.batch.total,
            percent: this.d.batch.total ? Math.round(this.d.batch.done / this.d.batch.total * 100) : 0,
            indeterminate: !this.d.batch.total
          };
        }
        if (this.activeJobs.length === 1) {
          const job = this.activeJobs[0];
          return {
            text: this.jobStatus(job) + (this.jobEta(job) ? " · 约剩 " + this.jobEta(job) : ""),
            percent: this.jobPercent(job),
            indeterminate: !(Number(job.total) > 0)
          };
        }
        return {
          text: "正在处理 " + this.activeJobs.length + " 本书…",
          percent: 0,
          indeterminate: true
        };
      }
    },
    methods: {
      jobFor(b) { return b ? this.d.jobs[b.bookUrl] || null : null; },
      isJobActive(b) { return manageJobActive(this.jobFor(b)); },
      jobPercent(job) {
        if (!job) return 0;
        const total = Number(job.total) || 0;
        if (!total) return 0;
        return Math.max(0, Math.min(100, Math.round((Number(job.done) || 0) / total * 100)));
      },
      jobStatus(job) {
        if (!job) return "";
        if (job.status === "queued") return "排队等待 · " + (job.label || "批量任务");
        if (job.type === "sse") return "实时缓存到服务器 · " + (Number(job.done) || 0) + "/" + (Number(job.total) || 0) + " 章";
        if (job.type === "local") return "缓存到浏览器 · " + (Number(job.done) || 0) + "/" + (Number(job.total) || 0) + " 章";
        return job.label || "正在处理";
      },
      jobEta(job) {
        if (!job || job.status === "queued") return "";
        const done = Number(job.done) || 0;
        const total = Number(job.total) || 0;
        const startedAt = Number(job.startedAt) || 0;
        if (!startedAt || done < 3 || total <= done) return "";
        const elapsed = (Date.now() - startedAt) / 1000;
        if (elapsed < 3) return "";
        const rate = done / elapsed;
        if (!(rate > 0)) return "";
        const remain = Math.round((total - done) / rate);
        if (!isFinite(remain) || remain <= 0) return "";
        if (remain >= 90) return Math.max(1, Math.round(remain / 60)) + " 分钟";
        return remain + " 秒";
      },
      selectedBooks() {
        const selected = new Set(this.d.selected);
        return this.d.list.filter(function (b) { return selected.has(b.bookUrl); });
      },
      toggle(b) {
        const url = typeof b === "string" ? b : b.bookUrl;
        const i = this.d.selected.indexOf(url);
        if (i >= 0) this.d.selected.splice(i, 1);
        else this.d.selected.push(url);
      },
      selectAll() {
        if (this.allChecked) {
          const rowSet = new Set(this.rows.map(function (b) { return b.bookUrl; }));
          this.d.selected = this.d.selected.filter(function (url) { return !rowSet.has(url); });
        } else {
          const merged = new Set(this.d.selected);
          this.rows.forEach(function (b) { merged.add(b.bookUrl); });
          this.d.selected = Array.from(merged);
        }
      },
      resetPage() { this.d.page = 1; },
      goPage(n) { this.d.page = Math.max(1, Math.min(this.pageCount, Number(n) || 1)); },
      groupNames(b) { return R.bookGroupNames(b).join("、") || "未分组"; },
      openInfo(b) {
        this.d.openUrl = "";
        this.d.openPanel = "";
        R.openBookInfo(b);
      },
      edit(b) {
        this.d.openUrl = "";
        this.d.openPanel = "";
        R.openBookForm(b, false, () => {
          if (this.d.show) R.loadBookManageInfo().catch(function () {});
        });
      },
      setGroup(b) {
        this.d.openUrl = "";
        this.d.openPanel = "";
        R.openGroupSet(b, () => {
          if (this.d.show) R.loadBookManageInfo().catch(function () {});
        });
      },
      togglePanel(b, panel) {
        if (this.d.openUrl === b.bookUrl && this.d.openPanel === panel) {
          this.d.openUrl = "";
          this.d.openPanel = "";
        } else {
          this.d.openUrl = b.bookUrl;
          this.d.openPanel = panel;
        }
      },
      cancelBook(b) {
        if (manageCancelBook(b.bookUrl)) R.toast("已取消《" + b.name + "》的缓存", "info");
      },
      async cacheBookOnServer(b) {
        this.d.openUrl = "";
        this.d.openPanel = "";
        if (this.isJobActive(b)) { R.toast("这本书正在缓存中，请先取消", "info"); return; }
        this.d.working = "正在提交服务器缓存任务…";
        try {
          const res = await manageCacheOnServer([b]);
          if (res.ok) R.toast("已提交服务器缓存任务", "success");
        } catch (e) {} finally { this.d.working = ""; }
      },
      async toggleSse(b) {
        this.d.openUrl = "";
        this.d.openPanel = "";
        if (this.isJobActive(b)) { this.cancelBook(b); return; }
        if (this.d.batch.running) { R.toast("批量操作进行中，请等待或先取消", "info"); return; }
        if (manageIsLocal(b)) { R.toast("本地书籍无需服务器缓存", "info"); return; }
        await runManageSse(b, { quiet: false });
      },
      async toggleLocal(b) {
        this.d.openUrl = "";
        this.d.openPanel = "";
        if (this.isJobActive(b)) { this.cancelBook(b); return; }
        if (this.d.batch.running) { R.toast("批量操作进行中，请等待或先取消", "info"); return; }
        await runManageLocalCache(b, { quiet: false });
      },
      async deleteServerCache(b) {
        this.d.openUrl = "";
        this.d.openPanel = "";
        if (this.isJobActive(b)) { R.toast("这本书正在缓存中，请先取消", "info"); return; }
        const ok = await R.confirm("确认删除《" + b.name + "》的服务器章节缓存吗？书架信息不会受影响。", "删除服务器缓存", { danger: true, confirmText: "删除缓存" });
        if (!ok) return;
        this.d.working = "正在删除服务器缓存…";
        try {
          await manageDeleteServerCache(b);
          R.toast("服务器缓存已删除", "success");
        } catch (e) { R.toast("删除服务器缓存失败：" + R.errText(e), "error"); } finally { this.d.working = ""; }
      },
      async deleteLocalCache(b) {
        this.d.openUrl = "";
        this.d.openPanel = "";
        if (this.isJobActive(b)) { R.toast("这本书正在缓存中，请先取消", "info"); return; }
        const ok = await R.confirm("确认删除《" + b.name + "》在当前浏览器里的章节缓存吗？", "删除浏览器缓存", { danger: true, confirmText: "删除缓存" });
        if (!ok) return;
        try {
          const removed = await manageDeleteBrowserCache(b);
          R.toast(removed ? "已删除浏览器缓存（" + removed + " 章）" : "这本书没有浏览器缓存", removed ? "success" : "info");
        } catch (e) { R.toast("删除浏览器缓存失败：" + R.errText(e), "error"); }
      },
      exportBook(b, epub) {
        this.d.openUrl = "";
        this.d.openPanel = "";
        const url = R.apiUrl("/exportBook") + "?" + R.buildQuery({
          url: b.bookUrl, isEpub: epub ? 1 : 0, accessToken: R.store.token
        });
        window.open(url, "_blank");
      },
      async removeOne(b) {
        this.d.openUrl = "";
        this.d.openPanel = "";
        if (this.isJobActive(b)) { R.toast("这本书正在缓存中，请先取消", "info"); return; }
        const ok = await R.confirm("确认把《" + b.name + "》移出书架吗？" + (R.isLocalBook(b) ? "本地文件也可能一并清理。" : "服务器与浏览器缓存将一并清理。"), "移出书架", { danger: true, confirmText: "移出" });
        if (!ok) return;
        this.d.working = "正在移出书架…";
        try {
          await R.http.post("/deleteBooks", [manageBookPayload(b)], {}, {});
          this.d.selected = this.d.selected.filter(function (url) { return url !== b.bookUrl; });
          await R.loadBookshelf(false);
          if (this.d.show) await R.loadBookManageInfo();
          R.toast("已移出书架", "success");
        } catch (e) { R.toast("移出书架失败：" + R.errText(e), "error"); } finally { this.d.working = ""; }
      },
      openBatchPanel(kind) {
        if (this.d.batch.running) { R.toast("批量操作进行中，请等待或先取消", "info"); return; }
        if (!this.d.selected.length) { R.toast("请先勾选要操作的书籍", "error"); return; }
        this.d.openUrl = "";
        this.d.openPanel = "";
        this.d.batchPanel = this.d.batchPanel === kind ? "" : kind;
      },
      closeBatchPanel() { this.d.batchPanel = ""; },
      async batchAction(action) {
        if (this.d.batch.running) { R.toast("批量操作进行中，请等待或先取消", "info"); return; }
        if (this.d.working) { R.toast("当前还有操作在进行", "info"); return; }
        const books = this.selectedBooks();
        if (!books.length) { R.toast("请先勾选要操作的书籍", "error"); return; }

        if (action === "cacheBookOnServer") {
          const online = books.filter(function (b) { return !manageIsLocal(b); });
          if (!online.length) { R.toast("所选书籍均为本地书籍，无需服务器缓存", "info"); return; }
          const ok = await R.confirm(
            "确认提交所选 " + online.length + " 本书的服务器缓存任务吗？" +
              (online.length < books.length ? "（本地书籍会自动跳过）" : ""),
            "服务器缓存",
            { confirmText: "开始缓存" }
          );
          if (!ok) return;
          this.d.batchPanel = "";
          this.d.working = "正在提交服务器缓存任务…";
          try {
            const res = await manageCacheOnServer(online);
            if (res.ok) R.toast("已提交服务器缓存任务（" + res.count + " 本）", "success");
          } catch (e) {} finally { this.d.working = ""; }
          return;
        }

        if (action === "addBookGroupMulti" || action === "removeBookGroupMulti") {
          if (!R.customGroups().length) {
            R.toast("还没有自定义分组，请先到「分组管理」中新建", "error");
            return;
          }
          dlgManageGroup.mode = action === "addBookGroupMulti" ? "add" : "remove";
          dlgManageGroup.groupId = "";
          dlgManageGroup.books = books.map(function (b) { return Object.assign({}, b); });
          dlgManageGroup.busy = false;
          dlgManageGroup.show = true;
          this.d.batchPanel = "";
          return;
        }

        if (action === "deleteBookList") {
          const active = books.filter((b) => this.isJobActive(b));
          if (active.length) {
            R.toast("有 " + active.length + " 本书正在缓存，请先取消后再移出书架", "info");
            return;
          }
          const ok = await R.confirm("确认把选中的 " + books.length + " 本书移出书架吗？" + "服务器与浏览器缓存将一并清理。", "批量移出书架", { danger: true, confirmText: "移出" });
          if (!ok) return;
          this.d.batchPanel = "";
          this.d.working = "正在移出 " + books.length + " 本书…";
          try {
            await R.http.post("/deleteBooks", books.map(manageBookPayload), {}, {});
            books.forEach(function (b) { dispatchBookEvent(b, "delBookShelf"); });
            this.d.selected = [];
            await R.loadBookshelf(false);
            if (this.d.show) await R.loadBookManageInfo();
            R.toast("已移出书架（" + books.length + " 本）", "success");
          } catch (e) { R.toast("批量移出失败：" + R.errText(e), "error"); } finally { this.d.working = ""; }
          return;
        }

        if (action === "deleteBookCache" || action === "deleteBookLocalCache") {
          const isServer = action === "deleteBookCache";
          const active = books.filter((b) => this.isJobActive(b));
          const target = books.filter(function (b) {
            if (manageJobActive(dlgManage.jobs[b.bookUrl])) return false;
            return isServer ? !manageIsLocal(b) : true;
          });
          if (!target.length) {
            R.toast(active.length ? "所选书籍正在缓存中，请先等待或取消" : "所选书籍均为本地书籍，没有服务器缓存", "info");
            return;
          }
          const ok = await R.confirm(
            "确认批量删除所选书籍在" + (isServer ? "服务器上" : "浏览器中") + "的缓存章节吗？" +
              (!isServer ? "只清理当前浏览器，不会影响服务器数据。" : ""),
            isServer ? "删除服务器缓存" : "删除浏览器缓存",
            { danger: true, confirmText: "删除缓存" }
          );
          if (!ok) return;
          await this.runBatch(action, target, books.length - target.length);
          return;
        }

        if (action === "cacheBookSSE" || action === "cacheBookLocal") {
          let target = books.filter((b) => !this.isJobActive(b));
          let skipped = books.length - target.length;
          if (action === "cacheBookSSE") {
            const online = target.filter(function (b) { return !manageIsLocal(b); });
            skipped += target.length - online.length;
            target = online;
          }
          if (!target.length) {
            R.toast(action === "cacheBookSSE" ? "没有可实时缓存到服务器的在线书籍" : "所选书籍正在缓存中，请先等待或取消", "info");
            return;
          }
          await this.runBatch(action, target, skipped);
        }
      },
      async runBatch(action, books, skipped) {
        const id = ++manageBatchSeq;
        const label = action === "cacheBookSSE" ? "实时缓存到服务器" :
          action === "cacheBookLocal" ? "缓存到浏览器" :
          action === "deleteBookCache" ? "删除服务器缓存" : "删除浏览器缓存";
        const run = { id: id, canceled: false };
        manageBatchRun = run;
        this.d.batchPanel = "";
        this.d.batch = { running: true, id: id, action: action, label: label, done: 0, total: books.length, failed: 0, skipped: skipped || 0, canceled: false };
        let cursor = 0;
        const self = this;
        async function worker() {
          while (!run.canceled) {
            const i = cursor++;
            if (i >= books.length) break;
            const b = books[i];
            const type = action === "cacheBookSSE" ? "sse" : action === "cacheBookLocal" ? "local" :
              action === "deleteBookCache" ? "deleteServer" : "deleteBrowser";
            manageSetJob(b.bookUrl, {
              type: type, status: "queued", label: label,
              done: Number(b.cachedChapterCount || b.localCacheCount) || 0,
              total: manageTotal(b), startedAt: Date.now(), batchId: id
            });
            let ok = false;
            try {
              if (action === "cacheBookSSE") {
                ok = !!(await runManageSse(b, { quiet: true, batchId: id })).ok;
              } else if (action === "cacheBookLocal") {
                ok = !!(await runManageLocalCache(b, { quiet: true, batchId: id })).ok;
              } else if (action === "deleteBookCache") {
                manageSetJob(b.bookUrl, { status: "running", label: "删除服务器缓存" });
                ok = await manageDeleteServerCache(b);
              } else if (action === "deleteBookLocalCache") {
                manageSetJob(b.bookUrl, { status: "running", label: "删除浏览器缓存" });
                ok = true;
                await manageDeleteBrowserCache(b);
              }
            } catch (e) {
              ok = false;
            }
            if (!run.canceled) {
              manageDropJob(b.bookUrl);
              self.d.batch.done++;
              if (!ok) self.d.batch.failed++;
              self.d.progress = self.d.batch.done + "/" + self.d.batch.total;
            }
          }
        }
        await Promise.all([worker(), worker()]);
        if (manageBatchRun === run) manageBatchRun = null;
        if (run.canceled) return;
        this.d.batch.running = false;
        this.d.progress = "";
        const failed = this.d.batch.failed;
        const skippedText = this.d.batch.skipped ? "，跳过 " + this.d.batch.skipped + " 本" : "";
        R.toast(failed ? label + "完成，失败 " + failed + " 本" + skippedText : label + "完成（" + books.length + " 本" + skippedText + "）", failed ? "info" : "success");
        if (this.d.show) await R.loadBookManageInfo();
      },
      cancelBatch() {
        if (!this.d.batch.running) return;
        const id = this.d.batch.id;
        if (manageBatchRun) manageBatchRun.canceled = true;
        manageBatchRun = null;
        this.d.batch.canceled = true;
        this.d.batch.running = false;
        Object.keys(this.d.jobs).slice().forEach(function (url) {
          const job = dlgManage.jobs[url];
          if (!job || Number(job.batchId) !== Number(id)) return;
          if (job.type === "sse" || job.type === "local") manageCancelBook(url);
          else manageDropJob(url);
        });
        R.toast("已取消批量操作", "info");
      },
      cancelAll() {
        if (this.d.batch.running) { this.cancelBatch(); return; }
        Object.keys(this.d.jobs).slice().forEach(function (url) {
          if (manageJobActive(dlgManage.jobs[url])) manageCancelBook(url);
        });
        R.toast("已取消正在进行的缓存", "info");
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" title="书架管理" wide body-class="book-manage-body" panel-class="book-manage-modal">
      <div class="book-manage">
        <div class="bm-toolbar">
          <input class="input small bm-search" v-model="d.keyword" @input="resetPage" placeholder="搜索书名、作者或链接…" aria-label="搜索书籍" />
          <select class="select small bm-filter" v-model="d.groupFilter" @change="resetPage" aria-label="按分组筛选">
            <option value="all">全部分组</option>
            <option value="ungrouped">未分组</option>
            <option v-for="g in groups" :key="g.groupId" :value="String(g.groupId)">{{ g.groupName }}</option>
          </select>
          <select class="select small bm-filter" v-model="d.sortBy" @change="resetPage" aria-label="排序方式">
            <option value="default">书架顺序</option>
            <option value="name">按书名</option>
            <option value="author">按作者</option>
            <option value="cached">按缓存比例</option>
          </select>
          <button class="btn ghost small" type="button" @click="selectAll">{{ allChecked ? '取消全选' : '全选筛选结果' }}</button>
          <span class="bm-selstat">已选 {{ d.selected.length }} / {{ rows.length }} 本</span>
        </div>
        <p class="form-hint bm-hint">服务器缓存由后端获取章节正文；浏览器缓存保存在当前浏览器。缓存时不会改动当前阅读进度。</p>

        <div v-if="d.batch.running || activeJobs.length" class="bm-busy-strip">
          <div class="bm-busy-text">
            <span>{{ busySummary.text }}</span>
            <span class="muted" v-if="d.working">{{ d.working }}</span>
          </div>
          <div class="bm-progress" role="progressbar" aria-label="任务进度" :aria-valuemin="0" :aria-valuemax="100" :aria-valuenow="busySummary.indeterminate ? undefined : busySummary.percent">
            <span :class="{ indeterminate: busySummary.indeterminate }" :style="{ width: busySummary.indeterminate ? '38%' : busySummary.percent + '%' }"></span>
          </div>
          <button class="btn danger small" type="button" @click="cancelAll">{{ d.batch.running ? '取消批量' : '全部取消' }}</button>
        </div>
        <div v-else-if="d.working" class="bm-busy-strip single">
          <div class="bm-busy-text"><span>{{ d.working }}</span></div>
        </div>

        <div v-if="d.batchPanel" class="bm-batch-panel">
          <div class="bm-panel-head">
            <strong>{{ d.batchPanel === 'cache' ? '缓存所选书籍' : '批量操作' }}</strong>
            <span class="muted">已选 {{ d.selected.length }} 本</span>
            <button class="icon-btn bm-panel-x" type="button" @click="closeBatchPanel" aria-label="关闭批量操作面板"><r-icon name="close" :size="14"/></button>
          </div>
          <div v-if="d.batchPanel === 'cache'" class="bm-panel-actions">
            <button class="btn ghost small" type="button" :disabled="d.batch.running || !!d.working" @click="batchAction('cacheBookOnServer')">服务器排队缓存</button>
            <button class="btn ghost small" type="button" :disabled="d.batch.running || !!d.working" @click="batchAction('cacheBookSSE')">实时缓存到服务器</button>
            <button class="btn ghost small" type="button" :disabled="d.batch.running || !!d.working" @click="batchAction('cacheBookLocal')">缓存到浏览器</button>
            <button class="btn ghost small" type="button" :disabled="d.batch.running || !!d.working" @click="batchAction('deleteBookCache')">删除服务器缓存</button>
            <button class="btn ghost small" type="button" :disabled="d.batch.running || !!d.working" @click="batchAction('deleteBookLocalCache')">删除浏览器缓存</button>
          </div>
          <div v-else class="bm-panel-actions">
            <button class="btn ghost small" type="button" :disabled="d.batch.running || !!d.working" @click="batchAction('addBookGroupMulti')">添加到分组</button>
            <button class="btn ghost small" type="button" :disabled="d.batch.running || !!d.working" @click="batchAction('removeBookGroupMulti')">从分组移除</button>
            <button class="btn danger small" type="button" :disabled="d.batch.running || !!d.working" @click="batchAction('deleteBookList')">移出书架</button>
          </div>
          <p class="form-hint">批量缓存默认同时处理 2 本；本地书会自动跳过服务器缓存。</p>
        </div>

        <div class="list-box tall bm-list" v-if="!d.loading">
          <div class="bm-row" :class="{ selected: d.selected.includes(b.bookUrl) }" v-for="b in pagedRows" :key="b.bookUrl">
            <input class="bm-check" type="checkbox" :checked="d.selected.includes(b.bookUrl)" @change="toggle(b)" :aria-label="'选择《' + b.name + '》'" />
            <div class="bm-main">
              <div class="bm-title-line">
                <button class="bm-title" type="button" @click="openInfo(b)">{{ b.name }}</button>
                <span class="tag" v-if="R.isLocalBook(b)">本地</span>
              </div>
              <div class="bm-meta">
                <span>{{ b.author || '佚名' }}</span>
                <span v-if="Number(b.totalChapterNum) > 0">共 {{ b.totalChapterNum }} 章</span>
                <span v-if="!R.isLocalBook(b)">服务器 {{ Number(b.cachedChapterCount) || 0 }} / {{ Number(b.totalChapterNum) || 0 }}</span>
                <span>浏览器 {{ Number(b.localCacheCount) || 0 }} 章</span>
                <span>分组：{{ groupNames(b) }}</span>
              </div>
              <div v-if="isJobActive(b)" class="bm-job">
                <div class="bm-job-line">
                  <span>{{ jobStatus(jobFor(b)) }}</span>
                  <span class="muted" v-if="jobEta(jobFor(b))">约剩 {{ jobEta(jobFor(b)) }}</span>
                </div>
                <div class="bm-progress" role="progressbar" :aria-label="'《' + b.name + '》缓存进度'" :aria-valuemin="0" :aria-valuemax="100" :aria-valuenow="Number(jobFor(b).total) > 0 ? jobPercent(jobFor(b)) : undefined">
                  <span :class="{ indeterminate: !(Number(jobFor(b).total) > 0) }" :style="{ width: !(Number(jobFor(b).total) > 0) ? '38%' : jobPercent(jobFor(b)) + '%' }"></span>
                </div>
              </div>
            </div>
            <div class="bm-actions">
              <button class="btn ghost small bm-act" type="button" @click="edit(b)">编辑</button>
              <button class="btn ghost small bm-act" type="button" @click="setGroup(b)">分组</button>
              <button class="btn ghost small bm-act" type="button" :aria-expanded="d.openUrl === b.bookUrl && d.openPanel === 'cache'" :disabled="isJobActive(b)" @click="togglePanel(b, 'cache')">缓存<r-icon name="down" :size="12"/></button>
              <button class="btn ghost small bm-act" type="button" :aria-expanded="d.openUrl === b.bookUrl && d.openPanel === 'more'" :disabled="isJobActive(b)" @click="togglePanel(b, 'more')">更多<r-icon name="down" :size="12"/></button>
              <button v-if="isJobActive(b)" class="btn danger small bm-act" type="button" @click="cancelBook(b)">取消</button>
            </div>
            <div v-if="d.openUrl === b.bookUrl && d.openPanel === 'cache'" class="bm-row-panel">
              <button class="btn ghost small" type="button" :disabled="isJobActive(b) || R.isLocalBook(b)" @click="cacheBookOnServer(b)">服务器队列缓存</button>
              <button class="btn ghost small" type="button" :disabled="isJobActive(b) || R.isLocalBook(b)" @click="toggleSse(b)">实时缓存到服务器</button>
              <button class="btn ghost small" type="button" :disabled="isJobActive(b)" @click="toggleLocal(b)">缓存到浏览器</button>
              <button class="btn ghost small" type="button" :disabled="isJobActive(b) || R.isLocalBook(b)" @click="deleteServerCache(b)">删除服务器缓存</button>
              <button class="btn ghost small" type="button" :disabled="isJobActive(b)" @click="deleteLocalCache(b)">删除浏览器缓存</button>
              <span class="muted small" v-if="R.isLocalBook(b)">本地书不参与服务器缓存</span>
            </div>
            <div v-if="d.openUrl === b.bookUrl && d.openPanel === 'more'" class="bm-row-panel">
              <button class="btn ghost small" type="button" @click="exportBook(b, false)">导出 TXT</button>
              <button class="btn ghost small" type="button" @click="exportBook(b, true)">导出 EPUB</button>
              <button class="btn danger small" type="button" :disabled="isJobActive(b)" @click="removeOne(b)">移出书架</button>
            </div>
          </div>
          <p v-if="!rows.length" class="muted center bm-empty">没有找到匹配的书籍</p>
        </div>
        <r-loading v-else />

        <div class="bm-list-foot" v-if="!d.loading && rows.length">
          <span>第 {{ rowStart }}–{{ rowEnd }} 本，共 {{ rows.length }} 本</span>
          <div class="bm-pager">
            <span class="muted">每页</span>
            <select class="select small bm-page-size" v-model.number="d.pageSize" @change="resetPage" aria-label="每页显示数量">
              <option :value="25">25</option>
              <option :value="50">50</option>
              <option :value="100">100</option>
              <option :value="200">200</option>
              <option :value="300">300</option>
              <option :value="400">400</option>
            </select>
            <button class="btn ghost small" type="button" :disabled="d.page <= 1" @click="goPage(d.page - 1)">上一页</button>
            <span class="mono bm-page-info">{{ Math.min(d.page, pageCount) }} / {{ pageCount }}</span>
            <button class="btn ghost small" type="button" :disabled="d.page >= pageCount" @click="goPage(d.page + 1)">下一页</button>
          </div>
        </div>
      </div>
      <template #footer>
        <div class="bm-foot">
          <div class="foot-left bm-foot-left">
            <button class="btn ghost small" type="button" :disabled="d.batch.running || !!d.working" @click="openBatchPanel('cache')">缓存所选<r-icon name="down" :size="12"/></button>
            <button class="btn ghost small" type="button" :disabled="d.batch.running || !!d.working" @click="openBatchPanel('manage')">批量操作<r-icon name="down" :size="12"/></button>
          </div>
          <div class="spacer"></div>
          <button class="btn primary" type="button" @click="d.show = false">完成</button>
        </div>
      </template>
    </r-modal>`
  };

  C["dlg-manage-group"] = {
    computed: { d: () => dlgManageGroup, groups() { return R.customGroups(); } },
    methods: {
      async save() {
        if (this.d.busy) return;
        const gid = Number(this.d.groupId);
        const g = this.groups.find(function (x) { return Number(x.groupId) === gid; });
        if (!g) { R.toast("请选择一个分组", "error"); return; }
        const isAdd = this.d.mode === "add";
        const eligible = this.d.books.filter(function (b) {
          const inside = R.bookInGroupMask(b, gid);
          return isAdd ? !inside : inside;
        });
        if (!eligible.length) {
          R.toast(isAdd ? "所选书籍已全部在「" + g.groupName + "」分组中" : "所选书籍都不在「" + g.groupName + "」分组中", "info");
          return;
        }
        this.d.busy = true;
        try {
          await R.http.post(
            isAdd ? "/addBookGroupMulti" : "/removeBookGroupMulti",
            { groupId: gid, bookList: eligible.map(manageBookPayload) },
            {},
            {}
          );
          this.d.show = false;
          R.toast((isAdd ? "已添加到分组：" : "已从分组移除：") + g.groupName + "（" + eligible.length + " 本）", "success");
          await R.loadBookshelf(false);
          if (dlgManage.show) await R.loadBookManageInfo();
        } catch (e) {} finally { this.d.busy = false; }
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" :title="d.mode === 'add' ? '批量添加分组' : '批量移除分组'" panel-class="batch-group-modal">
      <p class="form-hint" v-if="d.mode === 'add'">从已选的 {{ d.books.length }} 本书中，把尚未加入该分组的书添加进去。</p>
      <p class="form-hint" v-else>只从已选书籍中移除确实属于该分组的书，不会把其他书误加进分组。</p>
      <label class="field" style="margin-top: 12px"><span>选择分组</span>
        <select class="select" v-model="d.groupId" aria-label="选择分组">
          <option value="">请选择分组</option>
          <option v-for="g in groups" :key="g.groupId" :value="String(g.groupId)">{{ g.groupName }}</option>
        </select>
      </label>
      <template #footer>
        <button class="btn ghost" type="button" :disabled="d.busy" @click="d.show = false">取消</button>
        <button class="btn primary" type="button" :disabled="d.busy" @click="save">{{ d.busy ? '处理中…' : (d.mode === 'add' ? '确认添加' : '确认移除') }}</button>
      </template>
    </r-modal>`
  };

  /* ---------- 修改封面 ---------- */
  const dlgCover = R.dlg.bookCover = Vue.reactive({ show: false, book: null, list: [], loading: false, keyword: "" });
  R.openBookCover = async function (book) {
    dlgCover.book = Object.assign({}, book);
    dlgCover.list = [];
    dlgCover.show = true;
    dlgCover.loading = true;
    try {
      const res = await R.http.post("/getAvailableBookSource", { url: book.bookUrl, refresh: 0 }, {}, { timeout: 90000, silent: true });
      dlgCover.list = res.data || [];
    } catch (e) { R.toast("获取其它书源封面失败：" + R.errText(e), "error"); }
    finally { dlgCover.loading = false; }
  };
  C["dlg-book-cover"] = {
    computed: { d: () => dlgCover, rows() { const kw = this.d.keyword.trim().toLowerCase(); return kw ? this.d.list.filter(function (b) { return ((b.name || "") + " " + (b.author || "")).toLowerCase().indexOf(kw) >= 0; }) : this.d.list; } },
    methods: {
      async pickCover(item) {
        const b = Object.assign({}, this.d.book);
        if (item.coverUrl) b.coverUrl = item.coverUrl;
        try {
          await R.http.post("/saveBook", b, {}, {});
          R.toast("封面已更新", "success");
          dlgCover.show = false;
          await R.loadBookshelf(false);
        } catch (e) {}
      },
      async pickSourceBook(item) {
        const b = Object.assign({}, item, {
          group: this.d.book.group,
          durChapterTitle: this.d.book.durChapterTitle, durChapterIndex: this.d.book.durChapterIndex,
          durChapterPos: this.d.book.durChapterPos, durChapterTime: this.d.book.durChapterTime,
          originName: item.originName || item.origin || this.d.book.originName
        });
        try {
          await R.http.post("/saveBook", b, {}, {});
          R.toast("已改用这个来源的书籍信息", "success");
          dlgCover.show = false;
          await R.loadBookshelf(false);
        } catch (e) {}
      },
      async upload(e) {
        const f = e.target.files && e.target.files[0];
        if (!f) return;
        try {
          const res = await R.http.postForm("/uploadFile", (function () { const fd = new FormData(); fd.append("file", f); fd.append("file0", f); return fd; })(), {}, {});
          const urls = (res.data || []).map(function (x) { return typeof x === "string" ? x : (x.url || x.path || ""); }).filter(Boolean);
          if (!urls.length) { R.toast("上传成功但未返回地址", "error"); return; }
          await this.pickCover({ coverUrl: urls[0] });
        } catch (err) {}
        e.target.value = "";
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" :title="'修改封面 · ' + (d.book ? d.book.name : '')" wide panel-class="book-cover-modal">
      <div class="row-inline cover-tools">
        <input class="input small" v-model="d.keyword" placeholder="按书名 / 作者筛选…" aria-label="筛选其它来源封面" />
        <label class="btn ghost small upload-label">上传封面<input type="file" accept="image/*" @change="upload" hidden /></label>
        <div class="spacer"></div>
        <span class="cover-current"><span class="muted small">当前封面：</span><span class="mono small ellipsis">{{ d.book && d.book.coverUrl }}</span></span>
      </div>
      <r-loading v-if="d.loading" text="正在其它书源里寻找可用封面…" />
      <div v-else-if="!rows.length" class="empty-state small"><p class="empty-title">暂无其它来源</p><p class="empty-hint">可以在上方直接上传本地图片当封面。</p></div>
      <div v-else class="cover-pick-grid">
        <div class="cover-pick" v-for="(item, i) in rows" :key="i">
          <r-cover :book="item" />
          <div class="pick-meta">
            <p class="small ellipsis" :title="item.name">{{ item.name }}</p>
            <p class="muted small ellipsis">{{ item.originName }}</p>
            <div class="pick-actions">
              <button class="btn small primary" v-if="item.coverUrl" @click="pickCover(item)">用封面</button>
              <button class="btn small ghost" @click="pickSourceBook(item)">用整条</button>
            </div>
          </div>
        </div>
      </div>
      <template #footer><button class="btn primary" @click="d.show=false">关闭</button></template>
    </r-modal>`
  };

  /* ---------- 导入本地书籍 ---------- */
  const EPUB_TOC_RULES = [
    { id: "epub-spin-toc", name: "根据 Spin 获取章节，使用 Toc 补充章节名", rule: "spin+toc" },
    { id: "epub-spin-toc-strict", name: "根据 Spin 获取章节，强制使用 Toc 章节名", rule: "spin<toc" },
    { id: "epub-spin", name: "根据 Spin 获取章节", rule: "spin" },
    { id: "epub-toc-spin", name: "根据 Toc 获取章节，使用 Spin 补充章节名", rule: "toc+spin" },
    { id: "epub-toc-spin-strict", name: "根据 Toc 获取章节，强制使用 Spin 章节名", rule: "toc<spin" },
    { id: "epub-toc", name: "根据 Toc 获取章节", rule: "toc" }
  ];
  const PDF_TOC_RULES = [
    { id: "pdf-outline", name: "使用书签作为章节", rule: "outline" },
    { id: "pdf-page", name: "一页一章", rule: "page" }
  ];
  function localBookExt(book) {
    const candidates = [book && book.bookUrl, book && book.originName];
    for (const candidate of candidates) {
      const raw = String(candidate || "").split(/[?#]/)[0].toLowerCase();
      const m = /\.([a-z0-9]+)$/.exec(raw);
      if (m) return m[1];
    }
    return "";
  }
  R.importTocRulesForBook = function (book) {
    const ext = localBookExt(book);
    if (ext === "txt") return (Array.isArray(R.store.txtTocRules) ? R.store.txtTocRules : []).filter(function (r) { return r.enable !== false; });
    if (ext === "epub") return EPUB_TOC_RULES.slice();
    if (ext === "pdf") return PDF_TOC_RULES.slice();
    return [];
  };
  const dlgImport = R.dlg.importBook = Vue.reactive({ show: false, book: null, chapters: [], groupIds: [], tocRule: "", queue: [], onQueueDone: null });
  function openImportItem(item) {
    dlgImport.book = item.book;
    dlgImport.chapters = item.chapters || [];
    dlgImport.groupIds = [];
    dlgImport.tocRule = String((item.book && item.book.tocUrl) || "");
    dlgImport.show = true;
  }
  R.pickLocalBooks = function () {
    let inp = document.getElementById("global-book-file");
    if (!inp) {
      inp = document.createElement("input");
      inp.type = "file"; inp.multiple = true; inp.id = "global-book-file";
      inp.accept = ".txt,.epub,.html,.htm,.zip,.mobi,.azw3,.fb2,.cbz,.pdf,.umd,.tar";
      inp.style.display = "none"; inp.addEventListener("change", R.importLocalFiles);
      document.body.appendChild(inp);
    }
    inp.value = "";
    inp.click();
  };
  R.importBookPreview = async function (files) {
    const fd = new FormData();
    for (let i = 0; i < files.length; i++) fd.append("file" + i, files[i]);
    const res = await R.http.postForm("/importBookPreview", fd, {}, { timeout: 300000, silent: true });
    return res.data || [];
  };
  async function saveImportBook(book, groupIds) {
    const b = Object.assign({}, book, { group: R.groupMask(groupIds || []) });
    return R.http.post("/saveBook", b, {}, {});
  }
  R.importLocalFiles = async function (e) {
    const files = Array.from((e.target && e.target.files) || []);
    if (!files.length) return;
    try {
      const list = await R.importBookPreview(files);
      if (!list.length) { R.toast("没有从文件里读出书籍", "error"); return; }
      if (list.length === 1) {
        dlgImport.queue = [];
        openImportItem(list[0]);
        return;
      }
      const bulk = await R.confirm("你选择了 " + list.length + " 本书，要全部自动导入吗？选「取消」可逐本确认。", "批量导入", { confirmText: "批量导入", cancelText: "逐本确认" });
      if (bulk) {
        let ok = 0, failed = [];
        for (let i = 0; i < list.length; i++) {
          R.toast("正在导入 " + (i + 1) + "/" + list.length + "：" + (list[i].book.name || ""), "info", 1200);
          try { await saveImportBook(list[i].book, []); ok++; }
          catch (err) { failed.push({ item: list[i], err: err }); }
        }
        await R.loadBookshelf(false);
        if (!failed.length) R.toast("已导入 " + ok + " 本书", "success");
        else R.notifyRetry("导入完成：成功 " + ok + " 本，失败 " + failed.length + " 本", R.errText(failed[0].err), function () {
          R.importBookQueue(failed.map(function (x) { return x.item; }));
        });
      } else {
        R.importBookQueue(list);
      }
    } catch (err) {
      R.toast(R.errText(err) || "上传书籍失败", "error");
    }
    if (e.target) e.target.value = "";
  };
  R.importBookQueue = function (list) {
    if (!list || !list.length) return;
    const first = list[0];
    dlgImport.queue = list.slice(1);
    openImportItem(first);
  };
  C["dlg-import-book"] = {
    computed: {
      d: () => dlgImport,
      groups() { return R.customGroups(); },
      rules() { return R.importTocRulesForBook(this.d.book); },
      showRule() { return /^(?:txt|epub|pdf)$/i.test(localBookExt(this.d.book)); }
    },
    methods: {
      async refreshToc() {
        const b = this.d.book;
        try {
          R.toast("正在按规则重新解析目录…", "info", 1200);
          const res = await R.http.post("/getChapterListByRule", b, {}, { timeout: 120000 });
          if (res.data && res.data.book) {
            dlgImport.book = res.data.book;
            dlgImport.chapters = res.data.chapters || [];
            dlgImport.tocRule = String(res.data.book.tocUrl || dlgImport.tocRule || "");
            R.toast("目录已刷新：" + dlgImport.chapters.length + " 章", "success");
          }
        } catch (e) {}
      },
      onRuleChange() {
        const selected = String(this.d.tocRule || "");
        const rule = this.rules.find((r) => r.rule === selected);
        /* “自动检测”的值是空串，规则列表里没有对应项；必须显式清掉之前的规则。 */
        this.d.book.tocUrl = rule ? rule.rule : selected;
      },
      async save() {
        const b = this.d.book;
        if (!String(b.name || "").trim()) { R.toast("书名不能为空", "error"); return; }
        try {
          await saveImportBook(b, this.d.groupIds);
          R.toast("导入成功：" + b.name, "success");
          dlgImport.show = false;
          await R.loadBookshelf(false);
          if (dlgImport.queue && dlgImport.queue.length) {
            R.importBookQueue(dlgImport.queue);
          }
        } catch (e) {}
      },
      cancel() {
        dlgImport.show = false;
        if (dlgImport.queue && dlgImport.queue.length) setTimeout(function () { R.importBookQueue(dlgImport.queue); }, 120);
      }
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" :title="'导入书籍' + (d.book ? ' · ' + d.book.name : '')" wide panel-class="import-book-modal">
      <div v-if="d.book" class="import-book">
        <div class="import-top">
          <r-cover :book="d.book" big />
          <div class="import-fields">
            <label class="field"><span>书名</span><input class="input" v-model="d.book.name" /></label>
            <label class="field"><span>作者</span><input class="input" v-model="d.book.author" /></label>
            <div class="field span2"><span>分组</span>
              <div class="check-list" v-if="groups.length"><label class="check-line" v-for="g in groups" :key="g.groupId"><input type="checkbox" :value="g.groupId" v-model="d.groupIds" /> <span>{{ g.groupName }}</span></label></div>
              <span v-else class="muted">暂无自定义分组</span>
            </div>
            <template v-if="showRule">
              <label class="field"><span>目录规则</span>
                <select class="select" v-model="d.tocRule" @change="onRuleChange">
                  <option value="">自动检测</option>
                  <option v-for="r in rules" :key="r.id" :value="r.rule">{{ r.name }}</option>
                </select>
              </label>
              <button class="btn ghost small" type="button" @click="refreshToc">刷新目录</button>
              <label class="field span2"><span>目录地址（可选）</span><input class="input mono" v-model="d.book.tocUrl" /></label>
            </template>
          </div>
        </div>
        <div class="sec-title">章节列表（{{ d.chapters.length }}）</div>
        <div class="chapter-preview"><p v-for="(c, i) in d.chapters" :key="i">{{ i + 1 }}. {{ c.title }}</p><p v-if="!d.chapters.length" class="muted">暂无章节</p></div>
      </div>
      <template #footer>
        <button class="btn ghost" @click="cancel">取消</button>
        <button class="btn primary" @click="save">确定导入</button>
      </template>
    </r-modal>`
  };
})();
