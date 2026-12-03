import { describe, expect, it } from 'vitest';
import { parseRecommendations, type MangaCard } from '../src/api';
import { forYou, similar, taste, topTastes, type Context, type Memory, type SeriesMeta, type UserEntry } from '../src/recommend/engine';
import {
  estimateVotes,
  featuresOf,
  isAdult,
  match,
  pickQueries,
  quality,
  rankCandidates,
  rarity,
  scoreCandidate,
  seriesFeatures,
  seriesWeight,
  tasteProfile,
  weightedRating,
  PRIOR_RATING,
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

  it('gives every site genre and tag the same weight', () => {
    expect(seriesFeatures(['Action', 'Manhwa', 'action'])).toEqual({ action: 1, manhwa: 1 });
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

  it('counts the recommendations of the site', () => {
    const base = { slug: 'x', features: ['action'], rating: 4.2, votes: 100 };
    const plain = scoreCandidate(base, { action: 1 }, {});
    const once = scoreCandidate({ ...base, sitePicks: 1 }, { action: 1 }, {});
    expect(once.score).toBeGreaterThan(plain.score);
    expect(scoreCandidate({ ...base, sitePicks: 4 }, { action: 1 }, {}).score).toBeGreaterThan(once.score);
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
    'weak-murim': { title: 'Weak Murim', cover: '', genres: ['Murim'], rating: 3.5, votes: 90 },
    'hidden-adult': { title: 'Hidden Adult', cover: '', genres: ['Action', 'Smut'], rating: 4.9, votes: 900 },
  };

  function memory(): Memory {
    const meta = new Map<string, SeriesMeta>();
    const totals: Record<string, number> = {};
    return {
      meta: (s) => meta.get(s),
      saveMeta: (s, m) => void meta.set(s, m),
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
        detail: async (slug) => {
          calls.push(`detail ${slug}`);
          if (!details[slug]) throw new Error('offline');
          return details[slug];
        },
        sitePicks: async () => [],
        ...over,
      },
    };
  }

  const seed = { slug: 'seed', id: 7, genres: ['Action', 'Murim'] };
  const slugs = (items: MangaCard[]) => items.map((m) => m.slug);

  it('ranks similar series by shared tags and rating', async () => {
    const ctx = context();
    const out = slugs(await similar(ctx, seed, 10));
    expect(out[0]).toBe('great-murim');
    expect(out.indexOf('great-action')).toBeLessThan(out.indexOf('weak-action'));
    expect(out).not.toContain('seed');
    expect(ctx.calls).toContain('detail great-murim');
  });

  it('puts the site picks forward', async () => {
    const plain = slugs(await similar(context(), { ...seed, genres: ['Action'] }, 10));
    expect(plain).not.toContain('weak-murim');
    const ctx = context({ sitePicks: async () => [{ ...card('weak-murim', 3.5), recommended: 5 }] });
    const out = slugs(await similar(ctx, { ...seed, genres: ['Action'] }, 10));
    expect(out).toContain('weak-murim');
    expect(out.indexOf('weak-murim')).toBeLessThan(out.indexOf('weak-action'));
  });

  it('hides adult series in safe mode, including site picks whose tags say so', async () => {
    const picks = { sitePicks: async () => [card('hidden-adult', 4.9), card('unknown-pick', 4.9)] };
    const safe = slugs(await similar(context(picks), { ...seed, genres: ['Action', 'Smut'] }, 10));
    expect(safe).not.toContain('hidden-adult');
    expect(safe).not.toContain('unknown-pick');
    expect(safe).not.toContain('adult-one');
    const open = slugs(await similar(context(picks, false), { ...seed, genres: ['Action', 'Smut'] }, 10));
    expect(open).toContain('hidden-adult');
    expect(open).toContain('unknown-pick');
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
    { slug: 'owned', genres: ['Action', 'Murim'], bookmarked: true, read: 50, stars: 5 },
    { slug: 'dropped', genres: ['Smut'], bookmarked: false, read: 2, stars: 1 },
  ];

  it('never proposes what the user already has', async () => {
    const ctx = context();
    const out = slugs(await forYou(ctx, entries, new Set(['owned', 'dropped', 'great-action']), 10));
    expect(out).toContain('great-murim');
    expect(out).not.toContain('owned');
    expect(out).not.toContain('great-action');
    expect(topTastes(taste(entries), 2)).toEqual(['action', 'murim']);
  });

  it('proposes nothing before it knows the taste, and bounds its requests', async () => {
    const ctx = context();
    expect(await forYou(ctx, [{ slug: 'x', genres: [], bookmarked: false, read: 0 }], new Set(['x']), 10)).toEqual([]);
    await forYou(ctx, entries, new Set(['owned', 'dropped']), 10);
    expect(ctx.calls.length).toBeLessThanOrEqual(20);
  });
});
