import { Notification, BrowserWindow } from 'electron'
import { refreshAllCore, type FreshHit, type RefreshOutcome } from './refresh'
import { getSettings } from './settings'
import { appQuitting } from './app-state'
import type { ScanProgress } from '../shared/types'

let timer: ReturnType<typeof setInterval> | null = null
let running: Promise<RefreshOutcome> | null = null
let onChanged: ((newCount: number) => void) | null = null
let onBadge: (() => void) | null = null

export function onItemsChanged(fn: (n: number) => void): void {
  onChanged = fn
}

export function onBadgeChanged(fn: () => void): void {
  onBadge = fn
}

/** Server đồng bộ hỏi trước khi gộp; PC đang quét thì chờ lượt quét hiện tại xong. */
export function isScanRunning(): boolean {
  return running !== null
}

export function waitForCurrentScan(): Promise<void> {
  if (!running) return Promise.resolve()
  return running.then(
    () => undefined,
    () => undefined
  )
}

export function emitItemsChanged(newCount: number = 0): void {
  onChanged?.(newCount)
}

export function emitBadgeChanged(): void {
  onBadge?.()
}

/** Live scan progress for every run (manual, scheduled, tray). null = the run is over. */
function sendScanProgress(p: ScanProgress | null): void {
  for (const w of BrowserWindow.getAllWindows()) {
    if (w.isDestroyed()) continue
    w.webContents.send('scan-progress', p)
  }
}

function notify(fresh: FreshHit[]): void {
  const items = fresh.filter((f) => !f.item.muted)
  if (!items.length) return
  if (!Notification.isSupported()) return
  const unit = (movie: boolean): string => (movie ? 'tập' : 'chương')
  const n =
    items.length === 1
      ? new Notification({
          title: items[0].item.title,
          body: `Đã có ${unit(items[0].item.type === 'movie')} mới: ${items[0].to}`
        })
      : new Notification({
          title: `${items.length} mục có phần mới`,
          body: items
            .slice(0, 5)
            .map((f) => `${f.item.title} → ${f.to}`)
            .join('\n')
        })
  n.on('click', () => {
    const win = BrowserWindow.getAllWindows()[0]
    win?.show()
    win?.focus()
  })
  n.show()
}

function mainWindowActive(): boolean {
  return BrowserWindow.getAllWindows().some((w) => w.isVisible() && w.isFocused())
}

/** One shared refresh run for IPC, scheduler, and tray. */
export function runRefresh(opts: { respectMute?: boolean } = {}): Promise<RefreshOutcome> {
  if (running) return running
  running = (async (): Promise<RefreshOutcome> => {
    try {
      const outcome = await refreshAllCore({
        respectMute: opts.respectMute,
        onProgress: (done, total) => sendScanProgress({ done, total })
      })
      // quitting: no dialogs, no reload ping to a window that is on its way out
      if (appQuitting()) return outcome
      if (
        outcome.fresh.length > 0 &&
        getSettings().notifications &&
        !mainWindowActive()
      ) {
        notify(outcome.fresh)
      }
      emitItemsChanged(outcome.fresh.length)
      return outcome
    } finally {
      sendScanProgress(null)
      running = null
    }
  })()
  return running
}

export function startScheduler(): void {
  stopScheduler()
  const mins = getSettings().refreshMinutes
  if (mins > 0) {
    timer = setInterval(() => {
      runRefresh({ respectMute: true }).catch(() => {})
    }, mins * 60_000)
  }
}

export function stopScheduler(): void {
  if (timer) {
    clearInterval(timer)
    timer = null
  }
}

export function restartScheduler(): void {
  startScheduler()
}
