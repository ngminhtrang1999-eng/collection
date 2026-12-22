import * as cheerio from 'cheerio'
import type { CheerioAPI } from 'cheerio'
import type { Item, ImportResult, ItemType } from '../shared/types'
import { fetchRendered, withPage, fetchImageDataUrl } from './browser'
import { isMangaDex, importMangaDex, mangadexLatest } from './mangadex'
import { isNtUrl } from './nt-address'
import { latestFor, ntAddress } from './nettruyen'
import {
  chapterNumFromUrl,
  cleanTitle,
  lastPageUrl,
  latestFromAnchors,
  movedUrlFor,
  sameSite,
  seriesUrlFromGeneric
} from './parse'
import { SourceError, toSourceError } from './source-error'

// Render in a hidden Chromium window: clears Cloudflare + runs JS-rendered pages.
async function fetchHtml(url: string): Promise<string> {
  return fetchRendered(url)
}

async function fetchResponse(url: string, init: RequestInit): Promise<Response> {
  try {
    return await fetch(url, { ...init, signal: AbortSignal.timeout(25_000) })
  } catch (e) {
    throw toSourceError(e)
  }
}

function resolveUrl(src: string | undefined, base: string): string | null {
  if (!src) return null
  try {
    return new URL(src, base).href
  } catch {
    return null
  }
}

/**
 * Latest chapter from a series page. Page 1 often lists OLDEST chapters first, so
 * also scan the last pagination page (newest) and take the max of both.
 */
async function latestFromSeriesHtml(html: string, seriesUrl: string): Promise<number> {
  const $ = cheerio.load(html)
  let max = latestFromAnchors($, seriesUrl) ?? 0
  const lastUrl = lastPageUrl($, seriesUrl)
  if (lastUrl) {
    let lastHtml = ''
    try {
      lastHtml = await fetchHtml(lastUrl)
    } catch (e) {
      throw toSourceError(e)
    }
    const lastMax = latestFromAnchors(cheerio.load(lastHtml), seriesUrl) ?? 0
    max = Math.max(max, lastMax)
  }
  return max
}

export async function scanSeriesLatest(seriesUrl: string): Promise<number> {
  const html = await fetchHtml(seriesUrl)
  const max = await latestFromSeriesHtml(html, seriesUrl)
  if (!(max > 0)) throw new SourceError('no_data', 'Không tìm thấy chương nào')
  return max
}

/** Fetch latest chapter/episode count from AniList by media id. */
export async function scrapeAniList(anilistId: number, isMovie: boolean): Promise<number> {
  const q = `query($id:Int){Media(id:$id){chapters episodes nextAiringEpisode{episode}}}`
  const res = await fetchResponse('https://graphql.anilist.co', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: JSON.stringify({ query: q, variables: { id: anilistId } })
  })
  if (!res.ok) throw new SourceError('http', `AniList trả về lỗi HTTP ${res.status}`)
  type AniListResp = {
    data?: {
      Media?: {
        chapters: number | null
        episodes: number | null
        nextAiringEpisode: { episode: number } | null
      }
    }
  }
  let j: AniListResp = {}
  try {
    j = (await res.json()) as AniListResp
  } catch (e) {
    throw toSourceError(e)
  }
  const m = j.data?.Media
  if (!m) throw new SourceError('no_count', 'AniList không có tổng số chương')
  let n = 0
  if (isMovie) {
    if (m.nextAiringEpisode) n = Math.max(0, m.nextAiringEpisode.episode - 1)
    else n = m.episodes ?? 0
  } else {
    n = m.chapters ?? 0
  }
  if (!(n > 0)) throw new SourceError('no_count', 'AniList không có tổng số chương')
  return n
}

function hasLoginError(e: unknown): boolean {
  if (e instanceof SourceError) {
    return e.reason === 'login' || /NOT_LOGGED_IN/.test(e.message)
  }
  const msg = e instanceof Error ? e.message : String(e)
  return /NOT_LOGGED_IN/.test(msg)
}

function isNotFollowedError(e: unknown): boolean {
  if (e instanceof SourceError) return false
  const msg = e instanceof Error ? e.message : String(e)
  return /not in followed list/i.test(msg)
}

export async function scrapeLatest(item: Item): Promise<number> {
  if (item.adapter === 'anilist' && item.anilist_id) {
    return scrapeAniList(item.anilist_id, item.type === 'movie')
  }
  // nettruyen: read the account's followed list (one fetch for all comics) instead of
  // loading 100+ series pages
  if (
    item.adapter === 'nettruyen' &&
    item.source_url &&
    isNtUrl(item.source_url, ntAddress())
  ) {
    const sourceUrl = item.source_url
    let n = 0
    let notFollowed = false
    try {
      n = await latestFor(sourceUrl)
    } catch (e) {
      if (e instanceof SourceError && e.reason === 'moved') {
        throw new SourceError(
          'moved',
          e.message,
          e.movedTo ? movedUrlFor(sourceUrl, e.movedTo) : e.movedTo
        )
      }
      if (hasLoginError(e)) {
        throw new SourceError('login', 'Phiên đăng nhập NetTruyen đã hết hạn')
      }
      if (isNotFollowedError(e)) notFollowed = true
      else throw toSourceError(e)
    }
    if (!notFollowed) {
      if (n > 0) return n
      throw new SourceError('no_data', 'Không tìm thấy chương nào')
    }
  }
  if (item.source_url) {
    let host = ''
    try {
      host = new URL(item.source_url).host
    } catch {
      host = ''
    }
    if (isMangaDex(host)) {
      const id = item.source_url.match(/title\/([0-9a-f-]{36})/i)?.[1]
      if (id) return mangadexLatest(id)
    }
  }
  if (item.source_url) return scanSeriesLatest(item.source_url)
  if (item.anilist_id) return scrapeAniList(item.anilist_id, item.type === 'movie')
  throw new SourceError('no_data', 'Không có nguồn để quét')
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
    const out = (href as string | null) || null
    if (!out || !sameSite(out, url)) return null
    return out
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
  const seriesUrl = seriesUrlFromGeneric(u)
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
    try {
      return await fromChapter()
    } catch (e) {
      throw e instanceof SourceError ? e : toSourceError(e)
    }
  }
}
