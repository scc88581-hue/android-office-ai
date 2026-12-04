"""Build a craft engine for Android with its interface translations embedded.

Why this exists: `crates/ui-egui/build.rs` embeds the craft-i18n catalogs only when
`CRAFT_I18N_DIR` points at a checkout of storytold/craft-i18n at the commit in `craft-i18n.rev`.
Unset, the build still succeeds — it just embeds an empty table and every `tl!` falls back to its
English source text. `locale.js` and `?lang=` keep working, so the result looks like "the APK lost
the language pack" when in fact the binary never had it. That is what happened to pdfcraft and
wordcraft in 99f55aff; gridcraft and deckcraft have no `craft-i18n.rev` and are English only
upstream.

So the whole rebuild lives here: check out the pinned catalogs, build with
`CRAFT_I18N_REQUIRED=1` (a build without them is an error, not a warning), bind, optimize, install,
and then refuse to finish if the installed wasm no longer contains a translated string.

    python native/craft/build-mobile-engine.py pdfcraft
    python native/craft/build-mobile-engine.py wordcraft --no-opt

`--no-opt` skips wasm-opt for a quick check; wasm-opt is single-threaded and takes several minutes.
"""
import argparse
import hashlib
import os
import re
import shlex
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
VERSIONS = {"pdfcraft": "0.21.1", "wordcraft": "0.18.1", "gridcraft": "0.19.1", "deckcraft": "0.18.1"}
CATALOG = {"pdfcraft": "pdfcraft.tsv", "wordcraft": "wordcraft.tsv", "gridcraft": None, "deckcraft": None}
I18N = ROOT / "craft_proj" / ".craft-i18n"
ENGINE_ASSETS = {"pdfcraft": "craft/pdfcraft", "wordcraft": "craft/wordcraft",
                 "gridcraft": "gridcraft", "deckcraft": "craft/deckcraft"}
CARGO = os.environ.get("CARGO") or shutil.which("cargo") or str(Path.home() / ".cargo/bin/cargo")
WASM_BINDGEN = os.environ.get("WASM_BINDGEN") or shutil.which("wasm-bindgen") or str(Path.home() / ".cargo/bin/wasm-bindgen")


def run(*args, cwd=None, env=None):
    printable = " ".join(str(a) for a in args)
    print(f"$ {printable}", flush=True)
    return subprocess.run([str(a) for a in args], cwd=cwd, env=env, check=True)


def checkout_catalogs(project: Path) -> Path:
    """Put `craft_proj/.craft-i18n` at the commit this engine pins, and return the directory."""
    rev = (project / "craft-i18n.rev").read_text(encoding="utf-8").strip()
    if not (I18N / ".git").exists():
        I18N.mkdir(parents=True, exist_ok=True)
        run("git", "init", "-q", cwd=I18N)
        run("git", "remote", "add", "origin", "https://github.com/storytold/craft-i18n", cwd=I18N)
    head = subprocess.run(["git", "rev-parse", "HEAD"], cwd=I18N, capture_output=True, text=True).stdout.strip()
    if head == rev and (I18N / "locales").is_dir():
        print(f"catalogs already at {rev[:8]}")
        return I18N
    # One checkout serves every engine, so building pdfcraft after wordcraft leaves HEAD on
    # wordcraft's pin; a GitHub fetch then needs the network. A revision fetched by an earlier
    # build is still in the object store, and this checkout is shallow — check before fetching.
    if subprocess.run(["git", "cat-file", "-e", f"{rev}^{{commit}}"], cwd=I18N,
                      capture_output=True).returncode == 0:
        run("git", "checkout", "-q", rev, cwd=I18N)
        print(f"catalogs at {rev[:8]} (already fetched)")
        return I18N
    # Shallow: the catalogs are read from the working tree, history is not. GitHub drops the
    # connection often enough here that one attempt is not enough.
    for attempt in range(3):
        try:
            run("git", "fetch", "-q", "--depth", "1", "origin", rev, cwd=I18N)
            break
        except subprocess.CalledProcessError:
            if attempt == 2:
                raise
            print("! fetch failed, retrying", flush=True)
    run("git", "checkout", "-q", "FETCH_HEAD", cwd=I18N)
    print(f"catalogs at {rev[:8]}")
    return I18N


