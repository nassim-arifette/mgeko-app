import { chapterTime, type MangaCard, type MangaDetail } from './api';

export interface LibraryEntry {
  slug: string;
  title: string;
  cover: string;
  addedAt: number;
  chapterCount: number;
  latestChapter?: string;
  /** Id of the newest chapter, to tell whether it has been read. */
  latestId?: string;
  /** Release time of the latest chapter (epoch ms). */
  latestAt?: number;
  /** Site-wide id of the latest chapter; grows with upload time, so it orders series by update. */
  latestOrder?: number;
  checkedAt?: number;
  /** True once the series is known to be bookmarked on the mgeko account. */
  remote?: boolean;
}

export interface HistoryEntry {
  slug: string;
  title: string;
  cover: string;
  chapterId: string;
  chapterName: string;
  page: number;
  pageCount: number;
  updatedAt: number;
}

export interface Settings {
  safeMode: boolean;
  readerGap: boolean;
  keepScreenOn: boolean;
  readerMode: 'vertical' | 'paged-ltr' | 'paged-rtl';
  readerZoom: number;
  wifiOnlyDownloads: boolean;
  /** Where new downloads go: app-private database, or files in Documents/Mgeko. */
  downloadDir: 'app' | 'documents';
  notifyNewChapters: boolean;
  /** Check GitHub releases at launch and offer to install new versions. */
  autoUpdate: boolean;
}

const KEY = {
  library: 'mg.library',
  history: 'mg.history',
  read: 'mg.read',
  settings: 'mg.settings',
  details: 'mg.details',
  recentSearches: 'mg.recentSearches',
};

function load<T>(key: string, fallback: T): T {
  try {
    const raw = localStorage.getItem(key);
    return raw ? (JSON.parse(raw) as T) : fallback;
  } catch {
    return fallback;
  }
}

function save(key: string, value: unknown) {
  const json = JSON.stringify(value);
  try {
    localStorage.setItem(key, json);
  } catch {
    // Storage full: the cached series pages are only an offline fallback, drop them and try again.
    localStorage.removeItem(KEY.details);
    localStorage.setItem(key, json);
  }
  emit();
}

type Listener = () => void;
const listeners = new Set<Listener>();
export function onStoreChange(fn: Listener): () => void {
  listeners.add(fn);
  return () => listeners.delete(fn);
}
function emit() {
  for (const fn of listeners) fn();
}

// ---- Library -------------------------------------------------------------

export function library(): Record<string, LibraryEntry> {
  return load(KEY.library, {});
}

export function isFavorite(slug: string) {
  return slug in library();
}

export function addFavorite(m: Pick<MangaCard, 'slug' | 'title' | 'cover'> & { chapterCount?: number; latestChapter?: string; latestId?: string; latestAt?: number; latestOrder?: number }) {
  const lib = library();
  lib[m.slug] = {
    slug: m.slug,
    title: m.title,
    cover: m.cover,
    addedAt: lib[m.slug]?.addedAt ?? Date.now(),
    chapterCount: m.chapterCount ?? lib[m.slug]?.chapterCount ?? 0,
    latestChapter: m.latestChapter ?? lib[m.slug]?.latestChapter,
    latestId: m.latestId ?? lib[m.slug]?.latestId,
    latestAt: m.latestAt ?? lib[m.slug]?.latestAt,
    latestOrder: m.latestOrder ?? lib[m.slug]?.latestOrder,
    remote: lib[m.slug]?.remote,
    checkedAt: Date.now(),
  };
  save(KEY.library, lib);
}

export function markRemote(slug: string, remote: boolean) {
  const lib = library();
  if (!lib[slug] || !!lib[slug].remote === remote) return;
  lib[slug] = { ...lib[slug], remote };
  save(KEY.library, lib);
}

export function removeFavorite(slug: string) {
  const lib = library();
  delete lib[slug];
  save(KEY.library, lib);
}

export function updateFavoriteFromDetail(d: MangaDetail) {
  const lib = library();
  if (!lib[d.slug]) return;
  lib[d.slug] = { ...lib[d.slug], title: d.title, cover: d.cover || lib[d.slug].cover, chapterCount: d.chapters.length, latestChapter: d.chapters[0]?.name, latestId: d.chapters[0]?.id, latestAt: chapterTime(d.chapters[0]) || lib[d.slug].latestAt, latestOrder: d.chapters[0]?.order || lib[d.slug].latestOrder, checkedAt: Date.now() };
  save(KEY.library, lib);
}

// ---- Read state & history -----------------------------------------------

export function readSet(slug: string): Set<string> {
  return new Set(load<Record<string, string[]>>(KEY.read, {})[slug] ?? []);
}

