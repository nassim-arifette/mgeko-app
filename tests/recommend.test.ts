import { describe, expect, it } from 'vitest';
import { parseRecommendations, type MangaCard } from '../src/api';
import { buildQuery, parseLookup, pickMedia, seedNames } from '../src/recommend/anilist';
import { forYou, pickSuggestion, similar, taste, topTastes, type Context, type Memory, type SeriesMeta, type UserEntry } from '../src/recommend/engine';
import {
  combineExternal,
  estimateVotes,
  externalFeatures,
  featuresOf,
  isAdult,
  match,
  pickQueries,
  quality,
  rankCandidates,
  rarity,
  recommendationStrength,
  scoreCandidate,
  seriesFeatures,
  seriesWeight,
  tasteProfile,
  weightedRating,
  findDiscoveries,
  withDiscoveries,
  PRIOR_RATING,
  type Scored,
} from '../src/recommend/score';

describe('site recommendations', () => {
  it('parses the list and how often each series was recommended', () => {
    const items = parseRecommendations({
      data: [{ manga_name: 'Return of the Mad Demon', manga_cover: '/media/manga_covers/x.jpg', manga_slug: 'return-of-the-mad-demon-mg1', manga_recommended: 4 }],
    });
    expect(items).toHaveLength(1);
    expect(items[0].slug).toBe('return-of-the-mad-demon-mg1');
    expect(items[0].cover).toContain('/media/manga_covers/x.jpg');
    expect(items[0].recommended).toBe(4);
    expect(parseRecommendations({})).toEqual([]);
  });
});

describe('rating', () => {
  it('pulls a rating with few votes toward the catalogue mean', () => {
    expect(weightedRating({})).toBeCloseTo(PRIOR_RATING);
    expect(weightedRating({ rating: 5, votes: 3 })).toBeCloseTo(4.04, 2);
    expect(weightedRating({ rating: 4.7, votes: 1000 })).toBeCloseTo(4.69, 2);
    expect(weightedRating({ rating: 4.7, votes: 1000 })).toBeGreaterThan(weightedRating({ rating: 5, votes: 3 }));
    expect(weightedRating({ rating: 4.7, votes: 0 })).toBeCloseTo(PRIOR_RATING);
  });

  it('estimates the votes from the views when they are unknown', () => {
    expect(estimateVotes(undefined)).toBe(1);
    expect(estimateVotes(4_000_000)).toBe(100);
    expect(estimateVotes(1e12)).toBe(300);
    expect(weightedRating({ rating: 4.7, views: 8_000_000 })).toBeGreaterThan(weightedRating({ rating: 4.7, views: 100_000 }));
  });

  it('counts the AniList score without letting it override a well-voted site rating', () => {
    const site = weightedRating({ rating: 4.7, votes: 1000 });
    expect(Math.abs(weightedRating({ rating: 4.7, votes: 1000, externalScore: 60, externalPopularity: 100_000 }) - site)).toBeLessThan(0.1);
    expect(weightedRating({ externalScore: 88, externalPopularity: 30_000 })).toBeGreaterThan(4.4);
    expect(weightedRating({ externalScore: 55, externalPopularity: 30_000 })).toBeLessThan(3.4);
  });

  it('makes a 4.7 clearly beat a 3.9 at the same closeness', () => {
    expect(quality(2)).toBe(0);
    expect(quality(5)).toBe(1);
    const profile = { action: 1 };
    const high = scoreCandidate({ slug: 'a', features: ['action'], rating: 4.7, votes: 400 }, profile, {});
    const low = scoreCandidate({ slug: 'b', features: ['action'], rating: 3.9, votes: 400 }, profile, {});
    expect(high.relevance).toBe(low.relevance);
    expect(high.score / low.score).toBeGreaterThan(1.5);
  });
});

