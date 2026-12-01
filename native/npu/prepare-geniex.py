"""Fetch pinned official Android libraries for the standalone probe (not the APK)."""
import hashlib
from pathlib import Path
import urllib.request
import zipfile

root = Path('outputs/npu-probe')
root.mkdir(parents=True, exist_ok=True)
aar = root / 'geniex.aar'
expected = '3a40def4890fe4991d3547acf8bcfa9f1be491ad7790a1cb5d26bbecb2dde69b'
if not aar.exists():
    urllib.request.urlretrieve('https://repo.maven.apache.org/maven2/com/qualcomm/qti/geniex-android/0.10.0/geniex-android-0.10.0.aar', aar)
with aar.open('rb') as stream:
    assert hashlib.file_digest(stream, 'sha256').hexdigest() == expected, 'AAR checksum mismatch'
urllib.request.urlretrieve('https://raw.githubusercontent.com/qualcomm/GenieX/v0.10.0/sdk/include/geniex.h', root / 'geniex.h')
dest = root / 'geniex-libs'
dest.mkdir(exist_ok=True)
with zipfile.ZipFile(aar) as archive:
    for entry in archive.namelist():
        name = Path(entry).name
        if entry.startswith('jni/arm64-v8a/') and name.endswith('.so') and (
            name == 'libgeniex.so' or any(part in name for part in ('geniex_plugin_llama', 'ggml', 'llama', 'mtmd', 'libomp'))
        ):
            (dest / name).write_bytes(archive.read(entry))
print(f'Prepared official GenieX 0.10.0 libraries at {dest}')
