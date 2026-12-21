import { app, Tray, Menu, nativeImage, BrowserWindow } from 'electron'
import { markQuitting } from './app-state'

// 64×64 red rounded square with white "C" (see build/icon.png)
const ICON_B64 =
  'iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAYAAACqaXHeAAABDUlEQVR4nO3WSw7CMBAD0G7Zc//bcQ64AKU0488ksaVsE/upSBxHkpzm9Xi+VzjbDh+CcJe0IrjL2RHcxawA7lJ2BHehAAQgAHsAXGU5gGqmBUBnKgBW2gOo0hJAnVYArrQAcCcATgB0aSVCGYBdkn2/FEDx85ICKMaz35IAVMczDx3APTAALIAVPn86gHtcAAIQgAAEwAkwA0L+CAWADNAdQQKAQGC9VQJQITDfkAKMFGTfXwYYKXlVFn0fHaBSGpXR3gFAATgRKp2hAA6Eal84gBIB0ZUCwIZAdqQCMBDQ/egAKAhWLxnAXRBVDxtAlxOAAAQgANsifB0fgE0Qfo5fHeGv8StC3B6ebJQPSh+dKowTmRsAAAAASUVORK5CYII='

export const trayIcon = (): Electron.NativeImage =>
  nativeImage.createFromDataURL(`data:image/png;base64,${ICON_B64}`)

export function createTray(getWindow: () => BrowserWindow | null, onRefresh: () => void): Tray {
  const tray = new Tray(trayIcon().resize({ width: 16, height: 16 }))
  tray.setToolTip('Collection')

  const show = (): void => {
    const win = getWindow()
    if (!win) return
    win.show()
    win.focus()
  }

  const menu = Menu.buildFromTemplate([
    { label: 'Mở Collection', click: show },
    { label: '↻ Kiểm tra chương mới', click: onRefresh },
    { type: 'separator' },
    {
      label: 'Thoát',
      click: () => {
        markQuitting()
        app.quit()
      }
    }
  ])
  tray.setContextMenu(menu)
  tray.on('click', show)
  tray.on('double-click', show)
  return tray
}

export function setTrayBadge(tray: Tray, count: number): void {
  tray.setToolTip(count > 0 ? `Collection — ${count} chương mới` : 'Collection')
}
