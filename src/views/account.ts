import { changeCommentName, login, logout, profile, signup, updateAccount, uploadAvatar, type Profile } from '../api';
import { currentSession, refreshSession, setSession } from '../account';
import { clearSiteCookies } from '../http';
import { back, type Ctx } from '../router';
import * as store from '../store';
import { confirmSheet, esc, icon, toast } from '../ui';
import { android, ios } from '../http';
import { checkChaptersNow, setChapterNotifications } from '../native';
import { checkForUpdate, offerUpdate } from '../update';
import { exportBackup } from '../backup';
import { connected } from '../trackers';
import { clearLog, getLog, logError } from '../log';

let mode: 'login' | 'signup' = 'login';
let prof: Profile | null = null;
let logOpen = false;

export function accountView({ el }: Ctx) {
  const draw = () => {
    const s = currentSession();
    const st = store.settings();
    el.innerHTML = `
      <header class="topbar"><button class="icon-btn" id="back" aria-label="Back">${icon('back')}</button><h1>Account & settings</h1></header>
      <section class="panel">
        ${
          s.loggedIn
            ? `<div class="profile"><span class="avatar big on"><b>${esc((s.user ?? '?').slice(0, 1).toUpperCase())}</b></span>
                <div><div class="row-title">${esc(s.user)}</div><div class="row-sub">Signed in to mgeko.cc</div></div></div>
               <p class="muted small">Favorites added in the app are also saved to your account. You can import your existing bookmarks from the Library.</p>
               <div class="stack"><a class="btn" href="#/notifications">${icon('bell')} Notifications</a>
               <a class="btn" href="#/library">${icon('library')} Open library</a>
               <button class="btn danger ghost" id="logout">${icon('logout')} Sign out</button></div>`
            : `<div class="seg wide" id="mode"><button data-m="login" class="${mode === 'login' ? 'on' : ''}">Sign in</button><button data-m="signup" class="${mode === 'signup' ? 'on' : ''}">Create account</button></div>
               <form id="auth" class="form" autocomplete="on">
                 <label>Username<input name="user" required autocomplete="username" autocapitalize="off" spellcheck="false"></label>
                 ${mode === 'signup' ? `<label>Email<input name="email" type="email" required autocomplete="email"></label>` : ''}
                 <label>Password<input name="pass" type="password" required ${mode === 'signup' ? 'minlength="8"' : ''} autocomplete="${mode === 'signup' ? 'new-password' : 'current-password'}"></label>
                 <p class="form-error" id="err" hidden></p>
                 <button class="btn primary" type="submit" id="submit">${mode === 'login' ? 'Sign in' : 'Create account'}</button>
               </form>
               <p class="muted small">Optional: without an account, your library, history and downloads stay on your phone.</p>`
        }
      </section>

      ${
        s.loggedIn
          ? `<h2 class="panel-title">Profile</h2>
      <section class="panel" id="profile">${
        prof
          ? `<form class="form" id="acct">
               <label>Email<input name="email" type="email" required autocomplete="email" value="${esc(prof.email)}"></label>
               <label>New password <small class="muted">leave empty to keep the current one</small><input name="pass" type="password" minlength="8" autocomplete="new-password"></label>
               <label>Confirm new password<input name="pass2" type="password" autocomplete="new-password"></label>
               <button class="btn primary" type="submit">Save email & password</button>
             </form>
             <hr class="sep">
             ${
               prof.commentName === null
                 ? `<p class="muted small">Your comment profile (display name and avatar) is created by mgeko when you post your first comment.</p>`
                 : `<div class="profile"><img class="avatar big" id="avImg" src="${esc(prof.avatar)}" alt="" referrerpolicy="no-referrer" onerror="this.style.visibility='hidden'">
                    <label class="btn" for="avFile">${icon('edit')} Change avatar</label><input type="file" id="avFile" accept="image/*" hidden></div>
                    <form class="form" id="cname"><label>Name shown on comments<input name="name" required maxlength="40" value="${esc(prof.commentName)}"></label>
                    <button class="btn" type="submit">Save name</button></form>`
             }`
          : `<div class="spinner"></div>`
      }</section>`
          : ''
      }

      <h2 class="panel-title">Reading</h2>
      <section class="panel list">
        ${toggle('safeMode', 'Hide adult content', 'NSFW filter when browsing', st.safeMode)}
        ${toggle('readerGap', 'Gap between pages', 'Visually separates pages in the reader', st.readerGap)}
        ${select('readerMode', 'Reading mode', 'Also available from the reader', st.readerMode, [
          ['vertical', 'Vertical scroll'],
          ['paged-ltr', 'Page by page · left to right'],
          ['paged-rtl', 'Page by page · right to left'],
        ])}
        ${toggle('keepScreenOn', 'Keep screen on', 'While reading', st.keepScreenOn)}
      </section>

      <h2 class="panel-title">Downloads</h2>
      <section class="panel list">
        ${toggle('wifiOnlyDownloads', 'Download on Wi-Fi only', 'Queued chapters wait for a Wi-Fi connection', st.wifiOnlyDownloads)}
        ${select('downloadDir', 'Storage location', 'For new downloads; existing ones stay where they are', st.downloadDir, [
          ['app', 'App storage (private)'],
          ['documents', ios ? 'Files app (On My iPhone › Mgeko)' : 'Documents/Mgeko (visible in Files)'],
        ])}
      </section>

      ${
        ios
          ? ''
          : `<h2 class="panel-title">Notifications</h2>
      <section class="panel list">
        <label class="list-item toggle"><span><b>New chapter notifications</b><small>Checks your library series in the background about every 2 hours</small></span>
          <input type="checkbox" id="notify" ${st.notifyNewChapters ? 'checked' : ''}><i class="switch"></i></label>
      </section>`
      }

      <h2 class="panel-title">Data</h2>
      <section class="panel list">
        <a class="list-item" href="#/trackers"><span><b>Tracking</b><small>${
          connected().length
            ? `Connected: ${connected()
                .map((t) => t.name)
                .join(', ')}`
            : 'Export your progress to MyAnimeList, AniList or Kitsu'
        }</small></span>${icon('chevronRight')}</a>
        <button class="list-item" id="export"><span>Export backup to a file</span>${icon('chevronRight')}</button>
        <label class="list-item" for="importFile"><span>Import a backup file</span>${icon('chevronRight')}</label>
        <input type="file" id="importFile" accept=".json,application/json" hidden>
      </section>

      <h2 class="panel-title">App</h2>
      <section class="panel list">
        <button class="list-item" id="checkUpdate"><span><b>Check for updates</b><small id="updState">Installed: v${__APP_VERSION__}</small></span>${icon('chevronRight')}</button>
        ${
          android
            ? `<label class="list-item toggle"><span><b>Check for updates at launch</b><small>Offers to download and install new versions</small></span>
          <input type="checkbox" id="autoUpdate" ${st.autoUpdate ? 'checked' : ''}><i class="switch"></i></label>`
            : ''
        }
        <button class="list-item" id="showLog"><span><b>Error log</b><small>${getLog().length ? `${getLog().length} recorded problem${getLog().length !== 1 ? 's' : ''}` : 'No problem recorded'}</small></span>${icon('chevronRight')}</button>
      </section>
      ${
        logOpen
          ? `<section class="panel log">${
              getLog()
                .map(
                  (e) =>
                    `<div class="log-item"><b>${esc(e.context)}${e.count > 1 ? ` ×${e.count}` : ''}</b><small>${esc(new Date(e.at).toLocaleString('en-GB'))}</small><p>${esc(e.message)}</p></div>`,
                )
                .join('') || '<p class="muted small center">Nothing recorded.</p>'
            }${getLog().length ? '<div class="center"><button class="btn" id="clearLog">Clear log</button></div>' : ''}</section>`
          : ''
      }
      <p class="muted small center">Mgeko · unofficial personal app · v${__APP_VERSION__}</p>
    `;
  };
  draw();
  const loadProfile = () => {
    if (!currentSession().loggedIn) return;
    profile()
      .then((p) => {
        prof = p;
        draw();
      })
      .catch(() => {
        const box = el.querySelector('#profile');
        if (box && !prof) box.innerHTML = '<p class="muted small">Could not load your profile.</p>';
      });
  };
  loadProfile();

  el.addEventListener('change', async (e) => {
    const t = e.target as HTMLInputElement;
    if (t.id === 'avFile' && t.files?.[0]) {
      toast('Uploading avatar…');
      try {
        const url = await uploadAvatar(t.files[0]);
        if (prof) prof.avatar = url;
        el.querySelector<HTMLImageElement>('#avImg')!.src = url;
        toast('Avatar updated');
      } catch (err) {
        toast(err instanceof Error ? err.message : String(err));
      }
      return;
    }
    if (t.dataset.setting) store.updateSettings({ [t.dataset.setting]: t.checked });
    if (t.dataset.select) store.updateSettings({ [t.dataset.select]: t.value });
    if (t.id === 'autoUpdate') store.updateSettings({ autoUpdate: t.checked });
    if (t.id === 'notify') {
      const ok = await setChapterNotifications(t.checked).catch(() => false);
      if (!ok) {
        t.checked = false;
        toast('Notifications are blocked: allow them for Mgeko in Android settings.');
      } else if (t.checked) void checkChaptersNow().catch((err) => logError('notifications.check', err));
    }
    if (t.id === 'importFile' && t.files?.[0]) {
      try {
        store.importData(await t.files[0].text());
        toast('Backup imported');
      } catch (err) {
        toast('Import failed: ' + (err instanceof Error ? err.message : String(err)));
      }
      t.value = '';
    }
  });
  el.addEventListener('click', async (e) => {
    const t = e.target as HTMLElement;
    if (t.closest('#showLog')) {
      logOpen = !logOpen;
      draw();
      if (logOpen) el.querySelector('.log')?.scrollIntoView({ behavior: 'smooth', block: 'start' });
      return;
    }
    if (t.closest('#clearLog')) {
      clearLog();
      return draw();
    }
    if (t.closest('#back')) return back();
    const m = t.closest<HTMLElement>('[data-m]')?.dataset.m;
    if (m) {
      mode = m as typeof mode;
      return draw();
    }
    if (t.closest('#logout') && (await confirmSheet('Sign out?', 'Your local data is kept.', 'Sign out', true))) {
      await logout();
      await clearSiteCookies();
      setSession({ loggedIn: false, user: null });
      await refreshSession().catch(() => undefined);
      prof = null;
      toast('Signed out');
      return draw();
    }
    if (t.closest('#export')) {
      try {
        toast(await exportBackup());
      } catch (err) {
        toast('Export failed: ' + (err instanceof Error ? err.message : String(err)));
      }
      return;
    }
    if (t.closest('#checkUpdate')) {
      const state = el.querySelector<HTMLElement>('#updState')!;
      state.textContent = 'Checking…';
      try {
        const u = await checkForUpdate();
        if (!u) return void (state.textContent = `Up to date (v${__APP_VERSION__})`);
        state.textContent = `v${u.version} is available`;
        await offerUpdate(u, (text) => (state.textContent = text));
      } catch (err) {
        state.textContent = err instanceof Error ? err.message : String(err);
      }
    }
  });
  el.addEventListener('submit', async (e) => {
    e.preventDefault();
    const form = e.target as HTMLFormElement;
    const fd = new FormData(form);
    if (form.id === 'acct' || form.id === 'cname') {
      const b = form.querySelector<HTMLButtonElement>('[type=submit]')!;
      b.disabled = true;
      try {
        if (form.id === 'cname') {
          const name = String(fd.get('name')).trim();
          await changeCommentName(name);
          if (prof) prof.commentName = name;
          toast('Comment name updated');
        } else {
          const pass = String(fd.get('pass'));
          if (pass !== String(fd.get('pass2'))) throw new Error('Passwords do not match.');
          const email = await updateAccount(String(fd.get('email')).trim(), pass);
          if (prof) prof.email = email;
          toast(pass ? 'Email & password saved' : 'Email saved');
          form.querySelectorAll<HTMLInputElement>('[type=password]').forEach((i) => (i.value = ''));
        }
      } catch (ex) {
        toast(ex instanceof Error ? ex.message : String(ex));
      } finally {
        b.disabled = false;
      }
      return;
    }
    const btn = el.querySelector<HTMLButtonElement>('#submit')!;
    const err = el.querySelector<HTMLElement>('#err')!;
    btn.disabled = true;
    btn.innerHTML = '<span class="spinner sm"></span>';
    err.hidden = true;
    try {
      const user = String(fd.get('user')).trim();
      const pass = String(fd.get('pass'));
      if (mode === 'login') {
        const s = await login(user, pass);
        if (!s.loggedIn) throw new Error('Wrong username or password.');
        setSession(s);
      } else {
        const r = await signup(user, String(fd.get('email')).trim(), pass);
        if (!r.session.loggedIn) {
          const s = await login(user, pass);
          if (!s.loggedIn) throw new Error(r.message || 'Sign-up rejected (username taken?).');
          setSession(s);
        } else setSession(r.session);
      }
      toast(`Welcome ${currentSession().user ?? ''}!`);
      draw();
      loadProfile();
    } catch (ex) {
      err.textContent = ex instanceof Error ? ex.message : String(ex);
      err.hidden = false;
      btn.disabled = false;
      btn.textContent = mode === 'login' ? 'Sign in' : 'Create account';
    }
  });
}

function select(key: string, title: string, sub: string, value: string, options: [string, string][]) {
  return `<label class="list-item col"><span><b>${esc(title)}</b><small>${esc(sub)}</small></span>
    <select data-select="${key}">${options.map(([k, l]) => `<option value="${k}" ${k === value ? 'selected' : ''}>${esc(l)}</option>`).join('')}</select></label>`;
}

function toggle(key: string, title: string, sub: string, on: boolean) {
  return `<label class="list-item toggle"><span><b>${esc(title)}</b><small>${esc(sub)}</small></span>
    <input type="checkbox" data-setting="${key}" ${on ? 'checked' : ''}><i class="switch"></i></label>`;
}
