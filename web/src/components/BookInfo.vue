<template>
  <el-dialog
    :visible.sync="show"
    :width="dialogSmallWidth"
    :fullscreen="$store.state.miniInterface"
    :class="
      isWebApp && !$store.getters.isNight ? 'status-bar-light-bg-dialog' : ''
    "
    :before-close="cancel"
  >
    <template #title>
      <span class="book-info-title">书籍信息</span>
      <span class="book-info-title-btns">
        <el-button
          type="text"
          v-if="isInShelf && $route.name === 'index'"
          @click="editBook"
          >编辑</el-button
        >
        <el-button type="text" v-if="isInShelf" @click="showBookConfig"
          >设置</el-button
        >
        <el-button type="text" v-if="isInShelf" @click="deleteBook"
          >移出书架</el-button
        >
        <el-button type="text" v-if="isInShelf" @click="triggerBookCoverRefClick"
          >修改封面</el-button
        >
        <el-button type="text" v-if="!isInShelf" @click="saveBook(showBookInfo, true)"
          >加入书架</el-button
        >
      </span>
    </template>
    <div class="book-info-container" v-if="show">
      <div class="book-cover">
        <div class="book-cover-bg" :style="bookCoverBgStyle"></div>
        <div class="book-cover-bg-image">
          <img
            v-lazy="getCover(getBookCoverUrl(showBookInfo))"
            :key="showBookInfo.name"
            alt=""
            @click="handleCoverClick"
          />
          <input
            ref="bookCoverRef"
            type="file"
            accept="image/jpg, image/png, image/jpeg"
            @change="onCoverFileChange"
            style="display:none"
          />
        </div>
      </div>
      <div class="book-name">{{ showBookInfo.name }}</div>
      <div class="book-kind" v-html="renderBookKind(showBookInfo.kind)"></div>
      <div class="book-props">
        <div class="book-prop book-author">
          作者： {{ showBookInfo.author || "未知" }}
        </div>
        <div class="book-prop book-origin">
          来源： {{ displayOriginName(showBookInfo.origin) }}
          <el-button
            type="text"
            class="book-prop-btn"
            v-if="showBookInfo.origin === 'loc_book'"
            @click="refreshLocalBook(showBookInfo)"
            >更新</el-button
          >
        </div>
        <div class="book-prop book-latest">
          <span class="latest-title"
            >最新： {{ showBookInfo.latestChapterTitle }}
          </span>
          <span class="book-prop-btn" v-if="isInShelf">
            追更
            <el-switch
              v-model="showBookInfo.canUpdate"
              active-color="#13ce66"
              :active-value="true"
              :inactive-value="false"
              @change="toggleBookCanUpdate(showBookInfo)"
            >
            </el-switch>
          </span>
        </div>
        <div
          class="book-prop last-check-error"
          :title="showBookInfo.lastCheckError"
          v-if="showBookInfo.lastCheckError"
        >
          错误：{{ showBookInfo.lastCheckError }}
        </div>
        <div class="book-prop book-group" v-if="isInShelf">
          分组： {{ displayGroupName(showBookInfo.group) }}
          <el-button
            type="text"
            class="book-prop-btn"
            @click="showSetBookGroup()"
            >设置分组</el-button
          >
        </div>
        <div class="book-prop book-operate-zone" v-else>
          <el-tag
            type="success"
            :effect="$store.getters.isNight ? 'dark' : 'light'"
            class="book-operate-btn"
            @click.stop="saveBook(showBookInfo, true)"
          >
            加入书架
          </el-tag>
        </div>
      </div>
      <div class="book-intro" v-html="renderBookIntro(showBookInfo)"></div>
    </div>
  </el-dialog>
</template>

<script>
import Long from "long";
import { mapGetters } from "vuex";
import Axios from "../plugins/axios";
import eventBus from "../plugins/eventBus";
import { errText } from "../plugins/helper";

