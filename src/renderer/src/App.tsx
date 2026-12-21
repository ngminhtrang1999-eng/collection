import { useEffect, useMemo, useState, useCallback } from 'react'
import type { Item, ItemType, SortKey } from '../../shared/types'
import Row from './components/Row'
import Card from './components/Card'
import AddModal from './components/AddModal'
import DetailModal from './components/DetailModal'
import SettingsModal from './components/SettingsModal'
import FilterBar, { type Filter } from './components/FilterBar'
import { Toasts, toast } from './toast'

const TYPE_LABEL: Record<ItemType, string> = {
  movie: 'Movies / Series',
  ln: 'Light Novels',
  comic: 'Comics / Manga'
}

const hasNew = (i: Item): boolean => i.latest > i.current

function matchFilter(i: Item, f: Filter): boolean {
  if (f === 'all') return true
  if (f === 'new') return hasNew(i)
  if (f === 'error') return !!i.check_error
  return i.status === f
}

export default function App(): JSX.Element {
  const [items, setItems] = useState<Item[]>([])
  const [selected, setSelected] = useState<Item | null>(null)
  const [adding, setAdding] = useState(false)
  const [refreshing, setRefreshing] = useState(false)
  const [filter, setFilter] = useState<Filter>('all')
  const [query, setQuery] = useState('')
  const [sort, setSort] = useState<SortKey>('updated')
  const [showSettings, setShowSettings] = useState(false)

  // load persisted sort preference
  useEffect(() => {
    window.api.getSettings().then((s) => setSort(s.sort))
  }, [])

  const changeSort = useCallback((s: SortKey) => {
    setSort(s)
    window.api.setSettings({ sort: s })
  }, [])

  const reload = useCallback(async () => {
    setItems(await window.api.list())
  }, [])

  const refreshAll = useCallback(
    async (manual = false) => {
      setRefreshing(true)
      try {
        const results = await window.api.refreshAll()
        await reload()
        if (manual) {
          const checked = results.length
          const fresh = results.filter((r) => r.changed).length
          const failed = results.filter((r) => !!r.error).length
          toast(
            `Đã kiểm tra ${checked} mục: ${fresh} có chương mới, ${failed} lỗi`,
            failed > 0 ? 'error' : 'success'
          )
        }
      } finally {
        setRefreshing(false)
      }
    },
    [reload]
  )

  // initial load, then auto-fetch latest chapters in background
  useEffect(() => {
    reload().then(() => refreshAll())
  }, [reload, refreshAll])

  // background scheduler / tray refresh finished in main → reload list
  useEffect(() => window.api.onItemsChanged(() => reload()), [reload])

  const counts = useMemo(() => {
    const c: Record<Filter, number> = {
      all: items.length,
      new: 0,
      error: 0,
      watching: 0,
      plan: 0,
      paused: 0,
      completed: 0
    }
    for (const i of items) {
      if (hasNew(i)) c.new++
      if (i.check_error) c.error++
      if (i.status in c) c[i.status as Filter]++
    }
    return c
  }, [items])

  const q = query.trim().toLowerCase()
  const sortFn = useCallback(
    (a: Item, b: Item): number => {
      if (sort === 'unread') return b.latest - b.current - (a.latest - a.current)
      if (sort === 'title') return a.title.localeCompare(b.title)
      if (sort === 'latest') return b.latest - a.latest
      return b.updated_at - a.updated_at // 'updated'
    },
    [sort]
  )
  const filtered = useMemo(
    () =>
      items
        .filter((i) => matchFilter(i, filter) && (!q || i.title.toLowerCase().includes(q)))
        .sort(sortFn),
    [items, filter, q, sortFn]
  )

  const showContinue = filter === 'all' && !q
  const continueRow = useMemo(
    () =>
      items
        .filter((i) => i.status === 'watching' && hasNew(i))
        .sort((a, b) => b.latest - b.current - (a.latest - a.current)),
    [items]
  )

  const onCardClick = (i: Item): void => setSelected(i)

  // auto-scan latest chapters right after adding, so the user never has to open the item
  const onAdded = useCallback(
    async (item: Item) => {
      setAdding(false)
      await reload()
      setRefreshing(true)
      try {
        await window.api.refresh(item.id)
        await reload()
      } finally {
        setRefreshing(false)
      }
    },
    [reload]
  )

  // bulk import (nettruyen sync): just reload — chapters/covers already came with the rows
  const onSynced = useCallback(async () => {
    setAdding(false)
    await reload()
  }, [reload])

  const doExport = async (): Promise<void> => {
    const r = await window.api.exportData()
    if (r.ok) toast(`Exported ${r.count} items`, 'success')
  }

  const doImport = async (): Promise<void> => {
    const r = await window.api.importData()
    if (r.error) {
      toast(r.error, 'error')
      return
    }
    if (!r.ok) return // cancelled
    await reload()
    const broken = r.invalid > 0 ? `, bỏ qua ${r.invalid} mục lỗi` : ''
    toast(`Đã nhập ${r.added} mục (bỏ qua ${r.skipped} trùng${broken})`, 'success')
  }

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">COLLECTION</div>
        <div className="actions">
          <button className="btn ghost" onClick={doImport} title="Import from a backup file">
            ⬇ Import
          </button>
          <button className="btn ghost" onClick={doExport} title="Export to a backup file">
            ⬆ Export
          </button>
          <button className="btn ghost" onClick={() => refreshAll(true)} disabled={refreshing}>
            {refreshing ? 'Scanning…' : '↻ Check for updates'}
          </button>
          <button className="btn ghost" onClick={() => setShowSettings(true)} title="Settings">
            ⚙
          </button>
          <button className="btn primary" onClick={() => setAdding(true)}>
            + Add
          </button>
        </div>
      </header>

      {items.length > 0 && (
        <FilterBar
          filter={filter}
          onFilter={setFilter}
          query={query}
          onQuery={setQuery}
          counts={counts}
          sort={sort}
          onSort={changeSort}
        />
      )}

      {items.length === 0 && (
        <div className="empty">
          <p>Your collection is empty.</p>
          <button className="btn primary" onClick={() => setAdding(true)}>
            + Add your first item
          </button>
        </div>
      )}

      {showContinue && continueRow.length > 0 && (
        <Row title="🔥 New chapters — continue">
          {continueRow.map((i) => (
            <Card key={i.id} item={i} onClick={onCardClick} />
          ))}
        </Row>
      )}

      {(['movie', 'ln', 'comic'] as ItemType[]).map((t) => {
        const list = filtered.filter((i) => i.type === t)
        if (list.length === 0) return null
        return (
          <Row key={t} title={TYPE_LABEL[t]}>
            {list.map((i) => (
              <Card key={i.id} item={i} onClick={onCardClick} />
            ))}
          </Row>
        )
      })}

      {items.length > 0 && filtered.length === 0 && (
        <div className="empty small">No items match this filter.</div>
      )}

      {adding && <AddModal onClose={() => setAdding(false)} onAdded={onAdded} onSynced={onSynced} />}

      {showSettings && <SettingsModal onClose={() => setShowSettings(false)} />}

      <Toasts />

      {selected && (
        <DetailModal
          item={selected}
          onClose={() => setSelected(null)}
          onChanged={async () => {
            await reload()
            const fresh = (await window.api.list()).find((x) => x.id === selected.id) ?? null
            setSelected(fresh)
          }}
          onDeleted={async () => {
            setSelected(null)
            await reload()
          }}
        />
      )}
    </div>
  )
}
