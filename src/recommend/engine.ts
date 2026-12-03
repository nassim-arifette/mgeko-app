import type { MangaCard } from '../api/shared';
import { featuresOf, isAdult, isFormat, pickQueries, rankCandidates, seriesFeatures, tasteProfile, type Candidate, type Weights } from './score';

/** What is known about a series outside of a list; `genres` is missing until its page was seen. */
export interface SeriesMeta {
  title: string;
  cover: string;
  genres?: string[];
  rating?: number;
  votes?: number;
}

export type BrowseSort = 'popular_monthly' | 'popular_all_time' | 'rating';

/** Where the data comes from. Every call may fail; the engine goes on with what it has. */
export interface Sources {
  /** First page of the series having a genre or tag; safe mode is the source's business. */
  browse(feature: string, sort: BrowseSort): Promise<{ items: MangaCard[]; total: number }>;
  /** Genres, rating and votes from the page of a series. */
  detail(slug: string): Promise<SeriesMeta>;
  /** The site's own recommendations for a series. */
  sitePicks(mangaId: number): Promise<MangaCard[]>;
}

/** What was learned earlier; `undefined` = never asked or too old. */
export interface Memory {
  meta(slug: string): SeriesMeta | undefined;
  saveMeta(slug: string, m: SeriesMeta): void;
  totals(): Record<string, number>;
  saveTotal(feature: string, total: number): void;
}

export interface Context {
  sources: Sources;
  memory: Memory;
  /** Hide adult series. */
  safe: boolean;
}

/** Bounds on what one list may fetch. */
const LIMITS = {
  /** Genres and tags queried by monthly popularity. */
  queries: 5,
  /** Of those, the ones queried a second time by rating or all-time popularity. */
  deepQueries: 3,
  /** Series pages read to know the votes and every tag of the best candidates. */
  details: 12,
};
/** Under this many series a tag is small enough for its top rated series to be meaningful. */
const SMALL_TAG = 300;

/** A series of the user, as "For you" needs it. */
export interface UserEntry {
  slug: string;
  /** Genres and tags on the site, when they are known. */
  genres: string[];
  bookmarked: boolean;
  read: number;
  stars?: number;
}

interface Entry {
  cand: Candidate;
  card?: MangaCard;
  /** Found in a list of the site, which already applies safe mode. */
  listed: boolean;
  /** Every genre and tag is known. */
  complete: boolean;
}

class Pool {
  readonly entries = new Map<string, Entry>();

  constructor(
    private readonly ctx: Context,
    private readonly exclude: Set<string>,
  ) {}

  get(slug: string): Entry | undefined {
    if (this.exclude.has(slug)) return undefined;
    let e = this.entries.get(slug);
    if (!e) {
      e = { cand: { slug, features: [] }, listed: false, complete: false };
      this.entries.set(slug, e);
      const known = this.ctx.memory.meta(slug);
      if (known) this.learn(e, known);
    }
    return e;
  }

  addCard(e: Entry, card: MangaCard) {
    e.card ??= card;
    e.cand.rating ??= card.rating;
    e.cand.views ??= card.popularity;
  }

  learn(e: Entry, m: SeriesMeta) {
    if (m.rating !== undefined) e.cand.rating = m.rating;
    if (m.votes !== undefined) e.cand.votes = m.votes;
    if (m.genres) {
      e.cand.features = [...new Set([...e.cand.features, ...featuresOf(m.genres)])];
      e.complete = true;
    }
    e.card ??= { slug: e.cand.slug, title: m.title, cover: m.cover, rating: m.rating };
  }

  /** Series that may be shown: in safe mode, nothing adult and nothing whose tags could not be checked. */
  shown(): Entry[] {
    return [...this.entries.values()].filter((e) => !!e.card && (!this.ctx.safe || (!isAdult(e.cand.features) && (e.listed || e.complete))));
  }
}

interface Request {
  /** Genre and tag weights the candidates are compared with. */
  profile: Weights;
  picks: MangaCard[];
  exclude: Set<string>;
  limit: number;
}

