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

const MIN_VISIBLE_WIDTH: f64 = 80.0;
const MIN_VISIBLE_HEIGHT: f64 = 40.0;

#[derive(Debug, Clone, Copy)]
struct Rect {
    left: f64,
    top: f64,
    right: f64,
    bottom: f64,
}

impl Rect {
    fn new(x: f64, y: f64, width: f64, height: f64) -> Self {
        Self {
            left: x,
            top: y,
            right: x + width,
            bottom: y + height,
        }
    }

    fn overlap_size(self, other: Self) -> (f64, f64) {
        let width = self.right.min(other.right) - self.left.max(other.left);
        let height = self.bottom.min(other.bottom) - self.top.max(other.top);
        (width.max(0.0), height.max(0.0))
    }
}

fn physical_to_logical_size(width: u32, height: u32, scale: f64) -> (u32, u32) {
    let scale = if scale.is_finite() && scale > 0.0 {
        scale
    } else {
        1.0
    };
    (
        (width as f64 / scale).round().max(0.0) as u32,
        (height as f64 / scale).round().max(0.0) as u32,
    )
}

fn physical_to_logical_position(x: i32, y: i32, scale: f64) -> (i32, i32) {
    let scale = if scale.is_finite() && scale > 0.0 {
        scale
    } else {
        1.0
    };
    (
        (x as f64 / scale).round() as i32,
        (y as f64 / scale).round() as i32,
    )
}

fn is_visible_enough(window: Rect, monitors: &[Rect]) -> bool {
    monitors.iter().any(|monitor| {
        let (width, height) = window.overlap_size(*monitor);
        width >= MIN_VISIBLE_WIDTH && height >= MIN_VISIBLE_HEIGHT
    })
}

fn monitor_rects(window: &WebviewWindow) -> Vec<Rect> {
    window
        .available_monitors()
        .map(|monitors| {
            monitors
                .into_iter()
                .map(|monitor| {
                    Rect::new(
                        monitor.position().x as f64,
                        monitor.position().y as f64,
                        monitor.size().width as f64,
                        monitor.size().height as f64,
                    )
                })
                .collect()
        })
        .unwrap_or_default()
}

/// 关窗前调用：把窗口当前的尺寸/位置写回配置
pub fn remember(window: &WebviewWindow) -> Result<(), String> {
    let cfg = load();

    // 两个都关就没什么可记的，直接返回
    if !cfg.remember_size && !cfg.remember_position {
        return Ok(());
    }

    let mut next = cfg.clone();
    let scale = window.scale_factor().unwrap_or(1.0);

    // 尺寸
    if cfg.remember_size {
        if let Ok(size) = window.inner_size() {
            let PhysicalSize { width, height } = size;
            let (logical_width, logical_height) = physical_to_logical_size(width, height, scale);
            // 太小的值多半是最小化后的，别记；配置与构建器统一使用逻辑像素。
            if logical_width >= 400 && logical_height >= 300 {
                next.width = logical_width;
                next.height = logical_height;
            }
        }
    }

    // 位置
    if cfg.remember_position {
        if let (Ok(pos), Ok(size)) = (window.outer_position(), window.outer_size()) {
            let PhysicalPosition { x, y } = pos;
            let current = Rect::new(x as f64, y as f64, size.width as f64, size.height as f64);
            let monitors = monitor_rects(window);
            // 多显示器允许负坐标（左侧屏幕），但窗口至少露出可辨认的一块才写回。
            if monitors.is_empty() {
                if x >= 0 && y >= 0 {
                    let (lx, ly) = physical_to_logical_position(x, y, scale);
                    next.position_x = lx;
                    next.position_y = ly;
                }
            } else if is_visible_enough(current, &monitors) {
                let (lx, ly) = physical_to_logical_position(x, y, scale);
                next.position_x = lx;
                next.position_y = ly;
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

/// 显示器布局变化后，把完全跑出屏幕的窗口拉回可见区域。
pub fn ensure_on_screen(window: &WebviewWindow) {
    let monitors = monitor_rects(window);
    if monitors.is_empty() {
        return;
    }
    let (Ok(pos), Ok(size)) = (window.outer_position(), window.outer_size()) else {
        return;
    };
    let current = Rect::new(
        pos.x as f64,
        pos.y as f64,
        size.width as f64,
        size.height as f64,
    );
    if !is_visible_enough(current, &monitors) {
        let _ = window.center();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn converts_physical_window_metrics_to_logical_pixels() {
        assert_eq!(physical_to_logical_size(2880, 1620, 1.5), (1920, 1080));
        assert_eq!(physical_to_logical_position(-2880, 150, 1.5), (-1920, 100));
        assert_eq!(physical_to_logical_size(1280, 800, 0.0), (1280, 800));
    }

    #[test]
    fn accepts_negative_coordinates_on_a_left_side_monitor() {
        let primary = Rect::new(0.0, 0.0, 1920.0, 1080.0);
        let left = Rect::new(-1920.0, 0.0, 1920.0, 1080.0);
        let window = Rect::new(-1600.0, 80.0, 1280.0, 800.0);
        assert!(is_visible_enough(window, &[primary, left]));
    }

    #[test]
    fn rejects_almost_fully_offscreen_window() {
        let monitor = Rect::new(0.0, 0.0, 1920.0, 1080.0);
        assert!(is_visible_enough(
            Rect::new(1840.0, 1040.0, 1280.0, 800.0),
            &[monitor]
        ));
        assert!(!is_visible_enough(
            Rect::new(1900.0, 1050.0, 1280.0, 800.0),
            &[monitor]
        ));
        assert!(!is_visible_enough(
            Rect::new(1860.0, 1050.0, 1280.0, 800.0),
            &[monitor]
        ));
        assert!(!is_visible_enough(
            Rect::new(4000.0, 4000.0, 1280.0, 800.0),
            &[monitor]
        ));
    }
}
