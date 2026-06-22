import { Notification, BrowserWindow } from 'electron'
import { refreshAllCore, type FreshHit } from './refresh'
import { getSettings } from './settings'

let timer: ReturnType<typeof setInterval> | null = null
let running = false
let onChanged: ((newCount: number) => void) | null = null

export function onItemsChanged(fn: (n: number) => void): void {
  onChanged = fn
}

function notify(fresh: FreshHit[]): void {
  if (!Notification.isSupported()) return
  const n =
    fresh.length === 1
      ? new Notification({
          title: fresh[0].item.title,
          body: `New chapter ${fresh[0].to} is out`
        })
      : new Notification({
          title: `${fresh.length} titles updated`,
          body: fresh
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

/** Run one background pass: refresh non-muted items, notify on new chapters. */
export async function runBackgroundRefresh(): Promise<number> {
  if (running) return 0
  running = true
  try {
    const { fresh } = await refreshAllCore({ respectMute: true })
    if (fresh.length && getSettings().notifications) notify(fresh)
    onChanged?.(fresh.length)
    return fresh.length
  } finally {
    running = false
  }
}

export function startScheduler(): void {
  stopScheduler()
  const mins = getSettings().refreshMinutes
  if (mins > 0) {
    timer = setInterval(() => {
      runBackgroundRefresh().catch(() => {})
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
