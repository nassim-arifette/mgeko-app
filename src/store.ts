import { chapterTime, type MangaCard, type MangaDetail, type Session } from './api';
import { logError } from './log';
import { KV, LEGACY, LS, STORES, idbAll, idbIdle, idbWrite, lsGet, lsHas, lsRemove, lsSet, requestPersistence, type WriteOp } from './storage';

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

/** Read/unread changes waiting to be sent to the account: slug -> chapter id -> read. */
export type PendingViewed = Record<string, Record<string, boolean>>;

/** What is kept of a queued download across restarts. */
export interface SavedDownload {
  id: string;
  mangaSlug: string;
  mangaTitle: string;
  cover: string;
  name: string;
}

type CachedDetail = MangaDetail & { _at?: number };
/** Series pages kept for offline use; the least recently cached ones are dropped beyond this. */
const MAX_DETAILS = 120;

// ---- State ----------------------------------------------------------------
// Everything is parsed once and kept here; reads never touch storage and writes go through to it.
// `lib`, `hist` and `details` are replaced, never modified in place, so objects handed to callers stay valid snapshots.

let lib: Record<string, LibraryEntry> = {};
let hist: Record<string, HistoryEntry> = {};
let histSorted: HistoryEntry[] | null = null;
const reads = new Map<string, Set<string>>();
let details: Record<string, CachedDetail> = {};
let pendingV: PendingViewed = {};
let dlQueue: SavedDownload[] = [];
let settingsCache: Settings | null = null;
let recents: string[] | null = null;

type Coll = 'library' | 'history' | 'read' | 'details';
type Single = 'pendingViewed' | 'downloadQueue';

/** Where the growing data is written: IndexedDB, or the old localStorage keys when IndexedDB cannot be used. */
let backend: 'indexeddb' | 'localstorage' = 'localstorage';
let hydrated = false;

const isObj = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
const readObj = () => Object.fromEntries([...reads].map(([slug, ids]) => [slug, [...ids]]));

function snapshot(what: Coll | Single): unknown {
  switch (what) {
    case 'library':
      return lib;
    case 'history':
      return hist;
    case 'read':
      return readObj();
    case 'details':
      return details;
    case 'pendingViewed':
      return pendingV;
    case 'downloadQueue':
      return dlQueue;
  }
}

function valueOf(coll: Coll, key: string): unknown {
  if (coll === 'library') return lib[key];
  if (coll === 'history') return hist[key];
  if (coll === 'details') return details[key];
  const ids = reads.get(key);
  return ids && ids.size ? [...ids] : undefined;
}

function idb(ops: WriteOp[], context: string) {
  idbWrite(ops).catch((e) => logError(context, e));
}

function lsSave(key: string, value: unknown) {
  try {
    lsSet(key, value);
  } catch (first) {
    // Storage full: the cached series pages are only an offline fallback, drop them and try again.
    lsRemove(LEGACY.details);
    try {
      lsSet(key, value);
    } catch (e) {
      logError(`store.save ${key}`, e ?? first);
    }
  }
}

function lsSaveDetails() {
  const keep = Object.values(details).sort((a, b) => (b._at ?? 0) - (a._at ?? 0));
  for (let n = Math.min(keep.length, 60); n > 0; n = Math.floor(n / 2)) {
    try {
      lsSet(LEGACY.details, Object.fromEntries(keep.slice(0, n).map((x) => [x.slug, x])));
      return;
    } catch {
      // Storage full: keep fewer series.
    }
  }
  lsRemove(LEGACY.details);
}

/** Nothing is written before the stored data is loaded: it would replace that data with the still empty state. */
function ready(what: string): boolean {
  if (!hydrated) logError('store.persist', new Error(`${what} changed before the store was loaded`));
  return hydrated;
}

/** Writes the given records of a collection (a record that no longer exists is deleted). */
function persist(coll: Coll, keys: string[]) {
  if (!ready(coll)) return;
  if (backend === 'indexeddb') {
    idb(keys.map((key) => ({ store: STORES[coll], key, value: valueOf(coll, key) })), `store.persist ${coll}`);
  } else if (coll === 'details') lsSaveDetails();
  else lsSave(LEGACY[coll], snapshot(coll));
}

function persistAll(coll: Coll) {
  if (!ready(coll)) return;
  if (backend !== 'indexeddb') return persist(coll, []);
  const all = snapshot(coll) as Record<string, unknown>;
  idb([{ store: STORES[coll] }, ...Object.keys(all).map((key) => ({ store: STORES[coll], key, value: valueOf(coll, key) }))], `store.persist ${coll}`);
}

