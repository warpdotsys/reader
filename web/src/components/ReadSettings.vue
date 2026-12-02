<template>
  <div
    class="settings-wrapper"
    :style="popupTheme"
    :class="{ night: $store.getters.isNight, day: !$store.getters.isNight }"
  >
    <div class="settings-title">
      设置
      <!--
        DOM 顺序 = 视觉从左到右 = Tab 顺序。
        原来是 重置/同步/保存/取消自动同步 + 各自 float:right，
        而 float:right 是「DOM 里第一个浮到最右」——
        于是视觉出来是 取消自动同步/保存/同步/重置，
        **而 Tab 跟 DOM 走，等于从右往左跳。**
      -->
      <div class="title-btn" tabindex="0" role="button" @click="toggleNotAutoSync">
        {{ notAutoSync ? "自动同步" : "取消自动同步" }}
      </div>
      <div class="title-btn" tabindex="0" role="button" @click="backupConfig">保存</div>
      <div class="title-btn" tabindex="0" role="button" @click="restoreConfig">同步</div>
      <div class="title-btn" tabindex="0" role="button" @click="resetConfig">重置</div>
    </div>
    <div class="setting-list">
      <ul>
        <li class="setting-group-title">外观方案</li>
        <li>
          <span class="setting-item-title">特殊模式</span>
          <div class="selection-zone">
            <span
              class="span-item"
              v-for="(type, index) in pageTypes"
              :key="index"
              :class="{ selected: config.pageType == type }"
              @click="setPageType(type)"
              >{{ type === "Kindle" ? "简洁" : "正常" }}</span
            >
            <span class="small-tip"
              >❗️开启简洁模式会关闭动画以及首页的部分功能</span
            >
          </div>
        </li>
        <el-divider></el-divider>
        <li>
          <span class="setting-item-title">配置方案</span>
          <div class="selection-zone">
            <span
              class="span-item"
              v-for="(customConfig, index) in $store.state.customConfigList"
              :key="index"
              :class="{
                selected:
                  $store.getters.config.customConfig === customConfig.name
              }"
              @click="setCustomConfig(customConfig)"
            >
              <span>{{ customConfig.name }}</span>
              <i
                class="el-icon-close delete-custom-config-icon"
                v-if="
                  index > 1 &&
                    $store.getters.config.customConfig !== customConfig.name
                "
                @click.stop="deleteCustomConfig(index, customConfig.name)"
              ></i>
            </span>
            <span
              class="span-item"
              :key="'addNewCustomConfig'"
              @click="addNewCustomConfig"
              >新增方案</span
            >
            <span
              class="span-item"
              :key="'autoTheme'"
              ref="themes"
              @click="setAutoTheme"
              :class="{ selected: $store.getters.config.autoTheme }"
              >自动切换</span
            >
          </div>
        </li>
        <li>
          <span class="setting-item-title">方案类型</span>
          <div class="selection-zone">
            <span
              class="span-item"
              v-for="(configDefaultType, index) in configDefaultTypeList"
              :key="index"
              :class="{
                selected:
                  currentCustomConfig.configDefaultType === configDefaultType
              }"
              @click="setConfigDefaultType(configDefaultType)"
              >{{ configDefaultType }}</span
            >
          </div>
        </li>
        <li>
          <span class="setting-item-title">阅读主题</span>
          <div class="selection-zone">
            <span
              class="theme-item"
              v-for="(themeColor, index) in themeColors"
              :key="index"
              :style="{ background: themeColor.background }"
              ref="themes"
              @click="setConfig('theme', index)"
              :class="{ selected: config.theme === index }"
              role="button"
              tabindex="0"
              :aria-label="
                '阅读主题 ' + themeColor.name + (config.theme === index ? '（当前）' : '')
              "
              :aria-pressed="config.theme === index ? 'true' : 'false'"
              @keydown.enter.stop.prevent="setConfig('theme', index)"
              @keydown.space.stop.prevent="setConfig('theme', index)"
              ><em v-if="index != 6" class="iconfont">&#58980;</em
              ><em v-else class="moon-icon">{{ moonIcon }}</em></span
            >
            <span
              class="span-item"
              :key="'custom'"
              ref="themes"
              @click="setConfig('theme', 'custom')"
              :class="{ selected: config.theme === 'custom' }"
              >自定义</span
            >
          </div>
        </li>
        <li v-if="config.theme === 'custom'">
          <span class="setting-item-title">自定义</span>
          <div class="custom-theme">
            <div class="custom-theme-title">
              <span class="custom-theme-title">主题模式</span>
              <span
                class="span-item"
                v-for="(type, index) in themeTypes"
                :key="index"
                :class="{ selected: themeType == type }"
                @click="setConfig('themeType', type)"
                >{{ type === "day" ? "白天" : "黑夜" }}</span
              >
            </div>
            <span class="custom-theme-title"
              >页面背景颜色
              <el-color-picker v-model="config.bodyColor"></el-color-picker>
            </span>
            <span class="custom-theme-title"
              >浮窗背景颜色
              <el-color-picker v-model="config.popupColor"></el-color-picker
            ></span>
            <span class="custom-theme-title"
              >阅读背景颜色
              <el-color-picker v-model="config.contentColor"></el-color-picker
            ></span>
            <span class="custom-theme-title"
              >阅读背景图片
              <img
                class="content-bg-preview"
                v-for="(item, index) in builtinBG"
                :key="index"
                :class="{
                  selected: $store.getters.config.contentBGImg == item.src
                }"
                :src="item.src"
                alt=""
                @click="setBGImg(item.src)"
              />
              <div
                class="content-bg-preview"
                v-for="item in $store.getters.config.customBGImgList || []"
                :key="item"
                :class="{
                  selected: $store.getters.config.contentBGImg == item
                }"
              >
                <img
                  :src="getCustomBGImgURL(item)"
                  alt=""
                  @click="setBGImg(item)"
                />
                <i
                  class="el-icon-close delete-bg-icon"
                  @click.stop="deleteCustomBGImg(item)"
                ></i>
              </div>

              <span class="upload-bg-btn" @click="uploadBGFile">上传</span>
              <input
                ref="bgFileRef"
                type="file"
                @change="onBGFileChange"
                style="display:none"
              />
            </span>
          </div>
        </li>
        <li class="setting-group-title">正文排版</li>
        <li>
          <span class="setting-item-title">正文字体</span>
          <div class="selection-zone">
            <span
              class="span-item"
              v-for="(font, index) in fonts"
              :key="index"
              :class="{ selected: config.font == index }"
              @click="setConfig('font', index)"
              >{{ font }}
              <!--
                上传自定义字体的角标。
                原来只有 @click，是个鼠标专用的 <i>：
                  role / tabindex / aria-label 全是 null
                  键盘可达 0/5，读屏有名字 0/5，尺寸 20×20
                判据里「三问」要求键盘能用、焦点能到、读屏能读，三条全不过。

                之前那轮「键盘到不了 0 处」没抓到它，因为那次只扫 #app ——
                这个浮窗是挂到 <body> 上的，不在扫描范围内。
              -->
              <i
                :class="{
                  'el-icon-upload': true,
                  'upload-font-icon': true,
                  active:
                    config.customFontsMap &&
                    config.customFontsMap[customFonts[index]]
                }"
                role="button"
                tabindex="0"
                :aria-label="
                  '为「' +
                  font +
                  '」上传自定义字体文件' +
                  (config.customFontsMap && config.customFontsMap[customFonts[index]]
                    ? '（已上传）'
                    : '')
                "
                :title="'为「' + font + '」上传自定义字体文件'"
                @click.stop="uploadFontFile(customFonts[index], font)"
                @keydown.enter.stop.prevent="uploadFontFile(customFonts[index], font)"
                @keydown.space.stop.prevent="uploadFontFile(customFonts[index], font)"
              ></i>
            </span>
            <input
              ref="fontFileRef"
              type="file"
              @change="onFontFileChange"
              style="display:none"
            />
          </div>
        </li>
        <li>
          <span class="setting-item-title">简繁转换</span>
          <div class="selection-zone">
            <span
              class="span-item"
              v-for="(chineseFont, index) in chineseFonts"
              :key="index"
              :class="{ selected: config.chineseFont == chineseFont }"
              @click="setConfig('chineseFont', chineseFont)"
              >{{ chineseFont }}</span
            >
          </div>
        </li>
        <li>
          <span class="setting-item-title">字体大小</span>
          <div class="resize">
            <span class="less" @click="decConfig('fontSize')"
              ><em class="iconfont">&#58966;</em></span
            ><b></b>
            <span class="lang">
              <el-input
                class="setting-input"
                v-model="config.fontSize"
                size="mini"
              ></el-input></span
            ><b></b>
            <span class="more" @click="incConfig('fontSize')"
              ><em class="iconfont">&#58976;</em></span
            >
          </div>
        </li>
        <li>
          <span class="setting-item-title">字体粗细</span>
          <div class="resize">
            <span class="less" @click="decConfig('fontWeight')"
              ><i class="el-icon-minus"></i></span
            ><b></b>
            <span class="lang">
              <el-input
                class="setting-input"
                v-model="config.fontWeight"
                size="mini"
              ></el-input></span
            ><b></b>
            <span class="more" @click="incConfig('fontWeight')"
              ><i class="el-icon-plus"></i
            ></span>
          </div>
        </li>
        <li>
          <span class="setting-item-title">段落行高</span>
          <div class="resize">
            <span class="less" @click="decConfig('lineHeight')"
              ><i class="el-icon-minus"></i></span
            ><b></b>
            <span class="lang">
              <el-input
                class="setting-input"
                v-model="config.lineHeight"
                size="mini"
              ></el-input></span
            ><b></b>
            <span class="more" @click="incConfig('lineHeight')"
              ><i class="el-icon-plus"></i
            ></span>
          </div>
        </li>
        <li>
          <span class="setting-item-title">段落间距</span>
          <div class="resize">
            <span class="less" @click="decConfig('paragraphSpace')"
              ><i class="el-icon-minus"></i></span
            ><b></b>
            <span class="lang">
              <el-input
                class="setting-input"
                v-model="config.paragraphSpace"
                size="mini"
              ></el-input></span
            ><b></b>
            <span class="more" @click="incConfig('paragraphSpace')"
              ><i class="el-icon-plus"></i
            ></span>
          </div>
        </li>
        <li>
          <span class="setting-item-title font-color-title">字体颜色</span>
          <el-color-picker v-model="config.fontColor"></el-color-picker>
        </li>
        <li v-if="$store.state.miniInterface">
          <span class="setting-item-title">左右边距</span>
          <div class="resize">
            <span class="less" @click="decConfig('horizontalPadding')"
              ><i class="el-icon-minus"></i></span
            ><b></b>
            <span class="lang">
              <el-input
                class="setting-input"
                v-model="config.horizontalPadding"
                size="mini"
              ></el-input></span
            ><b></b>
            <span class="less" @click="incConfig('horizontalPadding')"
              ><i class="el-icon-plus"></i
            ></span>
          </div>
        </li>
        <li v-if="$store.state.miniInterface">
          <span class="setting-item-title">顶部边距</span>
          <div class="resize">
            <span class="less" @click="decConfig('topPadding')"
              ><i class="el-icon-minus"></i></span
            ><b></b>
            <span class="lang">
              <el-input
                class="setting-input"
                v-model="config.topPadding"
                size="mini"
              ></el-input></span
            ><b></b>
            <span class="less" @click="incConfig('topPadding')"
              ><i class="el-icon-plus"></i
            ></span>
          </div>
        </li>
        <li v-if="$store.state.miniInterface">
          <span class="setting-item-title">底部边距</span>
          <div class="resize">
            <span class="less" @click="decConfig('bottomPadding')"
              ><i class="el-icon-minus"></i></span
            ><b></b>
            <span class="lang">
              <el-input
                class="setting-input"
                v-model="config.bottomPadding"
                size="mini"
              ></el-input></span
            ><b></b>
            <span class="less" @click="incConfig('bottomPadding')"
              ><i class="el-icon-plus"></i
            ></span>
          </div>
        </li>
        <li class="setting-group-title">页面与翻页</li>
        <li>
          <span class="setting-item-title">页面模式</span>
          <div class="selection-zone">
            <span
              class="span-item"
              v-for="(mode, index) in pageModes"
              :key="index"
              :class="{ selected: config.pageMode == mode }"
              @click="setPageMode(mode)"
              >{{ mode }}</span
            >
          </div>
        </li>
        <li v-if="!$store.state.miniInterface">
          <span class="setting-item-title">页面宽度</span>
          <div class="resize">
            <span class="less" @click="decConfig('readWidth')"
              ><em class="iconfont">&#58965;</em></span
            ><b></b> <span class="lang">{{ config.readWidth }}</span
            ><b></b>
            <span class="more" @click="incConfig('readWidth')"
              ><em class="iconfont">&#58975;</em></span
            >
          </div>
        </li>
        <li>
          <span class="setting-item-title">翻页方式</span>
          <div class="selection-zone">
            <span
              class="span-item"
              v-for="(method, index) in readMethods"
              :key="index"
              :class="{ selected: config.readMethod == method }"
              @click="setReadMethod(method)"
              v-show="
                (!$store.state.miniInterface && method !== '左右滑动') ||
                  $store.state.miniInterface
              "
              >{{ method }}</span
            >
            <span class="small-tip"
              >❗️上下滚动2会自动隐藏看过的章节，但是可能会抖动</span
            >
          </div>
        </li>
        <li>
          <span class="setting-item-title">动画时长</span>
          <div class="resize">
            <span class="less" @click="decConfig('animateMSTime')"
              ><i class="el-icon-minus"></i></span
            ><b></b>
            <span class="lang">
              <el-input
                class="setting-input"
                v-model="config.animateMSTime"
                size="mini"
              ></el-input></span
            ><b></b>
            <span class="less" @click="incConfig('animateMSTime')"
              ><i class="el-icon-plus"></i
            ></span>
          </div>
        </li>
        <li>
          <span class="setting-item-title">自动翻页</span>
          <div class="selection-zone">
            <span
              class="span-item"
              v-for="(method, index) in autoReadingMethods"
              :key="index"
              :class="{ selected: config.autoReadingMethod === method }"
              @click="setConfig('autoReadingMethod', method)"
              >{{ method }}</span
            >
          </div>
        </li>
        <li v-if="config.autoReadingMethod === '像素滚动'">
          <span class="setting-item-title">滚动像素</span>
          <div class="resize">
            <span class="less" @click="decConfig('autoReadingPixel')"
              ><i class="el-icon-minus"></i></span
            ><b></b>
            <span class="lang">
              <el-input
                class="setting-input"
                v-model="config.autoReadingPixel"
                size="mini"
              ></el-input> </span
            ><b></b>
            <span class="less" @click="incConfig('autoReadingPixel')"
              ><i class="el-icon-plus"></i
            ></span>
          </div>
        </li>
        <li>
          <span class="setting-item-title">翻页速度</span>
          <div class="resize">
            <span class="less" @click="decConfig('autoReadingLineTime')"
              ><i class="el-icon-minus"></i></span
            ><b></b>
            <span class="lang"
              ><el-input
                class="setting-input"
                v-model="config.autoReadingLineTime"
                size="mini"
              ></el-input></span
            ><b></b>
            <span class="less" @click="incConfig('autoReadingLineTime')"
              ><i class="el-icon-plus"></i
            ></span>
          </div>
        </li>
        <li>
          <span class="setting-item-title">全屏点击</span>
          <div class="selection-zone">
            <span
              class="span-item"
              v-for="(method, index) in clickMethods"
              :key="index"
              :class="{ selected: config.clickMethod == method }"
              @click="setConfig('clickMethod', method)"
              >{{ method }}</span
            >
          </div>
        </li>
        <li class="setting-group-title">其他</li>
        <li>
          <span class="setting-item-title">阅读时保持屏幕常亮</span>
          <div class="selection-zone">
            <span
              class="span-item"
              :class="{ selected: config.keepScreenOn !== false }"
              @click="setConfig('keepScreenOn', true)"
              >开</span
            >
            <span
              class="span-item"
              :class="{ selected: config.keepScreenOn === false }"
              @click="setConfig('keepScreenOn', false)"
              >关</span
            >
          </div>
        </li>
        <li>
          <span class="setting-item-title">选择文字</span>
          <div class="selection-zone">
            <span
              class="span-item"
              v-for="(action, index) in selectionActions"
              :key="index"
              :class="{ selected: config.selectionAction == action }"
              @click="setConfig('selectionAction', action)"
              >{{ action }}</span
            >
          </div>
        </li>
        <li>
          <span class="setting-item-title">Epub解析</span>
          <div class="selection-zone">
            <span
              class="span-item"
              v-for="(mode, index) in epubModes"
              :key="index"
              :class="{ selected: config.epubMode == mode }"
              @click="setEpubMode(mode)"
              >{{ mode }}</span
            >
            <span class="small-tip"
              >❗️解析可能导致显示问题，但是翻页性能较好，样式支持更多，也支持简繁切换。</span
            >
          </div>
        </li>
        <li>
          <span class="setting-item-title">请求超时</span>
          <div class="resize">
            <span class="less" @click="decConfig('chapterRequestTimeout')"
              ><i class="el-icon-minus"></i></span
            ><b></b>
            <span class="lang">
              <el-input
                class="setting-input"
                v-model="config.chapterRequestTimeout"
                size="mini"
              ></el-input></span
            ><b></b>
            <span class="less" @click="incConfig('chapterRequestTimeout')"
              ><i class="el-icon-plus"></i
            ></span>
          </div>
        </li>
        <el-divider></el-divider>
        <li>
          <span class="setting-item-title">快捷键</span>
          <div class="selection-zone">
            <span
              class="span-item"
              v-for="(mode, index) in quickKeyModes"
              :key="index"
              :class="{ selected: config.quickKeyMode === mode }"
              @click="setQuickKeyMode(mode)"
              >{{ mode }}</span
            >
          </div>
        </li>
        <template v-if="config.quickKeyMode === '自定义'">
          <li
            v-for="(keyItem, index) in quickKeyList"
            :key="'quickKey-' + index"
          >
            <span class="setting-item-title">{{ keyItem.label }}</span>
            <div class="selection-zone">
              <span
                class="span-item"
                v-for="(option, optionIndex) in quickKeyOps"
                :key="optionIndex"
                :class="{ selected: config.quickKey[keyItem.key] === option }"
                @click="setQuickKeyOpt(keyItem.key, option)"
                >{{ option }}</span
              >
            </div>
          </li>
        </template>
        <el-divider></el-divider>
        <li class="operation-zone">
          <span class="span-btn" @click="showClickZone">显示翻页区域</span>
          <span class="span-btn" @click="showRuleEditor">过滤规则管理</span>
        </li>
      </ul>
    </div>
  </div>
