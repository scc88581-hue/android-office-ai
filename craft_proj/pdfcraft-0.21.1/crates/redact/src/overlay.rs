//! Prepare bounded redaction appearances before the document is changed.

use std::borrow::Cow;

use super::{Mark, RedactError};

/// Shared by every selected page, including fills, text and PDF operators.
pub(super) const MAX_BYTES: usize = 8 * 1024 * 1024;

struct Output<'a> {
    bytes: Vec<u8>,
    remaining: &'a mut usize,
}

impl Output<'_> {
    fn push(&mut self, bytes: impl AsRef<[u8]>) -> Result<(), RedactError> {
        let bytes = bytes.as_ref();
        let left = self.remaining.checked_sub(bytes.len()).ok_or(RedactError::OverlayLimit)?;
        self.bytes.try_reserve(bytes.len()).map_err(|_| RedactError::OverlayLimit)?;
        self.bytes.extend_from_slice(bytes);
        *self.remaining = left;
        Ok(())
    }
}

fn repeat_line(text: &str, across: f64, down: f64, remaining: usize) -> Result<(String, usize), RedactError> {
    // Check floating-point counts before casting, and the product before allocating.
    if !across.is_finite() || !down.is_finite() || across > remaining as f64 || down > remaining as f64 {
        return Err(RedactError::OverlayLimit);
    }
    let (across, down) = (across as usize, down as usize);
    let bytes = text.len().checked_add(1).and_then(|n| n.checked_mul(across)).and_then(|n| n.checked_sub(1));
    let bytes = bytes.filter(|n| *n <= remaining).ok_or(RedactError::OverlayLimit)?;
    let mut line = String::new();
    line.try_reserve_exact(bytes).map_err(|_| RedactError::OverlayLimit)?;
    for i in 0..across {
        if i > 0 {
            line.push(' ');
        }
        line.push_str(text);
    }
    Ok((line, down))
}

#[cfg(test)]
pub(super) fn content(marks: &[&Mark], remaining: &mut usize) -> Result<Vec<u8>, RedactError> {
    content_with_fonts(marks, remaining, &pdfcraft_cos::Dict::new()).map(|(bytes, _)| bytes)
}

