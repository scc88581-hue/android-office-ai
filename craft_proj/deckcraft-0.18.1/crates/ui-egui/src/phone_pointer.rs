//! Pointer distances in screen points, independent of slide zoom.
pub(crate) const HANDLE_HIT: f32 = 28.0;
pub(crate) const PAN_SLOP: f32 = 10.0;

pub(crate) fn touch_frame(input: &egui::InputState) -> bool {
    input.any_touches() || input.events.iter().any(|e| matches!(e, egui::Event::Touch { phase: egui::TouchPhase::Start | egui::TouchPhase::End, .. }))
}

pub(crate) fn handle_draw(phone: bool, radius: f32) -> f32 {
    if phone { radius.max(6.0) } else { radius }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn release_frame_keeps_touch_targets() {
        let mut input = egui::InputState::default();
        assert!(!touch_frame(&input));
        input.events.push(egui::Event::Touch {
            device_id: egui::TouchDeviceId(0), id: egui::TouchId(1),
            phase: egui::TouchPhase::End, pos: egui::Pos2::ZERO, force: None,
        });
        assert!(touch_frame(&input));
        input.events.clear();
        assert!(!touch_frame(&input));
    }

    #[test]
    fn small_handles_grow_only_on_phone() {
        assert_eq!(handle_draw(true, 8.0), 8.0);
        assert_eq!(handle_draw(true, 4.5), 6.0);
        assert_eq!(handle_draw(false, 4.5), 4.5);
    }
}
