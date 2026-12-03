import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { fixture } from './fixture';

vi.mock('../src/http', () => ({ SITE: 'https://www.mgeko.cc', getText: vi.fn(), post: vi.fn() }));

import { getText } from '../src/http';
import { chapterTime, manga, parseChapters, parseManga, parseViewedState, viewedState } from '../src/api/series';

const SLUG = 'the-shepherd-wizard';
const series = fixture('series.html');
const allChapters = fixture('all-chapters.html');
const loggedIn = fixture('all-chapters-logged-in.html');

describe('parseManga (signed out)', () => {
  const d = parseManga(SLUG, series, allChapters);

  it('reads the series details', () => {
    expect({ ...d, chapters: [] }).toEqual({
      slug: SLUG,
      commentSlug: SLUG,
      id: 8115,
      title: 'The Shepherd Wizard',
      altTitle: '',
      author: '',
      cover: 'https://imgsrv5.com/avatar/288x412/media/manga_covers/01KJ5AER3RGKM5T6954QGC8TMB-optimized.webp',
      rating: 4.9,
      ratingCount: 587,
      status: 'Ongoing',
      views: '5.2 M',
      bookmarks: '12 K',
      genres: ['Action', 'Manhwa'],
      summary:
        'There stood a seemingly ordinary shepherd named Turan from Hisaril Hill. \n\nHaving lived while hiding his talent as a great archwizard, he finally steps out into the world.',
      lastUpdate: '21 hours, 11 minutes',
      readCount: null,
      chapters: [],
    });
  });

  it('reads the chapter list of /all-chapters/, newest first, with dates and no viewed marker', () => {
    expect(d.chapters).toHaveLength(47);
    expect(d.chapters.slice(0, 2)).toEqual([
      { id: 'the-shepherd-wizard-chapter-45-eng-li', name: 'Chapter 45', date: 'Dec. 2, 2026, 2:29 p.m.', ago: '21 hours, 11 minutes', order: 630029, viewed: undefined },
      { id: 'the-shepherd-wizard-chapter-44-5-eng-li', name: 'Chapter 44.5', date: 'Nov. 24, 2026, 10:37 a.m.', ago: '1 week, 2 days', order: 626364, viewed: undefined },
    ]);
    expect(d.chapters.at(-1)).toMatchObject({ id: 'the-shepherd-wizard-chapter-1-eng-li', name: 'Chapter 1', date: 'Feb. 23, 2026, 4:17 p.m.', order: 546062 });
    const orders = d.chapters.map((c) => c.order);
    expect(orders).toEqual([...orders].sort((a, b) => b - a));
    expect(new Set(d.chapters.map((c) => c.id)).size).toBe(47);
    for (const c of d.chapters) {
      expect(c.name).toMatch(/^Chapter \d+(\.\d+)?$/);
      expect(chapterTime(c)).toBeGreaterThan(Date.UTC(2026, 0, 1));
      expect(c.viewed).toBeUndefined();
    }
  });

  it('falls back to the list embedded in the series page, whose "eye" icons are not account markers when signed out', () => {
    const fallback = parseManga(SLUG, series, null);
    expect(fallback.chapters.map((c) => [c.id, c.name, c.order])).toEqual(d.chapters.map((c) => [c.id, c.name, c.order]));
    expect(fallback.chapters[0]).toEqual({
      id: 'the-shepherd-wizard-chapter-45-eng-li',
      name: 'Chapter 45',
      date: '',
      ago: '21 hours, 11 minutes',
      order: 630029,
      viewed: undefined,
    });
    expect(fallback.chapters.every((c) => c.viewed === undefined)).toBe(true);
  });

  it('keeps the viewed markers of the embedded list when the page is a signed-in one', () => {
    const signedIn = parseManga(SLUG, series.replace('readedCount: null', 'readedCount: 12'), null);
    expect(signedIn.readCount).toBe(12);
    expect(signedIn.chapters).toHaveLength(47);
    expect(signedIn.chapters.every((c) => c.viewed === false)).toBe(true);
  });
});

