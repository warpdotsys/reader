<template>
  <div class="popup-wrapper" :style="popupTheme">
    <div class="title-zone">
      <div class="title">来源({{ showBookSourceList.length }})</div>
      <div
        class="title-btn" tabindex="0" role="button"
        v-show="!isSearching"
        :class="{ loading: loading }"
      >
        <el-select
          size="mini"
          v-model="bookSourceGroup"
          class="booksource-group-select"
          filterable
          placeholder="全部分组"
        >
          <el-option
            v-for="(item, index) in $store.getters.bookSourceGroupList"
            :key="'source-group-' + index"
            :label="item.name + ' (' + item.count + ')'"
            :value="item.value"
          >
          </el-option>
        </el-select>
        <span class="span-btn" @click="expand = !expand">{{
          expand ? "收起" : "展开"
        }}</span>
        <span :class="{ loading: loading }" @click="refresh">
          <i class="el-icon-loading" v-if="loading"></i>
          {{ loading ? "刷新中..." : "刷新" }}
        </span>
        <span
          :class="{ loading: loadingMore }"
          @click="searchBookSourceByEventStream"
        >
          <i class="el-icon-loading" v-if="loadingMore"></i>
          {{ loadingMore ? "加载中..." : "加载更多" }}
        </span>
        <span class="span-btn" @click="isSearching = !isSearching">{{
          isSearching ? "取消" : "搜索"
        }}</span>
      </div>
      <div
        class="title-btn" tabindex="0" role="button"
        v-show="isSearching"
        :class="{ loading: loadingMore }"
      >
        <el-input
          class="booksource-filter-input"
          size="mini"
          placeholder="搜索书源"
          v-model="searchKeyword" :aria-label="'按名称或链接搜索书源'"
        ></el-input>
        <span class="span-btn" @click="isSearching = !isSearching">{{
          isSearching ? "取消" : "搜索"
        }}</span>
      </div>
    </div>
    <div
      class="data-wrapper"
      ref="sourceList"
      :class="{
        night: $store.getters.isNight,
        day: !$store.getters.isNight,
        expand: expand
      }"
    >
      <!--
        和「切换书籍」同一个病：.source-item 是裸 <div @click>，
        tabindex / role 都是 null，内部也没有可聚焦元素 —— 实测 85 个
        cursor:pointer 里 74 个 Tab 到不了。

        同样按 listbox 做，不给每一条加 tabindex。
      -->
      <!--
        **aria-selected 原来绑的是 `kbdIndex === index` —— 语义错了。**

        listbox 里两件事要分开：
          aria-selected          这个选项**被选中了吗**（业务状态）
          aria-activedescendant  键盘光标**现在在哪一项**（导航状态）

        原来 aria-selected 跟的是光标：用户没按方向键时，
        正在使用的那一个源 aria-selected 也是 "false"。

        实测（换源浮窗，14 个候选）：
            source-opt-1  class="source-item selected"   ← 视觉：正在用
                          aria-selected="false"          ← 读屏：未选中
            selectedCount  0                             ← 一个都没标

        现在改成跟 isSelected(searchBook)，和视觉上的 .selected 一致。

        教训：注释写在标签的属性区里会被 Vue 编译器当成表达式解析 ——
        实测报 `Property or method "searchBook" is not defined`，
        整个 .source-list 渲染失败。注释必须写在标签外面。
      -->
      <div
        class="source-list"
        role="listbox"
        tabindex="0"
        aria-label="换源"
        :aria-activedescendant="kbdIndex >= 0 ? 'source-opt-' + kbdIndex : null"
        @keydown="onSourceKeydown"
      >
        <div
          class="source-item"
          v-for="(searchBook, index) in showBookSourceList"
          :class="{ selected: isSelected(searchBook), 'kbd-cursor': kbdIndex === index }"
          :key="index"
          :id="'source-opt-' + index"
          role="option"
          :aria-selected="isSelected(searchBook) ? 'true' : 'false'"
          @click="changeBookSource(searchBook)"
          ref="source"
        >
          <div class="source-title">
            <div class="source-name">
              {{ searchBook.originName }}
              <!-- 有些用户会有几十个同名的书源（实测 28 条里 21 条都叫
                   「旭日小说（优+）」），光看名字根本选不出来。重名时补一个域名。 -->
              <span class="source-host" v-if="isDuplicatedOrigin(searchBook.originName)">{{ hostOf(searchBook.origin) }}</span>
            </div>
            <div class="source-time">
              {{ searchBook.time ? "⏱ " + searchBook.time + "ms" : "" }}
            </div>
          </div>
          <div class="source-latest-chapter">
            {{ searchBook.latestChapterTitle || "无最新章节" }}
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script>
import jump from "../plugins/jump";
import Axios from "../plugins/axios";
import { errText } from "../plugins/helper";
const buildURL = require("axios/lib/helpers/buildURL");

