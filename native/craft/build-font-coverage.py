"""Rebuild the on-demand catalog from the OFL font files, without bundling the fonts."""
from pathlib import Path
from itertools import groupby
import argparse
import hashlib
import json
import subprocess
import shutil
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from urllib.parse import quote
from urllib.request import Request, urlopen
from time import sleep

from fontTools.ttLib import TTFont
from fontTools.unicodedata import script

root = Path(__file__).resolve().parents[2]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--site-dir", type=Path, help="also stage an HTTPS /fonts/ directory in an empty output folder")
options = parser.parse_args()
if options.site_dir and options.site_dir.exists() and any(options.site_dir.iterdir()):
    parser.error("--site-dir must be empty")
source = root / "craft_proj/.craft-fonts/craft-fonts-main"
assets = root / "app/src/main/assets/craft/fonts"
faces = []
def coverage(points):
    ranges = []
    for _, group in groupby(enumerate(points), lambda pair: pair[1] - pair[0]):
        run = [cp for _, cp in group]
        ranges.extend((run[0], run[-1]))
    return ranges

for manifest in ("manifest.txt", "simplified-chinese-manifest.txt"):
    for line in (source / "fonts" / manifest).read_text(encoding="utf8").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        family, style, path, scripts, license_id, license_path, sha, _ = [v.strip() for v in line.split("|")]
        if family == "Craft CJK Subset":  # generated locally and compiled into the relevant engines
            continue
        font = source / path
        assert hashlib.sha256(font.read_bytes()).hexdigest() == sha
        with TTFont(font) as data:
            points = sorted(cp for cp, name in data.getBestCmap().items() if data.getGlyphID(name))
        faces.append(dict(family=family, style=style, file=font.name, scripts=scripts.split(","),
                          sha256=sha, upstream=path, upstreamLicense=license_path, license=license_id,
                          licenseFile=f"licenses/{font.name}.OFL.txt",
                          licenseSha256=hashlib.sha256((source/license_path).read_bytes()).hexdigest(),
                          bytes=font.stat().st_size, ranges=coverage(points)))

# Additional open fonts live on the same static server. Pin the repository and verify
# the git blob as well as the SHA-256 incorporated into the Android release.
pin = "5026800714d07231937d92eb4cceabf06e05d74e"
cache = root / ".tmp/font-origin"
def upstream(path, blob):
    dest = cache / path
    for attempt in range(3):
        try:
            if dest.exists():
                data = dest.read_bytes()
            else:
                url = f"https://raw.githubusercontent.com/google/fonts/{pin}/{quote(path)}"
                with urlopen(Request(url, headers={"User-Agent": "NibFox-Font-Packager"}), timeout=45) as r:
                    data = r.read()
            if hashlib.sha1(f"blob {len(data)}\0".encode() + data).hexdigest() != blob:
                raise ValueError(f"Git blob mismatch for {path}")
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(data)
            return dest
        except OSError:
            if attempt == 2: raise
            sleep(1 + attempt)

def extra(row):
    path, blob, license_blob = row
    directory, filename = path.rsplit("/", 1)
    license_path = directory + "/OFL.txt"
    local = upstream(path, blob)
    license_file = upstream(license_path, license_blob)
    with TTFont(local) as data:
        family = data["name"].getBestFamilyName()
        points = sorted(cp for cp, name in data.getBestCmap().items() if data.getGlyphID(name))
    counts = Counter(script(chr(cp)) for cp in points)
    stem = filename.split("[")[0].split("-")[0].removesuffix(".ttf")
    scripts = {"NotoSansSC":["Hans"], "NotoSansTC":["Hant"], "NotoSansHK":["Hant"],
               "NotoSansJP":["Jpan"], "NotoSansKR":["Hang"], "NotoEmoji":["Zsye"],
               "NotoMusic":["Zsym"], "NotoSansMath":["Zmth"], "NotoSans":["Latn","Grek","Cyrl"]}.get(stem)
    if scripts is None:
        primary = next((s for s, n in counts.most_common() if s not in ("Zyyy","Zinh","Latn")), "Zsym")
        scripts = [primary]
    public = stem + "-Regular.ttf"
    return dict(family=family, style="Regular", file=public, scripts=scripts, repo="google",
                sha256=hashlib.sha256(local.read_bytes()).hexdigest(), upstream=path,
                upstreamLicense=license_path, license="OFL-1.1",licenseFile=f"licenses/{public}.OFL.txt",
                licenseSha256=hashlib.sha256(license_file.read_bytes()).hexdigest(),
                bytes=local.stat().st_size, ranges=coverage(points))

