import { native } from '../http';
import { back, type Ctx } from '../router';
import * as store from '../store';
import {
  clientId,
  connectAnilist,
  connectKitsu,
  connected,
  exportList,
  linkable,
  toLink,
  disconnect,
  linkOf,
  localProgress,
  namesOf,
  onTrackersChange,
  setClientId,
  setLink,
  signInUrl,
  syncTrackers,
  tracker,
  trackerState,
  TRACKERS,
  unmatched,
  type Match,
  type TrackerId,
} from '../trackers';
import { saveFile } from '../backup';
import { confirmSheet, esc, icon, toast } from '../ui';

const REDIRECT: Partial<Record<TrackerId, string>> = { anilist: 'mgeko://anilist', mal: 'mgeko://mal' };
const SETUP: Partial<Record<TrackerId, string>> = {
  anilist: 'Create an API client at anilist.co/settings/developer with the redirect URL mgeko://anilist, then paste its ID here.',
  mal: 'Create an API client at myanimelist.net/apiconfig (app type "other") with the redirect URL mgeko://mal, then paste its ID here.',
};
const message = (e: unknown) => (e instanceof Error ? e.message : String(e));
let syncing = false;
let exporting = '';

/** Settings screen: connect AniList, MyAnimeList and Kitsu, send the progress, link the series left unmatched. */
export function trackersView({ el }: Ctx) {
  const draw = () => {
    const s = trackerState();
    const todo = unmatched();
    el.innerHTML = `
      <header class="topbar"><button class="icon-btn" id="back" aria-label="Back">${icon('back')}</button><h1>Tracking</h1></header>
      <p class="muted small pad">Sends the highest chapter you have read of each bookmarked series to your lists. Progress on a service is only ever raised, never lowered.</p>
      <h2 class="panel-title">List file</h2><section class="panel list">
        <button class="list-item" id="exportList" ${exporting ? 'disabled' : ''}><span><b>${exporting || 'Export a list file'}</b><small>MyAnimeList format, also imported by AniList and Kitsu. No account needed in the app.</small></span>${icon('download')}</button>
      </section>
      <p class="muted small pad">Import it at myanimelist.net/import.php (choose "MyAnimeList Import"), anilist.co/settings/import or in Kitsu's settings under Imports. Series are matched by title; those without a certain match or without a MyAnimeList page are listed below to link by hand.</p>
      ${TRACKERS.map((t) => {
        const a = s.accounts[t.id];
        if (a)
          return `<h2 class="panel-title">${t.name}</h2><section class="panel"><div class="profile"><span class="avatar big on"><b>${esc(a.user.slice(0, 1).toUpperCase())}</b></span>
            <div><div class="row-title">${esc(a.user)}</div><div class="row-sub">Connected</div></div></div>
            <div class="stack"><button class="btn danger ghost" data-off="${t.id}">Disconnect</button></div></section>`;
        if (t.id === 'kitsu')
          return `<h2 class="panel-title">${t.name}</h2><section class="panel"><form class="form" data-kitsu>
            <label>Kitsu email<input name="user" required autocomplete="username" autocapitalize="off" spellcheck="false"></label>
            <label>Password<input name="pass" type="password" required autocomplete="current-password"></label>
            <button class="btn primary" type="submit">Connect</button></form>
            <p class="muted small">The password is sent to Kitsu only and is not stored.</p></section>`;
        return `<h2 class="panel-title">${t.name}</h2><section class="panel"><div class="form">
            <label>Client ID<input data-cid="${t.id}" value="${esc(clientId(t.id))}" inputmode="${t.id === 'anilist' ? 'numeric' : 'text'}" autocapitalize="off" spellcheck="false"></label>
            <button class="btn primary" data-on="${t.id}">Connect</button>
            ${t.id === 'anilist' ? `<label>Or paste an access token<input data-token type="password" autocomplete="off"></label><button class="btn" data-paste>Use this token</button>` : ''}
            </div><p class="muted small">${esc(SETUP[t.id])}${native ? '' : ` Signing in opens ${esc(REDIRECT[t.id])}, which only the Android app can receive.`}</p></section>`;
      }).join('')}
      ${
        connected().length
          ? `<h2 class="panel-title">Sync</h2><section class="panel list">
               <button class="list-item" id="syncNow" ${syncing ? 'disabled' : ''}><span><b>${syncing ? 'Syncing…' : 'Sync now'}</b><small>Also looks for the series that are not linked yet</small></span>${icon('refresh', syncing ? 'spin' : '')}</button>
             </section>
`
          : ''
      }
      ${
        todo.length
          ? `<h2 class="panel-title">To link by hand (${todo.length})</h2><section class="panel list">${todo
              .map(
                (slug) =>
                  `<button class="list-item" data-link="${esc(slug)}"><span><b>${esc(store.library()[slug]?.title ?? slug)}</b><small>Chapter ${localProgress(slug)} read</small></span>${icon('chevronRight')}</button>`,
              )
              .join('')}</section>`
          : ''
      }`;
  };
  draw();
  const off = onTrackersChange(() => !document.querySelector('.sheet-backdrop') && draw());

  el.addEventListener('submit', async (e) => {
    const f = e.target as HTMLFormElement;
    if (!f.matches('[data-kitsu]')) return;
    e.preventDefault();
    const btn = f.querySelector('button')!;
    btn.disabled = true;
    try {
      const d = new FormData(f);
      await connectKitsu(String(d.get('user')), String(d.get('pass')));
      toast('Kitsu connected');
    } catch (err) {
      btn.disabled = false;
      toast(message(err));
    }
  });
  el.addEventListener('change', (e) => {
    const t = e.target as HTMLInputElement;
    if (t.dataset.cid) setClientId(t.dataset.cid as TrackerId, t.value);
  });
  el.addEventListener('click', async (e) => {
    const t = e.target as HTMLElement;
    if (t.closest('#back')) return back('#/account');
    const on = t.closest<HTMLElement>('[data-on]')?.dataset.on as 'anilist' | 'mal' | undefined;
    if (on) {
      const input = el.querySelector<HTMLInputElement>(`[data-cid="${on}"]`)!;
      setClientId(on, input.value);
      try {
        window.open(signInUrl(on), '_blank');
      } catch (err) {
        toast(message(err));
      }
      return;
    }
    if (t.closest('[data-paste]')) {
      try {
        await connectAnilist(el.querySelector<HTMLInputElement>('[data-token]')!.value);
        toast('AniList connected');
      } catch (err) {
        toast(message(err));
      }
      return;
    }
    const offId = t.closest<HTMLElement>('[data-off]')?.dataset.off as TrackerId | undefined;
    if (offId && (await confirmSheet(`Disconnect ${tracker(offId).name}?`, 'Your list on the service is not changed.', 'Disconnect', true))) return disconnect(offId);
    const slug = t.closest<HTMLElement>('[data-link]')?.dataset.link;
    if (slug) return trackingSheet(slug);
    if (t.closest('#exportList') && !exporting) {
      exporting = 'Looking up series…';
      draw();
      try {
        const r = await exportList((done, total) => {
          exporting = `Looking up series… ${done}/${total}`;
          const b = el.querySelector('#exportList b');
          if (b) b.textContent = exporting;
        });
        if (!r.exported) toast(r.missing.length ? 'No series could be matched: link them by hand below' : 'Nothing to export: no chapter read in your library');
        else
          toast(
            `${await saveFile(`mgeko-list-${new Date().toISOString().slice(0, 10)}.xml`, r.xml, 'application/xml')} · ${r.exported} series${r.missing.length ? `, ${r.missing.length} left out` : ''}`,
          );
      } catch (err) {
        toast(message(err));
      } finally {
        exporting = '';
        draw();
      }
      return;
    }
    if (t.closest('#syncNow') && !syncing) {
      syncing = true;
      draw();
      try {
        const r = await syncTrackers({ match: true });
        toast(r.errors[0] ?? `${r.updated} updated${r.unmatched ? `, ${r.unmatched} to link by hand` : ''}`);
      } finally {
        syncing = false;
        draw();
      }
    }
  });
  return off;
}

