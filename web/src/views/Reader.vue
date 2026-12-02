<template>
  <div
    class="chapter-wrapper"
    :style="bodyTheme"
    :class="{
      night: isNight,
      day: !isNight,
      'mini-interface': $store.state.miniInterface,
      'rd-chrome-light': readerChromeLight,
      'rd-chrome-dark': !readerChromeLight,
      'chrome-hidden': !showToolBar
    }"
    ref="chapterWrapperRef"
  >
    <!-- ============================================================
         顶栏：返回 / 书名·章节 / 切书 / 书源 / 书签 / 更多
         结构照 v3：悬浮、渐隐底、不占正文空间
         ============================================================ -->
    <div class="rbar">
      <button class="rbar-btn rbar-back" type="button" @click="toShelf"
        title="返回书架" aria-label="返回书架">
        <i class="el-icon-back" aria-hidden="true"></i>
      </button>

      <div class="rbar-title">
        <span class="rbar-book">{{ $store.getters.readingBook.name }}</span>
        <span class="rbar-chap" v-if="title">{{ title }}</span>
      </div>

      <span class="rbar-time" v-if="$store.state.miniInterface && !isSlideRead">{{ timeStr }}</span>

      <el-popover
        placement="bottom-start"
        :width="popperWidth"
        trigger="click"
        :visible-arrow="false"
        v-model="popBookShelfVisible"
        popper-class="popper-component"
      >
        <BookShelf
          ref="popBookShelf"
          class="popup"
          :visible="popBookShelfVisible"
          @changeBook="changeBook"
          @toShelf="toShelf"
        />
        <button class="rbar-btn" type="button" slot="reference"
          title="切换书籍" aria-label="切换书籍">
          <i class="el-icon-notebook-2" aria-hidden="true"></i>
        </button>
      </el-popover>

      <el-popover
        placement="bottom-start"
        :width="popperWidth"
        trigger="click"
        :visible-arrow="false"
        v-model="popBookSourceVisible"
        popper-class="popper-component"
      >
        <BookSource
          ref="popBookSource"
          class="popup"
          :visible="popBookSourceVisible"
          @changeBookSource="changeBookSource()"
          @close="popBookSourceVisible = false"
        />
        <button class="rbar-btn" type="button" slot="reference"
          title="书源" aria-label="书源">
          <i class="el-icon-collection" aria-hidden="true"></i>
        </button>
      </el-popover>

      <!-- 分隔：左边是「换本书 / 换个源」（改变在读什么），右边是「标记 / 更多」（对当前这本的操作） -->
      <span class="rbar-sep" aria-hidden="true"></span>

      <button class="rbar-btn" type="button" @click="showBookmarkDialog"
        :class="{ 'has-marks': currentBookBookmarkCount > 0 }"
        :title="currentBookBookmarkCount > 0 ? ('书签 · 这本有 ' + currentBookBookmarkCount + ' 个') : '书签'"
        :aria-label="currentBookBookmarkCount > 0 ? ('书签，这本有 ' + currentBookBookmarkCount + ' 个') : '书签'">
        <i class="el-icon-collection-tag" aria-hidden="true"></i>
        <span class="rbar-dot" v-if="currentBookBookmarkCount > 0" aria-hidden="true"></span>
      </button>

      <!--
        右上角原来是 [切换书籍][书源] [书签][更多] 四个同尺寸图标，只有一条分隔线，
        读起来是 2│2 —— 但「更多」跟「书签」不是一类：
          切换书籍 / 书源  → 换掉正在读的东西
          书签             → 这本书的标记（有书签时会亮）
          更多             → 其它一切（9 项，自己已经分了 4 组）
        补一条分隔线变成 2│1│1。
        第一次插错了地方 —— 插进了 el-popover 的插槽里，渲染出来 sepCount 还是 1。
      -->
      <span class="rbar-sep" aria-hidden="true"></span>
      <el-popover
        placement="bottom-end"
        :width="200"
        trigger="click"
        :visible-arrow="false"
        popper-class="popper-component rmenu-popover"
      >
        <div class="rmenu" role="menu" aria-label="更多操作">
          <!--
            原来是 9 个按钮平铺、一条分隔都没有。四类完全不同的操作
            （这本书 / 阅读模式 / 位置 / 工具栏）混成一列，找东西全靠读一遍。
            按类别加分隔线，并给「自动阅读」加上当前状态。
          -->
          <button class="rmenu-item" type="button" role="menuitem" @click="showReadingBookInfo">书籍信息</button>
          <button class="rmenu-item" type="button" role="menuitem" @click="toggleEditContent">编辑正文</button>
          <button class="rmenu-item" type="button" role="menuitem" @click="readOriginal">查看原文</button>
          <button class="rmenu-item" type="button" role="menuitem" @click="refreshContent">刷新正文</button>

          <div class="rmenu-sep" role="separator"></div>

          <button class="rmenu-item" type="button" role="menuitem" :aria-pressed="autoReading ? 'true' : 'false'" @click="toggleAutoReading()">
            <span>自动阅读</span>
            <span class="rmenu-state" :class="{ on: autoReading }">{{ autoReading ? "开" : "关" }}</span>
          </button>
          <button class="rmenu-item" type="button" role="menuitem" @click="showCacheContent">缓存章节</button>

          <div class="rmenu-sep" role="separator"></div>

          <button class="rmenu-item" type="button" role="menuitem" @click="toTop(0)">跳到顶部</button>
          <button class="rmenu-item" type="button" role="menuitem" @click="toBottom(0)">跳到底部</button>

          <div class="rmenu-sep" role="separator"></div>

          <button class="rmenu-item" type="button" role="menuitem" @click="showToolBar = !showToolBar">隐藏工具栏</button>
        </div>
        <button class="rbar-btn" type="button" slot="reference"
          title="更多" aria-label="更多">
          <i class="el-icon-more" aria-hidden="true"></i>
        </button>
      </el-popover>
    </div>

    <!-- ============================================================
         底栏：悬浮胶囊 —— 目录 / 设置 / 主题 / 搜索 / 朗读 ｜ 上一章·进度·下一章
         ============================================================ -->
    <!--
      底栏的渐变遮罩。
      截图实测：.rfoot 是个 384px 宽的居中胶囊（position: fixed, bottom: 18px），
      而正文段落是 763px 宽 —— **正文在它左右两侧的同高度上仍然露着**，
      于是屏幕底部的一行字会变成「见势不妙，」[胶囊]「内：「时间」」，
      一句话被切成两半。

      胶囊自己虽然有 backdrop-filter: blur(18px)，但那只作用于它自己的 384px。
      加一条全宽渐变，让正文在接近底栏时淡出到背景色，视线就不会被切断。
    -->
    <div class="rfoot-scrim" aria-hidden="true"></div>
    <div class="rfoot">
      <el-popover
        placement="top-start"
        :width="popperWidth"
        trigger="click"
        :visible-arrow="false"
        v-model="popCataVisible"
        popper-class="popper-component"
      >
        <PopCata
          @gotoChapter="gotoChapter"
          ref="popCata"
          class="popup"
          @refresh="refreshCatalog"
          :visible="popCataVisible"
          @close="popCataVisible = false"
        />
        <button class="rfoot-btn" type="button" slot="reference" title="目录" aria-label="目录">
          <i class="el-icon-tickets" aria-hidden="true"></i><span>目录</span>
        </button>
      </el-popover>

      <el-popover
        placement="top-start"
        :width="popperWidth"
        trigger="click"
        :visible-arrow="false"
        v-model="readSettingsVisible"
        popper-class="popper-component"
      >
        <ReadSettings
          class="popup"
          :visible="readSettingsVisible"
          @close="readSettingsVisible = false"
          @showClickZone="showClickZone = true"
          @readMethodChange="beforeReadMethodChange"
        />
        <button class="rfoot-btn" type="button" slot="reference" title="阅读设置" aria-label="阅读设置">
          <i class="el-icon-setting" aria-hidden="true"></i><span>设置</span>
        </button>
      </el-popover>

      <button class="rfoot-btn" type="button" @click="toogleNight"
        :title="isNight ? '切换到白天' : '切换到夜间'" :aria-label="isNight ? '切换到白天' : '切换到夜间'">
        <i class="el-icon-moon" v-if="!isNight" aria-hidden="true"></i>
        <i class="el-icon-sunny" v-else aria-hidden="true"></i>
        <span>主题</span>
      </button>

      <button class="rfoot-btn" type="button" @click="showSearchBookContentDialog"
        title="搜索正文" aria-label="搜索正文">
        <i class="el-icon-search" aria-hidden="true"></i><span>搜索</span>
      </button>

      <button class="rfoot-btn" type="button" @click="showReadBar = !showReadBar"
        title="朗读" aria-label="朗读">
        <i class="el-icon-headset" aria-hidden="true"></i><span>朗读</span>
      </button>

      <span class="rfoot-sep" aria-hidden="true"></span>

      <button class="rfoot-btn rfoot-chap" type="button" @click="toLastChapter()"
        title="上一章" aria-label="上一章">
        <i class="el-icon-arrow-left" aria-hidden="true"></i>
      </button>

      <!--
        进度数字：点了会弹缓存内容。
        **我上一轮在下面那段注释里写它是「纯读数，不需要」——那是错的。**
        同一个面板里 cursor:pointer 但不可聚焦的只剩它一个，
        而它有 @click 处理函数，是真操作。
      -->
      <span
        class="rfoot-progress"
        role="button"
        tabindex="0"
        :aria-label="'阅读进度 ' + readingProgress + '，查看已缓存内容'"
        @click="showCacheContent"
        @keydown.enter.stop.prevent="showCacheContent"
        @keydown.space.stop.prevent="showCacheContent"
        :title="formatProgressTip()"
        >{{ readingProgress }}</span
      >

      <button class="rfoot-btn rfoot-chap" type="button" @click="toNextChapter()"
        title="下一章" aria-label="下一章">
        <i class="el-icon-arrow-right" aria-hidden="true"></i>
      </button>

      <div class="progress" v-if="$store.state.miniInterface && !isAudio && !isVideo">
        <div class="progress-bar">
          <el-slider
            v-model="currentPage"
            :min="1"
            :max="totalPages"
            :show-tooltip="false"
            @change="showPage"
            @input="progressValue = $event"
          ></el-slider>
        </div>
        <span class="progress-tip">{{ formatProgressTip() }}</span>
      </div>
    </div>

    <!-- 左右翻页的视觉提示：不接事件，点击仍由 .content 的 eventHandler 按位置处理 -->
    <div class="hz hz-left" aria-hidden="true" v-if="!isAudio && !isVideo">
      <i class="el-icon-arrow-left"></i>
    </div>
    <div class="hz hz-right" aria-hidden="true" v-if="!isAudio && !isVideo">
      <i class="el-icon-arrow-right"></i>
    </div>

    <!-- 缓存章节的浮层（原来在浮动区里，保留原样） -->
    <div class="cache-content-zone" v-if="showCacheContentZone">
      <div>缓存章节</div>
      <!--
        这四个原来都是裸 div + @click：键盘用户按 Tab 根本到不了，
        取消按钮还是个光秃秃的 <i class="el-icon-close"> —— 读屏念不出名字。
        补 role / tabindex / 键盘事件 / aria-label。
      -->
      <div class="cache-content-btn" role="button" tabindex="0"
        v-show="!isCachingContent" @click="cacheChapterContent(50)"
        @keydown.enter.prevent="cacheChapterContent(50)"
        @keydown.space.prevent="cacheChapterContent(50)">后面50章</div>
      <div class="cache-content-btn" role="button" tabindex="0"
        v-show="!isCachingContent" @click="cacheChapterContent(100)"
        @keydown.enter.prevent="cacheChapterContent(100)"
        @keydown.space.prevent="cacheChapterContent(100)">后面100章</div>
      <div class="cache-content-btn" role="button" tabindex="0"
        v-show="!isCachingContent" @click="cacheChapterContent(true)"
        @keydown.enter.prevent="cacheChapterContent(true)"
        @keydown.space.prevent="cacheChapterContent(true)">后面全部</div>
      <div class="caching-tip" v-show="isCachingContent" aria-live="polite">{{ cachingContentTip }}</div>
      <div class="caching-cancel-btn" role="button" tabindex="0"
        v-show="isCachingContent" @click="cancelCaching"
        @keydown.enter.prevent="cancelCaching"
        @keydown.space.prevent="cancelCaching"
        title="停止缓存" aria-label="停止缓存">
        <i class="el-icon-close" aria-hidden="true"></i>
      </div>
    </div>
    <div class="read-bar read-bar-panel" :style="readBarTheme">
      <div class="reader-bar-inner">
        <div class="operate-bar">
          <div class="close-btn" role="button" tabindex="0" aria-label="退出阅读"
            @click="exitRead"
            @keydown.enter.prevent="exitRead" @keydown.space.prevent="exitRead">
            <i class="el-icon-close" aria-hidden="true"></i>
          </div>
          <div class="center">
            <span class="ctrl-btn" role="button" tabindex="0" @click="speechPrev"
              @keydown.enter.prevent="speechPrev" @keydown.space.prevent="speechPrev">上一段</span>
            <span class="play-pause-btn" role="button" tabindex="0"
              :aria-label="speechSpeaking ? '暂停朗读' : '开始朗读'"
              @click="toggleSpeech"
              @keydown.enter.prevent="toggleSpeech" @keydown.space.prevent="toggleSpeech">
              <i
                class="el-icon-video-pause"
                :style="popupAbsoluteBtnStyle"
                v-if="speechSpeaking"
              ></i>
              <i
                class="el-icon-video-play"
                :style="popupAbsoluteBtnStyle"
                v-else
              ></i>
            </span>
            <span class="ctrl-btn" role="button" tabindex="0" @click="speechNext"
              @keydown.enter.prevent="speechNext" @keydown.space.prevent="speechNext">下一段</span>
          </div>
          <div
            class="collapse-btn"
            role="button"
            tabindex="0"
            :aria-expanded="showSpeechConfig ? 'true' : 'false'"
            aria-label="朗读设置"
            @click="showSpeechConfig = !showSpeechConfig"
            @keydown.enter.prevent="showSpeechConfig = !showSpeechConfig"
            @keydown.space.prevent="showSpeechConfig = !showSpeechConfig"
          >
            <i class="el-icon-bottom" v-if="showSpeechConfig"></i>
            <i class="el-icon-top" v-else></i>
          </div>
        </div>
        <div class="setting-item" v-if="showSpeechConfig">
          <div class="setting-title">
            朗读方式
            <span class="float-right" @click="showHttpTTSDialog"
              >HttpTTS 管理</span
            >
          </div>
          <div class="setting-value">
            <div class="voice-list">
              <el-select
                class="voice-select"
                v-model="ttsType"
                size="mini"
                filterable
                placeholder="请选择朗读方式"
              >
                <el-option
                  v-for="(item, index) in ttsTypeList"
                  :key="'tts-type-' + index"
                  :label="item.name"
                  :value="item.value"
                ></el-option>
              </el-select>
            </div>
          </div>
          <div class="setting-oneline" v-if="ttsType !== 'local'">
            <span class="setting-title">连读优化：</span>
            <el-switch
              v-model="cacheTTSAudio"
              active-color="#13ce66"
              inactive-color="#ff4949"
              :active-value="true"
              :inactive-value="false"
            ></el-switch>
          </div>
          <div class="setting-title">语音库</div>
          <div class="setting-value">
            <div class="voice-list">
              <el-select
                class="voice-select"
                v-model="voiceName"
                size="mini"
                filterable
                placeholder="请选择语音库"
              >
                <el-option
                  v-for="(voice, index) in voiceList"
                  :key="'search-type-' + index"
                  :label="voice.LocalName || voice.name"
                  :value="voice.name"
                ></el-option>
              </el-select>
            </div>
          </div>
        </div>
        <div class="setting-item" v-if="showSpeechConfig">
          <div class="setting-title">语音设置</div>
          <div class="setting-value">
            <div class="progress">
              <span class="progress-tip">语速</span>
              <div class="progress-bar">
                <el-slider
                  v-model="speechRate"
                  :min="0.5"
                  :max="2"
                  :step="0.1"
                  :show-tooltip="false"
                  @change="changeSpeechRate"
                ></el-slider>
              </div>
              <span class="setting-btn" tabindex="0" role="button" @click="changeSpeechRate(1)"
                @keydown.enter.prevent="changeSpeechRate(1)"
                @keydown.space.prevent="changeSpeechRate(1)">重置</span>
            </div>
            <div class="progress" v-show="ttsType !== 'httpTTS'">
              <span class="progress-tip">语调</span>
              <div class="progress-bar">
                <el-slider
                  v-model="speechPitch"
                  :min="0"
                  :max="2"
                  :step="0.1"
                  :show-tooltip="false"
                  @change="changeSpeechPitch"
                ></el-slider>
              </div>
              <span class="setting-btn" tabindex="0" role="button" @click="changeSpeechPitch(1)"
                @keydown.enter.prevent="changeSpeechPitch(1)"
                @keydown.space.prevent="changeSpeechPitch(1)"
                >重置</span
              >
            </div>
            <div class="progress">
              <span class="progress-tip">定时</span>
              <div class="progress-bar">
                <el-slider
                  v-model="speechMinutes"
                  :min="0"
                  :max="180"
                  :step="1"
                  :show-tooltip="false"
                  @change="changeSpeechMinutes"
                ></el-slider>
              </div>
              <span class="setting-btn">{{ speechMinutes }}分钟</span>
            </div>
          </div>
        </div>
      </div>
    </div>
    <div
      class="chapter"
      ref="content"
      :class="chapterClass"
      :style="chapterTheme"
    >
      <div
        class="click-zone"
        v-if="showClickZone"
        :style="!isSlideRead ? { position: 'fixed' } : {}"
      >
        <div :style="showPrevPageStyle"><span>点击前一页</span></div>
        <div :style="showMenuZoneStyle"><span>点击显示菜单</span></div>
        <div :style="showNextPageStyle"><span>点击后一页</span></div>
        <div class="close-btn" role="button" tabindex="0" @click="showClickZone = false"
          @keydown.enter.prevent="showClickZone = false" @keydown.space.prevent="showClickZone = false">关闭</div>
        <div :style="showPrevPageExtraStyle"></div>
        <div :style="showNextPageExtraStyle"></div>
      </div>
      <div class="top-bar" ref="top">
        {{ $store.state.miniInterface ? title : "" }}
        <span
          class="right-timestr"
          v-if="$store.state.miniInterface && !isSlideRead"
          >{{ timeStr }}</span
        >
      </div>
      <div
        class="content"
        @touchstart="handleTouchStart"
        @touchmove="handleTouchMove"
        @touchend="handleTouchEnd"
        @click="handlerClick"
      >
        <div class="content-inner" v-if="show" :style="contentInnerStyle">
          <Content
            class="book-content"
            :title="title"
            :content="content"
            :showContent="show"
            :error="error"
            :style="contentStyle"
            :showChapterList="showChapterList"
            :isScrollRead="isScrollRead"
            :isSlideRead="isSlideRead"
            :isEditContent="isEditContent"
            ref="bookContentRef"
            @prevChapter="toLastChapter"
            @nextChapter="toNextChapter"
            @updateProgress="saveReadingPosition"
            @iframeLoad="$emit('iframeLoad')"
            @contentChange="onContentChange"
            @epubClick="eventHandler"
            @epubLocationChange="epubLocationChangeHandler"
            @epubClickHash="epubClickHash"
            @epubKeydown="keydownHandler($event, true)"
            @epubTouch="epubTouch"
          />
        </div>
      </div>
      <div class="bottom-bar" ref="bottom">
        <audio
          ref="ttsAudio"
          preload="preload"
          src
          autoplay
          @ended="onTTSAudioEnded"
          @error="onTTSAudioError"
          @play="onTTSAudioPlay"
          @pause="onTTSAudioPause"
        ></audio>
        <span v-if="isSlideRead">{{
          `第${currentPage}/${totalPages}页 ${readingProgress}`
        }}</span>
        <span v-if="isSlideRead">{{ timeStr }}</span>
        <!--
          「加载下一章」是真操作（点了就翻到下一章），但原来只是个
          `<span @click>` —— cursor: pointer、鼠标能点、**键盘完全到不了**。

          实测：`body` 作用域下「cursor:pointer 但不可聚焦」的两个之一
          （另一个是 .rfoot-progress —— 当时我以为它是纯读数，
            查了模板才发现它有 @click="showCacheContent"，也是真操作，一并修了）。
        -->
        <span
          class="bottom-btn"
          v-if="show && !isSlideRead && !error && !isScrollRead"
          role="button"
          tabindex="0"
          aria-label="加载下一章"
          @click="toNextChapter()"
          @keydown.enter.stop.prevent="toNextChapter()"
          @keydown.space.stop.prevent="toNextChapter()"
          >加载下一章</span
        >
      </div>
    </div>
  </div>
</template>

<script>
import PopCata from "../components/PopCatalog.vue";
import ReadSettings from "../components/ReadSettings.vue";
import BookSource from "../components/BookSource.vue";
import BookShelf from "../components/BookShelf.vue";
import Content from "../components/Content.vue";
import Axios from "../plugins/axios";
import jump from "../plugins/jump";
import Animate from "../plugins/animate";
import { setCache, getCache } from "../plugins/cache";
import { simplized, traditionalized } from "../plugins/chinese";
import { ttsVoiceList } from "../plugins/ttsVoices";
import { isOnlyWhitespace, stripWhitespace } from "../plugins/ttsWhitespace";
import { cacheFirstRequest,
  LimitResquest,
  editDistance, errText } from "../plugins/helper";
