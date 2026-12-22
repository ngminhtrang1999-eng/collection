import { useEffect, useRef, useState, type MouseEvent as ReactMouseEvent } from 'react'
import type { Settings, SyncStatus } from '../../../shared/types'
import { toast } from '../toast'

const INTERVALS = [
  { v: 0, label: 'Tắt' },
  { v: 15, label: 'Mỗi 15 phút' },
  { v: 30, label: 'Mỗi 30 phút' },
  { v: 60, label: 'Mỗi giờ' },
  { v: 180, label: 'Mỗi 3 giờ' },
  { v: 360, label: 'Mỗi 6 giờ' }
]

export default function SettingsModal({
  onClose,
  onAddressChanged
}: {
  onClose: () => void
  onAddressChanged: () => Promise<void>
}): JSX.Element {
  const [ntHost, setNtHost] = useState('')
  const [ntBusy, setNtBusy] = useState(false)
  const [s, setS] = useState<Settings | null>(null)
  const [sync, setSync] = useState<SyncStatus | null>(null)
  const [syncBusy, setSyncBusy] = useState(false)
  const downOnOverlay = useRef(false)

  useEffect(() => {
    window.api.getSettings().then(setS)
    window.api
      .ntAddress()
      .then((a) => setNtHost(a.host.replace(/^https:\/\//, '')))
      .catch(() => undefined)
    window.api.syncStatus().then(setSync).catch(() => setSync(null))
  }, [])

  const changeNtHost = async (): Promise<void> => {
    if (ntBusy) return
    setNtBusy(true)
    try {
      const r = await window.api.ntChangeAddress(ntHost)
      setNtHost(r.host.replace(/^https:\/\//, ''))
      if (r.ok) toast(`Đã lưu địa chỉ NetTruyen, đổi ${r.count} truyện`, 'success')
      else toast(r.error ?? 'Không đổi được địa chỉ', 'error')
      if (r.ok) await onAddressChanged()
    } catch {
      toast('Không đổi được địa chỉ', 'error')
    } finally {
      setNtBusy(false)
    }
  }

  const toggleSync = async (): Promise<void> => {
    if (!sync || syncBusy) return
    setSyncBusy(true)
    try {
      const next = await window.api.syncSetEnabled(!sync.enabled)
      setSync(next)
      if (next.error) toast(next.error, 'error')
      else toast(next.enabled ? 'Đã bật đồng bộ điện thoại' : 'Đã tắt đồng bộ điện thoại', 'success')
    } catch {
      toast('Không đổi được trạng thái đồng bộ', 'error')
    } finally {
      setSyncBusy(false)
    }
  }

  const cancelPairing = async (): Promise<void> => {
    if (syncBusy) return
    setSyncBusy(true)
    try {
      const next = await window.api.syncCancelPairing()
      setSync(next)
      if (next.error) toast(next.error, 'error')
      else toast('Đã huỷ ghép đôi; mã cũ không còn hiệu lực', 'success')
    } catch {
      toast('Không huỷ được ghép đôi', 'error')
    } finally {
      setSyncBusy(false)
    }
  }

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

        <div style={{ borderTop: '1px solid #343742', marginTop: 16, paddingTop: 14 }}>
          <h4 style={{ margin: '0 0 8px' }}>Địa chỉ NetTruyen</h4>
          <p className="hint" style={{ marginTop: 0 }}>
            App tự hỏi khi trang chuyển địa chỉ. Chỉ nhập tay khi bạn biết địa chỉ mới mà app chưa
            nhận ra; mọi truyện NetTruyen sẽ được đổi theo.
          </p>
          <div className="inline">
            <input
              value={ntHost}
              aria-label="Địa chỉ NetTruyen"
              spellCheck={false}
              onChange={(e) => setNtHost(e.target.value)}
            />
            <button
              className="btn ghost"
              onClick={() => void changeNtHost()}
              disabled={ntBusy || !ntHost.trim()}
            >
              {ntBusy ? 'Đang kiểm tra…' : 'Đổi địa chỉ'}
            </button>
          </div>
        </div>

        <div style={{ borderTop: '1px solid #343742', marginTop: 16, paddingTop: 14 }}>
          <h4 style={{ margin: '0 0 8px' }}>Đồng bộ điện thoại</h4>
          <p className="hint" style={{ marginTop: 0 }}>
            Mặc định tắt. Khi bật, PC mở cổng {sync?.port ?? 47811} trong mạng nội bộ để điện thoại gọi
            sang. Không chạy nền trên điện thoại.
          </p>
          {sync?.error && (
            <p role="alert" style={{ color: '#ffb4ab', fontSize: 13 }}>
              {sync.error}
            </p>
          )}
          <button
            className={sync?.enabled ? 'btn ghost' : 'btn primary'}
            onClick={() => void toggleSync()}
            disabled={syncBusy || !sync}
            style={{ minHeight: 48 }}
          >
            {sync?.enabled ? 'Tắt đồng bộ điện thoại' : 'Bật đồng bộ điện thoại'}
          </button>
          {sync?.enabled && (
            <div style={{ marginTop: 12 }}>
              <p className="hint" style={{ marginBottom: 8 }}>
                Trên điện thoại: Cài đặt → Đồng bộ ngay → quét mã QR này. Điện thoại sẽ lần lượt thử
                các địa chỉ IPv4 của PC. Bật WARP trên điện thoại không ảnh hưởng kết nối nội bộ này.
              </p>
              {sync.qrDataUrl && (
                <img
                  src={sync.qrDataUrl}
                  alt="Mã QR ghép đôi đồng bộ"
                  width={240}
                  height={240}
                  style={{ display: 'block', background: '#fff', padding: 8, borderRadius: 10 }}
                />
              )}
              <label htmlFor="sync-pairing-code" style={{ display: 'block', marginTop: 10, fontSize: 13 }}>
                Mã chữ để nhập tay (chứa khoá ghép đôi — không chia sẻ cho người khác)
              </label>
              <textarea
                id="sync-pairing-code"
                readOnly
                value={sync.pairingCode ?? ''}
                rows={4}
                onFocus={(e) => e.currentTarget.select()}
                style={{
                  width: '100%',
                  marginTop: 4,
                  fontFamily: 'monospace',
                  fontSize: 12,
                  resize: 'vertical'
                }}
              />
              <button
                className="btn ghost"
                onClick={() => void cancelPairing()}
                disabled={syncBusy}
                style={{ minHeight: 48, marginTop: 8 }}
              >
                Huỷ ghép đôi
              </button>
            </div>
          )}
        </div>
      </div>
    </div>
  )
}
