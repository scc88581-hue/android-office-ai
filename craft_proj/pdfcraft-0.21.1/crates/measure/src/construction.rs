//! Construction in calibrated coordinates, returned in PDF user space for annotation rendering.
use super::{Kind, Point, Result, Scale, invalid};

pub struct Construction {
    pub vertices: Vec<Point>,
    pub value: f64,
}

pub fn construct(kind: Kind, points: &[Point], scale: &Scale) -> Result<Construction> {
    if kind == Kind::EdgeAngle {
        let &[a, b, c, d] = points else {
            return Err(invalid("Select two edges"));
        };
        let u = [(b[0] - a[0]) * scale.x, (b[1] - a[1]) * scale.y];
        let v = [(d[0] - c[0]) * scale.x, (d[1] - c[1]) * scale.y];
        let length = v[0].hypot(v[1]);
        let base = u[0].hypot(u[1]);
        if length == 0.0 || base == 0.0 {
            return Err(invalid("Invalid edge"));
        }
        // Draw the smaller, unoriented angle on the first edge, even if the actual
        // intersection is outside the sheet. Both source edges remain in the anchor data.
        let direction = if u[0] * v[0] + u[1] * v[1] < 0.0 { -1.0 } else { 1.0 };
        let k = direction * base.min(length) / length;
        return construct(Kind::Angle, &[b, a, [a[0] + k * (d[0] - c[0]), a[1] + k * (d[1] - c[1])]], scale);
    }
    let &[a, b, c] = points else {
        return Err(invalid("Select three points"));
    };
    // Translate before scaling: large survey coordinates should not reduce local precision.
    let local = |p: Point| [(p[0] - a[0]) * scale.x, (p[1] - a[1]) * scale.y];
    let pdf = |p: Point| [a[0] + p[0] / scale.x, a[1] + p[1] / scale.y];
    let sub = |p: Point, q: Point| [p[0] - q[0], p[1] - q[1]];
    let dot = |p: Point, q: Point| p[0] * q[0] + p[1] * q[1];
    let cross = |p: Point, q: Point| p[0] * q[1] - p[1] * q[0];
    let norm = |p: Point| p[0].hypot(p[1]);
    let u = local(b);
    let v = local(c);
    let (vertices, value) = match kind {
        Kind::Angle => {
            let ba = [-u[0], -u[1]];
            let bc = sub(v, u);
            if norm(ba) == 0.0 || norm(bc) == 0.0 {
                return Err(invalid("Choose distinct points"));
            }
            let sweep = cross(ba, bc).atan2(dot(ba, bc));
            let start = ba[1].atan2(ba[0]);
            let r = 0.22 * norm(ba).min(norm(bc));
            let mut path = vec![a, b, c];
            for i in (0..=32).rev() {
                let t = start + sweep * (i as f64 / 32.0);
                path.push(pdf([u[0] + r * t.cos(), u[1] + r * t.sin()]));
            }
            (path, sweep.to_degrees().abs())
        }
        Kind::Perpendicular => {
            if norm(u) == 0.0 {
                return Err(invalid("Choose two distinct points on the line"));
            }
            let t = dot(u, v) / dot(u, u);
            let foot = [u[0] * t, u[1] * t];
            (vec![a, b, pdf(foot), c], norm(sub(v, foot)) * scale.distance_factor)
        }
        Kind::Radius | Kind::Diameter => {
            let det = cross(u, v);
            if det.abs() <= 1e-6 * norm(u) * norm(v) {
                return Err(invalid("Choose three non-collinear points on the circle"));
            }
            let center = [(dot(u, u) * v[1] - dot(v, v) * u[1]) / (2.0 * det), (u[0] * dot(v, v) - v[0] * dot(u, u)) / (2.0 * det)];
            let r = norm(center);
            let start = (-center[1]).atan2(-center[0]);
            let mut path = Vec::with_capacity(66);
            for i in 0..64 {
                let t = start + std::f64::consts::TAU * (i as f64 / 64.0);
                path.push(pdf([center[0] + r * t.cos(), center[1] + r * t.sin()]));
            }
            path.push(a);
            let factor = if kind == Kind::Diameter { 2.0 } else { 1.0 };
            path.push(pdf([center[0] * factor, center[1] * factor]));
            (path, r * factor * scale.distance_factor)
        }
        _ => return Err(invalid("Unsupported construction")),
    };
    if !value.is_finite() || vertices.iter().flatten().any(|v| !v.is_finite()) {
        return Err(invalid("Invalid measurement geometry"));
    }
    Ok(Construction { vertices, value })
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn calibrated_constructions() {
        let mut scale = Scale::new(1.0, "mm", 2).unwrap();
        scale.x = 2.0;
        let points = [[0., 0.], [1., 0.], [1., 2.]];
        for (kind, value) in [(Kind::Angle, 90.), (Kind::Perpendicular, 2.), (Kind::Radius, 2f64.sqrt()), (Kind::Diameter, 2. * 2f64.sqrt())] {
            assert!((construct(kind, &points, &scale).unwrap().value - value).abs() < 1e-9);
        }
        assert!(construct(Kind::Radius, &[[0., 0.], [1., 1.], [2., 2.]], &scale).is_err());
    }
}
