import { trackingSheet } from './trackers';
import { chapterTime, manga, rateManga, setRemoteBookmark, type MangaDetail, type Chapter } from '../api';
import { currentSession } from '../account';
import { back, type Ctx } from '../router';
import { rememberGenres, rememberRating, similarTo } from '../recommend';
import * as store from '../store';
import * as dl from '../downloads';
import { mountComments } from './comments';
import { virtualList, type VirtualList } from './virtualList';
import { markRead, pullViewed } from '../sync';
import { shortAgo, card, confirmSheet, cover, errorBox, skeletonCards, esc, icon, statusLabel, toast } from '../ui';

let sortAsc = false;
/** Tab shown on the series page, kept across pull-to-refresh. */
let openTab = { slug: '', tab: 'chapters' };

export async function mangaView({ el, params }: Ctx) {
  const slug = params.slug;
  el.innerHTML = `<header class="topbar float"><button class="icon-btn glass" id="back" aria-label="Back">${icon('back')}</button></header>
    <div class="hero skel-hero"><div class="hero-bg"></div><div class="hero-row"><div class="hero-cover skel"></div><div class="hero-meta"><div class="skel-line"></div><div class="skel-line short"></div></div></div></div>
    <div class="pad"><div class="spinner"></div></div>`;
  el.querySelector('#back')!.addEventListener('click', () => back());

  let d: MangaDetail;
  try {
    d = await manga(slug);
    store.cacheDetail(d);
    rememberGenres(d);
    store.updateFavoriteFromDetail(d);
    pullViewed(d);
  } catch (e) {
    const cached = store.cachedDetail(slug);
    if (!cached) {
      el.querySelector('.pad')!.innerHTML = errorBox(e);
      el.querySelector('[data-action=retry]')?.addEventListener('click', () => mangaView({ el, params, query: new URLSearchParams() }));
      return;
    }
    d = cached;
    toast('Offline: showing cached data');
  }

  render(el, d);
  const list = chapterList(el, d);
  // Store and download changes only repaint the favourite button and the chapter rows on screen.
  const update = () => {
    el.querySelector('#fav')?.classList.toggle('fav-on', store.isFavorite(d.slug));
    list.repaint();
  };
  update();
  if (openTab.slug === d.slug && openTab.tab !== 'chapters') queueMicrotask(() => el.querySelector<HTMLElement>(`#mtabs [data-tab=${openTab.tab}]`)?.click());
  const offStore = store.onStoreChange(update);
  const offDl = dl.onDownloadsChange(update);

  el.addEventListener('click', async (e) => {
    const t = e.target as HTMLElement;
    if (t.closest('#back')) return back();
    if (t.closest('#fav')) return toggleFav(d);
    if (t.closest('#more-sum')) return el.querySelector('.summary')!.classList.toggle('open');
    const tab = t.closest<HTMLElement>('[data-tab]')?.dataset.tab;
    if (tab) {
      openTab = { slug: d.slug, tab };
      // Series comments (about the whole series) are separate from each chapter's comments, shown under the chapter.
      const cm = el.querySelector<HTMLElement>('#tab-comments')!;
      const sim = el.querySelector<HTMLElement>('#tab-similar')!;
      el.querySelector<HTMLElement>('#tab-chapters')!.hidden = tab !== 'chapters';
      cm.hidden = tab !== 'comments';
      sim.hidden = tab !== 'similar';
      if (tab === 'similar' && !sim.children.length) void mountSimilar(sim, d);
      el.querySelectorAll<HTMLElement>('#mtabs button').forEach((b) => b.classList.toggle('on', b.dataset.tab === tab));
      if (tab === 'comments' && !cm.children.length) void mountComments(cm, d.commentSlug || d.slug);
      if (tab === 'chapters') {
        list.refresh();
        list.repaint();
      }
      if (t.closest('.topbar')) el.querySelector('#mtabs')!.scrollIntoView({ behavior: 'smooth', block: 'start' });
      return;
    }
    if (t.closest('#sort')) {
      sortAsc = !sortAsc;
      return list.setItems(sortAsc ? [...d.chapters].reverse() : d.chapters);
    }
    if (t.closest('#dlAll')) return downloadMenu(d);
    if (t.closest('#track')) return trackingSheet(d.slug);
    if (t.closest('#rate')) return rateMenu(d);
    if (t.closest('#markAll')) {
      const all = store.readSet(d.slug).size >= d.chapters.length;
      if (await confirmSheet(all ? 'Mark all as unread?' : 'Mark all as read?', `${d.chapters.length} chapters`))
        void syncRead(
          d,
          d.chapters.map((c) => c.id),
          !all,
        );
      return;
    }
    const dlBtn = t.closest<HTMLElement>('[data-dl]');
    if (dlBtn) {
      e.preventDefault();
      const id = dlBtn.dataset.dl!;
      if (dl.isDownloaded(id)) {
        if (await confirmSheet('Delete download?', chapterName(d, id), 'Delete', true)) await dl.deleteDownloaded(id);
      } else if (dl.queued(id)) dl.queued(id)!.state === 'error' ? dl.retry(id) : dl.cancel(id);
      else
        enqueue(
          d,
          d.chapters.filter((c) => c.id === id),
        );
      return;
    }
  });

  el.addEventListener('contextmenu', (e) => {
    const row = (e.target as HTMLElement).closest<HTMLElement>('[data-ch]');
    if (!row) return;
    e.preventDefault();
    chapterMenu(d, row.dataset.ch!);
  });
  return () => {
    offStore();
    offDl();
    list.destroy();
  };
}

