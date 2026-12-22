import { join } from 'node:path'
import { app, BrowserWindow, dialog, safeStorage, session } from 'electron'
import type { Session } from 'electron'
import * as cheerio from 'cheerio'
import * as db from './db'
import { fetchImageNode } from './browser'
import { findEdge, needsRealBrowser, openEdge, readEdgeCookies, removeProfile } from './edge-login'
import { parsePastedCookie } from './nt-cookie'
import { sameSite } from './parse'
import { syncPatch } from './sync-policy'
import { SourceError, toSourceError } from './source-error'
import {
  initialNtHost,
  movedOrigin,
  moveProposal,
  ntOrigin,
  rebaseNtUrl,
  siteKeyOf,
  type NtAddress
} from './nt-address'
import type {
  Item,
  NetTruyenAddress,
  NetTruyenAddressChange,
  NetTruyenSyncResult
} from '../shared/types'

const PARTITION = 'persist:nettruyen'
const COOKIE_KEY = 'nt_cookie'
const ENC_PREFIX = 'enc:'
const FOLLOWED_PATH = '/Secure/ComicFollowed.aspx'
const UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/155.0.0.0 Safari/537.36 Edg/155.0.0.0'

// matches "Chapter 123", "Chuong 100", "Chap 12.5", "Chương 3"
const CHAP_RE = /(?:chapter|chuong|chương|chap|ch)[\s.:#_-]*(\d{1,5}(?:[.,]\d{1,3})?)/i

const sleep = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms))
const num = (v: unknown): number => {
  if (v == null) return 0
  const n = parseFloat(String(v).replace(',', '.'))
  return Number.isFinite(n) ? n : 0
}

export function ntSession(): Session {
  return session.fromPartition(PARTITION)
}

// ---------------------------------------------------------------------------
// địa chỉ trang: lưu trong cài đặt, chỉ đổi khi người dùng đồng ý
// ---------------------------------------------------------------------------

const HOST_KEY = 'nt_host'
const PAST_KEY = 'nt_past_hosts'
const MOVED_KEY = 'nt_moved_to'

export function ntHost(): string {
  const saved = ntOrigin(db.getSetting(HOST_KEY))
  if (saved) return saved
  const first = initialNtHost(db.listSyncItems(), !!db.getSetting(COOKIE_KEY)?.trim())
  if (db.isOpen()) db.setSetting(HOST_KEY, first)
  return first
}

export function ntAddress(): NtAddress {
  return {
    current: ntHost(),
    past: (db.getSetting(PAST_KEY) ?? '').split(',').filter(Boolean),
    detected: ntOrigin(db.getSetting(MOVED_KEY))
  }
}

export function addressStatus(): NetTruyenAddress {
  const addr = ntAddress()
  return { host: addr.current, move: moveProposal(addr, db.listSyncItems()) }
}

/** Hỏi trang có đúng là NetTruyen không, không gửi cookie; theo tối đa 3 lần chuyển tên miền. */
async function probeAddress(origin: string): Promise<string> {
  let host = origin
  for (let hop = 0; hop < 4; hop++) {
    try {
      const r = await httpGet(FOLLOWED_PATH, null, host)
      const toLogin = r.status >= 300 && r.status < 400 && /\/Secure\/Login\.aspx/i.test(r.location ?? '')
      if (toLogin || (r.status === 200 && /comics-followed|Login\.aspx/i.test(r.body))) return host
      // máy chủ có trả lời nhưng đang bật lớp chống bot: vẫn là trang thật, người dùng đăng nhập sau
      if (r.status === 403 && /just a moment|cf-chl|challenge-platform/i.test(r.body)) return host
      throw new SourceError('unknown', `${siteKeyOf(host)} không phải trang NetTruyen`)
    } catch (e) {
      const next = e instanceof SourceError && e.reason === 'moved' ? ntOrigin(e.movedTo) : null
      if (!next) throw e
      host = next
    }
  }
  throw new SourceError('unknown', 'Trang chuyển hướng quá nhiều lần')
}

