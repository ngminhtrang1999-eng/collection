import type { RefObject } from 'react'
import type { SortKey } from '../../../shared/types'

export type Filter = 'all' | 'new' | 'error' | 'watching' | 'plan' | 'paused' | 'completed'

const SORTS: { v: SortKey; label: string }[] = [
  { v: 'updated', label: 'Mới cập nhật' },
  { v: 'unread', label: 'Nhiều chương chưa đọc nhất' },
  { v: 'latest', label: 'Chương mới nhất' },
  { v: 'title', label: 'Tên A–Z' }
]

const FILTERS: { v: Filter; label: string }[] = [
  { v: 'all', label: 'Tất cả' },
  { v: 'new', label: '🔥 Chương mới' },
  { v: 'error', label: '⚠ Lỗi nguồn' },
  { v: 'watching', label: 'Đang xem' },
  { v: 'plan', label: 'Dự định' },
  { v: 'paused', label: 'Tạm dừng' },
  { v: 'completed', label: 'Hoàn thành' }
]

export default function FilterBar({
  filter,
  onFilter,
  query,
  onQuery,
  counts,
  sort,
  onSort,
  searchRef
}: {
  filter: Filter
  onFilter: (f: Filter) => void
  query: string
  onQuery: (q: string) => void
  counts: Record<Filter, number>
  sort: SortKey
  onSort: (s: SortKey) => void
  searchRef?: RefObject<HTMLInputElement>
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
        <select
          className="sort"
          value={sort}
          aria-label="Sắp xếp"
          onChange={(e) => onSort(e.target.value as SortKey)}
        >
          {SORTS.map((s) => (
            <option key={s.v} value={s.v}>
              ↕ {s.label}
            </option>
          ))}
        </select>
        <input
          className="search"
          ref={searchRef}
          value={query}
          placeholder="🔎 Tìm trong bộ sưu tập…"
          aria-label="Tìm kiếm"
          onChange={(e) => onQuery(e.target.value)}
        />
      </div>
    </div>
  )
}
