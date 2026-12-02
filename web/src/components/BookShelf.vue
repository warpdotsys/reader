<template>
  <div class="popup-wrapper" :style="popupTheme">
    <div class="title-zone">
      <div class="title">书架({{ shelfBooks.length }})</div>
      <div :class="{ 'title-btn': true, loading: refreshLoading }">
        <!-- <span class="home-btn" @click="backToHome">回首页</span> -->
        <span :class="{ loading: refreshLoading }" @click="refreshShelf">
          <i class="el-icon-loading" v-if="refreshLoading"></i>
          {{ refreshLoading ? "刷新中..." : "刷新" }}
        </span>
      </div>
    </div>
    <div
      class="data-wrapper"
      ref="bookList"
      :class="{ night: $store.getters.isNight, day: !$store.getters.isNight }"
    >
      <!--
        「切换书籍」整个功能原来键盘完全用不了：168 个 .book-item 是裸 <div @click>，
        tabindex / role 都是 null，内部也没有任何可聚焦元素 —— 实测 777 个
        cursor:pointer 的元素里 777 个 Tab 到不了。

        168 个书卡不能每个都给 tabindex（那就是 168 个停靠点，比没有更糟），
        按 listbox 模式做：容器一个停靠点 + 方向键移动虚拟光标 + Enter 进入。
      -->
      <div
        class="shelfbook-list"
        role="listbox"
        tabindex="0"
        aria-label="切换书籍"
        :aria-activedescendant="kbdIndex >= 0 ? 'shelf-opt-' + kbdIndex : null"
        @keydown="onShelfKeydown"
      >
        <div
          class="book-item"
          v-for="(book, index) in shelfBooks"
          :class="{ selected: isSelected(book), 'kbd-cursor': kbdIndex === index }"
          :key="book.bookUrl"
          :id="'shelf-opt-' + index"
          role="option"
          :aria-selected="kbdIndex === index ? 'true' : 'false'"
          @click="changeBook(book)"
          ref="book"
        >
          <div class="book-title">
            <div class="book-name">
              {{ book.name }}
            </div>
            <div
              class="book-progress"
              v-if="book.totalChapterNum - 1 - book.durChapterIndex"
            >
              {{ book.totalChapterNum - 1 - book.durChapterIndex }}
            </div>
          </div>
          <div class="chapter-text">
            {{ book.durChapterTitle }}
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script>
import jump from "../plugins/jump";
import Axios from "../plugins/axios";
import { networkFirstRequest, errText } from "../plugins/helper";
export default {
  name: "BookShelf",
  data() {
    return {
      refreshLoading: false,
      /* 方向键虚拟光标。和 PopCatalog 一个思路：
         当前正在读的那本（.selected）和方向键光标（.kbd-cursor）是两回事，
         否则读屏和视觉都会混。 */
      kbdIndex: -1
    };
  },
  props: ["visible"],
  computed: {
    theme() {
      return this.$store.getters.config.theme;
    },
    popupTheme() {
      return {
        background: this.$store.getters.currentThemeConfig.popup,
        /* Element 的 .el-popover 自带 color: #606266（浅色主题的次要文字色），
           而这层挂在 body 上、全局规则改不动它 —— 夜间目录里 2733 个章节项
           都是 #606266 on #121212 = 3.1:1，读起来很吃力。
           走内联样式最稳（scoped 里写 color 会被 stylus 丢掉）。 */
        color: "var(--c-text)"
      };
    },
    shelfBooks() {
      return this.$store.getters.shelfBooks;
    }
  },
  mounted() {},
  watch: {
    visible(isVisible) {
      if (isVisible) {
        this.getBookshelf();
      }
    }
  },
  methods: {
    onShelfKeydown(e) {
      const list = this.shelfBooks || [];
      if (!list.length) return;
      const key = e.key;
      if (key !== "ArrowDown" && key !== "ArrowUp" && key !== "Home" && key !== "End" && key !== "Enter" && key !== " " && key !== "Spacebar") {
        return;
      }
      e.preventDefault();
      if (key === "Home") {
        this.kbdIndex = 0;
        this.scrollShelfCursorIntoView();
        return;
      }
      if (key === "End") {
        this.kbdIndex = list.length - 1;
        this.scrollShelfCursorIntoView();
        return;
      }
      if (key === "Enter" || key === " " || key === "Spacebar") {
        if (this.kbdIndex >= 0 && this.kbdIndex < list.length) {
          this.changeBook(list[this.kbdIndex]);
        }
        return;
      }
      const step = key === "ArrowDown" ? 1 : -1;
      const next = this.kbdIndex < 0 ? (step > 0 ? 0 : list.length - 1) : this.kbdIndex + step;
      this.kbdIndex = Math.max(0, Math.min(list.length - 1, next));
      this.scrollShelfCursorIntoView();
    },
    scrollShelfCursorIntoView() {
      this.$nextTick(() => {
        const el = this.$el && this.$el.querySelector(".kbd-cursor");
        if (el && el.scrollIntoView) el.scrollIntoView({ block: "nearest" });
      });
    },
    isSelected(book) {
      return book.bookUrl == this.$store.getters.readingBook.bookUrl;
    },
    getBookshelf(refresh) {
      /*
       * **早退条件漏了 `!refresh`，于是刷新按钮会永久卡在「刷新中...」。**
       *
       * 调用链：
       *     refreshShelf()  →  this.refreshLoading = true
       *                     →  this.getBookshelf(true)
       *                     →  `if (this.shelfBooks.length) return;`   ← 有书就直接返回
       *
       * `refreshLoading` 再也没人复位，按钮一直显示「刷新中...」，请求根本没发。
       * **而书架有书是正常状态 —— 也就是说这个刷新按钮从来没工作过。**
       *
       * 这个组件是阅读页「切换书籍」浮层，挂在 Reader.vue 里。
       */
      if (this.shelfBooks.length && !refresh) {
        return;
      }
      networkFirstRequest(
        () =>
          Axios.get(this.api + `/getBookshelf`, {
            params: {
              refresh: refresh ? 1 : 0
            }
          }),
        /*
         * **缓存 key 和 App.vue 对齐。**
         *
         * 这里原来是 `"getBookshelf" + username`（= `getBookshelftranswarp`），
         * 而 App.vue 用的是 `"getBookshelf@" + currentUserName`（= `getBookshelf@transwarp`）。
         * **同一份数据写了两个 key**：
         *   - 两边各存一份，IndexedDB 里重复
         *   - 更糟的是**离线回退互相看不到对方的缓存** ——
         *     后端停了，App.vue 能拿到缓存，这个浮层拿不到
         */
        "getBookshelf@" +
          ((this.$store.state.userInfo || {}).username || "default")
      ).then(
        res => {
          this.refreshLoading = false;
          if (res.data.isSuccess) {
            this.$store.commit("setShelfBooks", res.data.data);
            if (this.shelfBooks.length) {
              this.jumpToActive();
            }
          }
        },
        error => {
          this.refreshLoading = false;
          this.$message.error(
            "获取书架书籍失败 " + errText(error)
          );
          throw error;
        }
      );
    },
    changeBook(book) {
      const readingBook = {
        name: book.name,
        bookUrl: book.bookUrl,
        index: book.index ?? book.durChapterIndex ?? 0,
        type: book.type,
        coverUrl: book.customCoverUrl || book.coverUrl,
        tocUrl: book.tocUrl,
        author: book.author,
        origin: book.origin,
        originName: book.originName,
        latestChapterTitle: book.latestChapterTitle,
        intro: book.intro
      };
      this.$emit("changeBook", readingBook);
    },
    refreshShelf() {
      if (this.refreshLoading) return;
      this.refreshLoading = true;
      this.getBookshelf(true);
    },
    jumpToActive() {
      this.$nextTick(() => {
        let index = -1;
        this.shelfBooks.some((v, i) => {
          if (v.bookUrl == this.$store.getters.readingBook.bookUrl) {
            index = i;
            return true;
          }
        });
        if (index < 0) {
          return;
        }
        if (!this.$refs.book || !this.$refs.book[index]) {
          setTimeout(() => {
            this.jumpToActive();
          }, 10);
          return;
        }
        let wrapper = this.$refs.bookList;
        jump(this.$refs.book[index], {
          container: wrapper,
          duration: 0
        });
      });
    },
    backToHome() {
      this.$emit("toShelf");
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
    .home-btn {
      display: inline-block;
      margin-right: 25px;
    }
    &.loading {
      color: var(--c-text-secondary);
    }
  }

  .data-wrapper {
    height: 300px;
    overflow: auto;

    .shelfbook-list {
      display: flex;
      flex-direction: column;
      gap: 16px;

      .book-item {
        width: 100%;
        cursor: pointer;
        display: flex;
        flex-direction: column;
        max-width: 100%;
        overflow: hidden;
        padding: 8px 0;

        .book-title {
          display: flex;
          flex-direction: row;
          flex-wrap: wrap;
          justify-content: space-between;
          align-items: center;

          .book-name {
            font-size: 16px;
            overflow: hidden;
            white-space: nowrap;
            text-overflow: ellipsis;
          }
          .book-progress {
            float: right;
            font-size: 12px;
          }
        }

        .chapter-text {
          overflow: hidden;
          white-space: nowrap;
          text-overflow: ellipsis;
          color: var(--c-text-tertiary);
          font-size: 14px;
          margin-top: 6px;
        }

        &.selected {
          .book-name {
            color: var(--c-primary);
          }
        }
      }
    }
  }

  @media (min-width: 900px) {
    .popup-wrapper .data-wrapper .shelfbook-list {
      flex-direction: row;
      flex-wrap: wrap;
      gap: 16px 24px;
      .book-item {
        width: calc(25% - 18px);
      }
    }
  }

  .data-wrapper::-webkit-scrollbar {
    width: 0 !important;
  }

  .night {
    .shelfbook-list {
      .book-item {
        border-bottom: 1px solid var(--c-border);

        .book-title {
          color: var(--c-text-tertiary);
        }

        .chapter-text {
          color: var(--c-text-secondary);
        }
      }
    }
  }

  .day {
    >>>.book-item {
      border-bottom: 1px solid var(--c-border-soft);
    }
  }
}

/* 方向键光标：和「正在读的那本」（.selected）用不同样式，否则两者会混 */
.shelfbook-list:focus-visible {
  outline: 2px solid var(--c-primary, #409eff);
  outline-offset: -2px;
}

.shelfbook-list .book-item.kbd-cursor {
  background: rgba(127, 127, 127, 0.18);
  border-radius: var(--radius-md);
}
</style>
