import type { AniListResult, ItemType } from '../shared/types'

const ENDPOINT = 'https://graphql.anilist.co'

const QUERY = `
query ($search: String, $type: MediaType, $format: MediaFormat) {
  Page(perPage: 12) {
    media(search: $search, type: $type, format: $format, sort: SEARCH_MATCH) {
      id
      title { romaji english native }
      coverImage { large extraLarge }
      chapters
      episodes
      format
    }
  }
}`

interface AniMedia {
  id: number
  title: { romaji: string | null; english: string | null; native: string | null }
  coverImage: { large: string | null; extraLarge: string | null }
  chapters: number | null
  episodes: number | null
  format: string | null
}

function variablesFor(type: ItemType, search: string): Record<string, unknown> {
  if (type === 'movie') return { search, type: 'ANIME' }
  if (type === 'ln') return { search, type: 'MANGA', format: 'NOVEL' }
  return { search, type: 'MANGA' } // comic / manga
}

export async function searchAniList(query: string, type: ItemType): Promise<AniListResult[]> {
  const res = await fetch(ENDPOINT, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: JSON.stringify({ query: QUERY, variables: variablesFor(type, query) })
  })
  if (!res.ok) throw new Error(`AniList HTTP ${res.status}`)
  const json = (await res.json()) as { data?: { Page?: { media?: AniMedia[] } } }
  const media = json.data?.Page?.media ?? []
  return media.map((m) => ({
    anilist_id: m.id,
    title: m.title.english || m.title.romaji || m.title.native || 'Untitled',
    cover_url: m.coverImage.extraLarge || m.coverImage.large || null,
    total: type === 'movie' ? m.episodes : m.chapters,
    format: m.format
  }))
}
