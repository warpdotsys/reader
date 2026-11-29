# Reader

在线阅读服务端 + Web 前端。后端 Kotlin / Java（Spring Boot 2.1.6 + Vert.x 3.8.5），
前端 Vue 2 + Vuex + Vue Router + ElementUI。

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
| `READER_APP_REMOTEWEBVIEWAPI` | webview 服务地址，如 `http://readerwebview:8050` |
| `READER_APP_WORKDIR` | 工作目录 |
| `READER_APP_USERLIMIT` | 用户数上限 |
| `READER_APP_USERBOOKLIMIT` | 每用户书籍上限 |
| `READER_APP_CACHECHAPTERCONTENT` | 是否缓存章节正文 |

## 前端

源码在 `web/`，产物在 `src/main/resources/web/`，构建后由服务端直接托管。

### 开发

```bash
cd web
npm install
npm run serve          # 默认 8081，可用 --port 改
```

`web/vue.config.js` 的 `devServer.proxy` 决定接口转发到哪个后端，默认转发到本机
`127.0.0.1:4396`。改这里即可切到你自己的后端。

### 构建

```bash
cd web
node node_modules/webpack-cli/bin/cli.js --config webpack.prod.js
```

产物直接写入 `src/main/resources/web/`，随后 `bootJar` 会把它打进 jar 的
`BOOT-INF/classes/web/`，由 `YueduApi` 里的 `StaticHandler("web")` 挂在根路径。

构建会做这些事：

- 入口 `src/main.js` → `js/main.[hash].js`
- 依赖拆包 → `js/chunk-vendors.[hash].js`
- 路由懒加载拆包 → `js/{index,reader}.[hash].js`
- 样式抽离 → `css/*.css`
- Service Worker → `service-worker.js` + `workbox-[hash].js`
  （`exclude: index.html`，`importScripts: sw.js`，首页 network-first）
- `CleanWebpackPlugin` 只清本次产物，`bg/ img/ fonts/ simple-web/ bookSourceDebug/`
  等静态资源不动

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
  reader:3.2.14
```

### webview

部分书源需要真实浏览器执行 JavaScript 才能取到正文，由独立服务提供。
本仓库自带实现，源码在 `webview/`。

```bash
# 构建
docker build -t remote-webview:latest webview/

# 运行
docker network create reader-net

docker run -d --name readerwebview --network reader-net \
  --restart always -e TZ=Asia/Shanghai remote-webview:latest
```

服务端通过 `READER_APP_REMOTEWEBVIEWAPI=http://readerwebview:8050` 连它。
未部署时，依赖 webview 的书源不可用，其它书源不受影响。

接口：

| 端点 | 说明 |
|---|---|
| `POST /render.html` | 渲染入口，JSON body：`url` `html` `headers` `js_source` `proxy` `http_method` `body` `encode` `tag` `sourceRegex` |
| `GET /health` | `{renderingCount, renderedCount, queuedCount, rejectedCount, maxConcurrent}` |

可调参数（环境变量）：

| 变量 | 默认 | 说明 |
|---|---|---|
| `PORT` | `8050` | 监听端口 |
| `MAX_CONCURRENT` | `4` | 同时渲染数上限，超出排队 |
| `MAX_QUEUE` | `64` | 排队上限，超出返回 503 |
| `RENDER_TIMEOUT_MS` | `30000` | 单次渲染总超时 |
| `LOAD_TIMEOUT_MS` | `15000` | 页面加载超时 |
| `JS_SOURCE_MAX_TRIES` | `30` | `js_source` 轮询次数 |
| `MAX_BODY_BYTES` | `2097152` | 请求体上限 |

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

## 已知限制

虚拟滚动列表（`web/src/components/`）目前用简化实现，列表项全量渲染。
数据量很大时滚动性能不如虚拟滚动，功能不受影响。

通过 `config.virtualOptimize` 开关控制，默认关闭。

## 许可

GNU General Public License v3.0
