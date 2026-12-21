import { useEffect, useRef, useState } from 'react'
import type { Item, ItemType, Status } from '../../../shared/types'
import { chapterNumFromUrl } from '../../../shared/progress'
import { errorText } from '../../../shared/error-text'
import { toast } from '../toast'

const unit = (t: Item['type']): string => (t === 'movie' ? 'Tập' : 'Chương')

const TYPE_LABEL: Record<ItemType, string> = {
  movie: 'Phim / Series',
  ln: 'Light novel',
  comic: 'Truyện tranh'
}

/** The main process only opens http(s) links — a bad one comes back as a rejected call. */
const openLink = (url: string | null | undefined): void => {
  if (!url) return
  window.api
    .openExternal(url)
    .catch(() => toast('Không mở được link: link không hợp lệ', 'error'))
}

const STATUS: { v: Status; label: string }[] = [
  { v: 'watching', label: 'Đang xem' },
  { v: 'plan', label: 'Dự định' },
  { v: 'paused', label: 'Tạm dừng' },
  { v: 'completed', label: 'Hoàn thành' }
]

type EditForm = {
  title: string
  type: ItemType
  cover_url: string
  // true = the stored cover is a local file reference or inlined image: the field starts
  // empty and an empty field means "keep it", never "delete it"
  coverStored: boolean
  source_url: string
  read_url: string
  total: number | null
}

/** Covers this machine already holds for the item — a cover:// file or a data: image. */
const isStoredCover = (url: string | null): boolean =>
  !!url && (url.startsWith('cover://') || url.toLowerCase().startsWith('data:image/'))

