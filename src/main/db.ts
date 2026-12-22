import { Database } from 'node-sqlite3-wasm'
import { app } from 'electron'
import {
  copyFileSync,
  existsSync,
  mkdirSync,
  readdirSync,
  renameSync,
  statSync,
  unlinkSync
} from 'fs'
import { dirname, join } from 'path'
import { randomUUID } from 'crypto'
import { backupName, filesToPrune } from './backup-policy'
import { storeCover } from './covers'
import type { Item, NewItem } from '../shared/types'
import { nextProgressRev } from './sync-merge'
import type { SyncItem } from './sync-merge'

const KEEP_BACKUPS = 7

let db: Database | null = null

/**
 * One snapshot per day, taken before the database is opened (opening runs the migrations).
 * Never throws: a failed backup must not stop the app from starting.
 */
function dailyBackup(file: string): void {
  try {
    if (!existsSync(file)) return
    const dir = join(dirname(file), 'backups')
    const name = backupName(new Date())
    if (!existsSync(join(dir, name))) {
      mkdirSync(dir, { recursive: true })
      replayJournal(file)
      // copy under a temp name + rename: an interrupted copy must not count as today's backup
      const tmp = join(dir, `${name}.tmp`)
      try {
        copyFileSync(file, tmp)
        renameSync(tmp, join(dir, name))
      } catch (e) {
        try {
          unlinkSync(tmp)
        } catch {
          /* nothing to clean up; a leftover .tmp is overwritten next time */
        }
        throw e
      }
    }
    pruneBackups(dir)
  } catch (e) {
    console.warn('backup failed:', e)
  }
}

/**
 * A crash mid-write leaves a non-empty `collection.db-journal` beside the database, and a
 * plain copy of that pair is not a readable snapshot. Opening the file + reading the schema
 * makes SQLite roll the unfinished transaction back, so what is left to copy is consistent.
 */
function replayJournal(file: string): void {
  let size = 0
  try {
    size = statSync(`${file}-journal`).size
  } catch {
    return // no journal: the file is already consistent
  }
  if (size <= 0) return
  let d: Database | null = null
  try {
    d = new Database(file)
    d.all('SELECT count(*) FROM sqlite_master')
  } finally {
    try {
      d?.close()
    } catch {
      /* already closed */
    }
  }
}

/** Delete only old files matching the exact snapshot pattern. */
function pruneBackups(dir: string): void {
  let names: string[] = []
  try {
    names = readdirSync(dir)
  } catch {
    return // no backups directory yet
  }
  for (const stale of filesToPrune(names, KEEP_BACKUPS)) {
    try {
      unlinkSync(join(dir, stale))
    } catch {
      /* vanished meanwhile */
    }
  }
}