/**
 * Người dùng đã đồng ý đổi địa chỉ: kiểm tra trang, đổi tên miền của mọi truyện NetTruyen rồi
 * xoá phiên đăng nhập cũ (cookie của tên miền cũ không dùng được và không được gửi sang nơi khác).
 */
export async function changeAddress(input: string): Promise<NetTruyenAddressChange> {
  const wanted = ntOrigin(input)
  if (!wanted) return { ok: false, count: 0, host: ntHost(), error: 'Địa chỉ không hợp lệ' }
  let to: string
  try {
    to = await probeAddress(wanted)
  } catch (e) {
    const err = toSourceError(e)
    const error =
      err.reason === 'unknown'
        ? err.message
        : `Không vào được ${siteKeyOf(wanted)}. Hãy bật WARP rồi thử lại.`
    return { ok: false, count: 0, host: ntHost(), error }
  }
  const addr = ntAddress()
  const toKey = siteKeyOf(to) as string
  const hostChanged = toKey !== siteKeyOf(addr.current)
  if (hostChanged) await clearCookies()
  const past = new Set([...addr.past, siteKeyOf(addr.current) as string])
  // tên miền do máy kia đồng bộ sang cũng được đổi cùng
  const count = db.rewriteLinks((url) => rebaseNtUrl(url, addr, to), {
    [HOST_KEY]: to,
    [PAST_KEY]: [...past].filter((k) => k !== toKey).join(','),
    [MOVED_KEY]: ''
  })
  invalidateFollowedCache()
  return { ok: true, count, host: to }
}

// ---------------------------------------------------------------------------
// cookies
// ---------------------------------------------------------------------------

/** Kiểm tra cookie người dùng dán rồi mới lưu, để chuỗi sai không ghi đè phiên đang dùng. */
export async function saveCookieRaw(raw: string): Promise<{ ok: boolean; count: number; error?: string }> {
  const fail = (error: string): { ok: boolean; count: number; error: string } => ({
    ok: false,
    count: 0,
    error
  })
  const { pairs, host } = parsePastedCookie(raw)
  const { host: site, protocol } = new URL(ntHost())
  if (host && !sameSite(`${protocol}//${host}/`, ntHost())) {
    return fail(`Bạn đã chép nhầm yêu cầu của ${host}. Hãy chép dòng ComicFollowed.aspx của ${site}.`)
  }
  if (!pairs.length) return fail('Không thấy cookie trong đoạn vừa dán. Hãy làm lại từ bước 2.')
  const header = pairs.map(([n, v]) => `${n}=${v}`).join('; ')
  try {
    const r = await httpGet(FOLLOWED_PATH, header)
    if (r.status !== 200 || !/comic-name|comics-followed/.test(r.body)) {
      return fail(`Cookie chưa đăng nhập hoặc đã hết hạn. Hãy đăng nhập ${site} trong trình duyệt rồi chép lại.`)
    }
  } catch (e) {
    return fail(`Chưa kiểm tra được cookie: ${toSourceError(e).message}`)
  }
  for (const [name, value] of pairs) {
    await ntSession()
      .cookies.set({ url: `${ntHost()}/`, name, value, path: '/', secure: ntHost().startsWith('https:') })
      .catch(() => undefined)
  }
  saveCookie(header)
  invalidateFollowedCache()
  return { ok: true, count: pairs.length }
}

// ---------------------------------------------------------------------------
// cookie at rest — the session is a login credential, so it is never kept in the
// database as plain text. Without encryption available the cookie simply is not
// stored: the persistent login partition keeps the session on its own.
// ---------------------------------------------------------------------------

function encryptCookie(value: string): string | null {
  try {
    if (!safeStorage.isEncryptionAvailable()) return null
    return ENC_PREFIX + safeStorage.encryptString(value).toString('base64')
  } catch {
    return null
  }
}

function decryptCookie(blob: string): string | null {
  try {
    if (!safeStorage.isEncryptionAvailable()) return null
    return safeStorage.decryptString(Buffer.from(blob, 'base64')) || null
  } catch {
    return null // unreadable vault / value written on another machine → treated as logged out
  }
}

