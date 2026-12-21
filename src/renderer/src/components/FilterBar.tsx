import type { SortKey } from '../../../shared/types'

export type Filter = 'all' | 'new' | 'error' | 'watching' | 'plan' | 'paused' | 'completed'

const SORTS: { v: SortKey; label: string }[] = [
  { v: 'updated', label: 'Recently updated' },
  { v: 'unread', label: 'Most unread' },
  { v: 'latest', label: 'Latest chapter' },
  { v: 'title', label: 'Title A–Z' }
]

const FILTERS: { v: Filter; label: string }[] = [
  { v: 'all', label: 'All' },
  { v: 'new', label: '🔥 New chapters' },
  { v: 'error', label: '⚠ Lỗi nguồn' },
  { v: 'watching', label: 'Watching' },
  { v: 'plan', label: 'Plan to' },
  { v: 'paused', label: 'Paused' },
  { v: 'completed', label: 'Completed' }
]

export default function FilterBar({
  filter,
  onFilter,
  query,
  onQuery,
  counts,
  sort,
  onSort
}: {
  filter: Filter
  onFilter: (f: Filter) => void
  query: string
  onQuery: (q: string) => void
  counts: Record<Filter, number>
  sort: SortKey
  onSort: (s: SortKey) => void
}): JSX.Element {
  return (
    <div className="filterbar">
      <div className="filters">
        {FILTERS.map((f) => (
          <button
            key={f.v}
            className={`chip ${filter === f.v ? 'on' : ''}`}
            onClick={() => onFilter(f.v)}
          >
            {f.label}
            <span className="count">{counts[f.v]}</span>
          </button>
        ))}
      </div>
      <div className="filterbar-right">
        <select className="sort" value={sort} onChange={(e) => onSort(e.target.value as SortKey)}>
          {SORTS.map((s) => (
            <option key={s.v} value={s.v}>
              ↕ {s.label}
            </option>
          ))}
        </select>
        <input
          className="search"
          value={query}
          placeholder="🔎 Search collection…"
          onChange={(e) => onQuery(e.target.value)}
        />
      </div>
    </div>
  )
}
