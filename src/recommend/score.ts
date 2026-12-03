/**
 * Scoring of recommendations. Pure functions only: no network, no storage, no clock, no DOM.
 * Everything a port to another platform needs is here; `engine.ts` only decides what to fetch.
 */

export type Weights = Record<string, number>;

/** Series of the catalogue, to turn the size of a genre into how much it says about a series. */
export const CATALOGUE_SIZE = 7200;
/** Assumed size of a genre or tag whose number of series is not known yet. */
const UNKNOWN_TOTAL = 250;
/** Mean rating of the catalogue (measured on a sample), and how many votes it takes to move away from it. */
export const PRIOR_RATING = 3.8;
export const PRIOR_VOTES = 12;
/** Popular series get about one vote per 40 000 views; used when the number of votes is not known. */
const VIEWS_PER_VOTE = 40_000;
const MAX_ESTIMATED_VOTES = 300;

const FORMATS = new Set(['manga', 'manhua', 'manhwa', 'webtoons', 'webtoon']);
/** Tags that describe how a series is published, not what it is about. */
const NOISE = new Set(['full color', 'long strip', 'adaptation', 'web novel', 'one shot', 'updating']);
/** What the site hides in safe mode. */
const ADULT = new Set(['adult', 'smut', 'ecchi', 'hentai', 'yaoi', 'yuri']);

/** Key of a genre or tag: lower case, single spaces. */
export const featureKey = (name: string) => name.trim().replace(/\s+/g, ' ').toLowerCase();

export const isFormat = (feature: string) => FORMATS.has(feature);

/** Keys of the genres and tags of a series, without duplicates and without tags that say nothing about the story. */
export function featuresOf(genres: string[]): string[] {
  return [...new Set(genres.map(featureKey))].filter((f) => f && !NOISE.has(f));
}

export function isAdult(features: string[]): boolean {
  return features.some((f) => ADULT.has(f));
}

// ---- Rating ---------------------------------------------------------------

/** Votes a series probably has, from its all-time views. */
export function estimateVotes(views: number | undefined): number {
  if (!views || views <= 0) return 1;
  return Math.max(1, Math.min(MAX_ESTIMATED_VOTES, views / VIEWS_PER_VOTE));
}

/** Stars equivalent to an AniList mean score (0 to 100): 70 is an average series, 85 an excellent one. */
export function externalStars(score: number): number {
  return Math.max(1, Math.min(5, PRIOR_RATING + ((score - 70) / 10) * 0.5));
}

/** Votes an AniList score is worth next to the site's own: it grows with the readers there and never dominates a well-voted site rating. */
export function externalVotes(popularity: number | undefined): number {
  return Math.max(5, Math.min(60, (popularity ?? 0) / 300));
}

export interface RatingInput {
  /** Site rating, 0 to 5. */
  rating?: number;
  /** Number of votes behind it, when the series page was seen. */
  votes?: number;
  /** All-time views, to estimate the votes otherwise. */
  views?: number;
  /** AniList mean score (0 to 100) and number of readers. */
  externalScore?: number;
  externalPopularity?: number;
}

/**
 * Rating out of 5 that can be compared between series: the mean of the votes, pulled toward the catalogue mean
 * when there are few of them (a 5.0 from 3 votes ends near 4.0, a 4.7 from 1000 votes stays 4.7).
 */
export function weightedRating(r: RatingInput): number {
  let sum = PRIOR_RATING * PRIOR_VOTES;
  let n = PRIOR_VOTES;
  if (r.rating !== undefined && r.rating > 0) {
    const votes = r.votes !== undefined && r.votes >= 0 ? r.votes : estimateVotes(r.views);
    sum += r.rating * votes;
    n += votes;
  }
  if (r.externalScore) {
    const votes = externalVotes(r.externalPopularity);
    sum += externalStars(r.externalScore) * votes;
    n += votes;
  }
  return sum / n;
}

/** 0 (3 stars or less) to 1 (4.8 and more); convex, so the gap between good and excellent counts more than between bad and mediocre. */
export function quality(stars: number): number {
  const x = Math.max(0, Math.min(1, (stars - 3) / 1.8));
  return Math.pow(x, 1.5);
}

// ---- Genres and tags --------------------------------------------------------