function saveCookie(header: string): void {
  const enc = encryptCookie(header)
  if (enc) {
    db.setSetting(COOKIE_KEY, enc)
    return
  }
  // no encryption available: store nothing at all, and drop any old value — a stale cookie
  // would win over the live session in activeCookie() and a new login would be ignored
  db.setSetting(COOKIE_KEY, '')
  console.warn('nettruyen cookie not stored: encryption unavailable')
}

/** The stored cookie, or null. The value itself is never logged or returned to callers. */
export function storedCookie(): string | null {
  const raw = db.getSetting(COOKIE_KEY)
  if (!raw || !raw.trim()) return null
  if (raw.startsWith(ENC_PREFIX)) return decryptCookie(raw.slice(ENC_PREFIX.length))
  // legacy plain-text value: usable once, then re-saved encrypted so the user stays logged in
  const plain = raw.trim()
  const enc = encryptCookie(plain)
  if (enc) db.setSetting(COOKIE_KEY, enc)
  return plain || null
}

export async function clearCookies(): Promise<void> {
  const all = await ntSession()
    .cookies.get({ url: `${ntHost()}/` })
    .catch(() => [])
  for (const c of all) await ntSession().cookies.remove(`${ntHost()}/`, c.name).catch(() => undefined)
  db.setSetting(COOKIE_KEY, '')
}

// ---------------------------------------------------------------------------
// HTTP
// ---------------------------------------------------------------------------

interface HttpResult {
  status: number
  body: string
  location: string | null
}

async function httpGet(
  path: string,
  cookie: string | null,
  host: string = ntHost()
): Promise<HttpResult> {
  const headers: Record<string, string> = {
    'User-Agent': UA,
    Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
    'Accept-Language': 'vi-VN,vi;q=0.9,en;q=0.8',
    Referer: `${host}/trang-chu`
  }
  if (cookie) headers['Cookie'] = cookie
  let res: Response | null = null
  try {
    res = await fetch(`${host}${path}`, {
      headers,
      redirect: 'manual',
      signal: AbortSignal.timeout(25_000)
    })
  } catch (e) {
    throw toSourceError(e)
  }
  if (!res) throw new SourceError('unreachable', 'Không thể kết nối tới trang')
  const location = res.headers.get('location')
  if (res.status >= 300 && res.status < 400 && location) {
    let target: string | null = null
    try {
      target = new URL(location, `${host}${path}`).href
    } catch {
      target = null
    }
    if (target && !sameSite(target, host)) {
      const moved = movedOrigin(`${host}${path}`, target)
      // chỉ ghi nhớ để hỏi người dùng; chưa đồng ý thì không gửi gì sang địa chỉ mới
      if (moved && host === ntHost()) db.setSetting(MOVED_KEY, moved)
      if (!moved) throw new SourceError('blocked', 'Trang bị chuyển hướng tới nơi khác')
      throw new SourceError('moved', `Trang đã chuyển sang ${new URL(moved).host}`, `${moved}/`)
    }
  }
  // địa chỉ đang dùng trả lời bình thường: bỏ đề xuất chuyển cũ nếu có
  if (res.status < 400 && host === ntHost() && db.getSetting(MOVED_KEY)) db.setSetting(MOVED_KEY, '')
  let body = ''
  try {
    body = await res.text()
  } catch (e) {
    throw toSourceError(e)
  }
  return { status: res.status, body, location }
}

/** Cookie header built from the login window's cookie jar. */
async function jarCookieHeader(): Promise<string> {
  const cookies = await ntSession()
    .cookies.get({ url: `${ntHost()}/` })
    .catch(() => [])
  return cookies.map((c) => `${c.name}=${c.value}`).join('; ')
}

async function activeCookie(): Promise<string | null> {
  return storedCookie() || (await jarCookieHeader()) || null
}

