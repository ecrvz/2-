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
    videoMark:  '[data-icon="media-play"], [data-icon="msg-video"], [data-icon="video-pip"]',
    close:      '[aria-label="Close"], [aria-label="إغلاق"], [data-icon="x-viewer"], [data-icon="x"], [data-testid="media-viewer-close"], [data-icon="close"]',
  };

  const post = (o) => { try { AndroidBridge.postMessage(JSON.stringify(o)); } catch (e) {} };
  const norm = (s) => (s || '').normalize('NFKC').toLowerCase()
    .replace(/[أإآ]/g, 'ا').replace(/ة/g, 'ه').replace(/ى/g, 'ي')
    .replace(/[\u064B-\u065F\u0640]/g, '').replace(/\s+/g, ' ').trim();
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

  function clickableTarget(el) {
    if (!el) return el;
    return el.closest('[role="button"], button, a, div[tabindex="0"], div[tabindex="-1"]') || el;
  }

  function fireClick(el) {
    const btn = clickableTarget(el);
    const targets = btn === el ? [el] : [el, btn];
    for (const target of targets) {
      target.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true }));
      target.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true }));
      target.dispatchEvent(new PointerEvent('pointerup', { bubbles: true, cancelable: true }));
      target.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true }));
      target.click();
    }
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
      if (direct) { fireClick(direct); return; }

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
      fireClick(hit);
    } catch (e) {
      post({ t: 'error', msg: String(e.message || e) });
    }
  }

  const isViewerImg = (el) => {
    if (!el || el.closest('#main') || el.closest('#side')) return false;
    const r = el.getBoundingClientRect();
    return r.width >= 150 && r.height >= 150;
  };

  const getViewerVideos = () => {
    const vids = [...document.querySelectorAll('video')].filter((v) => !v.closest('#main') && !v.closest('#side'));
    return vids.map((v) => {
      const s = v.currentSrc || v.src || v.querySelector('source[src]')?.getAttribute('src') || '';
      return { el: v, src: s };
    }).filter((x) => x.src.startsWith('blob:') || x.src.startsWith('http'));
  };

  const hasOpenViewer = () => {
    const closeBtn = [...document.querySelectorAll(SEL.close)].find((el) => !el.closest('#main') && !el.closest('#side'));
    if (closeBtn) return true;
    if (getViewerVideos().length > 0) return true;
    return [...document.querySelectorAll('img[src^="blob:"]')].some(isViewerImg);
  };

  async function closeViewerIfOpen() {
    if (!hasOpenViewer()) return;
    const b = [...document.querySelectorAll(SEL.close)].find((el) => !el.closest('#main') && !el.closest('#side'));
    if (b) fireClick(b);
    else document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', keyCode: 27, bubbles: true }));
    await waitFor(() => !hasOpenViewer(), 3000, 100);
    await sleep(220);
  }

  async function grabMedia(item, seenSrcs) {
    await closeViewerIfOpen();
    fireClick(item.target);

    if (item.k === 'video') {
      const found = await waitFor(() => {
        const list = getViewerVideos();
        return list.find((x) => !seenSrcs.has(x.src)) || list[0] || null;
      }, 45000, 250);
      if (!found) throw new Error('تعذر فتح الفيديو في عارض الوسائط');
      await sleep(500);
      seenSrcs.add(found.src);
      const blob = await (await fetch(found.src)).blob();
      await closeViewerIfOpen();
      return blob;
    }

    const sel = 'img[src^="blob:"]';
    let el = await waitFor(() => {
      const candidates = [...document.querySelectorAll(sel)].filter((e) => !item.row.contains(e) && isViewerImg(e));
      return candidates.find((e) => !seenSrcs.has(e.currentSrc || e.src));
    }, 8000, 180);

    if (!el) el = await waitFor(() => [...document.querySelectorAll(sel)].find((e) => !item.row.contains(e) && isViewerImg(e)), 4000, 180);
    if (!el) throw new Error('تعذر فتح عارض الوسائط');

    await sleep(650);
    const fresh = [...document.querySelectorAll(sel)]
      .filter((e) => !item.row.contains(e) && isViewerImg(e) && !seenSrcs.has(e.currentSrc || e.src))
      .sort((a, b) => b.naturalWidth - a.naturalWidth);
    if (fresh.length > 0) el = fresh[0];

    const finalSrc = el.currentSrc || el.src;
    if (finalSrc) seenSrcs.add(finalSrc);
    if (item.target.src) seenSrcs.add(item.target.src);

    const blob = await (await fetch(finalSrc)).blob();
    await closeViewerIfOpen();
    return blob;
  }

  async function upload(blob, idx) {
    const id = 'f' + Date.now() + '_' + idx;
    const ext = ({ 'image/jpeg': 'jpg', 'image/png': 'png', 'image/webp': 'webp', 'video/mp4': 'mp4' })[blob.type] || '';
    post({ t: 'file', id, mime: blob.type, ext });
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

  const toLatinDigits = (s) => s
    .replace(/[\u0660-\u0669]/g, (d) => String(d.charCodeAt(0) - 0x0660))
    .replace(/[\u06F0-\u06F9]/g, (d) => String(d.charCodeAt(0) - 0x06F0));

  function albumExtraCount(row) {
    for (const el of row.querySelectorAll('span, div')) {
      if (el.children.length) continue;
      const t = toLatinDigits((el.textContent || '').replace(/[\u200e\u200f\u202a-\u202e\s]/g, ''));
      const m = /^\+(\d{1,3})$/.exec(t) || /^(\d{1,3})\+$/.exec(t);
      if (m) return parseInt(m[1], 10);
    }
    return 0;
  }

  function clickViewerNavButton(direction) {
    const selectors = direction === 'next'
      ? ['[aria-label="Next"]', '[aria-label="التالي"]', '[data-icon="chevron-right"]', '[data-icon="chevron-left"]']
      : ['[aria-label="Previous"]', '[aria-label="السابق"]'];
    for (const s of selectors) {
      const btn = [...document.querySelectorAll(s)].find((el) => !el.closest('#main') && !el.closest('#side'));
      if (btn) {
        fireClick(btn);
        return true;
      }
    }
    return false;
  }

  const ARROW = { ArrowRight: 39, ArrowLeft: 37 };
  function pressArrow(key) {
    const target = document.activeElement || document.body;
    target.dispatchEvent(new KeyboardEvent('keydown', { key, code: key, keyCode: ARROW[key], which: ARROW[key], bubbles: true, cancelable: true }));
  }

  async function grabAlbum(item, seenSrcs, startCount, grandTotal, onEachBlob) {
    await closeViewerIfOpen();
    fireClick(item.target);
    const sel = 'img[src^="blob:"]';
    const bigImgs = () => [...document.querySelectorAll(sel)].filter((e) => !item.row.contains(e) && isViewerImg(e));
    const unseen = () => bigImgs().filter((e) => !seenSrcs.has(e.currentSrc || e.src));
    const fresh = (ms) => waitFor(() => unseen()[0], ms, 160);

    let capturedCount = 0;
    const captureCurrent = async () => {
      await sleep(500);
      const cand = unseen().sort((a, b) => b.naturalWidth - a.naturalWidth);
      if (!cand.length) return false;
      const src = cand[0].currentSrc || cand[0].src;
      bigImgs().forEach((e) => seenSrcs.add(e.currentSrc || e.src));
      capturedCount++;
      post({ t: 'progress', msg: `نقل الوسائط ${startCount + capturedCount}/${grandTotal}` });
      const blob = await (await fetch(src)).blob();
      await onEachBlob(blob);
      return true;
    };

    if (!(await fresh(8000))) throw new Error('تعذر فتح عارض الوسائط');
    await captureCurrent();

    let dir = null;
    for (let n = 0; n < item.extra; n++) {
      let got = false;
      // 1) جرّب أزرار التنقل الحقيقية في العارض أو أسهم لوحة المفاتيح
      const modes = dir ? [dir] : ['btn_next', 'ArrowRight', 'ArrowLeft'];
      for (const mode of modes) {
        const tries = (dir || mode !== 'ArrowLeft') ? 1 : 3;
        for (let k = 0; k < tries && !got; k++) {
          if (mode === 'btn_next') {
            if (!clickViewerNavButton('next')) break;
          } else {
            pressArrow(mode);
          }
          if (await fresh(1800)) {
            got = await captureCurrent();
            if (got) dir = mode;
          }
        }
        if (got) break;
      }
      if (!got) break;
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

        // التقاط الفيديوهات والصور معاً حتى لو اجتمعا في نفس الرسالة أو في رسائل منفصلة
        const videoCovers = new Set();
        const vidMarks = [...row.querySelectorAll(SEL.videoMark)];
        for (const vm of vidMarks) {
          const tile = clickableTarget(vm);
          tile.querySelectorAll('img').forEach((im) => videoCovers.add(im));
          media.push({ target: tile, row, k: 'video', extra: 0 });
        }

        const imgs = [...row.querySelectorAll('img[src^="blob:"]')]
          .filter((i) => i.naturalWidth >= 90 && !videoCovers.has(i));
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

      const grandTotal = media.reduce((acc, m) => acc + 1 + (m.extra || 0), 0);
      post({ t: 'begin' });
      const seenSrcs = new Set();
      let uploaded = 0;

      for (let i = 0; i < media.length; i++) {
        if (media[i].extra > 0) {
          await grabAlbum(media[i], seenSrcs, uploaded, grandTotal, async (b) => {
            await upload(b, uploaded++);
          });
        } else {
          post({ t: 'progress', msg: `نقل الوسائط ${uploaded + 1}/${grandTotal}` });
          const b = await grabMedia(media[i], seenSrcs);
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