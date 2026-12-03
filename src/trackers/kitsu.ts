import { check, form, request, state, update, TrackerError, type Account, type Match, type Tracker } from './core';

const BASE = 'https://kitsu.io/api';
// Kitsu's public client for third-party apps, from its API documentation.
const CLIENT_ID = 'dd031b32d2f56c990b1425efe6c42ad847e7fe3ab46bf1299f05ecd856bdb7dd';
const CLIENT_SECRET = '54d7307928f63414defd96399fc31ba847961ceaecef3a5fd93144e960c0e151';
const JSON_API = 'application/vnd.api+json';

interface Token {
  access_token: string;
  refresh_token: string;
  expires_in: number;
  created_at: number;
}

async function token(params: Record<string, string>): Promise<Pick<Account, 'token' | 'refresh' | 'expires'>> {
  const r = await request(`${BASE}/oauth/token`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: form({ ...params, client_id: CLIENT_ID, client_secret: CLIENT_SECRET }),
  });
  if (r.status === 400 || r.status === 401) throw new TrackerError('Kitsu: wrong email or password', 401);
  check(r, 'Kitsu');
  const t = r.data as Token;
  return { token: t.access_token, refresh: t.refresh_token, expires: Date.now() + t.expires_in * 1000 };
}

/** Signs in with the Kitsu email (or profile name) and password; the password is not kept. */
export async function kitsuLogin(username: string, password: string): Promise<Account> {
  const t = await token({ grant_type: 'password', username, password });
  const r = check(await request(`${BASE}/edge/users?filter[self]=true&fields[users]=name`, { headers: { Accept: JSON_API, Authorization: `Bearer ${t.token}` } }), 'Kitsu');
  const u = r.data?.data?.[0];
  if (!u) throw new TrackerError('Kitsu: account not found');
  return { ...t, user: u.attributes.name, userId: String(u.id) };
}

async function headers(): Promise<Record<string, string>> {
  let a = state().accounts.kitsu;
  if (!a) throw new TrackerError('Kitsu: not connected', 401);
  if (a.refresh && a.expires && a.expires - Date.now() < 86_400_000) {
    const t = await token({ grant_type: 'refresh_token', refresh_token: a.refresh });
    update((s) => (s.accounts.kitsu = { ...a!, ...t }));
    a = state().accounts.kitsu!;
  }
  return { Accept: JSON_API, 'Content-Type': JSON_API, Authorization: `Bearer ${a.token}` };
}

interface Manga {
  id: string;
  attributes: { canonicalTitle?: string; titles?: Record<string, string>; abbreviatedTitles?: string[]; chapterCount?: number; subtype?: string; startDate?: string };
}

export function toMatch(m: Manga): Match {
  const a = m.attributes;
  const alt = [...Object.values(a.titles ?? {}), ...(a.abbreviatedTitles ?? [])].filter((t) => !!t && t !== a.canonicalTitle);
  return {
    id: String(m.id),
    title: a.canonicalTitle ?? String(m.id),
    alt: [...new Set(alt)],
    chapters: a.chapterCount ?? undefined,
    year: a.startDate ? Number(a.startDate.slice(0, 4)) : undefined,
    type: a.subtype,
  };
}

export const kitsu: Tracker = {
  id: 'kitsu',
  name: 'Kitsu',
  url: (id) => `https://kitsu.app/manga/${id}`,
  async search(q) {
    const r = check(
      await request(
        `${BASE}/edge/manga?filter[text]=${encodeURIComponent(q)}&page[limit]=10&fields[manga]=canonicalTitle,titles,abbreviatedTitles,chapterCount,subtype,startDate`,
        { headers: { Accept: JSON_API } },
      ),
      'Kitsu',
    );
    return (r.data.data as Manga[]).map(toMatch);
  },
  async entry(id) {
    const user = state().accounts.kitsu?.userId;
    const r = check(
      await request(`${BASE}/edge/library-entries?filter[userId]=${user}&filter[mangaId]=${id}&fields[libraryEntries]=progress,status`, { headers: await headers() }),
      'Kitsu',
    );
    const e = r.data.data?.[0];
    return e ? { entryId: String(e.id), progress: e.attributes.progress ?? 0, status: e.attributes.status } : { progress: 0 };
  },
  async save(id, progress, current) {
    const keep = current.status === 'completed' || current.status === 'current';
    const attributes = { progress, ...(keep ? {} : { status: 'current' }) };
    if (current.entryId) {
      check(
        await request(`${BASE}/edge/library-entries/${current.entryId}`, {
          method: 'PATCH',
          headers: await headers(),
          body: JSON.stringify({ data: { type: 'libraryEntries', id: current.entryId, attributes } }),
        }),
        'Kitsu',
      );
      return;
    }
    const relationships = { user: { data: { type: 'users', id: state().accounts.kitsu!.userId } }, manga: { data: { type: 'manga', id } } };
    check(
      await request(`${BASE}/edge/library-entries`, {
        method: 'POST',
        headers: await headers(),
        body: JSON.stringify({ data: { type: 'libraryEntries', attributes, relationships } }),
      }),
      'Kitsu',
    );
  },
};
