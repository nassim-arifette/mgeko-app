import type { Ctx } from '../router';
import * as store from '../store';
import { confirmSheet, cover, emptyBox, esc, icon, timeAgo } from '../ui';

export function historyView({ el }: Ctx) {
  const draw = () => {
    const h = store.history();
    el.innerHTML = `
      <header class="topbar"><h1>History</h1>
        ${h.length ? `<button class="icon-btn" id="clear" aria-label="Clear all">${icon('trash')}</button>` : ''}
      </header>
      ${
        h.length
          ? `<ul class="rows">${h
              .map(
                (x) => `<li class="row">
          <a class="row-link" href="#/read/${encodeURIComponent(x.slug)}/${encodeURIComponent(x.chapterId)}">
            <div class="row-cover">${cover(x.cover, x.title)}</div>
            <div class="row-body">
              <div class="row-title">${esc(x.title)}</div>
              <div class="row-sub">${esc(x.chapterName)}${x.pageCount ? ` · page ${x.page}/${x.pageCount}` : ''}</div>
              <div class="bar"><i style="width:${x.pageCount ? Math.round((x.page / x.pageCount) * 100) : 0}%"></i></div>
              <div class="row-meta">${esc(timeAgo(x.updatedAt))}</div>
            </div>
          </a>
          <div class="row-actions">
            <a class="icon-btn sm" href="#/manga/${encodeURIComponent(x.slug)}" aria-label="Series">${icon('list')}</a>
            <button class="icon-btn sm" data-rm="${esc(x.slug)}" aria-label="Remove">${icon('x')}</button>
          </div>
        </li>`,
              )
              .join('')}</ul>`
          : emptyBox('clock', 'No recent reading', 'Chapters you read will show up here.')
      }`;
  };
  draw();
  const off = store.onStoreChange(draw);
  el.addEventListener('click', async (e) => {
    const t = e.target as HTMLElement;
    const rm = t.closest<HTMLElement>('[data-rm]')?.dataset.rm;
    if (rm) return store.removeHistory(rm);
    if (t.closest('#clear') && (await confirmSheet('Clear history?', 'Reading progress will be forgotten.', 'Clear', true))) store.removeHistory();
  });
  return off;
}
