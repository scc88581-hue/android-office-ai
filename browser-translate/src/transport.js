/**
 * WebView transport.
 *
 * Interline's page translator asks for a batch through an extension Port
 * (`browser.runtime.connect({ name: 'aie-omt-stream' })`) and the answer comes
 * from a translation service running in the extension's background worker.
 * There is no background worker inside our WebView, so this module keeps the
 * client contract — same `streamBatchTranslate(meta, items, handlers, id)`
 * signature, same 1-based `onSeg` / `onSegDone` messages, same
 * `{ done, cancel() }` handle — and moves the actual translating into the app:
 *
 *   JS  -> window.Tools123Bridge.requestBatch(requestId, itemsJson, contextJson)
 *   JS  <- window.InterlineTr.segDone(requestId, index, text) / .batchDone(...) / .batchError(...)
 *
 * The answer arrives from Kotlin through `evaluateJavascript`, so requests are
 * tracked in a registry instead of on a live connection. An idle watchdog and
 * a hard deadline release the page queue even when a native callback is lost.
 */

const BRIDGE = 'Tools123Bridge';
const IDLE_MS = 120_000;
const DEADLINE_MS = 245_000;

/** requestId -> { onSeg, onSegDone, resolve, reject, settled } */
const pending = new Map();
// Bounded, document/session-only cache; never persists page text to disk.
const completed = new Map();
let seq = 0;

function bridgeOrNull() {
  const candidate = typeof window === 'undefined' ? null : window[BRIDGE];
  return candidate && typeof candidate.requestBatch === 'function' ? candidate : null;
}

function settle(requestId, how, payload) {
  const record = pending.get(requestId);
  if (!record || record.settled) return;
  clearTimeout(record.idleTimer);
  clearTimeout(record.deadlineTimer);
  record.settled = true;
  pending.delete(requestId);
  if (how === 'resolve') record.resolve();
  else record.reject(new Error(payload || 'translation failed'));
}

/**
 * Starts one batch translation. Never throws synchronously: a missing bridge
 * returns a handle whose `done` rejects, which is how the caller treats a
 * mid-batch disconnect in the original client too.
 */
export function streamBatchTranslate(meta, items, handlers, requestId = `b${++seq}`) {
  let resolve;
  let reject;
  const done = new Promise((res, rej) => {
    resolve = res;
    reject = rej;
  });
  const record = {
    onSeg: handlers.onSeg,
    onSegDone: handlers.onSegDone,
    resolve,
    reject,
    settled: false,
    key: JSON.stringify([meta?.source, meta?.target, meta?.context, items]),
    answers: new Map(),
    count: items?.length || 0,
  };
  pending.set(requestId, record);
  const expire = () => {
    if (pending.get(requestId) !== record) return;
    settle(requestId, 'reject', '翻译超时，请重试');
    try { bridgeOrNull()?.cancelBatch?.(requestId); } catch { /* detached bridge */ }
  };
  record.touch = () => {
    clearTimeout(record.idleTimer);
    record.idleTimer = setTimeout(expire, IDLE_MS);
  };
  record.touch();
  record.deadlineTimer = setTimeout(expire, DEADLINE_MS);

  const cached = completed.get(record.key);
  if (cached) {
    completed.delete(record.key);
    completed.set(record.key, cached);
    queueMicrotask(() => {
      if (pending.get(requestId) !== record) return;
      cached.forEach((text, index) => deliverSegDone(requestId, index, text));
      deliverDone(requestId);
    });
    return { done, cancel() { settle(requestId, 'resolve'); } };
  }
  const bridge = bridgeOrNull();
  if (!bridge) {
    settle(requestId, 'reject', `window.${BRIDGE} is not available`);
    return { done, cancel() {} };
  }

  const context = meta && meta.context ? meta.context : {};
  const envelope = {
    title: context.title || null,
    host: context.domain || null,
    count: Array.isArray(items) ? items.length : 0,
  };

  try {
    bridge.requestBatch(requestId, JSON.stringify(items || []), JSON.stringify(envelope));
  } catch (e) {
    settle(requestId, 'reject', (e && e.message) || String(e));
  }

  return {
    done,
    cancel() {
      if (pending.get(requestId) === record && !record.settled) {
        settle(requestId, 'resolve'); // cancel is a normal end, matching the extension client
      }
      if (typeof bridge.cancelBatch === 'function') {
        try {
          bridge.cancelBatch(requestId);
        } catch {
          /* page is going away; Kotlin drops the batch with the page */
        }
      }
    },
  };
}

/** Every unit of a batch arrived. */
export function deliverSegDone(requestId, index, text) {
  const record = pending.get(requestId);
  if (!record || record.settled) return;
  record.touch();
  if (!Number.isInteger(index) || index < 1 || index > record.count || !String(text ?? '').trim() || record.answers.has(index)) return;
  record.answers.set(index, String(text));
  if (typeof record.onSegDone === 'function') record.onSegDone(index, String(text ?? ''));
}

/** A streamed chunk for one unit (progressive display). */
export function deliverSeg(requestId, index, delta) {
  const record = pending.get(requestId);
  if (!record || record.settled) return;
  if (String(delta ?? '').length) record.touch();
  // Streaming updates keep the watchdog alive; only complete segments touch the DOM.
}

export function deliverDone(requestId) {
  const record = pending.get(requestId);
  if (record && record.count > 0 && record.answers.size === record.count && record.key.length < 8192) {
    completed.set(record.key, record.answers);
    while (completed.size > 256) completed.delete(completed.keys().next().value);
  }
  settle(requestId, 'resolve');
}

export function deliverError(requestId, message) {
  settle(requestId, 'reject', message);
}

/**
 * A page change or stop() invalidates everything still in flight.
 *
 * Kotlin is told as well: a batch nobody is waiting for would otherwise keep the
 * phone's model busy translating words that no longer have anywhere to be put down.
 */
export function dropAll(reason) {
  completed.clear();
  const bridge = bridgeOrNull();
  for (const requestId of [...pending.keys()]) {
    settle(requestId, 'reject', reason);
    if (!bridge || typeof bridge.cancelBatch !== 'function') continue;
    try {
      bridge.cancelBatch(requestId);
    } catch {
      /* the page is going away; Kotlin drops the batch with it */
    }
  }
}

export function inFlight() {
  return pending.size;
}
