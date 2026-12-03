import { describe, expect, it } from 'vitest';
import { absCover, chapterIdFromHref, chapterLabel, mangaSlugFromHref } from '../src/api/shared';

describe('chapterLabel', () => {
  it.each([
    ['45-eng-li', 'Chapter 45'],
    ['44-5-eng-li', 'Chapter 44.5'],
    ['the-shepherd-wizard-chapter-45-eng-li', 'Chapter 45'],
    ['7ln9-the-wolf-s-forest-chapter-9-eng-li', 'Chapter 9'],
    ['the-shepherd-wizard-chapter-44-5-eng-li', 'Chapter 44.5'],
    [' 373-eng-li ', 'Chapter 373'],
    ['side-story-eng-li', 'Side story'],
  ])('%s -> %s', (raw, label) => expect(chapterLabel(raw)).toBe(label));
});

describe('href helpers', () => {
  it('extracts the manga slug', () => {
    expect(mangaSlugFromHref('/manga/7ln9-the-wolf-s-forest/')).toBe('7ln9-the-wolf-s-forest');
    expect(mangaSlugFromHref('https://www.mgeko.cc/manga/the-shepherd-wizard/all-chapters/')).toBe('the-shepherd-wizard');
    expect(mangaSlugFromHref('/jumbo/manga/')).toBeNull();
    expect(mangaSlugFromHref(null)).toBeNull();
  });

  it('extracts the chapter id', () => {
    expect(chapterIdFromHref('/reader/en/the-shepherd-wizard-chapter-45-eng-li/')).toBe('the-shepherd-wizard-chapter-45-eng-li');
    expect(chapterIdFromHref('#')).toBeNull();
    expect(chapterIdFromHref(null)).toBeNull();
  });

  it('makes cover URLs absolute', () => {
    expect(absCover('/media/manga_covers/x.jpg')).toBe('https://imgsrv5.com/avatar/288x412/media/manga_covers/x.jpg');
    expect(absCover('https://imgsrv5.com/a.png')).toBe('https://imgsrv5.com/a.png');
    expect(absCover('/static/img/a.png')).toBe('https://www.mgeko.cc/static/img/a.png');
    expect(absCover(null)).toBe('');
  });
});
