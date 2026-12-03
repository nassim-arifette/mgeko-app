import { KeepAwake } from '@capacitor-community/keep-awake';
import { chapter, manga, react, reactionAfter, reactions, REACTIONS, type ChapterData, type ReactionKind, type ReactionState } from '../api';
import { currentSession } from '../account';
import { markRead } from '../sync';
import { getText, native, withFallbackHost } from '../http';
import { back, navigate, reload, type Ctx } from '../router';
import * as store from '../store';
import * as dl from '../downloads';
import { mountComments } from './comments';
import { errorBox, esc, icon, toast } from '../ui';

export async function readerView({ el, params }: Ctx) {
  const { slug, chapter: id } = params;
  const s = store.settings();
  const paged = s.readerMode !== 'vertical';
  const rtl = s.readerMode === 'paged-rtl';
  el.classList.add('reader');
  el.innerHTML = `
    <header class="rbar top" id="top">
      <button class="icon-btn" id="back" aria-label="Back">${icon('back')}</button>
      <div class="rtitle"><b id="mt">…</b><span id="ct"></span></div>
      <button class="icon-btn" id="ropts" aria-label="Reading options">${icon('settings')}</button>
      <button class="icon-btn" id="info" aria-label="Series">${icon('list')}</button>
    </header>
    <div class="pages ${s.readerGap ? 'gap' : ''} ${paged ? 'paged' : ''} ${rtl ? 'rtl' : ''}" id="pages"><div class="reader-loading"><div class="spinner"></div></div></div>
    <footer class="rbar bottom" id="bottom">
      <div class="track" id="track"><input type="range" id="slider" min="1" max="1" value="1" tabindex="-1" aria-hidden="true"></div>
      <div class="rrow">
        <button class="icon-btn" id="prev" aria-label="Previous chapter">${icon('prev')}</button>
        <span id="pc">–</span>
        <button class="icon-btn" id="next" aria-label="Next chapter">${icon('next')}</button>
      </div>
    </footer>`;

  const pagesEl = el.querySelector<HTMLElement>('#pages')!;
  const top = el.querySelector<HTMLElement>('#top')!;
  const bottom = el.querySelector<HTMLElement>('#bottom')!;
  const slider = el.querySelector<HTMLInputElement>('#slider')!;
  let barsHidden = false;
  const setBars = (hide: boolean) => {
    barsHidden = hide;
    top.classList.toggle('hide', hide);
    bottom.classList.toggle('hide', hide);
  };
  el.querySelector('#back')!.addEventListener('click', () => back('#/manga/' + encodeURIComponent(slug)));
  el.querySelector('#info')!.addEventListener('click', () => navigate('#/manga/' + encodeURIComponent(slug)));

  // Zoom: 1 = fit width (vertical) or fit screen (paged); pinch or use the options sheet.
  let zoom = Math.min(3, Math.max(0.5, s.readerZoom || 1));
  const applyZoom = (z: number, cy = window.innerHeight / 2) => {
    const f = paged ? 0 : (window.scrollY + cy) / Math.max(1, document.documentElement.scrollHeight);
    zoom = Math.min(3, Math.max(0.5, z));
    pagesEl.style.setProperty('--z', String(zoom));
    pagesEl.classList.toggle('zoomed', Math.abs(zoom - 1) > 0.001);
    if (!paged) window.scrollTo({ top: f * document.documentElement.scrollHeight - cy });
  };
  const commitZoom = () => {
    if (Math.abs(zoom - 1) < 0.07) applyZoom(1);
    store.updateSettings({ readerZoom: Math.round(zoom * 20) / 20 });
  };
  applyZoom(zoom);
  let pinch: { d: number; z: number } | null = null;
  const dist = (t: TouchList) => Math.hypot(t[0].clientX - t[1].clientX, t[0].clientY - t[1].clientY);
  pagesEl.addEventListener('touchstart', (e) => e.touches.length === 2 && (pinch = { d: dist(e.touches), z: zoom }), { passive: true });
  pagesEl.addEventListener(
    'touchmove',
    (e) => {
      if (!pinch || e.touches.length !== 2) return;
      e.preventDefault();
      applyZoom((pinch.z * dist(e.touches)) / pinch.d, (e.touches[0].clientY + e.touches[1].clientY) / 2);
    },
    { passive: false },
  );
  const endPinch = () => pinch && ((pinch = null), commitZoom());
  pagesEl.addEventListener('touchend', endPinch);
  pagesEl.addEventListener('touchcancel', endPinch);

  el.querySelector('#ropts')!.addEventListener('click', () => {
    const sh = document.createElement('div');
    sh.className = 'sheet-backdrop';
    const modes = [
      ['vertical', 'Vertical scroll'],
      ['paged-ltr', 'Page by page · left to right'],
      ['paged-rtl', 'Page by page · right to left'],
    ] as const;
    sh.innerHTML = `<div class="sheet"><div class="grab"></div><h3>Reading options</h3>
      <div class="menu">${modes.map(([k, l]) => `<button class="menu-item ${k === s.readerMode ? 'on' : ''}" data-mode="${k}">${l}</button>`).join('')}</div>
      <h4>Zoom</h4>
      <div class="zoom-row"><button class="btn" data-z="-0.25">−</button><label class="zoom-num"><input id="zval" type="number" inputmode="numeric" min="50" max="300" step="5" aria-label="Zoom percentage"><span>%</span></label><button class="btn" data-z="0.25">+</button><button class="btn ghost" data-z="0">Reset</button></div>
      <p class="muted small">Type a value from 50 to 300, or pinch with two fingers.</p></div>`;
    const zval = sh.querySelector<HTMLInputElement>('#zval')!;
    const show = () => (zval.value = String(Math.round(zoom * 100)));
    show();
    // Type a percentage (50–300) and validate with Enter or by leaving the field.
    zval.addEventListener('change', () => {
      const n = Number(zval.value);
      if (Number.isFinite(n) && n > 0) {
        applyZoom(n / 100);
        store.updateSettings({ readerZoom: zoom });
      }
      show();
    });
    zval.addEventListener('keydown', (e) => e.key === 'Enter' && zval.blur());
    sh.addEventListener('click', (e) => {
      const t = e.target as HTMLElement;
      const z = t.closest<HTMLElement>('[data-z]')?.dataset.z;
      if (z !== undefined) {
        applyZoom(z === '0' ? 1 : zoom + Number(z));
        commitZoom();
        return show();
      }
      const m = t.closest<HTMLElement>('[data-mode]')?.dataset.mode;
      if (m || t === sh) {
        sh.classList.remove('show');
        setTimeout(() => sh.remove(), 200);
        if (m && m !== s.readerMode) {
          save(true);
          store.updateSettings({ readerMode: m as typeof s.readerMode });
          void reload();
        }
      }
    });
    document.body.appendChild(sh);
    requestAnimationFrame(() => sh.classList.add('show'));
  });

  let data: ChapterData;
  let pages: string[];
  let objectUrls: string[] = [];
  const offline = await dl.getDownloaded(id).catch(() => undefined);
  try {
    if (offline) {
      objectUrls = await dl.pageUrls(offline);
      pages = objectUrls;
      data = { id, numericId: null, mangaSlug: offline.mangaSlug, mangaTitle: offline.mangaTitle, name: offline.name, pages, prev: offline.prev, next: offline.next };
    } else {
      data = await chapter(id);
      pages = data.pages;
    }
  } catch (e) {
    pagesEl.innerHTML = errorBox(e);
    pagesEl.querySelector('[data-action=retry]')?.addEventListener('click', () => readerView({ el, params, query: new URLSearchParams() }));
    return;
  }
  if (!pages.length) {
    pagesEl.innerHTML = errorBox(new Error('No pages found for this chapter.'));
    return;
  }

  const detail = store.cachedDetail(slug);
  const title = detail?.title || data.mangaTitle || slug;
  const coverUrl = detail?.cover || store.library()[slug]?.cover || offline?.cover || '';
  // Use the series chapter list for prev/next when available (more reliable than the reader links).
  if (detail) {
    const i = detail.chapters.findIndex((c) => c.id === id);
    if (i >= 0) {
      data.next = detail.chapters[i - 1]?.id ?? data.next;
      data.prev = detail.chapters[i + 1]?.id ?? data.prev;
    }
  } else if (navigator.onLine) void manga(slug).then(store.cacheDetail).catch(() => undefined);

  el.querySelector('#mt')!.textContent = title;
  el.querySelector('#ct')!.textContent = data.name + (offline ? ' · offline' : '');
  const prevBtn = el.querySelector<HTMLButtonElement>('#prev')!;
  const nextBtn = el.querySelector<HTMLButtonElement>('#next')!;
  prevBtn.disabled = !data.prev;
  nextBtn.disabled = !data.next;
  const goChapter = (cid: string | null) => cid && navigate(`#/read/${encodeURIComponent(slug)}/${encodeURIComponent(cid)}`, true);
  prevBtn.addEventListener('click', () => goChapter(data.prev));
  nextBtn.addEventListener('click', () => goChapter(data.next));

  slider.max = String(pages.length);
  const hist = store.historyFor(slug);
  const resumePage = hist?.chapterId === id && hist.page > 1 && hist.page < pages.length ? hist.page : 1;

  pagesEl.innerHTML =
    pages
      .map(
        (src, i) => `<div class="page" data-n="${i + 1}"><img ${i < Math.max(3, resumePage + 1) ? '' : 'loading="lazy"'} decoding="async" referrerpolicy="no-referrer" src="${esc(src)}" alt="Page ${i + 1}"><span class="pnum">${i + 1}</span></div>`,
      )
      .join('') +
    `<div class="chapter-end">
      <p class="muted">End of ${esc(data.name)}</p>
      ${data.next ? `<button class="btn primary" id="endNext">${icon('next')} Next chapter</button>` : `<p>You’re all caught up! No next chapter yet.</p>`}
      ${offline || !data.numericId ? '' : `<div class="reactions" id="reactions">${REACTIONS.map(([k, e, l]) => `<button data-react="${k}" aria-label="${l}" disabled><span>${e}</span><b>·</b></button>`).join('')}</div>`}
      <a class="btn ghost" href="#/manga/${encodeURIComponent(slug)}">Back to series</a>
      ${offline || !navigator.onLine ? '' : `<div class="end-comments"><h2>Chapter comments</h2><div id="endComments"><div class="pad"><div class="spinner"></div></div></div></div>`}
    </div>`;
  // Chapter comments sit right under the last page; they load once the end of the chapter gets close.
  const endCm = el.querySelector<HTMLElement>('#endComments');
  if (endCm) {
    const io = new IntersectionObserver(
      (es) => {
        if (!es.some((x) => x.isIntersecting)) return;
        io.disconnect();
        void mountComments(endCm, id);
      },
      paged ? { root: pagesEl, threshold: 0.1 } : { rootMargin: '1500px 0px' },
    );
    io.observe(endCm);
  }
  el.querySelector('#endNext')?.addEventListener('click', () => goChapter(data.next));

  const rbar = el.querySelector<HTMLElement>('#reactions');
  if (rbar && data.numericId) {
    const num = data.numericId;
    let state: ReactionState | null = null;
    const paint = (s: ReactionState) => {
      state = s;
      for (const b of rbar.querySelectorAll<HTMLButtonElement>('[data-react]')) {
        b.disabled = false;
        b.classList.toggle('on', s.selected === b.dataset.react);
        b.querySelector('b')!.textContent = String(s.counts[b.dataset.react!] ?? 0);
      }
    };
    reactions(num).then(paint).catch(() => rbar.remove());
    rbar.addEventListener('click', async (e) => {
      const b = (e.target as HTMLElement).closest<HTMLButtonElement>('[data-react]');
      if (!b || !state) return;
      if (!currentSession().loggedIn) return toast('Sign in to react.');
      const kind = b.dataset.react as ReactionKind;
      const before = state;
      rbar.querySelectorAll('button').forEach((x) => (x.disabled = true));
      try {
        const want = before.selected === kind ? null : kind;
        const got = await react(num, want);
        paint(got.selected === want ? got : reactionAfter(before, want));
      } catch (err) {
        paint(before);
        toast(err instanceof Error ? err.message : String(err));
      }
    });
  }

  // Images: retry, then swap to the fallback host (same strategy as the site).
  for (const img of pagesEl.querySelectorAll<HTMLImageElement>('.page img')) {
    img.addEventListener('load', () => img.parentElement!.classList.add('ld'));
    img.addEventListener('error', () => {
      const tries = Number(img.dataset.tries || 0) + 1;
      img.dataset.tries = String(tries);
      if (tries > 4 || img.src.startsWith('blob:')) return img.parentElement!.classList.add('broken');
      setTimeout(() => {
        const base = img.src.split('?')[0];
        img.src = tries >= 2 && !img.dataset.swapped ? ((img.dataset.swapped = '1'), withFallbackHost(base)) : `${base}?r=${tries}`;
      }, 700 * tries);
    });
  }

  let current = resumePage;
  let lastSaved = 0;
  const save = (force = false) => {
    if (!force && Date.now() - lastSaved < 1500) return;
    lastSaved = Date.now();
    store.recordProgress({ slug, title, cover: coverUrl, chapterId: id, chapterName: data.name, page: current, pageCount: pages.length });
  };
  const pc = el.querySelector('#pc')!;
  const setCurrent = (n: number) => {
    if (n === current && pc.textContent !== '–') return;
    current = n;
    if (slider.dataset.drag) return save();
    pc.textContent = `${n} / ${pages.length}`;
    slider.value = String(n);
    save();
    if (n >= pages.length) {
      // Reading online while signed in already marks the chapter as viewed on the account.
      if (offline) void markRead(slug, [id], true);
      else store.setRead(slug, [id], true);
      save(true);
    }
    // No prefetch of the next chapter when signed in: loading a reader page marks it as viewed on the account.
    if (n >= pages.length * 0.6 && data.next && !offline && navigator.onLine && !currentSession().loggedIn) void getText(`/reader/en/${data.next}/`).catch(() => undefined);
  };
  setCurrent(resumePage);
  save(true);

  const io = new IntersectionObserver(
    (ents) => {
      for (const e of ents) if (e.isIntersecting) setCurrent(Number((e.target as HTMLElement).dataset.n));
    },
    paged ? { root: pagesEl, threshold: 0.6 } : { rootMargin: '-45% 0px -45% 0px' },
  );
  pagesEl.querySelectorAll('.page').forEach((p) => io.observe(p));
  const endIo = new IntersectionObserver(
    (ents) => ents.some((e) => e.isIntersecting) && (setCurrent(pages.length), setBars(false)),
    paged ? { root: pagesEl, threshold: 0.6 } : {},
  );
  const endEl = pagesEl.querySelector('.chapter-end');
  if (endEl) endIo.observe(endEl);

  const jump = (n: number, smooth = false) => {
    const p = pagesEl.querySelector<HTMLElement>(`.page[data-n="${n}"]`);
    if (!p) return;
    if (paged) p.scrollIntoView({ inline: 'start', block: 'nearest', behavior: smooth ? 'smooth' : 'auto' });
    else window.scrollTo({ top: p.offsetTop - 4, behavior: smooth ? 'smooth' : 'auto' });
  };
  const seek = (n: number) => {
    const imgs = [...pagesEl.querySelectorAll<HTMLImageElement>('.page img')].slice(0, n);
    imgs.forEach((i) => i.removeAttribute('loading'));
    jump(n);
    void settle(imgs).then(() => jump(n));
  };
  // Touch/mouse on a wrapper: native range dragging gets cancelled by Android WebView.
  const track = el.querySelector<HTMLElement>('#track')!;
  const preview = (x: number) => {
    const r = track.getBoundingClientRect();
    const t = Math.min(1, Math.max(0, (x - r.left) / r.width));
    const n = Math.round(1 + t * (pages.length - 1));
    slider.value = String(n);
    pc.textContent = `${n} / ${pages.length}`;
  };
  const start = (x: number) => ((slider.dataset.drag = '1'), preview(x));
  const finish = (commit: boolean) => {
    if (!slider.dataset.drag) return;
    delete slider.dataset.drag;
    if (commit) seek(Number(slider.value));
    else (slider.value = String(current)), (pc.textContent = `${current} / ${pages.length}`);
  };
  track.addEventListener('touchstart', (e) => (e.preventDefault(), start(e.touches[0].clientX)), { passive: false });
  track.addEventListener('touchmove', (e) => (e.preventDefault(), preview(e.touches[0].clientX)), { passive: false });
  track.addEventListener('touchend', (e) => (e.preventDefault(), finish(true)), { passive: false });
  track.addEventListener('touchcancel', () => finish(false));
  const onMouseMove = (e: MouseEvent) => slider.dataset.drag && preview(e.clientX);
  const onMouseUp = () => finish(true);
  track.addEventListener('mousedown', (e) => (e.preventDefault(), start(e.clientX)));
  window.addEventListener('mousemove', onMouseMove);
  window.addEventListener('mouseup', onMouseUp);

  if (resumePage > 1) {
    toast(`Resumed at page ${resumePage}`);
    const imgs = [...pagesEl.querySelectorAll<HTMLImageElement>('.page img')].slice(0, resumePage);
    jump(resumePage);
    void settle(imgs).then(() => jump(resumePage));
  }

  // Tap the middle of the screen to toggle bars; tap top/bottom thirds to scroll by a screen.
  pagesEl.addEventListener('click', (e) => {
    if ((e.target as HTMLElement).closest('.chapter-end')) return;
    if (paged) {
      // Tap the sides to turn pages (following the reading direction), the middle to toggle bars.
      const x = e.clientX / window.innerWidth;
      if (x > 0.3 && x < 0.7) return setBars(!barsHidden);
      const forward = x >= 0.7 !== rtl;
      const cells = [...pagesEl.children] as HTMLElement[];
      const i = Math.round(Math.abs(pagesEl.scrollLeft) / pagesEl.clientWidth);
      cells[Math.min(cells.length - 1, Math.max(0, i + (forward ? 1 : -1)))]?.scrollIntoView({ inline: 'start', block: 'nearest', behavior: 'smooth' });
      return;
    }
    const y = e.clientY / window.innerHeight;
    if (y < 0.25) window.scrollBy({ top: -window.innerHeight * 0.8, behavior: 'smooth' });
    else if (y > 0.75) window.scrollBy({ top: window.innerHeight * 0.8, behavior: 'smooth' });
    else setBars(!barsHidden);
  });
  let lastY = window.scrollY;
  const onScroll = () => {
    const y = window.scrollY;
    if (Math.abs(y - lastY) > 30) {
      if (y > lastY && y > 200) setBars(true);
      lastY = y;
    }
  };
  window.addEventListener('scroll', onScroll, { passive: true });
  if (native && s.keepScreenOn) KeepAwake.keepAwake().catch(() => undefined);

  return () => {
    save(true);
    io.disconnect();
    endIo.disconnect();
    window.removeEventListener('scroll', onScroll);
    window.removeEventListener('mousemove', onMouseMove);
    window.removeEventListener('mouseup', onMouseUp);
    objectUrls.forEach((u) => URL.revokeObjectURL(u));
    if (native) KeepAwake.allowSleep().catch(() => undefined);
  };
}

function settle(imgs: HTMLImageElement[]): Promise<void> {
  const all = Promise.all(imgs.map((i) => (i.complete ? null : new Promise((r) => (i.addEventListener('load', r, { once: true }), i.addEventListener('error', r, { once: true }))))));
  return Promise.race([all.then(() => undefined), new Promise<void>((r) => setTimeout(r, 8000))]);
}
