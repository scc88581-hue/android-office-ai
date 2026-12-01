window.benchWasm = {};
for (const method of ['instantiateStreaming', 'instantiate']) {
  const original = WebAssembly[method].bind(WebAssembly);
  WebAssembly[method] = async (...args) => {
    const start = performance.now();
    const result = await original(...args);
    const instance = result.instance || result;
    window.benchMemory = instance.exports?.memory;
    window.benchWasm[method] = {start, end:performance.now(), duration:performance.now()-start};
    return result;
  };
}
