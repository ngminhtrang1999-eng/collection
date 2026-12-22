import type { ItemType, Status } from '../shared/types'

/** Phần dữ liệu thuần được đồng bộ; không gồm bìa, notified_latest, lỗi nguồn hay cài đặt. */
export interface SyncItem {
  sync_id: string
  type: ItemType
  title: string
  source_url: string | null
  read_url: string | null
  anilist_id: number | null
  adapter: string | null
  status: Status
  current: number
  current_label: string | null
  latest: number
  /** Lần gần nhất trang nguồn xác nhận `latest`; null = chưa lần nào. */
  latest_at: number | null
  total: number | null
  note: string | null
  muted: number
  created_at: number
  updated_at: number
  progress_rev: number
  meta_at: number
  deleted_at: number | null
}

export interface SyncMergeOutcome {
  items: SyncItem[]
  /** Số mục đang sống ở bản local nhưng kết quả gộp là đã xoá (để hỏi nếu > 10). */
  new_deletions: number
  /** sync_id sau gộp → sync_id cũ của dòng local tương ứng (để giữ bìa/lỗi/cờ thông báo cục bộ). */
  local_matches: Record<string, string>
}

/**
 * progress_rev chỉ tăng khi người dùng chủ động HẠ số chương. Đọc tiến lên giữ nguyên rev để khi
 * gộp, bên đọc xa hơn thắng; nếu lần nào cũng tăng thì bên đổi nhiều lần hơn sẽ thắng và mất tiến độ.
 */
export function nextProgressRev(rev: number, before: number, after: number): number {
  return after < before ? rev + 1 : rev
}

export const CLOCK_SKEW_LIMIT_MS = 5 * 60 * 1000

export function clockSkewTooLarge(phoneNow: number, pcNow: number): boolean {
  return Math.abs(phoneNow - pcNow) > CLOCK_SKEW_LIMIT_MS
}

export function normalizeSyncUrl(value: string | null): string | null {
  // hai tên miền này là cùng một trang NetTruyen, không để một truyện thành hai mục
  const key = (value ?? '')
    .trim()
    .replace(/\/+$/, '')
    .toLowerCase()
    .replace(/^https?:\/\/(?:www\.)?(?:nettruyen\.gg|hinettruyen\.com)(?=\/|$)/, 'nettruyen:')
  return key || null
}

export function normalizeSyncTitle(value: string): string {
  return value.trim().toLowerCase().replace(/\s+/g, ' ')
}

function idKey(value: string): string {
  return value.toLowerCase()
}

/**
 * Bên được trang nguồn xác nhận gần hơn thắng, kể cả khi số nhỏ hơn: có vậy một số chương sai đã
 * sửa ở máy này mới không bị máy kia đưa trở lại. Bằng nhau hoặc chưa kiểm tra thì lấy số lớn hơn.
 */
function mergedLatest(a: SyncItem, b: SyncItem): number {
  const at = a.latest_at ?? 0
  const bt = b.latest_at ?? 0
  if (at !== bt) return at > bt ? a.latest : b.latest
  return Math.max(a.latest, b.latest)
}

function progressWinner(a: SyncItem, b: SyncItem, aIsPc: boolean): SyncItem {
  if (a.progress_rev !== b.progress_rev) return a.progress_rev > b.progress_rev ? a : b
  if (a.current !== b.current) return a.current > b.current ? a : b
  if (a.meta_at !== b.meta_at) return a.meta_at > b.meta_at ? a : b
  return aIsPc ? a : b
}

/**
 * Gộp hai bản của cùng một mục. `aIsPc` cho biết bên `a` có phải PC không để phá hoà
 * đúng luật "PC thắng" khi meta_at bằng nhau; bên gọi đảo thì cờ cũng đảo.
 */
export function mergeItem(a: SyncItem, b: SyncItem, aIsPc: boolean): SyncItem {
  const aWinsMeta = a.meta_at > b.meta_at || (a.meta_at === b.meta_at && aIsPc)
  const meta = aWinsMeta ? a : b
  const progress = progressWinner(a, b, aIsPc)

  const deleteCandidates: number[] = []
  if (a.deleted_at !== null && a.deleted_at !== undefined && a.deleted_at >= b.meta_at) {
    deleteCandidates.push(a.deleted_at)
  }
  if (b.deleted_at !== null && b.deleted_at !== undefined && b.deleted_at >= a.meta_at) {
    deleteCandidates.push(b.deleted_at)
  }
  const deleted_at = deleteCandidates.length ? Math.max(...deleteCandidates) : null

  return {
    sync_id: idKey(a.sync_id) <= idKey(b.sync_id) ? idKey(a.sync_id) : idKey(b.sync_id),
    type: meta.type,
    title: meta.title,
    source_url: meta.source_url,
    read_url: progress.read_url,
    anilist_id: meta.anilist_id,
    adapter: meta.adapter,
    status: meta.status,
    current: progress.current,
    current_label: progress.current_label,
    latest: mergedLatest(a, b),
    latest_at: Math.max(a.latest_at ?? 0, b.latest_at ?? 0) || null,
    total: meta.total,
    note: meta.note,
    muted: meta.muted,
    created_at: Math.min(a.created_at, b.created_at),
    updated_at: Math.max(a.updated_at, b.updated_at),
    progress_rev: progress.progress_rev,
    meta_at: meta.meta_at,
    deleted_at
  }
}

