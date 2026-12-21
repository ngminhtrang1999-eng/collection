import { useEffect, useRef, useState, type MouseEvent as ReactMouseEvent } from 'react'
import type { Settings } from '../../../shared/types'
import { toast } from '../toast'

const INTERVALS = [
  { v: 0, label: 'Tắt' },
  { v: 15, label: 'Mỗi 15 phút' },
  { v: 30, label: 'Mỗi 30 phút' },
  { v: 60, label: 'Mỗi giờ' },
  { v: 180, label: 'Mỗi 3 giờ' },
  { v: 360, label: 'Mỗi 6 giờ' }
]

export default function SettingsModal({ onClose }: { onClose: () => void }): JSX.Element {
  const [s, setS] = useState<Settings | null>(null)
  const downOnOverlay = useRef(false)

  useEffect(() => {
    window.api.getSettings().then(setS)
  }, [])

  // Esc closes this modal
  useEffect(() => {
    const onKey = (e: KeyboardEvent): void => {
      if (e.key === 'Escape') onClose()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onClose])

  const patch = async (p: Partial<Settings>): Promise<void> => {
    const next = await window.api.setSettings(p)
    setS(next)
    toast('Đã lưu cài đặt', 'success')
  }

  const outsideClose = {
    onMouseDown: (e: ReactMouseEvent<HTMLDivElement>) => {
      downOnOverlay.current = e.target === e.currentTarget
    },
    onMouseUp: (e: ReactMouseEvent<HTMLDivElement>) => {
      const startedOutside = downOnOverlay.current
      downOnOverlay.current = false
      // press started inside the panel (text selection) → release outside does not close
      if (startedOutside && e.target === e.currentTarget) onClose()
    }
  }

  if (!s) return <div className="overlay" onClick={onClose} />

  return (
    <div className="overlay" {...outsideClose}>
      <div
        className="modal"
        role="dialog"
        aria-modal="true"
        aria-label="Cài đặt"
        style={{ width: 440 }}
      >
        <div className="modal-head">
          <h3>Cài đặt</h3>
          <button className="x" onClick={onClose} aria-label="Đóng">
            ✕
          </button>
        </div>

        <div className="field">
          <label>Tự kiểm tra chương mới chạy nền</label>
          <select
            value={s.refreshMinutes}
            aria-label="Tự kiểm tra chương mới chạy nền"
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
          <span>Thông báo trên màn hình khi có chương mới</span>
        </label>

        <label className="toggle">
          <input
            type="checkbox"
            checked={s.autostart}
            onChange={(e) => patch({ autostart: e.target.checked })}
          />
          <span>Khởi động cùng Windows (chạy ẩn dưới khay hệ thống)</span>
        </label>

        <p className="hint" style={{ marginTop: 14 }}>
          Đóng cửa sổ vẫn giữ app chạy dưới khay hệ thống để việc kiểm tra nền tiếp tục. Muốn thoát
          hẳn, dùng menu khay.
        </p>
      </div>
    </div>
  )
}
