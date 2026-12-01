//! Keep the last sharp raster scale during a touch pinch. Geometry/hit testing still
//! follow the fingers; only expensive page rasterization waits until they lift.
#[derive(Default)]
pub(super) struct PinchRaster {
    scale: Option<f32>,
}

impl PinchRaster {
    pub(super) fn scale(&mut self, desired: f32, pinching: bool) -> f32 {
        if !desired.is_finite() || desired <= 0.0 {
            return self.scale.unwrap_or(1.0);
        }
        if !pinching || self.scale.is_none() {
            self.scale = Some(desired);
        }
        self.scale.unwrap_or(desired)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn follows_geometry_only_after_fingers_lift() {
        let mut cache = PinchRaster::default();
        assert_eq!(cache.scale(1.0, false), 1.0);
        for scale in [1.2, 2.0, 3.0, 0.8] {
            assert_eq!(cache.scale(scale, true), 1.0);
        }
        assert_eq!(cache.scale(0.8, false), 0.8);
        assert_eq!(cache.scale(2.0, true), 0.8);
        assert_eq!(cache.scale(2.0, false), 2.0);
        assert_eq!(cache.scale(1.0, false), 1.0); // toolbar Fit stays immediate
    }
    #[test]
    fn first_frame_and_invalid_scale_are_safe() {
        let mut cache = PinchRaster::default();
        assert_eq!(cache.scale(f32::NAN, true), 1.0);
        assert_eq!(cache.scale(2.0, true), 2.0);
        assert_eq!(cache.scale(f32::INFINITY, false), 2.0);
        assert_eq!(cache.scale(-1.0, false), 2.0);
    }
}
