# Reader 桌面客户端

Tauri 2 外壳，负责在本机拉起 reader 服务、开一个窗口指向它，并给前端设置页提供
启动参数的读写接口。

## 结构

```
desktop/
├── package.json               Tauri CLI
├── web-dist/index.html        启动等待页与 Java/端口错误恢复页
├── resources/reader.jar       打包进安装包的服务端（不入库）
└── src-tauri/
    ├── Cargo.toml
    ├── tauri.conf.json
    ├── capabilities/default.json  仅允许主窗口与本机回环页调用启动命令
    ├── icons/                 icon.png + icon.ico
    └── src/
        ├── main.rs            入口
        ├── lib.rs             命令注册、窗口创建、jar 定位
        ├── config.rs          启动参数读写
        ├── java.rs            Java 环境检测
        └── server.rs          java 进程启停、端口探测
```

## 启动流程

```
读配置（%APPDATA%/reader-desktop/config.json）
  ↓
端口已有 Reader 服务？ ── 是 ──→ 复用并跳过 jar 启动
  │ 否
  ↓
定位 jar（Tauri Resource → 可执行文件同级 → debug 构建 build/libs）
  ↓
spawn java -jar reader.jar --reader.server.port=N [--key=value ...] [jvm 参数]
  ↓
先显示本地启动页，后台等待端口就绪（最多 40s）
  ↓
就绪后跳转 http://127.0.0.1:N（或配置里的 windowUrl）
```

Java 缺失、JAR 缺失或参数错误时，本地启动页提供 Java 路径/端口修复表单，
保存后会重启客户端重试。关窗时收掉本实例拉起的 java 进程；已在运行的外部服务
不会被误杀。

## 给前端的命令

| 命令 | 参数 | 返回 | 用途 |
|---|---|---|---|
| `get_config` | — | `LauncherConfig` | 读启动参数 |
| `save_config` | `{ config }` | `bool` | 写启动参数（临时文件 + rename，防写坏）|
| `check_java` | `{ javaPath }` | `bool` | 跑一次 `java -version` 验证 |
| `stop_server` | — | `bool` | 停 java 进程 |
| `relaunch_app` | — | `Result<(), String>` | 启动当前程序的新实例并退出旧进程（Tauri v2 重启 fallback） |
| `server_url` | — | `String` | 当前监听地址 |
| `server_status` | — | `{ ready, url, owned, error }` | 启动页轮询就绪状态、错误与最终跳转地址 |

`LauncherConfig` 的字段与 `web/src/views/Setting.vue` 的表单一一对应：

```
java_path        server_port      server_config   jvm_config
set_window_size  width            height          remember_size
set_window_position  position_x   position_y      remember_position
window_url       debug
```

**改一处必须同步另一处**，否则 `get_config` 返回的 JSON 反序列化会失败。

## 构建与验证

```bash
# 先同步前端静态资源并构建 JAR（Gradle 会通过 syncDesktopJar 自动同步 desktop/resources/reader.jar）
node web/build.mjs
./gradlew bootJar

cd desktop
npm install
npm run build          # 产出 NSIS 安装包
```

Windows 需要 WebView2 运行时（Win10 1803+ 自带，本机已确认 `159.0.4402.78`）。
Windows GNU 目标需要 Rust/LLD 与 MinGW；已构建 **v3.3.0 (r132 基线)** `Reader_3.3.0_x64-setup.exe`（`83,854,926 B`，SHA-256 `D563345E1D136A88D9B511238DD668EE7489E0DA099F1661F2D6528AB78D0FB6`），内嵌 `_up_/resources/reader.jar` 与发布 JAR 同哈希（`23A2EE995EA8E2B4FEE62447B06EC5FE81A0EE1D5A6C4E4623C5D6E64A6A3DE0`）；r132 隔离安装与卸载全流程验收已通过，release 构建不会读取仓库里的开发 JAR。

- `cargo test --offline`（`desktop/src-tauri`）：**16/16** 通过。
- `lib.rs` 仅在 `cfg.debug == true` 时合并透传 `WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS` 调试参数，避免 release 被外部覆盖。
- `server.rs` 内置 `redact_args_for_log`，日志记录前自动脱敏 `secureKey`、`password`、`secret`、`token`、`apikey`、`cookie` 等参数。

### 图标

`icons/icon.png`（512×512）与 `icons/icon.ico`（16/32/48/64/128/256 六尺寸）目前是
纯色占位图，正式发版前换成实际图标。

## 已知限制

- 主界面加载 `http://127.0.0.1:<port>`，与浏览器访问同源；服务未就绪时先显示
  内嵌启动/恢复页，因此不会在 jar 缺失或 Java 不可用时直接退出。
- `stop_server` 在 Windows 上是 `TerminateProcess`，没有优雅关闭；类 Unix 上先发
  SIGTERM 等 8 秒再强杀。
- 设置页“保存并重启”优先调用旧 Tauri 的 `process.relaunch` / 插件进程 API；
  当前 Tauri v2 壳没有注册 process 插件，会回退到应用自定义的 `relaunch_app`。
- 仅 debug 开发期找不到打包 JAR 时，会依次检查 `desktop/resources/reader.jar`、
  当前版本 `build/libs/reader-<version>.jar`，最后选择 `build/libs` 中最近修改的
  有效 `reader*.jar`（排除 `-plain.jar`）。
