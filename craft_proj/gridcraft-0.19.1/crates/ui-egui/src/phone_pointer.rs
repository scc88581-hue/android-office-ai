//! Touch metrics shared by the grid's pointer handling, its selection handles and its menus.

/// A finger that stays this long and within [`PAN_SLOP`] pressed what is under it, it did not pan.
pub(crate) const HOLD_SECONDS: f64 = 0.45;
/// How far a finger may wander before the press counts as a pan instead.
pub(crate) const PAN_SLOP: f32 = 10.0;
/// The radius a selection handle is drawn with for a mouse.
pub(crate) const HANDLE_DRAW: f32 = 6.0;
/// The radius it is drawn with for a finger: the same dot, big enough to see under a thumb.
pub(crate) const HANDLE_DRAW_TOUCH: f32 = 9.0;
/// How near a mouse must land to grab a handle.
pub(crate) const HANDLE_HIT: f32 = 17.0;
/// How near a finger must land: a fingertip covers about this radius, and the dot alone is too small.
pub(crate) const HANDLE_HIT_TOUCH: f32 = 28.0;

/// The radius to draw a handle with, and the radius a press must land within to grab it.
pub(crate) fn handle_metrics(touch: bool) -> (f32, f32) {
    if touch { (HANDLE_DRAW_TOUCH, HANDLE_HIT_TOUCH) } else { (HANDLE_DRAW, HANDLE_HIT) }
}

pub(crate) fn touch_frame(i: &egui::InputState) -> bool {
    i.any_touches() || i.events.iter().any(|e| matches!(e, egui::Event::Touch { phase: egui::TouchPhase::Start | egui::TouchPhase::End, .. }))
}

pub(crate) fn can_repeat_tap(touch: bool, elapsed_ms: f64) -> bool {
    touch || elapsed_ms < 600.0
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn finger_can_reopen_a_selected_cell_after_a_pause() {
        assert!(can_repeat_tap(true, 3000.0));
        assert!(!can_repeat_tap(false, 3000.0));
        assert!(can_repeat_tap(false, 250.0));
    }

    #[test]
    fn a_finger_gets_a_bigger_handle_than_a_mouse() {
        let (draw, hit) = handle_metrics(true);
        assert!(draw > HANDLE_DRAW && hit > HANDLE_HIT);
        assert_eq!(handle_metrics(false), (HANDLE_DRAW, HANDLE_HIT));
    }
}
