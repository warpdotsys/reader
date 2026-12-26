// reader 服务进程的启停
//
// 桌面端要盯着一个 java 子进程：启动时拉起、退出时收掉、用户改配置后重启。
// 进程句柄放在全局 AppState 里，用 Mutex 保护。

use crate::config::LauncherConfig;
use std::process::{Child, Command, Stdio};
use std::sync::atomic::{AtomicU16, Ordering};
use std::sync::Mutex;
use std::time::{Duration, Instant};

pub struct ServerState {
    child: Mutex<Option<Child>>,
    active_port: AtomicU16,
    last_error: Mutex<Option<String>>,
    target_url: Mutex<Option<String>>,
}

impl Default for ServerState {
    fn default() -> Self {
        Self {
            child: Mutex::new(None),
            active_port: AtomicU16::new(0),
            last_error: Mutex::new(None),
            target_url: Mutex::new(None),
        }
    }
}

/// 拼 java 启动参数
fn build_args(cfg: &LauncherConfig, jar: &str) -> Vec<String> {
    let mut args: Vec<String> = Vec::new();

    // JVM 参数
    if let Some(arr) = cfg.jvm_config.as_array() {
        for v in arr {
            if let Some(s) = v.as_str() {
                if !s.trim().is_empty() {
                    args.push(s.to_string());
                }
            }
        }
    }

    args.push("-jar".into());
    args.push(jar.to_string());

    // Spring Boot 参数：serverConfig 里的键值转成 --key=value
    if let Some(obj) = cfg.server_config.as_object() {
        for (k, v) in obj {
            let key = k.trim().trim_start_matches('-');
            if key.is_empty() || key == "reader.server.port" || key == "server.port" {
                continue;
            }
            // 嵌套对象/数组用 JSON 传，基本类型直接转字符串
            let val = match v {
                serde_json::Value::String(s) => s.clone(),
                serde_json::Value::Null => continue,
                other => other.to_string(),
            };
            args.push(format!("--{key}={val}"));
        }
    }
    // Reader 由 YueduApi.setupPort() 读取 reader.server.port；始终最后写入，
    // 避免 server_config 把健康检查端口改掉。
    args.push(format!("--reader.server.port={}", cfg.server_port));
    args
}

fn redact_args_for_log(args: &[String]) -> Vec<String> {
    args.iter()
        .map(|arg| {
            if let Some((k, _)) = arg.split_once('=') {
                let lower = k.to_ascii_lowercase();
                if lower.contains("securekey")
                    || lower.contains("password")
                    || lower.contains("secret")
                    || lower.contains("token")
                    || lower.contains("apikey")
                    || lower.contains("cookie")
                {
                    return format!("{k}=***");
                }
            }
            arg.clone()
        })
        .collect()
}

impl ServerState {
    /// 启动服务；已在跑则先停掉
    pub fn start(&self, cfg: &LauncherConfig, jar: &str) -> Result<(), String> {
        self.stop();
        self.set_error(None);

        let java = if cfg.java_path.trim().is_empty() {
            "java".to_string()
        } else {
            cfg.java_path.trim().to_string()
        };
        let args = build_args(cfg, jar);

        println!("[server] 启动: {java} {}", redact_args_for_log(&args).join(" "));

        let mut command = Command::new(&java);
        command
            .args(&args)
            .stdout(Stdio::null())
            .stderr(Stdio::null());
        #[cfg(windows)]
        {
            use std::os::windows::process::CommandExt;
            const CREATE_NO_WINDOW: u32 = 0x0800_0000;
            command.creation_flags(CREATE_NO_WINDOW);
        }
        let child = match command.spawn() {
            Ok(child) => child,
            Err(e) => {
                let message = format!("启动 java 失败: {e}");
                self.set_error(Some(message.clone()));
                return Err(message);
            }
        };

        *self.lock_child() = Some(child);
        self.active_port.store(cfg.server_port, Ordering::SeqCst);
        Ok(())
    }

