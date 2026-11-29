<template>
  <div class="setting-wrapper" :class="isNight ? 'night' : 'day'">
    <div class="setting-header">
      <div class="setting-title"> 设置 </div>
      <div class="setting-tabs">
        <span class="tab" :class="{ active: tab === 'server' }" @click="tab = 'server'"> 服务端 </span>
        <span class="tab" :class="{ active: tab === 'shelf' }" @click="tab = 'shelf'"> 书架 </span>
      </div>
    </div>

    <el-alert
      v-if="!isDesktop"
      type="info"
      :closable="false"
      show-icon
      title="这些是本机桌面客户端的启动参数"
      description="当前是浏览器访问，服务端已由部署方启动，与这些设置无关。若要调整服务，请改容器或进程的环境变量。"
      style="margin-bottom: 16px"
    ></el-alert>

    <el-form :model="form" label-width="110px" size="mini" :disabled="!isDesktop">
      <el-form-item label="Java路径">
        <el-input v-model="form.javaPath" placeholder="如 C:\jdk\bin\java.exe"></el-input>
        <div class="tip">
          已安装 Java 8 及以上时填入 java 程序路径；未安装请先安装。
        </div>
      </el-form-item>

      <el-form-item label="服务端口">
        <el-input v-model="form.port" placeholder="8080"></el-input>
      </el-form-item>

      <el-form-item label="服务配置">
        <el-input v-model="form.serviceConfig" type="textarea" :rows="4" placeholder='JSON 对象，如 {"key":"value"}'></el-input>
        <div class="tip">JSON 对象格式，注意不要使用中文符号 “，” 等。</div>
      </el-form-item>

      <el-form-item label="jvm配置">
        <el-input v-model="form.jvmConfig" type="textarea" :rows="3" placeholder='JSON 数组，如 ["-Xmx512m"]'></el-input>
        <div class="tip">JSON 数组格式，注意不要使用中文符号 “，” 等。</div>
      </el-form-item>

      <el-form-item label="窗口大小">
        <el-checkbox v-model="form.autoSaveWindowSize"> 自动记住窗口大小 </el-checkbox>
        <div class="inline-row">
          <span class="inline-label">窗口宽度</span>
          <el-input v-model="form.windowWidth" class="inline-input"></el-input>
          <span class="inline-label">窗口高度</span>
          <el-input v-model="form.windowHeight" class="inline-input"></el-input>
        </div>
      </el-form-item>

      <el-form-item label="窗口位置">
        <el-checkbox v-model="form.autoSaveWindowPosition"> 自动记住窗口位置 </el-checkbox>
        <div class="inline-row">
          <span class="inline-label">横坐标</span>
          <el-input v-model="form.windowX" class="inline-input"></el-input>
          <span class="inline-label">纵坐标</span>
          <el-input v-model="form.windowY" class="inline-input"></el-input>
        </div>
      </el-form-item>

      <el-form-item label="页面链接">
        <el-input v-model="form.homePage" placeholder="如无必要，请勿设置"></el-input>
        <div class="tip">如无必要，请勿设置。</div>
      </el-form-item>

      <el-form-item label="调试页面">
        <el-checkbox v-model="form.debugPage"> 打开调试页面 </el-checkbox>
      </el-form-item>

      <el-form-item>
        <el-button type="primary" :disabled="!isDesktop" @click="save"> 保存并重启 </el-button>
        <el-button @click="reset"> 取 消 </el-button>
      </el-form-item>
    </el-form>

    <div v-if="!isDesktop" class="web-note">
      当前页面在浏览器里打开，配置项与后端 env 一一对应：
      <code>READER_APP_WORKDIR</code>、<code>READER_APP_SECURE</code>、
      <code>READER_APP_SECUREKEY</code>、<code>READER_APP_REMOTEWEBVIEWAPI</code> 等，
      改完重启容器即可生效。
    </div>
  </div>
