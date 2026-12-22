import { useState } from 'react'
import type { NetTruyenAddress } from '../../../shared/types'
import { toast } from '../toast'
import { errorText } from '../../../shared/error-text'

const name = (origin: string): string => origin.replace(/^https?:\/\//, '')

/** NetTruyen đổi tên miền: hỏi trước, đồng ý mới đổi liên kết và mở đăng nhập ở địa chỉ mới. */
export default function NtMoveBanner({
  move,
  onLater,
  onMoved
}: {
  move: NonNullable<NetTruyenAddress['move']>
  onLater: () => void
  onMoved: (loggedIn: boolean) => Promise<void>
}): JSX.Element {
  const [busy, setBusy] = useState(false)

  const accept = async (): Promise<void> => {
    setBusy(true)
    try {
      const r = await window.api.ntChangeAddress(move.to)
      if (!r.ok) {
        toast(r.error ?? 'Không đổi được địa chỉ', 'error')
        return
      }
      toast(`Đã đổi ${r.count} truyện sang ${name(r.host)}`, 'success')
      const status = await window.api.ntStatus()
      const login = status.loggedIn ? { ok: true } : await window.api.ntLogin()
      if (!login.ok) toast('Chưa đăng nhập NetTruyen. Bấm + Thêm để đăng nhập lại.', 'error')
      await onMoved(login.ok)
    } catch (e) {
      toast(errorText(e), 'error')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="warning-box nt-move" role="alert">
      <div className="warning-title">NetTruyen đã chuyển sang {name(move.to)}</div>
      <div className="warning-line">
        <span>
          {move.count > 0
            ? `Đổi địa chỉ của ${move.count} truyện? Tiến độ đọc giữ nguyên, bạn cần đăng nhập lại ở địa chỉ mới.`
            : 'Dùng địa chỉ mới? Bạn cần đăng nhập lại ở địa chỉ mới.'}
        </span>
        <button className="btn primary" onClick={() => void accept()} disabled={busy}>
          {busy ? 'Đang đổi…' : 'Đổi và đăng nhập'}
        </button>
        <button className="btn ghost" onClick={onLater} disabled={busy}>
          Để sau
        </button>
      </div>
    </div>
  )
}
