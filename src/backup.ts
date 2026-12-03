import { Directory, Encoding, Filesystem } from '@capacitor/filesystem';
import { Share } from '@capacitor/share';
import { native } from './http';
import { exportData } from './store';

/** Saves the backup as a JSON file and offers to share it; returns a message for the user. */
export async function exportBackup(): Promise<string> {
  const name = `mgeko-backup-${new Date().toISOString().slice(0, 10)}.json`;
  const json = exportData();
  if (!native) {
    const a = document.createElement('a');
    a.href = URL.createObjectURL(new Blob([json], { type: 'application/json' }));
    a.download = name;
    a.click();
    return `Saved ${name}`;
  }
  const path = `Mgeko/${name}`;
  await Filesystem.writeFile({ path, directory: Directory.Documents, data: json, encoding: Encoding.UTF8, recursive: true });
  // Sharing needs a file the share target can read: use a copy in the app cache.
  const tmp = await Filesystem.writeFile({ path: name, directory: Directory.Cache, data: json, encoding: Encoding.UTF8 });
  void Share.share({ title: name, files: [tmp.uri] }).catch(() => undefined);
  return `Saved to Documents/${path}`;
}
