import { net } from 'electron'
import * as db from './db'
import { scrapeLatest } from './scraper'
import { SourceError, isHostLevel, toSourceError } from './source-error'
import { HostBreaker, failurePatch, successPatch } from './refresh-policy'
import { movedUrlFor } from './parse'
import { appQuitting } from './app-state'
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

function hostFor(item: Item): string | null {
  if (item.source_url) {
    try {
      return new URL(item.source_url).hostname.toLowerCase()
    } catch {
      /* fall through to anilist */
    }
  }
  if (item.anilist_id) return 'anilist.co'
  return null
}

function landingPathIsRoot(url: string): boolean {
  try {
    return new URL(url).pathname === '/'
  } catch {
    return false
  }
}

export async function refreshOne(item: Item): Promise<RefreshResult> {
  if (!net.isOnline()) {
    return {
      id: item.id,
      latest: item.latest,
      changed: false,
      error: 'Mất kết nối mạng',
      reason: 'offline'
    }
  }
  const now = Date.now()
  try {
    const latest = await scrapeLatest(item)
    const changed = latest > item.latest
    db.updateItem(item.id, successPatch(item, latest, now), { touch: changed })
    return { id: item.id, latest, changed }
  } catch (e) {
    const err = toSourceError(e)
    const movedTo =
      err.movedTo && item.source_url && landingPathIsRoot(err.movedTo)
        ? movedUrlFor(item.source_url, err.movedTo)
        : err.movedTo
    const storedErr =
      movedTo === err.movedTo ? err : new SourceError(err.reason, err.message, movedTo)
    db.updateItem(item.id, failurePatch(item, storedErr, now), { touch: false })
    return {
      id: item.id,
      latest: item.latest,
      changed: false,
      error: err.message,
      reason: err.reason,
      ...(movedTo ? { movedTo } : {})
    }
  }
}

/** Options for one scan run over the whole list. */
export interface RefreshAllOptions {
  respectMute?: boolean
  onProgress?: (done: number, total: number) => void
}

/**
 * Refresh all trackable items sequentially (polite to source sites).
 * `respectMute` skips muted items (used by the background scheduler).
 * `onProgress(done, total)` fires once with 0 and after every item, including skipped ones.
 * `fresh` lists items that gained a NEW unread chapter this run.
 */
export async function refreshAllCore(opts: RefreshAllOptions = {}): Promise<RefreshOutcome> {
  if (!net.isOnline()) return { results: [], fresh: [] }
  let items = db.listItems().filter((i) => i.status === 'watching' || i.status === 'plan')
  if (opts.respectMute) items = items.filter((i) => !i.muted)
  items = items.filter((i) => !!(i.source_url || i.anilist_id))

  const total = items.length
  let done = 0
  // counts every item this loop hands over, skipped ones included
  const step = (): void => {
    done += 1
    opts.onProgress?.(done, total)
  }
  opts.onProgress?.(0, total)

  const results: RefreshResult[] = []
  const fresh: FreshHit[] = []
  const breaker = new HostBreaker()
  for (const listed of items) {
    if (appQuitting() || !db.isOpen()) break
    const current = db.getItem(listed.id)
    if (!current) {
      step()
      continue
    }
    if (current.status !== 'watching' && current.status !== 'plan') {
      step()
      continue
    }
    const it = current
    const before = it.latest
    const host = hostFor(it)
    const open = host ? breaker.failureFor(host) : null
    let r: RefreshResult
    if (open) {
      const movedTo =
        open.movedTo && it.source_url ? movedUrlFor(it.source_url, open.movedTo) : open.movedTo
      const err = new SourceError(open.reason, open.message, movedTo)
      const now = Date.now()
      db.updateItem(it.id, failurePatch(it, err, now), { touch: false })
      r = {
        id: it.id,
        latest: it.latest,
        changed: false,
        error: err.message,
        reason: err.reason,
        ...(err.movedTo ? { movedTo: err.movedTo } : {})
      }
    } else {
      r = await refreshOne(it)
      if (host) {
        if (r.error && r.reason && isHostLevel(r.reason)) {
          const failure = {
            reason: r.reason,
            message: r.error,
            ...(r.movedTo ? { movedTo: r.movedTo } : {})
          }
          breaker.recordFailure(host, failure)
        } else if (!r.error) {
          breaker.recordSuccess(host)
        }
      }
    }
    const after = db.getItem(it.id)
    if (!after) {
      step()
      continue
    }
    results.push(r)
    if (r.latest > before && r.latest > after.current) {
      fresh.push({ item: after, from: before, to: r.latest })
    }
    step()
  }
  return { results, fresh }
}
