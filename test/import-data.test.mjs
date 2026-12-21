import test from 'node:test'
import assert from 'node:assert/strict'
import { parseBackup } from '../src/main/import-data.ts'

const clean = {
  type: 'comic',
  title: 'One Piece',
  cover_url: null,
  source_url: null,
  read_url: null,
  anilist_id: null,
  adapter: null,
  status: 'watching',
  current: 0,
  latest: 0,
  total: null,
  current_label: null,
  note: null,
  muted: 0
}

const file = (version, items) => JSON.stringify({ app: 'collection', version, exported_at: 1, items })

test('bare array is accepted', () => {
  const r = parseBackup(JSON.stringify([{ type: 'comic', title: 'One Piece' }]))
  assert.equal(r.invalid, 0)
  assert.deepEqual(r.items, [{ ...clean, title: 'One Piece' }])
})

test('version 1 file (no muted, no timestamps) is accepted', () => {
  const v1 = {
    app: 'collection',
    version: 1,
    exported_at: 1700000000000,
    items: [
      {
        type: 'ln',
        title: '  Overlord  ',
        cover_url: 'https://cdn.test/o.jpg',
        source_url: ' https://novel.test/overlord ',
        read_url: 'https://novel.test/overlord/chapter-120',
        anilist_id: 108420,
        adapter: 'generic',
        status: 'completed',
        current: 120,
        latest: 140,
        total: 140,
        current_label: 'Chap 120',
        note: 'xong'
      }
    ]
  }
  const r = parseBackup(JSON.stringify(v1))
  assert.equal(r.invalid, 0)
  assert.deepEqual(r.items, [
    {
      ...clean,
      type: 'ln',
      title: 'Overlord',
      cover_url: 'https://cdn.test/o.jpg',
      source_url: 'https://novel.test/overlord',
      read_url: 'https://novel.test/overlord/chapter-120',
      anilist_id: 108420,
      adapter: 'generic',
      status: 'completed',
      current: 120,
      latest: 140,
      total: 140,
      current_label: 'Chap 120',
      note: 'xong'
    }
  ])
})

test('version 2 keeps muted and its own timestamps', () => {
  const r = parseBackup(
    file(2, [
      {
        type: 'movie',
        title: 'Arcane',
        status: 'paused',
        current: 2,
        latest: 9,
        total: 9,
        muted: 1,
        created_at: 111,
        updated_at: 222
      }
    ])
  )
  assert.deepEqual(r.items, [
    { ...clean, type: 'movie', title: 'Arcane', status: 'paused', current: 2, latest: 9, total: 9, muted: 1, created_at: 111, updated_at: 222 }
  ])
})

test('broken timestamps fall back to the import time (omitted), bad muted to 0', () => {
  const r = parseBackup(
    file(2, [{ type: 'movie', title: 'X', created_at: -5, updated_at: 'oops', muted: 7 }])
  )
  assert.equal('created_at' in r.items[0], false)
  assert.equal('updated_at' in r.items[0], false)
  assert.equal(r.items[0].muted, 0)
})

test('unknown fields, cookie leftovers and ids are dropped', () => {
  const r = parseBackup(
    file(2, [
      {
        ...clean,
        title: 'X',
        id: 99,
        last_checked: 5,
        check_error: 'lỗi cũ',
        check_reason: 'timeout',
        fail_count: 4,
        moved_to: 'https://elsewhere.test',
        last_ok: 7,
        nt_cookie: 'n_user=secret'
      }
    ])
  )
  assert.deepEqual(Object.keys(r.items[0]).sort(), Object.keys(clean).sort())
  assert.equal(r.items[0].check_error, undefined)
  assert.equal(r.items[0].moved_to, undefined)
})

