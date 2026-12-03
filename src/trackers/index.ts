import { logError } from '../log';
import * as store from '../store';
import { anilist, authorizeUrl as anilistUrl, viewer } from './anilist';
import { exactMatch, onTrackersChange, progressOf, state, update, TrackerError, type Link, type Match, type Tracker, type TrackerId } from './core';
import { kitsu, kitsuLogin } from './kitsu';
import { authorizeUrl as malUrl, mal, malLogin } from './mal';

export { onTrackersChange, state as trackerState, type Link, type Match, type Tracker, type TrackerId };

export const TRACKERS: Tracker[] = [anilist, mal, kitsu];
export const tracker = (id: TrackerId) => TRACKERS.find((t) => t.id === id)!;
export const connected = () => TRACKERS.filter((t) => !!state().accounts[t.id]);

/** Client ids shipped with the app; one entered in the settings takes precedence. */
const BUILT_IN: Partial<Record<TrackerId, string>> = {};
export const clientId = (id: TrackerId) => state().clientIds[id] || BUILT_IN[id] || '';

export function setClientId(id: TrackerId, value: string) {
  update((s) => (s.clientIds[id] = value.trim()));
}

const random = (n: number) => {
  const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~';
  return [...crypto.getRandomValues(new Uint8Array(n))].map((b) => chars[b % chars.length]).join('');
};

/** Address of the service's sign-in page; the answer comes back on `mgeko://anilist` or `mgeko://mal` (see `handleAuthUrl`). */
export function signInUrl(id: 'anilist' | 'mal'): string {
  const cid = clientId(id);
  if (!cid) throw new TrackerError('Enter the client ID first');
  if (id === 'anilist') return anilistUrl(cid);
  const pending = { tracker: id, verifier: random(64), state: random(16) };
  update((s) => (s.pending = pending));
  return malUrl(cid, pending.verifier, pending.state);
}

