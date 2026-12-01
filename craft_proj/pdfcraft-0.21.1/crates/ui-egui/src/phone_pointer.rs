//! Pointer distances are in logical screen points, independent of document zoom.
pub(crate) const TARGET: f32 = 44.0;
pub(crate) const HANDLE_HIT: f32 = 28.0;
pub(crate) const HANDLE_DRAW: f32 = 6.0;
pub(crate) const PAN_SLOP: f32 = 10.0;

pub(crate) fn touch_frame(input: &egui::InputState) -> bool {
    input.any_touches() || input.events.iter().any(|event| matches!(event,
        egui::Event::Touch { phase: egui::TouchPhase::Start | egui::TouchPhase::End, .. }))
}

pub(crate) fn hit_radius(touch: bool, mouse: f32) -> f32 {
    if touch { HANDLE_HIT } else { mouse }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn release_keeps_touch_targets_for_one_frame() {
        let mut input = egui::InputState::default();
        assert_eq!(hit_radius(touch_frame(&input), 8.0), 8.0);
        input.events.push(egui::Event::Touch { device_id: egui::TouchDeviceId(1),
            id: egui::TouchId(1), phase: egui::TouchPhase::End, pos: egui::Pos2::ZERO, force: None });
        assert_eq!(hit_radius(touch_frame(&input), 8.0), 28.0);
    }
}
