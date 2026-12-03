import { useMemo, useRef, useState } from 'react';
import { CartesianGrid, Legend, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import {
  ALGORITHM_LABELS, getConfig, login, probe, putConfig,
  type Algorithm, type ProbeResult, type Session,
} from '../api';

interface Sample extends ProbeResult {
  i: number;
  t: number; // seconds since run start
}

interface Run {
  label: string;
  samples: Sample[];
}

const ROUTES = ['/api/users/items', '/api/orders/items', '/api/products/items', '/api/users/slow?ms=300'];
const ALGO_COLORS: Record<string, string> = {
  TOKEN_BUCKET: '#38bdf8',
  SLIDING_WINDOW_LOG: '#f472b6',
  SLIDING_WINDOW_COUNTER: '#fbbf24',
};
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

/** Fires requests at a fixed rate (not all at once) so refill/window behaviour is visible. */
async function generate(path: string, token: string, rate: number, seconds: number,
  onSample: (s: Sample) => void, cancelled: () => boolean) {
  const total = Math.round(rate * seconds);
  const interval = 1000 / rate;
  const start = performance.now();
  const inflight: Promise<void>[] = [];
  for (let i = 0; i < total && !cancelled(); i++) {
    const wait = start + i * interval - performance.now();
    if (wait > 0) await sleep(wait);
    const t = (performance.now() - start) / 1000;
    inflight.push(probe(path, token).then((r) => onSample({ ...r, i, t })));
  }
  await Promise.all(inflight);
}

/** Cumulative allowed-requests curve, sampled every 0.5s, for comparing algorithms. */
function cumulative(runs: Run[], seconds: number) {
  const rows: Record<string, number>[] = [];
  for (let t = 0; t <= seconds + 0.001; t += 0.5) {
    const row: Record<string, number> = { t };
    for (const run of runs) {
      row[run.label] = run.samples.filter((s) => s.t <= t && s.status >= 200 && s.status < 300).length;
    }
    rows.push(row);
  }
  return rows;
}

function summarize(samples: Sample[]) {
  const ok = samples.filter((s) => s.status >= 200 && s.status < 300).length;
  const limited = samples.filter((s) => s.status === 429).length;
  const instances = new Map<string, number>();
  for (const s of samples) if (s.instance) instances.set(s.instance, (instances.get(s.instance) ?? 0) + 1);
  const latencies = samples.filter((s) => s.status === 200).map((s) => s.ms).sort((a, b) => a - b);
  const p = (q: number) => (latencies.length ? latencies[Math.min(latencies.length - 1, Math.floor(q * latencies.length))] : null);
  return { ok, limited, other: samples.length - ok - limited, instances, p50: p(0.5), p99: p(0.99) };
}

function RunSummary({ run }: { run: Run }) {
  const s = summarize(run.samples);
  const sorted = [...run.samples].sort((a, b) => a.i - b.i);
  return (
    <div className="panel">
      <h3>{run.label}</h3>
      <div className="row wrap gap">
        <span className="pill ok">{s.ok} allowed</span>
        <span className="pill warn">{s.limited} rate-limited</span>
        {s.other > 0 && <span className="pill bad">{s.other} other</span>}
        {s.p50 !== null && <span className="pill">p50 {s.p50.toFixed(0)} ms</span>}
        {s.p99 !== null && <span className="pill">p99 {s.p99.toFixed(0)} ms</span>}
      </div>
      <div className="strip" aria-label="Each square is one request, in send order">
        {sorted.map((x) => (
          <span key={x.i}
            className={`cell ${x.status === 429 ? 'warn' : x.status >= 200 && x.status < 300 ? 'ok' : 'bad'}`}
            title={`#${x.i + 1} at ${x.t.toFixed(2)}s → ${x.status || 'network error'}` +
              (x.instance ? ` via ${x.instance}` : '') +
              (x.remaining !== null ? `, remaining ${x.remaining}` : '') +
              (x.retryAfter !== null ? `, retry after ${x.retryAfter}s` : '')} />
        ))}
      </div>
      {s.instances.size > 0 && (
        <p className="muted small">
          Served by {s.instances.size} instance{s.instances.size > 1 ? 's' : ''}:{' '}
          {[...s.instances.entries()].map(([id, n]) => `${id} (${n})`).join(' · ')}
          {' '}— the limit held across all of them because state lives in Redis.
        </p>
      )}
    </div>
  );
}

export default function TrafficLab({ session, isAdmin }: { session: Session | null; isAdmin: boolean }) {
  const [route, setRoute] = useState(ROUTES[0]);
  const [rate, setRate] = useState(8);
  const [seconds, setSeconds] = useState(10);
  const [runs, setRuns] = useState<Run[]>([]);
  const [status, setStatus] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const cancelRef = useRef(false);

  const chartRows = useMemo(() => cumulative(runs, seconds), [runs, seconds]);

  const record = (label: string) => (s: Sample) =>
    setRuns((prev) => prev.map((r) => (r.label === label ? { ...r, samples: [...r.samples, s] } : r)));

  const start = async (fn: () => Promise<void>) => {
    cancelRef.current = false;
    setBusy(true);
    setRuns([]);
    try {
      await fn();
      setStatus(cancelRef.current ? 'Stopped.' : 'Done.');
    } catch (e) {
      setStatus(`Error: ${(e as Error).message}`);
    } finally {
      setBusy(false);
    }
  };

  const runSingle = () => start(async () => {
    if (!session) return;
    const label = `${session.subject} (${session.tier})`;
    setRuns([{ label, samples: [] }]);
    setStatus(`Sending ${Math.round(rate * seconds)} requests at ${rate} req/s…`);
    await generate(route, session.accessToken, rate, seconds, record(label), () => cancelRef.current);
  });

  /**
   * Admin-only: switch the cluster-wide algorithm, wait for every replica to pick it up,
   * then replay identical traffic as a brand-new free-tier user. Restores the config after.
   */
  const runComparison = () => start(async () => {
    if (!session) return;
    const original = (await getConfig(session.accessToken)).active;
    try {
      for (const algorithm of Object.keys(ALGORITHM_LABELS) as Algorithm[]) {
        if (cancelRef.current) break;
        setStatus(`Switching to ${ALGORITHM_LABELS[algorithm]} and waiting for all replicas to refresh…`);
        await putConfig(session.accessToken, { ...original, algorithm });
        await sleep(2500);
        const user = await login(`lab-${algorithm.toLowerCase()}-${Date.now().toString(36)}`, 'demo', 'free');
        const label = ALGORITHM_LABELS[algorithm];
        setRuns((prev) => [...prev, { label, samples: [] }]);
        setStatus(`${label}: sending ${Math.round(rate * seconds)} requests at ${rate} req/s as ${user.subject}…`);
        await generate(route, user.accessToken, rate, seconds, record(label), () => cancelRef.current);
      }
    } finally {
      await putConfig(session.accessToken, original);
    }
  });

  if (!session) return <div className="panel">Sign in (top right) to send traffic through the gateway.</div>;

  return (
    <section className="stack">
      <div className="panel">
        <h2>Generate traffic</h2>
        <div className="form-row">
          <label>Route
            <select value={route} onChange={(e) => setRoute(e.target.value)} disabled={busy}>
              {ROUTES.map((r) => <option key={r}>{r}</option>)}
            </select>
          </label>
          <label>Rate (req/s)
            <input type="number" min={1} max={50} value={rate} disabled={busy}
              onChange={(e) => setRate(Math.max(1, Math.min(50, Number(e.target.value) || 1)))} />
          </label>
          <label>Duration (s)
            <input type="number" min={1} max={60} value={seconds} disabled={busy}
              onChange={(e) => setSeconds(Math.max(1, Math.min(60, Number(e.target.value) || 1)))} />
          </label>
        </div>
        <div className="row gap wrap">
          <button className="btn" disabled={busy} onClick={runSingle}>Send as {session.subject}</button>
          <button className="btn secondary" disabled={busy || !isAdmin} onClick={runComparison}
            title={isAdmin ? '' : 'Sign in as admin to switch algorithms'}>
            Compare all 3 algorithms
          </button>
          {busy && <button className="btn ghost" onClick={() => (cancelRef.current = true)}>Stop</button>}
          {status && <span className="muted small">{status}</span>}
        </div>
        <p className="muted small">
          The free tier allows 20 requests per 10 s (token bucket: burst 10, refill 2/s). Sending 8 req/s for
          10 s makes the algorithms' differences easy to see. "Compare" needs the admin account.
        </p>
      </div>

      {runs.length > 0 && (
        <div className="panel">
          <h2>Accepted requests over time <span className="muted small">cumulative</span></h2>
          <ResponsiveContainer width="100%" height={260}>
            <LineChart data={chartRows} margin={{ top: 8, right: 16, left: 0, bottom: 0 }}>
              <CartesianGrid stroke="var(--grid)" vertical={false} />
              <XAxis dataKey="t" type="number" domain={[0, seconds]} unit="s" stroke="var(--muted)" fontSize={12} />
              <YAxis stroke="var(--muted)" fontSize={12} width={40} allowDecimals={false} />
              <Tooltip labelFormatter={(t) => `${t}s`}
                contentStyle={{ background: 'var(--panel)', border: '1px solid var(--border)', borderRadius: 8 }} />
              <Legend wrapperStyle={{ fontSize: 12 }} />
              {runs.map((r) => {
                const algo = (Object.keys(ALGORITHM_LABELS) as Algorithm[]).find((a) => ALGORITHM_LABELS[a] === r.label);
                return <Line key={r.label} type="stepAfter" dataKey={r.label} dot={false} strokeWidth={2}
                  stroke={algo ? ALGO_COLORS[algo] : '#38bdf8'} isAnimationActive={false} />;
              })}
            </LineChart>
          </ResponsiveContainer>
        </div>
      )}

      {runs.map((r) => <RunSummary key={r.label} run={r} />)}
    </section>
  );
}
