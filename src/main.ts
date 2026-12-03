import { handleAuthUrl, startTrackerSync } from './trackers';
import { trackersView } from './views/trackers';
import './style.css';
import { App } from '@capacitor/app';
import { StatusBar, Style } from '@capacitor/status-bar';
import { android, initHttpCache, native } from './http';
import { logError } from './log';
import { toast } from './ui';
import { initDownloads } from './downloads';
import { hydrate } from './store';
import { route, start, isRoot, navigate } from './router';
import { refreshSession } from './account';
import { initChapterNotifications } from './native';
import { flushPending, syncBookmarks } from './sync';
import { autoUpdate } from './update';
import { homeView } from './views/home';
import { browseView } from './views/browse';
import { mangaView } from './views/manga';
import { readerView } from './views/reader';
import { libraryView } from './views/library';
import { historyView } from './views/history';
import { downloadsView } from './views/downloads';
import { accountView } from './views/account';
import { commentsView } from './views/comments';
import { notificationsView } from './views/notifications';

route('/', homeView, { tab: 'home', refresh: 'reload' });
route('/browse', browseView, { tab: 'browse', refresh: 'reload' });
route('/manga/:slug', mangaView, { refresh: 'reload' });
route('/read/:slug/:chapter', readerView, { immersive: true });
route('/library', libraryView, { tab: 'library', refresh: 'event' });
route('/comments/:loc', commentsView, { refresh: 'reload' });
route('/notifications', notificationsView, { refresh: 'reload' });
route('/history', historyView, { tab: 'history' });
route('/downloads', downloadsView, { tab: 'downloads' });
route('/account', accountView);
route('/trackers', trackersView);

if (native) {
  StatusBar.setStyle({ style: Style.Dark }).catch((e) => logError('statusBar', e));
  if (android) StatusBar.setBackgroundColor({ color: '#0d0e12' }).catch((e) => logError('statusBar', e));
  if (android)
    App.addListener('backButton', () => {
      const sheet = document.querySelector('.sheet-backdrop');
      if (sheet) return (sheet as HTMLElement).click();
      if (isRoot()) App.exitApp();
      else history.back();
    });
}

if (native) {
  // Opened from a "new chapter" notification: mgeko://manga/{slug}
  const open = (url?: string) => {
    if (url && /^mgeko:\/\/(anilist|mal)\b/.test(url)) {
      void handleAuthUrl(url)
        .then((t) => {
          toast(`${t?.name} connected`);
          navigate('#/trackers');
        })
        .catch((e) => {
          logError('trackers.signIn', e);
          toast(e instanceof Error ? e.message : String(e));
        });
      return;
    }
    const slug = url?.match(/^mgeko:\/\/manga\/([^/?#]+)/)?.[1];
    if (slug) navigate('#/manga/' + slug);
  };
  App.addListener('appUrlOpen', (e) => open(e.url));
  void App.getLaunchUrl().then((r) => open(r?.url));
}

// Failures nobody handles end up in the error log instead of only in the console.
window.addEventListener('error', (e) => logError('window.error', e.error ?? e.message));
window.addEventListener('unhandledrejection', (e) => logError('unhandledrejection', e.reason));

// Keep the account and the app in step: send offline changes, then follow the account bookmarks.
const syncAccount = () =>
  flushPending()
    .then(syncBookmarks)
    .catch((e) => logError('sync.account', e));

async function boot() {
  // The store is synchronous for the views, so its data must be in memory before the first screen is drawn.
  await Promise.all([hydrate(), initHttpCache()]);
  initDownloads();
  start();
  startTrackerSync();
  void refreshSession()
    .then(syncAccount)
    .catch((e) => logError('account.refreshSession', e));
  window.addEventListener('online', () => void syncAccount());
  document.addEventListener('visibilitychange', () => document.visibilityState === 'visible' && void syncAccount());
  initChapterNotifications();
  window.setTimeout(() => void autoUpdate().catch((e) => logError('update.auto', e)), 2500);
}
void boot();
