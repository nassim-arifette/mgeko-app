/**
 * Compares the recommendations of the current engine with the ranking it replaced, on live data from the site and AniList.
 * Run: npx vite-node scripts/recommend-eval.ts [--no-external]
 * --holdout [--grid]: hides a fifth of three sample libraries in turn and counts the hidden series "For you" finds
 *   again, before and now (with --grid, for many sizes of the AniList lookup).
 * --similar: counts how many series of the same sample library each "Similar" list contains.
 * --coverage: how many AniList recommendations can be found on the site.
 * --positions: rating, votes and views of the series shown, by position.
 * Responses are kept in .cache/recommend-eval/ so a second run asks nothing again; delete the folder for fresh data.
 */
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { JSDOM } from 'jsdom';

(globalThis as { DOMParser?: unknown }).DOMParser = new JSDOM('').window.DOMParser;

const { browseQuery, parseBrowse, parseManga, parseRecommendations, parseSuggest, GENRES } = await import('../src/api');
const { buildQuery, parseLookup, seedNames } = await import('../src/recommend/anilist');
const engine = await import('../src/recommend/engine');
const { weightedRating } = await import('../src/recommend/score');
const { pickSuggestion } = engine;
type MangaCard = import('../src/api').MangaCard;
type Memory = import('../src/recommend/engine').Memory;
type Context = import('../src/recommend/engine').Context;
type External = import('../src/recommend/anilist').External;
type SeedRef = import('../src/recommend/anilist').SeedRef;

const SITE = 'https://www.mgeko.cc';
const UA = 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Mobile Safari/537.36';
const DIR = '.cache/recommend-eval';
let externalOn = !process.argv.includes('--no-external');
let externalFailures = 0;
let lastExternal = 0;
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

/** AniList allows about 30 requests a minute; waits and retries when it refuses. */
async function anilistOne(seed: SeedRef): Promise<(External | null)[]> {
  const body = JSON.stringify(buildQuery([seed]));
  const text = await cached('anilist ' + body, async () => {
    for (let attempt = 0; ; attempt++) {
      await new Promise((ok) => setTimeout(ok, Math.max(0, lastExternal + 2200 - Date.now())));
      lastExternal = Date.now();
      const r = await fetch('https://graphql.anilist.co', { method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'application/json' }, body });
      if (r.ok) return r.text();
      if (r.status !== 429 || attempt > 5) {
        externalFailures++;
        throw new Error(`AniList HTTP ${r.status}`);
      }
      const reset = Number(r.headers.get('x-ratelimit-reset')) * 1000 || Date.now() + 30_000;
      await new Promise((ok) => setTimeout(ok, Math.max(1000, reset - Date.now() + 500)));
    }
  });
  return parseLookup([seed], JSON.parse(text).data);
}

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

let calls = 0;

