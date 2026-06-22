import { BrowserWindow } from 'electron'
import type { WebContents } from 'electron'

const UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36'

const sleep = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms))

const isChallenge = (html: string): boolean =>
  /just a moment|checking your browser|cf-browser-verification/i.test(html)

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
  const win = new BrowserWindow({
    show: false,
    webPreferences: { offscreen: true, javascript: true, images: false }
  })
  win.webContents.setUserAgent(UA)

  const getHtml = (): Promise<string> =>
    win.webContents.executeJavaScript('document.documentElement.outerHTML').catch(() => '')

  try {
    await win.loadURL(url).catch(() => {
      /* challenge redirect can reject the initial load promise — keep polling */
    })

    const deadline = Date.now() + timeout
    while (Date.now() < deadline) {
      const html = await getHtml()
      const ready = opts.waitFor
        ? await win.webContents
            .executeJavaScript(`!!document.querySelector(${JSON.stringify(opts.waitFor)})`)
            .catch(() => false)
        : html.length > 0
      if (!isChallenge(html) && ready) return await fn(win.webContents, html)
      await sleep(700)
    }
    return await fn(win.webContents, await getHtml()) // best effort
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
