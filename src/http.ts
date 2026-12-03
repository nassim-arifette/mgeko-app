import { Capacitor, CapacitorHttp, CapacitorCookies } from '@capacitor/core';
import { logError } from './log';
import { STORES, idbGet, idbIndex, idbWrite, type WriteOp } from './storage';

export const native = Capacitor.isNativePlatform();
/** Android only: the APK updater and the background chapter check have no iOS counterpart. */
export const android = Capacitor.getPlatform() === 'android';
export const ios = Capacitor.getPlatform() === 'ios';
export const SITE = 'https://www.mgeko.cc';
export const IMG_HOST = 'https://imgsrv5.com';
export const IMG_FALLBACK_HOST = 'https://images.mgeko.cc';
const UA = 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Mobile Safari/537.36';

export class HttpError extends Error {
  constructor(
    public status: number,
    url: string,
  ) {
    super(
      status === 403 || status === 429 || status === 503
        ? `mgeko refused the request (${status}), probably its anti-bot protection. Wait a moment and try again.`
        : status === 401
          ? 'Your session expired: sign in again in Settings.'
          : status === 404
            ? 'This page no longer exists on mgeko.'
            : status >= 500
              ? `mgeko is having trouble (${status}). Try again later.`
              : `HTTP ${status} — ${url}`,
    );
  }
}

/** A response younger than this is served without asking the site again. */
const TTL = 5 * 60_000;
/** Bounds of the in-memory cache. */
const MEM_ENTRIES = 40;
const MEM_CHARS = 8_000_000;
/** Bounds of the copies kept on disk for the next launch and for offline use. */
const DISK_ENTRIES = 150;
const DISK_BODY_CHARS = 2_000_000;

interface Cached {
  at: number;
  body: string;
}
/** Most recently used last. */
const mem = new Map<string, Cached>();
let memChars = 0;
/** path -> time of the copy on disk. The copies themselves are read on demand. */
const disk = new Map<string, number>();
/** Paths whose last answer was an expired copy because the site could not be reached. */
const stale = new Set<string>();
/** Requests on their way; one that is invalidated meanwhile must not be cached. */
const flying = new Set<{ path: string; dirty: boolean }>();
/** Responses older than this must be checked with the site again, see `expire()`. */
let expiredBefore = 0;
/** False when IndexedDB is unusable: the cache then lives in memory only. */
let diskEnabled = true;

function write(ops: WriteOp[], context: string) {
  if (diskEnabled) idbWrite(ops).catch((e) => logError(context, e));
}

/** Loads the list of responses kept on disk; until it resolves only the in-memory cache is used. */
export async function initHttpCache(): Promise<void> {
  try {
    for (const [path, at] of await idbIndex(STORES.http, 'at')) if (!disk.has(path)) disk.set(path, at);
  } catch (e) {
    diskEnabled = false;
    logError('http.cache load', e);
  }
}

function dropMem(path: string) {
  const old = mem.get(path);
  if (!old) return;
  memChars -= old.body.length;
  mem.delete(path);
}

function remember(path: string, c: Cached) {
  dropMem(path);
  mem.set(path, c);
  memChars += c.body.length;
  for (const k of mem.keys()) {
    if (mem.size <= MEM_ENTRIES && memChars <= MEM_CHARS) break;
    if (k !== path) dropMem(k);
  }
}

function store(path: string, c: Cached, persist: boolean) {
  remember(path, c);
  if (!diskEnabled || (!persist && !disk.has(path))) return;
  const ops: WriteOp[] = [];
  if (c.body.length > DISK_BODY_CHARS) {
    // Too big to keep: an older copy must not outlive it either.
    if (!disk.delete(path)) return;
    ops.push({ store: STORES.http, key: path });
  } else {
    disk.set(path, c.at);
    ops.push({ store: STORES.http, key: path, value: c });
    while (disk.size > DISK_ENTRIES) {
      let oldest = path;
      for (const [k, at] of disk) if (at < disk.get(oldest)!) oldest = k;
      if (oldest === path) break;
      disk.delete(oldest);
      ops.push({ store: STORES.http, key: oldest });
    }
  }
  write(ops, 'http.cache write');
}

