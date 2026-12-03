import { fold, request } from '../trackers/core';
import { externalFeatures, type ExternalTag, type Weights } from './score';

/** A series the readers of another one recommend on AniList. */
export interface ExternalRec {
  id: number;
  /** English and romanised titles, then other names written in Latin letters. */
  names: string[];
  /** Votes for the recommendation. */
  votes: number;
  score?: number;
  popularity?: number;
  adult?: boolean;
}

/** What AniList knows about a series of the site. */
export interface External {
  id: number;
  /** Its genres and tags, as the names the site uses. */
  features: Weights;
  score?: number;
  popularity?: number;
  adult?: boolean;
  recs: ExternalRec[];
}

/** A series of the site to look up; `externalId` is its AniList id when the user linked it in the trackers. */
export interface SeedRef {
  slug: string;
  title: string;
  alt: string[];
  externalId?: number;
}

interface Media {
  id: number;
  title?: { romaji?: string | null; english?: string | null };
  synonyms?: string[] | null;
  averageScore?: number | null;
  popularity?: number | null;
  isAdult?: boolean | null;
  genres?: string[] | null;
  tags?: { name: string; rank: number; isMediaSpoiler?: boolean | null }[] | null;
  recommendations?: { nodes?: ({ rating?: number | null; mediaRecommendation?: Media | null } | null)[] | null } | null;
}

const API = 'https://graphql.anilist.co';
const TIMEOUT = 8000;
const MAX_NAMES = 6;
const CARD = 'id title{romaji english} synonyms averageScore popularity isAdult';
const FIELDS = `${CARD} genres tags{name rank isMediaSpoiler} recommendations(sort:RATING_DESC,perPage:15){nodes{rating mediaRecommendation{${CARD}}}}`;

const latin = (s: string) => /^[\p{Script=Latin}\p{N}\p{P}\p{Zs}]+$/u.test(s);

export function mediaNames(m: Media): string[] {
  const all = [m.title?.english, m.title?.romaji, ...(m.synonyms ?? [])].filter((x): x is string => !!x && latin(x));
  return [...new Set(all)].slice(0, MAX_NAMES);
}

/** A title of the site without its own "(Official)" kind of suffix. */
export const plainTitle = (title: string) => title.replace(/\s*\((official|reuploaded|original translation)\)\s*$/i, '');

/** Names a series of the site may have on AniList: its title, without the site's own "(Official)" kind of suffix, and each of its alternative titles. */
export function seedNames(title: string, altTitle: string): string[] {
  return [plainTitle(title), ...altTitle.split(/\s*[;,/|]\s+|\s+[;/|]\s*/)].map((s) => s.trim()).filter(Boolean);
}

/** The search result that is the wanted series: one of its names is exactly one of ours. The most read wins when several are. */
export function pickMedia(names: string[], results: Media[]): Media | undefined {
  const wanted = new Set(names.map(fold).filter(Boolean));
  return results.filter((m) => mediaNames(m).some((n) => wanted.has(fold(n)))).sort((a, b) => (b.popularity ?? 0) - (a.popularity ?? 0))[0];
}

export function parseExternal(m: Media): External {
  const tags: ExternalTag[] = (m.tags ?? []).map((t) => ({ name: t.name, rank: t.rank, spoiler: !!t.isMediaSpoiler }));
  const recs: ExternalRec[] = [];
  for (const n of m.recommendations?.nodes ?? []) {
    const r = n?.mediaRecommendation;
    if (!r || !(n.rating && n.rating > 0)) continue;
    const names = mediaNames(r);
    if (names.length) recs.push({ id: r.id, names, votes: n.rating, score: r.averageScore ?? undefined, popularity: r.popularity ?? undefined, adult: !!r.isAdult });
  }
  return { id: m.id, features: externalFeatures(m.genres ?? [], tags), score: m.averageScore ?? undefined, popularity: m.popularity ?? undefined, adult: !!m.isAdult, recs };
}

/** One GraphQL document for all the series: by id when it is known, by title otherwise. */
export function buildQuery(seeds: SeedRef[]): { query: string; variables: Record<string, unknown> } {
  const variables: Record<string, unknown> = {};
  const decl: string[] = [];
  const body = seeds.map((s, i) => {
    if (s.externalId) {
      variables[`i${i}`] = s.externalId;
      decl.push(`$i${i}:Int`);
      return `s${i}:Page(perPage:1){media(id:$i${i},type:MANGA){${FIELDS}}}`;
    }
    variables[`q${i}`] = s.title;
    decl.push(`$q${i}:String`);
    return `s${i}:Page(perPage:5){media(search:$q${i},type:MANGA){${FIELDS}}}`;
  });
  return { query: `query(${decl.join(',')}){${body.join(' ')}}`, variables };
}

export function parseLookup(seeds: SeedRef[], data: Record<string, { media?: Media[] } | null> | null | undefined): (External | null)[] {
  return seeds.map((s, i) => {
    const media = data?.[`s${i}`]?.media ?? [];
    const hit = s.externalId ? media[0] : pickMedia([s.title, ...s.alt], media);
    return hit ? parseExternal(hit) : null;
  });
}

/** Series per request: AniList refuses a query costing more than 500, and each series looked up by title costs 27. */
export const BATCH = 10;

async function lookupBatch(seeds: SeedRef[]): Promise<(External | null)[]> {
  let timer: ReturnType<typeof setTimeout> | undefined;
  const timeout = new Promise<never>((_, reject) => (timer = setTimeout(() => reject(new Error('AniList did not answer in time')), TIMEOUT)));
  try {
    const r = await Promise.race([
      request(API, { method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'application/json' }, body: JSON.stringify(buildQuery(seeds)) }),
      timeout,
    ]);
    if (r.status < 200 || r.status >= 300 || !r.data?.data) throw new Error(`AniList: HTTP ${r.status}`);
    return parseLookup(seeds, r.data.data);
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Looks the series up on AniList, without an account, in requests of `BATCH` series. `null` = AniList does not know
 * the series, `undefined` = its request failed. Throws when every request failed: the caller then goes on without it.
 */
export async function lookupExternal(seeds: SeedRef[]): Promise<(External | null | undefined)[]> {
  if (!seeds.length) return [];
  const batches: SeedRef[][] = [];
  for (let i = 0; i < seeds.length; i += BATCH) batches.push(seeds.slice(i, i + BATCH));
  const results = await Promise.allSettled(batches.map(lookupBatch));
  if (results.every((r) => r.status === 'rejected')) throw (results[0] as PromiseRejectedResult).reason;
  return results.flatMap((r, i) => (r.status === 'fulfilled' ? r.value : batches[i].map(() => undefined)));
}
