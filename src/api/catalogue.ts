import { getJSON, getText } from '../http';
import { absCover, chapterLabel, imgSrc, mangaSlugFromHref, parseHtml, txt, type MangaCard } from './shared';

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
  'Action',
  'Adventure',
  'Comedy',
  'Cooking',
  'Drama',
  'Fantasy',
  'Gender bender',
  'Harem',
  'Historical',
  'Horror',
  'Isekai',
  'Josei',
  'Martial arts',
  'Mature',
  'Mecha',
  'Medical',
  'Mystery',
  'One shot',
  'Psychological',
  'Romance',
  'School life',
  'Sci fi',
  'Seinen',
  'Shoujo',
  'Shounen',
  'Slice of life',
  'Sports',
  'Supernatural',
  'Tragedy',
  'Webtoons',
  'Manga',
  'Manhua',
  'Manhwa',
];

export interface MostViewedResponse {
  manga: { name: string; slug: string; cover_url: string; latest_chapter: string; last_updated: string; rating: number }[];
}

export function parseMostViewed(d: MostViewedResponse): MangaCard[] {
  return d.manga.map((m) => ({
    slug: m.slug,
    title: m.name,
    cover: absCover(m.cover_url),
    latest: chapterLabel(m.latest_chapter),
    rating: m.rating,
    updated: m.last_updated,
  }));
}

export async function mostViewed(period: '1d' | '1w' | '1m'): Promise<MangaCard[]> {
  return parseMostViewed(await getJSON<MostViewedResponse>(`/api/most-viewed/?period=${period}`));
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

export interface BrowseResponse {
  results_html: string;
  page: number;
  num_pages: number;
  total_results: number;
}

/** Cards of the `results_html` fragment returned by `/browse-comics/data/`. */
export function parseBrowseCards(html: string): MangaCard[] {
  const doc = parseHtml(html);
  const items: MangaCard[] = [];
  for (const card of doc.querySelectorAll('article.comic-card')) {
    const a = card.querySelector('.comic-card__title a') ?? card.querySelector('a[href*="/manga/"]');
    const slug = mangaSlugFromHref(a?.getAttribute('href') ?? null);
    if (!slug) continue;
    const rating = parseFloat(txt(card.querySelector('.comic-card__stat--rating')).replace(/[^\d.]/g, ''));
    const allTime = parseInt(txt(card.querySelector('.stat-alltime')).replace(/\D/g, ''), 10);
    items.push({
      slug,
      title: txt(a),
      cover: imgSrc(card.querySelector('.comic-card__cover img')),
      description: txt(card.querySelector('.comic-card__description')),
      badge: txt(card.querySelector('.comic-card__badge')) || undefined,
      rating: Number.isFinite(rating) ? rating : undefined,
      views: txt(card.querySelector('.stat-weekly')) || undefined,
      popularity: Number.isFinite(allTime) ? allTime : undefined,
      latest: txt(card.querySelector('.comic-card__meta')) || undefined,
    });
  }
  return items;
}

export function parseBrowse(d: BrowseResponse): BrowsePage {
  return { items: parseBrowseCards(d.results_html), page: d.page, numPages: d.num_pages, total: d.total_results };
}

export async function browse(f: BrowseFilters, page = 1): Promise<BrowsePage> {
  const res = parseBrowse(await getJSON<BrowseResponse>(`/browse-comics/data/?${browseQuery(f, page)}`));
  if (page === 1 && f.q && !f.include_genres?.length && !f.exclude_genres?.length && !f.type && !f.status) {
    const extra = await suggest(f.q).catch(() => [] as MangaCard[]);
    const have = new Set(res.items.map((m) => m.slug));
    const add = extra.filter((m) => !have.has(m.slug));
    res.items.unshift(...add);
    res.total += add.length;
  }
  return res;
}

/** Results of the `/autocomplete` HTML fragment. */
export function parseSuggest(html: string): MangaCard[] {
  const doc = parseHtml(html);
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

export async function suggest(term: string): Promise<MangaCard[]> {
  return parseSuggest(await getText(`/autocomplete?term=${encodeURIComponent(term)}`));
}

/** Latest chapter releases listed on `/jumbo/manga/` (one card per updated series, newest first). */
export function parseLatestReleases(html: string): MangaCard[] {
  const doc = parseHtml(html);
  const out: MangaCard[] = [];
  const seen = new Set<string>();
  for (const a of doc.querySelectorAll('ul.novel-list.chapters li.novel-item a[href*="/manga/"]')) {
    const slug = mangaSlugFromHref(a.getAttribute('href'));
    if (!slug || seen.has(slug)) continue;
    seen.add(slug);
    const rating = parseFloat(txt(a.querySelector('.score')).replace(/[^\d.]/g, ''));
    const latest = txt(a.querySelector('.chapter-title')).replace(/^chapter\s+/i, '');
    out.push({
      slug,
      title: txt(a.querySelector('.novel-title')) || a.getAttribute('title') || slug,
      cover: imgSrc(a.querySelector('img')),
      latest: latest ? chapterLabel(latest) : undefined,
      rating: Number.isFinite(rating) ? rating : undefined,
      badge: txt(a.querySelector('.status')) || undefined,
      updated: txt(a.querySelector('.novel-stats span')).replace(/^.*?added\s+/i, '') || undefined,
    });
  }
  return out;
}

/** One page (about 50 series) of the latest-releases feed, always fetched fresh. */
export async function latestReleases(page = 1): Promise<MangaCard[]> {
  return parseLatestReleases(await getText(`/jumbo/manga/?results=${page}&filter=All`, { fresh: true }));
}