export function initDb(): void {
  const file = join(app.getPath('userData'), 'collection.db')
  dailyBackup(file)
  db = new Database(file)
  const d = db
  d.exec(`
    CREATE TABLE IF NOT EXISTS items (
      id            INTEGER PRIMARY KEY AUTOINCREMENT,
      type          TEXT NOT NULL,
      title         TEXT NOT NULL,
      cover_url     TEXT,
      source_url    TEXT,
      read_url      TEXT,
      anilist_id    INTEGER,
      adapter       TEXT,
      status        TEXT NOT NULL DEFAULT 'watching',
      current       REAL NOT NULL DEFAULT 0,
      current_label TEXT,
      latest        REAL NOT NULL DEFAULT 0,
      total         INTEGER,
      note          TEXT,
      created_at    INTEGER NOT NULL,
      updated_at    INTEGER NOT NULL,
      last_checked  INTEGER,
      check_error   TEXT,
      check_reason  TEXT,
      moved_to      TEXT,
      fail_count    INTEGER NOT NULL DEFAULT 0,
      last_ok       INTEGER,
      muted         INTEGER NOT NULL DEFAULT 0,
      sync_id       TEXT,
      progress_rev  INTEGER NOT NULL DEFAULT 0,
      meta_at       INTEGER,
      deleted_at    INTEGER
    );
    CREATE TABLE IF NOT EXISTS settings (
      key   TEXT PRIMARY KEY,
      value TEXT
    );
  `)
  // migrate older DBs: add columns introduced after first release
  const cols = d.all('PRAGMA table_info(items)') as unknown as { name: string }[]
  const has = (c: string): boolean => cols.some((x) => x.name === c)
  if (!has('read_url')) d.run('ALTER TABLE items ADD COLUMN read_url TEXT')
  if (!has('muted')) d.run('ALTER TABLE items ADD COLUMN muted INTEGER NOT NULL DEFAULT 0')
  if (!has('check_error')) d.run('ALTER TABLE items ADD COLUMN check_error TEXT')
  if (!has('check_reason')) d.run('ALTER TABLE items ADD COLUMN check_reason TEXT')
  if (!has('moved_to')) d.run('ALTER TABLE items ADD COLUMN moved_to TEXT')
  if (!has('fail_count')) {
    d.run('ALTER TABLE items ADD COLUMN fail_count INTEGER NOT NULL DEFAULT 0')
  }
  if (!has('last_ok')) d.run('ALTER TABLE items ADD COLUMN last_ok INTEGER')
  if (!has('sync_id')) d.run('ALTER TABLE items ADD COLUMN sync_id TEXT')
  if (!has('progress_rev')) {
    d.run('ALTER TABLE items ADD COLUMN progress_rev INTEGER NOT NULL DEFAULT 0')
  }
  if (!has('meta_at')) d.run('ALTER TABLE items ADD COLUMN meta_at INTEGER')
  if (!has('deleted_at')) d.run('ALTER TABLE items ADD COLUMN deleted_at INTEGER')
  // Dữ liệu cũ nhận sync_id mới và meta_at = updated_at. Không đổi updated_at của người dùng.
  const syncRows = d.all(
    `SELECT id, sync_id, meta_at, updated_at FROM items
     WHERE sync_id IS NULL OR trim(sync_id) = '' OR meta_at IS NULL`
  ) as unknown as { id: number; sync_id: string | null; meta_at: number | null; updated_at: number }[]
  for (const row of syncRows) {
    const syncId = row.sync_id && row.sync_id.trim() ? row.sync_id : randomUUID()
    const metaAt = row.meta_at ?? row.updated_at ?? Date.now()
    d.run('UPDATE items SET sync_id = ?, meta_at = ? WHERE id = ?', [syncId, metaAt, row.id])
  }
  d.run('CREATE UNIQUE INDEX IF NOT EXISTS idx_items_sync_id ON items(sync_id)')
  purgeExpiredTombstones()
  migrateCoversToFiles(d)
}

/** Dấu vết xoá được giữ 180 ngày; chỉ xoá vật lý sau thời hạn đó. */
export function purgeExpiredTombstones(now: number = Date.now()): number {
  const d = db
  if (!d) return 0
  const cutoff = now - 180 * 24 * 60 * 60 * 1000
  const info = d.run('DELETE FROM items WHERE deleted_at IS NOT NULL AND deleted_at < ?', [cutoff])
  return Number(info.changes ?? 0)
}

/**
 * Older releases stored every cover as a data:image/... base64 string inside the row,
 * which made list() ship megabytes per reload. Convert those rows to cover:// file
 * references (covers.ts). One transaction; only cover_url is written, so updated_at
 * stays untouched — a conversion is not an edit. Rows that cannot be converted (broken
 * base64, unwritable disk) stay as they are, and any failure rolls back, warns and lets
 * the app start normally with the old values. A second start does nothing: converted
 * rows no longer look like data URLs.
 */