/** How much sharing a genre says: a tag of 50 series counts about five times more than a genre of 2500. */
export function rarity(total: number | undefined): number {
  return Math.max(0.3, Math.log(CATALOGUE_SIZE / Math.max(1, total ?? UNKNOWN_TOTAL)));
}

const importance = (feature: string, totals: Record<string, number>) => rarity(totals[feature]) * (isFormat(feature) ? 0.3 : 1);

/** AniList genres and tags -> the names the site uses. Tags that are not listed are ignored. */
const EXTERNAL_TAGS: Record<string, string[]> = {
  action: ['action'],
  adventure: ['adventure'],
  comedy: ['comedy'],
  drama: ['drama'],
  fantasy: ['fantasy'],
  horror: ['horror'],
  mystery: ['mystery'],
  psychological: ['psychological'],
  romance: ['romance'],
  'sci-fi': ['sci fi'],
  'slice of life': ['slice of life'],
  sports: ['sports'],
  supernatural: ['supernatural'],
  thriller: ['thriller'],
  mecha: ['mecha'],
  wuxia: ['murim', 'wuxia'],
  cultivation: ['cultivation'],
  'martial arts': ['martial arts'],
  'age regression': ['regression'],
  'time loop': ['regression'],
  'time manipulation': ['time travel'],
  reincarnation: ['reincarnation'],
  isekai: ['isekai'],
  revenge: ['revenge'],
  dungeon: ['dungeon'],
  villainess: ['villainess'],
  'video games': ['video games', 'game'],
  'virtual world': ['virtual reality'],
  magic: ['magic'],
  demons: ['demons'],
  'super power': ['super power'],
  'post-apocalyptic': ['post-apocalyptic'],
  survival: ['survival'],
  'urban fantasy': ['urban fantasy'],
  school: ['school life'],
  necromancy: ['necromancer'],
  military: ['military'],
  zombie: ['zombie'],
  vampire: ['vampire'],
  ghost: ['ghost'],
  gore: ['gore'],
  crime: ['crime'],
  delinquents: ['delinquents'],
  tragedy: ['tragedy'],
  historical: ['historical'],
  food: ['cooking'],
  medicine: ['medical'],
  'female harem': ['harem'],
  'male harem': ['harem'],
  work: ['office workers'],
  'office lady': ['office workers'],
  shounen: ['shounen'],
  shoujo: ['shoujo'],
  seinen: ['seinen'],
  josei: ['josei'],
};

export interface ExternalTag {
  name: string;
  /** 0 to 100: how much the tag applies to the series. */
  rank: number;
  spoiler?: boolean;
}

/** Site genres and tags an AniList entry stands for, weighted 0 to 1. Weak (rank under 50) and spoiler tags are left out. */
export function externalFeatures(genres: string[], tags: ExternalTag[]): Weights {
  const out: Weights = {};
  const add = (name: string, w: number) => {
    for (const f of EXTERNAL_TAGS[featureKey(name)] ?? []) out[f] = Math.max(out[f] ?? 0, w);
  };
  for (const g of genres) add(g, 1);
  for (const t of tags) if (!t.spoiler && t.rank >= 50) add(t.name, t.rank / 100);
  return out;
}

/** What a series is about: its genres and tags on the site (weight 1), completed by the ones known from AniList. */
export function seriesFeatures(siteGenres: string[], external: Weights = {}): Weights {
  const out: Weights = { ...external };
  for (const f of featuresOf(siteGenres)) out[f] = 1;
  return out;
}

// ---- Taste ------------------------------------------------------------------

export interface UserSeries {
  slug: string;
  features: Weights;
  bookmarked: boolean;
  /** Chapters read. */
  read: number;
  /** The user's own rating, 1 to 5. */
  stars?: number;
}

/** How much a series says about the user: a bookmark counts 3, reading 1 to 3 with the chapters read, a rating adds -4 (1 star) to +4 (5 stars). */
export function seriesWeight(s: Pick<UserSeries, 'bookmarked' | 'read' | 'stars'>): number {
  return (s.bookmarked ? 3 : 0) + (s.read ? 1 + Math.min(2, s.read / 20) : 0) + (s.stars ? (s.stars - 3) * 2 : 0);
}