// ---------------------------------------------------------------------------
// followed comics — server-rendered table on /Secure/ComicFollowed.aspx?page=N
//   <tr class="unread">
//     <td><a class="image" href="…/truyen-tranh/<slug>"><img data-original="thumb.jpg"></a></td>
//     <td><a class="comic-name" href="…">Title</a></td>
//     <td class="nowrap chapter"><a href="…/chuong-100">Chapter 100</a>  ← "Xem gần nhất"
//     <td class="nowrap chapter"><a href="…/chapter-325">Chapter 325</a> ← "Chap mới nhất"
// ---------------------------------------------------------------------------

export interface FollowedComic {
  title: string
  url: string
  cover: string | null
  unread: boolean
  current: number
  currentUrl: string | null
  latest: number
  latestUrl: string | null
}

function chapterNum(text: string, href: string | null | undefined): number {
  return num((text || '').match(CHAP_RE)?.[1]) || num((href || '').match(CHAP_RE)?.[1])
}

function parseFollowedPage(
  html: string,
  addr: NtAddress
): { comics: FollowedComic[]; totalPages: number } {
  const $ = cheerio.load(html)
  // liên kết tương đối hoặc còn ghi tên miền cũ đều được đưa về địa chỉ đang dùng
  const link = (href: string | undefined): string | null => {
    if (!href) return null
    try {
      return rebaseNtUrl(new URL(href, addr.current).href, addr)
    } catch {
      return null
    }
  }
  const comics: FollowedComic[] = []
  $('.comics-followed tbody tr').each((_, el) => {
    const tr = $(el)
    const nameLink = tr.find('a.comic-name').first()
    const title = nameLink.text().trim()
    const url = link(nameLink.attr('href') || tr.find('a.image').attr('href')) ?? ''
    if (!title || !url) return
    const img = tr.find('a.image img').first()
    const cover = img.attr('data-original') || img.attr('src') || null
    const cells = tr.find('td.nowrap.chapter')
    const last = cells.eq(0).find('a').first()
    const newest = cells.eq(1).find('a').first()
    const current = chapterNum(last.text(), last.attr('href'))
    const latest = chapterNum(newest.text(), newest.attr('href'))
    comics.push({
      title,
      url,
      cover: cover && cover !== '/assets/images/thumb-default.jpg' ? cover : null,
      unread: tr.hasClass('unread'),
      current,
      currentUrl: link(last.attr('href')),
      latest: Math.max(latest, current),
      latestUrl: link(newest.attr('href'))
    })
  })
  const pageNums = [...html.matchAll(/ComicFollowed\.aspx\?page=(\d+)/g)].map((m) => parseInt(m[1], 10))
  const totalPages = pageNums.length ? Math.max(...pageNums) : 1
  return { comics, totalPages }
}

/**
 * Throws `NOT_LOGGED_IN` when the session is not authenticated. Chưa có cookie vẫn hỏi trang một
 * lần, để biết trang đã chuyển địa chỉ thay vì chỉ báo "cần đăng nhập".
 */
async function fetchFollowed(cookie: string | null): Promise<FollowedComic[]> {
  const addr = ntAddress()
  const all: FollowedComic[] = []
  let totalPages = 1
  for (let page = 1; page <= totalPages && page <= 50; page++) {
    const r = await httpGet(`${FOLLOWED_PATH}?page=${page}`, cookie)
    if (r.status >= 300 && r.status < 400) throw new Error('NOT_LOGGED_IN')
    if (r.status !== 200) {
      throw new SourceError('http', `Trang trả về lỗi HTTP ${r.status}`)
    }
    const parsed = parseFollowedPage(r.body, addr)
    if (page === 1) {
      if (!parsed.comics.length && !/comics-followed/.test(r.body)) throw new Error('NOT_LOGGED_IN')
      totalPages = parsed.totalPages
    }
    if (!parsed.comics.length) break
    all.push(...parsed.comics)
  }
  return all
}

// ---------------------------------------------------------------------------
// login window
// ---------------------------------------------------------------------------

let loginWin: BrowserWindow | null = null
let edgeOpen = false