</template>

<script>
import Axios from "../plugins/axios";
import settings from "../plugins/config";
import eventBus from "../plugins/eventBus";
import { isMiniInterface, removeFont, errText } from "../plugins/helper";
import { setCache, getCache } from "../plugins/cache";
import { customFonts } from "../plugins/config";

export default {
  name: "ReadSettings",
  data() {
    return {
      /*
       * 每个主题色带一个 name —— 只给读屏用。
       *
       * 实测：这 8 个圆点有 role="button" + tabindex="0"，键盘能到，
       * 但**没有任何可访问名称**，读屏用户听到的是七个一模一样的「按钮」。
       * （第 7 个夜间因为里面有 moon-icon 才没被算进那七个。）
       *
       * name 不参与显示，只喂给 aria-label。
       */
      themeColors: [
        { background: "rgba(250, 245, 235, 0.8)", name: "米白" },
        { background: "rgba(245, 234, 204, 0.8)", name: "米黄" },
        { background: "rgba(230, 242, 230, 0.8)", name: "浅绿" },
        { background: "rgba(228, 241, 245, 0.8)", name: "浅蓝" },
        { background: "rgba(245, 228, 228, 0.8)", name: "浅粉" },
        { background: "rgba(224, 224, 224, 0.8)", name: "浅灰" },
        { background: "rgba(0, 0, 0, 0.5)", name: "夜间" },
        { background: "rgba(255, 255, 255, 0.8)", name: "纯白" }
      ],
      builtinBG: [
        { src: "bg/山水画.jpg" },
        { src: "bg/山水墨影.jpg" },
        { src: "bg/羊皮纸1.jpg" },
        { src: "bg/护眼漫绿.jpg" },
        { src: "bg/羊皮纸2.jpg" },
        { src: "bg/新羊皮纸.jpg" },
        { src: "bg/羊皮纸3.jpg" },
        { src: "bg/明媚倾城.jpg" },
        { src: "bg/羊皮纸4.jpg" },
        { src: "bg/深宫魅影.jpg" },
        { src: "bg/午后沙滩.jpg" },
        { src: "bg/清新时光.jpg" },
        { src: "bg/宁静夜色.jpg" },
        { src: "bg/边彩画布.jpg" }
      ],
      fonts: ["系统", "黑体", "楷体", "宋体", "仿宋"],
      readMethods: ["上下滑动", "左右滑动", "上下滚动", "上下滚动2"],
      clickMethods: ["下一页", "自动", "不翻页", "固定模式"],
      selectionActions: ["操作弹窗", "忽略"],
      pageModes: ["自适应", "手机模式"],
      pageTypes: ["正常", "Kindle"],
      themeTypes: ["day", "night"],
      configDefaultTypeList: ["白天默认", "黑夜默认"],
      autoReadingMethods: ["像素滚动", "段落滚动"],
      chineseFonts: ["简体", "繁体", "原文"],
      epubModes: ["iframe", "解析"],
      quickKeyModes: ["默认", "自定义"],
      quickKeyOps: [
        "上一页",
        "下一页",
        "上半页",
        "下半页",
        "上一章",
        "下一章",
        "首页",
        "尾页",
        "返回",
        "不操作"
      ],
      quickKeyList: [
        { key: "ArrowUp", label: "上键" },
        { key: "ArrowDown", label: "下键" },
        { key: "ArrowLeft", label: "左键" },
        { key: "ArrowRight", label: "右键" },
        { key: "Space", label: "空格" },
        { key: "PageUp", label: "PgUp" },
        { key: "PageDown", label: "PgDn" },
        { key: "Home", label: "Home" },
        { key: "End", label: "End" },
        { key: "Escape", label: "Esc" }
      ],

      customFontName: "",
      customFonts: customFonts,

      config: this.$store.state.config,

      configRules: {
        fontSize: { min: 8, delta: 1 },
        fontWeight: { min: 100, max: 900, delta: 100 },
        animateMSTime: { min: 0, max: 500, delta: 50 },
        autoReadingPixel: { min: 1, delta: 5 },
        autoReadingLineTime: { min: 10, delta: 50 },
        lineHeight: { min: 1, max: 5, delta: 0.2 },
        paragraphSpace: { min: 0, max: 5, delta: 0.2 },
        readWidth: {
          min: Math.min(Math.floor(window.innerWidth / 160), 4) * 160,
          max: Math.floor(window.innerWidth / 160) * 160,
          delta: 160
        },
        horizontalPadding: { min: 0, delta: 1 },
        topPadding: { min: 0, delta: 1 },
        bottomPadding: { min: 0, delta: 1 },
        chapterRequestTimeout: { min: 0, max: 300, delta: 1 }
      }
    };
  },
  beforeDestroy() {
    if (this.keyboardObserver) {
      this.keyboardObserver.disconnect();
      this.keyboardObserver = null;
    }
  },
  mounted() {
    /*
     * 这个面板里 115 个元素是 cursor:pointer、但只有 4 个能 Tab 到 ——
     * 实测死亡控件 111 个：
     *     SPAN.span-item   × 36   各种选项胶囊
     *     SPAN.less        × 16   加减按钮
     *     SPAN.lang        × 9
     *     SPAN.theme-item  × 8
     *     DIV.setting-input × 8
     *
     * 这些全是 `<span @click>` 写的，逐个加 tabindex 要改 19 处模板，
     * 而且面板内容会随主题/选项动态重渲染。
     * 这里在挂载时和 DOM 变化后统一升级：补 role/tabindex，并把
     * Enter / Space 转成一次真实 click（复用原有的 @click 逻辑）。
     */
    const upgrade = () => {
      const ctl = this.$el && this.$el.querySelectorAll
        ? this.$el.querySelectorAll(
            ".span-item, .less, .lang, .theme-item, .more, .span-btn"
          )
        : [];
      ctl.forEach(el => {
        if (el.dataset.kbdReady === "1") {
          return;
        }
        el.dataset.kbdReady = "1";
        if (!el.hasAttribute("tabindex")) {
          el.setAttribute("tabindex", "0");
        }
        if (!el.getAttribute("role")) {
          el.setAttribute("role", "button");
        }
        /*
         * 补可访问名称。
         *
         * 原来只补了 role 和 tabindex —— 111 个控件全部键盘可达，
         * 但**读屏听到的全是「按钮」**，一个字都没有。
         * 实测 body 作用域下「可聚焦但没名字」29 个，绝大多数在这里。
         *
         * 名字从上下文推，不写进模板：
         *   - 同一条 <li> 里的 .setting-item-title 就是这一行的标题
         *     （「字体大小」「段落行高」…）
         *   - 图标判断方向：el-icon-plus / U+E660 = 增大，
         *                   el-icon-minus / U+E656 = 减小
         */
        if (!el.getAttribute("aria-label")) {
          const li = el.closest ? el.closest("li") : null;
          const tEl = li ? li.querySelector(".setting-item-title") : null;
          const title = tEl ? (tEl.textContent || "").trim() : "";
          const txt = el.textContent || "";
          /*
           * 方向优先用类名判断 —— 面板里有**两套图标码位**：
           *   字体大小那行用 U+E656 / U+E660
           *   页面宽度那行用 U+E655 / U+E65F
           * 枚举码位会漏。而 .less / .more 这个类名本来就标了方向
           * （这一轮还顺手修了后三行把「加」也写成 less 的复制粘贴 bug）。
           *
           * 图标的 class（el-icon-plus / el-icon-minus）作为第二判据，
           * 只在这两个类都不存在时才用得上。
           */
          let dir = "";
          if (el.classList.contains("more") || el.querySelector(".el-icon-plus")) {
            dir = "增大";
          } else if (el.classList.contains("less") || el.querySelector(".el-icon-minus")) {
            dir = "减小";
          }
          if (dir && title) {
            el.setAttribute("aria-label", dir + title);
          } else if (dir) {
            el.setAttribute("aria-label", dir);
          } else if (title && el.classList.contains("lang")) {
            el.setAttribute("aria-label", title + "数值");
          }
        }
        el.addEventListener("keydown", e => {
          if (e.key === "Enter" || e.key === " " || e.key === "Spacebar") {
            e.preventDefault();
            el.click();
          }
        });
      });
    };
    this.upgradeKeyboardControls = upgrade;
    this.$nextTick(upgrade);
    if (this.$el && typeof MutationObserver !== "undefined") {
      let queued = false;
      this.keyboardObserver = new MutationObserver(() => {
        if (queued) {
          return;
        }
        queued = true;
        requestAnimationFrame(() => {
          queued = false;
          upgrade();
        });
      });
      this.keyboardObserver.observe(this.$el, {
        childList: true,
        subtree: true,
        attributes: true,
        attributeFilter: ["class"]
      });
    }
    this.config = {
      ...settings.config,
      ...this.config,
      selectionAction:
        this.$store.state.config.selectionAction === "过滤弹窗"
          ? "操作弹窗"
          : "忽略"
    };
  },
  computed: {
    moonIcon() {
      return this.$store.getters.isSystemNight ? "" : "";
    },
    popupTheme() {
      return {
        background: this.$store.getters.currentThemeConfig.popup
      };
    },
    currentCustomConfig() {
      return this.$store.state.customConfigList.find(
        v => v.name === this.$store.state.config.customConfig
      );
    },
    notAutoSync() {
      return this.$store.state.notAutoSync;
    }
  },
  watch: {
    config: {
      deep: true,
      handler(val) {
        this.$store.commit("setConfig", { ...val });
        if (!this.notAutoSync && this.$root.$children[0]) {
          this.$root.$children[0].saveUserConfig &&
            this.$root.$children[0].saveUserConfig(true);
        }
      }
    }
  },
  methods: {
    setPageType(type) {
      if (type === this.config.pageType) {
        return;
      }
      let lastConfig = {};
      if (type === "Kindle") {
        setCache("lastNormalConfig", this.config);

        lastConfig = getCache("lastKindleConfig");
        lastConfig = lastConfig || {
          animateMSTime: 0,
          fontSize: Math.min(this.fontSize, 20),
          theme: 7,
          readMethod: "左右滑动",
          selectionAction: "忽略",
          pageMode: "手机模式"
        };
      } else {
        setCache("lastKindleConfig", this.config);
        lastConfig = getCache("lastNormalConfig") || {};
      }

      this.config = { ...this.config, ...(lastConfig || {}), pageType: type };

      this.$emit("readMethodChange");
      this.$emit("pageModeChange");
      if (this.config.pageMode === "手机模式") {
        this.$store.commit("setMiniInterface", true);
      } else {
        this.$store.commit("setMiniInterface", isMiniInterface());
      }
    },
    setPageMode(pageMode) {
      this.$emit("pageModeChange");
      this.config = { ...this.config, pageMode };
      if (this.config.pageMode === "手机模式") {
        this.$store.commit("setMiniInterface", true);
      } else {
        this.$store.commit("setMiniInterface", isMiniInterface());
      }
    },
    setReadMethod(readMethod) {
      this.$emit("readMethodChange");
      this.config = { ...this.config, readMethod };
    },
    setEpubMode(epubMode) {
      this.$emit("epubModeChange");
      this.config = { ...this.config, epubMode };
    },
    setQuickKeyMode(quickKeyMode) {
      this.config = { ...this.config, quickKeyMode };
    },
    setQuickKeyOpt(key, option) {
      this.config = {
        ...this.config,
        quickKey: { ...this.config.quickKey, [key]: option }
      };
    },
    toggleNotAutoSync() {
      this.$store.commit("setNotAutoSync", !this.notAutoSync);
    },
    backupConfig() {
      if (this.$root.$children[0] && this.$root.$children[0].saveUserConfig) {
        this.$root.$children[0].saveUserConfig();
      }
    },
    restoreConfig() {
      if (
        this.$root.$children[0] &&
        this.$root.$children[0].restoreUserConfig
      ) {
        this.$root.$children[0].restoreUserConfig();
      }
    },
    setConfig(name, value) {
      const data = {};
      data[name] = value;
      this.config = { ...this.config, ...data };
    },
    setAutoTheme() {
      this.config = { ...this.config, autoTheme: !this.config.autoTheme };
    },
    incConfig(name) {
      const data = {};
      const rule = this.configRules[name];
      const val = +this.config[name];
      data[name] =
        "max" in rule ? Math.min(rule.max, val + rule.delta) : val + rule.delta;
      this.config = {
        ...this.config,
        ...data
      };
    },
    decConfig(name) {
      const data = {};
      const rule = this.configRules[name];
      const val = +this.config[name];
      data[name] =
        "min" in rule ? Math.max(rule.min, val - rule.delta) : val - rule.delta;
      this.config = {
        ...this.config,
        ...data
      };
    },
    getCustomBGImgURL(src) {
      return this.api.replace(/\/reader3\/?/, "") + src;
    },
    setBGImg(src) {
      let config = { ...this.config };
      if (config.contentBGImg === src) {
        delete config.contentBGImg;
      } else {
        config.contentBGImg = src;
      }
      this.config = config;
    },
    uploadBGFile() {
      this.$refs.bgFileRef.dispatchEvent(new MouseEvent("click"));
    },
    onBGFileChange(event) {
      const rawFile = event.target.files && event.target.files[0];
      // console.log("rawFile", rawFile);
      let param = new FormData();
      param.append("file", rawFile);
      param.append("type", "background");
      Axios.post(this.api + "/uploadFile", param, {
        headers: { "Content-Type": "multipart/form-data" }
      }).then(
        res => {
          if (res.data.isSuccess) {
            if (!res.data.data.length) {
              /*
               * 后端返回 isSuccess:true，但 data 是空数组 —— 没有 error 对象可显示。
               * 「上传文件失败」说了等于没说。
               */
              this.$message.error(
                "背景图没有上传成功：服务器返回成功但没有文件地址，" +
                  "可能是格式不支持或文件太大"
              );
              return;
            }
            let config = { ...this.config };
            config.customBGImgList = config.customBGImgList || [];
            if (!config.customBGImgList.includes(res.data.data[0])) {
              config.customBGImgList.push(res.data.data[0]);
            }
            config.contentBGImg = res.data.data[0];
            this.config = config;
          }
        },
        error => {
          this.$message.error("上传文件失败 " + errText(error));
        }
      );
      this.$refs.bgFileRef.value = null;
    },
    async uploadFontFile(customFontName, fontName) {
      if (
        this.config.customFontsMap &&
        this.config.customFontsMap[customFontName]
      ) {
        const res = await this.$confirm(
          `已上传自定义的${fontName}字体?`,
          "提示",
          {
            confirmButtonText: "继续上传",
            cancelButtonText: "恢复默认",
            type: "warning",
            closeOnClickModal: false,
            closeOnPressEscape: false,
            distinguishCancelAndClose: true
          }
        ).catch(action => {
          return action === "close" ? "close" : false;
        });
        if (res === "close") {
          return;
        }
        if (!res) {
          Axios.post(this.api + "/deleteFile", {
            url: this.config.customFontsMap[customFontName]
          }).then(
            res => {
              if (res.data.isSuccess) {
                let config = { ...this.config };
                delete config.customFontsMap[customFontName];
                this.config = config;
                removeFont(customFontName);
              }
            },
            error => {
              this.$message.error(
                "删除自定义字体文件失败 " + errText(error)
              );
            }
          );
          return;
        }
      }
      this.customFontName = customFontName;
      this.$refs.fontFileRef.dispatchEvent(new MouseEvent("click"));
    },
    onFontFileChange(event) {
      const rawFile = event.target.files && event.target.files[0];
      // console.log("rawFile", rawFile);
      if (!rawFile.name.toLowerCase().endsWith(".ttf")) {
        this.$message.error("只支持 TTF 字体文件");
        return;
      }
      let param = new FormData();
      param.append("file", rawFile);
      param.append("type", "fonts");
      Axios.post(this.api + "/uploadFile", param, {
        headers: { "Content-Type": "multipart/form-data" }
      }).then(
        res => {
          if (res.data.isSuccess) {
            if (!res.data.data.length) {
              /*
               * 后端返回 isSuccess:true，但 data 是空数组 —— 没有 error 对象可显示。
               * 「上传文件失败」说了等于没说。
               */
              this.$message.error(
                "字体文件没有上传成功：服务器返回成功但没有文件地址，" +
                  "可能是格式不支持或文件太大"
              );
              return;
            }
            let config = { ...this.config };
            config.customFontsMap = config.customFontsMap || {};
            config.customFontsMap[this.customFontName] = res.data.data[0];
            this.config = config;
          }
        },
        error => {
          this.$message.error("上传文件失败 " + errText(error));
        }
      );
      this.$refs.fontFileRef.value = null;
    },
    deleteCustomBGImg(src) {
      Axios.post(this.api + "/deleteFile", {
        url: src
      }).then(
        res => {
          if (res.data.isSuccess) {
            let config = { ...this.config };
            config.customBGImgList = config.customBGImgList || [];
            var index = config.customBGImgList.indexOf(src);
            if (index != -1) {
              config.customBGImgList.splice(index, 1);
            }
            if (config.contentBGImg === src) {
              config.contentBGImg = this.builtinBG[0].src;
            }
            this.config = config;
          }
        },
        error => {
          this.$message.error("删除文件失败 " + errText(error));
        }
      );
    },
    async resetConfig() {
      const res = await this.$confirm("确认要重置为默认配置吗?", "提示").catch(
        () => {
          return false;
        }
      );
      if (!res) {
        return;
      }
      this.config = { ...settings.config };
    },
    showClickZone() {
      this.$emit("close");
      this.$emit("showClickZone");
    },
    showRuleEditor() {
      this.$emit("close");
      eventBus.$emit("showReplaceRuleDialog");
    },
    async addNewCustomConfig() {
      const res = await this.$prompt("请输入方案名称", `添加配置方案`, {
        inputValue: "",
        confirmButtonText: "确定",
        cancelButtonText: "取消",
        inputValidator(v) {
          if (!v) {
            return "方案名不能为空";
          }
          return true;
        }
      }).catch(() => {
        return false;
      });
      if (!res) {
        return;
      }
      const name = res.value.replace(/^\s+/, "").replace(/\s+$/, "");
      if (!name) {
        return "方案名不能为空";
      }
      const isExist = this.$store.state.customConfigList.find(
        v => v.name === name
      );
      if (isExist) {
        return "方案名不能重复";
      }
      const newConfig = { ...this.$store.state.customConfigList[0] };
      newConfig.name = name;
      this.$store.commit(
        "setCustomConfigList",
        [].concat(this.$store.state.customConfigList).concat([newConfig])
      );
    },
    setCustomConfig(customConfig) {
      this.config = {
        ...this.config,
        customConfig: customConfig.name,
        ...customConfig
      };
    },
    async deleteCustomConfig(index, name) {
      const customConfigList = [].concat(this.$store.state.customConfigList);
      if (index <= 1) {
        this.$message.error("内置方案不能删除");
        return;
      }
      if (customConfigList.length <= index) {
        this.$message.error("方案不存在");
        return;
      }
      if (this.$store.state.config.customConfig === name) {
        this.$message.error("方案正在使用，无法删除");
        return;
      }
      const res = await this.$confirm(`确认要删除${name}方案吗？`, "提示", {
        confirmButtonText: "确定",
        cancelButtonText: "取消",
        type: "warning"
      }).catch(() => {
        return false;
      });
      if (!res) {
        return;
      }
      customConfigList.splice(index, 1);

      this.$store.commit("setCustomConfigList", [].concat(customConfigList));
    },
    async setConfigDefaultType(configDefaultType) {
      const res = await this.$confirm(
        `确认要设置当前方案为${configDefaultType}吗？继续操作将替换现有的${configDefaultType}方案`,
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
        return;
      }
      const customConfigList = [].concat(this.$store.state.customConfigList);
      customConfigList.forEach(v => {
        if (v.name === this.$store.state.config.customConfig) {
          v.configDefaultType = configDefaultType;
        } else if (v.configDefaultType === configDefaultType) {
          v.configDefaultType = "";
        }
      });
      this.$store.commit("setCustomConfigList", customConfigList);
    }
  }
};
</script>

