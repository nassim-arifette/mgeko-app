import { browse, manga, parseManga, siteRecommendations, suggest, type MangaCard, type MangaDetail } from '../api';
import { expiredAt, getText } from '../http';
import { lsGet, lsSet, LS } from '../storage';
import * as store from '../store';
import { trackerState } from '../trackers';
import { lookupExternal, seedNames } from './anilist';
import { RecommendCache } from './cache';
import * as engine from './engine';
import type { Context, SeriesMeta, UserEntry } from './engine';

/** Genres of the series the user opened, kept beyond the detail cache: slug -> genres. */
type Seen = Record<string, string[]>;
const MAX_SEEN = 600;
/** "For you" is rebuilt at most this often while the library, history and ratings do not change. */
const FOR_YOU_TTL = 3 * 3_600_000;

const seen = (): Seen => lsGet<Seen>(LS.genres, {});
const ratings = (): Record<string, number> => lsGet<Record<string, number>>(LS.ratings, {});
const cache = new RecommendCache();

const metaOf = (d: MangaDetail): SeriesMeta => ({ title: d.title, cover: d.cover, genres: d.genres, rating: d.rating ?? undefined, votes: d.ratingCount ?? undefined });

function context(): Context {
  const safe = store.settings().safeMode;
  return {
    safe,
    memory: cache,
    sources: {
      browse: (feature, sort) => browse({ include_genres: [feature], sort, safe_mode: safe }),
      suggest,
      // Only the series page: the chapter list is not needed, and it stays out of the offline copies.
      detail: async (slug) => metaOf(store.cachedDetail(slug) ?? parseManga(slug, await getText(`/manga/${slug}/`, { fresh: true }))),
      sitePicks: siteRecommendations,
      external: lookupExternal,
    },
  };
}

export function rememberGenres(d: MangaDetail) {
  const genres = [...new Set(d.genres.map((g) => g.trim()).filter(Boolean))];
  if (!genres.length) return;
  cache.saveMeta(d.slug, metaOf(d));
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

function externalId(slug: string): number | undefined {
  const link = trackerState().links[slug]?.anilist;
  const id = link && typeof link === 'object' ? Number(link.id) : NaN;
  return Number.isFinite(id) && id > 0 ? id : undefined;
}

/** Series close to this one, best first: see `engine.similar`. */
export async function similarTo(d: MangaDetail, limit = 18): Promise<MangaCard[]> {
  await cache.ready();
  rememberGenres(d);
  const [title, ...alt] = seedNames(d.title, d.altTitle);
  return engine.similar(context(), { slug: d.slug, id: d.id, title, alt, genres: d.genres, externalId: externalId(d.slug) }, limit);
}

/** Everything the user bookmarked, read or rated. */
function userEntries(): UserEntry[] {
  const genres = seen();
  const rated = ratings();
  const lib = store.library();
  const hist = new Map(store.history().map((h) => [h.slug, h]));
  const slugs = new Set([...Object.keys(lib), ...hist.keys(), ...Object.keys(rated)]);
  return [...slugs].map((slug) => {
    const detail = store.cachedDetail(slug);
    const [title, ...alt] = seedNames(lib[slug]?.title ?? hist.get(slug)?.title ?? detail?.title ?? '', detail?.altTitle ?? '');
    return { slug, title: title ?? '', alt, externalId: externalId(slug), genres: genres[slug] ?? [], bookmarked: slug in lib, read: store.readSet(slug).size, stars: rated[slug] };
  });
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

let lastForYou: { key: string; at: number; items: MangaCard[] } | null = null;

/** Picks for the user; empty until the app knows the genres of at least one series they read or bookmarked. */
export async function forYou(limit = 18): Promise<MangaCard[]> {
  await cache.ready();
  await learnMissing();
  const entries = userEntries();
  const exclude = new Set(entries.map((e) => e.slug));
  const key = JSON.stringify([
    store.settings().safeMode,
    limit,
    entries.map((e) => [e.slug, e.bookmarked, Math.floor(Math.min(40, e.read) / 10), e.stars ?? 0, e.genres.length]).sort(),
  ]);
  if (lastForYou && lastForYou.key === key && lastForYou.at > expiredAt() && Date.now() - lastForYou.at < FOR_YOU_TTL) return lastForYou.items;
  const items = await engine.forYou(context(), entries, exclude, limit);
  if (items.length) lastForYou = { key, at: Date.now(), items };
  return items;
}

const label = (feature: string) => feature.charAt(0).toUpperCase() + feature.slice(1);

/** The genres and tags the picks are based on, strongest first. */
export function topTastes(n = 3): string[] {
  return engine.topTastes(engine.taste(context(), userEntries()), n).map(label);
}