describe('genres and tags', () => {
  it('normalises names and drops publishing tags', () => {
    expect(featuresOf(['Fantasy', ' fantasy ', 'Martial  Arts', 'Full Color', ''])).toEqual(['fantasy', 'martial arts']);
    expect(isAdult(['action', 'smut'])).toBe(true);
    expect(isAdult(['action', 'romance'])).toBe(false);
  });

  it('gives rare tags more weight than broad genres', () => {
    expect(rarity(50)).toBeGreaterThan(rarity(2500) * 4);
    const profile = { action: 1, murim: 1 };
    const totals = { action: 3000, murim: 150 };
    expect(match(['murim'], profile, totals)).toBeGreaterThan(match(['action'], profile, totals) * 3);
    expect(match(['action', 'murim'], profile, totals)).toBe(1);
    expect(match(['romance'], profile, totals)).toBe(0);
  });

  it('maps AniList tags to the site names, without weak or spoiler tags', () => {
    const f = externalFeatures(
      ['Action', 'Sci-Fi'],
      [
        { name: 'Wuxia', rank: 90 },
        { name: 'Time Loop', rank: 40 },
        { name: 'Revenge', rank: 95, spoiler: true },
        { name: 'Unknown Tag', rank: 99 },
      ],
    );
    expect(f).toEqual({ action: 1, 'sci fi': 1, murim: 0.9, wuxia: 0.9 });
    expect(seriesFeatures(['Action', 'Manhwa'], { murim: 0.9, action: 0.5 })).toEqual({ action: 1, manhwa: 1, murim: 0.9 });
  });
});

describe('taste', () => {
  it('weighs bookmarks, reading and the own rating', () => {
    expect(seriesWeight({ bookmarked: true, read: 0 })).toBe(3);
    expect(seriesWeight({ bookmarked: false, read: 40 })).toBe(3);
    expect(seriesWeight({ bookmarked: true, read: 40, stars: 5 })).toBe(10);
    expect(seriesWeight({ bookmarked: false, read: 1, stars: 1 })).toBeLessThan(0);
  });

  it('builds a profile where disliked genres are negative', () => {
    const p = tasteProfile([
      { slug: 'a', features: { action: 1, murim: 1 }, bookmarked: true, read: 30 },
      { slug: 'b', features: { romance: 1 }, bookmarked: false, read: 2, stars: 1 },
      { slug: 'c', features: {}, bookmarked: true, read: 10 },
    ]);
    expect(p.action).toBeGreaterThan(0);
    expect(p.action).toBe(p.murim);
    expect(p.romance).toBeLessThan(0);
    expect(match(['action', 'murim', 'romance'], p, {})).toBeLessThan(match(['action', 'murim'], p, {}));
  });

  it('asks the site about rare tags first, formats last, and never about empty or disliked ones', () => {
    const q = pickQueries({ action: 5, murim: 4, manhwa: 6, romance: -2, ghosty: 9 }, { action: 3000, murim: 150, manhwa: 4000, ghosty: 0 }, 3);
    expect(q).toEqual(['murim', 'action', 'manhwa']);
  });
});

