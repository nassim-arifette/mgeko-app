import { browse, GENRES, SORTS, STATUSES, TYPES, type BrowseFilters, type BrowsePage } from '../api';
import { navigate, type Ctx } from '../router';
import { clearRecentSearches, pushRecentSearch, recentSearches, settings } from '../store';
import { card, emptyBox, errorBox, esc, icon, skeletonCards } from '../ui';

interface State {
  key: string;
  pages: BrowsePage[];
}
let memo: State | null = null;
window.addEventListener('mg:refresh', () => (memo = null));

function filtersFrom(q: URLSearchParams): BrowseFilters {
  const list = (k: string) => (q.get(k) || '').split(',').filter(Boolean);
  return {
    q: q.get('q') || '',
    sort: q.get('sort') || (q.get('q') ? 'popular_all_time' : 'latest'),
    type: q.get('type') || '',
    status: q.get('status') || '',
    include_genres: list('include_genres'),
    exclude_genres: list('exclude_genres'),
    safe_mode: settings().safeMode,
  };
}

function toHash(f: BrowseFilters) {
  const p = new URLSearchParams();
  if (f.q) p.set('q', f.q);
  if (f.sort && f.sort !== 'latest') p.set('sort', f.sort);
  if (f.type) p.set('type', f.type);
  if (f.status) p.set('status', f.status);
  if (f.include_genres?.length) p.set('include_genres', f.include_genres.join(','));
  if (f.exclude_genres?.length) p.set('exclude_genres', f.exclude_genres.join(','));
  const s = p.toString();
  return '#/browse' + (s ? '?' + s : '');
}

const label = (list: [string, string][], v?: string) => list.find(([k]) => k === (v ?? ''))?.[1] ?? v ?? '';

export async function browseView({ el, query }: Ctx) {
  const f = filtersFrom(query);
  const key = JSON.stringify(f);
  const activeCount = (f.type ? 1 : 0) + (f.status ? 1 : 0) + (f.include_genres!.length + f.exclude_genres!.length);

  el.innerHTML = `
    <header class="topbar sticky search-top">
      <form class="search-field" id="sf" role="search">
        ${icon('search')}
        <input id="q" type="search" enterkeyhint="search" autocomplete="off" placeholder="Search…" value="${esc(f.q)}">
        ${f.q ? `<button type="button" class="clear" id="clear" aria-label="Clear">${icon('x')}</button>` : ''}
      </form>
      <button class="icon-btn ${activeCount ? 'dot' : ''}" id="openFilters" aria-label="Filters">${icon('filter')}</button>
    </header>
    <div class="recent" id="recent" hidden></div>
    <div class="chips-row" id="active">
      <button class="chip sort" id="sortChip">${icon('sort')} ${esc(label(SORTS, f.sort))}</button>
      ${f.type ? `<button class="chip on" data-rm="type">${esc(label(TYPES, f.type))} ${icon('x')}</button>` : ''}
      ${f.status ? `<button class="chip on" data-rm="status">${esc(label(STATUSES, f.status))} ${icon('x')}</button>` : ''}
      ${f.include_genres!.map((g) => `<button class="chip on" data-rm="inc:${esc(g)}">${esc(g)} ${icon('x')}</button>`).join('')}
      ${f.exclude_genres!.map((g) => `<button class="chip off" data-rm="exc:${esc(g)}">− ${esc(g)} ${icon('x')}</button>`).join('')}
    </div>
    <p class="muted count" id="count"></p>
    <div class="grid" id="results">${skeletonCards(12)}</div>
    <div id="more" class="more"></div>
  `;

  const input = el.querySelector<HTMLInputElement>('#q')!;
  const results = el.querySelector<HTMLElement>('#results')!;
  const more = el.querySelector<HTMLElement>('#more')!;
  const recent = el.querySelector<HTMLElement>('#recent')!;
  const go = (nf: BrowseFilters) => navigate(toHash(nf), true);

  const showRecent = () => {
    const r = recentSearches();
    recent.hidden = !r.length || !!input.value;
    recent.innerHTML = `<div class="section-head"><h3>Recent searches</h3><button class="link" id="clr">Clear</button></div>
      <div class="chips-row wrap">${r.map((q) => `<button class="chip" data-q="${esc(q)}">${icon('clock')} ${esc(q)}</button>`).join('')}</div>`;
  };
  input.addEventListener('focus', showRecent);
  input.addEventListener('input', showRecent);
  input.addEventListener('blur', () => setTimeout(() => (recent.hidden = true), 150));
  recent.addEventListener('click', (e) => {
    const t = e.target as HTMLElement;
    if (t.closest('#clr')) return (clearRecentSearches(), showRecent());
    const q = t.closest<HTMLElement>('[data-q]')?.dataset.q;
    if (q) go({ ...f, q, sort: f.sort === 'latest' ? 'popular_all_time' : f.sort });
  });

  el.querySelector('#sf')!.addEventListener('submit', (e) => {
    e.preventDefault();
    const q = input.value.trim();
    pushRecentSearch(q);
    input.blur();
    go({ ...f, q, sort: q && f.sort === 'latest' ? 'popular_all_time' : f.sort });
  });
  el.querySelector('#clear')?.addEventListener('click', () => go({ ...f, q: '' }));
  if (query.get('focus')) setTimeout(() => input.focus(), 50);

  el.querySelector('#active')!.addEventListener('click', (e) => {
    const t = e.target as HTMLElement;
    if (t.closest('#sortChip')) return openSheet(f, go, true);
    const rm = t.closest<HTMLElement>('[data-rm]')?.dataset.rm;
    if (!rm) return;
    const nf = { ...f, include_genres: [...f.include_genres!], exclude_genres: [...f.exclude_genres!] };
    if (rm === 'type') nf.type = '';
    else if (rm === 'status') nf.status = '';
    else if (rm.startsWith('inc:')) nf.include_genres = nf.include_genres.filter((g) => g !== rm.slice(4));
    else if (rm.startsWith('exc:')) nf.exclude_genres = nf.exclude_genres.filter((g) => g !== rm.slice(4));
    go(nf);
  });
  el.querySelector('#openFilters')!.addEventListener('click', () => openSheet(f, go));

  // Results with infinite scroll
  let pages: BrowsePage[] = memo?.key === key ? memo.pages : [];
  let loading = false;
  const draw = () => {
    const items = pages.flatMap((p) => p.items);
    const last = pages[pages.length - 1];
    el.querySelector('#count')!.textContent = last ? `${last.total.toLocaleString('en-US')} result${last.total !== 1 ? 's' : ''}` : '';
    results.innerHTML = items.length
      ? items.map((m) => card(m, { badge: m.badge === 'Trending' ? 'Tendance' : m.badge === 'New' ? 'Nouveau' : m.badge })).join('')
      : emptyBox('search', 'No results', 'Try other words or remove some filters.');
    more.innerHTML = last && last.page < last.numPages ? `<div class="spinner"></div>` : '';
    memo = { key, pages };
  };
  const loadNext = async () => {
    const last = pages[pages.length - 1];
    if (loading || (last && last.page >= last.numPages)) return;
    loading = true;
    try {
      pages = [...pages, await browse(f, (last?.page ?? 0) + 1)];
      draw();
    } catch (e) {
      if (!pages.length) {
        results.innerHTML = errorBox(e);
        results.querySelector('[data-action=retry]')?.addEventListener('click', () => void loadNext());
      } else more.innerHTML = `<button class="btn ghost" id="retryMore">Retry</button>`;
      more.querySelector('#retryMore')?.addEventListener('click', () => void loadNext());
    } finally {
      loading = false;
    }
  };

  const io = new IntersectionObserver((ents) => ents.some((x) => x.isIntersecting) && void loadNext(), { rootMargin: '800px' });
  io.observe(more);
  if (pages.length) draw();
  else await loadNext();
  return () => io.disconnect();
}