def checkout_fonts(project: Path, engine: str) -> Path | None:
    """Point `CRAFT_FONTS_DIR` at a craft-fonts checkout that can write Chinese into a PDF.

    Without it `pdfcraft-fonts` embeds nothing, so every character outside WinAnsi — 可 included —
    is refused when text is written or edited: "the paragraph's font has no glyph for 可 (U+53EF)
    and this build has no fallback font for it". Upstream's web payload carries only the Japanese
    faces, which cover 16 of 29 everyday Simplified characters, so this also installs a subset of
    Noto Sans CJK SC (GBK + Big5 + kana + punctuation, 21 944 characters, 5.1 MB) and makes the
    build treat it as a document face:

    - `fonts/manifest.txt` gains one line for it;
    - `crates/fonts/src/cjk_scripts.rs` lists the family as embedded whole, so the 4 MiB cap for
      other CJK faces (meant for the 25 MiB browser hosting limit) does not drop a 5 MB face;
    - `crates/fonts/build.rs` adds it to the wasm face allowlist.

    Both edits are idempotent; the checkout itself is not tracked, so they are reapplied per build.
    """
    root = ROOT / "craft_proj" / ".craft-fonts"
    checkout = next((p for p in [root, *root.glob("*")] if (p / "fonts/manifest.txt").is_file()), None)
    if checkout is None:
        if engine == "pdfcraft":
            raise SystemExit(
                f"{root} has no craft-fonts checkout (fonts/manifest.txt): PDF text in Chinese "
                "cannot be written without it. Unpack craft-fonts there (see README: craft-fonts is "
                "an optional build input)."
            )
        print(f"! {engine}: no craft-fonts checkout, building without its faces")
        return None

    family, style = "Craft CJK Subset", "Regular"
    font = ROOT / "native/craft/fonts/NotoSansCJKsc-Subset.otf"
    relative = "fonts/craft-cjk/NotoSansCJKsc-Subset.otf"
    target = checkout / relative
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(font, target)
    digest = hashlib.sha256(target.read_bytes()).hexdigest()

    manifest = checkout / "fonts/manifest.txt"
    text = manifest.read_text(encoding="utf-8")
    if f"{family} |" not in text:
        row = (
            f"\n{family} | {style} | {relative} | Jpan,Hans,Hant,Latn | OFL-1.1 | "
            "fonts/noto-sans-cjk-sc/OFL.txt | "
            f"{digest} | https://github.com/notofonts/noto-cjk (Noto Sans CJK SC Regular, "
            "subset to GBK + Big5 + kana + punctuation by native/craft/build-mobile-engine.py)\n"
        )
        manifest.write_text(text.rstrip("\n") + row, encoding="utf-8")
        print(f"fonts: added {family} to manifest")

    # Every engine filters its wasm payload with its own allowlist, and each one is written
    # differently: pdfcraft keeps a CJK cap table, wordcraft has a Hans switch, deckcraft a
    # matches!() on (family, style). Only pdfcraft is fatal about it — the others write text
    # documents, where Chinese is stored as text and only an export to PDF needs outlines.
    if not (project / "crates/fonts/build.rs").is_file():
        print(f"! {engine}: no crates/fonts build input; nothing to embed for it")
        return checkout

    if engine == "pdfcraft":
        scripts = project / "crates/fonts/src/cjk_scripts.rs"
        source = scripts.read_text(encoding="utf-8")
        if '"Craft CJK Subset"' not in source:
            patched = re.sub(
                r'pub const WHOLE_CJK_FAMILIES: \[&str; \d+\] = \[([^\]]*)\];',
                lambda m: f'pub const WHOLE_CJK_FAMILIES: [&str; 4] = [{m.group(1)}, "Craft CJK Subset"];',
                source,
                count=1,
            )
            if patched == source:
                raise SystemExit(f"{scripts}: WHOLE_CJK_FAMILIES not found; the craft-fonts layout changed")
            scripts.write_text(patched, encoding="utf-8")
            print("fonts: the subset counts as a whole CJK family (no 4 MiB cap)")

    elif engine == "wordcraft":
        # wordcraft's filter admits a row when scripts carry Hans and WORDCRAFT_WEB_HANS=1;
        # our manifest row says Jpan,Hans,Hant,Latn, so the switch in main() is all it needs.
        print("fonts: wordcraft takes Hans faces with WORDCRAFT_WEB_HANS=1")
    elif engine == "deckcraft":
        build_rs = project / "crates/fonts/build.rs"
        source = build_rs.read_text(encoding="utf-8")
        if "Craft CJK Subset" not in source:
            patched = source.replace(
                "if wasm && !android_hans && !matches!(",
                'if wasm && *family != "Craft CJK Subset" && !android_hans && !matches!(',
                1,
            )
            if patched == source:
                raise SystemExit(f"{build_rs}: the wasm face filter changed; cannot add the CJK subset")
            build_rs.write_text(patched, encoding="utf-8")
            print("fonts: the CJK subset bypasses deckcraft's wasm filter")

    print(f"CRAFT_FONTS_DIR={checkout}")
    return checkout


