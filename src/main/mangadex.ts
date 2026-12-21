import { fetchImageNode } from './browser'
import type { ImportResult } from '../shared/types'
import { SourceError, toSourceError } from './source-error'

const API = 'https://api.mangadex.org'
const UPLOADS = 'https://uploads.mangadex.org'

export const isMangaDex = (host: string): boolean => host.includes('mangadex.org')

function idFromPath(pathname: string, kind: 'chapter' | 'title'): string | null {
  const m = pathname.match(new RegExp(`/${kind}/([0-9a-f-]{36})`, 'i'))
  return m ? m[1] : null
}

async function fetchJsonResponse(url: string): Promise<Response> {
  try {
    return await fetch(url, {
      headers: { Accept: 'application/json' },
      signal: AbortSignal.timeout(25_000)
    })
  } catch (e) {
    throw toSourceError(e)
  }
}

async function getJson(url: string): Promise<Record<string, unknown>> {
  const r = await fetchJsonResponse(url)
  if (!r.ok) {
    if (r.status === 404 || r.status === 410) {
      throw new SourceError('gone', 'Không tìm thấy dữ liệu MangaDex')
    }
    throw new SourceError('http', `MangaDex trả về lỗi HTTP ${r.status}`)
  }
  try {
    return (await r.json()) as Record<string, unknown>
  } catch (e) {
    throw toSourceError(e)
  }
}

interface Rel {
  id: string
  type: string
  attributes?: { fileName?: string }
}

/** Highest chapter number for a manga (English-ish aggregate). */
export async function mangadexLatest(mangaId: string): Promise<number> {
  const j = await getJson(`${API}/manga/${mangaId}/aggregate`)
  const volumes = (j.volumes ?? {}) as Record<string, { chapters: Record<string, unknown> }>
  let max = 0
  for (const vol of Object.values(volumes)) {
    for (const ch of Object.keys(vol.chapters ?? {})) {
      const n = parseFloat(ch)
      if (Number.isFinite(n) && n > max) max = n
    }
  }
  if (!(max > 0)) throw new SourceError('no_data', 'Không tìm thấy chương nào')
  return max
}

export async function importMangaDex(url: string): Promise<ImportResult> {
  const u = new URL(url)
  let mangaId = idFromPath(u.pathname, 'title')
  let current = 0

  const chapterId = idFromPath(u.pathname, 'chapter')
  if (chapterId) {
    const ch = await getJson(`${API}/chapter/${chapterId}`)
    const data = ch.data as { attributes: { chapter: string | null }; relationships: Rel[] }
    current = parseFloat(data.attributes.chapter ?? '0') || 0
    mangaId = data.relationships.find((r) => r.type === 'manga')?.id ?? mangaId
  }
  if (!mangaId) throw new Error('Không xác định được mã truyện MangaDex')

  const mj = await getJson(`${API}/manga/${mangaId}?includes[]=cover_art`)
  const m = mj.data as {
    attributes: { title: Record<string, string>; lastChapter: string | null }
    relationships: Rel[]
  }
  const titles = m.attributes.title
  const title = titles.en || titles['ja-ro'] || Object.values(titles)[0] || 'Untitled'

  const coverRel = m.relationships.find((r) => r.type === 'cover_art')
  let cover: string | null = null
  if (coverRel?.attributes?.fileName) {
    const coverUrl = `${UPLOADS}/covers/${mangaId}/${coverRel.attributes.fileName}.512.jpg`
    cover = (await fetchImageNode(coverUrl, 'https://mangadex.org/')) ?? coverUrl
  }

  const lastCh = parseFloat(m.attributes.lastChapter ?? '') || 0
  let latest = Math.max(current, lastCh)
  try {
    latest = Math.max(latest, await mangadexLatest(mangaId))
  } catch {
    /* aggregate call may fail — fall back to current / lastChapter */
  }

  return {
    type: 'comic',
    title,
    cover_url: cover,
    source_url: `https://mangadex.org/title/${mangaId}`,
    read_url: chapterId ? url : null,
    current,
    latest,
    total: null
  }
}
