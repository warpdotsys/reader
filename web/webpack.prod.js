// 生产构建：把 web/ 源码构建成可直接替换 src/main/resources/web/ 的静态资源
//
// 为什么不用 vue-cli-service build：
//   本机实测它要跑 10 分钟以上仍未出 dist（transpileDependencies + PWA + Terser 叠加），
//   而下面这份 webpack 4 配置 1-2 分钟就能出产物。
//
// 保留 reader-dev 源码原本的两处关键设定：
//   1. vue$ -> vue/dist/vue.common.js（完整版含编译器，Index.vue 有内联 template 字符串）
//   2. stylus 支持（26 个 .vue 用 <style lang="stylus">）
//
// 用法：node node_modules/webpack/bin/webpack.js --config webpack.prod.js
const path = require('path')
const webpack = require('webpack')
const { GenerateSW } = require('workbox-webpack-plugin')
const { VueLoaderPlugin } = require('vue-loader')
const HtmlWebpackPlugin = require('html-webpack-plugin')
const MiniCssExtractPlugin = require('mini-css-extract-plugin')
const { CleanWebpackPlugin } = require('clean-webpack-plugin')
const CopyPlugin = require('copy-webpack-plugin')

const OUT = path.resolve(__dirname, '../src/main/resources/web')

module.exports = {
  mode: 'production',
  entry: path.resolve(__dirname, 'src/main.js'),
  output: {
    path: OUT,
    filename: 'js/[name].[contenthash:8].js',
    chunkFilename: 'js/[name].[contenthash:8].js',
    publicPath: '/',
  },
  resolve: {
    extensions: ['.js', '.vue', '.json'],
    alias: {
      // 完整版 Vue（含模板编译器）：Index.vue 等存在内联 template 字符串
      vue$: 'vue/dist/vue.common.js',
      '@': path.resolve(__dirname, 'src'),
      // 源码里用 ~ 前缀引用 node_modules 资源（stylus 常见写法）
      '~': path.resolve(__dirname, 'node_modules'),
    },
  },
  module: {
    rules: [
      {
        test: /\.m?js$/,
        // 只转译本项目源码：node_modules 不转译（否则构建会从分钟级掉到十几分钟）
        // reader-dev 源码里用了 ?? / ?. 等现代语法，webpack 4 解析器不认，必须有 babel
        exclude: /node_modules/,
        loader: 'babel-loader',
      },
      { test: /\.vue$/, loader: 'vue-loader' },
      {
        test: /\.css$/,
        use: [MiniCssExtractPlugin.loader, 'css-loader'],
      },
      {
        test: /\.styl(us)?$/,
        use: [MiniCssExtractPlugin.loader, 'css-loader', 'stylus-loader'],
      },
      {
        test: /\.(png|jpe?g|gif|svg|webp|woff2?|ttf|eot)$/,
        use: [
          {
            loader: 'url-loader',
            options: {
              limit: 8192,
              name: 'img/[name].[hash:8].[ext]',
              esModule: false,
            },
          },
        ],
      },
    ],
  },
  plugins: [
    new VueLoaderPlugin(),
    // 关键：不定义这些，产物里 process.env.BASE_URL 会取 webpack 的 process shim（env 是空对象），
    // 于是 router 的 base 变成 undefined，SW 注册路径变成 "undefinedservice-worker.js"（必然 404）
    new webpack.DefinePlugin({
      'process.env.BASE_URL': JSON.stringify('/'),
      // 版本号以 build.gradle.kts 的 version 为准（web/package.json 是前端工程自己的，
      // 与发布版本无关）。页面左上角显示的 $store.state.version 用的是这个。
      'process.env.VUE_APP_APP_VERSION': JSON.stringify(
        'v' +
          (() => {
            // 版本号唯一源头是 gradle.properties（build.gradle.kts 也从那里读）
            try {
              const fs = require('fs')
              const path = require('path')
              const gp = path.join(__dirname, '..', 'gradle.properties')
              const m = fs.readFileSync(gp, 'utf-8').match(/^version=([0-9.]+)$/m)
              return m ? m[1] : '0.0.0'
            } catch (e) {
              return '0.0.0'
            }
          })()
      ),
      /* 原来这里用的是 Date.now()，导致每次构建产出的 main.js 内容都不同，
         contenthash 也随之变化 —— 同样的源码两次构建得到两个不同的文件名，
         产物完全不可重现。后果：CI 缓存失效、无法用 hash 比对两次构建是否等价、
         Docker 层缓存每次都 miss。

         改成「版本号 + git commit 短 hash + 有无未提交改动」：
           有 commit hash  → 同一份代码永远产出同一个 hash
           工作区脏时加 -dirty → 提醒这不是一个干净的构建

         非 git 环境（比如只用源码包）则退化到一个固定值，不再用时间戳。 */
      'process.env.VUE_APP_BUILD_VERSION': JSON.stringify(
        'v' +
          require('./package.json').version +
          '-' +
          (() => {
            /* Docker 构建时 .git 被 .dockerignore 排除了，本地取不到 SHA。
               所以优先读环境变量 GIT_SHA（由 docker build --build-arg 传进来，
               CI 里由 build.yml 从 github.sha 取前 7 位）。
               这样镜像里的前端版本号也能追溯到具体 commit。 */
            if (process.env.GIT_SHA) return process.env.GIT_SHA;
            try {
              const { execSync } = require('child_process');
              const sha = execSync('git rev-parse --short HEAD', {
                encoding: 'utf8',
                stdio: ['ignore', 'pipe', 'ignore'],
              }).trim();
              let dirty = '';
              try {
                const st = execSync('git status --porcelain', {
                  encoding: 'utf8',
                  stdio: ['ignore', 'pipe', 'ignore'],
                }).trim();
                if (st) dirty = '-dirty';
              } catch (e) {
                /* 拿不到状态就不加后缀 */
              }
              return sha + dirty;
            } catch (e) {
              return 'nogit';
            }
          })()
      ),
    }),
    new HtmlWebpackPlugin({
      template: path.resolve(__dirname, 'public/index.html'),
      filename: 'index.html',
      // 模板里有 <%= BASE_URL %>（vue-cli 注入的变量），原生 html-webpack-plugin 要自己给
      templateParameters: { BASE_URL: '/' },
      inject: true,
      minify: { removeComments: true, collapseWhitespace: true, removeAttributeQuotes: false },
    }),
    new MiniCssExtractPlugin({ filename: 'css/[name].[contenthash:8].css' }),
    new CleanWebpackPlugin({
      // 只清本工程产出的，保留原版资源（bg/img/fonts/simple-web/bookSourceDebug/第三方库）
      cleanOnceBeforeBuildPatterns: [
        'js/main.*.js',
        'js/chunk-vendors.*.js',
        'js/[0-9]*.js',
        'js/runtime.*.js',
        // 路由动态 import 拆出的 chunk（webpackChunkName: index / reader），每次构建哈希会变
        'js/index.*.js',
        'js/reader.*.js',
        'js/setting.*.js',
        // 业务共享 chunk：VirtList 等被多路由共用，每次构建哈希会变
        'js/index~reader.*.js',
        'css/main.*.css',
        'css/chunk-vendors.*.css',
        'css/[0-9]*.css',
        'css/index.*.css',
        'css/reader.*.css',
        'css/setting.*.css',
        'index.html',
        'service-worker.js',
      ],
      dangerouslyAllowCleanPatternsOutsideProject: false,
    }),
    new CopyPlugin([
      { from: path.resolve(__dirname, '../src/main/resources/web/bg'), to: 'bg' },
      { from: path.resolve(__dirname, '../src/main/resources/web/img'), to: 'img' },
      { from: path.resolve(__dirname, '../src/main/resources/web/fonts'), to: 'fonts' },
      { from: path.resolve(__dirname, '../src/main/resources/web/simple-web'), to: 'simple-web' },
      { from: path.resolve(__dirname, '../src/main/resources/web/bookSourceDebug'), to: 'bookSourceDebug' },
      { from: path.resolve(__dirname, '../src/main/resources/web/favicon.ico'), to: 'favicon.ico' },
      { from: path.resolve(__dirname, '../src/main/resources/web/browsertest.html'), to: 'browsertest.html' },
    ]),
    // 重新生成 Service Worker（替代原版遗留的 service-worker.js + precache-manifest.*.js）
    // 那两个文件列的是 3.2.14 的分块（app.54619a3e.js 等），早已不存在，SW 安装必然 404。
    // 参数照 reader-dev 的 vue.config.js 里 pwa.workboxOptions 来。
    new GenerateSW({
      swDest: 'service-worker.js',
      exclude: [/index\.html$/, /\.map$/],
      importScripts: ['sw.js'],
      cleanupOutdatedCaches: true,
      runtimeCaching: [
        {
          urlPattern: /^https?:\/\/[^/]*\/?$/,
          handler: 'NetworkFirst',
          options: { cacheName: 'home', cacheableResponse: { statuses: [200] } },
        },
      ],
    }),
  ],
  optimization: {
    /* webpack 4 默认 moduleIds 是 'natural' —— 按模块被解析到的顺序编号。
       这个顺序在 Windows 上不稳定（受文件系统读取顺序影响），
       同样的源码两次构建会得到不同的模块 ID，进而 contenthash 也不同。
       改成 'hashed'：ID 由模块路径的哈希决定，与解析顺序无关。 */
    moduleIds: 'hashed',
    chunkIds: 'named',
    splitChunks: {
      cacheGroups: {
        // 业务代码里被两个及以上路由 chunk 共用的模块（如 VirtList），
        // 单独拆成 index~reader，避免每个路由各下载一份
        shared: {
          name: 'index~reader',
          minChunks: 2,
          chunks: 'all',
          priority: -5,
          enforce: true,
          reuseExistingChunk: true,
        },
        vendors: {
          test: /[\\/]node_modules[\\/]/,
          name: 'chunk-vendors',
          chunks: 'all',
          priority: -10,
        },
      },
    },
    runtimeChunk: false,
  },
  performance: { hints: false },
  stats: 'errors-warnings',
}