async function verifyLogin(cookie: string): Promise<boolean> {
  try {
    const r = await httpGet(FOLLOWED_PATH, cookie)
    return r.status === 200 && /comic-name|comics-followed/.test(r.body)
  } catch {
    return false
  }
}

/** Google từ chối cửa sổ nhúng: đăng nhập bằng Edge thật rồi lấy phiên NetTruyen về app. */
async function loginWithEdge(exe: string, start: string): Promise<{ ok: boolean; error?: string }> {
  const host = ntHost()
  const dir = join(app.getPath('userData'), 'edge-login')
  edgeOpen = true
  try {
    await openEdge(exe, dir, start)
    const cookies = await readEdgeCookies(exe, dir, host)
    const header = cookies.map((c) => `${c.name}=${c.value}`).join('; ')
    // địa chỉ bị đổi trong lúc chờ thì phiên này không còn đúng chỗ
    if (host !== ntHost() || !header || !(await verifyLogin(header))) {
      return { ok: false, error: 'Chưa đăng nhập xong trong Edge. Hãy thử lại.' }
    }
    for (const { name, value } of cookies) {
      await ntSession()
        .cookies.set({ url: `${host}/`, name, value, path: '/', httpOnly: true })
        .catch(() => undefined)
    }
    saveCookie(header)
    return { ok: true }
  } catch (e) {
    console.warn('edge login failed:', e instanceof Error ? e.message : 'unknown')
    return { ok: false, error: 'Không lấy được phiên đăng nhập từ Edge. Hãy thử lại.' }
  } finally {
    // hồ sơ này có cả phiên Google: không giữ lại trên máy
    await removeProfile(dir)
    edgeOpen = false
  }
}

/**
 * Open NetTruyen in a real (visible) window on a persistent partition, wait for the
 * user to log in, then remember the resulting cookie header. Returns `{ok:false}` if the
 * user closes the window first.
 */
export async function login(parent?: BrowserWindow | null): Promise<{ ok: boolean; error?: string }> {
  if (loginWin && !loginWin.isDestroyed()) {
    loginWin.focus()
    return { ok: false, error: 'Cửa sổ đăng nhập NetTruyen đang mở' }
  }
  if (edgeOpen) {
    return { ok: false, error: 'Edge đang mở để đăng nhập. Đăng nhập xong hãy đóng cửa sổ Edge đó.' }
  }
  const pre = await activeCookie()
  if (pre && (await verifyLogin(pre))) return { ok: true }
  // trang đã chuyển thì đăng nhập ở địa chỉ cũ không bao giờ xong: hỏi đổi địa chỉ trước
  await httpGet(FOLLOWED_PATH, null).catch(() => undefined)
  const move = addressStatus().move
  if (move && siteKeyOf(move.to) !== siteKeyOf(ntHost())) {
    return {
      ok: false,
      error: `NetTruyen đã chuyển sang ${siteKeyOf(move.to)}. Hãy đổi địa chỉ ở màn hình chính trước.`
    }
  }

  const win = new BrowserWindow({
    width: 1024,
    height: 780,
    title: 'Đăng nhập NetTruyen',
    autoHideMenuBar: true,
    backgroundColor: '#141414',
    ...(parent && !parent.isDestroyed() ? { parent } : {}),
    webPreferences: {
      // no preload script here: the window only needs the site's own JS on the nettruyen session
      session: ntSession(),
      sandbox: true,
      contextIsolation: true,
      nodeIntegration: false
    }
  })
  loginWin = win
  win.webContents.setUserAgent(UA)
  // log in inside this window — no popups, nothing else may open a webContents
  let useEdge: string | null = null
  // liên kết của NetTruyen đã dẫn tới Google: mở lại đúng nó trong Edge
  let entry = `${ntHost()}/Secure/Login.aspx`
  let asking = false
  const askEdge = async (): Promise<void> => {
    if (asking || win.isDestroyed()) return
    asking = true
    const exe = findEdge()
    const { response } = await dialog.showMessageBox(win, {
      type: 'info',
      title: 'Đăng nhập bằng Google',
      message: exe
        ? 'Google không cho đăng nhập trong app. Mở Edge để đăng nhập?'
        : 'Google không cho đăng nhập trong app. Hãy đăng nhập bằng email và mật khẩu.',
      detail: exe
        ? 'Chọn tài khoản Google trong cửa sổ Edge sắp mở. Khi thấy đã đăng nhập NetTruyen thì đóng cửa sổ đó, app sẽ tự làm tiếp.'
        : undefined,
      buttons: exe ? ['Mở Edge', 'Để sau'] : ['Đã hiểu'],
      cancelId: exe ? 1 : 0,
      noLink: true
    })
    asking = false
    if (exe && response === 0) useEdge = exe
  }
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (needsRealBrowser(url)) void askEdge()
    return { action: 'deny' }
  })
  const guard = (e: Electron.Event, url: string): void => {
    if (!needsRealBrowser(url)) {
      if (sameSite(url, ntHost())) entry = url
      return
    }
    e.preventDefault()
    void askEdge()
  }
  win.webContents.on('will-navigate', guard)
  win.webContents.on('will-redirect', guard)
  await win.loadURL(`${ntHost()}/Secure/Login.aspx`).catch(() => undefined)

  const deadline = Date.now() + 5 * 60 * 1000
  try {
    while (Date.now() < deadline) {
      if (useEdge) {
        win.destroy()
        return await loginWithEdge(useEdge, entry)
      }
      if (win.isDestroyed()) return { ok: false, error: 'Đã huỷ đăng nhập' }
      const header = await jarCookieHeader()
      if (header && (await verifyLogin(header))) {
        saveCookie(header)
        return { ok: true }
      }
      await sleep(1500)
    }
    return { ok: false, error: 'Đăng nhập NetTruyen quá thời gian chờ' }
  } finally {
    loginWin = null
    if (!win.isDestroyed()) win.destroy()
  }
}

