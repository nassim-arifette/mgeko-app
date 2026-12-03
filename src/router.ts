import { syncStatusBar } from './theme';
import { expire, ios } from './http';
import { logError } from './log';
import { icon } from './ui';

export type Cleanup = (() => void) | void;
export interface Ctx {
  params: Record<string, string>;
  query: URLSearchParams;
  el: HTMLElement;
}
type View = (ctx: Ctx) => Cleanup | Promise<Cleanup>;

interface Route {
  re: RegExp;
  keys: string[];
  view: View;
  tab?: string;
  immersive?: boolean;
  /** Pull-to-refresh: 'reload' re-runs the view with fresh data, 'event' only fires `mg:refresh`. */
  refresh?: 'reload' | 'event';
}

const routes: Route[] = [];
const scrolls = new Map<string, number>();
let cleanup: Cleanup;
let current = '';
let token = 0;
let currentRoute: Route | undefined;

export function route(pattern: string, view: View, opts: { tab?: string; immersive?: boolean; refresh?: 'reload' | 'event' } = {}) {
  const keys: string[] = [];
  const re = new RegExp('^' + pattern.replace(/:(\w+)/g, (_, k) => (keys.push(k), '([^/]+)')) + '/?$');
  routes.push({ re, keys, view, ...opts });
}

export function navigate(hash: string, replace = false) {
  if (replace) location.replace(hash);
  else location.hash = hash;
}

export function back(fallback = '#/') {
  if (history.length > 1) history.back();
  else navigate(fallback, true);
}

const TABS = [
  ['home', '#/', 'home', 'Home'],
  ['browse', '#/browse', 'compass', 'Browse'],
  ['library', '#/library', 'library', 'Library'],
  ['history', '#/history', 'clock', 'History'],
  ['downloads', '#/downloads', 'download', 'Offline'],
] as const;

function renderTabs(active?: string) {
  const nav = document.getElementById('tabs')!;
  nav.innerHTML = TABS.map(([k, href, ic, label]) => `<a href="${href}" class="tab ${k === active ? 'on' : ''}" data-tab="${k}">${icon(ic)}<span>${label}</span></a>`).join('');
}

async function render() {
  const hash = location.hash || '#/';
  if (current) scrolls.set(current, window.scrollY);
  const [path, qs] = hash.slice(1).split('?');
  const my = ++token;
  if (typeof cleanup === 'function') cleanup();
  cleanup = undefined;
  current = hash;
  for (const r of routes) {
    const m = (path || '/').match(r.re);
    if (!m) continue;
    const params = Object.fromEntries(r.keys.map((k, i) => [k, decodeURIComponent(m[i + 1])]));
    currentRoute = r;
    document.body.classList.toggle('immersive', !!r.immersive);
    syncStatusBar();
    renderTabs(r.tab);
    const app = document.getElementById('app')!;
    const el = document.createElement('main');
    el.className = 'view';
    app.replaceChildren(el);
    window.scrollTo(0, 0);
    const c = await r.view({ params, query: new URLSearchParams(qs ?? ''), el });
    if (my !== token) {
      if (typeof c === 'function') c();
      return;
    }
    cleanup = c;
    const y = scrolls.get(hash);
    if (y) requestAnimationFrame(() => window.scrollTo(0, y));
    return;
  }
  navigate('#/', true);
}

/** Pull down from the top of a refreshable screen to reload it. */
function initPullToRefresh() {
  const THRESHOLD = 70;
  const ind = document.createElement('div');
  ind.id = 'ptr';
  ind.innerHTML = icon('refresh');
  document.body.appendChild(ind);
  let startY = 0;
  let startX = 0;
  let pull = 0;
  let active = false;
  let busy = false;
  const set = (y: number) => {
    ind.style.transform = `translate(-50%, ${y}px) rotate(${y * 4}deg)`;
    ind.style.opacity = String(Math.min(1, y / 40));
  };
  window.addEventListener(
    'touchstart',
    (e) => {
      active = !busy && !!currentRoute?.refresh && window.scrollY <= 0 && e.touches.length === 1 && !document.querySelector('.sheet-backdrop');
      startY = e.touches[0].clientY;
      startX = e.touches[0].clientX;
      pull = 0;
    },
    { passive: true },
  );
  window.addEventListener(
    'touchmove',
    (e) => {
      if (!active) return;
      const dy = e.touches[0].clientY - startY;
      const dx = e.touches[0].clientX - startX;
      if (window.scrollY > 0 || (pull === 0 && Math.abs(dx) > Math.abs(dy))) {
        active = false;
        ind.classList.remove('on');
        return set(0);
      }
      pull = Math.max(0, Math.min(110, dy * 0.5));
      ind.classList.toggle('on', pull >= THRESHOLD);
      ind.style.transition = 'none';
      set(pull);
    },
    { passive: true },
  );
  const end = async () => {
    if (!active) return;
    active = false;
    ind.style.transition = '';
    if (pull < THRESHOLD || !currentRoute?.refresh) {
      ind.classList.remove('on');
      return set(0);
    }
    busy = true;
    ind.classList.add('spin');
    set(THRESHOLD);
    // Ask the site again, but keep the cached pages in case it cannot be reached.
    expire();
    window.dispatchEvent(new CustomEvent('mg:refresh'));
    if (currentRoute.refresh === 'reload') {
      await reload().catch((e) => logError('router.refresh', e));
    } else await new Promise((r) => setTimeout(r, 700));
    ind.classList.remove('spin', 'on');
    set(0);
    busy = false;
  };
  window.addEventListener('touchend', () => void end());
  window.addEventListener('touchcancel', () => void end());
}

/** iOS has no back button: a swipe to the right from the left screen edge presses the screen's back control, as in native apps. Not over the paged reader, where the same swipe turns the page. */
function initEdgeSwipeBack() {
  const EDGE = 24;
  const DISTANCE = 70;
  let startX = 0;
  let startY = 0;
  let active = false;
  window.addEventListener(
    'touchstart',
    (e) => {
      const t = e.touches[0];
      active = e.touches.length === 1 && t.clientX <= EDGE && !(e.target as Element | null)?.closest?.('input, textarea, select, #track, .pages.paged');
      startX = t.clientX;
      startY = t.clientY;
    },
    { passive: true },
  );
  window.addEventListener(
    'touchmove',
    (e) => {
      if (active && e.touches.length !== 1) active = false;
    },
    { passive: true },
  );
  window.addEventListener('touchend', (e) => {
    if (!active) return;
    active = false;
    const t = e.changedTouches[0];
    const dx = t.clientX - startX;
    if (dx < DISTANCE || Math.abs(t.clientY - startY) > dx / 2) return;
    const sheet = document.querySelector<HTMLElement>('.sheet-backdrop');
    if (sheet) sheet.click();
    else document.querySelector<HTMLElement>('#app #back')?.click();
  });
  window.addEventListener('touchcancel', () => (active = false));
}

/** Re-runs the current view from scratch. */
export function reload() {
  scrolls.delete(current);
  current = '';
  return render();
}

export function start() {
  window.addEventListener('hashchange', render);
  initPullToRefresh();
  if (ios) initEdgeSwipeBack();
  void render();
}

export function isRoot() {
  const h = location.hash || '#/';
  return h === '#/' || h === '#';
}
