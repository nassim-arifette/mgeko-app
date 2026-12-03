import { remoteBookmarks, toggleViewed, viewedState, type MangaDetail } from './api';
import { currentSession } from './account';
import { invalidate } from './http';
import * as store from './store';

/** Above this many chapters, markers are sent in the background at a slower pace. */
const BULK = 80;
const PENDING = 'mg.pendingViewed';

type Pending = Record<string, Record<string, boolean>>;
const pending = (): Pending => {
  try {
    return JSON.parse(localStorage.getItem(PENDING) || '{}') as Pending;
  } catch {
    return {};
  }
};
const savePending = (p: Pending) => localStorage.setItem(PENDING, JSON.stringify(p));
function queue(slug: string, ids: string[], read: boolean) {
  const p = pending();
  p[slug] = { ...(p[slug] ?? {}) };
  for (const id of ids) p[slug][id] = read;
  savePending(p);
}

/**
 * Mirrors the account's "viewed" markers locally: when signed in the site is the reference,
 * except for changes made in the app that are still waiting to be sent.
 */
export function pullViewed(d: MangaDetail) {
  if (!currentSession().loggedIn) return;
  const wait = pending()[d.slug] ?? {};
  const local = store.readSet(d.slug);
  const known = d.chapters.filter((c) => c.viewed !== undefined && !(c.id in wait));
  const add = known.filter((c) => c.viewed && !local.has(c.id)).map((c) => c.id);
  const remove = known.filter((c) => !c.viewed && local.has(c.id)).map((c) => c.id);
  if (add.length) store.setRead(d.slug, add, true);
  if (remove.length) store.setRead(d.slug, remove, false);
}

/** Sets the account markers (the site only has a toggle, so the current state is fetched first). */
async function push(slug: string, ids: string[], read: boolean): Promise<number> {
  const remote = await viewedState(slug);
  const todo = ids.map((id) => remote.get(id)).filter((r): r is { num: number; viewed: boolean } => !!r && r.viewed !== read);
  const slow = todo.length > BULK;
  let i = 0;
  let failed = 0;
  const worker = async () => {
    while (i < todo.length) {
      const t = todo[i++];
      try {
        if ((await toggleViewed(t.num)) !== read) await toggleViewed(t.num);
      } catch {
        failed++;
      }
      if (slow) await new Promise((r) => setTimeout(r, 250));
    }
  };
  await Promise.all([worker(), worker()]);
  // The cached series pages still show the old markers.
  if (todo.length) invalidate(`/manga/${slug}/`);
  return failed;
}

/** Sets the account marker without touching local state (e.g. undo the "viewed" a download causes). */
export async function setRemoteViewed(slug: string, ids: string[], read: boolean) {
  if (!currentSession().loggedIn || !ids.length) return;
  await push(slug, ids, read).catch(() => queue(slug, ids, read));
}

/**
 * Sets the read state locally and on the account. Offline or failed changes are queued and sent later.
 * Returns a note for the user when the account could not be updated right away.
 */
export async function markRead(slug: string, ids: string[], read: boolean): Promise<string | null> {
  store.setRead(slug, ids, read);
  if (!currentSession().loggedIn) return null;
  if (!navigator.onLine) {
    queue(slug, ids, read);
    return null;
  }
  if (ids.length > BULK) {
    queue(slug, ids, read);
    void flushPending();
    return `Syncing ${ids.length} chapters to your account in the background.`;
  }
  try {
    const failed = await push(slug, ids, read);
    return failed ? `${failed} chapter${failed > 1 ? 's' : ''} could not be synced to your account.` : null;
  } catch {
    queue(slug, ids, read);
    return 'Saved on this device; it will sync to your account later.';
  }
}

let flushing = false;
/** Sends queued read/unread changes (made offline) to the account. */
export async function flushPending() {
  if (flushing || !currentSession().loggedIn || !navigator.onLine) return;
  flushing = true;
  try {
    for (const [slug, ids] of Object.entries(pending())) {
      for (const read of [true, false]) {
        const list = Object.keys(ids).filter((id) => ids[id] === read);
        if (!list.length) continue;
        try {
          if (await push(slug, list, read)) return;
          const p = pending();
          for (const id of list) if (p[slug]?.[id] === read) delete p[slug][id];
          if (p[slug] && !Object.keys(p[slug]).length) delete p[slug];
          savePending(p);
        } catch {
          return;
        }
      }
    }
  } finally {
    flushing = false;
  }
}

/** Makes the local library follow the account bookmarks: adds new ones, removes those deleted on the site. */
export async function syncBookmarks(): Promise<{ added: number; removed: number }> {
  if (!currentSession().loggedIn || !navigator.onLine) return { added: 0, removed: 0 };
  const remote = await remoteBookmarks();
  const slugs = new Set(remote.map((r) => r.slug));
  const lib = store.library();
  let added = 0;
  let removed = 0;
  for (const m of remote) {
    if (!lib[m.slug]) {
      store.addFavorite(m);
      added++;
    }
    store.markRemote(m.slug, true);
  }
  for (const e of Object.values(lib)) {
    if (e.remote && !slugs.has(e.slug)) {
      store.removeFavorite(e.slug);
      removed++;
    }
  }
  return { added, removed };
}
