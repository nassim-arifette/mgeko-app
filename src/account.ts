import { session as fetchSession, type Session } from './api';
import { saveSession, savedSession } from './store';

let state: Session = savedSession();

export const currentSession = () => state;

export function setSession(s: Session) {
  state = s;
  saveSession(s);
}

export async function refreshSession(): Promise<Session> {
  if (!navigator.onLine) return state;
  const s = await fetchSession();
  setSession(s);
  return s;
}
