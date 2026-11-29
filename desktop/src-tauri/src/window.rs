// 窗口尺寸与位置的记忆
//
// 需求：
//   1. 配置里开了 remember_size，关窗时把当前尺寸写回配置
//   2. 配置里开了 remember_position，关窗时把当前位置写回配置
//   3. 下次启动时，如果 setWindowSize / setWindowPosition 为 true，
//      用记住的值建窗口
//
// 放在单独模块，避免和 config.rs 的读写耦合。

use crate::config::{load, save, LauncherConfig};
use tauri::{PhysicalPosition, PhysicalSize, WebviewWindow};

/// 关窗前调用：把窗口当前的尺寸/位置写回配置
pub fn remember(window: &WebviewWindow) -> Result<(), String> {
    let cfg = load();

    // 两个都关就没什么可记的，直接返回
    if !cfg.remember_size && !cfg.remember_position {
        return Ok(());
    }

    let mut next = cfg.clone();

    // 尺寸
    if cfg.remember_size {
        if let Ok(size) = window.inner_size() {
            let PhysicalSize { width, height } = size;
            // 太小的值多半是最小化后的，别记
            if width >= 400 && height >= 300 {
                next.width = width;
                next.height = height;
            }
        }
    }

    // 位置
    if cfg.remember_position {
        if let Ok(pos) = window.outer_position() {
            let PhysicalPosition { x, y } = pos;
            // 负坐标在 Windows 上是「窗口大部分在屏幕外」，通常是拖到边缘了，
            // 记下来下次启动会看不见，所以只在非负时写回
            if x >= 0 && y >= 0 {
                next.position_x = x;
                next.position_y = y;
            }
        }
    }

    save(&next)
}

/// 建窗口前调用：把记住的值铺到「这次启动要用的」配置上
///
/// 返回的配置与传入的区别：
///   remember_size 为 true 时，width/height 用记住的值，
///   并且 set_window_size 也置 true（否则记了也用不上）
pub fn apply_remembered(mut cfg: LauncherConfig) -> LauncherConfig {
    if cfg.remember_size {
        cfg.set_window_size = true;
    }
    if cfg.remember_position {
        cfg.set_window_position = true;
    }
    cfg
}
