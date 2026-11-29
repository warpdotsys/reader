# Reader 桌面客户端

Tauri 2 外壳，负责在本机拉起 reader 服务、开一个窗口指向它，并给前端设置页提供
启动参数的读写接口。

## 结构

```
desktop/
├── package.json               Tauri CLI
├── web-dist/index.html        占位（窗口实际加载 http://127.0.0.1:<port>）
├── resources/reader.jar       打包进安装包的服务端（不入库）
└── src-tauri/
    ├── Cargo.toml
    ├── tauri.conf.json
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
定位 jar（资源目录 → 可执行文件同级 → 开发期 build/libs）
  ↓
端口已有服务？ ── 是 ──→ 跳过启动
  │ 否
  ↓
spawn java -jar reader.jar --server.port=N [--key=value ...] [jvm 参数]
  ↓
等端口就绪（最多 40s，超时也继续，页面会重试）
  ↓
建窗口，加载 http://127.0.0.1:N（或配置里的 windowUrl）
```

关窗时收掉 java 进程，避免留下孤儿。

## 给前端的命令

| 命令 | 参数 | 返回 | 用途 |
|---|---|---|---|
| `get_config` | — | `LauncherConfig` | 读启动参数 |
| `save_config` | `{ config }` | `bool` | 写启动参数（临时文件 + rename，防写坏）|
| `check_java` | `{ javaPath }` | `bool` | 跑一次 `java -version` 验证 |
| `stop_server` | — | `bool` | 停 java 进程 |
| `server_url` | — | `String` | 当前监听地址 |

`LauncherConfig` 的字段与 `web/src/views/Setting.vue` 的表单一一对应：

```
java_path        server_port      server_config   jvm_config
set_window_size  width            height          remember_size
set_window_position  position_x   position_y      remember_position
window_url       debug
```

**改一处必须同步另一处**，否则 `get_config` 返回的 JSON 反序列化会失败。

## 构建

```bash
# 服务端 jar 放到 desktop/resources/
cp build/libs/reader-pro-3.2.14.jar desktop/resources/reader.jar

cd desktop
npm install
npm run build          # 产出 NSIS 安装包
```

Windows 需要 WebView2 运行时（Win10 1803+ 自带，本机已确认 158.0.4370.45）。

### 图标

`icons/icon.png`（512×512）与 `icons/icon.ico`（16/32/48/64/128/256 六尺寸）目前是
纯色占位图，正式发版前换成实际图标。

## 已知限制

- 窗口只加载远程 `http://127.0.0.1:<port>`，不走 `file://`。这样路由、静态资源、
  接口都与浏览器访问完全同源，代价是必须等 jar 起来才能显示界面。
- `stop_server` 在 Windows 上是 `TerminateProcess`，没有优雅关闭；类 Unix 上先发
  SIGTERM 等 8 秒再强杀。
- 窗口大小/位置的「自动记住」还没接：`remember_size` / `remember_position` 两个
  字段已经能存能读，但还没在关窗时回写实际尺寸。
