import { getJSON, post } from '../http';
import { IMG_BASE, parseHtml } from './shared';

export interface Comment {
  id: number;
  author: string;
  html: string;
  truncated: boolean;
  thumb: string;
  added: string;
  likes: number;
  dislikes: number;
  spoiler: boolean;
  canDelete: boolean;
  canEdit: boolean;
  role: string;
  replyTo: string | null;
  location: string;
  replyCount: number;
  nextReplyPage: number | null;
  replies: Comment[];
}

export type CommentSort = 'top' | 'newest' | 'oldest';

export interface RawComment {
  id: number;
  author: string;
  data: string;
  data_truncated?: boolean;
  thumb?: string;
  added?: string;
  likes?: number;
  dislikes?: number;
  spoiler?: boolean;
  can_delete?: boolean;
  can_edit?: boolean;
  role?: string;
  reply_to_author?: string | null;
  location?: string;
  reply_count?: number;
  next_reply_page?: number | null;
  replies?: RawComment[];
  redacted?: boolean;
}

const ALLOWED_TAGS = new Set(['P', 'BR', 'B', 'STRONG', 'I', 'EM', 'U', 'S', 'SPAN', 'IMG', 'UL', 'OL', 'LI', 'BLOCKQUOTE']);

/** Keeps only basic formatting (and https images) from comment HTML. */
export function sanitizeHtml(html: string): string {
  const doc = parseHtml(`<div>${html}</div>`);
  const clean = (n: Node): Node | null => {
    if (n.nodeType === Node.TEXT_NODE) return document.createTextNode(n.textContent ?? '');
    if (n.nodeType !== Node.ELEMENT_NODE) return null;
    const el = n as Element;
    const kids = [...el.childNodes].map(clean).filter((x): x is Node => !!x);
    if (!ALLOWED_TAGS.has(el.tagName)) {
      const frag = document.createDocumentFragment();
      kids.forEach((k) => frag.appendChild(k));
      return frag;
    }
    const out = document.createElement(el.tagName.toLowerCase());
    if (el.tagName === 'IMG') {
      let src = el.getAttribute('src') ?? '';
      if (src.startsWith('/')) src = IMG_BASE + src;
      if (!/^https:\/\//.test(src)) return null;
      out.setAttribute('src', src);
      out.setAttribute('loading', 'lazy');
      out.setAttribute('referrerpolicy', 'no-referrer');
    }
    kids.forEach((k) => out.appendChild(k));
    return out;
  };
  const wrap = document.createElement('div');
  for (const k of [...doc.body.firstChild!.childNodes]) {
    const c = clean(k);
    if (c) wrap.appendChild(c);
  }
  return wrap.innerHTML;
}

export function toComment(c: RawComment): Comment {
  return {
    id: c.id,
    author: c.author || 'Anonymous',
    html: c.redacted ? '<i>Removed by a moderator</i>' : sanitizeHtml(c.data || ''),
    truncated: !!c.data_truncated,
    thumb: c.thumb ? (c.thumb.startsWith('http') ? c.thumb : IMG_BASE + c.thumb) : '',
    added: c.added ?? '',
    likes: c.likes ?? 0,
    dislikes: c.dislikes ?? 0,
    spoiler: !!c.spoiler,
    canDelete: !!c.can_delete,
    canEdit: !!c.can_edit,
    role: c.role && c.role !== 'MEMBER' ? c.role : '',
    replyTo: c.reply_to_author ?? null,
    location: c.location ?? '',
    replyCount: c.reply_count ?? 0,
    nextReplyPage: c.next_reply_page ?? null,
    replies: (c.replies ?? []).map(toComment),
  };
}

export interface CommentsResponse {
  comments: RawComment[];
  current_page: number;
  last_page: number;
}

export function parseComments(d: CommentsResponse): { items: Comment[]; page: number; lastPage: number } {
  return { items: d.comments.map(toComment), page: d.current_page, lastPage: d.last_page };
}

export interface RepliesResponse {
  replies: RawComment[];
  current_page: number;
  last_page: number;
}

export function parseReplies(d: RepliesResponse): { items: Comment[]; nextPage: number | null } {
  return { items: d.replies.map(toComment), nextPage: d.current_page < d.last_page ? d.current_page + 1 : null };
}

/** `location` is a manga slug or a chapter id, as used by the site. */
export async function comments(location: string, page = 1, sort: CommentSort = 'top'): Promise<{ items: Comment[]; page: number; lastPage: number }> {
  const q = new URLSearchParams({ mode: 'preview', inline_replies: '1', page: String(page), slug: location, sort });
  return parseComments(await getJSON<CommentsResponse>(`/cmt/get/comments/?${q}`, { fresh: true }));
}

export async function commentReplies(location: string, rootId: number, page: number): Promise<{ items: Comment[]; nextPage: number | null }> {
  const q = new URLSearchParams({ mode: 'replies', slug: location, root_id: String(rootId), page: String(page) });
  return parseReplies(await getJSON<RepliesResponse>(`/cmt/get/comments/?${q}`, { fresh: true }));
}

const COMMENT_ERRORS: Record<string, string> = {
  not_logged_in: 'Sign in to do that.',
  account_too_new: 'Your mgeko account must be more than 7 days old to comment or vote.',
  links_not_allowed: 'Links are not allowed in comments.',
  cooldown: 'Please wait a few seconds before commenting again.',
  duplicate: 'You already posted this comment.',
  spam_limit: 'Too many comments, try again later.',
};

async function commentPost(path: string, form: Record<string, string>): Promise<Record<string, unknown>> {
  const r = await post(path, { form });
  let d: Record<string, unknown>;
  try {
    d = JSON.parse(r.text);
  } catch {
    throw new Error(r.status >= 400 ? `Server error (${r.status})` : 'Unexpected response from mgeko.');
  }
  const code = String(d.code ?? d.status ?? '');
  if (COMMENT_ERRORS[code]) throw new Error(COMMENT_ERRORS[code]);
  if (d.status === 'error' || d.status === 'banned' || d.status === 'muted') throw new Error(String(d.message || 'Action refused by mgeko.'));
  return d;
}

export async function postComment(location: string, text: string, spoiler: boolean, replyTo?: number): Promise<Comment | null> {
  const form: Record<string, string> = { comment: text, location, spoiler: String(spoiler) };
  if (replyTo) form.reply_id = String(replyTo);
  const d = await commentPost(replyTo ? '/cmt/new/reply/' : '/cmt/new/comment/', form);
  return d.id ? toComment(d as unknown as RawComment) : null;
}

export async function voteComment(id: number, up: boolean): Promise<{ likes: number; dislikes: number; on: boolean }> {
  const d = await commentPost(up ? '/cmt/add/comment/like/' : '/cmt/add/comment/dislike/', { comment_id: String(id) });
  return { likes: Number(d.likes ?? 0), dislikes: Number(d.dislikes ?? 0), on: d.status === 'added' };
}

export async function deleteComment(id: number): Promise<void> {
  await commentPost('/cmt/delete/comment/', { comment_id: String(id) });
}

export async function fullComment(location: string, id: number): Promise<Comment> {
  const q = new URLSearchParams({ mode: 'full', slug: location, comment_id: String(id) });
  const d = await getJSON<{ comment: RawComment }>(`/cmt/get/comments/?${q}`, { fresh: true });
  return toComment(d.comment);
}

/** Returns the new sanitized HTML body. */
export async function editComment(id: number, text: string): Promise<string> {
  const d = await commentPost('/cmt/edit/comment/', { comment_id: String(id), comment_data: text });
  if (d.status !== 'success') throw new Error(String(d.message || 'Could not edit the comment.'));
  return sanitizeHtml(String(d.data ?? ''));
}

// ---- Reactions ---------------------------------------------------------------

export const REACTIONS = [
  ['like', '👍', 'Like'],
  ['angry', '😠', 'Angry'],
  ['funny', '😂', 'Funny'],
] as const;
export type ReactionKind = (typeof REACTIONS)[number][0];
export interface ReactionState {
  counts: Record<string, number>;
  selected: ReactionKind | null;
}

export function reactions(chapterNum: number): Promise<ReactionState> {
  return getJSON<ReactionState>(`/cmt/chapters/${chapterNum}/reactions/`, { fresh: true });
}

export async function react(chapterNum: number, kind: ReactionKind | null): Promise<ReactionState> {
  const r = await post(`/cmt/chapters/${chapterNum}/reactions/`, { json: { reaction: kind } });
  if (r.status === 401) throw new Error('Sign in to react.');
  if (r.status >= 400) throw new Error(`Server error (${r.status})`);
  const d = JSON.parse(r.text) as ReactionState;
  return d.counts ? d : reactions(chapterNum);
}

/** State expected after switching to `kind` (the site sometimes answers with a stale state). */
export function reactionAfter(before: ReactionState, kind: ReactionKind | null): ReactionState {
  const counts = { ...before.counts };
  if (before.selected) counts[before.selected] = Math.max(0, (counts[before.selected] ?? 1) - 1);
  if (kind) counts[kind] = (counts[kind] ?? 0) + 1;
  return { counts, selected: kind };
}

// ---- Notifications -----------------------------------------------------------

export interface Notif {
  id: number;
  text: string;
  created: string;
  type: string;
  location: string;
  read: boolean;
}

export interface NotificationsResponse {
  notifications: { id: number; notification_text: string; notification_created: string; notification_type: string; notification_location?: string; is_read: boolean }[];
  has_next: boolean;
}

export function parseNotifications(d: NotificationsResponse): { items: Notif[]; hasNext: boolean } {
  return {
    items: (d.notifications ?? []).map((n) => ({
      id: n.id,
      text: n.notification_text,
      created: n.notification_created,
      type: n.notification_type,
      location: n.notification_location ?? '',
      read: !!n.is_read,
    })),
    hasNext: !!d.has_next,
  };
}

export async function notifications(page = 1): Promise<{ items: Notif[]; hasNext: boolean }> {
  return parseNotifications(await getJSON<NotificationsResponse>(`/cmt/get/notifications/?page=${page}`, { fresh: true }));
}

export const readNotification = (id: number) => post('/cmt/notifications/read/', { json: { id } });
export const deleteNotification = (id: number) => post('/cmt/notifications/delete/', { json: { id } });
export const readAllNotifications = () => post('/cmt/notifications/read/all/', { json: {} });
