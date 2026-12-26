/* 阅读设置弹窗 */
(function () {
  "use strict";
  const R = window.R, C = R.components;
  const { computed, reactive } = Vue;

  R.dlg.readSettings = reactive({ show: false, autoSync: !R.getCache("notAutoSync"), autoSyncSaving: false });

  const READ_METHODS = ["上下滑动", "上下滚动", "上下滚动2", "左右滑动", "翻页"];
  const PAGE_MODES = ["自适应", "手机模式"];
  const PAGE_TYPES = ["正常", "Kindle"];
  const CLICK_METHODS = ["下一页", "自动", "不翻页", "固定模式"];
  const SELECTION_ACTIONS = ["操作弹窗", "忽略"];
  const AUTO_READ_METHODS = ["像素滚动", "按行"];
  const EPUB_MODES = ["iframe", "解析"];
  const QUICK_ACTIONS = ["上一页", "下一页", "上半页", "下半页", "上一章", "下一章", "首页", "尾页", "返回", "不操作"];
  const QUICK_KEYS = [["ArrowUp", "上键"], ["ArrowDown", "下键"], ["ArrowLeft", "左键"], ["ArrowRight", "右键"], ["Space", "空格"], ["PageUp", "PgUp"], ["PageDown", "PgDn"], ["Home", "Home"], ["End", "End"], ["Escape", "Esc"]];
  const BUILTIN_BACKGROUNDS = [
    "午后沙滩.jpg", "宁静夜色.jpg", "山水墨影.jpg", "山水画.jpg",
    "护眼漫绿.jpg", "新羊皮纸.jpg", "明媚倾城.jpg", "深宫魅影.jpg",
    "清新时光.jpg", "羊皮纸1.jpg", "羊皮纸2.jpg", "羊皮纸3.jpg",
    "羊皮纸4.jpg", "边彩画布.jpg"
  ].map(function (name) { return "/static/bg/" + encodeURIComponent(name); });

  function pickUploadFile(accept) {
    return new Promise(resolve => {
      let inp = document.getElementById("global-upload-file");
      if (!inp) {
        inp = document.createElement("input");
        inp.type = "file"; inp.id = "global-upload-file";
        inp.style.position = "fixed"; inp.style.left = "-9999px";
        document.body.appendChild(inp);
      }
      inp.accept = accept || "";
      inp.value = "";
      inp.onchange = () => { resolve((inp.files || [])[0] || null); };
      inp.click();
    });
  }
  R.pickUploadFile = pickUploadFile;

  C["dlg-read-settings"] = {
    name: "dlg-read-settings",
    setup() {
      const d = R.dlg.readSettings;
      const cfg = computed(() => R.store.config);
      const schemes = computed(() => R.store.customConfigList || []);
      const themeOptions = computed(() => R.THEME_DEFS.map((t, i) => ({ value: i, name: t.label || ("主题 " + i) })));
      const customFonts = computed(() => Object.entries(cfg.value.customFontsMap || {}));
      const customBgs = computed(() => Array.from(new Set((cfg.value.customBGImgList || []).filter(Boolean))));
      function patch(p) { R.setConfig(p); }
      function setNumber(key, e, min, max, integer) {
        const current = Number(cfg.value[key]);
        const fallback = Number.isFinite(current) ? current : 0;
        const raw = String(e && e.target ? e.target.value : "").trim();
        let n = raw === "" ? fallback : Number(raw);
        if (!Number.isFinite(n)) n = fallback;
        n = Math.max(min, Math.min(max === undefined ? Infinity : max, n));
        if (integer) n = Math.round(n);
        patch({ [key]: n });
        if (e && e.target) e.target.value = String(n);
      }
      function onTheme(e) {
        const v = e.target.value;
        const id = v === "custom" ? "custom" : Number(v);
        R.setConfig({ theme: id });
      }
      function onFont(e) {
        const v = e.target.value;
        if (v === "__uploaded__") { patch({ font: 0, customFontName: "" }); return; }
        if (String(v).indexOf("u:") === 0) {
          patch({ customFontName: String(v).slice(2) });
        } else patch({ font: Number(v), customFontName: "" });
      }
      async function newScheme() {
        const name = await R.prompt("请输入新方案名称", "新增方案", "");
        if (name === false || name === null || name === undefined) return;
        if (!String(name).trim()) { R.toast("方案名称不能为空", "error"); return; }
        R.newScheme(String(name).trim());
      }
      async function delScheme() {
        const name = R.store.config.customConfig || R.store.config.name || "";
        if (!name || name.indexOf("内置") === 0) { R.toast("内置方案不能删除", "info"); return; }
        await R.deleteScheme(name);
      }
      async function uploadBg() {
        const f = await pickUploadFile("image/*");
        if (!f) return;
        try {
          const res = await R.uploadFiles([f], "file", "/uploadFile", {}, { silent: true });
          const url = (res.data || [])[0];
          if (!url) { R.toast("上传失败，没拿到图片地址", "error"); return; }
          const list = (cfg.value.customBGImgList || []).slice();
          if (list.indexOf(url) < 0) list.push(url);
          R.setConfig({ contentBGImg: url, customBGImgList: list, theme: "custom" });
          R.toast("背景图已上传并应用", "success");
        } catch (e) { R.toast("上传背景图失败：" + R.errText(e), "error"); }
      }
      async function deleteBg() {
        const url = R.store.config.contentBGImg;
        if (!url) { R.toast("当前没有自定义背景图", "info"); return; }
        if (!(cfg.value.customBGImgList || []).includes(url)) { R.toast("内置背景无需删除", "info"); return; }
        const ok = await R.confirm({ title: "删除背景图", message: "确认删除当前自定义背景图吗？", confirmText: "删除", danger: true });
        if (!ok) return;
        try { await R.http.post("/deleteFile", { url }, {}, { silent: true }); }
        catch (e) {
          R.toast("删除背景图失败：" + R.errText(e), "error");
          return;
        }
        const list = (cfg.value.customBGImgList || []).filter(x => x !== url);
        R.setConfig({ contentBGImg: "", customBGImgList: list });
        R.toast("已删除背景图", "success");
      }
      async function uploadFont() {
        const f = await pickUploadFile(".ttf,.otf,.woff,.woff2");
        if (!f) return;
        try {
          const res = await R.uploadFiles([f], "file", "/uploadFile", {}, { silent: true });
          const url = (res.data || [])[0];
          if (!url) { R.toast("上传失败，没拿到字体地址", "error"); return; }
          const fname = "custom-" + String(f.name || "font").replace(/\.[^.]+$/, "").replace(/[^\w\u4e00-\u9fff-]/g, "") + "-" + Date.now().toString(36);
          const map = Object.assign({}, R.store.config.customFontsMap || {}, { [fname]: url });
          R.loadFont(fname, url);
          R.setConfig({ customFontsMap: map, customFontName: fname });
          R.toast("字体已上传并应用", "success");
        } catch (e) { R.toast("上传字体失败：" + R.errText(e), "error"); }
      }
      async function deleteFont(name) {
        const map = Object.assign({}, R.store.config.customFontsMap || {});
        const url = map[name];
        const ok = await R.confirm({ title: "删除字体", message: "确认删除自定义字体「" + name + "」吗？", confirmText: "删除", danger: true });
        if (!ok) return;
        if (url) {
          try { await R.http.post("/deleteFile", { url }, {}, { silent: true }); }
          catch (e) {
            R.toast("删除自定义字体失败：" + R.errText(e), "error");
            return;
          }
        }
        delete map[name];
        R.removeFont(name);
        const p = { customFontsMap: map };
        if (R.store.config.customFontName === name) p.customFontName = "";
        R.setConfig(p);
      }
      function onQuickKey(key, e) { patch({ quickKey: Object.assign({}, cfg.value.quickKey || {}, { [key]: e.target.value }) }); }
      function resetQuickKeys() {
        patch({ quickKey: { ArrowUp: "上一页", ArrowDown: "下一页", ArrowLeft: "上一章", ArrowRight: "下一章", Escape: "返回", Space: "下半页", PageUp: "下一页", PageDown: "上一页", Home: "首页", End: "尾页" } });
      }
      async function resetAll() {
        const reset = await R.resetConfig();
        if (!reset) return;
        R.toast("已重置为默认设置", "success");
      }
      function onPageMode(e) { R.setConfig({ pageMode: e.target.value }); }
      function onPageType(e) { R.setPageType(e.target.value); }
      async function onConfigDefaultType(e) {
        const next = String(e.target.value || "");
        const prev = String(cfg.value.configDefaultType || "");
        if (!next || next === prev) {
          R.setConfig({ configDefaultType: next });
          return;
        }
        const ok = await R.confirm(
          "确认要设置当前方案为「" + next + "」吗？继续操作将替换现有的「" + next + "」方案。",
          "设置默认方案",
          { confirmText: "设置" }
        );
        if (!ok) {
          if (e.target) e.target.value = prev;
          return;
        }
        R.setConfig({ configDefaultType: next });
      }
      async function onAutoSync(e) {
        const wanted = !!e.target.checked;
        if (d.autoSyncSaving) {
          if (e.target) e.target.checked = d.autoSync;
          return;
        }
        if (!wanted) {
          d.autoSync = false;
          R.setCache("notAutoSync", true);
          return;
        }
        d.autoSyncSaving = true;
        try {
          const saved = await R.syncUserConfig(true);
          if (!saved) throw new Error("当前会话已变化，请重试");
          R.removeCache("notAutoSync");
          d.autoSync = true;
        } catch (err) {
          d.autoSync = false;
          R.setCache("notAutoSync", true);
          if (e.target) e.target.checked = false;
          R.toast("开启自动同步失败：" + R.errText(err), "error");
        } finally {
          d.autoSyncSaving = false;
        }
      }
      return {
        d, cfg, schemes, themeOptions, customFonts, customBgs, BUILTIN_BACKGROUNDS, READ_METHODS, PAGE_MODES, CLICK_METHODS,
        PAGE_TYPES, SELECTION_ACTIONS, AUTO_READ_METHODS, EPUB_MODES, QUICK_ACTIONS, QUICK_KEYS,
        patch, setNumber, onTheme, onFont, newScheme, delScheme, uploadBg, deleteBg, uploadFont, deleteFont,
        onQuickKey, resetQuickKeys, resetAll, onPageMode, onPageType, onConfigDefaultType, onAutoSync, R
      };
    },
    template: `
    <r-modal :show="d.show" @update:show="d.show = $event" title="阅读设置" wide panel-class="read-settings-modal">
      <div class="rs-body">
        <section class="rs-sec">
          <h3>外观方案</h3>
          <div class="form-grid">
            <label class="field"><span>当前方案</span>
              <select class="select" :value="cfg.customConfig || cfg.name || '内置白天'" @change="R.applyScheme($event.target.value)">
                <option v-for="s in schemes" :key="s.name" :value="s.name">{{ s.name }}</option>
              </select>
            </label>
            <label class="field"><span>方案类型</span>
              <select class="select" :value="cfg.configDefaultType || ''" @change="onConfigDefaultType($event)">
                <option value="">未设为默认</option>
                <option value="白天默认">白天默认</option>
                <option value="黑夜默认">黑夜默认</option>
              </select>
            </label>
            <div class="field"><span>方案管理</span>
              <div class="toolbar">
                <button class="btn ghost small" @click="newScheme">新增方案</button>
                <button class="btn ghost small" @click="delScheme">删除方案</button>
                <button class="btn ghost small" @click="resetAll">重置当前</button>
              </div>
            </div>
            <label class="check-line"><input type="checkbox" :checked="!!cfg.autoTheme" @change="patch({ autoTheme: $event.target.checked })" /><span>自动切换主题</span></label>
          </div>
        </section>

        <section class="rs-sec">
          <h3>主题与配色</h3>
          <div class="form-grid">
            <label class="field"><span>阅读主题</span>
              <select class="select" :value="cfg.theme" @change="onTheme">
                <option v-for="t in themeOptions" :key="t.value" :value="t.value">{{ t.name }}</option>
                <option value="custom">自定义背景图</option>
              </select>
            </label>
            <label class="field"><span>主题模式</span>
              <select class="select" :value="cfg.themeType || 'day'" @change="patch({ themeType: $event.target.value })">
                <option value="day">日间</option>
                <option value="night">夜间</option>
              </select>
            </label>
            <label class="field"><span>页面背景色</span>
              <div class="color-row"><input type="color" :value="cfg.bodyColor" aria-label="页面背景色选色器" @input="patch({ bodyColor: $event.target.value })" /><input class="input small mono" :value="cfg.bodyColor" aria-label="页面背景色十六进制值" @change="patch({ bodyColor: $event.target.value })" /></div>
            </label>
            <label class="field"><span>阅读区背景色</span>
              <div class="color-row"><input type="color" :value="cfg.contentColor" aria-label="阅读区背景色选色器" @input="patch({ contentColor: $event.target.value })" /><input class="input small mono" :value="cfg.contentColor" aria-label="阅读区背景色十六进制值" @change="patch({ contentColor: $event.target.value })" /></div>
            </label>
            <label class="field"><span>浮窗背景色</span>
              <div class="color-row"><input type="color" :value="cfg.popupColor" aria-label="浮窗背景色选色器" @input="patch({ popupColor: $event.target.value })" /><input class="input small mono" :value="cfg.popupColor" aria-label="浮窗背景色十六进制值" @change="patch({ popupColor: $event.target.value })" /></div>
            </label>
            <label class="field"><span>文字颜色</span>
              <div class="color-row"><input type="color" :value="cfg.fontColor" aria-label="文字颜色选色器" @input="patch({ fontColor: $event.target.value })" /><input class="input small mono" :value="cfg.fontColor" aria-label="文字颜色十六进制值" @change="patch({ fontColor: $event.target.value })" /></div>
            </label>
            <div class="field span2"><span>阅读背景图</span>
              <div class="toolbar">
                <input class="input small grow" v-model="cfg.contentBGImg" @change="patch({ contentBGImg: $event.target.value })" placeholder="图片地址，上传后自动填入" aria-label="阅读背景图地址" />
                <button class="btn ghost small" @click="uploadBg">上传背景图</button>
                <button class="btn ghost small" @click="deleteBg" :disabled="!customBgs.includes(cfg.contentBGImg)">删除</button>
              </div>
              <div class="toolbar bg-history">
                <span class="muted small">内置背景</span>
                <button v-for="bg in BUILTIN_BACKGROUNDS" :key="bg" class="bg-chip" :class="{ active: cfg.contentBGImg === bg }" type="button" :title="decodeURIComponent(bg.replace('/static/bg/', ''))" :aria-label="'应用内置背景 ' + decodeURIComponent(bg.replace('/static/bg/', ''))" :aria-pressed="cfg.contentBGImg === bg" @click="patch({ contentBGImg: bg, theme: 'custom' })">
                  <img :src="bg" alt="内置阅读背景" loading="lazy" />
                </button>
              </div>
              <div class="toolbar bg-history" v-if="customBgs.length">
                <span class="muted small">已上传背景</span>
                <button v-for="bg in customBgs" :key="bg" class="bg-chip" :class="{ active: cfg.contentBGImg === bg }" type="button" :title="bg" :aria-label="'应用自定义背景 ' + bg" :aria-pressed="cfg.contentBGImg === bg" @click="patch({ contentBGImg: bg, theme: 'custom' })">
                  <img :src="bg" alt="自定义背景缩略图" />
                </button>
              </div>
            </div>
          </div>
        </section>

        <section class="rs-sec">
          <h3>正文排版</h3>
          <div class="form-grid">
            <label class="field"><span>正文字体</span>
              <select class="select" :value="cfg.customFontName ? 'u:' + cfg.customFontName : String(cfg.font)" @change="onFont">
                <option v-for="(f, i) in R.FONTS" :key="i" :value="String(i)">{{ f.label }}</option>
                <option v-for="[fn] in customFonts" :key="fn" :value="'u:' + fn">自定义：{{ fn }}</option>
              </select>
            </label>
            <label class="field"><span>简繁转换</span>
              <select class="select" :value="cfg.chineseFont" @change="patch({ chineseFont: $event.target.value })">
                <option value="简体">简体</option>
                <option value="繁體">繁體</option>
                <option value="原文字">原文字</option>
              </select>
            </label>
            <label class="field"><span>字体大小（px）</span>
              <div class="row-inline"><input type="range" min="8" max="72" step="1" :value="cfg.fontSize" aria-label="字体大小滑块" @input="patch({ fontSize: Number($event.target.value) })" /><input class="input small num" type="number" min="8" max="72" :value="cfg.fontSize" aria-label="字体大小数值" @change="setNumber('fontSize', $event, 8, 72, true)" /></div>
            </label>
            <label class="field"><span>字体粗细</span>
              <select class="select" :value="String(cfg.fontWeight)" @change="patch({ fontWeight: Number($event.target.value) })">
                <option value="100">100</option><option value="200">200</option><option value="300">细</option><option value="400">正常</option><option value="500">中等</option><option value="600">粗</option><option value="700">加粗</option><option value="800">800</option><option value="900">900</option>
              </select>
            </label>
            <label class="field"><span>行高</span><input class="input" type="number" step="0.05" min="1" max="5" :value="cfg.lineHeight" @change="setNumber('lineHeight', $event, 1, 5)" /></label>
            <label class="field"><span>段落间距（字）</span><input class="input" type="number" step="0.1" min="0" max="5" :value="cfg.paragraphSpace" @change="setNumber('paragraphSpace', $event, 0, 5)" /></label>
            <label class="field"><span>左右边距</span><input class="input" type="number" min="0" :value="cfg.horizontalPadding" @change="setNumber('horizontalPadding', $event, 0)" /></label>
            <label class="field"><span>顶部边距</span><input class="input" type="number" min="0" :value="cfg.topPadding" @change="setNumber('topPadding', $event, 0)" /></label>
            <label class="field"><span>底部边距</span><input class="input" type="number" min="0" :value="cfg.bottomPadding" @change="setNumber('bottomPadding', $event, 0)" /></label>
            <div class="field span2"><span>自定义字体</span>
              <div class="toolbar">
                <button class="btn ghost small" @click="uploadFont">上传字体文件</button>
                <span v-for="[fn] in customFonts" :key="fn" class="tag">{{ fn }} <button type="button" class="chip-remove" :aria-label="'删除自定义字体 ' + fn" @click="deleteFont(fn)">✕</button></span>
                <span class="form-hint" v-if="!customFonts.length">支持 ttf / otf / woff / woff2，上传后保存在服务端</span>
              </div>
            </div>
          </div>
        </section>

        <section class="rs-sec">
          <h3>页面与翻页</h3>
          <div class="form-grid">
            <label class="field"><span>页面模式</span>
              <select class="select" :value="cfg.pageMode || '自适应'" @change="onPageMode($event)">
                <option v-for="p in PAGE_MODES" :key="p" :value="p">{{ p }}</option>
              </select>
            </label>
            <label class="field"><span>页面类型</span>
              <select class="select" :value="cfg.pageType || '正常'" @change="onPageType($event)">
                <option v-for="p in PAGE_TYPES" :key="p" :value="p">{{ p }}</option>
              </select>
            </label>
            <label class="field"><span>页面宽度（px）</span><input class="input" type="number" min="300" max="2000" :value="cfg.readWidth" @change="setNumber('readWidth', $event, 300, 2000, true)" /></label>
            <label class="field"><span>翻页方式</span>
              <select class="select" :value="cfg.readMethod" @change="patch({ readMethod: $event.target.value })">
                <option v-for="m in READ_METHODS" :key="m" :value="m">{{ m }}</option>
              </select>
            </label>
            <label class="field"><span>点击方式</span>
              <select class="select" :value="cfg.clickMethod" @change="patch({ clickMethod: $event.target.value })">
                <option v-for="m in CLICK_METHODS" :key="m" :value="m">{{ m }}</option>
              </select>
            </label>
            <label class="field"><span>翻页动画时长（ms）</span><input class="input" type="number" min="0" max="1500" step="50" :value="cfg.animateMSTime" @change="setNumber('animateMSTime', $event, 0, 1500, true)" /></label>
            <label class="field"><span>选择文字时</span>
              <select class="select" :value="cfg.selectionAction" @change="patch({ selectionAction: $event.target.value })">
                <option v-for="m in SELECTION_ACTIONS" :key="m" :value="m">{{ m }}</option>
              </select>
            </label>
            <label class="field"><span>Epub 解析方式</span>
              <select class="select" :value="cfg.epubMode === 'shadow' ? '解析' : (cfg.epubMode || 'iframe')" @change="patch({ epubMode: $event.target.value })">
                <option v-for="m in EPUB_MODES" :key="m" :value="m">{{ m }}</option>
              </select>
              <span class="small muted">解析模式使用 Shadow DOM 融合排版并支持简繁转换；排版异常时可切回 iframe。</span>
            </label>
            <label class="field"><span>章节请求超时（秒）</span><input class="input" type="number" min="1" max="300" :value="cfg.chapterRequestTimeout" @change="setNumber('chapterRequestTimeout', $event, 1, 300, true)" /></label>
            <label class="check-line span2"><input type="checkbox" :checked="!!cfg.keepScreenOn" @change="patch({ keepScreenOn: $event.target.checked })" /><span>阅读时保持屏幕常亮</span></label>
          </div>
        </section>

        <section class="rs-sec">
          <h3>自动阅读</h3>
          <div class="form-grid">
            <label class="field"><span>自动翻页方式</span>
              <select class="select" :value="cfg.autoReadingMethod" @change="patch({ autoReadingMethod: $event.target.value })">
                <option v-for="m in AUTO_READ_METHODS" :key="m" :value="m">{{ m }}</option>
              </select>
            </label>
            <label class="field"><span>像素滚动距离</span><input class="input" type="number" min="1" max="200" :value="cfg.autoReadingPixel" @change="setNumber('autoReadingPixel', $event, 1, 200, true)" /></label>
            <label class="field"><span>按行翻页间隔（ms）</span><input class="input" type="number" min="100" max="10000" step="100" :value="cfg.autoReadingLineTime" @change="setNumber('autoReadingLineTime', $event, 100, 10000, true)" /></label>
          </div>
        </section>

        <section class="rs-sec">
          <h3>快捷键</h3>
          <div class="form-grid">
            <label class="field"><span>快捷键模式</span>
              <select class="select" :value="cfg.quickKeyMode" @change="patch({ quickKeyMode: $event.target.value })">
                <option value="默认">默认</option><option value="自定义">自定义</option>
              </select>
            </label>
            <div class="field"><span>恢复默认</span><button class="btn ghost small" @click="resetQuickKeys">重置快捷键</button></div>
          </div>
          <div class="form-grid qk-grid" v-if="cfg.quickKeyMode === '自定义'">
            <label class="field" v-for="[k, label] in QUICK_KEYS" :key="k"><span>{{ label }}</span>
              <select class="select" :value="(cfg.quickKey || {})[k]" @change="onQuickKey(k, $event)">
                <option v-for="a in QUICK_ACTIONS" :key="a" :value="a">{{ a }}</option>
              </select>
            </label>
          </div>
        </section>
        <label class="check-line"><input type="checkbox" :checked="d.autoSync" :disabled="d.autoSyncSaving" @change="onAutoSync" /><span>{{ d.autoSyncSaving ? '正在同步配置…' : '自动同步阅读配置到当前账号' }}</span></label>
      </div>
      <template #footer>
        <div class="rs-foot-left">
          <button class="btn ghost" @click="R.restoreUserConfig()">同步服务端配置</button>
          <button class="btn ghost" @click="R.syncUserConfig()">备份到服务端</button>
          <button class="btn ghost" type="button" @click="R.openReplaceRules()">过滤规则管理</button>
        </div>
        <button class="btn primary rs-done-btn" @click="d.show = false">完成</button>
      </template>
    </r-modal>`
  };

  R.openReadSettings = function () {
    R.dlg.readSettings.autoSync = !R.getCache("notAutoSync");
    R.dlg.readSettings.show = true;
  };
})();
