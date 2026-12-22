import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import type { Item, ItemType, NetTruyenAddress, ScanProgress, SortKey } from '../../shared/types'
import { nextProgress } from '../../shared/progress'
import { errorText } from '../../shared/error-text'
import Row from './components/Row'
import Card from './components/Card'
import AddModal from './components/AddModal'
import DetailModal from './components/DetailModal'
import NtMoveBanner from './components/NtMoveBanner'
import SettingsModal from './components/SettingsModal'
import FilterBar, { type Filter } from './components/FilterBar'
import { Toasts, toast } from './toast'

const TYPE_LABEL: Record<ItemType, string> = {
  movie: 'Phim / Series',
  ln: 'Light novel',
  comic: 'Truyện tranh'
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
  const [scan, setScan] = useState<ScanProgress | null>(null)
  const [filter, setFilter] = useState<Filter>('all')
  const [query, setQuery] = useState('')
  const [sort, setSort] = useState<SortKey>('updated')
  const [showSettings, setShowSettings] = useState(false)
  const [ntMove, setNtMove] = useState<NetTruyenAddress['move']>(null)
  const [ntMoveHidden, setNtMoveHidden] = useState<string | null>(null)
  const searchRef = useRef<HTMLInputElement>(null)
  // items whose +1 is still in flight: a second quick click uses the same stale item, ignore it
  const advancing = useRef(new Set<number>())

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
    const address = await window.api.ntAddress().catch(() => null)
    setNtMove(address?.move ?? null)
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
      } catch (e) {
        toast(errorText(e), 'error')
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

  // live scan progress — fires for manual, scheduled and tray runs; null = run finished
  useEffect(() => window.api.onScanProgress(setScan), [])

  // '/' or Ctrl+F focuses the search box while no modal is open and focus is not in a field
  useEffect(() => {
    if (adding || showSettings || selected) return
    const onKey = (e: KeyboardEvent): void => {
      const t = e.target as HTMLElement | null
      const typing =
        !!t &&
        (t.tagName === 'INPUT' ||
          t.tagName === 'TEXTAREA' ||
          t.tagName === 'SELECT' ||
          t.isContentEditable)
      if (typing) return
      if (e.key === '/' || ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'f')) {
        e.preventDefault()
        searchRef.current?.focus()
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [adding, showSettings, selected])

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
      if (sort === 'title') return a.title.localeCompare(b.title, 'vi')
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

  // the +1 on a card: bump progress right away, without opening the detail window
  const advanceOne = useCallback(
    async (i: Item) => {
      if (advancing.current.has(i.id)) return
      advancing.current.add(i.id)
      try {
        await window.api.setProgress(i.id, nextProgress(i.current, i.latest))
        await reload()
      } catch (e) {
        toast(errorText(e), 'error')
      } finally {
        advancing.current.delete(i.id)
      }
    },
    [reload]
  )

  // auto-scan latest chapters right after adding, so the user never has to open the item
  const onAdded = useCallback(
    async (item: Item) => {
      setAdding(false)
      await reload()
      setRefreshing(true)
      try {
        await window.api.refresh(item.id)
        await reload()
      } catch (e) {
        toast(errorText(e), 'error')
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
    // đồng bộ chỉ đẩy số chương tiến lên; lượt kiểm tra mới sửa được số sai đang quá cao
    await refreshAll(true)
  }, [reload, refreshAll])

  const doExport = async (): Promise<void> => {
    const r = await window.api.exportData()
    if (r.ok) toast(`Đã xuất ${r.count} mục`, 'success')
  }

  const doImport = async (): Promise<void> => {
    const r = await window.api.importData()
    if (r.error) {
      toast(errorText(r.error), 'error')
      return
    }
    if (!r.ok) return // cancelled
    await reload()
    const broken = r.invalid > 0 ? `, bỏ qua ${r.invalid} mục lỗi` : ''
    toast(`Đã nhập ${r.added} mục (bỏ qua ${r.skipped} trùng${broken})`, 'success')
  }

  const scanning = scan !== null
  const scanLabel = scan
    ? scan.total > 0
      ? `Đang quét ${scan.done}/${scan.total}…`
      : 'Đang quét…'
    : refreshing
      ? 'Đang quét…'
      : '↻ Kiểm tra chương mới'

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">COLLECTION</div>
        <div className="actions">
          <button className="btn ghost" onClick={doImport} title="Nhập từ tệp sao lưu">
            ⬇ Nhập
          </button>
          <button className="btn ghost" onClick={doExport} title="Xuất ra tệp sao lưu">
            ⬆ Xuất
          </button>
          <button className="btn ghost" onClick={() => refreshAll(true)} disabled={refreshing || scanning}>
            {scanLabel}
          </button>
          <button
            className="btn ghost"
            onClick={() => setShowSettings(true)}
            title="Cài đặt"
            aria-label="Cài đặt"
          >
            ⚙
          </button>
          <button className="btn primary" onClick={() => setAdding(true)}>
            + Thêm
          </button>
        </div>

        {/* overlay bar at the bottom edge of the top bar — never shifts the layout */}
        {scan && (
          <div
            className="scanbar"
            role="progressbar"
            aria-label="Đang quét chương mới"
            aria-valuemin={0}
            aria-valuemax={scan.total}
            aria-valuenow={scan.done}
          >
            <div
              className="scanbar-fill"
              style={{ width: `${scan.total > 0 ? Math.round((scan.done / scan.total) * 100) : 0}%` }}
            />
          </div>
        )}
      </header>

      {ntMove && ntMove.to !== ntMoveHidden && (
        <NtMoveBanner
          move={ntMove}
          onLater={() => setNtMoveHidden(ntMove.to)}
          onMoved={async (loggedIn) => {
            await reload()
            if (loggedIn) await refreshAll(true)
          }}
        />
      )}

      {items.length > 0 && (
        <FilterBar
          filter={filter}
          onFilter={setFilter}
          query={query}
          onQuery={setQuery}
          counts={counts}
          sort={sort}
          onSort={changeSort}
          searchRef={searchRef}
        />
      )}

      {items.length === 0 && (
        <div className="empty">
          <p>Bộ sưu tập đang trống.</p>
          <button className="btn primary" onClick={() => setAdding(true)}>
            + Thêm mục đầu tiên
          </button>
        </div>
      )}

      {showContinue && continueRow.length > 0 && (
        <Row title="🔥 Chương mới — đọc tiếp">
          {continueRow.map((i) => (
            <Card key={i.id} item={i} onClick={onCardClick} onAdvance={advanceOne} />
          ))}
        </Row>
      )}

      {(['movie', 'ln', 'comic'] as ItemType[]).map((t) => {
        const list = filtered.filter((i) => i.type === t)
        if (list.length === 0) return null
        return (
          <Row key={t} title={TYPE_LABEL[t]}>
            {list.map((i) => (
              <Card key={i.id} item={i} onClick={onCardClick} onAdvance={advanceOne} />
            ))}
          </Row>
        )
      })}

      {items.length > 0 && filtered.length === 0 && (
        <div className="empty small">Không có mục nào khớp bộ lọc này.</div>
      )}

      {adding && <AddModal onClose={() => setAdding(false)} onAdded={onAdded} onSynced={onSynced} />}

      {showSettings && <SettingsModal onClose={() => setShowSettings(false)} onAddressChanged={reload} />}

      <Toasts />

      {selected && (
        <DetailModal
          key={selected.id}
          item={selected}
          onClose={() => setSelected(null)}
          onChanged={async () => {
            const id = selected.id
            await reload()
            const fresh = (await window.api.list()).find((x) => x.id === id) ?? null
            // swap in the fresh copy only while the same item is still open; a late reload of a
            // closed item must not replace another open one; the same item gone → close
            setSelected((s) => (s ? (s.id === id ? fresh : s) : null))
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
