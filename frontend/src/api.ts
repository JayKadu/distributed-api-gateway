export type Algorithm = 'TOKEN_BUCKET' | 'SLIDING_WINDOW_LOG' | 'SLIDING_WINDOW_COUNTER';

export interface Session {
  accessToken: string;
  subject: string;
  tier: string;
  roles: string[];
  expiresIn: number;
}

export interface Policy {
  limit: number;
  windowSeconds: number;
  burst: number;
}

export interface RateLimitConfig {
  algorithm: Algorithm;
  tiers: Record<string, Policy>;
}

export interface ConfigView {
  active: RateLimitConfig;
  defaults: RateLimitConfig;
  algorithms: Algorithm[];
  instance: string;
}

export interface ProbeResult {
  status: number;
  ms: number;
  instance: string | null;
  remaining: number | null;
  limit: number | null;
  algorithm: string | null;
  retryAfter: number | null;
  body: unknown;
}

export const ALGORITHM_LABELS: Record<Algorithm, string> = {
  TOKEN_BUCKET: 'Token bucket',
  SLIDING_WINDOW_LOG: 'Sliding window log',
  SLIDING_WINDOW_COUNTER: 'Sliding window counter',
};

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

async function readJson(res: Response): Promise<unknown> {
  const text = await res.text();
  try {
    return text ? JSON.parse(text) : null;
  } catch {
    return text;
  }
}

function errorMessage(body: unknown, fallback: string): string {
  if (body && typeof body === 'object' && 'message' in body) return String((body as { message: unknown }).message);
  return fallback;
}

export async function login(username: string, password: string, tier?: string): Promise<Session> {
  const res = await fetch('/auth/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username, password, tier }),
  });
  const body = await readJson(res);
  if (!res.ok) throw new ApiError(res.status, errorMessage(body, `Login failed (${res.status})`));
  return body as Session;
}

const num = (v: string | null) => (v === null || v === '' ? null : Number(v));

/** Sends one request through the gateway and captures the headers the dashboard cares about. */
export async function probe(path: string, token: string | null): Promise<ProbeResult> {
  const started = performance.now();
  try {
    const res = await fetch(path, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
    const body = await readJson(res);
    return {
      status: res.status,
      ms: performance.now() - started,
      instance: res.headers.get('X-Gateway-Instance'),
      remaining: num(res.headers.get('X-RateLimit-Remaining')),
      limit: num(res.headers.get('X-RateLimit-Limit')),
      algorithm: res.headers.get('X-RateLimit-Algorithm'),
      retryAfter: num(res.headers.get('Retry-After')),
      body,
    };
  } catch (e) {
    return { status: 0, ms: performance.now() - started, instance: null, remaining: null, limit: null,
      algorithm: null, retryAfter: null, body: String(e) };
  }
}

async function admin<T>(token: string, path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(path, {
    ...init,
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json', ...(init?.headers ?? {}) },
  });
  const body = await readJson(res);
  if (!res.ok) throw new ApiError(res.status, errorMessage(body, `Request failed (${res.status})`));
  return body as T;
}

export const getConfig = (token: string) => admin<ConfigView>(token, '/admin/config');
export const putConfig = (token: string, config: RateLimitConfig) =>
  admin<ConfigView>(token, '/admin/config', { method: 'PUT', body: JSON.stringify(config) });
export const resetConfig = (token: string) => admin<ConfigView>(token, '/admin/config/reset', { method: 'POST' });
