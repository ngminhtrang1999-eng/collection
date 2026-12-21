import type { Item } from '../shared/types'
import type { FailReason, SourceError } from './source-error'

export interface HostFailure {
  reason: FailReason
  message: string
  movedTo?: string
}

const HOST_LEVEL: FailReason[] = ['unreachable', 'timeout', 'blocked', 'moved', 'login']

function hostLevel(reason: FailReason): boolean {
  return HOST_LEVEL.includes(reason)
}

export function successPatch(item: Item, latest: number, now: number): Partial<Item> {
  return {
    latest,
    last_checked: now,
    last_ok: now,
    check_error: null,
    check_reason: null,
    moved_to: null,
    fail_count: 0
  }
}

export function failurePatch(
  item: Item,
  err: SourceError | HostFailure,
  now: number
): Partial<Item> {
  if (err.reason === 'no_count') return { last_checked: now }
  return {
    last_checked: now,
    check_error: err.message,
    check_reason: err.reason,
    moved_to: err.movedTo ?? null,
    fail_count: (item.fail_count ?? 0) + 1
  }
}

export class HostBreaker {
  failures: Map<string, { count: number; failure: HostFailure }> = new Map()

  recordFailure(host: string, err: SourceError | HostFailure): void {
    if (!hostLevel(err.reason)) return
    const prev = this.failures.get(host)
    const count = (prev?.count ?? 0) + 1
    const failure: HostFailure = { reason: err.reason, message: err.message }
    if (err.movedTo) failure.movedTo = err.movedTo
    this.failures.set(host, { count, failure })
  }

  recordSuccess(host: string): void {
    this.failures.delete(host)
  }

  failureFor(host: string): HostFailure | null {
    const entry = this.failures.get(host)
    if (!entry) return null
    const threshold = entry.failure.reason === 'login' ? 1 : 2
    return entry.count >= threshold ? entry.failure : null
  }

  isOpen(host: string): boolean {
    return this.failureFor(host) !== null
  }

  reset(): void {
    this.failures.clear()
  }
}
