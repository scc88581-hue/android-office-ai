// Scoped, reversible layout repair. Never replace host nodes or their listeners.
const marker = 'data-epub-expand';
const repaired = new Set();
const widths = new Map();

export function prepareTranslationLayout(source) {
  const win = source.ownerDocument.defaultView;
  const sourceStyle = win.getComputedStyle(source);
  // Translation-only collapses source font-size. Preserve the resolved max-width
  // before em/ch-based host rules (Gutenberg's 60em) collapse along with it.
  if (!widths.has(source) && sourceStyle.maxWidth.endsWith('px') && parseFloat(sourceStyle.maxWidth) > 0) {
    widths.set(source, { raw: source.getAttribute('style'), value: source.style.getPropertyValue('--epub-source-max-width'),
      priority: source.style.getPropertyPriority('--epub-source-max-width'), hadStyle: source.hasAttribute('style') });
    source.style.setProperty('--epub-source-max-width', sourceStyle.maxWidth);
    widths.get(source).patched = source.getAttribute('style');
    source.setAttribute('data-epub-width', '');
  }
  const changes = [];
  // Only nearby text containers. Do not expand scroll panes, carousels, dialogs,
  // or positioned overlays: changing their geometry can expose hidden content.
  for (let el = source, depth = 0; el && el !== source.ownerDocument.body && depth < 4; el = el.parentElement, depth++) {
    const cs = win.getComputedStyle(el);
    if (['auto', 'scroll'].includes(cs.overflowY) || ['auto', 'scroll'].includes(cs.overflowX) ||
        ['fixed', 'absolute', 'sticky'].includes(cs.position) ||
        el.matches('button, input, select, textarea, [role="dialog"], [aria-roledescription="carousel"]')) break;
    if (el.hasAttribute(marker)) continue;
    const clamp = Number.parseInt(cs.webkitLineClamp, 10) > 0;
    const clipped = ['hidden', 'clip'].includes(cs.overflowY) || ['hidden', 'clip'].includes(cs.overflowX);
    if (clamp || clipped) changes.push(el);
  }
  for (const el of changes) { el.setAttribute(marker, ''); repaired.add(el); }
}

export function restoreTranslationLayout() {
  for (const [source, original] of widths) {
    if (source.getAttribute('style') === original.patched) {
      if (original.raw === null) source.removeAttribute('style');
      else source.setAttribute('style', original.raw);
    } else if (original.value) source.style.setProperty('--epub-source-max-width', original.value, original.priority);
    else source.style.removeProperty('--epub-source-max-width');
    if (!original.hadStyle && !source.getAttribute('style')) source.removeAttribute('style');
    source.removeAttribute('data-epub-width');
  }
  widths.clear();
  for (const el of repaired) el.removeAttribute(marker);
  repaired.clear();
}

// Installed by the engine in both document and adopted shadow roots. Original
// mode immediately restores host geometry without overwriting its style attribute.
export const MOBILE_LAYOUT_CSS = `
html[data-omni-display="translation"] [data-epub-width] {
  max-width: var(--epub-source-max-width) !important;
}
html:not([data-omni-display="original"]) [data-epub-expand],
:host-context(html:not([data-omni-display="original"])) [data-epub-expand] {
  -webkit-line-clamp: unset !important;
  max-height: none !important;
  height: auto !important;
  overflow: visible !important;
  white-space: normal !important;
  overflow-wrap: anywhere;
}
[data-omni-translated][data-omni-state="pending"] { display: none !important; }
html[data-omni-display="translation"] [data-omni-translated] { margin: 0 !important; }
`;
