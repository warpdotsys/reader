// Reader 桌面客户端
//
// 职责很窄：拉起 jar、开一个 WebView 指向它、提供 get_config/save_config/
// check_java/stop_server 四个命令给前端设置页用。
//
// 前端来源：jar 自己提供的 http://127.0.0.1:{port}，不走 file://，
// 这样和浏览器访问行为完全一致（路由、静态资源、接口同源）。

mod config;
mod java;
mod server;
mod window;

use config::LauncherConfig;
use server::ServerState;
use std::time::Duration;
use tauri::{Manager, WebviewUrl, WebviewWindowBuilder};

/// jar 的位置：安装目录下的 resources/reader.jar
///
/// 开发时回退到仓库里的 build/libs，方便 cargo tauri dev 直接跑。
fn jar_path(app: &tauri::AppHandle) -> Result<String, String> {
    // 1. 打包后的资源
    if let Ok(dir) = app.path().resource_dir() {
        let p = dir.join("reader.jar");
        if p.exists() {
            return Ok(p.to_string_lossy().to_string());
        }
    }
    // 2. 可执行文件同级
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            let p = dir.join("reader.jar");
            if p.exists() {
                return Ok(p.to_string_lossy().to_string());
            }
        }
    }
    // 3. 开发期：仓库里的构建产物
    let dev = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("..")
        .join("..")
        .join("build")
        .join("libs")
        .join("reader-pro-3.2.14.jar");
    if dev.exists() {
        return Ok(dev.to_string_lossy().to_string());
    }
    Err("找不到 reader.jar，请确认安装完整".into())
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
/// 前端拿到返回值后会调 process.relaunch()，所以这里只要确保进程收干净。
#[tauri::command]
fn stop_server(state: tauri::State<ServerState>) -> bool {
    state.stop()
}

/// 供窗口加载完成后用：当前服务实际监听的地址
#[tauri::command]
fn server_url() -> String {
    let cfg = config::load();
    format!("http://127.0.0.1:{}", cfg.server_port)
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
            server_url
        ])
        .setup(|app| {
            // 记住的尺寸/位置覆盖配置里的固定值
            let cfg = window::apply_remembered(config::load());
            let jar = jar_path(app.handle())?;

            // 端口上已经有服务（比如手动起的容器），就不再重复拉一份
            let already = server::port_alive(cfg.server_port);
            if !already {
                let state = app.state::<ServerState>();
                state.start(&cfg, &jar)?;
                // 给 Spring Boot 一点启动时间；超时也继续，页面会自己重试
                server::wait_ready(cfg.server_port, Duration::from_secs(40));
            } else {
                println!("[server] 端口 {} 已有服务，跳过启动", cfg.server_port);
            }

            // 建窗口
            let url = if cfg.window_url.trim().is_empty() {
                format!("http://127.0.0.1:{}", cfg.server_port)
            } else {
                cfg.window_url.clone()
            };

            let mut builder = WebviewWindowBuilder::new(
                app,
                "main",
                WebviewUrl::External(url.parse().map_err(|e| format!("页面地址无效: {e}"))?),
            )
            .title("阅读")
            .inner_size(cfg.width as f64, cfg.height as f64)
            .min_inner_size(720.0, 480.0)
            .devtools(cfg.debug);

            if cfg.set_window_size {
                builder = builder.inner_size(cfg.width as f64, cfg.height as f64);
            }
            if cfg.set_window_position {
                builder = builder.position(cfg.position_x as f64, cfg.position_y as f64);
            }

            builder.build()?;
            Ok(())
        })
        .on_window_event(|window, event| {
            // 关窗时收掉 java 进程，否则会留下孤儿
            if let tauri::WindowEvent::Destroyed = event {
                // 先把窗口尺寸/位置存下来，再收进程
                if let Some(w) = window.app_handle().get_webview_window("main") {
                    if let Err(e) = window::remember(&w) {
                        eprintln!("[window] 保存窗口状态失败: {e}");
                    }
                }
                if let Some(state) = window.app_handle().try_state::<ServerState>() {
                    state.stop();
                }
            }
        })
        .run(tauri::generate_context!())
        .expect("启动 Tauri 应用失败");
}
