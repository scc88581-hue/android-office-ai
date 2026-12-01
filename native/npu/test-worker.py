"""Test the production pipe worker on a device, separately from the app UID test."""
import argparse
import struct
import subprocess
import zipfile
import io
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument('--serial', required=True)
parser.add_argument('--system-namespace', action='store_true', help='Use /data/local/tests/system linker rules, like an installed executable')
args = parser.parse_args()
adb = ['adb', '-s', args.serial]
remote = '/data/local/tests/system/epub-geniex-worker-010' if args.system_namespace else '/data/local/tmp/epub-geniex-worker-010'
package = Path('outputs/npu-probe/worker-package')
package.mkdir(exist_ok=True)
with zipfile.ZipFile('app/build/outputs/apk/release/app-release.apk') as apk:
    (package / 'libgeniex_worker.so').write_bytes(apk.read('lib/arm64-v8a/libgeniex_worker.so'))
    with zipfile.ZipFile(io.BytesIO(apk.read('assets/npu/runtime.zip'))) as runtime:
        for name in runtime.namelist():
            assert '/' not in name
            (package / name).write_bytes(runtime.read(name))
subprocess.run(adb + ['shell', 'mkdir', '-p', remote], check=True)
subprocess.run(adb + ['push', str(package) + '/.', remote + '/'], check=True)
subprocess.run(adb + ['shell', 'chmod', '755', remote + '/libgeniex_worker.so'], check=True)

def string(value):
    raw = value.encode('utf-8')
    return struct.pack('>I', len(raw)) + raw

def request(reasoning, prompt):
    roles = [('user', prompt)] if reasoning else [('system', '你是翻译引擎。只输出译文，不要解释，不要复述原文，不要加格式标记。'), ('user', prompt)]
    return b'G' + bytes([int(reasoning)]) + struct.pack('>II', 64, len(roles)) + b''.join(string(r) + string(t) for r, t in roles)

for kind, name, context, reasoning, prompts in [
    ('translation', 'Hy-MT2-1.8B-Q4_K_M.gguf', 4096, False, ['将以下文本翻译为简体中文，注意**只需要输出翻译后的结果，不要额外解释**：\n\nHello world.', '将以下文本翻译为简体中文，注意**只需要输出翻译后的结果，不要额外解释**：\n\nGood morning.']),
    ('inference', 'LFM3-1.7B-Q4_K_M.gguf', 8192, True, ['Reply with exactly the word OK.', 'Reply with exactly the word YES.']),
]:
    model = f'/sdcard/Android/data/com.tools123.epubreader/files/models/{kind}/{name}'
    request_file = Path('outputs/npu-probe/worker-request.bin')
    request_file.write_bytes(b''.join(request(reasoning, p) for p in prompts) + b'Q')
    subprocess.run(adb + ['push', str(request_file), remote + '/worker-request.bin'], check=True)
    command = f'cd {remote} && LD_LIBRARY_PATH=. ADSP_LIBRARY_PATH=. NO_COLOR=1 timeout 150 ./libgeniex_worker.so {model} {context} <worker-request.bin 2>worker-{kind}.log'
    run = subprocess.run(adb + ['exec-out', command], capture_output=True, timeout=180)
    data = run.stdout
    Path(f'outputs/npu-probe/worker-{kind}.bin').write_bytes(data)
    assert run.returncode == 0, (run.returncode, data[:500], run.stderr)
    offset = 0
    answers = []
    streamed = bytearray()
    while offset < len(data):
        event = chr(data[offset]); length = struct.unpack_from('>I', data, offset + 1)[0]
        offset += 5
        value = data[offset:offset + length]; offset += length
        assert event in 'RTD', (event, value)
        if event == 'T': streamed.extend(value)
        if event == 'D':
            text = value.decode('utf-8')
            assert text.strip() and streamed, (text, streamed)
            assert streamed.decode('utf-8') == text, (streamed, text)
            answers.append(text.strip()); streamed.clear()
    assert len(answers) == 2, answers
    if reasoning: assert answers == ['OK', 'YES'], answers
    else: assert '世界' in answers[0] and any(x in answers[1] for x in ['早', '上午']), answers
    print(kind, 'PASS', answers)
