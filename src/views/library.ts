import { manga } from '../api';
import { currentSession } from '../account';
import type { Ctx } from '../router';
import * as store from '../store';
import { card, emptyBox, esc, icon, toast } from '../ui';
import { flushPending, pullViewed, syncBookmarks } from '../sync';

/** "3h ago", "2d ago", "5mo ago" for a release time. */
function ago(at?: number): string {
  if (!at) return '';
  const m = Math.max(0, (Date.now() - at) / 60000);
  if (m < 60) return `${Math.max(1, Math.round(m))}min ago`;
  if (m < 1440) return `${Math.round(m / 60)}h ago`;
  if (m < 43200) return `${Math.round(m / 1440)}d ago`;
  if (m < 525600) return `${Math.round(m / 43200)}mo ago`;
  return `${Math.round(m / 525600)}y ago`;
}

type Sort = 'updated' | 'read' | 'unread' | 'az';
let sort: Sort = 'updated';
let refreshing = false;

export function libraryView({ el }: Ctx) {
  let lastHtml = '';
  const draw = () => {
    const lib = Object.values(store.library());
    const hist = Object.fromEntries(store.history().map((h) => [h.slug, h.updatedAt]));
    const items = lib
      .map((e) => ({ e, unread: store.unreadCount(e.slug), fresh: !!e.latestId && !store.readSet(e.slug).has(e.latestId), read: hist[e.slug] ?? 0, updated: e.latestAt ?? 0, order: e.latestOrder ?? 0 }))
      .sort((a, b) => {
        if (sort === 'az') return a.e.title.localeCompare(b.e.title);
        if (sort === 'unread') return Number(b.fresh) - Number(a.fresh) || b.order - a.order || b.updated - a.updated;
        if (sort === 'read') return b.read - a.read || b.e.addedAt - a.e.addedAt;
        return b.order - a.order || b.updated - a.updated || b.e.addedAt - a.e.addedAt;
      });
    const s = currentSession();
    const html = `
      <header class="topbar"><h1>Library</h1>
        <div class="row-btns">
          ${s.loggedIn ? `<button class="icon-btn" id="sync" aria-label="Import from account">${icon('cloud')}</button>` : ''}
          <button class="icon-btn" id="refresh" aria-label="Check for new chapters">${icon('refresh')}</button>
        </div>
      </header>
      ${
        lib.length
          ? `<div class="seg wide" id="sorts">${(
              [
                ['updated', 'Updated'],
                ['read', 'Last read'],
                ['unread', 'New first'],
                ['az', 'A–Z'],
              ] as const
            )
              .map(([k, l]) => `<button data-s="${k}" class="${k === sort ? 'on' : ''}">${l}</button>`)
              .join('')}</div>
             <div class="grid">${items
               .map(({ e, fresh }) => card({ slug: e.slug, title: e.title, cover: e.cover }, { badge: fresh ? 'New' : undefined, sub: [e.latestChapter, ago(e.latestAt)].filter(Boolean).join(' · ') }))
               .join('')}</div>`
          : emptyBox('heart', 'Your library is empty', 'Add series with the heart button on their page.') +
            (s.loggedIn ? `<div class="center"><button class="btn primary" id="sync2">${icon('cloud')} Import my mgeko bookmarks</button></div>` : '')
      }`;
    if (html !== lastHtml) {
      el.innerHTML = html;
      lastHtml = html;
    }
    el.querySelector('#refresh')?.classList.toggle('spin', refreshing);
  };
  draw();
  // Redraw once at the end of a refresh instead of after every series (avoids flicker).
  const off = store.onStoreChange(() => !refreshing && draw());
  // Entries saved before release dates were tracked need one refresh to sort by "Updated".
  if (Object.values(store.library()).some((e) => !e.latestOrder || !e.latestId) && navigator.onLine) void refreshAll(draw, true);

  el.addEventListener('click', async (e) => {
    const t = e.target as HTMLElement;
    const sb = t.closest<HTMLElement>('[data-s]');
    if (sb) {
      sort = sb.dataset.s as Sort;
      return draw();
    }
    if (t.closest('#refresh')) return refreshAll(draw);
    if (t.closest('#sync, #sync2')) {
      try {
        toast('Importing account bookmarks…');
        const r = await syncBookmarks();
        toast(r.added || r.removed ? `${r.added} added, ${r.removed} removed` : 'Already up to date');
        if (r.added) void refreshAll(draw);
      } catch (err) {
        toast('Import failed: ' + esc(err instanceof Error ? err.message : String(err)));
      }
    }
  });
  const onRefresh = () => void refreshAll(draw);
  window.addEventListener('mg:refresh', onRefresh);
  return () => {
    off();
    window.removeEventListener('mg:refresh', onRefresh);
  };
}

async function refreshAll(draw: () => void, quiet = false) {
  if (refreshing) return;
  await flushPending().catch(() => undefined);
  await syncBookmarks().catch(() => undefined);
  const slugs = Object.keys(store.library());
  if (!slugs.length) return;
  refreshing = true;
  draw();
  let news = 0;
  let i = 0;
  const worker = async () => {
    while (i < slugs.length) {
      const slug = slugs[i++];
      const before = store.library()[slug]?.chapterCount ?? 0;
      try {
        const d = await manga(slug, true);
        store.cacheDetail(d);
        store.updateFavoriteFromDetail(d);
        pullViewed(d);
        if (before && d.chapters.length > before) news += d.chapters.length - before;
      } catch {
        /* keep previous data */
      }
    }
  };
  await Promise.all([worker(), worker(), worker()]);
  refreshing = false;
  draw();
  if (!quiet || news) toast(news ? `${news} new chapter${news !== 1 ? 's' : ''}` : 'No new chapters');
}