export function setRead(slug: string, chapterIds: string[], read: boolean) {
  const all = load<Record<string, string[]>>(KEY.read, {});
  const s = new Set(all[slug] ?? []);
  for (const id of chapterIds) read ? s.add(id) : s.delete(id);
  all[slug] = [...s];
  save(KEY.read, all);
}

export function unreadCount(slug: string): number {
  const e = library()[slug];
  if (!e) return 0;
  return Math.max(0, e.chapterCount - readSet(slug).size);
}

export function history(): HistoryEntry[] {
  return Object.values(load<Record<string, HistoryEntry>>(KEY.history, {})).sort((a, b) => b.updatedAt - a.updatedAt);
}

export function historyFor(slug: string): HistoryEntry | undefined {
  return load<Record<string, HistoryEntry>>(KEY.history, {})[slug];
}

export function recordProgress(e: Omit<HistoryEntry, 'updatedAt'>) {
  const all = load<Record<string, HistoryEntry>>(KEY.history, {});
  all[e.slug] = { ...e, updatedAt: Date.now() };
  save(KEY.history, all);
}

export function removeHistory(slug?: string) {
  if (!slug) return save(KEY.history, {});
  const all = load<Record<string, HistoryEntry>>(KEY.history, {});
  delete all[slug];
  save(KEY.history, all);
}

// ---- Cached details (offline fallback) ----------------------------------

export function cachedDetail(slug: string): MangaDetail | undefined {
  return load<Record<string, MangaDetail>>(KEY.details, {})[slug];
}

export function cacheDetail(d: MangaDetail) {
  const all = load<Record<string, MangaDetail & { _at?: number }>>(KEY.details, {});
  all[d.slug] = { ...d, _at: Date.now() };
  const keep = Object.values(all).sort((a, b) => (b._at ?? 0) - (a._at ?? 0)).slice(0, 60);
  for (let n = keep.length; n > 0; n = Math.floor(n / 2)) {
    try {
      localStorage.setItem(KEY.details, JSON.stringify(Object.fromEntries(keep.slice(0, n).map((x) => [x.slug, x]))));
      return;
    } catch {
      // Storage full: keep fewer series.
    }
  }
  localStorage.removeItem(KEY.details);
}

// ---- Settings & misc ------------------------------------------------------

const DEFAULT_SETTINGS: Settings = {
  safeMode: true,
  readerGap: false,
  keepScreenOn: true,
  readerMode: 'vertical',
  readerZoom: 1,
  wifiOnlyDownloads: false,
  downloadDir: 'app',
  notifyNewChapters: false,
  autoUpdate: true,
};

export function settings(): Settings {
  return { ...DEFAULT_SETTINGS, ...load<Partial<Settings>>(KEY.settings, {}) };
}

export function updateSettings(patch: Partial<Settings>) {
  save(KEY.settings, { ...settings(), ...patch });
}

export function recentSearches(): string[] {
  return load<string[]>(KEY.recentSearches, []);
}

export function pushRecentSearch(q: string) {
  q = q.trim();
  if (!q) return;
  save(KEY.recentSearches, [q, ...recentSearches().filter((x) => x.toLowerCase() !== q.toLowerCase())].slice(0, 8));
}

export function clearRecentSearches() {
  save(KEY.recentSearches, []);
}

export function exportData(): string {
  return JSON.stringify(
    { version: 1, library: library(), history: load(KEY.history, {}), read: load(KEY.read, {}), settings: settings(), pendingViewed: load('mg.pendingViewed', {}) },
    null,
    0,
  );
}

export function importData(json: string) {
  const d = JSON.parse(json);
  if (d.version !== 1) throw new Error('Unknown format');
  save(KEY.library, { ...library(), ...(d.library ?? {}) });
  save(KEY.history, { ...load(KEY.history, {}), ...(d.history ?? {}) });
  const read = load<Record<string, string[]>>(KEY.read, {});
  for (const [slug, ids] of Object.entries((d.read ?? {}) as Record<string, string[]>)) read[slug] = [...new Set([...(read[slug] ?? []), ...ids])];
  save(KEY.read, read);
  if (d.settings && typeof d.settings === 'object') {
    const known = Object.keys(DEFAULT_SETTINGS);
    updateSettings(Object.fromEntries(Object.entries(d.settings).filter(([k]) => known.includes(k))) as Partial<Settings>);
  }
  if (d.pendingViewed && typeof d.pendingViewed === 'object') {
    const p = load<Record<string, Record<string, boolean>>>('mg.pendingViewed', {});
    for (const [slug, ids] of Object.entries(d.pendingViewed as Record<string, Record<string, boolean>>)) p[slug] = { ...ids, ...(p[slug] ?? {}) };
    localStorage.setItem('mg.pendingViewed', JSON.stringify(p));
  }
}
