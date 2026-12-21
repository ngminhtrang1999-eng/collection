import { app, BrowserWindow, protocol, shell, Tray } from 'electron'
import { join } from 'path'
import { initDb, closeDb, listItems } from './db'
import { registerIpc } from './ipc'
import { readCoverFor } from './covers'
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
import { initSyncService, stopSyncService } from './sync-service'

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

// Cover files live in <userData>/covers and reach the window through cover://img/<name>.
// Must happen before the app is ready.
protocol.registerSchemesAsPrivileged([
  { scheme: 'cover', privileges: { standard: true, secure: true } }
])

/**
 * Serve cover:// references from covers/. fileFromCoverRef (inside readCoverFor) is the
 * only path from a URL to a file name, so a crafted address cannot escape the folder.
 */
function registerCoverProtocol(): void {
  protocol.handle('cover', async (request) => {
    const img = await readCoverFor(request.url)
    if (!img) return new Response('Not found', { status: 404 })
    return new Response(new Uint8Array(img.bytes), {
      headers: {
        'Content-Type': img.mime,
        // the name is the hash of the bytes: this URL can never mean a different image
        'Cache-Control': 'public, max-age=31536000, immutable'
      }
    })
  })
}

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
  registerCoverProtocol() // before any window can load a cover:// image
  initDb()
  registerIpc(applyAutostart)
  void initSyncService()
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
  void stopSyncService()
})

app.on('will-quit', () => {
  closeDb()
  tray?.destroy()
  tray = null // a late badge update must not talk to a destroyed tray
})
