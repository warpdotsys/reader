# Reader

在线阅读服务端，自带 Web 前端、渲染服务与桌面客户端。

| 层 | 技术 |
|---|---|
| 后端 | Kotlin 2.0.21 / Java，Spring Boot 3.4.1 + Vert.x 4.5.13，JDK 21 |
| 前端 | Vue 2 + Vuex + Vue Router + ElementUI |
| 渲染服务 | Node 20 + Playwright（WebKit） |
| 桌面端 | Tauri 2（Rust） |

## 目录

```
src/main/kotlin/              服务端 Kotlin 源码
src/main/java/                Java 源码
src/lib/                      本地依赖（改造过的 Rhino）
src/main/resources/
  application.yml             默认配置
  web/                        Web 前端静态资源（构建产物）
  simple-web/                 电子墨水屏精简界面
  bookSourceDebug/            书源调试页
build.gradle.kts              Gradle 构建脚本
gradle.properties            构建参数
Dockerfile                    镜像构建（两阶段，JDK 21）
docker-compose.yml            部署编排（主服务 + 渲染服务）
.env.example                  环境变量模板
web/                          前端源码工程
webview/                      渲染服务源码
desktop/                      桌面客户端（Tauri 2）
```

## 后端

### 构建

需 JDK 21。

```bash
./gradlew bootJar
# 产物：build/libs/reader-pro-3.2.17.jar
```

`bootJar` 结束后会自动把产物同步到 `desktop/resources/reader.jar`（`syncDesktopJar` 任务），
桌面端打包资源不会与后端版本脱节。

### 运行

```bash
java -jar build/libs/reader-pro-3.2.17.jar
# 默认 http://localhost:8080
```

指定端口与数据目录：

```bash
java -jar reader-pro-3.2.17.jar \
  --reader.server.port=8080 \
  --reader.app.workDir=/path/to/work
```

### 配置

全部通过环境变量或启动参数传入，不进镜像、不入仓库。

下面每一项都可以用环境变量覆盖，名字是 `READER_APP_` 加大写下划线形式
（`workDir` → `READER_APP_WORKDIR`），也可以用启动参数 `--reader.app.workDir=...`。

#### 基础

| 变量 | 默认 | 说明 |
|---|---|---|
| `READER_APP_WORKDIR` | `.` | 工作目录。书籍、封面、缓存、日志、用户数据都放这儿 |
| `READER_APP_SHOWUI` | `false` | 是否显示本机 UI（服务端部署保持 false）|
| `READER_APP_DEBUG` | `false` | 调试模式 |
| `READER_APP_DEBUGLOG` | `false` | 记录书源调试日志，排查规则问题时开 |
| `READER_APP_PACKAGED` | `false` | 是否以打包形式运行（桌面端用）|

#### 鉴权

| 变量 | 默认 | 说明 |
|---|---|---|
| `READER_APP_SECURE` | `false` | `true` 开启登录鉴权（多用户）。公网部署必须开 |
| `READER_APP_SECUREKEY` | 空 | 管理员密码。开启鉴权后必填，至少 8 位 |
| `READER_APP_INVITECODE` | 空 | 注册邀请码。留空则任何人都能注册 |
| `READER_APP_MINUSERPASSWORDLENGTH` | `8` | 用户密码最短长度 |
| `READER_APP_AUTOCLEARINACTIVEUSER` | `0` | 自动清理多少天未登录的用户，0 表示不清理 |

#### 配额

| 变量 | 默认 | 说明 |
|---|---|---|
| `READER_APP_USERLIMIT` | `15` | 最多允许多少用户 |
| `READER_APP_USERBOOKLIMIT` | `200` | 每个用户最多多少本书 |
| `READER_APP_DEFAULTUSERBOOKLIMIT` | `200` | 新用户默认书籍上限 |
| `READER_APP_DEFAULTUSERBOOKSOURCELIMIT` | `100` | 新用户默认书源上限 |
| `READER_APP_DEFAULTUSERENABLEWEBDAV` | `true` | 新用户是否默认开启 WebDAV |
| `READER_APP_DEFAULTUSERENABLELOCALSTORE` | `true` | 新用户是否默认开启本地书仓 |
| `READER_APP_DEFAULTUSERENABLEBOOKSOURCE` | `true` | 新用户是否默认开启书源功能 |
| `READER_APP_DEFAULTUSERENABLERSOURCE` | `true` | 新用户是否默认开启 RSS 功能 |

