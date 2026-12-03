import { logError } from '../log';
import { idbGet, idbWrite, KV, STORES } from '../storage';
import type { External } from './anilist';
import type { Memory, SeriesMeta } from './engine';

const DAY = 86_400_000;
/** How long each kind of answer is trusted. */
const TTL = { meta: 30 * DAY, external: 21 * DAY, unknownExternal: 7 * DAY, slug: 90 * DAY, noSlug: 14 * DAY };
const MAX = { meta: 700, external: 150, slugs: 700, totals: 300 };
const SAVE_DELAY = 1500;

interface Stamped<T> {
  at: number;
  v: T;
}

interface Data {
  meta: Record<string, Stamped<SeriesMeta>>;
  external: Record<string, Stamped<External | null>>;
  slugs: Record<string, Stamped<string | null>>;
  totals: Record<string, number>;
}

const empty = (): Data => ({ meta: {}, external: {}, slugs: {}, totals: {} });

/** Keeps the newest `max` entries of a map. */
function trim<T>(map: Record<string, Stamped<T>>, max: number) {
  const keys = Object.keys(map);
  if (keys.length <= max) return;
  keys.sort((a, b) => map[a].at - map[b].at);
  for (const k of keys.slice(0, keys.length - max)) delete map[k];
}

/**
 * What the recommendations learned about series (genres, votes, AniList entry, slug of an AniList series), kept in
 * IndexedDB so the same question is not asked twice. Without IndexedDB it lives for the session only.
 */
export class RecommendCache implements Memory {
  private data = empty();
  private loaded: Promise<void> | null = null;
  private timer: ReturnType<typeof setTimeout> | undefined;

  constructor(private readonly now: () => number = Date.now) {}

  ready(): Promise<void> {
    this.loaded ??= idbGet<Partial<Data>>(STORES.kv, KV.recommend)
      .then((d) => {
        if (d) this.data = { ...empty(), ...d };
      })
      .catch((e) => logError('recommend.cache load', e));
    return this.loaded;
  }

  private save() {
    if (this.timer) return;
    this.timer = setTimeout(() => {
      this.timer = undefined;
      trim(this.data.meta, MAX.meta);
      trim(this.data.external, MAX.external);
      trim(this.data.slugs, MAX.slugs);
      const totals = Object.keys(this.data.totals);
      for (const k of totals.slice(0, Math.max(0, totals.length - MAX.totals))) delete this.data.totals[k];
      idbWrite([{ store: STORES.kv, key: KV.recommend, value: this.data }]).catch((e) => logError('recommend.cache save', e));
    }, SAVE_DELAY);
  }

  private fresh<T>(e: Stamped<T> | undefined, ttl: number): e is Stamped<T> {
    return !!e && this.now() - e.at < ttl;
  }

  meta(slug: string): SeriesMeta | undefined {
    const e = this.data.meta[slug];
    return this.fresh(e, TTL.meta) ? e.v : undefined;
  }

  saveMeta(slug: string, m: SeriesMeta) {
    this.data.meta[slug] = { at: this.now(), v: m };
    this.save();
  }

  external(slug: string): External | null | undefined {
    const e = this.data.external[slug];
    return this.fresh(e, e?.v ? TTL.external : TTL.unknownExternal) ? e.v : undefined;
  }

  saveExternal(slug: string, e: External | null) {
    this.data.external[slug] = { at: this.now(), v: e };
    this.save();
  }

  slugOf(id: number): string | null | undefined {
    const e = this.data.slugs[id];
    return this.fresh(e, e?.v ? TTL.slug : TTL.noSlug) ? e.v : undefined;
  }

  saveSlugOf(id: number, slug: string | null) {
    this.data.slugs[id] = { at: this.now(), v: slug };
    this.save();
  }

  totals(): Record<string, number> {
    return this.data.totals;
  }

  saveTotal(feature: string, total: number) {
    if (this.data.totals[feature] === total) return;
    this.data.totals[feature] = total;
    this.save();
  }
}
