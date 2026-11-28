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
        'css/main.*.css',
        'css/chunk-vendors.*.css',
        'css/[0-9]*.css',
        'index.html',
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
  ],
  optimization: {
    splitChunks: {
      cacheGroups: {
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
