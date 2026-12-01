// The catalog describes actual cmap coverage. Only font filenames are fetched from the
// repository; neither document text nor the requested code points leave the WebView.
(() => {
  const base = new URL(document.currentScript?.dataset.fonts || "../../fonts/", document.baseURI);
  const installed = new Map(); // filename → installation sequence
  const resolved = new Set();
  const requestedAt = new Map();
  const lastDelivery = new Map();
  const waiting = new Set();
  const retry = new Map();
  const attempts = new Map();
  const scriptChecks = new Map();
  class FontTransferError extends Error {}
  let catalog, catalogRequest, bindings, running = false, timer;

  async function jsonAsset(name) {
    const response = await fetch(new URL(name, base));
    if (!response.ok) throw Error("Font catalog HTTP " + response.status);
    return response.json();
  }

  function readCoverage() {
    catalogRequest ??= jsonAsset("coverage.json").then(rows => catalog = rows)
      .catch(error => { catalogRequest = undefined; throw error; });
    return catalogRequest;
  }

  function covers(ranges, cp) {
    let lo = 0, hi = ranges.length / 2;
    while (lo < hi) {
      const mid = (lo + hi) >>> 1;
      if (ranges[2 * mid + 1] < cp) lo = mid + 1;
      else hi = mid;
    }
    return lo * 2 < ranges.length && ranges[lo * 2] <= cp;
  }

  const transfers = new Map();
  function install(face, url) {
    if (installed.has(face.file)) return Promise.resolve();
    if (!transfers.has(face.file)) {
      transfers.set(face.file, installOnce(face, url).finally(() => transfers.delete(face.file)));
    }
    return transfers.get(face.file);
  }
  async function installOnce(face, url) {
    if (installed.has(face.file)) return;
    const response = await fetch(url);
    if (!response.ok) throw new FontTransferError("Font HTTP " + response.status);
    const bytes = new Uint8Array(await response.arrayBuffer());
    bindings.craft_add_font(face.family, face.style, face.scripts.join(","), bytes);
    installed.set(face.file, installed.size + 1);
  }

  function scriptMatch(face, cp) {
    const aliases = {Hans: ["Hani"], Hant: ["Hani"], Kore: ["Hang"], Jpan: ["Hira", "Kana"],
      Zsye: ["Extended_Pictographic"], Zmth: ["Math"]};
    const ch = String.fromCodePoint(cp);
    for (const tag of face.scripts) {
      for (const name of aliases[tag] || [tag]) {
        if (!scriptChecks.has(name)) {
          try {
            const key = ["Extended_Pictographic", "Math"].includes(name) ? name : "Script=" + name;
            scriptChecks.set(name, new RegExp("\\p{" + key + "}", "u"));
          } catch (_) { scriptChecks.set(name, null); }
        }
        if (scriptChecks.get(name)?.test(ch)) return 1;
      }
    }
    return 0;
  }

  function schedule(delay = 32) {
    if (!bindings || running || timer !== undefined || !waiting.size) return;
    timer = setTimeout(() => { timer = undefined; void flush(); }, delay);
  }

  async function flush() {
    if (running) return;
    running = true;
    const batch = Array.from(waiting).slice(0, 512);
    batch.forEach(cp => waiting.delete(cp));
    const failed = new Set();
    let transferFailed = false;
    const scores = new Map();
    try {
      await readCoverage();
      for (const cp of batch) {
        const candidates = catalog.filter(f => covers(f.ranges, cp));
        const previous = requestedAt.get(cp) ?? 0;
        if (candidates.some(f => (installed.get(f.file) || 0) > previous)) {
          lastDelivery.set(cp, Date.now());
          resolved.add(cp);
          continue;
        }
        // A renderer can still report a cmap-covered glyph if its font has an unusable
        // outline or cannot shape this run. Skip faces that were installed before the miss.
        const remaining = candidates.filter(f => !installed.has(f.file));
        if (!remaining.length) { lastDelivery.delete(cp); resolved.add(cp); continue; }
        const choices = remaining.filter(f => f.style === "Regular");
        const scored = (choices.length ? choices : remaining).map(face => {
          if (!scores.has(face)) scores.set(face, batch.reduce((n, p) => n + Number(covers(face.ranges, p)), 0));
          return {face, match: scriptMatch(face, cp), count: scores.get(face)};
        }).sort((a, b) => b.match - a.match || b.count - a.count || a.face.bytes - b.face.bytes);
        for (const {face} of scored) {
          if (transferFailed) break;
          if (failed.has(face.file)) continue;
          try {
            await install(face, "/document-fonts/" + encodeURIComponent(face.file));
            lastDelivery.set(cp, Date.now());
            resolved.add(cp);
            break;
          } catch (error) {
            failed.add(face.file);
            if (error instanceof FontTransferError || error instanceof TypeError) transferFailed = true;
            console.warn("Document font unavailable:", face.file, error);
          }
        }
      }
    } catch (error) {
      console.warn("Cannot load document font catalog:", error);
    } finally {
      running = false;
      for (const cp of batch) {
        if (!resolved.has(cp)) {
          attempts.set(cp, (attempts.get(cp) || 0) + 1);
          retry.set(cp, Date.now() + 30_000);
        } else {
          retry.delete(cp);
          attempts.delete(cp);
          requestedAt.delete(cp);
        }
      }
      schedule();
      if ([...retry.keys()].some(cp => attempts.get(cp) < 2)) scheduleRetry();
    }
  }

  let retryTimer;
  function scheduleRetry() {
    if (retryTimer !== undefined) return;
    retryTimer = setTimeout(() => {
      retryTimer = undefined;
      for (const [cp, due] of retry) {
        if (due > Date.now() || attempts.get(cp) >= 2) continue;
        retry.delete(cp);
        waiting.add(cp);
      }
      schedule();
      if ([...retry.keys()].some(cp => attempts.get(cp) < 2)) scheduleRetry();
    }, 31_000);
  }

  window.addEventListener("online", () => {
    for (const cp of retry.keys()) waiting.add(cp);
    retry.clear();
    attempts.clear();
    schedule();
  });

  window.craftRequestTextFonts = text => {
    if (typeof text !== "string") return;
    for (const ch of text) {
      const cp = ch.codePointAt(0);
      if (lastDelivery.has(cp) && Date.now() - lastDelivery.get(cp) > 2000) {
        lastDelivery.delete(cp);
        resolved.delete(cp);
      }
      if (attempts.get(cp) >= 2 && Date.now() >= retry.get(cp)) retry.delete(cp);
      if (cp >= 0x20 && !resolved.has(cp) && !retry.has(cp) && !requestedAt.has(cp)) {
        requestedAt.set(cp, installed.size);
        waiting.add(cp);
      } else if (requestedAt.has(cp) && attempts.has(cp) && !retry.has(cp)) waiting.add(cp);
    }
    schedule();
  };

  // Used only for newly inserted Office runs with an empty script font slot.
  const pendingFamilies = new Map();
  const failedFamilies = new Set();
  window.craftRequestFontFamily = family => {
    if (!bindings || !family || pendingFamilies.has(family)) return;
    const load = readCoverage().then(() => {
      const face = catalog.find(f => f.family === family && f.style === "Regular");
      if (!face) throw Error("Font missing from document catalog: " + family);
      return install(face, "/document-fonts/" + encodeURIComponent(face.file));
    }).then(() => failedFamilies.delete(family)).catch(e => {
      failedFamilies.add(family);
      console.warn("Document font unavailable:", family, e);
    })
      .finally(() => pendingFamilies.delete(family));
    pendingFamilies.set(family, load);
  };
  window.craftWaitForWritingFonts = async () => {
    for (const family of failedFamilies) window.craftRequestFontFamily(family);
    await Promise.all([...pendingFamilies.values()]);
    // The serializer checks fonts still used in the document. A failed transfer for text
    // already removed must not block saving.
  };
  window.craftFontFamilyFor = text => {
    if (!catalog || !text) return null;
    const points = Array.from(new Set(Array.from(text, ch => ch.codePointAt(0))));
    const choices = catalog.filter(f => f.style === "Regular" && points.every(cp => covers(f.ranges, cp)));
    const cp = points.find(p => p > 127) ?? points[0];
    choices.sort((a, b) => scriptMatch(b, cp) - scriptMatch(a, cp) ||
      Number(installed.has(b.file)) - Number(installed.has(a.file)) || a.bytes - b.bytes);
    return choices[0]?.family ?? null;
  };
  window.craftPrepareDocumentFonts = () => {
    void readCoverage().catch(error => console.warn("Font coverage unavailable:", error));
  };

  async function loadPdfInterfaceFonts() {
    const tag = new URLSearchParams(location.search).get("lang") || "en";
    const language = tag.toLowerCase().split(/[-_]/)[0];
    const scripts = {
      zh: ["Hans", "Jpan"], ja: ["Jpan"], ko: ["Hang", "Kore"],
      ar: ["Arab"], fa: ["Arab"], ckb: ["Arab"], he: ["Hebr"],
      th: ["Thai"], hi: ["Deva"], te: ["Telu"]
    }[language];
    if (!scripts) return;
    await readCoverage();
    // Extended document-only faces are still requested by actual missing glyphs.
    const faces = catalog.filter(face => !face.repo && face.scripts.some(s => scripts.includes(s)));
    for (const face of faces) {
      try { await install(face, "/document-fonts/" + encodeURIComponent(face.file)); }
      catch (error) { console.warn("PDF interface font unavailable:", face.file, error); }
    }
  }

  window.craftSharedFonts = async (api, engine) => {
    if (typeof api?.craft_add_font !== "function") return;
    bindings = api;
    if (engine === "wordcraft") {
      await readCoverage().catch(error => console.warn("Font coverage unavailable:", error));
    }
    try {
      if (engine === "pdfcraft") {
        // Optional UI font downloads must never delay opening a local PDF.
        void loadPdfInterfaceFonts().catch(error => console.warn("PDF font catalog unavailable:", error));
      } else {
        const {faces} = await jsonAsset("manifest.json");
        for (const face of faces.filter(f => f.engines.includes(engine))) {
          await install(face, new URL(face.file, base));
        }
      }
    } finally { schedule(); }
  };
})();
