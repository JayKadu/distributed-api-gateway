import { useEffect, useState } from 'react';
import { ALGORITHM_LABELS, getConfig, putConfig, resetConfig, type ConfigView, type RateLimitConfig, type Session } from '../api';

const DESCRIPTIONS: Record<string, string> = {
  TOKEN_BUCKET: 'Allows bursts up to "burst", then refills at limit ÷ window per second. Two numbers of state per user.',
  SLIDING_WINDOW_LOG: 'Exact: stores a timestamp per accepted request in a sorted set. Memory grows with the limit.',
  SLIDING_WINDOW_COUNTER: 'Approximates a rolling window from two fixed-window counters. Constant memory, small error.',
};

export default function Settings({ session, isAdmin }: { session: Session | null; isAdmin: boolean }) {
  const [view, setView] = useState<ConfigView | null>(null);
  const [draft, setDraft] = useState<RateLimitConfig | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!session || !isAdmin) return;
    getConfig(session.accessToken)
      .then((v) => { setView(v); setDraft(v.active); })
      .catch((e) => setMessage(e.message));
  }, [session, isAdmin]);

  if (!session || !isAdmin) {
    return <div className="panel">Sign in as <b>admin</b> to view and change the rate limit configuration.</div>;
  }
  if (!view || !draft) return <div className="panel">{message ?? 'Loading…'}</div>;

  const act = async (fn: () => Promise<ConfigView>, ok: string) => {
    setBusy(true);
    setMessage(null);
    try {
      const v = await fn();
      setView(v);
      setDraft(v.active);
      setMessage(`${ok} Other replicas pick it up within ~2 s.`);
    } catch (e) {
      setMessage(`Error: ${(e as Error).message}`);
    } finally {
      setBusy(false);
    }
  };

  const setPolicy = (tier: string, field: 'limit' | 'windowSeconds' | 'burst', value: number) =>
    setDraft({ ...draft, tiers: { ...draft.tiers, [tier]: { ...draft.tiers[tier], [field]: Math.max(1, value || 1) } } });

  const dirty = JSON.stringify(draft) !== JSON.stringify(view.active);

  return (
    <section className="stack">
      <div className="panel">
        <h2>Algorithm <span className="muted small">applies to every gateway instance</span></h2>
        <div className="algos">
          {view.algorithms.map((a) => (
            <label key={a} className={`algo ${draft.algorithm === a ? 'selected' : ''}`}>
              <input type="radio" name="algorithm" checked={draft.algorithm === a}
                onChange={() => setDraft({ ...draft, algorithm: a })} />
              <b>{ALGORITHM_LABELS[a]}</b>
              <span className="muted small">{DESCRIPTIONS[a]}</span>
            </label>
          ))}
        </div>
      </div>

      <div className="panel">
        <h2>Tier policies</h2>
        <div className="table-scroll">
          <table>
            <thead>
              <tr><th>Tier</th><th>Limit</th><th>Window (s)</th><th>Burst</th><th>Effective</th></tr>
            </thead>
            <tbody>
              {Object.entries(draft.tiers).sort().map(([tier, p]) => (
                <tr key={tier}>
                  <td><span className={`pill tier-${tier}`}>{tier}</span></td>
                  {(['limit', 'windowSeconds', 'burst'] as const).map((f) => (
                    <td key={f}>
                      <input type="number" min={1} value={p[f]} aria-label={`${tier} ${f}`}
                        onChange={(e) => setPolicy(tier, f, Number(e.target.value))} />
                    </td>
                  ))}
                  <td className="muted small">
                    {draft.algorithm === 'TOKEN_BUCKET'
                      ? `burst ${p.burst}, then ${(p.limit / p.windowSeconds).toFixed(2)}/s`
                      : `${p.limit} per ${p.windowSeconds}s rolling`}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>

      <div className="row gap wrap">
        <button className="btn" disabled={busy || !dirty}
          onClick={() => act(() => putConfig(session.accessToken, draft), 'Saved.')}>Save</button>
        <button className="btn ghost" disabled={busy || !dirty} onClick={() => setDraft(view.active)}>Discard</button>
        <button className="btn secondary" disabled={busy}
          onClick={() => act(() => resetConfig(session.accessToken), 'Reset to defaults.')}>Reset to defaults</button>
        <span className="muted small">Served by instance {view.instance}</span>
        {message && <span className="small">{message}</span>}
      </div>
    </section>
  );
}
