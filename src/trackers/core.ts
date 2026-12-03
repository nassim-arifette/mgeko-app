import { CapacitorHttp } from '@capacitor/core';
import { native } from '../http';
import { LS, lsGet, lsSet } from '../storage';

export type TrackerId = 'anilist' | 'mal' | 'kitsu';

/** A series as a tracking service knows it. */
export interface Match {
  id: string;
  title: string;
  /** Other names of the series (romaji, English, native, synonyms). */
  alt: string[];
  chapters?: number;
  /** MyAnimeList id of the series, when the service knows it (AniList does). */
  malId?: string;
  year?: number;
  type?: string;
}

/** The account's list entry for a series; `entryId` is missing when the series is not on the list yet. */
export interface Entry {
  entryId?: string;
  progress: number;
  status?: string;
}

export interface Account {
  token: string;
  refresh?: string;
  /** When the token stops working (ms since epoch). */
  expires?: number;
  user: string;
  userId: string;
}

/** A linked series, or why there is none: `none` = no automatic match found, `skip` = the user does not want it tracked. */
export type Link = { id: string; title: string; malId?: string } | 'none' | 'skip';

export interface TrackerState {
  accounts: Partial<Record<TrackerId, Account>>;
  /** OAuth client ids entered in the settings (AniList, MyAnimeList). */
  clientIds: Partial<Record<TrackerId, string>>;
  links: Record<string, Partial<Record<TrackerId, Link>>>;
  /** Last progress known to be on the service, per series. */
  pushed: Record<string, Partial<Record<TrackerId, number>>>;
  /** Sign-in in progress (PKCE verifier and state). */
  pending?: { tracker: TrackerId; verifier: string; state: string };
}

export interface Tracker {
  id: TrackerId;
  name: string;
  /** Page of a series on the service. */
  url(id: string): string;
  search(query: string): Promise<Match[]>;
  entry(id: string): Promise<Entry>;
  /** Sets the progress and makes the entry "reading" (a completed entry stays completed). */
  save(id: string, progress: number, current: Entry): Promise<void>;
}

export class TrackerError extends Error {
  constructor(
    message: string,
    readonly status = 0,
  ) {
    super(message);
  }
}

const EMPTY: TrackerState = { accounts: {}, clientIds: {}, links: {}, pushed: {} };
let cache: TrackerState | null = null;
const listeners = new Set<() => void>();

export function state(): TrackerState {
  cache ??= { ...EMPTY, ...lsGet<Partial<TrackerState>>(LS.trackers, {}) };
  return cache;
}

export function update(fn: (s: TrackerState) => void) {
  const s = state();
  fn(s);
  lsSet(LS.trackers, s);
  for (const l of listeners) l();
}

export function onTrackersChange(fn: () => void): () => void {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

export interface Res {
  status: number;
  // Shapes differ per service; each client narrows what it reads.
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  data: any;
}

/** A request to a tracking service; on Android it goes through the native HTTP stack (no CORS). */
export async function request(url: string, opts: { method?: string; headers?: Record<string, string>; body?: string } = {}): Promise<Res> {
  const method = opts.method ?? 'GET';
  let status: number;
  let data: unknown;
  if (native) {
    const r = await CapacitorHttp.request({ url, method, headers: opts.headers ?? {}, data: opts.body, responseType: 'text' });
    status = r.status;
    data = r.data;
  } else {
    const r = await fetch(url, { method, headers: opts.headers, body: opts.body });
    status = r.status;
    data = await r.text();
  }
  if (typeof data === 'string') {
    try {
      data = JSON.parse(data);
    } catch {
      // Not JSON (an HTML error page): callers only look at the status.
    }
  }
  return { status, data };
}

export function check(r: Res, what: string): Res {
  if (r.status >= 200 && r.status < 300) return r;
  if (r.status === 401) throw new TrackerError(`${what}: sign in again`, 401);
  if (r.status === 429) throw new TrackerError(`${what}: too many requests, try again in a minute`, 429);
  throw new TrackerError(`${what}: HTTP ${r.status}`, r.status);
}

export const form = (o: Record<string, string>) => new URLSearchParams(o).toString();

/** Lower case, without accents, apostrophes or punctuation. */
export const fold = (s: string) =>
  s
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/['’`]/g, '')
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim();

/** The match whose title or other name is exactly one of `names`, if there is exactly one such series. */
export function exactMatch(names: string[], matches: Match[]): Match | undefined {
  const wanted = new Set(names.map(fold).filter(Boolean));
  const hits = matches.filter((m) => [m.title, ...m.alt].some((t) => wanted.has(fold(t))));
  return hits.length === 1 ? hits[0] : undefined;
}

/** Number of a chapter from its id (`…-chapter-45-eng-li`, `…-chapter-45-5-eng-li` for 45.5), or null. */
export function chapterNumber(chapterId: string): number | null {
  const all = [...chapterId.matchAll(/-chapter-(\d+)(?:-(\d+))?(?=-|$)/g)];
  const m = all[all.length - 1];
  if (!m) return null;
  return Number(m[2] && m[2].length <= 2 ? `${m[1]}.${m[2]}` : m[1]);
}

/** What trackers call progress: the highest chapter read, rounded down. */
export function progressOf(readIds: Iterable<string>): number {
  let max = 0;
  for (const id of readIds) max = Math.max(max, Math.floor(chapterNumber(id) ?? 0));
  return max;
}