function migrateCoversToFiles(d: Database): void {
  let changed = 0
  try {
    d.run('BEGIN')
    try {
      const rows = d.all(
        "SELECT id, cover_url FROM items WHERE cover_url LIKE 'data:image/%'"
      ) as unknown as { id: number; cover_url: string }[]
      for (const r of rows) {
        const ref = storeCover(r.cover_url)
        if (!ref || ref === r.cover_url) continue // unchanged: keep the row as it is
        d.run('UPDATE items SET cover_url = ? WHERE id = ?', [ref, r.id])
        changed++
      }
      d.run('COMMIT')
    } catch (e) {
      try {
        d.run('ROLLBACK')
      } catch {
        /* transaction already gone */
      }
      throw e
    }
  } catch (e) {
    console.warn('cover migration failed:', e)
    return
  }
  if (!changed) return
  try {
    d.run('VACUUM') // after the commit: give the freed base64 back to the disk
  } catch (e) {
    console.warn('vacuum failed:', e)
  }
}

/**
 * Idempotent, and the handle is dropped first: results that land after quit find no
 * database and do nothing instead of throwing into an already closing app.
 */
export function closeDb(): void {
  const d = db
  db = null
  if (!d) return
  try {
    d.close()
  } catch (e) {
    console.warn('close failed:', e)
  }
}

export function isOpen(): boolean {
  return db !== null
}

// ---- settings (key/value) ----
export function getSetting(key: string): string | null {
  const d = db
  if (!d) return null
  const row = d.get('SELECT value FROM settings WHERE key = ?', [key]) as { value: string } | undefined
  return row ? row.value : null
}

export function setSetting(key: string, value: string): void {
  if (!db) return
  db.run(
    'INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value',
    [key, value]
  )
}

export function allSettings(): Record<string, string> {
  const d = db
  if (!d) return {}
  const rows = d.all('SELECT key, value FROM settings') as unknown as { key: string; value: string }[]
  const out: Record<string, string> = {}
  for (const r of rows) out[r.key] = r.value
  return out
}

export function listItems(): Item[] {
  const d = db
  if (!d) return []
  return d.all('SELECT * FROM items WHERE deleted_at IS NULL ORDER BY updated_at DESC') as unknown as Item[]
}

/** Dùng riêng cho đồng bộ: có cả dấu vết xoá; không dùng để hiển thị/quét/xuất/thông báo. */
export function listSyncItems(): Item[] {
  const d = db
  if (!d) return []
  return d.all('SELECT * FROM items ORDER BY updated_at DESC') as unknown as Item[]
}

export function getItem(id: number): Item | null {
  const d = db
  if (!d) return null
  return (d.get('SELECT * FROM items WHERE id = ? AND deleted_at IS NULL', [id]) as unknown as Item) ?? null
}

/** Ảnh bìa của một mục đã đồng bộ; chỉ trả mục còn sống. */
export function getLiveItemBySyncId(syncId: string): Item | null {
  const d = db
  if (!d) return null
  return (
    (d.get('SELECT * FROM items WHERE sync_id = ? AND deleted_at IS NULL', [syncId]) as unknown as Item) ??
    null
  )
}

/** Backups carry their own timestamps; a live add always uses now. */
const stampValue = (v: number | null | undefined, now: number): number =>
  typeof v === 'number' && Number.isFinite(v) && v > 0 ? v : now

export function addItem(it: NewItem): Item | null {
  const d = db
  if (!d) return null
  const now = Date.now()
  const info = d.run(
    `INSERT INTO items
       (type, title, cover_url, source_url, read_url, anilist_id, adapter, status,
        current, current_label, latest, total, note, created_at, updated_at, last_checked, muted,
        sync_id, progress_rev, meta_at, deleted_at)
     VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,NULL,?,?,0,?,NULL)`,
    [
      it.type,
      it.title,
      storeCover(it.cover_url ?? null), // data URLs land in covers/ (every path: add, import, sync)
      it.source_url ?? null,
      it.read_url ?? null,
      it.anilist_id ?? null,
      it.adapter ?? null,
      it.status ?? 'watching',
      it.current ?? 0,
      it.current_label ?? null,
      it.latest ?? 0,
      it.total ?? null,
      it.note ?? null,
      stampValue(it.created_at, now),
      stampValue(it.updated_at, now),
      it.muted ? 1 : 0,
      randomUUID(),
      stampValue(it.updated_at, now)
    ]
  )
  return getItem(Number(info.lastInsertRowid))
}