</template>

<script>
// 桌面客户端（Tauri）的启动器配置页。
//
// 原版这一页全部通过 window.__TAURI__.invoke 读写本机启动参数；
// 在浏览器里没有 Tauri 运行时，因此这里做两件事：
//   1. 结构保持一致（同样的表单项与按钮）
//   2. 非桌面环境禁用表单并给出说明，避免用户以为改了会生效
const STORAGE_KEY = 'launcher_config';

const DEFAULTS = {
  javaPath: '',
  port: '8080',
  serviceConfig: '{\n\n}',
  jvmConfig: '[\n\n]',
  autoSaveWindowSize: false,
  windowWidth: '1280',
  windowHeight: '800',
  autoSaveWindowPosition: false,
  windowX: '0',
  windowY: '0',
  homePage: '',
  debugPage: true,
};

export default {
  name: 'Setting',
  data() {
    return {
      tab: 'server',
      form: { ...DEFAULTS },
      isDesktop: typeof window !== 'undefined' && !!window.__TAURI__,
    };
  },
  computed: {
    isNight() {
      return this.$store && this.$store.getters ? this.$store.getters.isNight : false;
    },
  },
  mounted() {
    this.load();
  },
  methods: {
    async load() {
      // 桌面端走 Tauri，浏览器端退化为 localStorage
      if (this.isDesktop) {
        try {
          const cfg = await window.__TAURI__.invoke('get_launcher_config');
          if (cfg && typeof cfg === 'object') {
            this.form = { ...DEFAULTS, ...cfg };
            return;
          }
        } catch (e) {
          console.warn('get_launcher_config 失败', e);
        }
      }
      try {
        const raw = localStorage.getItem(STORAGE_KEY);
        if (raw) this.form = { ...DEFAULTS, ...JSON.parse(raw) };
      } catch (e) {
        /* 忽略损坏的本地配置 */
      }
    },
    async save() {
      if (!this.isDesktop) return;
      try {
        await window.__TAURI__.invoke('save_launcher_config', { config: this.form });
        await window.__TAURI__.invoke('restart_app');
      } catch (e) {
        console.warn('save_launcher_config 失败', e);
      }
    },
    reset() {
      this.form = { ...DEFAULTS };
      try {
        localStorage.removeItem(STORAGE_KEY);
      } catch (e) {
        /* ignore */
      }
    },
  },
};
</script>

<style scoped>
.setting-wrapper {
  padding: 20px 24px;
  min-height: 100vh;
  box-sizing: border-box;
}
.setting-wrapper.day {
  background: #fff;
  color: #303133;
}
.setting-wrapper.night {
  background: #1c1c1e;
  color: #c8c8c8;
}
.setting-header {
  display: flex;
  align-items: baseline;
  gap: 24px;
  margin-bottom: 20px;
}
.setting-title {
  font-size: 20px;
  font-weight: 600;
}
.setting-tabs {
  display: flex;
  gap: 16px;
}
.tab {
  cursor: pointer;
  font-size: 14px;
  opacity: 0.6;
}
.tab.active {
  opacity: 1;
  font-weight: 600;
  border-bottom: 2px solid currentColor;
}
.tip {
  font-size: 12px;
  opacity: 0.6;
  line-height: 1.6;
  margin-top: 2px;
}
.inline-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
}
.inline-label {
  font-size: 12px;
  opacity: 0.7;
  white-space: nowrap;
}
.inline-input {
  width: 110px;
}
.web-note {
  margin-top: 24px;
  padding: 12px 14px;
  border-radius: 6px;
  background: rgba(64, 158, 255, 0.08);
  font-size: 12px;
  line-height: 1.8;
}
.web-note code {
  padding: 1px 4px;
  border-radius: 3px;
  background: rgba(0, 0, 0, 0.06);
  font-family: ui-monospace, Menlo, Consolas, monospace;
}
</style>
