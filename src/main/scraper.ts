import * as cheerio from 'cheerio'
import type { CheerioAPI } from 'cheerio'
import type { Item, ImportResult, ItemType } from '../shared/types'
import { fetchRendered, withPage, fetchImageDataUrl } from './browser'
import { isMangaDex, importMangaDex, mangadexLatest } from './mangadex'
import { latestFor } from './nettruyen'

// Matches "Chapter 123", "Chương 1234", "Chap 12.5", "Ch.7", "Tập 9", "Episode 3", "Ep 12"
const CHAP_RE =
  /(?:chapter|chuong|chương|chap|ch|tap|tập|episode|ep)\s*[:.#-]?\s*(\d{1,5}(?:[.,]\d{1,2})?)/gi

// Render in a hidden Chromium window: clears Cloudflare + runs JS-rendered pages.
async function fetchHtml(url: string): Promise<string> {
  return fetchRendered(url)
}

/** Highest chapter/episode number found in the page's links + body text. */
function scanMaxChapter($: CheerioAPI): number {
  const haystacks: string[] = []
  $('a').each((_, el) => {
    const t = $(el).text().trim()
    if (t) haystacks.push(t)
  })
  haystacks.push($('body').text())

  let max = 0
  for (const text of haystacks) {
    let m: RegExpExecArray | null
    CHAP_RE.lastIndex = 0
    while ((m = CHAP_RE.exec(text)) !== null) {
      const n = parseFloat(m[1].replace(',', '.'))
      if (Number.isFinite(n) && n > max && n < 100000) max = n
    }
  }
  return max
}

/** Pull a chapter/episode number out of a chapter URL, e.g. .../chapter-870-... -> 870 */
function chapterNumFromUrl(url: string): number {
  const path = (() => {
    try {
      return new URL(url).pathname
    } catch {
      return url
    }
  })()
  const m =
    path.match(/(?:chapter|chuong|chương|chap|tap|tập|episode|ep)[-_/ ]?(\d{1,6}(?:[.,]\d{1,2})?)/i) ||
    path.match(/[-_/](\d{1,6}(?:[.,]\d{1,2})?)(?:\.html?)?$/i)
  return m ? parseFloat(m[1].replace(',', '.')) : 0
}

function resolveUrl(src: string | undefined, base: string): string | null {
  if (!src) return null
  try {
    return new URL(src, base).href
  } catch {
    return null
  }
}

/** Clean a <title> / og:title into a series name (strip "Chapter N", site suffix). */
function cleanTitle(raw: string): string {
  return raw
    .replace(/\s*[-–|»].*$/, '') // drop everything after first separator (usually site name / chapter)
    .replace(/\s*chapter\s*\d+.*$/i, '')
    .replace(/\s*ch[ăa]p?\s*\d+.*$/i, '')
    .trim()
}

/** Highest `?page=N` value linked on a chapter-list page (pagination "Last"). */
function lastPageUrl($: CheerioAPI, seriesUrl: string): string | null {
  let last = 0
  $('a[href*="page="]').each((_, e) => {
    const m = ($(e).attr('href') || '').match(/[?&]page=(\d+)/)
    if (m) last = Math.max(last, parseInt(m[1], 10))
  })
  if (last <= 1) return null
  const u = new URL(seriesUrl)
  u.searchParams.set('page', String(last))
  return u.href
}

/**
 * Latest chapter from a series page. Page 1 often lists OLDEST chapters first, so
 * also scan the last pagination page (newest) and take the max of both.
 */
async function latestFromSeriesHtml(html: string, seriesUrl: string): Promise<number> {
  const $ = cheerio.load(html)
  let max = scanMaxChapter($)
  const lastUrl = lastPageUrl($, seriesUrl)
  if (lastUrl) {
    try {
      max = Math.max(max, scanMaxChapter(cheerio.load(await fetchHtml(lastUrl))))
    } catch {
      /* last page may fail — keep page-1 result */
    }
  }
  return max
}

export async function scanSeriesLatest(seriesUrl: string): Promise<number> {
  return latestFromSeriesHtml(await fetchHtml(seriesUrl), seriesUrl)
}

/** Fetch latest chapter/episode count from AniList by media id. */
export async function scrapeAniList(anilistId: number, isMovie: boolean): Promise<number> {
  const q = `query($id:Int){Media(id:$id){chapters episodes nextAiringEpisode{episode}}}`
  const res = await fetch('https://graphql.anilist.co', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: JSON.stringify({ query: q, variables: { id: anilistId } })
  })
  if (!res.ok) throw new Error(`AniList HTTP ${res.status}`)
  const j = (await res.json()) as {
    data?: { Media?: { chapters: number | null; episodes: number | null; nextAiringEpisode: { episode: number } | null } }
  }
  const m = j.data?.Media
  if (!m) return 0
  if (isMovie) {
    if (m.nextAiringEpisode) return Math.max(0, m.nextAiringEpisode.episode - 1)
    return m.episodes ?? 0
  }
  return m.chapters ?? 0
}

