import { chapter, type ChapterData } from '../../api';
import { currentSession } from '../../account';
import * as dl from '../../downloads';
import * as store from '../../store';
import { pageImages } from './pages';

/** Pages loaded ahead of the current one. */
const PAGES_AHEAD = 3;
/** Images of the next chapter fetched in advance. */
const NEXT_IMAGES = 3;
const TTL = 30 * 60_000;

/** Lets the pages right after page `n` (1-based) load now instead of when they get near the screen. */
export function preloadPages(pagesEl: HTMLElement, n: number) {
  for (const img of pageImages(pagesEl).slice(n, n + PAGES_AHEAD)) img.removeAttribute('loading');
}

/**
 * Fetching a reader page while signed in marks that chapter as viewed on the mgeko account (the site
 * does it, and nothing else returns the page list). So a chapter the user has not opened is fetched in
 * advance only when that cannot change the account: signed out, or already read.
 */
function mayFetchReaderPage(slug: string, id: string): boolean {
  return !currentSession().loggedIn || store.readSet(slug).has(id);
}

const ready = new Map<string, { at: number; data: Promise<ChapterData> }>();
const warmed = new Set<string>();
const keep: HTMLImageElement[] = [];

function warm(urls: string[]) {
  for (const url of urls) {
    if (warmed.has(url)) continue;
    warmed.add(url);
    const img = new Image();
    img.referrerPolicy = 'no-referrer';
    img.decoding = 'async';
    img.src = url;
    keep.push(img);
  }
  // Keep the last few alive until the reader shows them; older ones are in the HTTP cache by now.
  keep.splice(0, Math.max(0, keep.length - 4 * NEXT_IMAGES));
}

/** "series-chapter-44-5-eng-li" -> "44-5": the chapter part of an id, as it appears in image URLs. */
const chapterKey = (id: string) => id.match(/-chapter-(.+?)(?:-eng.*)?$/i)?.[1];

/**
 * First image URLs of `nextId` guessed from the current chapter (".../chapter-942/0.jpg" ->
 * ".../chapter-943/0.jpg"), without asking the site. Empty when the current URLs do not follow the pattern.
 */
function guessFirstImages(id: string, pages: string[], nextId: string): string[] {
  const cur = chapterKey(id);
  const next = chapterKey(nextId);
  if (!cur || !next) return [];
  const from = `/chapter-${cur}/`;
  return pages
    .slice(0, NEXT_IMAGES)
    .filter((u) => u.includes(from))
    .map((u) => u.replace(from, `/chapter-${next}/`));
}

/**
 * Gets the next chapter ready while the current one is being finished: its page list and its first
 * images, so that opening it is instant. When the page list must not be fetched (signed in and unread,
 * see `mayFetchReaderPage`), only the first images are fetched, from guessed URLs on the image host.
 */
export function preloadNextChapter(slug: string, id: string, pages: string[], nextId: string) {
  if (!navigator.onLine || dl.isDownloaded(nextId)) return;
  if (!mayFetchReaderPage(slug, nextId)) return warm(guessFirstImages(id, pages, nextId));
  const hit = ready.get(nextId);
  if (hit && Date.now() - hit.at < TTL) return;
  const data = chapter(nextId);
  ready.set(nextId, { at: Date.now(), data });
  for (const k of [...ready.keys()].slice(0, -3)) ready.delete(k);
  data.then((d) => warm(d.pages.slice(0, NEXT_IMAGES))).catch(() => ready.delete(nextId));
}

/**
 * The chapter prepared by `preloadNextChapter`, if any. Not used for a signed-in user's unread chapter:
 * that one must be requested for real, which is what marks it as viewed on the account.
 */
export async function preloadedChapter(slug: string, id: string): Promise<ChapterData | undefined> {
  const hit = ready.get(id);
  if (!hit || Date.now() - hit.at >= TTL || !mayFetchReaderPage(slug, id)) return undefined;
  const d = await hit.data.catch(() => undefined);
  return d && { ...d, pages: [...d.pages] };
}