import { defaultReplaceRule, defaultBookmark } from "../plugins/config.js";
import eventBus from "../plugins/eventBus";
// eslint-disable-next-line no-useless-escape
const symboRegex = /[\u2000-\u206F\u2E00-\u2E7F\\'!"#$%&\(\)*+,-\./:;<=>?@\[\]^_`{\|}~，。？《》；：、«]/g;

export default {
  components: {
    PopCata,
    BookSource,
    BookShelf,
    Content,
    ReadSettings
  },
  mounted() {
    window.readerPage = this;
    this.speechAvalable =
      window.speechSynthesis && window.speechSynthesis.getVoices;
    if (this.speechAvalable) {
      /*
       * 不能在挂载时同步取语音列表。
       *
       * `speechSynthesis.getVoices()` 是同步的，Chrome 首次调用要初始化
       * 语音引擎，实测阻塞主线程 **1.1 秒**。而这个阅读器是 keep-alive 的，
       * 首次挂载就发生在打开一本书的那一刻 —— 于是每次进阅读页都卡一秒，
       * 正文 1417ms 才出来。
       *
       * 实测对照（把 speechSynthesis 藏掉再开书）：
       *     有 getVoices   正文 1417ms，长任务 1163 + 1068 = 2231ms
       *     无 getVoices   正文  33ms，长任务  223 +  217 =  440ms
       *
       * 改成空闲时再取；真的要用（点播放/开朗读面板）时 fetchVoiceList
       * 还会被兜底调用一次，不会出现「列表是空的」。
       */
      const loadVoices = () => {
        if (this._isDestroyed) return;
        this.fetchVoiceList();
      };
      if (window.requestIdleCallback) {
        window.requestIdleCallback(loadVoices, { timeout: 4000 });
      } else {
        setTimeout(loadVoices, 1200);
      }
      if (window.speechSynthesis.onvoiceschanged !== undefined) {
        window.speechSynthesis.onvoiceschanged = this.fetchVoiceList;
      }
    }
    window.addEventListener("unload", this.saveReadingPosition);
    eventBus.$on("showSearchContent", data => {
      if (this._inactive) {
        return;
      }
      if (this.chapterIndex === data.chapterIndex) {
        this.showMatchKeyword(data);
        return;
      }
      if (this.isScrollRead) {
        this.scrollStartChapterIndex = data.chapterIndex;
        this.computeShowChapterList().then(() => {
          this.showMatchKeyword(data);
        });
        return;
      }
      this.onNextContentRendered(() => {
        this.$nextTick(() => {
          this.showMatchKeyword(data);
        });
      });
      this.getContent(data.chapterIndex);
    });
    eventBus.$on("showBookmark", bookmark => {
      if (this._inactive) {
        return;
      }
      if (this.chapterIndex === bookmark.chapterIndex) {
        this.showBookmark(bookmark);
        return;
      }
      if (this.isScrollRead) {
        this.scrollStartChapterIndex = bookmark.chapterIndex;
        this.computeShowChapterList().then(() => {
          this.showBookmark(bookmark);
        });
        return;
      }
      this.onNextContentRendered(() => {
        this.$nextTick(() => {
          this.showBookmark(bookmark);
        });
      });
      this.getContent(bookmark.chapterIndex);
    });
    // 书签弹窗的"添加"按钮
    eventBus.$on("addBookmark", () => {
      if (!this._inactive) {
        this.addBookmark();
      }
    });
  },
  activated() {
    this.init();
    window.addEventListener("keydown", this.keydownHandler);
    /* readingBook 可能是空的（全新用户、或者刚清过本地配置），
       这时候 name 是 undefined，拼出来标题就是字符串 "undefined" ——
       浏览器标签页上真的会显示「undefined」。兜一个默认名。 */
    const bookName = this.$store.getters.readingBook.name || "阅读";
    document.title = this.title ? bookName + " - " + this.title : bookName;
    this.formatTime();
    this.timer = setInterval(() => {
      this.formatTime();
    }, 5000);
    this.unwatchFn = this.$store.watch(
      state => state.config,
      () => {
        this.$nextTick(() => {
          this.computePages(() => {
            if (this.currentPage > this.totalPages) {
              this.showPage(this.totalPages, 0);
            }
          });
        });
      },
      {
        deep: true
      }
    );
    window.addEventListener("scroll", this.scrollHandler);
    try {
      this.releaseWakeLockFn = this.wakeLock();
    } catch (e) {
      //
    }
    this.$Lazyload.$on("loaded", this.lazyloadHandler);
    this.setMobileScrollBarHidden(this.shouldHideMobileScrollBar);
  },
  deactivated() {
    this.saveBookProgress();
    this.startSavePosition = false;
    this.lastReadingBook = this.$store.getters.readingBook;
    this.releaseReadingResources();
    this.setMobileScrollBarHidden(false);
  },
  beforeDestroy() {
    /* 销毁时也要收 —— 不能只靠 deactivated */
    this.releaseReadingResources();
    this.setMobileScrollBarHidden(false);
  },
  watch: {
    chapterName(to) {
      this.title = to;
    },
    content() {
      this.contentStyle = {};
      this.transformX = 0;
      this.currentPage = 1;
      this.$nextTick(() => {
        this.computePages();
        this.saveReadingPosition();
      });
      if (this.isEpub) {
        this.$once("iframeLoad", () => {
          this.computePages();
        });
      }
    },
    readSettingsVisible() {
      //
    },
    title(title) {
      const bookName = this.$store.getters.readingBook.name || "阅读";
      document.title = title ? bookName + " - " + title : bookName;
    },
    isSlideRead(val) {
      if (!val) {
        this.contentStyle = {};
        this.transformX = 0;
        if (this.isEpub) {
          this.$refs.bookContentRef.transformX(0);
        }
      }
      this.$nextTick(() => {
        this.computePages(() => {
          if (this.currentParagraph) {
            this.showParagraph(this.currentParagraph, true);
          } else {
            this.showPage(this.currentPage, 0);
          }
        });
      });
    },
    isScrollRead(val) {
      if (val) {
        this.scrollStartChapterIndex = this.chapterIndex;
        this.computeShowChapterList();
      }
    },
    windowSize() {
      // 在移动端滚动模式下，地址栏显示/隐藏会导致 innerHeight 变化
      // 但我们使用固定的 --vh 变量，所以不需要重新计算页面
      if (this.isScrollRead && this.$store.state.miniInterface) {
        return;
      }
      this.$nextTick(() => {
        this.computePages(() => {
          this.showPage(this.currentPage, 0);
        });
      });
    },
    loginAuth(val) {
      if (val) {
        this.init(true);
      }
    },
    showReadBar(val) {
      if (val) {
        this.showToolBar = false;
      }
    },
    readingBook(val, oldVal) {
      if (val && val.bookUrl !== (oldVal || {}).bookUrl) {
        this.startSavePosition = false;
        this.autoShowPosition();
      }
    },
    currentPage(val, oldVal) {
      // 还剩两页的时候，预读下一章节
      const readingBook = this.$store.getters.readingBook || {};
      if (val !== oldVal && val >= this.totalPages - 2 && readingBook.catalog) {
        if (readingBook.index < readingBook.catalog.length - 1) {
          if (!this.isScrollRead) {
            if (!this.preCaching) {
              this.preCaching = true;
              this.getBookContent(
                this.$store.getters.readingBook.index + 1,
                {
                  timeout: 1000 * this.$store.getters.config.chapterRequestTimeout,
                  silent: true
                },
                false,
                true
              ).then(() => {
                this.preCaching = false;
              });
            }
          }
        }
      }
    },
    filterRules() {
      if (this.isScrollRead) {
        this.computeShowChapterList();
      } else {
        this.content = this.filterContent(this.originalContent);
      }
    },
    chineseFont() {
      this.title = this.filterContent(this.title);
      this.content = this.filterContent(this.originalContent);
      this.computeShowChapterList();
    },
    shouldHideMobileScrollBar(val) {
      this.setMobileScrollBarHidden(val);
    }
  },
  data() {
    return {
      title: "",
      originalContent: "",
      content: "",
      error: false,
      popCataVisible: false,
      readSettingsVisible: false,
      popBookSourceVisible: false,
      popBookShelfVisible: false,
      showToolBar: true,
      book: null,
      show: false,
      contentStyle: {},
      currentPage: 1,
      totalPages: 1,
      transformX: 0,
      transforming: false,
      showLastPage: false,
      showClickZone: false,
      timeStr: "",
      progressValue: 1,

      speechAvalable: false,
      showReadBar: false,
      localVoiceList: [],
      speechSpeaking: false,
      /* 连续保存进度失败次数；满 3 次提示一次，成功后清零 */
      progressSaveFailCount: 0,
      showSpeechConfig: true,
      ttsTypeList: [
        { name: "浏览器", value: "local" },
        { name: "大声朗读", value: "edge" },
        { name: "HttpTTS", value: "httpTTS" }
      ],
      currentTTSCacheKey: null,

      currentParagraph: null,

      startSavePosition: false,

      showCacheContentZone: false,
      /* 缓存开始时间，用来估剩余秒数 */
      cachingStartAt: 0,
      isCachingContent: false,
      cachingContentTip: "",

      autoReading: false,
      showChapterList: [],

      scrollStartChapterIndex: 0,
      showNextChapterSize: 1,
      showPrevChapterSize: 0,

      speechMinutes: 0,
      speechEndTime: 0,
      isEditContent: false,
      contentInnerStyle: {}
    };
  },
  computed: {
    readingBook() {
      return this.$store.getters.readingBook || {};
    },
    catalog() {
      return (this.$store.getters.readingBook || {}).catalog || [];
    },
    chapterIndex() {
      return ((this.$store.getters.readingBook || {}).index || 0) | 0;
    },
    windowSize() {
      return this.$store.state.windowSize;
    },
    config() {
      return this.$store.getters.config;
    },
    theme() {
      return this.config.theme;
    },
    animateMSTime() {
      return this.config.animateMSTime;
    },
    isNight() {
      return this.$store.getters.isNight;
    },
    bodyTheme() {
      const t = this.$store.getters.currentThemeConfig || {};
      return {
        background: t.body,
        /*
         * 兜底底色 —— 必须有。
         *
         * `background: <图片>` 这个简写会把 background-color 一并重置成透明。
         * 阅读背景是一张 data-URI 纹理（实测 50×50，平均色 rgb(16,17,19)），
         * 而正文字色是浅色（这台机器上 #c0c0c0）。
         *
         * 于是只要纹理没铺上 —— 配置里 body 为空、data-URI 损坏、被扩展/代理拦截、
         * 或某些老 WebView 对超长 data-URI 有上限 —— 底下就露出 body 的白底，
         * 变成 **#c0c0c0 压白 → 对比度 1.82**，正文基本看不见。
         *
         * 兜底色取主题的 content 背景，没有就用 popupPure，再没有按日夜给默认。
         */
        backgroundColor:
          (t.content && t.content.backgroundColor) ||
          t.popupPure ||
          (this.isNight ? "#121212" : "#ffffff"),
        /* 把阅读主题的几个颜色暴露给 CSS —— 阅读页的 chrome（胶囊底栏、
           朗读面板）必须跟随阅读主题，而不是 UI 主题。否则白天用暖纸主题时，
           深色的胶囊会像两块黑疙瘩贴在纸上。 */
        /* 注意字段名：currentThemeConfig 给的是 popupPure / popup，
           没有 popupColor（那是 customConfigList 里的原始字段）。 */
        "--rd-popup": t.popupPure || "#242424",
        "--rd-content": (t.content && t.content.backgroundColor) || "#1a1a1a",
        "--rd-ink": t.fontColor || "#e0e0e0"
      };
    },
    /* chrome 用亮底还是暗底。
       不能用主题取色：白天主题的 popupPure 是一张纹理图（url(...)），
       取不到颜色。直接跟阅读的日/夜走，行为可预期。 */
    readerChromeLight() {
      return !this.isNight;
    },
    isSlideRead() {
      return this.autoReading ||
        this.showReadBar ||
        this.isVideo ||
        this.isAudio
        ? false
        : this.$store.getters.isSlideRead;
    },
    isScrollRead() {
      return (
        !this.isEpub &&
        !this.isAudio &&
        !this.isVideo &&
        !this.isSlideRead &&
        (this.config.readMethod === "上下滚动" ||
          this.config.readMethod === "上下滚动2")
      );
    },
    shouldHideMobileScrollBar() {
      return this.isScrollRead && this.$store.state.miniInterface;
    },
    chapterClass() {
      if (this.isSlideRead) {
        return "slide-reader";
      }
      if (this.isEpub) {
        return this.config.epubMode === "iframe" ? "epub-iframe" : "epub-dom";
      }
      if (this.isCarToon) {
        return "cartoon";
      }
      if (this.isAudio) {
        return "audio";
      }
      if (this.isVideo) {
        return "video";
      }
      return "";
    },
    chapterTheme() {
      let readingStyle = this.showReadBar
        ? { paddingBottom: (this.showSpeechConfig ? 280 : 80) + "px" }
        : {};
      if (typeof this.$store.getters.currentThemeConfig.content === "string") {
        return {
          ...readingStyle,
          background: this.$store.getters.currentThemeConfig.content,
          width: this.readWidth
        };
      } else {
        return {
          ...readingStyle,
          ...this.$store.getters.currentThemeConfig.content,
          width: this.readWidth
        };
      }
    },
    leftBarTheme() {
      return {
        background: this.$store.getters.currentThemeConfig.popup,
        marginLeft: this.$store.state.miniInterface
          ? 0
          : -(this.readWidthConfig / 2 + 68) + "px",
        display:
          this.$store.state.miniInterface && !this.showToolBar
            ? "none"
            : "block"
      };
    },
    rightBarTheme() {
      return {
        background: this.$store.getters.currentThemeConfig.popupPure,
        marginRight: this.$store.state.miniInterface
          ? 0
          : -(this.readWidthConfig / 2 + 52) + "px",
        display:
          this.$store.state.miniInterface && !this.showToolBar
            ? "none"
            : "block"
      };
    },
    readBarTheme() {
      return {
        background: this.$store.getters.currentThemeConfig.popupPure,
        marginRight: this.$store.state.miniInterface
          ? 0
          : -(this.readWidthConfig / 2) + "px",
        zIndex: 200,
        display:
          (this.speechAvalable || this.ttsType !== "local") && this.showReadBar
            ? "block"
            : "none",
        width: this.$store.state.miniInterface ? "100vw" : "500px"
      };
    },
    readWidth() {
      if (!this.$store.state.miniInterface) {
        return this.readWidthConfig - 130 + "px";
      } else {
        return this.windowSize.width + "px";
      }
    },
    /* 这本书有多少个书签 —— 顶栏的「书签」按钮据此显示状态点。 */
    currentBookBookmarkCount() {
      const book = this.$store.getters.readingBook;
      const url = book && book.bookUrl;
      if (!url) {
        return 0;
      }
      return (this.$store.state.bookmarks || []).filter(b => b.bookUrl === url)
        .length;
    },
    readWidthConfig() {
      /*
       * 原来固定预留 140px（每边 70px），再用 -20 一路往下减。
       *
       * 实测（视口 771，配置 readWidth=800）：
       *     上限 771-140 = 631
       *     800 → 780 → … → 620  ← 第一个 ≤631 的值
       *     正文宽 = 620-130(padding) = 490px
       *     622/771 = 80.7%，两侧各空 75px
       *
       * 窄屏上这 140px 是 18% 的屏幕，而且 -20 的步进还会再浪费最多 19px。
       *
       * 改成：窄屏只留 48px（每边 24px），并且直接取可用宽度，不再步进。
       * 宽屏维持原来的 140px，不动。
       */
      const avail = this.$store.state.windowSize.width;
      const reserve = avail < 900 ? 48 : 140;
      const limit = Math.max(320, avail - reserve);
      /*
       * 用户原话：「调大页面宽度的时候，文字段落总体宽度没有跟随页面宽度提升」。
       *
       * 根因在这里：原来是 `Math.min(config.readWidth, limit)`。
       * config.readWidth 的默认值是 **800**（plugins/config.js），
       * 于是：
       *   视口 1440 → min(800, 1300) = 800 → 正文 800-130 = **670px**
       *   视口 2400 → min(800, 2260) = 800 → 正文 **still 670px**
       * limit 变大了没用，因为 min 的另一头是个固定数字。
       *
       * 改成：视口的 62% 与配置值取**较大者**，再整体受 limit 和 1130 约束。
       *   视口 1000 → max(800, 620) = 800  → 正文 670（和原来一样，窄屏不受影响）
       *   视口 1440 → max(800, 893) = 893  → 正文 763（32 字/行）
       *   视口 1920 → 收在 1130          → 正文 1000（41 字/行）
       *
       * 上限 1130 是刻意的：再宽一行就超过 41 个汉字，中文长行读起来会串行。
       * 用户仍然可以用阅读设置里的加减按钮把宽度调到比这个更大 ——
       * 因为取的是 max()，配置值更大时以配置为准。
       */
      const proportional = Math.round(avail * 0.62);
      /*
       * 上限不能拍一个固定 px —— 要按**字号**算。
       *
       * 我第一版写的是「视口的 62%，上限 1130」，理由是「24px 字号下约 32 字/行」。
       * **那个 24px 是我做字号实验时写进 dev config 的，不是默认值。**
       * plugins/config.js 里 fontSize 默认是 **18**。
       *
       * 部署实例实测（1440 视口、默认 18px）：
       *     .content-inner 763 宽 / 18px = **42 个汉字一行**
       * 中文舒适区间是 30~40，42 已经超了。原来的设计是 670 宽 = 37 字，反而更好。
       *
       * 所以：**按 40 字为上限**，随字号走。
       *     18px → 720 正文（40 字）
       *     24px → 960 正文（40 字）
       * 这样「窗口变宽 → 正文变宽」仍然成立（670 → 720），
       * 但不会在默认字号下变成一堵墙。
       */
      const fs = this.$store.getters.config.fontSize || 18;
      const charCap = Math.round(fs * 40) + 130;   // +130 是 .chapter 两侧 65px padding
      const capped = Math.min(proportional, charCap, 1130);
      return Math.min(Math.max(this.$store.getters.config.readWidth, capped), limit);
    },
    popperWidth() {
      if (!this.$store.state.miniInterface) {
        return this.readWidthConfig - 33;
      } else {
        return this.windowSize.width - 33;
      }
    },
    readingProgress() {
      if (this.catalog && this.catalog.length) {
        return (
          parseInt(((this.chapterIndex + 1) * 100) / this.catalog.length) + "%"
        );
      } else {
        return "";
      }
    },
    showPrevPageStyle() {
      if (this.isSlideRead && this.$store.getters.config.clickMethod !== "固定模式") {
        // 左半部
        return {
          left: 0,
          top: 0,
          bottom: 0,
          right: this.windowSize.width / 2 + "px",
          background: "#43987324",
          paddingRight: this.windowSize.width * 0.2 + "px"
        };
      } else {
        // 上半部
        return {
          left: 0,
          top: 0,
          right: 0,
          bottom:
            (this.$store.getters.config.clickMethod === "固定模式"
              ? this.windowSize.height * 0.7
              : this.windowSize.height / 2) + "px",
          background: "#43987324"
        };
      }
    },
    showMenuZoneStyle() {
      return {
        top: this.windowSize.height * 0.3 + "px",
        bottom: this.windowSize.height * 0.3 + "px",
        left: this.windowSize.width * 0.3 + "px",
        right: this.windowSize.width * 0.3 + "px",
        background: "#636060",
        zIndex: 10
      };
    },
    showNextPageStyle() {
      if (this.isSlideRead && this.$store.getters.config.clickMethod !== "固定模式") {
        // 右半部
        return {
          right: 0,
          top: 0,
          bottom: 0,
          left: this.windowSize.width / 2 + "px",
          background: "#6b1a7324",
          paddingLeft: this.windowSize.width * 0.2 + "px"
        };
      } else {
        // 下半部
        return {
          left: 0,
          bottom: 0,
          right: 0,
          top:
            (this.$store.getters.config.clickMethod === "固定模式"
              ? this.windowSize.height * 0.7
              : this.windowSize.height / 2) + "px",
          background: "#6b1a7324"
        };
      }
    },
    showNextPageExtraStyle() {
      if (this.$store.getters.config.clickMethod === "固定模式") {
        return {
          top: this.windowSize.height * 0.3 + "px",
          bottom: this.windowSize.height * 0.3 + "px",
          right: 0,
          left: this.windowSize.width * 0.7 + "px",
          background: "#6b1a7324",
          paddingRight: this.windowSize.width * 0.2 + "px"
        };
      }
      return { display: "none" };
    },
    showPrevPageExtraStyle() {
      if (this.$store.getters.config.clickMethod === "固定模式") {
        return {
          top: this.windowSize.height * 0.3 + "px",
          bottom: this.windowSize.height * 0.3 + "px",
          left: 0,
          right: this.windowSize.width * 0.7 + "px",
          background: "#43987324",
          paddingRight: this.windowSize.width * 0.2 + "px"
        };
      }
      return { display: "none" };
    },
    loginAuth() {
      return this.$store.state.loginAuth;
    },
    filterRules() {
      return this.$store.state.filterRules;
    },
    /*
     * 目录永远当数组用。
     *
     * `readingBook.catalog` 在「书刚打开、目录还没拉回来」时是 undefined。
     * 全文件原本有 11 处直接写 `readingBook.catalog[index]`，只要赶上这个时机会抛
     *     TypeError: Cannot read properties of undefined (reading '1')
     * —— 实测在 addChapterContentToCache 里抓到了这一条。
     *
     * 统一走这个 computed，就不再需要每处各自判空。
     */
    catalog() {
      const book = this.$store.getters.readingBook || {};
      return book.catalog || [];
    },
    httpTTSList() {
      return this.$store.state.httpTTS;
    },
    themeBtnStyle() {
      return {
        background: this.$store.getters.currentThemeConfig.popupPure
      };
    },
    popupAbsoluteBtnStyle() {
      return {
        background: this.$store.getters.currentThemeConfig.popupPure
      };
    },
    voiceName: {
      get() {
        return this.$store.state.speechVoiceConfig.voiceName;
      },
      set(val) {
        if (val !== this.$store.state.speechVoiceConfig.voiceName) {
          if (this.speechSpeaking) {
            this.restartSpeech();
          }
        }
        this.$store.commit("setSpeechVoiceConfig", {
          ...this.$store.state.speechVoiceConfig,
          voiceName: val
        });
      }
    },
    speechRate: {
      get() {
        return this.$store.state.speechVoiceConfig.speechRate;
      },
      set(val) {
        if (val !== this.$store.state.speechVoiceConfig.speechRate) {
          if (this.speechSpeaking) {
            this.restartSpeech();
          }
        }
        this.$store.commit("setSpeechVoiceConfig", {
          ...this.$store.state.speechVoiceConfig,
          speechRate: val
        });
      }
    },
    speechPitch: {
      get() {
        return this.$store.state.speechVoiceConfig.speechPitch;
      },
      set(val) {
        if (val !== this.$store.state.speechVoiceConfig.speechPitch) {
          if (this.speechSpeaking) {
            this.restartSpeech();
          }
        }
        this.$store.commit("setSpeechVoiceConfig", {
          ...this.$store.state.speechVoiceConfig,
          speechPitch: val
        });
      }
    },
    ttsType: {
      get() {
        return this.$store.state.speechVoiceConfig.ttsType;
      },
      set(val) {
        if (
          val !== this.$store.state.speechVoiceConfig.ttsType &&
          this.speechSpeaking
        ) {
          this.restartSpeech();
        }
        this.$store.commit("setSpeechVoiceConfig", {
          ...this.$store.state.speechVoiceConfig,
          ttsType: val
        });
      }
    },
    cacheTTSAudio: {
      get() {
        return this.$store.state.speechVoiceConfig.cacheTTSAudio;
      },
      set(val) {
        this.$store.commit("setSpeechVoiceConfig", {
          ...this.$store.state.speechVoiceConfig,
          cacheTTSAudio: val
        });
      }
    },
    voiceList() {
      if (this.ttsType === "local") {
        return this.localVoiceList;
      }
      if (this.ttsType === "edge") {
        return ttsVoiceList;
      }
      return this.httpTTSList;
    },
    isCarToon() {
      return (
        !this.error &&
        !this.isEpub &&
        !this.isCbz &&
        !this.isPdf &&
        (this.content || "").indexOf("<img") >= 0
      );
    },
    isAudio() {
      return !this.error && (this.$store.getters.readingBook || {}).type === 1;
    },
    isVideo() {
      return !this.error && (this.$store.getters.readingBook || {}).type === 4;
    },
    isEpub() {
      const bookUrl = (this.$store.getters.readingBook || {}).bookUrl;
      return !this.error && bookUrl && bookUrl.toLowerCase().endsWith(".epub");
    },
    isEpubResolve() {
      return this.isEpub && this.config.epubMode !== "iframe";
    },
    isEpubIframe() {
      return this.isEpub && this.config.epubMode === "iframe";
    },
    isCbz() {
      const bookUrl = (this.$store.getters.readingBook || {}).bookUrl;
      return !this.error && bookUrl && bookUrl.toLowerCase().endsWith(".cbz");
    },
    isPdf() {
      const bookUrl = (this.$store.getters.readingBook || {}).bookUrl;
      return !this.error && bookUrl && bookUrl.toLowerCase().endsWith(".pdf");
    },
    scrollOffset() {
      // 两行 + 两个段间距
      return (
        this.$store.getters.config.fontSize *
          this.$store.getters.config.lineHeight *
          2 +
        this.$store.getters.config.fontSize *
          this.$store.getters.config.paragraphSpace *
          2
      );
    },
    formatedTitle() {
      return this.formatChinese(this.title);
    },
    chineseFont() {
      return this.config.chineseFont;
    },
    slideDistance() {
      return 16 + this.config.horizontalPadding;
    }
  },
  methods: {
    /*
     * 释放这个页面占用的外部资源。
     *
     * **必须放在 methods 里** —— 第一版我写在 deactivated / beforeDestroy 之间，
     * 那在 Vue 2 里是「组件选项」，`this.releaseReadingResources` 是 undefined，
     * 一调就抛 TypeError。
     *
     * 要点：deactivated（keep-alive 切走）和 beforeDestroy（真销毁）都要调。
     * 原来 beforeDestroy 里只有一句 setMobileScrollBarHidden(false)，
     * 下面这 6 样一个都没释放：
     *   每 5 秒的 timer、keydown、scroll 监听、store watcher、
     *   WakeLock、$Lazyload 监听。
     *
     * 只要有一次销毁没走 deactivated（router-view 换掉、v-if 移除、
     * 或者 keep-alive 被关掉），这些就永久留在内存里，
     * 而且 timer 还会继续在已销毁的组件上调 formatTime。
     */
    releaseReadingResources() {
      if (this.timer) {
        clearInterval(this.timer);
        this.timer = null;
      }
      window.removeEventListener("keydown", this.keydownHandler);
      window.removeEventListener("scroll", this.scrollHandler);
      if (this.unwatchFn) {
        this.unwatchFn();
        this.unwatchFn = null;
      }
      if (this.releaseWakeLockFn) {
        this.releaseWakeLockFn();
        this.releaseWakeLockFn = null;
      }
      if (this.$Lazyload && this.lazyloadHandler) {
        this.$Lazyload.$off("loaded", this.lazyloadHandler);
      }
    },

    init(refresh) {
      const readingBook = this.$store.getters.readingBook || {};
      const bookUrl =
        this.$route && this.$route.query && this.$route.query.bookUrl;
      /*
       * 原来这里是：
       *     if (readingBook.bookUrl) { this.initBook(refresh); return; }
       * 也就是**只要 store 里还有上一本书，路由里的 bookUrl 就被完全忽略**。
       *
       * 实测：路由带着一个不存在的 bookUrl 打开阅读页，
       * 界面上照样显示上一本书的正文（3262 字），没有任何提示 ——
       * 下面那个「缓存信息丢失，请在书架选择书籍」的分支永远走不到。
       *
       * 对用户就是：点了一个指向 X 的链接，看到的是 Y 的书。
       *
       * 改成「路由里有 bookUrl 且和当前这本不同，就以路由为准」。
       */
      if (
        readingBook.bookUrl &&
        (!bookUrl || bookUrl === readingBook.bookUrl)
      ) {
        this.initBook(refresh);
        return;
      }
      if (bookUrl) {
        if (
          !(this.$store.getters.shelfBooks || []).length &&
          this.$root.$children[0] &&
          this.$root.$children[0].loadBookShelf
        ) {
          this.$root.$children[0]
            .loadBookShelf()
            .then(() => this.initBookFromUrl(refresh))
            .catch(() => this.initBookFromUrl(refresh));
          return;
        }
        this.initBookFromUrl(refresh);
        return;
      }
      {
        const tip = "这本书的缓存信息丢失了。\n\n它可能已经被删除，或者换了存储位置 —— 重试不会变好。\n\n点左上角「返回书架」，或者用右上角「切换书籍」换一本。";
        this.$message.error(tip);
        this.title = "";
        this.originalContent = tip;
        this.content = tip;
        this.error = true;
        this.show = true;
      }
    },
    initBookFromUrl(refresh) {
      const bookUrl =
        this.$route && this.$route.query && this.$route.query.bookUrl;
      const shelfBook = (this.$store.getters.shelfBooks || []).find(
        book => book.bookUrl === bookUrl
      );
      if (!shelfBook) {
        /*
         * 这一段原来写的是：
         *     this.originalContent = "";
         *     this.content = "缓存信息丢失,请在书架选择书籍！";
         * 但 originalContent 有一个 watcher 会重算 content
         * （`this.content = this.filterContent(this.originalContent)`），
         * 于是刚写进去的提示被覆盖成空 —— 实测 readerError=true、readerShow=true
         * 而 readerContent 是 ""，界面上是一整页空白，一句提示都没有。
         *
         * 和下面目录失败的分支（1474 行附近）保持一致：先设 originalContent，
         * 再同步 content。
         */
        /*
         * 找不到 URL 里那本书 —— 但**原因有两种，不能混成一句**。
         *
         * 实测（路由带着 .../60788/ 打开，而书架没加载出来）：
         *     书架数            **0**
         *     readingBook       手术直播间   ← 上一本书，从 readingRecent 恢复的
         *     routeBookUrl      .../60788/
         * 结果：页头显示「手术直播间」，正文说「这本书的缓存信息丢失了」——
         * **两处矛盾，而且提示的原因根本不是真实原因**（书架压根没加载）。
         */
        const shelfEmpty = !(this.$store.getters.shelfBooks || []).length;
        const tip = shelfEmpty
          ? "书架还没加载出来，所以找不到这本书。\n\n这通常是后端没连上，不是这本书坏了。\n\n点左上角「返回书架」重试一次；书架也是空的话，先检查后端。"
          : "这本书不在书架上了。\n\n它可能被删除了，或者书架数据换了来源 —— 重试不会变好。\n\n点左上角「返回书架」，或者用右上角「切换书籍」换一本。";
        this.$message.error(tip);
        /*
         * 清掉上一本书。
         *
         * 不清的话页头会一直显示上一本的标题，和正文里的错误提示对不上 ——
         * 用户会以为自己打开的是那一本。
         */
        this.$store.commit("setReadingBook", {});
        this.title = "";
        this.originalContent = tip;
        this.content = tip;
        this.error = true;
        this.show = true;
        return;
      }
      this.$store.commit("setReadingBook", {
        ...shelfBook,
        name: shelfBook.name,
        bookUrl: shelfBook.bookUrl,
        index:
          shelfBook.index !== undefined
            ? shelfBook.index
            : shelfBook.durChapterIndex !== undefined
            ? shelfBook.durChapterIndex
            : 0,
        type: shelfBook.type,
        coverUrl: shelfBook.customCoverUrl || shelfBook.coverUrl,
        tocUrl: shelfBook.tocUrl,
        author: shelfBook.author,
        origin: shelfBook.origin,
        originName: shelfBook.originName,
        latestChapterTitle: shelfBook.latestChapterTitle,
        intro: shelfBook.intro
      });
      this.initBook(refresh);
    },
    initBook(refresh) {
      const readingBook = this.$store.getters.readingBook || {};
      if (!readingBook.bookUrl) {
        this.$message.error("请在书架选择书籍");
        return;
      }
      if (
        refresh ||
        !this.lastReadingBook ||
        this.lastReadingBook.bookUrl !== readingBook.bookUrl ||
        this.lastReadingBook.index !== readingBook.index
      ) {
        this.title = "";
        this.show = false;
        this.loading = this.$loading({
          target: this.$refs.content,
          lock: true,
          text: "正在获取内容",
          spinner: "el-icon-loading",
          background: "rgba(0,0,0,0)"
        });
        this.lastReadingBook = readingBook;
        this.autoShowPosition();
        this.loadCatalog(false, true);
      } else {
        if (this.isScrollRead) {
          this.scrollStartChapterIndex = this.chapterIndex;
          this.showPrevChapterSize = 0;
          this.computeShowChapterList().then(() => {
            this.autoShowPosition(true);
          });
        } else if (this.isEpubIframe) {
          this.autoShowPosition();
        } else {
          this.$nextTick(() => {
            this.autoShowPosition(true);
          });
        }
        setTimeout(() => {
          this.$store.commit("setReadingBook", this.lastReadingBook);
        }, 100);
      }
    },
    changeBook(book) {
      this.$message.info("换书成功");
      this.popBookShelfVisible = false;
      this.show = false;
      this.$store.commit("setReadingBook", book);
      this.$router.push({
        path: "/reader",
        query: { bookUrl: book.bookUrl }
      });
      this.loadCatalog(true, true);
    },
    changeBookSource() {
      this.popBookSourceVisible = false;
      this.show = false;
      this.tryRefresh = false;
      this.loadCatalog(true, true);
    },
    loadCatalog(refresh, init) {
      if (!this.api) {
        setTimeout(() => {
          if (this.loadCatalog) {
            this.loadCatalog(refresh);
          }
        }, 1000);
        return;
      }
      this.getCatalog(refresh).then(
        res => {
          if (res.data.isSuccess) {
            var book = Object.assign({}, this.$store.getters.readingBook);
            book.catalog = res.data.data;
            this.$store.commit("setReadingBook", book);
            this.$emit("loadCatalog");
            var index = book.index || 0;
            this.getContent(index);
          } else {
            const friendly = this.readableCatalogError(res.data.errorMsg);
            if (init) {
              /*
               * 原来这里直接把后端的 errorMsg 贴进正文：
               *
               *     获取章节目录失败！
               *     java.lang.Exception: 保存文件失败: /storage/data/...
               *
               * 三件事一件都没回答：什么失败了（一句 Java 异常）、
               * 能不能重试（没说）、入口在哪（没有）。而且 error 一旦置 true，
               * 整个阅读页就死了，只能退回书架重进。
               */
              this.title = "";
              this.originalContent = friendly.title + "\n" + friendly.detail;
              this.content = this.originalContent;
              this.error = true;
              this.show = true;
              this.$emit("showContent");
            }
            /* 给一个能点的重试入口 —— 不自动消失，点一下就重新拉目录 */
            /* 不要在这里自己加「（点这条通知重试）」—— $retryableError
               在传了 retry 回调时会自己补上，写了就重复两遍。 */
            this.$retryableError(
              friendly.title,
              friendly.detail,
              () => {
                this.error = false;
                this.loadCatalog(true, true);
              }
            );
            if (this.loading) this.loading.close();
          }
        },
        error => {
          if (this.loading) this.loading.close();
          const friendly = this.readableCatalogError(errText(error));
          this.$retryableError(
            friendly.title,
            friendly.detail,
            () => this.loadCatalog(true, true)
          );
        }
      );
    },
    /* 把后端抛上来的目录错误翻成人话。
       典型输入：
         java.lang.Exception: 保存文件失败: /storage/data/xxx/yyy.json
         java.lang.Exception: 保存文件超时: /storage/data/xxx/yyy.json
       这两种都是服务端的存储问题，跟用户的操作无关，说清楚就行，
       不要把绝对路径糊到用户脸上。 */
    readableCatalogError(raw) {
      const msg = String(raw || "");
      if (/保存文件失败/.test(msg)) {
        return {
          title: "目录加载失败",
          detail: "服务器保存目录文件时出错，可能是磁盘或挂载临时故障。稍后重试通常就好了。"
        };
      }
      if (/保存文件超时/.test(msg)) {
        return {
          title: "目录加载失败",
          detail: "服务器写目录文件超时了。稍后重试。"
        };
      }
      if (/未配置书源/.test(msg)) {
        return {
          title: "这本书没有可用的书源",
          detail: "在「书源」里给这本书换一个源，或者回书架重新选择来源。"
        };
      }
      if (/超时|timeout/i.test(msg)) {
        return {
          title: "目录加载超时",
          detail: "书源响应太慢。可以直接重试，或者换一个书源。"
        };
      }
      return {
        title: "目录加载失败",
        detail: msg ? msg.slice(0, 120) : "未知原因。可以重试一次。"
      };
    },
    getCatalog(refresh) {
      const params = {
        url: this.$store.getters.readingBook.bookUrl,
        refresh: refresh ? 1 : 0
      };
      if (this.$route.query.search) {
        // 来自搜索结果，请求需要带上 书源链接
        params.bookSourceUrl = this.$store.getters.readingBook.origin;
      }
      return cacheFirstRequest(
        () => Axios.post(this.api + "/getChapterList", params),
        this.$store.getters.readingBook.name +
          "_" +
          this.$store.getters.readingBook.author +
          "@" +
          this.$store.getters.readingBook.bookUrl +
          "@chapterList",
        refresh
      );
    },
    refreshCatalog() {
      /*
       * 刷新结束时一定让目录浮层把「刷新中...」复位 —— **成功和失败都要**。
       *
       * 原来只靠 PopCatalog 里 `catalog` 的 watcher 复位，
       * 而失败时 catalog 不变，按钮就永久卡在「刷新中...」。
       */
      const done = () => {
        const c = this.$refs.popCata;
        if (c && typeof c.doneRefreshing === "function") c.doneRefreshing();
      };
      return Promise.resolve(this.loadCatalog(true)).then(done, err => {
        done();
        throw err;
      });
    },
    getBookContent(chapterIndex, options, refresh, cache) {
      return this.$root.$children[0].getBookContent(
        chapterIndex,
        options,
        refresh,
        cache
      );
    },
    saveBookContent(url, index, content) {
      const cacheKey =
        "localCache@" +
        this.$store.getters.readingBook.name +
        "_" +
        this.$store.getters.readingBook.author +
        "@" +
        url +
        "@chapterContent-" +
        index;
      return Axios.post(this.api + "/saveBookContent", {
        url,
        index,
        content
      })
        .then(res => {
          if (res.data.isSuccess) {
            return window.$cacheStorage
              .removeItem(cacheKey)
              .catch(() => {})
              .then(() => {
                this.$message.success("保存成功！注意：刷新章节内容将会失效");
              });
          }
          return res;
        })
        .catch(error => {
          this.$message.error(
            "保存章节内容失败 " + errText(error)
          );
          throw error;
        });
    },
    refreshContent() {
      this.autoShowPosition();
      this.getContent(this.$store.getters.readingBook.index, true);
    },
    gotoChapter(index) {
      if (typeof this.catalog[index] === "undefined") {
        this.$message.error("章节信息错误");
        return;
      }
      let book = { ...this.$store.getters.readingBook };
      book.index = index;
      this.$store.commit("setReadingBook", book);
      if (this.isScrollRead) {
        this.scrollStartChapterIndex = index;
        this.computeShowChapterList(true);
        return;
      }
      this.getContent(index);
    },
    /*
     * 章节加载失败时把阅读位置退回上一章。
     *
     * 只在「index 还是刚才乐观提交的那个」时候回滚 ——
     * 用户可能已经在失败之前又翻到别处了，那就别动。
     */
    rollbackChapterIndex(prevIndex, prevTitle) {
      if (prevIndex === undefined || prevIndex === null) {
        return;
      }
      const cur = this.$store.getters.readingBook || {};
      if (cur.index === prevIndex) {
        return;
      }
      const book = { ...cur, index: prevIndex };
      this.$store.commit("setReadingBook", book);
      if (prevTitle) {
        this.title = prevTitle;
      }
    },
    getContent(index, refresh) {
      //展示进度条
      this.show = false;
      this.contentInnerStyle = {};
      if (!this.loading || !this.loading.visible) {
        this.loading = this.$loading({
          target: this.$refs.content,
          lock: true,
          text: refresh ? "正在刷新内容" : "正在获取内容",
          spinner: "el-icon-loading",
          background: "rgba(0,0,0,0)"
        });
      }
      let bookUrl = this.$store.getters.readingBook.bookUrl;
      /*
       * 记下进入前的章节，失败时退回去。
       *
       * 下面那个 setReadingBook 是**乐观提交** —— 在请求发出之前就把 index 改了。
       * 原来的失败分支只显示「获取章节内容失败！」，**但 index 已经前进了**。
       *
       * 实测（后端停掉、从 403 翻下一章）：
       *     chapterIndex          403 → **404**
       *     durChapterIndex       **404**
       *     durChapterTitle       「第三十三章 最终的兽潮」   ← 这一章从没加载出来
       *     readingRecent 里的    403
       *
       * 后果：用户关掉重开，会落在没读过的 404，403 的位置丢了。
       */
      const prevIndex = this.$store.getters.readingBook.index;
      const prevTitle = this.title;
      try {
        // 保存阅读进度
        let book = { ...this.$store.getters.readingBook };
        book.index = index;
        this.$store.commit("setReadingBook", book);
      } catch (error) {
        // eslint-disable-next-line no-console
        console.error(error);
      }
      //强制滚回顶层
      this.toTop(0);
      // 如果超出目录范围，尝试刷新目录
      if (!this.catalog[index]) {
        if (this.tryRefresh) {
          this.tryRefresh = false;
          this.content = "获取章节内容失败，请更新目录！";
          this.error = true;
          this.show = true;
          this.$emit("showContent");
          this.loading.close();
        } else {
          this.tryRefresh = true;
          this.refreshCatalog();
        }
        return;
      }
      let chapterName = this.catalog[index].title;
      let chapterIndex = this.catalog[index].index;
      this.title = chapterName;
      if (this.isScrollRead) {
        this.scrollStartChapterIndex = chapterIndex;
      }
      this.getBookContent(chapterIndex, {}, refresh).then(
        res => {
          if (
            bookUrl !== this.$store.getters.readingBook.bookUrl ||
            index !== this.$store.getters.readingBook.index
          ) {
            // 已经换书或者换章节了
            return;
          }
          if (res.data.isCache) {
            // 命中缓存，此时发送进度保存请求
            this.saveBookProgress();
          }
          if (res.data.isSuccess) {
            let data = res.data.data;
            this.originalContent = data;
            this.content = this.filterContent(data);
            this.addChapterContentToCache({
              bookUrl,
              index: index,
              title: chapterName,
              content: res.data.data,
              error: false
            });
            this.loading.close();
            this.error = false;
            this.show = true;
            this.$emit("showContent");
          } else {
            const reason = res.data.errorMsg || "后端没有返回内容";
            this.content =
              "获取章节内容失败！\n\n" + reason;
            this.addChapterContentToCache({
              bookUrl,
              index: index,
              title: chapterName,
              content: this.content,
              error: true
            });
            this.error = true;
            this.show = true;
            this.$emit("showContent");
            this.loading.close();
            /* 说清了原因，还要给「重试」的入口 —— 否则用户只能自己
               猜该点哪里。重试就是再拉一次这一章。 */
            /* 回滚：这一章没加载出来，别把阅读位置停在它上面 */
            this.rollbackChapterIndex(prevIndex, prevTitle);
            this.$retryableError("这一章没加载出来", reason, () =>
              this.getContent(index, true)
            );
          }
          if (this.isScrollRead) {
            this.computeShowChapterList(true);
          }
        },
        error => {
          if (
            bookUrl !== this.$store.getters.readingBook.bookUrl ||
            index !== this.$store.getters.readingBook.index
          ) {
            // 已经换书或者换章节了
            return;
          }
          this.content = "获取章节内容失败！\n" + errText(error);
          this.addChapterContentToCache({
            bookUrl,
            index: index,
            title: chapterName,
            content: "获取章节内容失败！\n" + errText(error),
            error: true
          });
          this.error = true;
          this.show = true;
          this.$emit("showContent");
          this.loading.close();
          /* 原来只有一条 2 秒就消失的 toast。离线或后端挂掉时这是最常见的
             失败，必须留一个能点的重试入口。 */
          /* 网络失败同样回滚 */
          this.rollbackChapterIndex(prevIndex, prevTitle);
          this.$retryableError(
            "这一章没加载出来",
            errText(error) + (navigator.onLine === false ? "（当前处于离线状态，只有缓存过的章节能看）" : ""),
            () => this.getContent(index, true)
          );
          if (this.isScrollRead) {
            this.computeShowChapterList(true);
          }
          throw error;
        }
      );
    },
    toggleEditContent() {
      if (this.isEditContent) {
        this.isEditContent = false;
        this.saveContent();
      } else {
        this.isEditContent = true;
      }
    },
    async saveContent() {
      const res = await this.$confirm("是否保存章节内容?", "提示", {
        confirmButtonText: "保存",
        cancelButtonText: "取消",
        type: "warning"
      }).catch(() => {
        return false;
      });
      if (!res) {
        this.autoShowPosition();
        this.getContent(this.$store.getters.readingBook.index);
        return;
      }
      const content = this.getTextContent(this.getContentParagraphContainer());
      const cacheKey =
        "localCache@" +
        this.$store.getters.readingBook.name +
        "_" +
        this.$store.getters.readingBook.author +
        "@" +
        this.$store.getters.readingBook.bookUrl +
        "@chapterContent-" +
        this.chapterIndex;
      return Axios.post(this.api + "/saveBookContent", {
        url: this.$store.getters.readingBook.bookUrl,
        index: this.chapterIndex,
        content
      })
        .then(res => {
          if (res.data.isSuccess) {
            return window.$cacheStorage
              .removeItem(cacheKey)
              .catch(() => {})
              .then(() => {
                this.$message.success("保存成功！注意：刷新章节内容将会失效");
              });
          }
          return res;
        })
        .catch(error => {
          this.$message.error(
            "保存章节内容失败 " + errText(error)
          );
        });
    },
    getTextContent(element) {
      if (!element) {
        return "";
      }
      if (element.nodeName === "H3") {
        return "";
      }
      if (element.nodeName === "P") {
        return element.innerText;
      }
      if (element.nodeName === "IMG") {
        const clone = element.cloneNode(true);
        const errorSrc = clone.getAttribute("data-error");
        clone.removeAttribute("data-error");
        clone.removeAttribute("data-src");
        clone.removeAttribute("lazy");
        clone.setAttribute("src", errorSrc);
        return clone.outerHTML;
      }
      if (element.nodeName === "#text") {
        return element.nodeValue;
      }
      let text = "";
      for (let i = 0; i < element.childNodes.length; i++) {
        if (i > 0 && element.childNodes[i].nodeName !== "#text") {
          text += "\n";
        }
        text += this.getTextContent(element.childNodes[i]);
      }
      return text.replace(/^\n*/, "").replace(/\n*$/, "");
    },
    /*
     * 把书源生态里常见的 PCRE 内联标志转成 JS 能用的形式。
     *
     * 社区替换规则大量写成 `(?i)…`、`(?mi)…`、`(?m)…`，那是 PCRE/Python 语法，
     * JS 的 RegExp 直接抛
     *     SyntaxError: Invalid regular expression
     * 实测本机 28 条规则里 14 条是这种写法。
     *
     * JS 不支持「模式中途改标志」，只能把内联标志剥掉、提到整个正则的 flags 上。
     * 语义会略微放宽（原本只作用于后半段），但比「直接报错、一条都不生效」好得多。
     */
    /*
     * 替换内容可能是 JS 代码。
     *
     * 社区规则里 `#JS` 结尾的那些，replacement 写成
     *     @js:R=result;\nR=="０"?"0":R
     * 用 result 拿到匹配到的原文、算出一个替换值。
     *
     * 原来前端把它当**普通字符串**塞进去 —— 实测 #01 会把 53 字的文本变成 539 字，
     * 粘进去的全是 `@js:if (result.slice(0,1)=="第") {...}` 这样的源码。
     * 一旦规则命中，正文里就会出现一串 JS 代码。
     *
     * 这里对 @js: 开头的做一次求值：只在函数体里暴露 result，出错就原样保留匹配内容。
     */
    buildReplacement(replacement) {
      const raw = replacement == null ? "" : String(replacement);
      if (!/^\s*@js:/.test(raw)) return raw;
      const body = raw.replace(/^\s*@js:/, "");
      return match => {
        try {
          const fn = new Function("result", body);
          const out = fn(match);
          return out == null ? match : String(out);
        } catch (e) {
          console.warn("[Reader] 替换规则的 JS 执行失败：", e && e.message);
          return match;
        }
      };
    },
    toJsPattern(pattern) {
      return String(pattern == null ? "" : pattern).replace(/\(\?[imsxu]+\)/g, "");
    },
    toJsFlags(pattern) {
      const inline = String(pattern == null ? "" : pattern).match(/\(\?([imsxu]+)\)/g) || [];
      let flags = "g";
      if (inline.some(x => x.indexOf("i") >= 0)) flags += "i";
      if (inline.some(x => x.indexOf("m") >= 0)) flags += "m";
      if (inline.some(x => x.indexOf("s") >= 0)) flags += "s";
      return flags;
    },
    filterContent(content) {
      if (this.isEpub || this.isAudio || this.isVideo || this.isPdf) {
        return content;
      }
      if (!content) {
        return content;
      }
      this.filterRules.forEach(rule => {
        if (
          typeof rule.isEnabled !== "undefined" &&
          rule.isEnabled === false
        ) {
          return;
        }
        const scope = (rule.scope || "*").split(";");
        if (
          scope[0] !== "*" &&
          scope[0] !== this.$store.getters.readingBook.name
        ) {
          return;
        }
        if (
          !(
            scope.length == 1 ||
            (scope.length > 1 &&
              scope[1] === this.$store.getters.readingBook.bookUrl)
          )
        ) {
          return;
        }
        /*
         * try 必须在**循环里面**。
         *
         * 原来整个 forEach 包在一个 try 里、catch 体是空的。实测 28 条规则里
         * 有 14 条一进来就抛 SyntaxError（用了 (?i)/(?m) 这种 PCRE 内联标志，
         * JS 的 RegExp 不认），于是第一条抛错就把整个 forEach 打断 ——
         * **一条规则都不会生效**，而且界面上一点提示都没有。
         *
         * 单条规则坏掉只该跳过它自己。
         */
        try {
          const replacement = this.buildReplacement(rule.replacement);
          if (rule.isRegex) {
            content = content.replace(
              new RegExp(this.toJsPattern(rule.pattern), this.toJsFlags(rule.pattern)),
              replacement
            );
          } else {
            content = content.replaceAll(rule.pattern, replacement);
          }
        } catch (error) {
          console.warn("[Reader] 替换规则执行失败：", rule && rule.name, error && error.message);
        }
      });
      content = content.replace(/\\n+/g, "\n");
      content = this.formatChinese(content);
      return content;
    },
    loadShowChapter(index, refresh) {
      if (
        !refresh &&
        this.chapterContentCache &&
        this.chapterContentCache[this.readingBook.bookUrl] &&
        this.chapterContentCache[this.readingBook.bookUrl].chapters[index] &&
        !this.chapterContentCache[this.readingBook.bookUrl].chapters[index]
          .error
      ) {
        if (
          index >= this.chapterIndex - this.showPrevChapterSize &&
          index <= this.chapterIndex + this.showNextChapterSize
        ) {
          this.computeShowChapterList();
        }
        return Promise.resolve();
      }
      let bookUrl = this.$store.getters.readingBook.bookUrl;
      if (!this.$store.getters.readingBook.catalog) {
        return new Promise(resolve => {
          this.$once("loadCatalog", () => {
            this.loadShowChapter(index, refresh).then(resolve);
          });
        });
      }
      // 如果超出目录范围，尝试刷新目录
      if (!this.catalog[index]) {
        return Promise.reject("章节不存在");
      }
      let chapterName = this.catalog[index].title;
      let chapterIndex = this.catalog[index].index;
      return this.getBookContent(chapterIndex, {}, refresh, true).then(
        res => {
          if (res.data.isSuccess) {
            this.addChapterContentToCache({
              bookUrl,
              index: index,
              title: chapterName,
              content: res.data.data,
              error: false
            });
          } else {
            this.addChapterContentToCache({
              bookUrl,
              index: index,
              title: chapterName,
              content: "获取章节内容失败！\n" + res.data.errorMsg,
              error: true
            });
          }
        },
        error => {
          this.addChapterContentToCache({
            bookUrl,
            index: index,
            title: chapterName,
            content: "获取章节内容失败！\n" + errText(error),
            error: true
          });
          throw error;
        }
      );
    },
    addChapterContentToCache(chapter) {
      const MAX_CACHED_BOOKS = 3;
      const bookUrl = this.readingBook.bookUrl;
      if (!this.chapterContentCache) {
        this.chapterContentCache = {};
      }
      if (!this.chapterContentCache[bookUrl]) {
        const keys = Object.keys(this.chapterContentCache);
        if (keys.length >= MAX_CACHED_BOOKS) {
          delete this.chapterContentCache[keys[0]];
        }
        this.chapterContentCache[bookUrl] = { chapters: {} };
      }
      const cache = this.chapterContentCache[bookUrl];
      if (
        typeof cache.chapters[chapter.index] === "undefined" ||
        !chapter.error ||
        cache.chapters[chapter.index].error
      ) {
        /*
         * readingBook.catalog 可能是 undefined —— 比如书刚打开、目录还没拉回来，
         * 或者这本书的目录缓存是空的。这时直接下标会抛
         *     TypeError: Cannot read properties of undefined (reading '1')
         * （控制台实测到的就是这一条，'1' 就是 chapter.index）。
         *
         * 缓存章节内容不该因为目录没到就炸 —— 补个空数组兜底。
         */
        const catalog = this.readingBook.catalog || [];
        chapter.isVolume = !!(catalog[chapter.index] || {}).isVolume;
        cache.chapters[chapter.index] = chapter;
      }
    },
    computeShowChapterList(reset) {
      const cache =
        this.chapterContentCache &&
        this.chapterContentCache[this.readingBook.bookUrl];
      if (!cache) {
        return new Promise(resolve => {
          setTimeout(() => {
            this.computeShowChapterList(reset).then(resolve);
          }, 10);
        });
      }
      if (!this.isScrollRead) {
        return Promise.resolve();
      }
      const list = [];
      let startIndex = this.scrollStartChapterIndex;
      if (typeof startIndex !== "number") {
        startIndex = this.chapterIndex;
      }
      if (this.config.readMethod === "上下滚动2") {
        startIndex = this.chapterIndex - this.showPrevChapterSize;
      }
      const waitPromise = [];
      for (
        let i = startIndex;
        i <= this.chapterIndex + this.showNextChapterSize;
        i++
      ) {
        if (!cache.chapters[i]) {
          waitPromise.push(this.loadShowChapter(i));
          continue;
        }
        list.push({
          ...cache.chapters[i],
          content: this.filterContent(cache.chapters[i].content)
        });
      }
      if (waitPromise.length) {
        return Promise.all(waitPromise).then(() => {
          this.computeShowChapterList(reset);
        });
      }
      let needRestore = true;
      if (
        this.showChapterList.length &&
        list.length &&
        this.showChapterList[0].index === list[0].index
      ) {
        needRestore = false;
      }
      const scrollAnchor =
        !reset && needRestore ? this.captureScrollAnchor() : null;
      const shouldRestoreFromCache =
        !reset &&
        needRestore &&
        !scrollAnchor &&
        this.config.readMethod === "上下滚动2";
      this.saveReadingPosition();
      // 暂停记录位置
      this.startSavePosition = false;
      // 记录当前章节
      this.showChapterList = list;
      this.$nextTick(() => {
        this.restoreScrollAnchor(scrollAnchor);
        this.computePages(() => {
          if (reset) {
            // 切换上下章节，滚动到顶部
            this.toTop(0);
            this.startSavePosition = true;
          } else if (shouldRestoreFromCache) {
            this.autoShowPosition(true);
          } else {
            this.startSavePosition = true;
          }
        });
      });
    },
    /*
     * 保存阅读进度。
     *
     * 翻页时不该弹提示（太吵），所以保留 silent + catch。但**不能连失败都不算**：
     * 原来这里是
     *     Axios.post(..., { silent: true }).catch(() => {});
     * 服务端返回 HTTP 200 + `{"isSuccess":false,"errorMsg":"未配置书源"}`
     * 也被当成成功 —— 实测就是这条，阅读进度整整一段时间一次都没存进服务端，
     * 用户毫无察觉，关掉再开永远回到老位置。
     *
     * 现在的规则：连续失败满 3 次才提示一次，成功后清零。
     * 偶发一次网络抖动不会打扰人，持续失败一定会被看见。
     */
    saveBookProgress(index) {
      return Axios.post(
        this.api + "/saveBookProgress",
        {
          url: this.$store.getters.readingBook.bookUrl,
          index: index !== undefined ? index : this.chapterIndex
        },
        {
          silent: true
        }
      )
        .then(res => {
          if (res && res.data && res.data.isSuccess) {
            this.progressSaveFailCount = 0;
            return res;
          }
          this.noteProgressSaveFailure(
            (res && res.data && res.data.errorMsg) || "服务端没有确认保存"
          );
        })
        .catch(error => {
          this.noteProgressSaveFailure(error);
        });
    },
    noteProgressSaveFailure(reason) {
      this.progressSaveFailCount = (this.progressSaveFailCount || 0) + 1;
      if (this.progressSaveFailCount !== 3) return; // 只在第 3 次提示一次，之后不再刷
      this.$retryableError(
        "阅读进度存不上",
        "已经连续 3 次没保存成功，关掉再开会回到老位置",
        () => {
          this.progressSaveFailCount = 0;
          this.saveBookProgress();
        }
      );
      // 原始原因留给排查，不在界面上给用户看 Java 异常
      console.warn("[Reader] 保存进度失败：", reason);
    },
    toTop(interval) {
      /* 原实现非简洁模式走 jump(this.$refs.top)，而 $refs.top 是旧的
         `.chapter .top-bar` —— 它已经被新顶栏取代并设为 display:none，
         jump 到一个不渲染的元素不会滚动，「跳到顶部」直接失效。
         两种模式都改用 scrollContent 直接滚文档（它就是滚
         documentElement.scrollTop），不再依赖那个被隐藏的 ref。 */
      this.scrollContent(
        -(document.documentElement.scrollTop || document.body.scrollTop),
        interval
      );
    },
    toBottom(interval) {
      /* 和 toTop 同一个坑：原来 jump(this.$refs.bottom)，而 $refs.bottom
         指向的元素在当前布局下没有可滚动的几何信息，实测点了完全不动
         （scrollY 一直是 0，页面 maxY 是 3291）。
         改成按文档高度算一个位移交给 scrollContent。 */
      const doc = document.documentElement;
      const max =
        Math.max(doc.scrollHeight, document.body.scrollHeight) -
        window.innerHeight;
      const current = doc.scrollTop || document.body.scrollTop;
      const delta = Math.max(0, max - current);
      if (delta <= 0) return;
      this.scrollContent(delta, interval);
    },
    toNextChapter(onError) {
      if (
        !this.$store.getters.readingBook ||
        !this.$store.getters.readingBook.bookUrl ||
        !this.$store.getters.readingBook.catalog
      ) {
        onError && onError();
        return;
      }
      let index = this.$store.getters.readingBook.index;
      index++;
      if (
        typeof this.catalog[index] !== "undefined"
      ) {
        if (this.isScrollRead) {
          this.scrollStartChapterIndex = index;
          this.computeShowChapterList(true);
          return;
        }
        this.getContent(index);
      } else {
        onError && onError();
        this.$message.error("本章是最后一章");
      }
    },
    toLastChapter(onError) {
      if (
        !this.$store.getters.readingBook ||
        !this.$store.getters.readingBook.bookUrl ||
        !this.$store.getters.readingBook.catalog
      ) {
        onError && onError();
        return;
      }
      let index = this.$store.getters.readingBook.index;
      index--;
      if (
        typeof this.catalog[index] !== "undefined"
      ) {
        if (this.isScrollRead) {
          this.scrollStartChapterIndex = index;
          this.computeShowChapterList(true);
          return;
        }
        this.getContent(index);
      } else {
        this.$message.error("本章是第一章");
        onError && onError();
      }
    },
    toShelf() {
      this.$router.push("/");
    },
    onContentChange() {
      this.computePages();
    },
    computePages(cb) {
      if (!this.$refs.bookContentRef || !this.$refs.bookContentRef.$el) {
        setTimeout(() => {
          this.computePages(cb);
        }, 30);
        return;
      }
      if (this.isSlideRead) {
        if (this.isEpub) {
          this.totalPages = Math.ceil(
            this.$refs.bookContentRef.iframeSize.scrollWidth /
              (this.windowSize.width - this.slideDistance)
          );
        } else {
          this.totalPages = Math.ceil(
            this.$refs.bookContentRef.$el.scrollWidth /
              (this.windowSize.width - this.slideDistance)
          );
        }
      } else {
        let pageHeight = this.windowSize.height - this.scrollOffset;
        this.totalPages = Math.ceil(
          this.$refs.bookContentRef.$el.scrollHeight / pageHeight
        );
        if (!this.isScrollRead) {
          // 最后一页的填充高度，让"加载下一章"按钮出现在最后一页
          const paddingBottom =
            pageHeight * this.totalPages -
            this.$refs.bookContentRef.$el.scrollHeight -
            68;
          this.contentInnerStyle = { "padding-bottom": paddingBottom + "px" };
        }
      }
      if (this.showLastPage) {
        this.showPage(this.totalPages, 0);
        this.showLastPage = false;
      }
      this.$emit("afterComputePages");
      cb && cb();
    },
    nextPage(moveX) {
      if (!this.show) {
        return;
      }
      if (this.transforming) {
        return;
      }
      if (this.isSlideRead) {
        if (this.currentPage < this.totalPages) {
          if (typeof moveX === "undefined") {
            this.transformX =
              -(this.windowSize.width - this.slideDistance) * (this.currentPage - 1);
          }
          this.currentPage += 1;
          this.transforming = true;
          this.transform(
            typeof moveX === "undefined"
              ? -(this.windowSize.width - this.slideDistance)
              : moveX,
            this.animateMSTime
          );
        } else {
          this.toNextChapter(() => {
            if (typeof moveX !== "undefined") {
              // 没有下一章，但是已经做了动画，恢复
              this.showPage(this.currentPage, 0);
            }
          });
        }
      } else {
        if (this.nearBottom(10)) {
          this.currentPage = 1;
          this.toNextChapter();
        } else {
          this.currentPage += 1;
          const moveY = this.windowSize.height - this.scrollOffset;
          this.transforming = true;
          this.scrollContent(moveY, this.animateMSTime);
        }
      }
    },
    prevPage(moveX) {
      if (!this.show) {
        return;
      }
      if (this.transforming) {
        return;
      }
      if (this.isSlideRead) {
        if (this.currentPage > 1) {
          if (typeof moveX === "undefined") {
            this.transformX =
              -(this.windowSize.width - this.slideDistance) * (this.currentPage - 1);
          }
          this.currentPage -= 1;
          this.transforming = true;
          this.transform(
            typeof moveX === "undefined"
              ? this.windowSize.width - this.slideDistance
              : moveX,
            this.animateMSTime
          );
        } else {
          this.onNextContentPagesInit(() => {
            this.showPage(this.totalPages, 0);
          });
          this.toLastChapter(() => {
            if (typeof moveX !== "undefined") {
              // 没有上一章，但是已经做了动画，恢复
              this.showPage(this.currentPage, 0);
            }
          });
        }
      } else {
        if (
          (document.documentElement.scrollTop || document.body.scrollTop) > 0
        ) {
          this.currentPage -= 1;
          const moveY = -this.windowSize.height + this.scrollOffset;
          this.transforming = true;
          this.scrollContent(moveY, this.animateMSTime);
        } else {
          this.currentPage = 1;
          this.onNextContentPagesInit(() => {
            this.showPage(this.totalPages, 0);
          });
          this.toLastChapter();
        }
      }
    },
    showPage(page, duration) {
      if (!this.show) {
        return;
      }
      /*
       * 页码要夹在 [1, totalPages] 之间，并且拒绝非有限值。
       *
       * 原来只有 `Math.min(page, this.totalPages)`：
       *   - totalPages === 0（内容还没渲染时 scrollHeight 是 0，
       *     Math.ceil(0 / pageHeight) 就是 0）→ currentPage 被压成 **0**，
       *     之后 (0-1)*高度 算出来是负数，页面滚到顶上方；下次再算
       *     Math.min(0, 8) 仍然是 0 —— **卡住出不来**，界面上显示「第0/0页」
       *   - totalPages 不是数字时 → Math.min 得到 **NaN**，整个阅读位置就废了
       *
       * 实测：totalPages=0 时点 showPage(3) → currentPage 0；
       *       totalPages=undefined → currentPage NaN。
       */
      const total = Number(this.totalPages);
      if (!Number.isFinite(total) || total < 1) {
        return; // 还没算好页面，不做移动，等下一次 computePages
      }
      const target = Number(page);
      const safe = Number.isFinite(target) ? Math.round(target) : 1;
      this.currentPage = Math.max(1, Math.min(safe, total));
      if (this.isSlideRead) {
        const moveX =
          -(this.windowSize.width - this.slideDistance) * (this.currentPage - 1) -
          this.transformX;
        this.transform(
          moveX,
          typeof duration === "undefined" ? this.animateMSTime : duration
        );
      } else {
        const moveY =
          (this.windowSize.height - 10) * (this.currentPage - 1) -
          (document.documentElement.scrollTop || document.body.scrollTop);
        this.scrollContent(
          moveY,
          typeof duration === "undefined" ? this.animateMSTime : duration
        );
      }
    },
    transform(moveX, duration, reset) {
      if (reset) {
        this.transformX = 0;
      }
      const onEnd = () => {
        if (this.isEpub) {
          if (this.$refs.bookContentRef) {
            this.$refs.bookContentRef.transformX(this.transformX + moveX);
          }
        } else {
          this.contentStyle = {
            transform: `translateX(${this.transformX + moveX}px)`
          };
        }
        this.transformX += moveX;
        this.transforming = false;
        // 保存进度
        setTimeout(this.saveReadingPosition, duration);
      };
      if (!duration) {
        onEnd();
        return;
      }
      const timing = Animate.Utils.makeEaseInOut(
        Animate.Timings.power.bind(null, 3)
      );

      new Animate({
        duration: duration || 500,
        timing: timing,
        draw: progress => {
          if (this.isEpub) {
            if (this.$refs.bookContentRef) {
              this.$refs.bookContentRef.transformX(this.transformX + moveX * progress);
            }
          } else {
            this.contentStyle = {
              transform: `translateX(${this.transformX + moveX * progress}px)`
            };
          }
        },
        onEnd
      });
    },
    scrollContent(moveY, duration, isAccurate) {
      const lastScrollTop = isAccurate
        ? 0
        : document.documentElement.scrollTop || document.body.scrollTop;
      const onEnd = () => {
        document.documentElement.scrollTop = lastScrollTop + moveY;
        document.body.scrollTop = lastScrollTop + moveY;
        this.transforming = false;
        // 保存进度
        setTimeout(this.saveReadingPosition, duration);
      };
      if (!duration) {
        onEnd();
        return;
      }
      const timing = Animate.Utils.makeEaseInOut(
        Animate.Timings.power.bind(null, 3)
      );

      new Animate({
        duration: duration || 500,
        timing: timing,
        draw: progress => {
          document.documentElement.scrollTop = lastScrollTop + moveY * progress;
          document.body.scrollTop = lastScrollTop + moveY * progress;
        },
        onEnd
      });
    },
    nearBottom(distance) {
      // 与 JAR 全局 mixin 中的 nearBottom 一致
      return (
        document.documentElement.clientHeight +
          (document.documentElement.scrollTop || document.body.scrollTop) >=
        document.documentElement.scrollHeight - distance
      );
    },
    handlerClick(e) {
      if (this.isEpub) {
        return;
      }
      if (!this.lastTouch && !this.ignoreNextClick) {
        this.eventHandler(e);
      }
      this.ignoreNextClick = false;
    },
    handleTouchStart(e) {
      this.lastSelection = this.checkSelection();
      if (this.lastSelection) {
        return;
      }
      if (this.isAudio || this.isVideo) {
        return;
      }
      this.lastTouch = false;
      this.lastMoveX = false;
      if (e.touches && e.touches[0]) {
        this.lastTouch = e.touches[0];
      }
    },
    handleTouchMove(e) {
      if (this.checkSelection()) {
        return;
      }
      if (e.touches && e.touches[0] && this.lastTouch) {
        this.lastMoveY = e.touches[0].clientY - this.lastTouch.clientY;
        if (this.isSlideRead) {
          e.preventDefault && e.preventDefault();
          e.stopPropagation && e.stopPropagation();
          const moveX = e.touches[0].clientX - this.lastTouch.clientX;
          if (this.isEpub) {
            if (this.$refs.bookContentRef) {
              this.$refs.bookContentRef.transformX(this.transformX + moveX);
            }
          } else {
            this.contentStyle = {
              transform: `translateX(${this.transformX + moveX}px)`
            };
          }
          this.lastMoveX = moveX;
        }
      }
    },
    handleTouchEnd() {
      if (this.checkSelection(true)) {
        return;
      }
      if (this.lastSelection) {
        setTimeout(() => {
          this.showTextFilterPrompt(this.lastSelection);
          this.lastSelection = false;
        }, 200);
        return;
      }
      if (this.lastMoveX) {
        this.transformX += this.lastMoveX;
        if (this.lastMoveX > 0) {
          // 上一页
          this.prevPage(this.windowSize.width - this.slideDistance - this.lastMoveX);
        } else {
          // 下一页
          this.nextPage(
            -(this.windowSize.width - this.slideDistance) - this.lastMoveX
          );
        }
      } else if (Math.abs(this.lastMoveY) <= 3 && this.lastTouch) {
        if (!this.isEpub) {
          this.eventHandler(this.lastTouch);
        }
      }
      setTimeout(() => {
        this.lastTouch = false;
        this.lastMoveX = false;
        this.lastMoveY = false;
      }, 300);
    },
    epubTouch(data) {
      switch (data.event) {
        case "touchstart":
          this.handleTouchStart(data.data);
          break;
        case "touchmove":
          this.handleTouchMove(data.data);
          break;
        default:
          this.handleTouchEnd();
      }
    },
    epubClickHash(rect) {
      if (this.isSlideRead) {
        if (typeof rect.left !== "undefined") {
          this.showPage(
            this.currentPage +
              Math.round(rect.left / (this.windowSize.width - this.slideDistance)) +
              (rect.left > 0 ? 1 : 0),
            0
          );
        }
      } else if (typeof rect.top !== "undefined") {
        this.scrollContent(
          rect.top -
            (this.$store.state.miniInterface
              ? this.getFirstParagraphPos().bottom
              : 0) -
            (window.webAppDistance | 0) -
            (this.$store.state.safeArea.top | 0),
          0,
          true
        );
      }
    },
    epubLocationChangeHandler(url) {
      function getPathname(path) {
        const a = document.createElement("a");
        a.href = path;
        return decodeURIComponent(a.pathname);
      }
      url = getPathname(url);
      // 判断是否跳转了其他章节
      const currentChapter = this.catalog[this.chapterIndex];
      if (currentChapter) {
        const chapterPrefix = this.content.replace(currentChapter.url, "");
        const iframeUrlPath = url.replace(chapterPrefix, "");
        let newChapterIndex = -1;
        for (let i = 0; i < this.catalog.length; i++) {
          if (this.catalog[i].url === iframeUrlPath) {
            newChapterIndex = i;
            break;
          }
        }
        if (newChapterIndex >= 0) {
          let book = { ...this.$store.getters.readingBook };
          book.index = newChapterIndex;
          this.$store.commit("setReadingBook", book);
          this.title = this.catalog[
            newChapterIndex
          ].title;
        }
      }
    },
    eventHandler(point) {
      if (this.checkSelection(true)) {
        // 选择文本
        this.ignoreNextClick = true;
        return;
      }
      if (
        this.popBookSourceVisible ||
        this.popBookShelfVisible ||
        this.popCataVisible ||
        this.readSettingsVisible
      ) {
        if (this.isEpub) {
          this.popBookSourceVisible = false;
          this.popBookShelfVisible = false;
          this.popCataVisible = false;
          this.readSettingsVisible = false;
        }
        return;
      }
      if (this.isAudio) {
        // 音频
        // 点击中部区域显示菜单
        if (!this.showReadBar) {
          this.showToolBar = !this.showToolBar;
        }
        return;
      }
      if (this.autoReading) {
        this.showToolBar = !this.showToolBar;
        return;
      }
      if (this.isEditContent) {
        this.showToolBar = !this.showToolBar;
        return;
      }
      // 根据点击位置判断操作
      const midX = this.windowSize.width / 2;
      const midY = this.windowSize.height / 2;
      const zoneWidth = this.windowSize.width * 0.2;
      const zoneHeight = this.windowSize.height * 0.2;
      if (this.isEpub && this.config.epubMode === "iframe") {
        point.clientY =
          point.clientY +
          45 -
          (document.documentElement.scrollTop || document.body.scrollTop);
      }
      if (
        Math.abs(point.clientY - midY) <= zoneHeight &&
        Math.abs(point.clientX - midX) <= zoneWidth
      ) {
        // 点击中部区域显示菜单
        if (!this.showReadBar) {
          this.showToolBar = !this.showToolBar;
        }
      } else {
        if (this.isVideo) {
          return;
        }
        if (this.$store.getters.config.clickMethod === "下一页") {
          // 全屏点击下一页
          this.showToolBar = false;
          this.nextPage();
          return;
        }
        if (this.$store.getters.config.clickMethod === "不翻页") {
          // 全屏点击不翻页
          this.showToolBar = !this.showToolBar;
          return;
        }
        if (this.$store.getters.config.clickMethod === "固定模式") {
          // 固定模式：上半部/左半部区域翻上一页，下半部/右半部区域翻下一页
          if (
            point.clientY < midY - zoneHeight ||
            (point.clientY > midY - zoneHeight && point.clientX < midX - zoneWidth)
          ) {
            this.showToolBar = false;
            this.prevPage();
          } else if (
            point.clientY > midY + zoneHeight ||
            (point.clientY < midY + zoneHeight && point.clientX > midX + zoneWidth)
          ) {
            this.showToolBar = false;
            this.nextPage();
          }
        } else if (this.isSlideRead) {
          if (point.clientX > midX) {
            // 点击右侧，下一页
            this.showToolBar = false;
            this.nextPage();
          } else if (point.clientX < midX) {
            // 点击左侧，上一页
            this.showToolBar = false;
            this.prevPage();
          }
        } else {
          if (point.clientY > midY) {
            // 点击下部，下一页
            this.showToolBar = false;
            this.nextPage();
          } else if (point.clientY < midY) {
            // 点击上部，上一页
            this.showToolBar = false;
            this.prevPage();
          }
        }
      }
    },
    keydownHandler(event, force) {
      if (
        this.popBookSourceVisible ||
        this.popBookShelfVisible ||
        this.popCataVisible ||
        this.readSettingsVisible ||
        this.showTextFilterPrompting
      ) {
        return;
      }
      if (!force && document.activeElement !== document.body) {
        return;
      }
      if (this.isAudio || this.isVideo) {
        return;
      }
      const keyCodeMap = {
        37: "ArrowLeft",
        38: "ArrowUp",
        39: "ArrowRight",
        40: "ArrowDown",
        27: "Escape",
        32: "Space",
        33: "PageUp",
        34: "PageDown",
        35: "End",
        36: "Home"
      };
      const eventKey =
        event.code === "Space" ? "Space" : event.key || keyCodeMap[event.keyCode];
      if (this.config.quickKeyMode !== "自定义") {
        switch (eventKey) {
          case "ArrowLeft":
            event.preventDefault && event.preventDefault();
            event.stopPropagation && event.stopPropagation();
            this.showToolBar = false;
            if (this.isSlideRead) {
              this.prevPage();
            } else {
              this.toLastChapter();
            }
            break;
          case "ArrowRight":
            event.preventDefault && event.preventDefault();
            event.stopPropagation && event.stopPropagation();
            this.showToolBar = false;
            if (this.isSlideRead) {
              this.nextPage();
            } else {
              this.toNextChapter();
            }
            break;
          case "ArrowUp":
          case "PageUp":
            if (this.isSlideRead || eventKey === "PageUp") {
              event.preventDefault && event.preventDefault();
              event.stopPropagation && event.stopPropagation();
              this.showToolBar = false;
              this.prevPage();
            }
            break;
          case "ArrowDown":
          case "PageDown":
            if (this.isSlideRead || eventKey === "PageDown") {
              event.preventDefault && event.preventDefault();
              event.stopPropagation && event.stopPropagation();
              this.showToolBar = false;
              this.nextPage();
            } else if (!this.isSlideRead && this.nearBottom(10)) {
              this.currentPage = 1;
              this.toNextChapter();
            }
            break;
          case "Escape":
            this.toShelf();
            break;
          case "Home":
            event.preventDefault && event.preventDefault();
            event.stopPropagation && event.stopPropagation();
            this.showToolBar = false;
            this.showPage(0, 0);
            break;
          case "End":
            event.preventDefault && event.preventDefault();
            event.stopPropagation && event.stopPropagation();
            this.showToolBar = false;
            this.showPage(this.totalPages, 0);
            break;
          case "Space":
            if (!this.isSlideRead) {
              event.preventDefault && event.preventDefault();
              event.stopPropagation && event.stopPropagation();
              this.showToolBar = false;
              if (this.nearBottom(10)) {
                this.currentPage = 1;
                this.toNextChapter();
              } else {
                this.scrollContent(this.windowSize.height / 2, this.animateMSTime);
              }
            }
            break;
        }
      } else {
        this.quickKeyHandle(eventKey, event);
      }
    },
    quickKeyHandle(key, event) {
      if (!this.config.quickKey || !this.config.quickKey[key]) {
        return;
      }
      const option = this.config.quickKey[key];
      switch (option) {
        case "上一页":
          event.preventDefault && event.preventDefault();
          event.stopPropagation && event.stopPropagation();
          this.showToolBar = false;
          this.prevPage();
          break;
        case "下一页":
          event.preventDefault && event.preventDefault();
          event.stopPropagation && event.stopPropagation();
          this.showToolBar = false;
          this.nextPage();
          break;
        case "上半页":
          if (!this.isSlideRead) {
            event.preventDefault && event.preventDefault();
            event.stopPropagation && event.stopPropagation();
            this.showToolBar = false;
            if (this.nearBottom(10)) {
              this.toLastChapter();
            } else {
              this.scrollContent(-this.windowSize.height / 2, this.animateMSTime);
            }
          }
          break;
        case "下半页":
          if (!this.isSlideRead) {
            event.preventDefault && event.preventDefault();
            event.stopPropagation && event.stopPropagation();
            this.showToolBar = false;
            if (this.nearBottom(10)) {
              this.currentPage = 1;
              this.toNextChapter();
            } else {
              this.scrollContent(this.windowSize.height / 2, this.animateMSTime);
            }
          }
          break;
        case "上一章":
          event.preventDefault && event.preventDefault();
          event.stopPropagation && event.stopPropagation();
          this.toLastChapter();
          break;
        case "下一章":
          event.preventDefault && event.preventDefault();
          event.stopPropagation && event.stopPropagation();
          this.currentPage = 1;
          this.toNextChapter();
          break;
        case "返回":
          this.toShelf();
          break;
        case "首页":
          event.preventDefault && event.preventDefault();
          event.stopPropagation && event.stopPropagation();
          this.showToolBar = false;
          this.showPage(0, 0);
          break;
        case "尾页":
          event.preventDefault && event.preventDefault();
          event.stopPropagation && event.stopPropagation();
          this.showToolBar = false;
          this.showPage(this.totalPages, 0);
          break;
        default:
          break;
      }
    },
    formatProgressTip(value) {
      return `第 ${value || this.progressValue}/${this.totalPages} 页`;
    },
    formatTime() {
      const now = new Date();
      const pad = v => (v >= 10 ? "" + v : "0" + v);
      this.timeStr = pad(now.getHours()) + ":" + pad(now.getMinutes());
    },
    checkSelection(show) {
      let text = "";
      if (this.isEpubIframe) {
        // epub iframe 模式，从 iframe 内部获取选中文本
        if (
          this.$refs.bookContentRef &&
          this.$refs.bookContentRef.$el &&
          this.$refs.bookContentRef.$el.contentWindow &&
          this.$refs.bookContentRef.$el.contentWindow.getSelection
        ) {
          text = this.$refs.bookContentRef.$el.contentWindow
            .getSelection()
            .toString();
        } else if (
          this.$refs.bookContentRef &&
          this.$refs.bookContentRef.$el &&
          this.$refs.bookContentRef.$el.contentWindow &&
          this.$refs.bookContentRef.$el.contentWindow.document &&
          this.$refs.bookContentRef.$el.contentWindow.document.selection &&
          this.$refs.bookContentRef.$el.contentWindow.document.selection.type !=
            "Control"
        ) {
          text = this.$refs.bookContentRef.$el.contentWindow.document.selection.createRange().text;
        }
      } else {
        if (window.getSelection) {
          text = window.getSelection().toString();
        } else if (document.selection && document.selection.type != "Control") {
          text = document.selection.createRange().text;
        }
      }
      if (text && show) {
        setTimeout(() => {
          if (
            this.$store.getters.config.selectionAction === "过滤弹窗" ||
            this.$store.getters.config.selectionAction === "操作弹窗"
          ) {
            this.showTextOperate(text);
          }
        }, 200);
      }
      return text;
    },
    async showTextOperate(text) {
      if (this.isEditContent) {
        return;
      }
      /*
       * 两个按钮都是「动作」：加过滤规则 / 加书签。
       * 但它们之外**没有「什么都不做」的可见按钮** —— 只有右上角的 ×，
       * 而且原来 closeOnPressEscape: false，**Esc 也关不掉**。
       * 选错字了只能去找那个小 ×。
       *
       * 改：允许 Esc 关闭（等价于什么都不做），文案里写明这一点。
       */
      const preview = String(text || "").replace(/\s+/g, " ").slice(0, 24);
      const res = await this.$confirm(
        `选中的是「${preview}」。要加到过滤规则，还是存成书签？\n按 Esc 或点右上角 × 什么都不做。`,
        "处理选中的文字",
        {
          confirmButtonText: "添加过滤规则",
          cancelButtonText: "添加书签",
          type: "warning",
          closeOnClickModal: false,
          closeOnPressEscape: true,
          distinguishCancelAndClose: true
        }
      ).catch(action => {
        return action === "close" ? "close" : false;
      });
      if (res === "close") {
        return;
      }
      if (res) {
        return this.showTextFilterPrompt(text);
      } else {
        return this.showAddBookmark(text);
      }
    },
    async showTextFilterPrompt(text) {
      if (this.showTextFilterPrompting) {
        return;
      }
      if (!text.replace(/^\s+/, "").replace(/\s+$/, "")) {
        return;
      }

      const replaceRule = Object.assign({}, defaultReplaceRule, {
        name: "文本替换",
        pattern: text,
        replacement: "",
        isRegex: false,
        isEnabled: true,
        scope:
          this.$store.getters.readingBook.name +
          ";" +
          this.$store.getters.readingBook.bookUrl
      });
      this.showTextFilterPrompting = true;
      eventBus.$emit("showReplaceRuleForm", replaceRule, true, () => {
        this.showTextFilterPrompting = false;
      });
    },
    async showAddBookmark(text) {
      if (this.showAddBookmarking) {
        return;
      }
      let pureText = text.replace(/^\s+/, "").replace(/\s+$/, "");
      const paragraph = this.getContentMatchParagraph(pureText, 1, 0.7);
      if (!paragraph) {
        this.$message.error("选择1-2段整段文字才能定位段落");
        return;
      }
      const paragraphLength = 5;
      const paragraphTextLength = 150;
      const paragraphList = [paragraph];
      let bookText = paragraph.innerText + "\n";
      if (
        paragraphList.length < paragraphLength &&
        bookText.length < paragraphTextLength
      ) {
        // 补全内容
        let paragraphIndex = -1;
        const list = this.getContentParagraphList();
        for (let i = 0; i < list.length; i++) {
          if (paragraphIndex > 0 && i > paragraphIndex) {
            paragraphList.push(list[i]);
            bookText += list[i].innerText + "\n";
            if (
              paragraphList.length >= paragraphLength ||
              bookText.length >= paragraphTextLength
            ) {
              break;
            }
          } else if (paragraphList[paragraphList.length - 1] === list[i]) {
            paragraphIndex = i;
          }
        }
      }
      this.showAddBookmarkForm(bookText);
    },
    addBookmark() {
      // 从当前段落开始取 5 段内容
      const current = this.getCurrentParagraph();
      const list = this.getContentParagraphList();
      let bookText = "";
      let paragraphIndex = -1;
      for (let i = 0; i < list.length; i++) {
        if (current === list[i]) {
          paragraphIndex = i;
        }
        if (paragraphIndex >= 0 && i >= paragraphIndex) {
          bookText += list[i].innerText + "\n";
          if (i >= paragraphIndex + 5) {
            break;
          }
        }
      }
      this.showAddBookmarkForm(bookText);
    },
    showAddBookmarkForm(bookText) {
      bookText = bookText.replace(/\\n*$/, "");
      const bookmark = Object.assign({}, defaultBookmark, {
        bookName: this.$store.getters.readingBook.name,
        bookAuthor: this.$store.getters.readingBook.author,
        chapterIndex: this.chapterIndex,
        chapterPos: this.currentPage,
        chapterName: this.title,
        bookText: bookText,
        content: ""
      });
      this.showAddBookmarking = true;
      eventBus.$emit("showBookmarkForm", bookmark, true, () => {
        this.showAddBookmarking = false;
      });
    },
    toogleNight() {
      if (this.isNight) {
        this.$store.commit("setNightTheme", false);
      } else {
        this.$store.commit("setNightTheme", true);
      }
    },
    fetchVoiceList() {
      this.localVoiceList = window.speechSynthesis.getVoices().sort((a, b) => {
        if (a.lang.startsWith("zh-") && b.lang.startsWith("zh-")) {
          return a.lang > b.lang ? 1 : a.lang < b.lang ? -1 : 0;
        } else if (a.lang.startsWith("zh-")) {
          return -1;
        } else if (b.lang.startsWith("zh-")) {
          return 1;
        }
        return a.lang > b.lang ? 1 : a.lang < b.lang ? -1 : 0;
      });
      /* 首次使用（从没存过语音）时 voiceName 是空串，而 startSpeech()
         在 !voiceName 时会直接 return —— 点播放毫无反应，也不给任何提示。
         排序已经把中文排在最前，这里默认选第一个。 */
      if (!this.voiceName && this.localVoiceList.length) {
        this.voiceName = this.localVoiceList[0].name;
      }
    },
    changeSpeechRate(rate) {
      this.speechRate = rate;
    },
    changeSpeechPitch(pitch) {
      this.speechPitch = pitch;
    },
    changeSpeechMinutes(minute) {
      this.speechMinutes = minute;
      if (minute) {
        this.speechEndTime = new Date().getTime() + minute * 60 * 1000;
      } else {
        this.speechEndTime = 0;
      }
    },
    showHttpTTSDialog() {
      eventBus.$emit("showHttpTTSDialog");
    },
    startSpeech() {
      if (this.error) {
        return;
      }
      /* 挂载时改成空闲加载语音列表了，用户可能在这之前就点了播放。
         这里兜底再取一次，避免「明明有语音却说没有」。 */
      if (!this.voiceName && this.ttsType === "local" && !this.localVoiceList.length) {
        if (window.speechSynthesis && window.speechSynthesis.getVoices) {
          this.fetchVoiceList();
        }
      }
      if (!this.voiceName) {
        /* 原来这里直接 return，用户点播放毫无反应也不知道为什么。
           区分「没有可用语音」和「没选语音」两种情况给提示。 */
        if (this.ttsType === "local" && !this.localVoiceList.length) {
          this.$message.error("当前浏览器没有可用的朗读语音");
        } else {
          this.$message.info("请先选择朗读语音");
        }
        return;
      }
      if (window.speechSynthesis && window.speechSynthesis.speaking) {
        try {
          window.speechSynthesis.cancel();
        } catch (error) {
          // 浏览器实现可能在取消时抛错
        }
      }
      if (this.speechEndTime > 0 && new Date().getTime() > this.speechEndTime) {
        this.$message.info("定时关闭朗读");
        this.speechEndTime = 0;
        return;
      }
      if (this.ttsType !== "local") {
        return this.speechCurrentByTTS();
      }
      if (!window.speechSynthesis) {
        return;
      }
      this.speechCurrent();
    },
    async speechCurrentByTTS() {
      const paragraph = this.getCurrentParagraph();
      if (!paragraph) {
        this.speechNext();
        return;
      }
      let text = paragraph.innerText;
      if (isOnlyWhitespace(text)) {
        setTimeout(() => this.speechNext(), 300);
        return;
      }
      text = stripWhitespace(text);
      if (!text) {
        this.speechNext();
        return;
      }
      const { config, cacheKey } = this.getTTSConfig(text);
      this.currentTTSCacheKey = cacheKey;
      let src = this.api + "/book/tts?" + this.serializeTTSConfig(config);
      if (this.cacheTTSAudio) {
        src = (await this.getCachedTTSAudioURL(cacheKey)) || src;
      }
      if (this.$refs.ttsAudio) {
        this.$refs.ttsAudio.src = src;
        this.$refs.ttsAudio.load();
        this.$refs.ttsAudio.play().catch(() => {});
      }
      this.showParagraph(paragraph, true);
      paragraph.className = "reading";
    },
    serializeTTSConfig(config) {
      return Object.keys(config)
        .map(
          key =>
            encodeURIComponent(key) +
            "=" +
            encodeURIComponent(config[key] == null ? "" : config[key])
        )
        .join("&");
    },
    getTTSConfig(text) {
      let pitch = this.speechPitch;
      let rate = this.speechRate;
      if (this.ttsType === "textToSpeechCn") {
        pitch = parseInt(50 * (pitch - 1));
        rate = parseInt(200 * (rate - 1));
      } else if (this.ttsType === "edge") {
        pitch = parseInt(50 * (pitch - 1));
      }
      const config = {
        text,
        type: this.ttsType,
        voice: this.voiceName,
        pitch: "" + pitch,
        rate: "" + rate,
        accessToken: this.$store.state.token
      };
      const book = this.$store.getters.readingBook || {};
      const cacheText =
        "" + text + config.type + config.voice + config.pitch + config.rate;
      return {
        config,
        cacheKey:
          "localCache@ttsData@" +
          book.name +
          "_" +
          book.author +
          "@" +
          cacheText.MD5(32)
      };
    },
    onTTSAudioPlay() {
      this.speechSpeaking = true;
      this.skipAutoNext = false;
      if (this.cacheTTSAudio) {
        this.cacheNextParagraphTTSAudio(1);
        this.cacheNextParagraphTTSAudio(2);
        this.cacheNextParagraphTTSAudio(3);
      }
    },
    onTTSAudioPause() {
      this.speechSpeaking = false;
      this.skipAutoNext = false;
    },
    onTTSAudioEnded() {
      if (this.currentTTSCacheKey) {
        window.$cacheStorage
          .removeItem(this.currentTTSCacheKey)
          .catch(() => {});
      }
      if (this.skipAutoNext) {
        this.skipAutoNext = false;
        this.speechSpeaking = false;
      } else {
        this.speechNext();
      }
    },
    onTTSAudioError(event) {
      /*
       * 原来这里判断 `event.error || event.name` —— 但媒体元素的 error 事件上
       * 这两个都是 undefined，真正的错误码在 event.target.error.code（MediaError）。
       * 所以条件永远不成立，用户什么都看不到。
       *
       * 实测触发场景：后端 TTS 接口回 200 但 0 字节（Edge TTS 的 WebSocket
       * 被 403 拒了），前端拿到空音频，既不出声也不报错 —— 用户只会以为
       * 「点了没反应」。
       */
      const mediaError =
        (event && event.target && event.target.error) ||
        (event && event.error) ||
        null;
      const codeText = {
        1: "音频加载被中断",
        2: "网络错误，没拿到音频数据",
        3: "音频解码失败",
        4: "格式不支持，或后端返回了空音频"
      };
      const reason = mediaError
        ? codeText[mediaError.code] || "音频错误（码 " + mediaError.code + "）"
        : "音频加载失败";
      if (this.speechSpeaking) {
        this.speechSpeaking = false;
      }
      if (this.ttsType !== "local") {
        this.$retryableError(
          "朗读失败",
          reason + "。可以换「浏览器」朗读方式，或稍后重试",
          () => this.startSpeech()
        );
      }
    },
    async getCachedTTSAudioURL(cacheKey) {
      try {
        const base64 = await window.$cacheStorage.getItem(cacheKey).catch(() => {
          return false;
        });
        if (!base64) {
          return null;
        }
        return this.base64ToBlob(base64, "audio/mpeg");
      } catch (error) {
        return null;
      }
    },
    async cacheNextParagraphTTSAudio(distance) {
      const paragraph = this.getNextParagraph(distance);
      if (!paragraph) {
        return;
      }
      let text = paragraph.innerText;
      if (isOnlyWhitespace(text)) {
        return this.cacheNextParagraphTTSAudio(distance + 1);
      }
      text = stripWhitespace(text);
      if (!text) {
        return this.cacheNextParagraphTTSAudio(distance + 1);
      }
      const { config, cacheKey } = this.getTTSConfig(text);
      try {
        if (await window.$cacheStorage.getItem(cacheKey)) {
          return;
        }
        await Axios.post(
          this.api + "/book/tts",
          { ...config, base64: "1" },
          { silent: true }
        ).then(res => {
          if (res.data && res.data.isSuccess && res.data.data) {
            return window.$cacheStorage
              .setItem(cacheKey, res.data.data)
              .catch(() => {});
          }
          return null;
        });
      } catch (error) {
        // 预缓存失败不影响当前朗读
      }
    },
    async base64ToBlob(base64, type) {
      const binary = window.atob(base64);
      const bytes = new Uint8Array(binary.length);
      for (let i = 0; i < binary.length; i++) {
        bytes[i] = binary.charCodeAt(i);
      }
      const blob = new Blob([bytes], { type });
      // iPhone/iPad 上 createObjectURL 无法用于 audio 播放，退回 dataURL
      if (
        window.navigator.userAgent.indexOf("iPhone") >= 0 ||
        window.navigator.userAgent.indexOf("iPad") >= 0
      ) {
        return new Promise((resolve, reject) => {
          const reader = new FileReader();
          reader.onload = () => resolve(reader.result);
          reader.onerror = reject;
          reader.readAsDataURL(blob);
        });
      }
      return window.URL.createObjectURL(blob);
    },
    speechCurrent() {
      if (!window.speechSynthesis) {
        return;
      }
      const voice = this.voiceList.find(v => v.name === this.voiceName);
      if (!voice) {
        return;
      }
      const paragraph = this.getCurrentParagraph();
      if (!paragraph) {
        this.speechNext();
        return;
      }
      const text = stripWhitespace(paragraph.innerText);
      if (!text) {
        this.speechNext();
        return;
      }
      if (window.speechSynthesis.speaking) {
        try {
          window.speechSynthesis.cancel();
        } catch (error) {
          // 浏览器实现可能在取消时抛错
        }
      }

      this.utterance = new SpeechSynthesisUtterance(text);

      this.utterance.onstart = () => {
        this.speechSpeaking = true;
        this.skipAutoNext = false;
      };
      this.utterance.onend = () => {
        // 下一段
        if (!this.skipAutoNext) {
          this.speechNext();
        } else {
          this.skipAutoNext = false;
          this.speechSpeaking = false;
        }
      };
      this.utterance.onerror = event => {
        if (
          event.error !== "canceled" &&
          event.error !== "interrupted" &&
          (event.error || event.name)
        ) {
          this.$message.error(
            `朗读错误:  ${event.type || ""}  ${event.error ||
              event.name ||
              event.toString()}`
          );
        }
        setTimeout(() => {
          this.speechSpeaking = window.speechSynthesis.speaking || false;
        }, 200);
      };
      this.utterance.voice = voice;
      this.utterance.pitch = this.speechPitch;
      this.utterance.rate = this.speechRate;

      this.showParagraph(paragraph, true);
      paragraph.className = "reading";
      this.speechSpeaking = true;
      window.speechSynthesis.speak(this.utterance);
    },
    stopSpeech(clearCurrent) {
      try {
        this.skipAutoNext = true;
        if (this.ttsType === "local") {
          window.speechSynthesis.cancel();
        } else if (this.$refs.ttsAudio) {
          this.$refs.ttsAudio.pause();
        }
        if (clearCurrent) {
          const current = this.getCurrentParagraph();
          if (current) {
            current.className = "";
          }
        }
      } catch (error) {
        //
      }
    },
    restartSpeech() {
      this.stopSpeech();
      setTimeout(() => {
        this.startSpeech();
      }, 100);
    },
    toggleSpeech() {
      this.speechSpeaking ? this.stopSpeech(true) : this.startSpeech();
    },
    speechPrev() {
      if (
        this.speechSpeaking ||
        (window.speechSynthesis && window.speechSynthesis.speaking)
      ) {
        this.stopSpeech();
      }
      const current = this.getCurrentParagraph();
      const prev = this.getPrevParagraph(1);
      if (prev) {
        this.showParagraph(prev, true);
        current && (current.className = "");
        prev.className = "reading";
        this.startSpeech();
      } else {
        // 上一章
        this.onNextContentRendered(() => {
          setTimeout(() => {
            this.startSpeech();
          }, 100);
        });
        this.toLastChapter();
      }
    },
    speechNext() {
      if (
        this.speechSpeaking ||
        (window.speechSynthesis && window.speechSynthesis.speaking)
      ) {
        this.stopSpeech();
      }
      const current = this.getCurrentParagraph();
      const next = this.getNextParagraph(1);
      if (next) {
        this.showParagraph(next, true);
        current && (current.className = "");
        next.className = "reading";
        this.startSpeech();
      } else {
        // 下一章
        this.onNextContentRendered(() => {
          setTimeout(() => {
            this.startSpeech();
          }, 100);
        });
        this.toNextChapter();
      }
    },
    getCurrentParagraph() {
      if (!this.$refs.bookContentRef || !this.$refs.bookContentRef.$el) {
        return null;
      }
      const readingEle = this.getContentParagraphContainer().querySelectorAll(
        ".reading"
      );
      let currentParagraph = null;
      if (!readingEle.length) {
        // 没有正在读的段落，遍历找到当前页面的第一段
        const list = this.getContentParagraphList();
        for (let i = 0; i < list.length; i++) {
          const elePos = list[i].getBoundingClientRect();
          if (this.isSlideRead) {
            // 段尾出现在视野里
            if (elePos.right > 0) {
              currentParagraph = list[i];
              break;
            }
          } else {
            // 段尾出现在视野里
            let bottom = elePos.bottom;
            if (this.isEpubIframe) {
              bottom -= document.documentElement.scrollTop || document.body.scrollTop;
            }
            if (
              bottom >
              50 +
                (window.webAppDistance | 0) +
                (this.$store.state.safeArea.top | 0)
            ) {
              currentParagraph = list[i];
              break;
            }
          }
        }
      } else {
        currentParagraph = readingEle[0];
      }
      return currentParagraph;
    },
    getPrevParagraph(distance) {
      distance = distance || 1;
      const current = this.getCurrentParagraph();
      if (
        !current ||
        !this.$refs.bookContentRef ||
        !this.$refs.bookContentRef.$el
      ) {
        return null;
      }
      const list = this.getContentParagraphList();
      for (let i = 0; i < list.length; i++) {
        if (i > 0 && current === list[i]) {
          return list[i - distance] || null;
        }
      }
      return null;
    },
    getNextParagraph(distance) {
      distance = distance || 1;
      const current = this.getCurrentParagraph();
      if (
        !current ||
        !this.$refs.bookContentRef ||
        !this.$refs.bookContentRef.$el
      ) {
        return null;
      }
      const list = this.getContentParagraphList();
      for (let i = 0; i < list.length; i++) {
        if (current === list[i]) {
          return list[i + distance] || null;
        }
      }
      return null;
    },
    exitRead() {
      const current = this.getCurrentParagraph();
      this.stopSpeech(true);
      this.showReadBar = false;
      this.showParagraph(current);
    },
    showParagraph(paragraph, scroll) {
      if (!paragraph) {
        return;
      }
      if (this.isSlideRead) {
        // 跳转位置
        this.$nextTick(() => {
          const pos = paragraph.getBoundingClientRect();
          if (pos.left > this.windowSize.width - this.slideDistance) {
            this.showPage(
              Math.round(pos.left / (this.windowSize.width - this.slideDistance)) + 1,
              0
            );
          }
        });
      } else if (scroll) {
        // 跳转位置
        this.$nextTick(() => {
          const pos = paragraph.getBoundingClientRect();
          let top = pos.top;
          if (this.isEpubIframe) {
            top -= document.documentElement.scrollTop || document.body.scrollTop;
          }
          this.scrollContent(
            top -
              (this.$store.state.miniInterface
                ? this.getFirstParagraphPos().bottom
                : 0) -
              (window.webAppDistance | 0) -
              (this.$store.state.safeArea.top | 0),
            0
          );
        });
      }
    },
    getFirstParagraphPos() {
      /* 旧实现在这里取 .top-bar 的位置。但 .top-bar 已经被新顶栏取代并
         设为 display:none —— 隐藏元素的 getBoundingClientRect 全是 0，
         mini 模式下书签定位会少掉一个顶栏高度。隐藏时回退到新的 .rbar。 */
      const el = this.$refs.top;
      const rect = el ? el.getBoundingClientRect() : null;
      if (rect && rect.height > 0) {
        return rect;
      }
      const rbar = this.$el ? this.$el.querySelector(".rbar") : null;
      if (rbar) {
        return rbar.getBoundingClientRect();
      }
      return rect || { top: 0, bottom: 0, left: 0, right: 0, width: 0, height: 0 };
    },
    captureScrollAnchor() {
      if (
        !this.isScrollRead ||
        !this.$refs.bookContentRef ||
        !this.$refs.bookContentRef.$el
      ) {
        return null;
      }
      const paragraph = this.getCurrentParagraph();
      if (!paragraph || !paragraph.dataset) {
        return null;
      }
      const chapter = this.findChapterElement(paragraph);
      if (
        !chapter ||
        !chapter.dataset ||
        typeof chapter.dataset.index === "undefined"
      ) {
        return null;
      }
      if (typeof paragraph.dataset.pos === "undefined") {
        return null;
      }
      return {
        chapterIndex: +chapter.dataset.index,
        paragraphPos: +paragraph.dataset.pos,
        offsetTop: paragraph.getBoundingClientRect().top
      };
    },
    restoreScrollAnchor(anchor) {
      if (
        !anchor ||
        !this.isScrollRead ||
        !this.$refs.bookContentRef ||
        !this.$refs.bookContentRef.$el
      ) {
        return;
      }
      const container = this.$refs.bookContentRef.$el;
      const chapter = container.querySelector(
        `.chapter-content[data-index="${anchor.chapterIndex}"]`
      );
      if (!chapter) {
        return;
      }
      const paragraph = chapter.querySelector(
        `[data-pos="${anchor.paragraphPos}"]`
      );
      if (!paragraph) {
        return;
      }
      const newTop = paragraph.getBoundingClientRect().top;
      const rawDelta = newTop - anchor.offsetTop;
      const scrollElement =
        document.scrollingElement || document.documentElement || document.body;
      const currentScroll =
        scrollElement.scrollTop ||
        document.documentElement.scrollTop ||
        document.body.scrollTop ||
        0;
      const viewportHeight =
        (window.visualViewport && window.visualViewport.height) ||
        window.innerHeight ||
        this.windowSize.height ||
        0;
      const maxScroll = Math.max(
        0,
        (scrollElement.scrollHeight ||
          document.documentElement.scrollHeight ||
          document.body.scrollHeight ||
          0) - viewportHeight
      );
      const clampedTarget = Math.max(
        0,
        Math.min(currentScroll + rawDelta, maxScroll)
      );
      const adjustment = clampedTarget - currentScroll;
      if (Math.abs(adjustment) > 1) {
        // Keep the paragraph the user is reading at the same viewport offset.
        this.scrollContent(adjustment, 0);
      }
    },
    findChapterElement(node) {
      let current = node;
      while (current && current !== this.$refs.bookContentRef.$el) {
        if (
          current.classList &&
          current.classList.contains("chapter-content")
        ) {
          return current;
        }
        current = current.parentNode;
      }
      return null;
    },
    scrollHandler() {
      const scrollTop =
        document.documentElement.scrollTop || document.body.scrollTop;
      if (!this.isSlideRead) {
        this.currentPage = Math.round(
          (scrollTop + this.windowSize.height) /
            (this.windowSize.height - this.scrollOffset)
        );
      }
      if (this.isScrollRead) {
        const lastScrollTop = this.lastScrollTop || 0;
        if (lastScrollTop > 0 && scrollTop == 0) {
          // 往上滚动到顶，不做处理
        } else if (
          scrollTop >
            document.documentElement.scrollHeight - 2 * this.windowSize.height && // 倒数第二页
          !this.preCaching &&
          this.startSavePosition
        ) {
          // 往下滚动到 倒数第二页
          this.preCaching = true;
          let nextIndex = this.chapterIndex + 1;
          if (this.showChapterList.length) {
            nextIndex =
              this.showChapterList[this.showChapterList.length - 1].index + 1;
          }
          this.showNextChapterSize = nextIndex - this.chapterIndex;
          this.loadShowChapter(nextIndex)
            .then(() => {
              this.computeShowChapterList();
              this.preCaching = false;
            })
            .catch(() => {
              this.preCaching = false;
            });
        }
      }
      this.lastScrollTop = scrollTop;
      this.scrollTimer && clearTimeout(this.scrollTimer);
      this.scrollTimer = setTimeout(this.saveReadingPosition, 100);
    },
    beforeReadMethodChange() {
      this.currentParagraph = this.getCurrentParagraph();
    },
    // 只会在进入的时候调用
    showPosition(pos, callback) {
      if (!this.$refs.bookContentRef) {
        setTimeout(() => {
          this.showPosition(pos, callback);
        }, 10);
        return;
      }
      if (this.isAudio || this.isVideo) {
        // seek
        this.$refs.bookContentRef.ensureSeekTime(pos);
        callback && callback();
      } else if (this.isEpub || this.isCarToon) {
        // 跳转
        this.scrollContent(pos, 0, true);
        callback && callback();
      } else {
        const list = this.getContentParagraphList(true);
        for (let i = 0; i < list.length; i++) {
          if (
            list[i].dataset &&
            typeof list[i].dataset.pos !== "undefined" &&
            +list[i].dataset.pos >= pos
          ) {
            this.showParagraph(list[i], true);
            break;
          }
        }
        callback && callback();
      }
    },
    saveReadingPosition() {
      try {
        if (this.error || !this.startSavePosition) {
          return;
        }
        // 保存页码
        setCache(
          "bookChapterPage@" +
            this.$store.getters.readingBook.name +
            "_" +
            this.$store.getters.readingBook.author,
          this.currentPage
        );
        let position = null;
        if (this.isAudio || this.isVideo) {
          position = this.$refs.bookContentRef
            ? this.$refs.bookContentRef.currentTime
            : 0;
        } else if (this.isEpub || this.isCarToon) {
          position =
            document.documentElement.scrollTop || document.body.scrollTop;
        } else {
          // 更新当前章节 和 当前段落
          if (this.preCaching) {
            return;
          }
          this.currentParagraph = this.getCurrentParagraph();
          if (this.currentParagraph) {
            // 找到最近的 .chapter-content
            let currentChapter = this.currentParagraph;
            while (currentChapter.className.indexOf("chapter-content") < 0) {
              currentChapter = currentChapter.parentNode;
              if (currentChapter === this.$refs.bookContentRef.$el) {
                break;
              }
            }
            if (currentChapter) {
              if (
                currentChapter.dataset &&
                typeof currentChapter.dataset.index !== "undefined"
              ) {
                const chapterIndex = +currentChapter.dataset.index;
                if (chapterIndex != this.$store.getters.readingBook.index) {
                  let book = { ...this.$store.getters.readingBook };
                  book.index = chapterIndex;
                  this.$store.commit("setReadingBook", book);
                  // 保存阅读进度
                  this.saveBookProgress(chapterIndex);
                  this.title = this.catalog[
                    chapterIndex
                  ].title;
                }
              }
              position = currentChapter.innerText.indexOf(
                this.currentParagraph.innerText
              );
            }
          }
        }
        if (position !== null) {
          setCache(
            "bookChapterProgress@" +
              this.$store.getters.readingBook.name +
              "_" +
              this.$store.getters.readingBook.author,
            position
          );
        }
      } catch (error) {
        //
      }
    },
    autoShowPosition(immediate) {
      const handler = () => {
        setTimeout(() => {
          this.startSavePosition = true;
        }, 2000);
        if (this.error) {
          return;
        }
        const lastPosition = getCache(
          "bookChapterProgress@" +
            this.$store.getters.readingBook.name +
            "_" +
            this.$store.getters.readingBook.author
        );
        if (lastPosition && +lastPosition) {
          this.$nextTick(() => {
            this.showPosition(+lastPosition, () => {
              this.startSavePosition = true;
            });
          });
        } else {
          // 没有段落进度，尝试恢复页码
          const lastPage = getCache(
            "bookChapterPage@" +
              this.$store.getters.readingBook.name +
              "_" +
              this.$store.getters.readingBook.author
          );
          if (lastPage && +lastPage) {
            this.$nextTick(() => {
              this.computePages(() => {
                this.showPage(+lastPage, 0);
              });
            });
          }
        }
      };
      if (immediate) {
        handler();
      } else {
        this.onNextContentRendered(handler);
      }
    },
    onNextContentRendered(callback) {
      if (this.isEpub) {
        this.$once("iframeLoad", () => {
          this.$nextTick(() => {
            callback && callback();
          });
        });
      } else if (this.isCarToon) {
        this.$once("lazyload", () => {
          this.$nextTick(() => {
            callback && callback();
          });
        });
      } else {
        this.$once("showContent", () => {
          this.$nextTick(() => {
            callback && callback();
          });
        });
      }
    },
    onNextContentPagesInit(callback) {
      if (this.isEpub) {
        this.$once("iframeLoad", () => {
          this.$nextTick(() => {
            callback && callback();
          });
        });
        return;
      }
      let contentReady = false;
      this.$once("showContent", () => {
        contentReady = true;
      });
      const handler = () => {
        if (contentReady) {
          this.$off("afterComputePages", handler);
          callback && callback();
        }
      };
      this.$on("afterComputePages", handler);
    },
    wakeLock() {
      /*
       * 无条件申请 wakes lock 的话，只要打开阅读页，物理屏幕就永不息屏。
       * 实测：整晚在阅读页跑自动化，`powercfg /requests` 里一直挂着
       *     chrome.exe  Blink Wake Lock
       * 而且用户没有任何开关能关掉它。
       *
       * 现在受「阅读时保持屏幕常亮」控制（默认开，老配置没有这个字段时按开处理）。
       */
      if (this.$store.getters.config.keepScreenOn === false) {
        return () => {};
      }
      if ("WakeLock" in window && "request" in window.WakeLock) {
        let wakeLock = null;
        const requestWakeLock = () => {
          const controller = new AbortController();
          const signal = controller.signal;
          window.WakeLock.request("screen", { signal }).catch(e => {
            if (e.name === "AbortError") {
              //
            }
          });
          return controller;
        };

        wakeLock = requestWakeLock();

        const handleVisibilityChange = () => {
          if (wakeLock !== null && document.visibilityState === "visible") {
            wakeLock = requestWakeLock();
          }
        };

        document.addEventListener("visibilitychange", handleVisibilityChange);
        document.addEventListener("fullscreenchange", handleVisibilityChange);
        return () => {
          if (wakeLock != null) {
            wakeLock.abort();
            wakeLock = null;
          }
          document.removeEventListener(
            "visibilitychange",
            handleVisibilityChange
          );
          document.removeEventListener(
            "fullscreenchange",
            handleVisibilityChange
          );
        };
      } else if ("wakeLock" in navigator && "request" in navigator.wakeLock) {
        let wakeLock = null;
        const requestWakeLock = async () => {
          try {
            wakeLock = await navigator.wakeLock.request("screen");
            wakeLock.addEventListener("release", () => {
              //
            });
          } catch (e) {
            //
          }
        };
        requestWakeLock();
        const handleVisibilityChange = () => {
          if (wakeLock !== null && document.visibilityState === "visible") {
            requestWakeLock();
          }
        };
        document.addEventListener("visibilitychange", handleVisibilityChange);
        document.addEventListener("fullscreenchange", handleVisibilityChange);
        return () => {
          if (wakeLock != null) {
            wakeLock.release();
            wakeLock = null;
          }
          document.removeEventListener(
            "visibilitychange",
            handleVisibilityChange
          );
          document.removeEventListener(
            "fullscreenchange",
            handleVisibilityChange
          );
        };
      }
    },
    lazyloadHandler() {
      if (!this.isAudio && !this.isVideo) {
        this.computePages();
        this.$emit("lazyload");
      }
    },
    setMobileScrollBarHidden(hidden) {
      if (typeof document === "undefined") {
        return;
      }
      const body = document.body;
      const html = document.documentElement;
      if (!body || !html) {
        return;
      }
      if (hidden) {
        body.classList.add("mobile-scroll-read");
        html.classList.add("mobile-scroll-read");
      } else {
        body.classList.remove("mobile-scroll-read");
        html.classList.remove("mobile-scroll-read");
      }
    },
    showCacheContent() {
      this.showCacheContentZone = !this.showCacheContentZone;
    },
    cacheChapterContent(cacheCount) {
      let cacheChapterList = [];
      if (cacheCount === true) {
        cacheChapterList = cacheChapterList.concat(
          this.catalog.slice(this.chapterIndex + 1, this.catalog.length)
        );
      } else {
        cacheChapterList = cacheChapterList.concat(
          this.catalog.slice(
            this.chapterIndex + 1,
            Math.min(this.catalog.length, this.chapterIndex + 1 + cacheCount)
          )
        );
      }
      if (!cacheChapterList.length) {
        this.$message.error("不需要缓存");
        return;
      }
      this.isCachingContent = true;
      this.cachingStartAt = Date.now();
      this.cachingContentTip = "正在缓存章节  0/" + cacheChapterList.length;
      this.cachingHandler = LimitResquest(2, handler => {
        /*
         * 判据里「等待」那条要求三件事：能中断、能看见进度、**能估出还要多久**。
         *
         * 原来只有「32/50」——**还得用户自己算**。实测速率稳定在
         * 约 2.4 章/秒（2 并发），所以可以按已用时间线性估一个剩余秒数。
         *
         * 样本太少时不估（前 3 个就不给，避免第一次显示个荒唐数字）。
         */
        const done = handler.requestCount;
        const total = cacheChapterList.length;
        let eta = "";
        if (done >= 3 && done < total) {
          const elapsed = (Date.now() - this.cachingStartAt) / 1000;
          const per = elapsed / done;
          const left = Math.max(1, Math.round(per * (total - done)));
          eta = " · 约还需 " + left + " 秒";
        }
        this.cachingContentTip = "正在缓存章节  " + done + "/" + total + eta;
        if (handler.isEnd()) {
          const secs = Math.max(1, Math.round((Date.now() - this.cachingStartAt) / 1000));
          /*
           * **取消之后不能报「缓存完成」。**
           *
           * cancel() 只清队列、不杀在途请求，所以 leftCount 很快变 0，
           * 但 currentSum 要等在途那几个跑完才归零 —— isEnd() 那时才变 true。
           * 于是就走到这里，弹出「缓存完成，共 54 章」。
           *
           * 实测（50/54 时点取消）：
           *     点取消后立刻   done 50  cancelled true  left 0  isCaching false
           *     4 秒后         **「缓存完成，共 54 章，用了 2 秒」**
           *     最终 done      **52**（不是 54）
           *
           * 用户点了停止，却被告知全部成功。
           */
          if (handler.cancelled && handler.requestCount < total) {
            this.$message.info(
              "已停止：缓存了 " + handler.requestCount + " / " + total + " 章"
            );
          } else {
            this.$message.success("缓存完成，共 " + total + " 章，用了 " + secs + " 秒");
          }
          this.isCachingContent = false;
          this.cachingContentTip = "";
        }
      });
      cacheChapterList.forEach(v => {
        this.cachingHandler(() => {
          return this.getBookContent(
            v.index,
            {
              timeout: 1000 * this.$store.getters.config.chapterRequestTimeout,
              silent: true
            },
            false,
            true
          );
        });
      });
    },
    cancelCaching() {
      if (this.cachingHandler && this.cachingHandler.cancel) {
        this.cachingHandler.cancel();
        this.isCachingContent = false;
        this.cachingContentTip = "";
      }
    },
    startAutoReading() {
      this.showToolBar = false;
      this.autoReading = true;
      this.$nextTick(() => {
        this.autoRead();
      });
    },
    autoRead() {
      if (!this.autoReading) {
        return;
      }
      if (this.showToolBar) {
        this.autoReadingTimer = setTimeout(() => {
          this.autoRead();
        }, 300);
        return;
      }
      if (this.config.autoReadingMethod === "像素滚动") {
        this.autoReadByPixel();
        return;
      }
      const current = this.getCurrentParagraph();
      const next = this.getNextParagraph();
      if (next) {
        current.className = "reading";
        next.className = "";
        // 计算当前段落
        let delayTime = this.config.autoReadingLineTime;
        try {
          const currentPos = current.getBoundingClientRect();
          delayTime =
            delayTime *
            Math.ceil(
              currentPos.height / this.config.fontSize / this.config.lineHeight
            );
        } catch (error) {
          //
        }
        this.autoReadingTimer = setTimeout(() => {
          current.className = "";
          next.className = "reading";
          this.showParagraph(next, true);

          setTimeout(() => {
            this.autoRead();
          }, 32);
        }, delayTime);
      } else {
        // 下一章
        this.onNextContentRendered(() => {
          setTimeout(() => {
            this.autoRead();
          }, 100);
        });
        this.toNextChapter(() => {
          this.autoReading = false;
        });
      }
    },
    autoReadByPixel() {
      if (!this.autoReading) {
        return;
      }
      if (this.showToolBar) {
        this.autoReadingTimer = setTimeout(() => {
          this.autoRead();
        }, 300);
        return;
      }
      if (this.config.autoReadingMethod !== "像素滚动") {
        this.autoRead();
        return;
      }
      const scrollTop =
        document.documentElement.scrollTop || document.body.scrollTop;
      if (
        scrollTop + this.windowSize.height <
        document.documentElement.scrollHeight
      ) {
        this.autoReadingTimer = setTimeout(() => {
          // 滚动
          this.scrollContent(this.config.autoReadingPixel, 0);
          this.autoReadByPixel();
        }, this.config.autoReadingLineTime);
      } else {
        // 下一章
        this.onNextContentRendered(() => {
          setTimeout(() => {
            this.autoReadByPixel();
          }, 100);
        });
        this.toNextChapter(() => {
          this.autoReading = false;
        });
      }
    },
    stopAutoReading() {
      if (this.autoReadingTimer) {
        /*
         * 这里原来写的是 clearInterval —— 而 autoReadingTimer 全部来自
         * setTimeout（autoRead / autoReadByPixel 里都是 setTimeout）。
         *
         * 浏览器里 setTimeout 和 setInterval 共用同一个 ID 池，所以
         * clearInterval 恰好也能清掉 timeout，实测确实停得住
         * （停后连续 3 秒 scrollTop 保持 130 不动）。
         *
         * 但语义是错的：换个运行时、或者将来有人把某处改成真正的
         * setInterval，这一行就会静默失效 —— 表现是「点了停止，页面还在自己滚」。
         * 两种都清，不依赖 ID 池这个实现细节。
         */
        clearTimeout(this.autoReadingTimer);
        clearInterval(this.autoReadingTimer);
        this.autoReadingTimer = null;
      }
      this.autoReading = false;
      const current = this.getCurrentParagraph();
      current && (current.className = "");
    },
    toggleAutoReading() {
      if (this.autoReading) {
        this.stopAutoReading();
      } else {
        this.startAutoReading();
      }
    },
    showReadingBookInfo() {
      let book = { ...this.$store.getters.readingBook };
      const shelfBook = this.$store.getters.shelfBooks.find(
        v => v.bookUrl === book.bookUrl
      );
      book = Object.assign(book, shelfBook || {});
      eventBus.$emit("showBookInfoDialog", book);
    },
    formatChinese(text) {
      if (
        this.isEpub ||
        this.isAudio ||
        this.isVideo ||
        this.isCbz ||
        this.isCarToon
      ) {
        return text;
      }
      if (this.config.chineseFont === "简体") {
        return simplized(text);
      } else if (this.config.chineseFont === "繁体") {
        return traditionalized(text);
      }
      // 原文
      return text;
    },
    showSearchBookContentDialog() {
      let book = { ...this.$store.getters.readingBook };
      const shelfBook = this.$store.getters.shelfBooks.find(
        v => v.bookUrl === book.bookUrl
      );
      book = Object.assign(book, shelfBook || {});
      eventBus.$emit("showSearchBookContentDialog", book);
    },
    showMatchKeyword(data) {
      if (this._inactive) {
        return;
      }
      if (!this.$refs.bookContentRef) {
        setTimeout(() => {
          this.showMatchKeyword(data);
        }, 10);
        return;
      }
      if (this.isEpubResolve && !(this.$refs.bookContentRef.$el && this.$refs.bookContentRef.$el.shadowRoot)) {
        setTimeout(() => {
          this.showMatchKeyword(data);
        }, 10);
        return;
      }
      if (this.isEpubIframe) {
        try {
          if (
            !this.$refs.bookContentRef.$el ||
            !this.$refs.bookContentRef.$el.contentWindow ||
            !this.$refs.bookContentRef.$el.contentWindow.document ||
            !this.$refs.bookContentRef.$el.contentWindow.document.querySelectorAll("body")
          ) {
            setTimeout(() => {
              this.showMatchKeyword(data);
            }, 10);
            return;
          }
        } catch (error) {
          return;
        }
      }
      try {
        const list = this.getContentParagraphList(true);
        let matchCount = 0;
        for (let i = 0; i < list.length; i++) {
          const pContent = list[i].innerText;
          let startIndex = -1;
          let isFound = false;
          // eslint-disable-next-line no-constant-condition
          while (true) {
            startIndex = pContent.indexOf(data.query, startIndex + 1);
            if (startIndex >= 0) {
              matchCount++;
              if (matchCount === data.resultCountWithinChapter + 1) {
                isFound = true;
                this.showParagraph(list[i], true);
                break;
              }
            } else {
              break;
            }
          }
          if (isFound) {
            break;
          }
        }
      } catch (error) {
        // console.error(error);
      }
    },
    getParagraphListInView() {
      // 获取视口内的所有段落
      const list = this.getContentParagraphList();
      const paragraphList = [];
      for (let i = 0; i < list.length; i++) {
        const elePos = list[i].getBoundingClientRect();
        if (this.isSlideRead) {
          // 段尾出现在视野里
          if (elePos.right > 0 && elePos.left > 0) {
            paragraphList.push(list[i]);
          }
        } else {
          // 段尾出现在视野里
          if (
            elePos.bottom >
              50 +
                (window.webAppDistance | 0) +
                (this.$store.state.safeArea.top | 0) &&
            elePos.bottom < this.windowSize.height
          ) {
            paragraphList.push(list[i]);
          }
        }
      }
      return paragraphList;
    },
    showBookmarkDialog() {
      let book = { ...this.$store.getters.readingBook };
      const shelfBook = this.$store.getters.shelfBooks.find(
        v => v.bookUrl === book.bookUrl
      );
      book = Object.assign(book, shelfBook || {});
      eventBus.$emit("showBookmarkDialog", book);
    },
    getContentParagraphContainer() {
      if (!this.isEpub) {
        return this.$refs.bookContentRef.$el;
      }
      if (!this.isEpubIframe) {
        return this.$refs.bookContentRef.$el.shadowRoot;
      }
      try {
        return this.$refs.bookContentRef.$el.contentWindow.document;
      } catch (error) {
        return this.$refs.bookContentRef.$el;
      }
    },
    getContentParagraphList(showOnlyReadingChapter) {
      let list;
      if (this.isEpub) {
        list = this.getContentParagraphContainer().querySelectorAll(
          "h1,h2,h3,h4,p"
        );
      } else {
        list = this.getContentParagraphContainer().querySelectorAll(
          showOnlyReadingChapter ? ".reading-chapter h3,p" : "h3,p"
        );
      }
      return list;
    },
    getContentMatchParagraph(text, distance, minDistance) {
      if (typeof text !== "string" || !text.trim()) return null;
      distance = distance || 0.7;
      // 正则过滤标点符号后，近似匹配每一段内容
      let paragraphList = text
        .replace(/\\n+/g, "\n")
        .split(/\n+/)
        .map(v => v.replace(symboRegex, ""))
        .filter(v => v);
      try {
        const list = this.getContentParagraphList(true);
        let paragraph = null;
        for (let i = 0; i < list.length; i++) {
          let isMatch = true;
          let pos = 0;
          let startPos = i;
          for (let j = 0; j < paragraphList.length; j++) {
            // 过滤所有字符
            let content = null;
            while (i + pos < list.length) {
              content = list[i + pos].innerText.replace(symboRegex, "");
              if (!content.length) {
                pos++;
                startPos++;
              } else {
                break;
              }
            }
            if (!content) {
              // 说明没找到有内容的段落，终止匹配
              isMatch = false;
              break;
            }
            const paragraphDistance = editDistance(content, paragraphList[j]);
            if (paragraphDistance < distance) {
              isMatch = false;
              break;
            } else {
              pos++;
            }
          }
          if (isMatch) {
            paragraph = list[startPos];
            break;
          }
        }
        if (paragraph) {
          return paragraph;
        }
        if (distance - 0.1 >= minDistance) {
          return this.getContentMatchParagraph(
            text,
            distance - 0.1,
            minDistance
          );
        }
      } catch (error) {
        // eslint-disable-next-line no-console
        console.error(error);
      }
      return null;
    },
    showContentMatchParagraph(content) {
      if (this._inactive) {
        return;
      }
      const paragraph = this.getContentMatchParagraph(content, 1, 0.6);
      if (paragraph) {
        this.showParagraph(paragraph, true);
      } else {
        this.$message.error("无法定位内容所在段落");
      }
    },
    showBookmark(bookmark) {
      if (this._inactive) {
        return;
      }
      if (!this.$refs.bookContentRef) {
        setTimeout(() => {
          this.showBookmark(bookmark);
        }, 10);
        return;
      }
      if (
        this.isEpubResolve &&
        !(this.$refs.bookContentRef.$el && this.$refs.bookContentRef.$el.shadowRoot)
      ) {
        setTimeout(() => {
          this.showBookmark(bookmark);
        }, 10);
        return;
      }
      if (this.isEpubIframe) {
        try {
          if (
            !this.$refs.bookContentRef.$el ||
            !this.$refs.bookContentRef.$el.contentWindow ||
            !this.$refs.bookContentRef.$el.contentWindow.document ||
            !this.$refs.bookContentRef.$el.contentWindow.document.querySelectorAll("body")
          ) {
            setTimeout(() => {
              this.showBookmark(bookmark);
            }, 10);
            return;
          }
        } catch (error) {
          return;
        }
      }
      /*
       * 书签缺 bookText 时不要崩。
       *
       * bookmark.bookText 是「加书签时选中的那几段文字」，用来在当前章节里
       * 定位到具体段落的。但它可能为空（例如从别处导入的书签、或早期版本
       * 存下的数据）。原来这里直接
       *     this.showContentMatchParagraph(bookmark.bookText)
       * 而 getContentMatchParagraph 第一行就是 text.replace(...) ——
       * 传入 undefined 直接抛
       *     TypeError: Cannot read properties of undefined (reading 'replace')
       * 点了书签什么都没发生，只有控制台一条红字。
       *
       * 没有可匹配文字时，退回按章节号跳 —— 至少能到对的章。
       */
      const matchText = (bookmark.bookText || "").trim();
      if (!matchText) {
        this.gotoChapter(bookmark.chapterIndex, bookmark.chapterPos);
        return;
      }
      this.showContentMatchParagraph(matchText);
    },
    readOriginal() {
      /* 原来这个方法**只有 PDF 分支**：普通文本章节点「查看原文」
         直接掉到函数末尾，什么都不发生（也不报错）。
         非 PDF 时打开源站上的当前这一章 —— 目录项里有 url / baseUrl，
         拼一下就能得到原始地址。 */
      if (!(this.isPdf && this.$store.getters.readingBook.originName)) {
        const book = this.$store.getters.readingBook || {};
        const catalog = book.catalog || [];
        const cur = catalog[book.index] || {};
        let target = "";
        try {
          if (cur.url) {
            target = new URL(
              cur.url,
              cur.baseUrl || book.bookUrl || window.location.href
            ).href;
          } else {
            target = book.bookUrl || "";
          }
        } catch (error) {
          target = book.bookUrl || "";
        }
        if (target) {
          window.open(target, "__blank");
        } else {
          this.$message.info("这本书没有可打开的原文地址");
        }
        return;
      }
      if (this.isPdf && this.$store.getters.readingBook.originName) {
        if (
          this.$store.getters.readingBook.originName.indexOf("localStore") >= 0 ||
          this.$store.getters.readingBook.originName.indexOf("webdav") >= 0
        ) {
          const url =
            this.api +
            "/file/download?" +
            this.serializeTTSConfig({
              home:
                this.$store.getters.readingBook.originName.indexOf(
                  "localStore"
                ) >= 0
                  ? "__LOCAL_STORE__"
                  : "__WEBDAV__",
              path: this.$store.getters.readingBook.originName.replace(
                /^.*(localStore|webdav)/g,
                ""
              ),
              stream: 1,
              accessToken: this.$store.state.token
            });
          window.open(url, "__blank");
        } else {
          const bookUrl = this.$store.getters.readingBook.bookUrl.replace(
            "storage/data",
            "book-assets"
          );
          window.open(bookUrl, "__blank");
        }
      }
    }
  }
};
</script>

<style lang="stylus" scoped>
>>>.popper-component {
  margin-left: 10px;
}

.dplayer-quality-list {
  max-height: 45vh;
  overflow: auto !important;
}

.chapter-wrapper {
  padding: 0;
  flex-direction: column;
  align-items: center;

  >>>.no-point {
    pointer-events: none;
  }

  .tool-bar {
    position: fixed;
    top: 0;
    padding-top: 0;
    padding-top: constant(safe-area-inset-top) !important;
    padding-top: env(safe-area-inset-top) !important;
    left: 50%;
    z-index: 2001;

    .tools {
      display: flex;
      flex-direction: column;

      .tool-icon {
        font-size: 18px;
        width: 58px;
        height: 48px;
        text-align: center;
        padding-top: 12px;
        cursor: pointer;
        outline: none;
        /* 原来只有一个鼠标手型，hover 和 active 都没有任何视觉反馈 ——
           58x48 的点击区按下去像按在一块布上。补三层：
           hover 轻微提亮、active 缩放、过渡走 token 缓动。
           背景色用伪元素叠，避免和 :style 绑定的行内 background 打架。 */
        position: relative;
        border-radius: var(--radius-md);
        transition: transform 0.12s var(--ease-out-soft);

        &::before {
          content: "";
          position: absolute;
          top: 4px;
          right: 4px;
          bottom: 4px;
          left: 4px;
          border-radius: var(--radius-md);
          background: var(--c-primary-weak);
          opacity: 0;
          transition: opacity 0.14s var(--ease-out-soft);
          pointer-events: none;
        }

        &:hover::before {
          opacity: 0.55;
        }

        &:active {
          transform: scale(0.94);

          &::before {
            opacity: 0.85;
          }
        }

        .iconfont {
          font-family: iconfont;
          width: 16px;
          font-size: 16px;
          margin: 0 auto;
          height: 22px;
          line-height: 22px;
          vertical-align: middle;
        }

        .tool-el-icon {
          font-size: 18px;
          line-height: 22px;
          height: 22px;

          i {
            line-height: 22px;
          }
        }

        .icon-text {
          font-size: 12px;
        }
      }
    }
  }

  .read-bar {
    position: fixed;
    bottom: 0;
    right: 50%;
    z-index: 100;

    .progress {
      padding: 10px 36px;
      display: flex;
      justify-content: space-between;
      align-items: center;

      .progress-bar {
        flex: 1;
        padding: 0 10px;
      }

      .progress-tip {
        font-size: 14px;
        margin-left: 5px;
      }
    }

    .cache-content-zone {
      padding: 10px 36px;
      display: flex;
      justify-content: space-between;
      align-items: center;
      font-size: 14px;
      position: absolute;
      right: 55px;
      width: 300px;
      background: inherit;

      .cache-content-btn {
        cursor: pointer;
      }
    }

    .float-left-btn-zone {
      position: absolute;
      bottom: 155px;
      left: 4px;
      right: auto;
      display: flex;
      flex-direction: column;

      .float-btn {
        line-height: 32px;
        width: 36px;
        height: 36px;
        border-radius: 100%;
        display: block;
        cursor: pointer;
        text-align: center;
        vertical-align: middle;
        pointer-events: all;
        margin-top: 20px;

        .el-icon-top, .el-icon-bottom, .el-icon-info, .el-icon-search, .el-icon-collection-tag {
          line-height: 36px;
        }
      }
    }

    .float-right-btn-zone {
      position: absolute;
      bottom: 155px;
      left: 4px;
      right: auto;
      display: flex;
      flex-direction: column;

      .float-btn {
        line-height: 32px;
        width: 36px;
        height: 36px;
        border-radius: 100%;
        display: block;
        cursor: pointer;
        text-align: center;
        vertical-align: middle;
        pointer-events: all;
        margin-top: 20px;

        .el-icon-refresh-right, .el-icon-headset, .el-icon-view, .el-icon-edit, .el-icon-download, .el-icon-reading {
          line-height: 36px;
        }
        .el-icon-moon {
          color: var(--c-text);
          line-height: 34px;
        }
        .el-icon-sunny {
          color: var(--c-text-secondary);
          line-height: 34px;
        }
      }

      .auto-reading, .editing {
        color: red;
      }
    }

    .tools {
      display: flex;
      flex-direction: column;

      .tool-icon {
        font-size: 18px;
        width: 42px;
        height: 31px;
        padding-top: 12px;
        text-align: center;
        align-items: center;
        cursor: pointer;
        outline: none;
        margin-top: -1px;

        &.progress-text {
          font-size: 16px;
        }

        .iconfont {
          font-family: iconfont;
          width: 16px;
          height: 16px;
          font-size: 16px;
          margin: 0 auto 6px;
        }
      }
    }

    .reader-bar-inner {
      display: flex;
      flex-direction: column;
      padding-bottom: 10px;
      padding-bottom: calc(10px + constant(safe-area-inset-top));
      padding-bottom: calc(10px + env(safe-area-inset-top));
      padding-left: 5px;
      padding-right: 5px;

      .operate-bar {
        display: flex;
        flex-direction: row;
        justify-content: space-between;
        padding: 10px 10px 0 10px;
        align-items: center;

        .close-btn, .collapse-btn {
          font-size: 20px;
          height: 35px;
          cursor: pointer;
        }

        .center {
          span {
            display: inline-block;
            cursor: pointer;
          }
          .play-pause-btn {
            font-size: 50px;
            margin-top: -40px;
            i {
              border-radius: 100%;
            }
          }
          .ctrl-btn {
            margin: 0px 16px;
          }
        }
      }

      .setting-item {
        display: flex;
        flex-direction: column;
        padding: 4px 10px;

        .setting-title {
          font-size: 14px;
        }

        .setting-btn {
          font-size: 14px;
          cursor: pointer;
          display: inline-block;
          margin-left: 5px;
        }

        .voice-list {
          display: flex;
          flex-direction: row;
          overflow-x: auto;
          padding: 4px 10px;

          .radio-group {
            white-space: nowrap;

            .radio-button {
              margin-right: 10px;

              .el-radio-button__inner {
                border-radius: var(--radius-md);
              }
            }
          }

          .voice-select {
            margin: 0 auto;
            width: 240px;
          }
        }

        .progress {
          padding: 4px 10px;

          .progress-tip {
            margin-left: 0;
            margin-right: 5px;
          }
        }
      }
    }
  }

  .chapter-bar {
    .el-breadcrumb {
      .item {
        font-size: 14px;
        color: var(--c-text-secondary);
      }
    }
  }

  .chapter {
    font-family: 'Microsoft YaHei', PingFangSC-Regular, HelveticaNeue-Light, 'Helvetica Neue Light', sans-serif;
    text-align: left;
    padding: 0 65px;
    min-height: 100vh;
    min-height: calc(var(--vh, 1vh) * 100);
    /*
     * 这里原来是 `width: 670px` —— **这才是正文不跟窗口走的真正闸门**。
     *
     * 内层 `.content-inner` 的 max-width 是 34em（612px），
     * 即使我把它改成 clamp(34em, 54vw, 46em)，父级只有 670，
     * 它也只能长到 670。实测：maxWidth 算出来 777.6px，实际宽度 670px。
     *
     * 改成 auto：配合 `margin: 0 auto` + `padding: 0 65px`，
     * 章节区撑满父级，正文宽度完全交给内层的 clamp 决定。
     *
     * 背景是平铺的纸纹 PNG（background-repeat: repeat），加宽不会露边。
     */
    width: auto;
    margin: 0 auto;
    background-size: cover;
    position: relative;

    >>>.el-icon-loading {
      font-size: 36px;
      color: var(--c-text-disabled);
    }

    >>>.el-loading-text {
      font-weight: 500;
      color: var(--c-text-disabled);
    }

    .click-zone {
      position: absolute;
      z-index: 120;
      top: 0;
      bottom: 0;
      left: 0;
      right: 0;
      background: var(--c-bg-elevated);
      opacity: 0.8;
      color: var(--c-text-inverse);
      font-size: 14px;
      pointer-events: none;

      div {
        position: absolute;
        text-align: center;
        display: flex;
        align-items: center;
        justify-content: center;
      }

      .close-btn {
        left: 0;
        right: 0;
        bottom: 20px;
        height: 45px;
        line-height: 45px;
        z-index: 10;
        padding: 0;
        cursor: pointer;
        pointer-events: all;
      }
    }

    .content {
      font-size: 18px;
      line-height: 1.8;
      overflow: hidden;
      font-family: 'Microsoft YaHei', PingFangSC-Regular, HelveticaNeue-Light, 'Helvetica Neue Light', sans-serif;

      .content-inner {
        min-height: calc(var(--vh, 1vh) * 80);
        padding-bottom: 25px;
        box-sizing: border-box;
      }
    }

    .bottom-bar, .top-bar {
      box-sizing: border-box;
    }
    .top-bar {
      height: 44px;
      padding: 10px;

      .right-timestr {
        display: inline-block;
        float: right;
      }
    }
    .bottom-bar {
      width: 100%;
      text-align: center;
      padding-bottom: 30px;
      .bottom-btn {
        font-size: 14px;
        cursor: pointer;
        display: inline-block;
        margin: 0 auto;
        padding: 10px 40px;
        width: 80%;
        box-sizing: border-box;
      }
    }
  }

  .chapter.audio {
    .top-bar, .bottom-bar {
      display: none;
    }
    .content-inner {
      height: calc(var(--vh, 1vh) * 100);
      margin-top: 0 !important;
      padding-top: 0 !important;
      padding-bottom: 0 !important;
      display: flex;
      align-items: center;
    }
  }

  .chapter.video {
    .top-bar, .bottom-bar {
      display: none;
    }
    .content-inner {
      height: calc(var(--vh, 1vh) * 100);
      margin-top: 0 !important;
      padding-top: 0 !important;
      padding-bottom: 0 !important;
      display: flex;
      align-items: center;

      .book-content {
        width: 100%;
        height: 100%;
      }
    }
  }
}

.day {
  >>>.popup {
    box-shadow: 0 2px 4px rgba(0, 0, 0, 0.12), 0 0 6px rgba(0, 0, 0, 0.04);
  }

  >>>.tool-icon {
    border: 1px solid rgba(0, 0, 0, 0.1);
    margin-top: -1px;
    color: var(--c-text);

    .icon-text {
      color: #767676;
    }
  }

  >>>.progress-tip {
    color: #767676;
  }

  >>>.cache-content-zone {
    color: #767676;
  }

  >>>.float-left-btn-zone {
    color: var(--c-text);
  }

  >>>.float-right-btn-zone {
    color: var(--c-text);
  }

  >>>.reader-bar-inner {
    color: var(--c-text);

    .setting-title {
      color: rgba(0, 0, 0, 0.8);
    }

    .setting-value {
      color: #767676;
    }
  }

  >>>.chapter {
    border: 1px solid var(--c-border);
    color: var(--c-text);
  }

  .bottom-bar, .top-bar {
    color: #767676;
  }

  >>>.el-slider__runway {
    background-color: var(--c-text-inverse);
  }

  >>>.play-pause-btn {
    color: var(--c-primary);
  }
}

.night {
  >>>.popup {
    box-shadow: 0 2px 4px rgba(0, 0, 0, 0.48), 0 0 6px rgba(0, 0, 0, 0.16);
  }

  >>>.tool-icon {
    border: 1px solid var(--c-border);
    margin-top: -1px;
    color: var(--c-text-secondary);

    .icon-text {
      color: var(--c-text-secondary);
    }
  }

  >>>.progress-tip {
    color: var(--c-text-secondary);
  }

  >>>.cache-content-zone {
    color: var(--c-text-secondary);
  }

  >>>.float-left-btn-zone {
    color: var(--c-text-secondary);
  }

  >>>.float-right-btn-zone {
    color: var(--c-text-secondary);
  }

  >>>.reader-bar-inner {
    color: var(--c-text-secondary);
  }

  >>>.chapter {
    border: 1px solid var(--c-border);
    color: var(--c-text-secondary);
  }

  >>>.popper__arrow {
    background: var(--c-bg-elevated);
  }

  .bottom-bar, .top-bar {
    color: var(--c-text-secondary);
  }

  >>>.el-slider__runway {
    background-color: var(--c-bg-soft);
  }
  >>>.el-slider__bar {
    background-color: var(--c-link);
  }
  >>>.el-slider__button {
    border: 2px solid var(--c-link);
    background-color: var(--c-bg-soft);
  }
  >>>.play-pause-btn {
    color: var(--c-link);
  }
}

.chapter-wrapper {
  .read-bar {
    .float-btn-zone {
      position: absolute;
      bottom: 135px;
      left: 4px;

      .float-left-btn-zone {
        position: relative;
        left: auto;
        bottom: auto;
      }

      .float-right-btn-zone {
        position: relative;
        left: auto;
        bottom: auto;
        margin-bottom: 20px;
      }
    }

  }
}

.chapter-wrapper.mini-interface {
  padding: 0;
  position: relative;
  height: 100%;

  .tool-bar {
    left: 0;
    width: 100vw;
    margin-left: 0 !important;

    .tools {
      flex-direction: row;
      justify-content: space-around;
      .tool-icon {
        border: none;
      }
    }
  }

  .read-bar {
    right: 0;
    width: 100vw;
    margin-right: 0 !important;

    .cache-content-zone {
      position: relative;
      width: auto;
      right: 0;
      background: inherit;
    }

    .float-btn-zone {
      position: static;
      bottom: 0;
      left: 0;
    }

    .float-left-btn-zone {
      position: absolute;
      right: auto;
      left: 20px;
      bottom: 135px;
    }

    .float-right-btn-zone {
      position: absolute;
      left: auto;
      right: 20px;
      bottom: 135px;
    }

    .tools {
      flex-direction: row;
      justify-content: space-around;
      padding: 0 16px;
      height: 45px;
      .tool-icon {
        border: none;
        width: auto;
        padding: 0;
        height: 45px;
        line-height: 45px;
        .iconfont {
          display: inline-block;
        }
        span {
          vertical-align: middle;
        }
      }
    }
  }

  .chapter {
    width: 100vw !important;
    padding: 0 16px;
    box-sizing: border-box;
    border: none;
    text-align: justify;
    position: relative;

    .top-bar {
      position: fixed;
      top: 0;
      left: 0;
      width: 100vw;
      z-index: 50;
      background: inherit;
      height: 30px;
      height: calc(30px + constant(safe-area-inset-top));
      height: calc(30px + env(safe-area-inset-top));
      padding: 6px 16px;
      padding-top: calc(6px + constant(safe-area-inset-top));
      padding-top: calc(6px + env(safe-area-inset-top));
      font-size: 12px;
    }

    .content-inner {
      margin-top: 30px;
      margin-top: calc(30px + constant(safe-area-inset-top));
      margin-top: calc(30px + env(safe-area-inset-top));
      padding-top: 15px;
      padding-bottom: 15px;
    }
  }

  .chapter.cartoon {
    padding: 0;

    .content-inner {
      padding-top: 1px;
    }
  }

  .chapter.slide-reader {
    padding: 0;
    height: 100%;

    .bottom-bar {
      height: calc(24px + var(--bottom-padding, 0px));
      position: absolute;
      bottom: 0;
      padding: 0 16px;
      padding-left: calc(16px + var(--horizontal-padding, 0px));
      padding-right: calc(16px + var(--horizontal-padding, 0px));
      padding-bottom: calc(6px + var(--bottom-padding, 0px));
      display: flex;
      justify-content: space-between;
      font-size: 12px;
    }

    .top-bar {
      position: relative;
    }

    .content {
      position: absolute;
      overflow: visible;
      top: calc(30px + var(--top-padding, 0px));
      top: calc(30px + constant(safe-area-inset-top) + var(--top-padding, 0px));
      top: calc(30px + env(safe-area-inset-top) + var(--top-padding, 0px));
      bottom: calc(24px + var(--bottom-padding, 0px));
      left: 0;
      right: 0;
    }

    .content-inner {
      margin: 0;
      margin-left: calc(16px + var(--horizontal-padding, 0px));
      margin-right: calc(16px + var(--horizontal-padding, 0px));
      overflow: hidden;
      text-align: justify;
      padding: 0;
      height: 100%;
    }

    .book-content {
      height: 100%;

      img {
        break-inside: avoid;
      }
    }

    &:not(.epub-iframe) {
      .book-content {
        -webkit-columns: calc(100vw - 16px - var(--horizontal-padding, 0px)) 1;
        -webkit-column-gap: calc(16px + var(--horizontal-padding, 0px));
        columns: calc(100vw - 16px - var(--horizontal-padding, 0px)) 1;
        column-gap: calc(16px + var(--horizontal-padding, 0px));
      }
    }
  }
}
.chapter-wrapper.mini-interface::-webkit-scrollbar {
  width: 0 !important;
}

/* ==================================================================
   阅读页 chrome 刷新
     · 正文限制阅读宽度并居中（原来铺满整屏，一行近千像素）
     · 段落节奏
     · 工具条改成毛玻璃胶囊（原来是顶部竖排、没有底色）
   ================================================================== */

.chapter .content .content-inner {
  max-width: 40em;
  margin-left: auto;
  margin-right: auto;
  padding-left: 28px;
  padding-right: 28px;
}

.chapter .content .content-inner p {
  margin: 0 0 0.85em;
}

.chapter .content .content-inner p:last-child {
  margin-bottom: 0;
}

/* 工具条：竖排图标外面套一个毛玻璃胶囊 */
.tool-bar .tools {
  background-color: var(--c-bg-mask);
  -webkit-backdrop-filter: blur(24px) saturate(180%);
  backdrop-filter: blur(24px) saturate(180%);
  border: 1px solid var(--c-border-soft);
  border-radius: var(--radius-pill);
  padding: 6px;
  gap: 2px;
  box-shadow: var(--shadow-lg);
}

.tool-bar .tools .tool-icon {
  width: 46px;
  height: 44px;
  padding-top: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  border-radius: var(--radius-pill);
}

.tool-bar .tools .tool-icon .icon-text {
  font-size: 10px;
  line-height: 1.1;
}

@media (max-width: 750px) {
  .chapter .content .content-inner {
    padding-left: 20px;
    padding-right: 20px;
  }

  .tool-bar .tools {
    padding: 4px;
  }

  .tool-bar .tools .tool-icon {
    width: 42px;
    height: 40px;
  }
}




/* ==================================================================
   阅读页：右侧浮动按钮组加容器、进度改胶囊、正文排版收紧

   原来右侧 12 个 36px 圆形按钮以 margin-top:20px 裸排成一列，
   直接浮在正文右侧，没有任何底 —— 而左侧那组是有胶囊底的，
   两边风格不统一，右边看起来就像一排没人管的图标。
   ================================================================== */

.read-bar .float-btn-zone {
  background-color: var(--c-bg-mask);
  -webkit-backdrop-filter: blur(24px) saturate(180%);
  backdrop-filter: blur(24px) saturate(180%);
  border: 1px solid rgba(255, 255, 255, 0.06);
  border-radius: var(--radius-pill);
  padding: 8px 4px;
  box-shadow: var(--shadow-lg);
}

.read-bar .float-btn-zone .float-btn {
  margin-top: 2px;
  margin-bottom: 2px;
  width: 34px;
  height: 34px;
  line-height: 34px;
  border-radius: var(--radius-pill);
  transition: background-color 0.14s var(--ease-soft),
    color 0.14s var(--ease-soft), transform 0.1s var(--ease-soft);
}

.read-bar .float-btn-zone .float-btn:hover {
  background-color: var(--c-primary-weak);
  color: var(--c-primary-text);
}

.read-bar .float-btn-zone .float-btn:active {
  transform: scale(0.94);
}

/* 进度百分比：从裸文字改成小胶囊 */
.read-bar .progress-tip {
  display: inline-block;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background-color: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(255, 255, 255, 0.05);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  color: var(--c-text-secondary);
}

/* 章节标题：原来和正文一样重，没有层级 */
.chapter .content .content-inner h1,
.chapter .content .content-inner h2,
.chapter .content .content-inner h3 {
  font-size: 20px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: -0.02em;
  margin: 0 0 1.4em;
  text-align: center;
  color: var(--c-text);
}

/* 正文：行高和段距都略放开，长段落更好读 */
.chapter .content .content-inner p {
  margin: 0 0 1em;
  line-height: 1.85;
}

@media (prefers-reduced-transparency: reduce), (prefers-contrast: more) {
  .read-bar .float-btn-zone {
    background-color: var(--c-bg-elevated);
    -webkit-backdrop-filter: none;
    backdrop-filter: none;
  }
}

/* ==================================================================
   阅读页 chrome —— 重写版
     顶栏：悬浮、渐隐底、左侧返回 + 书名章节 + 右侧动作
     底栏：悬浮圆角胶囊，目录/设置/主题/搜索/朗读 ｜ 上一章·进度·下一章
     次要动作收进「更多」菜单，入口层级重排但一个功能都没删
   ================================================================== */

/* ---------------- 顶栏 ---------------- */
.rbar {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  z-index: 44;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 10px 14px;
  padding-top: calc(10px + constant(safe-area-inset-top));
  padding-top: calc(10px + env(safe-area-inset-top));
  box-sizing: border-box;
  /*
   * 顶栏的渐变原来在它自己的 64px 高度内走完：
   *   0% → 55%（35px）实心，35 → 64px 淡出。
   *
   * 问题是正文是**从下面滚上来**的 —— 在 35~64px 这一段，
   * 文字已经淡到能看清却没被挡住。截图实测：mini 阅读页第一行
   * 正文就压在标题「这个诅咒太棒了」下面，两行字叠在一起。
   *
   * 改成让渐变**延伸出顶栏自身范围**（32px 的额外过渡），
   * 文字在进入可视区之前就已经淡到背景色。
   *
   * 用 ::before 而不是加大 background 尺寸，是因为 background 会被
   * 顶栏的 64px 盒子裁掉。
   */
  background: var(--c-bg);
}

.rbar::after {
  content: "";
  position: absolute;
  left: 0;
  right: 0;
  top: 100%;
  height: 32px;
  pointer-events: none;
  background: linear-gradient(
    180deg,
    var(--c-bg) 0%,
    rgba(0, 0, 0, 0) 100%
  );
}

/* 顶栏右侧的一条细分隔线：把「改变在读什么」和「对当前这本的操作」分开。
   原来 4 个图标等权重平铺，切换书籍（很少用）和书签（常用）看起来一样重要。 */
.rbar-sep {
  flex: 0 0 auto;
  width: 1px;
  height: 18px;
  margin: 0 6px;
  background: var(--c-border-soft);
}

/* 这本有书签时，图标变主色并在右上角点一个小点 */
.rbar-btn.has-marks {
  color: var(--c-primary);
}

.rbar-dot {
  position: absolute;
  top: 5px;
  right: 5px;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--c-primary);
}