def build(project: Path, engine: str, env: dict):
    from android_eframe import touch_focus_override
    run(CARGO, "build", "--config", touch_focus_override(project, CARGO, env),
        "--locked", "--release", "--target", "wasm32-unknown-unknown", "-p", f"{engine}-web", cwd=project, env=env)


def bind(project: Path, engine: str, out: Path) -> tuple[Path, Path]:
    wasm = project / "target/wasm32-unknown-unknown/release" / f"{engine}-web.wasm"
    if not wasm.is_file():
        raise SystemExit(f"no {wasm}: the build did not produce it")
    if out.exists():
        shutil.rmtree(out)
    run(WASM_BINDGEN, "--target", "web", "--out-dir", out, "--out-name", f"{engine}-web", "--no-typescript", wasm)
    return out / f"{engine}-web.js", out / f"{engine}-web_bg.wasm"


def optimize(wasm: Path, wasm_opt: str | None) -> Path:
    if not wasm_opt:
        print("! wasm-opt not found: keeping the unoptimized wasm (bigger, slower to load)")
        return wasm
    # A command, not just a path: binaryen's npm package ships wasm-opt as a JS shim, so the usual
    # form here is `node .../binaryen/bin/wasm-opt`.
    out = wasm.with_name(f"{wasm.stem}.opt.wasm")
    run(*shlex.split(wasm_opt), "-Oz", "--strip-debug", "--strip-producers", wasm, "-o", out)
    return out


