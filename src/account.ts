import { session as fetchSession, type Session } from './api';

const KEY = 'mg.session';
let state: Session = (() => {
  try {
    return JSON.parse(localStorage.getItem(KEY) || '') as Session;
  } catch {
    return { loggedIn: false, user: null };
  }
})();
const listeners = new Set<() => void>();

export const currentSession = () => state;

export function setSession(s: Session) {
  state = s;
  localStorage.setItem(KEY, JSON.stringify(s));
  for (const fn of listeners) fn();
}

export function onSessionChange(fn: () => void) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

export async function refreshSession(): Promise<Session> {
  if (!navigator.onLine) return state;
  const s = await fetchSession();
  setSession(s);
  return s;
}