function persistSingle(name: Single) {
  if (!ready(name)) return;
  if (backend === 'indexeddb') idb([{ store: STORES.kv, key: KV[name], value: snapshot(name) }], `store.persist ${name}`);
  else lsSave(LEGACY[name], snapshot(name));
}

type Listener = () => void;
const listeners = new Set<Listener>();
export function onStoreChange(fn: Listener): () => void {
  listeners.add(fn);
  return () => listeners.delete(fn);
}
let muted = false;
function emit() {
  if (muted) return;
  for (const fn of listeners) fn();
}

// ---- Loading & migration ----------------------------------------------------

interface Loaded {
  library?: Record<string, LibraryEntry>;
  history?: Record<string, HistoryEntry>;
  read?: Record<string, string[]>;
  details?: Record<string, CachedDetail>;
  pendingViewed?: PendingViewed;
  downloadQueue?: SavedDownload[];
}

/** Adds loaded data to the state. On conflict the incoming data wins, except history where the latest progress wins. */
function merge(d: Loaded): boolean {
  let changed = false;
  if (isObj(d.library) && Object.keys(d.library).length) {
    lib = { ...lib, ...d.library };
    changed = true;
  }
  if (isObj(d.history) && Object.keys(d.history).length) {
    const next = { ...hist };
    for (const [slug, e] of Object.entries(d.history)) if (isObj(e) && !((next[slug]?.updatedAt ?? 0) > (e.updatedAt ?? 0))) next[slug] = e;
    hist = next;
    histSorted = null;
    changed = true;
  }
  if (isObj(d.read)) {
    for (const [slug, ids] of Object.entries(d.read)) {
      if (!Array.isArray(ids) || !ids.length) continue;
      reads.set(slug, new Set([...(reads.get(slug) ?? []), ...ids.map(String)]));
      changed = true;
    }
  }
  if (isObj(d.details) && Object.keys(d.details).length) {
    const next = { ...details };
    for (const [slug, e] of Object.entries(d.details)) if (isObj(e) && !((next[slug]?._at ?? 0) > (e._at ?? 0))) next[slug] = e;
    details = next;
    changed = true;
  }
  if (isObj(d.pendingViewed) && Object.keys(d.pendingViewed).length) {
    const next = { ...pendingV };
    for (const [slug, ids] of Object.entries(d.pendingViewed)) if (isObj(ids)) next[slug] = { ...(next[slug] ?? {}), ...ids };
    pendingV = next;
    changed = true;
  }
  if (Array.isArray(d.downloadQueue) && d.downloadQueue.length) {
    const known = new Set(dlQueue.map((q) => q.id));
    dlQueue = [...dlQueue, ...d.downloadQueue.filter((q) => isObj(q) && typeof q.id === 'string' && !known.has(q.id))];
    changed = true;
  }
  return changed;
}

function loadLegacy(): Loaded {
  const out: Record<string, unknown> = {};
  for (const [name, key] of Object.entries(LEGACY)) {
    if (lsHas(key)) out[name] = lsGet<unknown>(key, undefined, (e) => logError(`store.load ${key}`, e));
  }
  return out as Loaded;
}

let hydration: Promise<void> | null = null;

/**
 * Loads the stored data into memory; must have resolved before anything reads the store (see main.ts).
 * At the first launch after an update from a localStorage-only version, it moves that data to IndexedDB.
 * Never rejects: when IndexedDB is unusable the app keeps working on localStorage as before.
 */
export function hydrate(): Promise<void> {
  hydration ??= load()
    .catch((e) => logError('store.hydrate', e))
    .then(() => {
      hydrated = true;
      emit();
    });
  return hydration;
}