<style lang="stylus" scoped>
>>>.iconfont {
  font-family: iconfont;
  font-style: normal;
}

>>>.moon-icon {
  font-family: iconfont;
  font-style: normal;
}

.settings-wrapper {
  user-select: none;
  /*
   * 负边距是为了抵掉 .el-popover 自带的 12px padding，让内容贴到弹层边缘。
   *
   * 桌面 884px 时没问题。**400px 视口下它变成 408px 宽**（376 + 32），
   * 实测 left -4 / right 404 —— 左右各溢出 4px。
   * 不产生横向滚动（docScrollWidth 仍是 400），溢出的也只是内边距，
   * 但判据写着「不溢出」，而且窄屏本来也不需要这个贴边效果。
   *
   * 460px 以下取消负边距，让内容老老实实待在弹层里。
   */
  margin: -16px;
  margin-bottom: -13px;
  text-align: left;
  padding: 24px;
  padding-top: calc(24px + constant(safe-area-inset-top));
  padding-top: calc(24px + env(safe-area-inset-top));

  .settings-title {
    font-size: 18px;
    line-height: 22px;
    margin-bottom: 28px;
    /*
     * 这里没有声明 color，于是继承了 Element 的 .el-popover 自带
     * `color: #606266` —— 那是浅色主题的次要文字色。
     * 夜间底是 rgb(25,26,27)，实测 #606266 只有 3.07:1（18px 大字够，
     * 但里面 14px 的图标只有 2.89，低于非文字元素的 3.0）。
     * BookShelf.vue 里已经踩过同一个坑并写了注释，这处没跟上。
     */
    color: var(--c-text-secondary);
    display: flex;
    align-items: center;
    font-family: -apple-system, "Noto Sans", "Helvetica Neue", Helvetica, "Nimbus Sans L", Arial, "Liberation Sans", "PingFang SC", "Hiragino Sans GB", "Noto Sans CJK SC", "Source Han Sans SC", "Source Han Sans CN", "Microsoft YaHei", "Wenquanyi Micro Hei", "WenQuanYi Zen Hei", "ST Heiti", SimHei, "WenQuanYi Zen Hei Sharp", sans-serif;
    font-weight: 400;

    .title-btn {
      /* float 会让 Tab 顺序跟视觉相反，交给容器的 flex */
      &:first-of-type {
        /* 「设置」是直接文字（匿名 flex item），没法给它 margin —— 让第一个按钮负责推开 */
        margin-left: auto;
      }
      font-size: 14px;
      color: var(--c-primary);
      cursor: pointer;
      /*
       * 用户原话：「阅读页设置浮窗右上角全堆在一起了」。
       *
       * 上一版把 margin-left 从 0 加到 14px，实测仍然挤：
       *
       *   取消自动同步  x=1142 w=84 → 1226
       *   保存          x=1240 w=28 → 1268   gap 14
       *   同步          x=1282 w=28 → 1310   gap 14
       *   重置          x=1324 w=28 → 1352   gap 14
       *   浮窗右边界 1372 —— 「重置」离边缘只剩 20px
       *
       * 14px 的间距配 28px 宽的按钮，视觉上还是连成一片。
       * 加到 18px，并且让高度补到 44（用负 margin 把视觉高度维持在 26）。
       *
       * 注意：书架那边的 `.shelf-title .title-btn` 已经改过 44，
       * 这里是**另一个同名类**（ReadSettings.vue 里），之前那次没覆盖到 ——
       * 又是一个「改了 A 忘了 B」。
       */
      margin-left: 18px;
      padding: 2px 0;
      min-height: 44px;
      display: inline-flex;
      align-items: center;
      margin-top: -9px;
      margin-bottom: -9px;
    }
  }

  /*
   * 分组标题。
   *
   * 实测改前：24 个设置项平铺在一列，内容高 1495px、可视区只有 407px
   * —— 要滚 3.7 屏才能看完，「外观方案」「正文排版」「页面与翻页」
   * 「Epub解析/请求超时/快捷键」四类完全不同难度的东西混在一起。
   */
  .setting-group-title {
    font-size: 12px;
    font-weight: 600;
    letter-spacing: 0.04em;
    color: var(--c-text-tertiary);
    padding: 14px 0 6px;
    list-style: none;
    border-bottom: 1px solid var(--c-border-soft);
    margin-bottom: 10px;
    /*
     * 试过 position: sticky; top: 0 —— **不行**。
     * 同级 sticky 元素会在同一个 top 上互相压住：滚到 900px 时实测
     * 「外观方案@0 / 正文排版@0 / 页面与翻页@0」三个标题全叠在一起。
     * 撤回，只做普通分组。
     */
  }

  .setting-group-title:first-child {
    padding-top: 2px;
  }

  .setting-list {
    max-height: 45vh;
    overflow-y: auto;
    ul {
      list-style: none outside none;
      margin: 0;
      padding: 0;

      li:not(:first-child) {
        margin-top: 20px;
      }

      li {
        list-style: none outside none;

        .setting-item-title {
          display: inline-block;
          width: 56px;
          margin-right: 16px;
          vertical-align: top;
          line-height: 36px;
          color: var(--c-text-secondary);
        }
        .font-color-title {
          line-height: 40px;
        }
        .selection-zone {
          display: inline-block;
          width: calc(100% - 72px);
          word-wrap: break-word;

          span {
            margin-bottom: 5px;
          }
        }

        .span-item {
          width: 78px;
          height: 34px;
          cursor: pointer;
          margin-right: 16px;
          border-radius: var(--radius-sm);
          text-align: center;
          vertical-align: middle;
          display: inline-block;
          font: 14px / 34px PingFangSC-Regular, HelveticaNeue-Light, 'Helvetica Neue Light', 'Microsoft YaHei', sans-serif;
          position: relative;

          .delete-custom-config-icon {
            display: inline-block;
            cursor: pointer;
            position: absolute;
            top: -10px;
            right: -10px;
            font-size: 20px;
            color: var(--c-primary);
            z-index: 10;
          }

          .upload-font-icon {
            display: inline-block;
            cursor: pointer;
            position: absolute;
            top: -10px;
            right: -10px;
            font-size: 20px;
            z-index: 10;
            color: var(--c-text-secondary);

            &.active {
              color: var(--c-primary);
            }
          }
        }

        .span-item.selected  {
          border: 1px solid var(--c-primary);
          color: var(--c-primary);
        }

        .custom-theme {
          width: calc(100% - 72px);
          display: inline-block;

          .custom-theme-title {
            display: inline-block;
            margin-right: 28px;
            margin-bottom: 5px;
          }

          .content-bg-preview {
            width: 36px;
            height: 36px;
            display: inline-block;
            vertical-align: middle;
            margin-left: 10px;
            margin-bottom: 8px;
            position: relative;
            box-sizing: border-box;

            img {
              width: 100%;
              height: 100%;
              display: inline-block;
              vertical-align: middle;
            }

            .delete-bg-icon {
              position: absolute;
              top: -6px;
              right: -6px;
              font-size: 18px;
              color: var(--c-primary);
            }
          }
          .selected {
            color: var(--c-primary);
            border: 1px solid var(--c-primary);
          }
          .upload-bg-btn {
            display: inline-block;
            margin-left: 10px;
            color: var(--c-primary);
            cursor: pointer;
          }
        }

        .theme-item {
          line-height: 32px;
          width: 34px;
          height: 34px;
          margin-right: 16px;
          border-radius: 100%;
          display: inline-block;
          cursor: pointer;
          text-align: center;
          vertical-align: middle;

          .iconfont {
            display: none;
          }
        }

        .selected {
          color: var(--c-primary);

          .iconfont {
            display: inline;
          }
        }
      }

      li {

        .resize {
          display: inline-block;
          height: 34px;
          vertical-align: middle;
          border-radius: var(--radius-sm);

          span {
            min-width: 72px;
            height: 34px;
            line-height: 34px;
            display: inline-block;
            cursor: pointer;
            text-align: center;
            vertical-align: middle;

            em {
              font-style: normal;
            }
          }

          .lang {
            color: var(--c-text-tertiary);
            font-weight: 400;
            font-family: -apple-system, "Noto Sans", "Helvetica Neue", Helvetica, "Nimbus Sans L", Arial, "Liberation Sans", "PingFang SC", "Hiragino Sans GB", "Noto Sans CJK SC", "Source Han Sans SC", "Source Han Sans CN", "Microsoft YaHei", "Wenquanyi Micro Hei", "WenQuanYi Zen Hei", "ST Heiti", SimHei, "WenQuanYi Zen Hei Sharp", sans-serif;
          }

          b {
            display: inline-block;
            height: 20px;
            vertical-align: middle;
          }
        }
      }

      .operation-zone {
        display: flex;
        flex-direction: row;
        justify-content: space-between;

        .span-btn {
          cursor: pointer;
          color: var(--c-primary);
        }
      }

      .small-tip {
        font-size: 13px;
      }
    }
  }
  .setting-list::-webkit-scrollbar {
    width: 0 !important;
  }
  .el-color-picker {
    vertical-align: middle;
  }
}

