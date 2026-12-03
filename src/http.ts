import { Capacitor, CapacitorHttp, CapacitorCookies } from '@capacitor/core';

export const native = Capacitor.isNativePlatform();
export const SITE = 'https://www.mgeko.cc';
export const IMG_HOST = 'https://imgsrv5.com';
export const IMG_FALLBACK_HOST = 'https://images.mgeko.cc';
const UA = 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Mobile Safari/537.36';

export class HttpError extends Error {
  constructor(public status: number, url: string) {
    super(
      status === 403 || status === 429 || status === 503
        ? `mgeko refused the request (${status}), probably its anti-bot protection. Wait a moment and try again.`
        : status === 401
          ? 'Your session expired: sign in again in Account & settings.'
          : status === 404
            ? 'This page no longer exists on mgeko.'
            : status >= 500
              ? `mgeko is having trouble (${status}). Try again later.`
              : `HTTP ${status} — ${url}`,
    );
  }
}

const cache = new Map<string, { at: number; body: string }>();
const TTL = 5 * 60_000;

function siteUrl(path: string) {
  return native ? SITE + path : '/mg' + path;
}

export async function getText(path: string, opts: { fresh?: boolean } = {}): Promise<string> {
  const hit = cache.get(path);
  if (!opts.fresh && hit && Date.now() - hit.at < TTL) return hit.body;
  let body: string;
  if (native) {
    const r = await CapacitorHttp.get({
      url: SITE + path,
      headers: { 'User-Agent': UA, Accept: 'text/html,application/json;q=0.9,*/*;q=0.8' },
      responseType: 'text',
    });
    if (r.status >= 400) throw new HttpError(r.status, path);
    body = typeof r.data === 'string' ? r.data : JSON.stringify(r.data);
  } else {
    const r = await fetch(siteUrl(path), { credentials: 'include' });
    if (!r.ok) throw new HttpError(r.status, path);
    body = await r.text();
  }
  cache.set(path, { at: Date.now(), body });
  return body;
}

export async function getJSON<T>(path: string, opts: { fresh?: boolean } = {}): Promise<T> {
  return JSON.parse(await getText(path, opts)) as T;
}

export async function getDoc(path: string, opts: { fresh?: boolean } = {}): Promise<Document> {
  return new DOMParser().parseFromString(await getText(path, opts), 'text/html');
}

export function invalidate(prefix = '') {
  for (const k of cache.keys()) if (k.startsWith(prefix)) cache.delete(k);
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
