import { chapter as fetchChapter, type ChapterData } from './api';
import { Capacitor } from '@capacitor/core';
import { Directory, Filesystem } from '@capacitor/filesystem';
import { Network } from '@capacitor/network';
import { fetchImage, native, withFallbackHost } from './http';
import { logError } from './log';
import { readSet, saveDownloadQueue, savedDownloadQueue, settings } from './store';
import { setRemoteViewed } from './sync';

const FILES_ROOT = 'Mgeko';
const pageFile = (dir: string, i: number) => `${dir}/${String(i).padStart(4, '0')}.img`;

async function blobToBase64(b: Blob): Promise<string> {
  const buf = new Uint8Array(await b.arrayBuffer());
  let bin = '';
  for (let i = 0; i < buf.length; i += 0x8000) bin += String.fromCharCode(...buf.subarray(i, i + 0x8000));
  return btoa(bin);
}

/** True when downloads must wait (Wi-Fi-only option on a non Wi-Fi connection). */
export async function waitingForWifi(): Promise<boolean> {
  if (!settings().wifiOnlyDownloads) return false;
  try {
    return (await Network.getStatus()).connectionType !== 'wifi';
  } catch (e) {
    logError('downloads.network', e);
    return false;
  }
}
Network.addListener('networkStatusChange', () => void pump()).catch((e) => logError('downloads.network', e));

export interface DownloadedChapter {
  id: string;
  mangaSlug: string;
  mangaTitle: string;
  cover: string;
  name: string;
  pageCount: number;
  bytes: number;
  savedAt: number;
  prev: string | null;
  next: string | null;
  /** Set when pages are stored as files under Documents (otherwise they are in IndexedDB). */
  dir?: string;
}

export interface QueueItem {
  id: string;
  mangaSlug: string;
  mangaTitle: string;
  cover: string;
  name: string;
  done: number;
  total: number;
  state: 'queued' | 'running' | 'error';
  error?: string;
}

const DB_NAME = 'mgeko';
let dbPromise: Promise<IDBDatabase> | null = null;

