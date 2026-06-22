export type ItemType = 'movie' | 'ln' | 'comic'
export type Status = 'watching' | 'completed' | 'paused' | 'plan'

export interface Item {
  id: number
  type: ItemType
  title: string
  cover_url: string | null
  source_url: string | null // series page to scrape latest chapter from
  read_url: string | null // exact chapter URL the user is reading (resume here)
  anilist_id: number | null
  adapter: string | null // scraper adapter key, e.g. 'generic' | site name
  status: Status
  // progress
  current: number // current chapter / episode
  current_label: string | null // e.g. "Ep 3 14:22" for movies
  latest: number // latest known chapter / episode released
  total: number | null // total chapters/episodes if finite
  // bookkeeping
  note: string | null
  muted: number // 0/1 — skip auto-refresh + notifications
  created_at: number
  updated_at: number
  last_checked: number | null
}

export interface Settings {
  refreshMinutes: number // background auto-refresh interval; 0 = off
  notifications: boolean
  autostart: boolean
  sort: SortKey
}

export type SortKey = 'updated' | 'unread' | 'title' | 'latest'

export type NewItem = Pick<
  Item,
  'type' | 'title' | 'cover_url' | 'source_url' | 'anilist_id' | 'adapter'
> &
  Partial<
    Pick<Item, 'current' | 'latest' | 'total' | 'status' | 'note' | 'current_label' | 'read_url'>
  >

export interface AniListResult {
  anilist_id: number
  title: string
  cover_url: string | null
  total: number | null
  format: string | null
}

export interface ImportResult {
  type: ItemType
  title: string
  cover_url: string | null
  source_url: string | null
  read_url: string | null
  current: number
  latest: number
  total: number | null
}

export interface RefreshResult {
  id: number
  latest: number
  changed: boolean
  error?: string
}

// API surface exposed on window.api via preload
export interface CollectionAPI {
  list: () => Promise<Item[]>
  add: (item: NewItem) => Promise<Item>
  update: (id: number, patch: Partial<Item>) => Promise<Item>
  remove: (id: number) => Promise<void>
  setProgress: (id: number, current: number, current_label?: string | null) => Promise<Item>
  searchAniList: (query: string, type: ItemType) => Promise<AniListResult[]>
  importUrl: (url: string) => Promise<ImportResult>
  openExternal: (url: string) => Promise<void>
  gotoChapter: (id: number, dir: 'next' | 'prev', open?: boolean) => Promise<Item>
  refresh: (id: number) => Promise<RefreshResult>
  refreshAll: () => Promise<RefreshResult[]>
  onTrayRefresh: (cb: () => void) => () => void
  exportData: () => Promise<{ ok: boolean; count: number; file?: string }>
  importData: () => Promise<{ ok: boolean; added: number; skipped: number }>
  getSettings: () => Promise<Settings>
  setSettings: (patch: Partial<Settings>) => Promise<Settings>
  // main → renderer: background refresh finished (reload list); payload = new-chapter count
  onItemsChanged: (cb: (newCount: number) => void) => () => void
}
