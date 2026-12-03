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
            link = found ? { id: found.id, title: found.title } : 'none';
            setLink(slug, t.id, link);
            await pause(GAP[t.id]);
          }
          if (link === undefined || link === 'none') {
            if (progress > 0) res.unmatched++;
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

/** Series of the library that were read but have no link on at least one connected service. */
export function unmatched(): string[] {
  const on = connected();
  return Object.keys(store.library()).filter((slug) => localProgress(slug) > 0 && on.some((t) => [undefined, 'none'].includes(linkOf(slug, t.id) as undefined)));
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
      if (slugs.length && navigator.onLine) void syncTrackers({ slugs: undefined }).catch((e) => logError('trackers.sync', e));
    }, 8000);
  };
  store.onStoreChange(schedule);
  window.addEventListener('online', schedule);
  schedule();
}