describe('ranking', () => {
  it('orders by closeness and rating, and breaks ties by slug', () => {
    const profile = { action: 1, regression: 1 };
    const totals = { action: 3000, regression: 200 };
    const ranked = rankCandidates(
      [
        { slug: 'far-great', features: ['romance'], rating: 4.9, votes: 900 },
        { slug: 'close-poor', features: ['action', 'regression'], rating: 3.3, votes: 300 },
        { slug: 'close-great', features: ['action', 'regression'], rating: 4.7, votes: 900 },
        { slug: 'close-few-votes', features: ['action', 'regression'], rating: 5, votes: 2 },
        { slug: 'b', features: ['action'], rating: 4.5, votes: 100 },
        { slug: 'a', features: ['action'], rating: 4.5, votes: 100 },
      ],
      profile,
      totals,
    ).map((s) => s.slug);
    expect(ranked).toEqual(['close-great', 'close-few-votes', 'close-poor', 'a', 'b']);
  });

  it('counts recommendations by readers', () => {
    expect(recommendationStrength(0)).toBe(0);
    expect(recommendationStrength(20)).toBe(0.5);
    expect(recommendationStrength(2000)).toBeGreaterThan(0.95);
    expect(combineExternal([])).toBe(0);
    expect(combineExternal([{ weight: 10, strength: 0.8 }])).toBeCloseTo(0.8);
    expect(
      combineExternal([
        { weight: 10, strength: 0 },
        { weight: 5, strength: 0.8 },
      ]),
    ).toBeCloseTo(0.4);
    expect(
      combineExternal([
        { weight: 10, strength: 0.8 },
        { weight: 10, strength: 0.8 },
      ]),
    ).toBe(1);
    const base = { slug: 'x', features: ['action'], rating: 4.2, votes: 100 };
    const plain = scoreCandidate(base, { action: 1 }, {});
    expect(scoreCandidate({ ...base, external: 0.9 }, { action: 1 }, {}).score).toBeGreaterThan(plain.score);
    expect(scoreCandidate({ ...base, sitePicks: 3 }, { action: 1 }, {}).score).toBeGreaterThan(plain.score);
  });
});

describe('discoveries', () => {
  const series = (slug: string, score: number, more: Partial<Scored> = {}): Scored => ({
    slug,
    score,
    relevance: 0.6,
    closeness: 0.6,
    stars: 4.3,
    views: 5_000_000,
    votes: 200,
    ...more,
  });
  const popular = Array.from({ length: 6 }, (_, i) => series(`top${i}`, 10 - i));
  const gem = series('gem', 1, { stars: 4.6, views: 600_000, votes: 40 });

  it('ends the list with less known series that are close and well rated', () => {
    const ranked = [...popular, series('next', 3), series('next2', 2.5), gem];
    const list = withDiscoveries(ranked, 6, 2).map((s) => s.slug);
    expect(list).toEqual(['top0', 'top1', 'top2', 'top3', 'top4', 'gem']);
  });

  it('leaves out the poorly rated, the far and the famous', () => {
    const ranked = [
      ...popular,
      series('poor', 2, { stars: 3.9, views: 600_000 }),
      series('far', 2, { stars: 4.6, views: 600_000, closeness: 0.1 }),
      series('famous', 2, { stars: 4.6 }),
      series('next', 1.5),
    ];
    const list = withDiscoveries(ranked, 6, 2).map((s) => s.slug);
    expect(list).toEqual(['top0', 'top1', 'top2', 'top3', 'top4', 'top5']);
  });

  it('compares with the votes when the views are not known', () => {
    const quiet = series('quiet', 1, { stars: 4.5, views: undefined, votes: 30 });
    const list = withDiscoveries([...popular, quiet], 6, 1).map((s) => s.slug);
    expect(list.at(-1)).toBe('quiet');
  });

  it('keeps what was only found for discoveries out of the usual places', () => {
    const extra = series('extra', 20, { discoveryOnly: true, discoveryList: true });
    expect(withDiscoveries([extra, ...popular], 6, 1).map((s) => s.slug)).toEqual(['top0', 'top1', 'top2', 'top3', 'top4', 'top5']);
    expect(withDiscoveries([{ ...extra, stars: 4.6, views: 600_000 }, ...popular], 6, 1).at(-1)?.slug).toBe('extra');
  });

  it('lets a series checked for nothing fill a free place', () => {
    const checked = series('checked', 20, { discoveryOnly: true });
    expect(withDiscoveries([checked, ...popular], 6, 1).map((s) => s.slug)).toEqual(['top0', 'top1', 'top2', 'top3', 'top4', 'checked']);
  });

  it('may check a high shown rating whose votes are not known yet', () => {
    const unchecked = series('unchecked', 1, { stars: 4, rating: 4.8, views: 700_000, votes: undefined });
    expect(withDiscoveries([...popular, unchecked], 6, 1).at(-1)?.slug).toBe('top5');
    expect(findDiscoveries(popular, [unchecked], 1, true).map((s) => s.slug)).toEqual(['unchecked']);
  });
});

