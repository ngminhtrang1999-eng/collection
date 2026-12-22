import type { ItemType, Status } from '../shared/types'
import type { SyncItem } from './sync-merge.ts'

const TYPES: ItemType[] = ['movie', 'ln', 'comic']
const STATUSES: Status[] = ['watching', 'completed', 'paused', 'plan']
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i

function str(value: unknown): string | null {
  return typeof value === 'string' && value.trim() ? value.trim() : null
}

function httpUrl(value: unknown): string | null {
  if (typeof value !== 'string') return null
  const s = value.trim()
  if (!s) return null
  try {
    const u = new URL(s)
    return u.protocol === 'http:' || u.protocol === 'https:' ? u.href : null
  } catch {
    return null
  }
}

function nonNeg(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) && value >= 0 ? value : null
}

function stamp(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) && value > 0 ? Math.trunc(value) : null
}

/**
 * Kiểm tra mọi trường nhận qua mạng như lúc nhập file: bỏ trường lạ, chỉ URL http(s),
 * số hữu hạn không âm, trạng thái/loại hợp lệ, UUID đúng dạng. Trả null nếu mục hỏng.
 */
export function sanitizeSyncItem(raw: unknown, fallbackNow: number = Date.now()): SyncItem | null {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null
  const r = raw as Record<string, unknown>
  const syncId = typeof r.sync_id === 'string' ? r.sync_id.trim().toLowerCase() : ''
  const title = str(r.title)
  if (!UUID_RE.test(syncId) || !title || typeof r.type !== 'string' || !TYPES.includes(r.type as ItemType)) {
    return null
  }
  const status = typeof r.status === 'string' && STATUSES.includes(r.status as Status)
    ? (r.status as Status)
    : 'watching'
  const rawUpdated = stamp(r.updated_at)
  const rawCreated = stamp(r.created_at)
  const rawMeta = nonNeg(r.meta_at)
  const metaAt = rawMeta === null ? null : Math.trunc(rawMeta)
  const updatedAt = rawUpdated ?? metaAt ?? rawCreated ?? Math.trunc(fallbackNow)
  const createdAt = rawCreated ?? updatedAt
  const finalMeta = metaAt ?? updatedAt
  const muted = r.muted === 1 || r.muted === true ? 1 : 0
  const total = nonNeg(r.total)
  const anilistRaw = nonNeg(r.anilist_id)
  const anilistId = anilistRaw !== null && Number.isInteger(anilistRaw) ? anilistRaw : null
  const progressRaw = nonNeg(r.progress_rev)
  const progressRev = progressRaw === null ? 0 : Math.trunc(progressRaw)
  return {
    sync_id: syncId,
    type: r.type as ItemType,
    title,
    source_url: httpUrl(r.source_url),
    read_url: httpUrl(r.read_url),
    anilist_id: anilistId,
    adapter: str(r.adapter),
    status,
    current: nonNeg(r.current) ?? 0,
    current_label: str(r.current_label),
    latest: nonNeg(r.latest) ?? 0,
    latest_at: stamp(r.latest_at),
    total,
    note: typeof r.note === 'string' ? r.note : null,
    muted,
    created_at: createdAt,
    updated_at: updatedAt,
    progress_rev: progressRev,
    meta_at: finalMeta,
    deleted_at: stamp(r.deleted_at)
  }
}

export function sanitizeSyncItems(raw: unknown, fallbackNow: number = Date.now()): { items: SyncItem[]; invalid: number } {
  const items: SyncItem[] = []
  let invalid = 0
  if (!Array.isArray(raw)) return { items, invalid: 1 }
  for (const entry of raw) {
    const safe = sanitizeSyncItem(entry, fallbackNow)
    if (safe) items.push(safe)
    else invalid++
  }
  return { items, invalid }
}
