<template>
  <div class="popup-wrapper" :style="popupTheme">
    <div class="title-zone">
      <div class="title">
        目录
        <span v-if="catalog.length">({{ catalog.length }})</span>
      </div>
      <div :class="{ 'title-btn': true }">
        <span class="span-btn" role="button" tabindex="0" v-if="catalog.length" @click="asc = !asc"
          @keydown.enter.prevent="asc = !asc" @keydown.space.prevent="asc = !asc">{{
          asc ? "倒序" : "顺序"
        }}</span>
        <span class="span-btn" role="button" tabindex="0" v-if="catalog.length" @click="toTop"
          @keydown.enter.prevent="toTop" @keydown.space.prevent="toTop">顶部</span>
        <span class="span-btn" role="button" tabindex="0" v-if="catalog.length" @click="toBottom"
          @keydown.enter.prevent="toBottom" @keydown.space.prevent="toBottom"
          >底部</span
        >
        <span
          class="span-btn"
          v-if="book.origin === 'loc_book'"
          role="button"
          tabindex="0"
          @click="changeRule"
          @keydown.enter.prevent="changeRule"
          @keydown.space.prevent="changeRule"
        >
          修改规则
        </span>
        <span
          :class="{ loading: refreshLoading, 'refresh-btn': true }"
          role="button"
          tabindex="0"
          @click="refreshChapter"
          @keydown.enter.prevent="refreshChapter"
          @keydown.space.prevent="refreshChapter"
        >
          <i class="el-icon-loading" v-if="refreshLoading"></i>
          {{ refreshLoading ? "刷新中..." : "刷新" }}
        </span>
        <span class="span-btn" role="button" tabindex="0" @click="isSearching = !isSearching"
          @keydown.enter.prevent="isSearching = !isSearching"
          @keydown.space.prevent="isSearching = !isSearching">{{
          isSearching ? "取消" : "搜索"
        }}</span>
      </div>
      <div class="title-btn" tabindex="0" role="button" v-show="isSearching">
        <el-input
          class="booksource-filter-input"
          size="mini"
          placeholder="搜索目录"
          v-model="searchKeyword" :aria-label="'在目录里搜索章节'"
        ></el-input>
        <span class="span-btn" role="button" tabindex="0" @click="isSearching = !isSearching"
          @keydown.enter.prevent="isSearching = !isSearching"
          @keydown.space.prevent="isSearching = !isSearching">{{
          isSearching ? "取消" : "搜索"
        }}</span>
      </div>
    </div>
    <div
      class="data-wrapper"
      ref="cataData"
      :class="{ night: $store.getters.isNight, day: !$store.getters.isNight, expand: expand }"
    >
      <!--
        章节行原来全是 `<div @click>`，键盘一个都到不了（457 章，0 个可聚焦）。
        又不能给每行加 tabindex="0" —— 那是 457 个 Tab 停靠点，比没有更糟。
        按 listbox 模式做：容器一个停靠点 + 方向键移动 + aria-activedescendant。
      -->
      <div
        class="cata"
        ref="cataListBox"
        tabindex="0"
        role="listbox"
        aria-label="章节目录"
        :aria-activedescendant="kbdIndex >= 0 ? 'cata-opt-' + kbdIndex : null"
        @keydown="onCatalogKeydown"
      >
        <!-- start 让目录打开时就落在当前章，而不是永远从第 1 章开始 -->
        <VirtList ref="cataVirt" :item-key="'index'" :list="cataList" :min-size="30" item-class="log" :start="startIndex">
          <template slot-scope="{ itemData: note, index }">
            <div
              :id="'cata-opt-' + index"
              role="option"
              :aria-selected="kbdIndex === index ? 'true' : 'false'"
              :data-kbd-index="index"
              :class="{ selected: isSelected(index), 'kbd-cursor': kbdIndex === index }"
              @click="gotoChapter(note)"
            >
              <div
                :class="{
                  'log-text': true,
                  cached: cachedCataMap[note.index]
                }"
              >
                {{ note.title }}
              </div>
            </div>
          </template>
        </VirtList>
      </div>
    </div>
  </div>
</template>

<script>
import jump from "../plugins/jump";
import VirtList from "./VirtList";
import Axios from "../plugins/axios";
import Vue from "vue";
import { errText } from "../plugins/helper";

