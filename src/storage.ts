/**
 * The only module that touches localStorage and the app's IndexedDB data base, and the one place where storage keys live.
 * Small values that must be readable synchronously at start-up stay in localStorage; everything that grows goes to IndexedDB.
 */

/** localStorage keys still in use. */
export const LS = {
  settings: 'mg.settings',
  recentSearches: 'mg.recentSearches',
  session: 'mg.session',
  log: 'mg.log',
  feedChecked: 'mg.feedChecked',
  trackers: 'mg.trackers',
  genres: 'mg.genres',
  ratings: 'mg.ratings',
} as const;

/**
 * localStorage keys of versions up to 1.8.1. Their content is moved to IndexedDB at the first launch;
 * they are also where the data goes when IndexedDB cannot be opened.
 */
export const LEGACY = {
  library: 'mg.library',
  history: 'mg.history',
  read: 'mg.read',
  details: 'mg.details',
  pendingViewed: 'mg.pendingViewed',
  downloadQueue: 'mg.downloadQueue',
} as const;

/** Separate from the `mgeko` data base of downloads.ts, so opening it can never disturb downloaded chapters. */
const DB_NAME = 'mgeko-data';
const DB_VERSION = 1;

/** Object stores of the data base. All use out-of-line string keys. */
export const STORES = {
  /** slug -> LibraryEntry */
  library: 'library',
  /** slug -> HistoryEntry */
  history: 'history',
  /** slug -> ids of the chapters read */
  read: 'read',
  /** slug -> cached series page */
  details: 'details',
  /** Single values, see KV. */
  kv: 'kv',
  /** path -> { at, body }: last response of each cached GET, with an index on `at`. */
  http: 'http',
} as const;
export type StoreName = (typeof STORES)[keyof typeof STORES];

/** Keys of the `kv` store. */
export const KV = {
  pendingViewed: 'pendingViewed',
  downloadQueue: 'downloadQueue',
  /** What the recommendations learned about series, see recommend/cache.ts. */
  recommend: 'recommend',
} as const;

// ---- localStorage ---------------------------------------------------------

export function lsHas(key: string): boolean {
  try {
    return localStorage.getItem(key) !== null;
  } catch {
    return false;
  }
}

/** Parsed value of a key, or `fallback` when it is missing or unreadable (`onError` is told about the latter). */
export function lsGet<T>(key: string, fallback: T, onError?: (e: unknown) => void): T {
  try {
    const raw = localStorage.getItem(key);
    return raw ? (JSON.parse(raw) as T) : fallback;
  } catch (e) {
    onError?.(e);
    return fallback;
  }
}

/** Throws when the value cannot be stored (quota reached, storage disabled). */
export function lsSet(key: string, value: unknown) {
  localStorage.setItem(key, JSON.stringify(value));
}

export function lsRemove(key: string) {
  try {
    localStorage.removeItem(key);
  } catch {
    // Storage disabled: there is nothing to remove.
  }
}

// ---- IndexedDB ------------------------------------------------------------

const OPEN_TIMEOUT = 4000;
let dbPromise: Promise<IDBDatabase> | null = null;

function openDb(): Promise<IDBDatabase> {
  dbPromise ??= new Promise<IDBDatabase>((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('IndexedDB did not open in time')), OPEN_TIMEOUT);
    const fail = (e: unknown) => {
      clearTimeout(timer);
      reject(e ?? new Error('IndexedDB is not available'));
    };
    try {
      const req = indexedDB.open(DB_NAME, DB_VERSION);
      req.onupgradeneeded = () => {
        const d = req.result;
        for (const name of Object.values(STORES)) {
          if (d.objectStoreNames.contains(name)) continue;
          const s = d.createObjectStore(name);
          if (name === STORES.http) s.createIndex('at', 'at');
        }
      };
      req.onsuccess = () => {
        clearTimeout(timer);
        const d = req.result;
        d.onversionchange = () => d.close();
        d.onclose = () => (dbPromise = null);
        resolve(d);
      };
      req.onerror = () => fail(req.error);
      req.onblocked = () => fail(new Error('IndexedDB is blocked by another tab'));
    } catch (e) {
      fail(e);
    }
  });
  dbPromise.catch(() => (dbPromise = null));
  return dbPromise;
}

function run<T>(stores: StoreName[], mode: IDBTransactionMode, fn: (t: IDBTransaction) => (() => T) | void): Promise<T> {
  return openDb().then(
    (d) =>
      new Promise<T>((resolve, reject) => {
        const t = d.transaction(stores, mode);
        const result = fn(t);
        t.oncomplete = () => resolve(result ? result() : (undefined as T));
        t.onerror = () => reject(t.error);
        t.onabort = () => reject(t.error ?? new Error('IndexedDB transaction aborted'));
      }),
  );
}

/** Every record of a store, keyed by its key. */
export function idbAll<T>(store: StoreName): Promise<Record<string, T>> {
  return run([store], 'readonly', (t) => {
    const keys = t.objectStore(store).getAllKeys();
    const values = t.objectStore(store).getAll() as IDBRequest<T[]>;
    return () => Object.fromEntries(keys.result.map((k, i) => [String(k), values.result[i]]));
  });
}

export function idbGet<T>(store: StoreName, key: string): Promise<T | undefined> {
  return run([store], 'readonly', (t) => {
    const r = t.objectStore(store).get(key) as IDBRequest<T | undefined>;
    return () => r.result;
  });
}

/** [key, indexed value] of every record, read from an index without loading the records. */
export function idbIndex(store: StoreName, index: string): Promise<[string, number][]> {
  return run([store], 'readonly', (t) => {
    const out: [string, number][] = [];
    const req = t.objectStore(store).index(index).openKeyCursor();
    req.onsuccess = () => {
      const c = req.result;
      if (!c) return;
      out.push([String(c.primaryKey), Number(c.key)]);
      c.continue();
    };
    return () => out;
  });
}

/** One change to a store: put `value` at `key`, delete `key` (no value), or empty the store (no key). */
export interface WriteOp {
  store: StoreName;
  key?: string;
  value?: unknown;
}

let writes: Promise<unknown> = Promise.resolve();

/** Applies the changes in one transaction (all or nothing). Transactions run in the order they were requested. */
export function idbWrite(ops: WriteOp[]): Promise<void> {
  if (!ops.length) return Promise.resolve();
  const p = run<void>([...new Set(ops.map((o) => o.store))], 'readwrite', (t) => {
    for (const o of ops) {
      const s = t.objectStore(o.store);
      if (o.key === undefined) s.clear();
      else if (o.value === undefined) s.delete(o.key);
      else s.put(o.value, o.key);
    }
  });
  const settled = p.catch(() => undefined);
  writes = writes.then(() => settled);
  return p;
}

/** Resolves once every write requested so far is on disk (or has failed). */
export function idbIdle(): Promise<void> {
  return writes.then(() => undefined);
}

/** Asks the browser not to evict the app's data under storage pressure. */
export async function requestPersistence(): Promise<boolean> {
  return (await navigator.storage?.persist?.()) ?? false;
}
