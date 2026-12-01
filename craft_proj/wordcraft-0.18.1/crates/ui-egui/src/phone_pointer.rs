//! Touch geometry stays in screen points, including the frame on which a tap ends.
pub(crate) const TARGET: f32 = 44.0;
pub(crate) const HANDLE_HIT: f32 = 40.0;
pub(crate) const PAN_SLOP: f32 = 10.0;
pub(crate) const HOLD_SECONDS: f64 = 0.45;
pub(crate) const LIVE_STRIP: f32 = 52.0;

pub(crate) fn touch_frame(input: &egui::InputState) -> bool {
    input.any_touches() || input.events.iter().any(|e| matches!(e, egui::Event::Touch { phase: egui::TouchPhase::Start | egui::TouchPhase::End, .. }))
}
pub(crate) fn handle_hit(touch: bool, desktop: f32) -> f32 {
    if touch { HANDLE_HIT } else { desktop }
}
pub(crate) fn handle_draw(phone: bool, desktop: f32) -> f32 {
    if phone { desktop.max(6.0) } else { desktop }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn touch_geometry_preserves_larger_and_desktop_controls() {
        assert_eq!(handle_draw(true, 8.0), 8.0);
        assert_eq!(handle_draw(true, 4.5), 6.0);
        assert_eq!(handle_hit(false, 7.0), 7.0);
        let mut input = egui::InputState::default();
        assert!(!touch_frame(&input));
        input.events.push(egui::Event::Touch {
            device_id: egui::TouchDeviceId(0), id: egui::TouchId(1),
            phase: egui::TouchPhase::End, pos: egui::Pos2::ZERO, force: None,
        });
        assert_eq!(handle_hit(touch_frame(&input), 7.0), 40.0);
    }
}