names = {f["family"] for f in faces}
files = {f["file"] for f in faces}
rows = json.loads(Path(__file__).with_name("google-font-sources.json").read_text())
with ThreadPoolExecutor(max_workers=8) as pool:
    for f in pool.map(extra, rows):
        if f["family"] not in names and f["file"] not in files:
            faces.append(f)
            names.add(f["family"])
            files.add(f["file"])

# These two OFL faces include rare supplementary-plane Han characters that the regional
# Noto faces omit. Only their coverage ranges ship on Android.
deb_name = "fonts-hanazono_20170904-3_all.deb"
deb = cache / deb_name
if not deb.exists():
    with urlopen("https://archive.ubuntu.com/ubuntu/pool/universe/f/fonts-hanazono/" + deb_name, timeout=90) as r:
        deb.write_bytes(r.read())
if hashlib.sha256(deb.read_bytes()).hexdigest() != "f4a0287e489d6fadc498432fc59e6b95c770e7b18f271c7eec1016609fd68f83":
    raise ValueError("Invalid Hanazono package")
subprocess.run(["tar", "-xf", deb.name, "data.tar.zst"], cwd=cache, check=True)
subprocess.run(["tar", "-xf", "data.tar.zst", "./usr/share/fonts/truetype/hanazono",
                "./usr/share/doc/fonts-hanazono/copyright"], cwd=cache, check=True)
notice = cache / "usr/share/doc/fonts-hanazono/copyright"
for path in sorted((cache / "usr/share/fonts/truetype/hanazono").glob("HanaMin*.ttf")):
    with TTFont(path) as data:
        points = sorted(cp for cp, name in data.getBestCmap().items() if data.getGlyphID(name))
        family = data["name"].getBestFamilyName()
    faces.append(dict(family=family, style="Regular", file=path.name, scripts=["Hani"],
                      repo="hanazono", upstream=path.relative_to(cache).as_posix(),
                      upstreamLicense=notice.relative_to(cache).as_posix(), license="OFL-1.1",
                      sha256=hashlib.sha256(path.read_bytes()).hexdigest(),
                      licenseFile=f"licenses/{path.name}.OFL.txt",
                      licenseSha256=hashlib.sha256(notice.read_bytes()).hexdigest(),
                      bytes=path.stat().st_size, ranges=coverage(points)))

(assets / "coverage.json").write_text(json.dumps(faces, separators=(",", ":")) + "\n", encoding="utf8")
if options.site_dir:
    dest = options.site_dir
    (dest / "licenses").mkdir(parents=True, exist_ok=True)
    public = []
    for f in faces:
        folder = cache if f.get("repo") else source
        shutil.copyfile(folder / f["upstream"], dest / f["file"])
        shutil.copyfile(folder / f["upstreamLicense"], dest / f["licenseFile"])
        public.append({k: v for k, v in f.items() if k not in ("bytes", "ranges")})
    for name, entries in [("catalog-v2.json", public), ("manifest.json", [f for f in public if "repo" not in f])]:
        (dest / name).write_text(json.dumps({"origin": "https://www.nibfox.com/fonts/", "fonts": entries},
                                           separators=(",", ":")) + "\n", encoding="utf8")