function pairGroups(
  local: SyncItem[],
  remote: SyncItem[],
  usedLocal: Set<number>,
  usedRemote: Set<number>,
  pairs: [number, number][],
  keyOf: (item: SyncItem) => string | null
): void {
  const localGroups = new Map<string, number[]>()
  const remoteGroups = new Map<string, number[]>()
  local.forEach((item, index) => {
    if (usedLocal.has(index)) return
    const key = keyOf(item)
    if (!key) return
    const list = localGroups.get(key) ?? []
    list.push(index)
    localGroups.set(key, list)
  })
  remote.forEach((item, index) => {
    if (usedRemote.has(index)) return
    const key = keyOf(item)
    if (!key) return
    const list = remoteGroups.get(key) ?? []
    list.push(index)
    remoteGroups.set(key, list)
  })
  const keys = [...localGroups.keys()].filter((k) => remoteGroups.has(k)).sort()
  for (const key of keys) {
    const left = localGroups.get(key)!.sort((i, j) => idKey(local[i].sync_id).localeCompare(idKey(local[j].sync_id)) || i - j)
    const right = remoteGroups.get(key)!.sort((i, j) => idKey(remote[i].sync_id).localeCompare(idKey(remote[j].sync_id)) || i - j)
    const count = Math.min(left.length, right.length)
    for (let i = 0; i < count; i++) {
      const li = left[i]
      const ri = right[i]
      usedLocal.add(li)
      usedRemote.add(ri)
      pairs.push([li, ri])
    }
  }
}

/**
 * Gộp hai danh sách: trước hết ghép theo sync_id, rồi source_url chuẩn hoá, rồi loại + tên
 * chuẩn hoá. Khi ghép theo hai cách sau, sync_id nhỏ hơn theo thứ tự chữ được giữ lại.
 */
export function mergeCollections(local: SyncItem[], remote: SyncItem[], localIsPc: boolean): SyncMergeOutcome {
  const usedLocal = new Set<number>()
  const usedRemote = new Set<number>()
  const pairs: [number, number][] = []
  pairGroups(local, remote, usedLocal, usedRemote, pairs, (item) => idKey(item.sync_id))
  pairGroups(local, remote, usedLocal, usedRemote, pairs, (item) => normalizeSyncUrl(item.source_url))
  pairGroups(local, remote, usedLocal, usedRemote, pairs, (item) =>
    `${item.type.toLowerCase()}::${normalizeSyncTitle(item.title)}`
  )

  const merged = new Map<number, SyncItem>()
  const output: SyncItem[] = []
  let newDeletions = 0
  const localMatches: Record<string, string> = {}
  for (const [li, ri] of pairs) {
    const item = mergeItem(local[li], remote[ri], localIsPc)
    output.push(item)
    merged.set(li, item)
    localMatches[item.sync_id] = local[li].sync_id
    if (local[li].deleted_at === null && item.deleted_at !== null) newDeletions++
  }
  local.forEach((item, index) => {
    if (!usedLocal.has(index)) {
      const copy = { ...item, sync_id: idKey(item.sync_id) }
      output.push(copy)
      localMatches[copy.sync_id] = item.sync_id
    }
  })
  remote.forEach((item, index) => {
    if (!usedRemote.has(index)) output.push({ ...item, sync_id: idKey(item.sync_id) })
  })
  output.sort((a, b) => {
    const ai = idKey(a.sync_id)
    const bi = idKey(b.sync_id)
    return ai < bi ? -1 : ai > bi ? 1 : a.title < b.title ? -1 : a.title > b.title ? 1 : 0
  })
  return { items: output, new_deletions: newDeletions, local_matches: localMatches }
}

/** Chuyển bản ghi DB/Android sang dữ liệu thuần để gộp; không gửi các trường cục bộ. */
export function pickSyncItem(
  item: Omit<SyncItem, 'latest_at'> & { last_ok?: number | null }
): SyncItem {
  return {
    sync_id: item.sync_id,
    type: item.type,
    title: item.title,
    source_url: item.source_url,
    read_url: item.read_url,
    anilist_id: item.anilist_id,
    adapter: item.adapter,
    status: item.status,
    current: item.current,
    current_label: item.current_label,
    latest: item.latest,
    latest_at: item.last_ok ?? null,
    total: item.total,
    note: item.note,
    muted: item.muted,
    created_at: item.created_at,
    updated_at: item.updated_at,
    progress_rev: item.progress_rev,
    meta_at: item.meta_at,
    deleted_at: item.deleted_at
  }
}
