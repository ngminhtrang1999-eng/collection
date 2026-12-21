import { app, BrowserWindow, shell, Tray } from 'electron'
import { join } from 'path'
import { initDb, closeDb, listItems } from './db'
import { registerIpc } from './ipc'
import { createTray, trayIcon, setTrayBadge } from './tray'
import { getSettings } from './settings'
import {
  startScheduler,
  stopScheduler,
  runRefresh,
  onItemsChanged,
  onBadgeChanged
} from './scheduler'

let mainWindow: BrowserWindow | null = null
let tray: Tray | null = null

// single instance: focus existing window instead of launching a second app
if (!app.requestSingleInstanceLock()) {
  app.quit()
} else {
  app.on('second-instance', () => {
    if (mainWindow) {
      mainWindow.show()
      mainWindow.focus()
    }
  })
}

const startHidden = process.argv.includes('--hidden')

function applyAutostart(enabled: boolean): void {
  app.setLoginItemSettings({
    openAtLogin: enabled,
    args: ['--hidden']
  })
}

function unreadCount(): number {
  return listItems().filter((i) => i.latest > i.current && !i.muted).length
}

function updateBadge(): void {
  if (tray) setTrayBadge(tray, unreadCount())
}

function createWindow(): void {
  const win = new BrowserWindow({
    width: 1280,
    height: 820,
    minWidth: 900,
    minHeight: 600,
    show: false,
    autoHideMenuBar: true,
    backgroundColor: '#141414',
    title: 'Collection',
    icon: trayIcon(),
    webPreferences: {
      preload: join(__dirname, '../preload/index.js'),
      sandbox: false,
      contextIsolation: true
    }
  })
  mainWindow = win

  win.on('ready-to-show', () => {
    if (!startHidden) win.show()
  })

  // Closing the window hides it to the tray instead of quitting.
  win.on('close', (e) => {
    if (!(app as unknown as { isQuitting?: boolean }).isQuitting) {
      e.preventDefault()
      win.hide()
    }
  })

  win.on('closed', () => {
    mainWindow = null
  })

  // open external links in the OS browser, not inside the app
  win.webContents.setWindowOpenHandler(({ url }) => {
    shell.openExternal(url)
    return { action: 'deny' }
  })

  if (process.env['ELECTRON_RENDERER_URL']) {
    win.loadURL(process.env['ELECTRON_RENDERER_URL'])
  } else {
    win.loadFile(join(__dirname, '../renderer/index.html'))
  }
}

app.whenReady().then(() => {
  app.setAppUserModelId('com.collection.tracker') // required for Windows notifications
  initDb()
  registerIpc(applyAutostart)
  createWindow()

  tray = createTray(
    () => mainWindow,
    () => {
      runRefresh({ respectMute: true }).catch(() => {})
    }
  )

  // background refresh → reload renderer + update tray badge
  onItemsChanged((n) => {
    updateBadge()
    mainWindow?.webContents.send('items-changed', n)
  })
  onBadgeChanged(updateBadge)
  startScheduler()
  updateBadge()

  // keep autostart registration in sync with the saved setting
  applyAutostart(getSettings().autostart)

  app.on('activate', () => {
    if (mainWindow) mainWindow.show()
    else createWindow()
  })
})

// Keep running in the tray when all windows are closed.
app.on('window-all-closed', () => {
  /* stay alive in tray; quit only from tray menu */
})

app.on('before-quit', () => {
  ;(app as unknown as { isQuitting: boolean }).isQuitting = true
  stopScheduler()
  closeDb()
  tray?.destroy()
})