function context(): Context {
  const count = <T>(p: Promise<T>) => (calls++, p);
  return {
    safe: true,
    memory: memory(),
    sources: {
      browse: (f, sort) => count(browse(f, sort)),
      suggest: async (term) => parseSuggest(await count(site(`/autocomplete?term=${encodeURIComponent(term)}`))),
      detail: async (slug) => {
        const d = await count(detail(slug));
        return { title: d.title, cover: d.cover, genres: d.genres, rating: d.rating ?? undefined, votes: d.ratingCount ?? undefined };
      },
      sitePicks: picks,
      external: async (seeds) => {
        if (!externalOn) throw new Error('external sources disabled');
        // One cached request per series, so every setting compared below sees the same AniList data.
        const found: (External | null)[] = [];
        for (const seed of seeds) found.push((await anilistOne(seed))[0]);
        return found;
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

async function report() {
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
  console.log(`\nExternal sources ${externalOn ? 'on' : 'off'}.`);
}

// ---- Hold-out check: hide part of a library and count how many hidden series "For you" finds again ------------------

const PERSONAS: Record<string, string[]> = {
  'action / system / regression': [
    'Solo Leveling',
    "Omniscient Reader's Viewpoint",
    'The Beginning After The End',
    'Ranker Who Lives A Second Time',
    'SSS-Class Suicide Hunter',
    'Tower Of God',
    'Overgeared',
    'Solo Max-Level Newbie',
    'Leveling With The Gods',
    'The Tutorial Is Too Hard',
    'Return of the Disaster-Class Hero',
    "The Player That Can't Level Up",
    'Pick Me Up',
    'The Max Level Hero Has Returned',
    "A Returner's Magic Should Be Special",
    'Eleceed',
    'Tomb Raider King',
    'The World After the Fall',
    'Kill the Hero',
    "Swordmaster's Youngest Son",
    'Damn Reincarnation',
    'Mercenary Enrollment',
    'Dungeon Reset',
    'The Great Mage Returns After 4000 Years',
    'Eternally Regressing Knight',
  ],
  murim: [
    'Return of the Mount Hua Sect',
    'Nano Machine',
    'Legend of the Northern Blade',
    'Return of the Mad Demon',
    'Murim Login',
    'Chronicles of Heavenly Demon',
    'The Breaker',
    'Peerless Dad',
    'Volcanic Age',
    'Absolute Regression',
    'Lightning Degree',
    "Doctor's Rebirth",
    'Path of the Shaman',
    'Myst, Might, Mayhem',
    'Heavenly Inquisition Sword',
    'Reaper of the Drifting Moon',
    'Records of the Swordsman Scholar',
    'Fist Demon of Mount Hua',
    'Murim Psychopath',
    "The Heavenly Demon Can't Live a Normal Life",
    'Surviving as a Genius on Borrowed Time',
    'Reincarnation of the Fist King',
    'Chronicles of the Demon Faction',
    "Heavenly Grand Archive's Young Master",
    'Sword Fanatic Wanders Through The Night',
  ],
  'romance fantasy': [
    'Who Made Me a Princess',
    'The Villainess Turns the Hourglass',
    'Death Is The Only Ending For The Villainess',
    'Lady Baby',
    'I Shall Master This Family',
    "The Reason Why Raeliana Ended up at the Duke's Mansion",
    "Father, I Don't Want This Marriage",
    'Your Throne',
    'The Abandoned Empress',
    "The Way to Protect the Female Lead's Older Brother",
    'Under the Oak Tree',
    'The Princess Imprints a Traitor',
    'The Lady and the Beast',
    'Of all things, I Became a Crow',
    "I'll Be the Matriarch in This Life",
    'How to Get My Husband on My Side',
    'The Crown Princess Audition',
    'My In-laws are Obsessed With Me',
    'Marriage of Convenience',
    'The Remarkable Revenge of a Vindictive Villainess',
  ],
};
const FOLDS = 5;
const DEPTH = 30;
const norm = (s: string) =>
  s
    .toLowerCase()
    .replace(/\(.*?\)/g, '')
    .replace(/[^a-z0-9]+/g, '');

async function resolve(title: string): Promise<string | null> {
  const found = parseSuggest(await site(`/autocomplete?term=${encodeURIComponent(title)}`).catch(() => ''));
  return found.find((m) => norm(m.title) === norm(title))?.slug ?? null;
}

async function holdout() {
  type Limits = typeof engine.LIMITS;
  type Weights = typeof engine.WEIGHTS;
  const base = { limits: { ...engine.LIMITS }, weights: { ...engine.WEIGHTS } };
  type Config = { name: string; external: boolean; limits?: Partial<Limits>; weights?: Partial<Weights> };
  const configs: Config[] = [
    { name: 'AniList off', external: false },
    { name: 'before', external: true, limits: { seeds: 6, recsPerSeed: 3, externalRecs: 12, namesTried: 1 }, weights: { forYouExternal: 0.6 } },
    { name: 'now', external: true },
  ];
  if (process.argv.includes('--grid'))
    for (const seeds of [12, 20])
      for (const recsPerSeed of [3, 5, 8])
        for (const externalRecs of [12, 20, 30])
          for (const forYouExternal of [0.6, 1, 1.5, 2])
            configs.push({
              name: `${seeds} series, ${recsPerSeed}/series, ${externalRecs} picks, w ${forYouExternal}`,
              external: true,
              limits: { seeds, recsPerSeed, externalRecs },
              weights: { forYouExternal },
            });
  const sum = new Map(configs.map((c) => [c.name, { hit12: 0, hitDeep: 0, hidden: 0, stars: 0, lists: 0, failed: 0, calls: 0 }]));
  for (const [persona, titles] of Object.entries(PERSONAS)) {
    const slugs = (await Promise.all(titles.map(resolve))).filter((s): s is string => !!s);
    const library = (
      await Promise.all(
        [...new Set(slugs)].map(async (slug) => {
          const d = await detail(slug).catch(() => null);
          if (!d) return null;
          const [title, ...alt] = seedNames(d.title, d.altTitle);
          return { slug, title, alt, genres: d.genres, bookmarked: true, read: 30 };
        }),
      )
    ).filter((e) => e !== null);
    console.log(`\n## ${persona}: ${library.length} of ${titles.length} titles found on the site`);
    for (const c of configs) {
      const total = sum.get(c.name)!;
      let hit12 = 0,
        hitDeep = 0;
      for (let fold = 0; fold < FOLDS; fold++) {
        const hidden = new Set(library.filter((_, i) => i % FOLDS === fold).map((e) => e.slug));
        const known = library.filter((e) => !hidden.has(e.slug));
        Object.assign(engine.LIMITS, base.limits, c.limits);
        Object.assign(engine.WEIGHTS, base.weights, c.weights);
        externalOn = c.external;
        const before = externalFailures;
        calls = 0;
        const list = await engine.forYou(context(), known, new Set(known.map((e) => e.slug)), DEPTH);
        total.failed += externalFailures - before;
        total.calls += calls;
        hit12 += list.slice(0, N).filter((m) => hidden.has(m.slug)).length;
        hitDeep += list.filter((m) => hidden.has(m.slug)).length;
        total.hidden += hidden.size;
        const top = list.slice(0, N).filter((m) => m.rating);
        total.stars += top.reduce((a, m) => a + m.rating!, 0) / Math.max(1, top.length);
        total.lists++;
      }
      total.hit12 += hit12;
      total.hitDeep += hitDeep;
      console.log(`   ${c.name.padEnd(20)} hidden series found in the top ${N}: ${String(hit12).padStart(2)}, in the top ${DEPTH}: ${String(hitDeep).padStart(2)}`);
    }
  }
  console.log(
    `\n## All libraries\n| AniList lookup | Found in top ${N} | Found in top ${DEPTH} | Hidden | Mean rating of the top ${N} | Site requests per list, cold cache |\n| --- | --- | --- | --- | --- | --- |`,
  );
  const ranked = [...sum].sort(
    ([a, x], [b, y]) =>
      +(b === configs[0].name || b === configs[1].name || b === configs[2].name) - +(a === configs[0].name || a === configs[1].name || a === configs[2].name) ||
      y.hit12 - x.hit12 ||
      y.hitDeep - x.hitDeep ||
      y.stars - x.stars,
  );
  for (const [name, t] of ranked)
    console.log(
      `| ${name} | ${t.hit12} | ${t.hitDeep} | ${t.hidden} | ${(t.stars / t.lists).toFixed(2)} | ${Math.round(t.calls / t.lists)}${t.failed ? ` (${t.failed} AniList failures)` : ''} |`,
    );
}

/** How many AniList recommendations of the sample libraries can be found on the site, and which cannot. */
async function coverage() {
  let total = 0,
    ok = 0;
  for (const titles of Object.values(PERSONAS))
    for (const t of titles) {
      const slug = await resolve(t);
      if (!slug) continue;
      const d = await detail(slug);
      const [title, ...alt] = seedNames(d.title, d.altTitle);
      const [ext] = await anilistOne({ slug, title, alt });
      for (const rec of [...(ext?.recs ?? [])].sort((a, b) => b.votes - a.votes).slice(0, 5)) {
        total++;
        const found = pickSuggestion(rec.names, parseSuggest(await site(`/autocomplete?term=${encodeURIComponent(rec.names[0])}`).catch(() => '')));
        if (found) ok++;
        else {
          const tries = await Promise.all(
            rec.names.slice(1, 3).map(async (n) => pickSuggestion(rec.names, parseSuggest(await site(`/autocomplete?term=${encodeURIComponent(n)}`).catch(() => '')))?.title),
          );
          console.log(`  miss: ${rec.names.join(' | ')} -> other names: ${tries.map((x) => x ?? '-').join(', ')}`);
        }
      }
    }
  console.log(`\n${ok} of ${total} AniList recommendations found on the site`);
}

/** "Similar" of each series of a sample library: how many of the other series of that library it lists. */
async function similarCheck() {
  const configs = [
    { name: 'AniList off', external: false, limits: {} },
    { name: 'before', external: true, limits: { externalRecs: 12, namesTried: 1 } },
    { name: 'now', external: true, limits: {} },
  ];
  const base = { ...engine.LIMITS };
  const total = new Map(configs.map((c) => [c.name, { hits: 0, lists: 0, stars: 0 }]));
  for (const titles of Object.values(PERSONAS)) {
    const slugs = [...new Set((await Promise.all(titles.map(resolve))).filter((s): s is string => !!s))];
    for (const slug of slugs) {
      const d = await detail(slug);
      const [title, ...alt] = seedNames(d.title, d.altTitle);
      for (const c of configs) {
        Object.assign(engine.LIMITS, base, c.limits);
        externalOn = c.external;
        // As many as the app shows, so the last places kept for discoveries stay out of the top 12.
        const list = (await engine.similar(context(), { slug, id: d.id, title, alt, genres: d.genres }, SHOWN)).slice(0, N);
        const t = total.get(c.name)!;
        t.hits += list.filter((m) => m.slug !== slug && slugs.includes(m.slug)).length;
        t.lists++;
        const rated = list.filter((m) => m.rating);
        t.stars += rated.reduce((a, m) => a + m.rating!, 0) / Math.max(1, rated.length);
      }
    }
  }
  console.log(`\n| Similar | Series of the same library in the top ${N} | Lists | Mean rating |\n| --- | --- | --- | --- |`);
  for (const [name, t] of total) console.log(`| ${name} | ${t.hits} | ${t.lists} | ${(t.stars / t.lists).toFixed(2)} |`);
}

/** Rating, votes and views by position in the 18 series the app shows, for "For you" of each sample library and "Similar" of its series. */
async function positions() {
  const buckets = [
    [0, 6],
    [6, 12],
    [12, 18],
  ];
  const rows = new Map<string, { rating: number[]; votes: number[]; views: number[]; picked: number }[]>();
  const add = async (kind: string, list: MangaCard[]) => {
    const r = rows.get(kind) ?? buckets.map(() => ({ rating: [] as number[], votes: [] as number[], views: [] as number[], picked: 0 }));
    rows.set(kind, r);
    for (const [i, m] of list.slice(0, SHOWN).entries()) {
      const b = r[buckets.findIndex(([a, z]) => i >= a && i < z)];
      const d = await detail(m.slug).catch(() => null);
      if (d?.rating != null) b.rating.push(weightedRating({ rating: d.rating, votes: d.ratingCount ?? undefined, views: m.popularity }));
      if (d?.ratingCount != null) b.votes.push(d.ratingCount);
      if (m.popularity != null) b.views.push(m.popularity);
    }
  };
  const median = (xs: number[]) => (xs.length ? [...xs].sort((a, b) => a - b)[Math.floor(xs.length / 2)] : NaN);
  const mean = (xs: number[]) => xs.reduce((a, b) => a + b, 0) / Math.max(1, xs.length);
  for (const titles of Object.values(PERSONAS)) {
    const slugs = [...new Set((await Promise.all(titles.map(resolve))).filter((s): s is string => !!s))];
    const library = await Promise.all(
      slugs.map(async (slug) => {
        const d = await detail(slug);
        const [title, ...alt] = seedNames(d.title, d.altTitle);
        return { slug, title, alt, genres: d.genres, id: d.id, bookmarked: true, read: 30 };
      }),
    );
    const mine = await engine.forYou(context(), library, new Set(slugs), SHOWN);
    await add('For you', mine);
    for (const [i, m] of mine.entries()) {
      const d = await detail(m.slug).catch(() => null);
      console.log(`${i + 1}. ${m.title} (${d?.rating ?? '?'}, ${d?.ratingCount ?? '?'} votes, ${m.popularity ? `${Math.round(m.popularity / 1000)}k views` : '? views'})`);
    }
    console.log('');
    for (const e of library.slice(0, 8)) await add('Similar', await engine.similar(context(), e, SHOWN));
  }
  console.log(`\n| List | Positions | Mean rating weighted by votes | Median votes | Median all-time views | Weighted 4.4+ |\n| --- | --- | --- | --- | --- | --- |`);
  for (const [kind, r] of rows)
    r.forEach((b, i) =>
      console.log(
        `| ${kind} | ${buckets[i][0] + 1}-${buckets[i][1]} | ${mean(b.rating).toFixed(2)} | ${median(b.votes)} | ${b.views.length ? median(b.views).toLocaleString('en') : '?'} (${b.views.length} known) | ${b.rating.filter((x) => x >= 4.4).length} of ${b.rating.length} |`,
      ),
    );
}

/** Series the app shows in a list. */
const SHOWN = 18;

const mode = process.argv.find((a) => ['--holdout', '--coverage', '--similar', '--positions'].includes(a));
await (mode === '--holdout' ? holdout() : mode === '--coverage' ? coverage() : mode === '--similar' ? similarCheck() : mode === '--positions' ? positions() : report());
console.log(`\n${requests} requests sent (the rest came from ${DIR}).`);