/** Last known response for a path, whatever its age. */
async function lookup(path: string): Promise<Cached | undefined> {
  const hit = mem.get(path);
  if (hit) return hit;
  const at = disk.get(path);
  if (at === undefined) return undefined;
  try {
    const c = await idbGet<Cached>(STORES.http, path);
    // Invalidated or replaced while it was being read.
    if (!c || disk.get(path) !== c.at) return mem.get(path);
    if (!mem.has(path)) remember(path, c);
    return c;
  } catch (e) {
    logError('http.cache read', e);
    return undefined;
  }
}

/** True when the site did not answer, as opposed to answering that the page is gone or the session expired. */
function unreachable(e: unknown) {
  return !(e instanceof HttpError) || e.status >= 500 || e.status === 403 || e.status === 429;
}

function siteUrl(path: string) {
  return native ? SITE + path : '/mg' + path;
}

async function request(path: string): Promise<string> {
  if (native) {
    const r = await CapacitorHttp.get({
      url: SITE + path,
      headers: { 'User-Agent': UA, Accept: 'text/html,application/json;q=0.9,*/*;q=0.8' },
      responseType: 'text',
    });
    if (r.status >= 400) throw new HttpError(r.status, path);
    return typeof r.data === 'string' ? r.data : JSON.stringify(r.data);
  }
  const r = await fetch(siteUrl(path), { credentials: 'include' });
  if (!r.ok) throw new HttpError(r.status, path);
  return r.text();
}

/**
 * GET a page of the site.
 * - Default: a response younger than 5 minutes is reused (also across restarts). Otherwise the site is asked, and when it
 *   cannot be reached (offline, network error, 5xx or anti-bot refusal) the last known response is returned instead,
 *   whatever its age; `servedStale()` then tells so.
 * - `fresh`: always asks the site and never falls back to a cached response.
 */
export async function getText(path: string, opts: { fresh?: boolean } = {}): Promise<string> {
  const fresh = !!opts.fresh;
  if (!fresh) {
    const hit = await lookup(path);
    if (hit && hit.at > expiredBefore && Date.now() - hit.at < TTL) {
      remember(path, hit);
      stale.delete(path);
      return hit.body;
    }
    if (hit && !navigator.onLine) {
      stale.add(path);
      return hit.body;
    }
  }
  const flight = { path, dirty: false };
  flying.add(flight);
  let body: string;
  try {
    body = await request(path);
  } catch (e) {
    const hit = !fresh && !flight.dirty && unreachable(e) ? await lookup(path) : undefined;
    if (!hit || flight.dirty) throw e;
    stale.add(path);
    return hit.body;
  } finally {
    flying.delete(flight);
  }
  stale.delete(path);
  if (!flight.dirty) store(path, { at: Date.now(), body }, !fresh);
  return body;
}

/**
 * True when the last answer for a path starting with `prefix` was an expired copy served because the site was unreachable.
 * Screens can use it to say that the content may be outdated; the account sync uses it to ignore such content.
 */
export function servedStale(prefix: string): boolean {
  for (const p of stale) if (p.startsWith(prefix)) return true;
  return false;
}

export async function getJSON<T>(path: string, opts: { fresh?: boolean } = {}): Promise<T> {
  return JSON.parse(await getText(path, opts)) as T;
}

export async function getDoc(path: string, opts: { fresh?: boolean } = {}): Promise<Document> {
  return new DOMParser().parseFromString(await getText(path, opts), 'text/html');
}

/**
 * Makes every cached response due for a new request, while keeping it as the fallback when the site cannot be reached.
 * This is what a user-requested refresh needs; `invalidate()` is for content known to be wrong.
 */
export function expire() {
  expiredBefore = Date.now();
}

/** When the user last asked for a refresh (0 = never): what was computed from older responses is due again. */
export const expiredAt = () => expiredBefore;

