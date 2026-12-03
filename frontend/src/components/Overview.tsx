import { useEffect, useState } from 'react';
import { CartesianGrid, Legend, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { rangeQuery, scalar, type Point } from '../prometheus';
import StatTile from './StatTile';

const RESULT_COLORS: Record<string, string> = {
  success: 'var(--good)',
  rate_limited: 'var(--warn)',
  unauthorized: 'var(--violet)',
  forbidden: 'var(--violet)',
  server_error: 'var(--bad)',
  client_error: 'var(--muted)',
};
const PALETTE = ['#38bdf8', '#a78bfa', '#f472b6', '#34d399', '#fbbf24', '#fb7185'];
const RATE = '30s';

interface Chart {
  rows: Point[];
  series: string[];
}

interface Snapshot {
  rps: number | null;
  rejected: number | null;
  rejectedPct: number | null;
  p99: number | null;
  redisP99: number | null;
  instances: number | null;
  byResult: Chart;
  latency: Chart;
  byInstance: Chart;
}

const latencyQuery = (q: number) =>
  `histogram_quantile(${q}, sum by (le) (rate(gateway_requests_seconds_bucket{route!~"auth|admin"}[${RATE}]))) * 1000`;

async function fetchSnapshot(): Promise<Snapshot> {
  const [rps, rejected, p99, redisP99, instances, byResult, p50s, p95s, p99s, byInstance] = await Promise.all([
    scalar(`sum(rate(gateway_requests_seconds_count[${RATE}]))`),
    scalar(`sum(rate(gateway_requests_seconds_count{result="rate_limited"}[${RATE}])) or vector(0)`),
    scalar(latencyQuery(0.99)),
    scalar(`histogram_quantile(0.99, sum by (le) (rate(gateway_ratelimit_redis_seconds_bucket[${RATE}]))) * 1000`),
    scalar(`count(up{job="gateway"} == 1)`),
    rangeQuery(`sum by (result) (rate(gateway_requests_seconds_count[${RATE}]))`, (m) => m.result ?? 'unknown'),
    rangeQuery(latencyQuery(0.5), () => 'p50'),
    rangeQuery(latencyQuery(0.95), () => 'p95'),
    rangeQuery(latencyQuery(0.99), () => 'p99'),
    rangeQuery(`sum by (instance) (rate(gateway_requests_seconds_count[${RATE}]))`, (m) => m.instance ?? '?'),
  ]);

  // Merge the three latency series on timestamp.
  const merged = new Map<number, Point>();
  for (const chart of [p50s, p95s, p99s]) {
    for (const row of chart.rows) merged.set(row.t, { ...(merged.get(row.t) ?? {}), ...row } as Point);
  }

  return {
    rps,
    rejected,
    rejectedPct: rps && rejected !== null ? (rejected / rps) * 100 : rps === 0 ? 0 : null,
    p99,
    redisP99,
    instances,
    byResult,
    latency: { rows: [...merged.values()].sort((a, b) => a.t - b.t), series: ['p50', 'p95', 'p99'] },
    byInstance,
  };
}

const timeFmt = (t: number) => new Date(t).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });

function TimeChart({ chart, unit, colorOf }: { chart: Chart; unit: string; colorOf: (s: string, i: number) => string }) {
  if (chart.rows.length === 0) return <div className="empty">No data yet. Send some traffic from the Traffic lab or run the k6 load test.</div>;
  return (
    <ResponsiveContainer width="100%" height={240}>
      <LineChart data={chart.rows} margin={{ top: 8, right: 16, left: 0, bottom: 0 }}>
        <CartesianGrid stroke="var(--grid)" vertical={false} />
        <XAxis dataKey="t" type="number" domain={['dataMin', 'dataMax']} tickFormatter={timeFmt} stroke="var(--muted)" fontSize={12} />
        <YAxis stroke="var(--muted)" fontSize={12} width={48} />
        <Tooltip
          labelFormatter={(t) => timeFmt(Number(t))}
          formatter={(v: number) => `${v.toFixed(v < 10 ? 2 : 0)} ${unit}`}
          contentStyle={{ background: 'var(--panel)', border: '1px solid var(--border)', borderRadius: 8 }}
        />
        <Legend wrapperStyle={{ fontSize: 12 }} />
        {chart.series.map((s, i) => (
          <Line key={s} type="monotone" dataKey={s} stroke={colorOf(s, i)} dot={false} strokeWidth={2} isAnimationActive={false} connectNulls />
        ))}
      </LineChart>
    </ResponsiveContainer>
  );
}

export default function Overview() {
  const [snap, setSnap] = useState<Snapshot | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let alive = true;
    const tick = () =>
      fetchSnapshot()
        .then((s) => alive && (setSnap(s), setError(null)))
        .catch((e) => alive && setError(String(e.message ?? e)));
    tick();
    const id = setInterval(tick, 5000);
    return () => {
      alive = false;
      clearInterval(id);
    };
  }, []);

  return (
    <section className="stack">
      {error && <div className="banner error">Can't reach Prometheus ({error}). Is the stack running?</div>}
      <div className="tiles">
        <StatTile label="Requests / s" value={snap?.rps ?? null} />
        <StatTile label="Rate-limited / s" value={snap?.rejected ?? null} tone={snap?.rejected ? 'bad' : 'neutral'} />
        <StatTile label="Rejected share" value={snap?.rejectedPct ?? null} unit="%" />
        <StatTile label="p99 latency" value={snap?.p99 ?? null} unit="ms" />
        <StatTile label="Limiter Redis p99" value={snap?.redisP99 ?? null} unit="ms" />
        <StatTile label="Gateway instances up" value={snap?.instances ?? null} tone="good" />
      </div>

      <div className="grid2">
        <div className="panel">
          <h2>Throughput by result <span className="muted small">req/s, all instances</span></h2>
          {snap && <TimeChart chart={snap.byResult} unit="req/s" colorOf={(s, i) => RESULT_COLORS[s] ?? PALETTE[i % PALETTE.length]} />}
        </div>
        <div className="panel">
          <h2>Latency percentiles <span className="muted small">ms, routed traffic</span></h2>
          {snap && <TimeChart chart={snap.latency} unit="ms" colorOf={(_, i) => PALETTE[i]} />}
        </div>
      </div>
      <div className="panel">
        <h2>Requests per gateway instance <span className="muted small">shows the load balancer spreading traffic</span></h2>
        {snap && <TimeChart chart={snap.byInstance} unit="req/s" colorOf={(_, i) => PALETTE[i % PALETTE.length]} />}
      </div>
    </section>
  );
}