pub(super) fn content_with_fonts(marks: &[&Mark], remaining: &mut usize, taken: &pdfcraft_cos::Dict)
    -> Result<(Vec<u8>, pdfcraft_cos::Dict), RedactError>
{
    use pdfcraft_cos::{Dict, Object};
    use pdfcraft_fonts::shaped_text;
    let mut fonts = Dict::new();
    let mut font_bytes = 0;
    for (name, _) in taken.iter() { fonts.set(name.clone(), Object::Null); }
    let n = |v: f64| {
        let s = format!("{:.3}", v);
        s.trim_end_matches('0').trim_end_matches('.').to_string()
    };
    let mut c = Output { bytes: Vec::new(), remaining };
    for m in marks {
        let Some(fill) = m.fill else { continue };
        if !fill.iter().all(|v| v.is_finite()) || m.rects.iter().flatten().any(|v| !v.is_finite()) {
            return Err(RedactError::OverlayLimit);
        }
        c.push(format!("q {} {} {} rg\n", n(fill[0]), n(fill[1]), n(fill[2])))?;
        for r in &m.rects {
            let (w, h) = (r[2] - r[0], r[3] - r[1]);
            if !w.is_finite() || !h.is_finite() {
                return Err(RedactError::OverlayLimit);
            }
            c.push(format!("{} {} {} {} re f\n", n(r[0]), n(r[1]), n(w), n(h)))?;
        }
        c.push(b"Q\n")?;
        if m.overlay.is_empty() {
            continue;
        }
        if m.overlay.len() > *c.remaining {
            return Err(RedactError::OverlayLimit);
        }
        let look = &m.look;
        if !look.size.is_finite() || !look.color.iter().all(|v| v.is_finite()) {
            return Err(RedactError::OverlayLimit);
        }
        // Keep upstream's standard-14 metrics when preparing the bounded appearance.
        let (res, face) = match look.font {
            pdfcraft_annot::OverlayFont::Helvetica => ("PCHelv", pdfcraft_fonts::Std14::Helvetica),
            pdfcraft_annot::OverlayFont::Times => ("PCTimes", pdfcraft_fonts::Std14::TimesRoman),
            pdfcraft_annot::OverlayFont::Courier => ("PCCour", pdfcraft_fonts::Std14::Courier),
        };
        let unicode = !pdfcraft_fonts::fits_win_ansi(&m.overlay);
        // User-supplied labels are short. Keep expensive shape planning bounded even on malformed marks.
        if unicode && m.overlay.len() > 4096 { return Err(RedactError::OverlayLimit); }
        let count_before = fonts.len();
        let shaped = unicode.then(|| shaped_text::annotation_lines(std::slice::from_ref(&m.overlay), &mut fonts));
        if fonts.len() > count_before {
            // Bound the extra Type3 program data as well as the content streams.
            fn stored_bytes(o: &Object) -> usize {
                match o {
                    Object::Stream(s) => s.raw.len(),
                    Object::Dict(d) => d.iter().fold(0usize, |n, (_, o)| n.saturating_add(stored_bytes(o))),
                    Object::Array(a) => a.iter().fold(0usize, |n, o| n.saturating_add(stored_bytes(o))),
                    _ => 0,
                }
            }
            // Direct generated fonts are size-budgeted once; reserved originals are null.
            let total = fonts.iter().fold(0usize, |n, (_, f)| n.saturating_add(stored_bytes(f)));
            let new = total.saturating_sub(font_bytes);
            *c.remaining = c.remaining.checked_sub(new).ok_or(RedactError::OverlayLimit)?;
            font_bytes = total;
        }
        let width = |s: &str, size: f64| if unicode {
            shaped_text::pieces_width(&shaped_text::annotation_pieces(s), size, 0.0, |v, sz| face.text_width(v, sz))
        } else { face.text_width(s, size) };
        let [cr, cg, cb] = look.color.map(|v| v.clamp(0.0, 1.0));
        for r in &m.rects {
            let (w, h) = (r[2] - r[0], r[3] - r[1]);
            let mut size = if look.size > 0.0 { look.size } else { (h * 0.7).min(12.0) };
            let tw = width(&m.overlay, size);
            if look.size <= 0.0 && tw > w - 2.0 && tw > 0.0 {
                size *= (w - 2.0).max(0.0) / tw;
            }
            if size < 2.0 {
                continue;
            }
            if let Some((pieces, shaped)) = &shaped {
                let advance = width(&m.overlay, size);
                let step = (advance + width(" ", size)).max(0.01);
                let across = if look.repeat { ((w - 2.0) / step).floor().max(1.0) as usize } else { 1 };
                let down = if look.repeat { (h / (size * 1.2)).floor().max(1.0) as usize } else { 1 };
                let mut ops = Vec::new();
                shaped.show_line(&mut ops, &pieces[0], 0.0, 0.0, size, res, pdfcraft_fonts::win_ansi, |v| face.text_width(v, size), &mut None);
                if ops.len().max(1).checked_mul(across).and_then(|n| n.checked_mul(down)).is_none_or(|n| n > *c.remaining) {
                    return Err(RedactError::OverlayLimit);
                }
                let lw = advance + step * (across - 1) as f64;
                let x = match look.align { 0 => r[0]+1.0, 2 => r[2]-1.0-lw, _ => r[0]+(w-lw)/2.0 };
                let y = r[1] + (h + down as f64 * size * 1.2) / 2.0 - size * 0.95;
                if !x.is_finite() || !y.is_finite() { return Err(RedactError::OverlayLimit); }
                c.push(format!("q {} {} {} {} re W n {} {} {} rg\n", n(r[0]), n(r[1]), n(w), n(h), n(cr), n(cg), n(cb)))?;
                for row in 0..down {
                    for col in 0..across {
                        c.push(format!("q 1 0 0 1 {} {} cm BT /{res} {} Tf ", n(x + col as f64 * step), n(y-row as f64*size*1.2), n(size)))?;
                        c.push(&ops)?;
                        c.push(b"ET Q\n")?;
                    }
                }
                c.push(b"Q\n")?;
                continue;
            }
            let (line, count) = if look.repeat {
                let unit = width(&format!("{} ", m.overlay), size).max(0.01);
                let across = ((w - 2.0) / unit).floor().max(1.0);
                let down = (h / (size * 1.2)).floor().max(1.0);
                let (line, count) = repeat_line(&m.overlay, across, down, *c.remaining)?;
                (Cow::Owned(line), count)
            } else {
                (Cow::Borrowed(m.overlay.as_str()), 1)
            };
            // Every row is identical: measure and encode it once, without a Vec of copies.
            let encoded = pdfcraft_fonts::literal(&pdfcraft_fonts::win_ansi(&line));
            if encoded.len().checked_add(4).and_then(|n| n.checked_mul(count)).is_none_or(|n| n > *c.remaining) {
                return Err(RedactError::OverlayLimit);
            }
            let lw = width(&line, size);
            let x = match look.align {
                0 => r[0] + 1.0,
                2 => r[2] - 1.0 - lw,
                _ => r[0] + (w - lw) / 2.0,
            };
            let block = count as f64 * size * 1.2;
            let mut y = r[1] + (h + block) / 2.0 - size * 0.95;
            if !lw.is_finite() || !x.is_finite() || !y.is_finite() {
                return Err(RedactError::OverlayLimit);
            }
            c.push(format!("q {} {} {} {} re W n BT {} {} {} rg /{res} {} Tf ", n(r[0]), n(r[1]), n(w), n(h), n(cr), n(cg), n(cb), n(size)))?;
            for _ in 0..count {
                c.push(format!("1 0 0 1 {} {} Tm ", n(x), n(y)))?;
                c.push(&encoded)?;
                c.push(b" Tj ")?;
                y -= size * 1.2;
            }
            c.push(b"ET Q\n")?;
        }
    }
    for (name, _) in taken.iter() { fonts.remove(name); }
    Ok((c.bytes, fonts))
}
