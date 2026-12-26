# Reader

在线阅读服务端，自带 Web 前端、渲染服务与桌面客户端。

| 层 | 技术 |
|---|---|
| 后端 | Kotlin 2.0.21 / Java，Spring Boot 3.4.1 + Vert.x 4.5.13，JDK 21 |
| 前端 | Vue 3（无构建静态 SPA：`web/js/` + `web/css/skin-koodo.css`，`node web/build.mjs` 同步产物） |
| 渲染服务 | Node 20 + Playwright（WebKit，含渲染缓存与 `live.js` 安全策略） |
| 桌面端 | Tauri 2（Rust）+ NSIS 安装包 |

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
Dockerfile                    镜像构建（三阶段：Node 同步前端 → JDK 21 bootJar → JRE 21 运行）
docker-compose.yml            部署编排（主服务 + 渲染服务）
.env.example                  环境变量模板
web/                          前端源码工程
webview/                      渲染服务源码
desktop/                      桌面客户端（Tauri 2）
```

## 后端

### 构建

需 JDK 21（以及 Node 20 用于同步前端静态资源）。

```bash
node web/build.mjs
./gradlew bootJar
# 产物：build/libs/reader-3.3.0.jar
```

`bootJar` 结束后会自动把产物同步到 `desktop/resources/reader.jar`（`syncDesktopJar` 任务），
桌面端打包资源不会与后端版本脱节。

### 运行

```bash
java -jar build/libs/reader-3.3.0.jar
# 默认 http://localhost:8080
```

指定端口与数据目录：

```bash
java -jar reader-3.3.0.jar \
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
| `READER_APP_TRUSTEDPROXIES` | 空 | 可信反向代理 IP/CIDR 列表。配置后仅允许白名单代理透传 `X-Forwarded-Proto: https` |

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

### 封面代理

`GET /reader3/cover?path=<图片 URL>[&origin=<书源 URL>][&bookUrl=<书籍 URL>]` 在许可证开启 `coverProxy` 时读取远程封面并返回图片字节。`path` 只接受 HTTP(S)、协议相对地址或由当前请求协议补全的地址；`data:` 地址由前端直接消费，空值和非 HTTP(S) 返回 404。

`origin` 与 `bookUrl` 用于把封面请求绑定到正确的书源上下文：前端 `serverProxy` 模式会自动携带二者，服务端也可在未提供 `bookUrl` 时按书架中的封面地址反查书籍。若对应书源配置了 `coverDecodeJs`，代理先执行脚本（绑定 `result` 原始字节、`src` 图片地址与 `book`），确认结果是合法图片后才写入缓存；脚本失败或返回非字节数组时不会缓存密文。缓存键包含 `bookSourceUrl + 图片地址`，不同书源的同名 URL 不会互相复用解密结果。旧调用只传 `path` 仍然兼容。

### 书源事件与购买动作

`POST /reader3/callBack` 执行书源的 `ruleContent.callBackJs`。请求体传 `event`，并用 `url`（可附带 0-based `index`）指向书架书籍，或用 `bookSourceUrl` 指向书源级事件；`result` 会原样绑定给脚本。只有 `eventListener=true` 且配置了回调脚本的书源才会执行，响应 `data.ran` 表示实际执行状态。支持的事件名为：

`clickAuthor`、`longClickAuthor`、`clickBookName`、`longClickBookName`、`clickCustomButton`、`longClickCustomButton`、`clickShareBook`、`clickClearCache`、`clickCopyBookUrl`、`clickCopyTocUrl`、`clickCopyPlayUrl`、`clickBookLabel`、`longClickBookLabel`、`addBookShelf`、`delBookShelf`、`saveRead`、`startRead`、`endRead`、`startShelfRefresh`、`endShelfRefresh`。

脚本绑定 `event/result/book/chapter/source/java`；回调缺少 `result` 时以 JavaScript `null` 存在。`jsLib` 可写纯 JavaScript，也可写 `{ "名称": "https://.../helper.js" }`，远程脚本按用户空间和 URL 缓存 24 小时，单脚本上限 2 MB。

`POST /reader3/payAction` 接收 `{ "url": "<书架书籍链接>", "index": <章节序号> }`，执行当前书源的 `ruleContent.payAction`。成功响应有三种动作：`url` 返回已校验为 HTTP(S) 的购买链接，`reload` 表示购买成功并已清理该章服务端与本地章节缓存，`completed` 表示脚本已完成站内购买且无需跳转。文件类书源还可在 `ruleBookInfo.downloadUrls` 中配置下载地址规则；结果会解析为绝对 URL、去空并去重后保存到 `Book.downloadUrls`。

### 媒体播放桥

