import { getText } from '../http';
import { chapterIdFromHref, chapterLabel, mangaSlugFromHref, parseHtml, txt } from './shared';

export interface ChapterData {
  id: string;
  numericId: number | null;
  mangaSlug: string;
  mangaTitle: string;
  name: string;
  pages: string[];
  prev: string | null;
  next: string | null;
}

/** Parses a `/reader/en/{id}/` page. */
export function parseChapter(id: string, html: string): ChapterData {
  const doc = parseHtml(html);
  const pages = [...doc.querySelectorAll('#chapter-reader img')]
    .map((i) => i.getAttribute('data-src') || i.getAttribute('src') || '')
    .filter((s) => s.startsWith('http') && !s.includes('/static/'));
  const titleLink = doc.querySelector('h1 a[href*="/manga/"]') ?? doc.querySelector('a.navChapter');
  const prevHref = doc.querySelector('a.chnav.prev')?.getAttribute('href') ?? null;
  const nextHref = doc.querySelector('a.chnav.next')?.getAttribute('href') ?? null;
  const numericId = doc.documentElement.innerHTML.match(/chapter_id\s*:\s*(\d+)/);
  return {
    id,
    numericId: numericId ? Number(numericId[1]) : null,
    mangaSlug: mangaSlugFromHref(titleLink?.getAttribute('href') ?? null) ?? '',
    mangaTitle: titleLink?.getAttribute('title') || txt(titleLink),
    name: chapterLabel(id),
    pages: [...new Set(pages)],
    prev: chapterIdFromHref(prevHref),
    next: chapterIdFromHref(nextHref),
  };
}

export async function chapter(id: string): Promise<ChapterData> {
  return parseChapter(id, await getText(`/reader/en/${id}/`));
}