#### 缓存与更新

| 变量 | 默认 | 说明 |
|---|---|---|
| `READER_APP_CACHECHAPTERCONTENT` | `true` | 缓存章节正文，省重复抓取 |
| `READER_APP_SHELFUPDATEINTEVAL` | `30` | 书架自动更新间隔（分钟）|
| `READER_APP_REMOTEBOOKSOURCEUPDATEINTERVAL` | `720` | 远程书源订阅更新间隔（分钟）|
| `READER_APP_AUTOBACKUPUSERDATA` | `false` | 自动备份用户数据 |

#### 代理

| 变量 | 默认 | 说明 |
|---|---|---|
| `READER_APP_PROXY` | `false` | 是否走代理 |
| `READER_APP_PROXYTYPE` | `HTTP` | 代理类型：`HTTP` / `SOCKS` |
| `READER_APP_PROXYHOST` | 空 | 代理地址 |
| `READER_APP_PROXYPORT` | 空 | 代理端口 |
| `READER_APP_PROXYUSERNAME` | 空 | 代理用户名 |
| `READER_APP_PROXYPASSWORD` | 空 | 代理密码。**用 .env 传，别写进 compose** |

#### 渲染服务

| 变量 | 默认 | 说明 |
|---|---|---|
| `READER_APP_REMOTEWEBVIEWAPI` | 空 | 渲染服务地址，如 `http://readerwebview:8050`。留空则 webview 类书源不可用 |

#### 数据库

| 变量 | 默认 | 说明 |
|---|---|---|
| `READER_APP_MONGOURI` | 空 | MongoDB 连接串。留空则用本地 JSON 文件存储 |
| `READER_APP_MONGODBNAME` | `reader` | 数据库名 |

另有两项在 `reader.server` 下：

| 变量 | 默认 | 说明 |
|---|---|---|
| `READER_SERVER_PORT` | `8080` | 监听端口 |
| `READER_SERVER_CONTEXTPATH` | 空 | 部署在子路径时填，如 `/reader` |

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
- 路由懒加载拆包 → `js/{index,reader,setting}.[hash].js`
- 两个路由共用的模块单独拆成 `js/index~reader.[hash].js`
- 样式抽离 → `css/*.css`
- `DefinePlugin` 注入三项：
  - `process.env.BASE_URL` = `/`（不注入会让 router 的 base 变成 `undefined`，
    Service Worker 注册路径也会拼错）
  - `process.env.VUE_APP_APP_VERSION` = `v` + `build.gradle.kts` 里的 `version`
    （页面左上角显示的就是这个，跟着发布版本走）
  - `process.env.VUE_APP_BUILD_VERSION` = `v` + 前端工程版本 + 时间戳
- Service Worker 由 `workbox-webpack-plugin` 生成：`exclude: index.html`、
  `importScripts: sw.js`、首页 network-first
- `CleanWebpackPlugin` 只清本次产物（含路由动态 chunk 的通配），
  `bg/ img/ fonts/ bookSourceDebug/` 等静态资源不动

### 页面

| 路由 | 说明 |
|---|---|
| `#/` | 书架与搜索 |
| `#/reader` | 阅读器（正文、目录、阅读设置、书源、书架弹层）|
| `#/setting` | 桌面客户端启动参数。浏览器里打开时表单禁用并给出说明 |

## 渲染服务

部分书源需要真实浏览器执行 JavaScript 才能取到正文，由独立服务提供。源码在 `webview/`。

### 构建与运行

```bash
docker build -t reader-webview:latest webview/

docker network create reader-net

docker run -d --name readerwebview --network reader-net \
  --restart always -e TZ=Asia/Shanghai reader-webview:latest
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

## 桌面客户端

Tauri 2 外壳，负责在本机拉起服务、开窗口指向它，并给设置页提供启动参数的读写。
源码在 `desktop/`。

### 职责

```
读配置（%APPDATA%/reader-desktop/config.json）
  ↓
定位 jar（资源目录 → 可执行文件同级 → 开发期 build/libs）
  ↓
端口已有服务？ ── 是 ──→ 跳过启动
  │ 否
  ↓