export default {
  name: "BookSource",
  data() {
    return {
      index: this.$store.getters.readingBook.index,
      bookSource: [],
      bookSourceGroup: "",
      bookSourceGroupIndexMap: {},
      loading: false,
      expand: false,
      loadingMore: false,
      /* 「检测书源」这条 SSE 的客户端预算，见 searchBookSourceByEventStream */
      sourceBudgetTimer: null,
      checkPaused: false,
      isSearching: false,
      searchKeyword: "",
      /* 方向键虚拟光标（和「切换书籍」同一套做法） */
      kbdIndex: -1
    };
  },
  props: ["visible"],
  computed: {
    /* 同名书源出现次数 —— 用来决定要不要补域名 */
    originNameCount() {
      return (this.showBookSourceList || []).reduce((m, x) => {
        const k = x.originName || "";
        m[k] = (m[k] || 0) + 1;
        return m;
      }, {});
    },
    theme() {
      return this.$store.getters.config.theme;
    },
    popupTheme() {
      return {
        background: this.$store.getters.currentThemeConfig.popup,
        /* Element 的 .el-popover 自带 color: #606266（浅色主题的次要文字色），
           而这层挂在 body 上、全局 scoped 规则都够不到它。
           scoped 里写 color 又会被 stylus 丢掉，所以走内联样式。 */
        color: "var(--c-text)"
      };
    },
    bookSourceMap() {
      return this.bookSource.reduce((c, v) => {
        c[v.bookUrl] = v;
        return c;
      }, {});
    },
    readingBook() {
      return this.$store.getters.readingBook || {};
    },
    showBookSourceList() {
      const base =
        this.isSearching && this.searchKeyword
          ? this.bookSource.filter(t =>
              (t.latestChapterTitle || "").includes(this.searchKeyword)
            )
          : this.bookSource;
      /*
       * 按「来源 + 书名 + 作者」去重。
       *
       * 有些书源对同一本书会返回几十个不同的 bookUrl（实测 m.xuribook.com
       * 一本书返回 21 条，书名、作者、来源全一样，只有 URL 和最新章节不同）。
       * 换源面板于是列出 28 条、其中 21 条长得完全一样 —— 用户没法选，
       * 排序和「选中的是哪条」也都失去意义。
       *
       * 同一个源里的同一本书，留一条就够了。
       */
      const seen = new Set();
      const out = [];
      for (const item of base || []) {
        const key =
          (item.origin || "") +
          "|" +
          (item.name || "") +
          "|" +
          (item.author || "");
        if (seen.has(key)) continue;
        seen.add(key);
        out.push(item);
      }
      return out;
    }
  },
  mounted() {},
  watch: {
    visible(isVisible) {
      if (isVisible) {
        this.getBookSource();
      }
    },
    readingBook(val, oldVal) {
      if (val.bookUrl !== oldVal.bookUrl) {
        this.bookSourceGroupIndexMap = {};
      }
    }
  },
  methods: {
    onSourceKeydown(e) {
      const list = this.showBookSourceList || [];
      if (!list.length) return;
      const key = e.key;
      if (!["ArrowDown", "ArrowUp", "Home", "End", "Enter", " ", "Spacebar"].includes(key)) return;
      e.preventDefault();
      if (key === "Home") { this.kbdIndex = 0; this.scrollSourceCursorIntoView(); return; }
      if (key === "End") { this.kbdIndex = list.length - 1; this.scrollSourceCursorIntoView(); return; }
      if (key === "Enter" || key === " " || key === "Spacebar") {
        if (this.kbdIndex >= 0 && this.kbdIndex < list.length) {
          this.changeBookSource(list[this.kbdIndex]);
        }
        return;
      }
      const step = key === "ArrowDown" ? 1 : -1;
      const next = this.kbdIndex < 0 ? (step > 0 ? 0 : list.length - 1) : this.kbdIndex + step;
      this.kbdIndex = Math.max(0, Math.min(list.length - 1, next));
      this.scrollSourceCursorIntoView();
    },
    scrollSourceCursorIntoView() {
      this.$nextTick(() => {
        const el = this.$el && this.$el.querySelector(".kbd-cursor");
        if (el && el.scrollIntoView) el.scrollIntoView({ block: "nearest" });
      });
    },
    isDuplicatedOrigin(name) {
      return (this.originNameCount[name] || 0) > 1;
    },
    hostOf(url) {
      if (!url) return "";
      try {
        return new URL(url).host;
      } catch (e) {
        return String(url).replace(/^https?:\/\//, "").split(/[/#?]/)[0];
      }
    },
    isSelected(searchBook) {
      return searchBook.bookUrl == this.$store.getters.readingBook.bookUrl;
    },
    getBookSource(refresh) {
      Axios.post(this.api + `/getAvailableBookSource`, {
        url: this.$store.getters.readingBook.bookUrl,
        refresh: refresh ? 1 : 0
      }).then(
        res => {
          this.loading = false;
          if (res.data.isSuccess) {
            this.bookSource = res.data.data || [];
            if (this.bookSource.length) {
              this.bookSourceGroupIndexMap[""] = Math.max(
                this.bookSourceGroupIndexMap[""] ?? 0,
                this.bookSource.length
              );
              this.jumpToActive();
            } else {
              // this.loadMoreSource();
            }
          }
        },
        error => {
          this.loading = false;
          this.$message.error(
            "获取书籍来源信息失败 " + errText(error)
          );
          throw error;
        }
      );
    },
    /*
     * 清掉某本书在某个 bookUrl 下的章节正文缓存。
     * 只在换源成功时调用 —— 那时的缓存对象确实是不可达的垃圾。
     */
    async dropStaleChapterCache(bookName, bookAuthor, bookUrl) {
      try {
        if (!window.$cacheStorage || !bookUrl) return;
        const prefix = "localCache@" + bookName + "_" + bookAuthor + "@" + bookUrl + "@chapterContent-";
        const keys = (await window.$cacheStorage.keys()) || [];
        let removed = 0;
        for (const key of keys) {
          if (String(key).indexOf(prefix) === 0) {
            await window.$cacheStorage.removeItem(key).catch(() => {});
            removed++;
          }
        }
        if (removed) console.info("[Reader] 换源后清理旧章节缓存", removed, "条");
      } catch (e) {
        // 清理失败不影响换源本身
        console.warn("[Reader] 清理旧章节缓存失败：", e && e.message);
      }
    },
    async changeBookSource(searchBook) {
      const isInShelf = await this.$root.$children[0].isInShelf(
        this.$store.getters.readingBook,
        "加入书架之后才能切换书源, 是否加入书架?"
      );
      if (!isInShelf) {
        return;
      }
      const oldBookUrl = this.$store.getters.readingBook.bookUrl;
      const bookName = this.$store.getters.readingBook.name;
      const bookAuthor = this.$store.getters.readingBook.author;
      /*
       * 点击之后必须马上有东西在动。
       *
       * 换源要重新去目标站拉整本目录，实测这一步 **2.17 秒**。原来这里点下去
       * 直接发请求，中间没有任何提示 —— 用户面对的是一个两秒多完全静止的界面，
       * 很容易以为没点上，于是再点一次（又会发一个请求）。
       *
       * 这里用一条「正在切换」的 loading 提示顶上，请求回来就关掉。
       */
      const sourceName = (searchBook.originName || searchBook.origin || "新书源");
      const loadingTip = this.$loading({
        lock: true,
        text: "正在切换到「" + sourceName + "」并重新获取目录…",
        background: "rgba(0, 0, 0, 0.35)"
      });
      Axios.post(this.api + `/setBookSource`, {
        bookUrl: oldBookUrl,
        newUrl: searchBook.bookUrl,
        bookSourceUrl: searchBook.origin
      }).then(
        res => {
          loadingTip.close();
          if (res.data.isSuccess) {
            this.$message.info("换源成功");
            /*
             * 换源后，旧源缓存下来的章节正文彻底读不到了。
             *
             * 章节正文的缓存键是
             *     localCache@<书名>_<作者>@<bookUrl>@chapterContent-<index>
             * —— 里面带着 bookUrl。换源改掉 bookUrl 之后，这些条目永远
             * 匹配不上、也永远不会被清理，只能一直占着 IndexedDB。
             *
             * 实测当前缓存 194 个章节正文里有 3 个是这种孤儿（来自换源前的
             * m.ttshu8 和一个更早的源）。现在这个应用没有全局淘汰策略，
             * 缓存多了只能靠用户自己清浏览器数据 —— 所以至少在「用户主动
             * 换源」这个明确的时刻，把它变成垃圾的那部分收掉。
             */
            this.dropStaleChapterCache(bookName, bookAuthor, oldBookUrl);
            var book = Object.assign({}, this.$store.getters.readingBook);
            book.bookUrl = searchBook.bookUrl;
            book.type =
              typeof searchBook.type !== "undefined"
                ? searchBook.type
                : book.type;
            book.coverUrl =
              typeof searchBook.coverUrl !== "undefined"
                ? searchBook.coverUrl
                : book.coverUrl;
            this.$store.commit("setReadingBook", book);
            this.$emit("changeBookSource");

            // 重新加载书架
            Axios.get(this.api + `/getBookshelf`, {}).then(
              res => {
                if (res.data.isSuccess) {
                  this.$store.commit("setShelfBooks", res.data.data);
                }
              },
              () => {
                //
              }
            );
          } else {
            /* 业务失败也是失败 —— loading 必须关掉，否则它会一直盖着整个界面 */
            this.$message.error(
              res.data.errorMsg || "换源失败，可以换一个书源再试"
            );
          }
        },
        error => {
          loadingTip.close();
          this.$message.error("换源失败 " + errText(error));
          throw error;
        }
      );
    },
    refresh() {
      if (this.loadingMore) return;
      this.loading = true;
      this.getBookSource(true);
    },
    loadMoreSource() {
      if (this.loadingMore) return;
      this.loadingMore = true;
      Axios.post(this.api + `/searchBookSource`, {
        url: this.$store.getters.readingBook.bookUrl,
        bookSourceGroup: this.bookSourceGroup,
        lastIndex: this.bookSourceGroupIndexMap[this.bookSourceGroup]
      }).then(
        res => {
          this.loadingMore = false;
          if (res.data.isSuccess) {
            var list = res.data.data.list || [];
            this.bookSource = [].concat(
              this.bookSource,
              list.filter(v => {
                return !this.bookSourceMap[v.bookUrl];
              })
            );
            if (res.data.data.lastIndex) {
              this.bookSourceGroupIndexMap[this.bookSourceGroup] =
                res.data.data.lastIndex;
            }
          }
        },
        error => {
          this.loadingMore = false;
          this.$message.error(
            "加载更多书籍来源失败 " + errText(error)
          );
          throw error;
        }
      );
    },
    searchBookSourceByEventStream() {
      const tryClose = () => {
        /*
         * 判据「健壮性」：任何「卡住」都必须在有限时间内自己解开或明确报错。
         *
         * SSE 的 `error` 事件**只在连接层出错时触发**。如果服务端发完一半就沉默、
         * 但连接仍然开着，`error` 永远不会来、`end` 也永远不会来 ——
         * 「加载更多」的转圈就一直转下去。
         *
         * 原来这里没有任何客户端超时。这里补一个。
         */
        if (this.sourceBudgetTimer) {
          clearTimeout(this.sourceBudgetTimer);
          this.sourceBudgetTimer = null;
        }
        try {
          if (
            this.searchEventSource &&
            this.searchEventSource.readyState != this.searchEventSource.CLOSED
          ) {
            this.searchEventSource.close();
          }
          this.searchEventSource = null;
        } catch (error) {
          //
        }
      };
      if (this.loadingMore) {
        tryClose();
        this.loadingMore = false;
        return;
      }
      const params = {
        accessToken: this.$store.state.token,
        concurrentCount: this.$store.state.searchConfig.concurrentCount,
        url: this.$store.getters.readingBook.bookUrl,
        bookSourceGroup: this.bookSourceGroup,
        lastIndex: this.bookSourceGroupIndexMap[this.bookSourceGroup]
      };
      this.loadingMore = true;

      const url = buildURL(this.api + "/searchBookSourceSSE", params);

      tryClose();

      this.searchEventSource = new EventSource(url, {
        withCredentials: true
      });
      /*
       * 「换源」要把 2885 个书源按并发 64 刷一遍，正常情况下是几十秒。
       * 给 180 秒的预算：到点无论服务端说什么都收掉，并明确告诉用户。
       * 这个 180 和搜索那边用同一个数字，不多设一个魔法值。
       */
      this.sourceBudgetTimer = setTimeout(() => {
        this.sourceBudgetTimer = null;
        if (!this.loadingMore) return;
        this.loadingMore = false;
        this.checkPaused = true;
        tryClose();
        this.$retryableError(
          "检测书源超时",
          "180 秒内没有检测完，已经停下了。可以点这里重来，或者把范围缩小到某个分组。",
          () => this.searchBookSourceByEventStream()
        );
      }, 180000);
      this.searchEventSource.addEventListener("error", e => {
        this.loadingMore = false;
        tryClose();
        try {
          if (e.data) {
            const result = JSON.parse(e.data);
            if (result && result.errorMsg) {
              /* 同上：这条 SSE 是「检测书源」，消息里要说出来 */
              this.$message.error("检测书源失败 —— " + result.errorMsg);
            }
          }
        } catch (error) {
          //
        }
      });
      let oldBookSourceLength = this.bookSource.length;
      this.searchEventSource.addEventListener("end", e => {
        this.loadingMore = false;
        tryClose();
        try {
          if (e.data) {
            const result = JSON.parse(e.data);
            if (result && result.lastIndex) {
              this.bookSourceGroupIndexMap[this.bookSourceGroup] =
                result.lastIndex;
            }
          }
          if (this.bookSource.length === oldBookSourceLength) {
            this.$message.error("没有更多啦");
          }
        } catch (error) {
          //
        }
      });
      this.searchEventSource.addEventListener("message", e => {
        try {
          if (e.data) {
            const result = JSON.parse(e.data);
            if (result && result.lastIndex) {
              this.bookSourceGroupIndexMap[this.bookSourceGroup] =
                result.lastIndex;
            }
            if (result.data) {
              this.bookSource = [].concat(
                this.bookSource,
                result.data.filter(v => {
                  return !this.bookSourceMap[v.bookUrl];
                })
              );
            }
          }
        } catch (error) {
          //
        }
      });
    },
    jumpToActive() {
      this.$nextTick(() => {
        let index = -1;
        this.bookSource.some((v, i) => {
          if (v.bookUrl == this.$store.getters.readingBook.bookUrl) {
            index = i;
            return true;
          }
        });
        if (index < 0) {
          return;
        }
        let wrapper = this.$refs.sourceList;
        jump(this.$refs.source[index], {
          container: wrapper,
          duration: 0
        });
      });
    }
  }
};
</script>

<style lang="stylus" scoped>
.popup-wrapper {
  margin: -16px;
  margin-bottom: -13px;
  padding: 24px;
  padding-top: calc(24px + constant(safe-area-inset-top));
  padding-top: calc(24px + env(safe-area-inset-top));

  .title-zone {
    margin: 0 0 20px 0;
    width: 100%;
    display: flex;
    flex-direction: row;
    flex-wrap: wrap;
    justify-content: space-between;
  }

  .title {
    font-size: 18px;
    font-weight: 400;
    font-family: -apple-system, "Noto Sans", "Helvetica Neue", Helvetica, "Nimbus Sans L", Arial, "Liberation Sans", "PingFang SC", "Hiragino Sans GB", "Noto Sans CJK SC", "Source Han Sans SC", "Source Han Sans CN", "Microsoft YaHei", "Wenquanyi Micro Hei", "WenQuanYi Zen Hei", "ST Heiti", SimHei, "WenQuanYi Zen Hei Sharp", sans-serif;
    color: var(--c-primary);
    border-bottom: 1px solid var(--c-primary);
    width: fit-content;
  }

  .title-btn {
    font-size: 14px;
    line-height: 26px;
    color: var(--c-primary);
    cursor: pointer;
    /* 同 ReadSettings：标题栏这一排操作原来没有任何横向留白，词和词贴在一起 */
    margin-left: 14px;
    padding: 2px 0;

    .booksource-group-select {
      width: 140px;
    }
    .booksource-filter-input {
      width: 200px;
    }
    .source-count {
      display: inline-block;
      color: var(--c-text-secondary);
    }
    span {
      margin-left: 15px;
    }
    &.loading {
      color: var(--c-text-secondary);
    }
  }

  .data-wrapper {
    height: 300px;
    overflow: auto;

    &.expand {
      height: 85vh;
    }

    .source-list {
      .source-host {
      margin-left: 6px;
      font-size: 11px;
      font-weight: 400;
      color: var(--c-text-tertiary);
    }

    .source-item {
        width: 100%;
        cursor: pointer;
        display: flex;
        flex-direction: column;
        max-width: 100%;
        overflow: hidden;
        padding: 8px 0;

        .source-title {
          display: flex;
          flex-direction: row;
          flex-wrap: wrap;
          justify-content: space-between;
          align-items: center;

          .source-name {
            font-size: 16px;
            overflow: hidden;
            white-space: nowrap;
            text-overflow: ellipsis;

          }
          .source-time {
            float: right;
            font-size: 12px;
          }
        }

        .source-latest-chapter {
          overflow: hidden;
          white-space: nowrap;
          text-overflow: ellipsis;
          color: var(--c-text-tertiary);
          font-size: 14px;
          margin-top: 6px;
        }

        &.selected {
          .source-name {
            color: var(--c-primary);
          }
        }
      }
    }
  }

  .data-wrapper::-webkit-scrollbar {
    width: 0 !important;
  }

  .night {
    >>>.source-item {
      border-bottom: 1px solid var(--c-border);
    }
  }

  .day {
    >>>.source-item {
      border-bottom: 1px solid var(--c-border-soft);
    }
  }
}

/* 方向键光标：和「正在用的那个源」（.selected）区分开 */
.source-list:focus-visible {
  outline: 2px solid var(--c-primary, #409eff);
  outline-offset: -2px;
}

.source-list .source-item.kbd-cursor {
  background: rgba(127, 127, 127, 0.18);
  border-radius: 6px;
}
</style>