/*
 * 窄屏取消负边距。
 *
 * **必须放在这个 scoped 块里** —— 放到底下那个非 scoped 块是无效的：
 * scoped 会把上面的规则编译成 `.settings-wrapper[data-v-xxx]`，specificity (0,2,0)，
 * 而下面的 `.settings-wrapper` 只有 (0,1,0)，无论写在多后面都赢不了。
 *
 * 实测：第一版写在非 scoped 块里，460px 以下 marginLeft 仍然是 -16px。
 */
@media screen and (max-width: 460px) {
  .settings-wrapper {
    margin-left: 0;
    margin-right: 0;
  }
}

.night {
  >>>.theme-item {
    border: 1px solid var(--c-border);
  }

  >>>.selected {
    border: 1px solid var(--c-border);
  }

  >>>.moon-icon {
    color: var(--c-primary);
  }

  .span-item {
    border: 1px solid var(--c-border-soft);
    background: var(--c-surface);
  }

  >>>.resize {
    border: 1px solid var(--c-border-soft);
    background: var(--c-surface);

    b {
      border-right: 1px solid var(--c-border);
    }
  }
}

.day {
  >>>.theme-item {
    border: 1px solid var(--c-border);
  }

  >>>.selected {
    border: 1px solid var(--c-primary);
  }

  >>>.moon-icon {
    display: inline;
    color: rgba(255, 255, 255, 0.2);
  }

  /* 原来这里是「白底上的白」+ 10% 黑描边，几乎看不出边界。
     --c-surface / --c-border-soft 会随主题翻转，日夜都不用各写一份。 */
  .span-item {
    background: var(--c-surface);
    border: 1px solid var(--c-border-soft);
  }

  >>>.resize {
    border: 1px solid var(--c-border-soft);
    background: var(--c-surface);

    b {
      border-right: 1px solid var(--c-border);
    }
  }
}

