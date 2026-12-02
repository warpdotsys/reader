<template>
  <el-dialog
    :visible="show"
    :title="dialogTitle"
    width="900px"
    top="4vh"
    :close-on-click-modal="false"
    append-to-body
    @close="close"
  >
    <div class="live-wrap">
      <div class="live-bar">
        <span class="live-url" :title="currentUrl">{{ currentUrl }}</span>
        <span class="live-stats" v-if="stats">{{ stats }}</span>
      </div>

      <!-- 画布：显示远端浏览器画面，接收鼠标 -->
      <div
        class="live-screen"
        ref="screenBox"
        tabindex="0"
        @mouseleave="onLeave"
        @keydown="onKeydown"
        @paste="onPaste"
      >
        <canvas
          ref="canvas"
          @mousemove="onMove"
          @mousedown="onDown"
          @mouseup="onUp"
          @click="onClick"
          @wheel.prevent="onWheel"
          @contextmenu.prevent
        ></canvas>

        <div v-if="!connected" class="live-mask">
          {{ errorMsg || "正在连接远端浏览器…" }}
        </div>
      </div>

      <!-- 中文输入：浏览器 IME 在 canvas 上不工作，单独给个框 -->
      <div class="live-input-row">
        <el-input
          v-model="typing"
          size="small"
          placeholder="中文/长文本请在这里输入，回车发送到远端"
          @keyup.enter.native="sendText" :aria-label="'要发送到远端的文本'"
        >
          <el-button slot="append" size="small" @click="sendText"> 发送 </el-button>
        </el-input>
        <span class="live-hint">
          画布上可直接点击与输入英文；中文请用左边这个框
        </span>
      </div>

      <div v-if="lastMsg" class="live-msg">{{ lastMsg }}</div>
    </div>

    <span slot="footer" class="live-footer">
      <el-button size="small" @click="reload"> 刷新页面 </el-button>
      <el-button size="small" @click="goBack"> 后退 </el-button>
      <el-button size="small" type="primary" :loading="saving" @click="saveAndClose">
        保存登录
      </el-button>
      <el-button size="small" @click="close"> 关闭 </el-button>
    </span>
  </el-dialog>
</template>

