import type { Item } from '../../../shared/types'

const unit = (t: Item['type']): string => (t === 'movie' ? 'Ep' : 'Ch')

export default function Card({
  item,
  onClick
}: {
  item: Item
  onClick: (i: Item) => void
}): JSX.Element {
  const newCount = Math.max(0, Math.floor(item.latest - item.current))
  const pct = item.total ? Math.min(100, (item.current / item.total) * 100) : 0
  const showWarning =
    item.fail_count >= 2 || item.check_reason === 'moved' || item.check_reason === 'gone'

  return (
    <button className="card" onClick={() => onClick(item)} title={item.title}>
      <div className="cover">
        {item.cover_url ? (
          <img src={item.cover_url} alt={item.title} loading="lazy" />
        ) : (
          <div className="cover-fallback">{item.title.slice(0, 2).toUpperCase()}</div>
        )}
        {newCount > 0 && !item.muted && <span className="badge">+{newCount}</span>}
        {item.status === 'completed' && <span className="badge done">✓</span>}
        {item.muted ? <span className="badge mute">🔕</span> : null}
        {showWarning ? (
          <span className="badge warn" title={item.check_error ?? ''}>
            ⚠
          </span>
        ) : null}
      </div>
      <div className="card-meta">
        <div className="card-title">{item.title}</div>
        <div className="card-sub">
          {unit(item.type)} {item.current}
          {item.latest > item.current && <span className="latest"> / {item.latest}</span>}
        </div>
        {item.total ? (
          <div className="progress">
            <div className="progress-fill" style={{ width: `${pct}%` }} />
          </div>
        ) : null}
      </div>
    </button>
  )
}
