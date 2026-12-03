import * as store from '../../store';

const MIN = 0.5;
const MAX = 3;
const clamp = (z: number) => Math.min(MAX, Math.max(MIN, z));

export interface Zoom {
  /** Buttons and percentage field for the reading options sheet. */
  controlsHtml: string;
  /** Wires the controls of `controlsHtml` once they are in `sheet`. */
  bindControls(sheet: HTMLElement): void;
}

/**
 * Zoom: 1 = fit width (vertical) or fit screen (paged). Changed with a two-finger pinch on the pages,
 * or from the options sheet (− / + / Reset buttons, or a typed percentage from 50 to 300).
 */
export function setupZoom(pagesEl: HTMLElement, paged: boolean): Zoom {
  let zoom = clamp(store.settings().readerZoom || 1);
  const apply = (z: number, cy = window.innerHeight / 2) => {
    const f = paged ? 0 : (window.scrollY + cy) / Math.max(1, document.documentElement.scrollHeight);
    zoom = clamp(z);
    pagesEl.style.setProperty('--z', String(zoom));
    pagesEl.classList.toggle('zoomed', Math.abs(zoom - 1) > 0.001);
    if (!paged) window.scrollTo({ top: f * document.documentElement.scrollHeight - cy });
  };
  const commit = () => {
    if (Math.abs(zoom - 1) < 0.07) apply(1);
    store.updateSettings({ readerZoom: Math.round(zoom * 20) / 20 });
  };
  apply(zoom);

  let pinch: { d: number; z: number } | null = null;
  const dist = (t: TouchList) => Math.hypot(t[0].clientX - t[1].clientX, t[0].clientY - t[1].clientY);
  pagesEl.addEventListener('touchstart', (e) => e.touches.length === 2 && (pinch = { d: dist(e.touches), z: zoom }), { passive: true });
  pagesEl.addEventListener(
    'touchmove',
    (e) => {
      if (!pinch || e.touches.length !== 2) return;
      e.preventDefault();
      apply((pinch.z * dist(e.touches)) / pinch.d, (e.touches[0].clientY + e.touches[1].clientY) / 2);
    },
    { passive: false },
  );
  const endPinch = () => pinch && ((pinch = null), commit());
  pagesEl.addEventListener('touchend', endPinch);
  pagesEl.addEventListener('touchcancel', endPinch);

  return {
    controlsHtml: `<h4>Zoom</h4>
      <div class="zoom-row"><button class="btn" data-z="-0.25">−</button><label class="zoom-num"><input id="zval" type="number" inputmode="numeric" min="50" max="300" step="5" aria-label="Zoom percentage"><span>%</span></label><button class="btn" data-z="0.25">+</button><button class="btn ghost" data-z="0">Reset</button></div>
      <p class="muted small">Type a value from 50 to 300, or pinch with two fingers.</p>`,
    bindControls(sheet) {
      const zval = sheet.querySelector<HTMLInputElement>('#zval')!;
      const show = () => (zval.value = String(Math.round(zoom * 100)));
      show();
      // Type a percentage (50–300) and validate with Enter or by leaving the field.
      zval.addEventListener('change', () => {
        const n = Number(zval.value);
        if (Number.isFinite(n) && n > 0) {
          apply(n / 100);
          store.updateSettings({ readerZoom: zoom });
        }
        show();
      });
      zval.addEventListener('keydown', (e) => e.key === 'Enter' && zval.blur());
      sheet.addEventListener('click', (e) => {
        const z = (e.target as HTMLElement).closest<HTMLElement>('[data-z]')?.dataset.z;
        if (z === undefined) return;
        apply(z === '0' ? 1 : zoom + Number(z));
        commit();
        show();
      });
    },
  };
}
