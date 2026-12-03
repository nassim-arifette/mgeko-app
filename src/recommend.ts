import { browse, GENRES, manga, siteRecommendations, type MangaCard, type MangaDetail } from './api';
import { lsGet, lsSet, LS } from './storage';
import * as store from './store';

/** Genres of the series the user opened, kept beyond the detail cache: slug -> genres. */
type Seen = Record<string, string[]>;
const MAX_SEEN = 600;
const CATALOGUE_SIZE = 7000;
const TYPES = new Set(['Manga', 'Manhua', 'Manhwa', 'Webtoons']);
const canonical = new Map(GENRES.map((g) => [g.toLowerCase(), g]));

const seen = (): Seen => lsGet<Seen>(LS.genres, {});
const ratings = (): Record<string, number> => lsGet<Record<string, number>>(LS.ratings, {});

/** Genres and tags of a series, spelled as the browse filter lists them when it knows them (it also accepts tags such as "Murim"). */
export function knownGenres(genres: string[]): string[] {
  return [
    ...new Set(
      genres
        .map((g) => g.trim())
        .filter(Boolean)
        .map((g) => canonical.get(g.toLowerCase()) ?? g),
    ),
  ];
}

export function rememberGenres(d: MangaDetail) {
  const genres = knownGenres(d.genres);
  if (!genres.length) return;
  const all = seen();
  delete all[d.slug];
  all[d.slug] = genres;
  const keys = Object.keys(all);
  for (const k of keys.slice(0, Math.max(0, keys.length - MAX_SEEN))) delete all[k];
  lsSet(LS.genres, all);
}

export function rememberRating(slug: string, stars: number) {
  lsSet(LS.ratings, { ...ratings(), [slug]: stars });
}

/**
 * Genre weights from what the user bookmarked, rated and read.
 * A bookmark counts 3, reading counts 1 to 3 with the number of chapters read, a rating adds -4 (1 star) to +4 (5 stars).
 */
export function tasteProfile(): Record<string, number> {
  const genres = seen();
  const rated = ratings();
  const lib = store.library();
  const slugs = new Set([...Object.keys(lib), ...store.history().map((h) => h.slug), ...Object.keys(rated)]);
  const taste: Record<string, number> = {};
  for (const slug of slugs) {
    const g = genres[slug];
    if (!g?.length) continue;
    const read = store.readSet(slug).size;
    let w = (slug in lib ? 3 : 0) + (read ? 1 + Math.min(2, read / 20) : 0);
    if (rated[slug]) w += (rated[slug] - 3) * 2;
    if (!w) continue;
    // Shared between the genres of the series, so a series with many tags does not weigh more.
    for (const name of g) taste[name] = (taste[name] ?? 0) + w / Math.sqrt(g.length);
  }
  return taste;
}

/**
 * The site can only filter "any of these genres", so each genre is queried on its own and series are ranked
 * by the lists they appear in: rare genres count more than common ones, and so does a high position.
 */
async function rank(weights: Record<string, number>, exclude: Set<string>, limit: number, maxGenres: number): Promise<MangaCard[]> {
  const safe = store.settings().safeMode;
  const wanted = Object.entries(weights)
    .filter(([, w]) => w > 0)
    .sort((a, b) => b[1] - a[1]);
  // Story genres first; the format (manhwa, manga…) only breaks ties when nothing else is known.
  const picked = [...wanted.filter(([g]) => !TYPES.has(g)), ...wanted.filter(([g]) => TYPES.has(g))].slice(0, maxGenres);
  const pages = await Promise.all(picked.map(([g]) => browse({ include_genres: [g], sort: 'popular_monthly', safe_mode: safe }).catch(() => null)));
  if (pages.every((p) => !p)) throw new Error('Recommendations are unavailable right now.');
  const score = new Map<string, { m: MangaCard; s: number }>();
  pages.forEach((p, i) => {
    if (!p) return;
    const [genre, w] = picked[i];
    const rarity = Math.max(0.3, Math.log(CATALOGUE_SIZE / Math.max(1, p.total)));
    p.items.forEach((m, pos) => {
      if (exclude.has(m.slug)) return;
      const cur = score.get(m.slug) ?? { m, s: ((m.rating ?? 3.5) - 3.5) * 0.4 };
      cur.s += w * (TYPES.has(genre) ? 0.3 : rarity) * (1 - pos / (p.items.length * 2));
      score.set(m.slug, cur);
    });
  });
  return [...score.values()]
    .sort((a, b) => b.s - a.s)
    .slice(0, limit)
    .map((x) => x.m);
}

/** Series close to this one: the site's own picks first, then series sharing its genres. */
export async function similarTo(d: MangaDetail, limit = 18): Promise<MangaCard[]> {
  const own = d.id ? await siteRecommendations(d.id).catch(() => []) : [];
  const first = own.filter((m) => m.slug !== d.slug);
  const weights = Object.fromEntries(knownGenres(d.genres).map((g) => [g, 1]));
  const exclude = new Set([d.slug, ...first.map((m) => m.slug)]);
  const rest = Object.keys(weights).length ? await rank(weights, exclude, limit, 5).catch(() => []) : [];
  return [...first, ...rest].slice(0, limit);
}

/** Learns the genres of bookmarked or recently read series that were never opened since this feature exists. */
async function learnMissing(max = 8) {
  const known = seen();
  const slugs = [...Object.keys(store.library()), ...store.history().map((h) => h.slug)];
  const missing = [...new Set(slugs)].filter((s) => !known[s]);
  const fetchList: string[] = [];
  for (const slug of missing) {
    const cached = store.cachedDetail(slug);
    if (cached) rememberGenres(cached);
    else if (fetchList.length < max) fetchList.push(slug);
  }
  await Promise.all(
    fetchList.map((slug) =>
      manga(slug)
        .then(rememberGenres)
        .catch(() => undefined),
    ),
  );
}

/** Picks for the user; empty until the app knows the genres of at least one series they read or bookmarked. */
export async function forYou(limit = 18): Promise<MangaCard[]> {
  await learnMissing();
  const taste = tasteProfile();
  if (!Object.values(taste).some((w) => w > 0)) return [];
  const exclude = new Set([...Object.keys(store.library()), ...store.history().map((h) => h.slug), ...Object.keys(ratings())]);
  return rank(taste, exclude, limit, 5);
}

/** The genres the picks are based on, strongest first. */
export function topTastes(n = 3): string[] {
  return Object.entries(tasteProfile())
    .filter(([g, w]) => w > 0 && !TYPES.has(g))
    .sort((a, b) => b[1] - a[1])
    .slice(0, n)
    .map(([g]) => g);
}
