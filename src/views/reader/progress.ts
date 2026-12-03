import type { ChapterData } from '../../api';
import { markRead } from '../../sync';
import * as store from '../../store';
import { toast } from '../../ui';
import { endObserverOptions, jump, pageObserverOptions, type Mode } from './modes';
import { pageImages, settle } from './pages';

/** Page to reopen a chapter at: the saved one when the chapter was left in the middle, else the first. */
export function resumePageFor(slug: string, id: string, pageCount: number): number {
  const hist = store.historyFor(slug);
  return hist?.chapterId === id && hist.page > 1 && hist.page < pageCount ? hist.page : 1;
}

export interface Progress {
  /** Writes the position to the history (throttled unless `force`). */
  save(force?: boolean): void;
  destroy(): void;
}

/**
 * Follows the current page: page counter and slider, history entry, read marker at the last page,
 * seeking with the slider and resuming where the chapter was left.
 */
export function trackProgress(o: {
  el: HTMLElement;
  pagesEl: HTMLElement;
  mode: Mode;
  slug: string;
  id: string;
  title: string;
  cover: string;
  data: ChapterData;
  pageCount: number;
  offline: boolean;
  resumePage: number;
  /** Called each time the current page changes. */
  onPage(n: number): void;
  /** Called when the end-of-chapter panel comes on screen. */
  onEnd(): void;
}): Progress {
  const { el, pagesEl, mode, slug, id, pageCount } = o;
  const slider = el.querySelector<HTMLInputElement>('#slider')!;
  const pc = el.querySelector('#pc')!;
  slider.max = String(pageCount);

  let current = o.resumePage;
  let lastSaved = 0;
  const save = (force = false) => {
    if (!force && Date.now() - lastSaved < 1500) return;
    lastSaved = Date.now();
    store.recordProgress({ slug, title: o.title, cover: o.cover, chapterId: id, chapterName: o.data.name, page: current, pageCount });
  };
  const setCurrent = (n: number) => {
    if (n === current && pc.textContent !== '–') return;
    current = n;
    if (slider.dataset.drag) return save();
    pc.textContent = `${n} / ${pageCount}`;
    slider.value = String(n);
    save();
    if (n >= pageCount) {
      // Reading online while signed in already marks the chapter as viewed on the account.
      if (o.offline) void markRead(slug, [id], true);
      else store.setRead(slug, [id], true);
      save(true);
    }
    o.onPage(n);
  };
  setCurrent(o.resumePage);
  save(true);

  const io = new IntersectionObserver(
    (ents) => {
      for (const e of ents) if (e.isIntersecting) setCurrent(Number((e.target as HTMLElement).dataset.n));
    },
    pageObserverOptions(pagesEl, mode),
  );
  pagesEl.querySelectorAll('.page').forEach((p) => io.observe(p));
  const endIo = new IntersectionObserver((ents) => ents.some((e) => e.isIntersecting) && (setCurrent(pageCount), o.onEnd()), endObserverOptions(pagesEl, mode));
  const endEl = pagesEl.querySelector('.chapter-end');
  if (endEl) endIo.observe(endEl);

  // Go to a page: everything before it must be loaded first, or the layout above keeps moving.
  const seek = (n: number) => {
    const imgs = pageImages(pagesEl).slice(0, n);
    imgs.forEach((i) => i.removeAttribute('loading'));
    jump(pagesEl, mode, n);
    void settle(imgs).then(() => jump(pagesEl, mode, n));
  };
  // Touch/mouse on a wrapper: native range dragging gets cancelled by Android WebView.
  const track = el.querySelector<HTMLElement>('#track')!;
  const preview = (x: number) => {
    const r = track.getBoundingClientRect();
    const t = Math.min(1, Math.max(0, (x - r.left) / r.width));
    const n = Math.round(1 + t * (pageCount - 1));
    slider.value = String(n);
    pc.textContent = `${n} / ${pageCount}`;
  };
  const start = (x: number) => ((slider.dataset.drag = '1'), preview(x));
  const finish = (commit: boolean) => {
    if (!slider.dataset.drag) return;
    delete slider.dataset.drag;
    if (commit) seek(Number(slider.value));
    else {
      slider.value = String(current);
      pc.textContent = `${current} / ${pageCount}`;
    }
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

  if (o.resumePage > 1) {
    toast(`Resumed at page ${o.resumePage}`);
    const imgs = pageImages(pagesEl).slice(0, o.resumePage);
    jump(pagesEl, mode, o.resumePage);
    void settle(imgs).then(() => jump(pagesEl, mode, o.resumePage));
  }

  return {
    save,
    destroy() {
      save(true);
      io.disconnect();
      endIo.disconnect();
      window.removeEventListener('mousemove', onMouseMove);
      window.removeEventListener('mouseup', onMouseUp);
    },
  };
}
