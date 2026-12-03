import { withFallbackHost } from './http';
import type { MangaCard } from './api';

export function esc(s: unknown): string {
  return String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]!);
}

const P = (d: string) => `<path d="${d}"/>`;
const ICONS: Record<string, string> = {
  home: P('M3 10.5 12 3l9 7.5V20a1 1 0 0 1-1 1h-5v-6h-6v6H4a1 1 0 0 1-1-1z'),
  compass: '<circle cx="12" cy="12" r="9"/>' + P('m15.5 8.5-2 5-5 2 2-5z'),
  library: P('M4 4h4v16H4zM10 4h4v16h-4z') + P('m16.5 4.6 3.8-1 4 15.4-3.8 1z'),
  clock: '<circle cx="12" cy="12" r="9"/>' + P('M12 7v5l3 2'),
  download: P('M12 3v12m0 0-4.5-4.5M12 15l4.5-4.5M4 17v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-2'),
  search: '<circle cx="11" cy="11" r="7"/>' + P('m20 20-3.5-3.5'),
  settings:
    '<circle cx="12" cy="12" r="3"/>' +
    P(
      'M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z',
    ),
  back: P('M15 18 9 12l6-6'),
  chevronRight: P('m9 18 6-6-6-6'),
  heart: P('M19 14c1.5-1.5 3-3.2 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.8 0-3 .5-4.5 2-1.5-1.5-2.7-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4 3 5.5l7 7z'),
  play: P('M7 4v16l13-8z'),
  star: P('m12 2 3.1 6.3 6.9 1-5 4.9 1.2 6.8L12 17.8 5.8 21l1.2-6.8-5-4.9 6.9-1z'),
  eye: P('M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z') + '<circle cx="12" cy="12" r="3"/>',
  check: P('M20 6 9 17l-5-5'),
  checkAll: P('M18 6 7 17l-5-5') + P('m22 10-7.5 7.5L13 16'),
  trash: P('M3 6h18M8 6V4h8v2m-9 0 1 14h8l1-14'),
  x: P('M18 6 6 18M6 6l12 12'),
  link: P('M10 13a5 5 0 0 0 7.5.5l3-3a5 5 0 0 0-7-7l-1.7 1.7') + P('M14 11a5 5 0 0 0-7.5-.5l-3 3a5 5 0 0 0 7 7l1.7-1.7'),
  sort: P('M7 4v16m0 0-3-3m3 3 3-3M17 20V4m0 0-3 3m3-3 3 3'),
  refresh: P('M21 12a9 9 0 1 1-2.6-6.4L21 8') + P('M21 3v5h-5'),
  user: '<circle cx="12" cy="8" r="4"/>' + P('M4 21a8 8 0 0 1 16 0'),
  logout: P('M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4m7 14 5-5-5-5m5 5H9'),
  filter: P('M3 5h18l-7 8.5V19l-4 2v-7.5z'),
  prev: P('M11 17 6 12l5-5M18 17l-5-5 5-5'),
  next: P('m13 17 5-5-5-5M6 17l5-5-5-5'),
  list: P('M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01'),
  cloud: P('M17.5 19H9a7 7 0 1 1 6.7-9h1.8a4.5 4.5 0 1 1 0 9z'),
  alert: '<circle cx="12" cy="12" r="9"/>' + P('M12 8v4m0 4h.01'),
  spark: P('M12 3v4M12 17v4M3 12h4M17 12h4M5.6 5.6l2.8 2.8M15.6 15.6l2.8 2.8M5.6 18.4l2.8-2.8M15.6 8.4l2.8-2.8'),
  comment: P('M21 12a8 8 0 0 1-11.6 7.1L3 21l1.9-6.4A8 8 0 1 1 21 12z'),
  thumbUp: P('M7 10v11H3V10zM7 10l4-7a2 2 0 0 1 3 2l-1 5h6a2 2 0 0 1 2 2.3l-1.4 7A2 2 0 0 1 17.6 21H7'),
  thumbDown: P('M17 14V3h4v11zM17 14l-4 7a2 2 0 0 1-3-2l1-5H5a2 2 0 0 1-2-2.3l1.4-7A2 2 0 0 1 6.4 3H17'),
  reply: P('M9 14 4 9l5-5M4 9h11a5 5 0 0 1 5 5v6'),
  bell: P('M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9M10.3 21a1.9 1.9 0 0 0 3.4 0'),
  edit: P('M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4z'),
  wifiOff: P('M2 2l20 20M8.5 16.5a5 5 0 0 1 7 0M2 8.8a15 15 0 0 1 4.2-2.7M10.7 5.1A15 15 0 0 1 22 8.8M5 12.9a10 10 0 0 1 5.2-2.8M19 12.9a10 10 0 0 0-1.7-1.2M12 20h.01'),
};

