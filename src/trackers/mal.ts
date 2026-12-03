import { check, form, request, state, update, TrackerError, type Account, type Match, type Tracker } from './core';

const API = 'https://api.myanimelist.net/v2';
const OAUTH = 'https://myanimelist.net/v1/oauth2';
export const MAL_REDIRECT = 'mgeko://mal';

/** MyAnimeList only supports the "plain" PKCE method: the challenge is the verifier itself. */
export function authorizeUrl(clientId: string, verifier: string, stateId: string): string {
  return `${OAUTH}/authorize?${form({ response_type: 'code', client_id: clientId, code_challenge: verifier, code_challenge_method: 'plain', state: stateId, redirect_uri: MAL_REDIRECT })}`;
}

interface Token {
  access_token: string;
  refresh_token: string;
  expires_in: number;
}

async function token(params: Record<string, string>): Promise<Pick<Account, 'token' | 'refresh' | 'expires'>> {
  const r = check(await request(`${OAUTH}/token`, { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body: form(params) }), 'MyAnimeList');
  const t = r.data as Token;
  return { token: t.access_token, refresh: t.refresh_token, expires: Date.now() + t.expires_in * 1000 };
}

/** Second half of the sign-in: exchanges the code received on `mgeko://mal` for tokens. */
export async function malLogin(clientId: string, code: string, verifier: string): Promise<Account> {
  const t = await token({ client_id: clientId, grant_type: 'authorization_code', code, code_verifier: verifier, redirect_uri: MAL_REDIRECT });
  const r = check(await request(`${API}/users/@me`, { headers: { Authorization: `Bearer ${t.token}` } }), 'MyAnimeList');
  return { ...t, user: r.data.name, userId: String(r.data.id) };
}

async function headers(): Promise<Record<string, string>> {
  let a = state().accounts.mal;
  const clientId = state().clientIds.mal;
  if (!a) throw new TrackerError('MyAnimeList: not connected', 401);
  if (a.refresh && clientId && a.expires && a.expires - Date.now() < 86_400_000) {
    const t = await token({ client_id: clientId, grant_type: 'refresh_token', refresh_token: a.refresh });
    update((s) => (s.accounts.mal = { ...a!, ...t }));
    a = state().accounts.mal!;
  }
  return { Authorization: `Bearer ${a.token}` };
}

interface Node {
  id: number;
  title: string;
  alternative_titles?: { synonyms?: string[]; en?: string; ja?: string };
  num_chapters?: number;
  media_type?: string;
  start_date?: string;
  my_list_status?: { status?: string; num_chapters_read?: number };
}

export function toMatch(n: Node): Match {
  const t = n.alternative_titles ?? {};
  return {
    id: String(n.id),
    title: n.title,
    alt: [t.en, t.ja, ...(t.synonyms ?? [])].filter((x): x is string => !!x),
    chapters: n.num_chapters || undefined,
    year: n.start_date ? Number(n.start_date.slice(0, 4)) : undefined,
    type: n.media_type,
  };
}

export const mal: Tracker = {
  id: 'mal',
  name: 'MyAnimeList',
  url: (id) => `https://myanimelist.net/manga/${id}`,
  async search(q) {
    // The API rejects queries shorter than 3 or longer than 64 characters.
    const query = q.trim().slice(0, 64);
    if (query.length < 3) return [];
    const r = check(
      await request(`${API}/manga?${form({ q: query, limit: '10', nsfw: 'true', fields: 'alternative_titles,num_chapters,media_type,start_date' })}`, { headers: await headers() }),
      'MyAnimeList',
    );
    return (r.data.data as { node: Node }[]).map((x) => toMatch(x.node));
  },
  async entry(id) {
    const r = check(await request(`${API}/manga/${id}?fields=my_list_status`, { headers: await headers() }), 'MyAnimeList');
    const s = (r.data as Node).my_list_status;
    return s ? { entryId: id, progress: s.num_chapters_read ?? 0, status: s.status } : { progress: 0 };
  },
  async save(id, progress, current) {
    const keep = current.status === 'completed' || current.status === 'reading';
    const body = form({ num_chapters_read: String(progress), ...(keep ? {} : { status: 'reading' }) });
    check(
      await request(`${API}/manga/${id}/my_list_status`, { method: 'PUT', headers: { ...(await headers()), 'Content-Type': 'application/x-www-form-urlencoded' }, body }),
      'MyAnimeList',
    );
  },
};
