import { check, request, state, TrackerError, type Entry, type Match, type Tracker } from './core';

const API = 'https://graphql.anilist.co';

async function gql<T>(query: string, variables: Record<string, unknown>, auth = true): Promise<T> {
  const headers: Record<string, string> = { 'Content-Type': 'application/json', Accept: 'application/json' };
  const token = state().accounts.anilist?.token;
  if (auth && token) headers.Authorization = `Bearer ${token}`;
  const r = await request(API, { method: 'POST', headers, body: JSON.stringify({ query, variables }) });
  // "Not Found" is how AniList says a series is not on the list.
  if (r.status === 404 && r.data?.data) return r.data.data as T;
  check(r, 'AniList');
  if (r.data?.errors?.length) throw new TrackerError('AniList: ' + String(r.data.errors[0].message));
  return r.data.data as T;
}

interface Media {
  id: number;
  idMal?: number | null;
  title: { romaji?: string; english?: string; native?: string };
  synonyms?: string[];
  chapters?: number;
  format?: string;
  countryOfOrigin?: string;
  startDate?: { year?: number };
}

export function toMatch(m: Media): Match {
  const names = [m.title.english, m.title.romaji, m.title.native, ...(m.synonyms ?? [])].filter((x): x is string => !!x);
  return {
    id: String(m.id),
    title: names[0] ?? String(m.id),
    alt: names.slice(1),
    chapters: m.chapters ?? undefined,
    malId: m.idMal ? String(m.idMal) : undefined,
    year: m.startDate?.year ?? undefined,
    type: [m.format, m.countryOfOrigin].filter(Boolean).join(' · '),
  };
}

/** Name and id of the account a token belongs to. */
export async function viewer(token: string): Promise<{ user: string; userId: string }> {
  const r = await request(API, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json', Authorization: `Bearer ${token}` },
    body: JSON.stringify({ query: '{Viewer{id name}}' }),
  });
  check(r, 'AniList');
  return { user: r.data.data.Viewer.name, userId: String(r.data.data.Viewer.id) };
}

export const authorizeUrl = (clientId: string) => `https://anilist.co/api/v2/oauth/authorize?client_id=${encodeURIComponent(clientId)}&response_type=token`;

export const anilist: Tracker = {
  id: 'anilist',
  name: 'AniList',
  url: (id) => `https://anilist.co/manga/${id}`,
  async search(q) {
    const d = await gql<{ Page: { media: Media[] } }>(
      'query($s:String){Page(perPage:10){media(search:$s,type:MANGA){id idMal title{romaji english native} synonyms chapters format countryOfOrigin startDate{year}}}}',
      { s: q },
      false,
    );
    return d.Page.media.map(toMatch);
  },
  async entry(id) {
    const d = await gql<{ MediaList: { id: number; progress: number; status: string } | null }>('query($m:Int,$u:Int){MediaList(mediaId:$m,userId:$u){id progress status}}', {
      m: Number(id),
      u: Number(state().accounts.anilist?.userId),
    });
    return d.MediaList ? { entryId: String(d.MediaList.id), progress: d.MediaList.progress, status: d.MediaList.status } : { progress: 0 };
  },
  async save(id, progress, current: Entry) {
    const keep = current.status === 'COMPLETED' || current.status === 'REPEATING' || current.status === 'CURRENT';
    await gql('mutation($m:Int,$p:Int,$s:MediaListStatus){SaveMediaListEntry(mediaId:$m,progress:$p,status:$s){id}}', {
      m: Number(id),
      p: progress,
      ...(keep ? {} : { s: 'CURRENT' }),
    });
  },
};
