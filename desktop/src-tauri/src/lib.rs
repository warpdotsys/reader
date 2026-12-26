// Reader 桌面客户端
//
// 职责很窄：拉起 jar、开一个 WebView 指向它、提供 get_config/save_config/
// check_java/stop_server/relaunch_app 与 server_url 给前端设置页用。
//
// 前端来源：jar 自己提供的 http://127.0.0.1:{port}，不走 file://，
// 这样和浏览器访问行为完全一致（路由、静态资源、接口同源）。

mod config;
mod java;
mod server;
mod window;

use config::LauncherConfig;
use serde::Serialize;
use server::ServerState;
use std::path::Path;
#[cfg(debug_assertions)]
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;
#[cfg(debug_assertions)]
use std::time::SystemTime;
use tauri::path::BaseDirectory;
use tauri::{Manager, WebviewUrl, WebviewWindowBuilder};

static RELAUNCH_IN_PROGRESS: AtomicBool = AtomicBool::new(false);

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct ServerStatus {
    ready: bool,
    url: String,
    owned: bool,
    error: Option<String>,
}

/// 开发期查找仓库构建产物：
/// 1. Gradle 同步的 `desktop/resources/reader.jar`
/// 2. `build/libs/reader-{当前版本}.jar`
/// 3. `build/libs/reader.jar`
/// 4. `build/libs` 中最近修改的有效 `reader*.jar`（排除 `-plain.jar`）
#[cfg(debug_assertions)]
fn find_dev_jar() -> Option<PathBuf> {
    let manifest_dir = Path::new(env!("CARGO_MANIFEST_DIR"));
    let repo_root = manifest_dir.join("..").join("..");
    let direct_candidates = [
        manifest_dir.join("..").join("resources").join("reader.jar"),
        repo_root
            .join("build")
            .join("libs")
            .join(format!("reader-{}.jar", env!("CARGO_PKG_VERSION"))),
        repo_root.join("build").join("libs").join("reader.jar"),
    ];
    for candidate in direct_candidates {
        if candidate.is_file() {
            return Some(candidate);
        }
    }

    let libs_dir = repo_root.join("build").join("libs");
    let entries = std::fs::read_dir(libs_dir).ok()?;
    let mut jars: Vec<(SystemTime, String, PathBuf)> = Vec::new();
    for entry in entries.flatten() {
        let path = entry.path();
        let Some(name) = path.file_name().and_then(|value| value.to_str()) else {
            continue;
        };
        if !name.starts_with("reader") || !name.ends_with(".jar") || name.ends_with("-plain.jar") {
            continue;
        }
        let Some(meta) = entry.metadata().ok() else {
            continue;
        };
        if !meta.is_file() || meta.len() == 0 {
            continue;
        }
        jars.push((
            meta.modified().unwrap_or(SystemTime::UNIX_EPOCH),
            name.to_string(),
            path,
        ));
    }
    jars.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| b.1.cmp(&a.1)));
    jars.into_iter().next().map(|(_, _, path)| path)
}

fn java_friendly_path(path: &Path) -> String {
    let value = path.to_string_lossy();
    #[cfg(windows)]
    {
        if let Some(rest) = value.strip_prefix(r"\\?\UNC\") {
            return format!(r"\\{rest}");
        }
        if let Some(rest) = value.strip_prefix(r"\\?\") {
            return rest.to_string();
        }
    }
    value.into_owned()
}

/// jar 的位置：安装目录下的 resources/reader.jar
///
/// 开发时回退到仓库里的 build/libs，方便 cargo tauri dev 直接跑。
fn jar_path(app: &tauri::AppHandle) -> Result<String, String> {
    // 1. Tauri 打包资源：../resources/reader.jar 在 Windows 安装后位于
    //    {install}\_up_\resources\reader.jar，必须走 Resource 解析而不是只拼根目录。
    if let Ok(resolved) = app
        .path()
        .resolve("../resources/reader.jar", BaseDirectory::Resource)
    {
        if resolved.is_file() {
            return Ok(java_friendly_path(&resolved));
        }
    }
    if let Ok(dir) = app.path().resource_dir() {
        for p in [
            dir.join("reader.jar"),
            dir.join("resources").join("reader.jar"),
            dir.join("_up_").join("resources").join("reader.jar"),
        ] {
            if p.is_file() {
                return Ok(java_friendly_path(&p));
            }
        }
    }
    // 2. 可执行文件同级
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            let p = dir.join("reader.jar");
            if p.exists() {
                return Ok(java_friendly_path(&p));
            }
        }
    }
    // 3. 仅 debug 开发期回退仓库构建产物；release 安装包不得读取源码目录。
    #[cfg(debug_assertions)]
    if let Some(dev) = find_dev_jar() {
        return Ok(java_friendly_path(&dev));
    }
    Err("找不到 reader.jar，请确认安装完整".into())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn strips_windows_verbatim_prefix_for_java() {
        let value = java_friendly_path(Path::new(r"\\?\C:\Reader App\_up_\resources\reader.jar"));
        assert_eq!(value, r"C:\Reader App\_up_\resources\reader.jar");

        let unc = java_friendly_path(Path::new(r"\\?\UNC\server\share\reader.jar"));
        assert_eq!(unc, r"\\server\share\reader.jar");
    }
}

