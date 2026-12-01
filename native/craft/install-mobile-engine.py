"""Install a completed mobile Trunk build into the assets used by CraftSession."""
import argparse
from pathlib import Path
import shutil

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "app/src/main/assets"
VERSIONS = {"pdfcraft": "0.21.1", "wordcraft": "0.18.1", "gridcraft": "0.19.1", "deckcraft": "0.18.1"}


def _inject_locale(index, src):
    # Trunk output lacks the host locale loader; without it the engine falls back to English.
    html = index.read_text(encoding="utf-8")
    if "locale.js" in html:
        return
    marker = "</title>"
    if marker not in html:
        raise ValueError(f"Missing title in {index}")
    html = html.replace(marker, f'{marker}\n    <script src="{src}"></script>', 1)
    index.write_text(html, encoding="utf-8")


def _inject_shared_fonts(index, src, fonts, engine):
    # Trunk output embeds no CJK faces: the app ships one copy of each font and every engine
    # loads it at boot (see app/src/main/assets/craft/shared-fonts.js).
    html = index.read_text(encoding="utf-8")
    if "craftSharedFonts" in html:
        return
    marker = "</title>"
    if marker not in html:
        raise ValueError(f"Missing title in {index}")
    html = html.replace(marker, f'{marker}\n    <script src="{src}" data-fonts="{fonts}"></script>', 1)
    anchor = "window.wasmBindings = bindings;"
    if anchor not in html:
        raise ValueError(f"Missing wasmBindings anchor in {index}")
    boot = f'{anchor}\n    try {{ await window.craftSharedFonts?.(bindings, "{engine}"); }} catch (e) {{ console.error("shared fonts:", e); }}'
    if engine == "gridcraft":
        init = "const wasm = await init("
        if init not in html:
            raise ValueError(f"Missing GridCraft initialization in {index}")
        html = html.replace(init, "window.gridcraftDeferredStart = true;\n" + init, 1)
        boot = f'{anchor}\nawait window.craftSharedFonts(bindings, "gridcraft").catch(error => console.error("Bundled GridCraft fonts:", error));\nbindings.gridcraft_start();'
    html = html.replace(anchor, boot, 1)
    index.write_text(html, encoding="utf-8")


def install(name):
    project = ROOT / "craft_proj" / f"{name}-{VERSIONS[name]}"
    distribution = project / "dist/web"
    manifest = distribution / "index.html"
    wasm = list(distribution.glob(f"{name}-web*_bg.wasm"))
    if not manifest.is_file() or len(wasm) != 1 or wasm[0].name not in manifest.read_text(encoding="utf-8"):
        raise ValueError(f"Incomplete Trunk build: {distribution}")
    base = ASSETS / ("gridcraft" if name == "gridcraft" else f"craft/{name}")
    staged = base / "engine.new"
    if staged.exists():
        shutil.rmtree(staged)
    shutil.copytree(distribution, staged, ignore=shutil.ignore_patterns(".*"))
    locale = "../../craft/locale.js" if name == "gridcraft" else "../../locale.js"
    _inject_locale(staged / "index.html", locale)
    shared = "../../craft/shared-fonts.js" if name == "gridcraft" else "../../shared-fonts.js"
    fonts = "../../craft/fonts/" if name == "gridcraft" else "../../fonts/"
    _inject_shared_fonts(staged / "index.html", shared, fonts, name)
    dest = base / "engine"
    previous = base / "engine.previous"
    if previous.exists():
        raise RuntimeError(f"Previous install was interrupted: {previous}")
    dest.rename(previous)
    try:
        staged.rename(dest)
    except OSError:
        previous.rename(dest)
        raise
    shutil.rmtree(previous)
    for filename in ("LICENSE-APACHE", "LICENSE-MIT", "NOTICE"):
        shutil.copy2(project / filename, base / "licenses" / filename)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("engine", choices=VERSIONS)
    install(parser.parse_args().engine)
