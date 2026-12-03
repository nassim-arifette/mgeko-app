import { changeCommentName, login, logout, profile, signup, updateAccount, uploadAvatar, type Profile } from '../api';
import { currentSession, refreshSession, setSession } from '../account';
import { clearSiteCookies } from '../http';
import { back, type Ctx } from '../router';
import { applyTheme } from '../theme';
import * as store from '../store';
import { confirmSheet, esc, icon, toast } from '../ui';
import { android, ios } from '../http';
import { checkChaptersNow, setChapterNotifications, siteLogin } from '../native';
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
      <header class="topbar"><button class="icon-btn" id="back" aria-label="Back">${icon('back')}</button><h1>Settings</h1></header>
      <section class="panel">
        ${
          s.loggedIn
            ? `<div class="profile"><span class="avatar big on"><b>${esc((s.user ?? '?').slice(0, 1).toUpperCase())}</b></span>
                <div class="row-title">${esc(s.user)}</div>
                <button class="btn danger ghost" id="logout">Sign out</button></div>`
            : `<div class="seg wide" id="mode"><button data-m="login" class="${mode === 'login' ? 'on' : ''}">Sign in</button><button data-m="signup" class="${mode === 'signup' ? 'on' : ''}">Create account</button></div>
               ${android && mode === 'login' ? `<button class="btn" id="siteLogin">${icon('user')} Use a saved password</button><p class="muted or">or type it here</p>` : ''}
               <form id="auth" class="form" autocomplete="on">
                 <label>Username<input name="user" required autocomplete="username" autocapitalize="off" spellcheck="false"></label>
                 ${mode === 'signup' ? `<label>Email<input name="email" type="email" required autocomplete="email"></label>` : ''}
                 <label>Password<input name="pass" type="password" required ${mode === 'signup' ? 'minlength="8"' : ''} autocomplete="${mode === 'signup' ? 'new-password' : 'current-password'}"></label>
                 <p class="form-error" id="err" hidden></p>
                 <button class="btn primary" type="submit" id="submit">${mode === 'login' ? 'Sign in' : 'Create account'}</button>
               </form>`
        }
      </section>

      ${
        s.loggedIn
          ? `<h2 class="panel-title">Profile</h2>
      <section class="panel" id="profile">${
        prof
          ? `<form class="form" id="acct">
               <label>Email<input name="email" type="email" required autocomplete="email" value="${esc(prof.email)}"></label>
               <label>New password<input name="pass" type="password" minlength="8" autocomplete="new-password" placeholder="Unchanged"></label>
               <label>Confirm new password<input name="pass2" type="password" autocomplete="new-password"></label>
               <button class="btn primary" type="submit">Save</button>
             </form>
             <hr class="sep">
             ${
               prof.commentName === null
                 ? `<p class="muted small">Your comment name and avatar can be set after your first comment.</p>`
                 : `<div class="profile"><img class="avatar big" id="avImg" src="${esc(prof.avatar)}" alt="" referrerpolicy="no-referrer" onerror="this.style.visibility='hidden'">
                    <label class="btn" for="avFile">${icon('edit')} Change avatar</label><input type="file" id="avFile" accept="image/*" hidden></div>
                    <form class="form" id="cname"><label>Comment name<input name="name" required maxlength="40" value="${esc(prof.commentName)}"></label>
                    <button class="btn" type="submit">Save</button></form>`
             }`
          : `<div class="spinner"></div>`
      }</section>`
          : ''
      }

      <h2 class="panel-title">Reading</h2>
      <section class="panel list">
        ${select('readerMode', 'Reading mode', st.readerMode, [
          ['vertical', 'Vertical'],
          ['paged-ltr', 'Pages, left to right'],
          ['paged-rtl', 'Pages, right to left'],
        ])}
        ${toggle('readerGap', 'Gap between pages', st.readerGap)}
        ${toggle('keepScreenOn', 'Keep screen on', st.keepScreenOn)}
        ${toggle('safeMode', 'Hide adult content', st.safeMode)}
      </section>

      <h2 class="panel-title">Downloads</h2>
      <section class="panel list">
        ${toggle('wifiOnlyDownloads', 'Wi-Fi only', st.wifiOnlyDownloads)}
        ${select('downloadDir', 'Save to', st.downloadDir, [
          ['app', 'App storage'],
          ['documents', ios ? 'Files app' : 'Documents/Mgeko'],
        ])}
      </section>

      <h2 class="panel-title">Library</h2>
      <section class="panel list">
        ${s.loggedIn ? row('a', 'href="#/notifications"', 'Account notifications') : ''}
        ${
          ios
            ? ''
            : `<label class="list-item toggle"><span><b>New chapter alerts</b><small>Checked about every 2 hours</small></span>
          <input type="checkbox" id="notify" ${st.notifyNewChapters ? 'checked' : ''}><i class="switch"></i></label>`
        }
        ${row(
          'a',
          'href="#/trackers"',
          'Tracking',
          connected().length
            ? connected()
                .map((t) => t.name)
                .join(', ')
            : 'MyAnimeList, AniList, Kitsu',
        )}
        ${row('button', 'id="export"', 'Export backup')}
        ${row('label', 'for="importFile"', 'Import backup')}
        <input type="file" id="importFile" accept=".json,application/json" hidden>
      </section>

      <h2 class="panel-title">App</h2>
      <section class="panel list">
        ${select('theme', 'Theme', st.theme, [
          ['system', 'System'],
          ['light', 'Light'],
          ['dark', 'Dark'],
        ])}
        <button class="list-item" id="checkUpdate"><span><b>Check for updates</b><small id="updState">Version ${__APP_VERSION__}</small></span>${icon('chevronRight')}</button>
        ${
          android
            ? `<label class="list-item toggle"><span><b>Check at launch</b></span>
          <input type="checkbox" id="autoUpdate" ${st.autoUpdate ? 'checked' : ''}><i class="switch"></i></label>`
            : ''
        }
        ${row('button', 'id="showLog"', 'Error log', getLog().length ? String(getLog().length) : '')}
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
    if (t.dataset.select === 'theme') applyTheme();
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
    if (t.closest('#siteLogin')) {
      try {
        const s = await siteLogin();
        if (!s.loggedIn) return;
        setSession(s);
        toast(`Welcome ${s.user ?? ''}!`);
        draw();
        loadProfile();
      } catch (ex) {
        logError('siteLogin', ex);
        toast('Could not open the sign-in page.');
      }
      return;
    }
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

function row(tag: 'a' | 'button' | 'label', attrs: string, title: string, sub = '') {
  return `<${tag} class="list-item" ${attrs}><span><b>${esc(title)}</b>${sub ? `<small>${esc(sub)}</small>` : ''}</span>${icon('chevronRight')}</${tag}>`;
}

function select(key: string, title: string, value: string, options: [string, string][]) {
  return `<label class="list-item"><span><b>${esc(title)}</b></span>
    <select data-select="${key}">${options.map(([k, l]) => `<option value="${k}" ${k === value ? 'selected' : ''}>${esc(l)}</option>`).join('')}</select></label>`;
}

function toggle(key: string, title: string, on: boolean) {
  return `<label class="list-item toggle"><span><b>${esc(title)}</b></span>
    <input type="checkbox" data-setting="${key}" ${on ? 'checked' : ''}><i class="switch"></i></label>`;
}
