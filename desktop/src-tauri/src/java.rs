// Java 环境检测
//
// 前端在「保存并重启」前会先调 check_java，返回 false 时弹确认框，
// 提示用户装 Java 8+ 或修正路径。

use std::path::Path;
use std::process::Command;

/// 在 PATH 里找 java
fn java_on_path() -> Option<String> {
    let names = if cfg!(windows) { vec!["java.exe", "java"] } else { vec!["java"] };
    for n in names {
        if let Ok(out) = Command::new(n).arg("-version").output() {
            if out.status.success() || !out.stderr.is_empty() {
                return Some(n.to_string());
            }
        }
    }
    None
}

/// 判断给定路径能否跑 `-version`
fn verify(path: &str) -> bool {
    if path.is_empty() {
        return false;
    }
    let p = Path::new(path);
    if !p.exists() {
        return false;
    }
    match Command::new(path).arg("-version").output() {
        Ok(out) => {
            // java -version 输出到 stderr，成功时 status 为 0
            if out.status.success() {
                return true;
            }
            // 某些精简 JRE 返回非 0 但仍能输出版本信息
            let s = String::from_utf8_lossy(&out.stderr);
            s.contains("version")
        }
        Err(_) => false,
    }
}

/// 前端调用的 check_java
///
/// 传了路径就只认那个路径；没传则回退到 PATH。
pub fn check(java_path: &str) -> bool {
    if !java_path.trim().is_empty() {
        return verify(java_path.trim());
    }
    java_on_path().is_some_and(|n| verify(&n)) || Command::new("java").arg("-version").output().is_ok()
}
