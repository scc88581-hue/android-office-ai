//! Removable appearance properties, read from the same PDF objects that the format panel edits.
//! A page has no CSS cascade: mandatory font/size/ink properties reset to an explicit value.
use pdfcraft_engine::{AddedContent, AddedText, BlockStyle, Document, Edit, FontFamily, ObjectKind, ObjectTarget, RangeStyle, TextLine};

#[derive(Clone, Copy, PartialEq, Eq)]
pub(super) enum Style {
    Bold,
    Italic,
    Underline,
    Colour,
    Family,
    Size,
    Spacing,
    Width,
    Alignment,
}

impl Style {
    const ALL: [Self; 9] =
        [Self::Underline, Self::Bold, Self::Italic, Self::Colour, Self::Family, Self::Size, Self::Spacing, Self::Width, Self::Alignment];

    pub(super) fn label(self) -> String {
        match self {
            Self::Bold => tl!("Bold").into(),
            Self::Italic => tl!("Italic").into(),
            Self::Underline => tl!("Underline").into(),
            Self::Colour => format!("{} → {}", tl!("Colour"), tl!("Black")),
            Self::Family => format!("{} → Helvetica", tl!("Font")),
            Self::Size => format!("{} → 12 pt", tl!("Font size")),
            Self::Spacing => format!("{} → 0", tl!("Character spacing")),
            Self::Width => format!("{} → 100%", tl!("Horizontal scale")),
            Self::Alignment => format!("{} → {}", tl!("Alignment"), tl!("Left")),
        }
    }

    fn on_line(self, line: &TextLine) -> bool {
        match self {
            Self::Bold => line.bold,
            Self::Italic => line.italic,
            Self::Underline => line.underlined(),
            Self::Colour => line.color.iter().any(|v| v.abs() > 0.0001),
            Self::Family => line.style_family() != FontFamily::Helvetica,
            Self::Size => (line.size - 12.0).abs() > 0.01,
            Self::Spacing => line.character_spacing().abs() > 0.001,
            Self::Width => (line.horizontal_scale() - 100.0).abs() > 0.01,
            Self::Alignment => false, // Existing PDF lines are positioned, with no alignment attribute.
        }
    }

    fn on_added(self, text: &AddedText) -> bool {
        let default = AddedText::default();
        match self {
            Self::Bold => text.bold,
            Self::Italic => text.italic,
            Self::Underline => text.underline,
            Self::Colour => text.color != default.color || text.painted_ink().is_some(),
            Self::Family => text.family != default.family,
            Self::Size => (text.size - default.size).abs() > 0.01,
            Self::Spacing => text.char_spacing.abs() > 0.001,
            Self::Alignment => text.align != default.align || text.aligns.iter().flatten().any(|a| *a != default.align),
            Self::Width => false,
        }
    }

    pub(super) fn erase(self, doc: &Document, page: usize, target: ObjectTarget) -> Option<Edit> {
        let index = target.index;
        if target.kind == ObjectKind::Added {
            let AddedContent::Text(mut text) = doc.added().iter().filter(|a| a.page == page).nth(index)?.content.clone() else { return None };
            if !self.on_added(&text) {
                return None;
            }
            let default = AddedText::default();
            match self {
                Self::Bold => text.bold = false,
                Self::Italic => text.italic = false,
                Self::Underline => text.underline = false,
                Self::Colour => {
                    text.ink = None;
                    text.set_color(default.color);
                }
                Self::Family => text.family = default.family,
                Self::Size => text.size = default.size,
                Self::Spacing => text.char_spacing = 0.0,
                Self::Alignment => {
                    text.align = default.align;
                    text.aligns.clear();
                }
                Self::Width => return None,
            }
            return Some(Edit::UpdateContent { page, index, content: AddedContent::Text(text) });
        }
        if target.kind != ObjectKind::Text {
            return None;
        }
        let blocks = doc.text_blocks(page);
        let block = blocks.get(index)?;
        let mut style = BlockStyle::default();
        match self {
            Self::Underline => style.underline = Some(false),
            Self::Colour => style.color = Some([0.0; 3]),
            Self::Size => style.size = Some(12.0),
            Self::Spacing => style.char_spacing = Some(0.0),
            Self::Width => style.scale = Some(100.0),
            Self::Alignment => return None,
            Self::Bold | Self::Italic | Self::Family => {
                // Only change the relevant runs. Removing italic from mixed text must keep the
                // weight and family of each run, including the ones outside the styled range.
                let lines = doc.text_lines(page);
                let family_for = |line: &TextLine| {
                    (
                        if self == Self::Family { FontFamily::Helvetica } else { line.style_family() },
                        self != Self::Bold && line.bold,
                        self != Self::Italic && line.italic,
                    )
                };
                let first = lines.get(*block.lines.first()?)?;
                if block.lines.iter().all(|i| {
                    lines.get(*i).is_some_and(|l| {
                        l.font == first.font && l.size == first.size && l.color == first.color && l.underlined() == first.underlined()
                    })
                }) {
                    if self == Self::Bold {
                        style.bold = Some(false);
                    } else {
                        style.family = Some(family_for(first));
                    }
                } else {
                    for (range, i) in &block.spans {
                        let line = lines.get(*i)?;
                        if self.on_line(line) {
                            style.ranges.push(RangeStyle {
                                range: range.clone(),
                                family: Some(family_for(line)),
                                resource: None,
                                size: None,
                                color: None,
                                underline: None,
                                char_spacing: None,
                                scale: None,
                            });
                        }
                    }
                    if style.ranges.is_empty() {
                        return None;
                    }
                }
            }
        }
        Some(Edit::EditTextBlock { page, block: index, text: block.editor_text.clone(), style })
    }
}

