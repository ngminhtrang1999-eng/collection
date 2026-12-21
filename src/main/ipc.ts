import { ipcMain, shell, dialog, BrowserWindow } from 'electron'
import { writeFile, readFile } from 'fs/promises'
import * as db from './db'
import { searchAniList } from './anilist'
import { importFromUrl, nextChapterUrl } from './scraper'
import { chapterNumFromUrl } from './parse'
import * as nt from './nettruyen'
import { refreshOne } from './refresh'
import { getSettings, setSettings } from './settings'
import {
  restartScheduler,
  runRefresh,
  emitItemsChanged,
  emitBadgeChanged
} from './scheduler'
import type { Item, NewItem, ItemType, Settings } from '../shared/types'

const EXPORT_FIELDS: (keyof Item)[] = [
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
  'note'
]

function dedupeKey(i: { type: string; title: string }): string {
  return `${i.type}::${i.title.trim().toLowerCase()}`
}

export type AutostartFn = (enabled: boolean) => void

export function registerIpc(applyAutostart: AutostartFn): void {
  ipcMain.handle('list', () => db.listItems())

  ipcMain.handle('add', (_e, item: NewItem) => {
    const added = db.addItem(item)
    emitBadgeChanged()
    return added
  })

  ipcMain.handle('update', (_e, id: number, patch: Partial<Item>) => {
    const updated = db.updateItem(id, patch)
    emitBadgeChanged()
    return updated
  })

  ipcMain.handle('remove', (_e, id: number) => {
    db.removeItem(id)
    emitBadgeChanged()
  })

  ipcMain.handle('setProgress', (_e, id: number, current: number, label?: string | null) => {
    const patch: Partial<Item> = { current }
    if (label !== undefined) patch.current_label = label
    const updated = db.updateItem(id, patch)
    emitBadgeChanged()
    return updated
  })

  ipcMain.handle('searchAniList', (_e, query: string, type: ItemType) => searchAniList(query, type))

  ipcMain.handle('importUrl', (_e, url: string) => importFromUrl(url))

  ipcMain.handle('openExternal', (_e, url: string) => shell.openExternal(url))

  // Follow the on-page next/prev link, sync progress + read_url. Optionally open it.
  ipcMain.handle('gotoChapter', async (_e, id: number, dir: 'next' | 'prev', open = false) => {
    const it = db.getItem(id)
    if (!it.read_url) throw new Error('Chưa có link chương để đọc')
    const url = await nextChapterUrl(it.read_url, dir)
    if (!url) throw new Error(dir === 'next' ? 'Chưa có chương tiếp theo' : 'Chưa có chương trước đó')
    const chapterNum = chapterNumFromUrl(url)
    const next =
      chapterNum > 0 ? chapterNum : Math.max(0, it.current + (dir === 'next' ? 1 : -1))
    const updated = db.updateItem(id, {
      read_url: url,
      current: next,
      latest: Math.max(it.latest, next)
    })
    emitBadgeChanged()
    if (open) await shell.openExternal(url)
    return updated
  })

  ipcMain.handle('exportData', async (e) => {
    const win = BrowserWindow.fromWebContents(e.sender) ?? undefined
    const { canceled, filePath } = await dialog.showSaveDialog(win!, {
      title: 'Export collection',
      defaultPath: 'collection-backup.json',
      filters: [{ name: 'JSON', extensions: ['json'] }]
    })
    if (canceled || !filePath) return { ok: false, count: 0 }
    const items = db.listItems().map((it) => {
      const o: Record<string, unknown> = {}
      for (const f of EXPORT_FIELDS) o[f] = it[f]
      return o
    })
    const payload = { app: 'collection', version: 1, exported_at: Date.now(), items }
    await writeFile(filePath, JSON.stringify(payload, null, 2), 'utf-8')
    return { ok: true, count: items.length, file: filePath }
  })

  ipcMain.handle('importData', async (e) => {
    const win = BrowserWindow.fromWebContents(e.sender) ?? undefined
    const { canceled, filePaths } = await dialog.showOpenDialog(win!, {
      title: 'Import collection',
      properties: ['openFile'],
      filters: [{ name: 'JSON', extensions: ['json'] }]
    })
    if (canceled || !filePaths[0]) return { ok: false, added: 0, skipped: 0 }
    const raw = await readFile(filePaths[0], 'utf-8')
    const parsed = JSON.parse(raw)
    const incoming: NewItem[] = Array.isArray(parsed) ? parsed : (parsed.items ?? [])
    const seen = new Set(db.listItems().map(dedupeKey))
    let added = 0
    let skipped = 0
    for (const it of incoming) {
      if (!it || !it.type || !it.title) {
        skipped++
        continue
      }
      const key = dedupeKey(it)
      if (seen.has(key)) {
        skipped++
        continue
      }
      db.addItem(it)
      seen.add(key)
      added++
    }
    if (added > 0) emitBadgeChanged()
    return { ok: true, added, skipped }
  })

  ipcMain.handle('refresh', async (_e, id: number) => {
    const r = await refreshOne(db.getItem(id))
    emitBadgeChanged()
    return r
  })

  ipcMain.handle('refreshAll', async () => {
    const { results } = await runRefresh({ respectMute: false })
    return results
  })

  ipcMain.handle('getSettings', () => getSettings())

  ipcMain.handle('setSettings', (_e, patch: Partial<Settings>) => {
    const next = setSettings(patch)
    if ('refreshMinutes' in patch) restartScheduler()
    if ('autostart' in patch) applyAutostart(next.autostart)
    return next
  })

  // ---- nettruyen.gg account: log in once, then import every followed comic ----
  ipcMain.handle('ntLogin', (e) => {
    const win = BrowserWindow.fromWebContents(e.sender) ?? null
    return nt.login(win)
  })

  ipcMain.handle('ntStatus', () => nt.status())

  ipcMain.handle('ntSetCookie', async (_e, raw: string) => {
    try {
      const count = await nt.saveCookieRaw(raw)
      const s = await nt.status()
      return { ok: s.loggedIn, count }
    } catch {
      return { ok: false, count: 0 }
    }
  })

  ipcMain.handle('ntSignOut', async () => {
    await nt.clearCookies()
  })

  ipcMain.handle('ntSync', async () => {
    const res = await nt.syncFollowed()
    // background notification badge is derived from the list — nudge the renderer
    emitItemsChanged(0)
    return res
  })
}
