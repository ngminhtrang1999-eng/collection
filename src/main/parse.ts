import type { CheerioAPI } from 'cheerio'

const NUMBER_SRC = '(\\d{1,3}(?:,\\d{3})+|\\d+)(?:[.,](\\d{1,3}))?(?!\\d)'
const KEYWORD_SRC = '(?:chapter|chuong|chương|chap|episode|tap|tập|ep|ch)'

/** Chapter keyword + number. Keyword must not be preceded by a letter. */
export const CHAPTER_RE = new RegExp(`(?<![\\p{L}])${KEYWORD_SRC}\\s*[:.#_-]?\\s*${NUMBER_SRC}`, 'iu')

const CHAPTER_RE_G = new RegExp(CHAPTER_RE.source, 'giu')
const START_CHAPTER_RE = new RegExp(`^${KEYWORD_SRC}\\s*[:.#_-]?\\s*${NUMBER_SRC}`, 'iu')
const TITLE_CHAPTER_RE = new RegExp(
  `\\s*(?<![\\p{L}])(?:chapter|chap|chương|chuong)\\s*[:.#_-]?\\s*${NUMBER_SRC}\\s*$`,
  'iu'
)

function parseNumberMatch(m: RegExpExecArray): number {
  const whole = m[1].replace(/,/g, '')
  const frac = m[2]
  const n = frac ? parseFloat(`${whole}.${frac}`) : parseInt(whole, 10)
  return Number.isFinite(n) ? n : 0
}

/** All chapter numbers found in free text (keyword + number). */
export function chapterNumbersFromText(text: string): number[] {
  const re = new RegExp(CHAPTER_RE_G.source, CHAPTER_RE_G.flags)
  const out: number[] = []
  let m: RegExpExecArray | null
  while ((m = re.exec(text)) !== null) {
    const n = parseNumberMatch(m)
    if (n > 0) out.push(n)
  }
  return out
}

/** First chapter number found in text, or null. */
export function chapterNumberFromText(text: string): number | null {
  const nums = chapterNumbersFromText(text)
  return nums.length ? nums[0] : null
}

export function sameSite(a: string, b: string): boolean {
  const parse = (s: string): URL | null => {
    try {
      return new URL(s)
    } catch {
      return null
    }
  }
  const ua = parse(a)
  const ub = parse(b)
  if (!ua || !ub) return false
  const host = (u: URL): string => {
    let name = u.hostname.toLowerCase()
    if (name.startsWith('www.')) name = name.slice(4)
    const port = u.port === '80' || u.port === '443' ? '' : u.port
    return port ? `${name}:${port}` : name
  }
  return host(ua) === host(ub)
}

export function classifyLanding(requested: string, final: string): 'ok' | 'moved' | 'gone' {
  if (!sameSite(requested, final)) return 'moved'
  try {
    const requestedPath = new URL(requested).pathname
    const finalPath = new URL(final).pathname
    if (requestedPath !== '/' && finalPath === '/') return 'gone'
  } catch {
    return 'ok'
  }
  return 'ok'
}

export function movedUrlFor(sourceUrl: string, movedTo: string): string {
  try {
    const src = new URL(sourceUrl)
    const dst = new URL(movedTo)
    return `${dst.origin}${src.pathname}${src.search}`
  } catch {
    return movedTo
  }
}

