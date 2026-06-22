import { getSetting, setSetting } from './db'
import type { Settings, SortKey } from '../shared/types'

const DEFAULTS: Settings = {
  refreshMinutes: 30,
  notifications: true,
  autostart: false,
  sort: 'updated'
}

const num = (v: string | null, d: number): number => (v == null ? d : Number(v))
const bool = (v: string | null, d: boolean): boolean => (v == null ? d : v === 'true')

export function getSettings(): Settings {
  return {
    refreshMinutes: num(getSetting('refreshMinutes'), DEFAULTS.refreshMinutes),
    notifications: bool(getSetting('notifications'), DEFAULTS.notifications),
    autostart: bool(getSetting('autostart'), DEFAULTS.autostart),
    sort: (getSetting('sort') as SortKey) || DEFAULTS.sort
  }
}

export function setSettings(patch: Partial<Settings>): Settings {
  for (const [k, v] of Object.entries(patch)) setSetting(k, String(v))
  return getSettings()
}