spawn java -jar reader.jar --server.port=N [...]
  ↓
等端口就绪（最多 40s）→ 建窗口加载 http://127.0.0.1:N
```

关窗时收掉 java 进程。

### 给前端的命令

| 命令 | 参数 | 返回 |
|---|---|---|
| `get_config` | — | `LauncherConfig` |
| `save_config` | `{ config }` | `bool` |
| `check_java` | `{ javaPath }` | `bool` |
| `stop_server` | — | `bool` |
| `server_url` | — | `String` |

字段与 `web/src/views/Setting.vue` 的表单一一对应，改一处必须同步另一处。

### 构建

```bash
./gradlew bootJar            # 会自动同步到 desktop/resources/reader.jar
cd desktop
npm install
npm run build                # 产出 NSIS 安装包
```

Windows 需要 WebView2 运行时（Win10 1803+ 自带）。

`desktop/src-tauri/icons/` 目前是纯色占位图，正式发版前替换。

## 部署

两种方式，二选一。

### 方式一：docker compose（推荐）

仓库自带 `docker-compose.yml`，把主服务与渲染服务一起拉起来，含健康检查与依赖顺序。

```bash
cp .env.example .env      # 然后改里面的 READER_APP_SECUREKEY
docker compose up -d
docker compose logs -f reader
```

`.env` 里全是敏感值（管理员密码、邀请码），**已在 .gitignore 中排除，不要提交**。
只有 `.env.example` 会进仓库，它只放占位值。

| 配置 | 默认 | 说明 |
|---|---|---|
| `READER_PORT` | `4396` | 对外端口，容器内仍是 8080 |
| `READER_DATA` | `./data/storage` | 数据目录，整目录挂到容器的 `/storage` |
| `READER_APP_SECURE` | `true` | 是否要求登录 |
| `READER_APP_USERLIMIT` | `50` | 用户数上限 |
| `READER_APP_USERBOOKLIMIT` | `500` | 每用户书籍上限 |
| `WEBVIEW_MAX_CONCURRENT` | `4` | 渲染并发，每路一个 WebKit 实例 |

数据目录是**整目录挂载**，`/storage/data` 下每个用户各自的目录都在里面，
注册新用户不需要改 compose、不需要重建容器。

备份：

```bash
docker run --rm -v "$PWD/data/storage:/data" -v "$PWD:/out" alpine \
  tar czf /out/storage-$(date +%F).tar.gz -C /data .
```

渲染服务默认从本仓库 `webview/` 构建。想用远端现成镜像就注释掉
`docker-compose.yml` 里的 `build:`，把 `WEBVIEW_IMAGE` 指过去。

### 方式二：docker run

```bash
docker build -t reader:3.2.18 .

docker run -d --name reader \
  -p 8080:8080 \
  -v /path/to/storage:/storage \
  -e READER_APP_SECURE=true \
  -e READER_APP_SECUREKEY=<管理员密码> \
  -e READER_APP_INVITECODE=<邀请码> \
  -e READER_APP_REMOTEWEBVIEWAPI=http://readerwebview:8050 \
  reader:3.2.18
```

### 镜像构成

两阶段构建，`eclipse-temurin:21-jdk` 打 bootJar，`eclipse-temurin:21-jre` 运行。

```
/app/bin/reader.jar     服务端
/storage                VOLUME，数据目录
EXPOSE 8080
```

运行时默认：

```
READER_APP_WORKDIR=/                     工作目录
READER_APP_CACHECHAPTERCONTENT=true      缓存章节正文
JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75 -XX:+UseG1GC
```

`MaxRAMPercentage=75` 让 JVM 按容器内存上限自动算堆，不必手工写 `-Xmx`。

### CI

`.github/workflows/build.yml`：

- **触发**：push tag `v*`，或手动 `workflow_dispatch`（可选是否推镜像）
- **步骤**：preflight（凭据扫描）→ build-jar → build-image
- **镜像**：`ghcr.io/<owner>/reader:<tag>`，附带 `legacy` / `latest` 别名
- **权限**：`packages:write`（内置 `GITHUB_TOKEN`）

发版：

```bash
git tag v3.2.18
git push origin v3.2.18
```

## 许可

GNU General Public License v3.0