async function load() {
  const legacy = loadLegacy();
  let stored: Loaded;
  try {
    const [library, history, read, det, kv] = await Promise.all([
      idbAll<LibraryEntry>(STORES.library),
      idbAll<HistoryEntry>(STORES.history),
      idbAll<string[]>(STORES.read),
      idbAll<CachedDetail>(STORES.details),
      idbAll<unknown>(STORES.kv),
    ]);
    stored = { library, history, read, details: det, pendingViewed: kv[KV.pendingViewed] as PendingViewed, downloadQueue: kv[KV.downloadQueue] as SavedDownload[] };
  } catch (e) {
    logError('store.hydrate indexeddb', e);
    merge(legacy);
    return;
  }
  merge(stored);
  backend = 'indexeddb';
  void requestPersistence().catch((e) => logError('store.requestPersistence', e));
  const found = Object.keys(legacy);
  if (!found.length) return;
  // Old localStorage data: it is removed only once IndexedDB holds it.
  merge(legacy);
  const ops: WriteOp[] = [];
  for (const coll of ['library', 'history', 'read', 'details'] as const) {
    for (const key of Object.keys(snapshot(coll) as object)) ops.push({ store: STORES[coll], key, value: valueOf(coll, key) });
  }
  ops.push({ store: STORES.kv, key: KV.pendingViewed, value: pendingV }, { store: STORES.kv, key: KV.downloadQueue, value: dlQueue });
  try {
    await idbWrite(ops);
  } catch (e) {
    logError('store.migrate', e);
    backend = 'localstorage';
    return;
  }
  for (const key of Object.values(LEGACY)) lsRemove(key);
}

/** Resolves once every change made so far is on disk. */
export function flushWrites(): Promise<void> {
  return idbIdle();
}

/** `localstorage` means IndexedDB could not be used and the 5 MB limit applies. */
export function storageBackend(): 'indexeddb' | 'localstorage' {
  return backend;
}

// ---- Library -------------------------------------------------------------

export function library(): Record<string, LibraryEntry> {
  return lib;
}

export function isFavorite(slug: string) {
  return slug in lib;
}

function setEntry(slug: string, e: LibraryEntry | undefined) {
  const next = { ...lib };
  if (e) next[slug] = e;
  else delete next[slug];
  lib = next;
  persist('library', [slug]);
  emit();
}

export function addFavorite(m: Pick<MangaCard, 'slug' | 'title' | 'cover'> & { chapterCount?: number; latestChapter?: string; latestId?: string; latestAt?: number; latestOrder?: number }) {
  const old = lib[m.slug];
  setEntry(m.slug, {
    slug: m.slug,
    title: m.title,
    cover: m.cover,
    addedAt: old?.addedAt ?? Date.now(),
    chapterCount: m.chapterCount ?? old?.chapterCount ?? 0,
    latestChapter: m.latestChapter ?? old?.latestChapter,
    latestId: m.latestId ?? old?.latestId,
    latestAt: m.latestAt ?? old?.latestAt,
    latestOrder: m.latestOrder ?? old?.latestOrder,
    remote: old?.remote,
    checkedAt: Date.now(),
  });
}

export function markRemote(slug: string, remote: boolean) {
  if (!lib[slug] || !!lib[slug].remote === remote) return;
  setEntry(slug, { ...lib[slug], remote });
}

export function removeFavorite(slug: string) {
  setEntry(slug, undefined);
}

export function updateFavoriteFromDetail(d: MangaDetail) {
  const old = lib[d.slug];
  if (!old) return;
  setEntry(d.slug, { ...old, title: d.title, cover: d.cover || old.cover, chapterCount: d.chapters.length, latestChapter: d.chapters[0]?.name, latestId: d.chapters[0]?.id, latestAt: chapterTime(d.chapters[0]) || old.latestAt, latestOrder: d.chapters[0]?.order || old.latestOrder, checkedAt: Date.now() });
}

// ---- Read state & history -----------------------------------------------

export function readSet(slug: string): Set<string> {
  return new Set(reads.get(slug));
}

export function setRead(slug: string, chapterIds: string[], read: boolean) {
  const s = new Set(reads.get(slug));
  for (const id of chapterIds) read ? s.add(id) : s.delete(id);
  reads.set(slug, s);
  persist('read', [slug]);
  emit();
}

export function unreadCount(slug: string): number {
  const e = lib[slug];
  if (!e) return 0;
  return Math.max(0, e.chapterCount - (reads.get(slug)?.size ?? 0));
}

export function history(): HistoryEntry[] {
  histSorted ??= Object.values(hist).sort((a, b) => b.updatedAt - a.updatedAt);
  return histSorted.slice();
}

export function historyFor(slug: string): HistoryEntry | undefined {
  return hist[slug];
}

export function recordProgress(e: Omit<HistoryEntry, 'updatedAt'>) {
  hist = { ...hist, [e.slug]: { ...e, updatedAt: Date.now() } };
  histSorted = null;
  persist('history', [e.slug]);
  emit();
}

