import { app, nativeImage, safeStorage } from 'electron'
import { randomBytes } from 'node:crypto'
import { mkdirSync, renameSync, unlinkSync, writeFileSync } from 'node:fs'
import { networkInterfaces } from 'node:os'
import { join } from 'node:path'
import QRCode from 'qrcode'
import * as db from './db'
import { inlineCover } from './covers'
import {
  emitBadgeChanged,
  emitItemsChanged,
  isScanRunning,
  waitForCurrentScan
} from './scheduler'
import { pickSyncItem } from './sync-merge'
import { rebaseNtUrl } from './nt-address'
import { ntAddress } from './nettruyen'
import { SyncTcpServer, type SyncCoverData } from './sync-server'
import type { Item, SyncStatus } from '../shared/types'

export const SYNC_PORT = 47811
const KEY_SETTING = 'sync_key_enc'
const ENABLED_SETTING = 'sync_enabled'
const ENC_PREFIX = 'enc:'

let server: SyncTcpServer | null = null
let activeKey: Buffer | null = null
let lastError: string | null = null

function encryptKey(key: Buffer): string | null {
  try {
    if (!safeStorage.isEncryptionAvailable()) return null
    return ENC_PREFIX + safeStorage.encryptString(key.toString('base64')).toString('base64')
  } catch {
    return null
  }
}

function decryptStoredKey(): Buffer | null {
  try {
    const blob = db.getSetting(KEY_SETTING)
    if (!blob || !blob.startsWith(ENC_PREFIX) || !safeStorage.isEncryptionAvailable()) return null
    const decoded = Buffer.from(
      safeStorage.decryptString(Buffer.from(blob.slice(ENC_PREFIX.length), 'base64')),
      'base64'
    )
    return decoded.length === 32 ? decoded : null
  } catch {
    return null
  }
}

function storeNewKey(): Buffer | null {
  if (!safeStorage.isEncryptionAvailable()) return null
  const key = randomBytes(32)
  const encrypted = encryptKey(key)
  if (!encrypted) return null
  db.setSetting(KEY_SETTING, encrypted)
  activeKey = key
  return key
}

function pairingPayload(key: Buffer): string {
  const addresses: string[] = []
  for (const list of Object.values(networkInterfaces())) {
    for (const address of list ?? []) {
      const ipv4 = address.family === 'IPv4' || String(address.family) === '4'
      if (!ipv4 || address.internal) continue
      if (!addresses.includes(address.address)) addresses.push(address.address)
    }
  }
  return JSON.stringify({
    v: 1,
    hosts: addresses,
    port: SYNC_PORT,
    key: key.toString('base64url')
  })
}

function emitChanged(): void {
  emitItemsChanged(0)
  emitBadgeChanged()
}

function backupBeforeSync(): void {
  const rows = db.listSyncItems()
  const dir = join(app.getPath('userData'), 'sync-backups')
  mkdirSync(dir, { recursive: true })
  const name = `sync-${new Date().toISOString().replace(/[:.]/g, '-')}.json`
  const target = join(dir, name)
  const tmp = `${target}.tmp`
  try {
    writeFileSync(
      tmp,
      JSON.stringify({ version: 1, created_at: Date.now(), items: rows }),
      'utf-8'
    )
    renameSync(tmp, target)
  } catch (e) {
    try {
      unlinkSync(tmp)
    } catch {
      /* chưa kịp tạo tệp tạm */
    }
    throw e
  }
}

function resizeCoverForPhone(item: Item): SyncCoverData | null {
  const value = item.cover_url
  if (!value) return null
  let bytes: Buffer
  try {
    if (value.startsWith('cover://') || value.startsWith('data:image/')) {
      const dataUrl = inlineCover(value)
      if (!dataUrl || !dataUrl.startsWith('data:') || !dataUrl.includes(',')) return null
      bytes = Buffer.from(dataUrl.slice(dataUrl.indexOf(',') + 1), 'base64')
    } else {
      // Ảnh mạng không nằm trong kho PC: điện thoại tự tải bìa từ nguồn.
      return null
    }
  } catch {
    return null
  }
  if (!bytes.length) return null
  try {
    const image = nativeImage.createFromBuffer(bytes)
    if (image.isEmpty()) return null
    const size = image.getSize()
    if (!size.width || !size.height) return null
    const longest = Math.max(size.width, size.height)
    const resized = longest > 480
      ? image.resize({
          width: Math.max(1, Math.round((size.width * 480) / longest)),
          height: Math.max(1, Math.round((size.height * 480) / longest)),
          quality: 'good'
        })
      : image
    const jpeg = resized.toJPEG(82)
    if (!jpeg.length) return null
    return { data: jpeg.toString('base64'), mime: 'image/jpeg' }
  } catch {
    return null
  }
}