function db(): Promise<IDBDatabase> {
  dbPromise ??= new Promise((resolve, reject) => {
    const req = indexedDB.open(DB_NAME, 1);
    req.onupgradeneeded = () => {
      const d = req.result;
      d.createObjectStore('chapters', { keyPath: 'id' });
      d.createObjectStore('pages');
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
  return dbPromise;
}

function tx<T>(stores: string[], mode: IDBTransactionMode, fn: (t: IDBTransaction) => IDBRequest<T> | void): Promise<T> {
  return db().then(
    (d) =>
      new Promise<T>((resolve, reject) => {
        const t = d.transaction(stores, mode);
        const r = fn(t);
        t.oncomplete = () => resolve(r ? r.result : (undefined as T));
        t.onerror = () => reject(t.error);
        t.onabort = () => reject(t.error);
      }),
  );
}

export function listDownloaded(): Promise<DownloadedChapter[]> {
  return tx(['chapters'], 'readonly', (t) => t.objectStore('chapters').getAll() as IDBRequest<DownloadedChapter[]>);
}

export function getDownloaded(id: string): Promise<DownloadedChapter | undefined> {
  return tx(['chapters'], 'readonly', (t) => t.objectStore('chapters').get(id) as IDBRequest<DownloadedChapter | undefined>);
}

export async function pageUrls(c: DownloadedChapter): Promise<string[]> {
  if (c.dir) {
    const base = (await Filesystem.getUri({ path: c.dir, directory: Directory.Documents })).uri;
    return Array.from({ length: c.pageCount }, (_, i) => Capacitor.convertFileSrc(`${base}/${String(i).padStart(4, '0')}.img`));
  }
  const blobs = await tx(['pages'], 'readonly', (t) =>
    t.objectStore('pages').getAll(IDBKeyRange.bound(`${c.id}#`, `${c.id}#\uffff`)) as IDBRequest<Blob[]>,
  );
  const keys = await tx(['pages'], 'readonly', (t) =>
    t.objectStore('pages').getAllKeys(IDBKeyRange.bound(`${c.id}#`, `${c.id}#\uffff`)) as IDBRequest<string[]>,
  );
  return keys
    .map((k, i) => ({ n: Number(k.split('#')[1]), b: blobs[i] }))
    .sort((a, b) => a.n - b.n)
    .map((x) => URL.createObjectURL(x.b));
}

export async function deleteDownloaded(id: string) {
  const c = await getDownloaded(id).catch((e) => void logError('downloads.delete', e));
  if (c?.dir) await Filesystem.rmdir({ path: c.dir, directory: Directory.Documents, recursive: true }).catch((e) => logError('downloads.delete files', e));
  downloadedIds.delete(id);
  await tx(['chapters', 'pages'], 'readwrite', (t) => {
    t.objectStore('chapters').delete(id);
    t.objectStore('pages').delete(IDBKeyRange.bound(`${id}#`, `${id}#\uffff`));
  });
  emit();
}

// ---- Queue ---------------------------------------------------------------

const queue: QueueItem[] = [];
let savedQueue = '[]';
function persistQueue() {
  const items = queue.map(({ id, mangaSlug, mangaTitle, cover, name }) => ({ id, mangaSlug, mangaTitle, cover, name }));
  const json = JSON.stringify(items);
  if (json === savedQueue) return;
  savedQueue = json;
  saveDownloadQueue(items);
}
let running = false;
const listeners = new Set<() => void>();
let downloadedIds = new Set<string>();
let started = false;

/**
 * Restores the waiting list saved by the previous run (interrupted downloads start again) and resumes it.
 * To call once the store is loaded.
 */
export function initDownloads() {
  if (started) return;
  started = true;
  const saved = savedDownloadQueue();
  savedQueue = JSON.stringify(saved);
  for (const q of saved) if (!queue.some((x) => x.id === q.id)) queue.push({ ...q, done: 0, total: 0, state: 'queued' });
  listDownloaded()
    .then((l) => {
      downloadedIds = new Set(l.map((c) => c.id));
      for (let i = queue.length - 1; i >= 0; i--) if (downloadedIds.has(queue[i].id) && queue[i].state !== 'running') queue.splice(i, 1);
    })
    .catch((e) => logError('downloads.init', e))
    .then(() => {
      emit();
      if (queue.length) void pump();
    });
}

export function onDownloadsChange(fn: () => void) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}
function emit() {
  persistQueue();
  for (const fn of listeners) fn();
}

export const isDownloaded = (id: string) => downloadedIds.has(id);
export const queueItems = () => queue.slice();
export const queued = (id: string) => queue.find((q) => q.id === id);

export function enqueue(items: { id: string; mangaSlug: string; mangaTitle: string; cover: string; name: string }[]) {
  for (const it of items) {
    if (downloadedIds.has(it.id) || queue.some((q) => q.id === it.id)) continue;
    queue.push({ ...it, done: 0, total: 0, state: 'queued' });
  }
  emit();
  void pump();
}

export function cancel(id: string) {
  const i = queue.findIndex((q) => q.id === id && q.state !== 'running');
  if (i >= 0) queue.splice(i, 1);
  emit();
}

export function retry(id: string) {
  const q = queue.find((x) => x.id === id);
  if (q && q.state === 'error') {
    q.state = 'queued';
    q.error = undefined;
    emit();
    void pump();
  }
}

async function pump() {
  if (running) return;
  running = true;
  try {
    for (;;) {
      if (await waitingForWifi()) break;
      const item = queue.find((q) => q.state === 'queued');
      if (!item) break;
      item.state = 'running';
      emit();
      try {
        await downloadOne(item);
        queue.splice(queue.indexOf(item), 1);
        downloadedIds.add(item.id);
      } catch (e) {
        logError(`downloads.chapter ${item.id}`, e);
        item.state = 'error';
        item.error = e instanceof Error ? e.message : String(e);
      }
      emit();
    }
  } finally {
    running = false;
  }
}

async function downloadOne(item: QueueItem) {
  const data: ChapterData = await fetchChapter(item.id);
  // Fetching the reader page while signed in marks the chapter as viewed on the account: undo that if it is unread here.
  if (!readSet(item.mangaSlug).has(item.id)) void setRemoteViewed(item.mangaSlug, [item.id], false);
  item.total = data.pages.length;
  emit();
  let bytes = 0;
  let next = 0;
  const dir = native && settings().downloadDir === 'documents' ? `${FILES_ROOT}/${item.mangaSlug}/${item.id}` : undefined;
  if (dir) await Filesystem.mkdir({ path: dir, directory: Directory.Documents, recursive: true }).catch(() => undefined);
  const worker = async () => {
    while (next < data.pages.length) {
      const i = next++;
      const url = data.pages[i];
      let blob: Blob;
      try {
        blob = await fetchImage(url);
      } catch {
        blob = await fetchImage(withFallbackHost(url));
      }
      bytes += blob.size;
      if (dir) await Filesystem.writeFile({ path: pageFile(dir, i), directory: Directory.Documents, data: await blobToBase64(blob) });
      else await tx(['pages'], 'readwrite', (t) => t.objectStore('pages').put(blob, `${item.id}#${String(i).padStart(4, '0')}`));
      item.done++;
      emit();
    }
  };
  await Promise.all([worker(), worker(), worker(), worker()]);
  const rec: DownloadedChapter = {
    id: item.id,
    mangaSlug: data.mangaSlug || item.mangaSlug,
    mangaTitle: data.mangaTitle || item.mangaTitle,
    cover: item.cover,
    name: data.name,
    pageCount: data.pages.length,
    bytes,
    savedAt: Date.now(),
    prev: data.prev,
    next: data.next,
    dir,
  };
  await tx(['chapters'], 'readwrite', (t) => t.objectStore('chapters').put(rec));
}
