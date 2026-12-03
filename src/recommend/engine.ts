import type { MangaCard } from '../api/shared';
import { fold } from '../trackers/core';
import { plainTitle, type External, type ExternalRec, type SeedRef } from './anilist';
import {
  combineExternal,
  featuresOf,
  isAdult,
  isFormat,
  pickQueries,
  rankCandidates,
  recommendationStrength,
  seriesFeatures,
  seriesWeight,
  tasteProfile,
  findDiscoveries,
  usualPicks,
  withDiscoveries,
  DISCOVERY_MIN_VIEWS,
  type Candidate,
  type Weights,
} from './score';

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
  /** Title search. */
  suggest(term: string): Promise<MangaCard[]>;
  /** Genres, rating and votes from the page of a series. */
  detail(slug: string): Promise<SeriesMeta>;
  /** The site's own recommendations for a series. */
  sitePicks(mangaId: number): Promise<MangaCard[]>;
  /** AniList entries of the series, in the same order (`null` = unknown there). */
  /** `null`: unknown to AniList; `undefined`: not answered, asked again next time. */
  external(seeds: SeedRef[]): Promise<(External | null | undefined)[]>;
}

/** What was learned earlier; `undefined` = never asked or too old. */
export interface Memory {
  meta(slug: string): SeriesMeta | undefined;
  saveMeta(slug: string, m: SeriesMeta): void;
  external(slug: string): External | null | undefined;
  saveExternal(slug: string, e: External | null): void;
  slugOf(externalId: number): string | null | undefined;
  saveSlugOf(externalId: number, slug: string | null): void;
  totals(): Record<string, number>;
  saveTotal(feature: string, total: number): void;
}

export interface Context {
  sources: Sources;
  memory: Memory;
  /** Hide adult series. */
  safe: boolean;
}

/** Bounds on what one list may fetch. Exported so scripts/recommend-eval.ts can measure other values. */
export const LIMITS = {
  /** Genres and tags queried by monthly popularity. */
  queries: 5,
  /** Of those, the ones queried a second time by rating or all-time popularity. */
  deepQueries: 3,
  /** AniList recommendations looked up on the site. */
  externalRecs: 20,
  recsPerSeed: 8,
  /** Series pages read to know the votes and every tag of the best candidates. */
  details: 12,
  /** Last places of a list kept for less known but well rated series, and pages read to check them. */
  discoveries: 6,
  discoveryDetails: 8,
  discoveryQueries: 3,
  /** Series of the user looked up on AniList (in requests of `BATCH`). */
  seeds: 20,
  /** Names of an AniList recommendation searched on the site before giving up. */
  namesTried: 3,
};
/** Under this many series a tag is small enough for its top rated series to be meaningful. */
const SMALL_TAG = 300;
/** Largest tag whose best rated series are worth a look for discoveries. */
const DISCOVERY_TAG = 1500;
/** In "For you", how much AniList reader recommendations count next to the taste of the user. Exported for scripts/recommend-eval.ts. */
export const WEIGHTS = { forYouExternal: 1 };

/** A series of the user, as "For you" needs it. */
export interface UserEntry extends SeedRef {
  /** Genres and tags on the site, when they are known. */
  genres: string[];
  bookmarked: boolean;
  read: number;
  stars?: number;
}