    /// 停止服务：先正常终止，等不到再强杀
    pub fn stop(&self) -> bool {
        let mut guard = self.lock_child();
        self.active_port.store(0, Ordering::SeqCst);
        let Some(mut child) = guard.take() else {
            return true; // 本来就没在跑
        };

        #[cfg(windows)]
        {
            // Windows 上 kill() 等价于 TerminateProcess，没有优雅信号
            let _ = child.kill();
        }
        #[cfg(not(windows))]
        {
            // 类 Unix 上先发 SIGTERM，给 Spring Boot 关闭钩子一点时间
            unsafe {
                libc_kill(child.id() as i32, 15);
            }
            let deadline = Instant::now() + Duration::from_secs(8);
            loop {
                match child.try_wait() {
                    Ok(Some(_)) => return true,
                    Ok(None) if Instant::now() < deadline => {
                        std::thread::sleep(Duration::from_millis(120));
                    }
                    _ => break,
                }
            }
            let _ = child.kill();
        }

        let _ = child.wait();
        true
    }

    /// 服务是否还在跑
    pub fn is_running(&self) -> bool {
        let mut guard = self.lock_child();
        match guard.as_mut() {
            Some(c) => matches!(c.try_wait(), Ok(None)),
            None => false,
        }
    }

    fn lock_child(&self) -> std::sync::MutexGuard<'_, Option<Child>> {
        self.child
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    fn lock_error(&self) -> std::sync::MutexGuard<'_, Option<String>> {
        self.last_error
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    fn lock_target(&self) -> std::sync::MutexGuard<'_, Option<String>> {
        self.target_url
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    pub fn attach_external(&self, port: u16) {
        self.active_port.store(port, Ordering::SeqCst);
    }

    pub fn active_port(&self) -> Option<u16> {
        let port = self.active_port.load(Ordering::SeqCst);
        (port != 0).then_some(port)
    }

    pub fn set_error(&self, message: Option<String>) {
        *self.lock_error() = message;
    }

    pub fn last_error(&self) -> Option<String> {
        self.lock_error().clone()
    }

    pub fn set_target_url(&self, url: Option<String>) {
        *self.lock_target() = url;
    }

    pub fn target_url(&self) -> Option<String> {
        self.lock_target().clone()
    }

    /// 启动后最多等待 timeout；进程提前退出时立即给出可读错误。
    pub fn wait_ready(&self, port: u16, timeout: Duration) -> bool {
        let deadline = Instant::now() + timeout;
        loop {
            if port_alive(port) {
                self.set_error(None);
                return true;
            }
            if self.child.lock().map(|g| g.is_none()).unwrap_or(false) {
                // 没有托管子进程（调用方只做探测）时继续等端口。
            } else if !self.is_running() {
                self.set_error(Some(
                    "Reader 服务进程已提前退出，请检查 Java 路径和启动参数".into(),
                ));
                return false;
            }
            let now = Instant::now();
            if now >= deadline {
                self.set_error(Some(format!(
                    "Reader 服务在 {} 秒内未就绪",
                    timeout.as_secs_f32().ceil()
                )));
                return false;
            }
            std::thread::sleep(Duration::from_millis(80).min(deadline - now));
        }
    }
}

impl Drop for ServerState {
    fn drop(&mut self) {
        self.stop();
    }
}

#[cfg(not(windows))]
fn libc_kill(pid: i32, sig: i32) {
    // 不引入 libc crate，直接用系统调用号在 Linux/macOS 上不一致，
    // 这里退化：用 kill 命令
    let _ = Command::new("kill")
        .arg(format!("-{sig}"))
        .arg(pid.to_string())
        .status();
}

