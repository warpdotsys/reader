# Reader

在线阅读服务端 + Web 前端。

- 后端：Kotlin / Java，Spring Boot 2.1.6 + Vert.x 3.8.5
- 前端：Vue 2 + Vuex + Vue Router + ElementUI
- 渲染服务：Node + Playwright（WebKit），处理需要执行 JS 的书源

## 目录

```
src/main/kotlin/              服务端 Kotlin 源码
src/main/java/                Java 源码
src/main/resources/
  application.yml             默认配置
  web/                        Web 前端静态资源
  simple-web/                 电子墨水屏精简界面
  bookSourceDebug/            书源调试页
build.gradle.kts              Gradle 构建脚本
Dockerfile                    镜像构建
web/                          前端源码工程
webview/                      渲染服务源码
```

## 后端

### 构建

需 JDK 8+（目标字节码 Java 8）。

```bash
./gradlew bootJar
# 产物：build/libs/reader-pro-3.2.14.jar
```

### 运行

```bash
java -jar reader-pro-3.2.14.jar
# 默认 http://localhost:8080
```

### 配置

全部通过环境变量传入，不进镜像、不入仓库：

| 变量 | 说明 |
|---|---|
| `READER_APP_SECURE` | `true` 开启登录鉴权（多用户模式）|
| `READER_APP_SECUREKEY` | 管理员密码 |
| `READER_APP_INVITECODE` | 注册邀请码 |
| `READER_APP_REMOTEWEBVIEWAPI` | 渲染服务地址，如 `http://readerwebview:8050` |
| `READER_APP_WORKDIR` | 工作目录 |
| `READER_APP_USERLIMIT` | 用户数上限 |
| `READER_APP_USERBOOKLIMIT` | 每用户书籍上限 |
| `READER_APP_CACHECHAPTERCONTENT` | 是否缓存章节正文 |

### 静态资源

`YueduApi` 里挂了三处 `StaticHandler`：

| 路由 | classpath 目录 | 用途 |
|---|---|---|
| `/*` | `web/` | Web 前端 |
| `/simple-web` | `simple-web/` | 电子墨水屏界面 |
| `/assets/*` `/book-assets/*` `/epub/*` | 挂载自 `storage/` | 用户资源与书籍内容 |

## 前端

源码在 `web/`，产物在 `src/main/resources/web/`，构建后由服务端托管。

### 开发

```bash
cd web
npm install
npm run serve          # 默认 8081，可用 --port 改
```

`web/vue.config.js` 的 `devServer.proxy` 决定接口转发到哪个后端，改这里即可切换。

### 构建

```bash
cd web
node node_modules/webpack-cli/bin/cli.js --config webpack.prod.js
```

产物直接写入 `src/main/resources/web/`，随后 `bootJar` 会把它打进 jar 的
`BOOT-INF/classes/web/`。

构建链路的几个约定：

- 入口 `src/main.js` → `js/main.[hash].js`
- 依赖拆包 → `js/chunk-vendors.[hash].js`
- 路由懒加载拆包 → `js/{index,reader}.[hash].js`
- 样式抽离 → `css/*.css`
- `DefinePlugin` 注入 `process.env.BASE_URL` 与 `VUE_APP_BUILD_VERSION`
  （不注入会让 router 的 base 变成 `undefined`，Service Worker 注册路径也会拼错）
- Service Worker 由 `workbox-webpack-plugin` 生成：`exclude: index.html`、
  `importScripts: sw.js`、首页 network-first
- `CleanWebpackPlugin` 只清本次产物（含路由动态 chunk 的通配），
  `bg/ img/ fonts/ bookSourceDebug/` 等静态资源不动

### 页面

| 路由 | 说明 |
|---|---|
| `#/` | 书架与搜索 |
| `#/reader` | 阅读器（正文、目录、阅读设置、书源、书架弹层）|

## 渲染服务

部分书源需要真实浏览器执行 JavaScript 才能取到正文，由独立服务提供。源码在 `webview/`。

```bash
docker build -t remote-webview:latest webview/

docker network create reader-net

docker run -d --name readerwebview --network reader-net \
  --restart always -e TZ=Asia/Shanghai remote-webview:latest
```

服务端通过 `READER_APP_REMOTEWEBVIEWAPI=http://readerwebview:8050` 连它。
未部署时，依赖渲染的书源不可用，其它书源不受影响。

### 接口

| 端点 | 说明 |
|---|---|
| `POST /render.html` | 渲染入口，JSON body：`url` `html` `headers` `js_source` `proxy` `http_method` `body` `encode` `tag` `sourceRegex` |
| `GET /health` | `{renderingCount, renderedCount, queuedCount, rejectedCount, maxConcurrent}` |

响应体按请求内容三选一：命中 `sourceRegex` 的网络响应、`js_source` 的求值结果、整页 HTML。
目标站与浏览器侧的 Cookie 通过 `Set-Cookie` 响应头带回，供服务端维持会话。

### 参数

| 变量 | 默认 | 说明 |
|---|---|---|
| `PORT` | `8050` | 监听端口 |
| `MAX_CONCURRENT` | `4` | 同时渲染数上限，超出排队 |
| `MAX_QUEUE` | `64` | 排队上限，超出返回 503 |
| `RENDER_TIMEOUT_MS` | `30000` | 单次渲染总超时 |
| `LOAD_TIMEOUT_MS` | `15000` | 页面加载超时 |
| `JS_SOURCE_MAX_TRIES` | `30` | `js_source` 轮询次数 |
| `MAX_BODY_BYTES` | `2097152` | 请求体上限 |

渲染用 WebKit，桌面 Safari 指纹，图片与音视频一律不下载。

## 部署

### 镜像

```bash
docker build -t reader:3.2.14 .
```

运行时挂载数据目录，敏感配置用 `-e` 传入：

```bash
docker run -d --name reader \
  -p 8080:8080 \
  -v /path/to/storage:/storage \
  -e READER_APP_SECURE=true \
  -e READER_APP_SECUREKEY=<管理员密码> \
  -e READER_APP_INVITECODE=<邀请码> \
  -e READER_APP_REMOTEWEBVIEWAPI=http://readerwebview:8050 \
  reader:3.2.14
```

### CI

`.github/workflows/build.yml`：

- **触发**：push tag `v*`，或手动 `workflow_dispatch`（可选是否推镜像）
- **步骤**：preflight（凭据扫描）→ build-jar → build-image
- **镜像**：`ghcr.io/<owner>/reader:<tag>`，附带 `legacy` / `latest` 别名
- **权限**：`packages:write`（内置 `GITHUB_TOKEN`）

发版：

```bash
git tag v3.2.16
git push origin v3.2.16
```

## 许可

GNU General Public License v3.0
