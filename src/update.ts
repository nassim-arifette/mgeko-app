import { logError } from './log';
import { Capacitor, CapacitorHttp } from '@capacitor/core';
import { android } from './http';
import { installApk } from './native';
import { settings } from './store';
import { confirmSheet, toast } from './ui';

const REPO = 'nassim-arifette/mgeko-app';

export interface AppUpdate {
  version: string;
  notes: string;
  /** Direct address of the release APK. */
  url: string;
}

const parts = (v: string) =>
  v
    .replace(/^v/, '')
    .split('.')
    .map((n) => parseInt(n, 10) || 0);
export function isNewer(a: string, b: string): boolean {
  const x = parts(a);
  const y = parts(b);
  for (let i = 0; i < 3; i++) if ((x[i] ?? 0) !== (y[i] ?? 0)) return (x[i] ?? 0) > (y[i] ?? 0);
  return false;
}

const apkUrl = (tag: string) => `https://github.com/${REPO}/releases/download/${tag}/mgeko-${tag}.apk`;

/** Latest tag from the public "latest release" redirect, which has no API rate limit. */
async function latestTagFromRedirect(): Promise<string | null> {
  const r = await CapacitorHttp.get({ url: `https://github.com/${REPO}/releases/latest`, disableRedirects: true });
  const loc = Object.entries(r.headers ?? {}).find(([k]) => k.toLowerCase() === 'location')?.[1] ?? r.url ?? '';
  return loc.match(/\/releases\/tag\/([^/?#]+)/)?.[1] ?? null;
}

/** Latest GitHub release if it is newer than this build, else null. */
export async function checkForUpdate(): Promise<AppUpdate | null> {
  if (Capacitor.isNativePlatform()) {
    const tag = await latestTagFromRedirect().catch(() => null);
    if (tag) return isNewer(tag, __APP_VERSION__) ? { version: tag.replace(/^v/, ''), notes: '', url: apkUrl(tag) } : null;
  }
  const r = await fetch(`https://api.github.com/repos/${REPO}/releases/latest`, { headers: { Accept: 'application/vnd.github+json' } });
  const d = (await r.json().catch(() => ({}))) as { tag_name?: string; body?: string; assets?: { name: string; browser_download_url: string }[] };
  if (!r.ok || !d.tag_name) throw new Error(`Could not check for updates (GitHub ${r.status})`);
  if (!isNewer(d.tag_name, __APP_VERSION__)) return null;
  return { version: d.tag_name.replace(/^v/, ''), notes: d.body ?? '', url: d.assets?.find((a) => a.name.endsWith('.apk'))?.browser_download_url ?? apkUrl(d.tag_name) };
}

let installing = false;
/** Asks, then downloads the APK and opens the installer. */
export async function offerUpdate(u: AppUpdate, onState?: (text: string) => void): Promise<void> {
  if (installing) return;
  if (!android) {
    // On iOS a new version is installed from Xcode or TestFlight; in a browser the page is simply reloaded.
    (onState ?? toast)(`Version ${u.version} is available.`);
    return;
  }
  const notes = u.notes.replace(/[#*`]/g, '').slice(0, 400) || `You have v${__APP_VERSION__}. Your data is kept.`;
  if (!(await confirmSheet(`Update to v${u.version}?`, notes, 'Download and install'))) return;
  installing = true;
  const say = onState ?? ((t: string) => toast(t));
  try {
    say('Downloading update…');
    let shown = -1;
    await installApk(u.url, (p) => {
      const step = Math.floor(p / 25) * 25;
      if (onState) onState(`Downloading update… ${p} %`);
      else if (step !== shown && step > 0 && step < 100) toast(`Downloading update… ${(shown = step)} %`);
    });
    say('Update downloaded: confirm the installation.');
  } catch (e) {
    say(e instanceof Error ? e.message : String(e));
  } finally {
    installing = false;
  }
}

/** Checks for a new release when the app starts (at most once per launch). */
export async function autoUpdate() {
  // Only Android can install a release file by itself.
  if (!android || !settings().autoUpdate || !navigator.onLine) return;
  const u = await checkForUpdate().catch((e) => (logError('update.check', e), null));
  if (u) await offerUpdate(u);
}
