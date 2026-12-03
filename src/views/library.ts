import { currentSession } from '../account';
import type { Ctx } from '../router';
import * as store from '../store';
import { card, emptyBox, esc, icon, syncKeyed, timeAgo, toast } from '../ui';
import { syncBookmarks } from '../sync';
import { refreshLibrary } from '../releases';

type Sort = 'updated' | 'read' | 'unread' | 'az';
const SORTS = [
  ['updated', 'Updated'],
  ['read', 'Last read'],
  ['unread', 'New first'],
  ['az', 'A–Z'],
] as const;
let sort: Sort = 'updated';
let refreshing = false;
let query = '';

/** Lower case, without accents or punctuation, so "shepherds" finds "The Shepherd's…". */
const fold = (s: string) =>
  s
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/['’`]/g, '')
    .replace(/[^a-z0-9]+/g, ' ')
    .trim();

export function libraryView({ el }: Ctx) {
  el.innerHTML = `
    <header class="topbar"><h1>Library</h1><div class="row-btns" id="lbtns"></div></header>
    <div class="search-field lib-search" id="lsearch" hidden>${icon('search')}<input type="search" id="lq" placeholder="Search your library" autocomplete="off" enterkeyhint="search"><button class="clear" id="lclear" aria-label="Clear search" hidden>${icon('x')}</button></div>
    <div class="seg wide" id="sorts" hidden>${SORTS.map(([k, l]) => `<button data-s="${k}">${l}</button>`).join('')}</div>
    <div class="grid" id="lgrid" hidden></div>
    <div id="lnone" hidden></div>
    <div id="lempty" hidden></div>`;
  const btns = el.querySelector<HTMLElement>('#lbtns')!;
  const sorts = el.querySelector<HTMLElement>('#sorts')!;
  const grid = el.querySelector<HTMLElement>('#lgrid')!;
  const empty = el.querySelector<HTMLElement>('#lempty')!;
  const search = el.querySelector<HTMLElement>('#lsearch')!;
  const input = el.querySelector<HTMLInputElement>('#lq')!;
  const clear = el.querySelector<HTMLElement>('#lclear')!;
  const none = el.querySelector<HTMLElement>('#lnone')!;
  input.value = query;
  let loggedIn: boolean | undefined;

  // Each part is only touched when its content changes; cards are updated one by one, by series.
  const draw = () => {
    const lib = Object.values(store.library());
    const s = currentSession();
    if (s.loggedIn !== loggedIn) {
      loggedIn = s.loggedIn;
      btns.innerHTML = `${loggedIn ? `<button class="icon-btn" id="sync" aria-label="Import from account">${icon('cloud')}</button>` : ''}
        <button class="icon-btn" id="refresh" aria-label="Check for new chapters">${icon('refresh')}</button>`;
      empty.innerHTML =
        emptyBox('heart', 'Your library is empty', 'Add series with the heart button on their page.') +
        (loggedIn ? `<div class="center"><button class="btn primary" id="sync2">${icon('cloud')} Import my mgeko bookmarks</button></div>` : '');
    }
    btns.querySelector('#refresh')!.classList.toggle('spin', refreshing);
    search.hidden = sorts.hidden = grid.hidden = !lib.length;
    clear.hidden = !query;
    empty.hidden = !!lib.length;
    for (const b of sorts.querySelectorAll<HTMLElement>('[data-s]')) b.classList.toggle('on', b.dataset.s === sort);

    const hist = Object.fromEntries(store.history().map((h) => [h.slug, h.updatedAt]));
    const words = fold(query).split(' ').filter(Boolean);
    const items = lib
      .filter((e) => {
        const t = fold(e.title);
        return words.every((w) => t.includes(w));
      })
      .map((e) => ({ e, fresh: !!e.latestId && !store.readSet(e.slug).has(e.latestId), read: hist[e.slug] ?? 0, updated: e.latestAt ?? 0, order: e.latestOrder ?? 0 }))
      .sort((a, b) => {
        if (sort === 'az') return a.e.title.localeCompare(b.e.title);
        if (sort === 'unread') return Number(b.fresh) - Number(a.fresh) || b.order - a.order || b.updated - a.updated;
        if (sort === 'read') return b.read - a.read || b.e.addedAt - a.e.addedAt;
        return b.order - a.order || b.updated - a.updated || b.e.addedAt - a.e.addedAt;
      });
    none.hidden = !lib.length || !!items.length;
    if (!none.hidden) none.innerHTML = emptyBox('search', 'No series found', `Nothing in your library matches "${esc(query)}".`);
    syncKeyed(
      grid,
      items.map(
        ({ e, fresh }) =>
          [
            e.slug,
            card({ slug: e.slug, title: e.title, cover: e.cover }, { badge: fresh ? 'New' : undefined, sub: [e.latestChapter, timeAgo(e.latestAt)].filter(Boolean).join(' · ') }),
          ] as const,
      ),
    );
  };
  draw();
  // Redraw once at the end of a refresh instead of after every series (keeps the cards from moving around).
  const off = store.onStoreChange(() => !refreshing && draw());
  // Entries saved before release dates were tracked need one refresh to sort by "Updated".
  if (Object.values(store.library()).some((e) => !e.latestOrder || !e.latestId) && navigator.onLine) void refreshAll(draw, true);

  input.addEventListener('input', () => {
    query = input.value;
    draw();
  });
  input.addEventListener('keydown', (e) => e.key === 'Enter' && input.blur());

  el.addEventListener('click', async (e) => {
    const t = e.target as HTMLElement;
    if (t.closest('#lclear')) {
      query = input.value = '';
      input.focus();
      return draw();
    }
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
  refreshing = true;
  draw();
  let news: number;
  try {
    news = (await refreshLibrary()).news;
  } finally {
    refreshing = false;
    draw();
  }
  if (!Object.keys(store.library()).length) return;
  if (!quiet || news) toast(news ? `${news} new chapter${news !== 1 ? 's' : ''}` : 'No new chapters');
}
