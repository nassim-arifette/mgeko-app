import { describe, expect, it, vi } from 'vitest';
import { fixture } from './fixture';

vi.mock('../src/http', () => ({ SITE: 'https://www.mgeko.cc', getText: vi.fn() }));

import { getText } from '../src/http';
import { chapter, parseChapter } from '../src/api/reader';

const ID = 'the-shepherd-wizard-chapter-45-eng-li';
const html = fixture('reader.html');

describe('parseChapter', () => {
  const c = parseChapter(ID, html);

  it('reads the chapter metadata and navigation', () => {
    expect({ ...c, pages: [] }).toEqual({
      id: ID,
      numericId: 630029,
      mangaSlug: 'the-shepherd-wizard',
      mangaTitle: 'The Shepherd Wizard',
      name: 'Chapter 45',
      pages: [],
      prev: 'the-shepherd-wizard-chapter-44-5-eng-li',
      next: null,
    });
  });

  it('lists the page images in reading order, without site assets', () => {
    const scans = c.pages.filter((p) => p.includes('/comic/'));
    expect(scans).toHaveLength(151);
    expect(scans).toEqual(Array.from({ length: 151 }, (_, i) => `https://imgsrv5.com/sv2/comic/the-shepherd-wizard/chapter-45/${i}.jpg`));
    expect(c.pages.slice(0, 151)).toEqual(scans);
    expect(new Set(c.pages).size).toBe(c.pages.length);
    for (const p of c.pages) {
      expect(p).toMatch(/^https:\/\//);
      expect(p).not.toContain('/static/');
    }
  });

  it('keeps the credits image the site appends after the last page', () => {
    expect(c.pages.slice(151)).toEqual(['https://imgsrv5.com/credits-mgeko.png']);
  });

  it('reads lazy-loaded pages and both navigation links', () => {
    const page = `<h1><a href="/manga/abcd-some-title/" title="Some Title">ignored</a></h1>
      <a class="chnav prev" href="/reader/en/abcd-some-title-chapter-1-eng-li/">Prev</a>
      <a class="chnav next" href="/reader/en/abcd-some-title-chapter-3-eng-li/">Next</a>
      <div id="chapter-reader">
        <img src="/static/img/loading.svg" data-src="https://imgsrv5.com/sv2/comic/some-title/chapter-2/0.jpg">
        <img src="https://imgsrv5.com/sv2/comic/some-title/chapter-2/0.jpg">
        <img src="https://www.mgeko.cc/static/ln/loading.svg">
        <img src="/media/relative.jpg">
      </div>`;
    expect(parseChapter('abcd-some-title-chapter-2-eng-li', page)).toEqual({
      id: 'abcd-some-title-chapter-2-eng-li',
      numericId: null,
      mangaSlug: 'abcd-some-title',
      mangaTitle: 'Some Title',
      name: 'Chapter 2',
      pages: ['https://imgsrv5.com/sv2/comic/some-title/chapter-2/0.jpg'],
      prev: 'abcd-some-title-chapter-1-eng-li',
      next: 'abcd-some-title-chapter-3-eng-li',
    });
  });
});

describe('chapter', () => {
  it('requests the reader page', async () => {
    vi.mocked(getText).mockResolvedValue(html);
    expect(await chapter(ID)).toEqual(parseChapter(ID, html));
    expect(getText).toHaveBeenCalledWith(`/reader/en/${ID}/`);
  });
});
