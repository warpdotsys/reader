<template>
  <el-dialog
    title="书籍封面"
    :visible.sync="show"
    :width="dialogSmallWidth"
    :fullscreen="$store.state.miniInterface"
    :class="
      isWebApp && !$store.getters.isNight ? 'status-bar-light-bg-dialog' : ''
    "
    :before-close="cancel"
  >
    <div class="custom-dialog-title" slot="title">
      <span class="el-dialog__title"
        >书籍封面
        <span
          class="float-right span-btn"
          @click="searchBookSourceByEventStream"
          ><i v-if="loadingMore" class="el-icon-loading"></i>
          {{ loadingMore ? "加载中..." : "加载更多" }}
        </span>
      </span>
    </div>
    <div v-if="show" class="book-cover-container">
      <div v-if="coverList.length" class="cover-list">
        <div
          v-for="(cover, index) in coverList"
          :key="'cover-' + index"
          class="book-cover-wrapper"
          @click="setCover(cover)"
        >
          <!--
            去掉 lazy：这个对话框是一个十来张的小网格，懒加载没有收益。
            而书架那边实测过同一个坑 —— el-image 的 loading 卡在 true 时，
            <img> 根本不创建，load/error 都不触发，只剩一个空盒子，
            slot="error" 的兜底也永远不出现。
          -->
          <el-image class="book-cover" alt="" :src="cover" fit="cover">
            <img
              slot="error"
              class="el-image__inner"
              style="object-fit: cover"
              :src="noCover"
              alt=""
            />
          </el-image>
        </div>
      </div>
      <div v-else class="empty-notice"> 暂无其它来源 </div>
    </div>
  </el-dialog>
</template>

<script>
import { mapGetters } from "vuex";
import Axios from "../plugins/axios";
import { errText } from "../plugins/helper";
const buildURL = require("axios/lib/helpers/buildURL");