export function removeHistory(slug?: string) {
  if (slug) {
    const next = { ...hist };
    delete next[slug];
    hist = next;
    persist('history', [slug]);
  } else {
    hist = {};
    persistAll('history');
  }
  histSorted = null;
  emit();
}

// ---- Cached details (offline fallback) ----------------------------------

export function cachedDetail(slug: string): MangaDetail | undefined {
  const d = details[slug];
  // A copy, like the freshly parsed object callers used to get: they are free to modify it.
  return d && { ...d, chapters: (d.chapters ?? []).map((c) => ({ ...c })) };
}

export function cacheDetail(d: MangaDetail) {
  const next: Record<string, CachedDetail> = { ...details, [d.slug]: { ...d, _at: Date.now() } };
  const dropped = Object.values(next)
    .sort((a, b) => (b._at ?? 0) - (a._at ?? 0))
    .slice(MAX_DETAILS)
    .map((x) => x.slug);
  for (const slug of dropped) delete next[slug];
  details = next;
  persist('details', [d.slug, ...dropped]);
}

// ---- Account & background work ----------------------------------------------

export function pendingViewed(): PendingViewed {
  return pendingV;
}

export function savePendingViewed(p: PendingViewed) {
  pendingV = p;
  persistSingle('pendingViewed');
}

/** Downloads that were waiting when the app was last closed. */
export function savedDownloadQueue(): SavedDownload[] {
  return dlQueue;
}

export function saveDownloadQueue(items: SavedDownload[]) {
  dlQueue = items;
  persistSingle('downloadQueue');
}

/** Last known account session; readable before `hydrate()`. */
export function savedSession(): Session {
  const s = lsGet<Session | null>(LS.session, null, (e) => logError('store.load session', e));
  return isObj(s) ? s : { loggedIn: false, user: null };
}

export function saveSession(s: Session) {
  lsSave(LS.session, s);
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

/** Readable before `hydrate()`. */
export function settings(): Settings {
  if (!settingsCache) {
    const saved = lsGet<Partial<Settings>>(LS.settings, {}, (e) => logError('store.load settings', e));
    settingsCache = { ...DEFAULT_SETTINGS, ...(isObj(saved) ? saved : {}) };
  }
  return { ...settingsCache };
}

export function updateSettings(patch: Partial<Settings>) {
  settingsCache = { ...settings(), ...patch };
  lsSave(LS.settings, settingsCache);
  emit();
}

export function recentSearches(): string[] {
  if (!recents) {
    const saved = lsGet<string[]>(LS.recentSearches, [], (e) => logError('store.load recentSearches', e));
    recents = Array.isArray(saved) ? saved : [];
  }
  return recents.slice();
}

function setRecentSearches(list: string[]) {
  recents = list;
  lsSave(LS.recentSearches, list);
  emit();
}

export function pushRecentSearch(q: string) {
  q = q.trim();
  if (!q) return;
  setRecentSearches([q, ...recentSearches().filter((x) => x.toLowerCase() !== q.toLowerCase())].slice(0, 8));
}

export function clearRecentSearches() {
  setRecentSearches([]);
}

// ---- Backup -----------------------------------------------------------------

export function exportData(): string {
  return JSON.stringify({ version: 1, library: lib, history: hist, read: readObj(), settings: settings(), pendingViewed: pendingV });
}

/** Merges a backup into the current data (same format since the first version). */
export function importData(json: string) {
  const d = JSON.parse(json);
  if (!isObj(d) || d.version !== 1) throw new Error('Unknown format');
  muted = true;
  try {
    // The backup wins for library and history entries; markers still waiting on this device win over the backup's.
    const waiting = pendingV;
    lib = { ...lib, ...(isObj(d.library) ? (d.library as Record<string, LibraryEntry>) : {}) };
    hist = { ...hist, ...(isObj(d.history) ? (d.history as Record<string, HistoryEntry>) : {}) };
    histSorted = null;
    merge({ read: d.read as Loaded['read'], pendingViewed: d.pendingViewed as PendingViewed });
    merge({ pendingViewed: waiting });
    for (const coll of ['library', 'history', 'read'] as const) persistAll(coll);
    persistSingle('pendingViewed');
    if (isObj(d.settings)) {
      const known = Object.keys(DEFAULT_SETTINGS);
      updateSettings(Object.fromEntries(Object.entries(d.settings).filter(([k]) => known.includes(k))) as Partial<Settings>);
    }
  } finally {
    muted = false;
  }
  emit();
}
