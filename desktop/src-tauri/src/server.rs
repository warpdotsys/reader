// reader 服务进程的启停
//
// 桌面端要盯着一个 java 子进程：启动时拉起、退出时收掉、用户改配置后重启。
// 进程句柄放在全局 AppState 里，用 Mutex 保护。

use crate::config::LauncherConfig;
use std::process::{Child, Command, Stdio};
use std::sync::Mutex;
use std::time::{Duration, Instant};

pub struct ServerState {
    child: Mutex<Option<Child>>,
}

impl Default for ServerState {
    fn default() -> Self {
        Self {
            child: Mutex::new(None),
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
    args.push(format!("--server.port={}", cfg.server_port));
    if let Some(obj) = cfg.server_config.as_object() {
        for (k, v) in obj {
            // 嵌套对象/数组用 JSON 传，基本类型直接转字符串
            let val = match v {
                serde_json::Value::String(s) => s.clone(),
                serde_json::Value::Null => continue,
                other => other.to_string(),
            };
            args.push(format!("--{k}={val}"));
        }
    }
    args
}

impl ServerState {
    /// 启动服务；已在跑则先停掉
    pub fn start(&self, cfg: &LauncherConfig, jar: &str) -> Result<(), String> {
        self.stop();

        let java = if cfg.java_path.trim().is_empty() {
            "java".to_string()
        } else {
            cfg.java_path.trim().to_string()
        };
        let args = build_args(cfg, jar);

        println!("[server] 启动: {java} {}", args.join(" "));

        let child = Command::new(&java)
            .args(&args)
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .map_err(|e| format!("启动 java 失败: {e}"))?;

        *self.child.lock().unwrap() = Some(child);
        Ok(())
    }

    /// 停止服务：先正常终止，等不到再强杀
    pub fn stop(&self) -> bool {
        let mut guard = match self.child.lock() {
            Ok(g) => g,
            Err(_) => return false,
        };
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
        let mut guard = match self.child.lock() {
            Ok(g) => g,
            Err(_) => return false,
        };
        match guard.as_mut() {
            Some(c) => matches!(c.try_wait(), Ok(None)),
            None => false,
        }
    }
}

#[cfg(not(windows))]
fn libc_kill(pid: i32, sig: i32) {
    // 不引入 libc crate，直接用系统调用号在 Linux/macOS 上不一致，
    // 这里退化：用 kill 命令
    let _ = Command::new("kill").arg(format!("-{sig}")).arg(pid.to_string()).status();
}

/// 探测某个端口上是否已经有服务在响应
pub fn port_alive(port: u16) -> bool {
    use std::net::{SocketAddr, TcpStream};
    let addr: SocketAddr = ([127, 0, 0, 1], port).into();
    TcpStream::connect_timeout(&addr, Duration::from_millis(300)).is_ok()
}

/// 等端口就绪，最多等 timeout
pub fn wait_ready(port: u16, timeout: Duration) -> bool {
    let start = Instant::now();
    while start.elapsed() < timeout {
        if port_alive(port) {
            return true;
        }
        std::thread::sleep(Duration::from_millis(200));
    }
    false
}