describe('AniList lookup', () => {
  const media = (id: number, english: string, extra: object = {}) => ({ id, title: { english, romaji: english + ' (romaji)' }, synonyms: [], ...extra });

  it('only accepts an entry with the same title', () => {
    const results = [media(1, 'Solo Leveling: Ragnarok'), media(2, 'Solo Leveling')];
    expect(pickMedia(['Solo Leveling'], results)?.id).toBe(2);
    expect(pickMedia(['Solo Farming'], results)).toBeUndefined();
    expect(seedNames('Solo Leveling (Official)', 'Na Honjaman Level Up, I Level Up Alone')[0]).toBe('Solo Leveling');
  });

  it('asks for every series in one request and reads the answer back in order', () => {
    const seeds = [
      { slug: 'a', title: 'Solo Leveling', alt: [] },
      { slug: 'b', title: 'Nothing Like It', alt: [] },
    ];
    const { query, variables } = buildQuery(seeds);
    expect(query.match(/Page\(/g)).toHaveLength(2);
    expect(Object.values(variables)).toContain('Solo Leveling');
    const key = (i: number) => [...query.matchAll(/(\w+):\s*Page\(/g)][i][1];
    const found = parseLookup(seeds, {
      [key(0)]: {
        media: [
          media(2, 'Solo Leveling', {
            averageScore: 85,
            popularity: 90_000,
            genres: ['Action'],
            tags: [{ name: 'Dungeon', rank: 90 }],
            recommendations: { nodes: [{ rating: 300, mediaRecommendation: media(9, 'Omniscient Reader') }] },
          }),
        ],
      },
      [key(1)]: { media: [media(5, 'Something Else')] },
    });
    expect(found[1]).toBeNull();
    expect(found[0]).toMatchObject({ id: 2, score: 85, popularity: 90_000, features: { action: 1, dungeon: 0.9 } });
    expect(found[0]?.recs[0]).toMatchObject({ id: 9, votes: 300 });
    expect(found[0]?.recs[0].names).toContain('Omniscient Reader');
    expect(parseLookup(seeds, null)).toEqual([null, null]);
  });
});

describe('engine', () => {
  const card = (slug: string, rating: number, popularity = 2_000_000): MangaCard => ({ slug, title: slug.replace(/-/g, ' '), cover: '', rating, popularity });
  const lists: Record<string, MangaCard[]> = {
    action: [card('weak-action', 3.4), card('great-action', 4.7), card('owned', 4.9)],
    murim: [card('great-murim', 4.7), card('weak-murim', 3.5)],
    smut: [card('adult-one', 4.9)],
  };
  const details: Record<string, SeriesMeta> = {
    'great-murim': { title: 'Great Murim', cover: '', genres: ['Action', 'Murim'], rating: 4.7, votes: 800 },
    'omniscient-reader': { title: 'Omniscient Reader', cover: '', genres: ['Action', 'Fantasy'], rating: 4.5, votes: 200 },
    'weak-murim': { title: 'Weak Murim', cover: '', genres: ['Murim'], rating: 3.5, votes: 90 },
    'hidden-adult': { title: 'Hidden Adult', cover: '', genres: ['Action', 'Smut'], rating: 4.9, votes: 900 },
  };

  function memory(): Memory {
    const meta = new Map<string, SeriesMeta>();
    const external = new Map();
    const slugs = new Map<number, string | null>();
    const totals: Record<string, number> = {};
    return {
      meta: (s) => meta.get(s),
      saveMeta: (s, m) => void meta.set(s, m),
      external: (s) => external.get(s),
      saveExternal: (s, e) => void external.set(s, e),
      slugOf: (id) => slugs.get(id),
      saveSlugOf: (id, s) => void slugs.set(id, s),
      totals: () => totals,
      saveTotal: (f, n) => void (totals[f] = n),
    };
  }

  function context(over: Partial<Context['sources']> = {}, safe = true): Context & { calls: string[] } {
    const calls: string[] = [];
    return {
      safe,
      calls,
      memory: memory(),
      sources: {
        browse: async (f, sort) => (calls.push(`browse ${f} ${sort}`), { items: lists[f] ?? [], total: f === 'murim' ? 150 : 3000 }),
        suggest: async (term) => (
          calls.push(`suggest ${term}`),
          term === 'Omniscient Reader'
            ? [{ slug: 'omniscient-reader', title: 'Omniscient Reader', cover: '' }]
            : term === 'Hidden Adult'
              ? [{ slug: 'hidden-adult', title: 'Hidden Adult', cover: '' }]
              : []
        ),
        detail: async (slug) => {
          calls.push(`detail ${slug}`);
          if (!details[slug]) throw new Error('offline');
          return details[slug];
        },
        sitePicks: async () => [],
        external: async (seeds) =>
          seeds.map(() => ({
            id: 2,
            features: { dungeon: 0.9 },
            score: 85,
            popularity: 90_000,
            recs: [
              { id: 9, names: ['Omniscient Reader'], votes: 300, score: 88, popularity: 80_000 },
              { id: 10, names: ['Hidden Adult'], votes: 500 },
              { id: 11, names: ['Flagged'], votes: 900, adult: true },
            ],
          })),
        ...over,
      },
    };
  }

  const seed = { slug: 'seed', id: 7, title: 'Seed', alt: [], genres: ['Action', 'Murim'] };
  const slugs = (items: MangaCard[]) => items.map((m) => m.slug);

  it('ranks similar series by shared tags and rating, with what AniList readers recommend', async () => {
    const out = slugs(await similar(context(), seed, 10));
    expect(out.slice(0, 2).sort()).toEqual(['great-murim', 'omniscient-reader']);
    expect(out.indexOf('great-action')).toBeLessThan(out.indexOf('weak-action'));
    expect(out).not.toContain('seed');
  });

  it('keeps working without the external source', async () => {
    const ctx = context({
      external: async () => {
        throw new Error('AniList HTTP 403');
      },
    });
    const out = slugs(await similar(ctx, seed, 10));
    expect(out[0]).toBe('great-murim');
    expect(out).not.toContain('omniscient-reader');
    expect(ctx.calls.filter((c) => c.startsWith('suggest'))).toEqual([]);
  });

  it('asks AniList again when the user linked the series to another entry', async () => {
    const asked: (number | undefined)[] = [];
    const ctx = context({ external: async (seeds) => (asked.push(...seeds.map((s) => s.externalId)), seeds.map((s) => ({ id: s.externalId ?? 2, features: {}, recs: [] }))) });
    await similar(ctx, seed, 10);
    await similar(ctx, seed, 10);
    await similar(ctx, { ...seed, externalId: 2 }, 10);
    await similar(ctx, { ...seed, externalId: 77 }, 10);
    await similar(ctx, { ...seed, externalId: 77 }, 10);
    expect(asked).toEqual([undefined, 77]);
  });

  it('finds a recommendation listed on the site under another of its names', async () => {
    const ctx = context({
      external: async (seeds) => seeds.map(() => ({ id: 2, features: {}, recs: [{ id: 9, names: ['ORV', 'Omniscient Reader', 'Third Name', 'Fourth'], votes: 300 }] })),
    });
    expect(slugs(await similar(ctx, seed, 10))).toContain('omniscient-reader');
    expect(ctx.calls.filter((c) => c.startsWith('suggest'))).toEqual(['suggest ORV', 'suggest Omniscient Reader']);
  });

  it('asks AniList again for the series whose request failed', async () => {
    let asked = 0;
    const ctx = context({ external: async (seeds) => (asked++, seeds.map(() => undefined)) });
    await similar(ctx, seed, 10);
    await similar(ctx, seed, 10);
    expect(asked).toBe(2);
  });

  it('puts the site picks forward', async () => {
    const plain = slugs(await similar(context(), { ...seed, genres: ['Action'] }, 10));
    expect(plain).not.toContain('weak-murim');
    const ctx = context({ sitePicks: async () => [{ ...card('weak-murim', 3.5), recommended: 5 }] });
    const out = slugs(await similar(ctx, { ...seed, genres: ['Action'] }, 10));
    expect(out).toContain('weak-murim');
    expect(out.indexOf('weak-murim')).toBeLessThan(out.indexOf('weak-action'));
  });

  it('hides adult series in safe mode, including the ones AniList does not flag', async () => {
    const safe = slugs(await similar(context(), { ...seed, genres: ['Action', 'Smut'] }, 10));
    expect(safe).not.toContain('hidden-adult');
    expect(safe).not.toContain('adult-one');
    const open = slugs(await similar(context({}, false), { ...seed, genres: ['Action', 'Smut'] }, 10));
    expect(open).toContain('hidden-adult');
  });

  it('asks about a tag again without safe mode when it was empty in safe mode', async () => {
    const ctx = context({ browse: async (f) => (ctx.calls.push(`browse ${f}`), { items: f === 'smut' ? [] : (lists[f] ?? []), total: f === 'smut' ? 0 : 3000 }) });
    await similar(ctx, { ...seed, genres: ['Action', 'Smut'] }, 10);
    ctx.calls.length = 0;
    ctx.safe = false;
    await similar(ctx, { ...seed, genres: ['Action', 'Smut'] }, 10);
    expect(ctx.calls).toContain('browse smut');
    ctx.calls.length = 0;
    await similar(ctx, { ...seed, genres: ['Action', 'Smut'] }, 10);
    expect(ctx.calls).not.toContain('browse smut');
  });

  const entries: UserEntry[] = [
    { slug: 'owned', title: 'Owned', alt: [], genres: ['Action', 'Murim'], bookmarked: true, read: 50, stars: 5 },
    { slug: 'dropped', title: 'Dropped', alt: [], genres: ['Smut'], bookmarked: false, read: 2, stars: 1 },
  ];

  it('never proposes what the user already has', async () => {
    const ctx = context();
    const out = slugs(await forYou(ctx, entries, new Set(['owned', 'dropped', 'great-action']), 10));
    expect(out).toContain('great-murim');
    expect(out).not.toContain('owned');
    expect(out).not.toContain('great-action');
    expect(topTastes(taste(ctx, entries), 2)).toEqual(['action', 'murim']);
  });

  it('proposes nothing before it knows the taste, and bounds its requests', async () => {
    const ctx = context();
    expect(await forYou(ctx, [{ slug: 'x', title: 'X', alt: [], genres: [], bookmarked: false, read: 0 }], new Set(['x']), 10)).toEqual([]);
    await forYou(ctx, entries, new Set(['owned', 'dropped']), 10);
    expect(ctx.calls.length).toBeLessThanOrEqual(30);
  });

  it('only maps a recommendation to a series with the same title', () => {
    const results = [{ slug: 'a', title: 'Solo Leveling: Ragnarok', cover: '' }];
    expect(pickSuggestion(['Solo Leveling'], results)).toBeUndefined();
    expect(pickSuggestion(['Solo Leveling', 'Solo Leveling: Ragnarok'], results)?.slug).toBe('a');
    expect(pickSuggestion(['Solo Leveling'], [{ slug: 'b', title: 'Solo Leveling (Official)', cover: '' }])?.slug).toBe('b');
  });
});