.rbar-btn {
  position: relative;
  flex: 0 0 auto;
  /*
   * 原来写死 width/height: 34px。实测 mini 布局下阅读页工具栏
   * **12 个按钮全部小于 44×44**（顶栏 5 个 34×34、底栏 5 个 46×42、
   * 章节 2 个 36×42）——手机上点不准。
   *
   * 改成 min-* 让点击区到 44。顶栏因此从 34 长到 44，
   * 多了 10px 高度，换来的是能点中。
   */
  min-width: 44px;
  min-height: 44px;
  display: flex;
  align-items: center;
  justify-content: center;
  appearance: none;
  border: 0;
  border-radius: var(--radius-lg);
  background: transparent;
  color: var(--c-text-secondary);
  font-size: 16px;
  cursor: pointer;
  transition: background-color 0.14s var(--ease-soft),
    color 0.14s var(--ease-soft), transform 0.1s var(--ease-soft);
}

.rbar-btn:hover {
  background-color: rgba(255, 255, 255, 0.06);
  color: var(--c-text);
}

.rbar-btn:active {
  transform: scale(0.94);
}

.rbar-btn:focus-visible {
  outline: 2px solid var(--c-primary);
  outline-offset: 2px;
}

.rbar-back {
  margin-right: 2px;
}

