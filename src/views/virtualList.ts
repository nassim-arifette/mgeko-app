export interface VirtualList<T> {
  /** Replaces the items (e.g. after a sort) and redraws the window. */
  setItems(items: T[]): void;
  /** Re-applies `paint` to the rows currently in the DOM. */
  repaint(): void;
  /** Recomputes the window (after a resize, or when the list becomes visible again). */
  refresh(): void;
  destroy(): void;
}

/**
 * Windowed list for the page scroll: only the rows near the viewport are in the DOM, the rest is
 * padding. Rows must all have the same height (set in CSS); the list may be a multi-column grid.
 */
export function virtualList<T>(
  ul: HTMLElement,
  opts: { items: T[]; key: (item: T) => string; html: (item: T) => string; paint: (row: HTMLElement, item: T) => void; rowHeight: number; overscan?: number },
): VirtualList<T> {
  const overscan = opts.overscan ?? 8;
  const rows = new Map<string, HTMLElement>();
  const padBottom = parseFloat(getComputedStyle(ul).paddingBottom) || 0;
  let items = opts.items;
  let rowH = opts.rowHeight;
  let from = -1;
  let to = -1;
  let cols = 1;

  const make = (item: T) => {
    const t = document.createElement('template');
    t.innerHTML = opts.html(item).trim();
    return t.content.firstElementChild as HTMLElement;
  };

  const refresh = (force = false) => {
    if (!ul.isConnected || ul.offsetParent === null) return;
    const cs = getComputedStyle(ul);
    const nCols = cs.display === 'grid' ? Math.max(1, cs.gridTemplateColumns.split(' ').length) : 1;
    const first = ul.firstElementChild as HTMLElement | null;
    const h = first?.offsetHeight || rowH;
    if (nCols !== cols || h !== rowH) force = true;
    cols = nCols;
    rowH = h;
    const total = Math.ceil(items.length / cols);
    // Content row r sits at `top + r * rowH` in the viewport, whatever the current padding is.
    const top = ul.getBoundingClientRect().top;
    const a = Math.max(0, Math.min(total, Math.floor(-top / rowH) - overscan));
    const b = Math.max(a, Math.min(total, Math.ceil((window.innerHeight - top) / rowH) + overscan));
    if (!force && a === from && b === to) return;
    from = a;
    to = b;
    const slice = items.slice(a * cols, b * cols);
    const keep = new Set(slice.map(opts.key));
    for (const [k, node] of rows) {
      if (keep.has(k)) continue;
      node.remove();
      rows.delete(k);
    }
    let at = ul.firstElementChild;
    for (const item of slice) {
      const k = opts.key(item);
      let node = rows.get(k);
      if (!node) {
        node = make(item);
        rows.set(k, node);
        opts.paint(node, item);
      }
      if (node === at) at = at!.nextElementSibling;
      else ul.insertBefore(node, at);
    }
    ul.style.paddingTop = `${a * rowH}px`;
    ul.style.paddingBottom = `${(total - b) * rowH + padBottom}px`;
  };

  let raf = 0;
  const onScroll = () => {
    if (raf) return;
    raf = requestAnimationFrame(() => {
      raf = 0;
      refresh();
    });
  };
  window.addEventListener('scroll', onScroll, { passive: true });
  window.addEventListener('resize', onScroll);
  refresh(true);
  // The first pass used the nominal row height; correct it now that a real row can be measured.
  refresh();

  return {
    setItems(next) {
      items = next;
      refresh(true);
    },
    repaint() {
      const byKey = new Map(items.slice(from * cols, to * cols).map((i) => [opts.key(i), i]));
      for (const [k, node] of rows) {
        const item = byKey.get(k);
        if (item !== undefined) opts.paint(node, item);
      }
    },
    refresh: () => refresh(),
    destroy() {
      cancelAnimationFrame(raf);
      window.removeEventListener('scroll', onScroll);
      window.removeEventListener('resize', onScroll);
    },
  };
}
