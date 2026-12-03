export default function StatTile({ label, value, unit, tone }: {
  label: string;
  value: number | null;
  unit?: string;
  tone?: 'good' | 'bad' | 'neutral';
}) {
  const shown = value === null ? '—' : value >= 100 ? value.toFixed(0) : value >= 10 ? value.toFixed(1) : value.toFixed(2);
  return (
    <div className={`tile ${tone ?? 'neutral'}`}>
      <div className="tile-label">{label}</div>
      <div className="tile-value">
        {shown}
        {unit && value !== null && <span className="tile-unit">{unit}</span>}
      </div>
    </div>
  );
}
