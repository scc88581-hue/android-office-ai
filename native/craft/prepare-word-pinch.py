"""Idempotent WordCraft v0.15.1 mobile pinch raster overlay."""
from pathlib import Path
import sys

root = Path(sys.argv[1])
here = Path(__file__).resolve().parent
canvas = root / 'crates/ui-egui/src/canvas.rs'
s = canvas.read_text(encoding='utf-8')
def replace(old, new):
    global s
    if new in s:
        return
    if s.count(old) != 1:
        raise SystemExit(f'Unexpected WordCraft source: {old[:100]}')
    s = s.replace(old, new)

replace('mod pages;', 'mod pages;\nmod pinch_raster;')
replace('    pub scale: f32,', '    pub scale: f32,\n    pinch_raster: pinch_raster::PinchRaster,')
replace('            scale: PX_PER_PT,', '            scale: PX_PER_PT,\n            pinch_raster: pinch_raster::PinchRaster::default(),')
replace('    let mut visible_tile_keys = HashSet::new();', '''    // Keep page/tile cache keys stable throughout a two-finger gesture. Pixel
    // density remains unchanged after release; geometry keeps following fingers.
    let pinching = cfg!(target_arch = "wasm32") && ui.input(|i| i.multi_touch().is_some());
    let raster_scale = app.canvas.pinch_raster.scale(geo.scale * ppp, pinching);
    let mut visible_tile_keys = HashSet::new();''')
replace('let width_scale = (geo.scale * ppp).min(max_tex / page.w.max(1.0)).max(0.05);',
        'let width_scale = raster_scale.min(max_tex / page.w.max(1.0)).max(0.05);')
canvas.write_text(s, encoding='utf-8')
(canvas.parent / 'canvas/pinch_raster.rs').write_text((here / 'word-pinch-raster.rs').read_text(encoding='utf-8'), encoding='utf-8')
print('WordCraft pinch raster overlay applied')
