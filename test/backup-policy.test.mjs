import test from 'node:test'
import assert from 'node:assert/strict'
import { backupName, filesToPrune } from '../src/main/backup-policy.ts'

const day = (y, m, d) => `collection-${y}-${String(m).padStart(2, '0')}-${String(d).padStart(2, '0')}.db`

test('backupName is the local calendar day', () => {
  assert.equal(backupName(new Date(2025, 0, 5)), 'collection-2025-01-05.db')
  assert.equal(backupName(new Date(2025, 10, 12, 23, 59, 59)), 'collection-2025-11-12.db')
  assert.equal(backupName(new Date(2024, 1, 29)), 'collection-2024-02-29.db')
  assert.equal(backupName(new Date(2025, 8, 1, 0, 0, 1)), 'collection-2025-09-01.db')
})

test('filesToPrune keeps the newest snapshots and drops the oldest', () => {
  const names = Array.from({ length: 10 }, (_, i) => day(2025, 1, i + 1))
  const pruned = filesToPrune(names, 7)
  assert.deepEqual(pruned, [day(2025, 1, 1), day(2025, 1, 2), day(2025, 1, 3)])
  assert.deepEqual(filesToPrune(names.slice(0, 7), 7), [])
  assert.deepEqual(filesToPrune(names.slice(0, 3), 7), [])
  assert.deepEqual(filesToPrune([], 7), [])
})

test('filesToPrune sorts by date even when the directory listing is unordered', () => {
  const names = [day(2025, 3, 1), day(2025, 1, 1), day(2026, 1, 1), day(2025, 2, 1)]
  assert.deepEqual(filesToPrune(names, 2), [day(2025, 1, 1), day(2025, 2, 1)])
  assert.deepEqual(filesToPrune(names, 0), names.slice().sort())
  assert.deepEqual(filesToPrune(names, -1), names.slice().sort())
})

test('filesToPrune never touches names that are not exactly the snapshot pattern', () => {
  const junk = [
    'collection.db',
    'collection-2025-1-2.db',
    'collection-2025-01-2.db',
    'collection-2025-01-02.sqlite',
    'collection-2025-01-02.db.bak',
    'collection-2025-01-02.db.tmp',
    'collection-2025-01-02.db-journal',
    'Collection-2025-01-02.db',
    'collection-2025-13-40.db',
    'collection-2025-02-30.db',
    'backup-2025-01-02.db',
    'notes.txt'
  ]
  assert.deepEqual(filesToPrune(junk, 0), [])
  // mixed: only real snapshots are eligible
  const names = [...junk, day(2025, 1, 1), day(2025, 1, 2)]
  assert.deepEqual(filesToPrune(names, 1), [day(2025, 1, 1)])
})
