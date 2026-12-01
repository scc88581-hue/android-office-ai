import { defineConfig } from 'vite';
import path from 'node:path';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
// The dependency is pinned to an exact commit in package.json; this resolves to
// node_modules/interline/src, whose modules import each other through '@'.
const interline = path.join(path.dirname(require.resolve('interline/package.json')), 'src');

export default defineConfig({
  plugins: [{
    name: 'phone-translation-queue',
    enforce: 'pre',
    transform(code, id) {
      if (id.replaceAll('\\', '/').endsWith('/dom/page-translation.ts')) {
        const marker = 'const MAX_PAGE_BATCHES = 2;';
        if (!code.includes(marker)) throw new Error('Review Interline concurrency after dependency update');
        const failedGloss = /      setError\(\s*ensureGlossNode\([\s\S]*?\),\s*message\s*\);/;
        if (!failedGloss.test(code)) throw new Error('Review Interline failed-segment handling');
        return ("import { prepareTranslationLayout, restoreTranslationLayout } from '" + path.resolve('src/mobile-layout.js').replaceAll('\\', '/') + "';\n" + code).replace(marker, 'const MAX_PAGE_BATCHES = 1;')
          .replace('if (entry.isIntersecting) {', 'if (this.wholePage || entry.isIntersecting) {')
          .replace('      this.io.observe(unit.element);', '      this.io.observe(unit.element);\n      if (this.wholePage) { this.nearby.add(unit.id); this.enqueue(unit); }')
          .replace('    this.active = false;\n    this.epoch++;', '    this.active = false;\n    restoreTranslationLayout();\n    this.epoch++;')
          .replace('    // One display-mode neutralize around the whole batch:', '    /* No pending nodes: retain original text until a complete answer arrives.\n    // One display-mode neutralize around the whole batch:')
          .replace('    await this.translateBatch(survivors, epoch);', '    */\n    for (const unit of survivors) this.modeById.set(unit.id, this.chooseMode(unit));\n    await this.translateBatch(survivors, epoch);')
          .replace('    const p = this.payload(unit);\n    const node', '    const p = this.payload(unit);\n    if (!isUnchanged(translated, p.text, unit.text)) prepareTranslationLayout(unit.element);\n    const node')
          .replace('  private active = false;', `  private active = false;
  private paused = false;
  wholePage = false;
  setScope(scope: string): void {
    this.wholePage = scope === 'page';
    if (this.wholePage) {
      for (const unit of this.unitsById.values()) {
        if (this.modeById.has(unit.id)) continue;
        this.nearby.add(unit.id);
        this.enqueue(unit);
      }
    }
    this.flush();
  }
  private readonly failedUnits = new Set<string>();
  pause(): void {
    this.paused = true;
    this.inflight.forEach(h => h.cancel());
  }
  resume(): void {
    this.paused = false;
    setTimeout(() => { if (this.active && !this.paused) { this.retryFailed(); this.flush(); } }, 0);
  }
  retryFailed(): void {
    if (this.paused) return;
    for (const id of this.failedUnits) {
      const unit = this.unitsById.get(id);
      if (!unit || !unit.element.isConnected) continue;
      this.io?.observe(unit.element);
      this.nearby.add(id);
      this.enqueue(unit);
    }
    this.failedUnits.clear();
  }
  failureCount(): number { return this.failedUnits.size; }`)
          .replace('    const epoch = this.epoch;\n    while (this.processingBatches', '    if (this.paused) return;\n    const epoch = this.epoch;\n    while (this.processingBatches')
          .replace(failedGloss, '      this.failedUnits.add(unit.id);');
      }
      if (id.replaceAll('\\', '/').endsWith('/dom/inject/styles.ts')) {
        return ("import { MOBILE_LAYOUT_CSS } from '" + path.resolve('src/mobile-layout.js').replaceAll('\\', '/') + "';\n" + code)
          .replace('const CSS = `', 'const CSS = `${MOBILE_LAYOUT_CSS}')
          .replace('const gloss = `[${DATA_OMNI.translated}]`;', 'const gloss = `[${DATA_OMNI.translated}][${DATA_OMNI.state}="done"]`;')
          .replace("modeRules('original', gloss,", "modeRules('original', `[${DATA_OMNI.translated}]`,")
          // Plain-text translation cannot preserve the positions of embedded links.
          // Retain mixed interactive source content instead of creating invisible links.
          .replace('const src = `[${DATA_OMNI.walked}]:has(${gloss})`;', 'const src = `[${DATA_OMNI.walked}]:not(:has(a, button, input, select, textarea, [role="button"])):has(${gloss})`;');
      }
      if (id.replaceAll('\\', '/').endsWith('/dom/visibility.ts')) {
        return code.replace("if (cs.display === 'none') return true;", "if (cs.display === 'none' || cs.contentVisibility === 'hidden' || Number.parseFloat(cs.opacity) === 0) return true;");
      }
    },
  }],
  resolve: {
    // Order matters: the two service seams Interline uses to reach its extension
    // background worker are replaced before the general '@' alias applies.
    alias: [
      { find: /^@\/services\/stream\/batch-client$/, replacement: path.resolve('src/transport.js') },
      { find: /^@\/services\/translation\/contract$/, replacement: path.resolve('src/contract.js') },
      { find: /^@\//, replacement: `${interline}/` },
    ],
  },
  build: {
    // Android System WebView on minSdk 31 devices is well past Chrome 100.
    target: 'chrome100',
    minify: 'esbuild',
    cssCodeSplit: false,
    lib: {
      entry: path.resolve('src/entry.js'),
      // The entry has no exports: it publishes window.InterlineTr itself, and the
      // bundle is loaded as a plain script string by Kotlin (evaluateJavascript).
      // This name only satisfies Vite's iife requirement.
      name: 'InterlineBundle',
      formats: ['iife'],
      fileName: () => 'interline-translate.js',
    },
    // Written straight into the app's assets so the APK ships the built bundle
    // the same way it ships the cross-compiled native library.
    outDir: path.resolve('../app/src/main/assets'),
    emptyOutDir: false,
    reportCompressedSize: true,
  },
});
