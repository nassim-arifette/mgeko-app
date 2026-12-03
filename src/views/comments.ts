import { commentReplies, comments, deleteComment, editComment, fullComment, postComment, voteComment, type Comment, type CommentSort } from '../api';
import { currentSession } from '../account';
import { back, type Ctx } from '../router';
import { confirmSheet, emptyBox, errorBox, esc, icon, toast } from '../ui';

const SORTS: [CommentSort, string][] = [
  ['top', 'Top'],
  ['newest', 'Newest'],
  ['oldest', 'Oldest'],
];
let sort: CommentSort = 'top';

export function commentsHref(location: string, title: string) {
  return `#/comments/${encodeURIComponent(location)}?title=${encodeURIComponent(title)}`;
}

function commentHtml(c: Comment, reply = false): string {
  const body = c.spoiler
    ? `<div class="cm-body spoiler" data-spoiler><div>${c.html}</div><span>Spoiler · tap to reveal</span></div>`
    : `<div class="cm-body">${c.html}</div>`;
  return `<div class="cm ${reply ? 'reply' : ''}" data-id="${c.id}">
    <img class="cm-av" src="${esc(c.thumb)}" alt="" loading="lazy" referrerpolicy="no-referrer" onerror="this.style.visibility='hidden'">
    <div class="cm-main">
      <div class="cm-head"><b>${esc(c.author)}</b>${c.role ? `<span class="cm-role">${esc(c.role)}</span>` : ''}<span class="muted">${esc(c.added)}</span></div>
      ${c.replyTo && reply ? `<div class="cm-to">@${esc(c.replyTo)}</div>` : ''}
      ${body}${c.truncated ? '<button class="link cm-full" data-full>Read full comment</button>' : ''}
      <div class="cm-actions">
        <button data-vote="up">${icon('thumbUp')}<span>${c.likes}</span></button>
        <button data-vote="down">${icon('thumbDown')}<span>${c.dislikes}</span></button>
        <button data-reply>${icon('reply')}<span>Reply</span></button>
        ${c.canEdit ? `<button data-edit aria-label="Edit">${icon('edit')}</button>` : ''}
        ${c.canDelete ? `<button data-del aria-label="Delete">${icon('trash')}</button>` : ''}
      </div>
    </div>
  </div>`;
}

function threadHtml(c: Comment): string {
  return `<div class="cm-thread" data-root="${c.id}" data-loc="${esc(c.location)}" data-next="${c.nextReplyPage ?? ''}">
    ${commentHtml(c)}
    <div class="cm-replies">${c.replies.map((r) => commentHtml(r, true)).join('')}</div>
    ${c.nextReplyPage ? `<button class="link cm-more-replies">View more replies</button>` : ''}
  </div>`;
}

function composer(placeholder: string, replyTo?: number, editId?: number): string {
  if (editId)
    return `<form class="cm-form" data-edit="${editId}"><textarea name="text" rows="3" maxlength="2000" placeholder="${esc(placeholder)}" required></textarea>
      <div class="cm-form-row"><button type="button" class="btn ghost sm" data-cancel>Cancel</button><button class="btn primary sm" type="submit">Save</button></div></form>`;
  return `<form class="cm-form" ${replyTo ? `data-reply-to="${replyTo}"` : ''}>
    <textarea name="text" rows="${replyTo ? 2 : 3}" maxlength="2000" placeholder="${esc(placeholder)}" required></textarea>
    <div class="cm-form-row">
      <label class="cm-spoiler"><input type="checkbox" name="spoiler"> Spoiler</label>
      ${replyTo ? '<button type="button" class="btn ghost sm" data-cancel>Cancel</button>' : ''}
      <button class="btn primary sm" type="submit">${replyTo ? 'Reply' : 'Post'}</button>
    </div>
  </form>`;
}

export async function commentsView({ el, params, query }: Ctx) {
  const title = query.get('title') || '';
  el.innerHTML = `
    <header class="topbar sticky"><button class="icon-btn" id="back" aria-label="Back">${icon('back')}</button>
      <div class="rtitle"><b>Comments</b><span>${esc(title)}</span></div></header>
    <div id="chost"></div>`;
  el.querySelector('#back')!.addEventListener('click', () => back());
  await mountComments(el.querySelector<HTMLElement>('#chost')!, params.loc);
}

/**
 * Renders a full comment section (sort, composer, threads, paging) inside `el`.
 * `location` is a series slug for series comments or a chapter id for chapter comments.
 */
