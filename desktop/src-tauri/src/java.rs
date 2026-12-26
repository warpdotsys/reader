// Java 环境检测
//
// 前端在「保存并重启」前会先调 check_java，返回 false 时弹确认框，
// 提示用户装 Java 8+ 或修正路径。

use std::path::{Path, PathBuf};
use std::process::Command;

fn looks_like_java(out: &std::process::Output) -> bool {
    let mut text = String::from_utf8_lossy(&out.stderr).to_ascii_lowercase();
    text.push_str(&String::from_utf8_lossy(&out.stdout).to_ascii_lowercase());
    text.contains("version")
        && (text.contains("java")
            || text.contains("openjdk")
            || text.contains("jdk")
            || text.contains("jre"))
}

fn find_java_in_dir(dir: &Path) -> Option<PathBuf> {
    let names: &[&str] = if cfg!(windows) {
        &["java.exe", "java"]
    } else {
        &["java"]
    };
    for name in names {
        let candidate = dir.join(name);
        if candidate.is_file() {
            return Some(candidate);
        }
    }
    None
}

/// 优先使用 JAVA_HOME，再在 PATH 里找 java。
fn find_java_executable() -> Option<PathBuf> {
    if let Some(java_home) = std::env::var_os("JAVA_HOME") {
        if let Some(path) = find_java_in_dir(&PathBuf::from(java_home).join("bin")) {
            return Some(path);
        }
    }
    let path = std::env::var_os("PATH")?;
    std::env::split_paths(&path).find_map(|dir| find_java_in_dir(&dir))
}

/// 判断给定路径能否跑 `-version`
fn verify(path: &str) -> bool {
    let path = path.trim();
    if path.is_empty() {
        return false;
    }
    let p = Path::new(path);
    if p.exists() && !p.is_file() {
        return false;
    }
    match Command::new(path).arg("-version").output() {
        Ok(out) => looks_like_java(&out),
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
    find_java_executable().is_some_and(|path| verify(&path.to_string_lossy()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::process::{ExitStatus, Output};

    #[cfg(unix)]
    fn exit_status(code: i32) -> ExitStatus {
        use std::os::unix::process::ExitStatusExt;
        ExitStatus::from_raw(code << 8)
    }

    #[cfg(windows)]
    fn exit_status(code: i32) -> ExitStatus {
        use std::os::windows::process::ExitStatusExt;
        ExitStatus::from_raw(code as u32)
    }

    fn output(code: i32, stdout: &[u8], stderr: &[u8]) -> Output {
        Output {
            status: exit_status(code),
            stdout: stdout.to_vec(),
            stderr: stderr.to_vec(),
        }
    }

    #[test]
    fn recognizes_oracle_openjdk_and_graal_version_output() {
        assert!(looks_like_java(&output(
            0,
            b"",
            b"java version \"1.8.0_402\"\nJava(TM) SE Runtime Environment"
        )));
        assert!(looks_like_java(&output(
            0,
            b"",
            b"openjdk version \"21.0.3\" 2024-04-16\nOpenJDK Runtime Environment"
        )));
        assert!(looks_like_java(&output(
            1,
            b"",
            b"graalvm jdk version 21.0.2"
        )));
        assert!(!looks_like_java(&output(0, b"hello version\n", b"")));
        assert!(!looks_like_java(&output(1, b"", b"not a java runtime\n")));
    }

    #[test]
    fn rejects_missing_file_and_directory_paths() {
        let missing = std::env::temp_dir().join("reader-desktop-no-such-java.exe");
        assert!(!check(&missing.to_string_lossy()));
        assert!(!check(&std::env::temp_dir().to_string_lossy()));
    }

    #[test]
    fn detects_real_java_when_available_without_requiring_it_for_unit_tests() {
        if let Some(path) = find_java_executable() {
            assert!(
                check(&path.to_string_lossy()),
                "detected Java failed check: {path:?}"
            );
        }
    }
}