/** Finishes a sign-in from the address the service redirected to. Returns the tracker, or null when the address is not a sign-in answer. */
export async function handleAuthUrl(url: string): Promise<Tracker | null> {
  const m = url.match(/^mgeko:\/\/(anilist|mal)\b\/?(.*)$/);
  if (!m) return null;
  const params = new URLSearchParams(m[2].replace(/^[?#]/, '').replace('#', '&'));
  if (m[1] === 'anilist') return connectAnilist(params.get('access_token') ?? '');
  const pending = state().pending;
  const code = params.get('code');
  if (!code || !pending || pending.tracker !== 'mal' || params.get('state') !== pending.state) throw new TrackerError('MyAnimeList: sign-in was not completed');
  const account = await malLogin(clientId('mal'), code, pending.verifier);
  update((s) => {
    s.accounts.mal = account;
    delete s.pending;
  });
  return mal;
}

/** Connects AniList with an access token (from the redirect, or pasted by hand). */
export async function connectAnilist(token: string): Promise<Tracker> {
  token = token.trim();
  if (!token) throw new TrackerError('AniList: no access token received');
  const who = await viewer(token);
  // AniList tokens last one year and cannot be renewed.
  update((s) => (s.accounts.anilist = { token, ...who, expires: Date.now() + 365 * 86_400_000 }));
  return anilist;
}

export async function connectKitsu(username: string, password: string): Promise<Tracker> {
  const account = await kitsuLogin(username, password);
  update((s) => (s.accounts.kitsu = account));
  return kitsu;
}

/** Forgets the account; the links to series are kept for a later reconnection. */
export function disconnect(id: TrackerId) {
  update((s) => {
    delete s.accounts[id];
    for (const p of Object.values(s.pushed)) delete p[id];
  });
}

export const toLink = (m: Match): Link => ({ id: m.id, title: m.title, ...(m.malId ? { malId: m.malId } : {}) });

/** Services a series can be linked on: the connected ones, and always AniList, whose search is public and feeds the list export. */
export const linkable = () => TRACKERS.filter((t) => t.id === 'anilist' || !!state().accounts[t.id]);

export const linkOf = (slug: string, id: TrackerId): Link | undefined => state().links[slug]?.[id];

export function setLink(slug: string, id: TrackerId, link: Link) {
  update((s) => {
    (s.links[slug] ??= {})[id] = link;
    if (s.pushed[slug]) delete s.pushed[slug][id];
  });
}

/** Names a series may have on a tracker: its title and the alternative titles of its page. */
export function namesOf(slug: string): string[] {
  const d = store.cachedDetail(slug);
  const title = d?.title ?? store.library()[slug]?.title ?? '';
  return [title, ...(d?.altTitle ?? '').split(/[,;]/)].map((s) => s.trim()).filter(Boolean);
}

export const localProgress = (slug: string) => progressOf(store.readSet(slug));

export interface SyncResult {
  /** Entries whose progress was raised on a service. */
  updated: number;
  /** Series for which no certain match was found; they need to be linked by hand. */
  unmatched: number;
  errors: string[];
}

const pause = (ms: number) => new Promise((r) => setTimeout(r, ms));
// AniList allows 30 requests a minute; the others are more generous.
const GAP: Record<TrackerId, number> = { anilist: 2100, mal: 600, kitsu: 400 };
let running: Promise<SyncResult> | null = null;

/**
 * Sends the reading progress of the bookmarked series to every connected service.
 * A service's progress is only ever raised: reading further elsewhere is never undone.
 * `match` also looks for series that are not linked yet (one search per series and service, once).
 */
export function syncTrackers(opts: { slugs?: string[]; match?: boolean } = {}): Promise<SyncResult> {
  running ??= run(opts).finally(() => (running = null));
  return running;
}

async function run(opts: { slugs?: string[]; match?: boolean }): Promise<SyncResult> {
  const res: SyncResult = { updated: 0, unmatched: 0, errors: [] };
  const slugs = opts.slugs ?? Object.keys(store.library());
  await Promise.all(
    connected().map(async (t) => {
      try {
        for (const slug of slugs) {
          const progress = localProgress(slug);
          let link = linkOf(slug, t.id);
          if (link === 'skip') continue;
          if ((link === undefined || (link === 'none' && opts.slugs)) && opts.match && progress > 0) {
            const names = namesOf(slug);
            const found = names.length ? exactMatch(names, await t.search(names[0])) : undefined;
            link = found ? toLink(found) : 'none';
            setLink(slug, t.id, link);
            await pause(GAP[t.id]);
          }
          if (typeof link !== 'object') {
            if (progress > 0 && link !== 'skip') res.unmatched++;
            continue;
          }
          if (progress <= 0 || (state().pushed[slug]?.[t.id] ?? -1) >= progress) continue;
          const current = await t.entry(link.id);
          await pause(GAP[t.id]);
          if (current.progress < progress) {
            await t.save(link.id, progress, current);
            res.updated++;
            await pause(GAP[t.id]);
          }
          const now = Math.max(current.progress, progress);
          update((s) => ((s.pushed[slug] ??= {})[t.id] = now));
        }
      } catch (e) {
        logError(`trackers.${t.id}`, e);
        res.errors.push(e instanceof Error ? e.message : String(e));
        if (e instanceof TrackerError && e.status === 401) res.errors.push(`${t.name} needs to be connected again`);
      }
    }),
  );
  return res;
}

/** Series of the library that were read but have no link on at least one linkable service. */
export function unmatched(): string[] {
  const on = linkable();
  return Object.keys(store.library()).filter((slug) => localProgress(slug) > 0 && on.some((t) => linkOf(slug, t.id) === 'none'));
}

export interface ListExport {
  xml: string;
  exported: number;
  /** Bookmarked series left out: nothing read, no certain match, or no MyAnimeList entry. */
  missing: string[];
}

/**
 * Builds a MyAnimeList list file (the XML its import page takes; AniList and Kitsu import the same file) with the progress of the bookmarked series.
 * Series are found through AniList's public search, which also gives their MyAnimeList id; no account is needed.
 */
export async function exportList(onProgress?: (done: number, total: number) => void): Promise<ListExport> {
  const slugs = Object.keys(store.library()).filter((slug) => localProgress(slug) > 0);
  const rows: { id: string; title: string; progress: number }[] = [];
  const missing: string[] = [];
  let done = 0;
  for (const slug of slugs) {
    onProgress?.(done++, slugs.length);
    let link = linkOf(slug, 'anilist');
    if (link === undefined) {
      const names = namesOf(slug);
      const found = exactMatch(names, await anilist.search(names[0]));
      link = found ? toLink(found) : 'none';
      setLink(slug, 'anilist', link);
      await pause(GAP.anilist);
    }
    const onMal = linkOf(slug, 'mal');
    const id = typeof onMal === 'object' ? onMal.id : typeof link === 'object' ? link.malId : undefined;
    if (id) rows.push({ id, title: typeof link === 'object' ? link.title : (store.library()[slug]?.title ?? slug), progress: localProgress(slug) });
    else missing.push(slug);
  }
  onProgress?.(slugs.length, slugs.length);
  return { xml: malXml(rows), exported: rows.length, missing };
}

const cdata = (s: string) => `<![CDATA[${s.split(']]>').join(']]]]><![CDATA[>')}]]>`;

/** The manga list format of MyAnimeList's own export; `update_on_import` lets the import raise entries already on the list. */
export function malXml(rows: { id: string; title: string; progress: number }[]): string {
  const items = rows.map(
    (r) => `  <manga>
    <manga_mangadb_id>${Number(r.id)}</manga_mangadb_id>
    <manga_title>${cdata(r.title)}</manga_title>
    <manga_volumes>0</manga_volumes>
    <manga_chapters>0</manga_chapters>
    <my_id>0</my_id>
    <my_read_volumes>0</my_read_volumes>
    <my_read_chapters>${r.progress}</my_read_chapters>
    <my_start_date>0000-00-00</my_start_date>
    <my_finish_date>0000-00-00</my_finish_date>
    <my_scanalation_group><![CDATA[]]></my_scanalation_group>
    <my_score>0</my_score>
    <my_storage></my_storage>
    <my_retail_volumes>0</my_retail_volumes>
    <my_status>Reading</my_status>
    <my_comments><![CDATA[]]></my_comments>
    <my_times_read>0</my_times_read>
    <my_tags><![CDATA[]]></my_tags>
    <my_priority>Low</my_priority>
    <my_reread_value></my_reread_value>
    <my_rereading>NO</my_rereading>
    <my_discuss>YES</my_discuss>
    <my_sns>default</my_sns>
    <update_on_import>1</update_on_import>
  </manga>`,
  );
  return `<?xml version="1.0" encoding="UTF-8" ?>
<myanimelist>
  <myinfo>
    <user_id></user_id>
    <user_name></user_name>
    <user_export_type>2</user_export_type>
    <user_total_manga>${rows.length}</user_total_manga>
    <user_total_reading>${rows.length}</user_total_reading>
    <user_total_completed>0</user_total_completed>
    <user_total_onhold>0</user_total_onhold>
    <user_total_dropped>0</user_total_dropped>
    <user_total_plantoread>0</user_total_plantoread>
  </myinfo>
${items.join('\n')}
</myanimelist>
`;
}

let timer: ReturnType<typeof setTimeout> | undefined;

/** Keeps the services in step while reading: a change of the read chapters is sent a few seconds later. */
export function startTrackerSync() {
  const due = () =>
    Object.keys(store.library()).filter((slug) => connected().some((t) => typeof linkOf(slug, t.id) === 'object' && (state().pushed[slug]?.[t.id] ?? -1) < localProgress(slug)));
  const schedule = () => {
    if (!connected().length || timer) return;
    timer = setTimeout(() => {
      timer = undefined;
      const slugs = due();
      if (slugs.length && navigator.onLine) void syncTrackers({ slugs }).catch((e) => logError('trackers.sync', e));
    }, 8000);
  };
  store.onStoreChange(schedule);
  window.addEventListener('online', schedule);
  schedule();
}