export default {
  name: "PopCata",
  components: { VirtList },
  data() {
    return {
      refreshLoading: false,
      asc: true,
      expand: false,
      cachedCataMap: {},
      tocUrl: "",
      isSearching: false,
      searchKeyword: "",
      /* listbox 的虚拟光标：只在这个值上做方向键移动，不给每行加 tabindex */
      kbdIndex: -1
    };
  },
  props: ["visible"],
  watch: {
    /* `start` 只在 VirtList 挂载那一刻读一次，而这个面板是提前挂载的
       （挂载时目录往往还没加载，start 算出来是 0），所以打开时要再定位一次。
       不定位的话，3099 章的书打开目录永远停在第 1 章。 */
    visible(isVisible) {
      if (!isVisible) return;
      this.$nextTick(() => {
        const virt = this.$refs.cataVirt;
        if (virt && typeof virt.scrollToIndex === "function" && this.cataList.length) {
          virt.scrollToIndex(this.startIndex);
        }
      });
    }
  },
  computed: {
    book() {
      return this.$store.getters.readingBook;
    },
    index() {
      return this.$store.getters.readingBook.index;
    },
    /* cataList 正序时当前章就是 index；倒序时位置要翻过来。
       虚拟列表只认「列表里的第几项」，所以这里给它换算好。 */
    startIndex() {
      const total = this.catalog.length;
      const idx = Number(this.index) || 0;
      if (!total) return 0;
      return this.asc ? Math.min(idx, total - 1) : Math.max(total - 1 - idx, 0);
    },
    catalog() {
      return this.$store.getters.readingBook.catalog || [];
    },
    cataList() {
      if (this.isSearching && this.searchKeyword) {
        if (this.asc) {
          return this.catalog.filter(item =>
            (item.title || "").includes(this.searchKeyword)
          );
        }
        return [].concat(this.catalog).reverse().filter(item =>
          (item.title || "").includes(this.searchKeyword)
        );
      }
      if (this.asc) {
        return this.catalog;
      } else {
        return [].concat(this.catalog).reverse();
      }
    },
    theme() {
      return this.$store.getters.config.theme;
    },
    popupTheme() {
      return {
        background: this.$store.getters.currentThemeConfig.popup,
        /* Element 的 .el-popover 自带 color: #606266（浅色主题的次要文字色），
           而这层挂在 body 上、全局规则改不动它 —— 夜间目录里 2733 个章节项
           都是 #606266 on #121212 = 3.1:1，读起来很吃力。
           scoped 样式里写 color 会被 stylus 丢掉（实测编译后 color 为空，
           加 !important 也一样），所以直接走内联样式，最稳。 */
        color: "var(--c-text)"
      };
    },
    tocRuleList() {
      if (!this.book || !this.book.originName) {
        return [];
      }
      if (this.book.originName.toLowerCase().endsWith(".txt")) {
        // txt
        return this.$store.state.txtTocRules;
      } else {
        // epub
        return [
          { name: "根据 Spin 获取章节，使用 Toc 补充章节名", rule: "spin+toc" },
          { name: "根据 Spin 获取章节，强制使用 Toc 章节名", rule: "spin<toc" },
          { name: "根据 Spin 获取章节", rule: "spin" },
          { name: "根据 Toc 获取章节，使用 Spin 补充章节名", rule: "toc+spin" },
          { name: "根据 Toc 获取章节，强制使用 Spin 章节名", rule: "toc<spin" },
          { name: "根据 Toc 获取章节", rule: "toc" }
        ];
      }
    }
  },
  mounted() {
    window.popcatalogComp = this;
    /* 打开时就停在当前章上，方向键从这里开始 */
    this.$nextTick(() => {
      if (this.kbdIndex < 0 && (this.cataList || []).length) {
        this.kbdIndex = this.startIndex >= 0 ? this.startIndex : 0;
      }
    });
  },
  watch: {
    visible(isVisible) {
      if (isVisible) {
        this.computeCachedCata();
        this.$nextTick(() => {
          this.jumpToCurrent();
          /*
           * kbdIndex 要在这里定，不能在 mounted ——
           * 组件挂载时 cataList 还没数据（实测 mounted 里跑完仍是 -1），
           * 而浮窗每次打开时 cataList 已经是新的了。
           */
          if ((this.cataList || []).length) {
            const cur = this.startIndex >= 0 ? this.startIndex : 0;
            this.kbdIndex = Math.min(cur, this.cataList.length - 1);
          }
        });
      }
    },
    catalog() {
      this.refreshLoading = false;
      this.computeCachedCata();
    },
    index() {
      this.computeCachedCata();
    },
    asc() {
      this.jumpToCurrent();
    }
  },
  methods: {
    isSelected(index) {
      if (this.asc) {
        return index == this.$store.getters.readingBook.index;
      } else {
        return (
          this.catalog.length - 1 - index ==
          this.$store.getters.readingBook.index
        );
      }
    },
    gotoChapter(note) {
      const index = this.catalog.indexOf(note);
      this.$emit("close");
      this.$emit("gotoChapter", index);
    },
    refreshChapter() {
      this.refreshLoading = true;
      this.$emit("refresh");
    },
    /**
     * 让父组件在刷新结束（成功或失败）时调一次，把按钮复位。
     *
     * **原来的复位只挂在 `catalog` 的 watcher 上** ——
     * 也就是「catalog 变了才复位」。可刷新失败时 catalog 不会变，
     * 于是按钮永久停在「刷新中...」。实测这条路径：
     *
     *     点刷新 → refreshLoading = true
     *            → 父组件 loadCatalog 失败 → 弹一条可点重试的通知
     *            → catalog 没变 → watcher 不触发
     *            → **按钮一直「刷新中...」，而且再点也不会重发**
     *              （refreshChapter 没有守卫，但用户看到的是转圈，以为在跑）
     *
     * 父组件 Reader.vue 的 refreshCatalog 现在改成在 `.finally()` 里调这个方法。
     */
    doneRefreshing() {
      this.refreshLoading = false;
    },
    async changeRule() {
      const res = await this.$msgbox({
        title: "修改目录规则",
        message: this.renderComp(),
        showCancelButton: true,
        confirmButtonText: "确定",
        cancelButtonText: "取消"
      }).catch(action => {
        return action === "close" ? "close" : false;
      });
      if (res === "confirm") {
        //
        if (this.tocUrl === this.book.tocUrl) {
          this.$message.error("未修改规则");
          return;
        }
        const shelfBook = this.$store.getters.shelfBooks.find(
          v => v.bookUrl === this.book.bookUrl
        );
        shelfBook.tocUrl = this.tocUrl;
        return Axios.post(this.api + "/saveBook", shelfBook).then(
          res => {
            if (res.data.isSuccess) {
              this.$message.success("操作成功");
              this.$store.commit("updateShelfBook", res.data.data);
              this.refreshLoading = true;
              this.$emit("refresh");
            }
          },
          error => {
            this.$message.error("操作失败" + errText(error));
          }
        );
      } else {
        return false;
      }
    },
    renderComp() {
      var tocRuleList = this.tocRuleList;
      this.tocUrl = this.book.tocUrl;
      var catalog = this;
      Vue.component("custComp2", {
        render() {
          window.custComp2 = this;
          return (
            <div style={{ textAlign: "center" }}>
              <span>请选择规则：</span>
              <el-select
                size="mini"
                vModel={this.selectedRule}
                filterable={true}
                placeholder="未分组"
                vOn:change={this.change}
              >
                {tocRuleList.map((rule, index) => {
                  return (
                    <el-option
                      key={"rule-" + index}
                      label={rule.name}
                      value={rule.rule}
                    ></el-option>
                  );
                })}
              </el-select>
              <el-input
                type="textarea"
                rows={3}
                style={{ marginTop: "10px" }}
                vModel={this.selectedRule}
                size="small"
                vOn:change={this.change}
              />
            </div>
          );
        },
        data() {
          return {
            selectedRule: catalog.tocUrl
          };
        },
        methods: {
          change() {
            catalog.tocUrl = this.selectedRule;
          }
        }
      });
      var custComp2 = Vue.component("custComp2");
      return this.$createElement(custComp2);
    },
    jumpToCurrent(index, attempt) {
      if (typeof index === "undefined") {
        index = this.asc
          ? this.$store.getters.readingBook.index
          : this.catalog.length - 1 - this.$store.getters.readingBook.index;
      }
      /*
       * 原来这里靠 `this.$refs.cata[index]` 找 DOM 再 jump 过去。
       *
       * 但目录早已改成 VirtList 虚拟滚动，一次只渲染十几项 ——
       * `$refs.cata[456]` **永远不存在**，于是走进
       *     setTimeout(() => this.jumpToCurrent(index), 10)
       * 每 10ms 重试一次、永不退出，界面一动不动。
       *
       * 实测：457 章的目录，点「底部」scrollTop 从 13380 到 13380（0 像素），
       * 鼠标点和键盘 Enter 都一样 —— 是功能本身坏了，不是键盘问题。
       *
       * 改成用 VirtList 自己的 scrollToIndex（别处已经在用），
       * 并且给老的分支加一个重试上限，免得再出现无出口的轮询。
       */
      const virt = this.$refs.cataVirt;
      if (virt && typeof virt.scrollToIndex === "function") {
        virt.scrollToIndex(index);
        return;
      }
      const tries = attempt || 0;
      if (!this.$refs.cata || !this.$refs.cata[index]) {
        if (tries >= 30) {
          return;
        }
        setTimeout(() => {
          this.jumpToCurrent(index, tries + 1);
        }, 10);
        return;
      }
      let wrapper = this.$refs.cataData;
      jump(this.$refs.cata[index], { container: wrapper, duration: 0 });
    },
    /*
     * 目录的键盘导航。
     * 容器一个 Tab 停靠点，方向键移动虚拟光标，Enter / Space 进入那一章。
     * 焦点始终留在容器上，读屏靠 aria-activedescendant 跟着走。
     */
    onCatalogKeydown(e) {
      const total = (this.cataList || []).length;
      if (!total) {
        return;
      }
      const cur = this.kbdIndex;
      let next = cur < 0 ? 0 : cur;
      if (e.key === "ArrowDown") {
        e.preventDefault();
        next = Math.min(total - 1, next + 1);
      } else if (e.key === "ArrowUp") {
        e.preventDefault();
        next = Math.max(0, next - 1);
      } else if (e.key === "Home") {
        e.preventDefault();
        next = 0;
      } else if (e.key === "End") {
        e.preventDefault();
        next = total - 1;
      } else if (e.key === "Enter" || e.key === " " || e.key === "Spacebar") {
        e.preventDefault();
        const note = this.cataList[this.kbdIndex];
        if (note) {
          this.gotoChapter(note);
        }
        return;
      } else {
        return;
      }
      this.kbdIndex = next;
      const virt = this.$refs.cataVirt;
      if (virt && typeof virt.scrollToIndex === "function") {
        virt.scrollToIndex(next);
      }
    },
    toTop() {
      /*
       * VirtList 自己就暴露了 scrollToTop / scrollToBottom，
       * 不用绕道 jumpToCurrent(0) 去找 DOM —— 那个路径在虚拟滚动下永远找不到节点。
       */
      const virt = this.$refs.cataVirt;
      if (virt && typeof virt.scrollToTop === "function") {
        virt.scrollToTop();
        return;
      }
      this.jumpToCurrent(0);
    },
    toBottom() {
      /*
       * 为什么不能只用 virt.scrollToBottom()：
       *
       * VirtList 的 listTotalSize() 是按 props.minSize 估的 ——
       * 实测 457 章给出 13710（= 457 × 30），而真实 scrollHeight 是 27330。
       * 它的 scrollToBottom / scrollToIndex 都被夹在 13710 - 300 = 13410 附近，
       * **永远到不了真实底部**（实测停在 13680，真实 max 27060）。
       *
       * DOM 的 scrollHeight 是准的，所以先让虚拟列表把最后几项布置出来，
       * 再把滚动位置直接推到 scrollHeight —— 不依赖它的估算。
       */
      const virt = this.$refs.cataVirt;
      const client = this.$refs.cataVirt && this.$refs.cataVirt.$el
        ? this.$refs.cataVirt.$el
        : null;
      if (virt && typeof virt.scrollToIndex === "function") {
        virt.scrollToIndex(this.catalog.length - 1);
      }
      const pushToEnd = () => {
        const el = client || document.querySelector(".virt-list__client");
        if (el) {
          el.scrollTop = el.scrollHeight;
        }
      };
      pushToEnd();
      setTimeout(pushToEnd, 60);
      setTimeout(pushToEnd, 200);
      if (!virt) {
        this.jumpToCurrent(this.catalog.length - 1);
      }
    },
    computeCachedCata() {
      const cacheMap = {};
      const cachePrefix =
        "localCache@" +
        this.$store.getters.readingBook.name +
        "_" +
        this.$store.getters.readingBook.author +
        "@" +
        this.$store.getters.readingBook.bookUrl +
        "@chapterContent-";
      window.$cacheStorage
        .iterate(function(value, key) {
          if (key.startsWith(cachePrefix)) {
            try {
              let index = parseInt(key.replace(cachePrefix, ""));
              cacheMap[index] = true;
            } catch (error) {
              //
              // console.error(error);
            }
          }
        })
        .then(() => {
          this.cachedCataMap = cacheMap;
        })
        .catch(function() {});
    }
  }
};
</script>

