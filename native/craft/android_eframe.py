"""Use a project-local eframe override for the two touch focus workarounds in our pinned fork."""
import hashlib
import io
import json
import re
import subprocess
import tomllib
import zipfile
from pathlib import Path


def touch_focus_override(project: Path, cargo: str, env: dict) -> str:
    packages = tomllib.loads((project / "Cargo.lock").read_text(encoding="utf-8"))["package"]
    source = next(p["source"] for p in packages if p["name"] == "eframe")
    match = re.fullmatch(r"git\+(https://github.com/storytold/egui\.git)\?rev=[0-9a-f]+#([0-9a-f]{40})", source)
    if not match:
        raise ValueError(f"Review the eframe Android touch patch for {source}")
    url, revision = match.groups()
    patch = Path(__file__).with_name("eframe-android-ime.patch")
    digest = hashlib.sha256(patch.read_bytes() + Path(__file__).read_bytes()).hexdigest()[:16]
    root = project / "target" / "android-eframe" / f"{revision[:12]}-{digest}"
    crate = root / "crates" / "eframe"
    if not (root / ".ready").is_file():
        home = Path(env.get("CARGO_HOME", Path.home() / ".cargo"))
        checkouts = home / "git" / "checkouts"
        def checkout():
            for path in checkouts.glob(f"egui-*/{revision[:7]}*"):
                head = subprocess.run(["git", "rev-parse", "HEAD"], cwd=path, capture_output=True, text=True)
                if head.returncode == 0 and head.stdout.strip() == revision:
                    return path
            return None
        upstream = checkout()
        if upstream is None:
            subprocess.run([cargo, "fetch", "--locked", "--target", "wasm32-unknown-unknown"], cwd=project, env=env, check=True)
            upstream = checkout()
        if upstream is None:
            raise RuntimeError(f"Cannot find pinned eframe checkout {revision} under {checkouts}")
        # Extract the committed files, never modify Cargo's shared checkout. Keep Rust dependency
        # identities identical to the lockfile even though the override itself is a local path.
        archive = subprocess.check_output(["git", "archive", "--format=zip", revision, "Cargo.toml", "crates/eframe", "LICENSE-APACHE", "LICENSE-MIT"], cwd=upstream)
        root.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(io.BytesIO(archive)) as zipped:
            zipped.extractall(root)
        manifest = root / "Cargo.toml"
        contents = manifest.read_text(encoding="utf-8")
        contents = re.sub(r"(?ms)^members = \[.*?^\]", 'members = ["crates/eframe"]', contents, count=1)
        contents = re.sub(r'path = "crates/[\w-]+"', f'git = "{url}", rev = "{revision}"', contents)
        manifest.write_text(contents, encoding="utf-8")
        package = crate / "Cargo.toml"
        package.write_text(package.read_text(encoding="utf-8").replace("[package]", '[package]\nworkspace = "../.."', 1), encoding="utf-8")
        events = crate / "src/web/events.rs"
        # Run outside repository discovery so git apply does not skip the archive as a
        # subdirectory of the Android repository.
        subprocess.run(["git", "apply", "--no-index", "--recount", "--whitespace=nowarn", str(patch)], cwd=root,
                       env={**env, "GIT_CEILING_DIRECTORIES": str(root.parent)}, check=True)
        if "fn native_ime_host()" not in events.read_text(encoding="utf-8"):
            raise RuntimeError("eframe touch patch did not apply to the extracted source")
        (root / ".ready").touch()
    # paths overrides preserve Cargo.lock, and only this WASM build sees the override.
    return "paths=[" + json.dumps(crate.as_posix()) + "]"