/** Every row of one import run in a single transaction — a bad row rolls the batch back. */
export function addItems(list: NewItem[]): Item[] {
  const d = db
  if (!d || !list.length) return []
  try {
    d.run('BEGIN')
    const out: Item[] = []
    for (const it of list) {
      const added = addItem(it)
      if (!added) throw new Error('không ghi được mục vào cơ sở dữ liệu')
      out.push(added)
    }
    d.run('COMMIT')
    return out
  } catch (e) {
    try {
      d.run('ROLLBACK')
    } catch {
      /* transaction already gone */
    }
    throw e
  }
}

const EDITABLE = [
  'type',
  'title',
  'cover_url',
  'source_url',
  'read_url',
  'anilist_id',
  'adapter',
  'status',
  'current',
  'current_label',
  'latest',
  'total',
  'note',
  'last_checked',
  'check_error',
  'check_reason',
  'moved_to',
  'fail_count',
  'last_ok',
  'muted'
] as const

export function updateItem(
  id: number,
  patch: Partial<Item>,
  opts: { touch?: boolean } = {}
): Item | null {
  const d = db
  if (!d) return null
  const current = getItem(id)
  const currentRecord = current as unknown as Record<string, unknown> | undefined
  const effective: Record<string, unknown> = {}
  for (const k of Object.keys(patch)) {
    if ((EDITABLE as readonly string[]).includes(k)) {
      const v = (patch as Record<string, unknown>)[k]
      effective[k] = k === 'cover_url' ? storeCover(typeof v === 'string' ? v : null) : v
    }
  }
  const identityKeys = ['source_url', 'anilist_id', 'adapter'] as const
  const changedIdentity = identityKeys.some((k) => {
    if (!(k in patch) || patch[k] === undefined) return false
    return (patch as Record<string, unknown>)[k] !== currentRecord?.[k]
  })
  if (changedIdentity) {
    effective.check_error = null
    effective.check_reason = null
    effective.moved_to = null
    effective.fail_count = 0
    effective.last_ok = null
  }
  const metaFields = ['type', 'title', 'total', 'status', 'note', 'muted', 'source_url'] as const
  const metaChanged = metaFields.some((k) => k in effective && effective[k] !== currentRecord?.[k])
  if (current && typeof effective.current === 'number') {
    const rev = Number(currentRecord?.progress_rev) || 0
    const next = nextProgressRev(rev, current.current, effective.current)
    if (next !== rev) effective.progress_rev = next
  }
  if (metaChanged) effective.meta_at = Date.now()
  const keys = Object.keys(effective)
  if (keys.length) {
    const touch = opts.touch !== false
    const setClause =
      keys.map((k) => `${k} = ?`).join(', ') + (touch ? ', updated_at = ?' : '')
    const values = keys.map((k) => effective[k])
    if (touch) values.push(Date.now())
    values.push(id)
    d.run(`UPDATE items SET ${setClause} WHERE id = ?`, values as never)
  }
  return getItem(id)
}

/**
 * The row goes, its cover file stays: covers/ is never garbage-collected because the
 * daily snapshots in backups/ still reference those names (see covers.ts).
 */
export function removeItem(id: number): void {
  if (!db) return
  const now = Date.now()
  db.run('UPDATE items SET deleted_at = ?, updated_at = ? WHERE id = ? AND deleted_at IS NULL', [
    now,
    now,
    id
  ])
}

/**
 * Đổi liên kết của mọi mục (kể cả dấu vết xoá) cùng với các cài đặt đi kèm trong một transaction.
 * Không đổi meta_at/updated_at: đổi tên miền không phải là người dùng sửa truyện. Trả số mục còn
 * sống đã đổi.
 */
