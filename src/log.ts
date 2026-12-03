import { LS, lsGet, lsRemove, lsSet } from './storage';

export interface LogEntry {
  /** Time of the last occurrence (epoch ms). */
  at: number;
  /** Where it happened, e.g. `sync.push`. */
  context: string;
  message: string;
  /** How many times in a row it happened. */
  count: number;
}

const MAX_ENTRIES = 100;
const MAX_MESSAGE = 500;

let entries: LogEntry[] | null = null;

function all(): LogEntry[] {
  if (!entries) {
    const saved = lsGet<LogEntry[]>(LS.log, []);
    entries = Array.isArray(saved) ? saved.filter((e) => e && typeof e.context === 'string' && typeof e.message === 'string') : [];
  }
  return entries;
}

function describe(err: unknown): string {
  let s: string;
  if (err instanceof Error) s = err.name && err.name !== 'Error' ? `${err.name}: ${err.message}` : err.message;
  else if (typeof err === 'string') s = err;
  else {
    try {
      s = JSON.stringify(err) ?? String(err);
    } catch {
      s = String(err);
    }
  }
  return (s || 'Unknown error').slice(0, MAX_MESSAGE);
}

function persist() {
  const list = all();
  try {
    lsSet(LS.log, list);
  } catch {
    // Storage full: keep the most recent entries only, in memory at worst.
    list.splice(0, Math.ceil(list.length / 2));
    try {
      lsSet(LS.log, list);
    } catch {
      lsRemove(LS.log);
    }
  }
}

/** Records a failure that the app otherwise hides from the user. Never throws. */
export function logError(context: string, err: unknown): void {
  try {
    const list = all();
    const message = describe(err);
    const last = list[list.length - 1];
    if (last && last.context === context && last.message === message) {
      last.count = (last.count || 1) + 1;
      last.at = Date.now();
    } else {
      list.push({ at: Date.now(), context, message, count: 1 });
      if (list.length > MAX_ENTRIES) list.splice(0, list.length - MAX_ENTRIES);
    }
    persist();
    console.warn(`[${context}]`, err);
  } catch {
    // The log must never break the caller.
  }
}

/** Logged failures, newest first. */
export function getLog(): LogEntry[] {
  return all()
    .map((e) => ({ ...e }))
    .reverse();
}

export function clearLog(): void {
  entries = [];
  lsRemove(LS.log);
}
