import { useState } from 'react';
import { login, type Session } from '../api';

const PRESETS = [
  { username: 'alice', password: 'alice123', note: 'free tier' },
  { username: 'bob', password: 'bob123', note: 'pro tier' },
  { username: 'admin', password: 'admin123', note: 'pro + ADMIN' },
];

export default function LoginBar({ session, onChange }: { session: Session | null; onChange: (s: Session | null) => void }) {
  const [user, setUser] = useState(PRESETS[0].username);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (session) {
    return (
      <div className="loginbar">
        <span className="pill">{session.subject}</span>
        <span className={`pill tier-${session.tier}`}>{session.tier}</span>
        {session.roles.includes('ADMIN') && <span className="pill admin">admin</span>}
        <button className="btn ghost" onClick={() => onChange(null)}>Sign out</button>
      </div>
    );
  }

  const submit = async () => {
    const preset = PRESETS.find((p) => p.username === user)!;
    setBusy(true);
    setError(null);
    try {
      onChange(await login(preset.username, preset.password));
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="loginbar">
      <label className="sr-only" htmlFor="login-user">Demo user</label>
      <select id="login-user" value={user} onChange={(e) => setUser(e.target.value)}>
        {PRESETS.map((p) => (
          <option key={p.username} value={p.username}>{p.username} ({p.note})</option>
        ))}
      </select>
      <button className="btn" onClick={submit} disabled={busy}>{busy ? 'Signing in…' : 'Sign in'}</button>
      {error && <span className="error small">{error}</span>}
    </div>
  );
}
