import { app } from 'electron'

/**
 * The quit flag lives on `app` and is set before the teardown handlers run, so anything that
 * is still awaiting network work (a refresh loop, a finished refresh, a tray badge) can bail
 * out before touching the window or the database handle that quit is about to take away.
 */
export function appQuitting(): boolean {
  return Boolean((app as unknown as { isQuitting?: boolean }).isQuitting)
}

export function markQuitting(): void {
  ;(app as unknown as { isQuitting: boolean }).isQuitting = true
}
