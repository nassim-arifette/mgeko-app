import { expect, it, vi } from 'vitest';

vi.mock('../src/http', () => ({
  SITE: 'https://www.mgeko.cc',
  getDoc: vi.fn(),
  getJSON: vi.fn(),
  getText: vi.fn(),
  post: vi.fn(),
  upload: vi.fn(),
  invalidate: vi.fn(),
}));

import * as api from '../src/api';

// Every value the former single-file src/api.ts exported; the views import them from '../api'.
const LEGACY_EXPORTS = [
  'GENRES',
  'REACTIONS',
  'SORTS',
  'STATUSES',
  'TYPES',
  'browse',
  'browseQuery',
  'changeCommentName',
  'chapter',
  'chapterIdFromHref',
  'chapterLabel',
  'chapterTime',
  'commentReplies',
  'comments',
  'deleteComment',
  'deleteNotification',
  'editComment',
  'fullComment',
  'login',
  'logout',
  'manga',
  'mangaSlugFromHref',
  'mostViewed',
  'notifications',
  'postComment',
  'profile',
  'rateManga',
  'react',
  'reactionAfter',
  'reactions',
  'readAllNotifications',
  'readNotification',
  'remoteBookmarks',
  'sanitizeHtml',
  'session',
  'setRemoteBookmark',
  'signup',
  'suggest',
  'toggleViewed',
  'updateAccount',
  'uploadAvatar',
  'viewedState',
  'voteComment',
];

it('still exports everything from src/api', () => {
  for (const name of LEGACY_EXPORTS) expect(api, name).toHaveProperty(name);
  expect(api.SORTS[0]).toEqual(['latest', 'Latest updates']);
  expect(api.REACTIONS.map((r) => r[0])).toEqual(['like', 'angry', 'funny']);
  expect(api.GENRES).toHaveLength(33);
});
