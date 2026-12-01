/**
 * Asks whether a paragraph is actually painted where the reader can see it right now.
 *
 * The DOM engine already only queues blocks the IntersectionObserver reports as intersecting, but an
 * intersection says two boxes overlap: it says nothing about a block that sits sideways off the
 * screen, sits under an ancestor that clips it with `overflow: hidden` or a scroll container it has
 * scrolled past, or is laid out but not painted (`opacity: 0`, zero height, `content-visibility:
 * hidden`). Those were the blocks the reader saw translated before they were needed.
 *
 * Everything here stays on the app side of the vendored engine: the engine decides *what* to ask
 * about, this decides *when* it is worth asking.
 */

/** How far above and below the screen a block may already be queued, in CSS pixels. */
const PRELOAD_ABOVE = 0;
const PRELOAD_BELOW = 0;

/** A box thinner than this in either axis is a rule or a spacer, not text to read. */
const MIN_PAINTED_SIDE = 1;

/**
 * @returns true when `el` is on screen (or within the preload band) and actually painted.
 */
export function isPainted(el, band, wholePage = false) {
  if (!el || !el.isConnected || document.visibilityState === "hidden") return false;
  const box = el.getBoundingClientRect();
  if (box.width < MIN_PAINTED_SIDE || box.height < MIN_PAINTED_SIDE) return false;

  if (!paintedByStyle(el)) return false;
  if (wholePage) return true;

  // A block inside a clipped ancestor only counts while it is inside that ancestor's box. This is
  // the list that has been scrolled past inside a `overflow: auto` panel.
  let left = box.left;
  let top = box.top;
  let right = box.right;
  let bottom = box.bottom;
  for (let node = el.parentElement; node; node = node.parentElement) {
    // Root scrolling clips to the viewport, not its scrolled DOM rectangle.
    // html { height:100%; overflow:auto } has a negative bottom after scrolling.
    if (node === document.documentElement || node === document.scrollingElement) continue;
    const style = getComputedStyle(node);
    if (!clipsOverflow(style)) continue;
    const edge = node.getBoundingClientRect();
    left = Math.max(left, edge.left);
    top = Math.max(top, edge.top);
    right = Math.min(right, edge.right);
    bottom = Math.min(bottom, edge.bottom);
    if (right - left < MIN_PAINTED_SIDE || bottom - top < MIN_PAINTED_SIDE) return false;
  }

  const view = viewportBand(band);
  return right > view.left && left < view.right && bottom > view.top && top < view.bottom;
}

/** `checkVisibility` covers display, visibility, opacity and content-visibility in one call. */
function paintedByStyle(el) {
  if (typeof el.checkVisibility === 'function') {
    return el.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true, checkVisibilityStyle: true });
  }
  for (let node = el; node && node.nodeType === 1; node = node.parentElement) {
    const style = getComputedStyle(node);
    if (style.display === 'none' || style.visibility === 'hidden' || style.contentVisibility === 'hidden') return false;
    if (Number.parseFloat(style.opacity) === 0) return false;
    if (style.clipPath && style.clipPath !== 'none') return false;
  }
  return true;
}

function clipsOverflow(style) {
  if (style.contain === 'paint' || style.contain.includes('paint')) return true;
  return style.overflowX !== 'visible' || style.overflowY !== 'visible';
}

function viewportBand(band) {
  const width = window.innerWidth || document.documentElement.clientWidth || 0;
  const height = window.innerHeight || document.documentElement.clientHeight || 0;
  const above = band?.above ?? Math.round(height * PRELOAD_ABOVE);
  const below = band?.below ?? Math.round(height * PRELOAD_BELOW);
  // Nothing reaches sideways: a column off to the right of a phone screen is not what the reader is
  // about to look at, and translating it costs the same as translating a paragraph below the fold.
  return { left: 0, right: width, top: -above, bottom: height + below };
}

/** No speculative prefetch: model time belongs to text currently on screen. */
export function preloadBand() {
  const height = window.innerHeight || document.documentElement.clientHeight || 0;
  return { above: Math.round(height * PRELOAD_ABOVE), below: Math.round(height * PRELOAD_BELOW) };
}

/** How often a deferred block is re-tested, and how many per pass. */
const SWEEP_MS = 250;
const SWEEP_CAP = 30;

/**
 * Wraps one translator instance so a block only enters the request queue once it is visible and
 * painted, and re-tests the blocks that were put off when they may have become visible.
 *
 * @returns an object with `stop()` (undo the wrapping) and `counts()` (what it is holding), or null
 *          when the engine shape does not allow it - a missing seam falls back to the engine's own
 *          behaviour rather than switching translation off.
 */
