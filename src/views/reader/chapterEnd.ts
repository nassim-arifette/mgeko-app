import { react, reactionAfter, reactions, REACTIONS, type ChapterData, type ReactionKind, type ReactionState } from '../../api';
import { currentSession } from '../../account';
import { esc, icon, toast } from '../../ui';
import { mountComments } from '../comments';
import type { Mode } from './modes';

/** Panel under the last page: next chapter, reactions and the chapter's comments (the last two online only). */
export function chapterEndHtml(slug: string, data: ChapterData, offline: boolean): string {
  return `<div class="chapter-end">
      <p class="muted">End of ${esc(data.name)}</p>
      ${data.next ? `<button class="btn primary" id="endNext">${icon('next')} Next chapter</button>` : `<p>You’re all caught up! No next chapter yet.</p>`}
      ${offline || !data.numericId ? '' : `<div class="reactions" id="reactions">${REACTIONS.map(([k, e, l]) => `<button data-react="${k}" aria-label="${l}" disabled><span>${e}</span><b>·</b></button>`).join('')}</div>`}
      <a class="btn ghost" href="#/manga/${encodeURIComponent(slug)}">Back to series</a>
      ${offline || !navigator.onLine ? '' : `<div class="end-comments"><h2>Chapter comments</h2><div id="endComments"><div class="pad"><div class="spinner"></div></div></div></div>`}
    </div>`;
}

export function mountChapterEnd(el: HTMLElement, pagesEl: HTMLElement, mode: Mode, id: string, data: ChapterData, goNext: () => void) {
  el.querySelector('#endNext')?.addEventListener('click', goNext);
  // Chapter comments sit right under the last page; they load once the end of the chapter gets close.
  const endCm = el.querySelector<HTMLElement>('#endComments');
  if (endCm) {
    const io = new IntersectionObserver(
      (es) => {
        if (!es.some((x) => x.isIntersecting)) return;
        io.disconnect();
        void mountComments(endCm, id);
      },
      mode.paged ? { root: pagesEl, threshold: 0.1 } : { rootMargin: '1500px 0px' },
    );
    io.observe(endCm);
  }
  const rbar = el.querySelector<HTMLElement>('#reactions');
  if (rbar && data.numericId) mountReactions(rbar, data.numericId);
}

function mountReactions(rbar: HTMLElement, num: number) {
  let state: ReactionState | null = null;
  const paint = (s: ReactionState) => {
    state = s;
    for (const b of rbar.querySelectorAll<HTMLButtonElement>('[data-react]')) {
      b.disabled = false;
      b.classList.toggle('on', s.selected === b.dataset.react);
      b.querySelector('b')!.textContent = String(s.counts[b.dataset.react!] ?? 0);
    }
  };
  reactions(num)
    .then(paint)
    .catch(() => rbar.remove());
  rbar.addEventListener('click', async (e) => {
    const b = (e.target as HTMLElement).closest<HTMLButtonElement>('[data-react]');
    if (!b || !state) return;
    if (!currentSession().loggedIn) return toast('Sign in to react.');
    const kind = b.dataset.react as ReactionKind;
    const before = state;
    rbar.querySelectorAll('button').forEach((x) => (x.disabled = true));
    try {
      const want = before.selected === kind ? null : kind;
      const got = await react(num, want);
      paint(got.selected === want ? got : reactionAfter(before, want));
    } catch (err) {
      paint(before);
      toast(err instanceof Error ? err.message : String(err));
    }
  });
}
