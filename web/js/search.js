/* 搜索页：单源 / 多源 SSE 流式搜索、暂停续搜、完全匹配过滤、手动加书、最近阅读 */
(function () {
  const R = window.R;
  const C = R.components;
  const { reactive, computed, ref, watch } = Vue;

  R.CONCURRENT_LIST = [4, 8, 16, 32, 64, 128, 256];

  /* ---------- 搜索结果书源列表弹窗 ---------- */
  const dlgSrc = R.dlg.searchSources = reactive({ show: false, book: null });
  C["dlg-search-sources"] = {
    computed: { d: () => dlgSrc },
    methods: {
      close() { dlgSrc.show = false; },
      sources() {
        const b = dlgSrc.book;
        if (!b) return [];
        const alt = Array.isArray(b.alternateSources) ? b.alternateSources : [];
        const list = alt.map(s => ({ originName: s.originName || s.bookSourceName || "未知来源", origin: s.origin || s.bookSourceUrl || "", bookUrl: s.bookUrl || s.url || "" }));
        if (!list.length) list.push({ originName: b.originName || b.origin || "当前来源", origin: b.origin || "", bookUrl: b.bookUrl || "" });
        return list;
      }
    },
    template: `
      <r-modal :show="d.show" @update:show="d.show = $event" :title="'「' + (d.book ? d.book.name : '') + '」的搜索来源'" wide panel-class="search-sources-modal">
        <div v-if="d.book" class="source-list">
          <div v-for="(s, i) in sources()" :key="i" class="source-row">
            <div class="grow">
              <div class="ellipsis"><b>{{ s.originName }}</b></div>
              <div class="muted small ellipsis">{{ s.bookUrl || s.origin }}</div>
            </div>
            <button class="btn small" @click="() => { d.show = false; R.openBookInfo(s); }">详情</button>
          </div>
        </div>
        <template #footer><button class="btn ghost" @click="close">关闭</button></template>
      </r-modal>
    `
  };

  /* ---------- 搜索页 ---------- */
  C["app-search"] = {
    setup() {
      const st = R.store;
      const q = reactive({
        key: "",
        loading: false,
        paused: false,
        finished: false,
        error: "",
        results: [],
        elapsed: 0,
        scanned: 0,
        total: 0,
        failedSources: 0,
        totalBooks: 0,
        reconnecting: false,
        reconnectAttempt: 0,
        budgetSec: 20,
        sourceList: null,
        direct: false,
        expanded: {}
      });
      let es = null;
      let timer = null;
      let flushTimer = null;
      let pending = false;
      let startAt = 0;
      let lastIndexSeen = -1;
      let alive = true;
      let requestSeq = 0;
      let singleAbort = null;
      let reconnectTimer = null;
      let reconnectAttempts = 0;
      let offSessionReset = null;

      const cfg = computed(() => st.searchConfig);
      const enabledSources = computed(() => (st.bookSources || []).filter(s => s && s.enabled !== false));
      const sourceOptions = computed(() => {
        const list = enabledSources.value;
        const group = cfg.value.bookSourceGroup || "";
        return list.filter(s => {
          if (group && !(s.bookSourceGroup || "").split(/[,，;；]/).map(x => x.trim()).includes(group)) return false;
          return true;
        });
      });
      const sourceGroups = computed(() => {
        const set = new Set();
        enabledSources.value.forEach(s => {
          String(s.bookSourceGroup || "").split(/[,，;；]/).map(x => x.trim()).filter(Boolean).forEach(g => set.add(g));
        });
        return Array.from(set);
      });
      /* 后端进度游标按完整书源表索引推进；停用源会被快速跳过，仍计入扫描分母。 */
      const searchScopeCount = computed(() => cfg.value.searchType === "single" ? 1 : (st.bookSources || []).length);
      /* v3.2.14 的 readingRecent 只存单条；合并书架中有真实阅读时间的书，按最近阅读排序。 */
      const recentCleared = ref(false);
      watch(() => st.recent, () => { recentCleared.value = false; });
      const recent = computed(() => {
        if (recentCleared.value) return [];
        const out = [];
        const push = item => {
          if (!item || !(item.bookUrl || item.name)) return;
          if (item.bookUrl && out.some(x => x.bookUrl === item.bookUrl)) return;
          out.push(item);
        };
        const r = st.recent;
        if (Array.isArray(r)) r.forEach(push);
        else if (r && typeof r === "object") push(r);
        (st.shelfBooks || []).slice()
          .filter(b => Number(b.durChapterTime) > 0)
          .sort((a, b) => Number(b.durChapterTime || 0) - Number(a.durChapterTime || 0))
          .forEach(push);
        return out.slice(0, 6);
      });
      const exactMatches = computed(() => {
        const key = String(q.key || "").trim().toLowerCase();
        if (!key) return [];
        return q.results.filter(b => String(b.name || "").trim().toLowerCase() === key);
      });
      /* 多源精准模式直接让后端做书名等值筛选；单源接口没有 accurate 标记，仍在收到结果后前端过滤。 */
      const backendExact = computed(() => cfg.value.exactMatch && cfg.value.searchType === "multi");
      const exactFallback = computed(() => cfg.value.exactMatch && !backendExact.value && !q.direct && !q.loading && q.results.length > 0 && exactMatches.value.length === 0);
      const resultsView = computed(() => {
        if (q.direct) return q.results.slice();
        if (!cfg.value.exactMatch) return q.results.slice();
        if (exactMatches.value.length) return exactMatches.value;
        return exactFallback.value ? q.results.slice() : [];
      });
      const scopeText = computed(() => {
        if (cfg.value.searchType === "single") {
          const s = (st.bookSources || []).find(x => x.bookSourceUrl === cfg.value.bookSourceUrl);
          return "指定书源" + (s && s.bookSourceName ? "「" + s.bookSourceName + "」" : "");
        }
        return cfg.value.bookSourceGroup ? "书源分组「" + cfg.value.bookSourceGroup + "」" : "全部书源";
      });
      const canBroadenScope = computed(() => cfg.value.searchType === "single" || !!cfg.value.bookSourceGroup);
      const emptyTitle = computed(() => {
        if (!cfg.value.exactMatch) return "没有找到相关书籍";
        return q.paused ? "已扫描的书源中暂未找到完全匹配" : "没有书名完全匹配「" + q.key + "」";
      });
      const emptyHint = computed(() => {
        const scope = "当前范围：" + scopeText.value + "。";
        if (cfg.value.exactMatch) {
          return scope + (q.paused
            ? "已扫描 " + q.scanned + (q.total ? " / " + q.total : "") + " 个书源，可点上方「继续搜索」，或扩大范围 / 改搜近似书名。"
            : "这些书源里没有书名完全等于该关键词的书，可以扩大搜索范围或改搜近似书名。");
        }
        return (canBroadenScope.value ? scope : "") + "换个关键词，或检查书源是否已启用/有效";
      });

      function stopClock() {
        if (timer) { clearInterval(timer); timer = null; }
      }
      function closeStream() {
        if (reconnectTimer) { clearTimeout(reconnectTimer); reconnectTimer = null; }
        reconnectAttempts = 0;
        q.reconnecting = false;
        q.reconnectAttempt = 0;
        if (es) { try { es.close(); } catch (e) {} es = null; }
        if (singleAbort) { try { singleAbort.abort(); } catch (e) {} singleAbort = null; }
        stopClock();
        requestSeq++;
      }
      function resetSearch() {
        closeStream();
        if (flushTimer) { clearTimeout(flushTimer); flushTimer = null; }
        q.loading = false; q.paused = false; q.finished = false;
        q.error = "";
        q.results = []; q.elapsed = 0; q.scanned = 0; q.total = 0;
        q.failedSources = 0; q.totalBooks = 0; q.sourceList = null; q.direct = false;
        q.reconnecting = false; q.reconnectAttempt = 0;
        lastIndexSeen = -1;
      }
      function updateScan(idx) {
        if (typeof idx === "number" && idx > lastIndexSeen) lastIndexSeen = idx;
        if (lastIndexSeen >= 0) q.scanned = lastIndexSeen + 1;
      }
      function sortResults() {
        const key = q.key.trim();
        const k = key.toLowerCase();
        q.results.sort((a, b) => {
          const an = String(a.name || "").trim(), bn = String(b.name || "").trim();
          const ae = an === key, be = bn === key;
          if (ae !== be) return ae ? -1 : 1;
          const ah = String(a.name || "").toLowerCase().includes(k), bh = String(b.name || "").toLowerCase().includes(k);
          if (ah !== bh) return ah ? -1 : 1;
          return (b.sourceCount || 1) - (a.sourceCount || 1);
        });
      }
      function mergeBooks(list) {
        if (!Array.isArray(list) || !list.length) return;
        let changed = false;
        for (const raw of list) {
          if (!raw || !raw.name) continue;
          const key = raw.name + "_" + (raw.author || "");
          const sourceKey = String(raw.origin || raw.bookSourceUrl || raw.originName || raw.bookUrl || "");
          const exist = q.results.find(x => (x.name + "_" + (x.author || "")) === key);
          if (exist) {
            const alt = exist.alternateSources || (exist.alternateSources = []);
            const found = sourceKey && alt.find(s =>
              String(s.bookSourceUrl || s.origin || s.originName || s.bookUrl || "") === sourceKey
            );
            if (sourceKey && !found) {
              alt.push({ originName: raw.originName || "", origin: raw.origin || raw.bookSourceUrl || "", bookUrl: raw.bookUrl || "" });
              exist.sourceCount = (exist.sourceCount || 1) + 1;
              changed = true;
            }
            if (!exist.coverUrl && raw.coverUrl) exist.coverUrl = raw.coverUrl;
            if (!exist.intro && raw.intro) exist.intro = raw.intro;
          } else {
            const item = Object.assign({}, raw);
            item.sourceCount = raw.sourceCount || 1;
            item.alternateSources = raw.alternateSources ? raw.alternateSources.slice() : [];
            if (sourceKey && !item.alternateSources.some(s =>
              String(s.bookSourceUrl || s.origin || s.originName || s.bookUrl || "") === sourceKey
            )) {
              item.alternateSources.push({ originName: raw.originName || "", origin: raw.origin || raw.bookSourceUrl || "", bookUrl: raw.bookUrl || "" });
            }
            q.results.push(item);
            changed = true;
          }
        }
        return changed;
      }
      function scheduleFlush(force) {
        if (force) {
          if (flushTimer) { clearTimeout(flushTimer); flushTimer = null; }
          pending = false;
          sortResults();
          q.results = q.results.slice();
          return;
        }
        pending = true;
        if (flushTimer) return;
        flushTimer = setTimeout(() => {
          flushTimer = null;
          if (pending) { pending = false; sortResults(); q.results = q.results.slice(); }
        }, 400);
      }
      function beginClock() {
        stopClock();
        startAt = Date.now();
        timer = setInterval(() => {
          q.elapsed = Math.floor((Date.now() - startAt) / 1000);
          if (q.loading && cfg.value.searchType === "multi" && q.elapsed >= q.budgetSec) {
            pauseSearch();
          }
        }, 250);
      }
      function pauseSearch() {
        if (!q.loading) return;
        closeStream();
        q.loading = false;
        q.paused = true;
        scheduleFlush(true);
      }

      function requestKey() {
        const key = q.key.trim();
        return backendExact.value ? "=" + key : key;
      }

      function buildSSEQuery() {
        const c = cfg.value;
        return R.buildQuery({
          accessToken: st.token,
          v: Date.now(),
          key: requestKey(),
          bookSourceUrl: c.bookSourceUrl || "",
          bookSourceGroup: c.searchType === "multi" ? (c.bookSourceGroup || "") : "",
          concurrentCount: c.concurrentCount || 64,
          lastIndex: lastIndexSeen,
          page: 1
        });
      }

      function startMultiSSE(seq) {
        if (!alive || seq !== requestSeq) return;
        const url = R.apiUrl("/searchBookMultiSSE") + "?" + buildSSEQuery();
        const src = new EventSource(url);
        es = src;
        q.reconnecting = reconnectAttempts > 0;
        q.reconnectAttempt = reconnectAttempts;
        src.addEventListener("message", ev => {
          if (!alive || seq !== requestSeq || es !== src) return;
          let d;
          try { d = JSON.parse(ev.data); } catch (e) { return; }
          if (typeof d.lastIndex === "number") {
            const previous = lastIndexSeen;
            updateScan(d.lastIndex);
            if (d.lastIndex > previous) {
              reconnectAttempts = 0;
              q.reconnecting = false;
              q.reconnectAttempt = 0;
            }
          }
          if (Array.isArray(d.data) && d.data.length) {
            const changed = mergeBooks(d.data);
            if (changed) scheduleFlush(false);
          }
          if (d.isEnd) endSearch(true);
        });
        src.addEventListener("end", ev => {
          if (!alive || seq !== requestSeq || es !== src) return;
          reconnectAttempts = 0;
          q.reconnecting = false;
          q.reconnectAttempt = 0;
          let complete = true;
          try {
            const d = ev.data ? JSON.parse(ev.data) : {};
            if (typeof d.lastIndex === "number") updateScan(d.lastIndex);
            if (d.isEnd === false) complete = false;
          } catch (e) {}
          endSearch(complete);
        });
        src.addEventListener("error", ev => {
          if (!alive || seq !== requestSeq || es !== src) return;
          if (ev && ev.data) {
            let message = "搜索失败";
            try {
              const payload = JSON.parse(ev.data);
              message = payload && (payload.errorMsg || (payload.data && payload.data.errorMsg)) || message;
            } catch (e) {}
            closeStream();
            q.loading = false;
            q.paused = false;
            q.finished = true;
            q.error = R.errText(message);
            scheduleFlush(true);
            toastSearchError(R.errText(message));
            return;
          }
          handleMultiDisconnect(seq, src);
        });
      }
      function handleMultiDisconnect(seq, src) {
        if (!alive || seq !== requestSeq || es !== src || !q.loading) return;
        try { src.close(); } catch (e) {}
        es = null;
        if (reconnectAttempts >= 3) {
          closeStream();
          q.loading = false;
          q.paused = true;
          q.finished = false;
          scheduleFlush(true);
          R.notifyRetry(
            "搜索连接中断",
            "已保留找到的结果，可以点这里继续搜索。",
            continueSearch
          );
          return;
        }
        reconnectAttempts++;
        q.reconnecting = true;
        q.reconnectAttempt = reconnectAttempts;
        const delay = reconnectAttempts === 1 ? 350 : reconnectAttempts === 2 ? 800 : 1500;
        reconnectTimer = setTimeout(function () {
          reconnectTimer = null;
          if (alive && seq === requestSeq && q.loading) startMultiSSE(seq);
        }, delay);
      }
      function toastSearchError(msg) {
        R.toast(msg, "error");
      }
      function endSearch(isEnd) {
        closeStream();
        q.loading = false;
        q.error = "";
        scheduleFlush(true);
        if (isEnd === false) {
          /* 后端按 searchSize 分批结束但仍有剩余书源：保留“继续搜索”，不要误报搜索完成。 */
          q.paused = true;
          q.finished = false;
          return;
        }
        q.paused = false;
        q.finished = true;
        if (cfg.value.exactMatch && !q.direct && resultsView.value.length === 0 && q.results.length > 0) {
          R.toast("没有完全匹配「" + q.key + "」的书名，已显示全部结果", "info");
        }
      }

      async function startSingle(seq) {
        if (!cfg.value.bookSourceUrl) {
          R.toast("请先选择单源书源", "error");
          return;
        }
        beginClock();
        const ctrl = typeof AbortController !== "undefined" ? new AbortController() : null;
        singleAbort = ctrl;
        try {
          const res = await R.request("/searchBook", {
            method: "POST",
            data: {
              key: requestKey(),
              bookSourceUrl: cfg.value.bookSourceUrl,
              bookSourceGroup: cfg.value.bookSourceGroup || "",
              concurrentCount: cfg.value.concurrentCount || 64,
              lastIndex: 0,
              page: 1
            },
            params: { bookSourceUrl: cfg.value.bookSourceUrl },
            timeout: 120000,
            retry: false,
            signal: ctrl ? ctrl.signal : undefined,
            title: "单源搜索失败"
          });
          if (singleAbort === ctrl) singleAbort = null;
          if (!alive || seq !== requestSeq) return;
          const data = res.data;
          const list = Array.isArray(data) ? data : (data && Array.isArray(data.list) ? data.list : []);
          mergeBooks(list);
          q.total = 1; q.scanned = 1;
          endSearch(true);
        } catch (e) {
          if (singleAbort === ctrl) singleAbort = null;
          if (!alive || seq !== requestSeq || (e && (e.isAbort || e.name === "AbortError"))) return;
          closeStream();
          q.loading = false;
          q.finished = true;
          q.error = R.errText(e);
          toastSearchError(R.errText(e));
        }
      }

      function searchBook(page) {
        if (page !== 1) { go(0); return; }
        const key = q.key.trim();
        if (!key) { R.toast("请输入书名、作者或关键词", "error"); return; }
        resetSearch();
        q.key = key;
        q.loading = true;
        q.total = searchScopeCount.value;
        beginClock();
        const seq = ++requestSeq;
        if (cfg.value.searchType === "single") {
          startSingle(seq);
        } else {
          startMultiSSE(seq);
        }
      }
      function continueSearch() {
        if (q.loading) return;
        q.paused = false;
        q.loading = true;
        beginClock();
        q.total = searchScopeCount.value;
        const seq = ++requestSeq;
        if (cfg.value.searchType === "single") startSingle(seq);
        else startMultiSSE(seq);
      }
      function stopSearch(clear) {
        const had = q.loading;
        closeStream();
        q.loading = false;
        q.paused = false;
        if (had) { q.finished = true; scheduleFlush(true); }
        if (clear === true) resetSearch();
      }
      function switchSourceFilter() {
        // 重新构建可选书源
      }
      function addResult(book) {
        saveBookToShelf(book);
      }
      async function saveBookToShelf(book) {
        const exist = R.findInShelf(book.bookUrl);
        if (exist) { R.toast("已在书架中：" + book.name, "info"); return; }
        const epoch = R.sessionGeneration ? R.sessionGeneration() : null;
        try {
          const res = await R.request("/saveBook", { method: "POST", data: Object.assign({}, book, { isInShelf: true, group: 0 }), timeout: 60000, alert: false });
          if (epoch !== null && R.isSessionCurrent && !R.isSessionCurrent(epoch)) return;
          const saved = (res && res.data) || book;
          R.saveBookToShelfCache(saved);
          R.toast("已加入书架：" + (saved.name || book.name), "success");
          await R.loadBookshelf(false).catch(() => {});
        } catch (e) {
          if (epoch !== null && R.isSessionCurrent && !R.isSessionCurrent(epoch)) return;
          R.toast("加入书架失败：" + R.errText(e), "error");
        }
      }
      function openBook(book) {
        // 搜索结果可能保留加入书架前的简化对象；阅读器必须拿最新的书架详情与目录信息。
        const shelfBook = R.findInShelf(book.bookUrl);
        if (shelfBook) {
          R.openReader(shelfBook);
        } else {
          R.openBookInfo(book);
        }
      }
      function clearRecent() {
        R.removeCache(R.currentUserName() + "@readingRecent");
        st.recent = null;
        recentCleared.value = true;
        R.toast("已清除最近阅读", "success");
      }
      function saveBookManual() {
        let src = null;
        if (cfg.value.bookSourceUrl) src = (st.bookSources || []).find(s => s.bookSourceUrl === cfg.value.bookSourceUrl);
        R.openBookForm(Object.assign({ name: q.key.trim() || "" }, src ? { origin: src.bookSourceUrl, originName: src.bookSourceName } : {}), true, async () => {
          await R.loadBookshelf(false).catch(() => {});
        });
      }
      async function searchBookManual() {
        if (!cfg.value.bookSourceUrl) { R.toast("请先选择单源书源", "error"); return; }
        const prefill = /^https?:\/\//i.test(q.key.trim()) ? q.key.trim() : "";
        const input = await R.prompt("请输入书籍链接", "精确搜书", prefill, { confirmText: "确定", cancelText: "取消" });
        if (input == null) return;
        const url = String(input).trim();
        if (!/^(http|https):\/\/.+/i.test(url)) { R.toast("url 形式不正确", "error"); return; }
        resetSearch();
        q.direct = true;
        q.loading = true;
        q.total = 1;
        beginClock();
        const seq = ++requestSeq;
        const ctrl = typeof AbortController !== "undefined" ? new AbortController() : null;
        singleAbort = ctrl;
        try {
          const res = await R.request("/getBookInfo", {
            method: "POST",
            data: { url: url, bookSourceUrl: cfg.value.bookSourceUrl },
            timeout: 30000,
            silent: true,
            retry: false,
            signal: ctrl ? ctrl.signal : undefined
          });
          if (singleAbort === ctrl) singleAbort = null;
          if (!alive || seq !== requestSeq) return;
          const book = res && res.data;
          if (book && book.name && book.author) {
            mergeBooks([book]);
            q.scanned = 1;
            endSearch(true);
          } else {
            stopClock();
            q.loading = false;
            q.finished = true;
            R.toast("没有搜索到书籍", "error");
          }
        } catch (e) {
          if (singleAbort === ctrl) singleAbort = null;
          if (!alive || seq !== requestSeq || (e && (e.isAbort || e.name === "AbortError"))) return;
          stopClock();
          q.loading = false;
          q.finished = true;
          R.toast("搜索书籍失败：" + R.errText(e), "error");
        }
      }
      function toggleSources(book) {
        dlgSrc.book = book;
        dlgSrc.show = true;
      }
      function persistCfg() {
        R.persistSearchConfig();
      }
      function searchAllSources() {
        cfg.value.searchType = "multi";
        cfg.value.bookSourceGroup = "";
        cfg.value.bookSourceUrl = "";
        persistCfg();
        searchBook(1);
      }
      function searchFuzzy() {
        cfg.value.exactMatch = false;
        persistCfg();
        searchBook(1);
      }
      function onTypeChange() { persistCfg(); }
      function onSourceChange() { persistCfg(); }
      function recentAuthorLine(r) {
        const a = String(r && r.author || "").trim();
        const on = String(r && r.originName || "").trim();
        const isPath = !!a && (/[\\/]/.test(a) || /\.(txt|epub|mobi|azw3|fb2|cbz|pdf)$/i.test(a));
        const originIsPath = /[\\/]/.test(on) || /^storage[\\/]/i.test(on);
        const nonHttp = !/^https?:/i.test(String(r && r.bookUrl || ""));
        const local = isPath || originIsPath || (R.isLocalBook && R.isLocalBook(r)) || (nonHttp && !on);
        if (a && !isPath && a.length <= 24) return a;
        if (local) {
          const src = String(isPath ? a : (a || (r && (r.bookUrl || r.tocUrl || r.name)) || ""));
          const m = src.match(/\.([a-z0-9]{2,5})(?:$|[?#])/i) || String(r && r.bookUrl || "").match(/\.([a-z0-9]{2,5})(?:$|[?#])/i);
          return m ? "本地 · " + m[1].toUpperCase() : "本地书籍";
        }
        const o = on.split("##")[0].trim();
        if (o && !/[\\/]/.test(o) && o.length <= 24) return o;
        return "未知作者";
      }
      function closeAll() {
        closeStream();
      }

      Vue.onMounted(() => {
        if (st.searchConfig.bookSourceUrl && !(st.bookSources || []).some(s => s.bookSourceUrl === st.searchConfig.bookSourceUrl)) {
          // 保留原值，不强制清空
        }
      });
      offSessionReset = R.onSessionReset ? R.onSessionReset(() => { if (alive) resetSearch(); }) : null;
      Vue.onBeforeUnmount(() => {
        alive = false;
        closeStream();
        if (offSessionReset) { try { offSessionReset(); } catch (e) {} offSessionReset = null; }
      });

      return {
        st, q, R, cfg, enabledSources, sourceOptions, sourceGroups, searchScopeCount, recent, resultsView, exactMatches, exactFallback, backendExact,
        scopeText, canBroadenScope, emptyTitle, emptyHint,
        searchBook, stopSearch, continueSearch, pauseSearch, searchAllSources, searchFuzzy, addResult, openBook, saveBookToShelf,
        clearRecent, saveBookManual, searchBookManual, toggleSources, persistCfg, onTypeChange, onSourceChange, recentAuthorLine, closeAll
      };
    },
    template: `
      <section class="view search-view">
        <header class="view-head">
          <div class="head-line">
            <h1 class="view-title">搜索</h1>
          </div>
        </header>

        <div class="search-form card">
          <div class="search-input-row">
            <r-icon name="search" :size="18" class="search-glyph" />
            <input class="input search-input" v-model="q.key" placeholder="书名、作者或关键词" @keyup.enter="searchBook(1)" aria-label="搜索关键词">
            <button class="btn primary" @click="searchBook(1)" :disabled="q.loading">{{ q.loading ? '搜索中…' : '搜索' }}</button>
            <button v-if="q.loading" class="btn ghost" @click="pauseSearch">暂停</button>
          </div>
          <div class="search-opts">
            <div class="opt-line">
              <span class="opt-label">搜索方式</span>
              <div class="seg" role="group" aria-label="搜索方式">
                <button :class="{on: cfg.searchType === 'multi'}" :aria-pressed="cfg.searchType === 'multi'" @click="cfg.searchType = 'multi'; onTypeChange()">多源聚合</button>
                <button :class="{on: cfg.searchType === 'single'}" :aria-pressed="cfg.searchType === 'single'" @click="cfg.searchType = 'single'; onTypeChange()">指定书源</button>
              </div>
              <label class="chk"><input type="checkbox" v-model="cfg.exactMatch" @change="persistCfg"> 仅完全匹配书名</label>
            </div>
            <div class="opt-line">
              <span class="opt-label">书源分组</span>
              <select class="select" v-model="cfg.bookSourceGroup" aria-label="书源分组" @change="onSourceChange">
                <option value="">全部分组</option>
                <option v-for="g in sourceGroups" :key="g" :value="g">{{ g }}</option>
              </select>
              <span class="opt-label">并发数</span>
              <select class="select" v-model.number="cfg.concurrentCount" aria-label="并发数" @change="onSourceChange">
                <option v-for="n in R.CONCURRENT_LIST" :key="n" :value="n">{{ n }}</option>
              </select>
            </div>
            <div class="opt-line" v-if="cfg.searchType === 'single'">
              <span class="opt-label">指定书源</span>
              <select class="select grow" v-model="cfg.bookSourceUrl" aria-label="指定书源" @change="onSourceChange">
                <option value="">请选择书源</option>
                <option v-for="s in sourceOptions" :key="s.bookSourceUrl" :value="s.bookSourceUrl">{{ s.bookSourceName }}<template v-if="s.bookSourceGroup">［{{ s.bookSourceGroup }}］</template></option>
              </select>
              <button class="btn ghost small" @click="searchBookManual">精确搜书</button>
              <button class="btn ghost small" @click="saveBookManual">手动加书</button>
            </div>
          </div>
        </div>

        <div v-if="q.loading || q.paused || q.finished" class="search-status card">
          <div v-if="q.loading" class="status-line">
            <span class="dot live"></span>
            <template v-if="q.reconnecting">
              搜索连接中断，正在重连（{{ q.reconnectAttempt }}/3）… 已保留 {{ resultsView.length }} 本结果
            </template>
            <template v-else>
              搜索中… 已用 {{ q.elapsed }} 秒 · 已扫描 {{ q.scanned }}<template v-if="q.total"> / {{ q.total }}</template> 个书源 ·
              <template v-if="cfg.exactMatch">精准匹配 {{ exactMatches.length }} 本<template v-if="!backendExact && q.results.length"> · 近似 {{ q.results.length }} 本</template><template v-if="backendExact"> · {{ scopeText }}</template></template>
              <template v-else>找到 {{ resultsView.length }} 本</template>
              <span v-if="q.failedSources" class="muted small">（{{ q.failedSources }} 个源失败）</span>
            </template>
          </div>
          <div v-else-if="q.paused" class="status-line">
            <span class="dot"></span>
            已暂停 · 已搜 {{ q.elapsed }} 秒 · 已扫描 {{ q.scanned }}<template v-if="q.total"> / {{ q.total }}</template> 个书源 ·
            <template v-if="cfg.exactMatch">精准匹配 {{ exactMatches.length }} 本<template v-if="!backendExact && q.results.length"> · 近似 {{ q.results.length }} 本</template><template v-if="backendExact"> · {{ scopeText }}</template></template>
            <template v-else>已找到 {{ resultsView.length }} 本</template>
            <button class="btn small primary" @click="continueSearch">继续搜索</button>
            <button class="btn small ghost" @click="stopSearch()">结束</button>
          </div>
          <div v-else-if="q.finished" class="status-line">
            <template v-if="q.error">
              <span>搜索失败：{{ q.error }}</span>
              <button class="btn small primary" @click="searchBook(1)">重试</button>
              <button class="btn small ghost" @click="stopSearch(true)">清空结果</button>
            </template>
            <template v-else>
              搜索完成 · 用时 {{ q.elapsed }} 秒 ·
              <template v-if="cfg.exactMatch">
                <template v-if="exactMatches.length">精准匹配 {{ exactMatches.length }} 本</template>
                <template v-else-if="exactFallback">未发现完全匹配，已显示 {{ q.results.length }} 本候选结果</template>
                <template v-else>未找到书名完全一致的书籍</template>
              </template>
              <template v-else>找到 {{ resultsView.length }} 本</template>
              <button class="btn small ghost" @click="stopSearch(true)">清空结果</button>
            </template>
          </div>
        </div>

        <div v-if="exactFallback" class="search-note card">
          当前范围（{{ scopeText }}）内没有书名完全等于「{{ q.key }}」的结果，下面先显示 <b>{{ q.results.length }}</b> 本候选结果。
          <button v-if="canBroadenScope" class="btn small" @click="searchAllSources">改搜全部书源</button>
        </div>

        <div v-if="resultsView.length" class="search-results">
          <div class="list-box result-list">
            <div v-for="(b, idx) in resultsView" :key="b.bookUrl + '|' + idx" class="shelf-row result-row">
              <div class="row-cover" @click="openBook(b)" aria-hidden="true">
                <r-cover :book="b"></r-cover>
              </div>
              <div class="row-main" role="button" tabindex="0" :aria-label="'打开《' + (b.name || '') + '》'" @click="openBook(b)" @keydown.enter.prevent="openBook(b)" @keydown.space.prevent="openBook(b)">
                <div class="row-title ellipsis">
                  {{ b.name }}
                  <span v-if="b.sourceCount > 1" class="badge">{{ b.sourceCount }} 源</span>
                </div>
                <div class="row-author ellipsis">{{ b.author || '佚名' }} · {{ b.originName || b.origin || '未知来源' }}<template v-if="b.kind"> · {{ b.kind }}</template></div>
                <div class="row-latest ellipsis" v-if="b.latestChapterTitle">最新：{{ b.latestChapterTitle }}</div>
                <div class="row-tags" v-if="Number(b.wordCount) > 0"><span class="tag">{{ R.formatSize(b.wordCount) }}</span></div>
              </div>
              <div class="row-side result-actions">
                <button class="btn small primary" v-if="!R.findInShelf(b.bookUrl)" @click="addResult(b)">加入书架</button>
                <button class="btn small" v-else @click="openBook(b)">开始阅读</button>
                <button class="btn small ghost" @click="toggleSources(b)">来源 ({{ b.sourceCount || 1 }})</button>
                <button class="btn small ghost" @click="R.openBookInfo(b)">详情</button>
              </div>
            </div>
          </div>
        </div>
        <r-empty v-else-if="!q.loading && !q.error && q.key && !resultsView.length && (q.finished || q.paused)" :title="emptyTitle" :hint="emptyHint">
          <button v-if="canBroadenScope" class="btn small" @click="searchAllSources">搜索全部书源</button>
          <button v-if="cfg.exactMatch" class="btn small" @click="searchFuzzy">改搜近似书名</button>
        </r-empty>

        <div class="recent-block">
          <div class="sec-title">最近阅读</div>
          <div v-if="!recent.length" class="recent-empty">
            <span class="recent-empty-mark" aria-hidden="true">阅</span>
            <div>
              <b>还没有最近阅读记录</b>
              <span>打开一本书开始阅读后，这里会显示上次读到的位置。</span>
            </div>
          </div>
          <div v-else class="recent-grid">
            <div v-for="(r, i) in recent" :key="r.bookUrl || i" class="list-row recent-row" role="button" tabindex="0" :aria-label="'继续阅读《' + (r.name || '') + '》'" @click="R.openReader(r)" @keydown.enter.prevent="R.openReader(r)" @keydown.space.prevent="R.openReader(r)">
              <div class="recent-cover"><r-cover :book="r" /></div>
              <div class="grow recent-copy">
                <div class="recent-name ellipsis">{{ r.name }}</div>
                <div class="recent-author muted ellipsis">{{ recentAuthorLine(r) }}</div>
                <div class="recent-ch ellipsis">{{ r.durChapterTitle || r.latestChapterTitle || '还未开始阅读' }}</div>
              </div>
            </div>
          </div>
          <div v-if="recent.length" class="recent-actions">
            <button class="btn small ghost" @click="clearRecent">清除最近阅读</button>
          </div>
        </div>
      </section>
    `
  };
})();
