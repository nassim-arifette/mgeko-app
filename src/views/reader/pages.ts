import { withFallbackHost } from '../../http';
import { esc } from '../../ui';

/** Page cells; the first `eager` images load at once, the others when they get close (see preload.ts). */
export function pagesHtml(pages: string[], eager: number): string {
  return pages
    .map(
      (src, i) =>
        `<div class="page" data-n="${i + 1}"><img ${i < eager ? '' : 'loading="lazy"'} decoding="async" referrerpolicy="no-referrer" src="${esc(src)}" alt="Page ${i + 1}"><span class="pnum">${i + 1}</span></div>`,
    )
    .join('');
}

export function pageImages(pagesEl: HTMLElement): HTMLImageElement[] {
  return [...pagesEl.querySelectorAll<HTMLImageElement>('.page img')];
}

/** Failed images: retry, then swap to the fallback host (same strategy as the site). */
export function bindImageRetry(pagesEl: HTMLElement) {
  for (const img of pageImages(pagesEl)) {
    img.addEventListener('load', () => img.parentElement!.classList.add('ld'));
    img.addEventListener('error', () => {
      const tries = Number(img.dataset.tries || 0) + 1;
      img.dataset.tries = String(tries);
      if (tries > 4 || img.src.startsWith('blob:')) return img.parentElement!.classList.add('broken');
      setTimeout(() => {
        const base = img.src.split('?')[0];
        img.src = tries >= 2 && !img.dataset.swapped ? ((img.dataset.swapped = '1'), withFallbackHost(base)) : `${base}?r=${tries}`;
      }, 700 * tries);
    });
  }
}

/** Resolves once the images have loaded or failed (8 s at most), i.e. when the layout above a page is stable. */
export function settle(imgs: HTMLImageElement[]): Promise<void> {
  const all = Promise.all(
    imgs.map((i) => (i.complete ? null : new Promise((r) => (i.addEventListener('load', r, { once: true }), i.addEventListener('error', r, { once: true }))))),
  );
  return Promise.race([all.then(() => undefined), new Promise<void>((r) => setTimeout(r, 8000))]);
}
