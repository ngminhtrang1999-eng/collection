import { useEffect, useRef, useState } from 'react'
import type { AniListResult, Item, ItemType, NewItem } from '../../../shared/types'
import { errorText } from '../../../shared/error-text'
import { toast } from '../toast'

const TYPES: { v: ItemType; label: string }[] = [
  { v: 'movie', label: 'Phim / Series' },
  { v: 'ln', label: 'Light novel' },
  { v: 'comic', label: 'Truyện tranh' }
]

export default function AddModal({
  onClose,
  onAdded,
  onSynced
}: {
  onClose: () => void
  onAdded: (item: Item) => void | Promise<void>
  onSynced: () => void | Promise<void>
}): JSX.Element {
  const [type, setType] = useState<ItemType>('comic')
  const [query, setQuery] = useState('')
  const [results, setResults] = useState<AniListResult[]>([])
  const [searching, setSearching] = useState(false)

  const [title, setTitle] = useState('')
  const [cover, setCover] = useState<string | null>(null)
  const [anilistId, setAnilistId] = useState<number | null>(null)
  const [total, setTotal] = useState<number | null>(null)
  const [sourceUrl, setSourceUrl] = useState('')
  const [current, setCurrent] = useState(0)
  const [saving, setSaving] = useState(false)

  const [chapUrl, setChapUrl] = useState('')
  const [readUrl, setReadUrl] = useState<string | null>(null)
  const [importing, setImporting] = useState(false)

  const [ntBusy, setNtBusy] = useState(false)
  const [ntWho, setNtWho] = useState<string | null>(null)
  const [ntOpen, setNtOpen] = useState(false)
  const [cookieRaw, setCookieRaw] = useState('')
  const downOnOverlay = useRef(false)

  useEffect(() => {
    window.api
      .ntStatus()
      .then((s) => setNtWho(s.loggedIn ? s.user ?? 'NetTruyen' : null))
      .catch(() => setNtWho(null))
  }, [])

  // Esc closes this modal
  useEffect(() => {
    const onKey = (e: KeyboardEvent): void => {
      if (e.key === 'Escape') onClose()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onClose])

  /** Import every comic the account follows on NetTruyen (asks to log in if needed). */
  const syncNettruyen = async (): Promise<void> => {
    setNtBusy(true)
    try {
      let r = await window.api.ntSync()
      if (r.needLogin) {
        toast('Đăng nhập NetTruyen trong cửa sổ vừa mở, rồi đợi app tự import…')
        const l = await window.api.ntLogin()
        if (!l.ok) {
          toast(errorText(l.error ?? 'Đã huỷ đăng nhập'), 'error')
          return
        }
        const s = await window.api.ntStatus()
        setNtWho(s.user ?? 'NetTruyen')
        r = await window.api.ntSync()
      }
      if (!r.ok) {
        toast(r.error ? 'Lỗi NetTruyen: ' + errorText(r.error) : 'Đồng bộ NetTruyen thất bại', 'error')
        return
      }
      if (r.total === 0) {
        toast('Tài khoản chưa theo dõi truyện nào trên NetTruyen', 'info')
        return
      }
      toast(
        `NetTruyen: thêm ${r.added} · cập nhật ${r.updated} · đang theo dõi ${r.total}`,
        r.added > 0 ? 'success' : 'info'
      )
      await onSynced()
    } catch (e) {
      toast('Lỗi NetTruyen: ' + errorText(e), 'error')
    } finally {
      setNtBusy(false)
    }
  }

  const useCookie = async (): Promise<void> => {
    if (!cookieRaw.trim()) return
    setNtBusy(true)
    try {
      const r = await window.api.ntSetCookie(cookieRaw)
      if (!r.ok) {
        toast(r.error ?? 'Không dùng được cookie này', 'error')
        return
      }
      setNtOpen(false)
      setCookieRaw('')
      setNtWho('NetTruyen')
    } catch (e) {
      toast(errorText(e), 'error')
      return
    } finally {
      setNtBusy(false)
    }
    await syncNettruyen()
  }

  const openFollowed = async (): Promise<void> => {
    try {
      const { host } = await window.api.ntAddress()
      await window.api.openExternal(`${host}/Secure/ComicFollowed.aspx`)
    } catch (e) {
      toast(errorText(e), 'error')
    }
  }

  const importFromChap = async (): Promise<void> => {
    if (!chapUrl.trim()) return
    setImporting(true)
    try {
      const r = await window.api.importUrl(chapUrl.trim())
      setType(r.type)
      setTitle(r.title)
      setCover(r.cover_url)
      setSourceUrl(r.source_url ?? '')
      setReadUrl(r.read_url ?? chapUrl.trim())
      setCurrent(r.current)
      setTotal(r.total)
      setAnilistId(null)
      setResults([])
      if (!r.title) toast('Không lấy được tên — trang này có thể chưa được hỗ trợ. Hãy tự nhập tên bên dưới.', 'error')
    } catch (e) {
      toast('Lỗi nhập link: ' + errorText(e), 'error')
    } finally {
      setImporting(false)
    }
  }

  const search = async (): Promise<void> => {
    if (!query.trim()) return
    setSearching(true)
    try {
      setResults(await window.api.searchAniList(query.trim(), type))
    } catch (e) {
      toast('Lỗi AniList: ' + errorText(e), 'error')
    } finally {
      setSearching(false)
    }
  }

  const pick = (r: AniListResult): void => {
    setTitle(r.title)
    setCover(r.cover_url)
    setAnilistId(r.anilist_id)
    setTotal(r.total)
    setResults([])
    setQuery(r.title)
  }

  const save = async (): Promise<void> => {
    if (!title.trim()) {
      toast('Chưa nhập tên', 'error')
      return
    }
    setSaving(true)
    // adapter: scrape the web page if a link is given, otherwise use AniList
    const adapter = sourceUrl.trim() ? 'generic' : anilistId ? 'anilist' : null
    const item: NewItem = {
      type,
      title: title.trim(),
      cover_url: cover,
      source_url: sourceUrl.trim() || null,
      read_url: readUrl,
      anilist_id: anilistId,
      adapter,
      current,
      latest: current, // refreshAll/scan will fill in the latest chapter
      total
    }
    try {
      const added = await window.api.add(item)
      toast(`Đã thêm "${added.title}"`, 'success')
      await onAdded(added)
    } catch (e) {
      toast('Lỗi lưu: ' + errorText(e), 'error')
      setSaving(false)
    }
  }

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
        if (startedOutside && e.target === e.currentTarget) onClose()
      }}
    >
      <div className="modal" role="dialog" aria-modal="true" aria-label="Thêm vào bộ sưu tập">
        <div className="modal-head">
          <h3>Thêm vào bộ sưu tập</h3>
          <button className="x" onClick={onClose} aria-label="Đóng">
            ✕
          </button>
        </div>

        <div className="field import-box">
          <label>
            🦊 NetTruyen — import mọi truyện bạn đang theo dõi
            {ntWho ? ` · ${ntWho}` : ''}
          </label>
          <div className="inline">
            <button className="btn primary" onClick={syncNettruyen} disabled={ntBusy}>
              {ntBusy ? '…' : ntWho ? 'Đồng bộ truyện đã theo dõi' : 'Đăng nhập & đồng bộ'}
            </button>
            <button
              className="btn ghost"
              onClick={() => setNtOpen((v) => !v)}
              title="Dùng đăng nhập sẵn có trong trình duyệt của bạn"
            >
              {ntOpen ? 'Huỷ' : 'Dán cookie'}
            </button>
            {ntWho && (
              <button
                className="btn ghost"
                onClick={async () => {
                  await window.api.ntSignOut()
                  setNtWho(null)
                  toast('Đã đăng xuất NetTruyen', 'success')
                }}
              >
                Đăng xuất
              </button>
            )}
          </div>
          {ntOpen && (
            <div className="cookie-guide">
              <p>Dùng khi bạn đã đăng nhập NetTruyen sẵn trong trình duyệt (Edge hoặc Chrome).</p>
              <ol>
                <li>
                  <button className="btn" onClick={() => void openFollowed()}>
                    Mở trang NetTruyen
                  </button>{' '}
                  Trang phải hiện danh sách truyện đang theo dõi. Nếu chưa, hãy đăng nhập ở đó trước.
                </li>
                <li>
                  Bấm phím <b>F12</b>, chọn thẻ <b>Network</b> (Mạng), rồi bấm <b>F5</b> để tải lại
                  trang.
                </li>
                <li>
                  Trong danh sách vừa hiện, kéo lên đầu và bấm chuột phải vào dòng{' '}
                  <b>ComicFollowed.aspx</b>.
                </li>
                <li>
                  Chọn <b>Copy</b> (Sao chép), rồi chọn <b>Copy as cURL</b>. Kiểu bash hay cmd đều được.
                </li>
                <li>
                  Bấm vào ô dưới đây, nhấn <b>Ctrl + V</b>, rồi bấm <b>Lưu và đồng bộ</b>.
                </li>
              </ol>
              <textarea
                value={cookieRaw}
                rows={3}
                spellCheck={false}
                aria-label="Cookie NetTruyen"
                placeholder="Dán vào đây"
                onChange={(e) => setCookieRaw(e.target.value)}
              />
              <button
                className="btn primary"
                onClick={() => void useCookie()}
                disabled={ntBusy || !cookieRaw.trim()}
              >
                {ntBusy ? 'Đang kiểm tra…' : 'Lưu và đồng bộ'}
              </button>
              <p className="hint warn">
                Đoạn vừa chép có giá trị như mật khẩu. Chỉ dán vào đây, đừng gửi cho ai. Nếu bạn đăng
                xuất NetTruyen trong trình duyệt, app cũng có thể mất đăng nhập.
              </p>
            </div>
          )}
        </div>

        <div className="divider">— hoặc thêm từng truyện —</div>

        <div className="field import-box">
          <label>📋 Dán link chương bạn đang đọc → tự lấy tên + bìa + số chương</label>
          <div className="inline">
            <input
              value={chapUrl}
              placeholder="https://novelfull.com/reverend-insanity/chapter-870-...html"
              onChange={(e) => setChapUrl(e.target.value)}
              onKeyDown={(e) => e.key === 'Enter' && importFromChap()}
            />
            <button className="btn primary" onClick={importFromChap} disabled={importing}>
              {importing ? '…' : 'Lấy thông tin'}
            </button>
          </div>
        </div>

        <div className="divider">— hoặc —</div>

        <div className="field-row">
          {TYPES.map((t) => (
            <button
              key={t.v}
              className={`chip ${type === t.v ? 'on' : ''}`}
              onClick={() => setType(t.v)}
            >
              {t.label}
            </button>
          ))}
        </div>

        <div className="field">
          <label>Tìm trên AniList (bìa + thông tin)</label>
          <div className="inline">
            <input
              value={query}
              placeholder="tên phim / series…"
              onChange={(e) => setQuery(e.target.value)}
              onKeyDown={(e) => e.key === 'Enter' && search()}
            />
            <button className="btn" onClick={search} disabled={searching}>
              {searching ? '…' : 'Tìm'}
            </button>
          </div>
        </div>

        {results.length > 0 && (
          <div className="results">
            {results.map((r) => (
              <button key={r.anilist_id} className="result" onClick={() => pick(r)}>
                {r.cover_url && <img src={r.cover_url} alt="" />}
                <div>
                  <div className="r-title">{r.title}</div>
                  <div className="r-sub">
                    {r.format} {r.total ? `· ${r.total}` : ''}
                  </div>
                </div>
              </button>
            ))}
          </div>
        )}

        <div className="picked">
          {cover && <img className="picked-cover" src={cover} alt="" />}
          <div className="picked-fields">
            <div className="field">
              <label>Tên</label>
              <input value={title} onChange={(e) => setTitle(e.target.value)} />
            </div>
            <div className="field">
              <label>Link trang truyện / phim (để tự cập nhật)</label>
              <input
                value={sourceUrl}
                placeholder="https://… trang danh sách chương"
                onChange={(e) => setSourceUrl(e.target.value)}
              />
            </div>
            <div className="field half">
              <div>
                <label>Chương / tập hiện tại</label>
                <input
                  type="number"
                  value={current}
                  onChange={(e) => setCurrent(Number(e.target.value))}
                />
              </div>
              <div>
                <label>Tổng số (nếu biết)</label>
                <input
                  type="number"
                  value={total ?? ''}
                  onChange={(e) => setTotal(e.target.value ? Number(e.target.value) : null)}
                />
              </div>
            </div>
          </div>
        </div>

        <div className="modal-foot">
          <button className="btn ghost" onClick={onClose}>
            Huỷ
          </button>
          <button className="btn primary" onClick={save} disabled={saving}>
            {saving ? 'Đang lưu…' : 'Lưu'}
          </button>
        </div>
      </div>
    </div>
  )
}
