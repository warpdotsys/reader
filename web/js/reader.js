/* 阅读器 */
(function () {
  "use strict";
  const R = window.R, C = R.components;
  const ME = window.RMediaEngine || R.MediaEngine;
  const { reactive, computed, ref, watch, onMounted, onBeforeUnmount, nextTick } = Vue;

  R.pendingReader = null;
  const CATALOG_PAGE_SIZE = 120;
  const SHELF_SWITCH_PAGE_SIZE = 100;

  const rd = R.reader = reactive({
    active: false, loading: false, loadingCatalog: false,
    book: null, catalog: [], index: 0,
    scrollRead: false, scroll2: false, scrollStartIndex: 0, scrollNextSize: 1,
    chapterWindow: [], scrollLoadingNext: false, scrollNextError: "", scrollNextFailedIndex: -1,
    rawOriginal: "", content: "", contentHtml: "", error: "",
    showChrome: true, showMenu: false, showCatalog: false, showShelfSwitch: false, showTocRules: false, tocRules: [],
    catKeyword: "", catDesc: false, catLimit: CATALOG_PAGE_SIZE,
    payLoading: false, showPayDialog: false, payUrl: "",
    shelfSwitchKeyword: "", shelfSwitchLimit: SHELF_SWITCH_PAGE_SIZE,
    showBookSearch: false, searchKeyword: "", searchLoading: false, searchResults: [],
    searchLastIndex: -1, searchLastQueryIndex: -1, searchEnd: false, searchLoaded: false,
    searchScrollTop: 0, searchBookUrl: "", searchAppliedKeyword: "",
    showChangeSource: false, sourcesLoading: false, switchingSource: false, sources: [],
    sourcesScanning: false, sourcesStatus: "", sourcesScanned: 0, sourcesTotal: 0,
    sourcesNextIndex: -1, sourcesExhausted: false, sourceAutoPages: 0,
    showBookmarkDialog: false, editing: false, editText: "",
    slide: false, page: 1, totalPages: 1, pageHeight: 0, renderVersion: 0,
    chapterPos: 0, pendingPos: null,
    speak: { open: false, playing: false, idx: 0, minutes: 0, paused: false },
    autoReading: false, showCacheMenu: false,
    cacheTask: { running: false, done: 0, total: 0, cancel: false, label: "" },
    showClickZone: false,
    selection: { show: false, x: 0, y: 0, text: "" },
    epubShadowLoading: false, epubShadowError: "",
    media: {
      currentTime: 0, duration: 0, playing: false, volume: 100,
      loading: false, error: "", videoReady: false, autoplayNext: false,
      scrubbing: false, scrubValue: 0, coverFailed: false,
      playMode: 0, playSpeed: 1, openCredits: 0, closeCredits: 0,
      showCredits: false, endHandled: false,
      lyricLines: [], lyricTimed: false,
      danmakuItems: [], danmakuActive: [], showDanmaku: true,
      audioQueue: [], videoVolumes: [], videoEpisodes: [],
      videoVolumeIndex: 0, videoEpisodeIndex: 0, showVideoEpisodes: false,
      videoQuality: [], videoQualityIndex: 0
    },
    bookmarks: [], loaded: false
  });

  const cp = () => R.store.config;
  const scroller = () => document.getElementById("reader-page");
  const isAudioBook = (b) => !!b && Number(b.type) === 1;
  const isVideoBook = (b) => !!b && Number(b.type) === 4;
  const isMediaBook = (b) => isAudioBook(b) || isVideoBook(b);
  const isAudioMode = computed(() => isAudioBook(rd.book));
  const isVideoMode = computed(() => isVideoBook(rd.book));
  const isMediaMode = computed(() => isAudioBook(rd.book) || isVideoBook(rd.book));
  let ignoredScrollTop = null;
  let changeSourceES = null;
  let changeSourceAbort = null;
  let sourceRequestSeq = 0;
  let sourceReconnectTimer = null;
  let sourceReconnectAttempts = 0;

  function formatMediaTime(value) {
    const n = Number(value);
    if (!isFinite(n) || n <= 0) return "00:00";
    const total = Math.floor(n);
    const h = Math.floor(total / 3600);
    const m = Math.floor((total % 3600) / 60);
    const s = total % 60;
    if (h > 0) return R.pad(h) + ":" + R.pad(m) + ":" + R.pad(s);
    return R.pad(m) + ":" + R.pad(s);
  }

  /* ---------- 文本处理 ---------- */
  /*
   * 网页正文有两条不同形态：
   * 1. 原始/EPUB HTML：整章是标签结构，直接净化后渲染；
   * 2. HtmlFormatter.formatKeepImg 输出：每段是纯文本，可能夹着后端重写好的
   *    `<img>`，并以换行 + U+3000 缩进分隔。
   *
   * 第二种不能因为任意位置出现 `<img>` 就整章按 HTML 返回，否则浏览器会折叠
   * 段间换行、脚本生成的缩进又与文本里的 U+3000 叠加。这里统一拆成
   * `.rd-p`，仅白名单保留安全图片标签，缩进只由 CSS text-indent: 2em 负责。
   */
  function looksLikeHtmlContent(text) {
    return /^\s*</.test(String(text == null ? "" : text));
  }

  function contentAttrValue(tag, name) {
    const re = new RegExp("\\b" + name + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+))", "i");
    const m = re.exec(String(tag || ""));
    const raw = m ? (m[1] != null ? m[1] : (m[2] != null ? m[2] : (m[3] || ""))) : "";
    return String(raw)
      .replace(/&quot;/gi, '"')
      .replace(/&#0*39;|&apos;/gi, "'")
      .replace(/&lt;/gi, "<")
      .replace(/&gt;/gi, ">")
      .replace(/&amp;/gi, "&");
  }

  function safeContentImageUrl(raw) {
    let url = String(raw || "").trim();
    if (!url) return "";
    if (url.indexOf("__API_ROOT__") === 0) url = R.apiRoot() + url.slice("__API_ROOT__".length);
    if (/^https?:\/\//i.test(url) || /^\/(?!\/)/.test(url) || /^\.\.?\//.test(url)) return url;
    if (/^data:image\/(?:png|jpe?g|gif|webp|avif);base64,/i.test(url)) return url;
    return "";
  }

  function sanitizeInlineImageTag(tag) {
    const src = safeContentImageUrl(contentAttrValue(tag, "src"));
    if (!src) return "";
    const alt = contentAttrValue(tag, "alt");
    const title = contentAttrValue(tag, "title");
    let out = '<img src="' + R.esc(src) + '"';
    if (alt) out += ' alt="' + R.esc(alt) + '"';
    if (title) out += ' title="' + R.esc(title) + '"';
    return out + ">";
  }

  function renderStructuredContentHtml(text, highlight) {
    const lines = String(text || "").replace(/\r/g, "").split("\n");
    const out = [];
    let pi = 0;
    for (const line of lines) {
      const display = line.replace(/^[\s\u3000]+/, "").replace(/[\s\u3000]+$/, "");
      if (!display) continue;
      const parts = display.split(/(<img\b[^>]*>)/gi);
      let body = "";
      let hasImage = false;
      let hasText = false;
      for (const part of parts) {
        if (/^<img\b/i.test(part)) {
          const safe = sanitizeInlineImageTag(part);
          if (safe) {
            body += safe;
            hasImage = true;
          }
        } else if (part) {
          body += R.esc(part);
          if (part.trim()) hasText = true;
        }
      }
      if (!body) continue;
      const cls = "rd-p" + (hasImage && !hasText ? " rd-p-image" : "") + (highlight === pi ? " speaking" : "");
      out.push('<p class="' + cls + '" data-pi="' + pi + '">' + body + "</p>");
      pi++;
    }
    if (!out.length) return '<p class="rd-p muted">（本章没有内容）</p>';
    return out.join("");
  }

  function isUnsafeHtmlUrl(value) {
    const cleaned = String(value || "").replace(/[\u0000-\u0020]+/g, "").toLowerCase();
    return cleaned.indexOf("javascript:") === 0 ||
      cleaned.indexOf("vbscript:") === 0 ||
      cleaned.indexOf("data:text/html") === 0 ||
      cleaned.indexOf("data:application/xhtml+xml") === 0;
  }

  function paragraphs() {
    const text = rd.content || "";
    if (looksLikeHtmlContent(text)) {
      try {
        const doc = new DOMParser().parseFromString(text, "text/html");
        doc.querySelectorAll("script,style,noscript").forEach(el => el.remove());
        doc.querySelectorAll("br").forEach(el => el.replaceWith(doc.createTextNode("\n")));
        doc.querySelectorAll("p,div,li,h1,h2,h3,h4,h5,h6,blockquote,tr").forEach(el => {
          el.appendChild(doc.createTextNode("\n"));
        });
        return String(doc.body ? (doc.body.textContent || "") : "")
          .split(/\r?\n/).map(s => s.trim()).filter(Boolean);
      } catch (e) { return []; }
    }
    return text.replace(/\r/g, "").split("\n")
      .map(s => s.replace(/^[\s\u3000]+|[\s\u3000]+$/g, "").replace(/<img\b[^>]*>/gi, "").trim())
      .filter(Boolean);
  }

  function sanitizeHtml(html) {
    try {
      const doc = new DOMParser().parseFromString(html, "text/html");
      doc.querySelectorAll("script,style,iframe,object,embed,form,link,meta,base,noscript,foreignobject").forEach(el => el.remove());
      doc.querySelectorAll("*").forEach(el => {
        Array.from(el.attributes || []).forEach(a => {
          const n = a.name.toLowerCase();
          if (n.indexOf("on") === 0 || n === "srcdoc") el.removeAttribute(a.name);
          else if ((n === "href" || n === "xlink:href" || n === "src" || n === "action" || n === "formaction") && isUnsafeHtmlUrl(a.value)) {
            el.removeAttribute(a.name);
          }
        });
      });
      return doc.body ? doc.body.innerHTML : html;
    } catch (e) { return html; }
  }

  function renderHtml(text, highlight) {
    const kind = String(rd.book && (rd.book.kind || "")).toLowerCase();
    const raw = String(text || "").replace(/__API_ROOT__/g, R.apiRoot());
    const isHtml = /epub|html|mobi|azw3/.test(kind) || looksLikeHtmlContent(raw);
    if (isHtml) return sanitizeHtml(raw);
    return renderStructuredContentHtml(raw, highlight);
  }

  function reRender() {
    if (rd.scrollRead) {
      const active = rd.index;
      rd.chapterWindow.forEach(function (item) {
        const hi = rd.speak.open && item.index === active ? rd.speak.idx : -1;
        item.html = renderHtml(item.content, hi);
      });
      const cur = windowItemAt(active);
      rd.contentHtml = cur ? cur.html : renderHtml(rd.content, rd.speak.open ? rd.speak.idx : -1);
      return;
    }
    rd.contentHtml = renderHtml(rd.content, rd.speak.open ? rd.speak.idx : -1);
  }

  function formatChinese(text) {
    try {
      const cf = cp().chineseFont;
      if (!R.chinese || !text) return text;
      if (cf === "简体" && R.chinese.simplized) return R.chinese.simplized(text);
      if (cf === "繁體" && R.chinese.traditionalized) return R.chinese.traditionalized(text);
    } catch (e) {}
    return text;
  }

  function jsRegex(pattern) {
    let flags = "g";
    let body = String(pattern || "");
    const m = /^\(\?([imsxu]+)\)/.exec(body);
    if (m) {
      body = body.slice(m[0].length);
      if (m[1].indexOf("i") >= 0) flags += "i";
      if (m[1].indexOf("m") >= 0) flags += "m";
      if (m[1].indexOf("s") >= 0) flags += "s";
    }
    return new RegExp(body, flags);
  }

  function buildReplacement(rule) {
    const rep = String(rule.replacement || "");
    if (/^\s*@js:/.test(rep)) {
      const body = rep.replace(/^\s*@js:/, "");
      return function (match) {
        try {
          const result = { match: match };
          const val = new Function("match", "result", body)(match, result);
          if (val === undefined || val === null) return match;
          return String(val);
        } catch (e) {
          return match;
        }
      };
    }
    return function (match) { return rep.replace(/\$(\d+)/g, function (_, n) { return match[Number(n)] || ""; }); };
  }

  function filterContent(text) {
    let out = String(text || "");
    const kind = String(rd.book && (rd.book.kind || "")).toLowerCase();
    if (/audio|video|pdf/.test(kind) || isEpubBook(rd.book) || isPdfBook(rd.book) || isMediaBook(rd.book)) return out;
    const rules = R.store.filterRules || [];
    for (const rule of rules) {
      try {
        if (rule.isEnabled === false) continue;
        const scope = String(rule.scope || "*").split(";");
        if (scope[0] && scope[0] !== "*" && scope[0] !== rd.book.name) continue;
        if (scope.length > 1 && scope[1] && scope[1] !== rd.book.bookUrl) continue;
        const replFn = buildReplacement(rule);
        if (rule.isRegex) {
          out = out.replace(jsRegex(rule.pattern), replFn);
        } else if (rule.pattern) {
          out = out.split(rule.pattern).join(replFn(rule.pattern));
        }
      } catch (e) { /* 单条规则出错不影响其它规则 */ }
    }
    out = out.replace(/\\n+/g, "\n");
    return formatChinese(out);
  }

  /* ---------- 主题样式 ---------- */
  const palettes = computed(() => {
    const c = cp();
    let body, content, popup;
    if (c.theme === "custom") {
      body = { backgroundColor: c.bodyColor };
      content = { backgroundColor: c.contentColor };
      if (c.contentBGImg) {
        content.backgroundImage = "url(" + c.contentBGImg + ")";
        content.backgroundSize = "cover";
        content.backgroundPosition = "center";
        content.backgroundRepeat = "no-repeat";
      }
      popup = { backgroundColor: c.popupColor };
    } else {
      const t = R.THEME_DEFS[Number(c.theme)] || R.THEME_DEFS[0];
      body = Object.assign({}, t.body);
      content = Object.assign({}, t.content);
      popup = Object.assign({}, t.popup);
    }
    return { body, content, popup };
  });

  const fontFamily = computed(() => {
    const c = cp();
    const base = (R.FONTS[c.font] || R.FONTS[0]).family;
    const map = c.customFontsMap || {};
    if (c.customFontName && map[c.customFontName]) return '"' + c.customFontName + '", ' + base;
    return base;
  });

  const rootStyle = computed(() => Object.assign({}, palettes.value.body, { color: cp().fontColor }));
  const popupStyle = computed(() => palettes.value.popup);
  const contentStyle = computed(() => Object.assign({}, palettes.value.content, { color: cp().fontColor }));
  const innerStyle = computed(() => {
    const c = cp();
    if (isMediaBook(rd.book)) {
      return {
        maxWidth: "min(920px, 100%)",
        paddingTop: "0px",
        paddingBottom: "0px",
        paddingLeft: "clamp(14px, 3vw, 28px)",
        paddingRight: "clamp(14px, 3vw, 28px)"
      };
    }
    const slide = rd.slide;
    const s = {
      maxWidth: "min(" + ((Number(c.readWidth) || 800) + 72) + "px, 100%)",
      fontFamily: fontFamily.value,
      fontSize: (Number(c.fontSize) || 18) + "px",
      lineHeight: String(Number(c.lineHeight) || 1.8),
      fontWeight: String(c.fontWeight || 400),
      paddingTop: (Number(c.topPadding) || 0) + "px",
      paddingBottom: (Number(c.bottomPadding) || 0) + "px",
      paddingLeft: "calc(clamp(18px, 4vw, 36px) + " + (Number(c.horizontalPadding) || 0) + "px)",
      paddingRight: "calc(clamp(18px, 4vw, 36px) + " + (Number(c.horizontalPadding) || 0) + "px)",
      "--rd-para": (Number(c.paragraphSpace) || 0) * (Number(c.fontSize) || 18) + "px"
    };
    if (slide) {
      s.transform = "translateY(-" + ((rd.page - 1) * (rd.pageHeight || 0)) + "px)";
      s.transition = "transform " + (Number(c.animateMSTime) || 0) + "ms ease";
    }
    return s;
  });

  const isEpubBook = (b) => {
    if (!b) return false;
    return /\.epub($|\?)/i.test(String(b.bookUrl || "")) || /^epub$/i.test(String(b.kind || "").trim());
  };
  const isCbzBook = (b) => {
    if (!b) return false;
    return /\.cbz($|\?)/i.test(String(b.bookUrl || "")) || /^cbz$/i.test(String(b.kind || "").trim());
  };
  function isPdfBook(b) {
    if (!b) return false;
    return /\.pdf($|\?)/i.test(String(b.bookUrl || "")) || /^pdf$/i.test(String(b.kind || "").trim());
  }
  /* ---------- 目录与正文 ---------- */
  const chapterTitle = computed(() => {
    const ch = rd.catalog[rd.index];
    return (ch && ch.title) || (rd.book && (rd.book.durChapterTitle || rd.book.latestChapterTitle)) || "";
  });
  function chapterTitleText(title, isVip) {
    const raw = String(title == null ? "" : title);
    return isVip ? raw.replace(/^\s*🔒\s*/, "") : raw;
  }
  const currentChapterMeta = computed(() => (rd.catalog && rd.catalog[rd.index]) || {});
  const currentChapterIsVip = computed(() => !!currentChapterMeta.value.isVip);
  const currentChapterIsPay = computed(() => !!currentChapterMeta.value.isPay);
  const canPayCurrentChapter = computed(() => currentChapterIsVip.value && !currentChapterIsPay.value);
  const displayChapterTitle = computed(() => {
    const title = chapterTitleText(chapterTitle.value, currentChapterIsVip.value);
    return title || "章节";
  });
  const mediaCoverSrc = computed(() => {
    const b = rd.book || {};
    const u = String(b.customCoverUrl || b.coverUrl || "").trim();
    return u ? R.coverImageUrl(u, false, b) : "";
  });
  const bookInitial = computed(() => {
    const s = String((rd.book && rd.book.name) || "").trim();
    return s ? s.charAt(0).toUpperCase() : "书";
  });
  const mediaDisplayTime = computed(() => rd.media.scrubbing ? rd.media.scrubValue : rd.media.currentTime);
  const mediaLoadingText = computed(() => isAudioBook(rd.book) ? "正在加载音频…" : isVideoBook(rd.book) ? "正在加载视频…" : "正在加载正文…");
  const mediaPlayModeInfo = computed(() => ME.playModeInfo(rd.media.playMode));
  const mediaPlayModeIcon = computed(() => ({
    0: "modeListEnd",
    1: "repeatOne",
    2: "shuffle",
    3: "repeat"
  }[rd.media.playMode] || "modeListEnd"));
  const mediaLyricActiveIndex = computed(() => ME.activeLyricIndex(
    rd.media.lyricLines,
    Number(mediaDisplayTime.value) || 0
  ));
  const mediaLyricWindow = computed(() => {
    const lines = rd.media.lyricLines || [];
    if (!lines.length) return { prev: "", current: "", next: "" };
    if (!rd.media.lyricTimed) {
      return {
        prev: "",
        current: lines[0].text || "",
        next: lines.length > 1 ? (lines[1].text || "") : ""
      };
    }
    const active = Number(mediaLyricActiveIndex.value);
    if (active < 0) {
      return { prev: "", current: "♪ 前奏", next: lines[0].text || "" };
    }
    return {
      prev: active > 0 ? (lines[active - 1].text || "") : "",
      current: lines[active].text || "",
      next: active + 1 < lines.length ? (lines[active + 1].text || "") : ""
    };
  });
  const mediaCreditsSummary = computed(() => {
    const open = Number(rd.media.openCredits) || 0;
    const close = Number(rd.media.closeCredits) || 0;
    if (!open && !close) return "跳过片头片尾";
    const parts = [];
    if (open) parts.push("片头 " + open + "s");
    if (close) parts.push("片尾 " + close + "s");
    return parts.join(" · ");
  });
  const mediaVideoPositionLabel = computed(() => {
    const count = (rd.media.videoEpisodes || []).length;
    return count ? ((Number(rd.media.videoEpisodeIndex) || 0) + 1) + " / " + count : "";
  });
  const showChapterHead = computed(() => {
    const b = rd.book || {};
    if (isMediaBook(b) || isEpubBook(b) || isCbzBook(b) || isPdfBook(b)) return false;
    const flag = String(b.kind || b.type || "").trim().toLowerCase();
    return !/epub|html|mobi|azw3|pdf|audio|video|image|cbz|comic/.test(flag);
  });
  /* 本地 EPUB：后端 /getBookContent 返回章节 HTML 的 /book-assets/... 路径，支持 iframe 与原版“解析”模式。 */
  const epubSrc = computed(() => {
    const b = rd.book;
    if (!b || !isEpubBook(b)) return "";
    const raw = String(rd.rawOriginal || "").trim();
    const clean = raw.replace(/^__API_ROOT__/i, "");
    return clean.indexOf("/book-assets/") === 0 ? clean : "";
  });
  const epubUrl = computed(() => {
    if (!epubSrc.value) return "";
    const sep = epubSrc.value.indexOf("?") >= 0 ? "&" : "?";
    /* 当前 iframe 不允许脚本，请求剥离旧版注入脚本；旧客户端不传此参数仍保留原协议。 */
    return R.apiRoot() + epubSrc.value + sep + "__reader_sandbox=1";
  });
  const EPUB_SHADOW_MODES = { "解析": true, shadow: true };
  const epubShadowMode = computed(() => isEpubBook(rd.book) && !!EPUB_SHADOW_MODES[String(cp().epubMode || "iframe")]);
  const epubShadowHost = ref(null);
  let epubShadowSeq = 0;
  let epubShadowAbort = null;
  let epubShadowRoot = null;
  let epubShadowClickRoot = null;
  let epubShadowResizeObserver = null;
  let epubShadowRenderedKey = "";
  let pendingEpubHash = "";
  let epubShadowTargetPos = null;
  const epubCssCache = new Map();
  /* EPUB iframe 夜间适配：只在浏览器内存里的 iframe 文档注入样式，不改磁盘上的章节文件 */
  const EPUB_NIGHT_CSS = "html,body{background:#171717 !important;color:#c8c9cd !important;}" +
    "body *:not(img):not(svg):not(image):not(video){color:inherit !important;background-color:transparent !important;border-color:#3a3c42 !important;}" +
    "body a{color:#9db7da !important;text-decoration-color:#6f7f96 !important;}";
  function applyEpubNight(f) {
    try {
      const d = f && f.contentDocument;
      if (!d || !d.documentElement) return;
      const old = d.getElementById("reader-epub-night");
      if (cp().themeType !== "night") { if (old) old.remove(); return; }
      if (old) return;
      const st = d.createElement("style");
      st.id = "reader-epub-night";
      st.textContent = EPUB_NIGHT_CSS;
      (d.head || d.documentElement).appendChild(st);
    } catch (e) {}
  }
  function onEpubFrameLoad(ev) {
    const f = ev && ev.target;
    if (!f) return;
    bindEpubKeyboard(f);
    const fit = () => {
      try {
        const d = f.contentDocument;
        if (!d) return;
        applyEpubNight(f);
        const h = Math.max(d.documentElement ? d.documentElement.scrollHeight : 0, d.body ? d.body.scrollHeight : 0);
        if (h > 0) f.style.height = Math.max(h, 120) + "px";
      } catch (e) {}
    };
    fit();
    setTimeout(fit, 60);
    nextTick(computePages);
  }
  function bindEpubKeyboard(frame) {
    let doc;
    try { doc = frame && frame.contentDocument; } catch (e) { return; }
    if (!doc || doc.__readerQuickKeyBound) return;
    doc.__readerQuickKeyBound = true;
    doc.addEventListener("keydown", function (ev) {
      const key = quickKeyName(ev);
      const translateArrow = !rd.slide && (key === "ArrowDown" || key === "ArrowUp") && !ev.defaultPrevented;
      handleReaderKeydown(ev, true);
      if (!translateArrow || ev.defaultPrevented || !rd.active || rd.editing || isMediaBook(rd.book)) return;
      const pg = scroller();
      if (!pg) return;
      ev.preventDefault();
      pg.scrollBy({
        top: (key === "ArrowDown" ? 1 : -1) * Math.max(40, Math.round(pg.clientHeight * 0.12)),
        behavior: "smooth"
      });
      scheduleSaveProgress();
    }, true);
  }
  /* ---------- EPUB“解析”模式（Shadow DOM，对齐原版 ShadowIframe） ---------- */
  function epubResolveResource(raw, baseUrl) {
    const s = String(raw || "").trim();
    if (!s) return "";
    if (s.charAt(0) === "#") return s;
    if (/^data:image\//i.test(s) || /^blob:/i.test(s)) return s;
    if (/^data:/i.test(s)) return "";
    try {
      const u = new URL(s, baseUrl);
      if (u.protocol === "http:" || u.protocol === "https:") return u.href;
    } catch (e) {}
    return "";
  }
  function epubResolveSameOrigin(raw, baseUrl) {
    const s = epubResolveResource(raw, baseUrl);
    if (!/^https?:/i.test(s)) return "";
    try {
      return new URL(s).origin === new URL(baseUrl).origin ? s : "";
    } catch (e) { return ""; }
  }
  function epubResolveLink(raw, baseUrl) {
    const s = String(raw || "").trim();
    if (!s) return "";
    if (s.charAt(0) === "#") return s;
    if (/^(mailto:|tel:)/i.test(s)) return s;
    if (/^(javascript:|vbscript:|data:)/i.test(s)) return "";
    try {
      const u = new URL(s, baseUrl);
      if (u.protocol === "http:" || u.protocol === "https:") return u.href;
    } catch (e) {}
    return "";
  }
  function epubRewriteCss(css, baseUrl) {
    let out = String(css || "")
      .replace(/expression\s*\(/gi, "(")
      .replace(/javascript\s*:/gi, "")
      .replace(/-moz-binding\s*:[^;]+;?/gi, "");
    return out.replace(/url\(\s*(['"]?)(.*?)\1\s*\)/gi, function (all, quote, raw) {
      const s = String(raw || "").trim();
      if (!s || s.charAt(0) === "#" || /^data:/i.test(s) || /^blob:/i.test(s)) return all;
      const u = epubResolveResource(s, baseUrl);
      return u ? 'url("' + u.replace(/"/g, "%22") + '")' : 'url("")';
    });
  }
  async function epubLoadStylesheet(url, seen, depth, signal) {
    if (depth > 4 || seen.has(url)) return "";
    seen.add(url);
    let raw = epubCssCache.get(url);
    if (raw === undefined) {
      const resp = await fetch(url, { credentials: "same-origin", signal: signal || undefined });
      if (!resp.ok) throw new Error("样式表 HTTP " + resp.status);
      raw = await resp.text();
      epubCssCache.set(url, raw);
    }
    return await epubExpandCssImports(raw, url, seen, depth, signal);
  }
  async function epubExpandCssImports(css, cssUrl, seen, depth, signal) {
    const re = /@import\s+(?:url\(\s*(['"]?)([^'")\s]+)\1\s*\)|(['"])([^'"]+)\3)\s*([^;]*);/gi;
    const imports = [];
    let m;
    while ((m = re.exec(css))) {
      imports.push({
        index: m.index,
        end: m.index + m[0].length,
        target: m[2] || m[4] || "",
        media: String(m[5] || "").trim()
      });
    }
    let out = "", last = 0;
    for (const item of imports) {
      out += css.slice(last, item.index);
      const abs = epubResolveSameOrigin(item.target, cssUrl);
      if (abs && depth < 4) {
        try {
          const nested = await epubLoadStylesheet(abs, seen, depth + 1, signal);
          if (nested) {
            if (/^(layer|supports)\b/i.test(item.media)) out += nested;
            else if (item.media) out += "@media " + item.media.replace(/[{};]/g, "") + "{" + nested + "}";
            else out += nested;
          }
        } catch (e) {
          if (signal && signal.aborted) throw e;
        }
      }
      last = item.end;
    }
    out += css.slice(last);
    out = out.replace(/@import\s+[^;]*;/gi, "");
    return epubRewriteCss(out, cssUrl);
  }
  async function epubPrepareChapter(html, chapterUrl, signal) {
    const doc = new DOMParser().parseFromString(String(html || ""), "text/html");
    const seen = new Set();
    const cssParts = [];
    const links = Array.from(doc.querySelectorAll("link"));
    for (const link of links) {
      const rel = String(link.getAttribute("rel") || "").toLowerCase();
      if (/\bstylesheet\b/.test(rel)) {
        const abs = epubResolveSameOrigin(link.getAttribute("href"), chapterUrl);
        if (abs) {
          try {
            const css = await epubLoadStylesheet(abs, seen, 0, signal);
            if (css) cssParts.push(css);
          } catch (e) {
            if (signal && signal.aborted) throw e;
          }
        }
      }
      link.remove();
    }
    const styleEls = Array.from(doc.querySelectorAll("style"));
    for (const st of styleEls) {
      try {
        const css = await epubExpandCssImports(st.textContent || "", chapterUrl, seen, 0, signal);
        if (css && css.trim()) cssParts.push(css);
      } catch (e) {
        if (signal && signal.aborted) throw e;
      }
      st.remove();
    }
    doc.querySelectorAll("script,iframe,frame,object,embed,applet,form,input,textarea,select,option,button,meta,base,noscript,link").forEach(function (el) { el.remove(); });
    Array.from(doc.querySelectorAll("*")).forEach(function (el) {
      const tag = el.tagName.toLowerCase();
      Array.from(el.attributes).forEach(function (attr) {
        const name = attr.name;
        const low = name.toLowerCase();
        const val = attr.value;
        if (low.indexOf("on") === 0 || low === "srcdoc" || low === "srcset" || low === "ping" || low === "action" || low === "formaction" || low === "integrity") {
          el.removeAttribute(name);
          return;
        }
        if (low === "style") {
          const safe = epubRewriteCss(val, chapterUrl);
          if (safe.trim()) el.setAttribute(name, safe); else el.removeAttribute(name);
          return;
        }
        if (low === "href" || low === "xlink:href") {
          const resolved = tag === "a" ? epubResolveLink(val, chapterUrl) : epubResolveResource(val, chapterUrl);
          if (resolved) el.setAttribute(name, resolved); else el.removeAttribute(name);
          return;
        }
        if (low === "src" || low === "poster" || low === "background") {
          const resolved = epubResolveResource(val, chapterUrl);
          if (resolved) el.setAttribute(name, resolved); else el.removeAttribute(name);
        }
      });
    });
    doc.querySelectorAll("img").forEach(function (img) {
      if (!String(img.getAttribute("alt") || "").trim()) {
        img.setAttribute("alt", ((rd.book && rd.book.name) || "EPUB") + " 插图");
      }
    });
    const htmlAttrs = {};
    ["class", "dir", "lang"].forEach(function (k) {
      if (doc.documentElement && doc.documentElement.hasAttribute(k)) htmlAttrs[k] = doc.documentElement.getAttribute(k);
    });
    const bodyAttrs = {};
    if (doc.body) {
      Array.from(doc.body.attributes).forEach(function (attr) {
        const low = attr.name.toLowerCase();
        if (low.indexOf("on") === 0 || low === "srcdoc") return;
        bodyAttrs[attr.name] = attr.value;
      });
    }
    return { html: doc.body ? doc.body.innerHTML : "", css: cssParts.join("\n"), htmlAttrs: htmlAttrs, bodyAttrs: bodyAttrs };
  }
  function epubShadowUserCss() {
    const c = cp();
    const night = c.themeType === "night";
    const ff = String(fontFamily.value || "inherit").replace(/[<>]/g, "");
    const fs = Number(c.fontSize) || 18;
    const lh = Number(c.lineHeight) || 1.8;
    const fw = Number(c.fontWeight) || 400;
    const para = Math.max(0, Number(c.paragraphSpace) || 0);
    const color = String(c.fontColor || (night ? "#c8c9cd" : "#262626")).replace(/[<>]/g, "");
    const nightCss = night
      ? "html,body{color:" + color + " !important;} " +
        "body *:not(img):not(svg):not(image):not(video){color:inherit !important;background-color:transparent !important;border-color:#3a3c42 !important;} " +
        "body a{color:#9db7da !important;text-decoration-color:#6f7f96 !important;}"
      : "";
    return [
      ":host{display:block;width:100%;min-width:0;}",
      "html{height:auto !important;min-height:0 !important;margin:0 !important;padding:0 !important;background:transparent !important;max-width:100% !important;}",
      "html,body{margin:0 !important;padding:0 !important;background-color:transparent !important;}",
      "*{box-sizing:border-box;}",
      "body{max-width:100% !important;overflow:visible !important;overflow-wrap:anywhere;word-break:break-word;font-family:" + ff + " !important;font-size:" + fs + "px !important;font-weight:" + fw + " !important;line-height:" + lh + " !important;color:" + color + " !important;}",
      "body p{font-family:" + ff + " !important;font-weight:" + fw + " !important;line-height:" + lh + " !important;margin-top:" + para + "em !important;margin-bottom:" + para + "em !important;color:" + color + " !important;}",
      "body h1,body h2,body h3,body h4{font-family:" + ff + " !important;font-weight:" + fw + " !important;color:" + color + " !important;}",
      "img,svg,video,canvas{max-width:100% !important;height:auto !important;}",
      "img{display:block;break-inside:avoid;}",
      "table{max-width:100% !important;height:auto !important;}",
      "a{overflow-wrap:anywhere;word-break:break-word;}",
      nightCss
    ].join("\n");
  }
  function applyEpubShadowStyle() {
    if (!epubShadowRoot) return;
    const st = epubShadowRoot.querySelector("#reader-epub-shadow-style");
    if (st) st.textContent = epubShadowUserCss();
  }
  function cancelEpubShadowLoad(clearError) {
    epubShadowSeq++;
    if (epubShadowAbort) { try { epubShadowAbort.abort(); } catch (e) {} epubShadowAbort = null; }
    epubShadowRenderedKey = "";
    if (clearError) { rd.epubShadowLoading = false; rd.epubShadowError = ""; }
  }
  function clearEpubShadowView(clearError, keepPendingHash) {
    cancelEpubShadowLoad(clearError);
    if (epubShadowResizeObserver) {
      try { epubShadowResizeObserver.disconnect(); } catch (e) {}
      epubShadowResizeObserver = null;
    }
    if (epubShadowClickRoot) {
      try { epubShadowClickRoot.removeEventListener("click", onEpubShadowClick); } catch (e) {}
      epubShadowClickRoot = null;
    }
    const host = epubShadowHost.value;
    if (host && host.shadowRoot) {
      try { host.shadowRoot.replaceChildren(); } catch (e) {}
    }
    epubShadowRoot = null;
    epubShadowTargetPos = null;
    if (!keepPendingHash) pendingEpubHash = null;
  }
  function resetEpubShadowView(clearError) {
    clearEpubShadowView(clearError);
  }
  function scrollShadowHash(hash) {
    if (!epubShadowRoot || !hash) return;
    let want = String(hash).replace(/^#/, "");
    if (!want) return;
    try { want = decodeURIComponent(want); } catch (e) {}
    let target = null;
    const nodes = epubShadowRoot.querySelectorAll("[id],[name]");
    for (const node of nodes) {
      const id = node.getAttribute("id") || "";
      const name = node.getAttribute("name") || "";
      if (id === want || name === want) { target = node; break; }
    }
    if (!target) return;
    const pg = scroller();
    if (!pg) return;
    const pgRect = pg.getBoundingClientRect();
    const rect = target.getBoundingClientRect();
    const top = Math.max(0, pg.scrollTop + rect.top - pgRect.top - Math.min(120, pg.clientHeight * 0.16));
    if (rd.slide) {
      computePages();
      rd.page = Math.max(1, Math.min(rd.totalPages, Math.floor(top / (rd.pageHeight || 1)) + 1));
    } else {
      try { pg.scrollTo({ top: top, behavior: "smooth" }); } catch (e) { pg.scrollTop = top; }
    }
    scheduleSaveProgress();
  }
  function epubDecodePath(pathname) {
    try { return decodeURIComponent(String(pathname || "")); } catch (e) { return String(pathname || ""); }
  }
  function epubEncodePath(pathname) {
    return String(pathname || "").split("/").map(function (seg) { return encodeURIComponent(seg); }).join("/");
  }
  function epubCatalogIndexForUrl(targetUrl) {
    if (!targetUrl || !epubUrl.value || !rd.catalog.length) return -1;
    let target, current;
    try {
      target = new URL(targetUrl, ebookBaseHref());
      current = new URL(epubUrl.value);
    } catch (e) { return -1; }
    if (target.origin !== current.origin) return -1;
    const curRel = epubDecodePath(
      String((rd.catalog[rd.index] || {}).url || "")
        .replace(/\\/g, "/")
        .replace(/^\/+/, "")
        .split("#")[0]
    );
    const curPath = epubDecodePath(current.pathname);
    let baseDir;
    if (curRel && curPath.endsWith(curRel)) baseDir = curPath.slice(0, curPath.length - curRel.length);
    else baseDir = curPath.slice(0, curPath.lastIndexOf("/") + 1);
    const baseHref = current.origin + epubEncodePath(baseDir);
    const wanted = epubDecodePath(target.pathname);
    let wantedHash = "";
    try {
      wantedHash = decodeURIComponent(String(target.hash || "").replace(/^#/, ""));
    } catch (e) {
      wantedHash = String(target.hash || "").replace(/^#/, "");
    }
    let fallback = -1;
    for (let i = 0; i < rd.catalog.length; i++) {
      const rel = String((rd.catalog[i] || {}).url || "").replace(/\\/g, "/").replace(/^\/+/, "");
      if (!rel) continue;
      const relParts = rel.split("#");
      const relPath = relParts[0];
      if (!relPath) continue;
      let relHash = relParts.slice(1).join("#") || String((rd.catalog[i] || {}).startFragmentId || "");
      try { relHash = decodeURIComponent(relHash); } catch (e) {}
      try {
        const candidate = new URL(epubEncodePath(epubDecodePath(relPath)), baseHref);
        if (epubDecodePath(candidate.pathname) !== wanted) continue;
        if (wantedHash && relHash && relHash === wantedHash) return i;
        if (!wantedHash && !relHash) return i;
        if (fallback < 0) fallback = i;
      } catch (e) {}
    }
    return fallback;
  }
  function ebookBaseHref() {
    return epubUrl.value || location.href;
  }
  function onEpubShadowClick(ev) {
    if (!epubShadowMode.value || !epubShadowRoot) return;
    const path = typeof ev.composedPath === "function" ? ev.composedPath() : [];
    let anchor = null, img = null;
    for (const node of path) {
      if (!node || node.nodeType !== 1) continue;
      if (!anchor && node.tagName && node.tagName.toLowerCase() === "a") anchor = node;
      if (!img && node.tagName && node.tagName.toLowerCase() === "img") img = node;
      if (anchor && img) break;
    }
    if (anchor) {
      const rawHref = anchor.getAttribute("href") || anchor.href || "";
      if (!rawHref) return;
      let url;
      try { url = new URL(rawHref, epubUrl.value || location.href); } catch (e) { return; }
      if (url.protocol !== "http:" && url.protocol !== "https:") return;
      if (ev.ctrlKey || ev.metaKey || ev.shiftKey || ev.altKey || ev.button === 1) return;
      ev.preventDefault();
      ev.stopPropagation();
      let currentHref = "";
      try { currentHref = new URL(epubUrl.value || location.href, location.href).href.split("#")[0]; } catch (e) {}
      if (currentHref && url.href.split("#")[0] === currentHref) {
        if (url.hash) scrollShadowHash(url.hash);
        return;
      }
      const idx = epubCatalogIndexForUrl(url.href);
      if (idx >= 0) {
        if (idx === rd.index) {
          if (url.hash) scrollShadowHash(url.hash);
        } else {
          pendingEpubHash = { index: idx, hash: url.hash || "" };
          gotoChapter(idx);
        }
        return;
      }
      if (url.origin !== location.origin) window.open(url.href, "_blank", "noopener,noreferrer");
      else R.toast("没有在目录中找到这个 EPUB 跳转目标", "info");
      return;
    }
    if (img && epubShadowRoot) {
      const imgs = Array.from(epubShadowRoot.querySelectorAll("img"));
      const urls = imgs.map(function (n) { return n.currentSrc || n.src || ""; }).filter(Boolean);
      const idx = imgs.indexOf(img);
      if (urls.length) {
        ev.preventDefault();
        ev.stopPropagation();
        R.openImages(urls, Math.max(0, idx));
      }
    }
  }
  function installEpubShadowContent(prepared) {
    const host = epubShadowHost.value;
    if (!host) return false;
    if (epubShadowClickRoot) {
      try { epubShadowClickRoot.removeEventListener("click", onEpubShadowClick); } catch (e) {}
      epubShadowClickRoot = null;
    }
    if (epubShadowResizeObserver) {
      try { epubShadowResizeObserver.disconnect(); } catch (e) {}
      epubShadowResizeObserver = null;
    }
    let root = host.shadowRoot;
    if (!root) {
      try { root = host.attachShadow({ mode: "open" }); } catch (e) { return false; }
    }
    root.replaceChildren();
    const htmlEl = document.createElement("html");
    Object.keys(prepared.htmlAttrs || {}).forEach(function (k) {
      try { htmlEl.setAttribute(k, prepared.htmlAttrs[k]); } catch (e) {}
    });
    if (!htmlEl.getAttribute("lang")) {
      htmlEl.setAttribute("lang", document.documentElement.getAttribute("lang") || "zh-CN");
    }
    const headEl = document.createElement("head");
    const bookStyle = document.createElement("style");
    bookStyle.id = "reader-epub-book-style";
    bookStyle.textContent = prepared.css || "";
    const userStyle = document.createElement("style");
    userStyle.id = "reader-epub-shadow-style";
    userStyle.textContent = epubShadowUserCss();
    headEl.appendChild(bookStyle);
    headEl.appendChild(userStyle);
    const bodyEl = document.createElement("body");
    Object.keys(prepared.bodyAttrs || {}).forEach(function (k) {
      if (k.toLowerCase().indexOf("on") === 0) return;
      try { bodyEl.setAttribute(k, prepared.bodyAttrs[k]); } catch (e) {}
    });
    bodyEl.innerHTML = prepared.html || "";
    htmlEl.appendChild(headEl);
    htmlEl.appendChild(bodyEl);
    root.appendChild(htmlEl);
    epubShadowRoot = root;
    epubShadowClickRoot = root;
    root.addEventListener("click", onEpubShadowClick);
    Array.from(root.querySelectorAll("img")).forEach(function (img) {
      if (!img.complete) img.addEventListener("load", function () {
        if (!rd.active || epubShadowRoot !== root) return;
        computePages();
        if (applyEpubShadowTargetPos()) scheduleSaveProgress();
      }, { once: true });
    });
    if (typeof ResizeObserver !== "undefined") {
      epubShadowResizeObserver = new ResizeObserver(function () {
        if (!rd.active || epubShadowRoot !== root || rd.loading) return;
        computePages();
        if (applyEpubShadowTargetPos()) scheduleSaveProgress();
      });
      try {
        epubShadowResizeObserver.observe(htmlEl);
        epubShadowResizeObserver.observe(bodyEl);
      } catch (e) {}
    }
    return true;
  }
  function applyEpubShadowTargetPos() {
    if (epubShadowTargetPos === null || epubShadowTargetPos === undefined) return false;
    const pg = scroller();
    if (!pg) return false;
    const pos = Math.max(0, Number(epubShadowTargetPos) || 0);
    if (rd.slide) {
      computePages();
      rd.page = Math.max(1, Math.min(rd.totalPages, Math.floor(pos / (rd.pageHeight || 1)) + 1));
      epubShadowTargetPos = null;
      return true;
    }
    const max = Math.max(0, pg.scrollHeight - pg.clientHeight);
    const prevBehavior = pg.style.scrollBehavior;
    pg.style.scrollBehavior = "auto";
    pg.scrollTop = Math.min(pos, max);
    if (max >= pos - 0.5) {
      pg.scrollTop = pos;
      const imagesDone = !epubShadowRoot || Array.from(epubShadowRoot.querySelectorAll("img")).every(function (img) { return img.complete; });
      if (imagesDone) epubShadowTargetPos = null;
      pg.style.scrollBehavior = prevBehavior;
      return true;
    }
    pg.style.scrollBehavior = prevBehavior;
    return false;
  }
  function restoreEpubShadowPosition() {
    const pg = scroller();
    if (!pg) return;
    if (rd.pendingPos !== null && rd.pendingPos !== undefined) {
      epubShadowTargetPos = Math.max(0, Number(rd.pendingPos) || 0);
      rd.pendingPos = null;
    } else {
      epubShadowTargetPos = null;
      if (rd.slide) rd.page = 1;
      else {
        const prevBehavior = pg.style.scrollBehavior;
        pg.style.scrollBehavior = "auto";
        pg.scrollTop = 0;
        pg.style.scrollBehavior = prevBehavior;
      }
    }
    computePages();
    applyEpubShadowTargetPos();
  }
  async function renderEpubShadow(url) {
    const seq = ++epubShadowSeq;
    if (epubShadowAbort) { try { epubShadowAbort.abort(); } catch (e) {} }
    const ctrl = typeof AbortController !== "undefined" ? new AbortController() : null;
    epubShadowAbort = ctrl;
    rd.epubShadowLoading = true;
    rd.epubShadowError = "";
    try {
      const resp = await fetch(url, { credentials: "same-origin", signal: ctrl ? ctrl.signal : undefined });
      if (!resp.ok) throw new Error("HTTP " + resp.status);
      const html = await resp.text();
      if (seq !== epubShadowSeq || !rd.active || !epubShadowMode.value || epubUrl.value !== url) return;
      const prepared = await epubPrepareChapter(html, url, ctrl ? ctrl.signal : null);
      if (seq !== epubShadowSeq || !rd.active || !epubShadowMode.value || epubUrl.value !== url || rd.loading) return;
      let ok = installEpubShadowContent(prepared);
      if (!ok) {
        await nextTick();
        if (seq !== epubShadowSeq || !rd.active || rd.loading) return;
        ok = installEpubShadowContent(prepared);
      }
      if (!ok) throw new Error("无法创建 EPUB 解析区域");
      rd.epubShadowLoading = false;
      epubShadowRenderedKey = url + "|" + rd.index;
      await nextTick();
      restoreEpubShadowPosition();
      if (epubShadowTargetPos === null) {
        saveProgressNow();
      } else {
        setTimeout(function () {
          if (seq !== epubShadowSeq || !rd.active || !epubShadowRoot) return;
          computePages();
          const applied = applyEpubShadowTargetPos();
          const imagesDone = Array.from(epubShadowRoot.querySelectorAll("img")).every(function (img) { return img.complete; });
          if (applied || imagesDone) {
            epubShadowTargetPos = null;
            saveProgressNow();
          }
        }, 280);
      }
      if (pendingEpubHash && pendingEpubHash.index === rd.index) {
        const h = pendingEpubHash.hash;
        pendingEpubHash = null;
        if (h) setTimeout(function () { scrollShadowHash(h); }, 40);
      } else if (pendingEpubHash) {
        pendingEpubHash = null;
      }
    } catch (e) {
      if (seq !== epubShadowSeq) return;
      if (e && e.name === "AbortError") return;
      rd.epubShadowLoading = false;
      rd.epubShadowError = "EPUB 解析失败：" + R.errText(e);
    }
  }
  function retryEpubShadow() {
    if (!rd.book || !epubShadowMode.value) return;
    epubShadowRenderedKey = "";
    rd.epubShadowError = "";
    getContent(rd.index, true);
  }
  watch([epubUrl, epubShadowMode, function () { return rd.loading; }, function () { return rd.active; }], function () {
    const url = epubUrl.value;
    const shadow = epubShadowMode.value;
    if (!rd.active || !url || !shadow) {
      clearEpubShadowView(false);
      return;
    }
    if (rd.loading) {
      clearEpubShadowView(false, true);
      rd.epubShadowLoading = false;
      rd.epubShadowError = "";
      return;
    }
    if (!epubShadowRoot && (rd.pendingPos === null || rd.pendingPos === undefined) && rd.content) {
      rd.pendingPos = currentChapterPosition();
    }
    const key = url + "|" + rd.index;
    if (key === epubShadowRenderedKey && epubShadowRoot && !rd.epubShadowError) return;
    renderEpubShadow(url);
  }, { flush: "post" });
  const catFiltered = computed(() => {
    const kw = (rd.catKeyword || "").trim().toLowerCase();
    const list = rd.catalog || [];
    const arr = list.map((c, i) => ({ ...c, _i: i }));
    const filtered = kw ? arr.filter(c => String(c.title || "").toLowerCase().indexOf(kw) >= 0) : arr;
    return rd.catDesc ? filtered.slice().reverse() : filtered;
  });
  const catVisible = computed(() => catFiltered.value.slice(0, Math.max(0, Number(rd.catLimit) || CATALOG_PAGE_SIZE)));
  const catRemaining = computed(() => Math.max(0, catFiltered.value.length - catVisible.value.length));
  const catViewDescending = computed(() => !!rd.book?.readConfig?.reverseToc !== !!rd.catDesc);
  const currentSourceSummary = computed(() => {
    const origin = String(rd.book?.origin || rd.book?.bookSourceUrl || "").trim();
    if (!origin) return null;
    return (R.store.bookSources || []).find(function (s) {
      return s && s.bookSourceUrl === origin;
    }) || null;
  });
  const canCustomButton = computed(() => !!(currentSourceSummary.value && currentSourceSummary.value.customButton));
  const shelfSwitchFiltered = computed(() => {
    const kw = String(rd.shelfSwitchKeyword || "").trim().toLowerCase();
    const list = R.store.shelfBooks || [];
    if (!kw) return list;
    return list.filter(function (b) {
      if (!b) return false;
      return [b.name, b.author, b.originName, b.origin, b.bookSourceUrl].some(function (v) {
        return String(v || "").toLowerCase().indexOf(kw) >= 0;
      });
    });
  });
  const shelfSwitchVisible = computed(() => shelfSwitchFiltered.value.slice(0, Math.max(0, Number(rd.shelfSwitchLimit) || SHELF_SWITCH_PAGE_SIZE)));
  const shelfSwitchRemaining = computed(() => Math.max(0, shelfSwitchFiltered.value.length - shelfSwitchVisible.value.length));
  function resetCatalogWindow() { rd.catLimit = CATALOG_PAGE_SIZE; }
  function resetShelfSwitchWindow() { rd.shelfSwitchLimit = SHELF_SWITCH_PAGE_SIZE; }
  function loadMoreCatalog() {
    rd.catLimit = Math.min(catFiltered.value.length, Math.max(0, Number(rd.catLimit) || 0) + CATALOG_PAGE_SIZE);
  }
  function loadMoreShelfSwitch() {
    rd.shelfSwitchLimit = Math.min(shelfSwitchFiltered.value.length, Math.max(0, Number(rd.shelfSwitchLimit) || 0) + SHELF_SWITCH_PAGE_SIZE);
  }
  watch(() => rd.catKeyword, resetCatalogWindow);
  watch(() => rd.catDesc, resetCatalogWindow);
  watch(() => rd.catalog, resetCatalogWindow);
  watch(() => rd.showCatalog, function (show) { if (show) resetCatalogWindow(); });
  watch(() => rd.shelfSwitchKeyword, resetShelfSwitchWindow);
  watch(() => rd.showShelfSwitch, function (show) { if (show) resetShelfSwitchWindow(); });

  let loadSeq = 0, windowSeq = 0, catalogSeq = 0;
  let contentAbort = null, windowAbort = null, scrollFetchAbort = null, cacheAbort = null;
  function abortController(slot) {
    let ctrl = null;
    if (slot === "content") { ctrl = contentAbort; contentAbort = null; }
    else if (slot === "window") { ctrl = windowAbort; windowAbort = null; }
    else if (slot === "cache") { ctrl = cacheAbort; cacheAbort = null; }
    else { ctrl = scrollFetchAbort; scrollFetchAbort = null; }
    if (ctrl) { try { ctrl.abort(); } catch (e) {} }
  }
  let catalogLoading = false;
  let pendingContentTarget = null;
  let pendingSlidePage = null;
  let pendingScrollTarget = null;
  let pendingModePosition = null, modePositionSeq = 0;
  let pageSaveReadyAt = 0, pageSaveTouched = false;
  let suppressScrollAppendUntil = 0;
  let customPressTimer = null, customLongPressFired = false;

  function catalogSignature(list) {
    return (Array.isArray(list) ? list : []).map(function (c) {
      return [c && c.index, c && c.url, c && c.title, c && c.startFragmentId, c && c.endFragmentId, c && c.isVolume ? "1" : "0", c && c.wordCount || ""].join("\u0001");
    }).join("\u0002");
  }

  function chapterTocFingerprintKey(book) {
    const user = typeof R.currentUserName === "function" ? R.currentUserName() : "";
    return "chapterTocFp@" + String(user || "") + "@" + String(book && book.bookUrl || "");
  }

  function chapterIdentityKey(chapter) {
    if (!chapter) return "";
    return [
      String(chapter.url || ""),
      String(chapter.startFragmentId || ""),
      String(chapter.endFragmentId || "")
    ].join("\u0001");
  }

  function chapterCacheFingerprint(book) {
    const config = book && book.readConfig && typeof book.readConfig === "object" ? book.readConfig : {};
    return [
      String(book && book.tocUrl || ""),
      config.reverseToc ? "rev" : "asc",
      config.delTag == null ? "0" : String(Number(config.delTag) || 0),
      config.splitLongChapter === false ? "nosplit" : "split"
    ].join("|");
  }

  async function invalidateChapterCachesForBook(book) {
    if (!book || !book.bookUrl) return;
    cacheDropBook(book.bookUrl);
    try { await R.deleteChapterCache(book); } catch (e) {}
    if (isEpubBook(book)) {
      try { epubCssCache.clear(); } catch (e) {}
    }
  }

  async function ensureChapterCacheEpoch(book) {
    if (!book || !book.bookUrl) return;
    const key = chapterTocFingerprintKey(book);
    const current = chapterCacheFingerprint(book);
    const previous = R.getCache(key);
    if (previous !== null && previous !== undefined && String(previous) !== current) {
      await invalidateChapterCachesForBook(book);
    }
    R.setCache(key, current);
  }

  async function loadCatalog(refresh, keepIndex) {
    if (!rd.book || catalogLoading) return;
    const book = rd.book;
    const seq = ++catalogSeq;
    const preservePos = (keepIndex || rd.scrollRead) ? currentChapterPosition() : null;
    const previousCatalog = Array.isArray(rd.catalog) ? rd.catalog.slice() : [];
    catalogLoading = true;
    rd.loadingCatalog = true;
    rd.error = "";
    try {
      const body = { url: book.bookUrl, refresh: refresh ? 1 : 0 };
      if (book.origin) body.bookSourceUrl = book.origin;
      const res = await R.http.post("/getChapterList", body, {}, { timeout: Math.max(1, Number(cp().chapterRequestTimeout) || 10) * 1000, silent: true, retry: false });
      if (seq !== catalogSeq || !rd.active || rd.book !== book) return;
      const list = Array.isArray(res.data) ? res.data : [];
      if (!list.length) throw new Error("目录为空，请检查书源或刷新目录");
      const currentIndex = Number(rd.index) || 0;
      const currentChapterKey = previousCatalog[currentIndex]
        ? chapterIdentityKey(previousCatalog[currentIndex])
        : "";
      rd.catalog = list;
      R.store.readingBook = Object.assign({}, rd.book, { catalog: list });
      const catalogChanged = previousCatalog.length > 0 &&
        catalogSignature(previousCatalog) !== catalogSignature(list);
      if ((refresh || catalogChanged) && (isEpubBook(book) || catalogChanged)) {
        /*
         * EPUB 切换目录规则（Toc / Spine / 混合）后，同一 index 对应的 XHTML 与
         * fragment 会变化。旧的按章缓存必须立即丢弃，否则刷新目录后仍显示旧切分。
         */
        await invalidateChapterCachesForBook(book);
      }
      R.setCache(chapterTocFingerprintKey(book), chapterCacheFingerprint(book));
      let idx = Number(rd.index) || 0;
      if (keepIndex && currentChapterKey) {
        const matchedIndex = list.findIndex(function (chapter) {
          return chapterIdentityKey(chapter) === currentChapterKey;
        });
        if (matchedIndex >= 0) idx = matchedIndex;
      }
      if (!keepIndex && (idx < 0 || idx >= list.length)) {
        idx = Math.max(0, Math.min(list.length - 1, idx));
      } else if (idx < 0 || idx >= list.length) {
        idx = Math.max(0, Math.min(list.length - 1, idx));
        rd.pendingPos = null;
      }
      rd.index = idx;
      saveRecent();
      rd.loadingCatalog = false;
      if (rd.scrollRead && rd.book === book) {
        const pos = keepIndex && preservePos !== null ? preservePos : (rd.pendingPos !== null && rd.pendingPos !== undefined ? Number(rd.pendingPos) || 0 : 0);
        await loadScrollWindowAt(rd.index, { activeIndex: rd.index, position: pos, showLoading: true });
      } else {
        if (keepIndex && preservePos !== null) rd.pendingPos = preservePos;
        await getContent(rd.index, false);
      }
    } catch (e) {
      if (seq !== catalogSeq) return;
      const msg = R.errText(e);
      rd.error = "目录加载失败：" + msg;
      R.notifyRetry("目录没加载出来", msg, function () { loadCatalog(true, true); });
    } finally {
      if (seq === catalogSeq) {
        catalogLoading = false;
        rd.loadingCatalog = false;
      }
    }
  }

  const memCache = {}; let memBookOrder = [];

  function cacheGet(bookUrl, index) {
    const b = memCache[bookUrl];
    return b && Object.prototype.hasOwnProperty.call(b, index) ? b[index] : null;
  }
  function cachePut(bookUrl, index, raw) {
    if (!memCache[bookUrl]) {
      memCache[bookUrl] = {};
      memBookOrder.push(bookUrl);
      while (memBookOrder.length > 3) { const old = memBookOrder.shift(); delete memCache[old]; }
    }
    memCache[bookUrl][index] = raw;
  }
  function cacheDel(bookUrl, index) {
    if (memCache[bookUrl]) delete memCache[bookUrl][index];
  }
  function cacheDropBook(bookUrl) {
    if (!bookUrl) return;
    if (Object.prototype.hasOwnProperty.call(memCache, bookUrl)) delete memCache[bookUrl];
    const i = memBookOrder.indexOf(bookUrl);
    if (i >= 0) memBookOrder.splice(i, 1);
  }
  R.invalidateReaderCache = async function (book) {
    if (!book || !book.bookUrl) return 0;
    cacheDropBook(book.bookUrl);
    try { return await R.deleteChapterCache(book); } catch (e) { return 0; }
  };
  async function purgeSourceCache(book) {
    if (!book || !book.bookUrl) return 0;
    cacheDropBook(book.bookUrl);
    try {
      return await R.deleteChapterCache(book);
    } catch (e) {
      console.warn("[Reader] 清理旧源章节缓存失败：", e && e.message);
      return 0;
    }
  }

  /*
   * 浏览器章节缓存沿用原版 3.2.14 契约：
   *   key   = localCache@<书名>_<作者>@<bookUrl>@chapterContent-<index>
   *   value = /getBookContent 的完整响应（{ isSuccess, errorMsg, data }）
   * 这样旧版写入的缓存可被重构版直接命中，书籍管理的统计/清理也能互通。
   */
  async function browserCacheGet(book, index) {
    if (!book || !book.bookUrl) return null;
    try {
      const cached = await R.cacheStore.get(R.chapterCacheKey(book, index));
      if (cached == null) return null;
      if (typeof cached === "string") return cached;
      if (cached && Object.prototype.hasOwnProperty.call(cached, "data")) {
        const raw = cached.data;
        if (raw == null) return "";
        return typeof raw === "string" ? raw : JSON.stringify(raw);
      }
    } catch (e) {}
    return null;
  }

  async function browserCachePut(book, index, res) {
    if (!book || !book.bookUrl || !res || res.isSuccess === false) return false;
    try {
      await R.cacheStore.set(R.chapterCacheKey(book, index), res);
      return true;
    } catch (e) {
      return false;
    }
  }

  async function browserCacheRemove(book, index) {
    if (!book || !book.bookUrl) return;
    try { await R.cacheStore.remove(R.chapterCacheKey(book, index)); } catch (e) {}
  }

  function computePages() {
    if (isMediaBook(rd.book)) { rd.totalPages = 1; rd.page = 1; rd.pageHeight = 0; return; }
    const pg = document.getElementById("reader-page");
    const inner = document.getElementById("reader-inner");
    if (!pg || !inner) return;
    let padTop = 0;
    let padBottom = 0;
    try {
      const cs = window.getComputedStyle(pg);
      padTop = parseFloat(cs.paddingTop) || 0;
      padBottom = parseFloat(cs.paddingBottom) || 0;
    } catch (e) {}
    /* 左右翻页按内容可视高度平移；把顶部内边距算进步长会跳过每页顶端一段内容。 */
    rd.pageHeight = Math.max(1, Math.round((pg.clientHeight || 1) - padTop - (rd.slide ? 0 : padBottom)));
    if (!rd.slide) { rd.totalPages = 1; rd.page = 1; return; }
    const h = inner.scrollHeight || 1;
    const total = Math.max(1, Math.ceil(h / rd.pageHeight));
    rd.totalPages = total;
    if (rd.page > total) rd.page = total;
  }

  function renderedContentImages() {
    const pg = scroller();
    return pg ? Array.from(pg.querySelectorAll(".reader-content img")) : [];
  }

  /*
   * 图片书（PDF/CBZ）的 height 在图片解码前是 0。按 original lazy-container
   * 的时机，每次图片 load/error 后都重新量页；所有图片就绪后再结算待恢复位置。
   */
  function watchRenderedImages(onEach, onAll) {
    const imgs = renderedContentImages();
    let waiting = 0;
    let finished = false;
    const runEach = function () {
      if (onEach) {
        try { onEach(); } catch (e) {}
      }
    };
    const finish = function () {
      if (finished) return;
      finished = true;
      if (onAll) onAll();
    };
    const finishAfterLayout = function () {
      if (finished) return;
      const run = function () {
        if (!rd.active || finished) return;
        runEach();
        finish();
      };
      if (typeof requestAnimationFrame === "function") requestAnimationFrame(run);
      else setTimeout(run, 0);
    };
    const oneDone = function () {
      if (!rd.active) return;
      if (waiting > 0) waiting--;
      runEach();
      if (waiting === 0) finishAfterLayout();
    };
    imgs.forEach(function (img) {
      if (img.complete) return;
      waiting++;
      img.addEventListener("load", oneDone, { once: true });
      img.addEventListener("error", oneDone, { once: true });
    });
    if (waiting === 0) finishAfterLayout();
    return imgs.length;
  }

  function applyPendingContentTarget(final) {
    const pg = scroller();
    if (!pg) return;
    const target = pendingContentTarget;
    if (!target) {
      if (rd.slide) rd.page = 1;
      else {
        const prevBehavior = pg.style.scrollBehavior;
        pg.style.scrollBehavior = "auto";
        pg.scrollTop = 0;
        pg.style.scrollBehavior = prevBehavior;
      }
      return;
    }
    if (rd.slide) {
      /* 翻页由 inner transform 表示；进入该模式时不能把纵向容器的旧 scrollTop 叠加进来。 */
      const previousBehavior = pg.style.scrollBehavior;
      pg.style.scrollBehavior = "auto";
      pg.scrollTop = 0;
      pg.style.scrollBehavior = previousBehavior;
      let wanted = target.page;
      if (wanted === null || wanted === undefined) {
        wanted = Math.floor(Math.max(0, Number(target.pos) || 0) / Math.max(1, rd.pageHeight || 1)) + 1;
      }
      rd.page = Math.max(1, Math.min(Math.max(1, rd.totalPages || 1), Math.floor(Number(wanted) || 1)));
    } else if (target.pos !== null && target.pos !== undefined) {
      const prevBehavior = pg.style.scrollBehavior;
      pg.style.scrollBehavior = "auto";
      pg.scrollTop = Math.min(Math.max(0, Number(target.pos) || 0), Math.max(0, pg.scrollHeight - pg.clientHeight));
      pg.style.scrollBehavior = prevBehavior;
    }
    if (final) {
      pendingContentTarget = null;
      rd.chapterPos = currentChapterPosition();
    }
  }

  function applyPage() {
    if (rd.slide) {
      if (rd.page < 1) rd.page = 1;
      if (rd.page > rd.totalPages) rd.page = rd.totalPages;
      pageSaveTouched = true;
      scheduleSaveProgress();
    }
  }

  async function fetchChapterRaw(book, index, refresh, cacheFlag, signal) {
    const bookUrl = book.bookUrl;
    let raw = null;
    if (!refresh) {
      const hit = cacheGet(bookUrl, index);
      if (typeof hit === "string") raw = hit;
      else {
        const cached = await browserCacheGet(book, index);
        if (cached !== null) {
          raw = cached;
          cachePut(bookUrl, index, raw);
        }
      }
    }
    if (raw === null) {
      const body = { url: bookUrl, index: index };
      if (refresh) body.refresh = 1;
      if (cacheFlag) body.cache = 1;
      const res = await R.http.post("/getBookContent", body, {}, {
        timeout: 30000, silent: true, retry: false, signal: signal || undefined
      });
      raw = res.data === undefined || res.data === null ? "" : res.data;
      if (typeof raw !== "string") raw = JSON.stringify(raw);
      cachePut(bookUrl, index, raw);
      await browserCachePut(book, index, res);
    }
    return raw;
  }

  let sourceReadingBookUrl = "";
  let sourceSavedChapterKey = "";

  function notifySourceChapterReady(book, index) {
    if (!book || !book.bookUrl) return;
    const chapter = (rd.catalog || [])[index] || { index: index, title: chapterTitle.value || "" };
    if (sourceReadingBookUrl !== book.bookUrl) {
      sourceReadingBookUrl = book.bookUrl;
      sourceSavedChapterKey = "";
      R.dispatchSourceEvent(book, "startRead", chapter);
    }
    const key = book.bookUrl + "|" + index;
    if (sourceSavedChapterKey !== key) {
      sourceSavedChapterKey = key;
      R.dispatchSourceEvent(book, "saveRead", chapter, Date.now());
    }
  }

  function finishSourceReadingSession(book, chapter) {
    const targetBook = book || rd.book;
    if (!targetBook || !targetBook.bookUrl || sourceReadingBookUrl !== targetBook.bookUrl) {
      sourceReadingBookUrl = "";
      sourceSavedChapterKey = "";
      return;
    }
    const targetChapter = chapter || (rd.catalog || [])[rd.index] || { index: rd.index };
    R.dispatchSourceEvent(targetBook, "endRead", targetChapter, Date.now());
    sourceReadingBookUrl = "";
    sourceSavedChapterKey = "";
  }

  async function getContent(index, refresh) {
    if (!rd.book) return;
    if (!rd.catalog.length) return;
    if (index < 0 || index >= rd.catalog.length) { R.toast("已经到边界了", "info"); return; }
    const chapterChanged = Number(rd.index) !== Number(index);
    const seq = ++loadSeq;
    abortController("content");
    const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
    contentAbort = controller;
    const book = rd.book;
    const mediaBook = isMediaBook(book);
    mediaRetryIndex = -1;
    pendingContentTarget = null;
    if (mediaBook) {
      const skipProgressSave = skipNextMediaProgressSave;
      skipNextMediaProgressSave = false;
      if (!skipProgressSave && rd.content && !rd.error) saveMediaLocalProgress();
      destroyBookMedia();
      pendingMediaSeek = 0;
    }
    rd.loading = true;
    rd.error = "";
    rd.editing = false;
    closeSelection();
    clearSearchHit();
    rd.showMenu = false;
    try {
      const raw = await fetchChapterRaw(book, index, refresh, false, controller ? controller.signal : undefined);
      if (seq !== loadSeq || !rd.active || rd.book !== book || rd.scrollRead) return;
      if (mediaBook) {
        applyMediaChapterMetadata(rd.catalog[index]);
        await refreshMediaChapterMetadata(book, index, seq);
        if (seq !== loadSeq || !rd.active || rd.book !== book || rd.scrollRead) return;
      }
      const shadowDeferred = isEpubBook(book) && epubShadowMode.value;
      const useImageTargetFlow = !mediaBook && !isEpubBook(book);
      let mediaStartPos = 0;
      if (mediaBook) {
        if (rd.pendingPos !== null && rd.pendingPos !== undefined) {
          mediaStartPos = Math.max(0, Number(rd.pendingPos) || 0);
          rd.pendingPos = null;
        } else {
          mediaStartPos = readSavedMediaPosition(book, index);
        }
      }
      rd.index = index;
      if (mediaBook) syncMediaPlaylistForCurrent(index);
      if (rd.slide && chapterChanged) {
        pageSaveReadyAt = Date.now() + 2000;
        pageSaveTouched = false;
      }
      rd.rawOriginal = raw;
      rd.content = mediaBook ? String(raw == null ? "" : raw) : filterContent(raw);
      rd.contentHtml = mediaBook ? "" : renderHtml(rd.content, rd.speak.open ? rd.speak.idx : -1);
      if (refresh) rd.renderVersion++;
      rd.chapterPos = mediaBook ? Math.floor(mediaStartPos) : 0;
      rd.page = 1;
      if (mediaBook) {
        rd.media.currentTime = Math.floor(mediaStartPos);
        rd.media.duration = 0;
        rd.media.playing = false;
        rd.media.error = "";
        rd.media.loading = true;
        rd.media.videoReady = false;
        rd.media.scrubbing = false;
        rd.media.scrubValue = Math.floor(mediaStartPos);
        rd.media.coverFailed = false;
        rd.media.endHandled = false;
        pendingMediaSeek = mediaStartPos;
      }
      const ch = rd.catalog[index];
      R.store.readingBook = Object.assign({}, rd.book, {
        index: index, catalog: rd.catalog, chapterName: ch ? ch.title : "",
        chapterIndex: index
      });
      rd.loading = false;
      notifySourceChapterReady(book, index);
      await nextTick();
      if (mediaBook) {
        const pg = scroller();
        if (pg) pg.scrollTop = 0;
        rd.page = 1;
        rd.totalPages = 1;
        initBookMedia();
        saveProgressNow();
        return;
      }
      computePages();
      const pg = scroller();
      if (useImageTargetFlow) {
        const hadPendingPos = rd.pendingPos !== null && rd.pendingPos !== undefined;
        const hadPendingPage = !hadPendingPos && pendingSlidePage !== null && pendingSlidePage !== undefined;
        pendingContentTarget = (hadPendingPos || hadPendingPage) ? {
          pos: hadPendingPos ? Math.max(0, Number(rd.pendingPos) || 0) : null,
          page: hadPendingPage ? Math.max(1, Math.floor(Number(pendingSlidePage) || 1)) : null
        } : null;
        rd.pendingPos = null;
        pendingSlidePage = null;
        applyPendingContentTarget(false);
        watchRenderedImages(
          function () {
            if (seq !== loadSeq || !rd.active || rd.book !== book) return;
            computePages();
            applyPendingContentTarget(false);
          },
          function () {
            if (seq !== loadSeq || !rd.active || rd.book !== book) return;
            computePages();
            if (pendingContentTarget) applyPendingContentTarget(true);
            saveProgressNow();
          }
        );
      } else {
        pendingContentTarget = null;
        if (pg) {
          if (shadowDeferred) {
            if (rd.slide) rd.page = 1;
            else pg.scrollTop = 0;
          } else if (rd.pendingPos !== null && rd.pendingPos !== undefined) {
            if (rd.slide) rd.page = Math.max(1, Math.min(rd.totalPages, Math.floor((Number(rd.pendingPos) || 0) / (rd.pageHeight || 1)) + 1));
            else pg.scrollTop = Number(rd.pendingPos) || 0;
            rd.pendingPos = null;
            pendingSlidePage = null;
          } else {
            if (rd.slide) rd.page = 1; else pg.scrollTop = 0;
            pendingSlidePage = null;
          }
        }
        if (!shadowDeferred) saveProgressNow();
      }
      if (speechActive && speechAwaitChapter) { speechAwaitChapter = false; if (rd.speak.open) { rd.speak.idx = 0; speakAt(0); } }
    } catch (e) {
      if (e && (e.isAbort || e.name === "AbortError")) return;
      if (seq !== loadSeq || rd.scrollRead) return;
      pendingContentTarget = null;
      if (mediaBook) {
        destroyBookMedia();
        pendingMediaSeek = 0;
        mediaRetryIndex = index;
        rd.media.loading = false;
        rd.media.playing = false;
      }
      // 失败页也要指向用户刚点开的章节，否则正文已提示加载失败，顶栏和
      // 上下章导航却仍停留在上一章。rd.error 会阻止 saveProgressNow 写入进度。
      if (rd.catalog && rd.catalog[index]) rd.index = index;
      const msg = R.errText(e);
      rd.error = msg;
      rd.content = "获取章节内容失败！\n\n" + msg;
      rd.rawOriginal = rd.content;
      rd.contentHtml = renderHtml(rd.content, -1);
      rd.loading = false;
      computePages();
      if (!mediaBook) R.notifyRetry("这一章没加载出来", msg, function () { getContent(index, true); });
    } finally {
      if (contentAbort === controller) contentAbort = null;
    }
  }

  /* ---------- 连续滚动阅读模式 ---------- */
  const SCROLL_NODE_SELECTOR = ".rd-chapter-head, .reader-content .rd-p, .reader-content p, .reader-content h1, .reader-content h2, .reader-content h3, .reader-content h4";
  function isScrollMethod(method) { return method === "上下滚动" || method === "上下滚动2"; }
  function continuousAllowed(book, method) {
    if (!book || !isScrollMethod(method)) return false;
    if (isMediaBook(book)) return false;
    if (isEpubBook(book)) return false;
    const kind = String(book.kind || book.type || "").toLowerCase();
    if (/audio|video/.test(kind)) return false;
    return true;
  }
  function clampBookIndex(index) {
    const n = Number(index) || 0;
    return Math.max(0, Math.min(Math.max(0, rd.catalog.length - 1), n));
  }
  function windowItemAt(index) {
    const n = Number(index);
    return (rd.chapterWindow || []).find(function (x) { return x.index === n; }) || null;
  }
  function makeWindowItem(index, raw, errorMsg) {
    const ch = rd.catalog[index] || {};
    const title = ch.title || ("第 " + (index + 1) + " 章");
    if (errorMsg) {
      const content = "获取章节内容失败！\n\n" + errorMsg;
      return { index: index, title: title, isVolume: !!ch.isVolume, raw: "", content: content, html: renderHtml(content, -1), error: true, errorMsg: String(errorMsg || "") };
    }
    const content = filterContent(raw);
    return {
      index: index, title: title, isVolume: !!ch.isVolume,
      isVip: !!ch.isVip, isPay: !!ch.isPay,
      raw: raw, content: content, html: renderHtml(content, -1),
      error: false, errorMsg: ""
    };
  }
  function scrollChapterEl(index) {
    const pg = scroller();
    if (!pg) return null;
    return pg.querySelector('.reader-chapter[data-index="' + Number(index) + '"]');
  }
  function currentContinuousPosition(index) {
    const pg = scroller();
    if (!pg) return 0;
    const sec = scrollChapterEl(index === undefined ? rd.index : index);
    if (!sec) return Math.max(0, Math.round(pg.scrollTop));
    const pgRect = pg.getBoundingClientRect();
    const rect = sec.getBoundingClientRect();
    const padTop = parseFloat(window.getComputedStyle(pg).paddingTop) || 0;
    const base = Math.max(0, pg.scrollTop + rect.top - pgRect.top - padTop);
    return Math.max(0, Math.round(pg.scrollTop - base));
  }
  function visibleScrollChapterIndex() {
    const pg = scroller();
    if (!pg) return rd.index;
    const list = pg.querySelectorAll(".reader-chapter[data-index]");
    if (!list.length) return rd.index;
    const pgRect = pg.getBoundingClientRect();
    const line = pgRect.top + Math.min(72, Math.max(36, pg.clientHeight * 0.1));
    let last = -1;
    for (let i = 0; i < list.length; i++) {
      const idx = Number(list[i].getAttribute("data-index"));
      if (!isFinite(idx)) continue;
      last = idx;
      if (list[i].getBoundingClientRect().bottom > line + 0.5) return idx;
    }
    return last >= 0 ? last : rd.index;
  }
  function syncActiveWindowItem(index, opts) {
    const item = windowItemAt(index);
    if (!item) return false;
    rd.index = item.index;
    rd.rawOriginal = item.raw;
    rd.content = item.content;
    rd.contentHtml = item.html;
    rd.page = 1;
    const ch = rd.catalog[item.index] || {};
    R.store.readingBook = Object.assign({}, rd.book, {
      index: item.index, catalog: rd.catalog, chapterName: ch.title || item.title, chapterIndex: item.index
    });
    saveRecent();
    if (!opts || opts.updatePos !== false) rd.chapterPos = currentContinuousPosition(item.index);
    return true;
  }
  function updateVisibleScrollChapter(opts) {
    if (!rd.scrollRead) return rd.index;
    const idx = visibleScrollChapterIndex();
    if (idx !== rd.index && windowItemAt(idx)) syncActiveWindowItem(idx, { updatePos: false });
    if (!opts || opts.updatePos !== false) rd.chapterPos = currentContinuousPosition(rd.index);
    return rd.index;
  }
  function captureScrollAnchor() {
    if (!rd.scrollRead) return null;
    const pg = scroller();
    if (!pg) return null;
    const pgRect = pg.getBoundingClientRect();
    const line = pgRect.top + Math.min(72, Math.max(36, pg.clientHeight * 0.1));
    const sections = pg.querySelectorAll(".reader-chapter[data-index]");
    let sec = null, secIndex = -1;
    for (let i = 0; i < sections.length; i++) {
      const idx = Number(sections[i].getAttribute("data-index"));
      sec = sections[i]; secIndex = idx;
      if (sec.getBoundingClientRect().bottom > line + 0.5) break;
    }
    if (!sec || !isFinite(secIndex)) return null;
    const nodes = sec.querySelectorAll(SCROLL_NODE_SELECTOR);
    let nodeIndex = -1, offsetTop = sec.getBoundingClientRect().top - pgRect.top;
    for (let j = 0; j < nodes.length; j++) {
      const nr = nodes[j].getBoundingClientRect();
      if (nr.bottom > line + 0.5) {
        nodeIndex = j;
        offsetTop = nr.top - pgRect.top;
        break;
      }
    }
    return { chapterIndex: secIndex, nodeIndex: nodeIndex, offsetTop: offsetTop };
  }
  function restoreScrollAnchor(anchor) {
    if (!anchor || !rd.scrollRead) return;
    const pg = scroller();
    const sec = scrollChapterEl(anchor.chapterIndex);
    if (!pg || !sec) return;
    let node = sec;
    if (anchor.nodeIndex >= 0) {
      const nodes = sec.querySelectorAll(SCROLL_NODE_SELECTOR);
      node = nodes[Math.min(anchor.nodeIndex, nodes.length - 1)] || sec;
    }
    const pgRect = pg.getBoundingClientRect();
    const delta = (node.getBoundingClientRect().top - pgRect.top) - anchor.offsetTop;
    if (Math.abs(delta) > 0.5) {
      const target = Math.max(0, pg.scrollTop + delta);
      ignoredScrollTop = target;
      pg.scrollTop = target;
    }
  }
  async function scrollToContinuousChapter(index, position) {
    await nextTick();
    if (!rd.scrollRead) return false;
    const pg = scroller();
    const sec = scrollChapterEl(index);
    if (!pg || !sec) return false;
    const pgRect = pg.getBoundingClientRect();
    const rect = sec.getBoundingClientRect();
    const padTop = parseFloat(window.getComputedStyle(pg).paddingTop) || 0;
    const base = Math.max(0, pg.scrollTop + rect.top - pgRect.top - padTop);
    const maxTop = Math.max(0, pg.scrollHeight - pg.clientHeight);
    const target = Math.min(maxTop, Math.max(0, base + (Number(position) || 0)));
    ignoredScrollTop = target;
    pg.scrollTop = target;
    updateVisibleScrollChapter({ updatePos: false });
    rd.chapterPos = currentContinuousPosition(rd.index);
    return true;
  }
  async function loadScrollWindowAt(startIndex, opts) {
    opts = opts || {};
    if (!rd.scrollRead || !rd.book || !rd.catalog.length) return false;
    const book = rd.book;
    const start = clampBookIndex(startIndex === undefined ? rd.index : startIndex);
    const end = Math.min(rd.catalog.length - 1, start + 1);
    let active = opts.activeIndex === undefined ? start : clampBookIndex(opts.activeIndex);
    if (active < start) active = start;
    if (active > end) active = end;
    const indices = [];
    for (let i = start; i <= end; i++) indices.push(i);
    const seq = ++windowSeq;
    loadSeq++;
    abortController("content");
    abortController("window");
    abortController("scrollFetch");
    const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
    windowAbort = controller;
    pendingContentTarget = null;
    pendingScrollTarget = null;
    rd.loading = opts.showLoading !== false;
    rd.error = "";
    rd.editing = false;
    rd.showMenu = false;
    rd.scrollLoadingNext = false;
    rd.scrollNextError = "";
    rd.scrollNextFailedIndex = -1;
    closeSelection();
    clearSearchHit();
    let items;
    try {
      items = await Promise.all(indices.map(async function (i) {
        try {
          const raw = await fetchChapterRaw(book, i, !!opts.refresh, true, controller ? controller.signal : undefined);
          return makeWindowItem(i, raw, "");
        } catch (e) {
          if (e && (e.isAbort || e.name === "AbortError")) throw e;
          return makeWindowItem(i, "", R.errText(e));
        }
      }));
    } catch (e) {
      if (e && (e.isAbort || e.name === "AbortError")) return false;
      throw e;
    } finally {
      if (windowAbort === controller) windowAbort = null;
    }
    if (seq !== windowSeq || !rd.active || rd.book !== book || !rd.scrollRead) return false;
    if (opts.top) {
      /* 切章后浏览器可能短暂保留旧 scrollTop；先归零，避免新窗口闪现旧位置。 */
      const currentPg = scroller();
      if (currentPg) {
        const prevBehavior = currentPg.style.scrollBehavior;
        currentPg.style.scrollBehavior = "auto";
        currentPg.scrollTop = 0;
        currentPg.style.scrollBehavior = prevBehavior;
      }
      ignoredScrollTop = 0;
      lastScrollTop = 0;
    }
    rd.chapterWindow = items;
    rd.scrollStartIndex = start;
    rd.scrollNextSize = end - start;
    rd.loading = false;
    if (opts.showLoading !== false) rd.loadingCatalog = false;
    syncActiveWindowItem(active, { updatePos: false });
    await nextTick();
    computePages();
    let pos = 0;
    if (opts.top) pos = 0;
    else if (opts.position !== null && opts.position !== undefined) pos = Number(opts.position) || 0;
    else if (rd.pendingPos !== null && rd.pendingPos !== undefined) pos = Number(rd.pendingPos) || 0;
    rd.pendingPos = null;
    const target = { seq: seq, index: active, pos: pos };
    pendingScrollTarget = target;
    await scrollToContinuousChapter(active, pos);
    const applyScrollTarget = function () {
      const current = scroller();
      if (!current) return Promise.resolve(false);
      /* 用户已主动滚动时，迟到的初始布局结算不应把位置拉回顶部。 */
      if (pos <= 0 && current.scrollTop > 1) return Promise.resolve(false);
      return scrollToContinuousChapter(active, pos);
    };
    watchRenderedImages(
      function () {
        if (seq !== windowSeq || !rd.active || !rd.scrollRead || pendingScrollTarget !== target) return;
        computePages();
        applyScrollTarget().catch(function () {});
      },
      function () {
        if (seq !== windowSeq || !rd.active || !rd.scrollRead || pendingScrollTarget !== target) return;
        computePages();
        applyScrollTarget().then(function () {
          if (seq !== windowSeq || !rd.active || !rd.scrollRead || pendingScrollTarget !== target) return;
          pendingScrollTarget = null;
          saveProgressNow();
        }).catch(function () {});
      }
    );
    if (speechActive && speechAwaitChapter) {
      speechAwaitChapter = false;
      if (rd.speak.open) { rd.speak.idx = 0; speakAt(0); }
    }
    return true;
  }
  async function appendNextScrollChapter(opts) {
    opts = opts || {};
    if (!rd.scrollRead || !rd.chapterWindow.length || rd.scrollLoadingNext) return false;
    const lastItem = rd.chapterWindow[rd.chapterWindow.length - 1];
    if (lastItem && lastItem.error) return false;
    const lastRendered = lastItem.index;
    const nextIndex = lastRendered + 1;
    if (nextIndex >= rd.catalog.length) return false;
    if (!opts.force && rd.scrollNextFailedIndex === nextIndex) return false;
    const book = rd.book;
    const seq = windowSeq;
    const anchor = captureScrollAnchor();
    rd.scrollLoadingNext = true;
    rd.scrollNextError = "";
    rd.scrollNextFailedIndex = -1;
    let item;
    abortController("scrollFetch");
    const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
    scrollFetchAbort = controller;
    try {
      const raw = await fetchChapterRaw(book, nextIndex, false, true, controller ? controller.signal : undefined);
      item = makeWindowItem(nextIndex, raw, "");
    } catch (e) {
      if (e && (e.isAbort || e.name === "AbortError")) {
        if (seq === windowSeq && rd.book === book && rd.scrollRead) rd.scrollLoadingNext = false;
        return false;
      }
      item = makeWindowItem(nextIndex, "", R.errText(e));
    } finally {
      if (scrollFetchAbort === controller) scrollFetchAbort = null;
    }
    if (seq !== windowSeq || !rd.active || rd.book !== book || !rd.scrollRead) return false;
    if (rd.scroll2) {
      updateVisibleScrollChapter({ updatePos: false });
      const activeIdx = clampBookIndex(rd.index);
      const start = Math.min(activeIdx, nextIndex);
      const end = nextIndex;
      const byIndex = new Map(rd.chapterWindow.map(function (x) { return [x.index, x]; }));
      byIndex.set(nextIndex, item);
      const list = [];
      for (let i = start; i <= end; i++) {
        const existing = byIndex.get(i);
        if (existing) list.push(existing);
      }
      rd.scrollStartIndex = start;
      rd.scrollNextSize = end - start;
      rd.chapterWindow = list;
    } else {
      rd.chapterWindow = rd.chapterWindow.concat([item]);
      rd.scrollNextSize = nextIndex - rd.scrollStartIndex;
    }
    rd.scrollLoadingNext = false;
    if (item.error) {
      rd.scrollNextError = item.errorMsg;
      rd.scrollNextFailedIndex = nextIndex;
    }
    await nextTick();
    computePages();
    restoreScrollAnchor(anchor);
    updateVisibleScrollChapter({ updatePos: false });
    rd.chapterPos = currentContinuousPosition(rd.index);
    scheduleSaveProgress();
    return !item.error;
  }
  function retryScrollNext() {
    if (!rd.scrollRead || rd.scrollLoadingNext) return;
    const failed = rd.scrollNextFailedIndex;
    rd.scrollNextFailedIndex = -1;
    rd.scrollNextError = "";
    if (failed >= 0 && windowItemAt(failed)) {
      retryScrollChapter(failed).then(function () {
        const fixed = windowItemAt(failed);
        if (fixed && !fixed.error) scrollToContinuousChapter(failed, 0).catch(function () {});
      }).catch(function () {});
      return;
    }
    appendNextScrollChapter({ force: true }).catch(function () {});
  }
  async function retryScrollChapter(index) {
    if (!rd.scrollRead) return;
    const idx = Number(index);
    const pos = rd.chapterWindow.findIndex(function (x) { return x.index === idx; });
    if (pos < 0) return;
    const seq = windowSeq;
    const book = rd.book;
    const anchor = captureScrollAnchor();
    let item;
    abortController("scrollFetch");
    const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
    scrollFetchAbort = controller;
    try {
      const raw = await fetchChapterRaw(book, idx, true, true, controller ? controller.signal : undefined);
      item = makeWindowItem(idx, raw, "");
    } catch (e) {
      if (e && (e.isAbort || e.name === "AbortError")) return;
      item = makeWindowItem(idx, "", R.errText(e));
    } finally {
      if (scrollFetchAbort === controller) scrollFetchAbort = null;
    }
    if (seq !== windowSeq || !rd.active || rd.book !== book || !rd.scrollRead) return;
    const next = rd.chapterWindow.slice();
    const at = next.findIndex(function (x) { return x.index === idx; });
    if (at >= 0) next.splice(at, 1, item); else next.push(item);
    rd.chapterWindow = next;
    if (rd.scrollNextFailedIndex === idx && !item.error) {
      rd.scrollNextFailedIndex = -1;
      rd.scrollNextError = "";
    }
    if (idx === rd.index) syncActiveWindowItem(idx, { updatePos: false });
    await nextTick();
    computePages();
    restoreScrollAnchor(anchor);
    rd.chapterPos = currentContinuousPosition(rd.index);
  }
  function rebuildWindowContent() {
    if (!rd.scrollRead) return;
    rd.chapterWindow.forEach(function (item) {
      if (item.error) return;
      item.content = filterContent(item.raw);
      item.html = renderHtml(item.content, rd.speak.open && item.index === rd.index ? rd.speak.idx : -1);
    });
    const cur = windowItemAt(rd.index);
    if (cur) {
      rd.rawOriginal = cur.raw;
      rd.content = cur.content;
      rd.contentHtml = cur.html;
    }
  }
  async function refreshScrollChapter(index) {
    if (!rd.scrollRead) return false;
    const idx = Number(index);
    const at = rd.chapterWindow.findIndex(function (x) { return x.index === idx; });
    if (at < 0) return false;
    const seq = windowSeq;
    const book = rd.book;
    const anchor = captureScrollAnchor();
    abortController("scrollFetch");
    const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
    scrollFetchAbort = controller;
    let raw;
    try {
      raw = await fetchChapterRaw(book, idx, true, true, controller ? controller.signal : undefined);
    } catch (e) {
      if (e && (e.isAbort || e.name === "AbortError")) return false;
      throw e;
    } finally {
      if (scrollFetchAbort === controller) scrollFetchAbort = null;
    }
    if (seq !== windowSeq || !rd.active || rd.book !== book || !rd.scrollRead) return false;
    const item = makeWindowItem(idx, raw, "");
    const next = rd.chapterWindow.slice();
    const now = next.findIndex(function (x) { return x.index === idx; });
    if (now >= 0) next.splice(now, 1, item); else return false;
    rd.chapterWindow = next;
    if (rd.scrollNextFailedIndex === idx) { rd.scrollNextFailedIndex = -1; rd.scrollNextError = ""; }
    if (idx === rd.index) syncActiveWindowItem(idx, { updatePos: false });
    rd.renderVersion++;
    await nextTick();
    computePages();
    restoreScrollAnchor(anchor);
    watchRenderedImages(
      function () {
        if (seq !== windowSeq || !rd.active || !rd.scrollRead) return;
        computePages();
        restoreScrollAnchor(anchor);
      },
      function () {
        if (seq !== windowSeq || !rd.active || !rd.scrollRead) return;
        computePages();
        restoreScrollAnchor(anchor);
        rd.chapterPos = currentContinuousPosition(rd.index);
        scheduleSaveProgress();
      }
    );
    rd.chapterPos = currentContinuousPosition(rd.index);
    return true;
  }
  async function ensureScrollChapter(index) {
    if (!rd.scrollRead) return false;
    const idx = clampBookIndex(index);
    if (windowItemAt(idx)) return true;
    return await loadScrollWindowAt(idx, { startIndex: idx, activeIndex: idx, position: 0, showLoading: false });
  }
  function currentChapterPosition() {
    if (isMediaBook(rd.book)) return Math.max(0, Math.floor(currentMediaTimeNow()));
    if (rd.slide) return Math.max(0, Math.round((Number(rd.page) - 1) * (Number(rd.pageHeight) || 0)));
    if (rd.scrollRead) {
      updateVisibleScrollChapter({ updatePos: false });
      return currentContinuousPosition(rd.index);
    }
    const pg = scroller();
    return pg ? Math.max(0, Math.round(pg.scrollTop)) : 0;
  }

  function gotoChapter(index) {
    const i = Number(index);
    if (isNaN(i) || !rd.catalog[i]) { R.toast("章节信息错误", "error"); return; }
    if (isAudioBook(rd.book) && rd.catalog[i].isVolume) {
      let playable = -1;
      for (let n = i + 1; n < rd.catalog.length; n++) {
        if (rd.catalog[n] && !rd.catalog[n].isVolume) { playable = n; break; }
      }
      if (playable < 0) { R.toast("这一卷没有可播放章节", "info"); return; }
      getContent(playable, false);
      return;
    }
    if (isVideoBook(rd.book) && rd.catalog[i].isVolume) {
      const volumeIndex = (rd.media.videoVolumes || []).findIndex(function (item) { return item.index === i; });
      previewVideoVolume(volumeIndex >= 0 ? volumeIndex : 0);
      if (rd.media.videoEpisodes.length) selectVideoEpisode(rd.media.videoEpisodes[0].index);
      else R.toast("这个线路没有可播放剧集", "info");
      return;
    }
    if (rd.scrollRead) {
      loadScrollWindowAt(i, { startIndex: i, activeIndex: i, top: true, showLoading: true }).catch(function () {});
      return;
    }
    if (i === rd.index && !rd.loading && rd.content && !rd.error) {
      nextTick(() => { const pg = scroller(); if (pg) pg.scrollTop = 0; rd.page = 1; });
      return;
    }
    getContent(i, false);
  }

  function nextChapter() {
    if (isAudioBook(rd.book)) {
      rd.media.autoplayNext = true;
      mediaMoveAudioByMode(false);
      return;
    }
    if (isVideoBook(rd.book)) {
      rd.media.autoplayNext = true;
      mediaMoveVideoBy(1);
      return;
    }
    if (rd.index >= rd.catalog.length - 1) { R.toast("已经是最后一章了", "info"); return; }
    const target = rd.index + 1;
    if (rd.scrollRead) {
      loadScrollWindowAt(target, { startIndex: target, activeIndex: target, top: true, showLoading: true }).catch(function () {});
      return;
    }
    getContent(target, false);
  }
  function prevChapter() {
    if (isAudioBook(rd.book)) {
      rd.media.autoplayNext = true;
      mediaMoveAudioByMode(true);
      return;
    }
    if (isVideoBook(rd.book)) {
      rd.media.autoplayNext = true;
      mediaMoveVideoBy(-1);
      return;
    }
    if (rd.index <= 0) { R.toast("已经是第一章了", "info"); return; }
    const target = rd.index - 1;
    if (rd.scrollRead) {
      loadScrollWindowAt(target, { startIndex: target, activeIndex: target, top: true, showLoading: true }).catch(function () {});
      return;
    }
    getContent(target, false);
  }
  function refreshContent() {
    if (rd.loading || !rd.book) return;
    if (isEpubBook(rd.book)) epubCssCache.clear();
    R.toast("正在刷新正文…", "info");
    if (isMediaBook(rd.book)) {
      rd.pendingPos = Math.max(0, Math.floor(currentMediaTimeNow()));
      getContent(rd.index, true);
      return;
    }
    if (rd.scrollRead) {
      updateVisibleScrollChapter({ updatePos: false });
      refreshScrollChapter(rd.index).then(function (ok) {
        if (ok) R.toast("正文已刷新", "success");
      }).catch(function (e) { R.toast("刷新正文失败：" + R.errText(e), "error"); });
      return;
    }
    rd.pendingPos = currentChapterPosition();
    pendingSlidePage = null;
    getContent(rd.index, true);
  }
  function refreshCatalog() {
    if (catalogLoading) return;
    R.toast("正在刷新目录…", "info");
    loadCatalog(true, true);
  }

  /* ---------- 进度保存 ---------- */
  let saveTimer = null, saveFailCount = 0, saveSaving = false;
  function scheduleSaveProgress(delay) {
    clearTimeout(saveTimer);
    const wait = delay === undefined ? 900 : Math.max(0, Number(delay) || 0);
    saveTimer = setTimeout(() => { saveProgressNow(); }, wait);
  }
  function saveRecent() {
    if (!rd.book) return;
    try {
      const obj = Object.assign({}, rd.book, {
        index: rd.index, chapterIndex: rd.index,
        durChapterIndex: rd.index,
        durChapterPos: Math.max(0, Number(rd.chapterPos) || Number(rd.book.durChapterPos) || 0),
        chapterPos: Math.max(0, Number(rd.chapterPos) || Number(rd.book.durChapterPos) || 0),
        chapterName: chapterTitle.value || "",
        durChapterTitle: chapterTitle.value || "",
        chapterTime: Date.now()
      });
      delete obj.catalog;
      const key = R.currentUserName() + "@readingRecent";
      R.setCache(key, obj);
      R.store.recent = obj;
      R.store.readingBook = R.store.readingBook || obj;
    } catch (e) {}
  }
  let saveAgain = false;
  async function saveProgressNow() {
    if (!rd.book || !rd.book.bookUrl) return;
    if (rd.error) return;
    if (pendingContentTarget !== null || pendingScrollTarget !== null || pendingModePosition !== null) return;
    if (saveSaving) { saveAgain = true; return; }
    saveSaving = true;
    if (rd.scrollRead) updateVisibleScrollChapter({ updatePos: false });
    if (isMediaBook(rd.book)) syncBookMediaTime();
    const book = rd.book;
    const url = book.bookUrl, idx = rd.index;
    const pos = currentChapterPosition();
    rd.chapterPos = pos;
    const title = chapterTitle.value || "";
    const now = Date.now();
    book.durChapterIndex = idx;
    book.durChapterPos = pos;
    book.durChapterTime = now;
    book.durChapterTitle = title;
    book.index = idx;
    if (isMediaBook(book)) {
      const progressKey = mediaProgressKey(book);
      if (progressKey) R.setCache(progressKey, pos);
    } else if (rd.slide) {
      const pageKey = "bookChapterPage@" + book.name + "_" + (book.author || "");
      const page = Math.max(1, Number(rd.page) || 1);
      if (page > 1 || pageSaveTouched || Date.now() >= pageSaveReadyAt) R.setCache(pageKey, page);
    } else {
      const pageKey = "bookChapterPage@" + book.name + "_" + (book.author || "");
      R.setCache(pageKey, 1);
    }
    saveRecent();
    if (R.store.readingBook && R.store.readingBook.bookUrl === book.bookUrl) {
      R.store.readingBook = Object.assign({}, R.store.readingBook, {
        index: idx, chapterIndex: idx, durChapterIndex: idx, durChapterPos: pos,
        durChapterTitle: title, durChapterTime: now
      });
    }
    try {
      const progressBody = {
        url: url,
        index: idx,
        durChapterPos: Math.max(0, Math.floor(Number(pos) || 0))
      };
      if (isVideoBook(book)) {
        progressBody.durVolumeIndex = Math.max(0, Number(book.durVolumeIndex) || 0);
        progressBody.chapterInVolumeIndex = Math.max(0, Number(book.chapterInVolumeIndex) || 0);
      }
      await R.http.post("/saveBookProgress", progressBody, {}, { silent: true, retry: false });
      saveFailCount = 0;
      R.saveBookToShelfCache({
        bookUrl: url, durChapterIndex: idx, durChapterTitle: title, durChapterTime: now,
        durChapterPos: pos,
        durVolumeIndex: book.durVolumeIndex, chapterInVolumeIndex: book.chapterInVolumeIndex,
        readConfig: book.readConfig,
        name: book.name, author: book.author, coverUrl: book.coverUrl, origin: book.origin, originName: book.originName,
        tocUrl: book.tocUrl, kind: book.kind, type: book.type, totalChapterNum: rd.catalog.length
      });
    } catch (e) {
      saveFailCount++;
      if (saveFailCount >= 3) {
        saveFailCount = 0;
        R.notifyRetry("保存阅读进度失败", R.errText(e), function () { saveProgressNow(); });
      }
    } finally {
      saveSaving = false;
      if (saveAgain) {
        saveAgain = false;
        setTimeout(function () { saveProgressNow(); }, 0);
      }
    }
  }

  /* ---------- 音频 / 视频书籍（对齐原版 type=1 / type=4 契约） ---------- */
  const MEDIA_PROGRESS_PREFIX = "bookChapterProgress@";
  let bookAudioEl = null, bookVideoPlayer = null, mediaInitSeq = 0;
  let mediaMathAbort = null, mediaVideoAbort = null, mediaLocalSaveTimer = null, pendingMediaSeek = 0;
  let mediaRetryIndex = -1;
  let mediaManifestUrl = null;
  let skipNextMediaProgressSave = false;
  const mediaScriptPromises = Object.create(null);
  const mediaConfigQueues = Object.create(null);

  function mediaProgressKey(book) {
    if (!book || !book.name) return "";
    return MEDIA_PROGRESS_PREFIX + String(book.name) + "_" + String(book.author || "");
  }

  function readSavedMediaPosition(book, index) {
    if (!book || !isMediaBook(book)) return 0;
    const target = Number(index) || 0;
    let savedIndex = Number(book.durChapterIndex);
    if (!isFinite(savedIndex) && book.durChapterIndex === undefined) savedIndex = Number(book.index);
    if (isFinite(savedIndex) && savedIndex !== target) return 0;
    const key = mediaProgressKey(book);
    if (key) {
      const cached = R.getCache(key);
      if (cached !== null && cached !== undefined && cached !== "") {
        const n = Number(cached);
        if (isFinite(n) && n >= 0) return n;
      }
    }
    const pos = Number(book.durChapterPos);
    return isFinite(pos) && pos > 0 ? pos : 0;
  }

  function resolveMediaUrl(value) {
    const raw = String(value == null ? "" : value).trim();
    if (!raw) return "";
    return raw.replace(/^__API_ROOT__/i, R.apiRoot());
  }

  function parseVideoOptions(content) {
    return ME.normalizeVideoOptions(String(content == null ? "" : content).trim(), resolveMediaUrl);
  }

  function storedMediaVolume() {
    return ME.normalizeMediaVolume(R.getCache("audioVolume"), window.audioVolume);
  }

  function applyMediaBookSettings(book) {
    if (!book) return;
    const existing = book.readConfig && typeof book.readConfig === "object" && !Array.isArray(book.readConfig)
      ? book.readConfig
      : {};
    const normalized = ME.normalizeMediaConfig(existing);
    book.readConfig = Object.assign({}, existing, normalized);
    book.durVolumeIndex = Math.max(0, Math.floor(Number(book.durVolumeIndex) || 0));
    book.chapterInVolumeIndex = Math.max(0, Math.floor(Number(book.chapterInVolumeIndex) || 0));
    rd.media.playMode = normalized.playMode;
    rd.media.playSpeed = normalized.playSpeed;
    rd.media.openCredits = normalized.openCredits;
    rd.media.closeCredits = normalized.closeCredits;
    rd.media.volume = storedMediaVolume();
    window.audioVolume = rd.media.volume;
  }

  function applyMediaChapterMetadata(chapter) {
    const vars = ME.parseChapterVariable(chapter && chapter.variable);
    const lyric = ME.parseLyric(vars.lyric == null ? "" : String(vars.lyric));
    const danmaku = ME.parseDanmaku(vars.danmaku == null ? "" : String(vars.danmaku));
    rd.media.lyricLines = lyric.lines || [];
    rd.media.lyricTimed = !!lyric.timed;
    rd.media.danmakuItems = danmaku.items || [];
    rd.media.danmakuActive = [];
  }

  async function refreshMediaChapterMetadata(book, index, seq) {
    if (!book || !book.bookUrl || !isMediaBook(book)) return false;
    try {
      const res = await R.http.post("/getChapterList", {
        url: book.bookUrl,
        refresh: 0
      }, {}, {
        timeout: Math.max(1500, Math.min(10000, (Number(cp().chapterRequestTimeout) || 10) * 1000)),
        silent: true,
        retry: false
      });
      if (seq !== loadSeq || !rd.active || rd.book !== book) return false;
      const list = res && Array.isArray(res.data) ? res.data : null;
      if (list && list[index]) {
        rd.catalog[index] = list[index];
        if (R.store.readingBook && R.store.readingBook.bookUrl === book.bookUrl) {
          R.store.readingBook = Object.assign({}, R.store.readingBook, { catalog: rd.catalog });
        }
      }
      applyMediaChapterMetadata(rd.catalog[index]);
      return true;
    } catch (e) {
      return false;
    }
  }

  function syncMediaPlaylistForCurrent(currentIndex) {
    const book = rd.book;
    if (!book || !isMediaBook(book)) return;
    const catalog = rd.catalog || [];
    if (isAudioBook(book)) {
      rd.media.audioQueue = [];
      for (let i = 0; i < catalog.length; i++) {
        if (catalog[i] && !catalog[i].isVolume) rd.media.audioQueue.push(i);
      }
      rd.media.videoVolumes = [];
      rd.media.videoEpisodes = [];
      rd.media.videoVolumeIndex = 0;
      rd.media.videoEpisodeIndex = 0;
      return;
    }
    const playlist = ME.buildVideoPlaylist(catalog, {
      currentIndex: currentIndex,
      volumeIndex: book.durVolumeIndex,
      episodeIndex: book.chapterInVolumeIndex
    });
    rd.media.videoVolumes = playlist.volumes;
    rd.media.videoEpisodes = playlist.episodes;
    rd.media.videoVolumeIndex = playlist.volumeIndex;
    rd.media.videoEpisodeIndex = playlist.episodeIndex;
    book.durVolumeIndex = playlist.volumeIndex;
    book.chapterInVolumeIndex = playlist.episodeIndex;
  }

  function updateMediaConfigLocal(book, patch) {
    if (!book) return;
    book.readConfig = Object.assign(
      {},
      book.readConfig && typeof book.readConfig === "object" ? book.readConfig : {},
      patch || {}
    );
    try { R.saveBookToShelfCache(book); } catch (e) {}
  }

  async function flushMediaConfigQueue(bookUrl) {
    const queue = mediaConfigQueues[bookUrl];
    if (!queue || queue.saving) return;
    queue.timer = null;
    const patch = queue.patch;
    queue.patch = {};
    if (!Object.keys(patch).length) return;
    queue.saving = true;
    try {
      const res = await R.http.post(
        "/book/saveBookConfig",
        Object.assign({ bookUrl: bookUrl }, patch),
        {},
        { silent: true, retry: false, timeout: 10000 }
      );
      if (!res || res.isSuccess === false) throw new Error((res && res.errorMsg) || "保存失败");
    } catch (e) {
      if (rd.active && rd.book && rd.book.bookUrl === bookUrl) {
        R.toast("媒体播放设置保存失败：" + R.errText(e), "error");
      }
    } finally {
      queue.saving = false;
      if (Object.keys(queue.patch).length && !queue.timer) {
        queue.timer = setTimeout(function () { flushMediaConfigQueue(bookUrl); }, 220);
      }
    }
  }

  function queueMediaConfigPatch(book, patch) {
    if (!book || !book.bookUrl || !patch) return;
    updateMediaConfigLocal(book, patch);
    let queue = mediaConfigQueues[book.bookUrl];
    if (!queue) queue = mediaConfigQueues[book.bookUrl] = { patch: {}, timer: null, saving: false };
    queue.patch = Object.assign({}, queue.patch, patch);
    if (!queue.timer && !queue.saving) {
      queue.timer = setTimeout(function () { flushMediaConfigQueue(book.bookUrl); }, 180);
    }
  }

  function resetMediaPositionForNavigation() {
    const book = rd.book;
    if (!book) return;
    skipNextMediaProgressSave = true;
    rd.pendingPos = 0;
    const key = mediaProgressKey(book);
    if (key) R.setCache(key, 0);
    book.durChapterPos = 0;
  }

  function mediaMoveAudioByMode(previous) {
    if (!rd.book || !isAudioBook(rd.book)) return false;
    const queue = (rd.media.audioQueue && rd.media.audioQueue.length)
      ? rd.media.audioQueue
      : (rd.catalog || []).map(function (_, index) { return index; })
        .filter(function (index) { return !(rd.catalog[index] && rd.catalog[index].isVolume); });
    rd.media.audioQueue = queue;
    if (!queue.length) return false;
    let position = queue.indexOf(rd.index);
    if (position < 0) {
      position = 0;
      for (let i = 0; i < queue.length; i++) {
        if (queue[i] >= rd.index) { position = i; break; }
      }
    }
    const step = previous
      ? ME.previousPlaybackAction(queue.length, position)
      : ME.nextPlaybackAction({
        mode: rd.media.playMode,
        index: position,
        count: queue.length,
        random: Math.random()
      });
    if (step.action === "stop") {
      if (previous) R.toast(queue.length ? "已经是第一章了" : "没有可播放的章节", "info");
      else R.toast(queue.length ? "已经是最后一章了" : "没有可播放的章节", "info");
      rd.media.autoplayNext = false;
      return false;
    }
    const target = queue[step.queueIndex];
    if (!Number.isInteger(target)) return false;
    rd.media.autoplayNext = true;
    resetMediaPositionForNavigation();
    getContent(target, false);
    return true;
  }

  function mediaMoveVideoBy(offset) {
    if (!rd.book || !isVideoBook(rd.book)) return false;
    const target = ME.videoPlaylistTarget({
      episodes: rd.media.videoEpisodes,
      episodeIndex: rd.media.videoEpisodeIndex
    }, offset);
    if (!target) {
      R.toast(offset < 0 ? "已经是第一集了" : "当前线路已播放完", "info");
      rd.media.autoplayNext = false;
      return false;
    }
    rd.media.videoEpisodeIndex = target.episodeIndex;
    rd.book.chapterInVolumeIndex = target.episodeIndex;
    rd.media.autoplayNext = offset > 0;
    resetMediaPositionForNavigation();
    getContent(target.chapter.index, false);
    return true;
  }

  function previewVideoVolume(index) {
    const selected = Math.max(0, Math.floor(Number(index) || 0));
    const playlist = ME.buildVideoPlaylist(rd.catalog, {
      volumeIndex: selected,
      episodeIndex: 0
    });
    rd.media.videoVolumes = playlist.volumes;
    rd.media.videoEpisodes = playlist.episodes;
    rd.media.videoVolumeIndex = playlist.volumeIndex;
    rd.media.videoEpisodeIndex = playlist.episodeIndex;
  }

  function openVideoEpisodes() {
    if (!isVideoBook(rd.book)) return;
    if (!rd.media.videoEpisodes.length) syncMediaPlaylistForCurrent(rd.index);
    rd.showMenu = false;
    rd.showCatalog = false;
    rd.media.showVideoEpisodes = true;
  }

  function selectVideoEpisode(index) {
    const targetIndex = Number(index);
    const target = (rd.media.videoEpisodes || []).find(function (item) { return item.index === targetIndex; });
    if (!target) return;
    rd.media.videoEpisodeIndex = rd.media.videoEpisodes.indexOf(target);
    rd.book.chapterInVolumeIndex = rd.media.videoEpisodeIndex;
    rd.media.showVideoEpisodes = false;
    rd.media.autoplayNext = true;
    resetMediaPositionForNavigation();
    getContent(target.index, false);
  }

  function cycleMediaPlayMode() {
    if (!rd.book || !isAudioBook(rd.book)) return;
    const next = (Number(rd.media.playMode) + 1) % ME.PLAY_MODES.length;
    rd.media.playMode = next;
    queueMediaConfigPatch(rd.book, { playMode: next });
  }

  function setMediaPlaySpeed(value) {
    const speed = ME.normalizePlaySpeed(value);
    rd.media.playSpeed = speed;
    if (bookAudioEl) {
      try {
        bookAudioEl.defaultPlaybackRate = speed;
        bookAudioEl.playbackRate = speed;
      } catch (e) {}
    }
    if (bookVideoPlayer) {
      try {
        if (typeof bookVideoPlayer.speed === "function") bookVideoPlayer.speed(speed);
      } catch (e) {}
      if (bookVideoPlayer.video) {
        try {
          bookVideoPlayer.video.defaultPlaybackRate = speed;
          bookVideoPlayer.video.playbackRate = speed;
        } catch (e) {}
      }
    }
    if (rd.book) queueMediaConfigPatch(rd.book, { playSpeed: speed });
  }

  function setMediaCredit(kind, value) {
    const seconds = ME.normalizeCredits(value);
    if (kind === "open") rd.media.openCredits = seconds;
    else rd.media.closeCredits = seconds;
    if (rd.book) queueMediaConfigPatch(rd.book, kind === "open" ? { openCredits: seconds } : { closeCredits: seconds });
  }

  function openMediaCreditsSettings() {
    if (!rd.book || !isAudioBook(rd.book)) return;
    rd.showMenu = false;
    rd.media.showCredits = true;
  }

  function resetMediaCredits() {
    rd.media.openCredits = 0;
    rd.media.closeCredits = 0;
    if (rd.book) queueMediaConfigPatch(rd.book, { openCredits: 0, closeCredits: 0 });
  }

  function selectVideoQuality(index) {
    const quality = rd.media.videoQuality || [];
    const next = Math.max(0, Math.min(quality.length - 1, Math.floor(Number(index) || 0)));
    if (!quality.length || !bookVideoPlayer) return;
    try {
      if (typeof bookVideoPlayer.switchQuality === "function") bookVideoPlayer.switchQuality(next);
      rd.media.videoQualityIndex = next;
    } catch (e) {
      R.toast("切换清晰度失败：" + R.errText(e), "error");
    }
  }

  function toggleVideoDanmaku() {
    rd.media.showDanmaku = !rd.media.showDanmaku;
  }

  function mediaScriptGlobal(key) {
    if (key === "dplayer") return window.DPlayer || null;
    if (key === "hls") return window.Hls || null;
    if (key === "dash") return window.dashjs || null;
    if (key === "flv") return window.flvjs || null;
    if (key === "webtorrent") return window.WebTorrent || null;
    return null;
  }

  function loadMediaScript(key, src) {
    const ready = mediaScriptGlobal(key);
    if (ready) return Promise.resolve(ready);
    if (mediaScriptPromises[key]) return mediaScriptPromises[key];
    const promise = new Promise(function (resolve, reject) {
      const existing = document.querySelector('script[data-reader-media-lib="' + key + '"]');
      if (existing) {
        existing.addEventListener("load", function () { resolve(mediaScriptGlobal(key)); }, { once: true });
        existing.addEventListener("error", function () { reject(new Error("无法加载 " + src)); }, { once: true });
        return;
      }
      const script = document.createElement("script");
      script.src = src;
      script.async = false;
      script.dataset.readerMediaLib = key;
      script.onload = function () {
        const globalValue = mediaScriptGlobal(key);
        if (globalValue) resolve(globalValue);
        else reject(new Error("脚本没有导出播放器：" + key));
      };
      script.onerror = function () { reject(new Error("无法加载 " + src)); };
      document.head.appendChild(script);
    });
    mediaScriptPromises[key] = promise.catch(function (err) {
      delete mediaScriptPromises[key];
      throw err;
    });
    return mediaScriptPromises[key];
  }

  function patchDashCompatibility() {
    const dash = window.dashjs;
    if (!dash || typeof dash.MediaPlayer !== "function" || dash.MediaPlayer.__readerCompat) return;
    const originalFactory = dash.MediaPlayer;
    const activePlayers = [];
    function CompatMediaPlayer(config) {
      const factory = originalFactory.call(this, config);
      if (!factory || factory.__readerCompatFactory) return factory;
      const originalCreate = factory.create;
      if (typeof originalCreate === "function") {
        factory.create = function () {
          const player = originalCreate.apply(this, arguments);
          if (player && activePlayers.indexOf(player) < 0) activePlayers.push(player);
          if (player && typeof player.initialize === "function" && !player.__readerInitializeCompat) {
            const originalInitialize = player.initialize;
            player.initialize = function () {
              const result = originalInitialize.apply(this, arguments);
              return result == null ? this : result;
            };
            player.__readerInitializeCompat = true;
          }
          return player;
        };
      }
      factory.reset = function () {
        const players = activePlayers.splice(0);
        players.forEach(function (player) {
          try {
            if (typeof player.reset === "function") player.reset();
            else if (typeof player.destroy === "function") player.destroy();
          } catch (e) {}
        });
      };
      factory.__readerCompatFactory = true;
      return factory;
    }
    CompatMediaPlayer.events = originalFactory.events;
    CompatMediaPlayer.errors = originalFactory.errors;
    try { Object.setPrototypeOf(CompatMediaPlayer, Object.getPrototypeOf(originalFactory)); } catch (e) {}
    CompatMediaPlayer.__readerCompat = true;
    dash.MediaPlayer = CompatMediaPlayer;
  }

  async function ensureVideoLibraries(options) {
    const video = (options && options.video) || {};
    const type = String(video.type || "auto").toLowerCase();
    const urls = [];
    if (video.url) urls.push(String(video.url));
    if (Array.isArray(video.quality)) {
      video.quality.forEach(function (q) { if (q && q.url) urls.push(String(q.url)); });
    }
    const anyUrl = function (re) { return urls.some(function (u) { return re.test(u); }); };
    const jobs = [];
    if (type === "hls" || (type === "auto" && anyUrl(/\.m3u8(?:#|\?|$)/i))) jobs.push(loadMediaScript("hls", "/vendor/hls.min.js"));
    if (type === "dash" || (type === "auto" && anyUrl(/\.mpd(?:#|\?|$)/i))) jobs.push(loadMediaScript("dash", "/vendor/dash.all.min.js"));
    if (type === "flv" || (type === "auto" && anyUrl(/\.flv(?:#|\?|$)/i))) jobs.push(loadMediaScript("flv", "/vendor/flv.min.js"));
    if (type === "webtorrent" || anyUrl(/^magnet:/i)) jobs.push(loadMediaScript("webtorrent", "/vendor/webtorrent.min.js"));
    await Promise.all(jobs);
    patchDashCompatibility();
    await loadMediaScript("dplayer", "/vendor/DPlayer.min.js");
  }

  function currentMediaTimeNow() {
    const book = rd.book;
    if (isAudioBook(book) && bookAudioEl) {
      if (rd.media.playing || (bookAudioEl.readyState >= 1 && isFinite(Number(bookAudioEl.duration)))) {
        const t = Number(bookAudioEl.currentTime);
        if (isFinite(t) && t >= 0) return t;
      }
      return Math.max(0, Number(rd.media.currentTime) || 0);
    }
    if (isVideoBook(book) && bookVideoPlayer && bookVideoPlayer.video) {
      const video = bookVideoPlayer.video;
      if (rd.media.playing || (video.readyState >= 1 && isFinite(Number(video.duration)))) {
        const t = Number(video.currentTime);
        if (isFinite(t) && t >= 0) return t;
      }
      return Math.max(0, Number(rd.media.currentTime) || 0);
    }
    return Math.max(0, Number(rd.media.currentTime) || 0);
  }

  function syncBookMediaTime() {
    if (!rd.book || !isMediaBook(rd.book)) return;
    const pos = Math.max(0, Math.floor(currentMediaTimeNow()));
    rd.media.currentTime = pos;
    rd.chapterPos = pos;
    rd.book.durChapterPos = pos;
  }

  function saveMediaLocalProgress() {
    if (!rd.book || !isMediaBook(rd.book)) return;
    const pos = Math.max(0, Math.floor(currentMediaTimeNow()));
    rd.media.currentTime = pos;
    rd.chapterPos = pos;
    rd.book.durChapterPos = pos;
    rd.book.durChapterIndex = rd.index;
    if (isVideoBook(rd.book)) {
      rd.book.durVolumeIndex = Math.max(0, Number(rd.media.videoVolumeIndex) || 0);
      rd.book.chapterInVolumeIndex = Math.max(0, Number(rd.media.videoEpisodeIndex) || 0);
    }
    const key = mediaProgressKey(rd.book);
    if (key) R.setCache(key, pos);
    try { R.saveBookToShelfCache(rd.book); } catch (e) {}
    if (R.store.readingBook && R.store.readingBook.bookUrl === rd.book.bookUrl) {
      const ch = rd.catalog[rd.index] || {};
      R.store.readingBook = Object.assign({}, R.store.readingBook, {
        index: rd.index, chapterIndex: rd.index, durChapterIndex: rd.index,
        durChapterPos: pos, durChapterTitle: ch.title || rd.book.durChapterTitle || "",
        durVolumeIndex: rd.book.durVolumeIndex, chapterInVolumeIndex: rd.book.chapterInVolumeIndex
      });
    }
  }

  function scheduleMediaLocalProgress() {
    if (mediaLocalSaveTimer) return;
    mediaLocalSaveTimer = setTimeout(function () {
      mediaLocalSaveTimer = null;
      saveMediaLocalProgress();
      if (rd.active) saveRecent();
    }, 500);
  }

  function mediaErrorDescription(error) {
    const code = error && Number(error.code);
    const map = {
      1: "播放被中止",
      2: "网络中断，媒体没有下载完整",
      3: "媒体解码失败（文件可能损坏）",
      4: "这个格式播放不了，或者地址失效了"
    };
    const what = map[code] || "媒体播放失败";
    return what + (error && error.message ? "（" + error.message + "）" : "");
  }

  function setMediaPlaybackError(message) {
    const msg = String(message || "媒体播放失败");
    rd.media.loading = false;
    rd.media.playing = false;
    rd.media.error = msg;
  }

  function destroyBookMedia() {
    mediaInitSeq++;
    if (mediaLocalSaveTimer) { clearTimeout(mediaLocalSaveTimer); mediaLocalSaveTimer = null; }
    if (mediaMathAbort) { try { mediaMathAbort.abort(); } catch (e) {} mediaMathAbort = null; }
    if (mediaVideoAbort) { try { mediaVideoAbort.abort(); } catch (e) {} mediaVideoAbort = null; }
    const audio = bookAudioEl;
    bookAudioEl = null;
    if (audio) {
      try { audio.pause(); } catch (e) {}
      try { audio.removeAttribute("src"); audio.load(); } catch (e) {}
    }
    const player = bookVideoPlayer;
    bookVideoPlayer = null;
    if (player) {
      try { player.pause(); } catch (e) {}
      try { player.destroy(); } catch (e) {}
    }
    const host = document.getElementById("reader-video-host");
    if (host) { try { host.innerHTML = ""; } catch (e) {} }
    if (mediaManifestUrl) {
      try { URL.revokeObjectURL(mediaManifestUrl); } catch (e) {}
      mediaManifestUrl = null;
    }
    rd.media.playing = false;
    rd.media.loading = false;
    rd.media.videoReady = false;
  }

  function attemptBookAudioPlay() {
    if (!bookAudioEl) return;
    rd.media.endHandled = false;
    rd.media.autoplayNext = true;
    try {
      const result = bookAudioEl.play();
      if (result && typeof result.catch === "function") {
        result.catch(function (err) {
          if (!err) return;
          if (err.name === "NotAllowedError") {
            rd.media.playing = false;
            rd.media.autoplayNext = false;
            return;
          }
          if (err.name === "AbortError") return;
          if (!rd.media.error) setMediaPlaybackError("音频播放失败：" + R.errText(err), true);
        });
      }
    } catch (e) {
      if (!rd.media.error) setMediaPlaybackError("音频播放失败：" + R.errText(e), true);
    }
  }

  function finishAudioChapterEnd() {
    if (rd.media.endHandled) return;
    rd.media.endHandled = true;
    rd.media.playing = false;
    saveMediaLocalProgress();
    rd.media.autoplayNext = true;
    nextChapter();
  }

  function initAudioPlayer(startPos, seq) {
    const audio = document.getElementById("reader-audio-el");
    if (!audio) {
      setTimeout(function () {
        if (seq === mediaInitSeq && rd.active && isAudioBook(rd.book) && !rd.loading) initAudioPlayer(startPos, seq);
      }, 40);
      return;
    }
    bookAudioEl = audio;
    const controller = new AbortController();
    mediaMathAbort = controller;
    const opts = { signal: controller.signal };
    let metaApplied = false;
    rd.media.endHandled = false;

    function applyDuration() {
      const duration = Number(audio.duration);
      if (!(audio.readyState >= 1 && isFinite(duration) && duration > 0)) return;
      const speed = ME.normalizePlaySpeed(rd.media.playSpeed);
      try {
        audio.defaultPlaybackRate = speed;
        audio.playbackRate = speed;
      } catch (e) {}
      rd.media.duration = Math.floor(duration);
      if (!metaApplied) {
        metaApplied = true;
        rd.media.loading = false;
        const target = ME.resolveAudioStartPosition({
          savedPosition: startPos,
          openCredits: rd.media.openCredits,
          duration: duration,
          durationKnown: true
        });
        if (target > 0) {
          try { audio.currentTime = target; } catch (e) {}
        }
        rd.media.currentTime = Math.floor(target);
        rd.media.scrubValue = Math.floor(target);
        rd.chapterPos = Math.floor(target);
        rd.book.durChapterPos = Math.floor(target);
        if (rd.media.autoplayNext) attemptBookAudioPlay();
        saveMediaLocalProgress();
      }
    }

    audio.addEventListener("loadedmetadata", applyDuration, opts);
    audio.addEventListener("durationchange", applyDuration, opts);
    audio.addEventListener("canplay", applyDuration, opts);
    audio.addEventListener("timeupdate", function () {
      const t = Number(audio.currentTime);
      if (!isFinite(t) || t < 0) return;
      if (!rd.media.scrubbing) rd.media.currentTime = Math.floor(t);
      if (ME.shouldSkipAudioEnd({
        currentTime: t,
        duration: Number(audio.duration),
        closeCredits: rd.media.closeCredits
      })) {
        try { audio.pause(); } catch (e) {}
        finishAudioChapterEnd();
        return;
      }
      scheduleMediaLocalProgress();
    }, opts);
    audio.addEventListener("play", function () {
      rd.media.endHandled = false;
      rd.media.playing = true;
      rd.media.autoplayNext = true;
      rd.media.error = "";
      scheduleMediaLocalProgress();
    }, opts);
    audio.addEventListener("pause", function () {
      rd.media.playing = false;
      if (!audio.ended && !rd.media.endHandled) rd.media.autoplayNext = false;
      if (rd.active && audio.currentTime > 0) saveProgressNow();
    }, opts);
    audio.addEventListener("ended", function () {
      finishAudioChapterEnd();
    }, opts);
    audio.addEventListener("seeked", function () {
      if (audio.seeking) return;
      const t = Number(audio.currentTime);
      if (isFinite(t) && t >= 0) rd.media.currentTime = Math.floor(t);
      saveMediaLocalProgress();
      scheduleSaveProgress();
    }, opts);
    audio.addEventListener("error", function () {
      const msg = "音频" + mediaErrorDescription(audio.error);
      rd.media.autoplayNext = false;
      setMediaPlaybackError(msg, true);
    }, opts);

    audio.preload = "preload";
    const audioSpeed = ME.normalizePlaySpeed(rd.media.playSpeed);
    audio.defaultPlaybackRate = audioSpeed;
    audio.playbackRate = audioSpeed;
    audio.volume = Math.max(0, Math.min(1, (Number(rd.media.volume) || 0) / 100));
    const src = resolveMediaUrl(rd.content);
    if (!src) {
      setMediaPlaybackError("本章没有音频地址", true);
      return;
    }
    audio.src = src;
    try { audio.load(); } catch (e) {}
    applyDuration();
  }

  async function initVideoPlayer(startPos, seq) {
    const raw = String(rd.content == null ? "" : rd.content).trim();
    if (!raw) {
      if (seq === mediaInitSeq) setMediaPlaybackError("本章没有视频地址", true);
      return;
    }
    const options = parseVideoOptions(raw);
    const quality = Array.isArray(options.video && options.video.quality)
      ? options.video.quality.map(function (item, index) {
        return { name: item.name || ("线路 " + (index + 1)), index: index };
      })
      : [];
    rd.media.videoQuality = quality;
    rd.media.videoQualityIndex = Math.max(
      0,
      Math.min(quality.length ? quality.length - 1 : 0, Number(options.video && options.video.defaultQuality) || 0)
    );
    try {
      await ensureVideoLibraries(options);
    } catch (e) {
      if (seq === mediaInitSeq) setMediaPlaybackError("视频播放器组件加载失败：" + R.errText(e), true);
      return;
    }
    if (seq !== mediaInitSeq || !rd.active || !isVideoBook(rd.book) || rd.loading) return;
    const host = document.getElementById("reader-video-host");
    if (!host) {
      setTimeout(function () {
        if (seq === mediaInitSeq && rd.active && isVideoBook(rd.book) && !rd.loading) initVideoPlayer(startPos, seq);
      }, 40);
      return;
    }
    if (!window.DPlayer) {
      setMediaPlaybackError("视频播放器没有正确加载", true);
      return;
    }
    try {
      const root = document.querySelector(".reader-root");
      let accent = "#d14b3e";
      try {
        const fromSkin = root && getComputedStyle(root).getPropertyValue("--accent").trim();
        if (fromSkin) accent = fromSkin;
      } catch (e) {}
      const playerOptions = Object.assign({ theme: accent }, options);
      if (playerOptions.__manifestXml) {
        try {
          if (mediaManifestUrl) URL.revokeObjectURL(mediaManifestUrl);
          mediaManifestUrl = URL.createObjectURL(new Blob(
            [playerOptions.__manifestXml],
            { type: "application/dash+xml" }
          ));
          playerOptions.video = Object.assign({}, playerOptions.video, { url: mediaManifestUrl, type: "dash" });
        } catch (e) {
          setMediaPlaybackError("DASH 清单解析失败：" + R.errText(e), true);
          return;
        }
        delete playerOptions.__manifestXml;
      }
      if (rd.media.danmakuItems.length) delete playerOptions.danmaku;
      playerOptions.container = host;
      playerOptions.preventClickToggle = true;
      playerOptions.autoplay = true;
      const player = new window.DPlayer(playerOptions);
      bookVideoPlayer = player;
      rd.media.videoReady = true;
      const video = player.video;
      let seekApplied = startPos <= 0;
      rd.media.endHandled = false;
      const videoSpeed = ME.normalizePlaySpeed(rd.media.playSpeed);
      try {
        if (typeof player.speed === "function") player.speed(videoSpeed);
      } catch (e) {}
      if (video) {
        try {
          video.defaultPlaybackRate = videoSpeed;
          video.playbackRate = videoSpeed;
        } catch (e) {}
      }
      try {
        const volume = Math.max(0, Math.min(1, (Number(rd.media.volume) || 0) / 100));
        if (typeof player.volume === "function") player.volume(volume, false, true);
        if (video) {
          video.volume = volume;
          video.muted = volume === 0;
        }
      } catch (e) {}
      if (typeof player.on === "function") {
        player.on("quality_end", function () {
          try {
            if (typeof player.speed === "function") player.speed(rd.media.playSpeed);
          } catch (e) {}
          if (video) {
            try {
              const speed = ME.normalizePlaySpeed(rd.media.playSpeed);
              video.defaultPlaybackRate = speed;
              video.playbackRate = speed;
            } catch (e) {}
          }
        });
      }

      function applyVideoDuration() {
        if (!video) return;
        const duration = Number(video.duration);
        if (!isFinite(duration) || duration <= 0) return;
        rd.media.duration = Math.floor(duration);
        if (!seekApplied && startPos > 0) {
          seekApplied = true;
          const target = Math.min(startPos, Math.max(0, duration - 0.05));
          try { video.currentTime = target; } catch (e) {}
          rd.media.currentTime = Math.floor(target);
          saveMediaLocalProgress();
        }
      }

      const videoAbort = new AbortController();
      mediaVideoAbort = videoAbort;
      const opts = { signal: videoAbort.signal };
      function dplayerIconLabel(button) {
        const cls = String(button && button.className || "");
        if (/dplayer-quality-icon/.test(cls)) return "画质";
        if (/dplayer-subtitle-icon/.test(cls)) return "字幕";
        if (/dplayer-setting-icon/.test(cls)) return "设置";
        if (/dplayer-volume-icon/.test(cls)) return "音量";
        if (/dplayer-play-icon|dplayer-mobile-play/.test(cls)) return video && !video.paused ? "暂停" : "播放";
        if (/dplayer-web-full-screen-icon/.test(cls)) return "网页全屏";
        if (/dplayer-full-icon/.test(cls)) return "全屏";
        if (/dplayer-screenshot-icon/.test(cls)) return "截图";
        if (/dplayer-comment-icon|dplayer-danmaku-icon/.test(cls)) return "弹幕";
        return "视频控件";
      }
      function labelDPlayerControls() {
        host.querySelectorAll("button").forEach(function (button) {
          if (button.getAttribute("aria-label") || String(button.textContent || "").trim()) return;
          const cls = String(button.className || "");
          button.setAttribute("aria-label", dplayerIconLabel(button));
          if (/dplayer-play-icon|dplayer-mobile-play/.test(cls)) {
            button.setAttribute("aria-pressed", video && !video.paused ? "true" : "false");
          }
        });
      }
      function updateDPlayerPlayAria() {
        const button = host.querySelector(".dplayer-play-icon");
        if (!button) return;
        const playing = !!(video && !video.paused);
        button.setAttribute("aria-label", playing ? "暂停" : "播放");
        button.setAttribute("aria-pressed", playing ? "true" : "false");
      }
      video.addEventListener("loadedmetadata", applyVideoDuration, opts);
      video.addEventListener("durationchange", applyVideoDuration, opts);
      video.addEventListener("canplay", function () {
        rd.media.loading = false;
        applyVideoDuration();
      }, opts);
      video.addEventListener("playing", function () {
        rd.media.loading = false;
        rd.media.playing = true;
        rd.media.autoplayNext = true;
        rd.media.error = "";
        try {
          const speed = ME.normalizePlaySpeed(rd.media.playSpeed);
          video.defaultPlaybackRate = speed;
          video.playbackRate = speed;
        } catch (e) {}
        updateDPlayerPlayAria();
      }, opts);
      video.addEventListener("play", function () {
        rd.media.endHandled = false;
        rd.media.playing = true;
        rd.media.autoplayNext = true;
        rd.media.error = "";
        updateDPlayerPlayAria();
      }, opts);
      video.addEventListener("pause", function () {
        rd.media.playing = false;
        if (!video.ended && !rd.media.endHandled) rd.media.autoplayNext = false;
        scheduleMediaLocalProgress();
        updateDPlayerPlayAria();
      }, opts);
      video.addEventListener("waiting", function () { rd.media.loading = true; }, opts);
      video.addEventListener("timeupdate", function () {
        const t = Number(video.currentTime);
        if (!isFinite(t) || t < 0) return;
        if (!rd.media.scrubbing) rd.media.currentTime = Math.floor(t);
        if (rd.media.danmakuItems.length && rd.media.showDanmaku) {
          rd.media.danmakuActive = ME.activeDanmaku(rd.media.danmakuItems, t, 4.5, 8);
        } else if (rd.media.danmakuActive.length) {
          rd.media.danmakuActive = [];
        }
        scheduleMediaLocalProgress();
      }, opts);
      video.addEventListener("ended", function () {
        if (rd.media.endHandled) return;
        rd.media.endHandled = true;
        rd.media.playing = false;
        saveMediaLocalProgress();
        updateDPlayerPlayAria();
        rd.media.autoplayNext = true;
        mediaMoveVideoBy(1);
      }, opts);
      video.addEventListener("volumechange", function () {
        const volume = Math.round((video.muted ? 0 : Number(video.volume) || 0) * 100);
        const bounded = Math.max(0, Math.min(100, volume));
        if (bounded !== Number(rd.media.volume)) {
          rd.media.volume = bounded;
          window.audioVolume = bounded;
          R.setCache("audioVolume", bounded);
        }
      }, opts);
      video.addEventListener("error", function () {
        setMediaPlaybackError("视频加载失败：" + mediaErrorDescription(video.error), true);
      }, opts);
      labelDPlayerControls();
      updateDPlayerPlayAria();
      applyVideoDuration();
    } catch (e) {
      if (seq !== mediaInitSeq) return;
      setMediaPlaybackError("视频播放器初始化失败：" + R.errText(e), true);
    }
  }

  function initBookMedia() {
    destroyBookMedia();
    if (!rd.active || !rd.book || rd.loading || rd.error || !isMediaBook(rd.book)) return;
    const startPos = Math.max(0, Number(pendingMediaSeek) || 0);
    pendingMediaSeek = 0;
    rd.media.currentTime = Math.floor(startPos);
    rd.media.duration = 0;
    rd.media.playing = false;
    rd.media.error = "";
    rd.media.loading = true;
    rd.media.videoReady = false;
    rd.media.scrubbing = false;
    rd.media.scrubValue = Math.floor(startPos);
    rd.media.endHandled = false;
    rd.media.danmakuActive = [];
    const seq = ++mediaInitSeq;
    if (isAudioBook(rd.book)) initAudioPlayer(startPos, seq);
    else if (isVideoBook(rd.book)) initVideoPlayer(startPos, seq);
  }

  function toggleBookAudio() {
    if (!bookAudioEl) return;
    if (bookAudioEl.paused) attemptBookAudioPlay();
    else bookAudioEl.pause();
  }

  function seekBookMedia(value) {
    let target = Number(value);
    if (!isFinite(target)) return;
    target = Math.max(0, target);
    if (isAudioBook(rd.book) && bookAudioEl) {
      const duration = Number(bookAudioEl.duration);
      if (isFinite(duration) && duration > 0) target = Math.min(target, duration);
      try { bookAudioEl.currentTime = target; } catch (e) {}
      rd.media.currentTime = Math.floor(target);
      saveMediaLocalProgress();
      scheduleSaveProgress();
      return;
    }
    if (isVideoBook(rd.book) && bookVideoPlayer) {
      const video = bookVideoPlayer.video;
      const duration = video ? Number(video.duration) : 0;
      if (isFinite(duration) && duration > 0) target = Math.min(target, duration);
      try { bookVideoPlayer.seek(target); } catch (e) {}
      rd.media.currentTime = Math.floor(target);
      saveMediaLocalProgress();
      scheduleSaveProgress();
    }
  }

  function mediaSeekBy(delta) {
    seekBookMedia(currentMediaTimeNow() + (Number(delta) || 0));
  }

  function onMediaScrubInput(ev) {
    const value = Math.max(0, Number(ev && ev.target && ev.target.value) || 0);
    rd.media.scrubbing = true;
    rd.media.scrubValue = value;
    rd.media.currentTime = value;
  }

  function onMediaScrubCommit(ev) {
    const value = Math.max(0, Number(ev && ev.target && ev.target.value) || 0);
    rd.media.scrubbing = false;
    rd.media.scrubValue = value;
    rd.media.currentTime = value;
    seekBookMedia(value);
  }

  function setMediaVolume(value) {
    let volume = Number(value);
    if (!isFinite(volume)) volume = 100;
    volume = Math.max(0, Math.min(100, Math.round(volume)));
    rd.media.volume = volume;
    window.audioVolume = volume;
    R.setCache("audioVolume", volume);
    if (bookAudioEl) {
      try {
        bookAudioEl.volume = volume / 100;
        if (volume > 0) bookAudioEl.muted = false;
      } catch (e) {}
    }
    if (bookVideoPlayer && bookVideoPlayer.video) {
      try {
        if (typeof bookVideoPlayer.volume === "function") {
          bookVideoPlayer.volume(volume / 100, false, true);
        }
        bookVideoPlayer.video.volume = volume / 100;
        bookVideoPlayer.video.muted = volume === 0;
      } catch (e) {}
    }
  }

  function toggleMediaMute() {
    setMediaVolume(Number(rd.media.volume) > 0 ? 0 : 100);
  }

  function mediaPrevChapter() {
    rd.media.autoplayNext = true;
    prevChapter();
  }

  function mediaNextChapter() {
    rd.media.autoplayNext = true;
    nextChapter();
  }

  function retryBookMedia() {
    const retryIndex = rd.error && mediaRetryIndex >= 0 ? mediaRetryIndex : rd.index;
    const keepPos = rd.error && mediaRetryIndex >= 0 ? 0 : Math.max(0, Math.floor(currentMediaTimeNow()));
    if (R.dismissNotice) R.dismissNotice();
    rd.media.error = "";
    rd.error = "";
    mediaRetryIndex = -1;
    rd.pendingPos = keepPos;
    getContent(retryIndex, true);
  }

  function onMediaCoverError() {
    rd.media.coverFailed = true;
  }

  /* ---------- 翻页/滚动/点击 ---------- */
  function pageStep(dir) {
    if (isMediaBook(rd.book)) return;
    const pg = scroller();
    if (!pg) return;
    if (rd.slide) {
      if (dir > 0) {
        if (rd.page < rd.totalPages) { rd.page++; applyPage(); }
        else nextChapter();
      } else {
        if (rd.page > 1) { rd.page--; applyPage(); }
        else prevChapter();
      }
    } else {
      const nearTop = pg.scrollTop <= 4;
      const nearBottom = pg.scrollTop + pg.clientHeight >= pg.scrollHeight - 6;
      if (rd.scrollRead) {
        if (dir > 0) {
          if (nearBottom) {
            appendNextScrollChapter().then(function (ok) {
              if (ok && rd.autoReading === false) pg.scrollBy({ top: Math.round(pg.clientHeight * 0.85), behavior: "smooth" });
              else if (!ok && rd.scrollNextFailedIndex < 0) {
                if (rd.chapterWindow.length && rd.chapterWindow[rd.chapterWindow.length - 1].index >= rd.catalog.length - 1) R.toast("已经读到最后一章了", "info");
              }
            }).catch(function () {});
          } else {
            pg.scrollBy({ top: Math.round(pg.clientHeight * 0.85), behavior: "smooth" });
          }
        } else {
          if (nearTop && rd.scrollStartIndex > 0) prevChapter();
          else pg.scrollBy({ top: -Math.round(pg.clientHeight * 0.85), behavior: "smooth" });
        }
        scheduleSaveProgress();
        return;
      }
      if (dir > 0) {
        if (nearBottom) nextChapter();
        else pg.scrollBy({ top: Math.round(pg.clientHeight * 0.85), behavior: "smooth" });
      } else {
        if (nearTop) prevChapter();
        else pg.scrollBy({ top: -Math.round(pg.clientHeight * 0.85), behavior: "smooth" });
      }
      scheduleSaveProgress();
    }
  }
  const nextPage = () => pageStep(1);
  const prevPage = () => pageStep(-1);
  function nearChapterBottom(threshold) {
    const pg = scroller();
    if (!pg) return false;
    return pg.scrollTop + pg.clientHeight >= pg.scrollHeight - Math.max(0, Number(threshold) || 0);
  }
  function scrollPageHalf(dir) {
    if (isMediaBook(rd.book) || rd.slide) return false;
    const pg = scroller(); if (!pg) return false;
    if (nearChapterBottom(10)) {
      rd.page = 1;
      if (dir > 0) nextChapter(); else prevChapter();
      return true;
    }
    pg.scrollBy({ top: dir * Math.round(pg.clientHeight * 0.5), behavior: "smooth" });
    scheduleSaveProgress();
    return true;
  }

  let scrollTick = null, lastScrollTop = 0;
  function onScroll() {
    if (isMediaBook(rd.book)) return;
    if (rd.editing) suppressScrollAppendUntil = Math.max(suppressScrollAppendUntil, Date.now() + 500);
    if (pendingScrollTarget !== null) {
      const pg = scroller();
      const currentTop = pg ? pg.scrollTop : 0;
      const isProgrammatic = ignoredScrollTop !== null && Math.abs(currentTop - ignoredScrollTop) <= 1;
      if (!isProgrammatic) pendingScrollTarget = null;
    }
    if (scrollTick) return;
    scrollTick = setTimeout(() => {
      scrollTick = null;
      const pg = scroller();
      if (!pg || isMediaBook(rd.book)) return;
      const scrollTop = pg.scrollTop;
      if (rd.scrollRead) {
        updateVisibleScrollChapter({ updatePos: false });
        rd.chapterPos = currentContinuousPosition(rd.index);
        const lastRendered = rd.chapterWindow.length ? rd.chapterWindow[rd.chapterWindow.length - 1].index : -1;
        const remaining = pg.scrollHeight - scrollTop - pg.clientHeight;
        const snappedToTop = lastScrollTop > 0 && scrollTop === 0;
        const isProgrammatic = ignoredScrollTop !== null && Math.abs(scrollTop - ignoredScrollTop) <= 1;
        if (isProgrammatic) ignoredScrollTop = null;
        if (!isProgrammatic && !snappedToTop && !rd.loading && !rd.editing && Date.now() >= suppressScrollAppendUntil &&
            remaining <= Math.max(320, pg.clientHeight * 1.8) &&
            lastRendered < rd.catalog.length - 1 && rd.scrollNextFailedIndex !== lastRendered + 1) {
          appendNextScrollChapter().catch(function () {});
        }
      } else {
        rd.chapterPos = scrollTop;
      }
      lastScrollTop = scrollTop;
      scheduleSaveProgress(260);
    }, 120);
  }

  let suppressReaderClickUntil = 0;
  function isReaderControlTarget(ev) {
    if (!ev) return false;
    const selector = "button,input,select,textarea,a,label,audio,video,.dplayer,.reader-pager,.sel-pop";
    const target = ev.target;
    if (target && target.closest && target.closest(selector)) return true;
    const path = typeof ev.composedPath === "function" ? ev.composedPath() : [];
    return path.some(function (node) {
      return node && node.nodeType === 1 && typeof node.matches === "function" && node.matches(selector);
    });
  }
  function onReaderClick(ev) {
    if (!ev || isReaderControlTarget(ev)) return;
    if (rd.editing) return;
    if (isMediaBook(rd.book)) {
      if (rd.showMenu) { rd.showMenu = false; return; }
      rd.showChrome = !rd.showChrome;
      return;
    }
    if (rd.selection.show) { rd.selection.show = false; return; }
    if (rd.showMenu) { rd.showMenu = false; return; }
    if (Date.now() < suppressReaderClickUntil) {
      suppressReaderClickUntil = 0;
      return;
    }
    const sel = window.getSelection ? String(window.getSelection().toString() || "").trim() : "";
    if (sel) {
      suppressReaderClickUntil = Date.now() + 400;
      return;
    }
    if (rd.autoReading) { rd.showChrome = !rd.showChrome; return; }
    const W = Math.max(1, Number(window.innerWidth) || 1);
    const H = Math.max(1, Number(window.innerHeight) || 1);
    const x = Number(ev.clientX), y = Number(ev.clientY);
    if (!isFinite(x) || !isFinite(y)) return;
    const midX = W / 2, midY = H / 2, a = W * 0.2, u = H * 0.2;
    /* 原版中心区：|x - midX| <= 0.2W 且 |y - midY| <= 0.2H，仅开关工具栏。 */
    if (Math.abs(y - midY) <= u && Math.abs(x - midX) <= a) {
      if (!rd.speak.open) rd.showChrome = !rd.showChrome;
      return;
    }
    const mode = cp().clickMethod || "自动";
    if (mode === "下一页") {
      rd.showChrome = false;
      nextPage();
      return;
    }
    if (mode === "不翻页") {
      rd.showChrome = !rd.showChrome;
      return;
    }
    if (mode === "固定模式") {
      /* 严格保持原版 3.2.14 的条件顺序与边界。 */
      if (y < midY - u || (y > midY - u && x < midX - a)) {
        rd.showChrome = false;
        prevPage();
      } else if (y > midY + u || (y < midY + u && x > midX + a)) {
        rd.showChrome = false;
        nextPage();
      }
      return;
    }
    if (rd.slide) {
      if (x > midX) { rd.showChrome = false; nextPage(); }
      else if (x < midX) { rd.showChrome = false; prevPage(); }
    } else {
      if (y > midY) { rd.showChrome = false; nextPage(); }
      else if (y < midY) { rd.showChrome = false; prevPage(); }
    }
  }

  /* ---------- 编辑正文 ---------- */
  function toggleEditContent() {
    rd.showMenu = false;
    if (isMediaBook(rd.book)) return;
    if (rd.loading) return;
    if (rd.editing) { saveEdit(); return; }
    if (isEpubBook(rd.book)) { R.toast("EPUB 暂不支持直接编辑正文", "info"); return; }
    if (isCbzBook(rd.book) || isPdfBook(rd.book)) return;
    suppressScrollAppendUntil = Date.now() + 600;
    rd.showChrome = true;
    rd.editing = true;
    rd.editText = rd.content;
  }
  function cancelEdit() {
    suppressScrollAppendUntil = Date.now() + 500;
    rd.editing = false;
    rd.editText = "";
  }
  async function saveEdit() {
    if (!rd.book) return;
    const ok = await R.confirm({ title: "保存章节内容", message: "确认保存修改后的章节内容吗？", confirmText: "保存" });
    if (!ok) return;
    const text = rd.editText;
    try {
      await R.http.post("/saveBookContent", { url: rd.book.bookUrl, index: rd.index, content: text }, {}, { silent: true });
      rd.rawOriginal = text;
      rd.content = text;
      rd.contentHtml = renderHtml(text, -1);
      if (rd.scrollRead) {
        const item = windowItemAt(rd.index);
        if (item) {
          item.raw = text;
          item.content = filterContent(text);
          item.html = renderHtml(item.content, -1);
          item.error = false;
          item.errorMsg = "";
          rd.rawOriginal = item.raw;
          rd.content = item.content;
          rd.contentHtml = item.html;
        }
      }
      rd.editing = false;
      suppressScrollAppendUntil = Date.now() + 600;
      cacheDel(rd.book.bookUrl, rd.index);
      await browserCacheRemove(rd.book, rd.index);
      if (rd.scrollRead) { await nextTick(); computePages(); }
      R.toast("保存成功！注意：刷新章节内容将会失效", "success");
    } catch (e) { R.toast("保存失败：" + R.errText(e), "error"); }
  }
  function canReadOriginalBook(b) {
    if (!b || isMediaBook(b) || isEpubBook(b) || isCbzBook(b)) return false;
    if (isPdfBook(b)) return !!(b.originName || b.bookUrl);
    const origin = String(b.origin || "");
    const url = String(b.bookUrl || "").replace(/\\/g, "/");
    const local = origin === "loc_book" || /^(?:storage\/|\/?assets\/|\/?book-assets\/|localStore|webdav)/i.test(url);
    if (local) return false;
    const cur = (rd.catalog || [])[rd.index] || {};
    return !!(url || cur.url);
  }
  function canEditRawBook(b) {
    return !!b && !isMediaBook(b) && !isEpubBook(b) && !isCbzBook(b) && !isPdfBook(b);
  }
  function openOriginalTarget(target) {
    let url = String(target || "").trim();
    if (!url) { R.toast("这本书没有可打开的原文地址", "info"); return; }
    try {
      const resolved = new URL(url, location.href);
      if (resolved.protocol !== "http:" && resolved.protocol !== "https:") throw new Error("unsafe");
      url = resolved.href;
    } catch (e) {
      R.toast("原文地址无效，已阻止打开", "error");
      return;
    }
    window.open(url, "_blank");
  }
  /* 原版行为：PDF 打开原始 PDF；本地 Store/WebDAV 走下载地址，普通远端书打开源站章节。 */
  function readOriginal() {
    rd.showMenu = false;
    if (!canReadOriginalBook(rd.book)) return;
    const b = rd.book || {};
    const originName = String(b.originName || "");
    if (isPdfBook(b)) {
      let target = "";
      if (/localStore|webdav/i.test(originName)) {
        target = R.apiUrl("/file/download") + "?" + R.buildQuery({
          home: /localStore/i.test(originName) ? "__LOCAL_STORE__" : "__WEBDAV__",
          path: originName.replace(/^.*(localStore|webdav)/g, ""),
          stream: 1,
          accessToken: R.store.token || ""
        });
      } else if (b.bookUrl) {
        /* 原版规则：非 localStore/WebDAV 的 PDF 把 storage/data 映射为 book-assets（绝对 URL 同样适用）。 */
        let raw = String(b.bookUrl || "").replace(/\\/g, "/").replace("storage/data", "book-assets");
        if (/^https?:\/\//i.test(raw)) {
          target = raw;
        } else {
          let pathName = raw;
          if (/^\/?storage\/data\//i.test(pathName)) pathName = "/book-assets/" + pathName.replace(/^\/?storage\/data\//i, "");
          else if (/^\/?book-assets\//i.test(pathName)) pathName = "/" + pathName.replace(/^\/+/, "");
          else if (/^\/?assets\//i.test(pathName)) pathName = "/" + pathName.replace(/^\/+/, "");
          else if (!pathName.startsWith("/")) pathName = "/" + pathName;
          pathName = pathName.replace(/\/+$/, "");
          if (!/\/index\.pdf$/i.test(pathName)) pathName += "/index.pdf";
          target = R.apiRoot().replace(/\/+$/, "") + pathName;
        }
      }
      openOriginalTarget(target);
      return;
    }
    const cur = (rd.catalog || [])[rd.index] || {};
    let target = "";
    try {
      if (cur.url) target = new URL(cur.url, cur.baseUrl || b.bookUrl || location.href).href;
      else target = b.bookUrl || "";
    } catch (e) {
      target = b.bookUrl || "";
    }
    openOriginalTarget(target);
  }
  /* 保留升级前“查看原始正文”的本地编辑/审阅能力 */
  function readRawContent() {
    rd.showMenu = false;
    if (!canEditRawBook(rd.book)) return;
    R.openEditor("查看原始正文 · " + chapterTitle.value, rd.rawOriginal || rd.content || "", null, null, { jsonMode: false });
  }

  /* ---------- 自动阅读 ---------- */
  let autoTimer = null;
  function stopAutoReading(silent) {
    rd.autoReading = false;
    if (autoTimer) { clearTimeout(autoTimer); autoTimer = null; }
    if (!silent) R.toast("已停止自动阅读", "info");
  }
  function tickAuto() {
    if (!rd.autoReading) return;
    const pg = scroller();
    if (!pg) { stopAutoReading(); return; }
    const c = cp();
    if (rd.slide) {
      const delay = Math.max(250, Number(c.autoReadingLineTime) || 1000);
      if (rd.page < rd.totalPages) {
        rd.page++;
        applyPage();
      } else if (rd.index < rd.catalog.length - 1) {
        speechAwaitChapter = false;
        getContent(rd.index + 1, false).then(function () {
          if (rd.autoReading) autoTimer = setTimeout(tickAuto, Math.max(300, delay));
        });
        return;
      } else {
        stopAutoReading();
        R.toast("已经读到最后一章了", "info");
        return;
      }
      autoTimer = setTimeout(tickAuto, delay);
      return;
    }
    const nearEnd = pg.scrollTop + pg.clientHeight >= pg.scrollHeight - 4;
    if (rd.scrollRead) {
      if (nearEnd) {
        if (rd.scrollLoadingNext) { autoTimer = setTimeout(tickAuto, 160); return; }
        const lastRendered = rd.chapterWindow.length ? rd.chapterWindow[rd.chapterWindow.length - 1].index : -1;
        if (lastRendered < rd.catalog.length - 1) {
          appendNextScrollChapter().then(function (ok) {
            if (!rd.autoReading) return;
            if (ok) autoTimer = setTimeout(tickAuto, 220);
            else if (rd.scrollNextError) { stopAutoReading(true); R.toast("加载下一章失败，自动阅读已停止", "error"); }
            else { stopAutoReading(); R.toast("已经读到最后一章了", "info"); }
          }).catch(function () { stopAutoReading(true); });
        } else {
          stopAutoReading();
          R.toast("已经读到最后一章了", "info");
        }
        return;
      }
    } else if (nearEnd) {
      if (rd.index < rd.catalog.length - 1) {
        speechAwaitChapter = false;
        getContent(rd.index + 1, false).then(function () {
          if (rd.autoReading) autoTimer = setTimeout(tickAuto, 300);
        });
      } else {
        stopAutoReading();
        R.toast("已经读到最后一章了", "info");
      }
      return;
    }
    const byLine = c.autoReadingMethod === "按行";
    const step = byLine ? Math.max(18, (Number(c.fontSize) || 18) * 1.6) : Math.max(1, Number(c.autoReadingPixel) || 10);
    pg.scrollBy(0, step);
    scheduleSaveProgress();
    autoTimer = setTimeout(tickAuto, byLine ? Math.max(150, Number(c.autoReadingLineTime) || 1000) : 90);
  }
  function toggleAutoReading() {
    rd.showMenu = false;
    if (isMediaBook(rd.book)) return;
    if (rd.autoReading) { stopAutoReading(); return; }
    rd.autoReading = true;
    rd.showChrome = false;
    tickAuto();
  }

  /* ---------- 缓存章节 ---------- */
  async function cacheChapters(count) {
    if (isMediaBook(rd.book)) return;
    if (!rd.book || rd.cacheTask.running) return;
    const start = rd.index + 1;
    const total = Math.max(0, Math.min(rd.catalog.length - start, count === "all" ? rd.catalog.length : Number(count) || 0));
    if (total <= 0) { R.toast("后面没有可缓存的章节了", "info"); return; }
    abortController("cache");
    const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
    cacheAbort = controller;
    const task = { running: true, done: 0, total: total, cancel: false, label: count === "all" ? "全部" : String(count) };
    rd.cacheTask = task;
    let okCount = 0;
    for (let i = start; i < rd.catalog.length && okCount < total; i++) {
      if (task.cancel || rd.cacheTask !== task) break;
      if (typeof cacheGet(rd.book.bookUrl, i) === "string") { okCount++; task.done = okCount; continue; }
      const cached = await browserCacheGet(rd.book, i);
      if (task.cancel || rd.cacheTask !== task) break;
      if (cached !== null) {
        cachePut(rd.book.bookUrl, i, cached);
        okCount++;
        task.done = okCount;
        continue;
      }
      try {
        /* cache=1 让后端不要把这些预取请求写进阅读进度 */
        const res = await R.http.post("/getBookContent", { url: rd.book.bookUrl, index: i, cache: 1 }, {}, {
          timeout: 30000, silent: true, retry: false, signal: controller ? controller.signal : undefined
        });
        if (task.cancel || rd.cacheTask !== task) break;
        let raw = res.data === undefined || res.data === null ? "" : res.data;
        if (typeof raw !== "string") raw = JSON.stringify(raw);
        cachePut(rd.book.bookUrl, i, raw);
        await browserCachePut(rd.book, i, res);
        okCount++;
        task.done = okCount;
      } catch (e) {
        if ((e && (e.isAbort || e.name === "AbortError")) || task.cancel || rd.cacheTask !== task) break;
        /* 失败跳过，避免卡住整个任务 */
      }
      await R.sleep(40);
    }
    if (cacheAbort === controller) cacheAbort = null;
    const canceled = task.cancel;
    task.running = false;
    if (rd.cacheTask === task) {
      R.toast(canceled ? "已停止缓存，共缓存 " + okCount + " 章" : "已缓存后面 " + okCount + " 章", canceled ? "info" : "success");
    }
  }
  function cancelCaching() {
    rd.cacheTask.cancel = true;
    abortController("cache");
  }

  /* ---------- 划词操作 ---------- */
  function closeSelection() {
    rd.selection.show = false; rd.selection.text = "";
  }
  function onSelectionEnd() {
    if (isMediaBook(rd.book)) return;
    if (rd.editing || rd.loading) return;
    setTimeout(() => {
      let text = "";
      try {
        const sel = window.getSelection();
        text = sel ? String(sel.toString() || "").trim() : "";
      } catch (e) { text = ""; }
      if (!text || text.length > 3000) return;
      suppressReaderClickUntil = Math.max(suppressReaderClickUntil, Date.now() + 400);
      const action = cp().selectionAction;
      if (action === "忽略" || action === "关闭") return;
      let x = 60, y = 120;
      try {
        const sel = window.getSelection();
        if (sel.rangeCount) {
          const rect = sel.getRangeAt(0).getBoundingClientRect();
          x = Math.max(8, Math.min(window.innerWidth - 230, rect.left));
          y = Math.max(60, Math.min(window.innerHeight - 120, rect.bottom + 8));
        }
      } catch (e) {}
      rd.selection.text = text;
      rd.selection.x = x; rd.selection.y = y;
      rd.selection.show = true;
    }, 10);
  }
  async function selectionAddRule() {
    const text = rd.selection.text;
    closeSelection();
    if (!text) return;
    const ok = await R.confirm({ title: "添加过滤规则", message: "把选中的文字加入替换规则（替换为空），仅对本书生效？\n\n" + text.slice(0, 80), confirmText: "添加" });
    if (!ok) return;
    try {
      await R.http.post("/saveReplaceRule", { name: "文本替换", pattern: text, replacement: "", scope: rd.book.name + ";" + rd.book.bookUrl, isRegex: false, isEnabled: true }, {}, { silent: true });
      await R.loadReplaceRules(true);
      R.toast("已添加过滤规则", "success");
      if (rd.scrollRead) {
        rebuildWindowContent();
      } else {
        rd.content = filterContent(rd.rawOriginal);
        rd.contentHtml = renderHtml(rd.content, -1);
      }
      await nextTick(); computePages();
    } catch (e) { R.toast("添加过滤规则失败：" + R.errText(e), "error"); }
  }
  function selectionAddBookmark() {
    const text = rd.selection.text;
    closeSelection();
    if (!text) return;
    if (rd.scrollRead) updateVisibleScrollChapter({ updatePos: false });
    const bm = {
      bookName: rd.book.name, bookAuthor: rd.book.author || "", chapterIndex: rd.index,
      chapterPos: currentChapterPosition(),
      chapterName: chapterTitle.value, bookText: text.slice(0, 300), content: ""
    };
    addBookmarkWith(bm);
  }
  function addBookmarkWith(bm) {
    if (typeof R.openBookmarkForm === "function") R.openBookmarkForm(bm, true);
    else R.toast("书签模块未加载", "error");
  }
  function currentParagraphIndex() {
    const paras = paragraphs();
    if (!paras.length) return 0;
    const pg = scroller();
    if (!pg) return 0;
    if (rd.slide) return Math.min(paras.length - 1, Math.floor((rd.page - 1) / Math.max(1, rd.totalPages) * paras.length));
    if (rd.scrollRead) {
      updateVisibleScrollChapter({ updatePos: false });
      const sec = scrollChapterEl(rd.index);
      if (!sec) return 0;
      const pgRect = pg.getBoundingClientRect();
      const line = pgRect.top + Math.min(72, Math.max(36, pg.clientHeight * 0.1));
      const nodes = sec.querySelectorAll(".reader-content .rd-p, .reader-content p, .reader-content h1, .reader-content h2, .reader-content h3, .reader-content h4");
      let fallback = 0;
      for (let i = 0; i < nodes.length; i++) {
        const rawPi = nodes[i].getAttribute("data-pi");
        const idx = rawPi !== null ? Number(rawPi) : i;
        if (isFinite(idx)) fallback = idx;
        if (nodes[i].getBoundingClientRect().bottom > line + 0.5) return Math.max(0, Math.min(paras.length - 1, isFinite(idx) ? idx : i));
      }
      return Math.max(0, Math.min(paras.length - 1, fallback));
    }
    const max = Math.max(1, pg.scrollHeight - pg.clientHeight);
    return Math.min(paras.length - 1, Math.floor((pg.scrollTop / max) * paras.length));
  }
  function addBookmark() {
    if (isMediaBook(rd.book)) return;
    const paras = paragraphs();
    if (!paras.length) { R.toast("当前章节没有可添加书签的内容", "info"); return; }
    const pidx = currentParagraphIndex();
    const text = paras.slice(pidx, pidx + 3).join("\n").slice(0, 300);
    if (rd.scrollRead) updateVisibleScrollChapter({ updatePos: false });
    const bm = {
      bookName: rd.book.name, bookAuthor: rd.book.author || "", chapterIndex: rd.index,
      chapterPos: currentChapterPosition(),
      chapterName: chapterTitle.value, bookText: text, content: ""
    };
    addBookmarkWith(bm);
  }

  /* ---------- 朗读 ---------- */
  let currentUtter = null, currentAudio = null, currentAudioBlobUrl = "", currentTTSCacheKey = "";
  let speechActive = false, speechPaused = false, speechTimer = null, speechAwaitChapter = false, speechPlaySeq = 0;
  const ttsPrefetching = new Set();
  const voices = reactive({ list: [] });
  R.readerVoices = voices;
  function refreshVoices() {
    try {
      if (!window.speechSynthesis) { voices.list = []; return; }
      const all = window.speechSynthesis.getVoices() || [];
      const zh = all.filter(v => /^zh/i.test(v.lang || "") || /chinese|中文|普通话/i.test(v.name || ""));
      voices.list = (zh.length ? zh : Array.from(all)).map(v => ({ name: v.name, label: v.name + (v.lang ? " (" + v.lang + ")" : "") }));
    } catch (e) { voices.list = []; }
  }
  function revokeAudioBlobUrl() {
    if (!currentAudioBlobUrl) return;
    try { URL.revokeObjectURL(currentAudioBlobUrl); } catch (e) {}
    currentAudioBlobUrl = "";
  }
  function stopMedia() {
    speechPlaySeq++;
    try { if (window.speechSynthesis) window.speechSynthesis.cancel(); } catch (e) {}
    const a = currentAudio;
    currentAudio = null; currentUtter = null;
    if (a) { try { a.pause(); a.src = ""; } catch (e) {} }
    revokeAudioBlobUrl();
  }
  function stopSpeech(silent, keepOpen) {
    speechActive = false; speechPaused = false; rd.speak.playing = false;
    if (!keepOpen) rd.speak.open = false;
    speechAwaitChapter = false; currentTTSCacheKey = "";
    stopMedia();
    if (speechTimer) { clearTimeout(speechTimer); speechTimer = null; }
    if (!silent) reRender();
  }
  function startSpeechTimer() {
    if (speechTimer) { clearTimeout(speechTimer); speechTimer = null; }
    const m = Number(rd.speak.minutes) || 0;
    if (m > 0 && speechActive) {
      speechTimer = setTimeout(() => { stopSpeech(false, true); R.toast("定时关闭朗读", "info"); }, m * 60000);
    }
  }
  function scrollParaIntoView(i) {
    try {
      const base = rd.scrollRead ? '.reader-chapter[data-index="' + rd.index + '"] ' : '';
      const el = document.querySelector(base + '.rd-p[data-pi="' + i + '"]');
      if (!el) return;
      if (rd.slide) {
        if (rd.pageHeight) { rd.page = Math.min(rd.totalPages, Math.floor(el.offsetTop / rd.pageHeight) + 1); }
        return;
      }
      if (rd.scrollRead) {
        const pg = scroller();
        if (pg) {
          const pgRect = pg.getBoundingClientRect();
          const elRect = el.getBoundingClientRect();
          const top = Math.max(0, pg.scrollTop + elRect.top - pgRect.top - Math.min(150, pg.clientHeight * 0.22));
          try { pg.scrollTo({ top: top, behavior: "smooth" }); } catch (e) { pg.scrollTop = top; }
          updateVisibleScrollChapter({ updatePos: false });
          rd.chapterPos = currentContinuousPosition(rd.index);
          scheduleSaveProgress();
        }
        return;
      }
      if (el && el.scrollIntoView) el.scrollIntoView({ block: "center", behavior: "smooth" });
    } catch (e) {}
  }
  function buildTTSConfig(text) {
    const cfg = R.store.speechVoiceConfig || {};
    const type = cfg.ttsType || "local";
    let pitch = Number(cfg.speechPitch) || 1;
    let rate = Number(cfg.speechRate) || 1;
    if (type === "textToSpeechCn") {
      pitch = parseInt(50 * (pitch - 1), 10);
      rate = parseInt(200 * (rate - 1), 10);
    } else if (type === "edge") {
      pitch = parseInt(50 * (pitch - 1), 10);
    }
    const config = {
      text: String(text || ""),
      type: type,
      voice: cfg.voiceName || "",
      pitch: String(pitch),
      rate: String(rate),
      accessToken: R.store.token || ""
    };
    const cacheText = "" + config.text + config.type + config.voice + config.pitch + config.rate;
    const book = rd.book || {};
    return {
      config: config,
      cacheKey: "localCache@ttsData@" + (book.name || "") + "_" + (book.author || "") + "@" + R.legacyMD5(cacheText)
    };
  }
  async function base64ToAudioUrl(base64) {
    const clean = String(base64 || "").replace(/^data:[^,]*,/, "");
    if (!clean) return "";
    let binary;
    try { binary = window.atob(clean); } catch (e) { return ""; }
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
    const blob = new Blob([bytes], { type: "audio/mpeg" });
    if (/iPhone|iPad/i.test(window.navigator.userAgent || "")) {
      return new Promise(function (resolve) {
        try {
          const reader = new FileReader();
          reader.onload = function () { resolve(String(reader.result || "")); };
          reader.onerror = function () { resolve(""); };
          reader.readAsDataURL(blob);
        } catch (e) { resolve(""); }
      });
    }
    try {
      return URL.createObjectURL(blob);
    } catch (e) { return ""; }
  }
  async function getCachedTTSAudioURL(cacheKey) {
    try {
      const raw = await R.cacheStore.get(cacheKey);
      const base64 = typeof raw === "string" ? raw : (raw && typeof raw.data === "string" ? raw.data : "");
      return base64 ? await base64ToAudioUrl(base64) : "";
    } catch (e) { return ""; }
  }
  async function cacheNextParagraphTTSAudio(baseIndex, distance) {
    const paras = paragraphs();
    let idx = baseIndex + distance;
    while (idx < paras.length && R.tts && typeof R.tts.isOnlyWhitespace === "function" && R.tts.isOnlyWhitespace(paras[idx])) idx++;
    if (idx >= paras.length) return;
    const text = String(paras[idx] || "").trim();
    if (!text) return;
    const bundle = buildTTSConfig(text);
    if (ttsPrefetching.has(bundle.cacheKey)) return;
    ttsPrefetching.add(bundle.cacheKey);
    try {
      const existing = await R.cacheStore.get(bundle.cacheKey);
      if (existing) return;
      const res = await R.http.post(
        "/book/tts",
        Object.assign({}, bundle.config, { base64: "1" }),
        {},
        { timeout: 60000, silent: true, retry: false }
      );
      if (res && res.isSuccess && typeof res.data === "string" && res.data) {
        await R.cacheStore.set(bundle.cacheKey, res.data);
      }
    } catch (e) {
      /* 预缓存失败不影响当前段朗读 */
    } finally {
      ttsPrefetching.delete(bundle.cacheKey);
    }
  }
  function prefetchTTSAudio(baseIndex) {
    const cfg = R.store.speechVoiceConfig || {};
    if (!cfg.cacheTTSAudio || (cfg.ttsType || "local") === "local") return;
    cacheNextParagraphTTSAudio(baseIndex, 1);
    cacheNextParagraphTTSAudio(baseIndex, 2);
    cacheNextParagraphTTSAudio(baseIndex, 3);
  }
  function ttsMediaErrorText(err) {
    const code = err && err.code;
    return ({ 1: "音频播放被中断", 2: "网络错误，音频没有下载完成", 3: "音频解码失败", 4: "音频格式不支持，或后端返回了空音频" })[code] || "音频加载失败";
  }
  async function speechAdvanceContinuous(target) {
    const idx = clampBookIndex(target);
    const inside = !!windowItemAt(idx);
    if (!inside) {
      const ok = await ensureScrollChapter(idx);
      if (!ok) return false;
    }
    if (!windowItemAt(idx)) return false;
    syncActiveWindowItem(idx, { updatePos: false });
    await scrollToContinuousChapter(idx, 0);
    if (rd.speak.open) {
      rd.speak.idx = 0;
      speakAt(0);
    }
    return true;
  }
  function speakAt(i) {
    if (!rd.speak.open) rd.speak.open = true;
    const paras = paragraphs();
    if (!paras.length) { R.toast("当前章节没有可朗读的内容", "info"); rd.speak.playing = false; return; }
    if (i < 0) i = 0;
    if (i >= paras.length) {
      if (rd.index < rd.catalog.length - 1) {
        if (rd.scrollRead) {
          speechAdvanceContinuous(rd.index + 1).catch(function () {});
        } else {
          speechAwaitChapter = true;
          getContent(rd.index + 1, false);
        }
      } else { stopSpeech(false, true); R.toast("已经读到最后一章了", "info"); }
      return;
    }
    stopMedia();
    const seq = ++speechPlaySeq;
    rd.speak.idx = i;
    speechActive = true; speechPaused = false;
    rd.speak.playing = true;
    speechAwaitChapter = false;
    reRender();
    scrollParaIntoView(i);
    const cfg = R.store.speechVoiceConfig || {};
    if ((cfg.ttsType || "local") === "local") {
      if (!window.speechSynthesis || typeof SpeechSynthesisUtterance === "undefined") {
        rd.speak.playing = false; speechActive = false;
        R.toast("当前浏览器不支持朗读（Web Speech）", "error");
        return;
      }
      const u = new SpeechSynthesisUtterance(paras[i]);
      try {
        const all = window.speechSynthesis.getVoices() || [];
        let v = all.find(x => x.name === cfg.voiceName) || null;
        if (!v && !cfg.voiceName) v = all.find(x => /^zh/i.test(x.lang || "")) || null;
        if (v) u.voice = v;
        u.lang = (v && v.lang) || "zh-CN";
      } catch (e) {}
      u.rate = Math.max(0.1, Number(cfg.speechRate) || 1);
      u.pitch = Math.max(0, Number(cfg.speechPitch) || 1);
      u.onend = function () {
        if (!speechActive || currentUtter !== u || seq !== speechPlaySeq) return;
        rd.speak.playing = false;
        speakAt(rd.speak.idx + 1);
      };
      u.onerror = function (ev) {
        if (currentUtter !== u) return;
        const err = ev && ev.error ? ev.error : "";
        if (err === "interrupted" || err === "canceled") return;
        rd.speak.playing = false;
        R.toast("朗读出错：" + (err || "未知错误"), "error");
      };
      currentUtter = u;
      try { window.speechSynthesis.cancel(); window.speechSynthesis.speak(u); } catch (e) { R.toast("朗读启动失败：" + R.errText(e), "error"); }
    } else {
      const bundle = buildTTSConfig(paras[i]);
      const q = R.buildQuery(bundle.config);
      const directUrl = R.apiUrl("/book/tts") + (q ? "?" + q : "");
      const a = new Audio();
      currentAudio = a;
      currentTTSCacheKey = bundle.cacheKey;
      a.onplaying = function () {
        if (currentAudio !== a || seq !== speechPlaySeq) return;
        rd.speak.playing = true;
        prefetchTTSAudio(rd.speak.idx);
      };
      a.onended = function () {
        if (currentAudio !== a || seq !== speechPlaySeq) return;
        const key = currentTTSCacheKey;
        currentTTSCacheKey = "";
        currentAudio = null;
        try { a.pause(); a.src = ""; } catch (e) {}
        revokeAudioBlobUrl();
        if (key) R.cacheStore.remove(key).catch(function () {});
        rd.speak.playing = false;
        speakAt(rd.speak.idx + 1);
      };
      a.onerror = function () {
        if (currentAudio !== a || seq !== speechPlaySeq) return;
        const reason = ttsMediaErrorText(a.error);
        currentAudio = null;
        revokeAudioBlobUrl();
        currentTTSCacheKey = "";
        rd.speak.playing = false; speechActive = false; speechPaused = false;
        R.toast("朗读失败：" + reason, "error");
      };
      (async function () {
        let src = directUrl;
        if (cfg.cacheTTSAudio) {
          const cached = await getCachedTTSAudioURL(bundle.cacheKey);
          if (currentAudio !== a || seq !== speechPlaySeq) {
            if (cached && cached.indexOf("blob:") === 0) { try { URL.revokeObjectURL(cached); } catch (e) {} }
            return;
          }
          if (cached) {
            src = cached;
            if (cached.indexOf("blob:") === 0) currentAudioBlobUrl = cached;
          }
        }
        if (currentAudio !== a || seq !== speechPlaySeq) return;
        a.src = src;
        try {
          await a.play();
        } catch (err) {
          if (currentAudio !== a || seq !== speechPlaySeq) return;
          if (err && err.name === "AbortError") return;
          rd.speak.playing = false; speechActive = false;
          R.toast("朗读启动失败：" + R.errText(err), "error");
        }
      })();
    }
    startSpeechTimer();
  }
  function toggleSpeech() {
    if (isMediaBook(rd.book)) return;
    if (rd.speak.playing) {
      speechPaused = true;
      try { if (window.speechSynthesis) window.speechSynthesis.pause(); } catch (e) {}
      if (currentAudio) { try { currentAudio.pause(); } catch (e) {} }
      rd.speak.playing = false;
      return;
    }
    if (speechActive && speechPaused) {
      speechPaused = false;
      try { if (window.speechSynthesis) window.speechSynthesis.resume(); } catch (e) {}
      if (currentAudio) {
        try {
          const p = currentAudio.play();
          if (p && p.catch) p.catch(function () {});
        } catch (e) {}
      }
      rd.speak.playing = true;
      return;
    }
    rd.speak.open = true;
    speakAt(rd.speak.idx || 0);
  }
  function speechPrev() { if (!rd.speak.open) rd.speak.open = true; const i = Math.max(0, (rd.speak.idx || 0) - 1); speakAt(i); }
  function speechNext() { if (!rd.speak.open) rd.speak.open = true; speakAt((rd.speak.idx || 0) + 1); }
  function toggleReadBar() {
    rd.speak.open = !rd.speak.open;
    if (!rd.speak.open) stopSpeech();
    else if (!voices.list.length && (R.store.speechVoiceConfig.ttsType || "local") === "local") refreshVoices();
  }
  function changeSpeechRate(v) { R.setSpeechConfig({ speechRate: Number(v) }); if (currentUtter) currentUtter.rate = Number(v) || 1; }
  function changeSpeechPitch(v) {
    const n = Number(v);
    const pitch = isFinite(n) ? Math.max(0, Math.min(2, n)) : 1;
    R.setSpeechConfig({ speechPitch: pitch });
    if (currentUtter) currentUtter.pitch = pitch;
  }
  function changeSpeechMinutes(v) {
    const n = Math.round(Number(v));
    rd.speak.minutes = isFinite(n) ? Math.max(0, Math.min(180, n)) : 0;
    if (rd.speak.minutes > 0) startSpeechTimer();
    else if (speechTimer) { clearTimeout(speechTimer); speechTimer = null; }
  }
  function voiceListForType() {
    const cfg = R.store.speechVoiceConfig || {};
    const t = cfg.ttsType || "local";
    let arr;
    if (t === "local") {
      arr = voices.list.slice();
    } else if (t === "edge") {
      arr = (Array.isArray(R.ttsVoiceList) ? R.ttsVoiceList : []).map(v => ({
        name: v.name,
        label: (v.LocalName || v.name) + (v.dialect ? " · " + v.dialect : "")
      }));
    } else {
      arr = (R.store.httpTTS || []).map(h => ({ name: h.name, label: h.name }));
    }
    if (cfg.voiceName && !arr.some(x => x.name === cfg.voiceName)) {
      arr.unshift({ name: cfg.voiceName, label: cfg.voiceName });
    }
    return arr;
  }
  function onTtsTypeChange(e) {
    const t = e.target.value;
    stopSpeech(false, true);
    let first = "";
    if (t === "local") first = (voices.list[0] && voices.list[0].name) || "";
    else if (t === "edge") {
      const list = Array.isArray(R.ttsVoiceList) ? R.ttsVoiceList : [];
      const preferred = list.find(x => x.name === "zh-CN-XiaoxiaoNeural") || list[0];
      first = (preferred && preferred.name) || "zh-CN-XiaoxiaoNeural";
    } else first = ((R.store.httpTTS || [])[0] && R.store.httpTTS[0].name) || "";
    R.setSpeechConfig({ ttsType: t, voiceName: first });
    if (t === "local" && !voices.list.length) refreshVoices();
    if (t === "httpTTS" && typeof R.loadHttpTTS === "function") R.loadHttpTTS().catch(() => {});
  }
  function onVoiceChange(e) { R.setSpeechConfig({ voiceName: e.target.value }); if (speechActive) { speechPaused = false; speakAt(rd.speak.idx || 0); } }
  function onCacheTTSChange(e) { R.setSpeechConfig({ cacheTTSAudio: e.target.checked }); }
  async function openHttpTTSDialog() {
    if (typeof R.openHttpTTS === "function") R.openHttpTTS();
    else R.go("/sources");
  }

  /* ---------- 书签 ---------- */
  const rdBookmarks = computed(() => {
    const list = (R.store.bookmarks || []).filter(b => {
      if (b.bookUrl && rd.book && b.bookUrl === rd.book.bookUrl) return true;
      if (rd.book && b.bookName === rd.book.name && (b.bookAuthor || "") === (rd.book.author || "")) return true;
      return false;
    });
    return list;
  });
  function openBookmarkDialog() {
    rd.showMenu = false;
    if (isMediaBook(rd.book)) return;
    rd.showBookmarkDialog = true;
    R.loadBookmarks().catch(() => {});
  }
  function jumpBookmark(b) {
    rd.showBookmarkDialog = false;
    R.openReader(Object.assign({}, rd.book), { chapterIndex: b.chapterIndex || 0, chapterPos: b.chapterPos || 0 });
  }
  async function removeBookmark(b) {
    const ok = await R.confirm({ title: "删除书签", message: "确认删除这个书签吗？", confirmText: "删除", danger: true });
    if (!ok) return;
    try {
      await R.http.post("/deleteBookmarks", [b], {}, { silent: true });
      R.toast("删除书签成功", "success");
      R.loadBookmarks(true).catch(() => {});
    } catch (e) { R.toast("删除书签失败：" + R.errText(e), "error"); }
  }

  /* ---------- 书内搜索 ---------- */
  let searchSeq = 0;
  function searchListEl() { return document.getElementById("reader-search-results"); }
  function clearSearchHit() {
    try {
      document.querySelectorAll("#reader-page .search-hit").forEach(el => el.classList.remove("search-hit"));
    } catch (e) {}
  }
  function resetBookSearchState(clearKeyword) {
    searchSeq++;
    rd.searchLoading = false;
    rd.searchResults = [];
    rd.searchLastIndex = -1;
    rd.searchLastQueryIndex = -1;
    rd.searchEnd = false;
    rd.searchLoaded = false;
    rd.searchScrollTop = 0;
    rd.searchAppliedKeyword = "";
    rd.searchBookUrl = (rd.book && rd.book.bookUrl) || "";
    if (clearKeyword) rd.searchKeyword = "";
  }
  function mapBookSearchItem(it, fallbackKeyword) {
    if (!it || typeof it !== "object") return null;
    const rawCi = it.chapterIndex !== undefined ? it.chapterIndex
      : (it.index !== undefined ? it.index : (it.chapterIdx !== undefined ? it.chapterIdx : 0));
    const ci = Math.max(0, Number(rawCi) || 0);
    const chapter = (rd.catalog || [])[ci] || {};
    const snippet = String(it.resultText !== undefined ? it.resultText
      : (it.snippet !== undefined ? it.snippet : (it.content !== undefined ? it.content : (it.text || it.title || "")))).slice(0, 500).replace(/\s+/g, " ").replace(/^[。！？!?；;，,、\s]+/, "").trim();
    const rc = it.resultCountWithinChapter;
    const qi = it.queryIndexInChapter;
    return {
      chapterIndex: ci,
      chapterName: it.chapterTitle || it.chapterName || chapter.title || ("第 " + (ci + 1) + " 章"),
      snippet: snippet,
      query: String(it.query || fallbackKeyword || ""),
      resultCountWithinChapter: rc !== undefined && rc !== null && rc !== "" && isFinite(Number(rc)) ? Number(rc) : undefined,
      queryIndexInChapter: qi !== undefined && qi !== null && qi !== "" && isFinite(Number(qi)) ? Number(qi) : undefined,
      queryIndexInResult: it.queryIndexInResult,
      paraIndex: it.paraIndex,
      local: !!it.local
    };
  }
  function localChapterSearchResults(kw) {
    const out = [];
    let ordinal = 0;
    const ps = paragraphs();
    for (let i = 0; i < ps.length; i++) {
      const p = ps[i];
      let pos = -1;
      while ((pos = p.indexOf(kw, pos + 1)) >= 0) {
        if (out.length < 50) {
          const from = Math.max(0, pos - 20), to = Math.min(p.length, pos + kw.length + 20);
          out.push({
            chapterIndex: rd.index, chapterName: chapterTitle.value || ("第 " + (rd.index + 1) + " 章"),
            snippet: p.slice(from, to), query: kw, resultCountWithinChapter: ordinal,
            queryIndexInChapter: pos, paraIndex: i, local: true
          });
        }
        ordinal++;
      }
    }
    return out;
  }
  function searchResultKey(it) {
    return [it.chapterIndex, it.resultCountWithinChapter, it.queryIndexInChapter, String(it.snippet || "").slice(0, 48)].join("|");
  }
  function appendSearchResults(items) {
    const seen = new Set(rd.searchResults.map(searchResultKey));
    items.forEach(function (it) {
      const k = searchResultKey(it);
      if (seen.has(k)) return;
      seen.add(k);
      rd.searchResults.push(it);
    });
  }
  function restoreSearchScroll() {
    let tries = 0;
    function apply() {
      if (!rd.showBookSearch) return;
      const el = searchListEl();
      if (el) {
        try { el.scrollTop = Math.max(0, Number(rd.searchScrollTop) || 0); } catch (e) {}
        return;
      }
      if (tries++ < 6) setTimeout(apply, 25);
    }
    nextTick(apply);
  }
  function onSearchListScroll(ev) {
    /* 弹窗关闭时列表随 v-if 卸载，部分 Chromium 会以 scrollTop=0 再触发一次 scroll；不得覆盖上次已保存位置。 */
    if (!rd.showBookSearch) return;
    if (ev && ev.target) rd.searchScrollTop = ev.target.scrollTop || 0;
  }
  function openBookSearch() {
    if (isMediaBook(rd.book)) return;
    rd.showChrome = false;
    rd.showMenu = false;
    if (rd.searchBookUrl !== ((rd.book && rd.book.bookUrl) || "")) resetBookSearchState(true);
    rd.showBookSearch = true;
    restoreSearchScroll();
  }
  async function fetchBookSearch(lastIndex, reset, seq, kw) {
    if (!rd.book) return;
    rd.searchLoading = true;
    const lastQueryIndex = reset
      ? -1
      : (Number.isFinite(Number(rd.searchLastQueryIndex)) ? Number(rd.searchLastQueryIndex) : -1);
    try {
      const res = await R.http.post(
        "/searchBookContent",
        { url: rd.book.bookUrl, keyword: kw, lastIndex: lastIndex, lastQueryIndexInChapter: lastQueryIndex },
        {},
        { timeout: 60000, silent: true, retry: false }
      );
      if (seq !== searchSeq) return;
      const data = res && res.data;
      const arr = Array.isArray(data) ? data : (data && Array.isArray(data.list) ? data.list : []);
      const mapped = arr.map(function (it) { return mapBookSearchItem(it, kw); }).filter(Boolean);
      if (reset) rd.searchResults = mapped;
      else appendSearchResults(mapped);
      const nextIndex = data && typeof data.lastIndex === "number" ? data.lastIndex : NaN;
      const nextQueryIndex = data && typeof data.lastQueryIndexInChapter === "number" ? data.lastQueryIndexInChapter : -1;
      if (isFinite(nextIndex)) {
        rd.searchLastIndex = nextIndex;
        rd.searchLastQueryIndex = nextQueryIndex;
        rd.searchEnd = !!(data && data.isEnd === true) || nextIndex >= rd.catalog.length;
      } else {
        rd.searchLastIndex = rd.catalog.length;
        rd.searchLastQueryIndex = -1;
        rd.searchEnd = true;
      }
      rd.searchLoaded = true;
      if (reset && !rd.searchResults.length) R.toast("没有找到匹配「" + kw + "」的内容", "info");
    } catch (e) {
      if (seq !== searchSeq) return;
      const raw = String((e && (e.serverMessage || e.message)) || "");
      if (/没有更多|no more/i.test(raw)) {
        rd.searchLastQueryIndex = -1;
        rd.searchEnd = true;
        rd.searchLoaded = true;
        return;
      }
      if (reset) {
        rd.searchResults = localChapterSearchResults(kw);
        rd.searchLastIndex = rd.catalog.length;
        rd.searchLastQueryIndex = -1;
        rd.searchEnd = true;
        rd.searchLoaded = true;
        rd.searchScrollTop = 0;
        R.toast(rd.searchResults.length ? "服务端搜索失败，已仅显示当前章节匹配：" + R.errText(e) : "书内搜索失败：" + R.errText(e), "info");
      } else {
        R.toast("加载更多失败：" + R.errText(e), "error");
      }
    } finally {
      if (seq === searchSeq) rd.searchLoading = false;
    }
  }
  async function runBookSearch() {
    const kw = String(rd.searchKeyword || "").trim();
    if (!kw) { R.toast("请输入要搜索的关键词", "info"); return; }
    const seq = ++searchSeq;
    rd.searchAppliedKeyword = kw;
    rd.searchBookUrl = (rd.book && rd.book.bookUrl) || "";
    rd.searchResults = [];
    rd.searchLastIndex = -1;
    rd.searchLastQueryIndex = -1;
    rd.searchEnd = false;
    rd.searchLoaded = false;
    rd.searchScrollTop = 0;
    await fetchBookSearch(-1, true, seq, kw);
  }
  function loadMoreSearch() {
    if (rd.searchLoading || rd.searchEnd || rd.searchLastIndex < 0) return;
    const kw = rd.searchAppliedKeyword || String(rd.searchKeyword || "").trim();
    if (!kw) return;
    fetchBookSearch(rd.searchLastIndex, false, searchSeq, kw);
  }
  function scrollMatchIntoView(el) {
    const pg = scroller();
    if (!pg || !el) return;
    if (rd.slide) {
      const top = Number(el.offsetTop) || 0;
      rd.page = Math.max(1, Math.min(rd.totalPages || 1, Math.floor(top / (rd.pageHeight || 1)) + 1));
      applyPage();
    } else {
      const pgRect = pg.getBoundingClientRect();
      const elRect = el.getBoundingClientRect();
      const top = pg.scrollTop + (elRect.top - pgRect.top) - 88;
      try { pg.scrollTo({ top: Math.max(0, top), behavior: "smooth" }); }
      catch (e) { pg.scrollTop = Math.max(0, top); }
      scheduleSaveProgress();
    }
  }
  function locateSearchResult(it) {
    if (!it) return;
    clearSearchHit();
    const q = String(it.query || rd.searchAppliedKeyword || rd.searchKeyword || "");
    const targetIndex = Math.max(0, Number(it.chapterIndex) || 0);
    const root = rd.scrollRead ? scrollChapterEl(targetIndex) : null;
    if (rd.scrollRead && root && targetIndex !== rd.index) syncActiveWindowItem(targetIndex, { updatePos: false });
    const nodes = root
      ? Array.from(root.querySelectorAll(SCROLL_NODE_SELECTOR))
      : Array.from(document.querySelectorAll(
          "#reader-page .rd-chapter-head, #reader-page .reader-content .rd-p, " +
          "#reader-page .reader-content h1, #reader-page .reader-content h2, " +
          "#reader-page .reader-content h3, #reader-page .reader-content h4, #reader-page .reader-content p"
        ));
    const rawWanted = it.resultCountWithinChapter;
    const hasWanted = rawWanted !== undefined && rawWanted !== null && rawWanted !== "" && isFinite(Number(rawWanted));
    const wanted = hasWanted ? Number(rawWanted) : -1;
    let count = 0, hit = null;
    if (q) {
      for (const el of nodes) {
        const text = String(el.innerText || el.textContent || "");
        let pos = -1;
        while ((pos = text.indexOf(q, pos + 1)) >= 0) {
          if (!hasWanted || count === wanted) { hit = el; break; }
          count++;
        }
        if (hit) break;
      }
    }
    if (!hit && it.paraIndex !== undefined) {
      hit = root
        ? root.querySelector('.rd-p[data-pi="' + Number(it.paraIndex) + '"]')
        : document.querySelector('#reader-page .rd-p[data-pi="' + Number(it.paraIndex) + '"]');
    }
    if (hit) {
      hit.classList.add("search-hit");
      if (rd.scrollRead) updateVisibleScrollChapter({ updatePos: false });
      scrollMatchIntoView(hit);
      return;
    }
    if (it.queryIndexInChapter !== undefined && rd.rawOriginal) {
      const ratio = Math.max(0, Math.min(1, Number(it.queryIndexInChapter) / Math.max(1, rd.rawOriginal.length)));
      const pg = scroller();
      if (!pg) return;
      if (rd.slide) {
        rd.page = Math.max(1, Math.min(rd.totalPages || 1, Math.floor(ratio * Math.max(0, (rd.totalPages || 1) - 1)) + 1));
        applyPage();
      } else if (rd.scrollRead && root) {
        const pgRect = pg.getBoundingClientRect();
        const secRect = root.getBoundingClientRect();
        const padTop = parseFloat(window.getComputedStyle(pg).paddingTop) || 0;
        const base = Math.max(0, pg.scrollTop + secRect.top - pgRect.top - padTop);
        const span = Math.max(0, root.offsetHeight - Math.max(120, pg.clientHeight * 0.55));
        const top = Math.min(Math.max(0, pg.scrollHeight - pg.clientHeight), base + Math.round(ratio * span));
        try { pg.scrollTo({ top: top, behavior: "smooth" }); } catch (e) { pg.scrollTop = top; }
        updateVisibleScrollChapter({ updatePos: false });
        scheduleSaveProgress();
      } else {
        const top = Math.round(ratio * Math.max(0, pg.scrollHeight - pg.clientHeight));
        try { pg.scrollTo({ top: top, behavior: "smooth" }); } catch (e) { pg.scrollTop = top; }
        scheduleSaveProgress();
      }
    }
  }
  function jumpSearchResult(it) {
    const list = searchListEl();
    if (list) rd.searchScrollTop = list.scrollTop || 0;
    rd.showBookSearch = false;
    const targetIndex = Math.max(0, Number(it && it.chapterIndex) || 0);
    const reveal = function () {
      nextTick(function () { setTimeout(function () { locateSearchResult(it); }, 40); });
    };
    if (rd.scrollRead) {
      if (windowItemAt(targetIndex) && !rd.loading) {
        syncActiveWindowItem(targetIndex, { updatePos: false });
        nextTick(function () {
          scrollToContinuousChapter(targetIndex, Math.max(0, currentContinuousPosition(targetIndex))).catch(function () {});
          reveal();
        });
        return;
      }
      loadScrollWindowAt(targetIndex, { startIndex: targetIndex, activeIndex: targetIndex, top: true, showLoading: true }).then(reveal).catch(function () {});
      return;
    }
    if (targetIndex === rd.index && !rd.loading) {
      reveal();
      return;
    }
    getContent(targetIndex, false).then(reveal).catch(function () {});
  }

  /* ---------- 换源 ---------- */
  function closeSourceStream() {
    if (sourceReconnectTimer) {
      clearTimeout(sourceReconnectTimer);
      sourceReconnectTimer = null;
    }
    sourceReconnectAttempts = 0;
    if (changeSourceES) {
      try { changeSourceES.close(); } catch (e) {}
      changeSourceES = null;
    }
    if (changeSourceAbort) {
      try { changeSourceAbort.abort(); } catch (e) {}
      changeSourceAbort = null;
    }
    sourceRequestSeq++;
  }

  function normalizeSourceText(value) {
    return String(value == null ? "" : value).replace(/[\s\u3000]+/g, "").trim();
  }

  function sourceCandidateOrigin(s) {
    return String((s && (s.origin || s.bookSourceUrl || s.originName)) || "").trim();
  }

  function sourceCandidateKey(s) {
    return sourceCandidateOrigin(s) + "\n" + String((s && s.bookUrl) || "").trim();
  }

  function isUsableSourceUrl(url) {
    const s = String(url == null ? "" : url).trim();
    if (!s) return false;
    return !/org.mozilla.javascript.|NativeJavaObject/i.test(s);
  }

  function isSameBookSourceCandidate(s, book) {
    if (!s || !isUsableSourceUrl(s.bookUrl)) return false;
    const targetName = normalizeSourceText(book && book.name);
    const candidateName = normalizeSourceText(s.name);
    if (targetName && candidateName !== targetName) return false;
    const targetAuthor = normalizeSourceText(book && book.author);
    if (targetAuthor) {
      const candidateAuthor = normalizeSourceText(s.author);
      if (!candidateAuthor) return false;
      if (candidateAuthor.indexOf(targetAuthor) < 0 && targetAuthor.indexOf(candidateAuthor) < 0) return false;
    }
    return true;
  }

  function mergeSourceCandidates(list) {
    if (!Array.isArray(list) || !list.length) return 0;
    const book = rd.book;
    const currentUrl = String((book && book.bookUrl) || "").trim();
    const currentOrigin = sourceCandidateOrigin(book);
    const seen = new Set(rd.sources.map(sourceCandidateKey));
    let added = 0;
    list.forEach(function (s) {
      if (!s || !s.bookUrl) return;
      const origin = sourceCandidateOrigin(s);
      if (currentUrl && String(s.bookUrl).trim() === currentUrl &&
          (!currentOrigin || !origin || origin === currentOrigin)) return;
      if (!isSameBookSourceCandidate(s, book)) return;
      const key = sourceCandidateKey(s);
      if (seen.has(key)) return;
      seen.add(key);
      rd.sources.push(s);
      added++;
    });
    return added;
  }

  function stopSourceSearch() {
    closeSourceStream();
    rd.sourcesScanning = false;
    rd.sourcesLoading = false;
    rd.sourcesStatus = "";
  }

  function updateSourceScanStatus() {
    const total = rd.sourcesTotal > 0 ? " / " + rd.sourcesTotal : "";
    const found = rd.sources.length ? "，已找到 " + rd.sources.length + " 个候选" : "";
    const prefix = sourceReconnectAttempts > 0
      ? "连接中断，正在重连（" + sourceReconnectAttempts + "/3）… "
      : "正在检索全部书源… ";
    rd.sourcesStatus = prefix + "已扫描 " + rd.sourcesScanned + total + found;
  }

  function discoverAllSources(reset, reconnectAttempt) {
    if (!rd.active || !rd.showChangeSource || !rd.book || !rd.book.bookUrl) return;
    const fresh = reset !== false;
    const retryAttempt = Math.max(0, Number(reconnectAttempt) || 0);
    closeSourceStream();
    sourceReconnectAttempts = retryAttempt;
    if (fresh) {
      rd.sourcesNextIndex = -1;
      rd.sourcesExhausted = false;
      rd.sourcesScanned = 0;
      rd.sourceAutoPages = 0;
    }
    if (!rd.sourcesTotal) {
      const total = Array.isArray(R.store.bookSources) ? R.store.bookSources.length : 0;
      if (total > 0) rd.sourcesTotal = total;
    }
    const startLast = rd.sourcesNextIndex;
    rd.sourcesLoading = true;
    rd.sourcesScanning = true;
    updateSourceScanStatus();
    const q = R.buildQuery({
      accessToken: (R.store && R.store.token) || "",
      v: Date.now(),
      url: rd.book.bookUrl,
      bookSourceGroup: "",
      lastIndex: startLast,
      searchSize: 120
    });
    const src = new EventSource(R.apiUrl("/searchBookSourceSSE") + "?" + q);
    changeSourceES = src;
    src.addEventListener("message", function (ev) {
      if (changeSourceES !== src) return;
      let d;
      try { d = JSON.parse(ev.data); } catch (e) { return; }
      const previous = rd.sourcesNextIndex;
      if (typeof d.lastIndex === "number" && d.lastIndex >= 0) {
        rd.sourcesScanned = Math.max(rd.sourcesScanned, d.lastIndex + 1);
        rd.sourcesNextIndex = Math.max(startLast, d.lastIndex);
      }
      if (rd.sourcesNextIndex > previous) sourceReconnectAttempts = 0;
      if (Array.isArray(d.data) && d.data.length) mergeSourceCandidates(d.data);
      updateSourceScanStatus();
    });
    src.addEventListener("end", function (ev) {
      if (changeSourceES !== src) return;
      sourceReconnectAttempts = 0;
      let endData = {};
      try { endData = ev.data ? JSON.parse(ev.data) : {}; } catch (e) {}
      if (typeof endData.lastIndex === "number" && endData.lastIndex >= 0) {
        rd.sourcesScanned = Math.max(rd.sourcesScanned, endData.lastIndex + 1);
        rd.sourcesNextIndex = Math.max(rd.sourcesNextIndex, endData.lastIndex);
      }
      const reachedEnd = !!endData.isEnd;
      rd.sourcesExhausted = reachedEnd;
      const advanced = rd.sourcesNextIndex > startLast;
      if (!reachedEnd && advanced && !rd.sources.length && rd.sourceAutoPages < 3) {
        rd.sourceAutoPages++;
        discoverAllSources(false);
        return;
      }
      stopSourceSearch();
      if (!rd.sources.length) {
        R.toast(rd.sourcesExhausted ? "已检索全部书源，没有找到其它匹配来源" : "暂未找到其它匹配来源，可以继续检索", "info");
      }
    });
    src.addEventListener("error", function (ev) {
      if (changeSourceES !== src) return;
      let message = "";
      try { if (ev && ev.data) message = (JSON.parse(ev.data) || {}).errorMsg || ""; } catch (e) {}
      if (message) {
        stopSourceSearch();
        R.toast("检索书源失败：" + message, "error");
        return;
      }
      try { src.close(); } catch (e) {}
      if (changeSourceES === src) changeSourceES = null;
      if (sourceReconnectAttempts >= 3) {
        const kept = rd.sources.length;
        stopSourceSearch();
        if (kept) R.toast("检索连接中断，已保留 " + kept + " 个候选书源，可继续检索", "error");
        else R.toast("检索连接中断，可继续检索", "error");
        return;
      }
      sourceReconnectAttempts++;
      rd.sourcesLoading = true;
      rd.sourcesScanning = true;
      updateSourceScanStatus();
      const delay = sourceReconnectAttempts === 1 ? 350 : sourceReconnectAttempts === 2 ? 800 : 1500;
      sourceReconnectTimer = setTimeout(function () {
        sourceReconnectTimer = null;
        if (!rd.active || !rd.showChangeSource || rd.sourcesExhausted) return;
        discoverAllSources(false, sourceReconnectAttempts);
      }, delay);
    });
  }

  function continueOrRestartSources() {
    if (rd.sourcesScanned > 0 && !rd.sourcesExhausted) discoverAllSources(false);
    else discoverAllSources(true);
  }

  async function openChangeSource() {
    if (!rd.active || !rd.book || rd.switchingSource) return;
    const book = rd.book;
    rd.showMenu = false;
    rd.showChangeSource = true;
    closeSourceStream();
    const seq = ++sourceRequestSeq;
    rd.sourcesLoading = true;
    rd.sourcesScanning = false;
    rd.sourcesStatus = "正在查找可用书源…";
    rd.sourcesScanned = 0;
    rd.sourcesNextIndex = -1;
    rd.sourcesExhausted = false;
    rd.sourceAutoPages = 0;
    rd.sources = [];
    rd.sourcesTotal = Array.isArray(R.store.bookSources) ? R.store.bookSources.length : 0;
    let initial = [];
    const ctrl = typeof AbortController !== "undefined" ? new AbortController() : null;
    changeSourceAbort = ctrl;
    try {
      const res = await R.http.post(
        "/getAvailableBookSource",
        { url: book.bookUrl, refresh: 0 },
        {},
        { timeout: 90000, silent: true, retry: false, signal: ctrl ? ctrl.signal : undefined }
      );
      if (changeSourceAbort === ctrl) changeSourceAbort = null;
      if (seq !== sourceRequestSeq || !rd.active || rd.book !== book || !rd.showChangeSource) return;
      initial = Array.isArray(res.data) ? res.data : [];
    } catch (e) {
      if (changeSourceAbort === ctrl) changeSourceAbort = null;
      if (seq !== sourceRequestSeq || !rd.active || rd.book !== book || !rd.showChangeSource ||
          (e && (e.isAbort || e.name === "AbortError"))) return;
      rd.sourcesLoading = false;
      rd.sourcesStatus = "";
      R.toast("获取可用书源失败：" + R.errText(e), "error");
      return;
    }
    mergeSourceCandidates(initial);
    if (rd.sources.length) {
      rd.sourcesLoading = false;
      rd.sourcesStatus = "";
    } else {
      /* 没有历史候选（例如刚加入书架的书）：自动检索全部书源，并支持分页续扫。 */
      discoverAllSources(true);
    }
  }

  async function refreshChangeSources() {
    if (!rd.active || !rd.showChangeSource || !rd.book || !rd.book.bookUrl || rd.sourcesLoading) return;
    const book = rd.book;
    closeSourceStream();
    const seq = ++sourceRequestSeq;
    rd.sourcesLoading = true;
    rd.sourcesScanning = false;
    rd.sourcesStatus = "正在刷新候选书源…";
    const ctrl = typeof AbortController !== "undefined" ? new AbortController() : null;
    changeSourceAbort = ctrl;
    try {
      const res = await R.http.post(
        "/getAvailableBookSource",
        { url: book.bookUrl, refresh: 1 },
        {},
        { timeout: 120000, silent: true, retry: false, signal: ctrl ? ctrl.signal : undefined }
      );
      if (changeSourceAbort === ctrl) changeSourceAbort = null;
      if (seq !== sourceRequestSeq || !rd.active || rd.book !== book || !rd.showChangeSource) return;
      const list = Array.isArray(res.data) ? res.data : [];
      rd.sources = [];
      mergeSourceCandidates(list);
      if (!rd.sources.length) R.toast("没有找到其它可用书源", "info");
    } catch (e) {
      if (changeSourceAbort === ctrl) changeSourceAbort = null;
      if (seq !== sourceRequestSeq || !rd.active || rd.book !== book || !rd.showChangeSource ||
          (e && (e.isAbort || e.name === "AbortError"))) return;
      R.toast("刷新候选书源失败：" + R.errText(e), "error");
    } finally {
      if (seq === sourceRequestSeq && rd.active && rd.showChangeSource) {
        rd.sourcesLoading = false;
        rd.sourcesStatus = "";
      }
    }
  }

  function onChangeSourceShow(visible) {
    rd.showChangeSource = !!visible;
    if (!visible) {
      closeSourceStream();
      rd.sourcesLoading = false;
      rd.sourcesScanning = false;
      rd.sourcesStatus = "";
    }
  }

  /* 换源成功后同步内存/书架中的本地视图；服务端书架已由 /setBookSource 更新。 */
  function applySourceSwitch(book, oldUrl, newUrl, source, serverBook) {
    const s = source || {};
    const sb = serverBook && typeof serverBook === "object" ? serverBook : {};
    const fields = {};
    function pick(key) {
      if (s[key] !== undefined && s[key] !== null && s[key] !== "") fields[key] = s[key];
      else if (sb[key] !== undefined && sb[key] !== null && sb[key] !== "") fields[key] = sb[key];
    }
    ["bookUrl", "origin", "originName", "tocUrl", "coverUrl", "type", "kind", "intro", "wordCount", "latestChapterTitle", "variable"].forEach(pick);
    fields.bookUrl = fields.bookUrl || newUrl;
    fields.origin = fields.origin || s.bookSourceUrl || book.origin;
    fields.originName = fields.originName || s.bookSourceName || book.originName;
    Object.keys(fields).forEach(function (k) { book[k] = fields[k]; });

    if (R.store.recent && (R.store.recent.bookUrl === oldUrl || R.store.recent.bookUrl === newUrl)) {
      R.store.recent = Object.assign({}, R.store.recent, fields);
    }
    if (R.store.readingBook && (R.store.readingBook.bookUrl === oldUrl || R.store.readingBook.bookUrl === newUrl)) {
      R.store.readingBook = Object.assign({}, R.store.readingBook, fields);
    }
    return fields;
  }

  async function useSource(s) {
    if (!s || rd.switchingSource || !rd.book) return;
    const newUrl = String(s.bookUrl || "").trim();
    if (!newUrl) { R.toast("新书源缺少书籍链接", "error"); return; }
    const epoch = R.sessionGeneration ? R.sessionGeneration() : null;
    const currentBook = rd.book;
    const oldBook = Object.assign({}, currentBook);
    const newOrigin = String(s.origin || s.bookSourceUrl || "").trim();
    const oldOrigin = String(oldBook.origin || oldBook.bookSourceUrl || "").trim();
    /* URL 相同但书源不同仍是有效换源：镜像站/代理站常共用详情地址。 */
    if (newUrl === oldBook.bookUrl && (!newOrigin || newOrigin === oldOrigin)) {
      closeSourceStream();
      rd.sourcesLoading = false;
      rd.showChangeSource = false;
      R.toast("当前已在使用这个书源", "info");
      return;
    }

    closeSourceStream();
    rd.sourcesLoading = false;
    rd.switchingSource = true;
    let partialSwitch = false;
    let serverBook = null;
    try {
      const res = await R.http.post(
        "/setBookSource",
        { bookUrl: oldBook.bookUrl, newUrl: newUrl, bookSourceUrl: s.origin || s.bookSourceUrl || "" },
        {},
        { silent: true }
      );
      serverBook = res && res.data && typeof res.data === "object" ? res.data : null;
    } catch (e) {
      const msg = (e && e.serverMessage) || R.errText(e);
      if (epoch !== null && R.isSessionCurrent && !R.isSessionCurrent(epoch)) return;
      /*
       * 后端可能已经更新书架并写成新源，只是随后的目录刷新失败。
       * 此时客户端也必须切到新 URL，才能重试目录；否则再次换源会查不到旧书。
       */
      if (!/^已切换到新书源/.test(msg)) {
        rd.switchingSource = false;
        R.toast("切换书源失败：" + msg, "error");
        return;
      }
      partialSwitch = true;
    }

    if (epoch !== null && R.isSessionCurrent && !R.isSessionCurrent(epoch)) return;
    const cacheTask = purgeSourceCache(oldBook);
    if (rd.book === currentBook) {
      const oldUrl = oldBook.bookUrl;
      const fields = applySourceSwitch(currentBook, oldUrl, newUrl, s, serverBook);
      const shelf = R.store.shelfBooks || [];
      const oldIndex = shelf.findIndex(function (b) { return b && b.bookUrl === oldUrl; });
      if (oldIndex >= 0 && fields.bookUrl !== oldUrl) {
        const updated = Object.assign({}, shelf[oldIndex], currentBook);
        shelf.splice(oldIndex, 1);
        const duplicate = shelf.findIndex(function (b) { return b && b.bookUrl === updated.bookUrl; });
        if (duplicate >= 0) shelf.splice(duplicate, 1, updated);
        else shelf.splice(Math.min(oldIndex, shelf.length), 0, updated);
      }
    }
    const sameBook = rd.book === currentBook;
    const stillActive = sameBook && rd.active;
    if (sameBook) rd.showChangeSource = false;

    if (stillActive) {
      /* 旧源的目录和正文不能继续留在屏幕上，否则目录刷新失败时会误导阅读并为新 URL 保存旧章节进度。 */
      rd.catalog = [];
      rd.content = "";
      rd.contentHtml = "";
      rd.rawOriginal = "";
      rd.chapterWindow = [];
      rd.scrollStartIndex = 0; rd.scrollNextSize = 1;
      rd.scrollLoadingNext = false; rd.scrollNextError = ""; rd.scrollNextFailedIndex = -1;
      rd.page = 1; rd.totalPages = 1; rd.chapterPos = 0; rd.pendingPos = null;
      if (R.store.readingBook && R.store.readingBook.bookUrl === currentBook.bookUrl) {
        R.store.readingBook = Object.assign({}, R.store.readingBook, { catalog: [] });
      }
      rd.error = "";
      await loadCatalog(true, false);
    }
    await cacheTask;
    if (epoch !== null && R.isSessionCurrent && !R.isSessionCurrent(epoch)) return;
    if (sameBook) rd.switchingSource = false;
    const stillActiveNow = stillActive && rd.active && rd.book === currentBook;
    if (stillActiveNow && !rd.error) R.toast(partialSwitch ? "已切换书源，目录已重新取回" : "已切换书源", "success");
    else if (stillActiveNow && partialSwitch) R.toast("已切换书源，但目录刷新失败，可重试刷新目录", "error");
  }

  /* ---------- 打开/关闭 ---------- */
  function resetReaderState() {
    destroyBookMedia();
    if (R.dismissNotice) R.dismissNotice();
    pendingMediaSeek = 0;
    mediaRetryIndex = -1;
    stopSpeech(true); stopAutoReading(true);
    clearEpubShadowView(true);
    epubCssCache.clear();
    clearTimeout(saveTimer); saveTimer = null;
    if (scrollTick) { clearTimeout(scrollTick); scrollTick = null; }
    lastScrollTop = 0; ignoredScrollTop = null;
    pendingContentTarget = null;
    pendingSlidePage = null;
    pendingScrollTarget = null;
    pageSaveReadyAt = 0; pageSaveTouched = false;
    suppressScrollAppendUntil = 0;
    loadSeq++; windowSeq++; catalogSeq++; catalogLoading = false;
    abortController("content"); abortController("window"); abortController("scrollFetch"); abortController("cache");
    if (rd.cacheTask) rd.cacheTask.cancel = true;
    rd.loading = false; rd.loadingCatalog = false; rd.catalog = []; rd.content = ""; rd.contentHtml = "";
    rd.scrollRead = false; rd.scroll2 = false; rd.chapterWindow = []; rd.scrollStartIndex = 0; rd.scrollNextSize = 1;
    rd.scrollLoadingNext = false; rd.scrollNextError = ""; rd.scrollNextFailedIndex = -1;
    rd.rawOriginal = ""; rd.error = ""; rd.showMenu = false; rd.showCatalog = false;
    closeSourceStream(); rd.sourcesLoading = false; rd.sourcesScanning = false; rd.sourcesStatus = ""; rd.sourcesScanned = 0; rd.sourcesNextIndex = -1; rd.sourcesExhausted = false; rd.sourceAutoPages = 0;
    rd.showBookSearch = false; rd.showChangeSource = false; rd.showBookmarkDialog = false; rd.switchingSource = false;
    rd.payLoading = false; rd.showPayDialog = false; rd.payUrl = "";
    sourceReadingBookUrl = ""; sourceSavedChapterKey = "";
    resetBookSearchState(true);
    rd.searchBookUrl = "";
    rd.editing = false; rd.editText = ""; rd.page = 1; rd.totalPages = 1; rd.chapterPos = 0;
    rd.showChrome = true; rd.autoReading = false; rd.showCacheMenu = false; rd.showClickZone = false;
    suppressReaderClickUntil = 0;
    rd.speak.idx = 0; rd.speak.playing = false; rd.speak.open = false; rd.speak.minutes = 0;
    rd.cacheTask = { running: false, done: 0, total: 0, cancel: false, label: "" }; rd.selection.show = false;
    const initialVolume = storedMediaVolume();
    rd.media.currentTime = 0; rd.media.duration = 0; rd.media.playing = false;
    rd.media.loading = false; rd.media.error = ""; rd.media.videoReady = false;
    rd.media.autoplayNext = false; rd.media.scrubbing = false; rd.media.scrubValue = 0;
    rd.media.coverFailed = false;
    rd.media.playMode = 0; rd.media.playSpeed = 1;
    rd.media.openCredits = 0; rd.media.closeCredits = 0;
    rd.media.showCredits = false; rd.media.showVideoEpisodes = false;
    rd.media.endHandled = false;
    rd.media.lyricLines = []; rd.media.lyricTimed = false;
    rd.media.danmakuItems = []; rd.media.danmakuActive = []; rd.media.showDanmaku = true;
    rd.media.audioQueue = []; rd.media.videoVolumes = []; rd.media.videoEpisodes = [];
    rd.media.videoVolumeIndex = 0; rd.media.videoEpisodeIndex = 0;
    rd.media.videoQuality = []; rd.media.videoQualityIndex = 0;
    skipNextMediaProgressSave = false;
    rd.media.volume = initialVolume;
    closeSelection();
  }
  if (R.onSessionReset) {
    R.onSessionReset(function () {
      if (!rd.active) return;
      rd.active = false;
      resetReaderState();
    });
  }

  async function readerLoad(book, opts) {
    if (!book) return;
    let b = Object.assign({}, book);
    if (!b.bookUrl) {
      const shelf = (R.store.shelfBooks || []).find(x => (b.bookUrl && x.bookUrl === b.bookUrl) || (x.name === b.bookName && (x.author || b.bookAuthor) === (x.author || b.author)));
      if (shelf) b = Object.assign({}, shelf, b);
      else b.bookUrl = b.bookUrl || b.url || "";
    }
    if (!b.bookUrl) { R.toast("这本书缺少书源地址，无法打开", "error"); return; }
    if (b.bookUrl === rd.book?.bookUrl && rd.active && book === rd.book) {
      /* 同一本书重复点击：回到顶部即可 */
    }
    resetReaderState();
    rd.book = b;
    applyMediaBookSettings(b);
    rd.active = true;
    rd.loaded = true;
    const c = cp();
    const mediaBook = isMediaBook(b);
    rd.slide = !mediaBook && (c.readMethod === "左右滑动" || c.readMethod === "翻页");
    rd.scroll2 = !mediaBook && c.readMethod === "上下滚动2";
    rd.scrollRead = !mediaBook && continuousAllowed(b, c.readMethod);
    pageSaveReadyAt = rd.slide ? Date.now() + 2000 : 0;
    pageSaveTouched = false;
    let startIndex = 0;
    if (opts && opts.chapterIndex !== undefined) startIndex = Number(opts.chapterIndex) || 0;
    else if (b.index !== undefined) startIndex = Number(b.index) || 0;
    else if (b.durChapterIndex !== undefined) startIndex = Number(b.durChapterIndex) || 0;
    if (b.chapterName && !opts) startIndex = b.chapterIndex !== undefined ? Number(b.chapterIndex) || 0 : startIndex;
    rd.index = Math.max(0, startIndex);
    const explicitPos = opts && opts.chapterPos !== undefined;
    if (explicitPos) {
      rd.pendingPos = Number(opts.chapterPos) || 0;
    } else if (mediaBook && !(opts && opts.chapterIndex !== undefined)) {
      rd.pendingPos = readSavedMediaPosition(b, rd.index);
    } else {
      const rawSavedPos = b.durChapterPos !== undefined && b.durChapterPos !== null ? b.durChapterPos : b.chapterPos;
      const savedPos = Number(rawSavedPos);
      rd.pendingPos = rawSavedPos !== undefined && rawSavedPos !== null && isFinite(savedPos) && savedPos > 0 ? savedPos : null;
    }
    pendingSlidePage = null;
    if (!mediaBook && rd.slide && !rd.scrollRead && !explicitPos && rd.pendingPos === null) {
      const savedIndexRaw = b.durChapterIndex !== undefined ? b.durChapterIndex : b.index;
      const savedIndex = Number(savedIndexRaw);
      const sameChapter = !opts || opts.chapterIndex === undefined || !isFinite(savedIndex) || Number(opts.chapterIndex) === savedIndex;
      if (sameChapter) {
        const pageKey = "bookChapterPage@" + b.name + "_" + (b.author || "");
        const savedPage = Number(R.getCache(pageKey));
        if (isFinite(savedPage) && savedPage > 1) pendingSlidePage = Math.floor(savedPage);
      }
    }
    saveRecent();
    requestWakeLock();
    try {
      await R.ensureReaderData();
    } catch (e) {
      R.toast("阅读辅助数据加载失败：" + R.errText(e), "error");
    }
    await ensureChapterCacheEpoch(b);
    await loadCatalog(false, false);
  }

  let wakeLock = null;
  async function requestWakeLock() {
    try {
      if (cp().keepScreenOn !== false && navigator.wakeLock && navigator.wakeLock.request) {
        releaseWakeLock();
        const lock = await navigator.wakeLock.request("screen");
        if (cp().keepScreenOn === false || !rd.active) {
          try { lock.release(); } catch (e) {}
          return;
        }
        wakeLock = lock;
        if (lock && typeof lock.addEventListener === "function") {
          lock.addEventListener("release", function () { if (wakeLock === lock) wakeLock = null; }, { once: true });
        }
      }
    } catch (e) {}
  }
  function releaseWakeLock() {
    try { if (wakeLock) { wakeLock.release(); wakeLock = null; } } catch (e) {}
  }

  R.openReader = function (book, opts) {
    if (!book) return;
    R.pendingReader = { book: book, opts: opts || null };
    const isReaderHash = location.hash === "#/reader" || location.hash.indexOf("#/reader?") === 0;
    if (isReaderHash) {
      const p = R.pendingReader; R.pendingReader = null;
      readerLoad(p.book, p.opts);
    } else {
      location.hash = "#/reader";
    }
  };
  R.readerLoad = readerLoad;
  R.onReaderRoute = function () {
    const p = R.pendingReader;
    if (p) { R.pendingReader = null; readerLoad(p.book, p.opts); return; }
    if (!rd.active || !rd.book) {
      const fallback = R.store.readingBook || R.store.recent || null;
      if (fallback && fallback.bookUrl) readerLoad(fallback, null);
      else R.go("/");
    }
  };
  R.leaveReader = function () {
    const endingBook = rd.book;
    const endingChapter = (rd.catalog || [])[rd.index] || null;
    finishSourceReadingSession(endingBook, endingChapter);
    saveProgressNow();
    stopSpeech(true); stopAutoReading(true); releaseWakeLock();
    destroyBookMedia();
    if (R.dismissNotice) R.dismissNotice();
    pendingMediaSeek = 0;
    rd.active = false; rd.loaded = false;
    rd.book = null;
    clearEpubShadowView(true);
    resetReaderState();
  };

  function goShelf() {
    const endingBook = rd.book;
    const endingChapter = (rd.catalog || [])[rd.index] || null;
    finishSourceReadingSession(endingBook, endingChapter);
    saveProgressNow();
    stopSpeech(true); stopAutoReading(true); releaseWakeLock();
    destroyBookMedia();
    if (R.dismissNotice) R.dismissNotice();
    pendingMediaSeek = 0;
    rd.active = false;
    R.go("/");
  }

  /* 自定义快捷键动作（对齐原版 Reader keydownHandler / quickKeyHandle） */
  function quickKeyName(ev) {
    const code = ev && ev.code;
    if (code === "Space") return "Space";
    let key = ev && ev.key;
    if (!key && ev && ev.keyCode) {
      key = ({ 37: "ArrowLeft", 38: "ArrowUp", 39: "ArrowRight", 40: "ArrowDown", 27: "Escape", 32: "Space", 33: "PageUp", 34: "PageDown", 35: "End", 36: "Home" })[ev.keyCode];
    }
    if (key === " " || key === "Spacebar") return "Space";
    if (key === "Esc") return "Escape";
    return key || "";
  }
  function isReaderControlTarget(el) {
    if (!el || el === window || el === document || el.nodeType !== 1) return false;
    if (el.isContentEditable) return true;
    const tag = String(el.tagName || "").toUpperCase();
    if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT" || tag === "BUTTON" || tag === "A") return true;
    if (typeof el.closest === "function" && el.closest("[role='button'],[contenteditable='true']")) return true;
    return false;
  }
  function stopQuickEvent(ev) {
    if (ev && ev.preventDefault) ev.preventDefault();
    if (ev && ev.stopPropagation) ev.stopPropagation();
  }
  function goPageEdge(edge) {
    if (isMediaBook(rd.book) || !rd.book) return false;
    const end = edge === "end";
    if (rd.slide) {
      rd.page = end ? Math.max(1, Number(rd.totalPages) || 1) : 1;
      rd.showChrome = false;
      applyPage();
    } else {
      const pg = scroller();
      if (!pg) return false;
      rd.page = end ? Math.max(1, Number(rd.totalPages) || 1) : 1;
      rd.showChrome = false;
      const applyEdge = function () {
        if (!rd.active || !rd.book || isMediaBook(rd.book) || rd.slide) return;
        const top = end ? Math.max(0, pg.scrollHeight - pg.clientHeight) : 0;
        /* 原版 showPage(..., 0) 为瞬时定位；临时覆盖 CSS scroll-behavior:smooth。 */
        const oldBehavior = pg.style.scrollBehavior;
        pg.style.scrollBehavior = "auto";
        pg.scrollTop = top;
        if (oldBehavior) pg.style.scrollBehavior = oldBehavior;
        else pg.style.removeProperty("scroll-behavior");
      };
      applyEdge();
      /* 隐藏工具栏会改变阅读区可用高度，等 DOM 更新后再按新高度钳到真正末尾。 */
      nextTick(function () {
        if (!rd.active || !rd.book || isMediaBook(rd.book) || rd.slide) return;
        applyEdge();
        const settle = function (remaining) {
          if (!rd.active || !rd.book || isMediaBook(rd.book) || rd.slide) return;
          applyEdge();
          if (remaining > 0) {
            if (typeof window.requestAnimationFrame === "function") window.requestAnimationFrame(function () { settle(remaining - 1); });
            else setTimeout(function () { settle(remaining - 1); }, 0);
          } else {
            scheduleSaveProgress();
          }
        };
        settle(1);
      });
    }
    scheduleSaveProgress();
    return true;
  }
  function doQuickAction(action, ev) {
    if (!action) return false;
    if (action === "上一页") {
      stopQuickEvent(ev); rd.showChrome = false; prevPage(); return true;
    }
    if (action === "下一页") {
      stopQuickEvent(ev); rd.showChrome = false; nextPage(); return true;
    }
    if (action === "上半页") {
      if (rd.slide) return false;
      stopQuickEvent(ev); rd.showChrome = false; return scrollPageHalf(-1);
    }
    if (action === "下半页") {
      if (rd.slide) return false;
      stopQuickEvent(ev); rd.showChrome = false; return scrollPageHalf(1);
    }
    if (action === "上一章") {
      stopQuickEvent(ev); prevChapter(); return true;
    }
    if (action === "下一章") {
      stopQuickEvent(ev); rd.page = 1; nextChapter(); return true;
    }
    if (action === "返回") {
      goShelf(); return true;
    }
    if (action === "首页") {
      stopQuickEvent(ev); return goPageEdge("start");
    }
    if (action === "尾页") {
      stopQuickEvent(ev); return goPageEdge("end");
    }
    if (action === "不操作") {
      stopQuickEvent(ev);
      return true;
    }
    return false;
  }
  function handleDefaultQuickKey(key, ev) {
    if (key === "ArrowLeft") {
      stopQuickEvent(ev); rd.showChrome = false;
      if (rd.slide) prevPage(); else prevChapter();
      return true;
    }
    if (key === "ArrowRight") {
      stopQuickEvent(ev); rd.showChrome = false;
      if (rd.slide) nextPage(); else nextChapter();
      return true;
    }
    if (key === "ArrowUp" || key === "PageUp") {
      if (!rd.slide && key !== "PageUp") return false;
      stopQuickEvent(ev); rd.showChrome = false; prevPage(); return true;
    }
    if (key === "ArrowDown" || key === "PageDown") {
      if (rd.slide || key === "PageDown") {
        stopQuickEvent(ev); rd.showChrome = false; nextPage(); return true;
      }
      if (nearChapterBottom(10)) {
        stopQuickEvent(ev);
        rd.page = 1;
        nextChapter();
      }
      return true;
    }
    if (key === "Escape") {
      goShelf(); return true;
    }
    if (key === "Home") {
      stopQuickEvent(ev); return goPageEdge("start");
    }
    if (key === "End") {
      stopQuickEvent(ev); return goPageEdge("end");
    }
    if (key === "Space") {
      if (rd.slide) return false;
      stopQuickEvent(ev); rd.showChrome = false; scrollPageHalf(1); return true;
    }
    return false;
  }
  function handleReaderKeydown(ev, fromEpubFrame) {
    if (!rd.active || rd.editing) return;
    if (document.querySelector(".modal-mask")) return;
    const key = quickKeyName(ev);
    /* Esc 先关闭当前阅读浮层，再由下一次按键执行“返回书架”等用户动作。 */
    if (key === "Escape") {
      if (rd.showMenu) {
        rd.showMenu = false;
        stopQuickEvent(ev);
        return;
      }
      if (rd.showClickZone) {
        rd.showClickZone = false;
        stopQuickEvent(ev);
        return;
      }
      if (rd.selection.show) {
        rd.selection.show = false;
        stopQuickEvent(ev);
        return;
      }
    }
    if (isReaderControlTarget(ev.target)) return;
    if (!fromEpubFrame && isReaderControlTarget(document.activeElement)) return;
    if (rd.showBookSearch || rd.showCatalog || rd.showChangeSource || rd.showBookmarkDialog || rd.showPayDialog) return;
    if (isMediaBook(rd.book)) return;
    if (!key) return;
    const cfg = cp();
    if (cfg.quickKeyMode === "自定义") {
      doQuickAction(cfg.quickKey && cfg.quickKey[key], ev);
      return;
    }
    handleDefaultQuickKey(key, ev);
  }
  function onKeydown(ev) {
    handleReaderKeydown(ev, false);
  }

  R.onConfigChange = function () {
    if (!rd.active) return;
    const c = cp();
    if (isMediaBook(rd.book)) {
      rd.slide = false; rd.scrollRead = false; rd.scroll2 = false;
      if (c.keepScreenOn !== false) requestWakeLock(); else releaseWakeLock();
      return;
    }
    const wasScroll = rd.scrollRead, wasSlide = rd.slide;
    const nextSlide = c.readMethod === "左右滑动" || c.readMethod === "翻页";
    const nextScroll = continuousAllowed(rd.book, c.readMethod);
    const nextScroll2 = c.readMethod === "上下滚动2";
    const modeChanged = wasScroll !== nextScroll || (wasScroll && nextScroll && rd.scroll2 !== nextScroll2);
    const slideChanged = wasSlide !== nextSlide;
    const positionModeChanged = modeChanged || (!wasScroll && !nextScroll && slideChanged);
    let savedIndex = rd.index, savedPos = 0;
    let modePositionToken = null;
    if (positionModeChanged && rd.book && rd.catalog.length) {
      if (wasScroll) { updateVisibleScrollChapter({ updatePos: false }); savedPos = currentContinuousPosition(rd.index); }
      else savedPos = currentChapterPosition();
      /* 旧模式到新模式的像素基准不同；防止排队中的保存先于位置换算写入顶部。 */
      clearTimeout(saveTimer);
      saveTimer = null;
      modePositionToken = { seq: ++modePositionSeq };
      pendingModePosition = { seq: modePositionToken.seq, pos: savedPos };
      /* 即使切换发生在下一帧前就关闭阅读器，书架内存也先保留换算前的正确位置。 */
      rd.chapterPos = savedPos;
      rd.book.durChapterPos = savedPos;
      saveRecent();
    }
    const finishModePosition = function (token, persist) {
      if (!token || !pendingModePosition || pendingModePosition.seq !== token.seq) return false;
      pendingModePosition = null;
      if (persist && rd.active && rd.book) scheduleSaveProgress(0);
      return true;
    };
    rd.slide = nextSlide;
    rd.scrollRead = nextScroll;
    rd.scroll2 = nextScroll2;
    try { const ef = document.querySelector(".reader-epub-frame"); if (ef) applyEpubNight(ef); } catch (e) {}
    if (epubShadowMode.value) applyEpubShadowStyle();
    if (positionModeChanged && rd.book && rd.catalog.length) {
      if (nextScroll) {
        loadScrollWindowAt(savedIndex, { startIndex: savedIndex, activeIndex: savedIndex, position: savedPos, showLoading: true })
          .then(function () { finishModePosition(modePositionToken, true); })
          .catch(function () { finishModePosition(modePositionToken, false); });
      } else if (wasScroll) {
        rd.chapterWindow = [];
        rd.scrollLoadingNext = false;
        rd.scrollNextError = "";
        rd.scrollNextFailedIndex = -1;
        rd.pendingPos = savedPos;
        if (rd.slide) {
          const pg = scroller();
          if (pg) {
            const previousBehavior = pg.style.scrollBehavior;
            pg.style.scrollBehavior = "auto";
            pg.scrollTop = 0;
            pg.style.scrollBehavior = previousBehavior;
          }
        }
        getContent(savedIndex, false)
          .then(function () { finishModePosition(modePositionToken, true); })
          .catch(function () { finishModePosition(modePositionToken, false); });
      } else if (slideChanged) {
        /*
         * 翻页与纵向阅读共用同一份章节像素位置，但 DOM 分别用 transform 和 scrollTop
         * 表示。切换后重新量一次内容高度，再把位置写回新载体，避免落到章节顶部。
         */
        nextTick(function () {
          if (!rd.active || !rd.book || rd.scrollRead) return;
          if (!pendingModePosition || pendingModePosition.seq !== modePositionToken.seq) return;
          const pg = scroller();
          if (!pg) return;
          computePages();
          if (rd.slide) {
            const previousBehavior = pg.style.scrollBehavior;
            pg.style.scrollBehavior = "auto";
            pg.scrollTop = 0;
            pg.style.scrollBehavior = previousBehavior;
            const step = Math.max(1, Number(rd.pageHeight) || 1);
            rd.page = Math.max(1, Math.min(Math.max(1, Number(rd.totalPages) || 1), Math.floor(savedPos / step) + 1));
          } else {
            const max = Math.max(0, pg.scrollHeight - pg.clientHeight);
            const previousBehavior = pg.style.scrollBehavior;
            pg.style.scrollBehavior = "auto";
            pg.scrollTop = Math.min(max, Math.max(0, savedPos));
            pg.style.scrollBehavior = previousBehavior;
          }
          rd.chapterPos = currentChapterPosition();
          finishModePosition(modePositionToken, true);
        });
      } else {
        nextTick(() => { computePages(); });
      }
    } else {
      nextTick(() => { computePages(); });
    }
    if (c.keepScreenOn !== false) requestWakeLock(); else releaseWakeLock();
  };

  /*
   * 从书架详情或阅读器内保存逐书配置后，服务端可能已反转目录并重映射
   * durChapterIndex。这里按当前章节 URL 重新匹配新目录，保持正在阅读的内容。
   */
  R.onBookConfigSaved = async function (saved) {
    if (!rd.active || !rd.book || !saved || rd.book.bookUrl !== saved.bookUrl) return;
    rd.book = Object.assign({}, rd.book, saved);
    applyMediaBookSettings(rd.book);
    if (R.store.readingBook && R.store.readingBook.bookUrl === rd.book.bookUrl) {
      R.store.readingBook = Object.assign({}, R.store.readingBook, saved);
    }
    await loadCatalog(false, true);
    saveRecent();
  };

  /* ---------- 组件 ---------- */
  C["app-reader"] = {
    name: "app-reader",
    setup() {
      const store = R.store;
      const clock = ref(R.fmtClock());
      let clockTimer = null, resizeTimer = null;
      const isNight = computed(() => cp().themeType === "night");
      function onResize() {
        clearTimeout(resizeTimer);
        resizeTimer = setTimeout(() => { if (rd.active) computePages(); }, 120);
      }
      function onWakeVisibility() {
        if (rd.active && document.visibilityState === "visible" && cp().keepScreenOn !== false) requestWakeLock();
        else if (!rd.active || cp().keepScreenOn === false) releaseWakeLock();
      }
      function onReaderPageHide() {
        if (!rd.active || !isMediaBook(rd.book)) return;
        saveMediaLocalProgress();
        saveRecent();
      }
      onMounted(() => {
        refreshVoices();
        try { if (window.speechSynthesis) window.speechSynthesis.onvoiceschanged = refreshVoices; } catch (e) {}
        clockTimer = setInterval(() => { clock.value = R.fmtClock(); }, 20000);
        window.addEventListener("keydown", onKeydown);
        window.addEventListener("resize", onResize);
        window.addEventListener("pagehide", onReaderPageHide);
        document.addEventListener("visibilitychange", onWakeVisibility);
        document.addEventListener("fullscreenchange", onWakeVisibility);
      });
      onBeforeUnmount(() => {
        clearInterval(clockTimer);
        clearTimeout(resizeTimer);
        clearTimeout(customPressTimer);
        window.removeEventListener("keydown", onKeydown);
        window.removeEventListener("resize", onResize);
        window.removeEventListener("pagehide", onReaderPageHide);
        document.removeEventListener("visibilitychange", onWakeVisibility);
        document.removeEventListener("fullscreenchange", onWakeVisibility);
        if (rd.active) {
          finishSourceReadingSession(rd.book, (rd.catalog || [])[rd.index] || null);
          saveProgressNow();
        }
        rd.active = false;
        resetReaderState();
        pendingMediaSeek = 0;
        releaseWakeLock();
        try { if (window.speechSynthesis) window.speechSynthesis.onvoiceschanged = null; } catch (e) {}
      });
      function openInfo() {
        rd.showMenu = false;
        const shelf = (store.shelfBooks || []).find(b => b.bookUrl === rd.book.bookUrl);
        R.openBookInfo(shelf || rd.book);
      }
      async function triggerCustomButton(longPress) {
        const book = rd.book;
        if (!book) return;
        const chapter = (rd.catalog || [])[rd.index] || null;
        rd.showMenu = false;
        const res = await R.dispatchSourceEvent(
          book,
          longPress ? "longClickCustomButton" : "clickCustomButton",
          chapter,
          null
        );
        if (res && res.ran) {
          R.toast(longPress ? "已执行书源长按操作" : "已执行书源操作", "success");
        } else if (res && res.ran === false) {
          R.toast(
            currentSourceSummary.value && currentSourceSummary.value.eventListener
              ? "书源未配置回调脚本"
              : "书源未启用事件监听",
            "info"
          );
        }
      }
      function onCustomPointerDown(ev) {
        if (!ev || ev.pointerType === "mouse") return;
        customLongPressFired = false;
        clearTimeout(customPressTimer);
        customPressTimer = setTimeout(() => {
          customLongPressFired = true;
          triggerCustomButton(true);
        }, 650);
      }
      function onCustomPointerUp() {
        clearTimeout(customPressTimer);
        customPressTimer = null;
      }
      function onCustomClick() {
        if (customLongPressFired) {
          customLongPressFired = false;
          return;
        }
        triggerCustomButton(false);
      }
      function backShelf() {
        rd.showMenu = false;
        goShelf();
      }
      async function openShelfSwitch() {
        rd.showMenu = false;
        rd.showChrome = true;
        rd.shelfSwitchKeyword = "";
        resetShelfSwitchWindow();
        await saveProgressNow();
        try { await R.loadBookshelf(false); } catch (e) {}
        rd.showShelfSwitch = true;
      }
      async function switchShelfBook(book) {
        if (!book) return;
        if (rd.book && book.bookUrl === rd.book.bookUrl) {
          rd.showShelfSwitch = false;
          return;
        }
        await saveProgressNow();
        rd.showShelfSwitch = false;
        R.openReader(Object.assign({}, book), {
          chapterIndex: Number(book.durChapterIndex) || 0,
          chapterPos: Number(book.durChapterPos) || 0
        });
      }
      const canChangeLocalTocRule = computed(() => {
        const b = rd.book;
        return !!b && String(b.origin || "") === "loc_book" && R.importTocRulesForBook(b).length > 0;
      });
      async function openTocRuleDialog() {
        if (!canChangeLocalTocRule.value) return;
        rd.showMenu = false;
        await saveProgressNow();
        rd.tocRules = R.importTocRulesForBook(rd.book);
        rd.showTocRules = true;
      }
      async function applyTocRule(rule) {
        try {
          const candidate = Object.assign({}, rd.book, { tocUrl: String(rule || "") });
          R.toast("正在按所选规则重新解析目录…", "info");
          const res = await R.http.post("/getChapterListByRule", candidate, {}, { timeout: 120000 });
          const updated = Object.assign({}, candidate, res.data && res.data.book ? res.data.book : {});
          updated.tocUrl = String(rule || "");
          await R.http.post("/saveBook", updated, {}, {});
          const shelfIndex = (store.shelfBooks || []).findIndex(function (b) { return b && b.bookUrl === updated.bookUrl; });
          if (shelfIndex >= 0) store.shelfBooks.splice(shelfIndex, 1, Object.assign({}, store.shelfBooks[shelfIndex], updated));
          rd.showTocRules = false;
          R.openReader(updated, { chapterIndex: 0, chapterPos: 0 });
          R.toast("目录规则已更新", "success");
        } catch (e) {
          R.toast("更新目录规则失败：" + R.errText(e), "error");
        }
      }
      function openCatalog() {
        rd.showChrome = true;
        rd.showMenu = false;
        rd.catKeyword = "";
        resetCatalogWindow();
        rd.showCatalog = true;
      }
      async function copyPayUrl() {
        if (!rd.payUrl) return;
        await R.copyText(rd.payUrl, "购买链接已复制");
      }
      async function payChapter() {
        const book = rd.book;
        const chapter = currentChapterMeta.value;
        if (!book || !chapter || rd.payLoading) return;
        rd.showMenu = false;
        if (!currentChapterIsVip.value || currentChapterIsPay.value) return;
        const ok = await R.confirm(
          "将通过当前书源执行购买操作。若书源返回购买链接，会在新标签页打开；若确认购买成功，则刷新本章。",
          "购买本章 · " + displayChapterTitle.value,
          { confirmText: rd.payLoading ? "处理中…" : "继续购买" }
        );
        if (!ok) return;
        rd.payLoading = true;
        try {
          const res = await R.http.post(
            "/payAction",
            { url: book.bookUrl, index: rd.index },
            {},
            { silent: true, retry: false, timeout: 60000 }
          );
          const data = res && res.data ? res.data : {};
          if (data.action === "url") {
            const url = String(data.url || "").trim();
            if (!/^https?:\/\//i.test(url)) throw new Error("购买链接协议不受支持");
            rd.payUrl = url;
            rd.showPayDialog = true;
            try { window.open(url, "_blank", "noopener,noreferrer"); } catch (e) {}
          } else if (data.action === "reload") {
            cacheDel(book.bookUrl, rd.index);
            await browserCacheRemove(book, rd.index);
            R.toast("购买已确认，正在刷新目录和本章…", "success");
            await loadCatalog(true, true);
          } else {
            R.toast("购买操作已执行", "success");
          }
        } catch (e) {
          R.toast("购买操作失败：" + R.errText(e), "error");
        } finally {
          rd.payLoading = false;
        }
      }
      function openSettings() { rd.showChrome = true; R.openReadSettings(); }
      function onPageSlider() {
        if (rd.slide) { applyPage(); return; }
        const pg = scroller();
        if (pg) pg.scrollTop = Math.round((Number(rd.page) - 1) / Math.max(1, rd.totalPages - 1) * (pg.scrollHeight - pg.clientHeight));
      }
      function gotoFromCatalog(i) { rd.showCatalog = false; gotoChapter(i); }
      const catalogListRef = ref(null);
      async function scrollCatalog(which) {
        let expanded = false;
        if (which === "bottom" && catRemaining.value > 0) {
          rd.catLimit = catFiltered.value.length;
          expanded = true;
          await nextTick();
        }
        const el = catalogListRef.value;
        if (!el) return;
        el.scrollTo({ top: which === "top" ? 0 : el.scrollHeight, behavior: expanded ? "auto" : "smooth" });
      }
      function showClickZones() { rd.showMenu = false; rd.showClickZone = !rd.showClickZone; }
      function hideChrome() { rd.showMenu = false; rd.showChrome = false; }
      function topOrBottom(which) {
        rd.showMenu = false;
        const pg = scroller(); if (!pg) return;
        if (rd.slide) { rd.page = which === "top" ? 1 : rd.totalPages; pageSaveTouched = true; }
        else pg.scrollTop = which === "top" ? 0 : pg.scrollHeight;
        if (rd.scrollRead) {
          updateVisibleScrollChapter({ updatePos: false });
          rd.chapterPos = currentContinuousPosition(rd.index);
        }
        scheduleSaveProgress();
      }
      const canEditBook = computed(() => {
        const b = rd.book;
        return !!b && !isMediaBook(b) && !isEpubBook(b) && !isCbzBook(b) && !isPdfBook(b);
      });
      const canReadOriginal = computed(() => canReadOriginalBook(rd.book));
      const canViewRaw = computed(() => canEditRawBook(rd.book));
      const canCacheBook = computed(() => {
        const b = rd.book;
        return !!b && !isMediaBook(b) && !isEpubBook(b);
      });
      const clickZoneLayout = computed(() => {
        const mode = cp().clickMethod || "自动";
        if (mode === "固定模式") {
          return { kind: "fixed", title: "固定模式 · 点击区域", hint: "中心区域显示菜单，其余位置按原版规则翻页" };
        }
        if (mode === "下一页") {
          return { kind: "next", title: "下一页 · 点击区域", hint: "中心区域显示菜单，其余位置翻到下一页" };
        }
        if (mode === "不翻页") {
          return { kind: "none", title: "不翻页 · 点击区域", hint: "点击任意位置显示或隐藏菜单" };
        }
        return {
          kind: rd.slide ? "auto-x" : "auto-y",
          title: "自动 · " + (rd.slide ? "左右" : "上下") + "翻页",
          hint: "中心区域显示菜单，外侧按方向翻页"
        };
      });
      const chromeProgressPct = computed(() => {
        const total = rd.catalog.length || 0;
        if (!total) return 0;
        if (rd.slide && Number(rd.totalPages) > 0) return Math.max(0, Math.min(100, (Number(rd.page || 1) / Number(rd.totalPages)) * 100));
        return Math.max(0, Math.min(100, ((Number(rd.index) || 0) + 1) / total * 100));
      });
      return {
        rd, store, R, isNight, clock, chromeProgressPct,
        rootStyle, popupStyle, contentStyle, innerStyle, chapterTitle, displayChapterTitle,
        chapterTitleText, currentChapterIsVip, currentChapterIsPay, canPayCurrentChapter,
        payChapter, copyPayUrl, showChapterHead,
        catFiltered, catVisible, catRemaining, catViewDescending, canCustomButton, loadMoreCatalog,
        shelfSwitchFiltered, shelfSwitchVisible, shelfSwitchRemaining, loadMoreShelfSwitch,
        rdBookmarks, voices,
        isAudioMode, isVideoMode, isMediaMode, mediaCoverSrc, bookInitial, mediaDisplayTime, mediaLoadingText, formatMediaTime,
        mediaPlayModeInfo, mediaPlayModeIcon, mediaLyricWindow, mediaCreditsSummary, mediaVideoPositionLabel,
        mediaSpeedPresets: ME.PLAY_SPEED_PRESETS,
        canEditBook, canReadOriginal, canViewRaw, canCacheBook,
        clickZoneLayout,
        epubSrc, epubUrl, epubShadowMode, epubShadowHost, onEpubFrameLoad, retryEpubShadow,
        backShelf, openShelfSwitch, switchShelfBook, canChangeLocalTocRule, openTocRuleDialog, applyTocRule,
        openInfo, triggerCustomButton, onCustomPointerDown, onCustomPointerUp, onCustomClick,
        openCatalog, openSettings, onPageSlider, gotoFromCatalog,
        catalogListRef, scrollCatalog,
        showClickZones, hideChrome, topOrBottom,
        gotoChapter, nextChapter, prevChapter, nextPage, prevPage, refreshContent, refreshCatalog,
        pageStep, onScroll, onReaderClick, onSelectionEnd, closeSelection, selectionAddRule, selectionAddBookmark,
        toggleEditContent, cancelEdit, saveEdit, readOriginal, readRawContent,
        toggleAutoReading, cacheChapters, cancelCaching, applyPage,
        retryScrollChapter, retryScrollNext,
        addBookmark, openBookmarkDialog, jumpBookmark, removeBookmark,
        openBookSearch, runBookSearch, loadMoreSearch, jumpSearchResult, onSearchListScroll, restoreSearchScroll,
        openChangeSource, useSource, discoverAllSources, continueOrRestartSources, refreshChangeSources, stopSourceSearch, onChangeSourceShow,
        toggleBookAudio, mediaSeekBy, onMediaScrubInput, onMediaScrubCommit, setMediaVolume, toggleMediaMute,
        mediaPrevChapter, mediaNextChapter, retryBookMedia, onMediaCoverError,
        cycleMediaPlayMode, setMediaPlaySpeed, openMediaCreditsSettings, setMediaCredit, resetMediaCredits,
        openVideoEpisodes, previewVideoVolume, selectVideoEpisode, selectVideoQuality, toggleVideoDanmaku,
        toggleSpeech, speechPrev, speechNext, toggleReadBar, speechStop: () => stopSpeech(),
        changeSpeechRate, changeSpeechPitch, changeSpeechMinutes, voiceListForType, onTtsTypeChange, onVoiceChange, onCacheTTSChange,
        openHttpTTSDialog, fetchVoices: refreshVoices,
        isSlideRead: computed(() => store.miniInterface && rd.slide)
      };
    },
    template: `
    <div class="reader-root" :class="{ night: isNight, slide: rd.slide, scrollRead: rd.scrollRead, scroll2: rd.scroll2, mini: store.miniInterface, chromeHidden: !rd.showChrome, editing: rd.editing, mediaMode: isMediaMode, audioMode: isAudioMode, videoMode: isVideoMode }" :style="rootStyle">
      <template v-if="rd.active && rd.book">
        <header class="reader-bar reader-top" v-show="rd.showChrome" :style="popupStyle">
          <button class="icon-btn" title="切换书架书籍" aria-label="切换书架书籍" @click="openShelfSwitch"><r-icon name="back" :size="20" /></button>
          <button class="rbar-title" type="button" @click="openCatalog" aria-label="打开目录">
            <span class="rbar-name ellipsis">{{ rd.book.name }}</span>
            <span class="rbar-chapter ellipsis">
              <span v-if="currentChapterIsVip" class="chapter-flag" :class="currentChapterIsPay ? 'is-paid' : 'is-vip'">{{ currentChapterIsPay ? '已购' : 'VIP' }}</span>
              <span class="rbar-chapter-text ellipsis">{{ displayChapterTitle }}</span>
            </span>
          </button>
          <span class="rbar-time small">{{ clock }}</span>
          <button v-if="!isMediaMode" class="icon-btn bookmark-btn" title="书签" :aria-label="rdBookmarks.length ? ('书签，共 ' + rdBookmarks.length + ' 条') : '书签'" @click="openBookmarkDialog"><r-icon name="bookmark" :size="20" /><span v-if="rdBookmarks.length" class="bm-count">{{ rdBookmarks.length }}</span></button>
          <button class="icon-btn" title="更多" aria-label="更多" aria-haspopup="menu" :aria-expanded="rd.showMenu ? 'true' : 'false'" @click="rd.showMenu = !rd.showMenu"><r-icon name="more" :size="20" /></button>
          <div class="rmenu" v-if="rd.showMenu" role="menu" aria-label="更多操作" @click.stop>
            <button class="rmenu-item" type="button" role="menuitem" @click="openInfo">书籍信息</button>
            <button v-if="canCustomButton" class="rmenu-item" type="button" role="menuitem"
              @click="onCustomClick" @contextmenu.prevent="triggerCustomButton(true)"
              @pointerdown="onCustomPointerDown" @pointerup="onCustomPointerUp" @pointercancel="onCustomPointerUp"
              title="点击执行书源定制按钮，右键或长按执行长按事件">定制按钮</button>
            <button v-if="canEditBook" class="rmenu-item" type="button" role="menuitem" @click="toggleEditContent">{{ rd.editing ? '保存正文' : '编辑正文' }}</button>
            <button v-if="canChangeLocalTocRule" class="rmenu-item" type="button" role="menuitem" @click="openTocRuleDialog">修改目录规则</button>
            <button v-if="canReadOriginal" class="rmenu-item" type="button" role="menuitem" @click="readOriginal">查看原文</button>
            <button v-if="canViewRaw" class="rmenu-item" type="button" role="menuitem" @click="readRawContent">查看原始正文</button>
            <button class="rmenu-item" type="button" role="menuitem" @click="rd.showMenu = false; refreshContent()">刷新正文</button>
            <button class="rmenu-item" type="button" role="menuitem" @click="rd.showMenu = false; refreshCatalog()">刷新目录</button>
            <button v-if="canPayCurrentChapter" class="rmenu-item rmenu-pay" type="button" role="menuitem" :disabled="rd.payLoading" @click="payChapter">
              <span>{{ rd.payLoading ? '正在处理购买…' : '购买本章' }}</span>
              <span class="chapter-flag is-vip">VIP</span>
            </button>
            <button class="rmenu-item" type="button" role="menuitem" @click="openChangeSource">换源</button>
            <template v-if="!isMediaMode">
              <hr class="menu-sep" />
              <button class="rmenu-item" type="button" role="menuitem" @click="toggleAutoReading">{{ rd.autoReading ? '停止自动阅读' : '自动阅读' }}</button>
              <template v-if="canCacheBook">
                <button class="rmenu-item rmenu-cache-toggle" type="button" role="menuitem" :aria-expanded="rd.showCacheMenu ? 'true' : 'false'" @click="rd.showCacheMenu = !rd.showCacheMenu">缓存章节</button>
                <div class="cache-sub" v-if="rd.showCacheMenu">
                  <template v-if="!rd.cacheTask.running">
                    <button class="rmenu-item" type="button" role="menuitem" @click="cacheChapters(50)">缓存后面 50 章</button>
                    <button class="rmenu-item" type="button" role="menuitem" @click="cacheChapters(100)">缓存后面 100 章</button>
                    <button class="rmenu-item" type="button" role="menuitem" @click="cacheChapters('all')">缓存后面全部</button>
                  </template>
                  <template v-else>
                    <div class="muted small" style="padding:6px 12px">正在缓存 {{ rd.cacheTask.done }} / {{ rd.cacheTask.total }} 章…</div>
                    <button class="rmenu-item danger" type="button" role="menuitem" @click="cancelCaching">停止缓存</button>
                  </template>
                </div>
              </template>
              <hr class="menu-sep" />
              <button class="rmenu-item" type="button" role="menuitem" @click="topOrBottom('top')">跳到顶部</button>
              <button class="rmenu-item" type="button" role="menuitem" @click="topOrBottom('bottom')">跳到底部</button>
              <button class="rmenu-item" type="button" role="menuitem" @click="showClickZones">点击区域提示：{{ rd.showClickZone ? '开' : '关' }}</button>
            </template>
            <hr class="menu-sep" />
            <button class="rmenu-item" type="button" role="menuitem" @click="hideChrome">隐藏工具栏</button>
          </div>
        </header>

        <div id="reader-page" class="reader-page" role="region" aria-label="正文阅读区" tabindex="0" :style="contentStyle" @scroll="onScroll" @click="onReaderClick" @mouseup="onSelectionEnd" @touchend="onSelectionEnd">
          <div id="reader-inner" class="reader-inner" :style="innerStyle">
            <div v-if="rd.loading" class="reader-state"><r-loading :text="mediaLoadingText" /></div>
            <div v-else-if="rd.loadingCatalog" class="reader-state"><r-loading text="正在加载目录…" /></div>
            <div v-else-if="rd.error && !rd.catalog.length" class="reader-state">
              <r-empty :title="rd.error" hint="新书源已切换，可重试加载目录或返回书架稍后再试">
                <button class="btn primary small" type="button" @click="refreshCatalog">重试加载目录</button>
              </r-empty>
            </div>
            <div v-else-if="rd.editing" class="reader-edit" @click.stop>
              <textarea class="editor-area reader-textarea" v-model="rd.editText" spellcheck="false" aria-label="编辑章节正文"></textarea>
              <div class="reader-edit-foot">
                <button class="btn ghost small" @click="cancelEdit">取消</button>
                <button class="btn primary small" @click="saveEdit">保存正文</button>
              </div>
            </div>
            <template v-else>
              <div v-if="!isMediaMode && !rd.loading && !rd.error && canPayCurrentChapter" class="reader-pay-banner" role="status" @click.stop>
                <div class="reader-pay-copy">
                  <span class="chapter-flag is-vip">VIP</span>
                  <span><strong>本章尚未购买</strong><small>源站可能只返回试读内容</small></span>
                </div>
                <button class="btn primary small" type="button" :disabled="rd.payLoading" @click="payChapter">{{ rd.payLoading ? '处理中…' : '购买本章' }}</button>
              </div>
              <div v-if="isMediaMode && rd.error" class="reader-media-error reader-state">
                <r-empty :title="'媒体章节加载失败'" :hint="rd.error">
                  <button class="btn primary small" type="button" @click="retryBookMedia">重试加载</button>
                </r-empty>
              </div>
              <div v-else-if="isMediaMode && isAudioMode" class="reader-media reader-audio" role="region" aria-label="音频播放器">
                <audio id="reader-audio-el" class="reader-audio-el" preload="preload"></audio>
                <div class="audio-cover">
                  <div class="audio-cover-fallback" aria-hidden="true">{{ bookInitial }}</div>
                  <img v-if="mediaCoverSrc && !rd.media.coverFailed" :src="mediaCoverSrc" alt="" @error="onMediaCoverError" />
                </div>
                <div class="audio-main">
                  <div class="audio-kicker">
                    <span class="tag">有声书</span>
                    <span class="audio-count">{{ rd.index + 1 }} / {{ Math.max(1, rd.catalog.length) }}</span>
                  </div>
                  <h2 class="audio-title">{{ displayChapterTitle }}</h2>
                  <p class="audio-book-meta">
                    <span>{{ rd.book.name }}</span>
                    <span v-if="rd.book.author"> · {{ rd.book.author }}</span>
                  </p>
                  <div class="audio-lyric" v-if="rd.media.lyricLines.length" aria-label="歌词">
                    <div class="audio-lyric-line is-prev">{{ mediaLyricWindow.prev || ' ' }}</div>
                    <div class="audio-lyric-line is-current">{{ mediaLyricWindow.current }}</div>
                    <div class="audio-lyric-line is-next">{{ mediaLyricWindow.next || ' ' }}</div>
                  </div>
                  <div class="audio-timeline">
                    <input class="media-range" type="range" min="0" :max="Math.max(0, rd.media.duration || 0)" step="0.1" :value="mediaDisplayTime" :style="{ '--media-progress': ((rd.media.duration > 0 ? Math.max(0, Math.min(100, (mediaDisplayTime / rd.media.duration) * 100)) : 0) + '%') }" aria-label="播放进度" @input="onMediaScrubInput" @change="onMediaScrubCommit" />
                    <div class="audio-times">
                      <span>{{ formatMediaTime(mediaDisplayTime) }}</span>
                      <span>{{ formatMediaTime(rd.media.duration) }}</span>
                    </div>
                  </div>
                  <div class="audio-controls" role="group" aria-label="音频播放控制">
                    <button class="media-icon-btn" type="button" title="后退 15 秒" aria-label="后退 15 秒" @click="mediaSeekBy(-15)">
                      <span class="skip-glyph"><r-icon name="rewind15" :size="26" /><b>15</b></span>
                    </button>
                    <button class="media-icon-btn" type="button" title="上一章" aria-label="上一章" @click="mediaPrevChapter"><r-icon name="prev" :size="23" /></button>
                    <button class="media-play-btn" type="button" :title="rd.media.playing ? '暂停' : '播放'" :aria-label="rd.media.playing ? '暂停' : '播放'" :aria-pressed="rd.media.playing ? 'true' : 'false'" @click="toggleBookAudio"><r-icon :name="rd.media.playing ? 'pause' : 'play'" :size="25" /></button>
                    <button class="media-icon-btn" type="button" title="下一章" aria-label="下一章" @click="mediaNextChapter"><r-icon name="next" :size="23" /></button>
                    <button class="media-icon-btn" type="button" title="前进 15 秒" aria-label="前进 15 秒" @click="mediaSeekBy(15)">
                      <span class="skip-glyph"><r-icon name="forward15" :size="26" /><b>15</b></span>
                    </button>
                  </div>
                  <div class="audio-settings" role="group" aria-label="音频播放设置">
                    <button class="media-option-btn" type="button" :title="mediaPlayModeInfo.hint" :aria-label="'播放模式：' + mediaPlayModeInfo.label + '，点击切换'" @click="cycleMediaPlayMode">
                      <r-icon :name="mediaPlayModeIcon" :size="16" />
                      <span>{{ mediaPlayModeInfo.label }}</span>
                    </button>
                    <label class="media-option-field" title="播放倍速">
                      <r-icon name="speed" :size="16" />
                      <span class="media-option-label">倍速</span>
                      <select class="media-select" :value="rd.media.playSpeed" aria-label="播放倍速" @change="setMediaPlaySpeed($event.target.value)">
                        <option v-for="speed in mediaSpeedPresets" :key="speed" :value="speed">{{ speed }}×</option>
                      </select>
                    </label>
                    <button class="media-option-btn" type="button" title="设置自动跳过的片头与片尾" @click="openMediaCreditsSettings">
                      <r-icon name="skipCredits" :size="16" />
                      <span>{{ mediaCreditsSummary }}</span>
                    </button>
                  </div>
                  <div class="audio-volume">
                    <button class="media-volume-btn" type="button" :title="rd.media.volume > 0 ? '静音' : '恢复音量'" :aria-label="rd.media.volume > 0 ? '静音' : '恢复音量'" @click="toggleMediaMute"><r-icon :name="rd.media.volume > 0 ? 'volume' : 'volumeOff'" :size="19" /></button>
                    <input class="media-range volume-range" type="range" min="0" max="100" step="1" :value="rd.media.volume" :style="{ '--media-progress': rd.media.volume + '%' }" aria-label="音量" @input="setMediaVolume($event.target.value)" />
                    <span class="audio-vol-value">{{ rd.media.volume }}%</span>
                  </div>
                  <div class="audio-buffering" v-if="rd.media.loading"><span class="audio-buffer-dot" aria-hidden="true"></span>正在缓冲音频…</div>
                  <div class="reader-media-inline-error" v-if="rd.media.error" role="alert">
                    <span>{{ rd.media.error }}</span>
                    <button class="btn ghost small" type="button" @click="retryBookMedia">重试</button>
                  </div>
                </div>
              </div>
              <div v-else-if="isMediaMode && isVideoMode" class="reader-media reader-video" role="region" aria-label="视频播放器">
                <div class="video-frame">
                  <div id="reader-video-host" class="reader-video-host"></div>
                  <div v-if="rd.media.danmakuItems.length && rd.media.showDanmaku && rd.media.danmakuActive.length" class="reader-danmaku-layer" aria-hidden="true">
                    <span v-for="(item, index) in rd.media.danmakuActive" :key="item.id" class="reader-danmaku-item" :style="{ top: (12 + (index % 4) * 26) + 'px', color: item.color }">{{ item.text }}</span>
                  </div>
                  <div v-if="rd.media.loading && !rd.media.videoReady" class="video-loading"><r-loading text="正在准备视频…" /></div>
                </div>
                <div class="video-caption">
                  <div class="video-info">
                    <span class="tag">视频</span>
                    <strong>{{ displayChapterTitle }}</strong>
                    <span class="muted small">{{ rd.book.name }}<template v-if="rd.book.author"> · {{ rd.book.author }}</template></span>
                  </div>
                  <span class="audio-count">{{ mediaVideoPositionLabel || ((rd.index + 1) + ' / ' + Math.max(1, rd.catalog.length)) }}</span>
                </div>
                <div class="video-settings" role="group" aria-label="视频播放设置">
                  <label v-if="rd.media.videoQuality.length > 1" class="media-option-field" title="切换清晰度线路">
                    <span class="media-option-label">清晰度</span>
                    <select class="media-select" :value="rd.media.videoQualityIndex" aria-label="清晰度线路" @change="selectVideoQuality($event.target.value)">
                      <option v-for="quality in rd.media.videoQuality" :key="quality.index" :value="quality.index">{{ quality.name }}</option>
                    </select>
                  </label>
                  <button v-if="rd.media.videoEpisodes.length" class="media-option-btn" type="button" title="打开选集与线路" @click="openVideoEpisodes">
                    <r-icon name="episodes" :size="16" />
                    <span>选集</span>
                    <b>{{ mediaVideoPositionLabel }}</b>
                  </button>
                  <button v-if="rd.media.danmakuItems.length" class="media-option-btn" type="button" :aria-pressed="rd.media.showDanmaku ? 'true' : 'false'" :class="{ active: rd.media.showDanmaku }" title="显示或隐藏本章弹幕" @click="toggleVideoDanmaku">
                    <r-icon name="danmaku" :size="16" />
                    <span>弹幕</span>
                    <b>{{ rd.media.danmakuItems.length }}</b>
                  </button>
                  <label class="media-option-field" title="播放倍速">
                    <r-icon name="speed" :size="16" />
                    <span class="media-option-label">倍速</span>
                    <select class="media-select" :value="rd.media.playSpeed" aria-label="视频播放倍速" @change="setMediaPlaySpeed($event.target.value)">
                      <option v-for="speed in mediaSpeedPresets" :key="speed" :value="speed">{{ speed }}×</option>
                    </select>
                  </label>
                </div>
                <div class="reader-media-inline-error" v-if="rd.media.error" role="alert">
                  <span>{{ rd.media.error }}</span>
                  <button class="btn ghost small" type="button" @click="retryBookMedia">重试</button>
                </div>
              </div>
              <div v-else-if="epubSrc" class="reader-epub" :class="{ 'reader-epub-shadow': epubShadowMode }">
                <iframe v-if="!epubShadowMode" class="reader-epub-frame" :src="epubUrl" :title="chapterTitle || rd.book.name || 'EPUB 章节'" sandbox="allow-same-origin" @load="onEpubFrameLoad"></iframe>
                <div v-else class="reader-epub-shadow-wrap">
                  <div v-if="rd.epubShadowLoading" class="reader-state"><r-loading text="正在解析 EPUB…" /></div>
                  <div v-else-if="rd.epubShadowError" class="reader-state">
                    <r-empty :title="rd.epubShadowError" hint="可以重试解析，或在阅读设置中切回 iframe。">
                      <button class="btn primary small" type="button" @click.stop="retryEpubShadow">重试解析</button>
                    </r-empty>
                  </div>
                  <div v-show="!rd.epubShadowLoading && !rd.epubShadowError" ref="epubShadowHost" class="reader-shadow-host" role="document" :aria-label="(chapterTitle || rd.book.name || 'EPUB') + ' 正文'"></div>
                </div>
              </div>
              <div v-else-if="rd.scrollRead" class="reader-scroll-list">
                <section v-for="ch in rd.chapterWindow" :key="ch.index" class="reader-chapter chapter-content reading-chapter" :class="{ 'reading-chapter-active': ch.index === rd.index, 'is-error': ch.error }" :data-index="ch.index">
                  <h2 class="rd-chapter-head" v-if="showChapterHead && ch.title">
                    <span v-if="ch.isVip" class="chapter-flag" :class="ch.isPay ? 'is-paid' : 'is-vip'">{{ ch.isPay ? '已购' : 'VIP' }}</span>
                    {{ chapterTitleText(ch.title, ch.isVip) }}
                  </h2>
                  <div class="reader-content" :key="rd.renderVersion" v-html="ch.html"></div>
                  <div v-if="ch.error" class="reader-chapter-retry">
                    <button class="btn ghost small" type="button" @click.stop="retryScrollChapter(ch.index)">重试本章</button>
                  </div>
                </section>
              </div>
              <template v-else>
                <h2 class="rd-chapter-head" v-if="showChapterHead && chapterTitle">{{ displayChapterTitle }}</h2>
                <div class="reader-content" :key="rd.renderVersion" v-html="rd.contentHtml"></div>
              </template>
            </template>
            <div class="reader-next-tip" v-if="!isMediaMode && !rd.slide && !rd.scrollRead && !rd.loading && !rd.editing && rd.catalog.length">
              <button class="btn ghost small" @click.stop="nextChapter">加载下一章</button>
            </div>
            <div class="reader-scroll-status" v-if="rd.scrollRead && !rd.loading && !rd.editing && (rd.scrollLoadingNext || rd.scrollNextError)">
              <span v-if="rd.scrollLoadingNext" class="small muted">正在加载下一章…</span>
              <template v-else>
                <span class="small muted">下一章加载失败</span>
                <button class="btn ghost small" type="button" @click.stop="retryScrollNext">重试</button>
              </template>
            </div>
          </div>
        </div>

        <div class="click-zone" :class="'cz-' + clickZoneLayout.kind" v-if="!isMediaMode && rd.showClickZone && rd.showChrome" @click.stop="rd.showClickZone = false">
          <div class="cz-guide">
            <template v-if="clickZoneLayout.kind === 'fixed'">
              <div class="cz-cell cz-prev cz-top">上一页</div>
              <div class="cz-cell cz-prev cz-mid-l">上一页</div>
              <div class="cz-cell cz-menu cz-center">菜单</div>
              <div class="cz-cell cz-next cz-mid-r">下一页</div>
              <div class="cz-cell cz-prev cz-bot-l">上一页</div>
              <div class="cz-cell cz-next cz-bot-r">下一页</div>
            </template>
            <template v-else-if="clickZoneLayout.kind === 'auto-x'">
              <div class="cz-cell cz-prev cz-half-l">上一页</div>
              <div class="cz-cell cz-next cz-half-r">下一页</div>
              <div class="cz-cell cz-menu cz-center">菜单</div>
            </template>
            <template v-else-if="clickZoneLayout.kind === 'auto-y'">
              <div class="cz-cell cz-prev cz-half-t">上一页</div>
              <div class="cz-cell cz-next cz-half-b">下一页</div>
              <div class="cz-cell cz-menu cz-center">菜单</div>
            </template>
            <template v-else-if="clickZoneLayout.kind === 'next'">
              <div class="cz-cell cz-next cz-full">下一页</div>
              <div class="cz-cell cz-menu cz-center">菜单</div>
            </template>
            <template v-else>
              <div class="cz-cell cz-menu cz-full">显示 / 隐藏菜单</div>
            </template>
          </div>
          <div class="cz-head">
            <span class="cz-title">{{ clickZoneLayout.title }}</span>
            <span class="cz-hint">{{ clickZoneLayout.hint }}</span>
          </div>
        </div>

        <div class="read-bar" v-if="!isMediaMode && rd.speak.open" :style="popupStyle" @click.stop>
          <div class="rb-row">
            <button class="rbtn small-btn" title="收起朗读" @click="toggleReadBar">✕</button>
            <button class="rbtn" @click="speechPrev">上一段</button>
            <button class="rbtn primary-fill" @click="toggleSpeech">{{ rd.speak.playing ? '暂停' : '播放' }}</button>
            <button class="rbtn" @click="speechNext">下一段</button>
            <button class="rbtn" @click="speechStop">退出</button>
            <span class="spacer"></span>
            <span class="small muted">第 {{ rd.speak.idx + 1 }} 段（共 {{ Math.max(1, (rd.content || '').split(/\\r?\\n/).filter(s => s.trim()).length) }} 段）</span>
          </div>
          <div class="rb-row">
            <label class="rb-field"><span>朗读引擎</span>
              <select class="select small" :value="store.speechVoiceConfig.ttsType || 'local'" @change="onTtsTypeChange">
                <option value="local">浏览器自带（Web Speech）</option>
                <option value="edge">大声朗读（Edge 在线语音）</option>
                <option value="httpTTS">HTTP TTS 接口</option>
              </select>
            </label>
            <label class="rb-field"><span>语音</span>
              <select class="select small" :value="store.speechVoiceConfig.voiceName" @change="onVoiceChange">
                <option v-for="v in voiceListForType()" :key="v.name" :value="v.name">{{ v.label }}</option>
              </select>
            </label>
            <button class="btn ghost small" @click="openHttpTTSDialog">管理 HttpTTS</button>
            <label class="check-line small" v-if="(store.speechVoiceConfig.ttsType || 'local') !== 'local'"><input type="checkbox" :checked="!!store.speechVoiceConfig.cacheTTSAudio" @change="onCacheTTSChange" /><span>缓存音频</span></label>
          </div>
          <div class="rb-row">
            <div class="rb-field"><span>语速 {{ Number(store.speechVoiceConfig.speechRate || 1).toFixed(1) }}</span><input type="range" min="0.5" max="2" step="0.1" :value="store.speechVoiceConfig.speechRate" aria-label="朗读语速" @input="changeSpeechRate($event.target.value)" /><button class="btn ghost small" type="button" @click="changeSpeechRate(1)">重置</button></div>
            <div class="rb-field" v-if="(store.speechVoiceConfig.ttsType || 'local') !== 'httpTTS'"><span>语调 {{ Number(store.speechVoiceConfig.speechPitch ?? 1).toFixed(1) }}</span><input type="range" min="0" max="2" step="0.1" :value="store.speechVoiceConfig.speechPitch" aria-label="朗读语调" @input="changeSpeechPitch($event.target.value)" /><button class="btn ghost small" type="button" @click="changeSpeechPitch(1)">重置</button></div>
            <label class="rb-field"><span>定时（0 为关闭）</span>
              <input class="input small num" type="number" min="0" max="180" step="1" :value="rd.speak.minutes" aria-label="定时关闭分钟数" @change="changeSpeechMinutes($event.target.value)" />
            </label>
          </div>
        </div>

        <footer class="reader-bar reader-bottom" v-show="rd.showChrome" :style="popupStyle">
          <button class="rbtn" title="目录" aria-label="目录" @click="openCatalog"><r-icon name="catalog" :size="17" /><span>目录</span></button>
          <button class="rbtn" title="设置" aria-label="设置" @click="openSettings"><r-icon name="settings" :size="17" /><span>设置</span></button>
          <button class="rbtn" :title="isNight ? '日间' : '夜间'" :aria-label="isNight ? '日间' : '夜间'" @click="R.toggleNight()"><r-icon :name="isNight ? 'sun' : 'moon'" :size="17" /><span>{{ isNight ? '日间' : '夜间' }}</span></button>
          <button v-if="!isMediaMode" class="rbtn" title="搜索" aria-label="搜索" @click="openBookSearch"><r-icon name="search" :size="17" /><span>搜索</span></button>
          <button v-if="!isMediaMode" class="rbtn" title="朗读" aria-label="朗读" @click="toggleReadBar"><r-icon name="speech" :size="17" /><span>朗读</span></button>
          <span class="spacer"></span>
          <button class="rbtn" title="上一章" aria-label="上一章" @click="prevChapter"><r-icon name="prev" :size="16" /><span>上一章</span></button>
          <button class="rbtn progress-btn" title="打开目录" :aria-label="'打开目录，当前位置 ' + (isMediaMode ? ((rd.index + 1) + '/' + Math.max(1, rd.catalog.length)) : (rd.slide ? ('第 ' + rd.page + '/' + rd.totalPages + ' 页') : ((rd.index + 1) + '/' + rd.catalog.length)))" @click="openCatalog">{{ isMediaMode ? ((rd.index + 1) + '/' + Math.max(1, rd.catalog.length)) : (rd.slide ? ('第 ' + rd.page + '/' + rd.totalPages + ' 页') : ((rd.index + 1) + '/' + rd.catalog.length)) }}</button>
          <button class="rbtn" title="下一章" aria-label="下一章" @click="nextChapter"><span>下一章</span><r-icon name="next" :size="16" /></button>
        </footer>
        <div class="reader-book-progress" v-show="rd.showChrome && !isMediaMode" aria-hidden="true"><i :style="{ width: chromeProgressPct + '%' }"></i></div>
        <div class="reader-pager" v-if="!isMediaMode && rd.slide && rd.showChrome && !rd.loading">
          <button class="rbtn small-btn" @click="prevPage">‹</button>
          <input type="range" min="1" :max="Math.max(1, rd.totalPages)" v-model.number="rd.page" aria-label="阅读页码" @input="applyPage" />
          <button class="rbtn small-btn" @click="nextPage">›</button>
          <span class="small">第 {{ rd.page }}/{{ rd.totalPages }} 页</span>
        </div>

        <button class="reader-peek" v-if="!rd.showChrome" title="显示工具栏" @click.stop="rd.showChrome = true"><r-icon name="menu" :size="20" /></button>

        <div class="sel-pop" v-if="!isMediaMode && rd.selection.show" :style="{ left: rd.selection.x + 'px', top: rd.selection.y + 'px' }" @click.stop>
          <button class="btn primary small" @click="selectionAddRule">添加过滤规则</button>
          <button class="btn ghost small" @click="selectionAddBookmark">添加书签</button>
          <button class="btn ghost small" @click="closeSelection">取消</button>
        </div>

        <r-modal :show="rd.showShelfSwitch" @update:show="rd.showShelfSwitch = $event" title="切换书架书籍" wide panel-class="shelf-switch-modal">
          <div class="toolbar catalog-toolbar shelf-switch-toolbar">
            <input class="input small filter-input" v-model="rd.shelfSwitchKeyword" placeholder="搜索书名、作者或来源" aria-label="搜索书架书籍" />
            <span class="muted small catalog-summary" aria-live="polite">
              共 {{ (store.shelfBooks || []).length }} 本<template v-if="rd.shelfSwitchKeyword.trim()"> · 匹配 {{ shelfSwitchFiltered.length }} 本</template>
            </span>
          </div>
          <div class="catalog-list">
            <button v-for="b in shelfSwitchVisible" :key="b.bookUrl" class="catalog-item" :class="{ active: rd.book && b.bookUrl === rd.book.bookUrl }" @click="switchShelfBook(b)">
              <span class="catalog-num">{{ (b.durChapterIndex || 0) + 1 }}</span>
              <span class="catalog-title">{{ b.name }}</span>
              <span class="tag shelf-switch-meta">{{ b.author || '作者未知' }} · {{ b.originName || (b.origin === 'loc_book' ? '本地' : (b.origin || '未知来源')) }}</span>
            </button>
            <div v-if="shelfSwitchRemaining" class="catalog-more">
              <span class="muted small">已显示 {{ shelfSwitchVisible.length }} / {{ shelfSwitchFiltered.length }} 本</span>
              <button class="btn ghost small" type="button" @click="loadMoreShelfSwitch">继续显示（还剩 {{ shelfSwitchRemaining }} 本）</button>
            </div>
            <r-empty v-else-if="!shelfSwitchFiltered.length" :title="rd.shelfSwitchKeyword.trim() ? '没有匹配的书籍' : '书架还是空的'" :hint="rd.shelfSwitchKeyword.trim() ? '换个书名、作者或来源关键词试试' : '返回书架导入或搜索一本书'" />
          </div>
          <template #footer>
            <button class="btn ghost" type="button" @click="rd.showShelfSwitch = false; backShelf()">返回书架</button>
          </template>
        </r-modal>

        <r-modal :show="rd.showTocRules" @update:show="rd.showTocRules = $event" title="修改本地书目录规则" wide panel-class="toc-rules-modal">
          <div class="catalog-list">
            <button class="catalog-item" :class="{ active: !rd.book.tocUrl }" type="button" @click="applyTocRule('')">
              <span class="catalog-title">自动识别</span>
              <span class="tag">默认</span>
            </button>
            <button v-for="r in rd.tocRules" :key="r.rule || r.name" class="catalog-item" :class="{ active: rd.book.tocUrl === r.rule }" type="button" @click="applyTocRule(r.rule)">
              <span class="catalog-title">{{ r.name || r.rule || '自动识别' }}</span>
              <span v-if="rd.book.tocUrl === r.rule" class="tag">当前</span>
            </button>
          </div>
        </r-modal>

        <r-modal :show="rd.showCatalog" @update:show="rd.showCatalog = $event" title="目录" wide panel-class="catalog-modal">
          <div class="toolbar catalog-toolbar">
            <input class="input small filter-input" v-model="rd.catKeyword" placeholder="搜索章节标题" aria-label="搜索章节标题" />
            <span class="muted small catalog-summary" aria-live="polite">共 {{ rd.catalog.length }} 章<template v-if="rd.catKeyword.trim()"> · 匹配 {{ catFiltered.length }} 章</template></span>
            <div class="catalog-actions">
              <button class="btn ghost small" type="button" :aria-label="catViewDescending ? '切换目录为正序显示' : '切换目录为倒序显示'" @click="rd.catDesc = !rd.catDesc; scrollCatalog('top')">{{ catViewDescending ? '正序' : '倒序' }}</button>
              <button class="btn ghost small" type="button" @click="scrollCatalog('top')">顶部</button>
              <button class="btn ghost small" type="button" @click="scrollCatalog('bottom')">底部</button>
              <button class="btn ghost small" type="button" @click="refreshCatalog">刷新目录</button>
            </div>
          </div>
          <div class="catalog-list" ref="catalogListRef">
            <button v-for="c in catVisible" :key="c._i" class="catalog-item" :class="{ active: c._i === rd.index }" @click="gotoFromCatalog(c._i)">
              <span class="catalog-num">{{ c._i + 1 }}</span>
              <span class="catalog-title">{{ chapterTitleText(c.title, c.isVip) }}</span>
              <span v-if="c.wordCount" class="chapter-word-count">{{ c.wordCount }}</span>
              <span v-if="c.isVip || c.isPay" class="chapter-flags">
                <span v-if="c.isVip" class="chapter-flag" :class="c.isPay ? 'is-paid' : 'is-vip'">{{ c.isPay ? '已购' : 'VIP' }}</span>
                <span v-else-if="c.isPay" class="chapter-flag is-paid">已购</span>
              </span>
              <span v-if="c._i === rd.index" class="tag">当前</span>
            </button>
            <div v-if="catRemaining" class="catalog-more">
              <span class="muted small">已显示 {{ catVisible.length }} / {{ catFiltered.length }} 章</span>
              <button class="btn ghost small" type="button" @click="loadMoreCatalog">继续显示（还剩 {{ catRemaining }} 章）</button>
            </div>
            <r-empty v-if="!catFiltered.length" title="没有匹配的章节" />
          </div>
        </r-modal>

        <r-modal :show="rd.showBookmarkDialog" @update:show="rd.showBookmarkDialog = $event" title="书签" wide panel-class="reader-bm-modal">
          <div class="catalog-list">
            <div v-for="(b, i) in rdBookmarks" :key="i" class="bm-row">
              <button class="bm-main" @click="jumpBookmark(b)">
                <span class="bm-ch">{{ b.chapterName || '未知章节' }}</span>
                <span class="bm-text ellipsis">{{ b.bookText }}</span>
              </button>
              <button class="btn ghost small danger" @click="removeBookmark(b)">删除</button>
            </div>
            <r-empty v-if="!rdBookmarks.length" title="本书还没有书签" hint="点击顶栏书签按钮或选中文字即可添加" />
          </div>
          <template #footer><button class="btn primary" @click="addBookmark">添加当前位置书签</button></template>
        </r-modal>

        <r-modal :show="rd.showBookSearch" @update:show="rd.showBookSearch = $event" title="书内搜索" wide panel-class="book-search-modal">
          <div class="toolbar">
            <input class="input grow" v-model="rd.searchKeyword" placeholder="输入关键词，回车搜索" aria-label="搜索书籍内容" @keyup.enter="runBookSearch" />
            <button class="btn primary small" :disabled="rd.searchLoading" @click="runBookSearch">{{ rd.searchLoading && !rd.searchResults.length ? '搜索中…' : '搜索' }}</button>
          </div>
          <div id="reader-search-results" class="search-result-list search-result-scroll" @scroll="onSearchListScroll">
            <button v-for="(it, i) in rd.searchResults" :key="i" class="sr-item" @click="jumpSearchResult(it)">
              <span class="sr-ch tag">{{ it.chapterName }}</span>
              <span class="sr-snip">{{ it.snippet }}</span>
            </button>
            <r-empty v-if="!rd.searchResults.length && !rd.searchLoading" :title="rd.searchLoaded ? '没有找到匹配内容' : '输入关键词开始搜索'" :hint="rd.searchLoaded ? '可换一个关键词，或检查当前书源正文' : '会在整本书的章节内容中查找关键词'" />
          </div>
          <template #footer>
            <div class="search-foot">
              <span class="muted small">共 {{ rd.searchResults.length }} 条{{ rd.searchLoaded && rd.searchEnd ? ' · 已到末尾' : '' }}</span>
              <span class="spacer"></span>
              <button v-if="rd.searchScrollTop > 0" class="btn ghost small" type="button" @click="restoreSearchScroll">回到上次位置</button>
              <button class="btn primary small" type="button" :disabled="rd.searchLoading || !rd.searchResults.length || rd.searchEnd" @click="loadMoreSearch">{{ rd.searchLoading && rd.searchResults.length ? '加载中…' : (rd.searchEnd && rd.searchResults.length ? '已到末尾' : '加载更多') }}</button>
            </div>
          </template>
        </r-modal>

        <r-modal :show="rd.showPayDialog" @update:show="rd.showPayDialog = $event" title="购买链接已生成">
          <div class="pay-result">
            <div class="pay-result-mark" aria-hidden="true">VIP</div>
            <div>
              <strong>购买页面已在新标签页打开</strong>
              <p>如果浏览器拦截了弹窗，可以在这里直接打开，或复制链接到已登录的浏览器。</p>
            </div>
          </div>
          <div class="pay-result-link">
            <span class="ellipsis mono">{{ rd.payUrl }}</span>
          </div>
          <template #footer>
            <button class="btn ghost" type="button" @click="copyPayUrl">复制链接</button>
            <a class="btn primary" :href="rd.payUrl" target="_blank" rel="noopener noreferrer">打开购买页面</a>
          </template>
        </r-modal>

        <r-modal :show="rd.media.showCredits" @update:show="rd.media.showCredits = $event" title="跳过片头片尾" panel-class="media-settings-dialog">
          <div class="media-credits-settings">
            <p class="muted small media-credits-hint">从每章开头播放时自动跳过片头，并在距离结尾指定秒数时进入下一章。</p>
            <label class="media-credit-row">
              <span class="media-credit-copy">
                <strong>跳过片头</strong>
                <small>仅作用于从 0 秒开始播放的章节</small>
              </span>
              <span class="media-credit-value">{{ rd.media.openCredits }} 秒</span>
              <input class="media-range" type="range" min="0" max="180" step="1" :value="rd.media.openCredits" :style="{ '--media-progress': ((rd.media.openCredits / 180) * 100) + '%' }" aria-label="跳过片头秒数" @input="setMediaCredit('open', $event.target.value)" />
            </label>
            <label class="media-credit-row">
              <span class="media-credit-copy">
                <strong>跳过片尾</strong>
                <small>到达片尾阈值后按当前播放模式续播</small>
              </span>
              <span class="media-credit-value">{{ rd.media.closeCredits }} 秒</span>
              <input class="media-range" type="range" min="0" max="180" step="1" :value="rd.media.closeCredits" :style="{ '--media-progress': ((rd.media.closeCredits / 180) * 100) + '%' }" aria-label="跳过片尾秒数" @input="setMediaCredit('close', $event.target.value)" />
            </label>
          </div>
          <template #footer>
            <button class="btn ghost" type="button" @click="resetMediaCredits">全部关闭</button>
            <button class="btn primary" type="button" @click="rd.media.showCredits = false">完成</button>
          </template>
        </r-modal>

        <r-modal :show="rd.media.showVideoEpisodes" @update:show="rd.media.showVideoEpisodes = $event" title="选集与线路" wide panel-class="media-episodes-dialog">
          <div class="media-episode-picker">
            <div v-if="rd.media.videoVolumes.length" class="video-volume-tabs" role="tablist" aria-label="视频线路">
              <button v-for="(volume, vi) in rd.media.videoVolumes" :key="volume.index" class="video-volume-tab" :class="{ active: vi === rd.media.videoVolumeIndex }" type="button" role="tab" :aria-selected="vi === rd.media.videoVolumeIndex ? 'true' : 'false'" @click="previewVideoVolume(vi)">
                <span class="video-volume-index">{{ vi + 1 }}</span>
                <span class="video-volume-name ellipsis">{{ volume.title }}</span>
              </button>
            </div>
            <div class="video-episode-head">
              <strong>{{ rd.media.videoVolumes[rd.media.videoVolumeIndex] ? (rd.media.videoVolumes[rd.media.videoVolumeIndex].title || ('第 ' + (rd.media.videoVolumeIndex + 1) + ' 条线路')) : '全部剧集' }}</strong>
              <span class="muted small">共 {{ rd.media.videoEpisodes.length }} 集</span>
            </div>
            <div v-if="rd.media.videoEpisodes.length" class="video-episode-grid">
              <button v-for="(episode, ei) in rd.media.videoEpisodes" :key="episode.index" class="video-episode-btn" :class="{ active: episode.index === rd.index }" type="button" :aria-current="episode.index === rd.index ? 'true' : undefined" @click="selectVideoEpisode(episode.index)">
                <span class="video-episode-num">{{ ei + 1 }}</span>
                <span class="video-episode-name ellipsis">{{ episode.title }}</span>
                <r-icon v-if="episode.index === rd.index" name="play" :size="14" />
              </button>
            </div>
            <r-empty v-else title="这个线路没有剧集" hint="切换其它线路，或在目录中刷新本书目录" />
          </div>
          <template #footer>
            <button class="btn primary" type="button" @click="rd.media.showVideoEpisodes = false">关闭</button>
          </template>
        </r-modal>

        <r-modal :show="rd.showChangeSource" @update:show="onChangeSourceShow" title="切换书源" wide panel-class="change-source-modal">
          <div v-if="rd.sourcesScanning" class="source-scan" role="status">
            <span class="spinner"></span>
            <span>{{ rd.sourcesStatus || '正在检索全部书源…' }}</span>
          </div>
          <r-loading v-if="rd.sourcesLoading && !rd.sourcesScanning && !rd.sources.length" :text="rd.sourcesStatus || '正在查找可用书源…'" />
          <div v-else class="source-list">
            <div v-for="(s, i) in rd.sources" :key="(s.bookUrl || i) + '|' + (s.origin || '')" class="source-row">
              <div class="grow source-copy">
                <div class="source-name">{{ s.originName || s.origin || '未知来源' }}</div>
                <div class="source-ch ellipsis">最新：{{ s.latestChapterTitle || '—' }}</div>
                <div class="muted small source-url ellipsis" :title="s.origin || s.bookSourceUrl">{{ s.origin || s.bookSourceUrl }}</div>
              </div>
              <button class="btn primary small" :disabled="rd.switchingSource" :aria-busy="rd.switchingSource ? 'true' : 'false'" @click="useSource(s)">{{ rd.switchingSource ? '正在切换…' : '用这个源' }}</button>
            </div>
            <r-empty v-if="!rd.sources.length && !rd.sourcesScanning && !rd.sourcesLoading" title="没有找到其它可用书源" :hint="rd.sourcesExhausted ? '已检索全部 ' + rd.sourcesScanned + ' 个书源，仍没有匹配《' + ((rd.book && rd.book.name) || '本书') + '》的其它来源' : (rd.sourcesScanned > 0 ? '已扫描 ' + rd.sourcesScanned + ' 个书源，可以继续检索剩余书源' : '可以检索全部书源，或先检查书架里的书源配置')" />
          </div>
          <template #footer>
            <button v-if="rd.sourcesScanning" class="btn ghost" type="button" @click="stopSourceSearch">停止检索</button>
            <template v-else>
              <button class="btn ghost" type="button" :disabled="rd.sourcesLoading || rd.switchingSource" @click="refreshChangeSources">刷新候选</button>
              <button class="btn primary" type="button" :disabled="rd.sourcesLoading || rd.switchingSource" @click="continueOrRestartSources">{{ rd.sourcesScanned > 0 && !rd.sourcesExhausted ? '继续检索' : (rd.sourcesScanned > 0 ? '重新检索' : '检索全部书源') }}</button>
            </template>
          </template>
        </r-modal>
      </template>
      <div v-else class="reader-empty">
        <r-empty title="还没有打开的书" hint="回书架挑一本开始阅读">
          <button class="btn primary" @click="R.go('/')">返回书架</button>
        </r-empty>
      </div>
    </div>`
  };
})();
