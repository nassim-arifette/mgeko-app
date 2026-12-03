import { browse, mostViewed, type MangaCard } from '../api';
import type { Ctx } from '../router';
import { history, library, settings } from '../store';
import { forYou, topTastes } from '../recommend';
import { currentSession } from '../account';
import { card, cover, errorBox, esc, icon, skeletonCards } from '../ui';
import { unreadNotifications } from './notifications';

const PERIODS = [
  ['1d', 'Today'],
  ['1w', 'Week'],
  ['1m', 'Month'],
] as const;
let period: (typeof PERIODS)[number][0] = '1d';

export function homeView({ el }: Ctx) {
  const s = currentSession();
  const hist = history().slice(0, 12);
  el.innerHTML = `
    <header class="topbar home-top">
      <div class="brand"><span class="logo">M</span><span>Mgeko</span></div>
      <div class="row-btns">
        ${s.loggedIn ? `<a class="icon-btn" id="bell" href="#/notifications" aria-label="Notifications">${icon('bell')}</a>` : ''}
        <a class="icon-btn avatar ${s.loggedIn ? 'on' : ''}" href="#/account" aria-label="Settings">${
          s.loggedIn && s.user ? `<b>${esc(s.user.slice(0, 1).toUpperCase())}</b>` : icon('user')
        }</a>
      </div>
    </header>
    <a class="search-pill" href="#/browse?focus=1">${icon('search')}<span>Search manga, manhwa…</span></a>

    ${
      hist.length
        ? `<section class="section">
      <div class="section-head"><h2>Continue reading</h2><a href="#/history">See all</a></div>
      <div class="hscroll continue">${hist
        .map(
          (h) => `<a class="continue-card" href="#/read/${encodeURIComponent(h.slug)}/${encodeURIComponent(h.chapterId)}">
            ${cover(h.cover, h.title)}
            <div class="continue-info"><div class="card-title">${esc(h.title)}</div>
            <div class="card-sub">${esc(h.chapterName)}${h.pageCount ? ` · p.${h.page}/${h.pageCount}` : ''}</div>
            <div class="bar"><i style="width:${h.pageCount ? Math.round((h.page / h.pageCount) * 100) : 0}%"></i></div></div>
          </a>`,
        )
        .join('')}</div>
    </section>`
        : ''
    }

    <section class="section" id="foryou-sec" hidden>
      <div class="section-head"><h2>For you</h2><small class="muted" id="foryou-why"></small></div>
      <div class="hscroll" id="foryou">${skeletonCards(6)}</div>
    </section>

    <section class="section">
      <div class="section-head"><h2>Trending</h2>
        <div class="seg" id="period">${PERIODS.map(([k, l]) => `<button data-p="${k}" class="${k === period ? 'on' : ''}">${l}</button>`).join('')}</div>
      </div>
      <div class="hscroll trending" id="trending">${skeletonCards(6)}</div>
    </section>

    <section class="section">
      <div class="section-head"><h2>New releases</h2><a href="#/browse?sort=recently_added">See all</a></div>
      <div class="hscroll" id="fresh">${skeletonCards(6)}</div>
    </section>

    <section class="section">
      <div class="section-head"><h2>Top rated</h2><a href="#/browse?sort=rating">See all</a></div>
      <div class="hscroll" id="top">${skeletonCards(6)}</div>
    </section>

    <section class="section">
      <div class="section-head"><h2>Latest updates</h2><a href="#/browse?sort=latest">See all</a></div>
      <div class="grid" id="latest">${skeletonCards(9)}</div>
    </section>
  `;

  if (s.loggedIn) void unreadNotifications().then((n) => el.querySelector('#bell')?.classList.toggle('dot', n > 0));

  const safe = settings().safeMode;
  const fill = async (id: string, load: () => Promise<MangaCard[]>, rank = false) => {
    const box = el.querySelector<HTMLElement>('#' + id)!;
    try {
      const items = await load();
      box.innerHTML = items.length
        ? items.map((m, i) => (rank ? `<div class="ranked"><span class="rank">${i + 1}</span>${card(m)}</div>` : card(m))).join('')
        : '<p class="muted pad">Nothing yet.</p>';
    } catch (e) {
      box.innerHTML = errorBox(e);
      box.querySelector('[data-action=retry]')?.addEventListener('click', () => fill(id, load, rank));
    }
  };

  const loadTrending = () => fill('trending', () => mostViewed(period).then((l) => l.slice(0, 15)), true);
  el.querySelector('#period')!.addEventListener('click', (e) => {
    const b = (e.target as HTMLElement).closest('button');
    if (!b) return;
    period = b.dataset.p as typeof period;
    el.querySelectorAll('#period button').forEach((x) => x.classList.toggle('on', x === b));
    el.querySelector('#trending')!.innerHTML = skeletonCards(6);
    void loadTrending();
  });

  void loadTrending();
  if (Object.keys(library()).length || hist.length) {
    const sec = el.querySelector<HTMLElement>('#foryou-sec')!;
    sec.hidden = false;
    void fill('foryou', async () => {
      const items = await forYou();
      sec.hidden = !items.length;
      el.querySelector('#foryou-why')!.textContent = topTastes().join(' · ');
      return items;
    });
  }
  void fill('fresh', () => browse({ sort: 'recently_added', safe_mode: safe }).then((p) => p.items.slice(0, 15)));
  void fill('top', () => browse({ sort: 'rating', safe_mode: safe }).then((p) => p.items.slice(0, 15)));
  void fill('latest', () => browse({ sort: 'latest', safe_mode: safe }).then((p) => p.items.slice(0, 18)));
}
