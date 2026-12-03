import { SITE } from '../http';

export interface MangaCard {
  slug: string;
  title: string;
  cover: string;
  latest?: string;
  rating?: number;
  description?: string;
  badge?: string;
  views?: string;
  /** All-time views. */
  popularity?: number;
  /** Times readers recommended it for another series (site recommendations). */
  recommended?: number;
  updated?: string;
}

export const IMG_BASE = 'https://imgsrv5.com';
const COVER_BASE = 'https://imgsrv5.com/avatar/288x412';

export const txt = (el: Element | null | undefined) => (el?.textContent ?? '').replace(/\s+/g, ' ').trim();

export function mangaSlugFromHref(href: string | null): string | null {
  const m = href?.match(/\/manga\/([^/?#]+)/);
  return m ? m[1] : null;
}

export function chapterIdFromHref(href: string | null): string | null {
  const m = href?.match(/\/reader\/[a-z]+\/([^/?#]+)/);
  return m ? m[1] : null;
}

/** "45-eng-li" -> "Chapter 45", "44-5-eng-li" -> "Chapter 44.5". */
export function chapterLabel(raw: string): string {
  let s = raw
    .trim()
    .replace(/^.*-chapter-/, '')
    .replace(/(-eng)?(-li)?$/i, '')
    .replace(/-eng-?.*$/i, '');
  if (/^\d+(-\d+)?$/.test(s)) return 'Chapter ' + s.replace('-', '.');
  s = s.replace(/-/g, ' ').trim();
  return s ? s.charAt(0).toUpperCase() + s.slice(1) : raw;
}

export function absCover(src: string | null | undefined): string {
  if (!src) return '';
  if (src.startsWith('http')) return src;
  if (src.startsWith('/media/')) return COVER_BASE + src;
  return SITE + src;
}

export function imgSrc(img: Element | null): string {
  if (!img) return '';
  const ds = img.getAttribute('data-src');
  const s = ds && !ds.includes('placeholder') ? ds : img.getAttribute('src');
  return absCover(s);
}

export function numOrNull(s: string | null | undefined): number | null {
  const n = s == null ? NaN : Number(s);
  return Number.isFinite(n) ? n : null;
}

export function parseHtml(html: string): Document {
  return new DOMParser().parseFromString(html, 'text/html');
}
