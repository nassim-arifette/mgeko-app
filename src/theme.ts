import { StatusBar, Style } from '@capacitor/status-bar';
import { android, native } from './http';
import { logError } from './log';
import { settings } from './store';

const prefersLight = matchMedia('(prefers-color-scheme: light)');

/** Applies the Theme setting; the reader stays dark in both themes. */
export function applyTheme() {
  const choice = settings().theme;
  const light = choice === 'light' || (choice === 'system' && prefersLight.matches);
  document.documentElement.dataset.theme = light ? 'light' : 'dark';
  syncStatusBar();
}

export function syncStatusBar() {
  const light = document.documentElement.dataset.theme === 'light' && !document.body.classList.contains('immersive');
  const color = light ? '#f5f6f9' : '#0d0e12';
  document.querySelector('meta[name="theme-color"]')?.setAttribute('content', color);
  if (!native) return;
  StatusBar.setStyle({ style: light ? Style.Light : Style.Dark }).catch((e) => logError('statusBar', e));
  if (android) StatusBar.setBackgroundColor({ color }).catch((e) => logError('statusBar', e));
}

prefersLight.addEventListener('change', applyTheme);
