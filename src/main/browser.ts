import { BrowserWindow } from 'electron'
import type { WebContents } from 'electron'
import { classifyLanding } from './parse'
import { SourceError } from './source-error'

const UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36'

const sleep = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms))

const isChallenge = (html: string): boolean =>
  /just a moment|checking your browser|cf-browser-verification/i.test(html)

function isAbortedError(e: unknown): boolean {
  const msg = e instanceof Error ? e.message : String(e)
  const rec = e as { code?: unknown; errno?: unknown } | null
  return (
    msg.includes('ERR_ABORTED') ||
    rec?.code === 'ERR_ABORTED' ||
    rec?.errno === -3 ||
    msg.includes('(-3)')
  )
}

function hostOf(url: string): string {
  try {
    return new URL(url).host
  } catch {
    return url
  }
}

/**
 * Load a page in a hidden Chromium window (runs JS, clears Cloudflare), wait until
 * it's ready, then hand the live WebContents + HTML to `fn`. Window is destroyed after.
 */
export async function withPage<T>(
  url: string,
  fn: (wc: WebContents, html: string) => Promise<T>,
  opts: { waitFor?: string; timeout?: number } = {}
): Promise<T> {
  const timeout = opts.timeout ?? 25000
  const deadline = Date.now() + timeout
  const win = new BrowserWindow({
    show: false,
    webPreferences: { offscreen: true, javascript: true, images: false }
  })
  win.webContents.setUserAgent(UA)
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }))

  let lastStatus = 0
  let navigated = false
  win.webContents.on('did-navigate', (_e, _url, httpResponseCode) => {
    lastStatus = httpResponseCode
    navigated = true
  })

  // Electron queues scripts until the page stops loading, so a stalled page would never
  // answer. Give up at the deadline (min. 500ms, for the last check after it) with null.
  const runJs = async <R>(code: string, fallback: R): Promise<R | null> => {
    let timer: ReturnType<typeof setTimeout> | undefined
    const expired = new Promise<null>((resolve) => {
      timer = setTimeout(() => resolve(null), Math.max(500, deadline - Date.now()))
    })
    const result = win.webContents.executeJavaScript(code).catch(() => fallback) as Promise<R>
    try {
      return await Promise.race([result, expired])
    } finally {
      clearTimeout(timer)
    }
  }
  const getHtml = (): Promise<string | null> =>
    runJs('document.documentElement.outerHTML', '')

  try {
    let loadError: unknown = null
    let loadTimer: ReturnType<typeof setTimeout> | null = null
    const loadPromise = win.loadURL(url).then(
      () => undefined,
      (e) => {
        loadError = e
      }
    )
    const timeoutPromise = new Promise<'timeout'>((resolve) => {
      loadTimer = setTimeout(() => resolve('timeout'), Math.max(0, deadline - Date.now()))
    })
    const raced = await Promise.race([
      loadPromise.then(() => 'settled' as const),
      timeoutPromise
    ])
    if (loadTimer) clearTimeout(loadTimer)
    if (loadError && !isAbortedError(loadError)) {
      throw new SourceError('unreachable', 'Không thể kết nối tới trang')
    }
    if (raced === 'timeout') {
      const html = await getHtml()
      if (isChallenge(html ?? win.webContents.getTitle())) {
        throw new SourceError('blocked', 'Bị chặn bởi bảo vệ trang (Cloudflare)')
      }
      throw new SourceError('timeout', 'Hết thời gian chờ phản hồi')
    }

    let stableUrl: string | null = null
    let stablePolls = 0
    let lastHtml = ''
    while (Date.now() < deadline) {
      const html = await getHtml()
      if (html === null) break
      lastHtml = html
      const challenge = isChallenge(html)
      const currentUrl = win.webContents.getURL() || url
      if (!challenge && navigated) {
        if (stableUrl === currentUrl) stablePolls++
        else {
          stableUrl = currentUrl
          stablePolls = 1
        }
      } else {
        stableUrl = null
        stablePolls = 0
      }
      if (!challenge && navigated && stablePolls >= 2) {
        const finalUrl = currentUrl
        const landing = classifyLanding(url, finalUrl)
        if (landing === 'moved') {
          throw new SourceError(
            'moved',
            `Trang đã chuyển sang ${hostOf(finalUrl)}`,
            finalUrl
          )
        }
        if (landing === 'gone') {
          throw new SourceError('gone', 'Trang hoặc truyện không còn tồn tại')
        }
        if (lastStatus === 404 || lastStatus === 410) {
          throw new SourceError('gone', 'Trang hoặc truyện không còn tồn tại')
        }
        if (lastStatus >= 400) {
          throw new SourceError('http', `Trang trả về lỗi HTTP ${lastStatus}`)
        }
        const ready = opts.waitFor
          ? await runJs(`!!document.querySelector(${JSON.stringify(opts.waitFor)})`, false)
          : html.length > 0
        if (ready) return await fn(win.webContents, html)
      }
      const remaining = deadline - Date.now()
      if (remaining > 0) await sleep(Math.min(700, remaining))
    }
    const html = await getHtml()
    if (isChallenge(html ?? lastHtml)) {
      throw new SourceError('blocked', 'Bị chặn bởi bảo vệ trang (Cloudflare)')
    }
    throw new SourceError('timeout', 'Hết thời gian chờ phản hồi')
  } finally {
    if (!win.isDestroyed()) win.destroy()
  }
}

export async function fetchRendered(
  url: string,
  opts: { waitFor?: string; timeout?: number } = {}
): Promise<string> {
  return withPage(url, async (_wc, html) => html, opts)
}

/**
 * Download an image from inside the loaded page's context (so it carries the page's
 * cookies + Referer and passes hotlink / Cloudflare protection), as a data: URL.
 * Returns null on failure or if larger than ~4MB.
 */
/** Download an image directly (Node fetch) → data: URL. For API-based sources (no page context). */
export async function fetchImageNode(imgUrl: string, referer?: string): Promise<string | null> {
  try {
    const r = await fetch(imgUrl, {
      headers: { 'User-Agent': UA, ...(referer ? { Referer: referer } : {}) }
    })
    if (!r.ok) return null
    const buf = Buffer.from(await r.arrayBuffer())
    if (buf.length > 4_000_000) return null
    const ct = r.headers.get('content-type') || 'image/jpeg'
    return `data:${ct};base64,${buf.toString('base64')}`
  } catch {
    return null
  }
}

export async function fetchImageDataUrl(wc: WebContents, imgUrl: string): Promise<string | null> {
  const js = `(async () => {
    try {
      const r = await fetch(${JSON.stringify(imgUrl)}, { credentials: 'include' })
      if (!r.ok) return null
      const b = await r.blob()
      if (b.size > 4000000) return null
      return await new Promise((res) => {
        const fr = new FileReader()
        fr.onerror = () => res(null)
        fr.onload = () => res(fr.result)
        fr.readAsDataURL(b)
      })
    } catch (e) { return null }
  })()`
  return (await wc.executeJavaScript(js).catch(() => null)) as string | null
}