export default {
  model: {
    prop: "show",
    event: "setShow"
  },
  name: "BookCover",
  data() {
    return {
      coverList: [],
      lastIndex: -1,
      loadingMore: false,
      /* 「搜书源」这条 SSE 的客户端预算，见 searchBookSourceByEventStream */
      sourceBudgetTimer: null,
      noCover: require("../assets/imgs/noCover.jpeg")
    };
  },
  props: ["show", "book"],
  computed: {
    ...mapGetters(["dialogSmallWidth", "dialogTop"]),
    showBookInfo: {
      get() {
        return this.$store.state.showBookInfo;
      },
      set(val) {
        this.$store.commit("setShowBookInfo", val);
      }
    },
    coverListMap() {
      return this.coverList.reduce((map, item) => {
        map[item] = item;
        return map;
      }, {});
    }
  },
  watch: {
    show(isVisible) {
      if (isVisible) {
        this.coverList = [];
        this.lastIndex = -1;
        this.loadingMore = false;
        this.getBookSource();
      }
    }
  },
  methods: {
    cancel() {
      this.$emit("setShow", false);
    },
    getBookCoverUrl(book) {
      return book.customCoverUrl || book.coverUrl;
    },
    getBookSource(refresh) {
      Axios.post(this.api + "/getAvailableBookSource", {
        url: this.book.bookUrl,
        refresh: refresh ? 1 : 0
      }).then(
        res => {
          this.loading = false;
          if (res.data.isSuccess) {
            this.coverList = (res.data.data || []).map(item => {
              return item.coverUrl;
            });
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
    searchBookSourceByEventStream() {
      const close = () => {
        /*
         * 判据「健壮性」：卡住必须在有限时间内自己解开。
         *
         * SSE 的 `error` 只在连接层出错时触发。服务端发一半就沉默、连接还开着，
         * `error` 和 `end` 都不会来 —— 转圈会一直转。这里补一个客户端预算。
         *
         * 注意：BookSource.vue 里有一个**同名方法**（也是搜书源），
         * 两处都要有；只改一处会被「找错对象」骗过去。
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
        /* ignore */
      }
      };
      if (this.loadingMore) {
        close();
        this.loadingMore = false;
        return;
      }
      const params = {
        accessToken: this.$store.state.token,
        concurrentCount: this.$store.state.searchConfig.concurrentCount,
        url: this.book.bookUrl,
        lastIndex: this.lastIndex
      };
      this.loadingMore = true;
      const url = buildURL(this.api + "/searchBookSourceSSE", params);
      close();
      this.searchEventSource = new EventSource(url, {
        withCredentials: true
      });
      /* 180 秒预算，和搜索、检测书源用同一个数字 */
      this.sourceBudgetTimer = setTimeout(() => {
        this.sourceBudgetTimer = null;
        if (!this.loadingMore) return;
        this.loadingMore = false;
        close();
        this.$retryableError(
          "搜索书源超时",
          "180 秒内没有搜完，已经停下了。可以点这里重来，或者换一本有更多书源的书。",
          () => this.searchBookSourceByEventStream()
        );
      }, 180000);
      this.searchEventSource.addEventListener("error", event => {
        this.loadingMore = false;
        close();
        try {
          if (event.data) {
            const data = JSON.parse(event.data);
            if (data && data.errorMsg) {
              /* 判据「失败」：说清是哪个操作失败了，光有一段后端消息不够 */
              this.$message.error("上传封面失败 —— " + data.errorMsg);
            }
          }
        } catch (error) {
        /* ignore */
      }
      });
      const startLength = this.coverList.length;
      this.searchEventSource.addEventListener("end", event => {
        this.loadingMore = false;
        close();
        try {
          if (event.data) {
            const data = JSON.parse(event.data);
            if (data && data.lastIndex) {
              this.lastIndex = data.lastIndex;
            }
          }
          if (this.coverList.length === startLength) {
            this.$message.error("没有更多啦");
          }
        } catch (error) {
        /* ignore */
      }
      });
      this.searchEventSource.addEventListener("message", event => {
        try {
          if (event.data) {
            const data = JSON.parse(event.data);
            if (data && data.lastIndex) {
              this.lastIndex = data.lastIndex;
            }
            if (data && data.data) {
              this.coverList = [].concat(
                this.coverList,
                data.data
                  .filter(item => !this.coverListMap[item.coverUrl])
                  .map(item => item.coverUrl)
              );
            }
          }
        } catch (error) {
        /* ignore */
      }
      });
    },
    async setCover(coverUrl) {
      const res = await this.$confirm(
        "确认要将封面设置为所选择的图片吗？",
        "提示",
        {
          confirmButtonText: "确定",
          cancelButtonText: "取消",
          type: "warning"
        }
      ).catch(() => {
        return false;
      });
      if (!res) {
        return false;
      }
      const book = { ...this.book, coverUrl: coverUrl };
      this.saveBook(book);
    },
    saveBook(book) {
      Axios.post(this.api + "/saveBook", book).then(
        res => {
          if (res.data.isSuccess) {
            this.$message.success("操作成功");
            if (this.showBookInfo.bookUrl === book.bookUrl) {
              this.showBookInfo = res.data.data;
            }
            this.$store.commit("updateShelfBook", res.data.data);
          }
        },
        error => {
          this.$message.error("操作失败" + errText(error));
        }
      );
    }
  }
};
</script>
<style lang="stylus" scoped>
.book-cover-container {
  max-height: calc(var(--vh, 1vh) * 70 - 114px);
  overflow-y: auto;

  .book-cover-wrapper {
    display: inline-block;
    width: 25%;
    box-sizing: border-box;
    padding: 4px;
    text-align: center;
    vertical-align: top;
    margin-bottom: 10px;
    cursor: pointer;
    position: relative;
  }

  .empty-notice {
    min-height: 40px;
    text-align: center;
  }
}

@media screen and (max-width: 750px) {
  .book-cover-container {
    max-height: calc(var(--vh, 1vh) * 100 - 94px) !important;
  }
}
</style>
