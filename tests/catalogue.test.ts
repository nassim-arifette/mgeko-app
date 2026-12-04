import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fixture, fixtureJSON } from './fixture';

vi.mock('../src/http', () => ({ SITE: 'https://www.mgeko.cc', getText: vi.fn(), getJSON: vi.fn() }));

import { getJSON, getText } from '../src/http';
import { browse, browseQuery, parseBrowse, parseLatestReleases, parseMostViewed, parseSuggest, type BrowseResponse, type MostViewedResponse } from '../src/api/catalogue';

const COVER = /^https:\/\/imgsrv5\.com\/avatar\/288x412\/media\/manga_covers\/.+\.(jpe?g|png|webp)$/i;

describe('parseMostViewed', () => {
  const items = parseMostViewed(fixtureJSON<MostViewedResponse>('most-viewed.json'));

  it('maps the JSON entries to cards', () => {
    expect(items.length).toBeGreaterThanOrEqual(5);
    expect(items[0]).toEqual({
      slug: 'return-of-the-first-patriarch',
      title: 'Return of the First Patriarch: The Strongest Reincarnates into His Descendant 1000 Years Later',
      cover: 'https://imgsrv5.com/avatar/288x412/media/manga_covers/cover_x2-1-193x278.jpeg',
      latest: 'Chapter 68',
      rating: 4.078947368421052,
      updated: 'Dec 03, 2026',
    });
  });

  it('gives every card a slug, a title, an absolute cover and a chapter label', () => {
    for (const m of items) {
      expect(m.slug).toMatch(/^[a-z0-9-]+$/);
      expect(m.title).not.toBe('');
      expect(m.cover).toMatch(COVER);
      expect(m.latest).toMatch(/^Chapter \d+(\.\d+)?$/);
    }
  });
});

describe('parseBrowse', () => {
  const page = parseBrowse(fixtureJSON<BrowseResponse>('browse-latest.json'));

  it('reads the pagination', () => {
    expect(page).toMatchObject({ page: 1, numPages: 299, total: 7172 });
    expect(page.items).toHaveLength(24);
  });

  it('parses a card', () => {
    expect(page.items[0]).toEqual({
      slug: 'ill-resign-and-have-a-fresh-start-in-this-world',
      title: 'I’ll Resign And Have A Fresh Start In This World',
      cover: 'https://imgsrv5.com/avatar/288x412/media/manga_covers/ill-resign-and-have-a-fresh-start-in-this-world.png',
      description: 'The main character, Lee Soo, lived an ordinary but happy life. Five years ago, he suddenly loses his parents, and becomes a deva…',
      badge: 'Trending',
      rating: 4.3,
      views: '1,531,441',
      popularity: 1531441,
      latest: undefined,
    });
  });

  it('gives every card a unique slug, a title and a cover', () => {
    expect(new Set(page.items.map((m) => m.slug)).size).toBe(page.items.length);
    for (const m of page.items) {
      expect(m.title).not.toBe('');
      expect(m.cover).toMatch(COVER);
      if (m.rating !== undefined) expect(m.rating).toBeGreaterThanOrEqual(0);
    }
  });
});

describe('parseSuggest', () => {
  const items = parseSuggest(fixture('autocomplete.html'));

  it('parses the autocomplete results', () => {
    expect(items).toHaveLength(25);
    expect(items[0]).toEqual({
      slug: 'the-dark-magician-transmigrates-after-66666-years',
      title: 'The Dark Magician Transmigrates After 66666 Years',
      cover: 'https://imgsrv5.com/avatar/288x412/media/manga_covers/transmigrates-after-66666-years.png',
      rating: 4,
      latest: 'Ch.205',
    });
    for (const m of items) {
      expect(m.title).not.toBe('');
      expect(m.cover).toMatch(COVER);
    }
  });

  it('returns nothing for an empty answer', () => expect(parseSuggest('')).toEqual([]));
});

describe('parseLatestReleases', () => {
  const items = parseLatestReleases(fixture('latest-feed.html'));

  it('parses the latest-releases list, not the carousels', () => {
    expect(items).toHaveLength(50);
    expect(items[0]).toEqual({
      slug: 'my-girlfriend-s-friend',
      title: 'Kanojo no Tomodachi',
      cover: 'https://imgsrv5.com/avatar/288x412/media/manga_covers/ez3ooQ-m.jpg',
      latest: 'Chapter 118',
      rating: 2.3,
      badge: 'Hot',
      updated: '4 minutes',
    });
    expect(items[1]).toMatchObject({ slug: '5cdv-a-barbarian-from-the-medieval-era', latest: 'Chapter 38', badge: undefined, updated: '26 minutes' });
  });

  it('gives every entry the lazy-loaded cover, a chapter label and an age', () => {
    expect(new Set(items.map((m) => m.slug)).size).toBe(items.length);
    for (const m of items) {
      expect(m.cover).toMatch(COVER);
      expect(m.cover).not.toContain('placeholder');
      expect(m.latest).toMatch(/^Chapter \d+(\.\d+)?$/);
      expect(m.updated).toMatch(/^\d+ (minute|hour|day)s?/);
    }
    expect(items.map((m) => m.latest)).toContain('Chapter 60.1');
  });
});

describe('browseQuery', () => {
  it('defaults to the latest sort with safe mode', () => {
    expect(browseQuery({}, 1)).toBe('page=1&sort=latest&safe_mode=1');
  });

  it('serialises every filter', () => {
    const q = new URLSearchParams(
      browseQuery({ q: 'wolf', sort: 'rating', type: 'manhwa', status: 'ongoing', include_genres: ['Action', 'Sci fi'], exclude_genres: ['Harem'], safe_mode: false }, 3),
    );
    expect(Object.fromEntries(q)).toEqual({
      page: '3',
      sort: 'rating',
      q: 'wolf',
      type: 'manhwa',
      status: 'ongoing',
      include_genres: 'Action,Sci fi',
      exclude_genres: 'Harem',
      safe_mode: '0',
    });
  });
});

describe('browse', () => {
  beforeEach(() => {
    vi.mocked(getJSON).mockReset().mockResolvedValue(fixtureJSON('browse-latest.json'));
    vi.mocked(getText).mockReset().mockResolvedValue(fixture('autocomplete.html'));
  });

  it('does not call autocomplete without a text query', async () => {
    const page = await browse({ sort: 'latest' });
    expect(getJSON).toHaveBeenCalledWith('/browse-comics/data/?page=1&sort=latest&safe_mode=1');
    expect(getText).not.toHaveBeenCalled();
    expect(page.items).toHaveLength(24);
    expect(page.total).toBe(7172);
  });

  it('puts the autocomplete matches first on a plain text search', async () => {
    const page = await browse({ q: 'wizard' });
    expect(getText).toHaveBeenCalledWith('/autocomplete?term=wizard');
    expect(page.items).toHaveLength(24 + 25);
    expect(page.items[0].slug).toBe('the-dark-magician-transmigrates-after-66666-years');
    expect(page.items[25].slug).toBe('ill-resign-and-have-a-fresh-start-in-this-world');
    expect(page.total).toBe(7172 + 25);
  });

  it('keeps the browse results when autocomplete fails', async () => {
    vi.mocked(getText).mockRejectedValue(new Error('offline'));
    const page = await browse({ q: 'wizard' });
    expect(page.items).toHaveLength(24);
    expect(page.total).toBe(7172);
  });

  it('skips autocomplete on later pages and filtered searches', async () => {
    await browse({ q: 'wizard' }, 2);
    await browse({ q: 'wizard', type: 'manhwa' });
    expect(getText).not.toHaveBeenCalled();
  });
});
