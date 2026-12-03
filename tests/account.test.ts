import { describe, expect, it, vi } from 'vitest';

vi.mock('../src/http', () => ({
  SITE: 'https://www.mgeko.cc',
  getDoc: vi.fn(),
  getJSON: vi.fn(),
  getText: vi.fn(),
  post: vi.fn(),
  upload: vi.fn(),
  invalidate: vi.fn(),
}));

import { getJSON, getText } from '../src/http';
import { parseBookmarksPage, parseProfile, remoteBookmarks, session } from '../src/api/account';

// No account was available to record these pages: the markup below is hand-written from the selectors the app relies on.
const LOGIN_PAGE = '<form><input name="user"><input name="pass" type="password"></form>';
const bookmarkPage = (slugs: string[], pages: number) => `
  <ul id="_libnovels">${slugs
    .map(
      (s) => `<li class="novel-item"><a href="/manga/${s}/" title="Title ${s}"><img src="/static/placeholder.png" data-src="/media/manga_covers/${s}.jpg"></a>
      <a href="/manga/${s}/">Continue</a></li>`,
    )
    .join('')}</ul>
  <a href="/manga/not-a-bookmark/" title="Recommended">Recommended</a>
  <ul class="pagination">${Array.from({ length: pages }, (_, i) => `<li><a href="?page=${i + 1}">${i + 1}</a></li>`).join('')}</ul>`;

describe('parseBookmarksPage', () => {
  it('lists each bookmarked series once, with the last page number', () => {
    expect(parseBookmarksPage(bookmarkPage(['abcd-one', 'two'], 3))).toEqual({
      items: [
        { slug: 'abcd-one', title: 'Title abcd-one', cover: 'https://imgsrv5.com/avatar/288x412/media/manga_covers/abcd-one.jpg' },
        { slug: 'two', title: 'Title two', cover: 'https://imgsrv5.com/avatar/288x412/media/manga_covers/two.jpg' },
      ],
      lastPage: 3,
    });
  });

  it('rejects the sign-in page', () => {
    expect(() => parseBookmarksPage(LOGIN_PAGE)).toThrow('Not signed in');
  });
});

describe('remoteBookmarks', () => {
  it('walks every page', async () => {
    vi.mocked(getText)
      .mockReset()
      .mockImplementation(async (path) => bookmarkPage(path.endsWith('page=1') ? ['a', 'b'] : ['b', 'c'], 2));
    expect((await remoteBookmarks()).map((m) => m.slug)).toEqual(['a', 'b', 'c']);
    expect(vi.mocked(getText).mock.calls.map((c) => c[0])).toEqual(['/portal/bookmark/?page=1', '/portal/bookmark/?page=2']);
  });
});

describe('parseProfile', () => {
  it('reads the email, comment name and avatar', () => {
    const html = `<script>const user = { email: 'me@example.com' };</script>
      <input id="commentorNameInput" value="Reader"><img id="preview" src="/media/avatars/me.png">`;
    expect(parseProfile(html)).toEqual({ email: 'me@example.com', commentName: 'Reader', avatar: 'https://imgsrv5.com/media/avatars/me.png' });
  });

  it('has no comment name before the first comment', () => {
    expect(parseProfile('<p>settings</p>')).toEqual({ email: '', commentName: null, avatar: '' });
  });

  it('rejects the sign-in page', () => {
    expect(() => parseProfile(LOGIN_PAGE)).toThrow('Not signed in');
  });
});

describe('session', () => {
  it('reads /usercheck/ and treats a failure as signed out', async () => {
    vi.mocked(getJSON).mockResolvedValueOnce({ logged_in: true, user: 'me' });
    expect(await session()).toEqual({ loggedIn: true, user: 'me' });
    vi.mocked(getJSON).mockResolvedValueOnce({ logged_in: false, user: '' });
    expect(await session()).toEqual({ loggedIn: false, user: null });
    vi.mocked(getJSON).mockRejectedValueOnce(new Error('offline'));
    expect(await session()).toEqual({ loggedIn: false, user: null });
  });
});