export async function scrapeLatest(item: Item): Promise<number> {
  if (item.adapter === 'anilist' && item.anilist_id) {
    return scrapeAniList(item.anilist_id, item.type === 'movie')
  }
  // nettruyen: read the account's followed list (one fetch for all comics) instead of
  // loading 100+ series pages
  if (item.adapter === 'nettruyen' && item.source_url) {
    try {
      return await latestFor(item.source_url)
    } catch (e) {
      // session expired → don't fall back to (slow) page scraping for every comic
      if (String(e).includes('NOT_LOGGED_IN')) throw e
      /* unfollowed/unknown comic — fall back to scraping its page */
    }
  }
  if (item.source_url && isMangaDex(new URL(item.source_url).host)) {
    const id = item.source_url.match(/title\/([0-9a-f-]{36})/i)?.[1]
    if (id) return mangadexLatest(id)
  }
  if (item.source_url) return scanSeriesLatest(item.source_url)
  if (item.anilist_id) return scrapeAniList(item.anilist_id, item.type === 'movie')
  throw new Error('No source_url or anilist_id to refresh from')
}

// ---------------------------------------------------------------------------
// Import metadata from a chapter URL: title, cover, current chapter, series page
// ---------------------------------------------------------------------------

interface SiteAdapter {
  match: (host: string) => boolean
  type: ItemType
  /** Build the series/overview URL from a chapter URL. */
  seriesUrl: (url: URL) => string
  title: ($: CheerioAPI) => string
  cover: ($: CheerioAPI, base: string) => string | null
}

const firstSeg = (u: URL): string => u.pathname.split('/').filter(Boolean)[0]

const ADAPTERS: SiteAdapter[] = [
  {
    // chapter page:  novelfull.com/<slug>/chapter-870-....html  ->  novelfull.com/<slug>.html
    // series  page:  novelfull.com/<slug>.html                  ->  itself (paste as-is)
    match: (h) => h.includes('novelfull.'),
    type: 'ln',
    seriesUrl: (u) => {
      const segs = u.pathname.split('/').filter(Boolean)
      return segs.length >= 2 ? `${u.origin}/${segs[0]}.html` : `${u.origin}${u.pathname}`
    },
    title: ($) => $('h3.title').first().text().trim(),
    cover: ($, base) => resolveUrl($('.book img').attr('src'), base)
  },
  {
    // truyenqq.com.vn/<slug>/chapter-199  ->  truyenqq.com.vn/<slug>  (cover on og:image)
    match: (h) => h.includes('truyenqq'),
    type: 'comic',
    seriesUrl: (u) => `${u.origin}/${firstSeg(u)}`,
    title: ($) => $('h1').first().text().trim(),
    cover: ($, base) =>
      resolveUrl(
        $('meta[property="og:image"]').attr('content') ||
          $('.book_avatar img, [class*="avatar"] img').attr('src'),
        base
      )
  }
]

/**
 * Resolve the next / previous chapter URL from a chapter reading page by following
 * its on-page navigation links (novelfull: #next_chap / #prev_chap; generic: rel=next/prev).
 */
