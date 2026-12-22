import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import {
  clockSkewTooLarge,
  mergeCollections,
  mergeItem,
  nextProgressRev
} from '../src/main/sync-merge.ts'

const vectors = JSON.parse(
  readFileSync(new URL('../shared-tests/sync-vectors.json', import.meta.url), 'utf8')
)

for (const c of vectors.cases) {
  test(`vector chung: ${c.name}`, () => {
    if (c.kind === 'item') {
      const actual = mergeItem(c.local, c.remote, c.local_is_pc)
      assert.deepEqual(actual, c.expected)
      // Đảo bên thì cờ PC cũng đảo; kết quả phải y hệt.
      assert.deepEqual(mergeItem(c.remote, c.local, !c.local_is_pc), c.expected)
      // Gộp kết quả với chính nó hoặc gộp lại với bên kia lần nữa đều bất biến.
      assert.deepEqual(mergeItem(actual, actual, c.local_is_pc), c.expected)
      assert.deepEqual(mergeItem(actual, actual, true), c.expected)
      assert.deepEqual(mergeItem(actual, actual, false), c.expected)
      assert.deepEqual(mergeItem(actual, c.remote, c.local_is_pc), c.expected)
    } else {
      const actual = mergeCollections(c.local, c.remote, c.local_is_pc)
      assert.deepEqual(actual.items, c.expected)
      assert.equal(actual.new_deletions, c.expected_new_deletions)

      const reversed = mergeCollections(c.remote, c.local, !c.local_is_pc)
      assert.deepEqual(reversed.items, c.expected)

      const again = mergeCollections(actual.items, c.remote, c.local_is_pc)
      assert.deepEqual(again.items, c.expected)
      assert.equal(again.new_deletions, 0)
      assert.deepEqual(mergeCollections(actual.items, actual.items, c.local_is_pc).items, c.expected)
    }
  })
}

test('lệch đồng hồ quá 5 phút mới dừng; đúng 5 phút vẫn được', () => {
  const pc = 1_800_000_000_000
  assert.equal(clockSkewTooLarge(pc + 300_000, pc), false)
  assert.equal(clockSkewTooLarge(pc - 300_000, pc), false)
  assert.equal(clockSkewTooLarge(pc + 300_001, pc), true)
  assert.equal(clockSkewTooLarge(pc, pc + 300_001), true)
})

test('đọc nhiều lần ở một máy không đè tiến độ xa hơn ở máy kia', () => {
  const base = {
    sync_id: 'a', type: 'comic', title: 'T', source_url: 'https://x.test/t', read_url: null,
    anilist_id: null, adapter: null, status: 'watching', current: 10, current_label: null,
    latest: 40, total: null, note: null, muted: 0, created_at: 1, updated_at: 1,
    progress_rev: 0, meta_at: 1, deleted_at: null
  }
  const change = (item, to) => ({
    ...item, current: to, progress_rev: nextProgressRev(item.progress_rev, item.current, to)
  })
  const phone = [11, 12, 13].reduce(change, base)
  const pc = change(base, 30)
  assert.equal(mergeItem(phone, pc, false).current, 30)
  assert.equal(mergeItem(pc, phone, true).current, 30)
  // chủ động hạ chương thì vẫn thắng
  assert.equal(mergeItem(change(pc, 5), phone, true).current, 5)
})