export function installViewportGate(translator) {
  if (!translator || typeof translator.enqueue !== 'function' || !translator.unitsById || !translator.nearby) {
    return null;
  }
  const deferred = new Set();
  let band = preloadBand();
  let passed = 0;
  let swept = 0;
  // Bound once, before the own property below shadows the engine's method, so the original path is
  // still reachable however deep it sits in the class chain.
  const base = translator.enqueue.bind(translator);

  translator.enqueue = (unit) => {
    if (!unit || !unit.element) return;
    if (!isPainted(unit.element, band, translator.wholePage)) {
      deferred.add(unit.id);
      wake();
      return;
    }
    deferred.delete(unit.id);
    passed++;
    base(unit);
  };

  // Revalidate at dispatch: CSS visibility and the viewport may change while a model is busy.
  const originalFlush = translator.flush.bind(translator);
  translator.flush = () => {
    for (const [id, unit] of translator.pending) {
      if (!isPainted(unit.element, band, translator.wholePage)) {
        translator.pending.delete(id);
        deferred.add(id);
      }
    }
    originalFlush();
  };

  const retest = () => {
    if (deferred.size === 0) return 0;
    let checked = 0;
    for (const id of [...deferred]) {
      deferred.delete(id);
      const unit = translator.unitsById.get(id);
      if (!unit || !unit.element?.isConnected) {
        deferred.delete(id);
      } else if (isPainted(unit.element, band, translator.wholePage)) {
        deferred.delete(id);
        swept++;
        // The observer already reported this block once and will not report it again while it stays
        // intersecting, so the re-test has to put it back on the visible list itself.
        translator.nearby.add(id);
        base(unit);
      } else {
        deferred.add(id); // Rotate the queue so hidden first entries cannot starve later reveals.
      }
      if (++checked >= SWEEP_CAP) break;
    }
    return checked;
  };

  const schedule = typeof window.requestIdleCallback === 'function'
    ? (run) => window.requestIdleCallback(run, { timeout: SWEEP_MS })
    : (run) => setTimeout(run, SWEEP_MS);
  const cancel = typeof window.cancelIdleCallback === 'function'
    ? (handle) => window.cancelIdleCallback(handle)
    : (handle) => clearTimeout(handle);

  let idle = null;
  let remaining = 0;
  let stopped = false;
  const pump = () => {
    idle = null;
    if (stopped || document.visibilityState === 'hidden') { remaining = 0; return; }
    remaining -= retest();
    if (remaining > 0 && deferred.size > 0) idle = schedule(pump);
  };
  // A finite sweep only after an event; never spin an idle callback while the page is still.
  function wake() {
    if (stopped || deferred.size === 0 || document.visibilityState === 'hidden') return;
    remaining = Math.max(remaining, deferred.size);
    if (idle === null) idle = schedule(pump);
  }
  const changes = new MutationObserver(wake);
  changes.observe(document.documentElement, { attributes: true, subtree: true, attributeFilter: ['class', 'style', 'hidden', 'aria-hidden'] });
  document.addEventListener('scroll', wake, { capture: true, passive: true });
  document.addEventListener('visibilitychange', wake);

  // A reveal that comes from a CSS transition or animation leaves no DOM record for the engine's
  // mutation observer, so those two events are the only chance to re-test the block that just faded
  // in. They are filtered to the deferred set, so an animated page costs nothing extra.
  const onReveal = (event) => {
    const target = event.target;
    if (!(target instanceof Element) || deferred.size === 0) return;
    for (const id of [...deferred]) {
      const unit = translator.unitsById.get(id);
      if (!unit?.element) continue;
      if (unit.element === target || unit.element.contains(target) || target.contains(unit.element)) {
        wake();
        return;
      }
    }
  };
  document.addEventListener('transitionend', onReveal, true);
  document.addEventListener('animationend', onReveal, true);

  // A rotation or a split-screen resize changes both the viewport and the preload band.
  const onResize = () => {
    band = preloadBand();
    wake();
  };
  window.addEventListener('resize', onResize);

  return {
    stop() {
      stopped = true;
      changes.disconnect();
      document.removeEventListener('scroll', wake, true);
      document.removeEventListener('visibilitychange', wake);
      if (idle !== null) cancel(idle);
      document.removeEventListener('transitionend', onReveal, true);
      document.removeEventListener('animationend', onReveal, true);
      window.removeEventListener('resize', onResize);
      deferred.clear();
      delete translator.enqueue;
      delete translator.flush;
    },
    /** What the gate is holding, for the status line and for checking this on a phone. */
    counts() {
      return { gateHeld: deferred.size, gatePassed: passed, gateSwept: swept };
    },
  };
}
