import { describe, expect, it } from 'vitest';
import { chapterNumber, exactMatch, fold, progressOf, type Match } from '../src/trackers/core';
import { toMatch as anilistMatch } from '../src/trackers/anilist';
import { toMatch as kitsuMatch } from '../src/trackers/kitsu';
import { toMatch as malMatch } from '../src/trackers/mal';

describe('chapterNumber', () => {
  it('reads whole and decimal chapters from ids', () => {
    expect(chapterNumber('the-shepherd-wizard-chapter-45-eng-li')).toBe(45);
    expect(chapterNumber('magic-emperor-chapter-12-5-eng-li')).toBe(12.5);
    expect(chapterNumber('a-chapter-of-lies-chapter-7-eng-li')).toBe(7);
    expect(chapterNumber('some-series-chapter-3')).toBe(3);
    expect(chapterNumber('prologue-eng-li')).toBeNull();
  });
});

describe('progressOf', () => {
  it('is the highest chapter read, rounded down, whatever was skipped', () => {
    expect(progressOf(['x-chapter-1-eng-li', 'x-chapter-40-eng-li', 'x-chapter-12-5-eng-li'])).toBe(40);
    expect(progressOf(['x-chapter-40-5-eng-li'])).toBe(40);
    expect(progressOf([])).toBe(0);
  });
});

describe('exactMatch', () => {
  const m = (id: string, title: string, alt: string[] = []): Match => ({ id, title, alt });
  it('ignores case, accents, apostrophes and punctuation', () => {
    expect(fold("The Wolf's Forést!")).toBe('the wolfs forest');
    expect(exactMatch(['Magic Emperor', 'Mo Huang Da Guanjia'], [m('1', 'The Devil Butler', ['mo huang da guanjia']), m('2', 'Magic Emperor Returns')])?.id).toBe('1');
  });
  it('gives nothing when no title is identical or several series are', () => {
    expect(exactMatch(['Magic Emperor'], [m('2', 'Magic Emperor Returns')])).toBeUndefined();
    expect(exactMatch(['Solo'], [m('1', 'Solo'), m('2', 'SOLO')])).toBeUndefined();
  });
});

describe('service results', () => {
  it('maps AniList media', () => {
    expect(
      anilistMatch({
        id: 116353,
        title: { romaji: 'Mo Huang Da Guanjia', english: 'The Devil Butler' },
        synonyms: ['Magic Emperor'],
        format: 'MANGA',
        countryOfOrigin: 'CN',
        startDate: { year: 2019 },
      }),
    ).toEqual({
      id: '116353',
      title: 'The Devil Butler',
      alt: ['Mo Huang Da Guanjia', 'Magic Emperor'],
      chapters: undefined,
      year: 2019,
      type: 'MANGA · CN',
    });
  });
  it('maps Kitsu manga', () => {
    const r = kitsuMatch({
      id: '55900',
      attributes: {
        canonicalTitle: 'Mo Huang Da Guanjia',
        titles: { en: 'Magic Emperor', en_cn: 'Mo Huang Da Guanjia' },
        abbreviatedTitles: ['The Devil Butler'],
        subtype: 'manhua',
        startDate: '2019-01-05',
      },
    });
    expect(r).toMatchObject({ id: '55900', title: 'Mo Huang Da Guanjia', alt: ['Magic Emperor', 'The Devil Butler'], year: 2019, type: 'manhua' });
  });
  it('maps MyAnimeList nodes', () => {
    const r = malMatch({
      id: 126146,
      title: 'Mo Huang Da Guanjia',
      alternative_titles: { en: 'Magic Emperor', synonyms: ['The Devil Butler'] },
      num_chapters: 0,
      media_type: 'manhua',
      start_date: '2019',
    });
    expect(r).toMatchObject({ id: '126146', alt: ['Magic Emperor', 'The Devil Butler'], chapters: undefined, year: 2019 });
  });
});

describe('malXml', () => {
  it('writes one manga entry per series in the MyAnimeList import format', async () => {
    const { malXml } = await import('../src/trackers');
    const xml = malXml([
      { id: '126146', title: 'A ]]> B', progress: 942 },
      { id: '2', title: 'Berserk', progress: 3 },
    ]);
    const doc = new DOMParser().parseFromString(xml, 'application/xml');
    expect(doc.querySelector('parsererror')).toBeNull();
    const items = [...doc.querySelectorAll('manga')];
    expect(items.map((m) => m.querySelector('manga_mangadb_id')!.textContent)).toEqual(['126146', '2']);
    expect(items[0].querySelector('manga_title')!.textContent).toBe('A ]]> B');
    expect(items[0].querySelector('my_read_chapters')!.textContent).toBe('942');
    expect(items[0].querySelector('my_status')!.textContent).toBe('Reading');
    expect(items[0].querySelector('update_on_import')!.textContent).toBe('1');
    expect(doc.querySelector('user_export_type')!.textContent).toBe('2');
    expect(doc.querySelector('user_total_manga')!.textContent).toBe('2');
  });
});