/** The series the term was about: the result with exactly one of the names. A near match is refused: it would give another series these votes. */
export function pickSuggestion(names: string[], results: MangaCard[]): MangaCard | undefined {
  const wanted = new Set(names.map(fold).filter(Boolean));
  return results.find((r) => wanted.has(fold(r.title)) || wanted.has(fold(plainTitle(r.title))));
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

async function resolveSlug(ctx: Context, rec: ExternalRec): Promise<string | null | undefined> {
  const known = ctx.memory.slugOf(rec.id);
  if (known !== undefined) return known;
  // The site often lists a series under another of its names: the next ones are tried when the first finds nothing.
  let hit: MangaCard | undefined;
  for (const term of rec.names.slice(0, LIMITS.namesTried)) {
    try {
      hit = pickSuggestion(rec.names, await ctx.sources.suggest(term));
    } catch {
      return undefined;
    }
    if (hit) break;
  }
  ctx.memory.saveSlugOf(rec.id, hit?.slug ?? null);
  if (hit && !ctx.memory.meta(hit.slug)) ctx.memory.saveMeta(hit.slug, { title: hit.title, cover: hit.cover, rating: hit.rating });
  return hit?.slug ?? null;
}

interface Request {
  /** Genre and tag weights the candidates are compared with. */
  profile: Weights;
  /** AniList recommendations with their strength (0 to 1). */
  recs: { rec: ExternalRec; strength: number }[];
  picks: MangaCard[];
  exclude: Set<string>;
  limit: number;
}

async function recommend(ctx: Context, req: Request): Promise<MangaCard[]> {
  const { sources, memory } = ctx;
  const pool = new Pool(ctx, req.exclude);
  let answered = false;

  /** `discovery`: a list asked for discoveries only; what is found nowhere else may only take a discovery place. */
  const addPage = (feature: string, page: { items: MangaCard[]; total: number } | null, discovery = false) => {
    if (!page) return;
    answered = true;
    // Nothing in safe mode says nothing about the tag without it: an empty tag is only remembered as such outside safe mode.
    if (page.total > 0 || !ctx.safe) memory.saveTotal(feature, page.total);
    for (const card of page.items) {
      const known = pool.entries.has(card.slug);
      const e = pool.get(card.slug);
      if (!e) continue;
      if (!discovery) e.cand.discoveryOnly = e.cand.discoveryList = false;
      else if (!known) e.cand.discoveryOnly = e.cand.discoveryList = true;
      // Being among the best rated of a tag is no reason to count the tag twice for a series found elsewhere.
      else if (!e.cand.discoveryList) continue;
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
    const whole = (f: string) => {
      const i = queries.indexOf(f);
      return !pages[i] || pages[i].total <= pages[i].items.length;
    };
    const deep = queries.filter((f) => !isFormat(f) && !whole(f)).slice(0, LIMITS.deepQueries);
    const sorts = new Map(deep.map((f): [string, BrowseSort] => [f, (memory.totals()[f] ?? 0) <= SMALL_TAG ? 'rating' : 'popular_all_time']));
    // Discoveries: the best rated of the telling tags, which the popular lists miss. Broad genres are left out: their
    // best rated are series with a handful of votes.
    const gems = queries
      .filter((f) => !isFormat(f) && !whole(f) && sorts.get(f) !== 'rating' && (memory.totals()[f] ?? Infinity) <= DISCOVERY_TAG)
      .slice(0, LIMITS.discoveryQueries);
    const asked: [string, BrowseSort][] = [...sorts, ...gems.map((f): [string, BrowseSort] => [f, 'rating'])];
    const more = await Promise.all(asked.map(([f, sort]) => sources.browse(f, sort).catch(() => null)));
    asked.forEach(([f], i) => {
      const page = more[i];
      // The best rated of a tag for discoveries start with series read by a handful of people.
      addPage(f, page && i >= sorts.size ? { ...page, items: page.items.filter((m) => (m.popularity ?? 0) >= DISCOVERY_MIN_VIEWS) } : page, i >= sorts.size);
    });
  };

  const fromExternal = async () => {
    const recs = req.recs
      .filter((r) => r.strength > 0 && !(ctx.safe && r.rec.adult))
      .sort((a, b) => b.strength - a.strength || a.rec.id - b.rec.id)
      .slice(0, LIMITS.externalRecs);
    const slugs = await Promise.all(recs.map((r) => resolveSlug(ctx, r.rec)));
    recs.forEach(({ rec, strength }, i) => {
      const slug = slugs[i];
      const e = slug ? pool.get(slug) : undefined;
      if (!e) return;
      answered = true;
      e.cand.discoveryOnly = e.cand.discoveryList = false;
      e.cand.external = Math.max(e.cand.external ?? 0, strength);
      e.cand.externalScore = rec.score;
      e.cand.externalPopularity = rec.popularity;
    });
  };

  await Promise.all([fromLists(), fromExternal()]);
  for (const card of req.picks) {
    const e = pool.get(card.slug);
    if (!e) continue;
    answered = true;
    e.cand.discoveryOnly = e.cand.discoveryList = false;
    pool.addCard(e, card);
    e.cand.sitePicks = card.recommended ?? 1;
  }
  if (!answered) throw new Error('Recommendations are unavailable right now.');

  const rank = () => {
    const shown = new Map(pool.shown().map((e) => [e.cand.slug, e]));
    const ranked = rankCandidates(
      [...shown.values()].map((e) => e.cand),
      req.profile,
      memory.totals(),
    );
    return withDiscoveries(ranked, req.limit, Math.min(LIMITS.discoveries, Math.floor(req.limit / 3))).map((s) => shown.get(s.slug)!);
  };

  // The best candidates deserve a look at their page: real number of votes and all their tags.
  const all = [...pool.entries.values()];
  const firstPass = rankCandidates(
    all.map((e) => e.cand),
    req.profile,
    memory.totals(),
  );
  const slots = Math.min(LIMITS.discoveries, Math.floor(req.limit / 3));
  const incomplete = (slugs: string[], max: number) =>
    slugs
      .map((slug) => pool.entries.get(slug)!)
      .filter((e) => !e.complete)
      .slice(0, max);
  const best = incomplete(
    firstPass.filter((s) => !s.discoveryOnly).map((s) => s.slug),
    LIMITS.details,
  );
  // Possible discoveries too: their real votes and tags decide whether they are good and close enough.
  const chosen = new Set(best.map((e) => e.cand.slug));
  const main = usualPicks(firstPass, req.limit, slots);
  const inMain = new Set(main.map((s) => s.slug));
  const discoveries = findDiscoveries(
    main,
    firstPass.filter((s) => !inMain.has(s.slug) && !chosen.has(s.slug) && !pool.entries.get(s.slug)!.complete),
    slots ? LIMITS.discoveryDetails : 0,
    true,
  ).map((s) => pool.entries.get(s.slug)!);
  // What they reveal is only used to choose the discoveries: the usual picks stay those of a list without them,
  // though one that is no discovery may still fill a place left free.
  for (const e of discoveries) e.cand.discoveryOnly = true;
  const wanted = [...best, ...discoveries];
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

  return rank().map((e) => ({ ...e.card!, rating: e.cand.rating ?? e.card!.rating }));
}

/** AniList entries of the series: from memory, and in one request for the others. Fails silently: unknown stays unknown. */
async function externalOf(ctx: Context, seeds: SeedRef[]): Promise<Map<string, External>> {
  const out = new Map<string, External>();
  const missing: SeedRef[] = [];
  for (const s of seeds) {
    let known = ctx.memory.external(s.slug);
    // The user linked the series to another AniList entry since: what was remembered is about the wrong one.
    if (s.externalId && known !== undefined && known?.id !== s.externalId) known = undefined;
    if (known) out.set(s.slug, known);
    else if (known === undefined) missing.push(s);
  }
  if (missing.length) {
    try {
      const found = await ctx.sources.external(missing);
      missing.forEach((s, i) => {
        const e = found[i];
        if (e === undefined) return;
        ctx.memory.saveExternal(s.slug, e);
        if (e) out.set(s.slug, e);
      });
    } catch {
      // AniList is down or rate limited: the lists are built from the site alone.
    }
  }
  return out;
}

export interface SimilarSeed extends SeedRef {
  /** Site id, for the site's own recommendations. */
  id: number | null;
  genres: string[];
}

/** Series close to this one: same genres and tags, recommended by its readers on AniList or on the site, best rated first. */
export async function similar(ctx: Context, seed: SimilarSeed, limit: number): Promise<MangaCard[]> {
  const [picks, ext] = await Promise.all([seed.id ? ctx.sources.sitePicks(seed.id).catch(() => []) : [], externalOf(ctx, [seed]).then((m) => m.get(seed.slug))]);
  return recommend(ctx, {
    profile: seriesFeatures(seed.genres, ext?.features),
    recs: (ext?.recs ?? []).map((rec) => ({ rec, strength: recommendationStrength(rec.votes) })),
    picks,
    exclude: new Set([seed.slug]),
    limit,
  });
}

const featuresOfEntry = (ctx: Context, e: UserEntry) => seriesFeatures(e.genres, ctx.memory.external(e.slug)?.features);

/** Genre and tag weights of the user, from what is known now (no request). */
export function taste(ctx: Context, entries: UserEntry[]): Weights {
  return tasteProfile(entries.map((e) => ({ slug: e.slug, features: featuresOfEntry(ctx, e), bookmarked: e.bookmarked, read: e.read, stars: e.stars })));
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
  const liked = entries
    .map((e) => ({ e, w: seriesWeight(e) }))
    .filter((x) => x.w > 0)
    .sort((a, b) => b.w - a.w || a.e.slug.localeCompare(b.e.slug));
  const seeds = liked.slice(0, LIMITS.seeds);
  const ext = await externalOf(
    ctx,
    seeds.map((x) => x.e),
  );
  const profile = taste(ctx, entries);
  if (!Object.values(profile).some((w) => w > 0)) return [];

  const byId = new Map<number, { rec: ExternalRec; parts: { weight: number; strength: number }[] }>();
  for (const { e, w } of seeds) {
    // A few per series, so one famous series with many recommendations does not fill the whole list.
    const best = [...(ext.get(e.slug)?.recs ?? [])].sort((a, b) => b.votes - a.votes || a.id - b.id).slice(0, LIMITS.recsPerSeed);
    for (const rec of best) {
      const cur = byId.get(rec.id) ?? { rec, parts: [] };
      cur.parts.push({ weight: w, strength: recommendationStrength(rec.votes) });
      byId.set(rec.id, cur);
    }
  }
  const top = seeds[0]?.w ?? 0;
  const recs = [...byId.values()].map(({ rec, parts }) => ({ rec, strength: WEIGHTS.forYouExternal * combineExternal([...parts, { weight: top, strength: 0 }]) }));
  return recommend(ctx, { profile, recs, picks: [], exclude, limit });
}