export function icon(name: keyof typeof ICONS | string, cls = ''): string {
  const fill = name === 'play' || name === 'star' ? 'currentColor' : 'none';
  return `<svg class="i ${cls}" viewBox="0 0 24 24" fill="${fill}" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${ICONS[name] ?? ''}</svg>`;
}

export function cover(src: string, alt = '', cls = 'cover'): string {
  const fb = withFallbackHost(src);
  return `<img class="${cls}" src="${esc(src)}" alt="${esc(alt)}" loading="lazy" decoding="async" referrerpolicy="no-referrer" onload="this.classList.add('ld')" onerror="if(this.dataset.f!=='1'){this.dataset.f='1';this.src='${esc(fb)}'}else{this.classList.add('ld','broken')}">`;
}

export function card(m: MangaCard, opts: { badge?: string; sub?: string } = {}): string {
  const sub = opts.sub ?? m.latest ?? '';
  return `<a class="card" href="#/manga/${encodeURIComponent(m.slug)}">
    <div class="card-cover">${cover(m.cover, m.title)}
      ${m.rating ? `<span class="pill rating">${icon('star')}${m.rating.toFixed(1)}</span>` : ''}
      ${opts.badge ? `<span class="pill badge">${esc(opts.badge)}</span>` : ''}
    </div>
    <div class="card-title">${esc(m.title)}</div>
    ${sub ? `<div class="card-sub">${esc(sub)}</div>` : ''}
  </a>`;
}

export function skeletonCards(n: number, row = false): string {
  return Array.from(
    { length: n },
    () => `<div class="card skel${row ? '' : ''}"><div class="card-cover"></div><div class="skel-line"></div><div class="skel-line short"></div></div>`,
  ).join('');
}

export function errorBox(e: unknown, retryLabel = 'Retry'): string {
  const offline = typeof navigator !== 'undefined' && !navigator.onLine;
  const msg = offline ? 'No internet connection.' : e instanceof Error ? e.message : String(e);
  return `<div class="empty">${icon(offline ? 'wifiOff' : 'alert', 'big')}<p>${esc(msg)}</p><button class="btn" data-action="retry">${esc(retryLabel)}</button></div>`;
}

export function emptyBox(iconName: string, title: string, text = ''): string {
  return `<div class="empty">${icon(iconName, 'big')}<h3>${esc(title)}</h3>${text ? `<p>${esc(text)}</p>` : ''}</div>`;
}

let toastTimer: number | undefined;
export function toast(msg: string) {
  let el = document.getElementById('toast');
  if (!el) {
    el = document.createElement('div');
    el.id = 'toast';
    document.body.appendChild(el);
  }
  el.textContent = msg;
  el.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = window.setTimeout(() => el!.classList.remove('show'), 2400);
}

