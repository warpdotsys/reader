<template>
  <div class="setting-page" :class="isNight ? 'night' : 'day'">
    <div class="setting-head">
      <span class="title">设置</span>
      <!-- 这个页面是独立路由，浏览器里「取消」只调 loadConfig（非 Tauri 时
           直接 return），等于什么都不做；页头又没有返回入口 ——
           整页成了死胡同，只能靠浏览器后退。 -->
      <span class="head-back" role="button" tabindex="0"
        @click="goBack" @keydown.enter.prevent="goBack" @keydown.space.prevent="goBack">
        <i class="el-icon-arrow-left"></i>返回书架
      </span>
    </div>

    <el-alert
      v-if="!isDesktop"
      type="info"
      :closable="false"
      show-icon
      title="这些是本机桌面客户端的启动参数"
      description="当前在浏览器里打开。服务端已由部署方启动，与这些设置无关；要调整请改容器或进程的环境变量（见页面底部）。"
      class="banner"
    ></el-alert>

    <el-form :model="form" label-width="95px" size="mini" :disabled="!isDesktop">
      <el-form-item label="Java路径">
        <el-input v-model="form.javaPath" placeholder="如 C:\jdk\bin\java.exe"></el-input>
        <div class="tip">
          已安装 Java 8 及以上环境时，填入 java 程序路径；未安装请先安装。
        </div>
      </el-form-item>

      <el-form-item label="服务端口">
        <el-input v-model="form.serverPort" placeholder="8080"></el-input>
      </el-form-item>

      <el-form-item label="服务配置">
        <el-input v-model="form.serverConfig" type="textarea" :rows="5"></el-input>
        <div class="tip">JSON 对象格式，注意不要使用中文符号 “，” 等。</div>
      </el-form-item>

      <el-form-item label="jvm配置">
        <el-input v-model="form.jvmConfig" type="textarea" :rows="4"></el-input>
        <div class="tip">JSON 数组格式，注意不要使用中文符号 “，” 等。</div>
      </el-form-item>

      <el-form-item label="窗口大小">
        <el-checkbox v-model="form.setWindowSize"> 启动时设置窗口大小 </el-checkbox>
        <el-checkbox v-model="form.rememberSize"> 自动记住窗口大小 </el-checkbox>
      </el-form-item>

      <el-form-item label="窗口宽度">
        <el-input v-model="form.width"></el-input>
      </el-form-item>

      <el-form-item label="窗口高度">
        <el-input v-model="form.height"></el-input>
      </el-form-item>

      <el-form-item label="窗口位置">
        <el-checkbox v-model="form.setWindowPosition"> 启动时设置窗口位置 </el-checkbox>
        <el-checkbox v-model="form.rememberPosition"> 自动记住窗口位置 </el-checkbox>
      </el-form-item>

      <el-form-item label="横坐标">
        <el-input v-model="form.positionX"></el-input>
      </el-form-item>

      <el-form-item label="纵坐标">
        <el-input v-model="form.positionY"></el-input>
      </el-form-item>

      <el-form-item label="页面链接">
        <el-input v-model="form.windowUrl" placeholder="如无必要，请勿设置"></el-input>
        <div class="tip">如无必要，请勿设置。</div>
      </el-form-item>

      <el-form-item label="调试页面">
        <el-checkbox v-model="form.debug"> 打开调试页面 </el-checkbox>
      </el-form-item>

      <el-form-item>
        <el-button type="primary" :loading="saving" :disabled="!isDesktop" @click="save">
          保存并重启
        </el-button>
        <el-button @click="onCancel"> 取 消 </el-button>
      </el-form-item>
    </el-form>

    <div v-if="!isDesktop" class="web-note">
      对应的服务端环境变量：
      <code>READER_APP_WORKDIR</code>　<code>READER_APP_SECURE</code>　
      <code>READER_APP_SECUREKEY</code>　<code>READER_APP_INVITECODE</code>　
      <code>READER_APP_REMOTEWEBVIEWAPI</code>　<code>READER_APP_USERLIMIT</code>　
      <code>READER_APP_USERBOOKLIMIT</code>　<code>READER_APP_CACHECHAPTERCONTENT</code>
    </div>
  </div>
</template>

<script>
// 桌面客户端的启动器设置页。
//
// 在 Tauri 壳里通过 Tauri v1/v2 的 invoke 桥与本机通信：
//   get_config   → 读启动参数
//   check_java   → 校验 Java 路径（返回 bool）
//   save_config  → 写启动参数（返回 bool）
//   stop_server  → 停掉已启动的 reader 进程（返回 bool）
//   relaunch_app → 重启应用（兼容旧 process.relaunch / 插件进程 API）
//
// 在浏览器里没有 Tauri 运行时，表单禁用并给出说明，避免误以为改动会生效。

