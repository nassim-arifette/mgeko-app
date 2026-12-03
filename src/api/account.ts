import { getDoc, getJSON, getText, post, upload, invalidate } from '../http';
import { IMG_BASE, imgSrc, mangaSlugFromHref, parseHtml, txt, type MangaCard } from './shared';

export interface Session {
  loggedIn: boolean;
  user: string | null;
}

export async function session(): Promise<Session> {
  try {
    const d = await getJSON<{ logged_in: boolean; user: string }>('/usercheck/', { fresh: true });
    return { loggedIn: !!d.logged_in, user: d.logged_in ? d.user : null };
  } catch {
    return { loggedIn: false, user: null };
  }
}

export async function login(user: string, pass: string): Promise<Session> {
  const doc = await getDoc('/portal/api/login/', { fresh: true });
  const token = doc.querySelector('input[name="csrfmiddlewaretoken"]')?.getAttribute('value') ?? '';
  await post('/portal/api/login/', { form: { csrfmiddlewaretoken: token, user, pass } });
  invalidate();
  return session();
}

export async function signup(user: string, email: string, pass: string): Promise<{ session: Session; message: string }> {
  const doc = await getDoc('/portal/api/signup/', { fresh: true });
  const token = doc.querySelector('input[name="csrfmiddlewaretoken"]')?.getAttribute('value') ?? '';
  const r = await post('/portal/api/signup/', { form: { csrfmiddlewaretoken: token, user, email, pass, passc: pass } });
  const resDoc = parseHtml(r.text);
  const message = txt(resDoc.querySelector('.an-error, .error, .errorlist, .alert, .messages'));
  invalidate();
  return { session: await session(), message };
}

export async function logout(): Promise<void> {
  const doc = await getDoc('/jumbo/manga/', { fresh: true }).catch(() => null);
  const token = doc?.querySelector('input[name="csrfmiddlewaretoken"]')?.getAttribute('value') ?? '';
  await post('/portal/api/logout/', { form: { csrfmiddlewaretoken: token } }).catch(() => undefined);
  invalidate();
}

export async function setRemoteBookmark(mangaId: number, on: boolean): Promise<boolean> {
  const r = await post(on ? '/api/v1/addbookmark/' : '/api/v1/bookmarkremovel/', { json: { manga_id: mangaId } });
  try {
    return JSON.parse(r.text).action === 'success';
  } catch {
    return false;
  }
}

/** One page of `/portal/bookmark/`: its series and the highest page number it links to. */
export function parseBookmarksPage(html: string): { items: MangaCard[]; lastPage: number } {
  const doc = parseHtml(html);
  if (doc.querySelector('input[name="pass"]')) throw new Error('Not signed in');
  let lastPage = 1;
  for (const a of doc.querySelectorAll('.pagination a[href*="page="]')) {
    const n = Number(a.getAttribute('href')!.match(/page=(\d+)/)?.[1]);
    if (n > lastPage) lastPage = n;
  }
  const out = new Map<string, MangaCard>();
  const scope = doc.querySelector('#_libnovels') ?? doc;
  for (const a of scope.querySelectorAll('a[href*="/manga/"]')) {
    const slug = mangaSlugFromHref(a.getAttribute('href'));
    if (!slug || out.has(slug)) continue;
    const img = a.querySelector('img') ?? a.closest('li')?.querySelector('img') ?? null;
    const title = a.getAttribute('title') || img?.getAttribute('alt') || txt(a);
    if (!title) continue;
    out.set(slug, { slug, title, cover: imgSrc(img) });
  }
  return { items: [...out.values()], lastPage };
}

/** Series bookmarked on the site account (all pages). */
export async function remoteBookmarks(): Promise<MangaCard[]> {
  const out = new Map<string, MangaCard>();
  let last = 1;
  for (let page = 1; page <= last && page <= 50; page++) {
    const p = parseBookmarksPage(await getText(`/portal/bookmark/?page=${page}`, { fresh: true }));
    if (p.lastPage > last) last = p.lastPage;
    const before = out.size;
    for (const m of p.items) if (!out.has(m.slug)) out.set(m.slug, m);
    if (out.size === before) break;
  }
  return [...out.values()];
}

// ---- Profile -------------------------------------------------------------------

export interface Profile {
  email: string;
  /** Null until the account has posted its first comment on the site. */
  commentName: string | null;
  avatar: string;
}

/** Parses `/portal/settings/`. */
export function parseProfile(html: string): Profile {
  const doc = parseHtml(html);
  if (doc.querySelector('input[name="pass"]')) throw new Error('Not signed in');
  const name = doc.querySelector<HTMLInputElement>('#commentorNameInput');
  const av = doc.querySelector('#preview')?.getAttribute('src') ?? '';
  return {
    email: html.match(/email:\s*'([^']*)'/)?.[1] ?? '',
    commentName: name ? (name.getAttribute('value') ?? '') : null,
    avatar: av ? (av.startsWith('http') ? av : IMG_BASE + av) : '',
  };
}

export async function profile(): Promise<Profile> {
  return parseProfile(await getText('/portal/settings/', { fresh: true }));
}

/** Changes the account email and/or password (empty password = unchanged). Returns the saved email. */
export async function updateAccount(email: string, password: string): Promise<string> {
  const r = await post('/portal/api/update/user_info/', { json: { email, password } });
  let d: { status?: string; email?: string; message?: string };
  try {
    d = JSON.parse(r.text);
  } catch {
    throw new Error(`Server error (${r.status})`);
  }
  if (d.status !== 'success') throw new Error(d.message || 'Update refused by mgeko.');
  return d.email ?? email;
}

export async function changeCommentName(name: string): Promise<void> {
  const r = await post('/cmt/change/commentor/name/', { form: { commentor_name: name } });
  let d: { error?: string };
  try {
    d = JSON.parse(r.text);
  } catch {
    throw new Error(`Server error (${r.status})`);
  }
  if (d.error) throw new Error(d.error);
}

/** Uploads a new comment avatar; returns its URL. */
export async function uploadAvatar(file: File): Promise<string> {
  const r = await upload('/cmt/upload/commentor/avatar/', 'avatar', file);
  let d: { uploaded?: number; url?: string; error?: string; message?: string };
  try {
    d = JSON.parse(r.text);
  } catch {
    throw new Error(`Server error (${r.status})`);
  }
  if (d.uploaded !== 1 || !d.url) throw new Error(d.error || d.message || 'Avatar upload failed.');
  return d.url.startsWith('http') ? d.url : IMG_BASE + d.url;
}
