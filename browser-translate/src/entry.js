/**
 * Entry point for the in-app browser's bilingual page translation.
 *
 * The DOM engine is Interline's `PageTranslator` (MIT, vendored as the
 * `interline` dependency). What this file owns is the WebView boundary: the
 * global Kotlin drives, the config it pushes in, and the callbacks that carry
 * answers back from the phone's own translation engine.
 *
 * Kotlin contract (see ui/browser/BrowserWebView.kt):
 *   window.InterlineTr.start('{"target":"简体中文",...}')   enable + configure
 *   window.InterlineTr.stop()                              remove every 译文
 *   window.InterlineTr.setDisplayMode('bilingual'|'translation'|'original')
 *   window.InterlineTr.state()                             'on' | 'off'
 *   window.InterlineTr.segDone(id, index, text) / seg / batchDone / batchError
 */

import { PageTranslator } from '@/dom/page-translation';
import { installViewportGate, preloadBand } from './viewport-gate.js';
import { deliverDone, deliverError, deliverSeg, deliverSegDone, dropAll, inFlight } from './transport.js';

const DISPLAY_MODES = ['bilingual', 'translation', 'original'];
const FALLBACK_ERROR_TEXT = 'Translation failed';

const DEFAULTS = {
  // 'auto' is Interline's AUTO sentinel; the app's own target language always wins.
  source: 'auto',
  scope: 'screen',
  target: 'zh-CN',
  displayMode: 'translation',
  bilingualStyle: 'blend',
  translationFont: 'inherit',
  paragraphInterleave: false,
  // Interline's richText mode asks the model to carry {{1}}-style placeholders
  // through the translation. A 1.8B on-device model drops or reorders them
  // often enough that plain text is the honest default; Kotlin turns it on for
  // a strong remote model.
  richText: false,
  // 通读全文 needs a whole-page overview from the model. Left off: the on-device
  // engine has no spare context for it, and contract.js answers '' anyway.
  pageContext: false,
  maxBatchItems: 1,
  flushDelayMs: 20,
  skipLanguages: [],
  errorText: FALLBACK_ERROR_TEXT,
};

function toOptions(raw) {
  const cfg = { ...DEFAULTS };
  if (raw) {
    try {
      Object.assign(cfg, typeof raw === 'string' ? JSON.parse(raw) : raw);
    } catch {
      // A malformed config string must not take translation down; the defaults
      // are a working configuration.
    }
  }
  if (!DISPLAY_MODES.includes(cfg.displayMode)) cfg.displayMode = 'translation';
  if (typeof cfg.target !== 'string' || !cfg.target) cfg.target = DEFAULTS.target;
  if (!Array.isArray(cfg.skipLanguages)) cfg.skipLanguages = [];
  const copy = typeof cfg.errorText === 'string' && cfg.errorText ? cfg.errorText : FALLBACK_ERROR_TEXT;
  cfg.errorText = () => copy;
  return cfg;
}

let translator = null;
let gate = null;
let generation = 0;
let configKey = null;
let paused = false;

/**
 * How far the observer pre-reads. Only above and below: the engine's own default grows the box on all
 * four sides, which on a phone pulls in the column hanging off the right edge of the screen and spends
 * a request on text nobody can read yet.
 */
function preloadMargin() {
  const band = preloadBand();
  return `${band.above}px 0px ${band.below}px 0px`;
}

const api = {
  /** Enable page translation with the app's current settings. */
  start(rawConfig) {
    const options = toOptions(rawConfig);
    const key = JSON.stringify({ ...options, errorText: undefined, displayMode: undefined, scope: undefined });
    if (translator && configKey === key) {
      paused = false;
      translator.setDisplayMode(options.displayMode);
      translator.setScope(options.scope);
      translator.resume();
      return 'on';
    }
    // Interline's own entrypoint does the same stop-then-start so a re-tap
    // re-applies the newest language/style without orphaning a live observer.
    api.stop();
    if (!document.body) return 'off';
    configKey = key;
    paused = false;
    generation++;
    translator = new PageTranslator(document.body, {
      ...options,
      rootMargin: options.rootMargin || preloadMargin(),
      pageContext: options.pageContext === true,
    });
    gate = installViewportGate(translator);
    translator.setScope(options.scope);
    translator.start();
    // The reader complained that text they had not reached yet was already translated, so a block
    // joins the request queue only once it is really painted on screen.
    return 'on';
  },

  pause() {
    paused = true;
    translator?.pause();
    return 'paused';
  },
  retryFailed() { translator?.retryFailed(); },

  stop() {
    generation++;
    gate?.stop();
    gate = null;
    translator?.stop();
    translator = null;
    dropAll('page translation stopped');
    return 'off';
  },

  setDisplayMode(mode) {
    if (translator && DISPLAY_MODES.includes(mode)) translator.setDisplayMode(mode);
    return translator ? mode : 'off';
  },

  state() {
    return translator ? 'on' : 'off';
  },

  // ---- Kotlin -> JS answers, one batch at a time (index is 1-based) ----
  seg(requestId, index, delta) {
    deliverSeg(String(requestId), Number(index), delta);
  },
  segDone(requestId, index, text) {
    deliverSegDone(String(requestId), Number(index), text);
  },
  batchDone(requestId) {
    deliverDone(String(requestId));
  },
  batchError(requestId, message) {
    deliverError(String(requestId), String(message ?? ''));
  },

  // Diagnostics for the status line and for on-device debugging.
  stats() {
    return JSON.stringify({
      on: translator !== null,
      paused,
      failed: translator?.failureCount() ?? 0,
      batchesInFlight: inFlight(),
      ...(gate?.counts?.() ?? {}),
    });
  },
};

// Kotlin re-injects this bundle on every navigation. The translator a previous
// evaluation started is only reachable through the api object it installed, so
// stop that one before publishing ours — otherwise a stale MutationObserver and
// its 译文 nodes would survive into this document.
const previous = window.InterlineTr;
if (previous && typeof previous.stop === 'function') {
  try {
    previous.stop();
  } catch {
    /* the outgoing document may already be torn down */
  }
}
window.InterlineTr = api;
window.addEventListener('online', () => { if (!paused) api.retryFailed(); });
