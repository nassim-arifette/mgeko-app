import { describe, expect, it, vi } from 'vitest';
import { fixtureJSON } from './fixture';

vi.mock('../src/http', () => ({ SITE: 'https://www.mgeko.cc', getJSON: vi.fn(), post: vi.fn() }));

import { getJSON } from '../src/http';
import {
  comments,
  parseComments,
  parseNotifications,
  parseReplies,
  reactionAfter,
  sanitizeHtml,
  toComment,
  type Comment,
  type CommentsResponse,
  type RawComment,
} from '../src/api/comments';

const raw = fixtureJSON<CommentsResponse>('comments.json');
const flat = (cs: Comment[]): Comment[] => cs.flatMap((c) => [c, ...flat(c.replies)]);

describe('parseComments', () => {
  const page = parseComments(raw);
  const all = flat(page.items);

  it('reads the pagination', () => {
    expect(page.page).toBe(1);
    expect(page.lastPage).toBe(9);
    expect(page.items).toHaveLength(20);
    expect(all).toHaveLength(54);
  });

  it('maps a comment and its inline replies', () => {
    const c = page.items[0];
    expect({ ...c, html: '', replies: [] }).toEqual({
      id: 7969573333,
      author: 'Z.',
      html: '',
      truncated: false,
      thumb: 'https://imgsrv5.com/media/IMG_3770_x1DCdhu.jpeg',
      added: '282 days ago',
      likes: 63,
      dislikes: 2,
      spoiler: false,
      canDelete: false,
      canEdit: false,
      role: 'MYTHIC',
      replyTo: null,
      location: 'the-shepherd-wizard',
      replyCount: 14,
      nextReplyPage: 2,
      replies: [],
    });
    expect(c.html.startsWith('<p>this has 8 chapters out and i’ve read it all</p><p>AMAZING.</p>')).toBe(true);
    expect(c.replies).toHaveLength(10);
    expect(c.replies[0]).toMatchObject({ id: 7969593333, replyTo: 'Z.', likes: 21, replyCount: 0, nextReplyPage: null, replies: [] });
  });

  it('flags spoilers and keeps ids unique', () => {
    expect(all.filter((c) => c.spoiler).map((c) => c.id)).toEqual([7955923333]);
    expect(new Set(all.map((c) => c.id)).size).toBe(all.length);
  });

  it('only keeps safe markup and https images in every body', () => {
    for (const c of all) {
      expect(c.author).not.toBe('');
      expect(c.thumb).toMatch(/^https:\/\//);
      const el = document.createElement('div');
      el.innerHTML = c.html;
      for (const n of el.querySelectorAll('*')) {
        expect(['P', 'BR', 'B', 'STRONG', 'I', 'EM', 'U', 'S', 'SPAN', 'IMG', 'UL', 'OL', 'LI', 'BLOCKQUOTE']).toContain(n.tagName);
        expect(n.getAttributeNames().filter((a) => !['src', 'loading', 'referrerpolicy'].includes(a))).toEqual([]);
      }
    }
    const withImg = all.filter((c) => c.html.includes('<img'));
    expect(withImg).toHaveLength(9);
    expect(withImg[0].html).toContain('<img src="https://imgsrv5.com/media/');
  });
});

describe('toComment', () => {
  const base: RawComment = { id: 1, author: '', data: '<p>hi</p>' };

  it('fills the defaults', () => {
    expect(toComment(base)).toEqual({
      id: 1,
      author: 'Anonymous',
      html: '<p>hi</p>',
      truncated: false,
      thumb: '',
      added: '',
      likes: 0,
      dislikes: 0,
      spoiler: false,
      canDelete: false,
      canEdit: false,
      role: '',
      replyTo: null,
      location: '',
      replyCount: 0,
      nextReplyPage: null,
      replies: [],
    });
  });

  it('hides the plain member role, keeps absolute avatars and replaces removed comments', () => {
    expect(toComment({ ...base, role: 'MEMBER' }).role).toBe('');
    expect(toComment({ ...base, role: 'ELITE' }).role).toBe('ELITE');
    expect(toComment({ ...base, thumb: 'https://cdn.example/a.png' }).thumb).toBe('https://cdn.example/a.png');
    expect(toComment({ ...base, redacted: true, data: '<p>secret</p>' }).html).toBe('<i>Removed by a moderator</i>');
    expect(toComment({ ...base, data_truncated: true, can_delete: true, can_edit: true })).toMatchObject({ truncated: true, canDelete: true, canEdit: true });
  });
});

describe('sanitizeHtml', () => {
  it('unwraps unknown tags and drops attributes', () => {
    expect(sanitizeHtml('<p class="x" onclick="evil()">a <a href="https://x.test">link</a> <b>b</b></p>')).toBe('<p>a link <b>b</b></p>');
  });

  it('neutralises scripts and event handlers', () => {
    const out = sanitizeHtml('<script>alert(1)</script><img src="https://x.test/a.png" onerror="alert(1)"><iframe src="https://x.test"></iframe>');
    expect(out).not.toMatch(/<script|onerror|<iframe/);
    expect(out).toContain('<img src="https://x.test/a.png" loading="lazy" referrerpolicy="no-referrer">');
  });

  it('resolves site-relative images and drops non-https ones', () => {
    expect(sanitizeHtml('<img src="/media/a.jpg">')).toBe('<img src="https://imgsrv5.com/media/a.jpg" loading="lazy" referrerpolicy="no-referrer">');
    expect(sanitizeHtml('<p>x<img src="http://x.test/a.png"><img src="javascript:alert(1)"><img></p>')).toBe('<p>x</p>');
  });

  it('keeps text as text', () => {
    expect(sanitizeHtml('1 &lt; 2 &amp; 3')).toBe('1 &lt; 2 &amp; 3');
    expect(sanitizeHtml('')).toBe('');
  });
});

describe('parseReplies', () => {
  const replies = raw.comments[0].replies!.slice(0, 2);

  it('gives the next page until the last one', () => {
    expect(parseReplies({ replies, current_page: 1, last_page: 2 })).toMatchObject({ nextPage: 2, items: [{ id: 7969593333 }, {}] });
    expect(parseReplies({ replies, current_page: 2, last_page: 2 }).nextPage).toBeNull();
  });
});

describe('parseNotifications', () => {
  it('maps the entries', () => {
    expect(
      parseNotifications({
        notifications: [
          { id: 5, notification_text: 'Z. replied', notification_created: '2 days ago', notification_type: 'reply', notification_location: 'the-shepherd-wizard', is_read: false },
          { id: 4, notification_text: 'Welcome', notification_created: '1 week ago', notification_type: 'system', is_read: true },
        ],
        has_next: true,
      }),
    ).toEqual({
      items: [
        { id: 5, text: 'Z. replied', created: '2 days ago', type: 'reply', location: 'the-shepherd-wizard', read: false },
        { id: 4, text: 'Welcome', created: '1 week ago', type: 'system', location: '', read: true },
      ],
      hasNext: true,
    });
    expect(parseNotifications({} as never)).toEqual({ items: [], hasNext: false });
  });
});

describe('reactionAfter', () => {
  it('moves the vote from the previous reaction to the new one', () => {
    expect(reactionAfter({ counts: { like: 3, funny: 1 }, selected: 'like' }, 'funny')).toEqual({ counts: { like: 2, funny: 2 }, selected: 'funny' });
    expect(reactionAfter({ counts: { like: 3 }, selected: null }, 'angry')).toEqual({ counts: { like: 3, angry: 1 }, selected: 'angry' });
    expect(reactionAfter({ counts: { like: 0 }, selected: 'like' }, null)).toEqual({ counts: { like: 0 }, selected: null });
  });
});

describe('comments', () => {
  it('requests the preview mode with inline replies', async () => {
    vi.mocked(getJSON).mockResolvedValue(raw);
    const page = await comments('the-wolf-s-forest', 2, 'newest');
    expect(getJSON).toHaveBeenCalledWith('/cmt/get/comments/?mode=preview&inline_replies=1&page=2&slug=the-wolf-s-forest&sort=newest', { fresh: true });
    expect(page.items).toHaveLength(20);
  });
});