<style lang="stylus" scoped>
.popup-wrapper {
  /* Element 的 .el-popover 自带 color: #606266（浅色主题的次要文字色），
     而这些面板挂在 body 上、我们的全局规则改不动它 —— 夜间目录里
     2733 个章节项都是 #606266 on #121212 = 3.1:1，读起来很吃力。
     放在组件自己的 scoped 块里（.popup-wrapper 带 data-v）才稳定生效。 */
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
    color: var(--c-text-secondary);
    .progress-percent {
      display: inline-block;
      margin-right: 25px;
    }
    .span-btn {
      display: inline-block;
      color: var(--c-primary);
      margin-left: 15px;
      cursor: pointer;
    }
    .refresh-btn {
      display: inline-block;
      margin-left: 15px;
      color: var(--c-primary);
      cursor: pointer;
      &.loading {
        color: var(--c-text-secondary);
      }
    }
    .booksource-filter-input {
      width: 200px;
      display: inline-block;
      margin-left: 15px;
    }
  }

  .data-wrapper {
    height: 300px;
    /*
     * 滚动交给里面的 VirtList 自己。
     *
     * 原来这里是 overflow: auto，而 VirtList 的根节点是
     * `width:100%; height:100%; overflow:auto` —— 它的父级 .cata 没有确定
     * 高度，于是 height:100% 退化成 auto，VirtList 撑到 92970px（全量高度），
     * 自己滚不动、也永远算不出可视范围，**把 3099 章一次性全渲染出来**。
     *
     * 实测：打开目录一次渲染 3099 条，DOM 从 1999 涨到 11281，
     *       一个长任务 1714ms。
     *
     * 把滚动收回给 VirtList（外层 overflow:hidden + .cata 给满高度）之后，
     * 它才真的在虚拟化。
     */
    overflow: hidden;

    &.expand {
      height: 85vh;
    }


    /* listbox 的焦点环：键盘用户要能看见焦点在哪 */
.cata:focus-visible {
  outline: 2px solid var(--c-primary);
  outline-offset: -2px;
}

/* 方向键光标：和「当前章节」的 selected 不是一回事 */
.cata .log .kbd-cursor {
  background: rgba(127, 127, 127, 0.16);
}

.cata {
      height: 100%;
      /* 里面只有一个 VirtList，display:flex 没有意义，还挡着 height:100% 生效 */
      display: block;

      .cached {
        color: var(--c-text);
      }

      .selected .log-text {
        /*
         * 用 --c-primary（#ed4259）在目录的深底 rgb(25,26,27) 上只有 **4.11:1**，
         * 14px 正文要求 4.5。token 里本来就有一档「当文字用的红」
         * --c-primary-text（夜间 #f26579），这里改用那一档。
         */
        color: var(--c-primary-text) !important;
      }

      .log {
        width: 50%;
        height: 40px;
        cursor: pointer;
        float: left;
        font: 16px / 40px PingFangSC-Regular, HelveticaNeue-Light, 'Helvetica Neue Light', 'Microsoft YaHei', sans-serif;

        .log-text {
          margin-right: 26px;
          overflow: hidden;
          white-space: nowrap;
          text-overflow: ellipsis;
        }
      }
    }
  }

  .data-wrapper::-webkit-scrollbar {
    width: 0 !important;
  }

  .night {
    >>>.log {
      border-bottom: 1px solid var(--c-border);
    }
  }

  .day {
    >>>.log {
      border-bottom: 1px solid var(--c-border-soft);
    }

    >>>.cached {
      color: var(--c-text-tertiary) !important;
    }
  }
}
@media screen and (max-width: 500px) {
  /*
   * 手机上弹层被撑到满屏（375），而 .popup-wrapper 桌面下是
   * `margin: -16px` + `padding: 24px` 用来贴住弹层边缘的。
   * 满屏之后这个负 margin 就把内容推出去了：实测 .popup 宽 383，
   * 右边到 379，比 375 的屏幕多出 4px。
   *
   * 手机上把负 margin 归零、padding 收一档，宽度就自然落在屏幕里。
   */
  .popup-wrapper {
    margin: 0;
    padding: 12px;
  }

  .popup-wrapper .data-wrapper .cata .log {
    width: 100%;

    .log-text {
      margin-right: 0;
    }
  }
}
</style>
