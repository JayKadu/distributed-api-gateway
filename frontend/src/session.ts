import { useCallback, useState } from 'react';
import type { Session } from './api';

const KEY = 'gateway-console.session';

function load(): Session | null {
  try {
    const raw = localStorage.getItem(KEY);
    return raw ? (JSON.parse(raw) as Session) : null;
  } catch {
    return null;
  }
}

export function useSession() {
  const [session, setSessionState] = useState<Session | null>(load);
  const setSession = useCallback((s: Session | null) => {
    setSessionState(s);
    try {
      if (s) localStorage.setItem(KEY, JSON.stringify(s));
      else localStorage.removeItem(KEY);
    } catch {
      /* storage unavailable: session just won't persist across reloads */
    }
  }, []);
  return { session, setSession, isAdmin: !!session?.roles.includes('ADMIN') };
}