async function syncRead(d: MangaDetail, ids: string[], read: boolean) {
  const note = await markRead(d.slug, ids, read);
  if (note) toast(note);
}

async function mountSimilar(box: HTMLElement, d: MangaDetail) {
  box.innerHTML = `<div class="grid">${skeletonCards(6)}</div>`;
  try {
    const items = await similarTo(d);
    box.innerHTML = items.length ? `<div class="grid">${items.map((x) => card(x)).join('')}</div>` : '<p class="muted pad">No similar series found.</p>';
  } catch (e) {
    box.innerHTML = errorBox(e);
    box.querySelector('[data-action=retry]')?.addEventListener('click', () => mountSimilar(box, d));
  }
}

function rateMenu(d: MangaDetail) {
  if (!currentSession().loggedIn) return toast('Sign in to rate this series.');
  if (!d.id) return toast('Rating is unavailable for this series.');
  if ((d.readCount ?? 0) < 20) return toast(`mgeko unlocks rating after 20 chapters read (${d.readCount ?? 0} so far).`);
  sheet(
    'Rate this series',
    [5, 4, 3, 2, 1].map((n) => [
      '★'.repeat(n) + '☆'.repeat(5 - n),
      async () => {
        try {
          await rateManga(d.id!, n);
          rememberRating(d.slug, n);
          toast(`Rated ${n}/5`);
        } catch (e) {
          toast(e instanceof Error ? e.message : String(e));
        }
      },
    ]),
  );
}

function chapterName(d: MangaDetail, id: string) {
  return d.chapters.find((c) => c.id === id)?.name ?? id;
}

function enqueue(d: MangaDetail, chs: Chapter[]) {
  if (!chs.length) return toast('Nothing to download');
  dl.enqueue(chs.map((c) => ({ id: c.id, name: c.name, mangaSlug: d.slug, mangaTitle: d.title, cover: d.cover })));
  toast(chs.length > 1 ? `${chs.length} chapters added to downloads` : 'Download started');
}

function downloadMenu(d: MangaDetail) {
  const read = store.readSet(d.slug);
  const asc = [...d.chapters].reverse();
  const unread = asc.filter((c) => !read.has(c.id) && !dl.isDownloaded(c.id));
  const h = store.historyFor(d.slug);
  const startIdx = h ? asc.findIndex((c) => c.id === h.chapterId) : -1;
  const next10 = (startIdx >= 0 ? asc.slice(startIdx) : unread).filter((c) => !dl.isDownloaded(c.id)).slice(0, 10);
  sheet(`Download`, [
    [`Next 10`, () => enqueue(d, next10)],
    [`All unread (${unread.length})`, () => enqueue(d, unread)],
    [
      `All (${d.chapters.length})`,
      () =>
        enqueue(
          d,
          asc.filter((c) => !dl.isDownloaded(c.id)),
        ),
    ],
  ]);
}