const TAURI = () => (typeof window !== 'undefined' ? window.__TAURI__ : null);
const canTauri = () => !!(
  (TAURI() && (TAURI().invoke || (TAURI().core && TAURI().core.invoke))) ||
  (typeof window !== 'undefined' && window.__TAURI_INTERNALS__ &&
    typeof window.__TAURI_INTERNALS__.invoke === 'function')
);
const tauriInvoke = (cmd, args) => {
  const t = TAURI();
  if (t && typeof t.invoke === 'function') return t.invoke(cmd, args || {});
  if (t && t.core && typeof t.core.invoke === 'function') return t.core.invoke(cmd, args || {});
  if (window.__TAURI_INTERNALS__ && typeof window.__TAURI_INTERNALS__.invoke === 'function') {
    return window.__TAURI_INTERNALS__.invoke(cmd, args || {});
  }
  return Promise.reject(new Error('必须在 Tauri 桌面客户端中打开'));
};
const relaunchTauri = () => {
  const t = TAURI();
  if (t && t.process && typeof t.process.relaunch === 'function') {
    try {
      return Promise.resolve(t.process.relaunch()).catch(() => tauriInvoke('relaunch_app'));
    } catch (e) {}
  }
  if (typeof window !== 'undefined' && window.__TAURI_PLUGIN_PROCESS__ &&
    typeof window.__TAURI_PLUGIN_PROCESS__.relaunch === 'function') {
    try {
      return Promise.resolve(window.__TAURI_PLUGIN_PROCESS__.relaunch())
        .catch(() => tauriInvoke('relaunch_app'));
    } catch (e) {}
  }
  if (canTauri()) return Promise.resolve(tauriInvoke('relaunch_app'));
  return Promise.reject(new Error('当前桌面端未提供自动重启接口'));
};

const toForm = (cfg) => ({
  javaPath: cfg.javaPath || '',
  serverPort: String(cfg.serverPort ?? '8080'),
  serverConfig: JSON.stringify(cfg.serverConfig ?? {}, null, 4),
  jvmConfig: JSON.stringify(cfg.jvmConfig ?? [], null, 4),
  setWindowSize: !!cfg.setWindowSize,
  width: String(cfg.width ?? '1280'),
  height: String(cfg.height ?? '800'),
  rememberSize: !!cfg.rememberSize,
  setWindowPosition: !!cfg.setWindowPosition,
  positionX: String(cfg.positionX ?? '0'),
  positionY: String(cfg.positionY ?? '0'),
  rememberPosition: !!cfg.rememberPosition,
  windowUrl: cfg.windowUrl || '',
  debug: !!cfg.debug,
});

