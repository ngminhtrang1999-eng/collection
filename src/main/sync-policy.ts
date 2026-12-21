import type { Item } from '../shared/types'
import type { FollowedComic } from './nettruyen'

/**
 * Everything to write back for a comic that is already tracked at the same page URL.
 * Empty object = the row is current, nothing to update. Progress never moves backwards,
 * and a completed item is never touched at all (the user said how far they got).
 * `cover` is the downloaded data: URL when we have one (new items only download covers).
 */
export function syncPatch(
  hit: Item,
  c: FollowedComic,
  cover: string | null | undefined
): Partial<Item> {
  if (hit.status === 'completed') return {}
  const patch: Partial<Item> = {}
  if (c.latest > hit.latest) patch.latest = c.latest
  if (!hit.read_url && c.currentUrl) patch.read_url = c.currentUrl
  if (!hit.cover_url && c.cover) patch.cover_url = cover ?? c.cover
  // the site remembers where the user stopped reading — follow it forward, and carry
  // the resume link with the number so "Read" still points at one exact chapter
  if (c.current > hit.current) {
    patch.current = c.current
    if (c.currentUrl) patch.read_url = c.currentUrl
  }
  return patch
}