export default function DetailModal({
  item,
  onClose,
  onChanged,
  onDeleted
}: {
  item: Item
  onClose: () => void
  onChanged: () => void
  onDeleted: () => void
}): JSX.Element {
  const [cur, setCur] = useState(String(item.current))
  // last number sent to the DB: a blur right after Enter must not save the same value twice
  const lastSaved = useRef(item.current)
  const [busy, setBusy] = useState(false)
  const [newChap, setNewChap] = useState('')
  const [editing, setEditing] = useState(false)
  const [note, setNote] = useState(item.note ?? '')
  const downOnOverlay = useRef(false)
  const formFromItem = (): EditForm => ({
    title: item.title,
    type: item.type,
    cover_url: isStoredCover(item.cover_url) ? '' : (item.cover_url ?? ''),
    coverStored: isStoredCover(item.cover_url),
    source_url: item.source_url ?? '',
    read_url: item.read_url ?? '',
    total: item.total
  })
  const [form, setForm] = useState<EditForm>(formFromItem)
  // the values the form was filled with when edit mode opened: saveEdit sends only the diffs
  const formBase = useRef<EditForm>(form)

  // refill from the current item every time edit mode opens, so a stale form can never
  // overwrite progress (read_url, latest…) that moved on while the window was open
  const startEdit = (over?: Partial<EditForm>): void => {
    const base = formFromItem()
    // the baseline is what is stored; a prefill like the moved link counts as a change
    formBase.current = base
    setForm({ ...base, ...over })
    setEditing(true)
  }
  const newCount = Math.max(0, Math.floor(item.latest - item.current))
  const readLink = item.read_url || item.source_url
  const curNum = (): number => {
    const n = Number(cur)
    return cur.trim() !== '' && Number.isFinite(n) && n >= 0 ? n : item.current
  }
  const readChap = item.read_url ? chapterNumFromUrl(item.read_url) : 0
  // read_url points at one exact chapter: a manual number change leaves it behind
  const staleHint =
    item.read_url && readChap > 0 && readChap !== item.current
      ? `Link đọc vẫn ở ${unit(item.type)} ${readChap}`
      : null

  // the field follows the item, e.g. after Next/Prev
  useEffect(() => {
    setCur(String(item.current))
    lastSaved.current = item.current
  }, [item.id, item.current])

  useEffect(() => {
    setNote(item.note ?? '')
  }, [item.id, item.note])

  const saveProgress = async (n: number): Promise<void> => {
    if (n === lastSaved.current) return // the number is already stored
    setCur(String(n))
    lastSaved.current = n
    try {
      await window.api.setProgress(item.id, n)
      onChanged()
    } catch (e) {
      // keep the field honest when the write failed
      lastSaved.current = item.current
      setCur(String(item.current))
      toast(errorText(e), 'error')
    }
  }

  // commits on Enter and on blur: finite, >= 0 and really different from what is stored
  const commitCur = async (): Promise<void> => {
    const n = cur.trim() === '' ? NaN : Number(cur)
    if (!Number.isFinite(n) || n < 0 || n === item.current) {
      setCur(String(item.current)) // empty or invalid → restore the old number
      return
    }
    if (n === lastSaved.current) return // Enter already saved this exact value
    await saveProgress(n)
  }

  const setStatus = async (s: Status): Promise<void> => {
    try {
      await window.api.update(item.id, { status: s })
      onChanged()
    } catch (e) {
      toast(errorText(e), 'error')
    }
  }

  const toggleMute = async (): Promise<void> => {
    try {
      await window.api.update(item.id, { muted: item.muted ? 0 : 1 })
      onChanged()
    } catch (e) {
      toast(errorText(e), 'error')
    }
  }

  const refresh = async (): Promise<void> => {
    setBusy(true)
    try {
      const r = await window.api.refresh(item.id)
      if (r.error) toast('Lỗi quét: ' + r.error, 'error')
      else toast(r.changed ? `Đã cập nhật → ${r.latest}` : 'Đã mới nhất rồi', 'success')
      onChanged()
    } catch (e) {
      toast(errorText(e), 'error')
    } finally {
      setBusy(false)
    }
  }

  // paste a newer chapter link after reading on → bump current + resume link (+ backfill cover)
  const updateReadLink = async (): Promise<void> => {
    const url = newChap.trim()
    if (!url) return
    setBusy(true)
    try {
      const r = await window.api.importUrl(url)
      if (!(r.current > 0)) {
        toast('Link không có số chương — giữ nguyên tiến độ hiện tại', 'error')
        return
      }
      await window.api.update(item.id, {
        read_url: url,
        current: r.current,
        latest: Math.max(item.latest, r.latest),
        ...(r.cover_url && !item.cover_url ? { cover_url: r.cover_url } : {})
      })
      setNewChap('')
      toast('Đã cập nhật vị trí đọc', 'success')
      onChanged()
    } catch (e) {
      toast('Không đọc được link: ' + errorText(e), 'error')
    } finally {
      setBusy(false)
    }
  }

  const useMovedLink = (): void => {
    if (!item.moved_to) return
    startEdit({ source_url: item.moved_to })
  }

  const goto = async (dir: 'next' | 'prev'): Promise<void> => {
    setBusy(true)
    try {
      await window.api.gotoChapter(item.id, dir)
      onChanged()
    } catch (e) {
      toast(errorText(e), 'error')
    } finally {
      setBusy(false)
    }
  }

  const openRead = (): void => {
    openLink(readLink)
  }

  // re-fetch title + cover + total from the series/chapter page (fix stale items)
  const reloadMeta = async (): Promise<void> => {
    const src = item.read_url || item.source_url
    if (!src) return
    setBusy(true)
    try {
      const r = await window.api.importUrl(src)
      await window.api.update(item.id, {
        cover_url: r.cover_url ?? item.cover_url,
        latest: Math.max(item.latest, r.latest)
      })
      toast('Đã tải lại bìa + thông tin', 'success')
      onChanged()
    } catch (e) {
      toast('Lỗi tải lại: ' + errorText(e), 'error')
    } finally {
      setBusy(false)
    }
  }

  const saveEdit = async (): Promise<void> => {
    if (!form.title.trim()) {
      toast('Chưa nhập tên', 'error')
      return
    }
    const base = formBase.current
    const patch: Partial<Item> = {}
    // only fields the user actually changed — never overwrite a background update of the rest
    if (form.title.trim() !== base.title.trim()) patch.title = form.title.trim()
    if (form.type !== base.type) patch.type = form.type
    // a stored cover keeps its field empty: only a newly typed URL changes it,
    // clearing the field only deletes a cover that is shown as a URL
    if (form.cover_url.trim() !== base.cover_url.trim()) {
      if (form.cover_url.trim() || !base.coverStored) patch.cover_url = form.cover_url.trim() || null
    }
    if (form.source_url.trim() !== base.source_url.trim()) patch.source_url = form.source_url.trim() || null
    if (form.read_url.trim() !== base.read_url.trim()) patch.read_url = form.read_url.trim() || null
    if (form.total !== base.total) patch.total = form.total
    if (!Object.keys(patch).length) {
      setEditing(false) // nothing changed → just close edit mode
      return
    }
    try {
      await window.api.update(item.id, patch)
      setEditing(false)
      toast('Đã lưu', 'success')
      onChanged()
    } catch (e) {
      // stay in edit mode so the typed values are not lost
      toast(errorText(e), 'error')
    }
  }

  // notes save on blur; empty text clears the column
  const saveNote = async (): Promise<void> => {
    const v = note.trim()
    if (v === (item.note ?? '').trim()) return
    try {
      await window.api.update(item.id, { note: v ? v : null })
      onChanged()
    } catch (e) {
      toast(errorText(e), 'error')
    }
  }

  // closing (✕, Esc, click outside) must still flush a pending note edit
  const requestClose = async (): Promise<void> => {
    await saveNote()
    onClose()
  }

  useEffect(() => {
    const onKey = (e: KeyboardEvent): void => {
      if (e.key !== 'Escape') return
      if (editing) {
        setEditing(false) // Esc leaves edit mode first
        return
      }
      void requestClose()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  })

  const del = async (): Promise<void> => {
    if (!confirm(`Xoá "${item.title}"?`)) return
    try {
      await window.api.remove(item.id)
      onDeleted()
    } catch (e) {
      toast(errorText(e), 'error')
    }
  }

  const TYPES: ItemType[] = ['movie', 'ln', 'comic']

  return (
    <div
      className="overlay"
      onMouseDown={(e) => {
        downOnOverlay.current = e.target === e.currentTarget
      }}
      onMouseUp={(e) => {
        const startedOutside = downOnOverlay.current
        downOnOverlay.current = false
        // press started inside the panel (text selection) → release outside does not close
        if (startedOutside && e.target === e.currentTarget) void requestClose()
      }}
    >
      <div className="modal detail" role="dialog" aria-modal="true" aria-label={item.title}>
        <div className="modal-head">
          <h3>{item.title}</h3>
          <div className="head-actions">
            <button
              className={`btn ghost small ${editing ? 'on' : ''}`}
              onClick={() => (editing ? setEditing(false) : startEdit())}
            >
              {editing ? 'Đóng sửa' : '✎ Sửa'}
            </button>
            <button className="x" onClick={() => void requestClose()} aria-label="Đóng">
              ✕
            </button>
          </div>
        </div>

        {editing && (
          <div className="edit-form">
            <div className="field">
              <label>Tên</label>
              <input
                value={form.title}
                onChange={(e) => setForm({ ...form, title: e.target.value })}
              />
            </div>
            <div className="field-row">
              {TYPES.map((t) => (
                <button
                  key={t}
                  className={`chip ${form.type === t ? 'on' : ''}`}
                  onClick={() => setForm({ ...form, type: t })}
                >
                  {TYPE_LABEL[t]}
                </button>
              ))}
            </div>
            <div className="field">
              <label>URL ảnh bìa</label>
              <input
                value={form.cover_url}
                onChange={(e) => setForm({ ...form, cover_url: e.target.value })}
              />
              {form.coverStored && <p className="hint">Đang dùng ảnh đã lưu</p>}
            </div>
            <div className="field">
              <label>Trang series (nguồn tự cập nhật)</label>
              <input
                value={form.source_url}
                onChange={(e) => setForm({ ...form, source_url: e.target.value })}
              />
            </div>
            <div className="field">
              <label>Link chương hiện đọc (đọc tiếp từ đây)</label>
              <input
                value={form.read_url}
                onChange={(e) => setForm({ ...form, read_url: e.target.value })}
              />
            </div>
            <div className="field">
              <label>Tổng số (nếu biết)</label>
              <input
                type="number"
                value={form.total ?? ''}
                onChange={(e) =>
                  setForm({ ...form, total: e.target.value ? Number(e.target.value) : null })
                }
              />
            </div>
            <div className="modal-foot">
              <button className="btn ghost" onClick={() => setEditing(false)}>
                Huỷ
              </button>
              <button className="btn primary" onClick={saveEdit}>
                Lưu thay đổi
              </button>
            </div>
          </div>
        )}

        <div className="detail-body" style={{ display: editing ? 'none' : undefined }}>
          {item.cover_url && <img className="detail-cover" src={item.cover_url} alt="" />}
          <div className="detail-info">
            {item.check_error && (
              <div className="warning-box">
                <div className="warning-title">⚠ {item.check_error}</div>
                <div className="warning-line">
                  Lần kiểm tra thành công gần nhất:{' '}
                  {item.last_ok ? new Date(item.last_ok).toLocaleString('vi-VN') : 'Chưa có'}
                </div>
                {item.check_reason === 'moved' && (
                  <div className="warning-line">
                    <span>
                      Địa chỉ mới: <span className="warning-url">{item.moved_to ?? 'Không rõ'}</span>
                    </span>
                    <button
                      className="btn small"
                      onClick={useMovedLink}
                      disabled={!item.moved_to}
                    >
                      Dùng link mới
                    </button>
                  </div>
                )}
              </div>
            )}
            <div className="kv">
              <span>Mới nhất</span>
              <strong>
                {unit(item.type)} {item.latest}
                {newCount > 0 && <em className="newtag"> (+{newCount} chưa đọc)</em>}
              </strong>
            </div>
            {item.total ? (
              <div className="kv">
                <span>Tổng số</span>
                <strong>{item.total}</strong>
              </div>
            ) : null}
            {item.last_checked && (
              <div className="kv">
                <span>Kiểm tra lúc</span>
                <strong>{new Date(item.last_checked).toLocaleString('vi-VN')}</strong>
              </div>
            )}

            <div className="progress-edit">
              <label>
                Đang đọc {unit(item.type)} {item.current}
                {item.latest > item.current && <em className="newtag"> · {newCount} mới</em>}
              </label>
              {item.read_url && (
                // chapter-linked: arrows follow the site's real next/prev links → URL stays synced
                <div className="chap-nav">
                  <button className="btn" onClick={() => goto('prev')} disabled={busy}>
                    ← Trước
                  </button>
                  <button
                    className="btn primary read-btn"
                    onClick={openRead}
                    disabled={!readLink}
                  >
                    ▶ Đọc {unit(item.type)} {item.current}
                  </button>
                  <button className="btn" onClick={() => goto('next')} disabled={busy}>
                    Sau →
                  </button>
                </div>
              )}
              {/* the stepper is for every item; chapter-linked items get it under the arrows */}
              <div className="stepper">
                <button
                  className="btn"
                  onClick={() => saveProgress(Math.max(0, curNum() - 1))}
                  aria-label={`Giảm một ${unit(item.type).toLowerCase()}`}
                >
                  −
                </button>
                <input
                  type="number"
                  min="0"
                  step="any"
                  value={cur}
                  aria-label={`${unit(item.type)} hiện tại`}
                  onChange={(e) => setCur(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') {
                      e.preventDefault()
                      void commitCur()
                    }
                  }}
                  onBlur={() => void commitCur()}
                />
                <button
                  className="btn"
                  onClick={() => saveProgress(curNum() + 1)}
                  aria-label={`Tăng một ${unit(item.type).toLowerCase()}`}
                >
                  +
                </button>
                {item.latest > curNum() && (
                  <button className="btn ghost" onClick={() => saveProgress(item.latest)}>
                    Bắt kịp →{item.latest}
                  </button>
                )}
              </div>
              {staleHint && <small className="hint warn">{staleHint}</small>}
              {busy && item.read_url && <small className="hint">Đang theo link chương…</small>}
            </div>

            <div className="field-row">
              {STATUS.map((s) => (
                <button
                  key={s.v}
                  className={`chip ${item.status === s.v ? 'on' : ''}`}
                  onClick={() => setStatus(s.v)}
                >
                  {s.label}
                </button>
              ))}
            </div>

            <div className="field">
              <label htmlFor="detail-note">Ghi chú</label>
              <textarea
                id="detail-note"
                className="note-input"
                rows={3}
                value={note}
                placeholder="Ghi chú riêng — lưu khi rời khỏi ô này"
                onChange={(e) => setNote(e.target.value)}
                onBlur={() => void saveNote()}
              />
            </div>

            <div className="field">
              <label>Đọc chương mới hơn? Dán link chương để cập nhật</label>
              <div className="inline">
                <input
                  value={newChap}
                  placeholder="https://… link chương đang đọc"
                  onChange={(e) => setNewChap(e.target.value)}
                  onKeyDown={(e) => e.key === 'Enter' && updateReadLink()}
                />
                <button className="btn" onClick={updateReadLink} disabled={busy}>
                  Cập nhật
                </button>
              </div>
            </div>

            <div className="detail-actions">
              {(item.source_url || item.anilist_id) && (
                <button className="btn" onClick={refresh} disabled={busy}>
                  {busy ? 'Đang quét…' : '↻ Kiểm tra chương mới'}
                </button>
              )}
              {!item.read_url && readLink && (
                <button className="btn primary" onClick={openRead}>
                  ▶ Mở chương đọc ↗
                </button>
              )}
              {!item.cover_url && (
                <button className="btn ghost" onClick={reloadMeta} disabled={busy}>
                  🖼 Tải lại bìa + thông tin
                </button>
              )}
              <button
                className={`btn ghost ${item.muted ? 'muted-on' : ''}`}
                onClick={toggleMute}
                title="Bỏ qua tự cập nhật + thông báo cho mục này"
              >
                {item.muted ? '🔕 Đã tắt thông báo' : '🔔 Tắt thông báo'}
              </button>
              {item.source_url && (
                <button
                  className="btn ghost"
                  onClick={() => openLink(item.source_url)}
                >
                  Trang series ↗
                </button>
              )}
              <button className="btn danger" onClick={del}>
                Xoá
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  )
}