describe('series comment slug', () => {
  it('uses the slug of CallComments, which can differ from the URL slug', () => {
    const d = parseManga('7ln9-the-wolf-s-forest', fixture('series-wolf.html'), null);
    expect(d.slug).toBe('7ln9-the-wolf-s-forest');
    expect(d.commentSlug).toBe('the-wolf-s-forest');
    expect(d).toMatchObject({ id: 8775, title: "The Wolf's Forest", altTitle: '늑대의 숲으로', author: 'Hongji', rating: null, ratingCount: null, summary: 'N/A' });
    expect(d.chapters.map((c) => c.name)).toEqual([9, 8, 7, 6, 5, 4, 3, 2, 1].map((n) => `Chapter ${n}`));
    expect(d.chapters[0].id).toBe('7ln9-the-wolf-s-forest-chapter-9-eng-li');
  });

  it('falls back to submitComment, then to nothing', () => {
    const html = (script: string) => `<html><body><h1 class="novel-title">X</h1><script>${script}</script></body></html>`;
    expect(parseManga('abcd-x', html("CallComments( 1 , 'x-thread');")).commentSlug).toBe('x-thread');
    expect(parseManga('abcd-x', html("function CallComments(page, slug) {} submitComment('x-thread')")).commentSlug).toBe('x-thread');
    expect(parseManga('abcd-x', html('')).commentSlug).toBeUndefined();
  });
});

describe('chapter list (signed in)', () => {
  const chapters = parseChapters(loggedIn);

  it('has no release date but a relative age, the global order and a viewed marker', () => {
    expect(chapters).toEqual([
      { id: 'the-shepherd-wizard-chapter-45-eng-li', name: 'Chapter 45', date: '', ago: '21 hours, 1 minute', order: 630029, viewed: false },
      { id: 'the-shepherd-wizard-chapter-44-5-eng-li', name: 'Chapter 44.5', date: '', ago: '1 week, 2 days', order: 626364, viewed: true },
      { id: 'the-shepherd-wizard-chapter-44-eng-li', name: 'Chapter 44', date: '', ago: '2 weeks, 2 days', order: 622731, viewed: true },
      { id: 'the-shepherd-wizard-chapter-1-eng-li', name: 'Chapter 1', date: '', ago: '9 months, 1 week', order: 571204, viewed: false },
    ]);
  });

  it('is used by parseManga when given as the /all-chapters/ page', () => {
    expect(parseManga(SLUG, series, loggedIn).chapters).toEqual(chapters);
  });

  it('gives the viewed state by chapter id', () => {
    expect([...parseViewedState(loggedIn)]).toEqual([
      ['the-shepherd-wizard-chapter-45-eng-li', { num: 630029, viewed: false }],
      ['the-shepherd-wizard-chapter-44-5-eng-li', { num: 626364, viewed: true }],
      ['the-shepherd-wizard-chapter-44-eng-li', { num: 622731, viewed: true }],
      ['the-shepherd-wizard-chapter-1-eng-li', { num: 571204, viewed: false }],
    ]);
  });

  it('gives no viewed state for a signed-out page', () => {
    expect(parseViewedState(allChapters).size).toBe(0);
  });

  it('ignores duplicate chapters and items without a reader link', () => {
    const li = '<li><a href="/reader/en/a-chapter-2-eng-li/"><strong class="chapter-title">2-eng-li</strong></a></li>';
    expect(parseChapters(`<ul class="chapter-list">${li}${li}<li><a href="#">x</a></li><li></li></ul>`)).toEqual([
      { id: 'a-chapter-2-eng-li', name: 'Chapter 2', date: '', ago: '', order: 0, viewed: undefined },
    ]);
  });
});

