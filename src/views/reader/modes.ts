import * as store from '../../store';
import type { Zoom } from './zoom';

type ModeKey = store.Settings['readerMode'];

/** The reading mode in use: vertical scroll, or one page per screen turning left-to-right / right-to-left. */
export interface Mode {
  key: ModeKey;
  paged: boolean;
  rtl: boolean;
}

const MODES = [
  ['vertical', 'Vertical scroll'],
  ['paged-ltr', 'Page by page · left to right'],
  ['paged-rtl', 'Page by page · right to left'],
] as const;

export function readingMode(s: store.Settings): Mode {
  return { key: s.readerMode, paged: s.readerMode !== 'vertical', rtl: s.readerMode === 'paged-rtl' };
}

/** Classes of the pages container for a mode. */
export function pagesClass(mode: Mode, gap: boolean): string {
  return `pages ${gap ? 'gap' : ''} ${mode.paged ? 'paged' : ''} ${mode.rtl ? 'rtl' : ''}`;
}

/** Options sheet: reading mode and zoom. `onMode` is called when another mode is picked. */
export function openOptions(mode: Mode, zoom: Zoom, onMode: (m: ModeKey) => void) {
  const sh = document.createElement('div');
  sh.className = 'sheet-backdrop';
  sh.innerHTML = `<div class="sheet"><div class="grab"></div><h3>Reading options</h3>
      <div class="menu">${MODES.map(([k, l]) => `<button class="menu-item ${k === mode.key ? 'on' : ''}" data-mode="${k}">${l}</button>`).join('')}</div>
      ${zoom.controlsHtml}</div>`;
  zoom.bindControls(sh);
  sh.addEventListener('click', (e) => {
    const t = e.target as HTMLElement;
    if (t.closest('[data-z]')) return;
    const m = t.closest<HTMLElement>('[data-mode]')?.dataset.mode as ModeKey | undefined;
    if (m || t === sh) {
      sh.classList.remove('show');
      setTimeout(() => sh.remove(), 200);
      if (m && m !== mode.key) onMode(m);
    }
  });
  document.body.appendChild(sh);
  requestAnimationFrame(() => sh.classList.add('show'));
}

/** Brings page `n` (1-based) into view. */
export function jump(pagesEl: HTMLElement, mode: Mode, n: number, smooth = false) {
  const p = pagesEl.querySelector<HTMLElement>(`.page[data-n="${n}"]`);
  if (!p) return;
  if (mode.paged) p.scrollIntoView({ inline: 'start', block: 'nearest', behavior: smooth ? 'smooth' : 'auto' });
  else window.scrollTo({ top: p.offsetTop - 4, behavior: smooth ? 'smooth' : 'auto' });
}

/** IntersectionObserver options that tell which page is the current one. */
export function pageObserverOptions(pagesEl: HTMLElement, mode: Mode): IntersectionObserverInit {
  return mode.paged ? { root: pagesEl, threshold: 0.6 } : { rootMargin: '-45% 0px -45% 0px' };
}

/** IntersectionObserver options that tell when the end-of-chapter panel is on screen. */
export function endObserverOptions(pagesEl: HTMLElement, mode: Mode): IntersectionObserverInit {
  return mode.paged ? { root: pagesEl, threshold: 0.6 } : {};
}

export interface Bars {
  hidden(): boolean;
  set(hide: boolean): void;
}

/**
 * Tap and scroll navigation. Paged: tap the sides to turn pages (following the reading direction), the
 * middle to toggle the bars. Vertical: tap the top/bottom quarters to scroll by a screen, the middle to
 * toggle the bars; scrolling down hides them. Returns a cleanup function.
 */
export function bindNavigation(pagesEl: HTMLElement, mode: Mode, bars: Bars): () => void {
  pagesEl.addEventListener('click', (e) => {
    if ((e.target as HTMLElement).closest('.chapter-end')) return;
    if (mode.paged) {
      const x = e.clientX / window.innerWidth;
      if (x > 0.3 && x < 0.7) return bars.set(!bars.hidden());
      const forward = x >= 0.7 !== mode.rtl;
      const cells = [...pagesEl.children] as HTMLElement[];
      const i = Math.round(Math.abs(pagesEl.scrollLeft) / pagesEl.clientWidth);
      cells[Math.min(cells.length - 1, Math.max(0, i + (forward ? 1 : -1)))]?.scrollIntoView({ inline: 'start', block: 'nearest', behavior: 'smooth' });
      return;
    }
    const y = e.clientY / window.innerHeight;
    if (y < 0.25) window.scrollBy({ top: -window.innerHeight * 0.8, behavior: 'smooth' });
    else if (y > 0.75) window.scrollBy({ top: window.innerHeight * 0.8, behavior: 'smooth' });
    else bars.set(!bars.hidden());
  });
  let lastY = window.scrollY;
  const onScroll = () => {
    const y = window.scrollY;
    if (Math.abs(y - lastY) > 30) {
      if (y > lastY && y > 200) bars.set(true);
      lastY = y;
    }
  };
  window.addEventListener('scroll', onScroll, { passive: true });
  return () => window.removeEventListener('scroll', onScroll);
}
