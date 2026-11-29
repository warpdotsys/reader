// 配置读写
//
// 存放在系统配置目录下（Windows: %APPDATA%/reader-desktop/config.json），
// 与 jar 的 storage 分开，避免误删数据时把启动参数一起删掉。

use serde::{Deserialize, Serialize};
use std::fs;
use std::path::PathBuf;

/// 启动参数。
///
/// 字段名与前端 Setting.vue 里的表单一一对应，改这里必须同步改前端，
/// 否则 `get_config` 返回的 JSON 反序列化会失败。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct LauncherConfig {
    /// java 可执行文件路径；留空则用 PATH 里的 java
    pub java_path: String,
    /// 服务端口
    pub server_port: u16,
    /// 追加给 Spring Boot 的配置（会 merge 进 application.yml）
    pub server_config: serde_json::Value,
    /// JVM 参数数组，如 ["-Xmx512m"]
    pub jvm_config: serde_json::Value,

    pub set_window_size: bool,
    pub width: u32,
    pub height: u32,
    pub remember_size: bool,

    pub set_window_position: bool,
    pub position_x: i32,
    pub position_y: i32,
    pub remember_position: bool,

    /// 启动后加载的页面；空则用内置的 http://127.0.0.1:{port}
    pub window_url: String,
    /// 是否打开 devtools
    pub debug: bool,
}

impl Default for LauncherConfig {
    fn default() -> Self {
        Self {
            java_path: String::new(),
            server_port: 8080,
            server_config: serde_json::json!({}),
            jvm_config: serde_json::json!([]),
            set_window_size: false,
            width: 1280,
            height: 800,
            remember_size: false,
            set_window_position: false,
            position_x: 0,
            position_y: 0,
            remember_position: false,
            window_url: String::new(),
            debug: false,
        }
    }
}

/// 配置文件位置：{config_dir}/config.json
pub fn config_path() -> PathBuf {
    // tauri 的 path resolver 需要 AppHandle，这里退化为直接拼系统目录，
    // 好处是 get_config 在 app 就绪前也能用
    let base = if cfg!(windows) {
        std::env::var_os("APPDATA")
            .map(PathBuf::from)
            .unwrap_or_else(|| PathBuf::from("."))
    } else if cfg!(target_os = "macos") {
        std::env::var_os("HOME")
            .map(|h| PathBuf::from(h).join("Library").join("Application Support"))
            .unwrap_or_else(|| PathBuf::from("."))
    } else {
        std::env::var_os("XDG_CONFIG_HOME")
            .map(PathBuf::from)
            .or_else(|| std::env::var_os("HOME").map(|h| PathBuf::from(h).join(".config")))
            .unwrap_or_else(|| PathBuf::from("."))
    };
    base.join("reader-desktop").join("config.json")
}

pub fn load() -> LauncherConfig {
    let p = config_path();
    match fs::read_to_string(&p) {
        Ok(text) => serde_json::from_str(&text).unwrap_or_else(|e| {
            eprintln!("[config] 解析失败 {:?}: {e}，使用默认值", p);
            LauncherConfig::default()
        }),
        Err(_) => LauncherConfig::default(),
    }
}

pub fn save(cfg: &LauncherConfig) -> Result<(), String> {
    let p = config_path();
    if let Some(dir) = p.parent() {
        fs::create_dir_all(dir).map_err(|e| format!("创建配置目录失败: {e}"))?;
    }
    let text = serde_json::to_string_pretty(cfg).map_err(|e| format!("序列化失败: {e}"))?;
    // 先写临时文件再 rename，避免写一半断电把配置写坏
    let tmp = p.with_extension("json.tmp");
    fs::write(&tmp, &text).map_err(|e| format!("写临时文件失败: {e}"))?;
    fs::rename(&tmp, &p).map_err(|e| format!("替换配置文件失败: {e}"))?;
    Ok(())
}
