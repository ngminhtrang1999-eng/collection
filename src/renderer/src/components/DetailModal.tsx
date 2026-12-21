import { useState } from 'react'
import type { Item, ItemType, Status } from '../../../shared/types'
import { toast } from '../toast'

const unit = (t: Item['type']): string => (t === 'movie' ? 'Ep' : 'Ch')

/** The main process only opens http(s) links — a bad one comes back as a rejected call. */
const openLink = (url: string | null | undefined): void => {
  if (!url) return
  window.api
    .openExternal(url)
    .catch(() => toast('Không mở được link: link không hợp lệ', 'error'))
}

const STATUS: { v: Status; label: string }[] = [
  { v: 'watching', label: 'Watching' },
  { v: 'plan', label: 'Plan to' },
  { v: 'paused', label: 'Paused' },
  { v: 'completed', label: 'Completed' }
]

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
  const [cur, setCur] = useState(item.current)
  const [busy, setBusy] = useState(false)
  const [newChap, setNewChap] = useState('')
  const [editing, setEditing] = useState(false)
  const [form, setForm] = useState({
    title: item.title,
    type: item.type as ItemType,
    cover_url: item.cover_url ?? '',
    source_url: item.source_url ?? '',
    read_url: item.read_url ?? '',
    total: item.total
  })
  const newCount = Math.max(0, Math.floor(item.latest - item.current))
  const readLink = item.read_url || item.source_url

  const saveProgress = async (n: number): Promise<void> => {
    setCur(n)
    await window.api.setProgress(item.id, n)
    onChanged()
  }

  const setStatus = async (s: Status): Promise<void> => {
    await window.api.update(item.id, { status: s })
    onChanged()
  }

  const toggleMute = async (): Promise<void> => {
    await window.api.update(item.id, { muted: item.muted ? 0 : 1 })
    onChanged()
  }

  const refresh = async (): Promise<void> => {
    setBusy(true)
    try {
      const r = await window.api.refresh(item.id)
      if (r.error) toast('Scan error: ' + r.error, 'error')
      else toast(r.changed ? `Updated → ${r.latest}` : 'Already up to date', 'success')
      onChanged()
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
      toast('Reading position updated', 'success')
      onChanged()
    } catch (e) {
      toast("Couldn't read link: " + e, 'error')
    } finally {
      setBusy(false)
    }
  }

  const useMovedLink = (): void => {
    if (!item.moved_to) return
    setForm((f) => ({ ...f, source_url: item.moved_to ?? '' }))
    setEditing(true)
  }

  const goto = async (dir: 'next' | 'prev'): Promise<void> => {
    setBusy(true)
    try {
      await window.api.gotoChapter(item.id, dir)
      onChanged()
    } catch (e) {
      toast(String(e), 'error')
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
      toast('Reloaded cover + info', 'success')
      onChanged()
    } catch (e) {
      toast('Reload error: ' + e, 'error')
    } finally {
      setBusy(false)
    }
  }

  const saveEdit = async (): Promise<void> => {
    if (!form.title.trim()) {
      toast('Title required', 'error')
      return
    }
    await window.api.update(item.id, {
      title: form.title.trim(),
      type: form.type,
      cover_url: form.cover_url.trim() || null,
      source_url: form.source_url.trim() || null,
      read_url: form.read_url.trim() || null,
      total: form.total
    })
    setEditing(false)
    toast('Saved', 'success')
    onChanged()
  }

  const del = async (): Promise<void> => {
    if (!confirm(`Delete "${item.title}"?`)) return
    await window.api.remove(item.id)
    onDeleted()
  }

  const TYPES: ItemType[] = ['movie', 'ln', 'comic']

  return (
    <div className="overlay" onClick={onClose}>
      <div className="modal detail" onClick={(e) => e.stopPropagation()}>
        <div className="modal-head">
          <h3>{item.title}</h3>
          <div className="head-actions">
            <button
              className={`btn ghost small ${editing ? 'on' : ''}`}
              onClick={() => setEditing((v) => !v)}
            >
              {editing ? 'Close edit' : '✎ Edit'}
            </button>
            <button className="x" onClick={onClose}>
              ✕
            </button>
          </div>
        </div>

        {editing && (
          <div className="edit-form">
            <div className="field">
              <label>Title</label>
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
                  {t === 'movie' ? 'Movie/Series' : t === 'ln' ? 'Light Novel' : 'Comic/Manga'}
                </button>
              ))}
            </div>
            <div className="field">
              <label>Cover image URL</label>
              <input
                value={form.cover_url}
                onChange={(e) => setForm({ ...form, cover_url: e.target.value })}
              />
            </div>
            <div className="field">
              <label>Series page (auto-update source)</label>
              <input
                value={form.source_url}
                onChange={(e) => setForm({ ...form, source_url: e.target.value })}
              />
            </div>
            <div className="field">
              <label>Current chapter link (resume here)</label>
              <input
                value={form.read_url}
                onChange={(e) => setForm({ ...form, read_url: e.target.value })}
              />
            </div>
            <div className="field">
              <label>Total (if known)</label>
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
                Cancel
              </button>
              <button className="btn primary" onClick={saveEdit}>
                Save changes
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
              <span>Latest</span>
              <strong>
                {unit(item.type)} {item.latest}
                {newCount > 0 && <em className="newtag"> (+{newCount} unread)</em>}
              </strong>
            </div>
            {item.total ? (
              <div className="kv">
                <span>Total</span>
                <strong>{item.total}</strong>
              </div>
            ) : null}
            {item.last_checked && (
              <div className="kv">
                <span>Checked</span>
                <strong>{new Date(item.last_checked).toLocaleString('en')}</strong>
              </div>
            )}

            <div className="progress-edit">
              <label>
                Reading {unit(item.type)} {item.current}
                {item.latest > item.current && <em className="newtag"> · {newCount} new</em>}
              </label>
              {item.read_url ? (
                // chapter-linked: arrows follow the site's real next/prev links → URL stays synced
                <div className="chap-nav">
                  <button className="btn" onClick={() => goto('prev')} disabled={busy}>
                    ← Prev
                  </button>
                  <button
                    className="btn primary read-btn"
                    onClick={openRead}
                    disabled={!readLink}
                  >
                    ▶ Read {unit(item.type)} {item.current}
                  </button>
                  <button className="btn" onClick={() => goto('next')} disabled={busy}>
                    Next →
                  </button>
                </div>
              ) : (
                // number-only (AniList / manual items, no chapter URL to follow)
                <div className="stepper">
                  <button className="btn" onClick={() => saveProgress(Math.max(0, cur - 1))}>
                    −
                  </button>
                  <input
                    type="number"
                    value={cur}
                    onChange={(e) => setCur(Number(e.target.value))}
                    onBlur={() => saveProgress(cur)}
                  />
                  <button className="btn" onClick={() => saveProgress(cur + 1)}>
                    +
                  </button>
                  {item.latest > cur && (
                    <button className="btn ghost" onClick={() => saveProgress(item.latest)}>
                      Catch up →{item.latest}
                    </button>
                  )}
                </div>
              )}
              {busy && item.read_url && <small className="hint">Following chapter link…</small>}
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

            <div className="field" style={{ marginTop: 16 }}>
              <label>Read further? Paste the new chapter link to update</label>
              <div className="inline">
                <input
                  value={newChap}
                  placeholder="https://… current chapter link"
                  onChange={(e) => setNewChap(e.target.value)}
                  onKeyDown={(e) => e.key === 'Enter' && updateReadLink()}
                />
                <button className="btn" onClick={updateReadLink} disabled={busy}>
                  Update
                </button>
              </div>
            </div>

            <div className="detail-actions">
              {(item.source_url || item.anilist_id) && (
                <button className="btn" onClick={refresh} disabled={busy}>
                  {busy ? 'Scanning…' : '↻ Check for updates'}
                </button>
              )}
              {!item.read_url && readLink && (
                <button className="btn primary" onClick={openRead}>
                  ▶ Open reader ↗
                </button>
              )}
              {!item.cover_url && (
                <button className="btn ghost" onClick={reloadMeta} disabled={busy}>
                  🖼 Reload cover + info
                </button>
              )}
              <button
                className={`btn ghost ${item.muted ? 'muted-on' : ''}`}
                onClick={toggleMute}
                title="Skip auto-updates + notifications for this item"
              >
                {item.muted ? '🔕 Muted' : '🔔 Mute'}
              </button>
              {item.source_url && (
                <button
                  className="btn ghost"
                  onClick={() => openLink(item.source_url)}
                >
                  Series page ↗
                </button>
              )}
              <button className="btn danger" onClick={del}>
                Delete
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  )
}
