import { Database } from 'node-sqlite3-wasm'
import { app } from 'electron'
import { join } from 'path'
import type { Item, NewItem } from '../shared/types'

let db: Database

export function initDb(): void {
  const file = join(app.getPath('userData'), 'collection.db')
  db = new Database(file)
  db.exec(`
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
      muted         INTEGER NOT NULL DEFAULT 0
    );
    CREATE TABLE IF NOT EXISTS settings (
      key   TEXT PRIMARY KEY,
      value TEXT
    );
  `)
  // migrate older DBs: add columns introduced after first release
  const cols = db.all('PRAGMA table_info(items)') as unknown as { name: string }[]
  const has = (c: string): boolean => cols.some((x) => x.name === c)
  if (!has('read_url')) db.run('ALTER TABLE items ADD COLUMN read_url TEXT')
  if (!has('muted')) db.run('ALTER TABLE items ADD COLUMN muted INTEGER NOT NULL DEFAULT 0')
  if (!has('check_error')) db.run('ALTER TABLE items ADD COLUMN check_error TEXT')
  if (!has('check_reason')) db.run('ALTER TABLE items ADD COLUMN check_reason TEXT')
  if (!has('moved_to')) db.run('ALTER TABLE items ADD COLUMN moved_to TEXT')
  if (!has('fail_count')) {
    db.run('ALTER TABLE items ADD COLUMN fail_count INTEGER NOT NULL DEFAULT 0')
  }
  if (!has('last_ok')) db.run('ALTER TABLE items ADD COLUMN last_ok INTEGER')
}

export function closeDb(): void {
  if (db) db.close()
}

// ---- settings (key/value) ----
export function getSetting(key: string): string | null {
  const row = db.get('SELECT value FROM settings WHERE key = ?', [key]) as { value: string } | undefined
  return row ? row.value : null
}

export function setSetting(key: string, value: string): void {
  db.run(
    'INSERT INTO settings (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value',
    [key, value]
  )
}

export function allSettings(): Record<string, string> {
  const rows = db.all('SELECT key, value FROM settings') as unknown as { key: string; value: string }[]
  const out: Record<string, string> = {}
  for (const r of rows) out[r.key] = r.value
  return out
}

export function listItems(): Item[] {
  return db.all('SELECT * FROM items ORDER BY updated_at DESC') as unknown as Item[]
}

export function getItem(id: number): Item {
  return db.get('SELECT * FROM items WHERE id = ?', [id]) as unknown as Item
}

export function addItem(it: NewItem): Item {
  const now = Date.now()
  const info = db.run(
    `INSERT INTO items
       (type, title, cover_url, source_url, read_url, anilist_id, adapter, status,
        current, current_label, latest, total, note, created_at, updated_at, last_checked)
     VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,NULL)`,
    [
      it.type,
      it.title,
      it.cover_url ?? null,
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
      now,
      now
    ]
  )
  return getItem(Number(info.lastInsertRowid))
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
): Item {
  const current = getItem(id) as Item | undefined
  const currentRecord = current as unknown as Record<string, unknown> | undefined
  const effective: Record<string, unknown> = {}
  for (const k of Object.keys(patch)) {
    if ((EDITABLE as readonly string[]).includes(k)) {
      effective[k] = (patch as Record<string, unknown>)[k]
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
  const keys = Object.keys(effective)
  if (keys.length) {
    const touch = opts.touch !== false
    const setClause =
      keys.map((k) => `${k} = ?`).join(', ') + (touch ? ', updated_at = ?' : '')
    const values = keys.map((k) => effective[k])
    if (touch) values.push(Date.now())
    values.push(id)
    db.run(`UPDATE items SET ${setClause} WHERE id = ?`, values as never)
  }
  return getItem(id)
}

export function removeItem(id: number): void {
  db.run('DELETE FROM items WHERE id = ?', [id])
}