def hash16(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()[:16]


def ship_models(project: Path, distribution: Path, installed: Path, engine: str) -> None:
    """The OCR models the page fetches as `models/<name>`: without them editing a scan reads nothing.

    Upstream fetches them with `cargo xtask models` into `assets/models/` (about 12 MB, git-ignored);
    a Trunk build copies that directory beside index.html. Bundling wasm-bindgen output here skips
    Trunk, so the directory is carried over by hand — from the source tree when it was fetched,
    otherwise from the engine already installed.
    """
    source = project / "assets/models"
    if not source.is_dir():
        source = installed / "models"
    if not source.is_dir():
        print(f"! {engine}: no models/ — scanning a page cannot be read as text (run `cargo xtask models`)")
        return
    shutil.copytree(source, distribution / "models")
    print(f"{engine}: models {', '.join(sorted(p.name for p in (distribution / 'models').iterdir()))}")


def assemble(project: Path, engine: str, stage: Path, js: Path, wasm: Path) -> Path:
    """`dist/web` in the shape Trunk would leave: content-hashed bundles beside the shipped ones."""
    distribution = project / "dist/web"
    installed = ROOT / "app/src/main/assets" / ENGINE_ASSETS[engine] / "engine"
    if distribution.exists():
        shutil.rmtree(distribution)
    distribution.mkdir(parents=True)
    js_name = f"{engine}-web-{hash16(js)}.js"
    wasm_name = f"{engine}-web-{hash16(wasm)}_bg.wasm"
    shutil.copy2(js, distribution / js_name)
    shutil.copy2(wasm, distribution / wasm_name)
    shutil.copytree(stage / "snippets", distribution / "snippets")
    # The OCR worker and the page (with locale.js and the shared fonts already wired in) are not
    # rebuilt here; they carry over from the installed engine.
    for carried in installed.glob(f"{engine}-ocr-worker-*"):
        shutil.copy2(carried, distribution / carried.name)
    # Also the page icon: index.html links it by content hash, and the WebView never shows one
    # anyway, but a dangling link with an integrity hash is a wasted 404 in every log.
    for carried in installed.glob("*.ico"):
        shutil.copy2(carried, distribution / carried.name)
    html = (installed / "index.html").read_text(encoding="utf-8")
    html = re.sub(rf"{engine}-web-[0-9a-f]{{16}}\.js", js_name, html)
    html = re.sub(rf"{engine}-web-[0-9a-f]{{16}}_bg\.wasm", wasm_name, html)
    html = re.sub(r'\s+integrity="sha384-[^"]+"', "", html)
    (distribution / "index.html").write_text(html, encoding="utf-8")
    if js_name not in html or wasm_name not in html:
        raise SystemExit("index.html still names the old bundles")
    ship_models(project, distribution, installed, engine)
    return distribution


def expect_translation(project: Path, engine: str) -> str:
    """A translated string from the source catalog that must survive optimization."""
    ui = project / "crates/ui-egui"
    if engine == "deckcraft":
        return (ui / "locales/mobile.tsv").read_text(encoding="utf-8").splitlines()[1]
    if engine == "gridcraft":
        return "Format sel yang ada dipertahankan."
    catalog = CATALOG[engine]
    if not catalog:
        return ""
    path = I18N / "locales/zh-hans" / catalog
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.startswith("#") or not line.strip():
            continue
        cells = line.split("\t")
        if len(cells) >= 3 and len(cells[2].strip()) >= 2:
            return cells[2].strip()
    raise SystemExit(f"no usable row in {path}")


def verify(installed_wasm: Path, needle: str, engine: str):
    if not needle:
        print(f"{engine}: no catalogs upstream, nothing to verify")
        return
    data = installed_wasm.read_bytes()
    if needle.encode("utf-8") not in data:
        raise SystemExit(
            f"{engine}: the installed wasm has no translations ('{needle}' not found). "
            "The build lost its catalogs — do not ship it."
        )
    print(f"{engine}: translations embedded ('{needle}' found in {installed_wasm.name})")


def verify_dialog_catalog(project: Path, installed_wasm: Path) -> None:
    path = project / "crates/ui-egui/locales/dialogs.tsv"
    catalog = path.read_text(encoding="utf-8")
    lines = catalog.splitlines()
    languages = "en zh-hans zh-hant ja ko vi id th es pt-br fr de".split()
    if not lines or lines[0].split("\t") != languages:
        raise SystemExit(f"{path}: missing or reordered interface languages")
    seen = set()
    for number, line in enumerate(lines[1:], 2):
        key, *values = line.split("\t")
        fields = sorted(re.findall(r"\{\w*\}", key))
        if not key or key in seen or len(values) != len(languages) - 1:
            raise SystemExit(f"{path}:{number}: invalid dialog translation row")
        seen.add(key)
        for language, value in zip(languages[1:], values):
            if not value.strip() or sorted(re.findall(r"\{\w*\}", value)) != fields:
                raise SystemExit(f"{path}:{number}: missing text or mismatched placeholders in {language}")
    if not seen or path.read_bytes() not in installed_wasm.read_bytes():
        raise SystemExit(f"{installed_wasm}: does not embed the current {path.name}")


def verify_fonts(installed_wasm: Path, engine: str) -> None:
    """A document face is `include_bytes!` data, so its family name sits in the binary.

    A build without craft-fonts still succeeds: text outside WinAnsi is simply refused at write
    time, one character at a time, long after the APK shipped. This makes that failure a build one.
    `hansFaces` is the reply key of the engine's run-time font-chain self-check; LLVM folds the
    command name and the egui Id string away, but this key survives in the binary. Requiring it
    also rejects a stale bundle that carries the font bytes but old judgement code.
    """
    data = installed_wasm.read_bytes()
    if b"Craft CJK Subset" not in data:
        raise SystemExit(
            f"{engine}: {installed_wasm.name} has no CJK document face — Chinese text cannot be "
            "written to a PDF. Is CRAFT_FONTS_DIR pointing at a checkout with the subset manifest line?"
        )
    if engine == "pdfcraft" and b"hansFaces" not in data:
        raise SystemExit(
            f"{engine}: {installed_wasm.name} predates the fontProbe self-check; rebuild the engine "
            "from the current source rather than shipping a stale bundle"
        )
    print(f"{engine}: CJK document face embedded, fontProbe available")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("engine", choices=VERSIONS)
    parser.add_argument("--no-opt", action="store_true", help="skip wasm-opt (much faster)")
    parser.add_argument("--wasm-opt", default=os.environ.get("WASM_OPT"),
                        help="path to wasm-opt; without it the wasm is left unoptimized")
    parser.add_argument("--no-install", action="store_true", help="build dist/web only")
    args = parser.parse_args()

    engine = args.engine
    project = ROOT / "craft_proj" / f"{engine}-{VERSIONS[engine]}"
    env = dict(os.environ)
    if (project / "craft-i18n.rev").is_file():
        env["CRAFT_I18N_DIR"] = str(checkout_catalogs(project))
        env["CRAFT_I18N_REQUIRED"] = "1"
        print(f"CRAFT_I18N_DIR={env['CRAFT_I18N_DIR']}")
    else:
        print(f"{engine}: using interface catalogs in the engine source tree")

    fonts = checkout_fonts(project, engine)
    if fonts:
        env["CRAFT_FONTS_DIR"] = str(fonts)
        if engine == "wordcraft":
            env["WORDCRAFT_WEB_HANS"] = "1"
        if engine == "gridcraft":
            # Grid reads the licensed LXGW face from shared APK assets before its UI starts.
            env["GRIDCRAFT_WEB_HANS"] = "0"

    build(project, engine, env)
    stage = project / "target/webstage"
    js, wasm = bind(project, engine, stage)
    if not args.no_opt:
        wasm = optimize(wasm, args.wasm_opt)
    assemble(project, engine, stage, js, wasm)

    if not args.no_install:
        run(sys.executable, ROOT / "native/craft/install-mobile-engine.py", engine)
        installed = ROOT / "app/src/main/assets" / ENGINE_ASSETS[engine] / "engine"
        bundle = next(installed.glob(f"{engine}-web*_bg.wasm"))
        verify(bundle, expect_translation(project, engine), engine)
        verify_dialog_catalog(project, bundle)
        # GridCraft draws CJK using the shared runtime fonts. Only engines with a
        # document-font crate embed this separate subset for PDF writing.
        if fonts and engine != "gridcraft":
            verify_fonts(bundle, engine)


if __name__ == "__main__":
    main()