export async function status(): Promise<{ loggedIn: boolean; user: string | null }> {
  const cookie = await activeCookie()
  if (!cookie) return { loggedIn: false, user: null }
  const ok = await verifyLogin(cookie)
  return { loggedIn: ok, user: ok ? userFromCookie(cookie) : null }
}

/** The `n_user` cookie is a Laravel-encrypted blob — we can't read the name out of it. */
function userFromCookie(_cookie: string): string | null {
  return null
}

// ---------------------------------------------------------------------------
// sync
// ---------------------------------------------------------------------------

// truyện còn ghi tên miền cũ vẫn là cùng một truyện
const norm = (u: string | null): string =>
  (rebaseNtUrl(u, ntAddress()) || '').trim().replace(/\/+$/, '').toLowerCase()
const titleKey = (t: string): string => t.trim().toLowerCase().replace(/\s+/g, ' ')

/** Thumbnails straight from the CDN, inlined as data: URLs so the app works offline. */
async function downloadCovers(list: FollowedComic[]): Promise<Map<string, string>> {
  const out = new Map<string, string>()
  const queue = list.filter((c) => !!c.cover)
  const CONCURRENCY = 6
  let i = 0
  const worker = async (): Promise<void> => {
    while (i < queue.length) {
      const c = queue[i++]
      const data = await fetchImageNode(c.cover as string, `${ntHost()}/`).catch(() => null)
      if (data) out.set(c.url, data)
    }
  }
  await Promise.all(Array.from({ length: CONCURRENCY }, () => worker()))
  return out
}

/**
 * Pull every comic the logged-in account follows into the collection:
 * title, cover, "xem gần nhất" (progress) and "chap mới nhất".
 * Comics already tracked (same page URL, or same title) are left alone.
 */