fn target_url(cfg: &LauncherConfig) -> Result<String, String> {
    if cfg.window_url.trim().is_empty() {
        return Ok(format!("http://127.0.0.1:{}", cfg.server_port));
    }
    let parsed =
        url::Url::parse(cfg.window_url.trim()).map_err(|e| format!("启动页面地址无效: {e}"))?;
    if !matches!(parsed.scheme(), "http" | "https") || parsed.host_str().is_none() {
        return Err("启动页面只支持 http:// 或 https:// 地址".into());
    }
    Ok(cfg.window_url.trim().to_string())
}

/// 前端调用的 get_config
#[tauri::command]
fn get_config() -> LauncherConfig {
    config::load()
}

/// 前端调用的 save_config
#[tauri::command]
fn save_config(config: LauncherConfig) -> bool {
    match config::save(&config) {
        Ok(()) => true,
        Err(e) => {
            eprintln!("[config] 保存失败: {e}");
            false
        }
    }
}

/// 前端调用的 check_java
#[tauri::command]
fn check_java(java_path: String) -> bool {
    java::check(&java_path)
}

/// 前端调用的 stop_server
///
/// 前端拿到返回值后会调用重启接口，所以这里只要确保进程收干净。
#[tauri::command]
fn stop_server(state: tauri::State<ServerState>) -> bool {
    state.stop()
}

/// 前端调用的 relaunch_app
///
/// Tauri v2 默认不包含 v1 的 window.__TAURI__.process.relaunch()，且当前项目没有
/// 注册 process 插件。这里用标准库启动同一个可执行文件的新实例，再退出当前进程；
/// 前端先调用 stop_server，所以新实例可以重新绑定同一端口。原子标记避免双击重复拉起。
#[tauri::command]
fn relaunch_app(app: tauri::AppHandle, state: tauri::State<ServerState>) -> Result<(), String> {
    if RELAUNCH_IN_PROGRESS.swap(true, Ordering::SeqCst) {
        return Ok(());
    }
    // 取消设置或保存后重启都走这里：先收掉本实例拉起的服务，防止旧进程成为孤儿。
    state.stop();
    let exe = match std::env::current_exe() {
        Ok(path) => path,
        Err(e) => {
            RELAUNCH_IN_PROGRESS.store(false, Ordering::SeqCst);
            return Err(format!("找不到当前程序: {e}"));
        }
    };
    let args: Vec<std::ffi::OsString> = std::env::args_os().skip(1).collect();
    let mut command = std::process::Command::new(&exe);
    command.args(&args);
    if let Ok(cwd) = std::env::current_dir() {
        command.current_dir(cwd);
    }
    if let Err(e) = command.spawn() {
        RELAUNCH_IN_PROGRESS.store(false, Ordering::SeqCst);
        return Err(format!("启动新进程失败: {e}"));
    }
    app.exit(0);
    Ok(())
}

/// 供窗口加载完成后用：当前服务实际监听的地址
#[tauri::command]
fn server_url(state: tauri::State<ServerState>) -> String {
    let port = state
        .active_port()
        .unwrap_or_else(|| config::load().server_port);
    format!("http://127.0.0.1:{port}")
}

