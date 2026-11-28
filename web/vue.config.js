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
  productionSourceMap: false,
  runtimeCompiler: true,
  devServer: {
    port: 8950,
    host: '0.0.0.0',
    disableHostCheck: true,
    // 后端指向本机 reader3 容器（生产 4396 / 原版 4400 可切换）
    proxy: {
      '/reader3': { target: 'http://127.0.0.1:4396', changeOrigin: true },
      '/assets': { target: 'http://127.0.0.1:4396', changeOrigin: true },
      '/book-assets': { target: 'http://127.0.0.1:4396', changeOrigin: true },
      '/cover': { target: 'http://127.0.0.1:4396', changeOrigin: true },
      '/img': { target: 'http://127.0.0.1:4396', changeOrigin: true },
      '/epub': { target: 'http://127.0.0.1:4396', changeOrigin: true }
    }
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
