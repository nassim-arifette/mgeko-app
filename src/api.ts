import { getDoc, getJSON, getText, post, upload, invalidate, SITE } from './http';

export interface MangaCard {
  slug: string;
  title: string;
  cover: string;
  latest?: string;
  rating?: number;
  description?: string;
  badge?: string;
  views?: string;
  updated?: string;
}

export interface Chapter {
  id: string;
  name: string;
  date: string;
  ago: string;
  /** Site-wide numeric chapter id (also orders chapters by upload). */
  order: number;
  /** Account "viewed" marker; undefined when signed out. */
  viewed?: boolean;
}

export interface MangaDetail {
  slug: string;
  id: number | null;
  title: string;
  altTitle: string;
  author: string;
  cover: string;
  rating: number | null;
  ratingCount: number | null;
  status: string;
  views: string;
  bookmarks: string;
  genres: string[];
  summary: string;
  lastUpdate: string;
  /** Chapters the account has viewed (the site needs 20 to unlock rating); null when signed out. */
  readCount: number | null;
  /** Key of the series comment thread; the site uses its own slug here, often different from the URL slug. */
  commentSlug?: string;
  chapters: Chapter[];
}

export interface ChapterData {
  id: string;
  numericId: number | null;
  mangaSlug: string;
  mangaTitle: string;
  name: string;
  pages: string[];
  prev: string | null;
  next: string | null;
}

export interface BrowseFilters {
  q?: string;
  sort?: string;
  type?: string;
  status?: string;
  include_genres?: string[];
  exclude_genres?: string[];
  safe_mode?: boolean;
}

export interface BrowsePage {
  items: MangaCard[];
  page: number;
  numPages: number;
  total: number;
}

export const SORTS: [string, string][] = [
  ['latest', 'Latest updates'],
  ['popular_daily', 'Popular (today)'],
  ['popular_weekly', 'Popular (week)'],
  ['popular_monthly', 'Popular (month)'],
  ['popular_all_time', 'Popular (all time)'],
  ['rating', 'Top rated'],
  ['recently_added', 'Recently added'],
  ['az', 'Title A–Z'],
  ['za', 'Title Z–A'],
];

export const TYPES: [string, string][] = [
  ['', 'All types'],
  ['manga', 'Manga'],
  ['manhwa', 'Manhwa'],
  ['manhua', 'Manhua'],
  ['webtoon', 'Webtoon'],
];

export const STATUSES: [string, string][] = [
  ['', 'All statuses'],
  ['ongoing', 'Ongoing'],
  ['completed', 'Completed'],
  ['hiatus', 'Hiatus'],
];

export const GENRES = [
  'Action', 'Adventure', 'Comedy', 'Cooking', 'Drama', 'Fantasy', 'Gender bender', 'Harem', 'Historical', 'Horror',
  'Isekai', 'Josei', 'Martial arts', 'Mature', 'Mecha', 'Medical', 'Mystery', 'One shot', 'Psychological', 'Romance',
  'School life', 'Sci fi', 'Seinen', 'Shoujo', 'Shounen', 'Slice of life', 'Sports', 'Supernatural', 'Tragedy',
  'Webtoons', 'Manga', 'Manhua', 'Manhwa',
];

const COVER_BASE = 'https://imgsrv5.com/avatar/288x412';

const txt = (el: Element | null | undefined) => (el?.textContent ?? '').replace(/\s+/g, ' ').trim();