/// 给内置启动页轮询：服务是否已就绪、最终应跳转的页面和最近错误。
#[tauri::command]
fn server_status(state: tauri::State<ServerState>) -> ServerStatus {
    let port = state
        .active_port()
        .unwrap_or_else(|| config::load().server_port);
    let configured_target = state.target_url();
    let ready = port != 0 && configured_target.is_some() && server::port_alive(port);
    let fallback_url = format!("http://127.0.0.1:{port}");
    let url = configured_target.filter(|_| ready).unwrap_or(fallback_url);
    ServerStatus {
        ready,
        url,
        owned: state.is_running(),
        error: state.last_error(),
    }
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_shell::init())
        .manage(ServerState::default())
        .invoke_handler(tauri::generate_handler![
            get_config,
            save_config,
            check_java,
            stop_server,
            relaunch_app,
            server_url,
            server_status
        ])
        .setup(|app| {
            // 记住的尺寸/位置覆盖配置里的固定值
            let cfg = window::apply_remembered(config::load());
            let target = match target_url(&cfg) {
                Ok(url) => Some(url),
                Err(e) => {
                    let state = app.state::<ServerState>();
                    state.set_error(Some(e));
                    None
                }
            };
            app.state::<ServerState>().set_target_url(target.clone());

            // 端口上已经有服务（比如手动起的容器或上一次托盘进程），就不再重复拉一份，
            // 也不需要依赖安装目录里必须存在 reader.jar。
            if target.is_some() {
                let already = server::port_alive(cfg.server_port);
                if already {
                    app.state::<ServerState>().attach_external(cfg.server_port);
                } else {
                    let state = app.state::<ServerState>();
                    match jar_path(app.handle()) {
                        Ok(jar) => {
                            if let Err(e) = state.start(&cfg, &jar) {
                                eprintln!("[server] {e}");
                            } else {
                                let port = cfg.server_port;
                                let app_handle = app.handle().clone();
                                std::thread::spawn(move || {
                                    let _ = app_handle
                                        .state::<ServerState>()
                                        .wait_ready(port, Duration::from_secs(40));
                                });
                            }
                        }
                        Err(e) => {
                            eprintln!("[server] {e}");
                            state.set_error(Some(e));
                        }
                    }
                }
            }

            // 服务已就绪时直接进主界面；正在启动或启动失败时先显示本地启动页，
            // 它会在端口就绪后自行跳转，也允许用户修正 Java 路径后重试。
            let initial_url = if server::port_alive(cfg.server_port) {
                target
                    .as_deref()
                    .and_then(|value| value.parse().ok())
                    .map(WebviewUrl::External)
                    .unwrap_or_else(|| WebviewUrl::App("index.html".into()))
            } else {
                WebviewUrl::App("index.html".into())
            };

            let mut builder = WebviewWindowBuilder::new(app, "main", initial_url)
                .title("阅读")
                .inner_size(cfg.width as f64, cfg.height as f64)
                .min_inner_size(400.0, 300.0)
                .devtools(cfg.debug);

            // WebView2 159+ / wry 0.58 会用默认参数覆盖 env，仅在显式开启 debug 时透传外部调试参数
            #[cfg(windows)]
            if cfg.debug {
                if let Ok(extra) = std::env::var("WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS") {
                    let extra = extra.trim();
                    if !extra.is_empty() {
                        let merged = format!(
                            "--disable-features=msWebOOUI,msPdfOOUI,msSmartScreenProtection {extra}"
                        );
                        builder = builder.additional_browser_args(&merged);
                    }
                }
            }

            if cfg.set_window_size {
                builder = builder.inner_size(cfg.width as f64, cfg.height as f64);
            }
            if cfg.set_window_position {
                builder = builder.position(cfg.position_x as f64, cfg.position_y as f64);
            }

            let window = builder.build()?;
            if cfg.set_window_position {
                window::ensure_on_screen(&window);
            }
            Ok(())
        })
        .on_window_event(|window, event| {
            match event {
                // CloseRequested 时窗口仍然存活，才能读取真实尺寸和位置。
                tauri::WindowEvent::CloseRequested { .. } => {
                    if let Some(w) = window.app_handle().get_webview_window("main") {
                        if let Err(e) = window::remember(&w) {
                            eprintln!("[window] 保存窗口状态失败: {e}");
                        }
                    }
                }
                // 关窗时收掉 java 进程，否则会留下孤儿。
                tauri::WindowEvent::Destroyed => {
                    if let Some(state) = window.app_handle().try_state::<ServerState>() {
                        state.stop();
                    }
                }
                _ => {}
            }
        })
        .run(tauri::generate_context!())
        .expect("启动 Tauri 应用失败");
}
