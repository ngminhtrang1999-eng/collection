import { createHash } from 'node:crypto'

/**
 * Pure naming / parsing rules for cover files. No fs and no Electron here, only
 * node:crypto, so the rules stay testable; covers.ts is the side that touches the disk.
 *
 * File names are content-addressed (sha256 of the image bytes), and fileFromCoverRef
 * below is the ONLY way to get a file name out of a URL: a name can never contain a
 * path separator, so a stored cover:// value can not point outside the covers folder.
 */

/** jpeg/png/webp/gif/avif only — SVG can carry scripts and the rest buys nothing. */
const EXT_BY_MIME: Record<string, string> = {
  'image/jpeg': 'jpg',
  'image/png': 'png',
  'image/webp': 'webp',
  'image/gif': 'gif',
  'image/avif': 'avif'
}

const MIME_BY_EXT: Record<string, string> = {
  jpg: 'image/jpeg',
  png: 'image/png',
  webp: 'image/webp',
  gif: 'image/gif',
  avif: 'image/avif'
}

const MAX_BYTES = 10 * 1024 * 1024 // 10 MiB

/** strict base64 alphabet (the payload keeps its case — 'a' and 'A' are different bits) */
const B64_RE = /^[A-Za-z0-9+/]+={0,2}$/

/** the exact reference shape — anything else (uppercase, traversal, query, wrong host) is not ours */
const REF_RE = /^cover:\/\/img\/([0-9a-f]{32}\.(?:jpg|png|webp|gif|avif))$/

/**
 * A base64 data URL of one of the five web image formats → { mime, bytes }.
 * Null for anything else: other schemes, url-encoded payloads, SVG, broken
 * base64, empty, or larger than 10 MiB. (parseDataImage never fails — the
 * caller just gets null and keeps its original value.)
 */
export function parseDataImage(s: unknown): { mime: string; bytes: Buffer } | null {
  if (typeof s !== 'string') return null
  const value = s.trim()
  const comma = value.indexOf(',')
  if (comma < 0) return null
  // the prefix is case-insensitive per RFC 2397 (data:IMAGE/PNG;BASE64 is legal)
  const m = /^data:(image\/[a-z0-9.+-]+);base64$/i.exec(value.slice(0, comma))
  if (!m) return null
  const mime = m[1].toLowerCase()
  if (!EXT_BY_MIME[mime]) return null
  const b64 = value.slice(comma + 1)
  if (!B64_RE.test(b64) || b64.length % 4 !== 0) return null
  const bytes = Buffer.from(b64, 'base64')
  if (!bytes.length || bytes.length > MAX_BYTES) return null
  return { mime, bytes }
}

/** Content-addressed file name: sha256 hex (first 32 chars) + the format's extension. */
export function coverFileName(mime: string, bytes: Buffer): string {
  const hash = createHash('sha256').update(bytes).digest('hex').slice(0, 32)
  // only mimes accepted by parseDataImage reach here; jpeg is the safe default
  const ext = EXT_BY_MIME[mime.toLowerCase()] ?? 'jpg'
  return `${hash}.${ext}`
}

/** The URL form stored in the database for a file inside covers/. */
export const coverRef = (file: string): string => `cover://img/${file}`

/** Turn a cover:// reference back into its file name — exact match, or null. */
export function fileFromCoverRef(url: unknown): string | null {
  if (typeof url !== 'string') return null
  const m = REF_RE.exec(url)
  return m ? m[1] : null
}

/** 'jpg' (or '.jpg') → 'image/jpeg'; null for extensions no reference can carry. */
export function mimeForExt(ext: string): string | null {
  return MIME_BY_EXT[ext.toLowerCase().replace(/^\./, '')] ?? null
}
