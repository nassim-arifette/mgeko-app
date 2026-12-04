import { getJSON, getText, post } from '../http';
import { absCover, chapterIdFromHref, chapterLabel, imgSrc, numOrNull, parseHtml, txt, type MangaCard } from './shared';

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

export interface RecommendationResponse {
  data?: { manga_name: string; manga_cover: string; manga_slug: string; manga_recommended?: number }[];
}

export function parseRecommendations(d: RecommendationResponse): MangaCard[] {
  return (d.data ?? [])
    .filter((m) => m.manga_slug)
    .map((m) => ({ slug: m.manga_slug, title: m.manga_name, cover: absCover(m.manga_cover), recommended: m.manga_recommended || undefined }));
}

/** The site's "You'll also like" list; often empty. */
export async function siteRecommendations(mangaId: number): Promise<MangaCard[]> {
  return parseRecommendations(await getJSON<RecommendationResponse>(`/get/recommendation/?manga_id=${mangaId}`));
}

/** Parses a series page; `chaptersHtml` is the `/all-chapters/` page (falls back to the list embedded in the series page). */
export function parseManga(slug: string, html: string, chaptersHtml?: string | null): MangaDetail {
  const doc = parseHtml(html);
  doc.querySelectorAll('.header-stats i, .header-stats .material-icons').forEach((i) => i.remove());
  const stats = [...doc.querySelectorAll('.header-stats span')].map((s) => ({
    value: txt(s.querySelector('strong')),
    label: txt(s.querySelector('small')).toLowerCase(),
  }));
  const stat = (l: string) => stats.find((s) => s.label.startsWith(l))?.value ?? '';
  const summaryEl = doc.querySelector('p.description');
  let summary = (summaryEl?.innerHTML ?? '').replace(/<br\s*\/?>/gi, '\n');
  summary = parseHtml(summary).body.textContent ?? '';
  const idx = summary.indexOf('The Summary is');
  if (idx >= 0) summary = summary.slice(idx + 'The Summary is'.length);
  summary = summary.replace(/\n\s*\n+/g, '\n\n').trim();
  const idMatch = doc.documentElement.innerHTML.match(/manga_id['"]?\s*:\s*(\d+)/);
  const author = txt(doc.querySelector('[itemprop="author"]'));
  const readCount = numOrNull(doc.documentElement.innerHTML.match(/readedCount\s*:\s*(\d+)/)?.[1]);
  let chapters: Chapter[];
  if (chaptersHtml != null) chapters = parseChapters(chaptersHtml);
  else {
    chapters = parseChaptersDoc(doc);
    // The list embedded in the series page shows an "eye" on every chapter even when signed out: not an account marker then.
    if (readCount === null) for (const c of chapters) c.viewed = undefined;
  }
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
    readCount,
    chapters,
  };
}

export async function manga(slug: string, fresh = false): Promise<MangaDetail> {
  const [html, chHtml] = await Promise.all([getText(`/manga/${slug}/`, { fresh }), getText(`/manga/${slug}/all-chapters/`, { fresh }).catch(() => null)]);
  return parseManga(slug, html, chHtml);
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

/** Chapter list of a series or `/all-chapters/` page, newest first. */
export function parseChapters(html: string): Chapter[] {
  return parseChaptersDoc(parseHtml(html));
}

function parseChaptersDoc(doc: Document): Chapter[] {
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
    const viewId = li
      .querySelector('[onclick*="changeViewStatus"]')
      ?.getAttribute('onclick')
      ?.match(/(\d+)\s*\)/)?.[1];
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

/** Account "viewed" state by chapter id, from an `/all-chapters/` page (empty when signed out). */
export function parseViewedState(html: string): Map<string, { num: number; viewed: boolean }> {
  const out = new Map<string, { num: number; viewed: boolean }>();
  for (const c of parseChapters(html)) if (c.viewed !== undefined && c.order) out.set(c.id, { num: c.order, viewed: c.viewed });
  return out;
}

/** Fresh account "viewed" state for every chapter of a series (empty when signed out). */
export async function viewedState(slug: string): Promise<Map<string, { num: number; viewed: boolean }>> {
  return parseViewedState(await getText(`/manga/${slug}/all-chapters/`, { fresh: true }));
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
