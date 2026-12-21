import test from 'node:test'
import assert from 'node:assert/strict'
import { syncPatch } from '../src/main/sync-policy.ts'

function hit(over = {}) {
  return {
    id: 1,
    type: 'comic',
    title: 'X',
    cover_url: 'data:image/jpeg;base64,AAA',
    source_url: 'https://nettruyen.gg/truyen-tranh/x',
    read_url: 'https://nettruyen.gg/truyen-tranh/x/chuong-10',
    anilist_id: null,
    adapter: 'nettruyen',
    status: 'watching',
    current: 10,
    current_label: null,
    latest: 10,
    total: null,
    note: null,
    muted: 0,
    created_at: 1,
    updated_at: 1,
    ...over
  }
}

function comic(over = {}) {
  return {
    title: 'X',
    url: 'https://nettruyen.gg/truyen-tranh/x',
    cover: null,
    unread: false,
    current: 10,
    currentUrl: 'https://nettruyen.gg/truyen-tranh/x/chuong-10',
    latest: 10,
    latestUrl: 'https://nettruyen.gg/truyen-tranh/x/chuong-10',
    ...over
  }
}

const CH12 = 'https://nettruyen.gg/truyen-tranh/x/chuong-12'

test('nothing changed → empty patch', () => {
  assert.deepEqual(syncPatch(hit(), comic(), null), {})
})

test('latest moves forward only, current untouched', () => {
  assert.deepEqual(syncPatch(hit(), comic({ latest: 12 }), null), { latest: 12 })
  assert.deepEqual(syncPatch(hit({ latest: 20 }), comic({ latest: 15 }), null), {})
})

test('site reading position moves current forward and carries read_url', () => {
  assert.deepEqual(
    syncPatch(hit(), comic({ current: 12, currentUrl: CH12, latest: 12 }), null),
    { latest: 12, current: 12, read_url: CH12 }
  )
})

test('progress never moves backwards', () => {
  const back = comic({ current: 5, currentUrl: 'https://nettruyen.gg/truyen-tranh/x/chuong-5' })
  assert.deepEqual(syncPatch(hit(), back, null), {})
  const p = syncPatch(hit({ latest: 20 }), comic({ current: 5, latest: 25, currentUrl: CH12 }), null)
  assert.equal('current' in p, false)
  assert.equal('read_url' in p, false)
  assert.deepEqual(p, { latest: 25 }) // only the newest-chapter bump
})

test('completed items are never touched', () => {
  const done = hit({ status: 'completed', current: 3, latest: 3, cover_url: null })
  assert.deepEqual(
    syncPatch(done, comic({ current: 50, currentUrl: CH12, latest: 90, cover: 'c.jpg' }), 'data:x'),
    {}
  )
})

test('read_url is backfilled when missing, and never replaced while progress stays', () => {
  assert.deepEqual(
    syncPatch(hit({ read_url: null }), comic({ current: 10, currentUrl: CH12 }), null),
    { read_url: CH12 }
  )
  const kept = syncPatch(hit(), comic({ current: 10, currentUrl: CH12 }), null)
  assert.deepEqual(kept, {})
})

test('cover is filled once, preferring the downloaded data URL', () => {
  assert.deepEqual(
    syncPatch(hit({ cover_url: null }), comic({ cover: 'https://cdn.test/c.jpg' }), 'data:image/jpeg;base64,BBB'),
    { cover_url: 'data:image/jpeg;base64,BBB' }
  )
  assert.deepEqual(
    syncPatch(hit({ cover_url: null }), comic({ cover: 'https://cdn.test/c.jpg' }), undefined),
    { cover_url: 'https://cdn.test/c.jpg' }
  )
  assert.deepEqual(syncPatch(hit(), comic({ cover: 'https://cdn.test/c.jpg' }), 'data:x'), {})
})

test('decimal chapters', () => {
  assert.deepEqual(
    syncPatch(
      hit({ current: 12.5, latest: 12.5, read_url: 'https://nettruyen.gg/x/chuong-12-5' }),
      comic({ current: 13.5, latest: 13.5, currentUrl: CH12 }),
      null
    ),
    { latest: 13.5, current: 13.5, read_url: CH12 }
  )
  // 12.5 vs 12.5 — no move
  assert.deepEqual(
    syncPatch(hit({ current: 12.5, latest: 12.5 }), comic({ current: 12.5, latest: 12.5 }), null),
    {}
  )
})

test('forward move without a currentUrl still updates current only', () => {
  assert.deepEqual(
    syncPatch(hit({ read_url: null }), comic({ current: 12, currentUrl: null, latest: 12 }), null),
    { latest: 12, current: 12 }
  )
})