pub(super) fn for_object(ctx: &egui::Context, pane: u64, doc: &Document, page: usize, target: ObjectTarget) -> Vec<Style> {
    // Page text extraction can be expensive. A selection and its PDF generation identify the
    // result even across undo/redo. Keep at most one entry per pane.
    let key = egui::Id::new(("eraser-text-styles", pane));
    let signature = (doc.edit_generation(), page, target);
    type Cached = ((u64, usize, ObjectTarget), Vec<Style>);
    if let Some((_, styles)) = ctx.data(|d| d.get_temp::<Cached>(key)).filter(|c| c.0 == signature) {
        return styles;
    }
    let styles = match target.kind {
        ObjectKind::Text => {
            let blocks = doc.text_blocks(page);
            let Some(block) = blocks.get(target.index) else { return vec![] };
            let lines = doc.text_lines(page);
            Style::ALL.into_iter().filter(|s| block.lines.iter().filter_map(|i| lines.get(*i)).any(|line| s.on_line(line))).collect()
        }
        ObjectKind::Added => match doc.added().iter().filter(|a| a.page == page).nth(target.index).map(|a| &a.content) {
            Some(AddedContent::Text(text)) => Style::ALL.into_iter().filter(|s| s.on_added(text)).collect(),
            _ => vec![],
        },
        ObjectKind::Image => vec![],
    };
    ctx.data_mut(|d| d.insert_temp(key, (signature, styles.clone())));
    styles
}

// Use the same property-diff writer as the Properties dialog. In particular, resetting
// whole-comment opacity must preserve independently set fill and text opacity.
pub(super) fn comment_styles(ctx: &egui::Context, pane: u64, doc: &Document, page: usize, index: usize) -> Vec<(String, Edit, bool)> {
    use crate::dialogs::comment_props::{changes, parts_shown};
    use pdfcraft_engine::{BorderShape, CommentProps, LineEnding, NoteIcon};
    let key = egui::Id::new(("eraser-comment-props", pane));
    let signature = (doc.edit_generation(), page, index);
    type Cached = ((u64, usize, usize), Vec<(String, Edit, bool)>);
    if let Some((_, items)) = ctx.data(|d| d.get_temp::<Cached>(key)).filter(|c| c.0 == signature) {
        return items;
    }
    let mut items = Vec::new();
    if let Some(p) = doc.comment_props(page, index).filter(|p| p.restylable) {
        let mut option = |name: String, reset: &dyn Fn(&mut CommentProps)| {
            let mut next = p.clone();
            reset(&mut next);
            if p == next {
                return;
            }
            let mut edits = Vec::new();
            changes(&p, &next, page, index, &p, &mut edits);
            let edit = match edits.len() {
                0 => return,
                1 => edits.remove(0),
                _ => Edit::Batch { label: name.clone(), edits },
            };
            items.push((name, edit, !p.locked));
        };
        let colour = if p.subtype == "Highlight"
            || p.subtype == "Ink"
                && doc.info.annotations.iter().any(|a| a.page == page && a.index == index && a.intent.as_deref() == Some("FreehandHighlight"))
        {
            [1., 1., 0.]
        } else {
            [0.; 3]
        };
        if p.color.is_some() {
            option(format!("{} → {}", tl!("Colour"), if colour[0] == 1.0 { tl!("Yellow") } else { tl!("Black") }), &|v| v.color = Some(colour));
        }
        if p.fillable {
            option(tl!("Fill colour").into(), &|v| v.fill = None);
        }
        if p.border_color.is_some() {
            option(tl!("Border colour").into(), &|v| v.border_color = None);
        }
        if p.border_shape.is_some() {
            option(tl!("Border shape").into(), &|v| v.border_shape = Some(BorderShape::Rectangle));
        }
        let width = if p.font_size.is_some() { 0.0 } else { 1.0 };
        if p.width.is_some() {
            option(format!("{} → {width} pt", tl!("Thickness")), &|v| v.width = Some(width));
        }
        if p.font_size.is_some() {
            option(format!("{} → 12 pt", tl!("Font size")), &|v| v.font_size = Some(12.0));
        }
        option(format!("{} → 100%", tl!("Opacity")), &|v| v.opacity = 1.0);
        let (fill, text) = parts_shown(&p);
        if fill {
            option(format!("{} → 100%", tl!("Fill opacity")), &|v| v.fill_opacity = Some(1.0));
        }
        if text {
            option(format!("{} → 100%", tl!("Text opacity")), &|v| v.text_opacity = Some(1.0));
        }
        if p.endings.is_some() {
            option(tl!("Line ending").into(), &|v| {
                if let Some(e) = &mut v.endings {
                    e.fill(LineEnding::None);
                }
            });
        }
        if p.icon.is_some() {
            option(tl!("Icon").into(), &|v| v.icon = Some(NoteIcon::Note));
        }
    }
    ctx.data_mut(|d| d.insert_temp(key, (signature, items.clone())));
    items
}
