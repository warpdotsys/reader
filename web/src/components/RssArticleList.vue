<template>
  <el-dialog
    :title="rssSource.sourceName"
    :visible.sync="show"
    :width="dialogSmallWidth"
    :fullscreen="$store.state.miniInterface"
    :class="
      isWebApp && !$store.getters.isNight ? 'status-bar-light-bg-dialog' : ''
    "
    :before-close="cancel"
  >
    <el-tabs
      v-if="sortUrls.length > 1"
      v-model="sortName"
      @tab-click="onTabClick"
    >
      <el-tab-pane
        v-for="(sort, index) in sortUrls"
        :label="sort.name"
        :name="sort.name"
        :key="'sort-' + index + sort.name"
      ></el-tab-pane>
    </el-tabs>
    <div class="rss-article-list-container" ref="rssArticleListRef">
      <!--
        文章行、以及底部的「加载更多」原来都只有 @click ——
        **键盘用户打不开文章、也翻不了下一页。**

        实测（RSS 文章列表挂载后，1440 视口）：
            .rss-article     460×106  role/tabindex/aria 全空
            .load-more-rss   460×40   role/tabindex 全空
      -->
      <div
        class="rss-article"
        v-for="(article, index) in rssArticleList"
        :key="'rss-article-' + index"
        role="button"
        tabindex="0"
        :aria-label="'打开文章《' + (article.title || '未命名') + '》'"
        @click="getRssArticleContent(article)"
        @keydown.enter.stop.prevent="getRssArticleContent(article)"
        @keydown.space.stop.prevent="getRssArticleContent(article)"
      >
        <div class="rss-article-info">
          <div class="rss-article-title">{{ article.title }}</div>
          <div class="rss-article-date">{{ article.pubDate }}</div>
        </div>
        <div class="rss-article-image" v-if="article.image">
          <div class="image-wrapper">
            <el-image
              class="rss-article-img"
              :src="getCover(article.image, true, true)"
              :preview-src-list="rssArticleImageList"
              fit="cover"
              lazy
              @click.stop="noop"
            >
            </el-image>
          </div>
        </div>
      </div>
      <div
        class="load-more-rss"
        role="button"
        tabindex="0"
        :aria-disabled="hasMoreRssArticles ? 'false' : 'true'"
        :aria-label="hasMoreRssArticles ? '加载更多文章' : '没有更多文章了'"
        @click="hasMoreRssArticles && getRssArticles(page + 1)"
        @keydown.enter.stop.prevent="
          hasMoreRssArticles && getRssArticles(page + 1)
        "
        @keydown.space.stop.prevent="
          hasMoreRssArticles && getRssArticles(page + 1)
        "
      >
        {{ hasMoreRssArticles ? "加载更多" : "没有更多啦" }}
      </div>
    </div>
  </el-dialog>
</template>

<script>
import { mapGetters } from "vuex";
import Axios from "../plugins/axios";
import eventBus from "../plugins/eventBus";
import { errText } from "../plugins/helper";