书源脚本可调用 `java.openAudioPlayer(url, title[, isFloat])` 与 `java.openVideoPlayer(url, title[, isFloat])`。Android 端直接交给宿主播放器；Web 端把请求写入按用户命名空间隔离的进程内有界队列（每用户最多 16 条待播放事件、3 分钟 TTL、重复请求合并、满队列淘汰最旧），再由当前标签页消费：

- `GET /reader3/mediaPlayback/pull?waitMs=15000`：登录/会话鉴权后一次性消费指定命名空间的下一条事件；`data` 为事件对象或 `null`。事件包含 `id/url/title/isAudio/isFloat/sourceKey/sourceName/createdAt/expiresAt`。`waitMs` 支持 0–20 秒长轮询，新事件到达会立即唤醒，客户端断开可取消等待。
- 仅接受 `http://`、`https://`、根相对 `/...` 与 `__API_ROOT__/...` 媒体地址；`javascript:`、`file:`、`data:`、协议相对 `//...` 等不会入队，非法 `userNS` 被拒绝。`secure=true` 时未登录返回 `NEED_LOGIN`，不同用户的队列互不可见。
- 前端 `web/js/media.js` 收到事件后按 `isFloat` 打开弹窗或悬浮播放器：音频使用自定义进度/播放控制与 `<audio>`，视频使用原生 `<video controls>` 并按需加载 HLS.js/DASH.js/flv.js；支持自动播放受限提示、错误重试、关闭与会话切换清理，并在弹窗关闭后归还焦点。

### 音视频书源播放器

`type=1` 音频书与 `type=4` 视频书使用同一套 `Book`/`ReadConfig` 媒体状态。`POST /reader3/book/saveBookConfig` 可稀疏保存 `openCredits/closeCredits`（0–180 秒）、`playMode`（列表停播、单章循环、随机、列表循环）和 `playSpeed`（0.5–3.0×）；`POST /reader3/saveBookProgress` 额外保存 `durChapterPos/durVolumeIndex/chapterInVolumeIndex`。旧客户端和缺字段 JSON 保持兼容。

阅读器提供歌词当前行与前后行、片头片尾、四模式、倍速、音量、视频卷/线路/剧集、清晰度、弹幕显隐、自动下一章/下一集和刷新恢复。书源 `subContent` 的音频结果写入章节歌词元数据、视频结果写入弹幕元数据；`getBookContent` 改变章节标题、图片或副文后会立即回写目录，无需再次刷新书源。DPlayer 所需的 URL、DPlayer JSON 与 MPD 清单会保留并以真实媒体 URL 交付；`/book-assets/*` 对音视频返回嗅探后的 Content-Type 与 `206/416` Range 响应。

## 前端

现役前端为 `web/` 下的无构建 Vue 3 静态 SPA（`web/index.html`、`web/js/`、`web/css/skin-koodo.css`），通过 `node web/build.mjs` 同步至 `src/main/resources/web/` 并注入内容哈希版本号，随后由服务端托管。`web/src/` 与 `webpack.prod.js` 为历史遗留工程，不再影响现役界面。

### 开发

```bash
node web/serve.mjs     # 本地预览，直读 web/ 并代理 /reader3/ 等接口
cd web && node --test test/*.test.mjs   # 前端单元测试（49/49）
```

### 构建

```bash
node web/build.mjs
```

产物写入 `src/main/resources/web/`（已加入 `.gitignore`，由 CI 与 Dockerfile 自动生成），随后 `bootJar` 会把它打进 JAR 的 `BOOT-INF/classes/web/`。

- `web/build.mjs` 会清空并重建 `src/main/resources/web/`，同步 `index.html`、`vendor/`、`js/`、`css/`、`static/`、`bookSourceDebug/` 及 `public/`（排除旧 `public/index.html` 与 `public/bookSourceDebug/`）。
- 自动计算产物内容哈希并注入 `window.__READER_ASSET_VER__`、`?v=` 查询参数及 Service Worker 缓存版本号。
- 详情见 [`web/README.md`](web/README.md)。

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
| `POST /render.html` | 渲染入口，JSON body：`url` `html` `headers` `js_source` `proxy` `http_method` `body` `encode` `tag` `sourceRegex`，以及扩展字段 `cacheFirst` `overrideUrlRegex` `delayTime` `resultMode` `result` `isRule` |
| `GET /health` | `{renderingCount, renderedCount, queuedCount, rejectedCount, maxConcurrent, cacheEntries, cacheHits, cacheMisses}` |