function slugFromSeriesUrl(seriesUrl: string): string {
  try {
    const u = new URL(seriesUrl)
    const segs = u.pathname.split('/').filter(Boolean)
    const last = segs[segs.length - 1] ?? ''
    return last.replace(/\.html?$/i, '')
  } catch {
    const clean = seriesUrl.split(/[?#]/)[0].replace(/\/+$/, '')
    const last = clean.split('/').pop() ?? ''
    return last.replace(/\.html?$/i, '')
  }
}

function tailAfterSlugMatches(tail: string): boolean {
  if (!tail) return true
  if (/^\.html?$/i.test(tail)) return true
  if (tail.startsWith('/')) return true
  if (!tail.startsWith('-') && !tail.startsWith('_')) return false
  const rest = tail.slice(1)
  if (/^(?:\d+[-_])?(?:chapter|chuong|chương|chap|episode|tap|tập|ep|ch)(?![a-z])/iu.test(rest)) {
    return true
  }
  if (/^\d+(?:\.html?)?$/i.test(rest)) return true
  return false
}

function pathMatchesSlug(pathname: string, slug: string): boolean {
  if (!slug) return false
  const path = pathname.toLowerCase()
  const needle = slug.toLowerCase()
  let from = 0
  while (from <= path.length) {
    const idx = path.indexOf(needle, from)
    if (idx < 0) return false
    const leftOk = idx === 0 || path[idx - 1] === '/'
    if (leftOk) {
      const tail = path.slice(idx + needle.length)
      if (tailAfterSlugMatches(tail)) return true
    }
    from = idx + 1
  }
  return false
}

function parentPath(pathname: string): string {
  const clean = pathname.replace(/\/+$/, '')
  const idx = clean.lastIndexOf('/')
  return idx <= 0 ? '/' : clean.slice(0, idx)
}

function resolveUrl(href: string, base: string): URL | null {
  try {
    return new URL(href, base)
  } catch {
    return null
  }
}

/** Highest chapter number from anchors on a series page. Never scans body text. */
export function latestFromAnchors($: CheerioAPI, seriesUrl: string): number | null {
  const slug = slugFromSeriesUrl(seriesUrl)
  let best: number | null = null

  $('a').each((_, el) => {
    const href = $(el).attr('href')
    if (!href) return
    const resolved = resolveUrl(href, seriesUrl)
    if (!resolved) return
    if (!sameSite(resolved.href, seriesUrl)) return
    if (!pathMatchesSlug(resolved.pathname, slug)) return
    const fromText = chapterNumberFromText($(el).text())
    const fromHref = chapterNumFromUrl(resolved.href)
    const n = fromText && fromText > 0 ? fromText : fromHref > 0 ? fromHref : null
    if (n !== null && (best === null || n > best)) best = n
  })

  if (best !== null) return best

  const groups = new Map<string, { count: number; max: number }>()
  $('a').each((_, el) => {
    const href = $(el).attr('href')
    if (!href) return
    const text = $(el).text().trim()
    const m = START_CHAPTER_RE.exec(text)
    if (!m) return
    const resolved = resolveUrl(href, seriesUrl)
    if (!resolved) return
    if (!sameSite(resolved.href, seriesUrl)) return
    const n = parseNumberMatch(m)
    if (!(n > 0)) return
    const parent = parentPath(resolved.pathname)
    const prev = groups.get(parent)
    if (prev) {
      prev.count++
      if (n > prev.max) prev.max = n
    } else {
      groups.set(parent, { count: 1, max: n })
    }
  })

  let largest: { count: number; max: number } | null = null
  let tied = false
  for (const g of groups.values()) {
    if (!largest || g.count > largest.count) {
      largest = g
      tied = false
    } else if (g.count === largest.count) {
      tied = true
    }
  }
  if (!largest || tied || largest.count < 2) return null
  return largest.max > 0 ? largest.max : null
}

/** Clean a <title> / og:title into a series name. */
export function cleanTitle(raw: string): string {
  let title = raw.replace(/\s+[-–|»]\s+[\s\S]*$/u, '')
  title = title.replace(TITLE_CHAPTER_RE, '')
  return title.trim()
}

function hasChapterSegment(segment: string): boolean {
  const re = new RegExp(CHAPTER_RE_G.source, CHAPTER_RE_G.flags)
  return re.test(segment)
}

/** Drop the last path segment only when it is a chapter segment. */
export function seriesUrlFromGeneric(url: URL): string {
  const rawPath = url.pathname.replace(/\/+$/, '')
  const segs = rawPath.split('/').filter(Boolean)
  if (!segs.length) return `${url.origin}/`
  const last = segs[segs.length - 1]
  let decoded = last
  try {
    decoded = decodeURIComponent(last)
  } catch {
    decoded = last
  }
  const onlyNumber = /^\d+(?:\.html?)?$/i.test(decoded)
  const chapterSegment = hasChapterSegment(decoded)
  if (!onlyNumber && !chapterSegment) return `${url.origin}/${segs.join('/')}`
  const kept = segs.slice(0, -1)
  return kept.length ? `${url.origin}/${kept.join('/')}` : url.origin
}

/** Pull a chapter/episode number out of a chapter URL. */
export function chapterNumFromUrl(url: string): number {
  const path = ((): string => {
    try {
      const u = new URL(url)
      try {
        return decodeURIComponent(u.pathname)
      } catch {
        return u.pathname
      }
    } catch {
      return url
    }
  })()

  const re = new RegExp(CHAPTER_RE_G.source, CHAPTER_RE_G.flags)
  let m: RegExpExecArray | null
  while ((m = re.exec(path)) !== null) {
    const n = parseNumberMatch(m)
    if (n > 0) return n
  }

  const segs = path.split('/').filter(Boolean)
  const last = segs[segs.length - 1]
  if (!last) return 0
  const stripped = last.replace(/\.html?$/i, '')
  if (!/^\d+(?:[.,]\d+)?$/.test(stripped)) return 0
  const normalized = /^\d{1,3}(?:,\d{3})+$/.test(stripped)
    ? stripped.replace(/,/g, '')
    : stripped.replace(',', '.')
  const n = parseFloat(normalized)
  return Number.isFinite(n) ? n : 0
}

/** Highest `?page=N` value linked on a chapter-list page (pagination "Last"). */
export function lastPageUrl($: CheerioAPI, seriesUrl: string): string | null {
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
