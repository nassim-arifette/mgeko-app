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

/**
 * Gets the next chapter ready while the current one is being finished: its page list and its first
 * images, so that opening it is instant. Nothing is fetched when the page list must not be
 * (signed in and unread, see `mayFetchReaderPage`): image URLs cannot be known without it.
 */
export function preloadNextChapter(slug: string, nextId: string) {
  if (!navigator.onLine || dl.isDownloaded(nextId)) return;
  if (!mayFetchReaderPage(slug, nextId)) return;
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
