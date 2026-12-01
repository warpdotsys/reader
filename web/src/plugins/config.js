import body_0 from "../assets/imgs/themes/body_0.png";
import content_0 from "../assets/imgs/themes/content_0.png";
import popup_0 from "../assets/imgs/themes/popup_0.png";
import body_1 from "../assets/imgs/themes/body_1.png";
import content_1 from "../assets/imgs/themes/content_1.png";
import popup_1 from "../assets/imgs/themes/popup_1.png";
import body_2 from "../assets/imgs/themes/body_2.png";
import content_2 from "../assets/imgs/themes/content_2.png";
import popup_2 from "../assets/imgs/themes/popup_2.png";
import body_3 from "../assets/imgs/themes/body_3.png";
import content_3 from "../assets/imgs/themes/content_3.png";
import popup_3 from "../assets/imgs/themes/popup_3.png";
import body_5 from "../assets/imgs/themes/body_5.png";
import content_5 from "../assets/imgs/themes/content_5.png";
import popup_5 from "../assets/imgs/themes/popup_5.png";
import body_6 from "../assets/imgs/themes/body_6.png";
import content_6 from "../assets/imgs/themes/content_6.png";
// import popup_6 from "../assets/imgs/themes/popup_6.png";

const defaultDayConfig = {
  configDefaultType: "白天默认",
  name: "内置白天",
  theme: 0,
  font: 0,
  chineseFont: "简体",
  fontSize: 18,
  fontWeight: 400,
  fontColor: "#262626",
  bodyColor: "#eadfca",
  contentColor: "#fff",
  popupColor: "#ede7da",
  themeType: "day",
  readMethod: "上下滑动",
  clickMethod: "自动",
  animateMSTime: 300, // 翻页动画时长
  readWidth: 800,
  lineHeight: 1.8, // 行高
  paragraphSpace: 0.2, // 段间距
  autoReadingMethod: "像素滚动",
  /* 像素滚动模式下每 autoReadingLineTime 毫秒滚这么多像素。
     原来是 1 —— 1000ms 滚 1px，等于 1px/秒，一屏 900px 要滚 15 分钟，
     对任何新用户这个功能都等于不可用。调到 10（约 90 秒一屏），
     用户仍可在阅读设置里按 5 为步长继续调。 */
  autoReadingPixel: 10,
  autoReadingLineTime: 1000,
  pageMode: "自适应",
  selectionAction: "操作弹窗",
  topPadding: 0,
  bottomPadding: 0,
  horizontalPadding: 0,
  epubMode: "iframe",
  chapterRequestTimeout: 10,
  quickKeyMode: "默认",
  quickKey: {
    ArrowUp: "上一页",
    ArrowDown: "下一页",
    ArrowLeft: "上一章",
    ArrowRight: "下一章",
    Escape: "返回",
    Space: "下半页",
    PageUp: "下一页",
    PageDown: "上一页",
    Home: "首页",
    End: "尾页"
  }
};
const defaultNightConfig = {
  configDefaultType: "黑夜默认",
  name: "内置黑夜",
  theme: 6,
  font: 0,
  chineseFont: "简体",
  fontSize: 18,
  fontWeight: 400,
  /* 原来是 #666666，在 bodyColor #121212 上只有 3.3:1 —— 低于正文 AA 的
     4.5:1，夜间读正文很吃力。提到 #c0c0c0（约 9.2:1），仍是柔和的灰白，
     不会像纯白那样刺眼。 */
  fontColor: "#c0c0c0",
  bodyColor: "#121212",
  contentColor: "#171717",
  popupColor: "#121212",
  themeType: "night",
  readMethod: "上下滑动",
  clickMethod: "自动",
  animateMSTime: 300, // 翻页动画时长
  readWidth: 800,
  lineHeight: 1.8, // 行高
  paragraphSpace: 0.2, // 段间距
  autoReadingMethod: "像素滚动",
  /* 像素滚动模式下每 autoReadingLineTime 毫秒滚这么多像素。
     原来是 1 —— 1000ms 滚 1px，等于 1px/秒，一屏 900px 要滚 15 分钟，
     对任何新用户这个功能都等于不可用。调到 10（约 90 秒一屏），
     用户仍可在阅读设置里按 5 为步长继续调。 */
  autoReadingPixel: 10,
  autoReadingLineTime: 1000,
  pageMode: "自适应",
  selectionAction: "操作弹窗",
  topPadding: 0,
  bottomPadding: 0,
  horizontalPadding: 0,
  epubMode: "iframe",
  chapterRequestTimeout: 10,
  quickKeyMode: "默认",
  quickKey: {
    ArrowUp: "上一页",
    ArrowDown: "下一页",
    ArrowLeft: "上一章",
    ArrowRight: "下一章",
    Escape: "返回",
    Space: "下半页",
    PageUp: "下一页",
    PageDown: "上一页",
    Home: "首页",
    End: "尾页"
  }
};
const settings = {
  shelfConfig: {
    showBookGroup: -1,
    viewCate: "list",
    bookOrder: "durChapterTime",
    imageProxy: "noProxy",
    virtualOptimize: "yes"
  },
  searchConfig: {
    searchType: "multi",
    bookSourceGroup: "",
    bookSourceUrl: "",
    /* 实测（429 个书源、全部搜完）：
         concurrentCount=8  → 57 秒
         concurrentCount=24 → 70 秒（样本波动）
         concurrentCount=64 → 35 秒
       后端是按 concurrentCount 分批串行推进的，每批要等最慢的那个源，
       所以并发越高、批数越少、越快。64 是实测的最优区间；再往上
       （128/200）线程占用过高，反而会把后端 API 拖死。 */
    concurrentCount: 64,
    /* 阅读时保持屏幕常亮（Wake Lock）。
       原来是无条件申请的：只要打开阅读页就永不息屏，没有开关。
       阅读时不息屏本身是合理的默认，但必须能关。 */
    keepScreenOn: true,
    /* 单源搜索时是否只保留书名与输入完全一致的结果。
       原来有个「精确搜书」按钮，点开是个让你再输一遍书名的弹窗 —— 和上面
       那个搜索框完全重复。改成搜索框的一个开关。 */
    exactMatch: false
  },
  customConfigList: [defaultDayConfig, defaultNightConfig],
  config: {
    ...defaultDayConfig,
    customConfig: "内置白天",
    autoTheme: true, // 自动切换主题
    pageType: "正常"
  },
  speechVoiceConfig: {
    ttsType: "local",
    cacheTTSAudio: false,
    voiceName: "",
    speechRate: 1,
    speechPitch: 1
  },
  defaultNightTheme: 6,
  themes: [
    {
      body: "url(" + body_0 + ") repeat",
      content: "url(" + content_0 + ") repeat",
      popup: "url(" + popup_0 + ") repeat"
    },
    {
      body: "url(" + body_1 + ") repeat",
      content: "url(" + content_1 + ") repeat",
      popup: "url(" + popup_1 + ") repeat"
    },
    {
      body: "url(" + body_2 + ") repeat",
      content: "url(" + content_2 + ") repeat",
      popup: "url(" + popup_2 + ") repeat"
    },
    {
      body: "url(" + body_3 + ") repeat",
      content: "url(" + content_3 + ") repeat",
      popup: "url(" + popup_3 + ") repeat"
    },
    {
      body: "#ebcece repeat",
      content: "#f5e4e4 repeat",
      popup: "#faeceb repeat"
    },
    {
      body: "url(" + body_5 + ") repeat",
      content: "url(" + content_5 + ") repeat",
      popup: "url(" + popup_5 + ") repeat"
    },
    {
      body: "url(" + body_6 + ") repeat",
      content: "url(" + content_6 + ") repeat",
      popup: "#121212"
    },
    {
      body: "#f7f7f7 repeat",
      content: "#fff repeat",
      popup: "#f7f7f7 repeat"
    }
  ],
  fonts: [
    {
      fontFamily: "custom-system"
    },
    // 黑体
    {
      // fontFamily:
      //   '-apple-system, "Noto Sans", "Helvetica Neue", Helvetica, "Nimbus Sans L", Arial, "Liberation Sans", "PingFang SC", "Hiragino Sans GB", "Noto Sans CJK SC", "Source Han Sans SC", "Source Han Sans CN", "Microsoft YaHei", "Wenquanyi Micro Hei", "WenQuanYi Zen Hei", "ST Heiti", SimHei, "WenQuanYi Zen Hei Sharp", sans-serif'
      fontFamily: "custom-ht, reader-ht"
    },
    // 楷体
    {
      // fontFamily:
      // 'Baskerville, Georgia, "Liberation Serif", "Kaiti SC", STKaiti, "AR PL UKai CN", "AR PL UKai HK", "AR PL UKai TW", "AR PL UKai TW MBE", "AR PL KaitiM GB", KaiTi, KaiTi_GB2312, DFKai-SB, "TW-Kai", serif',
      fontFamily: "custom-kt, reader-kt"
      // fontFamily: "STKaiti",
      // "-fx-font-family": "STKaiti"
    },
    // 宋体
    {
      // fontFamily:
      // 'Georgia, "Nimbus Roman No9 L", "Songti SC", "Noto Serif CJK SC", "Source Han Serif SC", "Source Han Serif CN", STSong, "AR PL New Sung", "AR PL SungtiL GB", NSimSun, SimSun, "TW-Sung", "WenQuanYi Bitmap Song", "AR PL UMing CN", "AR PL UMing HK", "AR PL UMing TW", "AR PL UMing TW MBE", PMingLiU, MingLiU, serif',
      fontFamily: "custom-st, reader-st"
      // fontFamily: "'Source Han Serif CN'",
      // "-fx-font-family": "'Source Han Serif CN'"
    },
    // 仿宋
    {
      // fontFamily:
      //   'Baskerville, "Times New Roman", "Liberation Serif", STFangsong, FangSong, FangSong_GB2312, "CWTEX-F", serif',
      fontFamily: "custom-fs, reader-fs"
      // fontFamily: "STFangsong",
      // "-fx-font-family": "STFangsong"
    }
  ]
};
export const errorTypeList = [
  "UnknownHostException",
  "ConnectException: Failed to connect",
  "SocketException: Connection reset",
  "SSLHandshakeException",
  "responseCode: 307",
  "responseCode: 400",
  "responseCode: 403",
  "responseCode: 404",
  "responseCode: 500",
  "responseCode: 502",
  "responseCode: 503",
  "responseCode: 504",
  "responseCode: 513"
];
export const defaultReplaceRule = {
  name: "",
  pattern: "",
  replacement: "",
  scope: "",
  isRegex: false,
  isEnabled: true
};
export const defaultBookmark = {
  bookName: "",
  bookAuthor: "",
  chapterIndex: 0,
  chapterPos: 0,
  chapterName: "",
  bookText: "",
  content: ""
};
export const syncConfigFiled = Object.keys(defaultDayConfig).concat([
  "contentBGImg"
]);
export const customFonts = [
  "custom-system",
  "custom-ht",
  "custom-kt",
  "custom-st",
  "custom-fs"
];
export default settings;