describe('chapterTime', () => {
  const NOW = Date.UTC(2026, 11, 3, 12, 0);
  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(NOW);
  });
  afterEach(() => vi.useRealTimers());

  const abs = (date: string) => chapterTime({ date, ago: '' });
  const rel = (ago: string) => chapterTime({ date: '', ago });
  const MIN = 60_000;
  const HOUR = 60 * MIN;
  const DAY = 24 * HOUR;

  it.each([
    ['Nov. 28, 2026, 10:16 p.m.', Date.UTC(2026, 10, 28, 22, 16)],
    ['Dec. 2, 2026, 2:29 p.m.', Date.UTC(2026, 11, 2, 14, 29)],
    ['Feb. 23, 2026, 4:17 a.m.', Date.UTC(2026, 1, 23, 4, 17)],
    ['May 3, 2026, noon', Date.UTC(2026, 4, 3, 12, 0)],
    ['June 9, 2026, midnight', Date.UTC(2026, 5, 9, 0, 0)],
    ['Sept. 1, 2026, 7 p.m.', Date.UTC(2026, 8, 1, 19, 0)],
    ['March 14, 2026, 12:05 a.m.', Date.UTC(2026, 2, 14, 0, 5)],
    ['July 4, 2026, 12:30 p.m.', Date.UTC(2026, 6, 4, 12, 30)],
    ['Jan. 5, 2026', Date.UTC(2026, 0, 5)],
  ])('absolute: %s', (date, expected) => expect(abs(date)).toBe(expected));

  it.each([
    ['4 days, 1 hour', 4 * DAY + HOUR],
    ['21 hours, 1 minute', 21 * HOUR + MIN],
    ['1 week, 2 days', 9 * DAY],
    ['9 months, 1 week', 9 * 30 * DAY + 7 * DAY],
    ['1 year, 3 months', 365 * DAY + 90 * DAY],
    ['3 hours', 3 * HOUR],
    ['4\u00a0minutes', 4 * MIN],
  ])('relative: %s', (ago, elapsed) => expect(rel(ago)).toBe(NOW - elapsed));

  it('prefers the absolute date over the relative age', () => {
    expect(chapterTime({ date: 'Nov. 28, 2026, 10:16 p.m.', ago: '4 days, 1 hour' })).toBe(Date.UTC(2026, 10, 28, 22, 16));
  });

  it('orders a newer relative age after an older one', () => {
    expect(rel('21 hours, 1 minute')).toBeGreaterThan(rel('1 week, 2 days'));
  });

  it('returns 0 when nothing can be parsed', () => {
    expect(chapterTime(undefined)).toBe(0);
    expect(rel('')).toBe(0);
    expect(rel('just now')).toBe(0);
    expect(abs('Foo. 3, 2026, 1 p.m.')).toBe(0);
  });
});

describe('manga / viewedState requests', () => {
  beforeEach(() => {
    vi.mocked(getText).mockReset();
  });

  it('loads the series page and its chapter list', async () => {
    vi.mocked(getText).mockImplementation(async (path) => (path.endsWith('/all-chapters/') ? allChapters : series));
    const d = await manga(SLUG, true);
    expect(vi.mocked(getText).mock.calls).toEqual([
      ['/manga/the-shepherd-wizard/', { fresh: true }],
      ['/manga/the-shepherd-wizard/all-chapters/', { fresh: true }],
    ]);
    expect(d).toEqual(parseManga(SLUG, series, allChapters));
  });

  it('survives a failing /all-chapters/ request', async () => {
    vi.mocked(getText).mockImplementation(async (path) => {
      if (path.endsWith('/all-chapters/')) throw new Error('503');
      return series;
    });
    const d = await manga(SLUG);
    expect(d.chapters).toHaveLength(47);
    expect(d.chapters[0].date).toBe('');
  });

  it('always fetches a fresh chapter list for the viewed state', async () => {
    vi.mocked(getText).mockResolvedValue(loggedIn);
    const state = await viewedState(SLUG);
    expect(getText).toHaveBeenCalledWith('/manga/the-shepherd-wizard/all-chapters/', { fresh: true });
    expect(state.get('the-shepherd-wizard-chapter-44-eng-li')).toEqual({ num: 622731, viewed: true });
  });
});