export function rewriteLinks(
  map: (url: string | null) => string | null,
  settings: Record<string, string>
): number {
  const d = db
  if (!d) throw new Error('cơ sở dữ liệu chưa mở')
  let count = 0
  d.run('BEGIN IMMEDIATE')
  try {
    for (const row of listSyncItems()) {
      const source = map(row.source_url)
      const read = map(row.read_url)
      if (source === row.source_url && read === row.read_url) continue
      d.run(
        `UPDATE items SET source_url=?, read_url=?, check_error=NULL, check_reason=NULL,
           moved_to=NULL, fail_count=0 WHERE id=?`,
        [source, read, row.id]
      )
      if (row.deleted_at == null) count++
    }
    for (const [k, v] of Object.entries(settings)) setSetting(k, v)
    d.run('COMMIT')
  } catch (e) {
    try {
      d.run('ROLLBACK')
    } catch {
      /* transaction đã đóng */
    }
    throw e
  }
  return count
}

/**
 * Ghi kết quả gộp vào DB trong một transaction. Không đụng tới meta_at/progress_rev bằng
 * logic sửa tay: các cột đồng bộ lấy nguyên từ kết quả gộp. Bìa, notified_latest, lỗi nguồn
 * và các trường cục bộ khác của dòng cũ được giữ nguyên.
 */
export function applySyncMerge(
  merged: SyncItem[],
  localMatches: Record<string, string>
): void {
  const d = db
  if (!d) throw new Error('cơ sở dữ liệu chưa mở')
  const rows = d.all('SELECT * FROM items') as unknown as Item[]
  const bySyncId = new Map(rows.map((row) => [row.sync_id, row]))
  d.run('BEGIN IMMEDIATE')
  try {
    for (const item of merged) {
      const oldSyncId = localMatches[item.sync_id]
      const old = oldSyncId ? bySyncId.get(oldSyncId) : undefined
      if (old) {
        d.run(
          `UPDATE items SET type=?, title=?, source_url=?, read_url=?, anilist_id=?, adapter=?,
             status=?, current=?, current_label=?, latest=?, last_ok=?, total=?, note=?, muted=?,
             created_at=?, updated_at=?, sync_id=?, progress_rev=?, meta_at=?, deleted_at=?
           WHERE id = ?`,
          [
            item.type,
            item.title,
            item.source_url,
            item.read_url,
            item.anilist_id,
            item.adapter,
            item.status,
            item.current,
            item.current_label,
            item.latest,
            item.latest_at,
            item.total,
            item.note,
            item.muted,
            item.created_at,
            item.updated_at,
            item.sync_id,
            item.progress_rev,
            item.meta_at,
            item.deleted_at,
            old.id
          ]
        )
      } else {
        d.run(
          `INSERT INTO items
             (type, title, cover_url, source_url, read_url, anilist_id, adapter, status,
              current, current_label, latest, total, note, created_at, updated_at,
              last_checked, check_error, check_reason, moved_to, fail_count, last_ok, muted,
              notified_latest, sync_id, progress_rev, meta_at, deleted_at)
           VALUES (?,?,NULL,?,?,?,?,?,?,?,?,?,?,?,?,NULL,NULL,NULL,NULL,0,?,?,?,?,?,?,?)`,
          [
            item.type,
            item.title,
            item.source_url,
            item.read_url,
            item.anilist_id,
            item.adapter,
            item.status,
            item.current,
            item.current_label,
            item.latest,
            item.total,
            item.note,
            item.created_at,
            item.updated_at,
            item.latest_at,
            item.muted,
            item.latest,
            item.sync_id,
            item.progress_rev,
            item.meta_at,
            item.deleted_at
          ]
        )
      }
    }
    d.run('COMMIT')
  } catch (e) {
    try {
      d.run('ROLLBACK')
    } catch {
      /* transaction đã đóng */
    }
    throw e
  }
}