.rbar-title {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
  padding: 0 4px;
}

.rbar-book {
  font-size: 13px;
  font-weight: 510;
  line-height: 1.3;
  letter-spacing: -0.01em;
  color: var(--c-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rbar-chap {
  font-size: 11px;
  line-height: 1.3;
  color: var(--c-text-tertiary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* ---------------- 更多菜单 ---------------- */
.rmenu {
  display: flex;
  flex-direction: column;
  padding: 4px;
  gap: 1px;
}

/* 分组分隔线：9 项平铺时一条线都没有，四类操作混在一起找不着 */
.rmenu-sep {
  height: 1px;
  margin: 4px 6px;
  background: var(--c-border-soft);
}

/* 「自动阅读」右边显示开/关，不用点进去才知道当前状态 */
.rmenu-state {
  margin-left: auto;
  font-size: 12px;
  padding: 0 6px;
  border-radius: var(--radius-pill);
  color: var(--c-text-tertiary);
  background: var(--c-bg-subtle, rgba(127, 127, 127, 0.14));
}
.rmenu-state.on {
  color: var(--c-primary);
  background: var(--c-primary-soft, rgba(216, 62, 62, 0.16));
}

.rmenu-item {
  appearance: none;
  border: 0;
  background: transparent;
  display: flex;
  align-items: center;
  gap: 8px;
  text-align: left;
  font: inherit;
  font-size: 12px;
  line-height: 1.4;
  color: var(--c-text);
  padding: 8px 10px;
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: background-color 0.12s var(--ease-soft);
}

.rmenu-item:hover {
  background-color: var(--c-primary-weak);
  color: var(--c-primary-text);
}

.rmenu-item:focus-visible {
  outline: 2px solid var(--c-primary);
  outline-offset: -2px;
}

/* ---------------- 底栏胶囊 ---------------- */
/*
 * 底栏渐变遮罩：全宽、固定、不接鼠标事件、在胶囊下面。
 * 高度 96px 是从实测来的 —— 胶囊 bottom 18 + 高 56 = 顶部在 74px 处，
 * 再往上留 22px 的过渡区，正文淡出得自然。
 */
.rfoot-scrim {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  height: 96px;
  z-index: 44; /* 比 .rfoot 的 45 低一层，在正文之上、胶囊之下 */
  pointer-events: none;
  background: linear-gradient(
    to top,
    var(--c-bg) 0%,
    var(--c-bg) 52%,
    rgba(0, 0, 0, 0) 100%
  );
}

.rfoot {
  position: fixed;
  left: 50%;
  bottom: 18px;
  transform: translateX(-50%);
  z-index: 45;
  max-width: calc(100% - 20px);
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 1px;
  padding: 4px;
  box-sizing: border-box;
  background: var(--c-bg-elevated);
  -webkit-backdrop-filter: blur(18px) saturate(180%);
  backdrop-filter: blur(18px) saturate(180%);
  border: 1px solid rgba(255, 255, 255, 0.07);
  border-radius: var(--radius-xl);
  box-shadow: var(--shadow-lg);
  overflow-x: auto;
  scrollbar-width: none;
}

.rfoot::-webkit-scrollbar {
  display: none;
}

.rfoot-btn {
  flex: 0 0 auto;
  min-width: 46px;
  /* 42 → 44，差 2px 也补上 */
  min-height: 44px;
  padding: 4px 8px;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 1px;
  appearance: none;
  border: 0;
  border-radius: var(--radius-lg);
  background: transparent;
  color: var(--c-text-secondary);
  font-size: 14px;
  cursor: pointer;
  transition: background-color 0.14s var(--ease-soft),
    color 0.14s var(--ease-soft), transform 0.1s var(--ease-soft);
}

.rfoot-btn span {
  /*
   * 9.5px 是唯一一个还留着小数的字号，而且偏小 ——
   * 墨水屏上小字更容易糊，底栏这几个字是每天都看的。
   *
   * 实测（385 宽的底栏、46x44 的按钮）：
   *     9.5px  两字宽 19px
   *     11px   两字宽 22px    按钮内宽 46 - 8 padding = 38，**放得下**
   *
   * 抬到 11px，落回整数刻度。
   */
  font-size: 11px;
  line-height: 1.1;
  letter-spacing: 0.02em;
}

.rfoot-btn:hover {
  background-color: rgba(255, 255, 255, 0.06);
  color: var(--c-text);
}

.rfoot-btn:active {
  transform: scale(0.94);
}

.rfoot-btn:focus-visible {
  outline: 2px solid var(--c-primary);
  outline-offset: 2px;
}

.rfoot-chap {
  /* 36 → 44：上一章 / 下一章是翻页最常用的两个，宽度也要够 */
  min-width: 44px;
  padding: 4px 6px;
}

.rfoot-sep {
  flex: 0 0 auto;
  width: 1px;
  height: 22px;
  margin: 0 4px;
  background-color: rgba(255, 255, 255, 0.08);
}

.rfoot-progress {
  flex: 0 0 auto;
  padding: 4px 8px;
  border-radius: var(--radius-pill);
  background-color: rgba(255, 255, 255, 0.06);
  font-size: 11px;
  line-height: 1.4;
  font-variant-numeric: tabular-nums;
  color: var(--c-text-secondary);
  cursor: pointer;
  white-space: nowrap;
}

.rfoot-progress:hover {
  color: var(--c-text);
}

/* 胶囊里的进度滑块（仅在窄屏时出现） */
.rfoot .progress {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 0 6px;
}

.rfoot .progress-bar {
  width: 90px;
}

.rfoot .progress-bar >>> .el-slider__runway {
  margin: 0;
  height: 3px;
}

.rfoot .progress-tip {
  display: none;
}

/* ---------------- 正文 ---------------- */
.chapter .content .content-inner {
  /*
   * 用户原话：「调大页面宽度的时候，文字段落总体宽度没有跟随页面宽度提升」。
   *
   * 根因：`34em` 是相对于本元素的 font-size（18px）算的 ——
   * 34 × 18 = **612px，是个固定值，和视口宽度毫无关系**。
   * 窗口拉到 2400 宽，正文还是 612px，两边一片空白。
   *
   * 改成 clamp：
   *   下限 34em（612px）—— 比现在窄的窗口里宽度不变
   *   中间 54vw         —— **跟随视口**，窗口变宽它就变宽
   *   上限 46em（828px）—— 再宽就停住，一行约 34 个汉字，仍在校量内
   *
   * 1440 视口：54vw = 778px（比原来的 612 宽 166px）
   * 1920 视口：54vw = 1037 > 828，收在上限
   */
  /*
   * 宽度只留一个来源：`.chapter` 的内联 width（由 readWidthConfig 算）。
   * 这里如果再写 max-width，会和它打架 —— 实测曾经出现
   * 「maxWidth 算出来 777.6px，实际宽度 670px」这种两套数字并存的情况。
   */
  max-width: 100%;
  margin-left: auto;
  margin-right: auto;
  padding: 0 0 132px;
}

.chapter .content .content-inner h1,
.chapter .content .content-inner h2,
.chapter .content .content-inner h3 {
  font-size: 20px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: -0.02em;
  margin: 0 0 1.5em;
  text-align: center;
  color: var(--c-text);
}

.chapter .content .content-inner p {
  margin: 0 0 1em;
  line-height: 1.9;
}

/* ---------------- 左右翻页提示 ---------------- */
.hz {
  position: fixed;
  top: 60px;
  bottom: 90px;
  width: 11%;
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 43;
  pointer-events: none;
  user-select: none;
  font-size: 20px;
  color: var(--c-text-tertiary);
  opacity: 0.14;
  transition: opacity 0.2s var(--ease-soft);
}

.hz-left {
  left: 0;
}

.hz-right {
  right: 0;
}

.chapter-wrapper:hover .hz {
  opacity: 0.34;
}

/* ---------------- 缓存浮层 ---------------- */
.cache-content-zone {
  position: fixed;
  left: 50%;
  bottom: 74px;
  transform: translateX(-50%);
  z-index: 46;
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  border-radius: var(--radius-xl, 12px);
  background: var(--c-bg-elevated);
  border: 1px solid rgba(255, 255, 255, 0.07);
  box-shadow: var(--shadow-lg);
  font-size: 12px;
  color: var(--c-text-secondary);
  white-space: nowrap;
}

.cache-content-btn {
  padding: 4px 8px;
  border-radius: var(--radius-lg);
  background-color: rgba(255, 255, 255, 0.06);
  color: var(--c-text);
  font-size: 12px;
  cursor: pointer;
}

.cache-content-btn:hover {
  background-color: var(--c-primary-weak);
  color: var(--c-primary-text);
}

.caching-tip {
  font-size: 12px;
  color: var(--c-text-secondary);
}

/* 缓存章节的「取消」。
   原来 20×20 —— 桌面还能点，手机上基本点不中，而它恰恰是「不想等了」
   唯一的出口。放大到 28，手机上再放大到 32。 */
.caching-cancel-btn {
  /* 28px 太小，手指点不准；也给焦点环留出空间 */
  /* 和别的触摸目标一致：34 → 44 */
  min-width: 44px;
  min-height: 44px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-lg);
  cursor: pointer;
  color: var(--c-text-tertiary);
  flex: none;
}

.caching-cancel-btn:hover {
  background-color: rgba(255, 255, 255, 0.06);
  color: var(--c-text);
}

@media (max-width: 750px) {
  .caching-cancel-btn {
    width: 32px;
    height: 32px;
  }

  .rbar {
    padding: 8px 10px;
  }

  .rbar-btn {
    width: 32px;
    height: 32px;
    font-size: 14px;
  }

  .rfoot {
    bottom: 12px;
    max-width: calc(100% - 16px);
    gap: 0;
    padding: 4px;
  }

  .rfoot-btn {
    min-width: 42px;
    height: 40px;
    padding: 4px 6px;
  }

  .rfoot-btn span {
    font-size: 10px;
  }

  .chapter .content .content-inner {
    padding: 0 18px 124px;
  }
}

@media (prefers-reduced-transparency: reduce), (prefers-contrast: more) {
  .rfoot {
    background: var(--c-bg-elevated);
    -webkit-backdrop-filter: none;
    backdrop-filter: none;
    border-color: rgba(255, 255, 255, 0.16);
  }
}
/* 手机宽度下胶囊会横向溢出（实测 375px 时内容 450px 挤进 359px），
   上一章/下一章被挤到屏幕外，得横滑才能点到。
   420px 以下去掉文字标签，只留图标。 */
@media (max-width: 420px) {
  /*
   * 34 → 44。
   *
   * 上面那条注释写的「去掉文字标签，只留图标」是对的 ——
   * 原来的问题是**文字标签**把内容撑到 450px，挤进 359px 的胶囊里。
   * 去掉标签之后按钮只剩图标，min-width 34 就够了，**但 34 太窄**：
   * 触控目标的通行下限是 44×44。
   *
   * 实测（400px 视口）：底部胶囊只占 253px，右边留了 131px 空白 ——
   * **不是没地方，是 min-width 把按钮卡在 34。**
   *
   * 7 个按钮 × 44 = 308，加内边距 8 + 边框 2 = 318，
   * 而胶囊上限是 calc(100% - 16px) = 384。装得下。
   */
  .rfoot-btn {
    min-width: 44px;
    height: 38px;
    padding: 4px 4px;
  }

  .rfoot-btn span {
    display: none;
  }

  .rfoot-chap {
    min-width: 44px;
    padding: 4px 4px;
  }

  .rfoot-sep {
    margin: 0 2px;
  }

  .rfoot-progress {
    padding: 4px 6px;
    font-size: 10px;
  }

  /* 进度滑块在窄屏会把胶囊再撑宽 102px，百分比已经能看进度 */
  .rfoot .progress {
    display: none;
  }
}
@media (prefers-reduced-transparency: reduce), (prefers-contrast: more) {
  .tool-bar .tools {
    background-color: var(--c-bg-elevated);
    -webkit-backdrop-filter: none;
    backdrop-filter: none;
  }
}


/* ------------------------------------------------------------------
   阅读页 chrome 跟随「阅读主题」，而不是 UI 主题
   —— 白天用暖纸主题时，深色胶囊贴在纸上很突兀。
   取色来自 bodyTheme 注入的 --rd-* 变量，明暗由根元素的
   .rd-chrome-light / .rd-chrome-dark 决定。
   ------------------------------------------------------------------ */
.chapter-wrapper.rd-chrome-dark .rfoot {
  background: rgba(22, 22, 24, 0.9);
  /*
   * 0.09 是上一轮修全站细线时漏掉的最后两处之一（另一处在下面 read-bar-panel）。
   * 0.09 白叠在 rgba(22,22,24,0.9) 上，对比度约 1.3 —— 和 --c-border-soft
   * 原来的 0.06 是同一档，看得见但很勉强。
   * 统一到 0.18，和全站其它细线一致。
   */
  border-color: rgba(255, 255, 255, 0.18);
}

.chapter-wrapper.rd-chrome-light .rfoot {
  background: rgba(255, 255, 255, 0.92);
  border-color: rgba(0, 0, 0, 0.08);
}

.chapter-wrapper.rd-chrome-dark .read-bar-panel {
  background: rgba(22, 22, 24, 0.92) !important;
  border-color: rgba(255, 255, 255, 0.18) !important;
}

.chapter-wrapper.rd-chrome-light .read-bar-panel {
  background: rgba(255, 255, 255, 0.94) !important;
  border-color: rgba(0, 0, 0, 0.08) !important;
}

/* 深色阅读主题：白系文字 */
.chapter-wrapper.rd-chrome-dark .rfoot,
.chapter-wrapper.rd-chrome-dark .read-bar-panel {
  color: var(--rd-ink, #e0e0e0);
}

.chapter-wrapper.rd-chrome-dark .rfoot-btn,
.chapter-wrapper.rd-chrome-dark .rfoot-progress {
  color: rgba(255, 255, 255, 0.72);
}

.chapter-wrapper.rd-chrome-dark .rfoot-btn:hover {
  background-color: rgba(255, 255, 255, 0.08);
  color: #fff;
}

.chapter-wrapper.rd-chrome-dark .rfoot-sep {
  background-color: rgba(255, 255, 255, 0.1);
}

.chapter-wrapper.rd-chrome-dark .rfoot-progress {
  background-color: rgba(255, 255, 255, 0.08);
}

/* 浅色阅读主题：深系文字 */
.chapter-wrapper.rd-chrome-light .rfoot,
.chapter-wrapper.rd-chrome-light .read-bar-panel {
  color: rgba(0, 0, 0, 0.78);
}

.chapter-wrapper.rd-chrome-light .rfoot-btn,
.chapter-wrapper.rd-chrome-light .rfoot-progress {
  color: rgba(0, 0, 0, 0.62);
}

.chapter-wrapper.rd-chrome-light .rfoot-btn:hover {
  background-color: rgba(0, 0, 0, 0.06);
  color: rgba(0, 0, 0, 0.86);
}

.chapter-wrapper.rd-chrome-light .rfoot-sep {
  background-color: rgba(0, 0, 0, 0.12);
}

.chapter-wrapper.rd-chrome-light .rfoot-progress {
  background-color: rgba(0, 0, 0, 0.06);
}

/* 顶栏在浅色主题下也要能看清 */
.chapter-wrapper.rd-chrome-light .rbar-btn {
  color: rgba(0, 0, 0, 0.6);
}

.chapter-wrapper.rd-chrome-light .rbar-btn:hover {
  background-color: rgba(0, 0, 0, 0.06);
  color: rgba(0, 0, 0, 0.86);
}

.chapter-wrapper.rd-chrome-light .rbar-book {
  color: rgba(0, 0, 0, 0.86);
}

.chapter-wrapper.rd-chrome-light .rbar-chap {
  /*
   * 原来是 #767676，压在顶栏实底 rgb(253,252,250) 上只有 **4.37**，
   * 而这行是 11px 正文级字号，按 WCAG 要 4.5 —— 差一点点，实测报 4.43。
   *
   * 换成日间主题 --c-text-tertiary 的值 #6a6e74，实测 **4.94**。
   * 用字面量而不是 var()：这条规则挂在 .rd-chrome-light 下，
   * 而 .rd-chrome-light 和 body.night-theme 是两个独立维度，
   * 写 var() 会在「浅色顶栏 + 夜间主题」这种组合里取到夜间的值。
   */
  color: #6a6e74;
}

/* 白天：顶栏用白色 scrim 渐隐到透明，别取主题色
   （主题的 content 在预设模式下拿不到 backgroundColor，会落到深色兜底） */
/* 浅色同理：实底 + .rbar::after 负责过渡 */
.chapter-wrapper.rd-chrome-light .rbar {
  background: rgb(253, 252, 250);
}

/*
 * 深色主题原来在这 64px 里自己走完渐变：
 *   rgba(8,9,10,0.92) → 0.8 → 透明
 * 于是 35~64px 这一段只有 80% 不透明，正文从下面滚上来时会被看清。
 *
 * 改成实底，向下那 32px 的过渡交给 .rbar::after。
 */
.chapter-wrapper.rd-chrome-dark .rbar {
  background: rgb(8, 9, 10);
}

.chapter-wrapper.rd-chrome-light .hz {
  color: rgba(0, 0, 0, 0.3);
}


/* 旧的 .top-bar 在 miniInterface 下会再显示一遍章节名和时间，
   和新顶栏重复。时间已经挪进 .rbar，这条整体隐藏。 */
.chapter .top-bar {
  display: none;
}

.rbar-time {
  flex: 0 0 auto;
  margin-right: 4px;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  color: var(--c-text-tertiary);
}

/*
 * 浅色顶栏下时间是硬编码的半透明黑，**对比度只有 3.03**（正文阈值 4.5）。
 *
 * 实测（mini-interface + 白天主题，375/1440 都复现）：
 *     顶栏背景        rgb(253, 252, 250)
 *     rgba(0,0,0,0.42) → **3.03**   ← 原值
 *     rgba(0,0,0,0.55) → 4.73
 *     rgba(0,0,0,0.60) → **5.70**   ← 取这个，留余量
 *
 * 11px 的小字本来就更难读，这里不该省这一点对比度。
 * 通用规则用的是 `var(--c-text-tertiary)`，是这条硬编码把它盖掉的 ——
 * **用 token 的地方全都对，出了问题的那一处一定是硬编码。**
 */
.chapter-wrapper.rd-chrome-light .rbar-time {
  color: rgba(0, 0, 0, 0.6);
}


/* 隐藏工具栏：只淡出 + 屏蔽点击，不动 transform
   （.rfoot 用 transform 做水平居中，覆盖它会跑位） */
.chapter-wrapper.chrome-hidden .rbar,
.chapter-wrapper.chrome-hidden .rfoot,
.chapter-wrapper.chrome-hidden .rmenu {
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.22s var(--ease-out-soft, ease);
}

</style>


<style lang="stylus">
/* ------------------------------------------------------------------
   朗读面板：原来是 500×355 的方块，背景取 popupPure（#121212）、直角，
   和新的悬浮胶囊完全不搭。改成和胶囊同一套材质的底部浮层。
   ------------------------------------------------------------------ */
.read-bar-panel {
  position: fixed !important;
  left: 50% !important;
  right: auto !important;
  bottom: 84px !important;
  top: auto !important;
  transform: translateX(-50%) !important;
  margin: 0 !important;
  width: 520px !important;
  max-width: calc(100% - 24px);
  height: auto !important;
  max-height: 62vh;
  overflow-y: auto;
  box-sizing: border-box;
  padding: 8px !important;
  background: var(--c-bg-elevated) !important;
  -webkit-backdrop-filter: blur(18px) saturate(180%);
  backdrop-filter: blur(18px) saturate(180%);
  border: 1px solid rgba(255, 255, 255, 0.07) !important;
  border-radius: var(--radius-xl) !important;
  box-shadow: var(--shadow-lg) !important;
}

.read-bar-panel .reader-bar-inner {
  width: 100% !important;
  height: auto !important;
  padding: 0 !important;
  box-sizing: border-box;
}

.read-bar-panel .operate-bar {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 6px 8px 10px;
}

.read-bar-panel .ctrl-btn,
.read-bar-panel .play-pause-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 76px;
  height: 34px;
  padding: 0 12px;
  box-sizing: border-box;
  border-radius: var(--radius-lg);
  border: 1px solid rgba(255, 255, 255, 0.07);
  background-color: rgba(255, 255, 255, 0.04);
  color: var(--c-text-secondary);
  font-size: 12px;
  cursor: pointer;
  transition: background-color 0.14s var(--ease-soft), color 0.14s var(--ease-soft);
}

.read-bar-panel .ctrl-btn:hover,
.read-bar-panel .play-pause-btn:hover {
  background-color: var(--c-primary-weak);
  color: var(--c-primary-text);
}

.read-bar-panel .setting-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 6px 8px;
  font-size: 12px;
  color: var(--c-text-secondary);
}

.read-bar-panel .close-btn {
  margin-left: auto;
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-lg);
  color: var(--c-text-tertiary);
  cursor: pointer;
}

.read-bar-panel .close-btn:hover {
  background-color: rgba(255, 255, 255, 0.06);
  color: var(--c-text);
}

body.mobile-scroll-read,
html.mobile-scroll-read
  -ms-overflow-style none
  scrollbar-width none

body.mobile-scroll-read::-webkit-scrollbar,
html.mobile-scroll-read::-webkit-scrollbar
  width 0 !important
  height 0 !important
  display none

.voice-list {
  .el-radio-button__inner {
    border-radius: var(--radius-md) !important;
    border-left: 1px solid var(--c-border);
    box-shadow: none;
  }
}
.night-theme {
  .voice-list {
    .el-radio-button {
      box-shadow: none !important;
    }
    .el-radio-button__inner {
      /* 原来用 --c-text-disabled(#555) 当背景和边框 —— 那是文字色，
         在 #121212 的底上比页面本身还亮，一列选项像一排灰块。
         未选中态应该是 background 用 elevated 一档、边框用 border。 */
      background-color: var(--c-bg-elevated);
      border-color: var(--c-border);
      color: var(--c-text-secondary);
    }
    .el-radio-button__inner:hover {
      color: var(--c-link);
    }
    .el-radio-button__orig-radio:checked+.el-radio-button__inner {
      background-color: var(--c-link);
      border-color: var(--c-link);
      color: var(--c-text-inverse);
      box-shadow: none;
    }
  }
}
.kindle-page {
  .day {
    .tool-icon {
      border: 1px solid var(--c-border);

      .icon-text {
        color: var(--c-text);
      }
    }

    .progress-tip {
      color: var(--c-text);
    }

    .cache-content-zone {
      color: var(--c-text);
    }

    .reader-bar-inner {

      .setting-title {
        color: rgba(0, 0, 0, 0.8);
      }

      .setting-value {
        color: var(--c-text);
      }
    }

    .bottom-bar, .top-bar {
      color: var(--c-text);
    }
  }
}
</style>
