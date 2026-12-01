'use strict';
window.benchId = crypto.randomUUID();
window.benchState = {phase:'browser'};
let frame, engine, loadStarted, openStarted;
window.benchLoad = name => {
  frame?.remove();
  engine = name;
  frame = document.createElement('iframe');
  frame.allow = 'clipboard-write';
  loadStarted = performance.now();
  window.benchState = {phase:'loading',engine,hostId:window.benchId};
  frame.src = name === 'gridcraft' ? '../gridcraft/engine/index.html?host=parent&webgl&chrome=none' : `../craft/${name}/engine/index.html?host=parent&webgl&chrome=none`;
  document.body.appendChild(frame);
};
window.addEventListener('message', async e => {
  if (e.origin !== location.origin || e.source !== frame?.contentWindow) return;
  if (e.data?.type === `${engine}:failed`) { window.benchState.error=e.data.error; return; }
  if (e.data?.type !== `${engine}:ready`) return;
  window.benchState.bridgeReadyMs = performance.now()-loadStarted;
  // PDF posts its bridge-ready message before the WebRunner starts. Wait for canvas backing size.
  for(let i=0;i<600;i++) {
    const canvas=frame.contentDocument.querySelector('canvas');
    if(canvas && canvas.height > 300 && canvas.width > 300) break;
    await new Promise(r=>setTimeout(r,16));
  }
  await new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r)));
  window.benchState.engineReadyMs=performance.now()-loadStarted;
  window.benchState.phase='engine';
});
window.benchOpen = async name => {
  openStarted = performance.now();
  window.benchState.phase='opening';
  const bytes=await (await fetch(`/fixture/${name}`,{cache:'no-store'})).arrayBuffer();
  window.benchState.fileFetchMs=performance.now()-openStarted;
  frame.contentWindow.postMessage({type:`${engine}:open`,name,bytes},location.origin,[bytes]);
};
window.benchDocumentReady = () => {
  window.benchState.documentReadyMs=performance.now()-openStarted;
  window.benchState.phase='document';
};
window.benchMetrics = () => ({...window.benchState, hostId:window.benchId,
  wasm:frame?.contentWindow.benchWasm,
  wasmLinearMiB:frame?.contentWindow.benchMemory?.buffer.byteLength/1048576,
  resources:frame?.contentWindow.performance.getEntriesByType('resource').filter(r=>r.name.endsWith('.wasm')||r.name.endsWith('.js')).map(r=>({name:r.name.split('/').pop(),duration:r.duration,bytes:r.decodedBodySize}))
});
window.benchUnload = () => {frame?.remove();frame=null;window.benchState={phase:'browser',hostId:window.benchId};};
requestAnimationFrame(()=>requestAnimationFrame(()=>console.log('BENCH_BROWSER_READY')));