响应体按请求内容三选一：命中 `sourceRegex` 的网络响应、命中 `overrideUrlRegex` 的跳转 URL、`js_source` 的求值结果或整页 HTML。`resultMode=url` 时 `sourceRegex` 返回命中的资源 URL；默认 `body` 保持返回响应体，兼容正文规则。`isRule=true` 时 `js_source` 以浏览器函数体执行，解析后的 `result` 作为同名参数传入；普通书源脚本保持原字符串求值语义。`result/isRule` 会进入渲染缓存键，避免不同中间结果串缓存。
`delayTime` 在页面加载后、执行 `js_source` 前等待指定毫秒；`cacheFirst=true` 在 TTL 内复用完整渲染结果，登录态导入或保存后自动失效。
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
| `DEFAULT_SETTLE_DELAY_MS` | `900` | 无 `delayTime` 且无 JS 时的默认等待，与 Android WebView 对齐 |
| `JS_SETTLE_DELAY_MS` | `100` | 有 JS 但未指定 `delayTime` 时的默认等待 |
| `CACHE_FIRST_TTL_MS` | `300000` | `cacheFirst` 结果缓存 TTL |
| `CACHE_FIRST_MAX_ENTRIES` | `128` | `cacheFirst` 结果缓存条目上限 |
| `CACHE_FIRST_MAX_BYTES` | `1048576` | 单条可缓存的渲染结果大小上限 |

渲染用 WebKit，桌面 Safari 指纹，图片与音视频一律不下载。实时交互代理 `webview/src/live.js` 已加固：`nav` 仅放行 `http:` / `https:` 协议，`eval` 默认关闭（仅隔离测试显式设置 `LIVE_ALLOW_EVAL=1` 时开启）。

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
| `relaunch_app` | — | `Result<(), String>` |
| `server_url` | — | `String` |
| `server_status` | — | `{ ready, url, owned, error }` |

启动日志通过 `server.rs` 中的 `redact_args_for_log` 自动脱敏 `secureKey`/`password`/`secret`/`token`/`apikey`/`cookie` 等敏感参数。详情见 [`desktop/README.md`](desktop/README.md)。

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
docker build -t reader:3.3.0 .

docker run -d --name reader \
  -p 8080:8080 \
  -v /path/to/storage:/storage \
  -e READER_APP_SECURE=true \
  -e READER_APP_SECUREKEY=<管理员密码> \
  -e READER_APP_INVITECODE=<邀请码> \
  -e READER_APP_REMOTEWEBVIEWAPI=http://readerwebview:8050 \
  reader:3.3.0
```

## 资源需求与实测基线（v3.3.0）

> 测量环境：Docker Desktop `29.9.3`（Linux 容器，宿主机分配 `1.91 GiB` RAM / 32 逻辑核心），`JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseG1GC"`。除注明“线上”外，压测均在隔离临时容器中完成。

### 最低与推荐配置（含磁盘）

| 部署形态 | 最低 CPU / 内存 | 推荐 CPU / 内存 | 磁盘参考 | 说明 |
|---|---|---|---|---|
| 仅 `reader` 主服务（轻量 / 单用户） | `0.5 vCPU` / `256 MiB` | `1 vCPU` / `512 MiB` | JAR `84.6 MB`（镜像 `786 MB`）+ 数据卷 | `128 MiB` 启动失败退出；`192 MiB` 可启动但余量极小（85.4%）；`512 MiB` 可覆盖大文件与并发搜索 |
| 仅 `reader` 主服务（多用户 / 大书源 / 大 TXT） | `1 vCPU` / `512 MiB` | `2 vCPU` / `1 GiB` | 镜像 `786 MB` + 数据卷（实测生产库 `3.70 GB`） | `-Xmx384m`（约等于 `512 MiB` 容器限额）已通过 60 MiB TXT 与 120 路并发搜索 |
| `readerwebview` 渲染服务（`MAX_CONCURRENT=1–2`） | `0.5 vCPU` / `512 MiB` | `1–2 vCPU` / `1 GiB` | 镜像 `1.75 GB` | 每个活跃 WebKit 上下文约增 `200–250 MiB` 与 `~100 PIDs` |
| `readerwebview` 渲染服务（默认 `MAX_CONCURRENT=4`） | `1 vCPU` / `1.25 GiB` | `2 vCPU` / `1.5–2 GiB` | 镜像 `1.75 GB` | 轻量内联页峰值 `961.5 MiB`；真实复杂页面建议预留 `1.5–2 GiB` |
| **整套 `docker compose`（`reader` + `readerwebview` 默认 4 并发）** | **`1 vCPU` / `1.5 GiB`** | **`2–4 vCPU` / `2–3 GiB`** | **镜像合计 `~2.54 GB` + 数据卷（建议预留 ≥ `5–10 GB`）** | 若主机只有 `1–2 GiB` 内存，建议把 `WEBVIEW_MAX_CONCURRENT` 降为 `1–2` |

