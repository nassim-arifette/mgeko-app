/**
 * Compares the recommendations of the current engine with the ranking it replaced, on live data from the site and AniList.
 * Run: npx vite-node scripts/recommend-eval.ts [--no-external]
 * Responses are kept in .cache/recommend-eval/ so a second run asks nothing again; delete the folder for fresh data.
 */
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { JSDOM } from 'jsdom';

(globalThis as { DOMParser?: unknown }).DOMParser = new JSDOM('').window.DOMParser;

const { browseQuery, parseBrowse, parseManga, parseRecommendations, parseSuggest, GENRES } = await import('../src/api');
const { buildQuery, parseLookup, seedNames } = await import('../src/recommend/anilist');
const engine = await import('../src/recommend/engine');
type MangaCard = import('../src/api').MangaCard;
type Memory = import('../src/recommend/engine').Memory;
type Context = import('../src/recommend/engine').Context;

const SITE = 'https://www.mgeko.cc';
const UA = 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Mobile Safari/537.36';
const DIR = '.cache/recommend-eval';
const useExternal = !process.argv.includes('--no-external');
mkdirSync(DIR, { recursive: true });
let requests = 0;

async function cached(key: string, load: () => Promise<string>): Promise<string> {
  const file = `${DIR}/${createHash('sha1').update(key).digest('hex')}`;
  if (existsSync(file)) return readFileSync(file, 'utf8');
  requests++;
  const body = await load();
  writeFileSync(file, body);
  return body;
}

const site = (path: string) =>
  cached(path, async () => {
    const r = await fetch(SITE + path, { headers: { 'User-Agent': UA } });
    if (!r.ok) throw new Error(`HTTP ${r.status} ${path}`);
    return r.text();
  });

const browse = async (feature: string, sort: string, safe = true) =>
  parseBrowse(JSON.parse(await site(`/browse-comics/data/?${browseQuery({ include_genres: [feature], sort, safe_mode: safe }, 1)}`)));
const detail = async (slug: string) => parseManga(slug, await site(`/manga/${slug}/`));
const picks = async (id: number) => parseRecommendations(JSON.parse(await site(`/get/recommendation/?manga_id=${id}`)));

function memory(): Memory {
  const meta = new Map(),
    external = new Map(),
    slugs = new Map(),
    totals: Record<string, number> = {};
  return {
    meta: (s) => meta.get(s),
    saveMeta: (s, m) => void meta.set(s, m),
    external: (s) => external.get(s),
    saveExternal: (s, e) => void external.set(s, e),
    slugOf: (id) => slugs.get(id),
    saveSlugOf: (id, s) => void slugs.set(id, s),
    totals: () => totals,
    saveTotal: (f, n) => void (totals[f] = n),
  };
}

function context(): Context {
  return {
    safe: true,
    memory: memory(),
    sources: {
      browse: (f, sort) => browse(f, sort),
      suggest: async (term) => parseSuggest(await site(`/autocomplete?term=${encodeURIComponent(term)}`)),
      detail: async (slug) => {
        const d = await detail(slug);
        return { title: d.title, cover: d.cover, genres: d.genres, rating: d.rating ?? undefined, votes: d.ratingCount ?? undefined };
      },
      sitePicks: picks,
      external: async (seeds) => {
        if (!useExternal) throw new Error('external sources disabled');
        const body = JSON.stringify(buildQuery(seeds));
        const text = await cached('anilist ' + body, async () => {
          const r = await fetch('https://graphql.anilist.co', { method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'application/json' }, body });
          if (!r.ok) throw new Error(`AniList HTTP ${r.status}`);
          return r.text();
        });
        return parseLookup(seeds, JSON.parse(text).data);
      },
    },
  };
}

// ---- The ranking before this engine (src/recommend.ts up to 2.1.3) ----------------------------------------------

const TYPES = new Set(['Manga', 'Manhua', 'Manhwa', 'Webtoons']);
const canonical = new Map(GENRES.map((g) => [g.toLowerCase(), g]));
const knownGenres = (genres: string[]) => [
  ...new Set(
    genres
      .map((g) => g.trim())
      .filter(Boolean)
      .map((g) => canonical.get(g.toLowerCase()) ?? g),
  ),
];

async function oldRank(weights: Record<string, number>, exclude: Set<string>, limit: number): Promise<MangaCard[]> {
  const wanted = Object.entries(weights)
    .filter(([, w]) => w > 0)
    .sort((a, b) => b[1] - a[1]);
  const picked = [...wanted.filter(([g]) => !TYPES.has(g)), ...wanted.filter(([g]) => TYPES.has(g))].slice(0, 5);
  const pages = await Promise.all(picked.map(([g]) => browse(g, 'popular_monthly').catch(() => null)));
  const score = new Map<string, { m: MangaCard; s: number }>();
  pages.forEach((p, i) => {
    if (!p) return;
    const [genre, w] = picked[i];
    const rarity = Math.max(0.3, Math.log(7000 / Math.max(1, p.total)));
    p.items.forEach((m, pos) => {
      if (exclude.has(m.slug)) return;
      const cur = score.get(m.slug) ?? { m, s: ((m.rating ?? 3.5) - 3.5) * 0.4 };
      cur.s += w * (TYPES.has(genre) ? 0.3 : rarity) * (1 - pos / (p.items.length * 2));
      score.set(m.slug, cur);
    });
  });
  return [...score.values()]
    .sort((a, b) => b.s - a.s)
    .slice(0, limit)
    .map((x) => x.m);
}

