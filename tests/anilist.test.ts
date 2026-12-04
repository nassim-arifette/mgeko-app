import { describe, expect, it, vi } from 'vitest';

vi.mock('../src/trackers/core', async (actual) => ({ ...(await actual<typeof import('../src/trackers/core')>()), request: vi.fn() }));

const { request } = await import('../src/trackers/core');
const { BATCH, lookupExternal } = await import('../src/recommend/anilist');

const seeds = Array.from({ length: BATCH + 3 }, (_, i) => ({ slug: `s${i}`, title: `Series ${i}`, alt: [] }));
const media = (title: string) => ({ id: title.length, title: { english: title }, recommendations: { nodes: [] } });
const answer = (body: string) => {
  const { variables } = JSON.parse(body) as { variables: Record<string, string> };
  const data = Object.fromEntries(Object.entries(variables).map(([k, t]) => [`s${k.slice(1)}`, { media: [media(t)] }]));
  return { status: 200, data: { data } };
};

describe('lookupExternal', () => {
  it('splits the series into requests AniList accepts', async () => {
    vi.mocked(request).mockReset();
    vi.mocked(request).mockImplementation(async (_url, init) => answer(String(init?.body)) as never);
    const found = await lookupExternal(seeds);
    expect(vi.mocked(request)).toHaveBeenCalledTimes(2);
    expect(found.map((e) => e?.id)).toEqual(seeds.map((s) => s.title.length));
  });

  it('marks the series of a failed request as not answered, and throws when nothing answered', async () => {
    vi.mocked(request).mockReset();
    vi.mocked(request)
      .mockImplementationOnce(async () => ({ status: 429, data: null }) as never)
      .mockImplementationOnce(async (_url, init) => answer(String(init?.body)) as never);
    const found = await lookupExternal(seeds);
    expect(found.slice(0, BATCH).every((e) => e === undefined)).toBe(true);
    expect(found.slice(BATCH).every((e) => !!e)).toBe(true);

    vi.mocked(request).mockReset();
    vi.mocked(request).mockResolvedValue({ status: 429, data: null } as never);
    await expect(lookupExternal(seeds)).rejects.toThrow('429');
  });
});
