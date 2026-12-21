import type { ItemType, NewItem, Status } from '../shared/types'

export interface ParsedBackup {
  items: NewItem[]
  /** entries that were not usable (wrong type, empty title, …) */
  invalid: number
}

const TYPES: ItemType[] = ['movie', 'ln', 'comic']
const STATUSES: Status[] = ['watching', 'completed', 'paused', 'plan']

// The http(s) check is repeated here on purpose: this module must stay importable
// from a plain node test, so it takes no runtime dependency on safe-url.
function httpUrl(v: unknown): string | null {
  if (typeof v !== 'string') return null
  const s = v.trim()
  if (!s) return null
  try {
    const u = new URL(s)
    return u.protocol === 'http:' || u.protocol === 'https:' ? u.href : null
  } catch {
    return null
  }
}

/**
 * Covers may also be inlined data: URLs — that is how offline nettruyen covers are stored.
 * A `cover://` reference from an export points at files on the old machine, so it is not
 * accepted here: httpUrl below returns null for it and the item imports without a cover.
 */
function imageUrl(v: unknown): string | null {
  if (typeof v !== 'string') return null
  const s = v.trim()
  if (s.toLowerCase().startsWith('data:image/')) return s
  return httpUrl(s)
}

const nonNeg = (v: unknown): number =>
  typeof v === 'number' && Number.isFinite(v) && v >= 0 ? v : 0

const totalOrNull = (v: unknown): number | null =>
  typeof v === 'number' && Number.isFinite(v) && v >= 0 ? v : null

const stampOrNull = (v: unknown): number | null =>
  typeof v === 'number' && Number.isFinite(v) && v > 0 ? v : null

const str = (v: unknown): string | null => (typeof v === 'string' && v.trim() ? v.trim() : null)

/** One backup entry → NewItem with only known, sanitised fields. Null = unusable entry. */
function normalise(entry: unknown): NewItem | null {
  if (!entry || typeof entry !== 'object' || Array.isArray(entry)) return null
  const e = entry as Record<string, unknown>
  const title = str(e.title)
  if (!title || typeof e.type !== 'string' || !TYPES.includes(e.type as ItemType)) return null
  const status = STATUSES.includes(e.status as Status) ? (e.status as Status) : 'watching'
  const id = stampOrNull(e.anilist_id)
  const out: NewItem = {
    type: e.type as ItemType,
    title,
    cover_url: imageUrl(e.cover_url),
    source_url: httpUrl(e.source_url),
    read_url: httpUrl(e.read_url),
    anilist_id: id !== null && Number.isInteger(id) ? id : null,
    adapter: str(e.adapter),
    status,
    current: nonNeg(e.current),
    latest: nonNeg(e.latest),
    total: totalOrNull(e.total),
    current_label: str(e.current_label),
    note: typeof e.note === 'string' ? e.note : null,
    muted: e.muted === 1 || e.muted === true ? 1 : 0
  }
  // missing / broken timestamps fall back to "now" in addItem
  const created = stampOrNull(e.created_at)
  if (created !== null) out.created_at = created
  const updated = stampOrNull(e.updated_at)
  if (updated !== null) out.updated_at = updated
  return out
}

/** Bare array or `{ version: 1|2, items: [...] }`. Anything else is not a backup file. */
function entryList(parsed: unknown): unknown[] {
  if (Array.isArray(parsed)) return parsed
  if (parsed && typeof parsed === 'object') {
    const o = parsed as { version?: unknown; items?: unknown }
    if (o.version !== undefined && o.version !== 1 && o.version !== 2)
      throw new Error('File backup không đúng phiên bản')
    if (!Array.isArray(o.items)) throw new Error('File backup không có danh sách items')
    return o.items
  }
  throw new Error('File backup không đúng định dạng')
}

/** Read a collection backup: usable rows + a count of the entries we had to drop. */
export function parseBackup(text: string): ParsedBackup {
  let parsed: unknown
  try {
    parsed = JSON.parse(text)
  } catch {
    throw new Error('File backup không phải JSON hợp lệ')
  }
  const items: NewItem[] = []
  let invalid = 0
  for (const entry of entryList(parsed)) {
    const item = normalise(entry)
    if (item) items.push(item)
    else invalid++
  }
  return { items, invalid }
}