async function startServer(): Promise<void> {
  if (!activeKey) throw new Error('Thiếu khoá ghép đôi')
  if (server) return
  const next = new SyncTcpServer({
    port: SYNC_PORT,
    getKey: () => activeKey,
    getLocalItems: () =>
      db.listSyncItems().map((item) => pickSyncItem(item as unknown as Parameters<typeof pickSyncItem>[0])),
    applyMerged: (merged, localMatches) => {
      // máy kia có thể còn ở tên miền cũ: đưa liên kết NetTruyen về địa chỉ máy này đang dùng
      const addr = ntAddress()
      db.applySyncMerge(
        merged.map((i) => ({
          ...i,
          source_url: rebaseNtUrl(i.source_url, addr),
          read_url: rebaseNtUrl(i.read_url, addr)
        })),
        localMatches
      )
    },
    backup: () => backupBeforeSync(),
    isScanRunning,
    waitForScan: waitForCurrentScan,
    getCover: (syncId) => {
      const item = db.getLiveItemBySyncId(syncId)
      return item ? resizeCoverForPhone(item) : null
    },
    onItemsChanged: emitChanged
  })
  await next.start()
  server = next
}

async function stopServer(): Promise<void> {
  const old = server
  server = null
  if (old) await old.stop()
}

export async function initSyncService(): Promise<void> {
  if (db.getSetting(ENABLED_SETTING) !== 'true') return
  activeKey = decryptStoredKey()
  if (!activeKey) {
    db.setSetting(ENABLED_SETTING, 'false')
    lastError = 'Không đọc được khoá ghép đôi đã mã hoá. Hãy bật lại đồng bộ.'
    return
  }
  try {
    await startServer()
    lastError = null
  } catch {
    lastError = `Không mở được cổng ${SYNC_PORT}. Cổng có thể đang được ứng dụng khác sử dụng.`
    db.setSetting(ENABLED_SETTING, 'false')
    await stopServer()
  }
}

export async function getSyncStatus(): Promise<SyncStatus> {
  const running = server !== null && activeKey !== null
  const pairingCode = running && activeKey ? pairingPayload(activeKey) : null
  let qrDataUrl: string | null = null
  if (pairingCode) {
    try {
      qrDataUrl = await QRCode.toDataURL(pairingCode, {
        width: 320,
        margin: 1,
        errorCorrectionLevel: 'M'
      })
    } catch {
      qrDataUrl = null
    }
  }
  return {
    enabled: running,
    running,
    port: SYNC_PORT,
    pairingCode,
    qrDataUrl,
    error: lastError
  }
}

export async function setSyncEnabled(enabled: boolean): Promise<SyncStatus> {
  if (enabled) {
    if (!safeStorage.isEncryptionAvailable()) {
      lastError = 'Không mã hoá được khoá ghép đôi bằng safeStorage nên không thể bật đồng bộ.'
      db.setSetting(ENABLED_SETTING, 'false')
      return getSyncStatus()
    }
    try {
      if (!activeKey) {
        activeKey = decryptStoredKey()
        if (!activeKey) activeKey = storeNewKey()
      }
      if (!activeKey) throw new Error('không tạo được khoá')
      await startServer()
      db.setSetting(ENABLED_SETTING, 'true')
      lastError = null
    } catch {
      lastError = `Không mở được cổng ${SYNC_PORT}. Cổng có thể đang được ứng dụng khác sử dụng.`
      db.setSetting(ENABLED_SETTING, 'false')
      await stopServer()
    }
  } else {
    await stopServer()
    db.setSetting(ENABLED_SETTING, 'false')
    lastError = null
  }
  return getSyncStatus()
}

/** Huỷ ghép đôi: sinh khoá mới, đóng kết nối cũ; khoá cũ mất hiệu lực ngay. */
export async function cancelSyncPairing(): Promise<SyncStatus> {
  if (!safeStorage.isEncryptionAvailable()) {
    activeKey = null
    db.setSetting(KEY_SETTING, '')
    lastError = 'Không mã hoá được khoá ghép đôi bằng safeStorage.'
    await stopServer()
    db.setSetting(ENABLED_SETTING, 'false')
    return getSyncStatus()
  }
  const wasRunning = server !== null
  await stopServer()
  db.setSetting(KEY_SETTING, '')
  activeKey = null
  const nextKey = storeNewKey()
  if (!nextKey) {
    lastError = 'Không tạo được khoá ghép đôi mới.'
    db.setSetting(ENABLED_SETTING, 'false')
    return getSyncStatus()
  }
  if (wasRunning) {
    try {
      await startServer()
      db.setSetting(ENABLED_SETTING, 'true')
      lastError = null
    } catch {
      lastError = `Không mở lại được cổng ${SYNC_PORT} sau khi đổi khoá.`
      db.setSetting(ENABLED_SETTING, 'false')
      await stopServer()
    }
  } else {
    lastError = null
  }
  return getSyncStatus()
}

export async function stopSyncService(): Promise<void> {
  await stopServer()
}