/** Forgets the cached responses, in memory and on disk, of every path starting with `prefix` (all of them by default). */
export function invalidate(prefix = '') {
  for (const k of [...mem.keys()]) if (k.startsWith(prefix)) dropMem(k);
  for (const k of [...stale]) if (k.startsWith(prefix)) stale.delete(k);
  for (const f of flying) if (f.path.startsWith(prefix)) f.dirty = true;
  const ops: WriteOp[] = [];
  if (!prefix) {
    ops.push({ store: STORES.http });
    disk.clear();
  } else {
    for (const k of [...disk.keys()]) {
      if (!k.startsWith(prefix)) continue;
      disk.delete(k);
      ops.push({ store: STORES.http, key: k });
    }
  }
  write(ops, 'http.cache invalidate');
}

/** POST to the site; `form` sends application/x-www-form-urlencoded, `json` sends a JSON body. */
export async function post(path: string, body: { form?: Record<string, string>; json?: unknown }): Promise<{ status: number; text: string }> {
  const headers: Record<string, string> = { 'User-Agent': UA, Referer: SITE + path, Origin: SITE };
  let data: string;
  if (body.form) {
    headers['Content-Type'] = 'application/x-www-form-urlencoded';
    data = new URLSearchParams(body.form).toString();
  } else {
    headers['Content-Type'] = 'application/json';
    data = JSON.stringify(body.json ?? {});
  }
  const csrf = await csrfToken();
  if (csrf) headers['X-CSRFToken'] = csrf;
  if (native) {
    const r = await CapacitorHttp.post({ url: SITE + path, headers, data, responseType: 'text' });
    return { status: r.status, text: typeof r.data === 'string' ? r.data : JSON.stringify(r.data) };
  }
  delete headers['User-Agent'];
  delete headers.Referer;
  delete headers.Origin;
  const r = await fetch(siteUrl(path), { method: 'POST', headers, body: data, credentials: 'include' });
  return { status: r.status, text: await r.text() };
}

/** Multipart upload of one file. On Android the patched fetch goes through the native HTTP stack (no CORS, shared cookies). */
export async function upload(path: string, field: string, file: File): Promise<{ status: number; text: string }> {
  const fd = new FormData();
  fd.append(field, file, file.name);
  const headers: Record<string, string> = { Accept: 'application/json' };
  const csrf = await csrfToken();
  if (csrf) headers['X-CSRFToken'] = csrf;
  if (native) Object.assign(headers, { Referer: SITE + '/portal/settings/', Origin: SITE });
  const r = await fetch(siteUrl(path), { method: 'POST', headers, body: fd, credentials: 'include' });
  return { status: r.status, text: await r.text() };
}

export async function csrfToken(): Promise<string | null> {
  const raw = native ? await CapacitorCookies.getCookies({ url: SITE }).then((c) => c.csrftoken ?? null) : readCookie('csrftoken');
  return raw || null;
}

function readCookie(name: string): string | null {
  const m = document.cookie.match(new RegExp('(?:^|; )' + name + '=([^;]*)'));
  return m ? decodeURIComponent(m[1]) : null;
}

export async function clearSiteCookies() {
  if (native) {
    await CapacitorCookies.clearCookies({ url: SITE });
  } else {
    for (const c of document.cookie.split('; ')) {
      const n = c.split('=')[0];
      document.cookie = `${n}=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/`;
    }
  }
  invalidate();
}

/** Downloads an image as a Blob (used for offline chapters). */
export async function fetchImage(url: string): Promise<Blob> {
  if (native) {
    const r = await CapacitorHttp.get({ url, headers: { 'User-Agent': UA }, responseType: 'blob' });
    if (r.status >= 400) throw new HttpError(r.status, url);
    const bin = atob(String(r.data));
    const bytes = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    return new Blob([bytes], { type: r.headers['Content-Type'] || r.headers['content-type'] || 'image/jpeg' });
  }
  const proxied = url.replace(IMG_HOST, '/img5').replace(IMG_FALLBACK_HOST, '/imgcdn');
  const r = await fetch(proxied);
  if (!r.ok) throw new HttpError(r.status, url);
  return r.blob();
}

export function withFallbackHost(url: string): string {
  return url.startsWith(IMG_HOST) ? IMG_FALLBACK_HOST + url.slice(IMG_HOST.length) : url;
}