/** Compact relative time for an epoch-ms timestamp: "12min ago", "21h ago", "2d ago", "5mo ago", "1y ago" ('' when unknown). */
export function timeAgo(at?: number): string {
  if (!at) return '';
  const m = Math.max(0, (Date.now() - at) / 60000);
  if (m < 1) return 'just now';
  if (m < 60) return `${Math.round(m)}min ago`;
  if (m < 1440) return `${Math.round(m / 60)}h ago`;
  if (m < 43200) return `${Math.round(m / 1440)}d ago`;
  if (m < 525600) return `${Math.round(m / 43200)}mo ago`;
  return `${Math.round(m / 525600)}y ago`;
}

/**
 * Makes `container` show `items` (key + HTML of one element each) in order, touching only what changed:
 * elements whose HTML is unchanged are kept (and moved if needed), the others are replaced, stale ones removed.
 */
export function syncKeyed(container: HTMLElement, items: (readonly [key: string, html: string])[]) {
  const old = new Map<string, HTMLElement & { _html?: string }>();
  for (const c of [...container.children] as HTMLElement[]) {
    if (c.dataset.key !== undefined) old.set(c.dataset.key, c);
    else c.remove();
  }
  let at = container.firstElementChild;
  for (const [key, html] of items) {
    let node = old.get(key);
    old.delete(key);
    if (!node || node._html !== html) {
      const t = document.createElement('template');
      t.innerHTML = html.trim();
      const fresh = t.content.firstElementChild as HTMLElement & { _html?: string };
      fresh.dataset.key = key;
      fresh._html = html;
      if (node) {
        if (at === node) at = fresh;
        node.replaceWith(fresh);
      }
      node = fresh;
    }
    if (node === at) at = at.nextElementSibling;
    else container.insertBefore(node, at);
  }
  for (const n of old.values()) n.remove();
}

/** Shortens the site's relative dates ("1 week, 1 day") to "1 week ago". */
export function shortAgo(s: string): string {
  if (!s) return '';
  const map: Record<string, [string, string]> = {
    year: ['year', 'years'],
    month: ['month', 'months'],
    week: ['week', 'weeks'],
    day: ['day', 'days'],
    hour: ['hour', 'hours'],
    minute: ['min', 'min'],
    second: ['s', 's'],
  };
  const first = s.split(',')[0].trim();
  const m = first.match(/^(\d+)\s+(year|month|week|day|hour|minute|second)s?/i);
  if (!m) return s;
  const n = Number(m[1]);
  const [one, many] = map[m[2].toLowerCase()];
  return `${n} ${n > 1 ? many : one} ago`;
}

export function formatBytes(n: number): string {
  if (n < 1024 * 1024) return `${Math.round(n / 1024)} KB`;
  return `${(n / 1024 / 1024).toFixed(1)} MB`;
}

export function statusLabel(s: string): string {
  const k = s.toLowerCase();
  if (k.startsWith('ongoing')) return 'Ongoing';
  if (k.startsWith('completed')) return 'Completed';
  if (k.startsWith('hiatus')) return 'Hiatus';
  return s;
}

export function confirmSheet(title: string, text: string, okLabel = 'Confirm', danger = false): Promise<boolean> {
  return new Promise((resolve) => {
    const el = document.createElement('div');
    el.className = 'sheet-backdrop';
    el.innerHTML = `<div class="sheet"><h3>${esc(title)}</h3><p>${esc(text)}</p><div class="sheet-actions">
      <button class="btn ghost" data-r="0">Cancel</button><button class="btn ${danger ? 'danger' : 'primary'}" data-r="1">${esc(okLabel)}</button></div></div>`;
    el.addEventListener('click', (e) => {
      const b = (e.target as HTMLElement).closest('[data-r]') as HTMLElement | null;
      if (b || e.target === el) {
        el.classList.remove('show');
        setTimeout(() => el.remove(), 200);
        resolve(b?.dataset.r === '1');
      }
    });
    document.body.appendChild(el);
    requestAnimationFrame(() => el.classList.add('show'));
  });
}