function chapterMenu(d: MangaDetail, id: string) {
  const read = store.readSet(d.slug);
  const idx = d.chapters.findIndex((c) => c.id === id);
  const older = d.chapters.slice(idx).map((c) => c.id);
  sheet(chapterName(d, id), [
    [read.has(id) ? 'Mark as unread' : 'Mark as read', () => syncRead(d, [id], !read.has(id))],
    ['Mark read up to here', () => syncRead(d, older, true)],
    [
      dl.isDownloaded(id) ? 'Delete download' : 'Download',
      () =>
        dl.isDownloaded(id)
          ? dl.deleteDownloaded(id)
          : enqueue(
              d,
              d.chapters.filter((c) => c.id === id),
            ),
    ],
  ]);
}

function sheet(title: string, actions: [string, () => unknown][]) {
  const el = document.createElement('div');
  el.className = 'sheet-backdrop';
  el.innerHTML = `<div class="sheet"><div class="grab"></div><h3>${esc(title)}</h3><div class="menu">${actions
    .map(([l], i) => `<button class="menu-item" data-i="${i}">${esc(l)}</button>`)
    .join('')}</div></div>`;
  el.addEventListener('click', (e) => {
    const b = (e.target as HTMLElement).closest<HTMLElement>('[data-i]');
    if (b || e.target === el) {
      el.classList.remove('show');
      setTimeout(() => el.remove(), 200);
      if (b) actions[Number(b.dataset.i)][1]();
    }
  });
  document.body.appendChild(el);
  requestAnimationFrame(() => el.classList.add('show'));
}

async function toggleFav(d: MangaDetail) {
  const on = !store.isFavorite(d.slug);
  if (on)
    store.addFavorite({
      slug: d.slug,
      title: d.title,
      cover: d.cover,
      chapterCount: d.chapters.length,
      latestChapter: d.chapters[0]?.name,
      latestId: d.chapters[0]?.id,
      latestAt: chapterTime(d.chapters[0]),
      latestOrder: d.chapters[0]?.order,
    });
  else store.removeFavorite(d.slug);
  toast(on ? 'Added to library' : 'Removed from library');
  if (currentSession().loggedIn && d.id) {
    const ok = await setRemoteBookmark(d.id, on).catch(() => false);
    if (ok && on) store.markRemote(d.slug, true);
    if (!ok) toast('Local library updated (account sync failed)');
  }
}

function resumeTarget(d: MangaDetail): { id: string; label: string } | null {
  if (!d.chapters.length) return null;
  const h = store.historyFor(d.slug);
  const read = store.readSet(d.slug);
  if (h && d.chapters.some((c) => c.id === h.chapterId)) {
    if (read.has(h.chapterId) && h.page >= h.pageCount) {
      const i = d.chapters.findIndex((c) => c.id === h.chapterId);
      if (i > 0) return { id: d.chapters[i - 1].id, label: `Continue · ${d.chapters[i - 1].name}` };
    }
    return { id: h.chapterId, label: `Resume · ${h.chapterName}` };
  }
  const first = d.chapters[d.chapters.length - 1];
  return { id: first.id, label: `Start · ${first.name}` };
}

