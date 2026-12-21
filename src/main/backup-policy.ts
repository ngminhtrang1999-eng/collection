// Pure naming / retention rules for the daily database snapshots.
// No fs and no Electron here so the rules stay testable: the caller passes file names in.

const PREFIX = 'collection-'
const SUFFIX = '.db'
const NAME_RE = /^collection-(\d{4}-\d{2}-\d{2})\.db$/

const pad = (n: number): string => String(n).padStart(2, '0')

/** Snapshot file name for the local calendar day of `date`. */
export function backupName(date: Date): string {
  return `${PREFIX}${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}${SUFFIX}`
}

/** Exactly `collection-YYYY-MM-DD.db` with a real calendar day — nothing else is ours. */
function isBackupName(name: string): boolean {
  const m = NAME_RE.exec(name)
  if (!m) return false
  const day = new Date(`${m[1]}T00:00:00`)
  return !Number.isNaN(day.getTime()) && backupName(day) === name
}

/**
 * Names to delete so only the newest `keep` snapshots are left. ISO dates sort as strings,
 * so the oldest come first; entries that are not snapshots are never returned.
 */
export function filesToPrune(names: string[], keep: number): string[] {
  const dated = names.filter(isBackupName).sort()
  const limit = Math.max(0, keep)
  return dated.length > limit ? dated.slice(0, dated.length - limit) : []
}
