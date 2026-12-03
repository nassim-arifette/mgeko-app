import { logError } from '../log';
import { KeepAwake } from '@capacitor-community/keep-awake';
import { chapter, manga, type ChapterData } from '../api';
import { native } from '../http';
import { back, navigate, reload, type Ctx } from '../router';
import * as store from '../store';
import * as dl from '../downloads';
import { errorBox, icon } from '../ui';
import { chapterEndHtml, mountChapterEnd } from './reader/chapterEnd';
import { bindNavigation, openOptions, pagesClass, readingMode } from './reader/modes';
import { bindImageRetry, pagesHtml } from './reader/pages';
import { preloadedChapter, preloadNextChapter, preloadPages } from './reader/preload';
import { resumePageFor, trackProgress } from './reader/progress';
import { setupZoom } from './reader/zoom';

/**
 * Reader screen. This file loads the chapter and wires the parts, which live in ./reader:
 * modes (vertical / paged, navigation, options sheet), zoom, pages (images), progress (resume, slider,
 * history), preload (pages ahead, next chapter) and chapterEnd (next chapter, reactions, comments).
 */
export async function readerView({ el, params }: Ctx) {
  const { slug, chapter: id } = params;
  const s = store.settings();
  const mode = readingMode(s);
  el.classList.add('reader');
  el.innerHTML = `
    <header class="rbar top" id="top">
      <button class="icon-btn" id="back" aria-label="Back">${icon('back')}</button>
      <div class="rtitle"><b id="mt">…</b><span id="ct"></span></div>
      <button class="icon-btn" id="ropts" aria-label="Reading options">${icon('settings')}</button>
      <button class="icon-btn" id="info" aria-label="Series">${icon('list')}</button>
    </header>
    <div class="${pagesClass(mode, s.readerGap)}" id="pages"><div class="reader-loading"><div class="spinner"></div></div></div>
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
  let barsHidden = false;
  const bars = {
    hidden: () => barsHidden,
    set(hide: boolean) {
      barsHidden = hide;
      top.classList.toggle('hide', hide);
      bottom.classList.toggle('hide', hide);
    },
  };
  el.querySelector('#back')!.addEventListener('click', () => back('#/manga/' + encodeURIComponent(slug)));
  el.querySelector('#info')!.addEventListener('click', () => navigate('#/manga/' + encodeURIComponent(slug)));

  const zoom = setupZoom(pagesEl, mode.paged);
  let saveProgress = (_force?: boolean) => {};
  el.querySelector('#ropts')!.addEventListener('click', () =>
    openOptions(mode, zoom, (m) => {
      saveProgress(true);
      store.updateSettings({ readerMode: m });
      void reload();
    }),
  );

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
      data = (await preloadedChapter(slug, id)) ?? (await chapter(id));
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
  } else if (navigator.onLine)
    void manga(slug)
      .then(store.cacheDetail)
      .catch((e) => logError('reader.series', e));

  el.querySelector('#mt')!.textContent = title;
  el.querySelector('#ct')!.textContent = data.name + (offline ? ' · offline' : '');
  const prevBtn = el.querySelector<HTMLButtonElement>('#prev')!;
  const nextBtn = el.querySelector<HTMLButtonElement>('#next')!;
  prevBtn.disabled = !data.prev;
  nextBtn.disabled = !data.next;
  const goChapter = (cid: string | null) => cid && navigate(`#/read/${encodeURIComponent(slug)}/${encodeURIComponent(cid)}`, true);
  prevBtn.addEventListener('click', () => goChapter(data.prev));
  nextBtn.addEventListener('click', () => goChapter(data.next));

  const resumePage = resumePageFor(slug, id, pages.length);
  pagesEl.innerHTML = pagesHtml(pages, Math.max(3, resumePage + 1)) + chapterEndHtml(slug, data, !!offline);
  mountChapterEnd(el, pagesEl, mode, id, data, () => goChapter(data.next));
  bindImageRetry(pagesEl);

  const progress = trackProgress({
    el,
    pagesEl,
    mode,
    slug,
    id,
    title,
    cover: coverUrl,
    data,
    pageCount: pages.length,
    offline: !!offline,
    resumePage,
    onPage(n) {
      preloadPages(pagesEl, n);
      if (n >= pages.length * 0.6 && data.next && !offline) preloadNextChapter(slug, data.next);
    },
    onEnd: () => bars.set(false),
  });
  saveProgress = progress.save;

  const offNavigation = bindNavigation(pagesEl, mode, bars);
  if (native && s.keepScreenOn) KeepAwake.keepAwake().catch(() => undefined);

  return () => {
    progress.destroy();
    offNavigation();
    objectUrls.forEach((u) => URL.revokeObjectURL(u));
    if (native) KeepAwake.allowSleep().catch(() => undefined);
  };
}