export default {
  name: 'Setting',
  data() {
    return {
      form: toForm({}),
      saving: false,
      isDesktop: canTauri(),
    };
  },
  computed: {
    isNight() {
      const g = this.$store && this.$store.getters;
      return g ? !!g.isNight : false;
    },
  },
  created() {
    this.loadConfig();
  },
  methods: {
    async loadConfig() {
      if (!canTauri()) return;
      try {
        const cfg = await tauriInvoke('get_config');
        if (cfg && typeof cfg === 'object') this.form = toForm(cfg);
      } catch (e) {
        // 读不到就保持默认值，不阻塞页面
        console.warn('get_config 失败', e);
      }
    },

    /** 把表单还原成后端要的结构，过程中校验 JSON */
    buildConfig() {
      const f = this.form;
      const serverConfig = String(f.serverConfig || '').trim();
      if (serverConfig[0] !== '{') {
        this.$message.error('服务配置必须是 JSON 对象格式');
        return null;
      }
      const jvmConfig = String(f.jvmConfig || '').trim();
      if (jvmConfig[0] !== '[') {
        this.$message.error('jvm配置必须是 JSON 数组格式');
        return null;
      }
      let parsedServer;
      let parsedJvm;
      try {
        parsedServer = JSON.parse(serverConfig);
      } catch (e) {
        this.$message.error('服务配置必须是 JSON 对象格式');
        return null;
      }
      try {
        parsedJvm = JSON.parse(jvmConfig);
      } catch (e) {
        this.$message.error('jvm配置必须是 JSON 数组格式');
        return null;
      }
      return {
        javaPath: f.javaPath || '',
        serverPort: Number(f.serverPort) || 8080,
        serverConfig: parsedServer,
        jvmConfig: parsedJvm,
        setWindowSize: !!f.setWindowSize,
        width: Number(f.width) || 1280,
        height: Number(f.height) || 800,
        rememberSize: !!f.rememberSize,
        setWindowPosition: !!f.setWindowPosition,
        positionX: Number(f.positionX) || 0,
        positionY: Number(f.positionY) || 0,
        rememberPosition: !!f.rememberPosition,
        windowUrl: f.windowUrl || '',
        debug: !!f.debug,
      };
    },

    /** Java 检测失败时的提示：确认继续，或跳转下载页 */
    showJavaConfirm(message) {
      this.$confirm(message, '提示', {
        confirmButtonText: '我已安装java8及以上环境',
        cancelButtonText: '我未安装，去下载安装',
        type: 'warning',
      })
        .then(() => true)
        .catch(() => {
          window.open('https://www.123pan.com/s/Xcl8Vv-Vjkxv.html', '__blank');
          return false;
        });
    },

    async save() {
      const cfg = this.buildConfig();
      if (!cfg) return;

      if (!canTauri()) {
        this.$message.error('必须使用 Tauri 客户端打开此页面');
        return;
      }

      this.saving = true;
      try {
        // 1. 校验 Java
        let javaOk = false;
        try {
          javaOk = await tauriInvoke('check_java', { javaPath: cfg.javaPath || '' });
        } catch (e) {
          javaOk = false;
        }
        if (!javaOk) {
          const prefix = cfg.javaPath
            ? '未检测到 Java 运行环境，请确认 Java 路径设置是否正确 '
            : '未检测到 Java 运行环境，请确认是否已安装Java8及以上运行环境 ';
          this.showJavaConfirm(prefix);
          return;
        }

        // 2. 写配置
        let saved = false;
        try {
          saved = await tauriInvoke('save_config', { config: cfg });
        } catch (e) {
          this.$message.error('配置保存失败' + e);
          return;
        }
        if (!saved) return;

        // 3. 停服务
        let stopped = false;
        try {
          stopped = await tauriInvoke('stop_server', { config: cfg });
        } catch (e) {
          this.$message.error('reader停止失败，请手动重启软件' + e);
          return;
        }
        if (!stopped) return;

        // 4. 重启（旧 process 插件优先，缺失时调用应用自带 relaunch_app）
        try {
          await relaunchTauri();
        } catch (e) {
          this.$message.error('配置已保存，请手动重启软件' + e);
        }
      } finally {
        this.saving = false;
      }
    },

    goBack() {
      this.$router.push({ path: "/" });
    },

    async onCancel() {
      if (canTauri()) {
        try {
          await relaunchTauri();
        } catch (e) {
          this.$message.error('重启失败，请手动重启软件' + e);
        }
      } else {
        // 浏览器里 loadConfig 会直接 return（非 Tauri），点了没反应。返回书架。
        this.goBack();
      }
    },
  },
};
</script>

<style scoped>
.setting-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.head-back {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 28px;
  padding: 0 12px;
  box-sizing: border-box;
  border-radius: var(--radius-pill, 999px);
  border: 1px solid var(--c-border-soft, rgba(0,0,0,.08));
  background: var(--c-surface, #f7f8fa);
  color: var(--c-text-secondary, #606266);
  font-size: 12px;
  cursor: pointer;
  user-select: none;
}

.head-back:hover {
  background: var(--c-surface-hover, #eef0f4);
  border-color: var(--c-border, #dcdfe6);
  color: var(--c-text, #303133);
}

.setting-page {
  padding: 20px 24px 40px;
  min-height: 100vh;
  box-sizing: border-box;
  max-width: 760px;
}
.setting-page.day {
  background: var(--c-bg);
  color: var(--c-text);
}
.setting-page.night {
  background: var(--c-bg-soft);
  color: var(--c-text);
}
.setting-head {
  margin-bottom: 16px;
}
.title {
  font-size: 20px;
  font-weight: 600;
}
.banner {
  margin-bottom: 16px;
}
.tip {
  font-size: 12px;
  opacity: 0.6;
  line-height: 1.6;
  margin-top: 2px;
}
.row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
}
.row-label {
  font-size: 12px;
  opacity: 0.7;
  white-space: nowrap;
}
.row-input {
  width: 110px;
}
.web-note {
  margin-top: 24px;
  padding: 12px 14px;
  border-radius: var(--radius-md);
  background: rgba(64, 158, 255, 0.08);
  font-size: 12px;
  line-height: 2;
}
.web-note code {
  padding: 1px 4px;
  border-radius: var(--radius-sm);
  background: rgba(0, 0, 0, 0.06);
  font-family: ui-monospace, Menlo, Consolas, monospace;
}
</style>
