const APP_COMMANDS: &[&str] = &[
    "get_config",
    "save_config",
    "check_java",
    "stop_server",
    "relaunch_app",
    "server_url",
    "server_status",
];

fn main() {
    let attributes = tauri_build::Attributes::new()
        .app_manifest(tauri_build::AppManifest::new().commands(APP_COMMANDS));
    tauri_build::try_build(attributes).expect("failed to run tauri-build");
}