export function mangaSlugFromHref(href: string | null): string | null {
  const m = href?.match(/\/manga\/([^/?#]+)/);
  return m ? m[1] : null;
}

export function chapterIdFromHref(href: string | null): string | null {
  const m = href?.match(/\/reader\/[a-z]+\/([^/?#]+)/);
  return m ? m[1] : null;
}

/** "45-eng-li" -> "Chapter 45", "44-5-eng-li" -> "Chapter 44.5". */
export function chapterLabel(raw: string): string {
  let s = raw.trim().replace(/^.*-chapter-/, '').replace(/(-eng)?(-li)?$/i, '').replace(/-eng-?.*$/i, '');
  if (/^\d+(-\d+)?$/.test(s)) return 'Chapter ' + s.replace('-', '.');
  s = s.replace(/-/g, ' ').trim();
  return s ? s.charAt(0).toUpperCase() + s.slice(1) : raw;
}

function absCover(src: string | null | undefined): string {
  if (!src) return '';
  if (src.startsWith('http')) return src;
  if (src.startsWith('/media/')) return COVER_BASE + src;
  return SITE + src;
}

function imgSrc(img: Element | null): string {
  if (!img) return '';
  const ds = img.getAttribute('data-src');
  const s = ds && !ds.includes('placeholder') ? ds : img.getAttribute('src');
  return absCover(s);
}

export async function mostViewed(period: '1d' | '1w' | '1m'): Promise<MangaCard[]> {
  const d = await getJSON<{ manga: { name: string; slug: string; cover_url: string; latest_chapter: string; last_updated: string; rating: number }[] }>(
    `/api/most-viewed/?period=${period}`,
  );
  return d.manga.map((m) => ({
    slug: m.slug,
    title: m.name,
    cover: absCover(m.cover_url),
    latest: chapterLabel(m.latest_chapter),
    rating: m.rating,
    updated: m.last_updated,
  }));
}

export function browseQuery(f: BrowseFilters, page: number): string {
  const p = new URLSearchParams();
  p.set('page', String(page));
  p.set('sort', f.sort || 'latest');
  if (f.q) p.set('q', f.q);
  if (f.type) p.set('type', f.type);
  if (f.status) p.set('status', f.status);
  if (f.include_genres?.length) p.set('include_genres', f.include_genres.join(','));
  if (f.exclude_genres?.length) p.set('exclude_genres', f.exclude_genres.join(','));
  p.set('safe_mode', f.safe_mode === false ? '0' : '1');
  return p.toString();
}

export async function browse(f: BrowseFilters, page = 1): Promise<BrowsePage> {
  const d = await getJSON<{ results_html: string; page: number; num_pages: number; total_results: number }>(
    `/browse-comics/data/?${browseQuery(f, page)}`,
  );
  const doc = new DOMParser().parseFromString(d.results_html, 'text/html');
  const items: MangaCard[] = [];
  for (const card of doc.querySelectorAll('article.comic-card')) {
    const a = card.querySelector('.comic-card__title a') ?? card.querySelector('a[href*="/manga/"]');
    const slug = mangaSlugFromHref(a?.getAttribute('href') ?? null);
    if (!slug) continue;
    const rating = parseFloat(txt(card.querySelector('.comic-card__stat--rating')).replace(/[^\d.]/g, ''));
    items.push({
      slug,
      title: txt(a),
      cover: imgSrc(card.querySelector('.comic-card__cover img')),
      description: txt(card.querySelector('.comic-card__description')),
      badge: txt(card.querySelector('.comic-card__badge')) || undefined,
      rating: Number.isFinite(rating) ? rating : undefined,
      views: txt(card.querySelector('.stat-weekly')) || undefined,
      latest: txt(card.querySelector('.comic-card__meta')) || undefined,
    });
  }
  if (page === 1 && f.q && !f.include_genres?.length && !f.exclude_genres?.length && !f.type && !f.status) {
    const extra = await suggest(f.q).catch(() => [] as MangaCard[]);
    const have = new Set(items.map((m) => m.slug));
    const add = extra.filter((m) => !have.has(m.slug));
    items.unshift(...add);
    return { items, page: d.page, numPages: d.num_pages, total: d.total_results + add.length };
  }
  return { items, page: d.page, numPages: d.num_pages, total: d.total_results };
}

export async function suggest(term: string): Promise<MangaCard[]> {
  const doc = await getDoc(`/autocomplete?term=${encodeURIComponent(term)}`);
  const out: MangaCard[] = [];
  for (const a of doc.querySelectorAll('li.novel-item a[href*="/manga/"]')) {
    const slug = mangaSlugFromHref(a.getAttribute('href'));
    if (!slug) continue;
    const rating = parseFloat((txt(a.querySelector('.novel-stats span[style]')) || '').replace(/[^\d.]/g, ''));
    out.push({
      slug,
      title: a.getAttribute('title') || txt(a.querySelector('.novel-title')),
      cover: imgSrc(a.querySelector('img')),
      rating: Number.isFinite(rating) ? rating : undefined,
      latest: txt(a.querySelector('.novel-stats strong')) || undefined,
    });
  }
  return out;
}

export async function manga(slug: string, fresh = false): Promise<MangaDetail> {
  const [doc, chDoc] = await Promise.all([
    getDoc(`/manga/${slug}/`, { fresh }),
    getDoc(`/manga/${slug}/all-chapters/`, { fresh }).catch(() => null),
  ]);
  doc.querySelectorAll('.header-stats i, .header-stats .material-icons').forEach((i) => i.remove());
  const stats = [...doc.querySelectorAll('.header-stats span')].map((s) => ({
    value: txt(s.querySelector('strong')),
    label: txt(s.querySelector('small')).toLowerCase(),
  }));
  const stat = (l: string) => stats.find((s) => s.label.startsWith(l))?.value ?? '';
  const summaryEl = doc.querySelector('p.description');
  let summary = (summaryEl?.innerHTML ?? '').replace(/<br\s*\/?>/gi, '\n');
  summary = new DOMParser().parseFromString(summary, 'text/html').body.textContent ?? '';
  const idx = summary.indexOf('The Summary is');
  if (idx >= 0) summary = summary.slice(idx + 'The Summary is'.length);
  summary = summary.replace(/\n\s*\n+/g, '\n\n').trim();
  const idMatch = doc.documentElement.innerHTML.match(/manga_id['"]?\s*:\s*(\d+)/);
  const author = txt(doc.querySelector('[itemprop="author"]'));
  const chapters = parseChapters(chDoc ?? doc);
  return {
    slug,
    commentSlug: doc.documentElement.innerHTML.match(/CallComments\(\s*1\s*,\s*'([^']+)'/)?.[1] ?? doc.documentElement.innerHTML.match(/submitComment\('([^']+)'/)?.[1],
    id: idMatch ? Number(idMatch[1]) : null,
    title: txt(doc.querySelector('h1.novel-title')) || slug,
    altTitle: txt(doc.querySelector('h2.alternative-title')),
    author: author && author.toLowerCase() !== 'updating' ? author : '',
    cover: imgSrc(doc.querySelector('figure.cover img')),
    rating: numOrNull(doc.querySelector('meta[itemprop="ratingValue"]')?.getAttribute('content')),
    ratingCount: numOrNull(doc.querySelector('meta[itemprop="ratingCount"]')?.getAttribute('content')),
    status: stat('status'),
    views: stat('views'),
    bookmarks: stat('bookmarked'),
    genres: [...doc.querySelectorAll('.categories a')].map(txt).filter(Boolean),
    summary,
    lastUpdate: txt(doc.querySelector('.updinfo strong')),
    readCount: numOrNull(doc.documentElement.innerHTML.match(/readedCount\s*:\s*(\d+)/)?.[1]),
    chapters,
  };
}

function numOrNull(s: string | null | undefined): number | null {
  const n = s == null ? NaN : Number(s);
  return Number.isFinite(n) ? n : null;
}

const MONTHS = ['jan', 'feb', 'mar', 'apr', 'may', 'jun', 'jul', 'aug', 'sep', 'oct', 'nov', 'dec'];

/** Parses the site's chapter dates ("Nov. 28, 2026, 10:16 p.m.", "May 3, 2026, noon") to epoch ms (0 if unknown). */
export function chapterTime(c: Pick<Chapter, 'date' | 'ago'> | undefined): number {
  const m = c?.date.match(/^([A-Za-z]+)\.?\s+(\d{1,2}),\s+(\d{4})(?:,\s+(.+))?$/);
  if (!m) return relativeTime(c?.ago ?? '');
  const mon = MONTHS.indexOf(m[1].slice(0, 3).toLowerCase());
  if (mon < 0) return 0;
  let h = 0;
  let min = 0;
  const t = (m[4] ?? '').toLowerCase();
  if (t === 'noon') h = 12;
  else {
    const tm = t.match(/^(\d{1,2})(?::(\d{2}))?\s*([ap])\.?m\.?$/);
    if (tm) {
      h = (Number(tm[1]) % 12) + (tm[3] === 'p' ? 12 : 0);
      min = Number(tm[2] ?? 0);
    }
  }
  return Date.UTC(Number(m[3]), mon, Number(m[2]), h, min);
}

const UNIT_MS: Record<string, number> = { minute: 6e4, hour: 36e5, day: 864e5, week: 6048e5, month: 2592e6, year: 31536e6 };

/** "1 week, 2 days" -> approximate epoch ms (0 if unknown). */
function relativeTime(s: string): number {
  let ms = 0;
  for (const [, n, u] of s.matchAll(/(\d+)\s*(minute|hour|day|week|month|year)s?/gi)) ms += Number(n) * UNIT_MS[u.toLowerCase()];
  return ms ? Date.now() - ms : 0;
}

function parseChapters(doc: Document): Chapter[] {
  const out: Chapter[] = [];
  const seen = new Set<string>();
  for (const li of doc.querySelectorAll('ul.chapter-list li')) {
    const a = li.querySelector('a');
    const id = chapterIdFromHref(a?.getAttribute('href') ?? null);
    if (!id || seen.has(id)) continue;
    seen.add(id);
    // Logged-out and logged-in pages use different markup; the order number is the site's global chapter id.
    const time = li.querySelector('time');
    const num = li.querySelector('.chapter-number')?.firstChild?.textContent?.trim();
    const viewId = li.querySelector('[onclick*="changeViewStatus"]')?.getAttribute('onclick')?.match(/(\d+)\s*\)/)?.[1];
    const eye = li.querySelector('.vieweye');
    out.push({
      id,
      name: chapterLabel(txt(li.querySelector('.chapter-title')) || num || id),
      date: time?.getAttribute('datetime') ?? '',
      ago: txt(time) || txt(li.querySelector('.chapter-stats')),
      order: Number(li.getAttribute('data-orderno')) || Number(viewId) || 0,
      viewed: eye ? !eye.classList.contains('fa-eye-slash') : undefined,
    });
  }
  return out.sort((a, b) => b.order - a.order);
}

export async function chapter(id: string): Promise<ChapterData> {
  const doc = await getDoc(`/reader/en/${id}/`);
  const pages = [...doc.querySelectorAll('#chapter-reader img')]
    .map((i) => i.getAttribute('data-src') || i.getAttribute('src') || '')
    .filter((s) => s.startsWith('http') && !s.includes('/static/'));
  const titleLink = doc.querySelector('h1 a[href*="/manga/"]') ?? doc.querySelector('a.navChapter');
  const prevHref = doc.querySelector('a.chnav.prev')?.getAttribute('href') ?? null;
  const nextHref = doc.querySelector('a.chnav.next')?.getAttribute('href') ?? null;
  const numericId = doc.documentElement.innerHTML.match(/chapter_id\s*:\s*(\d+)/);
  return {
    id,
    numericId: numericId ? Number(numericId[1]) : null,
    mangaSlug: mangaSlugFromHref(titleLink?.getAttribute('href') ?? null) ?? '',
    mangaTitle: titleLink?.getAttribute('title') || txt(titleLink),
    name: chapterLabel(id),
    pages: [...new Set(pages)],
    prev: chapterIdFromHref(prevHref),
    next: chapterIdFromHref(nextHref),
  };
}

// ---- Account -------------------------------------------------------------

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
  const resDoc = new DOMParser().parseFromString(r.text, 'text/html');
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

/** Series bookmarked on the site account (all pages). */
export async function remoteBookmarks(): Promise<MangaCard[]> {
  const out = new Map<string, MangaCard>();
  let last = 1;
  for (let page = 1; page <= last && page <= 50; page++) {
    const html = await getText(`/portal/bookmark/?page=${page}`, { fresh: true });
    const doc = new DOMParser().parseFromString(html, 'text/html');
    if (doc.querySelector('input[name="pass"]')) throw new Error('Not signed in');
    for (const a of doc.querySelectorAll('.pagination a[href*="page="]')) {
      const n = Number(a.getAttribute('href')!.match(/page=(\d+)/)?.[1]);
      if (n > last) last = n;
    }
    const before = out.size;
    const scope = doc.querySelector('#_libnovels') ?? doc;
    for (const a of scope.querySelectorAll('a[href*="/manga/"]')) {
      const slug = mangaSlugFromHref(a.getAttribute('href'));
      if (!slug || out.has(slug)) continue;
      const img = a.querySelector('img') ?? a.closest('li')?.querySelector('img') ?? null;
      const title = a.getAttribute('title') || img?.getAttribute('alt') || txt(a);
      if (!title) continue;
      out.set(slug, { slug, title, cover: imgSrc(img) });
    }
    if (out.size === before) break;
  }
  return [...out.values()];
}

// ---- Comments --------------------------------------------------------------

export interface Comment {
  id: number;
  author: string;
  html: string;
  truncated: boolean;
  thumb: string;
  added: string;
  likes: number;
  dislikes: number;
  spoiler: boolean;
  canDelete: boolean;
  canEdit: boolean;
  role: string;
  replyTo: string | null;
  location: string;
  replyCount: number;
  nextReplyPage: number | null;
  replies: Comment[];
}

export type CommentSort = 'top' | 'newest' | 'oldest';

interface RawComment {
  id: number; author: string; data: string; data_truncated?: boolean; thumb?: string; added?: string; likes?: number; dislikes?: number;
  spoiler?: boolean; can_delete?: boolean; can_edit?: boolean; role?: string; reply_to_author?: string | null; location?: string; reply_count?: number;
  next_reply_page?: number | null; replies?: RawComment[]; redacted?: boolean;
}

const ALLOWED_TAGS = new Set(['P', 'BR', 'B', 'STRONG', 'I', 'EM', 'U', 'S', 'SPAN', 'IMG', 'UL', 'OL', 'LI', 'BLOCKQUOTE']);

/** Keeps only basic formatting (and https images) from comment HTML. */
export function sanitizeHtml(html: string): string {
  const doc = new DOMParser().parseFromString(`<div>${html}</div>`, 'text/html');
  const clean = (n: Node): Node | null => {
    if (n.nodeType === Node.TEXT_NODE) return document.createTextNode(n.textContent ?? '');
    if (n.nodeType !== Node.ELEMENT_NODE) return null;
    const el = n as Element;
    const kids = [...el.childNodes].map(clean).filter((x): x is Node => !!x);
    if (!ALLOWED_TAGS.has(el.tagName)) {
      const frag = document.createDocumentFragment();
      kids.forEach((k) => frag.appendChild(k));
      return frag;
    }
    const out = document.createElement(el.tagName.toLowerCase());
    if (el.tagName === 'IMG') {
      let src = el.getAttribute('src') ?? '';
      if (src.startsWith('/')) src = IMG_BASE + src;
      if (!/^https:\/\//.test(src)) return null;
      out.setAttribute('src', src);
      out.setAttribute('loading', 'lazy');
      out.setAttribute('referrerpolicy', 'no-referrer');
    }
    kids.forEach((k) => out.appendChild(k));
    return out;
  };
  const wrap = document.createElement('div');
  for (const k of [...doc.body.firstChild!.childNodes]) {
    const c = clean(k);
    if (c) wrap.appendChild(c);
  }
  return wrap.innerHTML;
}

const IMG_BASE = 'https://imgsrv5.com';

function toComment(c: RawComment): Comment {
  return {
    id: c.id,
    author: c.author || 'Anonymous',
    html: c.redacted ? '<i>Removed by a moderator</i>' : sanitizeHtml(c.data || ''),
    truncated: !!c.data_truncated,
    thumb: c.thumb ? (c.thumb.startsWith('http') ? c.thumb : IMG_BASE + c.thumb) : '',
    added: c.added ?? '',
    likes: c.likes ?? 0,
    dislikes: c.dislikes ?? 0,
    spoiler: !!c.spoiler,
    canDelete: !!c.can_delete,
    canEdit: !!c.can_edit,
    role: c.role && c.role !== 'MEMBER' ? c.role : '',
    replyTo: c.reply_to_author ?? null,
    location: c.location ?? '',
    replyCount: c.reply_count ?? 0,
    nextReplyPage: c.next_reply_page ?? null,
    replies: (c.replies ?? []).map(toComment),
  };
}

/** `location` is a manga slug or a chapter id, as used by the site. */
export async function comments(location: string, page = 1, sort: CommentSort = 'top'): Promise<{ items: Comment[]; page: number; lastPage: number }> {
  const q = new URLSearchParams({ mode: 'preview', inline_replies: '1', page: String(page), slug: location, sort });
  const d = await getJSON<{ comments: RawComment[]; current_page: number; last_page: number }>(`/cmt/get/comments/?${q}`, { fresh: true });
  return { items: d.comments.map(toComment), page: d.current_page, lastPage: d.last_page };
}

export async function commentReplies(location: string, rootId: number, page: number): Promise<{ items: Comment[]; nextPage: number | null }> {
  const q = new URLSearchParams({ mode: 'replies', slug: location, root_id: String(rootId), page: String(page) });
  const d = await getJSON<{ replies: RawComment[]; current_page: number; last_page: number }>(`/cmt/get/comments/?${q}`, { fresh: true });
  return { items: d.replies.map(toComment), nextPage: d.current_page < d.last_page ? d.current_page + 1 : null };
}

const COMMENT_ERRORS: Record<string, string> = {
  not_logged_in: 'Sign in to do that.',
  account_too_new: 'Your mgeko account must be more than 7 days old to comment or vote.',
  links_not_allowed: 'Links are not allowed in comments.',
  cooldown: 'Please wait a few seconds before commenting again.',
  duplicate: 'You already posted this comment.',
  spam_limit: 'Too many comments, try again later.',
};

async function commentPost(path: string, form: Record<string, string>): Promise<Record<string, unknown>> {
  const r = await post(path, { form });
  let d: Record<string, unknown>;
  try {
    d = JSON.parse(r.text);
  } catch {
    throw new Error(r.status >= 400 ? `Server error (${r.status})` : 'Unexpected response from mgeko.');
  }
  const code = String(d.code ?? d.status ?? '');
  if (COMMENT_ERRORS[code]) throw new Error(COMMENT_ERRORS[code]);
  if (d.status === 'error' || d.status === 'banned' || d.status === 'muted') throw new Error(String(d.message || 'Action refused by mgeko.'));
  return d;
}

export async function postComment(location: string, text: string, spoiler: boolean, replyTo?: number): Promise<Comment | null> {
  const form: Record<string, string> = { comment: text, location, spoiler: String(spoiler) };
  if (replyTo) form.reply_id = String(replyTo);
  const d = await commentPost(replyTo ? '/cmt/new/reply/' : '/cmt/new/comment/', form);
  return d.id ? toComment(d as unknown as RawComment) : null;
}

export async function voteComment(id: number, up: boolean): Promise<{ likes: number; dislikes: number; on: boolean }> {
  const d = await commentPost(up ? '/cmt/add/comment/like/' : '/cmt/add/comment/dislike/', { comment_id: String(id) });
  return { likes: Number(d.likes ?? 0), dislikes: Number(d.dislikes ?? 0), on: d.status === 'added' };
}

export async function deleteComment(id: number): Promise<void> {
  await commentPost('/cmt/delete/comment/', { comment_id: String(id) });
}

export async function fullComment(location: string, id: number): Promise<Comment> {
  const q = new URLSearchParams({ mode: 'full', slug: location, comment_id: String(id) });
  const d = await getJSON<{ comment: RawComment }>(`/cmt/get/comments/?${q}`, { fresh: true });
  return toComment(d.comment);
}

/** Returns the new sanitized HTML body. */
export async function editComment(id: number, text: string): Promise<string> {
  const d = await commentPost('/cmt/edit/comment/', { comment_id: String(id), comment_data: text });
  if (d.status !== 'success') throw new Error(String(d.message || 'Could not edit the comment.'));
  return sanitizeHtml(String(d.data ?? ''));
}

// ---- Viewed markers, rating, reactions ---------------------------------------

/** Fresh account "viewed" state for every chapter of a series (empty when signed out). */
export async function viewedState(slug: string): Promise<Map<string, { num: number; viewed: boolean }>> {
  const doc = await getDoc(`/manga/${slug}/all-chapters/`, { fresh: true });
  const out = new Map<string, { num: number; viewed: boolean }>();
  for (const c of parseChapters(doc)) if (c.viewed !== undefined && c.order) out.set(c.id, { num: c.order, viewed: c.viewed });
  return out;
}

/** Toggles the account "viewed" marker of a chapter; returns the new state. */
export async function toggleViewed(num: number): Promise<boolean> {
  const r = await post('/chapter/changeview/', { json: { chapterId: num } });
  const d = JSON.parse(r.text) as { status?: string; action?: string; message?: string };
  if (d.status !== 'success') throw new Error(d.message === 'login' ? 'Sign in to track chapters.' : 'Could not update the chapter marker.');
  return d.action === 'added';
}

export async function rateManga(mangaId: number, rating: number): Promise<void> {
  const r = await post('/put/manga/ratings/', { json: { manga_id: mangaId, rating } });
  let d: { success?: boolean; login?: boolean; message?: string };
  try {
    d = JSON.parse(r.text);
  } catch {
    throw new Error(`Server error (${r.status})`);
  }
  if (d.login === false) throw new Error('Sign in to rate.');
  if (!d.success) throw new Error(d.message || 'Rating refused by mgeko.');
}

export const REACTIONS = [
  ['like', '👍', 'Like'],
  ['angry', '😠', 'Angry'],
  ['funny', '😂', 'Funny'],
] as const;
export type ReactionKind = (typeof REACTIONS)[number][0];
export interface ReactionState {
  counts: Record<string, number>;
  selected: ReactionKind | null;
}

export function reactions(chapterNum: number): Promise<ReactionState> {
  return getJSON<ReactionState>(`/cmt/chapters/${chapterNum}/reactions/`, { fresh: true });
}

export async function react(chapterNum: number, kind: ReactionKind | null): Promise<ReactionState> {
  const r = await post(`/cmt/chapters/${chapterNum}/reactions/`, { json: { reaction: kind } });
  if (r.status === 401) throw new Error('Sign in to react.');
  if (r.status >= 400) throw new Error(`Server error (${r.status})`);
  const d = JSON.parse(r.text) as ReactionState;
  return d.counts ? d : reactions(chapterNum);
}

/** State expected after switching to `kind` (the site sometimes answers with a stale state). */
export function reactionAfter(before: ReactionState, kind: ReactionKind | null): ReactionState {
  const counts = { ...before.counts };
  if (before.selected) counts[before.selected] = Math.max(0, (counts[before.selected] ?? 1) - 1);
  if (kind) counts[kind] = (counts[kind] ?? 0) + 1;
  return { counts, selected: kind };
}

// ---- Notifications -----------------------------------------------------------

export interface Notif {
  id: number;
  text: string;
  created: string;
  type: string;
  location: string;
  read: boolean;
}

export async function notifications(page = 1): Promise<{ items: Notif[]; hasNext: boolean }> {
  const d = await getJSON<{
    notifications: { id: number; notification_text: string; notification_created: string; notification_type: string; notification_location?: string; is_read: boolean }[];
    has_next: boolean;
  }>(`/cmt/get/notifications/?page=${page}`, { fresh: true });
  return {
    items: (d.notifications ?? []).map((n) => ({
      id: n.id,
      text: n.notification_text,
      created: n.notification_created,
      type: n.notification_type,
      location: n.notification_location ?? '',
      read: !!n.is_read,
    })),
    hasNext: !!d.has_next,
  };
}

export const readNotification = (id: number) => post('/cmt/notifications/read/', { json: { id } });
export const deleteNotification = (id: number) => post('/cmt/notifications/delete/', { json: { id } });
export const readAllNotifications = () => post('/cmt/notifications/read/all/', { json: {} });

// ---- Profile -------------------------------------------------------------------

export interface Profile {
  email: string;
  /** Null until the account has posted its first comment on the site. */
  commentName: string | null;
  avatar: string;
}

export async function profile(): Promise<Profile> {
  const html = await getText('/portal/settings/', { fresh: true });
  const doc = new DOMParser().parseFromString(html, 'text/html');
  if (doc.querySelector('input[name="pass"]')) throw new Error('Not signed in');
  const name = doc.querySelector<HTMLInputElement>('#commentorNameInput');
  const av = doc.querySelector('#preview')?.getAttribute('src') ?? '';
  return {
    email: html.match(/email:\s*'([^']*)'/)?.[1] ?? '',
    commentName: name ? name.getAttribute('value') ?? '' : null,
    avatar: av ? (av.startsWith('http') ? av : IMG_BASE + av) : '',
  };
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
