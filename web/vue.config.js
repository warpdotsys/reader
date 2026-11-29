// vue.config.js
var packageInfo = require("./package.json");

function buildVersion() {
  const now = new Date();
  const pad = v => (v >= 10 ? "" + v : "0" + v);
  return (
    pad(now.getMonth() + 1) +
    pad(now.getDate()) +
    pad(now.getHours()) +
    pad(now.getMinutes())
  );
}
process.env.VUE_APP_BUILD_VERSION =
  process.env.VUE_APP_BUILD_VERSION ||
  "v" + packageInfo.version + "-" + buildVersion();

function customWorkboxPlugin(generateCacheKey, checkResponse) {
  return {
    generateCacheKey,
    checkResponse,
    // Return `response`, a different `Response` object, or `null`.
    cacheWillUpdate: async function cacheWillUpdate({
      request,
      response,
      event,
      state
    }) {
      // console.log({ request, response, event, state });
      const resCopy = response.clone();
      if (this.checkResponse) {
        return await this.checkResponse({
          request,
          response: resCopy,
          event,
          state
        });
      }
      const body = await resCopy.json().catch(() => false);
      if (body && body.isSuccess) {
        // 请求成功
        return response;
      } else {
        // 请求失败
        return null;
      }
    },
    cacheKeyWillBeUsed: async function cacheKeyWillBeUsed({
      request,
      mode,
      params,
      event,
      state
    }) {
      // `request` is the `Request` object that would otherwise be used as the cache key.
      // `mode` is either 'read' or 'write'.
      // Return either a string, or a `Request` whose `url` property will be used as the cache key.
      // Returning the original `request` will make this a no-op.
      // 只使用 url 参数 作为缓存key
      // console.log({
      //   request,
      //   mode,
      //   params,
      //   event,
      //   state
      // });
      if (this.generateCacheKey) {
        const cacheKey = this.generateCacheKey({
          request,
          mode,
          params,
          event,
          state
        });
        return cacheKey || request;
      } else {
        return request;
      }
    }
  };
}

module.exports = {
  publicPath: "./",

  // 开发时关掉 ESLint。
  //
  // 原因：workspace 里有一批既有的 prettier 格式警告（不是本次改动引入的），
  // eslint-loader 会把它们塞进 dev server 的 error overlay，
  // 一大块黑色遮罩铺满整页，完全没法调样式。
  // 试过 lintOnSave: "warning" 和 devServer.overlay.warnings=false，
  // 都被 Vue CLI 4 的内部逻辑覆盖掉了。
  //
  // 关掉不影响构建：生产构建走 webpack.prod.js，那套配置压根没有 eslint-loader。
  // 需要单独跑 lint 时用 npm run lint。
  lintOnSave: false,
  productionSourceMap: false,
  runtimeCompiler: true,
  devServer: {
    port: 8950,
    // 只挡住 warnings 的遮罩，errors 仍然要报。
    // 现有的 2 个 warning 来自 pinyin-pro 的 API 变更（3.x 把 Converter /
    // HTMLConverter 改成了 convert），ShadowIframe.vue 还在用旧名字。
    // 那是既有问题，不在本次改动范围，但不能让它一层黑底盖住整个界面。
    overlay: { warnings: false, errors: true },
    host: '0.0.0.0',
    disableHostCheck: true,
    // 后端指向本机 reader3 容器（生产 4396 / 原版 4400 可切换）
    // 后端地址可用环境变量覆盖，默认 4396。
    // 起多个实例对比、或用 secure=false 的干净实例调试界面时很用得上：
    //   READER_API=http://127.0.0.1:4500 npm run serve
    proxy: (() => {
      const api = process.env.READER_API || 'http://127.0.0.1:4396';
      return ['/reader3', '/assets', '/book-assets', '/cover', '/img', '/epub']
        .reduce((acc, path) => {
          acc[path] = { target: api, changeOrigin: true };
          return acc;
        }, {});
    })()
  },
  configureWebpack: {
    resolve: {
      alias: {
        // 使用完整版 Vue（含编译器）：Index.vue 等存在内联 template 字符串组件，
        // runtime-only 构建无法编译，会导致列表组件渲染为空
        "vue$": "vue/dist/vue.common.js"
      }
    }
  },
  chainWebpack: config => {
    // chainWebpack 在 vue-cli 内部插件（base.js 设置 runtime alias）之后执行，
    // 覆盖为 CJS 完整版：ESM 完整版会被 webpack tree-shaking 删掉编译器，
    // CommonJS 入口（prod=vue.common.prod.js 压缩完整版）不会被静态分析删除
    config.resolve.alias.set("vue$", "vue/dist/vue.common.js")
  },
  // 不转译 node_modules（现代浏览器直接支持 ES6；转译 element-ui 会使构建从分钟级变十几分钟）
  transpileDependencies: [],
};
