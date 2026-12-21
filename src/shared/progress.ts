/**
 * Pure progress helpers shared by the renderer, main and the node tests.
 * No runtime imports here — the renderer must not reach into src/main.
 */

/** +1 from the current chapter, capped at latest; 12.5 → 13 (decimals allowed). */
export function nextProgress(current: number, latest: number): number {
  return Math.min(latest, Math.floor(current) + 1)
}

// "chapter-12", "chuong 100", "Chương 12.5", "Ch.7", "tap-9", "ep-3" — the keyword
// must not be glued to a letter, so "step-3" and "search-5000" are not chapters.
// Same number shape as main/parse.ts: 1,234 = thousand-group, 12,5 = decimal.
const CHAP_URL_RE =
  /(?<![\p{L}])(?:chapter|chap|episode|tập|tap|chương|chuong|ep|ch)\s*[:.#_-]?\s*(\d{1,3}(?:,\d{3})+|\d+)(?:[.,](\d{1,3}))?(?!\d)/iu

const toNum = (whole: string, frac?: string): number => {
  const int = whole.replace(/,/g, '')
  const n = frac ? parseFloat(`${int}.${frac}`) : parseInt(int, 10)
  return Number.isFinite(n) ? n : 0
}

/** Chapter number written inside a chapter URL (0 = none found). Small sibling of main's parse.ts. */
export function chapterNumFromUrl(url: string): number {
  let path = typeof url === 'string' ? url : ''
  try {
    path = decodeURIComponent(new URL(path).pathname)
  } catch {
    /* not a full URL — search the raw string */
  }
  const m = CHAP_URL_RE.exec(path)
  if (m) return toNum(m[1], m[2])
  // last path segment as a bare number: /one-piece/123 or /123.html
  const last = path.split(/[/?#]/).filter(Boolean).pop()?.replace(/\.html?$/i, '') ?? ''
  if (!/^\d{1,5}(?:[.,]\d{1,3})?$/.test(last)) return 0
  const normalized = /^\d{1,3}(?:,\d{3})+$/.test(last) ? last.replace(/,/g, '') : last.replace(',', '.')
  const n = Number(normalized)
  return Number.isFinite(n) ? n : 0
}
