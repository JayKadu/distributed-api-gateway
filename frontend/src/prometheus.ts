// Thin client for the Prometheus HTTP API, reached through the /prometheus proxy.

interface PromSeries {
  metric: Record<string, string>;
  values?: [number, string][];
  value?: [number, string];
}

interface PromResponse {
  status: string;
  data: { resultType: string; result: PromSeries[] };
  error?: string;
}

async function call(path: string, params: Record<string, string>): Promise<PromSeries[]> {
  const res = await fetch(`/prometheus/api/v1/${path}?${new URLSearchParams(params)}`);
  if (!res.ok) throw new Error(`Prometheus ${res.status}`);
  const json = (await res.json()) as PromResponse;
  if (json.status !== 'success') throw new Error(json.error ?? 'Prometheus query failed');
  return json.data.result;
}

export type Point = { t: number } & Record<string, number | null>;

/**
 * Runs a range query and pivots it into one row per timestamp, one key per series,
 * which is the shape Recharts wants.
 */
export async function rangeQuery(
  query: string,
  label: (metric: Record<string, string>) => string,
  minutes = 10,
  step = 5,
): Promise<{ rows: Point[]; series: string[] }> {
  const end = Math.floor(Date.now() / 1000);
  const result = await call('query_range', {
    query,
    start: String(end - minutes * 60),
    end: String(end),
    step: String(step),
  });
  const byTime = new Map<number, Point>();
  const series: string[] = [];
  for (const s of result) {
    const name = label(s.metric);
    series.push(name);
    for (const [ts, v] of s.values ?? []) {
      const row = byTime.get(ts) ?? ({ t: ts * 1000 } as Point);
      const n = Number(v);
      row[name] = Number.isFinite(n) ? n : null;
      byTime.set(ts, row);
    }
  }
  return { rows: [...byTime.values()].sort((a, b) => a.t - b.t), series: series.sort() };
}

/** Instant query returning a single scalar (first series), or null. */
export async function scalar(query: string): Promise<number | null> {
  const result = await call('query', { query });
  const v = result[0]?.value?.[1];
  const n = v === undefined ? NaN : Number(v);
  return Number.isFinite(n) ? n : null;
}
