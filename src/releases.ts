import { chapterLabel, manga, mangaSlugFromHref } from './api';
import { getDoc } from './http';
import { flushPending, pullViewed, syncBookmarks } from './sync';
import * as store from './store';

/** One entry of the site's latest-releases feed (newest first, each page holds about 50). */
export interface Release {
  slug: string;
  /** Same format as `Chapter.name` / `LibraryEntry.latestChapter` ("Chapter 44.5"). */
  chapter: string;
  /** Lower bound of the release age in ms (the site prints "Added 1 day, 3 hours"); -1 if unreadable. */
  age: number;
}

const UNIT_MS: Record<string, number> = { second: 1e3, minute: 6e4, hour: 36e5, day: 864e5, week: 6048e5, month: 2592e6, year: 31536e6 };

/** One page of `GET /jumbo/manga/?results=N&filter=All` (always fetched fresh). */
export async function latestReleases(page = 1): Promise<Release[]> {
  const doc = await getDoc(`/jumbo/manga/?results=${page}&filter=All`, { fresh: true });
  const out: Release[] = [];
  for (const a of doc.querySelectorAll('a.list-body[href*="/manga/"]')) {
    const slug = mangaSlugFromHref(a.getAttribute('href'));
    const raw = (a.querySelector('.chapter-title')?.textContent ?? '').replace(/\s+/g, ' ').trim().replace(/^chapter\s+/i, '');
    if (!slug || !raw) continue;
    let age = -1;
    const added = (a.querySelector('.novel-stats')?.textContent ?? '').match(/Added\s+([^\n]+)/i)?.[1] ?? '';
    for (const [, n, u] of added.matchAll(/(\d+)\s*(second|minute|hour|day|week|month|year)s?/gi)) age = Math.max(0, age) + Number(n) * UNIT_MS[u.toLowerCase()];
    out.push({ slug, chapter: chapterLabel(raw), age });
  }
  return out;
}

/** Times (per series) at which the feed last confirmed that the library entry was still up to date. */
const CHECKED = 'mg.feedChecked';
/** Slack for clock differences and for series pages served from the 5 minute request cache. */
const MARGIN = 10 * 60_000;
const MAX_PAGES = 8;

function loadChecked(): Record<string, number> {
  try {
    return JSON.parse(localStorage.getItem(CHECKED) || '{}') as Record<string, number>;
  } catch {
    return {};
  }
}

export interface RefreshResult {
  /** Series reloaded from their own page. */
  reloaded: number;
  /** Series the feed proved unchanged (no request). */
  skipped: number;
  /** New chapters found. */
  news: number;
}

let running: Promise<RefreshResult> | null = null;

/**
 * Brings the library up to date. The latest-releases feed is read first; a series is reloaded only if
 * the feed shows a chapter other than the stored one, if its entry lacks data, or if the feed does not
 * reach back to the last time the entry was known to be current. Everything else is left untouched.
 */
export function refreshLibrary(): Promise<RefreshResult> {
  return (running ??= run().finally(() => (running = null)));
}

async function run(): Promise<RefreshResult> {
  await flushPending().catch(() => undefined);
  await syncBookmarks().catch(() => undefined);
  const entries = Object.values(store.library());
  const checked = loadChecked();
  const started = Date.now();
  const reload = new Set<string>();
  // Entries with all the data, mapped to the last time they were known to match the site.
  const candidates = new Map<string, number>();
  for (const e of entries) {
    const at = Math.max(e.checkedAt ?? 0, checked[e.slug] ?? 0);
    if (!e.latestId || !e.latestOrder || !e.latestChapter || !e.latestAt || !e.chapterCount || !at || at > started) reload.add(e.slug);
    else candidates.set(e.slug, at);
  }

  // Read the feed back to the oldest check; `covered` is how far back it is known to be complete.
  let covered = 0;
  const newest = new Map<string, string>();
  if (candidates.size) {
    const need = started - Math.min(...candidates.values()) + MARGIN;
    try {
      // Past two feed pages per series left to verify, reloading those series costs less.
      for (let page = 1; page <= Math.min(MAX_PAGES, 2 * candidates.size) && covered < need; page++) {
        const items = await latestReleases(page);
        if (!items.length) break;
        for (const r of items) if (!newest.has(r.slug)) newest.set(r.slug, r.chapter);
        const ages = items.map((r) => r.age).filter((a) => a >= 0);
        if (!ages.length) break;
        covered = Math.max(covered, Math.max(...ages));
      }
    } catch {
      // Feed unavailable: only what the pages read so far cover can be trusted.
    }
  }
  const verified: string[] = [];
  for (const [slug, at] of candidates) {
    const sure = started - at + MARGIN <= covered;
    const inFeed = newest.get(slug);
    if (!sure || (inFeed !== undefined && inFeed !== store.library()[slug]?.latestChapter)) reload.add(slug);
    else verified.push(slug);
  }

  let news = 0;
  let reloaded = 0;
  const slugs = [...reload];
  let i = 0;
  const worker = async () => {
    while (i < slugs.length) {
      const slug = slugs[i++];
      const before = store.library()[slug]?.chapterCount ?? 0;
      try {
        const d = await manga(slug, true);
        store.cacheDetail(d);
        store.updateFavoriteFromDetail(d);
        pullViewed(d);
        reloaded++;
        if (before && d.chapters.length > before) news += d.chapters.length - before;
      } catch {
        /* keep previous data */
      }
    }
  };
  await Promise.all([worker(), worker(), worker()]);

  const lib = store.library();
  const next: Record<string, number> = {};
  for (const [slug, at] of Object.entries(checked)) if (lib[slug]) next[slug] = at;
  for (const slug of verified) if (lib[slug]) next[slug] = started;
  for (const slug of slugs) delete next[slug];
  localStorage.setItem(CHECKED, JSON.stringify(next));
  return { reloaded, skipped: verified.length, news };
}