function openSheet(f: BrowseFilters, go: (f: BrowseFilters) => void, sortOnly = false) {
  const st = { ...f, include_genres: [...f.include_genres!], exclude_genres: [...f.exclude_genres!] };
  const el = document.createElement('div');
  el.className = 'sheet-backdrop';
  const opt = (name: string, list: [string, string][], v?: string) =>
    `<div class="opt-grid">${list.map(([k, l]) => `<button class="chip ${k === (v ?? '') ? 'on' : ''}" data-set="${name}" data-v="${esc(k)}">${esc(l)}</button>`).join('')}</div>`;
  const genreState = (g: string) => (st.include_genres.includes(g) ? 'on' : st.exclude_genres.includes(g) ? 'off' : '');
  const draw = () => {
    const y = el.querySelector('.sheet-body')?.scrollTop ?? 0;
    el.innerHTML = `<div class="sheet tall">
      <div class="grab"></div>
      <h3>${sortOnly ? 'Sort by' : 'Filters'}</h3>
      <div class="sheet-body">
        ${sortOnly ? '' : '<h4>Sort by</h4>'}${opt('sort', SORTS, st.sort)}
        ${
          sortOnly
            ? ''
            : `<h4>Type</h4>${opt('type', TYPES, st.type)}
        <h4>Status</h4>${opt('status', STATUSES, st.status)}
        <h4>Genres <small class="muted">tap once: include · twice: exclude</small></h4>
        <div class="opt-grid">${GENRES.map((g) => `<button class="chip ${genreState(g)}" data-g="${esc(g)}">${genreState(g) === 'off' ? '− ' : ''}${esc(g)}</button>`).join('')}</div>`
        }
      </div>
      ${sortOnly ? '' : `<div class="sheet-actions"><button class="btn ghost" data-reset>Reset</button><button class="btn primary" data-apply>Apply</button></div>`}
    </div>`;
    el.querySelector('.sheet-body')!.scrollTop = y;
  };
  draw();
  const close = () => {
    el.classList.remove('show');
    setTimeout(() => el.remove(), 200);
  };
  el.addEventListener('click', (e) => {
    const t = e.target as HTMLElement;
    if (t === el) return close();
    const set = t.closest<HTMLElement>('[data-set]');
    if (set) {
      (st as Record<string, unknown>)[set.dataset.set!] = set.dataset.v;
      if (sortOnly) return (close(), go(st));
      return draw();
    }
    const g = t.closest<HTMLElement>('[data-g]')?.dataset.g;
    if (g) {
      const s = genreState(g);
      st.include_genres = st.include_genres.filter((x) => x !== g);
      st.exclude_genres = st.exclude_genres.filter((x) => x !== g);
      if (s === '') st.include_genres.push(g);
      else if (s === 'on') st.exclude_genres.push(g);
      return draw();
    }
    if (t.closest('[data-reset]')) {
      Object.assign(st, { type: '', status: '', include_genres: [], exclude_genres: [], sort: 'latest' });
      return draw();
    }
    if (t.closest('[data-apply]')) {
      close();
      go(st);
    }
  });
  document.body.appendChild(el);
  requestAnimationFrame(() => el.classList.add('show'));
}