### `reader` 主服务容器分档实测（`ghcr.io/warpdotsys/reader:3.3.0`）

| 限额（RAM / CPU） | 启动耗时（Spring / 端到端） | 20 并发 `/getUserInfo` | 内存占用（空闲 / 并发后） | 峰值 CPU | PIDs（空闲→并发后） | 结果 |
|---|---|---|---|---|---|---|
| `128 MiB` / `0.5C` | — | — | — | — | — | **失败**（`8.4s` 内退出，无法稳定启动） |
| `192 MiB` / `0.5C` | `7.70s` / `10.86s` | `20/20` | `163.9 MiB` / `163.9 MiB`（`85.4%`） | `0.45%` | `28 → 43` | 可启动但几乎无突发余量 |
| `256 MiB` / `0.5C` | `6.31s` / `9.51s` | `20/20` | `165.9 MiB` / `161.7 MiB`（`63.2–64.8%`） | `0.57%` | `28 → 43` | 轻量单用户最低可用 |
| `384 MiB` / `1.0C` | `3.47s` / `5.33s` | `20/20` | `188.4 MiB` / `187.9 MiB`（`48.9–49.1%`） | `0.31%` | `28 → 43` | 稳健起步档 |
| `512 MiB` / `1.0C` | `3.07s` / `4.55s` | `20/20` | `166.6 MiB` / `168.8 MiB`（`32.6–33.0%`） | `0.34%` | `28 → 43` | 推荐单/小团队档 |
| **线上实例（2 用户 / 3,313 书源，空闲）** | **`1.82s` / `2.27s`** | — | **`225.8 MiB`**（`VmRSS 226.3 MB`） | **`0.21%`** | **`56`** | `healthy` |

- **大文件与高并发压力基线（`r124` 验证，`-Xmx384m`）**：上传并解析 `62.9 MB`（60 MiB）TXT 拆分为 **6,189 章**耗时 `3.18s`（首/中/尾章可读）；**120 路**并发搜索 `120/120` 成功、0 串单、耗时 `2.36s`、`serverErrors: 0`。

### `readerwebview` 渲染服务实测（`reader-webview:latest`，内联 HTML/JS 夹具）

| 并发数 | 峰值内存 | 渲染后回落内存 | 峰值 CPU | PIDs（峰值 / 回落） |
|---|---|---|---|---|
| 冷启动空闲 | `56.4–71.2 MiB` | — | `0.00–0.03%` | `7` |
| `1` 路并发 | `221.0 MiB` | `78.0 MiB` | `0.27%` | `118 / 18` |
| `2` 路并发 | `583.7 MiB` | `295.0 MiB` | `0.64%` | `215 / 18` |
| `4` 路并发 | `961.5 MiB` | `300.8 MiB` | `0.91%` | `413 / 18` |

> 上述为轻量内联 HTML/JS 夹具测得；真实外部站点加载复杂 JS/CSS 时内存会更高，建议按 `每路并发 350–400 MiB` 规划容器上限，并保证容器 `pids_limit` ≥ `512`（默认 4 路并发实测峰值 `413 PIDs`）。

### 测试基线（v3.3.0 / r132）

| 层 | 命令 | 结果 |
|---|---|---|
| 后端 Kotlin / Java | `./gradlew test` | 68 suites / 337 tests / 0 fail |
| 前端 SPA | `cd web && node --test test/*.test.mjs` | 49 / 49 |
| 桌面端 Tauri (Rust) | `cargo test --offline`（`desktop/src-tauri`） | 16 / 16 |
| WebView 渲染服务 | `cd webview && npm test` | 6 / 6 |
| 许可证签发端（独立仓） | `node --test`（`reader-license-issuer`） | 9 / 9 |

### 镜像构成

三阶段构建：`node:20-alpine` 执行 `node web/build.mjs` 同步前端静态资源，`eclipse-temurin:21-jdk` 打 bootJar，`eclipse-temurin:21-jre` 运行。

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

- **触发**：push tag `v*`，或手动 `workflow_dispatch`（可选 `push_image=true`）
- **步骤**：`preflight`（禁止目录与凭据扫描）→ `build-jar` + `build-image`（主服务）并行 `build-webview-image`（渲染服务）
- **镜像**：
  - `ghcr.io/<owner>/reader:<tag>`（附带 `legacy` / `latest`）
  - `ghcr.io/<owner>/reader-webview:<tag>`（附带 `legacy` / `latest`）
- **权限**：`packages:write`（内置 `GITHUB_TOKEN`）

发版：

```bash
git tag v3.3.0
git push origin v3.3.0
```

## 许可

GNU General Public License v3.0