export async function mountComments(el: HTMLElement, location: string) {
  const s = currentSession();
  el.classList.add('cm-section');
  el.innerHTML = `
    <div class="cm-bar"><div class="seg wide" id="csort">${SORTS.map(([k, l]) => `<button data-s="${k}" class="${k === sort ? 'on' : ''}">${l}</button>`).join('')}</div>
      <button class="icon-btn sm" id="crefresh" aria-label="Refresh comments">${icon('refresh')}</button></div>
    <section class="panel cm-compose">${
      s.loggedIn ? composer('Write a comment…') : `<p class="muted small">Sign in to your mgeko account to comment.</p><a class="btn" href="#/account">${icon('user')} Sign in</a>`
    }</section>
    <div id="clist" class="cm-list"><div class="pad"><div class="spinner"></div></div></div>
    <div id="cmore" class="more"></div>`;

  const list = el.querySelector<HTMLElement>('#clist')!;
  const more = el.querySelector<HTMLElement>('#cmore')!;
  let page = 0;
  let lastPage = 1;
  let token = 0;

  const load = async (reset = false) => {
    const my = reset ? ++token : token;
    if (reset) {
      page = 0;
      list.innerHTML = '<div class="pad"><div class="spinner"></div></div>';
    }
    more.innerHTML = '<div class="spinner"></div>';
    try {
      const r = await comments(location, page + 1, sort);
      if (my !== token) return;
      page = r.page;
      lastPage = r.lastPage;
      if (reset) list.innerHTML = '';
      list.insertAdjacentHTML('beforeend', r.items.map(threadHtml).join(''));
      if (!list.children.length) list.innerHTML = emptyBox('comment', 'No comments yet', s.loggedIn ? 'Be the first to comment.' : '');
      more.innerHTML = page < lastPage ? '<button class="btn ghost" id="loadMore">Load more</button>' : '';
    } catch (e) {
      if (my !== token) return;
      more.innerHTML = '';
      if (!page) {
        list.innerHTML = errorBox(e);
        list.querySelector('[data-action=retry]')?.addEventListener('click', () => void load(true));
      } else more.innerHTML = '<button class="btn ghost" id="loadMore">Retry</button>';
    }
  };

  const rbtn = el.querySelector<HTMLElement>('#crefresh')!;
  const refresh = async () => {
    rbtn.classList.add('spin');
    await load(true);
    rbtn.classList.remove('spin');
  };
  // Pull-to-refresh and coming back to the app reload the list; listeners go away with the section.
  const onRefresh = () => {
    if (!el.isConnected) {
      window.removeEventListener('mg:refresh', onRefresh);
      document.removeEventListener('visibilitychange', onVisible);
      return;
    }
    if (!el.querySelector('.cm-form textarea')?.matches(':focus') && el.offsetParent) void refresh();
  };
  const onVisible = () => document.visibilityState === 'visible' && onRefresh();
  window.addEventListener('mg:refresh', onRefresh);
  document.addEventListener('visibilitychange', onVisible);

  const submit = async (form: HTMLFormElement) => {
    const ta = form.querySelector('textarea')!;
    const text = ta.value.trim();
    if (!text) return;
    const btn = form.querySelector<HTMLButtonElement>('[type=submit]')!;
    btn.disabled = true;
    if (form.dataset.edit) {
      try {
        const cm = form.closest<HTMLElement>('.cm')!;
        const html = await editComment(Number(form.dataset.edit), text);
        const bodyEl = cm.querySelector<HTMLElement>('.cm-body')!;
        (bodyEl.querySelector(':scope > div') ?? bodyEl).innerHTML = html;
        bodyEl.hidden = false;
        form.remove();
        toast('Comment updated');
      } catch (e) {
        toast(e instanceof Error ? e.message : String(e));
        btn.disabled = false;
      }
      return;
    }
    const replyTo = Number(form.dataset.replyTo) || undefined;
    const thread = form.closest<HTMLElement>('.cm-thread');
    try {
      const c = await postComment(replyTo ? thread?.dataset.loc || location : location, text, (form.elements.namedItem('spoiler') as HTMLInputElement).checked, replyTo);
      ta.value = '';
      toast(replyTo ? 'Reply posted' : 'Comment posted');
      if (c && replyTo && thread) {
        thread.querySelector('.cm-replies')!.insertAdjacentHTML('beforeend', commentHtml({ ...c, canDelete: true, canEdit: true }, true));
        form.remove();
      } else if (c) {
        list.querySelector('.empty')?.remove();
        list.insertAdjacentHTML('afterbegin', threadHtml({ ...c, canDelete: true, canEdit: true, location: c.location || location }));
      } else void load(true);
    } catch (e) {
      toast(e instanceof Error ? e.message : String(e));
    } finally {
      btn.disabled = false;
    }
  };

  el.addEventListener('submit', (e) => {
    e.preventDefault();
    void submit(e.target as HTMLFormElement);
  });
  el.addEventListener('click', async (e) => {
    const t = e.target as HTMLElement;
    const sb = t.closest<HTMLElement>('[data-s]');
    if (sb) {
      sort = sb.dataset.s as CommentSort;
      el.querySelectorAll('#csort button').forEach((b) => b.classList.toggle('on', b === sb));
      return void load(true);
    }
    if (t.closest('#crefresh')) return void refresh();
    if (t.closest('#loadMore')) return void load();
    const sp = t.closest<HTMLElement>('[data-spoiler]');
    if (sp) return sp.classList.remove('spoiler');
    if (t.closest('[data-cancel]')) {
      const form = t.closest('form')!;
      const hiddenBody = form.dataset.edit ? form.closest('.cm')?.querySelector<HTMLElement>('.cm-body') : null;
      if (hiddenBody) hiddenBody.hidden = false;
      return form.remove();
    }
    const cm = t.closest<HTMLElement>('.cm');
    const id = Number(cm?.dataset.id);
    const vote = t.closest<HTMLElement>('[data-vote]');
    if (vote && cm) {
      if (!currentSession().loggedIn) return toast('Sign in to vote.');
      try {
        const r = await voteComment(id, vote.dataset.vote === 'up');
        cm.querySelector('[data-vote=up] span')!.textContent = String(r.likes);
        cm.querySelector('[data-vote=down] span')!.textContent = String(r.dislikes);
        cm.querySelectorAll('[data-vote]').forEach((b) => b.classList.remove('on'));
        if (r.on) vote.classList.add('on');
      } catch (err) {
        toast(err instanceof Error ? err.message : String(err));
      }
      return;
    }
    if (t.closest('[data-reply]') && cm) {
      if (!currentSession().loggedIn) return toast('Sign in to reply.');
      const thread = cm.closest<HTMLElement>('.cm-thread')!;
      thread.querySelector('.cm-form[data-reply-to]')?.remove();
      const author = cm.querySelector('.cm-head b')?.textContent ?? '';
      cm.insertAdjacentHTML('afterend', composer(`Reply to ${author}…`, id));
      thread.querySelector<HTMLTextAreaElement>('.cm-form textarea')?.focus();
      return;
    }
    const fullBtn = t.closest<HTMLElement>('[data-full]');
    if (fullBtn && cm) {
      fullBtn.textContent = 'Loading…';
      try {
        const c = await fullComment(cm.closest<HTMLElement>('.cm-thread')?.dataset.loc || location, id);
        const bodyEl = cm.querySelector<HTMLElement>('.cm-body')!;
        (bodyEl.querySelector(':scope > div') ?? bodyEl).innerHTML = c.html;
        fullBtn.remove();
      } catch {
        fullBtn.textContent = 'Retry loading full comment';
      }
      return;
    }
    if (t.closest('[data-edit]') && cm) {
      if (cm.querySelector('.cm-form[data-edit]')) return;
      const bodyEl = cm.querySelector<HTMLElement>('.cm-body')!;
      const text = ((bodyEl.querySelector(':scope > div') ?? bodyEl) as HTMLElement).innerText.trim();
      bodyEl.insertAdjacentHTML('afterend', composer('Edit your comment…', undefined, id));
      bodyEl.hidden = true;
      const ta = cm.querySelector<HTMLTextAreaElement>('.cm-form[data-edit] textarea')!;
      ta.value = text;
      ta.focus();
      return;
    }
    if (t.closest('[data-del]') && cm) {
      if (!(await confirmSheet('Delete this comment?', 'This cannot be undone.', 'Delete', true))) return;
      try {
        await deleteComment(id);
        (cm.classList.contains('reply') ? cm : cm.closest('.cm-thread') ?? cm).remove();
        toast('Comment deleted');
      } catch (err) {
        toast(err instanceof Error ? err.message : String(err));
      }
      return;
    }
    const mr = t.closest<HTMLElement>('.cm-more-replies');
    if (mr) {
      const thread = mr.closest<HTMLElement>('.cm-thread')!;
      mr.textContent = 'Loading…';
      try {
        const r = await commentReplies(thread.dataset.loc || location, Number(thread.dataset.root), Number(thread.dataset.next));
        thread.querySelector('.cm-replies')!.insertAdjacentHTML('beforeend', r.items.map((c) => commentHtml(c, true)).join(''));
        if (r.nextPage) {
          thread.dataset.next = String(r.nextPage);
          mr.textContent = 'View more replies';
        } else mr.remove();
      } catch {
        mr.textContent = 'Retry loading replies';
      }
    }
  });

  await load(true);
}
