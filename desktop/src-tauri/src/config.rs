// 配置读写
//
// 存放在系统配置目录下（Windows: %APPDATA%/reader-desktop/config.json），
// 与 jar 的 storage 分开，避免误删数据时把启动参数一起删掉。

use serde::{Deserialize, Serialize};
use std::fs::{self, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use url::Url;

static TEMP_SEQUENCE: AtomicU64 = AtomicU64::new(0);

/// 启动参数。
///
/// 字段名与前端 Setting.vue 里的表单一一对应，改这里必须同步改前端，
/// 否则 `get_config` 返回的 JSON 反序列化会失败。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(default)]
pub struct LauncherConfig {
    /// java 可执行文件路径；留空则用 PATH/JAVA_HOME 里的 java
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

impl LauncherConfig {
    pub fn validate(&self) -> Result<(), String> {
        if self.server_port == 0 {
            return Err("服务端口必须在 1–65535 之间".into());
        }
        if !self.server_config.is_object() {
            return Err("服务配置必须是 JSON 对象".into());
        }
        if !self.jvm_config.is_array() {
            return Err("JVM 配置必须是 JSON 数组".into());
        }
        if self.width < 400 || self.height < 300 {
            return Err("窗口尺寸不能小于 400×300".into());
        }
        if !self.window_url.trim().is_empty() {
            let parsed =
                Url::parse(self.window_url.trim()).map_err(|e| format!("启动页面地址无效: {e}"))?;
            if !matches!(parsed.scheme(), "http" | "https") || parsed.host_str().is_none() {
                return Err("启动页面只支持 http:// 或 https:// 地址".into());
            }
        }
        Ok(())
    }
}

fn config_base_dir() -> PathBuf {
    if cfg!(windows) {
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
    }
}

fn config_path_in(base: &Path) -> PathBuf {
    base.join("reader-desktop").join("config.json")
}

/// 配置文件位置：{config_dir}/reader-desktop/config.json
pub fn config_path() -> PathBuf {
    config_path_in(&config_base_dir())
}

fn load_from_path(path: &Path) -> LauncherConfig {
    match fs::read_to_string(path) {
        Ok(text) => match serde_json::from_str::<LauncherConfig>(&text) {
            Ok(cfg) => match cfg.validate() {
                Ok(()) => cfg,
                Err(e) => {
                    eprintln!("[config] 内容无效 {:?}: {e}，使用默认值", path);
                    LauncherConfig::default()
                }
            },
            Err(e) => {
                eprintln!("[config] 解析失败 {:?}: {e}，使用默认值", path);
                LauncherConfig::default()
            }
        },
        Err(_) => LauncherConfig::default(),
    }
}

pub fn load() -> LauncherConfig {
    load_from_path(&config_path())
}

fn save_to_path(cfg: &LauncherConfig, path: &Path) -> Result<(), String> {
    cfg.validate()?;
    if let Some(dir) = path.parent() {
        fs::create_dir_all(dir).map_err(|e| format!("创建配置目录失败: {e}"))?;
    }
    let text = serde_json::to_string_pretty(cfg).map_err(|e| format!("序列化失败: {e}"))?;
    let sequence = TEMP_SEQUENCE.fetch_add(1, Ordering::Relaxed);
    let tmp = path.with_file_name(format!(
        ".{}.tmp-{}-{sequence}",
        path.file_name()
            .and_then(|name| name.to_str())
            .unwrap_or("config.json"),
        std::process::id()
    ));

    let write_result = (|| -> Result<(), String> {
        let mut file = OpenOptions::new()
            .create_new(true)
            .write(true)
            .open(&tmp)
            .map_err(|e| format!("创建临时配置文件失败: {e}"))?;
        file.write_all(text.as_bytes())
            .map_err(|e| format!("写入临时配置文件失败: {e}"))?;
        file.sync_all()
            .map_err(|e| format!("同步临时配置文件失败: {e}"))?;
        drop(file);
        fs::rename(&tmp, path).map_err(|e| format!("替换配置文件失败: {e}"))?;
        Ok(())
    })();

    if write_result.is_err() {
        let _ = fs::remove_file(&tmp);
    }
    write_result
}

pub fn save(cfg: &LauncherConfig) -> Result<(), String> {
    save_to_path(cfg, &config_path())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn temp_dir(label: &str) -> PathBuf {
        let id = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!(
            "reader-desktop-config-{label}-{}-{id}",
            std::process::id()
        ));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn path_is_namespaced_under_reader_desktop() {
        let base = Path::new("C:/example-appdata");
        assert_eq!(
            config_path_in(base),
            base.join("reader-desktop").join("config.json")
        );
    }

    #[test]
    fn save_roundtrips_and_replaces_existing_file() {
        let dir = temp_dir("roundtrip");
        let path = config_path_in(&dir);
        let mut cfg = LauncherConfig {
            java_path: r"C:\Java\bin\java.exe".into(),
            server_port: 4396,
            server_config: serde_json::json!({"reader.app.workDir": "D:/a b/c"}),
            jvm_config: serde_json::json!(["-Xmx512m"]),
            width: 1024,
            height: 720,
            window_url: "http://127.0.0.1:4396".into(),
            ..LauncherConfig::default()
        };

        save_to_path(&cfg, &path).unwrap();
        assert_eq!(load_from_path(&path), cfg);

        cfg.server_port = 4400;
        save_to_path(&cfg, &path).unwrap();
        assert_eq!(load_from_path(&path), cfg);
        let leftovers = fs::read_dir(dir.join("reader-desktop"))
            .unwrap()
            .flatten()
            .filter(|entry| entry.file_name().to_string_lossy().contains(".tmp-"))
            .count();
        assert_eq!(leftovers, 0);
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn malformed_or_invalid_file_falls_back_to_defaults() {
        let dir = temp_dir("invalid");
        let path = config_path_in(&dir);
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(&path, "{broken").unwrap();
        assert_eq!(load_from_path(&path), LauncherConfig::default());

        fs::write(&path, r#"{"server_port":0}"#).unwrap();
        assert_eq!(load_from_path(&path), LauncherConfig::default());
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn validation_rejects_bad_values_but_accepts_empty_or_http_url() {
        let mut cfg = LauncherConfig::default();
        assert!(cfg.validate().is_ok());
        cfg.window_url = "http://localhost:4396/#/".into();
        assert!(cfg.validate().is_ok());
        cfg.window_url = "file:///C:/secret.txt".into();
        assert!(cfg.validate().is_err());
        cfg.window_url.clear();
        cfg.width = 399;
        assert!(cfg.validate().is_err());
        cfg.width = 400;
        cfg.jvm_config = serde_json::json!({});
        assert!(cfg.validate().is_err());
    }
}