test('entries without a known type or a title are counted as invalid', () => {
  const r = parseBackup(
    JSON.stringify([
      { type: 'comic', title: 'Good' },
      { type: 'game', title: 'Wrong type' },
      { title: 'No type' },
      { type: 'ln', title: '   ' },
      { type: 'ln' },
      null,
      'nope',
      [1, 2],
      42
    ])
  )
  assert.equal(r.items.length, 1)
  assert.equal(r.invalid, 8)
  assert.equal(r.items[0].title, 'Good')
})

test('numbers must be finite and >= 0, otherwise 0 (total: null)', () => {
  const r = parseBackup(
    file(2, [
      {
        type: 'comic',
        title: 'X',
        current: -3,
        latest: 'NaN',
        total: -1,
        anilist_id: 1.5
      },
      { type: 'comic', title: 'Y', current: 12.5, latest: 0, total: null, anilist_id: 'abc' },
      { type: 'comic', title: 'Z', current: null, latest: true, total: '30', anilist_id: 42 }
    ])
  )
  const [x, y, z] = r.items
  assert.deepEqual([x.current, x.latest, x.total, x.anilist_id], [0, 0, null, null])
  assert.deepEqual([y.current, y.latest, y.total, y.anilist_id], [12.5, 0, null, null])
  assert.deepEqual([z.current, z.latest, z.total, z.anilist_id], [0, 0, null, 42])
  assert.equal(r.invalid, 0)
})

test('only http(s) links survive; covers may also be inlined data:image', () => {
  const r = parseBackup(
    file(2, [
      {
        type: 'comic',
        title: 'X',
        source_url: 'file:///etc/passwd',
        read_url: 'javascript:alert(1)',
        cover_url: 'ms-settings:privacy'
      },
      {
        type: 'comic',
        title: 'Y',
        source_url: 'https://site.test/series',
        read_url: 'http://site.test/chap-1',
        cover_url: ' data:image/jpeg;base64,/9j/4AAQ '
      },
      { type: 'comic', title: 'Z', source_url: 'site.test/x', cover_url: 'data:text/html,<b>' }
    ])
  )
  assert.deepEqual(
    [r.items[0].source_url, r.items[0].read_url, r.items[0].cover_url],
    [null, null, null]
  )
  assert.deepEqual(
    [r.items[1].source_url, r.items[1].read_url, r.items[1].cover_url],
    ['https://site.test/series', 'http://site.test/chap-1', 'data:image/jpeg;base64,/9j/4AAQ']
  )
  assert.deepEqual([r.items[2].source_url, r.items[2].cover_url], [null, null])
})

test('unknown status becomes watching', () => {
  const r = parseBackup(
    file(2, [
      { type: 'comic', title: 'A', status: 'sleeping' },
      { type: 'comic', title: 'B', status: 'plan' },
      { type: 'comic', title: 'C', status: 3 }
    ])
  )
  assert.deepEqual(r.items.map((i) => i.status), ['watching', 'plan', 'watching'])
})

test('broken JSON and wrong shapes throw with a Vietnamese message', () => {
  assert.throws(() => parseBackup('{"items": ['), /File backup/)
  assert.throws(() => parseBackup('not json at all'), /File backup không phải JSON hợp lệ/)
  assert.throws(() => parseBackup(''), /File backup/)
  assert.throws(() => parseBackup('"a string"'), /File backup không đúng định dạng/)
  assert.throws(() => parseBackup('null'), /File backup không đúng định dạng/)
  assert.throws(() => parseBackup('42'), /File backup không đúng định dạng/)
  assert.throws(() => parseBackup('{"app":"collection"}'), /File backup/)
  assert.throws(() => parseBackup(file(3, [])), /File backup không đúng phiên bản/)
  assert.throws(() => parseBackup(file(2, {})), /File backup/)
})

test('an empty file is valid and yields nothing', () => {
  assert.deepEqual(parseBackup('[]'), { items: [], invalid: 0 })
  assert.deepEqual(parseBackup(file(2, [])), { items: [], invalid: 0 })
})