/** Sheet of one series: which entry it is linked to on each connected service, with a search to change it. */
export function trackingSheet(slug: string) {
  const el = document.createElement('div');
  el.className = 'sheet-backdrop';
  const title = store.cachedDetail(slug)?.title ?? store.library()[slug]?.title ?? slug;
  let picking: TrackerId | null = null;
  let results: Match[] | null = null;
  let error = '';
  const close = () => {
    el.classList.remove('show');
    setTimeout(() => el.remove(), 200);
    off();
  };
  const draw = () => {
    const body = picking
      ? `<div class="search-field"><input type="search" id="tq" value="${esc(namesOf(slug)[0] ?? title)}" enterkeyhint="search"><button class="clear" id="tgo" aria-label="Search">${icon('search')}</button></div>
         <div class="menu">${
           error
             ? `<p class="muted small center">${esc(error)}</p>`
             : results === null
               ? '<p class="muted small center">Searching…</p>'
               : results
                   .map(
                     (m) =>
                       `<button class="menu-item track-hit" data-pick="${esc(m.id)}"><b>${esc(m.title)}</b><small>${esc([m.type, m.year, m.chapters ? `${m.chapters} chapters` : '', m.alt.slice(0, 2).join(' / ')].filter(Boolean).join(' · '))}</small></button>`,
                   )
                   .join('') || '<p class="muted small center">No result. Try another title.</p>'
         }</div>
         <div class="sheet-actions"><button class="btn ghost" id="tback">Back</button><button class="btn" id="tskip">Do not track</button></div>`
      : `<p>Chapter ${localProgress(slug)} read in the app.</p><div class="menu">${linkable()
          .map((t) => {
            const l = linkOf(slug, t.id);
            const sub = typeof l === 'object' ? l.title + (t.id === 'anilist' && !l.malId ? ' (no MyAnimeList page)' : '') : l === 'skip' ? 'Not tracked' : 'Not linked';
            return `<button class="menu-item track-hit" data-tracker="${t.id}"><b>${t.name}</b><small>${esc(sub)}</small></button>`;
          })
          .join('')}</div>
         <div class="sheet-actions"><button class="btn ghost" id="tclose">Close</button>${connected().length ? '<button class="btn primary" id="tsync">Send progress</button>' : ''}</div>`;
    el.innerHTML = `<div class="sheet"><div class="grab"></div><h3>${esc(picking ? `${tracker(picking).name}: ${title}` : `Tracking: ${title}`)}</h3><div class="sheet-body">${body}</div></div>`;
  };
  const search = async (q: string) => {
    results = null;
    error = '';
    draw();
    const id = picking!;
    try {
      const r = await tracker(id).search(q);
      if (picking === id) results = r;
    } catch (e) {
      error = message(e);
    }
    draw();
  };
  const off = onTrackersChange(() => !picking && draw());
  el.addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && (e.target as HTMLElement).id === 'tq') void search((e.target as HTMLInputElement).value);
  });
  el.addEventListener('click', async (e) => {
    const t = e.target as HTMLElement;
    if (e.target === el || t.closest('#tclose')) return close();
    const tid = t.closest<HTMLElement>('[data-tracker]')?.dataset.tracker as TrackerId | undefined;
    if (tid) {
      picking = tid;
      return search(namesOf(slug)[0] ?? title);
    }
    if (t.closest('#tgo')) return search(el.querySelector<HTMLInputElement>('#tq')!.value);
    if (t.closest('#tback') || t.closest('#tskip')) {
      if (t.closest('#tskip')) setLink(slug, picking!, 'skip');
      picking = null;
      return draw();
    }
    const pick = t.closest<HTMLElement>('[data-pick]')?.dataset.pick;
    if (pick && picking) {
      const m = results?.find((x) => x.id === pick);
      if (m) setLink(slug, picking, toLink(m));
      picking = null;
      return draw();
    }
    if (t.closest('#tsync')) {
      const btn = t.closest<HTMLButtonElement>('#tsync')!;
      btn.disabled = true;
      const r = await syncTrackers({ slugs: [slug], match: true });
      toast(r.errors[0] ?? (r.updated ? 'Progress sent' : r.unmatched ? 'Link the series first' : 'Already up to date'));
      btn.disabled = false;
      draw();
    }
  });
  draw();
  document.body.appendChild(el);
  requestAnimationFrame(() => el.classList.add('show'));
}
