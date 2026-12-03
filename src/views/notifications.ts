import { deleteNotification, notifications, readAllNotifications, readNotification, type Notif } from '../api';
import { currentSession } from '../account';
import { back, navigate, type Ctx } from '../router';
import { emptyBox, errorBox, esc, icon, toast } from '../ui';

/** Unread notifications on the first page (0 when signed out or on error). */
export async function unreadNotifications(): Promise<number> {
  if (!currentSession().loggedIn) return 0;
  try {
    return (await notifications(1)).items.filter((n) => !n.read).length;
  } catch {
    return 0;
  }
}

const row = (n: Notif) => `<li class="notif ${n.read ? '' : 'unread'}" data-id="${n.id}" data-loc="${esc(n.location)}">
  <span class="notif-ic">${icon(n.type.includes('like') ? 'thumbUp' : n.type.includes('repl') ? 'reply' : 'bell')}</span>
  <div class="notif-main"><div>${esc(n.text)}</div><small class="muted">${esc(n.created)}</small></div>
  <button class="icon-btn sm" data-del aria-label="Remove">${icon('x')}</button></li>`;

export async function notificationsView({ el }: Ctx) {
  el.innerHTML = `
    <header class="topbar sticky"><button class="icon-btn" id="back" aria-label="Back">${icon('back')}</button>
      <div class="rtitle"><b>Notifications</b></div>
      <button class="icon-btn" id="readAll" aria-label="Mark all as read">${icon('checkAll')}</button></header>
    <ul class="notifs" id="nlist"></ul><div class="more" id="nmore"><div class="spinner"></div></div>`;
  const list = el.querySelector<HTMLElement>('#nlist')!;
  const more = el.querySelector<HTMLElement>('#nmore')!;
  el.querySelector('#back')!.addEventListener('click', () => back());
  if (!currentSession().loggedIn) {
    more.innerHTML = '';
    list.outerHTML =
      emptyBox('bell', 'Sign in to see notifications', 'Replies and likes on your mgeko comments show up here.') +
      `<div class="center"><a class="btn" href="#/account">${icon('user')} Sign in</a></div>`;
    return;
  }
  let page = 0;
  const load = async () => {
    more.innerHTML = '<div class="spinner"></div>';
    try {
      const r = await notifications(page + 1);
      page++;
      list.insertAdjacentHTML('beforeend', r.items.map(row).join(''));
      if (!list.children.length) list.innerHTML = emptyBox('bell', 'No notifications yet', 'Replies and likes on your comments show up here.');
      more.innerHTML = r.hasNext ? '<button class="btn ghost" id="loadMore">Load more</button>' : '';
    } catch (e) {
      more.innerHTML = '';
      if (!page) {
        list.innerHTML = errorBox(e);
        list.querySelector('[data-action=retry]')?.addEventListener('click', () => void load());
      } else more.innerHTML = '<button class="btn ghost" id="loadMore">Retry</button>';
    }
  };
  el.addEventListener('click', async (e) => {
    const t = e.target as HTMLElement;
    if (t.closest('#loadMore')) return void load();
    if (t.closest('#readAll')) {
      await readAllNotifications().catch(() => undefined);
      list.querySelectorAll('.unread').forEach((x) => x.classList.remove('unread'));
      return toast('All marked as read');
    }
    const li = t.closest<HTMLElement>('.notif');
    if (!li) return;
    const id = Number(li.dataset.id);
    if (t.closest('[data-del]')) {
      await deleteNotification(id).catch(() => undefined);
      return li.remove();
    }
    if (li.classList.contains('unread')) {
      li.classList.remove('unread');
      void readNotification(id).catch(() => undefined);
    }
    if (li.dataset.loc) navigate(`#/comments/${encodeURIComponent(li.dataset.loc)}?title=${encodeURIComponent(li.dataset.loc)}`);
  });
  await load();
}
