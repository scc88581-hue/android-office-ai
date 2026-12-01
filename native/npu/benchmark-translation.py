"""Same SDK/model/parameters on CPU, GPU, NPU. One warmup + three measured runs."""
import argparse,json,re,shlex,statistics,subprocess,time
from pathlib import Path
p=argparse.ArgumentParser();p.add_argument('--serial',required=True);args=p.parse_args()
out=Path('outputs/npu-probe/translation-benchmark');out.mkdir(parents=True,exist_ok=True)
remote='/data/local/tmp/epub-geniex-probe'
model='/sdcard/Android/data/com.tools123.epubreader/files/models/translation/Hy-MT2-1.8B-Q4_K_M.gguf'
def adb(*parts):
    return subprocess.check_output(['adb','-s',args.serial,*parts],text=True,encoding='utf-8',errors='replace').strip()
def thermal():
    battery=adb('shell','dumpsys battery');status=adb('shell','dumpsys thermalservice')
    return {'battery_c':int(re.search(r'temperature: (\d+)',battery)[1])/10,'thermal_status':int(re.search(r'Thermal Status: (\d+)',status)[1])}
cases={
 'short':'The train leaves at eight tomorrow morning. Please bring your passport and arrive at the station twenty minutes early.',
 'paragraph':'''When Anna returned to the village, the old library was still standing beside the river. Its windows were dark, but a small notice on the door said that it would open again on Monday. She remembered spending entire afternoons there as a child, reading stories about distant countries while her grandfather repaired the fishing boats outside. Now the river was quieter, and many of the shops had closed. Yet someone had planted fresh flowers along the narrow path. Anna put down her suitcase and smiled. Perhaps coming home did not mean returning to the past; perhaps it meant helping the people who remained build something new.''',
}
for name,source in cases.items():
    path=out/(name+'.txt');path.write_text(source,encoding='utf-8');adb('push',str(path),remote+'/'+name+'.txt')
metadata={'serial':args.serial,'soc':adb('shell','getprop ro.soc.model'),'model':model,'model_sha256':adb('shell','sha256sum',model).split()[0], 'sdk':'GenieX 0.10.0','threads':4,'context':4096,'batch':64,'temperature':0,'seed':1,'max_tokens':768,'usb_powered':True,'results':[]}
# Reverse ordering between cases to reduce a consistent last-backend thermal advantage.
for case,backends in [('short',['cpu','gpu','npu']),('paragraph',['npu','gpu','cpu'])]:
    for backend in backends:
        before=thermal();label=f'{case}-{backend}';print('START',label,before,flush=True)
        command=f'cd {remote} && '+shlex.join(['env','LD_LIBRARY_PATH=.','ADSP_LIBRARY_PATH=.','NO_COLOR=1','timeout','300','./translation-bench',backend,model,case+'.txt'])
        run=subprocess.run(['adb','-s',args.serial,'shell',command],capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=315)
        log=run.stdout+'\n'+run.stderr;(out/(label+'.log')).write_text(log,encoding='utf-8')
        samples=[json.loads(x) for x in re.findall(r'^BENCH (.+)$',log,re.M)]
        texts=[bytes.fromhex(x).decode('utf-8',errors='replace') for x in re.findall(r'^TEXT_HEX ([0-9a-f]*)$',log,re.M)]
        result={'case':case,'backend':backend,'exit':run.returncode,'before':before,'after':thermal(),'samples':samples,'texts':texts}
        if run.returncode==0 and len(samples)==4:
            result['median']={key:statistics.median(x[key] for x in samples[1:]) for key in ['load_ms','first_callback_ms','total_ms','ttft_ms','prefill_tps','decode_tps','prompt_tokens','generated_tokens']}
            result['complete']=all(x['stop'] not in ['length','context_length'] for x in samples) and all(texts)
        metadata['results'].append(result);(out/'results.json').write_text(json.dumps(metadata,ensure_ascii=False,indent=2),encoding='utf-8')
        print('RESULT',label,json.dumps(result.get('median',{'error':run.returncode})),flush=True)
        time.sleep(10)
print('Saved',out/'results.json',flush=True)