async function oldSimilar(d: Awaited<ReturnType<typeof detail>>, limit: number) {
  const first = (d.id ? await picks(d.id).catch(() => []) : []).filter((m) => m.slug !== d.slug);
  const weights = Object.fromEntries(knownGenres(d.genres).map((g) => [g, 1]));
  const rest = await oldRank(weights, new Set([d.slug, ...first.map((m) => m.slug)]), limit);
  return [...first, ...rest].slice(0, limit);
}

interface Reader {
  slug: string;
  bookmarked: boolean;
  read: number;
  stars?: number;
}
const weightOf = (r: Reader) => (r.bookmarked ? 3 : 0) + (r.read ? 1 + Math.min(2, r.read / 20) : 0) + (r.stars ? (r.stars - 3) * 2 : 0);

async function oldForYou(readers: Reader[], limit: number) {
  const taste: Record<string, number> = {};
  for (const r of readers) {
    const g = knownGenres((await detail(r.slug)).genres);
    const w = weightOf(r);
    if (!g.length || !w) continue;
    for (const name of g) taste[name] = (taste[name] ?? 0) + w / Math.sqrt(g.length);
  }
  return oldRank(taste, new Set(readers.map((r) => r.slug)), limit);
}

// ---- Report ---------------------------------------------------------------------------------------------------

async function line(m: MangaCard, i: number) {
  const d = await detail(m.slug).catch(() => null);
  const votes = d?.ratingCount != null ? `${d.ratingCount} votes` : 'votes ?';
  return `${String(i + 1).padStart(2)}. ${m.title} — ${d?.rating ?? m.rating ?? '?'} (${votes}) [${(d?.genres ?? []).slice(0, 7).join(', ')}]`;
}

async function show(title: string, items: MangaCard[]) {
  console.log(`\n### ${title}`);
  for (const [i, m] of items.entries()) console.log(await line(m, i));
  const rated = (await Promise.all(items.map((m) => detail(m.slug).catch(() => null)))).map((d) => d?.rating).filter((r): r is number => r != null);
  console.log(`   mean site rating ${(rated.reduce((a, b) => a + b, 0) / Math.max(1, rated.length)).toFixed(2)} over ${rated.length} rated series`);
}

const N = 12;
const SERIES = ['solo-leveling-mg1', 'return-of-the-mad-demon-mg1', 'eternally-regressing-knight', 'the-remarkable-revenge-of-a-vindictive-villainess', 'one-piece'];
const LIBRARY: Reader[] = [
  { slug: 'solo-leveling-mg1', bookmarked: true, read: 120, stars: 5 },
  { slug: 'return-of-the-mount-hua-sect-mg1', bookmarked: true, read: 60 },
  { slug: 'eternally-regressing-knight', bookmarked: true, read: 30 },
  { slug: 'return-of-the-mad-demon-mg1', bookmarked: false, read: 45 },
  { slug: 'the-regressed-mercenarys-machinations', bookmarked: true, read: 10 },
  { slug: 'the-remarkable-revenge-of-a-vindictive-villainess', bookmarked: false, read: 3, stars: 2 },
];

for (const slug of SERIES) {
  const d = await detail(slug).catch((e) => void console.log(`\n## ${slug}: ${e}`));
  if (!d) continue;
  console.log(`\n## Similar to ${d.title} — ${d.rating} (${d.ratingCount} votes) [${d.genres.join(', ')}]`);
  await show('Before', await oldSimilar(d, N));
  const [title, ...alt] = seedNames(d.title, d.altTitle);
  await show('After', await engine.similar(context(), { slug, id: d.id, title, alt, genres: d.genres }, N));
}

console.log(`\n## For you — library: ${LIBRARY.map((r) => `${r.slug}${r.stars ? ` (${r.stars}★)` : ''}`).join(', ')}`);
await show('Before', await oldForYou(LIBRARY, N));
const entries = await Promise.all(
  LIBRARY.map(async (r) => {
    const d = await detail(r.slug);
    const [title, ...alt] = seedNames(d.title, d.altTitle);
    return { ...r, title, alt, genres: d.genres };
  }),
);
const ctx = context();
await show('After', await engine.forYou(ctx, entries, new Set(LIBRARY.map((r) => r.slug)), N));
console.log(`\nBased on: ${engine.topTastes(engine.taste(ctx, entries), 5).join(' · ')}`);
console.log(`\n${requests} requests sent (the rest came from ${DIR}); external sources ${useExternal ? 'on' : 'off'}.`);