/// 探测某个端口上是否已经有服务在响应
pub fn port_alive(port: u16) -> bool {
    use std::net::{SocketAddr, TcpStream};
    let addr: SocketAddr = ([127, 0, 0, 1], port).into();
    TcpStream::connect_timeout(&addr, Duration::from_millis(300)).is_ok()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::TcpListener;

    #[test]
    fn build_args_keeps_jvm_and_spring_options_and_forces_port_last() {
        let cfg = LauncherConfig {
            server_port: 4396,
            server_config: serde_json::json!({
                "reader.app.workDir": "D:/reader app",
                "--reader.app.secure": "true",
                "server.port": 9999,
                "reader.server.port": 9998,
                "empty": null,
                "readOnly": false
            }),
            jvm_config: serde_json::json!(["-Xms128m", " ", "-Xmx512m", 42]),
            ..LauncherConfig::default()
        };
        let args = build_args(&cfg, r"D:\reader app\reader.jar");
        assert_eq!(
            &args[..4],
            &["-Xms128m", "-Xmx512m", "-jar", r"D:\reader app\reader.jar",]
        );
        assert!(args.contains(&"--reader.app.secure=true".to_string()));
        assert!(args.contains(&"--reader.app.workDir=D:/reader app".to_string()));
        assert!(args.contains(&"--readOnly=false".to_string()));
        assert!(!args
            .iter()
            .any(|arg| arg.contains("9998") || arg.contains("9999")));
        assert_eq!(
            args.last().map(String::as_str),
            Some("--reader.server.port=4396")
        );
    }

    #[test]
    fn port_probe_detects_listener_and_closed_socket() {
        let listener = TcpListener::bind(("127.0.0.1", 0)).unwrap();
        let port = listener.local_addr().unwrap().port();
        assert!(port_alive(port));
        drop(listener);
        let deadline = Instant::now() + Duration::from_secs(2);
        while port_alive(port) && Instant::now() < deadline {
            std::thread::sleep(Duration::from_millis(20));
        }
        assert!(!port_alive(port));
    }

    #[test]
    fn state_tracks_port_target_and_error_without_owned_process() {
        let state = ServerState::default();
        assert_eq!(state.active_port(), None);
        state.attach_external(4396);
        assert_eq!(state.active_port(), Some(4396));
        state.set_target_url(Some("http://127.0.0.1:4396/".into()));
        assert_eq!(
            state.target_url().as_deref(),
            Some("http://127.0.0.1:4396/")
        );
        state.set_error(Some("probe".into()));
        assert_eq!(state.last_error().as_deref(), Some("probe"));
        assert!(state.stop());
        assert_eq!(state.active_port(), None);
    }

    #[test]
    fn redact_args_masks_sensitive_values() {
        let raw = vec![
            "-jar".to_string(),
            "reader.jar".to_string(),
            "--reader.app.secure=true".to_string(),
            "--reader.app.secureKey=super-secret".to_string(),
            "--spring.data.mongodb.password=pw123".to_string(),
            "--reader.app.accessToken=tok".to_string(),
            "--reader.server.port=4396".to_string(),
        ];
        let masked = redact_args_for_log(&raw);
        assert!(masked.contains(&"--reader.app.secure=true".to_string()));
        assert!(masked.contains(&"--reader.app.secureKey=***".to_string()));
        assert!(masked.contains(&"--spring.data.mongodb.password=***".to_string()));
        assert!(masked.contains(&"--reader.app.accessToken=***".to_string()));
        assert!(masked.contains(&"--reader.server.port=4396".to_string()));
        assert!(!masked.iter().any(|s| s.contains("super-secret") || s.contains("pw123")));
    }

    #[test]
    fn wait_ready_returns_false_and_sets_error_on_timeout() {
        let listener = TcpListener::bind(("127.0.0.1", 0)).unwrap();
        let unused_port = listener.local_addr().unwrap().port();
        drop(listener);
        let release_deadline = Instant::now() + Duration::from_secs(2);
        while port_alive(unused_port) && Instant::now() < release_deadline {
            std::thread::sleep(Duration::from_millis(20));
        }
        let state = ServerState::default();
        assert!(!state.wait_ready(unused_port, Duration::from_millis(120)));
        assert!(state.last_error().unwrap().contains("未就绪"));
    }
}
