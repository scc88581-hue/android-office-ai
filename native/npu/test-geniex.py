"""Independent-process NPU/CPU comparison and forced failure recovery on the test phone.

Requires the official GenieX 0.10.0 Android AAR libraries and geniex-probe already
deployed to /data/local/tmp/epub-geniex-probe. Never changes or restarts the app.
"""
import argparse
import json
from pathlib import Path
import re
import shlex
import subprocess

parser = argparse.ArgumentParser()
parser.add_argument('--serial', required=True)
parser.add_argument('--output', default='outputs/npu-probe')
args = parser.parse_args()
out = Path(args.output)
out.mkdir(parents=True, exist_ok=True)

def adb(*parts):
    return subprocess.check_output(['adb', '-s', args.serial, *parts], text=True, encoding='utf-8').strip()

soc = adb('shell', 'getprop', 'ro.soc.model')
assert soc == 'SM8950', f'This experiment is scoped to the test phone, found {soc}'
root = '/sdcard/Android/data/com.tools123.epubreader/files/models/'
models = {'hy': root+'translation/Hy-MT2-1.8B-Q4_K_M.gguf',
          'lfm': root+'inference/LFM3-1.7B-Q4_K_M.gguf'}

def run(label, backend, model, prompt=None, unavailable=False):
    env = ['LD_LIBRARY_PATH=.', 'ADSP_LIBRARY_PATH=.', 'NO_COLOR=1']
    if unavailable:
        env.append('GENIEX_PROBE_DEVICE=HTP_UNAVAILABLE_TEST')
    command = ['env', *env, 'timeout', '90', './geniex-probe', backend, models[model]]
    if prompt:
        command.append(prompt)
    remote = 'cd /data/local/tmp/epub-geniex-probe && ' + shlex.join(command)
    completed = subprocess.run(['adb', '-s', args.serial, 'shell', remote], text=True,
                               encoding='utf-8', stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=100)
    (out / f'{label}.log').write_text(completed.stdout, encoding='utf-8')
    match = re.search(r'RESULT=(.*?)\nPROFILE', completed.stdout, re.S)
    result = {'label': label, 'backend': backend, 'exit': completed.returncode,
              'text': match.group(1).strip() if match else None}
    print(json.dumps(result, ensure_ascii=False), flush=True)
    return result

results = []
for model, prompt in [('hy', None), ('lfm', 'Reply with exactly the word OK.')]:
    npu = run(model+'-npu', 'npu', model, prompt)
    results.append(npu)
    cpu = run(model+'-cpu', 'cpu', model, prompt)
    results.append(cpu)
    assert cpu['exit']==0 and cpu['text'], f'CPU baseline failed: {cpu}'
    if npu['exit'] != 0:
        print(f'{model}: NPU failed, CPU recovery succeeded', flush=True)

failed = run('forced-npu-failure', 'npu', 'hy', unavailable=True)
results.append(failed)
assert failed['exit'] != 0, 'Invalid NPU device must not silently run on CPU'
recovered = run('forced-cpu-recovery', 'cpu', 'hy')
results.append(recovered)
cpu_baseline = next(r for r in results if r['label']=='hy-cpu')['text']
assert recovered['exit']==0 and recovered['text']==cpu_baseline, recovered
(out/'geniex-results.json').write_text(json.dumps({'soc': soc, 'results': results}, ensure_ascii=False, indent=2), encoding='utf-8')
print('PASS independent CPU recovery after explicit NPU failure; see per-model results')
