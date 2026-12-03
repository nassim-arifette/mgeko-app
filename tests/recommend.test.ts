import { describe, expect, it } from 'vitest';
import { parseRecommendations } from '../src/api';
import { knownGenres } from '../src/recommend';

describe('recommendations', () => {
  it('parses the site recommendation list', () => {
    const items = parseRecommendations({
      data: [{ manga_name: 'Return of the Mad Demon', manga_cover: '/media/manga_covers/x.jpg', manga_slug: 'return-of-the-mad-demon-mg1' }],
    });
    expect(items).toHaveLength(1);
    expect(items[0].slug).toBe('return-of-the-mad-demon-mg1');
    expect(items[0].cover).toContain('/media/manga_covers/x.jpg');
    expect(parseRecommendations({})).toEqual([]);
  });

  it('uses the browse filter spelling and keeps extra tags', () => {
    expect(knownGenres(['fantasy', ' manhwa ', 'Fantasy', 'Murim', ''])).toEqual(['Fantasy', 'Manhwa', 'Murim']);
  });
});
