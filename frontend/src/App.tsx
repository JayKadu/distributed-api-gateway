import { useState } from 'react';
import { useSession } from './session';
import LoginBar from './components/LoginBar';
import Overview from './components/Overview';
import TrafficLab from './components/TrafficLab';
import Settings from './components/Settings';

type Tab = 'overview' | 'lab' | 'settings';

export default function App() {
  const { session, setSession, isAdmin } = useSession();
  const [tab, setTab] = useState<Tab>('overview');

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">
          <span className="logo" aria-hidden>⇄</span>
          <div>
            <h1>Gateway Console</h1>
            <p className="muted small">Distributed rate limiting · JWT auth · routing</p>
          </div>
        </div>
        <LoginBar session={session} onChange={setSession} />
      </header>

      <nav className="tabs" role="tablist">
        {(
          [
            ['overview', 'Live metrics'],
            ['lab', 'Traffic lab'],
            ['settings', 'Rate limit settings'],
          ] as [Tab, string][]
        ).map(([id, label]) => (
          <button key={id} role="tab" aria-selected={tab === id} className={tab === id ? 'tab active' : 'tab'}
            onClick={() => setTab(id)}>
            {label}
          </button>
        ))}
      </nav>

      <main>
        {tab === 'overview' && <Overview />}
        {tab === 'lab' && <TrafficLab session={session} isAdmin={isAdmin} />}
        {tab === 'settings' && <Settings session={session} isAdmin={isAdmin} />}
      </main>

      <footer className="muted small">
        Grafana: <a href="http://localhost:3001" target="_blank" rel="noreferrer">localhost:3001</a> ·
        Prometheus: <a href="http://localhost:9090" target="_blank" rel="noreferrer">localhost:9090</a>
      </footer>
    </div>
  );
}