/** Genre and tag weights of a user; a disliked series (1 or 2 stars) makes its genres negative. */
export function tasteProfile(series: UserSeries[]): Weights {
  const taste: Weights = {};
  for (const s of series) {
    const w = seriesWeight(s);
    const entries = Object.entries(s.features).filter(([, x]) => x > 0);
    if (!w || !entries.length) continue;
    // Shared between the features of the series, so a series with many tags does not weigh more.
    const norm = Math.sqrt(entries.reduce((a, [, x]) => a + x, 0));
    for (const [f, x] of entries) taste[f] = (taste[f] ?? 0) + (w * x) / norm;
  }
  return taste;
}

/**
 * Genres and tags worth asking the site about, most telling first: what the profile likes most, rare tags before
 * common genres, the format (manhwa, manga…) last. Tags known to match no series are skipped.
 */
export function pickQueries(profile: Weights, totals: Record<string, number>, max: number): string[] {
  return Object.entries(profile)
    .filter(([f, w]) => w > 0 && totals[f] !== 0)
    .map(([f, w]) => [f, w * importance(f, totals)] as const)
    .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))
    .slice(0, max)
    .map(([f]) => f);
}

// ---- Candidates -------------------------------------------------------------

export interface Candidate extends RatingInput {
  slug: string;
  /** Genres and tags known so far: the lists it was found in, or all of them once its page was seen. */
  features: string[];
  /** 0 to 1: how strongly readers of the user's series recommend it on AniList. */
  external?: number;
  /** Times it was recommended for this series on the site. */
  sitePicks?: number;
}

export interface Scored {
  slug: string;
  score: number;
  /** 0 to about 2: how close the series is to the profile, whatever its rating. */
  relevance: number;
  /** Comparable rating out of 5, see `weightedRating`. */
  stars: number;
}

/** Features of a profile that count for a full match: its strongest ones, so a broad taste does not make every match look weak. */
const PROFILE_DEPTH = 6;

/** Share of the profile a candidate covers (0 to 1); genres the user dislikes pull it down. */
export function match(features: string[], profile: Weights, totals: Record<string, number>): number {
  const strongest = Object.entries(profile)
    .filter(([, w]) => w > 0)
    .map(([f, w]) => w * importance(f, totals))
    .sort((a, b) => b - a)
    .slice(0, PROFILE_DEPTH)
    .reduce((a, b) => a + b, 0);
  if (!strongest) return 0;
  let sum = 0;
  for (const f of new Set(features)) sum += (profile[f] ?? 0) * importance(f, totals);
  return Math.max(0, Math.min(1, sum / strongest));
}

const popularity = (views: number | undefined) => (views && views > 0 ? Math.max(0, Math.min(1, (Math.log10(views) - 4) / 3.3)) : 0);

/**
 * Score of a candidate: how close it is to the profile (shared genres and tags, recommendations by readers on AniList
 * and on the site), multiplied by its rating. With the same closeness, a 4.7 scores about 60% more than a 3.9.
 */
export function scoreCandidate(c: Candidate, profile: Weights, totals: Record<string, number>): Scored {
  const picks = c.sitePicks ? 0.5 + 0.1 * Math.min(5, c.sitePicks) : 0;
  const relevance = match(c.features, profile, totals) + 0.8 * (c.external ?? 0) + picks;
  const stars = weightedRating(c);
  const score = relevance * (0.3 + 0.7 * quality(stars)) * (1 + 0.08 * popularity(c.views));
  return { slug: c.slug, score, relevance, stars };
}

/** Candidates, best first. Ties are broken by rating then slug, so the order never depends on the order of arrival. */
export function rankCandidates(candidates: Candidate[], profile: Weights, totals: Record<string, number>): Scored[] {
  return candidates
    .map((c) => scoreCandidate(c, profile, totals))
    .filter((s) => s.score > 0)
    .sort((a, b) => b.score - a.score || b.stars - a.stars || a.slug.localeCompare(b.slug));
}

/** 0 to 1 from the votes of an AniList recommendation: 20 votes is a solid one. */
export function recommendationStrength(votes: number): number {
  return votes > 0 ? votes / (votes + 20) : 0;
}

/** Combines the recommendations from several of the user's series: each counts by how much the user likes its source. */
export function combineExternal(parts: { weight: number; strength: number }[]): number {
  const top = Math.max(0, ...parts.map((p) => p.weight));
  if (!top) return 0;
  return Math.min(
    1,
    parts.reduce((a, p) => a + (Math.max(0, p.weight) / top) * p.strength, 0),
  );
}
