'use strict';
(() => {
  const frame = document.getElementById('reader');
  // A single IME owner: keep the engine viewport/scale fixed and pan only when
  // its native input caret would be covered. The canvas toolbar stays under IME.
  let keyboardHeight = 0, keyboardPan = 0, keyboardFrame = 0;
  let wordScrollOwnsViewport = false;
  const positionKeyboard = () => {
    keyboardFrame = 0;
    const doc = frame.contentDocument;
    const stage = doc && doc.querySelector('[id$="craft-stage"]');
    if (!stage) return;
    const input = doc.activeElement;
    const typing = input && /^(INPUT|TEXTAREA)$/.test(input.tagName) && stage.contains(input);
    if (!keyboardHeight || !typing || frame.classList.contains('engine-modal') || frame.classList.contains('word-table-editor')) {
      keyboardPan = 0;
      stage.style.removeProperty('transform');
      return;
    }
    if (wordScrollOwnsViewport) return;
    const available = Math.max(48, frame.clientHeight - keyboardHeight);
    const caret = input.offsetTop + Math.min(input.offsetHeight || 18, 28);
    // offsetTop is in the untransformed stage: never feed translated DOM bounds
    // back into this calculation (that alternates between two positions).
    keyboardPan = Math.max(0, Math.min(keyboardHeight,
      Math.max(keyboardPan, caret - available + 96), Math.max(0, caret - 24)));
    const transform = keyboardPan ? `translateY(-${keyboardPan}px)` : '';
    if (stage.style.transform !== transform) stage.style.transform = transform;
  };
  const scheduleKeyboard = () => {
    if (!keyboardFrame) keyboardFrame = requestAnimationFrame(positionKeyboard);
  };
  let nativeOverlap = 0;
  const syncKeyboard = () => {
    // Some WebViews resize only the visual viewport. Android and Chromium
    // describe the same occlusion, so use the larger measurement once.
    const viewport = window.visualViewport;
    const visualOverlap = viewport && Math.abs(viewport.scale - 1) < 0.01
      ? Math.max(0, document.documentElement.clientHeight - viewport.height - viewport.offsetTop) : 0;
    const next = Math.max(nativeOverlap, visualOverlap);
    if (next !== keyboardHeight) wordScrollOwnsViewport = false;
    keyboardHeight = next;
    document.documentElement.style.setProperty('--ime-overlap', keyboardHeight + 'px');
    document.documentElement.classList.toggle('keyboard-open', keyboardHeight > 0);
    scheduleKeyboard();
  };
  window.craftKeyboard = (height, layoutHeight) => {
    // The outer WebView may already have been resized by Compose. Keep the
    // editor's layout breakpoint independent of the visible area for controls.
    if (Number.isFinite(layoutHeight) && layoutHeight > 0) window.craftLayoutHeight = layoutHeight;
    nativeOverlap = Math.max(0, Number(height) || 0);
    syncKeyboard();
  };
  window.visualViewport?.addEventListener('resize', syncKeyboard);
  window.visualViewport?.addEventListener('scroll', syncKeyboard);
  let keyboardObserver;
  frame.addEventListener('load', () => {
    keyboardObserver?.disconnect();
    const doc = frame.contentDocument;
    if (!doc) return;
    keyboardPan = 0;
    wordScrollOwnsViewport = false;
    frame.classList.remove('word-table-editor');
    if (engine === 'wordcraft') {
      let origin;
      doc.addEventListener('touchstart', event => {
        const finger = event.touches[0];
        origin = event.touches.length === 1 && event.target.tagName === 'CANVAS'
          ? [finger.clientX, finger.clientY] : null;
      }, {passive: true});
      doc.addEventListener('touchmove', event => {
        const finger = event.touches[0];
        if (origin && finger && Math.abs(finger.clientY - origin[1]) > Math.max(8, Math.abs(finger.clientX - origin[0]))) {
          wordScrollOwnsViewport = true;
        }
      }, {passive: true});
      const resume = () => {
        wordScrollOwnsViewport = false;
        scheduleKeyboard();
      };
      const finishTouch = event => {
        if (event.touches.length) return;
        origin = null;
        resume();
      };
      doc.addEventListener('touchend', finishTouch, {passive: true, capture: true});
      doc.addEventListener('touchcancel', finishTouch, {passive: true, capture: true});
      for (const event of ['beforeinput', 'compositionstart', 'keydown', 'focusin']) {
        doc.addEventListener(event, resume);
      }
    }
    keyboardObserver = new MutationObserver(scheduleKeyboard);
    keyboardObserver.observe(doc.documentElement, {subtree:true, childList:true, attributes:true, attributeFilter:['style']});
    doc.addEventListener('focusin', scheduleKeyboard);
    doc.addEventListener('focusout', scheduleKeyboard);
    scheduleKeyboard();
  });
  const params = new URLSearchParams(location.search);
  const engine = params.get('engine');
  const paths = {gridcraft:'../gridcraft/engine/', wordcraft:'wordcraft/engine/', deckcraft:'deckcraft/engine/', pdfcraft:'pdfcraft/engine/'};
  if (!Object.hasOwn(paths, engine)) { console.error('EPUB_CRAFT_FAILED Invalid engine'); return; }

  const post = value => { try { window.CraftNative?.postMessage(JSON.stringify(value)); } catch (e) { console.error('EPUB_CRAFT_FAILED', e); } };
  const sendNative = value => {
    const raw = JSON.stringify(value);
    if (!window.CraftNative) return;
    // Bounded packets avoid IPC transaction limits for exported document bytes.
    for (let offset = 0; offset < raw.length; offset += 49152) {
      CraftNative.postMessage(JSON.stringify({id:value.id, offset, end:offset+49152>=raw.length, chunk:raw.slice(offset,offset+49152)}));
    }
  };

  // ---- native menu bridge -------------------------------------------------
  const menuPending = new Map();
  const menuRequest = (action, payload = {}, options = {}) => new Promise((resolve, reject) => {
    if (!window.CraftNative) { reject(new Error('原生桥接不可用')); return; }
    const id = crypto.randomUUID();
    const entry = {resolve, reject, onPartial: options.onPartial, onThink: options.onThink, timer: 0};
    const timeout = options.timeout === undefined ? 60000 : options.timeout;
    if (timeout > 0) entry.timer = setTimeout(() => {
      menuPending.delete(id);
      reject(new Error('请求超时'));
    }, timeout);
    menuPending.set(id, entry);
    try {
      window.CraftNative.postMessage(JSON.stringify({event: 'menu', id, action, params: payload}));
    } catch (e) {
      if (entry.timer) clearTimeout(entry.timer);
      menuPending.delete(id);
      reject(e);
    }
  });
  window.craftMenuReply = (id, payload) => {
    const key = String(id);
    const entry = menuPending.get(key);
    if (!entry) return;
    menuPending.delete(key);
    if (entry.timer) clearTimeout(entry.timer);
    if (payload && payload.ok) { entry.resolve(payload.data || {}); return; }
    const error = new Error((payload && payload.error) || ((payload && payload.canceled) ? '__canceled__' : '操作失败'));
    error.canceled = !!(payload && payload.canceled);
    error.saved = !!(payload && payload.saved);
    entry.reject(error);
  };
  window.craftMenuAi = (id, text) => {
    const entry = menuPending.get(String(id));
    if (entry?.onPartial) entry.onPartial(String(text ?? ''));
  };
  window.craftMenuAiThink = (id, text) => {
    const entry = menuPending.get(String(id));
    if (entry?.onThink) entry.onThink(String(text ?? ''));
  };

  // ---- menu panel ---------------------------------------------------------
  const labels = {
    toc: '目录', search: '搜索', ai: 'AI',
    searchHint: '搜索文中内容', noResults: '没有匹配结果', tocEmpty: '此文档没有目录',
    aiHistory: '历史会话', aiNew: '新建会话', aiPlaceholder: '关于这本书，你想问什么？',
    aiNoSessions: '暂无历史会话', aiDelete: '删除', aiSelect: '多选', aiSelectCancel: '取消多选',
    aiConfirmDelete: '再次点击确认删除', aiStopDesc: '停止生成', aiSendDesc: '发送',
    aiThinking: '思考过程', aiThinkingNow: '正在思考…',
    aiCanceled: '已停止生成', aiFailed: '回答失败，请重试', aiEmpty: '加载中…',
    aiReplaced: '已改写 {n} 处原文',
    aiLocalUnsupported: '本地模型不支持文档总结与 AI 编辑，请在模型管理中配置在线模型',
    aiNoModel: '尚未配置对话模型，请在模型管理中配置',
    aiCopy: '复制',
    aiInsert: '写入当前单元格',
    aiInserting: '正在写入…',
    aiInserted: '已写入当前单元格',
    aiOpenCopy: '打开 AI 版本《{t}》',
  };
  let suggestions = [];
  let promptContext = "";
  let promptRequest = 0;
  const $ = id => document.getElementById(id);
  const menuBtn = $('menu-btn');
  const menuLayer = $('menu-layer');
  const menuSheet = $('menu-sheet');
  const tabsEl = $('menu-tabs');
  const panes = {toc: $('pane-toc'), search: $('pane-search'), ai: $('pane-ai')};
  const tocList = $('toc-list');
  const searchInput = $('search-input');
  const searchGo = $('search-go');
  const searchList = $('search-list');
  const toastEl = $('menu-toast');
  const aiMessages = $('ai-messages');
  const aiInput = $('ai-input');
  const aiSend = $('ai-send');
  const aiSendIcon = $('ai-send-icon');
  const aiStopIcon = $('ai-stop-icon');
  const aiError = $('ai-error');
  const aiHistory = $('ai-history');
  const histList = $('hist-list');
  const histTitle = $('hist-title');
  const histSelectBtn = $('hist-select');
  const histCloseBtn = $('hist-close');
  const histFoot = $('hist-foot');
  const histDeleteBtn = $('hist-delete');

  const TABS = ['toc', 'search', 'ai'];
  const tabButtons = {};
  TABS.forEach(key => {
    const button = document.createElement('button');
    button.className = 'tab';
    button.addEventListener('click', () => selectTab(key));
    tabsEl.appendChild(button);
    tabButtons[key] = button;
  });

  let openState = false;
  let activeTab = 'toc';
  const loaded = {toc: false, ai: false};
  let toastTimer = 0;
  let jumpBusy = false;
  let searchBusy = false;

  function toast(message) {
    if (!message) return;
    toastEl.textContent = message;
    toastEl.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { toastEl.hidden = true; }, 3200);
  }

  function setEmpty(list, text, error) {
    list.innerHTML = '';
    const div = document.createElement('div');
    div.className = 'empty' + (error ? ' error' : '');
    div.textContent = text;
    list.appendChild(div);
  }

  function applyLabels() {
    TABS.forEach(key => { tabButtons[key].textContent = labels[key]; });
    searchInput.placeholder = labels.searchHint;
    searchInput.setAttribute('aria-label', labels.searchHint);
    searchGo.textContent = labels.search;
    if (!aiDisabled) {
      aiInput.placeholder = labels.aiPlaceholder;
      aiInput.setAttribute('aria-label', labels.aiPlaceholder);
      aiSend.disabled = false;
    }
    aiSend.setAttribute('aria-label', aiDisabled ? labels.aiNoModel : (aiBusy ? labels.aiStopDesc : labels.aiSendDesc));
    $('ai-history-label').textContent = labels.aiHistory;
    $('ai-new-label').textContent = labels.aiNew;
    if (!aiBusy) renderSendIcon();
  }

  function openMenu() {
    if (openState) return;
    openState = true;
    menuLayer.hidden = false;
    post({event: 'menuState', open: true});
    selectTab(activeTab);
  }

  function closeMenu() {
    if (!openState) return;
    openState = false;
    menuLayer.hidden = true;
    aiHistory.hidden = true;
    if (aiBusy) stopAi();
    post({event: 'menuState', open: false});
  }

  function selectTab(key) {
    activeTab = key;
    TABS.forEach(k => {
      tabButtons[k].classList.toggle('active', k === key);
      panes[k].hidden = k !== key;
    });
    if (key === 'toc' && !loaded.toc) loadToc();
    if (key === 'ai') {
      autosizeInput();
      ensureAi();
    }
    if (key === 'search') searchInput.focus();
  }

  async function runJump(jump) {
    if (!jump || jumpBusy) return;
    jumpBusy = true;
    try {
      await menuRequest('jump', {jump}, {timeout: 45000});
      closeMenu();
    } catch (e) {
      toast(e.message || '跳转失败');
    } finally {
      jumpBusy = false;
    }
  }

  function renderRow(list, title, meta, depth, onPick) {
    const row = document.createElement('button');
    row.className = 'row';
    if (depth) row.style.paddingLeft = (16 + Math.min(depth, 8) * 14) + 'px';
    const head = document.createElement('div');
    head.className = 'title';
    head.textContent = title;
    row.appendChild(head);
    if (meta) {
      const sub = document.createElement('div');
      sub.className = 'meta';
      sub.textContent = meta;
      row.appendChild(sub);
    }
    row.addEventListener('click', onPick);
    list.appendChild(row);
  }

  async function loadToc() {
    loaded.toc = true;
    setEmpty(tocList, labels.aiEmpty);
    try {
      const data = await menuRequest('toc');
      tocList.innerHTML = '';
      const items = data.items || [];
      if (!items.length) { setEmpty(tocList, labels.tocEmpty); return; }
      items.forEach(item => renderRow(tocList, item.title || '', item.meta || '', item.depth || 0, () => runJump(item.jump)));
    } catch (e) {
      setEmpty(tocList, e.message || labels.aiFailed, true);
    }
  }

  async function doSearch() {
    const text = searchInput.value.trim();
    if (!text || searchBusy) return;
    searchBusy = true;
    searchGo.disabled = true;
    setEmpty(searchList, labels.aiEmpty);
    try {
      const data = await menuRequest('search', {text});
      searchList.innerHTML = '';
      const items = data.items || [];
      if (!items.length) { setEmpty(searchList, labels.noResults); return; }
      items.forEach(item => renderRow(searchList, item.title || '', item.meta || '', 0, () => runJump(item.jump)));
    } catch (e) {
      setEmpty(searchList, e.message || labels.aiFailed, true);
    } finally {
      searchBusy = false;
      searchGo.disabled = false;
    }
  }

  searchGo.addEventListener('click', doSearch);
  searchInput.addEventListener('keydown', event => {
    if (event.key === 'Enter') { event.preventDefault(); doSearch(); }
  });

  // ---- AI -----------------------------------------------------------------
  let aiSession = null;
  let aiSessions = [];
  let aiLoaded = false;
  let aiDisabled = false;
  let aiBusy = false;
  let aiAskId = null;
  let histSelecting = false;
  let histSelected = new Set();
  let histConfirm = false;

  function renderSendIcon() {
    // SVGElement has no `hidden` IDL property; setting style works in every engine.
    aiSendIcon.style.display = aiBusy ? 'none' : '';
    aiStopIcon.style.display = aiBusy ? '' : 'none';
  }

  function showAiError(message) {
    aiError.textContent = message || '';
    aiError.hidden = !message;
  }

  // Local models can neither call tools nor summarize a document, so the AI pane stays closed
  // instead of accepting a question that can only fail.
  function showAiUnavailable(message) {
    aiDisabled = true;
    aiMessages.innerHTML = '';
    setEmpty(aiMessages, message);
    aiInput.value = '';
    aiInput.disabled = true;
    aiInput.placeholder = message;
    aiSend.disabled = true;
    showAiError('');
  }

  function scrollAi() { aiMessages.scrollTop = aiMessages.scrollHeight; }

  function addBubble(role, text, streaming = false) {
    const row = document.createElement('div');
    row.className = 'msg ' + (role === 'user' ? 'me' : 'ai');
    const bubble = document.createElement('div');
    bubble.className = 'bubble' + (streaming ? ' streaming' : '');
    bubble.textContent = text;
    row.appendChild(bubble);
    aiMessages.appendChild(row);
    scrollAi();
    return bubble;
  }

  // PDF answers aren't just chat: the model calls document tools itself (rewrite_text /
  // insert_page), and the app applies them before the answer arrives, so bubbles carry no buttons.
  function renderSuggestions() {
    aiMessages.innerHTML = '';
    if (!suggestions.length) return;
    const wrap = document.createElement('div');
    wrap.className = 'suggestions';
    const prompts = promptContext ? [...suggestions, promptContext] : suggestions;
    prompts.forEach(prompt => {
      const button = document.createElement('button');
      button.className = 'suggestion';
      const text = document.createElement('span');
      text.textContent = prompt;
      const chevron = document.createElement('span');
      chevron.className = 'chev';
      chevron.textContent = '›';
      button.appendChild(text);
      button.appendChild(chevron);
      button.addEventListener('click', () => aiAsk(prompt));
      wrap.appendChild(button);
    });
    aiMessages.appendChild(wrap);
  }

  function renderTurns(turns) {
    aiMessages.innerHTML = '';
    if (!turns.length) { renderSuggestions(); refreshPromptContext(); return; }
    turns.forEach(turn => {
      const bubble = addBubble(turn.role === 'user' ? 'user' : 'assistant', turn.text || '');
      if (turn.role === 'assistant' && turn.text) { addCopyButton(bubble); addInsertButton(bubble); }
    });
  }

  function addCopyButton(bubble) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'ai-copy';
    button.textContent = labels.aiCopy;
    button.addEventListener('click', () => menuRequest('ai.copy', {text: bubble.textContent})
      .catch(error => showAiError(error.message)));
    bubble.parentElement.appendChild(button);
  }

  // Spreadsheet answers can be written straight into the selected cell. The engine's `text`
  // command applies cell.set to the active cell in edit mode; nothing is saved until the user
  // saves the workbook, so this is easy to undo or discard.
  function addInsertButton(bubble) {
    if (engine !== 'gridcraft') return;
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'ai-insert';
    button.textContent = labels.aiInsert;
    button.addEventListener('click', async () => {
      if (button.disabled) return;
      button.disabled = true;
      const original = button.textContent;
      button.textContent = labels.aiInserting;
      try {
        await menuRequest('ai.insert', {text: bubble.textContent}, {timeout: 0});
        button.textContent = labels.aiInserted;
        toast(labels.aiInserted);
      } catch (error) {
        showAiError(error.message);
        button.disabled = false;
        button.textContent = original;
      }
    });
    bubble.parentElement.appendChild(button);
  }

  // The rebuilt AI version carries its book id so the reader can jump straight into it. Rebuilding
  // again updates that same document, and the source file stays untouched underneath.
  function addOpenCopy(bubble, info) {
    if (!info || !info.bookId) return;
    const button = document.createElement('button');
    button.className = 'ai-open';
    button.textContent = labels.aiOpenCopy.replace('{t}', info.title || '');
    button.addEventListener('click', () => {
      button.disabled = true;
      menuRequest('ai.openBook', {bookId: info.bookId}, {timeout: 0}).catch(() => { button.disabled = false; });
    });
    bubble.closest('.msg')?.insertAdjacentElement('afterend', button);
    scrollAi();
  }

  function refreshPromptContext() {
    const request = ++promptRequest;
    menuRequest('ai.prompt', {}, {timeout: 5000}).then(data => {
      if (request !== promptRequest) return;
      promptContext = data.prompt || '';
      if (aiMessages.querySelector('.suggestions')) renderSuggestions();
    }).catch(() => {
      if (request === promptRequest && promptContext) {
        promptContext = '';
        if (aiMessages.querySelector('.suggestions')) renderSuggestions();
      }
    });
  }

  async function aiOpen(id) {
    aiSession = id;
    showAiError('');
    try {
      const data = await menuRequest('ai.open', {sessionId: id}, {timeout: 30000});
      if (aiSession === id) renderTurns(data.turns || []);
    } catch (e) {
      if (aiSession !== id) return;
      aiMessages.innerHTML = '';
      renderSuggestions();
    }
  }

  async function ensureAi() {
    // Re-checked on every visit: the chat model can be switched to/from a local model
    // while this reader stays open.
    let status = null;
    try { status = await menuRequest('ai.status', {}, {timeout: 20000}); } catch (_) { status = null; }
    if (status && status.supported === false) {
      aiLoaded = true;
      showAiUnavailable(status.local ? labels.aiLocalUnsupported : labels.aiNoModel);
      return;
    }
    if (aiDisabled) {
      aiDisabled = false;
      aiLoaded = false;
      aiInput.disabled = false;
      aiSend.disabled = false;
      aiMessages.innerHTML = '';
    }
    if (aiLoaded) {
      if (aiMessages.querySelector('.suggestions')) refreshPromptContext();
      return;
    }
    aiLoaded = true;
    try {
      const data = await menuRequest('ai.sessions', {}, {timeout: 30000});
      aiSessions = data.sessions || [];
    } catch (_) { aiSessions = []; }
    if (aiSession) return;
    aiSession = aiSessions[0]?.id || crypto.randomUUID();
    await aiOpen(aiSession);
  }

  function autosizeInput() {
    aiInput.style.height = 'auto';
    if (!aiInput.getClientRects().length) return;
    aiInput.style.height = Math.min(aiInput.scrollHeight, 108) + 'px';
  }

  function stopAi() {
    if (!aiAskId) return;
    menuRequest('ai.stop', {}, {timeout: 15000}).catch(() => {});
  }

  async function aiAsk(question) {
    question = (question || '').trim();
    if (!question || aiBusy || aiDisabled) return;
    try {
      const access = await menuRequest('ai.access', {});
      if (!access.allowed || aiBusy) return;
    } catch (error) { showAiError(error.message); return; }
    aiBusy = true;
    renderSendIcon();
    aiSend.setAttribute('aria-label', labels.aiStopDesc);
    showAiError('');
    aiInput.value = '';
    autosizeInput();
    if (!aiSession) aiSession = crypto.randomUUID();
    aiMessages.querySelector('.suggestions')?.remove();
    const userBubble = addBubble('user', question);
    const row = document.createElement('div');
    row.className = 'msg ai';
    const think = document.createElement('details');
    think.className = 'think';
    think.hidden = true;
    think.open = true;
    const thinkHead = document.createElement('summary');
    thinkHead.className = 'think-head';
    thinkHead.textContent = labels.aiThinkingNow;
    const thinkBody = document.createElement('div');
    thinkBody.className = 'think-body';
    think.append(thinkHead, thinkBody);
    const bubble = document.createElement('div');
    bubble.className = 'bubble streaming';
    row.append(think, bubble);
    aiMessages.appendChild(row);
    scrollAi();
    const id = crypto.randomUUID();
    aiAskId = id;
    try {
      const data = await menuRequest('ai.ask', {sessionId: aiSession, text: question}, {
        timeout: 0,
        onPartial: text => {
          bubble.textContent = text;
          scrollAi();
        },
        onThink: text => {
          if (!text) return;
          think.hidden = false;
          thinkBody.textContent = text;
          thinkBody.scrollTop = thinkBody.scrollHeight;
          scrollAi();
        },
      });
      bubble.classList.remove('streaming');
      if (!think.hidden) thinkHead.textContent = labels.aiThinking;
      if (data.text) bubble.textContent = data.text;
      if (bubble.textContent) { addCopyButton(bubble); addInsertButton(bubble); }
      else bubble.textContent = labels.aiCanceled;
      if (data.edited) toast(labels.aiReplaced.replace('{n}', String(data.edited)));
      if (data.openBook) addOpenCopy(bubble, data.openBook);
      scrollAi();
    } catch (e) {
      bubble.closest('.msg')?.remove();
      if (!e.saved) userBubble.closest('.msg')?.remove();
      aiInput.value = question;
      autosizeInput();
      if (!e.canceled) showAiError(e.message || labels.aiFailed);
      scrollAi();
    } finally {
      aiBusy = false;
      aiAskId = null;
      renderSendIcon();
      aiSend.setAttribute('aria-label', labels.aiSendDesc);
    }
  }

  aiSend.addEventListener('click', () => {
    if (aiBusy) stopAi();
    else aiAsk(aiInput.value);
  });
  aiInput.addEventListener('input', autosizeInput);
  aiInput.addEventListener('keydown', event => {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      aiAsk(aiInput.value);
    }
  });
  $('ai-new-btn').addEventListener('click', () => {
    if (aiBusy || aiDisabled) return;
    aiSession = crypto.randomUUID();
    aiHistory.hidden = true;
    showAiError('');
    renderSuggestions();
    refreshPromptContext();
    aiInput.blur();
    aiInput.value = '';
    autosizeInput();
  });

  function updateHistFoot() {
    const count = histSelected.size;
    histTitle.textContent = histSelecting ? `已选 ${count} 项` : labels.aiHistory;
    histSelectBtn.textContent = histSelecting ? labels.aiSelectCancel : labels.aiSelect;
    histFoot.hidden = !histSelecting;
    histDeleteBtn.disabled = count === 0;
    histDeleteBtn.textContent = histConfirm ? labels.aiConfirmDelete : `${labels.aiDelete} (${count})`;
  }

  function renderHistory() {
    histList.innerHTML = '';
    if (!aiSessions.length) {
      setEmpty(histList, labels.aiNoSessions);
    } else {
      aiSessions.forEach(session => {
        const checked = histSelected.has(session.id);
        const row = document.createElement('button');
        row.className = 'row hist-row';
        if (histSelecting) {
          const box = document.createElement('span');
          box.className = 'check' + (checked ? ' on' : '');
          box.textContent = checked ? '✓' : '';
          row.appendChild(box);
        }
        const title = document.createElement('div');
        title.className = 'title';
        title.textContent = session.title;
        row.appendChild(title);
        row.addEventListener('click', () => {
          if (histSelecting) {
            if (histSelected.has(session.id)) histSelected.delete(session.id);
            else histSelected.add(session.id);
            histConfirm = false;
            renderHistory();
          } else {
            aiHistory.hidden = true;
            aiOpen(session.id);
          }
        });
        histList.appendChild(row);
      });
    }
    updateHistFoot();
  }

  async function refreshSessions() {
    try {
      const data = await menuRequest('ai.sessions', {}, {timeout: 30000});
      aiSessions = data.sessions || [];
    } catch (_) { /* keep the last known list */ }
    renderHistory();
  }

  $('ai-history-btn').addEventListener('click', () => {
    histSelecting = false;
    histSelected = new Set();
    histConfirm = false;
    aiHistory.hidden = false;
    renderHistory();
    refreshSessions();
  });
  histCloseBtn.addEventListener('click', () => { aiHistory.hidden = true; });
  histSelectBtn.addEventListener('click', () => {
    histSelecting = !histSelecting;
    histSelected = new Set();
    histConfirm = false;
    renderHistory();
  });
  histDeleteBtn.addEventListener('click', async () => {
    if (!histSelected.size) return;
    if (!histConfirm) { histConfirm = true; updateHistFoot(); return; }
    histDeleteBtn.disabled = true;
    const removed = new Set(histSelected);
    try {
      await menuRequest('ai.delete', {sessions: [...removed]}, {timeout: 30000});
      if (aiSession && removed.has(aiSession)) {
        aiSession = null;
        showAiError('');
        aiMessages.innerHTML = '';
      }
      histSelected = new Set();
      histSelecting = false;
      histConfirm = false;
      await refreshSessions();
      if (!aiSession) {
        aiSession = aiSessions[0]?.id || crypto.randomUUID();
        await aiOpen(aiSession);
      }
    } catch (e) {
      showAiError(e.message);
    } finally {
      histDeleteBtn.disabled = false;
    }
  });

  // ---- lifecycle hooks from native ---------------------------------------
  window.craftMenuSetup = setup => {
    if (!setup) return;
    const root = document.documentElement.style;
    const vars = {paper: '--paper', ink: '--ink', wash: '--wash', bubble: '--bubble',
      divider: '--divider', accent: '--accent', onAccent: '--on-accent'};
    Object.entries(vars).forEach(([key, name]) => { if (setup[key]) root.setProperty(name, setup[key]); });
    if (typeof setup.lift === 'number' && setup.lift >= 0) root.setProperty('--lift', setup.lift + 'px');
    if (setup.labels && typeof setup.labels === 'object') Object.assign(labels, setup.labels);
    if (Array.isArray(setup.suggestions)) suggestions = setup.suggestions.filter(value => typeof value === 'string' && value.trim());
    applyLabels();
    if (aiMessages.childElementCount === 0) renderSuggestions();
    if (typeof setup.visible === 'boolean') window.craftMenuVisible(setup.visible);
  };
  window.craftMenuVisible = visible => {
    menuBtn.hidden = !visible || engine === 'wordcraft';
    if (!visible) closeMenu();
  };
  window.craftMenuTab = tab => {
    if (!TABS.includes(tab)) return;
    activeTab = tab;
    openMenu();
  };
  window.craftMenuClose = () => closeMenu();
  window.craftMenuReset = () => {
    closeMenu();
    aiInput.blur();
    aiInput.value = '';
    autosizeInput();
    promptRequest++;
    promptContext = '';
    loaded.toc = false;
    loaded.ai = false;
    aiLoaded = false;
    aiSession = null;
    aiSessions = [];
    aiDisabled = false;
    aiBusy = false;
    aiAskId = null;
    aiInput.disabled = false;
    aiSend.disabled = false;
    histSelecting = false;
    histSelected = new Set();
    histConfirm = false;
    aiHistory.hidden = true;
    showAiError('');
    aiMessages.innerHTML = '';
    tocList.innerHTML = '';
    searchList.innerHTML = '';
    searchInput.value = '';
  };

  menuBtn.addEventListener('click', openMenu);
  $('menu-close').addEventListener('click', closeMenu);
  menuLayer.addEventListener('click', event => { if (event.target === menuLayer) closeMenu(); });
  applyLabels();
  renderSendIcon();

  // ---- engine bridge (unchanged) -----------------------------------------
  let ready;
  let pdfInteraction = 'read';
  frame.addEventListener('load', () => {
    if (engine !== 'pdfcraft') return;
    frame.contentWindow.addEventListener('paste', event => {
      if (!event.isTrusted || pdfInteraction !== 'edit' || !window.CraftNative) return;
      event.preventDefault();
      event.stopImmediatePropagation();
      post({event:'pasteRequested'});
    }, true);
  });
  const noteCard = $('reading-note');
  $('reading-note-copy').onclick = () => window.craftCommand(crypto.randomUUID(), 'copyReadingNote');
  $('reading-note-close').onclick = () => window.craftCommand(crypto.randomUUID(), 'closeReadingNote');
  const engineReady = new Promise(resolve => { ready = resolve; });
  window.craftEngineInstance = crypto.randomUUID();
  window.gridCraftEngineInstance = window.craftEngineInstance;
  window.addEventListener('message', event => {
    if (event.origin !== location.origin || event.source !== frame.contentWindow) return;
    if (engine === 'wordcraft' && event.data?.type === 'wordcraft:tableEditor') {
      frame.classList.toggle('word-table-editor', event.data.open === true);
      scheduleKeyboard();
      return;
    }
    if (event.data?.type === 'craft:modal') {
      frame.classList.toggle('engine-modal', event.data.open === true);
      scheduleKeyboard();
      return;
    }
    if (engine !== 'pdfcraft' && event.data?.type === 'craft:readerSelection') {
      post({event:'officeSelection', canCopy:event.data.canCopy === true, started:event.data.started === true,
        dragging:event.data.dragging === true});
      return;
    }
    if (engine === 'pdfcraft' && event.data?.type === 'pdfcraft:print') {
      post({event:'print'});
      return;
    }
    if (engine === 'pdfcraft' && event.data?.type === 'pdfcraft:readingNote') {
      const {note, title, copy, close} = event.data;
      noteCard.hidden = !note;
      if (note) {
        const [atTop, text, canCopy] = note;
        noteCard.classList.toggle('at-top', atTop);
        $('reading-note-title').textContent = title;
        $('reading-note-copy').textContent = copy;
        $('reading-note-copy').disabled = !canCopy;
        $('reading-note-close').setAttribute('aria-label', close);
        $('reading-note-body').textContent = text;
        $('reading-note-body').scrollTop = 0;
      }
      return;
    }
    if (event.data?.type === engine + ':interactionMode' && ['read','edit','select','single','multi'].includes(event.data.mode)) {
      const mode = ['single', 'multi'].includes(event.data.mode) ? 'select' : event.data.mode;
      if (engine === 'pdfcraft') pdfInteraction = event.data.mode;
      post({event:'interactionMode', mode, canCopy:event.data.canCopy === true, canPaste:event.data.canPaste === true});
      return;
    }
    if (['pdfcraft', 'deckcraft'].includes(engine) && event.data?.type === engine + ':readingBars') {
      const hidden = event.data.hidden === true;
      document.documentElement.classList.toggle('reading-bars-hidden', hidden);
      post({event:'readingBars', hidden});
      return;
    }
    if (engine === 'wordcraft' && event.data?.type === 'wordcraft:requestSave') {
      post({event:'save', copy:false});
      return;
    }
    const engineSave = event.data?.type === engine + ':save';
    if (engine === 'pdfcraft' && event.data?.type === 'craft:exportFinished') {
      post({event:'exportFinished', written:event.data.written === true});
      return;
    }
    const extension = {pdfcraft:'pdf', wordcraft:'docx', gridcraft:'xlsx', deckcraft:'pptx'}[engine];
    if (engineSave && event.data.name?.toLowerCase().endsWith('.' + extension)) {
      post({event:'save', copy:event.data.saveAs === true});
      return;
    }
    if ((event.data?.type === 'craft:file' || (engineSave && engine !== 'pdfcraft')) && event.data.bytes instanceof ArrayBuffer) {
      const bytes = new Uint8Array(event.data.bytes);
      const receipt = Number.isSafeInteger(event.data.receipt) && event.data.receipt > 0 ? event.data.receipt : 0;
      if (bytes.length === 0 || bytes.length > 64 * 1024 * 1024 || !window.CraftNative) {
        if (receipt) window.craftCommand(crypto.randomUUID(), 'exportAck', {receipt, written:false});
        return;
      }
      let name = String(event.data.name || 'export').split(/[\\/]/).pop().replace(/[\u0000-\u001F]/g, '_');
      // Keep the extension and page-range ending without repeating unbounded attachment metadata in every chunk.
      if (name.length > 512) name = name.slice(0, 256) + name.slice(-128);
      if (!name) name = 'export';
      const id = crypto.randomUUID();
      // 30,000 bytes encode to 40,000 base64 characters, with padding only at the very end.
      for (let start = 0; start < bytes.length; start += 30000) {
        const chunk = btoa(String.fromCharCode(...bytes.subarray(start, start + 30000)));
        post({event:'file', id, name, receipt, attachment:event.data.attachment === true, groupedImages:event.data.groupedImages === true,
          offset:start / 3 * 4, end:start + 30000 >= bytes.length, chunk});
      }
      return;
    }
    if (event.data?.type === 'craft:reply') { sendNative(event.data); return; }
    if (engine === 'pdfcraft' && event.data?.type === 'pdfcraft:host' && ['export.ocr','export.epub'].includes(event.data.action)) {
      window.CraftNative?.postMessage(JSON.stringify({event:'pdfExport', action:event.data.action}));
      return;
    }
    if (event.data?.type === 'pdfcraft:host' && engine === 'pdfcraft' && event.data.action === 'ai.open') {
      // All tools ▸ AI assistant (and its menu items) open the host's AI page. The input keeps
      // the keyboard down until the reader taps it.
      openMenu();
      selectTab('ai');
      return;
    }
    if (event.data?.type === 'pdfcraft:ai' && engine === 'pdfcraft') {
      const id = event.data.id;
      const command = event.data.command;
      if (typeof id !== 'string' || id.length > 40 || !['ai.summary','ai.ask','ai.translate'].includes(command)) return;
      const raw = JSON.stringify({command, text: String(event.data.text || ''), instruction: String(event.data.instruction || '')});
      if (raw.length > 2_000_000 || !window.CraftNative) return;
      for (let offset = 0; offset < raw.length; offset += 40000) {
        CraftNative.postMessage(JSON.stringify({event:'ai', id, offset, end: offset + 40000 >= raw.length, chunk: raw.slice(offset, offset + 40000)}));
      }
      return;
    }
    if (event.data?.type === `${engine}:failed`) console.error('EPUB_CRAFT_FAILED', event.data.error);
    if (event.data?.type === `${engine}:ready`) { ready(); console.info("EPUB_CRAFT_READY", engine); }
  });
  let generation = 0;
  let toolReadKey = null;
  window.craftCommand = async (id, action, params = {}) => {
    try {
      await engineReady;
      if (engine === 'wordcraft' && (action === 'save' || action === 'aiExport')) {
        await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
        await frame.contentWindow.craftWaitForWritingFonts?.();
      }
      if (action === 'tool' && params.files) {
        const read = ['info','text','render'].includes(params.operation) && params.files.length === 1;
        params.files = await Promise.all(params.files.map(async file => {
          const url = new URL(file.url, location.href);
          if (url.origin !== location.origin || !url.pathname.startsWith('/input/')) throw Error('Invalid input route');
          if (read && toolReadKey === file.url) return {name:file.name,key:file.url};
          const response = await fetch(url, {cache:'no-store'});
          if (!response.ok) throw Error('Cannot read tool input');
          const bytes = new Uint8Array(await response.arrayBuffer());
          if (bytes.length > 64*1024*1024) throw Error('Input exceeds 64 MB');
          let binary = '';
          for (let i=0;i<bytes.length;i+=32768) binary += String.fromCharCode(...bytes.subarray(i,i+32768));
          return {name:file.name,key:file.url,base64:btoa(binary)};
        }));
        toolReadKey = read ? params.files[0].key : null;
      }
      // Let the canvas editor consume the last IME input before closing its draft.
      if (action === 'openMobileTools' || (engine === 'pdfcraft' && ['interactionMode','pasteObject','pasteSystem'].includes(action))) {
        await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
      }
      if (engine === 'pdfcraft' && action === 'pasteSystem' && (params.url || params.kind === 'items')) {
        const images = [], items = [];
        let total = 0;
        for (const entry of params.items || [params]) {
          if (!entry.url) { items.push({text:entry.text}); continue; }
          const url = new URL(entry.url, location.href);
          if (url.origin !== location.origin || !url.pathname.startsWith('/paste-image/')) throw Error('Invalid paste route');
          const response = await fetch(url, {cache:'no-store'});
          if (!response.ok) throw Error('Clipboard image unavailable');
          const bytes = await response.arrayBuffer();
          total += bytes.byteLength;
          if (!bytes.byteLength || bytes.byteLength > 16*1024*1024 || total > 64*1024*1024) throw Error('Invalid clipboard image size');
          items.push({image:images.length});
          images.push(bytes);
        }
        frame.contentWindow.postMessage({type:'craft:command',id,action,params:{kind:params.kind,items},images},location.origin,images);
        return;
      }
      frame.contentWindow.postMessage({type:'craft:command', id, action, params}, location.origin);
    } catch (e) { sendNative({id,ok:false,error:String(e)}); }
  };
  window.openCraftDocument = async (documentPath, name) => {
    const request = ++generation;
    try {
      const url = new URL(documentPath, location.href);
      if (url.origin !== location.origin || !url.pathname.startsWith('/document/')) throw Error('Invalid document route');
      const response = await fetch(url, {cache:'no-store'});
      if (!response.ok) throw Error(`Read failed: ${response.status}`);
      const bytes = await response.arrayBuffer();
      // Large workbooks and scanned PDFs are legitimate; cap high enough that only truly
      // runaway inputs are refused. The source bytes are transferred (not copied) into the
      // engine, so this is bounded by device memory rather than the IPC payload size.
      if (bytes.byteLength > 256 * 1024 * 1024) throw Error('File exceeds 256 MB limit');
      await engineReady;
      if (request !== generation) return;
      if (engine === 'wordcraft' || engine === 'deckcraft') frame.contentWindow.craftPrepareDocumentFonts?.();
      // WordCraft accepts .md and .markdown. PowerReadr also imports .mdown.
      if (engine === 'wordcraft' && /\.mdown$/i.test(name)) name = name.replace(/\.mdown$/i, '.md');
      frame.contentWindow.postMessage({type:`${engine}:open`,name,bytes}, location.origin, [bytes]);
    } catch (e) { console.error('EPUB_CRAFT_FAILED', String(e)); }
  };
  const lang = params.get('lang');
  frame.src = paths[engine] + 'index.html?host=parent&chrome=none&webgl' + (lang ? '&lang=' + encodeURIComponent(lang) : '');
  if (params.has('document')) window.openCraftDocument(params.get('document'), params.get('name'));
})();
