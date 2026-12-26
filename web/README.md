# web/ —— 前端源码与构建说明

现役前端为**无构建 Vue 3 静态 SPA**，无需 `npm ci` 或 webpack 编译。

## 现役目录结构

- `index.html`：应用入口
- `js/`：模块化 SPA 脚本（`window.R`、`C[...]` 模板、`reader.js`、`search.js`、`sources.js`、`ui.js`、`media.js` 等）
- `css/skin-koodo.css`：Koodo 暖纸皮肤与响应式样式（含夜间模式与 `panel-class` 弹窗作用域规则）
- `vendor/`、`static/`、`public/`：静态资源与第三方运行时（`public/index.html` 与 `public/bookSourceDebug/` 为跳过项）
- `bookSourceDebug/`：独立书源调试页规范源
- `build.mjs`：静态资源同步与哈希版本注入脚本
- `serve.mjs`：本地开发服务器（直读 `web/` 并反代后端 API）
- `test/*.test.mjs`：前端单元测试（基线 **49/49**）

> `src/`、`webpack.prod.js`、`vue.config.js` 为历史 Vue CLI 遗留代码，**不会**影响现役前端界面。

## 本地开发与测试

```bash
# 本地预览（直读 web/，硬刷新即可生效）
node web/serve.mjs

# 单元测试（49/49）
cd web && node --test test/*.test.mjs

# 语法检查（示例）
node --check web/js/reader.js
```

## 构建命令（打包 / CI / Docker）

```bash
node web/build.mjs
```

`web/build.mjs` 会清空并重建 `../src/main/resources/web/`，同时：

1. 复制 `index.html`、`vendor/`、`js/`、`css/`、`static/`、`bookSourceDebug/` 与 `public/` 资源；
2. 跳过旧版 `public/index.html` 与旧版 `public/bookSourceDebug/`；
3. 计算内容哈希并注入 `window.__READER_ASSET_VER__`、入口 `?v=` 查询版本号与 `sw.js` 缓存版本号；
4. 校验 `index.html` 与 `js/app.js` 产物存在。

随后执行 `./gradlew bootJar` 即可将前端打入 `BOOT-INF/classes/web/`。

## 产物不入库

`src/main/resources/web/` 全部由 `node web/build.mjs` 从 `web/` 生成，已在仓库根 `.gitignore` 忽略，由 GitHub Actions（`.github/workflows/build.yml`）与 `Dockerfile` 的 Node 20 阶段自动生成。

本地截图目录 `web/preview/` 与探测输出 `web/shot_*.json` 也已忽略，不会进入 git。

## 安全约定

- 正文与 RSS HTML 渲染使用惰性 `DOMParser` 与严格净化（拦截 `base`、`foreignobject`、`srcdoc`、`formaction`、`xlink:href` 以及混淆的 `javascript:` / `vbscript:` / `data:text/html` / `data:application/xhtml+xml`）。
- 相关回归用例位于 `test/reader-content.test.mjs`。

## 排障

**改了 `web/` 样式或脚本但 JAR 里没生效**
先执行 `node web/build.mjs` 再重新执行 `./gradlew bootJar`。

**本地 `serve.mjs` 预览看不到最新改动**
使用浏览器强制刷新（忽略缓存），并确认当前预览服务指向本仓库 `web/` 目录。
