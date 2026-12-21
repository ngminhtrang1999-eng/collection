import { app, BrowserWindow, shell, Tray } from 'electron'
import { join } from 'path'
import { initDb, closeDb, listItems } from './db'
import { registerIpc } from './ipc'
import { createTray, trayIcon, setTrayBadge } from './tray'
import { getSettings } from './settings'
import { safeHttpUrl } from './safe-url'
import { appQuitting, markQuitting } from './app-state'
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
const gotTheLock = app.requestSingleInstanceLock()
if (!gotTheLock) {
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
    if (!appQuitting()) {
      e.preventDefault()
      win.hide()
    }
  })

  win.on('closed', () => {
    mainWindow = null
  })

  // open external links in the OS browser, not inside the app
  win.webContents.setWindowOpenHandler(({ url }) => {
    const safe = safeHttpUrl(url)
    if (safe) shell.openExternal(safe)
    return { action: 'deny' }
  })

  if (process.env['ELECTRON_RENDERER_URL']) {
    win.loadURL(process.env['ELECTRON_RENDERER_URL'])
  } else {
    win.loadFile(join(__dirname, '../renderer/index.html'))
  }
}

app.whenReady().then(() => {
  // without the single-instance lock this process is only quitting — never touch the db
  if (!gotTheLock) return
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
    const win = mainWindow
    if (win && !win.isDestroyed()) win.webContents.send('items-changed', n)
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

// Quit order: flag + timers first (before-quit) while the window can still save the last
// change, and only afterwards (will-quit) tear down the tray and the database.
app.on('before-quit', () => {
  markQuitting()
  stopScheduler()
})

app.on('will-quit', () => {
  closeDb()
  tray?.destroy()
  tray = null // a late badge update must not talk to a destroyed tray
})