export async function syncFollowed(): Promise<NetTruyenSyncResult> {
  const empty: NetTruyenSyncResult = {
    ok: false,
    added: 0,
    updated: 0,
    skipped: 0,
    total: 0,
    skippedTitles: []
  }
  const cookie = await activeCookie()
  invalidateFollowedCache()
  let comics: FollowedComic[]
  try {
    comics = await fetchFollowed(cookie)
  } catch (e) {
    if (String(e).includes('NOT_LOGGED_IN')) return { ...empty, needLogin: true }
    return { ...empty, error: e instanceof SourceError ? e.message : String(e) }
  }
  // lượt kiểm tra ngay sau đó dùng lại danh sách này, không tải thêm lần nữa
  cacheFollowed(comics)
  if (!comics.length) return { ...empty, ok: true }

  // Gồm cả dấu vết xoá: mục đã xoá không được quét danh sách theo dõi thêm lại âm thầm.
  const existing = db.listSyncItems()
  const byUrl = new Map<string, Item>()
  const byTitle = new Map<string, Item>()
  for (const it of existing) {
    if (it.source_url) byUrl.set(norm(it.source_url), it)
    if (it.type === 'comic') byTitle.set(titleKey(it.title), it)
  }

  // only download covers for comics that will actually be inserted
  const fresh = comics.filter(
    (c) => !byUrl.has(norm(c.url)) && !byTitle.has(titleKey(c.title))
  )
  const covers = await downloadCovers(fresh)

  let added = 0
  let updated = 0
  let skipped = 0
  const skippedTitles: string[] = []

  for (const c of comics) {
    const hit = byUrl.get(norm(c.url)) || byTitle.get(titleKey(c.title))
    if (hit) {
      if (hit.deleted_at != null) {
        skipped++
        continue
      }
      // already tracked: sync progress/latest/cover/read-link only when it is the same page
      if (norm(hit.source_url) === norm(c.url)) {
        const patch = syncPatch(hit, c, covers.get(c.url))
        // only items that actually changed count as updated
        if (Object.keys(patch).length) {
          db.updateItem(hit.id, patch)
          updated++
        }
      } else {
        skipped++
        skippedTitles.push(c.title)
      }
      continue
    }
    try {
      db.addItem({
        type: 'comic',
        title: c.title,
        cover_url: covers.get(c.url) ?? c.cover,
        source_url: c.url,
        read_url: c.currentUrl || c.latestUrl,
        anilist_id: null,
        adapter: 'nettruyen',
        status: 'watching',
        current: c.current,
        latest: c.latest
      })
      byTitle.set(titleKey(c.title), { title: c.title } as Item)
      added++
    } catch (e) {
      skipped++
      skippedTitles.push(`${c.title} (${String(e).slice(0, 60)})`)
    }
  }

  return { ok: true, added, updated, skipped, total: comics.length, skippedTitles }
}

/** Diagnostics: fetch + parse without touching the DB. */
export async function previewFollowed(): Promise<FollowedComic[]> {
  const cookie = await activeCookie()
  if (!cookie) throw new Error('NOT_LOGGED_IN')
  return fetchFollowed(cookie)
}

// ---------------------------------------------------------------------------
// cheap "latest chapter" refresh for tracked nettruyen comics
// ---------------------------------------------------------------------------

let followedCache: { at: number; map: Map<string, FollowedComic> } | null = null

/** Followed comics keyed by series URL. One fetch covers every tracked comic. */
export async function followedMap(maxAgeMs = 90_000): Promise<Map<string, FollowedComic>> {
  if (followedCache && Date.now() - followedCache.at < maxAgeMs) return followedCache.map
  const cookie = await activeCookie()
  return cacheFollowed(await fetchFollowed(cookie))
}

function cacheFollowed(comics: FollowedComic[]): Map<string, FollowedComic> {
  const map = new Map<string, FollowedComic>()
  for (const c of comics) map.set(norm(c.url), c)
  followedCache = { at: Date.now(), map }
  return map
}

/**
 * Latest chapter for one tracked comic, read from the account's followed list instead of
 * scraping its page (106 followed comics = 6 requests all in, vs 106 page loads).
 */
export async function latestFor(sourceUrl: string): Promise<number> {
  const map = await followedMap()
  const hit = map.get(norm(sourceUrl))
  if (!hit) throw new Error('not in followed list')
  return hit.latest
}

export function invalidateFollowedCache(): void {
  followedCache = null
}
