import * as db from './db'
import { scrapeLatest } from './scraper'
import type { Item, RefreshResult } from '../shared/types'

export interface FreshHit {
  item: Item
  from: number
  to: number
}

export interface RefreshOutcome {
  results: RefreshResult[]
  fresh: FreshHit[]
}

export async function refreshOne(item: Item): Promise<RefreshResult> {
  try {
    const latest = await scrapeLatest(item)
    const changed = latest > item.latest
    db.updateItem(item.id, { latest, last_checked: Date.now() })
    return { id: item.id, latest, changed }
  } catch (e) {
    db.updateItem(item.id, { last_checked: Date.now() })
    return { id: item.id, latest: item.latest, changed: false, error: String(e) }
  }
}

/**
 * Refresh all trackable items sequentially (polite to source sites).
 * `respectMute` skips muted items (used by the background scheduler).
 * `fresh` lists items that gained a NEW unread chapter this run.
 */
export async function refreshAllCore(opts: { respectMute?: boolean } = {}): Promise<RefreshOutcome> {
  let items = db.listItems().filter((i) => i.status === 'watching' || i.status === 'plan')
  if (opts.respectMute) items = items.filter((i) => !i.muted)

  const results: RefreshResult[] = []
  const fresh: FreshHit[] = []
  for (const it of items) {
    const before = it.latest
    const r = await refreshOne(it)
    results.push(r)
    if (r.latest > before && r.latest > it.current) {
      fresh.push({ item: db.getItem(it.id), from: before, to: r.latest })
    }
  }
  return { results, fresh }
}
