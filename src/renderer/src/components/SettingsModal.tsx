import { useEffect, useState } from 'react'
import type { Settings } from '../../../shared/types'
import { toast } from '../toast'

const INTERVALS = [
  { v: 0, label: 'Off' },
  { v: 15, label: 'Every 15 min' },
  { v: 30, label: 'Every 30 min' },
  { v: 60, label: 'Every hour' },
  { v: 180, label: 'Every 3 hours' },
  { v: 360, label: 'Every 6 hours' }
]

export default function SettingsModal({ onClose }: { onClose: () => void }): JSX.Element {
  const [s, setS] = useState<Settings | null>(null)

  useEffect(() => {
    window.api.getSettings().then(setS)
  }, [])

  const patch = async (p: Partial<Settings>): Promise<void> => {
    const next = await window.api.setSettings(p)
    setS(next)
    toast('Settings saved', 'success')
  }

  if (!s) return <div className="overlay" onClick={onClose} />

  return (
    <div className="overlay" onClick={onClose}>
      <div className="modal" onClick={(e) => e.stopPropagation()} style={{ width: 440 }}>
        <div className="modal-head">
          <h3>Settings</h3>
          <button className="x" onClick={onClose}>
            ✕
          </button>
        </div>

        <div className="field">
          <label>Background auto-check for new chapters</label>
          <select
            value={s.refreshMinutes}
            onChange={(e) => patch({ refreshMinutes: Number(e.target.value) })}
          >
            {INTERVALS.map((i) => (
              <option key={i.v} value={i.v}>
                {i.label}
              </option>
            ))}
          </select>
        </div>

        <label className="toggle">
          <input
            type="checkbox"
            checked={s.notifications}
            onChange={(e) => patch({ notifications: e.target.checked })}
          />
          <span>Desktop notifications when new chapters drop</span>
        </label>

        <label className="toggle">
          <input
            type="checkbox"
            checked={s.autostart}
            onChange={(e) => patch({ autostart: e.target.checked })}
          />
          <span>Start with Windows (runs hidden in the tray)</span>
        </label>

        <p className="hint" style={{ marginTop: 14 }}>
          Closing the window keeps the app running in the system tray so background checks continue.
          Quit fully from the tray menu.
        </p>
      </div>
    </div>
  )
}