async function recommend(ctx: Context, req: Request): Promise<MangaCard[]> {
  const { sources, memory } = ctx;
  const pool = new Pool(ctx, req.exclude);
  let answered = false;

  const addPage = (feature: string, page: { items: MangaCard[]; total: number } | null) => {
    if (!page) return;
    answered = true;
    // Nothing in safe mode says nothing about the tag without it: an empty tag is only remembered as such outside safe mode.
    if (page.total > 0 || !ctx.safe) memory.saveTotal(feature, page.total);
    for (const card of page.items) {
      const e = pool.get(card.slug);
      if (!e) continue;
      pool.addCard(e, card);
      e.listed = true;
      if (!e.cand.features.includes(feature)) e.cand.features.push(feature);
    }
  };

  const fromLists = async () => {
    const queries = pickQueries(req.profile, memory.totals(), LIMITS.queries);
    const pages = await Promise.all(queries.map((f) => sources.browse(f, 'popular_monthly').catch(() => null)));
    queries.forEach((f, i) => addPage(f, pages[i]));
    // The month's popular series miss older and quieter ones: ask again for what matters most.
    const deep = queries.filter((f, i) => !isFormat(f) && pages[i] && pages[i].total > pages[i].items.length).slice(0, LIMITS.deepQueries);
    const more = await Promise.all(deep.map((f) => sources.browse(f, (memory.totals()[f] ?? 0) <= SMALL_TAG ? 'rating' : 'popular_all_time').catch(() => null)));
    deep.forEach((f, i) => addPage(f, more[i]));
  };

  await fromLists();
  for (const card of req.picks) {
    const e = pool.get(card.slug);
    if (!e) continue;
    answered = true;
    pool.addCard(e, card);
    e.cand.sitePicks = card.recommended ?? 1;
  }
  if (!answered) throw new Error('Recommendations are unavailable right now.');

  const rank = () => {
    const shown = new Map(pool.shown().map((e) => [e.cand.slug, e]));
    return rankCandidates(
      [...shown.values()].map((e) => e.cand),
      req.profile,
      memory.totals(),
    ).map((s) => shown.get(s.slug)!);
  };

  // The best candidates deserve a look at their page: real number of votes and all their tags.
  const all = [...pool.entries.values()];
  const firstPass = rankCandidates(
    all.map((e) => e.cand),
    req.profile,
    memory.totals(),
  );
  const wanted = firstPass
    .map((s) => pool.entries.get(s.slug)!)
    .filter((e) => !e.complete)
    .slice(0, LIMITS.details);
  await Promise.all(
    wanted.map((e) =>
      sources
        .detail(e.cand.slug)
        .then((m) => {
          memory.saveMeta(e.cand.slug, m);
          pool.learn(e, m);
        })
        .catch(() => undefined),
    ),
  );

  return rank()
    .slice(0, req.limit)
    .map((e) => ({ ...e.card!, rating: e.cand.rating ?? e.card!.rating }));
}

export interface SimilarSeed {
  slug: string;
  /** Site id, for the site's own recommendations. */
  id: number | null;
  genres: string[];
}

/** Series close to this one: same genres and tags, or recommended for it on the site, best rated first. */
export async function similar(ctx: Context, seed: SimilarSeed, limit: number): Promise<MangaCard[]> {
  const picks = seed.id ? await ctx.sources.sitePicks(seed.id).catch(() => []) : [];
  return recommend(ctx, { profile: seriesFeatures(seed.genres), picks, exclude: new Set([seed.slug]), limit });
}

/** Genre and tag weights of the user, from what is known now (no request). */
export function taste(entries: UserEntry[]): Weights {
  return tasteProfile(entries.map((e) => ({ slug: e.slug, features: seriesFeatures(e.genres), bookmarked: e.bookmarked, read: e.read, stars: e.stars })));
}

/** The genres and tags the picks are based on, strongest first; the format (manhwa, manga…) is not one of them. */
export function topTastes(profile: Weights, n: number): string[] {
  return Object.entries(profile)
    .filter(([f, w]) => w > 0 && !isFormat(f))
    .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))
    .slice(0, n)
    .map(([f]) => f);
}

/** Picks for the user among the series of `exclude`'s complement; empty until something is known about what they read. */
export async function forYou(ctx: Context, entries: UserEntry[], exclude: Set<string>, limit: number): Promise<MangaCard[]> {
  const profile = taste(entries);
  if (!Object.values(profile).some((w) => w > 0)) return [];
  return recommend(ctx, { profile, picks: [], exclude, limit });
}
