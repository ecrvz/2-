(() => {
  if (window.__sa) return;

  const SEL = {
    side:       '#side',
    paneSide:   '#pane-side',
    searchBox:  '#side div[contenteditable="true"], #side [role="textbox"], #side [data-lexical-editor="true"], #side input[type="text"]',
    chatHeader: '#main header',
    chatTitle:  '#main header span[title], #main header [data-testid="conversation-info-header-chat-title"], #main header span[dir="auto"]',
    row:        '#main div[data-id], #main div[role="row"]',
    text:       'span.selectable-text, [data-testid="selectable-text"], div.copyable-text',
    videoMark:  '[data-icon*="play"], [data-icon*="video"]',
    close:      '[aria-label="Close"], [aria-label="إغلاق"], [data-testid="media-viewer-close"], [data-icon="x-viewer"]',
  };

  const post = (o) => { try { AndroidBridge.postMessage(JSON.stringify(o)); } catch (e) {} };
  const norm = (s) => (s || '').normalize('NFKC').toLowerCase()
    .replace(/[أإآ]/g, 'ا').replace(/ة/g, 'ه').replace(/ى/g, 'ي')
    .replace(/[\u064B-\u065F\u0640]/g, '').replace(/\s+/g, ' ').trim();
  const toLatinDigits = (s) => (s || '')
    .replace(/[\u0660-\u0669]/g, (d) => String(d.charCodeAt(0) - 0x0660))
    .replace(/[\u06F0-\u06F9]/g, (d) => String(d.charCodeAt(0) - 0x06F0));

  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const waitFor = async (fn, ms = 6000, step = 150) => {
    const t0 = Date.now();
    while (Date.now() - t0 < ms) { const v = fn(); if (v) return v; await sleep(step); }
    return null;
  };

  function ensureTabletViewport() {
    let meta = document.querySelector('meta[name="viewport"]');
    if (!meta && document.head) {
      meta = document.createElement('meta');
      meta.name = 'viewport';
      document.head.appendChild(meta);
    }
    if (meta) meta.setAttribute('content', 'width=device-width, initial-scale=1.0, maximum-scale=3.0, user-scalable=yes');
  }
  ensureTabletViewport();

  const style = document.createElement('style');
  style.textContent = `
    html, body, #app, .__sa_full_box {
      width: 100% !important; max-width: 100vw !important; min-width: 0 !important;
      overflow-x: hidden !important; box-sizing: border-box !important;
    }
    .__sa_main_col, #main {
      width: 100% !important; max-width: 100% !important; min-width: 0 !important;
      flex: 1 1 100% !important; margin: 0 !important; box-sizing: border-box !important;
    }
    body:not(.__sa_show_side) .__sa_rail_col {
      display: none !important; width: 0 !important; min-width: 0 !important; max-width: 0 !important;
    }
    body:not(.__sa_show_side) .__sa_side_col {
      position: fixed !important; right: -9999px !important; top: 0 !important;
      width: 360px !important; height: 100vh !important; opacity: 0 !important;
      pointer-events: none !important; z-index: -1 !important;
    }
    body.__sa_show_side .__sa_side_col {
      position: fixed !important; right: 0 !important; top: 0 !important;
      width: min(360px, 82vw) !important; height: 100vh !important; opacity: 1 !important;
      pointer-events: auto !important; z-index: 99998 !important;
      background: #111b21 !important; box-shadow: -6px 0 24px rgba(0,0,0,0.45) !important;
    }
    [data-animate-modal-popup="true"], [role="dialog"] { z-index: 50000 !important; }
    .__sa_cb {
      position: absolute; left: 12px; top: 10px; width: 26px; height: 26px;
      z-index: 50; accent-color: #25d366; cursor: pointer;
    }
    #__sa_fab {
      position: fixed; right: 20px; bottom: 84px; z-index: 99997; display: none;
      align-items: center; gap: 8px; padding: 14px 20px; border-radius: 28px;
      background: #128c7e; color: #fff; font: 600 16px system-ui, sans-serif;
      box-shadow: 0 4px 14px rgba(0,0,0,.35); border: 0;
    }
    #__sa_fab[disabled] { opacity: .6; }
  `;
  document.documentElement.appendChild(style);

  let manualShowSide = false;
  let autoOpenedFirst = false;

  function applyLayout() {
    ensureTabletViewport();
    if (document.body) document.body.classList.toggle('__sa_show_side', manualShowSide);
    const sideEl = document.querySelector(SEL.side);
    const mainEl = document.querySelector('#main');
    if (!sideEl || !mainEl) return;

    let shared = sideEl.parentElement;
    while (shared && shared !== document.body && !shared.contains(mainEl)) shared = shared.parentElement;
    if (!shared || shared === document.body) return;

    let anc = shared;
    while (anc && anc !== document.documentElement) { anc.classList.add('__sa_full_box'); anc = anc.parentElement; }
    let mAnc = mainEl;
    while (mAnc && mAnc !== shared) { mAnc.classList.add('__sa_full_box'); mAnc = mAnc.parentElement; }
    for (const col of Array.from(shared.children)) {
      if (col.contains(mainEl)) {
        col.classList.add('__sa_main_col'); col.classList.remove('__sa_side_col', '__sa_rail_col');
      } else if (col.contains(sideEl)) {
        col.classList.add('__sa_side_col'); col.classList.remove('__sa_main_col', '__sa_rail_col');
      } else {
        col.classList.add('__sa_rail_col'); col.classList.remove('__sa_main_col', '__sa_side_col');
      }
    }
  }

  window.addEventListener('resize', applyLayout);
  window.addEventListener('orientationchange', applyLayout);

  const fab = Object.assign(document.createElement('button'), { id: '__sa_fab', textContent: 'نقل إلى الذكاء الاصطناعي' });
  const mount = () => {
    if (document.body) { document.body.append(fab); applyLayout(); return true; }
    return false;
  };
  if (!mount()) document.addEventListener('DOMContentLoaded', mount);

  document.addEventListener('click', (ev) => {
    if (!manualShowSide) return;
    if (ev.target && ev.target.closest && ev.target.closest('#pane-side')) {
      setTimeout(() => { manualShowSide = false; applyLayout(); }, 250);
    }
  }, true);

  let allowed = [];
  let lastTitle = undefined;

  const activeTitle = () => {
    const header = document.querySelector(SEL.chatHeader);
    if (!header) return null;
    for (const el of header.querySelectorAll('span[title], [data-testid="conversation-info-header-chat-title"], span[dir="auto"]')) {
      const t = (el.getAttribute('title') || el.textContent || '').trim();
      if (t && !t.includes('انقر هنا') && !t.includes('متصل') && !t.includes('الإعلامات')) return t;
    }
    return null;
  };

  function decorate() {
    document.querySelectorAll(SEL.row).forEach((row) => {
      if (row.dataset.sa) return;
      row.dataset.sa = '1';
      if (getComputedStyle(row).position === 'static') row.style.position = 'relative';
      row.appendChild(Object.assign(document.createElement('input'), { type: 'checkbox', className: '__sa_cb' }));
    });
  }

  function tick() {
    applyLayout();
    if (!autoOpenedFirst && allowed.length > 0 && document.querySelector(SEL.side) && !document.querySelector(SEL.chatHeader)) {
      autoOpenedFirst = true;
      setTimeout(() => openChat(allowed[0]), 700);
    }
    const t = activeTitle();
    if (t !== lastTitle) { lastTitle = t; post({ t: 'chat', title: t }); }
    const hasOpenChat = !!document.querySelector(SEL.chatHeader);
    fab.style.display = hasOpenChat ? 'flex' : 'none';
    if (hasOpenChat) decorate();
  }

  let pending = 0;
  new MutationObserver(() => {
    if (!pending) pending = setTimeout(() => { pending = 0; tick(); }, 250);
  }).observe(document.documentElement, { childList: true, subtree: true });

  function isVisible(el) {
    if (!el) return false;
    const r = el.getBoundingClientRect();
    if (r.width <= 0 || r.height <= 0) return false;
    const st = getComputedStyle(el);
    return st.display !== 'none' && st.visibility !== 'hidden' && st.opacity !== '0';
  }

  function clickableTarget(el) {
    if (!el) return el;
    return el.closest('[role="button"], button, a, div[tabindex="0"], div[tabindex="-1"]') || el;
  }

  function singleClick(el) {
    const target = clickableTarget(el);
    if (!target) return;
    target.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true }));
    target.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true }));
    target.dispatchEvent(new PointerEvent('pointerup', { bubbles: true, cancelable: true }));
    target.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true }));
    target.click();
  }

  function findChatElement(title) {
    const target = norm(title);
    if (!target) return null;
    for (const sp of document.querySelectorAll('#side span[title], #pane-side span[title]')) {
      const st = norm(sp.getAttribute('title') || sp.textContent);
      if (st === target || st.includes(target) || target.includes(st)) return sp;
    }
    for (const row of document.querySelectorAll('#pane-side [role="listitem"], #pane-side [role="row"]')) {
      if (norm(row.innerText).includes(target)) return row;
    }
    return null;
  }

  function getSafeSideSearchBox() {
    for (const el of document.querySelectorAll(SEL.searchBox)) {
      if (el.closest('#side') && !el.closest('#main') && !el.closest('footer')) return el;
    }
    return null;
  }

  async function clearSideSearch() {
    const clearBtn = document.querySelector('#side [data-icon="x-alt"], #side [aria-label="إلغاء البحث"], #side [aria-label="Cancel search"]');
    if (clearBtn) { clearBtn.click(); await sleep(100); }
  }

  async function openChat(title) {
    try {
      manualShowSide = false;
      applyLayout();
      const direct = findChatElement(title);
      if (direct) { singleClick(direct); return; }

      const box = await waitFor(() => getSafeSideSearchBox(), 4000);
      if (!box) { manualShowSide = true; applyLayout(); throw new Error('اضغطي على القروب من القائمة الجانبية الظاهرة على اليمين'); }
      await clearSideSearch();
      box.focus();
      if (document.activeElement && !document.activeElement.closest('#side')) {
        throw new Error('تعذر تفعيل بحث القائمة الجانبية — اختاري القروب من زر القائمة');
      }
      document.execCommand('selectAll', false, null);
      document.execCommand('insertText', false, title);
      await sleep(250);
      const hit = await waitFor(() => findChatElement(title), 5000);
      await clearSideSearch();
      if (!hit) { manualShowSide = true; applyLayout(); throw new Error('اختاري القروب من القائمة الجانبية'); }
      singleClick(hit);
    } catch (e) {
      post({ t: 'error', msg: String(e.message || e) });
    }
  }

  /** يلتقط أكبر صورة أو Canvas ظاهر في عارض الوسائط (يدعم blob: و data: و https: و canvas) */
  function findViewerImage() {
    let best = null;
    let bestArea = 0;
    const nodes = document.querySelectorAll('img, canvas');
    for (const el of nodes) {
      if (el.closest('#main') || el.closest('#side')) continue;
      if (!isVisible(el)) continue;
      const r = el.getBoundingClientRect();
      if (r.width < 160 || r.height < 160) continue;
      if (r.bottom <= 0 || r.right <= 0 || r.top >= innerHeight || r.left >= innerWidth) continue;

      if (el.tagName === 'IMG') {
        const src = el.currentSrc || el.src || '';
        if (!src || !el.complete || el.naturalWidth < 80) continue;
      } else if (el.tagName === 'CANVAS') {
        if (el.width < 80 || el.height < 80) continue;
      }

      const area = r.width * r.height;
      if (area > bestArea) {
        bestArea = area;
        best = el;
      }
    }
    return best;
  }

  function getMediaSig(el) {
    if (!el) return '';
    if (el.tagName === 'CANVAS') {
      try {
        const d = el.toDataURL('image/jpeg', 0.4);
        return 'canvas:' + d.length + ':' + d.slice(-120);
      } catch (_) {
        return 'canvas:' + el.width + 'x' + el.height;
      }
    }
    const src = el.currentSrc || el.src || '';
    return 'img:' + src.length + ':' + src.slice(0, 70) + ':' + src.slice(-70);
  }

  async function extractImageBlob(el) {
    if (!el) throw new Error('تعذر قراءة الصورة من العارض');
    if (el.tagName === 'CANVAS') {
      const b = await new Promise((res) => el.toBlob(res, 'image/jpeg', 0.92));
      if (b) return b;
      throw new Error('تعذر استخراج الصورة من Canvas');
    }
    const src = el.currentSrc || el.src || '';
    if (src.startsWith('blob:') || src.startsWith('data:')) {
      try {
        const b = await (await fetch(src)).blob();
        if (b && b.size > 200) return b;
      } catch (_) {}
    }
    const w = el.naturalWidth || Math.round(el.getBoundingClientRect().width);
    const h = el.naturalHeight || Math.round(el.getBoundingClientRect().height);
    const c = document.createElement('canvas');
    c.width = w;
    c.height = h;
    c.getContext('2d').drawImage(el, 0, 0, w, h);
    const blob = await new Promise((res) => c.toBlob(res, 'image/jpeg', 0.92));
    if (blob && blob.size > 200) return blob;
    return await (await fetch(src)).blob();
  }

  function getViewerVideos() {
    const vids = [...document.querySelectorAll('video')].filter((v) => !v.closest('#main') && !v.closest('#side'));
    return vids.map((v) => {
      const s = v.currentSrc || v.src || v.querySelector('source[src]')?.getAttribute('src') || '';
      return { el: v, src: s };
    }).filter((x) => x.src.startsWith('blob:') || x.src.startsWith('http') || x.src.startsWith('data:'));
  }

  /** يقرأ عدّاد واتساب الظاهر أسفل الصورة مثل "1 من 42" أو "1 of 42" */
  function readViewerCounter() {
    for (const el of document.querySelectorAll('span, div')) {
      if (el.children.length > 0) continue;
      if (el.closest('#main') || el.closest('#side')) continue;
      if (!isVisible(el)) continue;
      const t = toLatinDigits((el.textContent || '').trim());
      const m = /^(\d{1,3})\s*(?:من|of|\/)\s*(\d{1,3})$/i.exec(t);
      if (m) {
        return { current: parseInt(m[1], 10), total: parseInt(m[2], 10) };
      }
    }
    return null;
  }

  function findVisibleCloseButton() {
    for (const sel of [SEL.close, '[data-icon="x"]']) {
      for (const el of document.querySelectorAll(sel)) {
        if (el.closest('#main') || el.closest('#side')) continue;
        if (!isVisible(el)) continue;
        const r = el.getBoundingClientRect();
        if (r.top < 140) return el;
      }
    }
    return null;
  }

  function hasOpenViewer() {
    if (findViewerImage() !== null) return true;
    if (getViewerVideos().length > 0) return true;
    return findVisibleCloseButton() !== null;
  }

  async function closeViewerIfOpen() {
    if (!hasOpenViewer()) return;
    const b = findVisibleCloseButton();
    if (b) singleClick(b);
    else document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', keyCode: 27, bubbles: true }));
    await waitFor(() => !hasOpenViewer(), 2500, 100);
    await sleep(200);
  }

  async function grabMedia(item, seenSigs) {
    await closeViewerIfOpen();
    singleClick(item.target);

    if (item.k === 'video') {
      const found = await waitFor(() => {
        const list = getViewerVideos();
        return list.find((x) => !seenSigs.has(x.src)) || list[0] || null;
      }, 45000, 250);
      if (!found) throw new Error('تعذر فتح الفيديو في عارض الوسائط');
      await sleep(500);
      seenSigs.add(found.src);
      const blob = await (await fetch(found.src)).blob();
      await closeViewerIfOpen();
      return blob;
    }

    let el = await waitFor(() => {
      const v = findViewerImage();
      if (!v) return null;
      const sig = getMediaSig(v);
      return !seenSigs.has(sig) ? v : null;
    }, 8000, 150);

    if (!el) el = await waitFor(() => findViewerImage(), 3000, 150);
    if (!el) throw new Error('تعذر فتح عارض الوسائط');

    await sleep(550);
    el = findViewerImage() || el;
    seenSigs.add(getMediaSig(el));

    const blob = await extractImageBlob(el);
    await closeViewerIfOpen();
    return blob;
  }

  async function upload(blob, idx) {
    const id = 'f' + Date.now() + '_' + idx;
    const ext = ({ 'image/jpeg': 'jpg', 'image/png': 'png', 'image/webp': 'webp', 'video/mp4': 'mp4' })[blob.type] || 'jpg';
    post({ t: 'file', id, mime: blob.type || 'image/jpeg', ext });
    const CH = 384 * 1024;
    for (let off = 0; off < blob.size; off += CH) {
      const b64 = await new Promise((res, rej) => {
        const fr = new FileReader();
        fr.onload = () => res(String(fr.result).split(',')[1]);
        fr.onerror = rej;
        fr.readAsDataURL(blob.slice(off, off + CH));
      });
      post({ t: 'chunk', id, b64 });
    }
    post({ t: 'fileEnd', id });
  }

  function albumExtraCount(row) {
    for (const el of row.querySelectorAll('span, div')) {
      if (el.children.length) continue;
      const t = toLatinDigits((el.textContent || '').replace(/[\u200e\u200f\u202a-\u202e\s]/g, ''));
      const m = /^\+(\d{1,3})$/.exec(t) || /^(\d{1,3})\+$/.exec(t);
      if (m) return parseInt(m[1], 10);
    }
    return 0;
  }

  /** يبحث عن زر السهم الأيسر (<) أو الأيمن (>) الظاهر على جانبي العارض */
  function clickSideArrow(side) {
    const midY = innerHeight / 2;
    const btns = [...document.querySelectorAll('[role="button"], button, span[data-icon*="chevron"], span[data-icon*="arrow"]')]
      .map((el) => clickableTarget(el))
      .filter((el, idx, arr) => el && arr.indexOf(el) === idx && !el.closest('#main') && !el.closest('#side') && isVisible(el));

    for (const b of btns) {
      const r = b.getBoundingClientRect();
      if (r.width > 120 || r.height > 120) continue;
      if (Math.abs((r.top + r.height / 2) - midY) > innerHeight * 0.28) continue;
      if (side === 'left' && r.left < innerWidth * 0.25) {
        singleClick(b);
        return true;
      }
      if (side === 'right' && r.right > innerWidth * 0.75) {
        singleClick(b);
        return true;
      }
    }
    return false;
  }

  function triggerNav(mode) {
    if (mode === 'left') {
      if (!clickSideArrow('left')) {
        document.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft', code: 'ArrowLeft', keyCode: 37, which: 37, bubbles: true }));
      }
    } else {
      if (!clickSideArrow('right')) {
        document.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', code: 'ArrowRight', keyCode: 39, which: 39, bubbles: true }));
      }
    }
  }

  async function grabAlbum(item, seenSigs, startCount, grandTotal, onEachBlob) {
    await closeViewerIfOpen();
    singleClick(item.target);

    let firstEl = await waitFor(() => {
      const v = findViewerImage();
      if (!v) return null;
      return !seenSigs.has(getMediaSig(v)) ? v : null;
    }, 8000, 150);

    if (!firstEl) firstEl = await waitFor(() => findViewerImage(), 3000, 150);
    if (!firstEl) throw new Error('تعذر فتح عارض الوسائط');

    let capturedCount = 0;
    let effectiveTotal = grandTotal;

    const captureCurrent = async () => {
      await sleep(500);
      const curEl = findViewerImage();
      if (!curEl) return false;
      const sig = getMediaSig(curEl);
      if (seenSigs.has(sig)) return false;
      seenSigs.add(sig);

      const counter = readViewerCounter();
      if (counter && counter.total > effectiveTotal) {
        effectiveTotal = counter.total;
      }
      capturedCount++;
      post({ t: 'progress', msg: `نقل الوسائط ${startCount + capturedCount}/${effectiveTotal}` });
      const blob = await extractImageBlob(curEl);
      await onEachBlob(blob);
      return true;
    };

    await captureCurrent();

    const counter0 = readViewerCounter();
    const targetSteps = counter0 ? Math.max(item.extra, counter0.total - counter0.current) : item.extra;

    let forwardMode = null;
    for (let step = 0; step < targetSteps; step++) {
      const prevCounter = readViewerCounter();
      const modes = forwardMode ? [forwardMode] : ['left', 'right'];
      let moved = false;

      for (const mode of modes) {
        triggerNav(mode);
        const changed = await waitFor(() => {
          const v = findViewerImage();
          if (!v) return null;
          return !seenSigs.has(getMediaSig(v)) ? v : null;
        }, 2000, 140);

        if (changed) {
          const nowCounter = readViewerCounter();
          if (prevCounter && nowCounter && nowCounter.current < prevCounter.current) {
            const opp = mode === 'left' ? 'right' : 'left';
            triggerNav(opp);
            await sleep(400);
            triggerNav(opp);
            await waitFor(() => {
              const v = findViewerImage();
              return v && !seenSigs.has(getMediaSig(v)) ? v : null;
            }, 2000, 140);
            forwardMode = opp;
          } else {
            forwardMode = mode;
          }
          moved = await captureCurrent();
          if (moved) break;
        }
      }
      if (!moved) break;
    }

    await closeViewerIfOpen();
    return capturedCount;
  }

  let running = false;
  async function runTransfer() {
    if (running) return;
    const rows = [...document.querySelectorAll(SEL.row)].filter((r) => r.querySelector('input.__sa_cb:checked'));
    if (!rows.length) { post({ t: 'error', msg: 'لم يتم تحديد أي رسالة' }); return; }
    running = true;
    fab.disabled = true;
    try {
      const texts = [];
      const media = [];
      for (const row of rows) {
        const tx = [...row.querySelectorAll(SEL.text)].map((e) => e.innerText.trim()).filter(Boolean).join('\n');
        if (tx) texts.push(tx);

        const videoCovers = new Set();
        const vidMarks = [...row.querySelectorAll(SEL.videoMark)]
          .filter((vm) => !vm.closest('[data-icon*="audio"], [data-icon*="ptt"]'));
        for (const vm of vidMarks) {
          const tile = clickableTarget(vm);
          tile.querySelectorAll('img').forEach((im) => videoCovers.add(im));
          media.push({ target: tile, row, k: 'video', extra: 0 });
        }

        const imgs = [...row.querySelectorAll('img')]
          .filter((i) => {
            const s = i.currentSrc || i.src || '';
            return (s.startsWith('blob:') || s.startsWith('data:')) && i.naturalWidth >= 90 && !videoCovers.has(i);
          });
        const extra = albumExtraCount(row);
        imgs.forEach((img, idx) => {
          media.push({
            target: img,
            row,
            k: 'image',
            extra: (extra > 0 && idx === imgs.length - 1) ? extra : 0,
          });
        });
      }

      if (!media.length) {
        throw new Error('لم يتم العثور على صور أو فيديوهات في الرسائل المحددة');
      }

      const grandTotal = media.reduce((acc, m) => acc + 1 + (m.extra || 0), 0);
      post({ t: 'begin' });
      const seenSigs = new Set();
      let uploaded = 0;

      for (let i = 0; i < media.length; i++) {
        if (media[i].extra > 0) {
          await grabAlbum(media[i], seenSigs, uploaded, grandTotal, async (b) => {
            await upload(b, uploaded++);
          });
        } else {
          post({ t: 'progress', msg: `نقل الوسائط ${uploaded + 1}/${grandTotal}` });
          const b = await grabMedia(media[i], seenSigs);
          await upload(b, uploaded++);
        }
      }
      post({ t: 'end', text: texts.join('\n'), chat: lastTitle });
      rows.forEach((r) => { const c = r.querySelector('input.__sa_cb'); if (c) c.checked = false; });
    } catch (e) {
      post({ t: 'error', msg: String(e.message || e) });
    } finally {
      running = false;
      fab.disabled = false;
    }
  }
  fab.addEventListener('click', runTransfer);

  window.__sa = {
    openChat,
    setAllowed: (list) => { allowed = list || []; tick(); },
    toggleSide: () => { manualShowSide = !manualShowSide; applyLayout(); }
  };
})();
