"""Copy rebuilt release distributions, dropping obsolete hashed WASM/JS assets."""
from pathlib import Path
import shutil, sys

def inject_locale(index, src):
    text = index.read_text()
    if 'locale.js' in text: return
    needle = '<script type="module">'
    assert needle in text, index
    index.write_text(text.replace(needle, f'<script src="{src}"></script>\n' + needle, 1))

sources=Path(sys.argv[1]).resolve()
assets=Path(__file__).resolve().parents[2]/'app/src/main/assets/craft'
engines = ['wordcraft','deckcraft','pdfcraft']
if '--engine' in sys.argv:
    engine = sys.argv[sys.argv.index('--engine') + 1]
    assert engine in engines, engine
    engines = [engine]
for engine in engines:
    source=sources/engine/'dist/web'
    assert (source/'index.html').is_file(),source
    assert list(source.glob('*.wasm')),source
    dest=assets/engine/'engine'
    assert dest.resolve().is_relative_to(assets.resolve())
    if dest.exists(): shutil.rmtree(dest)
    shutil.copytree(source,dest,ignore=shutil.ignore_patterns('.*'))
    inject_locale(dest/'index.html', '../../locale.js')
    licenses=dest.parent/'licenses';licenses.mkdir(exist_ok=True)
    for name in ['LICENSE-APACHE','LICENSE-MIT','NOTICE']:
        origin=sources/engine/name
        if origin.exists():shutil.copy2(origin,licenses/name)
    print(engine, sum(p.stat().st_size for p in dest.rglob('*') if p.is_file()))

# GridCraft lives in a separate pinned checkout. Pass it explicitly when rebuilt.
if len(sys.argv) > 2 and not sys.argv[2].startswith('--'):
    source=Path(sys.argv[2]).resolve()/'dist/web'
    assert (source/'index.html').is_file(),source
    assert list(source.glob('*.wasm')),source
    dest=assets.parent/'gridcraft/engine'
    assert dest.resolve().is_relative_to(assets.parent.resolve())
    if dest.exists(): shutil.rmtree(dest)
    shutil.copytree(source,dest,ignore=shutil.ignore_patterns('.*'))
    inject_locale(dest/'index.html', '../../craft/locale.js')
    print('gridcraft',sum(p.stat().st_size for p in dest.rglob('*') if p.is_file()))
