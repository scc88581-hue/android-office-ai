'use strict';
(() => {
  const frame = document.getElementById('reader');
  const params = new URLSearchParams(location.search);
  let ready;
  const engineReady = new Promise(resolve => { ready = resolve; });
  window.gridCraftEngineInstance = crypto.randomUUID();
  window.addEventListener('message', event => {
    if (event.origin !== location.origin || event.source !== frame.contentWindow) return;
    if (event.data?.type === 'gridcraft:failed') console.error('EPUB_GRID_FAILED', event.data.error);
    if (event.data?.type === 'gridcraft:ready') ready();
  });
  // Native code serializes opens. Keep the instantiated WASM; transfer only new file bytes.
  window.openGridCraftDocument = async (documentPath, name) => {
    try {
      const url = new URL(documentPath, location.href);
      if (url.origin !== location.origin || !url.pathname.startsWith('/document/')) throw Error('Invalid document route');
      const response = await fetch(url, {cache:'no-store'});
      if (!response.ok) throw Error(`Read failed: ${response.status}`);
      const bytes = await response.arrayBuffer();
      if (bytes.byteLength > 256 * 1024 * 1024) throw Error('Workbook exceeds 256 MB limit');
      await engineReady;
      frame.contentWindow.postMessage({type:'gridcraft:open',name:name || 'Workbook.xlsx',bytes}, location.origin, [bytes]);
    } catch (e) { console.error('EPUB_GRID_FAILED', String(e)); }
  };
  const lang = params.get('lang');
  frame.src = 'engine/index.html?host=parent&chrome=none&webgl' + (lang ? '&lang=' + encodeURIComponent(lang) : '');
  window.openGridCraftDocument(params.get('document') || '', params.get('name'));
})();