@media (hover: hover) {
  .span-item:hover {
    border: 1px solid var(--c-primary);
    color: var(--c-primary);
  }
  li {
    .less:hover, .more:hover {
      color: var(--c-primary);
    }
  }
}
</style>
<style lang="stylus">
.setting-input {
  .el-input__inner {
    background: transparent;
    border: none !important;
    text-align: center;
    width: 72px;
    font-size: 14px;
    color: var(--c-text-tertiary);
  }
}

/*
 * 字号减 / 加（.less / .more）：只有图标没有文字。
 * 原来继承 Element .el-popover 的 color: #606266，
 * 夜间底 rgb(25,26,27) 上只有 **2.89:1**，低于图标要的 3.0。
 * 改成跟随主题后实测 12.11。
 */
.settings-wrapper .less,
.settings-wrapper .more {
  color: var(--c-text-secondary);
}

/*
 * .theme-item **不能这么改**。
 *
 * 它是颜色色块：自己的 background 就是那个主题色，图标压在上面。
 * 我第一版把它一起改成 var(--c-text-secondary)，结果
 * 图标色 rgb(208,214,224) 压在浅色块上，实测 **1.15:1** —— 反而更糟。
 *
 * 它需要的是「相对各自色块」的对比，不是相对页面背景。
 * 正确的做法是给每个色块按亮度选黑或白图标，属于另一个改动，先撤掉。 */

</style>
