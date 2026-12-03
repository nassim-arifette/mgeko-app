import type { Ctx } from '../router';
import * as dl from '../downloads';
import { confirmSheet, cover, emptyBox, esc, formatBytes, icon } from '../ui';

export async function downloadsView({ el }: Ctx) {
  let items: dl.DownloadedChapter[] = [];
  let wifiWait = false;
  const draw = () => {
    const q = dl.queueItems();
    const groups = new Map<string, dl.DownloadedChapter[]>();
    for (const c of items) groups.set(c.mangaSlug, [...(groups.get(c.mangaSlug) ?? []), c]);
    const total = items.reduce((s, c) => s + c.bytes, 0);
    el.innerHTML = `
      <header class="topbar"><h1>Offline</h1>${items.length ? `<span class="muted">${formatBytes(total)}</span>` : ''}</header>
      ${
        q.length
          ? `<section class="section"><div class="section-head"><h2>In progress</h2></div><ul class="rows">${q
              .map(
                (x) => `<li class="row compact"><div class="row-body">
              <div class="row-title">${esc(x.mangaTitle)}</div>
              <div class="row-sub">${esc(x.name)} · ${x.state === 'error' ? 'Error' : x.state === 'queued' ? (wifiWait ? 'Waiting for Wi-Fi' : 'Queued') : `${x.done}/${x.total || '…'}`}</div>
              <div class="bar"><i style="width:${x.total ? Math.round((x.done / x.total) * 100) : 0}%"></i></div></div>
              <div class="row-actions">${
                x.state === 'error' ? `<button class="icon-btn sm" data-retry="${esc(x.id)}">${icon('refresh')}</button>` : ''
              }${x.state !== 'running' ? `<button class="icon-btn sm" data-cancel="${esc(x.id)}">${icon('x')}</button>` : ''}</div></li>`,
              )
              .join('')}</ul></section>`
          : ''
      }
      ${
        groups.size
          ? [...groups.entries()]
              .map(([slug, chs]) => {
                chs.sort((a, b) => b.name.localeCompare(a.name, 'en', { numeric: true }));
                return `<section class="dl-group">
              <a class="dl-head" href="#/manga/${encodeURIComponent(slug)}"><div class="row-cover sm">${cover(chs[0].cover, chs[0].mangaTitle)}</div>
                <div><div class="row-title">${esc(chs[0].mangaTitle)}</div><div class="row-sub">${chs.length} chapter${chs.length !== 1 ? 's' : ''} · ${formatBytes(chs.reduce((s, c) => s + c.bytes, 0))}</div></div></a>
              <ul class="chapters">${chs
                .map(
                  (
                    c,
                  ) => `<li><a href="#/read/${encodeURIComponent(slug)}/${encodeURIComponent(c.id)}"><div class="ch-main"><span class="ch-name">${esc(c.name)}</span><span class="ch-date">${c.pageCount} pages · ${formatBytes(c.bytes)}</span></div></a>
                  <button class="dl-btn" data-del="${esc(c.id)}" aria-label="Delete">${icon('trash')}</button></li>`,
                )
                .join('')}</ul></section>`;
              })
              .join('')
          : q.length
            ? ''
            : emptyBox('download', 'No offline chapters', 'Download chapters from a series page to read them without a connection.')
      }`;
  };
  const reload = async () => {
    items = await dl.listDownloaded().catch(() => []);
    wifiWait = await dl.waitingForWifi();
    draw();
  };
  await reload();
  let pending = false;
  const off = dl.onDownloadsChange(() => {
    if (pending) return;
    pending = true;
    setTimeout(() => {
      pending = false;
      void reload();
    }, 250);
  });
  el.addEventListener('click', async (e) => {
    const t = e.target as HTMLElement;
    const del = t.closest<HTMLElement>('[data-del]')?.dataset.del;
    if (del && (await confirmSheet('Delete this chapter?', 'It will no longer be readable offline.', 'Delete', true))) await dl.deleteDownloaded(del);
    const c = t.closest<HTMLElement>('[data-cancel]')?.dataset.cancel;
    if (c) dl.cancel(c);
    const r = t.closest<HTMLElement>('[data-retry]')?.dataset.retry;
    if (r) dl.retry(r);
  });
  return off;
}