export async function nextChapterUrl(url: string, dir: 'next' | 'prev'): Promise<string | null> {
  const sel =
    dir === 'next'
      ? '#next_chap, a[rel="next"], a.next, .next a, a[class*="next"]'
      : '#prev_chap, a[rel="prev"], a.prev, .prev a, a[class*="prev"]'
  return withPage(url, async (wc) => {
    const href = await wc
      .executeJavaScript(
        `(() => {
           const e = document.querySelector(${JSON.stringify(sel)})
           if (!e || !e.href) return null
           const raw = e.getAttribute('href') || ''
           if (raw === '#' || raw.endsWith('#') || e.href === location.href) return null
           return e.href
         })()`
      )
      .catch(() => null)
    return (href as string | null) || null
  })
}

function ogMeta($: CheerioAPI, prop: string): string | undefined {
  return (
    $(`meta[property="${prop}"]`).attr('content') ||
    $(`meta[name="${prop}"]`).attr('content') ||
    undefined
  )
}

/**
 * Given a chapter URL the user is reading, resolve the series:
 * title, cover image, current chapter number, latest chapter, and the
 * series page to use as the refresh source.
 */
export async function importFromUrl(url: string): Promise<ImportResult> {
  const u = new URL(url)
  if (isMangaDex(u.host)) return importMangaDex(url)
  const current = chapterNumFromUrl(url)
  // pasted a series/overview page (no chapter number) → no specific resume link
  const readUrl = current > 0 ? url : null
  const adapter = ADAPTERS.find((a) => a.match(u.host))

  if (adapter) {
    const seriesUrl = adapter.seriesUrl(u)
    return withPage(seriesUrl, async (wc, html) => {
      const $ = cheerio.load(html)
      const latest = Math.max(current, await latestFromSeriesHtml(html, seriesUrl))
      let cover = adapter.cover($, seriesUrl)
      if (cover) cover = (await fetchImageDataUrl(wc, cover)) ?? cover
      return {
        type: adapter.type,
        title: adapter.title($) || cleanTitle($('title').text()),
        cover_url: cover,
        source_url: seriesUrl,
        read_url: readUrl,
        current,
        latest,
        total: null
      }
    })
  }

  // Generic fallback: load the guessed series page (cover/title live there, not on the
  // chapter page). Fall back to the chapter page's OpenGraph if the guess fails.
  const segs = u.pathname.split('/').filter(Boolean)
  const seriesUrl = segs.length > 1 ? `${u.origin}/${segs.slice(0, -1).join('/')}` : u.origin
  const type: ItemType = /novel|light|truyen-chu|webnovel|wuxia/i.test(u.href) ? 'ln' : 'comic'

  const fromSeries = async (): Promise<ImportResult> =>
    withPage(seriesUrl, async (wc, html) => {
      const $ = cheerio.load(html)
      const latest = Math.max(current, await latestFromSeriesHtml(html, seriesUrl))
      let cover = resolveUrl(
        ogMeta($, 'og:image') ||
          $('[class*="avatar"] img, [class*="thumb"] img, .book img').attr('src'),
        seriesUrl
      )
      if (cover) cover = (await fetchImageDataUrl(wc, cover)) ?? cover
      const title = cleanTitle(ogMeta($, 'og:title') || $('h1').first().text() || $('title').text())
      if (!cover && !title) throw new Error('series page had no metadata')
      return { type, title, cover_url: cover, source_url: seriesUrl, read_url: readUrl, current, latest, total: null }
    })

  const fromChapter = async (): Promise<ImportResult> =>
    withPage(url, async (wc, html) => {
      const $ = cheerio.load(html)
      let cover = resolveUrl(ogMeta($, 'og:image'), url)
      if (cover) cover = (await fetchImageDataUrl(wc, cover)) ?? cover
      return {
        type,
        title: cleanTitle(ogMeta($, 'og:title') || $('title').text()),
        cover_url: cover,
        source_url: seriesUrl,
        read_url: readUrl,
        current,
        latest: current,
        total: null
      }
    })

  try {
    return await fromSeries()
  } catch {
    return fromChapter()
  }
}
