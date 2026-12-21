import type { Item } from '../../../shared/types'
import { nextProgress } from '../../../shared/progress'

const unit = (t: Item['type']): string => (t === 'movie' ? 'Tập' : 'Chương')

export default function Card({
  item,
  onClick,
  onAdvance
}: {
  item: Item
  onClick: (i: Item) => void
  onAdvance: (i: Item) => void
}): JSX.Element {
  const newCount = Math.max(0, Math.floor(item.latest - item.current))
  const pct = item.total ? Math.min(100, (item.current / item.total) * 100) : 0
  const showWarning =
    item.fail_count >= 2 || item.check_reason === 'moved' || item.check_reason === 'gone'
  const open = (): void => onClick(item)

  return (
    // role=button div (not <button>): the +1 shortcut is a real button inside it
    <div
      className="card"
      role="button"
      tabIndex={0}
      title={item.title}
      onClick={open}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault()
          open()
        }
      }}
    >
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
        {item.latest > item.current && (
          <button
            className="quick-plus"
            title={`${unit(item.type)} ${nextProgress(item.current, item.latest)}`}
            aria-label={`Đánh dấu đã đọc đến ${unit(item.type)} ${nextProgress(item.current, item.latest)}`}
            onClick={(e) => {
              e.stopPropagation()
              onAdvance(item)
            }}
            onKeyDown={(e) => {
              if (e.key === 'Enter' || e.key === ' ') e.stopPropagation()
            }}
          >
            +1
          </button>
        )}
      </div>
      <div className="card-meta">
        <div className="card-title">
          {item.note ? (
            <span className="note-mark" title="Có ghi chú" aria-label="Có ghi chú">
              📝
            </span>
          ) : null}
          <span className="title-text">{item.title}</span>
        </div>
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
    </div>
  )
}