export default {
  model: {
    prop: "show",
    event: "setShow"
  },
  name: "BookInfo",
  data() {
    return {};
  },
  props: ["show"],
  computed: {
    ...mapGetters(["dialogSmallWidth", "dialogTop"]),
    bookCoverBgStyle() {
      return {
        backgroundImage: `url(${this.getCover(
          this.getBookCoverUrl(this.showBookInfo),
          true
        )})`
      };
    },
    bookSourceList() {
      return this.$store.state.bookSourceList;
    },
    showBookInfo: {
      get() {
        return this.$store.state.showBookInfo;
      },
      set(val) {
        this.$store.commit("setShowBookInfo", val);
      }
    },
    isInShelf() {
      return this.$store.getters.shelfBooks.find(
        v => v.bookUrl === this.showBookInfo.bookUrl
      );
    }
  },
  watch: {
    show(isVisible) {
      if (isVisible) {
        //
      }
    }
  },
  methods: {
    cancel() {
      this.$emit("setShow", false);
    },
    displayGroupName(value) {
      const groupName = [];
      let unGroupName = "";
      this.$store.state.bookGroupList.forEach(v => {
        if (
          v.groupId > 0 &&
          Long.fromNumber(v.groupId).and(Long.fromNumber(value)).greaterThan(0)
        ) {
          groupName.push(v.groupName);
        } else if (v.groupId === -4) {
          unGroupName = v.groupName;
        }
      });
      return groupName.join(",") || unGroupName || "未分组";
    },
    displayOriginName(value) {
      if (value === "loc_book") return "本地";
      return (
        (this.bookSourceList.find(v => v.bookSourceUrl === value) || {})
          .bookSourceName || "未知书源"
      );
    },
    /*
     * 把一段来自第三方的文本转成可以安全放进 v-html 的 HTML 片段。
     *
     * kind 和 intro 都是从**任意书源**抓来的字符串（全站 429 个源，
     * 任何一个被投毒或被中间人改过都算）。直接拼进模板字符串再 v-html，
     * 等于允许书源在应用源里执行任意 JS —— 而 token 就在
     * localStorage.api_token 里，一条 <img onerror> 就能把它发出去。
     *
     * 这两个字段本来就不含格式，纯转义即可。
     */
    escapeHtml(value) {
      return String(value == null ? "" : value)
        .replace(/&/g, "&amp;")
        .replace(/</g, "&lt;")
        .replace(/>/g, "&gt;")
        .replace(/"/g, "&quot;")
        .replace(/'/g, "&#39;");
    },
    renderBookKind(value) {
      if (!value) {
        return "";
      }
      const kindList = value.split(",");
      return kindList
        .filter(v => v)
        .map(v => {
          return `<span>${this.escapeHtml(v)}</span>`;
        })
        .join("");
    },
    renderBookIntro(book) {
      const intro = (book.intro || "暂无简介").split("\n");
      return intro
        .map(v => {
          return `<p>&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;${this.escapeHtml(
            v.replace(/^\s+/g, "")
          )}</p>`;
        })
        .join("");
    },
    getBookCoverUrl(book) {
      return book.customCoverUrl || book.coverUrl;
    },
    handleCoverClick() {
      this.$confirm("请选择操作?", "提示", {
        confirmButtonText: "上传封面",
        cancelButtonText: "选择其它书源",
        type: "warning"
      })
        .then(() => {
          this.triggerBookCoverRefClick();
        })
        .catch(() => {
          eventBus.$emit("showBookCoverDialog");
        });
    },
    deleteBook() {
      this.$root.$children[0].deleteBook(this.showBookInfo);
    },
    editBook() {
      eventBus.$emit("editBook", this.showBookInfo, false, () => {
        this.$emit("setShow", false);
      });
    },
    showBookConfig() {
      eventBus.$emit("showBookConfigDialog");
    },
    triggerBookCoverRefClick() {
      this.$refs.bookCoverRef.dispatchEvent(new MouseEvent("click"));
    },
    onCoverFileChange(event) {
      if (!event.target || !event.target.files || !event.target.files.length) {
        return;
      }
      const rawFile = event.target.files && event.target.files[0];
      // console.log("rawFile", rawFile);
      let param = new FormData();
      param.append("file", rawFile);
      param.append("type", "covers");
      Axios.post(this.api + "/uploadFile", param, {
        headers: { "Content-Type": "multipart/form-data" }
      }).then(
        res => {
          if (res.data.isSuccess) {
            if (!res.data.data.length) {
              /*
               * 后端返回 isSuccess:true，但 data 是空数组 —— 没有 error 对象可显示。
               * 「上传文件失败」说了等于没说：是格式不对？太大？还是被拒了？
               */
              this.$message.error(
                "封面没有上传成功：服务器返回成功但没有文件地址，" +
                  "可能是格式不支持或文件太大"
              );
              return;
            }
            this.showBookInfo.customCoverUrl = res.data.data[0];
            this.saveBook(this.showBookInfo).then(res => {
              this.showBookInfo = res;
            });
          }
        },
        error => {
          this.$message.error("上传文件失败 " + errText(error));
        }
      );
    },
    refreshLocalBook(book) {
      Axios.post(this.api + "/refreshLocalBook", {
        bookUrl: book.bookUrl
      }).then(
        res => {
          if (res.data.isSuccess) {
            this.$message.success("更新成功");
            this.showBookInfo = res.data.data;
            this.$store.commit("updateShelfBook", res.data.data);
          }
        },
        error => {
          this.$message.error("更新失败" + errText(error));
        }
      );
    },
    toggleBookCanUpdate(book) {
      return this.saveBook(book);
    },
    saveBook(book, isAdd) {
      return Axios.post(this.api + "/saveBook", book).then(
        res => {
          if (res.data.isSuccess) {
            this.$message.success(isAdd ? "加入书架成功" : "操作成功");
            this.showBookInfo = res.data.data;
            if (isAdd) {
              this.$root.$children[0].loadBookShelf(true);
            } else {
              this.$store.commit("updateShelfBook", res.data.data);
            }
          }
        },
        error => {
          this.$message.error(
            (isAdd ? "加入书架失败" : "操作失败") + errText(error)
          );
        }
      );
    },
    showSetBookGroup() {
      eventBus.$emit("showBookGroupDialog", true);
    }
  }
};
</script>
<style lang="stylus" scoped>
.book-info-title-btns {
  float: right;
  margin-top: -3px;
  display: inline-flex;
  align-items: center;
  gap: 6px;

  /* 原来是五个 13px 的纯文字按钮，没有底色和圆角，挤在标题右边
     像一句注释。改成和全站一致的胶囊。 */
  .el-button {
    margin: 0;
    height: 26px;
    padding: 0 10px;
    box-sizing: border-box;
    /* App.vue 里 `#app .el-button { border-radius: var(--radius-md) }` 是 ID
       特异性，会压过这里的 scoped 规则（实测圆角停在 6px），必须 !important */
    border-radius: var(--radius-pill) !important;
    border: 1px solid var(--c-border-soft);
    background-color: var(--c-surface);
    font-size: 12.5px;
    font-weight: 500;
    line-height: 1;
    color: var(--c-text-secondary);
    transition: background-color 0.14s ease, color 0.14s ease,
      border-color 0.14s ease;
  }

  .el-button:hover {
    background-color: var(--c-surface-hover);
    border-color: var(--c-border);
    color: var(--c-text);
  }
}

/* 更新失败时后端会把原始异常抛上来（例如
   javax.net.ssl.SSLHandshakeException: Remote host terminated the handshake），
   整行铺开很占地方也吓人。收成单行省略，完整内容走 title 提示。 */
.last-check-error {
  color: var(--c-danger);
  font-size: 12px;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  opacity: 0.9;
}
.book-info-container {
  .book-cover {
    width: 100%;
    position: relative;
    height: 150px;

    .book-cover-bg {
      position: absolute;
      height: 100%;
      width: 100%;
      filter: blur(50px);
    }

    .book-cover-bg-image {
      position: absolute;
      height: 100%;
      width: 100%;

      img {
        margin: 0 auto;
        display: block;
        height: 150px;
      }
    }
  }
  .book-name {
    display: block;
    font-size: 16px;
    font-weight: 500;
    text-align: center;
    padding: 10px 0;
  }

  .book-kind {
    display: block;
    color: red;
    text-align: center;
    padding: 5px 0;
  }

  .book-props {
    padding: 5px 0;

    .book-prop {
      padding: 3px 0;

      &.book-latest {
        display: flex;
        flex-direction: row;
        justify-content: space-between;

        .latest-title {
          overflow: hidden;
          text-overflow: ellipsis;
          white-space: nowrap;
        }

        .book-prop-btn {
          width: 80px;
          text-align: right;
        }
      }

      .book-prop-btn {
        float: right;
        height: 19px;
        padding: 0;
        cursor: pointer;
      }

      &.book-operate-zone {
        text-align: center;

        .book-operate-btn {
          cursor: pointer;
        }
      }
    }
  }

  .book-intro {
    line-height: 1.6;
    max-height: calc(var(--vh, 1vh) * 70 - 54px - 60px - 150px - 75px - 120px);
    overflow-y: auto;
  }
}
</style>
<style lang="stylus">
.night-theme {
  .book-info-container {
    .book-name {
      /* 和书架列表里的 .name 同一个毛病：书名用了禁用色 #555，
         在 #121212 上对比度 2.08:1，最重要的信息最看不清。 */
      color: var(--c-text) !important;
    }
  }
}
@media screen and (max-width: 750px) {
  .book-info-container {
    .book-intro {
      max-height: calc(var(--vh, 1vh) * 100 - 54px - 60px - 150px - 75px - 120px) !important;
    }
  }
}
</style>