<script>
// 浏览器直通：把远端浏览器画面投到这里，把这里的鼠标键盘转发回去。
//
// 为什么要有：Cloudflare 的 Turnstile、起点的腾讯 VM 混淆这类检测，
// 自动化方案过不了。让用户自己操作是真人行为，没有任何自动化特征。
// 登录一次存下 storageState，后续抓取直接复用，不用再走直通。
//
// 技术限制：Playwright 的 WebKit 不支持 CDP 的 screencast，
// 所以服务端用 page.screenshot 轮询推帧，只在画面变化时推。
export default {
  name: "WebviewLogin",
  props: {
    show: { type: Boolean, default: false },
    // 要登录的地址（书源的 bookSourceUrl 或 loginUrl）
    url: { type: String, default: "" },
    // 起始页，一般是登录页；留空则用 url
    startUrl: { type: String, default: "" },
    // 用户空间，决定会话隔离
    userNS: { type: String, default: "default" },
    // 书源名，仅用于标题
    sourceName: { type: String, default: "" },
    // 渲染服务地址，如 ws://host:8050
    wsBase: { type: String, default: "" },
  },
  data() {
    return {
      ws: null,
      connected: false,
      errorMsg: "",
      lastMsg: "",
      currentUrl: "",
      stats: "",
      typing: "",
      saving: false,
      frameW: 1280,
      frameH: 800,
      frames: 0,
      startAt: 0,
      canvasW: 860,
    };
  },
  computed: {
    dialogTitle() {
      const n = this.sourceName ? `「${this.sourceName}」` : "";
      return `登录${n}—— 在下面的浏览器里操作，完成后点「保存登录」`;
    },
    // 默认连到当前站点同源的渲染服务，或者配置里的地址
    wsUrl() {
      if (!this.url) return "";
      const base = this.wsBase || this.guessWsBase();
      const q = [
        `userNS=${encodeURIComponent(this.userNS)}`,
        `url=${encodeURIComponent(this.url)}`,
      ];
      if (this.startUrl) q.push(`startUrl=${encodeURIComponent(this.startUrl)}`);
      // base 已经是 .../live，直接拼查询串
      return `${base}?${q.join("&")}`;
    },
  },
  watch: {
    show(v) {
      if (v) this.$nextTick(() => this.connect());
      else this.disconnect();
    },
  },
  beforeDestroy() {
    this.disconnect();
  },
  methods: {
    guessWsBase() {
      // 走主服务的同源转发 /api/webview/live —— 渲染服务在容器网络里监听 8050，
      // 宿主机和浏览器都访问不到，必须由后端做双向管道。
      const { protocol, host } = window.location;
      const p = protocol === "https:" ? "wss" : "ws";
      return `${p}://${host}/api/webview/live`;
    },

    connect() {
      this.disconnect();
      if (!this.wsUrl) {
        this.errorMsg = "缺少目标地址";
        return;
      }
      this.errorMsg = "";
      this.frames = 0;
      this.startAt = Date.now();

      try {
        this.ws = new WebSocket(this.wsUrl);
      } catch (e) {
        this.errorMsg = "无法建立连接：" + e.message;
        return;
      }

      this.ws.onopen = () => {
        this.connected = true;
        this.lastMsg = "";
      };

      this.ws.onmessage = (ev) => {
        let m;
        try {
          m = JSON.parse(ev.data);
        } catch (e) {
          return;
        }
        if (m.t === "ready") {
          this.currentUrl = m.url || "";
          this.frameW = m.w || 1280;
          this.frameH = m.h || 800;
          this.lastMsg = m.reused ? "已复用该站点此前保存的登录态" : "";
        } else if (m.t === "frame") {
          this.draw(m.d, m.w, m.h);
        } else if (m.t === "saved") {
          this.saving = false;
          if (m.ok) {
            this.lastMsg = `已保存 ${m.cookies} 条 cookie`;
            this.$message.success(`登录态已保存（${m.cookies} 条 cookie）`);
          } else {
            this.lastMsg = "保存失败";
            this.$message.error("保存登录态失败");
          }
        } else if (m.t === "err") {
          this.lastMsg = m.msg;
        } else if (m.t === "timeout") {
          this.lastMsg = m.msg;
          this.connected = false;
        }
      };

      this.ws.onerror = () => {
        this.errorMsg = "连接出错，检查渲染服务是否可达";
      };

      this.ws.onclose = () => {
        this.connected = false;
        this.saving = false;
      };
    },

    disconnect() {
      if (this.ws) {
        try {
          this.ws.close();
        } catch (e) {
          /* ignore */
        }
        this.ws = null;
      }
      this.connected = false;
    },

    draw(base64, w, h) {
      const cv = this.$refs.canvas;
      if (!cv) return;
      const img = new Image();
      img.onload = () => {
        const box = this.$refs.screenBox;
        const maxW = box ? box.clientWidth : 860;
        // 按容器宽度等比缩放，坐标换算时再还原
        this.canvasW = maxW;
        cv.width = maxW;
        cv.height = Math.round((maxW * h) / w);
        const ctx = cv.getContext("2d");
        ctx.drawImage(img, 0, 0, cv.width, cv.height);
      };
      img.src = "data:image/jpeg;base64," + base64;

      this.frames++;
      const sec = (Date.now() - this.startAt) / 1000;
      if (sec > 1) {
        this.stats = `${this.frameW}×${this.frameH} · 已接收 ${this.frames} 帧`;
      }
    },

    // 把画布坐标换算成远端视口坐标
    toRemote(ev) {
      const cv = this.$refs.canvas;
      if (!cv) return { x: 0, y: 0 };
      const rect = cv.getBoundingClientRect();
      const x = ((ev.clientX - rect.left) / rect.width) * this.frameW;
      const y = ((ev.clientY - rect.top) / rect.height) * this.frameH;
      return { x: Math.round(x), y: Math.round(y) };
    },

    send(o) {
      if (this.ws && this.ws.readyState === WebSocket.OPEN) {
        this.ws.send(JSON.stringify(o));
      }
    },

    onMove(ev) {
      const p = this.toRemote(ev);
      this.send({ t: "move", x: p.x, y: p.y });
    },
    onDown(ev) {
      const p = this.toRemote(ev);
      this.send({ t: "move", x: p.x, y: p.y });
      this.send({ t: "down", button: ev.button === 2 ? "right" : "left" });
    },
    onUp(ev) {
      this.send({ t: "up", button: ev.button === 2 ? "right" : "left" });
    },
    onClick(ev) {
      this.$refs.screenBox && this.$refs.screenBox.focus();
      const p = this.toRemote(ev);
      this.send({ t: "click", x: p.x, y: p.y });
    },
    onWheel(ev) {
      this.send({ t: "wheel", dy: ev.deltaY });
    },
    onLeave() {
      /* 离开画布不做事，避免误触 */
    },
    onKeydown(ev) {
      // 常用控制键直接转发；其它可打印字符交给输入框
      const keys = ["Enter", "Tab", "Backspace", "Delete", "Escape", "ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight"];
      if (keys.includes(ev.key)) {
        ev.preventDefault();
        this.send({ t: "key", k: ev.key });
      }
    },
    onPaste(ev) {
      const text = (ev.clipboardData || window.clipboardData).getData("text");
      if (text) {
        ev.preventDefault();
        this.send({ t: "text", s: text });
      }
    },
    sendText() {
      if (!this.typing) return;
      this.send({ t: "text", s: this.typing });
      this.typing = "";
      this.$refs.screenBox && this.$refs.screenBox.focus();
    },
    reload() {
      this.send({ t: "key", k: "F5" });
      this.lastMsg = "已请求刷新";
    },
    goBack() {
      this.send({ t: "back" });
    },
    saveAndClose() {
      this.saving = true;
      this.send({ t: "save" });
      // 服务端会回 saved 事件，这里给一个兜底超时
      setTimeout(() => {
        if (this.saving) {
          this.saving = false;
          this.lastMsg = "保存超时，请重试";
        }
      }, 15000);
    },
    close() {
      this.disconnect();
      this.$emit("update:show", false);
      this.$emit("close");
    },
  },
};
</script>

<style scoped>
.live-wrap {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.live-bar {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  opacity: 0.7;
  gap: 12px;
}
.live-url {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  flex: 1;
}
.live-stats {
  white-space: nowrap;
}
.live-screen {
  position: relative;
  background: var(--c-bg-soft);
  border-radius: var(--radius-md);
  overflow: hidden;
  outline: none;
  min-height: 420px;
}
.live-screen canvas {
  display: block;
  width: 100%;
  cursor: default;
}
.live-mask {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--c-text);
  font-size: 13px;
  background: rgba(0, 0, 0, 0.55);
}
.live-input-row {
  display: flex;
  align-items: center;
  gap: 10px;
}
.live-hint {
  font-size: 12px;
  opacity: 0.6;
  white-space: nowrap;
}
.live-msg {
  font-size: 12px;
  color: var(--c-warning);
}
.live-footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
</style>
