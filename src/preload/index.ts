import { contextBridge, ipcRenderer } from 'electron'
import type { CollectionAPI, ScanProgress } from '../shared/types'

const api: CollectionAPI = {
  list: () => ipcRenderer.invoke('list'),
  add: (item) => ipcRenderer.invoke('add', item),
  update: (id, patch) => ipcRenderer.invoke('update', id, patch),
  remove: (id) => ipcRenderer.invoke('remove', id),
  setProgress: (id, current, label) => ipcRenderer.invoke('setProgress', id, current, label),
  searchAniList: (query, type) => ipcRenderer.invoke('searchAniList', query, type),
  importUrl: (url) => ipcRenderer.invoke('importUrl', url),
  openExternal: (url) => ipcRenderer.invoke('openExternal', url),
  gotoChapter: (id, dir, open) => ipcRenderer.invoke('gotoChapter', id, dir, open),
  refresh: (id) => ipcRenderer.invoke('refresh', id),
  refreshAll: () => ipcRenderer.invoke('refreshAll'),
  onTrayRefresh: (cb) => {
    const handler = (): void => cb()
    ipcRenderer.on('tray-refresh', handler)
    return () => ipcRenderer.removeListener('tray-refresh', handler)
  },
  exportData: () => ipcRenderer.invoke('exportData'),
  importData: () => ipcRenderer.invoke('importData'),
  getSettings: () => ipcRenderer.invoke('getSettings'),
  setSettings: (patch) => ipcRenderer.invoke('setSettings', patch),
  ntLogin: () => ipcRenderer.invoke('ntLogin'),
  ntAddress: () => ipcRenderer.invoke('ntAddress'),
  ntChangeAddress: (input) => ipcRenderer.invoke('ntChangeAddress', input),
  ntStatus: () => ipcRenderer.invoke('ntStatus'),
  ntSetCookie: (raw) => ipcRenderer.invoke('ntSetCookie', raw),
  ntSignOut: () => ipcRenderer.invoke('ntSignOut'),
  ntSync: () => ipcRenderer.invoke('ntSync'),
  syncStatus: () => ipcRenderer.invoke('syncStatus'),
  syncSetEnabled: (enabled) => ipcRenderer.invoke('syncSetEnabled', enabled),
  syncCancelPairing: () => ipcRenderer.invoke('syncCancelPairing'),
  onItemsChanged: (cb) => {
    const handler = (_e: unknown, n: number): void => cb(n)
    ipcRenderer.on('items-changed', handler)
    return () => ipcRenderer.removeListener('items-changed', handler)
  },
  onScanProgress: (cb) => {
    const handler = (_e: unknown, p: ScanProgress | null): void => cb(p)
    ipcRenderer.on('scan-progress', handler)
    return () => ipcRenderer.removeListener('scan-progress', handler)
  }
}

contextBridge.exposeInMainWorld('api', api)
