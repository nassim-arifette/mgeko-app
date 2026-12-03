import { logError } from './log';
import { registerPlugin } from '@capacitor/core';
import { android, invalidate, SITE } from './http';
import { session, type Session } from './api';
import * as store from './store';

interface UpdatesPlugin {
  setLibrary(o: { library: string }): Promise<void>;
  configure(o: { enabled: boolean; hours: number }): Promise<void>;
  checkNow(): Promise<void>;
  requestPermission(): Promise<{ granted: boolean }>;
  installUpdate(o: { url: string }): Promise<{ needsPermission?: boolean } | void>;
  addListener(event: 'updateProgress', cb: (p: { percent: number }) => void): Promise<{ remove(): Promise<void> }>;
}
const Updates = registerPlugin<UpdatesPlugin>('Updates');

/** Gives the background checker the library with the newest chapter number known for each series. */
function pushLibrary() {
  const lib: Record<string, { title: string; latest: string }> = {};
  for (const e of Object.values(store.library())) lib[e.slug] = { title: e.title, latest: (e.latestChapter ?? '').replace(/^Chapter\s+/i, '') };
  return Updates.setLibrary({ library: JSON.stringify(lib) });
}

let timer: number | undefined;
export function initChapterNotifications() {
  if (!android) return;
  const apply = () => {
    void pushLibrary().catch((e) => logError('native.pushLibrary', e));
    void Updates.configure({ enabled: store.settings().notifyNewChapters, hours: 2 }).catch((e) => logError('native.configure', e));
  };
  apply();
  store.onStoreChange(() => {
    clearTimeout(timer);
    timer = window.setTimeout(apply, 1500);
  });
}

/** Turns new-chapter notifications on or off; returns false when Android refused the permission. */
export async function setChapterNotifications(on: boolean): Promise<boolean> {
  if (on && android && !(await Updates.requestPermission()).granted) return false;
  store.updateSettings({ notifyNewChapters: on });
  return true;
}

export const checkChaptersNow = () => (android ? Updates.checkNow() : Promise.resolve());

/** Downloads a release APK and opens Android's installer (Android always asks for confirmation). */
export async function installApk(url: string, onProgress?: (percent: number) => void): Promise<void> {
  if (!android) {
    window.open(url, '_blank');
    return;
  }
  const sub = onProgress ? await Updates.addListener('updateProgress', (p) => onProgress(p.percent)) : null;
  try {
    const r = await Updates.installUpdate({ url });
    if (r && r.needsPermission) {
      // Android opened its "Install unknown apps" screen: continue once the user comes back to the app.
      onProgress?.(0);
      await new Promise<void>((resolve) => {
        const back = () => {
          if (document.visibilityState !== 'visible') return;
          document.removeEventListener('visibilitychange', back);
          resolve();
        };
        document.addEventListener('visibilitychange', back);
      });
      const again = await Updates.installUpdate({ url });
      if (again && again.needsPermission) throw new Error('Allow Mgeko to install apps, then check for updates again.');
    }
  } finally {
    void sub?.remove();
  }
}

interface SiteLoginPlugin {
  open(o: { url: string; light: boolean }): Promise<void>;
  close(): Promise<void>;
  addListener(event: 'page', cb: () => void): Promise<{ remove(): Promise<void> }>;
}
const SiteLogin = registerPlugin<SiteLoginPlugin>('SiteLogin');

/**
 * Android: signs in on the site's own page, where the phone's password manager offers the
 * credentials saved for mgeko.cc. Resolves once signed in or when the page is closed.
 */
export async function siteLogin(): Promise<Session> {
  let done = false;
  const sub = await SiteLogin.addListener('page', async () => {
    if (done || !(await session()).loggedIn) return;
    done = true;
    SiteLogin.close().catch((e) => logError('siteLogin', e));
  });
  try {
    await SiteLogin.open({ url: `${SITE}/portal/api/login/`, light: document.documentElement.dataset.theme === 'light' });
  } finally {
    sub.remove().catch(() => undefined);
  }
  invalidate();
  return session();
}