function render(el: HTMLElement, d: MangaDetail) {
  const target = resumeTarget(d);
  el.innerHTML = `
    <header class="topbar float"><button class="icon-btn glass" id="back" aria-label="Back">${icon('back')}</button>
      <button class="icon-btn glass" data-tab="comments" aria-label="Comments">${icon('comment')}</button></header>
    <div class="hero">
      <div class="hero-bg" style="background-image:url('${esc(d.cover)}')"></div>
      <div class="hero-row">
        <div class="hero-cover">${cover(d.cover, d.title)}</div>
        <div class="hero-meta">
          <h1>${esc(d.title)}</h1>
          ${d.altTitle ? `<p class="alt">${esc(d.altTitle)}</p>` : ''}
          ${d.author ? `<p class="muted">${esc(d.author)}</p>` : ''}
          <div class="stats">
            ${d.rating ? `<span class="stat" id="rate" role="button">${icon('star')} ${d.rating.toFixed(1)}${d.ratingCount ? ` <small>(${d.ratingCount})</small>` : ''}</span>` : ''}
            ${d.views ? `<span class="stat">${icon('eye')} ${esc(d.views)}</span>` : ''}
            ${d.status ? `<span class="status-pill ${esc(d.status.toLowerCase())}">${esc(statusLabel(d.status))}</span>` : ''}
          </div>
        </div>
      </div>
    </div>
    <div class="actions">
      ${target ? `<a class="btn primary grow" href="#/read/${encodeURIComponent(d.slug)}/${encodeURIComponent(target.id)}">${icon('play')}<span>${esc(target.label)}</span></a>` : ''}
      <button class="btn square" id="fav" aria-label="Favorite">${icon('heart')}</button>
      <button class="btn square" id="dlAll" aria-label="Download">${icon('download')}</button>
      <button class="btn square" id="track" aria-label="Tracking">${icon('link')}</button>
    </div>
    ${d.genres.length ? `<div class="chips-row">${d.genres.map((g) => `<a class="chip" href="#/browse?include_genres=${encodeURIComponent(g)}&sort=popular_all_time">${esc(g)}</a>`).join('')}</div>` : ''}
    ${d.summary ? `<div class="summary"><p>${esc(d.summary)}</p><button class="link" id="more-sum"></button></div>` : ''}
    <div class="seg wide" id="mtabs"><button data-tab="chapters" class="on">Chapters</button><button data-tab="comments">Comments</button><button data-tab="similar">Similar</button></div>
    <div id="tab-comments" hidden></div>
    <div id="tab-similar" hidden></div>
    <div id="tab-chapters">
    <div class="section-head chapters-head">
      <h2>${d.chapters.length} chapter${d.chapters.length !== 1 ? 's' : ''}</h2>
      <div class="row-btns">
        <button class="icon-btn sm" id="markAll" aria-label="Mark all read">${icon('checkAll')}</button>
        <button class="icon-btn sm" id="sort" aria-label="Sort">${icon('sort')}</button>
      </div>
    </div>
    <ul class="chapters virtual" id="chapters"></ul>
    ${!d.chapters.length ? '<p class="muted pad">No chapters available.</p>' : ''}
    </div>
  `;
  const sum = el.querySelector('.summary');
  if (sum) {
    const p = sum.querySelector('p')!;
    const btn = sum.querySelector<HTMLElement>('#more-sum')!;
    requestAnimationFrame(() => {
      if (p.scrollHeight <= p.clientHeight + 4) btn.remove();
    });
  }
}

/** Height of a chapter row, fixed in CSS (`.chapters.virtual li`) so the list can be windowed. */
const ROW_HEIGHT = 62;

/** The chapter list: only the rows near the viewport exist, so series with 900+ chapters stay light. */
function chapterList(el: HTMLElement, d: MangaDetail): VirtualList<Chapter> {
  // Read once per repaint, not once per row.
  let read = store.readSet(d.slug);
  let current = store.historyFor(d.slug)?.chapterId;
  const list = virtualList<Chapter>(el.querySelector<HTMLElement>('#chapters')!, {
    items: sortAsc ? [...d.chapters].reverse() : d.chapters,
    rowHeight: ROW_HEIGHT,
    key: (c) => c.id,
    html: (c) => `<li data-ch="${esc(c.id)}"><a href="#/read/${encodeURIComponent(d.slug)}/${encodeURIComponent(c.id)}">
        <div class="ch-main"><span class="ch-name">${esc(c.name)}</span><span class="ch-date">${esc(shortAgo(c.ago))}</span></div>
      </a><button class="dl-btn" data-dl="${esc(c.id)}" aria-label="Download"></button></li>`,
    paint: (li, c) => paintRow(li, c.id, read, current),
  });
  const repaint = list.repaint;
  list.repaint = () => {
    read = store.readSet(d.slug);
    current = store.historyFor(d.slug)?.chapterId;
    repaint();
  };
  return list;
}

function paintRow(li: HTMLElement, id: string, read: Set<string>, current: string | undefined) {
  li.classList.toggle('read', read.has(id));
  li.classList.toggle('current', current === id);
  const b = li.querySelector<HTMLElement>('.dl-btn')!;
  const q = dl.queued(id);
  const state = dl.isDownloaded(id) ? 'done' : q ? q.state : 'none';
  if (b.dataset.state === state && state !== 'running') return;
  b.dataset.state = state;
  if (state === 'done') b.innerHTML = icon('check');
  else if (state === 'running') {
    const pct = q && q.total ? Math.round((q.done / q.total) * 100) : 0;
    b.innerHTML = `<span class="ring" style="--p:${pct}"></span>`;
  } else if (state === 'queued') b.innerHTML = `<span class="ring wait"></span>`;
  else if (state === 'error') b.innerHTML = icon('alert');
  else b.innerHTML = icon('download');
}
