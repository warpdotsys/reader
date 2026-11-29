# web/ —— 前端构建说明

## 唯一正确的构建命令

```bash
node node_modules/webpack/bin/webpack.js --config webpack.prod.js
```

或者 `npm run build`（已指向同一条命令）。

**不要用 `vue-cli-service build`**（保留为 `npm run build:vuecli`，仅供排查用）。原因见下。

## 为什么是 webpack.prod.js 而不是 vue-cli

项目里有两套构建配置并存，历史包袱。

| | `webpack.prod.js` | `vue-cli-service build` |
|---|---|---|
| 配置文件 | 手写 webpack 4，不读 `vue.config.js` | 读 `vue.config.js` |
| ESLint | **不跑** | **跑**，项目里有既有 lint 错误，直接失败 |
| 插件链 | 6 个手写 | vue-cli 全家桶（babel/eslint/pwa） |
| publicPath | `/` → `src="/js/main.xxx.js"` | `./` → `src="js/app.xxx.js"` |
| 产物入口 | `main.[hash].js` | `app.[hash].js` |
| 输出目录 | **直接 `src/main/resources/web/`** | 先 `dist/`，再靠 `npm run sync` 搬 |
| 耗时 | **1-2 分钟** | 10 分钟以上，常卡住 |

历史上一直用的是 `webpack.prod.js` —— 入库产物的引用是 `src="/js/main.a6af60bb.js"`，绝对路径 + `main` 入口，正对应后者的输出特征。

## 产物不入库

`src/main/resources/web/` 下的构建产物**不提交进 git**，规则见仓库根的 `.gitignore`：

```
js/{main,chunk-vendors,index,index~reader,reader,setting}.*.js
css/*.css
index.html
service-worker.js
```

这些每次构建哈希都会变。入库会导致三个问题：源码与产物必然不同步、git 历史膨胀、PR 里源码改动和二进制噪声混在一起。

产物由 **CI** 和 **Dockerfile 的 node 阶段**生成。

### 但源资源仍然入库

`src/main/resources/web/` 下这些是**源资源**，不要加进 `.gitignore`：

```
bg/  img/  fonts/  bookSourceDebug/  favicon.ico  browsertest.html
js/dash.all.min.js  js/flv.min.js  js/hls.min.js
js/pear-player.min.js  js/webtorrent.min.js
```

`webpack.prod.js` 的 `CopyPlugin` 会从这些目录把资源复制进产物，
所以构建时它们必须已经存在。

## 本地开发流程

```bash
cd web
npm ci                                    # 首次或 lock 变动后
npm run build                             # 产出到 ../src/main/resources/web/
cd ..
./gradlew bootJar                          # 打包（产物已被包含）
```

只跑前端热更新：

```bash
cd web && npm run serve                   # vue-cli dev server，端口见 vue.config.js
```

注意 `npm run serve` 用的是 vue-cli 那套（带 ESLint 报错但不中断），仅供本地调试。

## 依赖锁文件

`package-lock.json` 是 **lockfileVersion 3**，兼容 npm 7+。

**改动依赖后必须重新生成**：

```bash
npm install          # 会更新 lock
git add package-lock.json
```

否则 `npm ci` 会因 `package.json` 与 `package-lock.json` 不同步而失败
（典型症状：`Missing: ajv@6.15.0 from lock file`，webpack 4 依赖的 ajv@6 条目丢失）。

## 已知的环境要求

- **Node 20**（CI 与 Dockerfile 都用这个版本）
- **webpack 4.47.0** 自带 md4 的**纯 JS 实现**（`lib/util/hash/md4.js`，
  注释写着 "From Webpack 5"），默认 `hashFunction: md4` 走的就是这个 JS 版，
  不是原生 crypto。所以 Node 17+ 的 OpenSSL 3 移除 md4 之后仍然能构建，
  **不需要** `NODE_OPTIONS=--openssl-legacy-provider`。

  实测（Node 24.22.2，OpenSSL 3）：
  ```
  require('webpack/lib/util/createHash')('md4').update('hello').digest('hex')
  → 866437cb7a794bce2b727acc0362ee27
  ```
  与 MD4 标准测试向量一致，确认走的是 JS 实现。

  （`lib/util/hash/wasm-hash.js` 是另一个东西 —— 那是 webpack 5 里
  xxhash64 之类的 wasm 基类，跟 md4 无关。旧版本文档这里写成
  "wasm polyfill" 是不准确的。）
- 零原生模块，`npm ci` 不需要编译

## 排障

**构建报 `Cannot find module 'xxx'`**
`node_modules` 不完整，重跑 `npm ci`。

**构建报 `Missing: ajv@6.x from lock file`**
lock 文件被弄坏了，重新 `npm install` 生成。

**产物里 `index~reader.*.js` 越积越多**
`webpack.prod.js` 的 `cleanOnceBeforeBuildPatterns` 漏了规则。
当前应包含 16 条，覆盖 `js/{main,chunk-vendors,index,index~reader,reader,setting}`、
`css/*.css`、`index.html`、`service-worker.js`。

**改了样式但界面没变**
产物没重建。跑一次 `npm run build`。