export default {
  model: {
    prop: "show",
    event: "setShow"
  },
  name: "RssArticleList",
  data() {
    return {
      rssArticleList: [],
      sourceUrl: "",
      sortUrls: [],
      sortName: "",
      sortUrl: "",
      hasMoreRssArticles: true,
      page: 1
    };
  },
  props: ["show", "rssSource"],
  computed: {
    ...mapGetters(["dialogSmallWidth", "dialogTop"]),
    rssArticleImageList() {
      return this.rssArticleList
        .filter(v => v.image)
        .map(v => this.getImage(v.image, true, true));
    }
  },
  watch: {
    show(isVisible) {
      if (isVisible) {
        //
        try {
          this.parseSourceUrl();
          this.getRssArticles();
        } catch (error) {
          // console.log(error);
          /*
           * 原来直接拼的原始 error 对象 —— 用户看到的是
           * "[object Object]" 或一长串 JS 栈。
           * 全项目有专门的 errText() 把各种形态的错误变成人话（31 条规则），
           * 这一处漏了。
           */
          this.$message.error("解析失败：" + errText(error));
        }
      } else {
        this.sortUrls = [];
        this.rssArticleList = [];
        this.page = 1;
        this.sortName = "";
        this.sortUrl = "";
        this.hasMoreRssArticles = true;
      }
    }
  },
  methods: {
    cancel() {
      this.$emit("setShow", false);
    },
    parseSourceUrl() {
      this.sourceUrl = this.rssSource.sourceUrl;
      if (!this.rssSource.singleUrl && this.rssSource.sortUrl) {
        // 由于是在客户端解析，所以不支持解析 <js> 和 @js: 开头的 sortUrl
        const sortUrls = [];
        this.rssSource.sortUrl
          .replace(/\r\n/g, "\n")
          .split("\n")
          .forEach(v => {
            if (v) {
              v = v.split("::");
              sortUrls.push({
                name: v[0],
                url: v[1]
              });
            }
          });
        this.sortUrls = sortUrls;
        this.sortName = sortUrls[0].name;
        this.sortUrl = sortUrls[0].url;
      }
    },
    onTabClick(sort) {
      this.sortUrl = this.sortUrls.find(v => v.name === sort.name).url;
      this.page = 1;
      this.hasMoreRssArticles = true;
      this.getRssArticles();
    },
    getRssArticles(page) {
      this.page = page || 1;
      Axios.post(this.api + "/getRssArticles", {
        sourceUrl: this.sourceUrl,
        sortName: this.sortName,
        sortUrl: this.sortUrl,
        page: this.page
      }).then(
        res => {
          if (res.data.isSuccess) {
            //
            const articles = res.data.data.first;
            // const nextPageUrl = res.data.data.second;
            if (!articles.length) {
              this.$message.error("没有数据");
              this.hasMoreRssArticles = false;
              return;
            }
            if (this.page > 1) {
              this.rssArticleList = []
                .concat(this.rssArticleList)
                .concat(articles);
            } else {
              this.rssArticleList = articles;
            }
          }
        },
        error => {
          this.$message.error(
            "加载RSS文章列表失败 " + errText(error)
          );
        }
      );
    },
    noop() {},
    showRssArticle() {},
    /*
     * 打开一篇 RSS 文章。
     *
     * 原来是无条件把接口返回的内容盖到 article.content 上：
     *     content: res.data.data
     * 而 `getRssContent`（按规则回源抓正文）在很多源上返回 **ok=true 但空字符串**
     * —— 实测阮一峰那篇 Atom：接口 0 字，可 feed 自己带的 content 有 14212 字。
     * 结果就是：feed 里明明有全文，点开弹窗**一片空白**。
     *
     * 现在的规则：
     *   - 先把 feed 自带的内容打开（不等待网络），保证点开就有东西
     *   - 再去抓一次原网页；**抓到了非空内容**才替换，抓到空就保留 feed 的
     *   - 抓失败不弹错（feed 内容已经在显示），只在控制台留一条
     */
    getRssArticleContent(article) {
      const hasFeedContent = !!(article.content && String(article.content).trim().length > 0);
      // 先打开：有 feed 内容就直接显示，别让用户对着空白等
      eventBus.$emit("showRssArticleDialog", { ...article });
      if (hasFeedContent) {
        // feed 已有全文，不必再抓
        return;
      }
      Axios.post(this.api + "/getRssContent", {
        sourceUrl: this.rssSource.sourceUrl,
        link: article.link,
        origin: article.origin
      }).then(
        res => {
          const fetched = res.data && res.data.isSuccess ? res.data.data : "";
          const text = typeof fetched === "string" ? fetched : (fetched && fetched.content) || "";
          if (String(text).trim().length > 0) {
            eventBus.$emit("showRssArticleDialog", { ...article, content: text });
          }
        },
        error => {
          console.warn("[RSS] 抓原网页正文失败，沿用 feed 内容：", errText(error));
        }
      );
    }
  }
};
</script>
<style lang="stylus" scoped>
.rss-article-list-container {
  max-height: calc(var(--vh, 1vh) * 70 - 54px - 60px);
  overflow-y: auto;

  .rss-article {
    display: flex;
    flex-direction: row;
    padding: 16px 10px;
    border-bottom: 1px solid var(--c-border-soft);
    cursor: pointer;

    .rss-article-info {
      display: flex;
      flex-direction: column;
      justify-content: space-between;
      flex: 1;
      padding-right: 5px;

      .rss-article-title {
        font-weight: 600;
        font-size: 14px;
      }

      .rss-article-date {
        font-size: 12px;
        margin-top: 10px;
      }
    }
    .rss-article-image {
      width: 120px;
      display: flex;
      align-items: center;

      .image-wrapper {
        width: 100%;
        height: 0;
        padding-bottom: 62.5%;
        overflow: hidden;

        .rss-article-img {
          width: 120px;
          height: 75px;
        }
      }
    }
  }

  .load-more-rss {
    text-align: center;
    padding: 10px;
    cursor: pointer;
  }
}
</style>
<style lang="stylus">
.night-theme {
  .rss-article-list-container {
    .rss-article {
      border-color: var(--c-border);
      color: var(--c-text-secondary);

      .rss-article-date {
        color: var(--c-text-secondary);
      }
    }
  }
}
@media screen and (max-width: 750px) {
  .rss-article-list-container {
    max-height: calc(var(--vh, 1vh) * 100 - 54px - 40px) !important;

    .rss-article {
      padding: 16px 4px;

      .rss-article-image {
        width: 100px;
        .rss-article-img {
          width: 100px;
          height: 62.5px;
        }
      }
    }
  }
}
</style>
