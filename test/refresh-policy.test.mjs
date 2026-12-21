import test from 'node:test'
import assert from 'node:assert/strict'
import { HostBreaker, failurePatch, successPatch } from '../src/main/refresh-policy.ts'
import { SourceError } from '../src/main/source-error.ts'

const NOW = 1700000000000

function baseItem() {
  return {
    id: 1,
    type: 'comic',
    title: 'Test',
    cover_url: null,
    source_url: 'https://site.test/series',
    read_url: null,
    anilist_id: null,
    adapter: 'generic',
    status: 'watching',
    current: 1,
    current_label: null,
    latest: 10,
    total: null,
    note: null,
    muted: 0,
    created_at: 1,
    updated_at: 1,
    last_checked: null,
    check_error: 'Cũ',
    check_reason: 'unreachable',
    moved_to: 'https://old.test/x',
    fail_count: 3,
    last_ok: 123
  }
}

test('successPatch sets latest/check timestamps and clears failures', () => {
  assert.deepEqual(successPatch(baseItem(), 12, NOW), {
    latest: 12,
    last_checked: NOW,
    last_ok: NOW,
    check_error: null,
    check_reason: null,
    moved_to: null,
    fail_count: 0
  })
})

test('failurePatch records failure fields and increments fail_count', () => {
  const moved = new SourceError('moved', 'Trang đã chuyển sang new.test', 'https://new.test/x')
  assert.deepEqual(failurePatch(baseItem(), moved, NOW), {
    last_checked: NOW,
    check_error: moved.message,
    check_reason: 'moved',
    moved_to: 'https://new.test/x',
    fail_count: 4
  })

  const unreachable = new SourceError('unreachable', 'Không thể kết nối tới trang')
  assert.deepEqual(failurePatch(baseItem(), unreachable, NOW), {
    last_checked: NOW,
    check_error: unreachable.message,
    check_reason: 'unreachable',
    moved_to: null,
    fail_count: 4
  })
})

test('failurePatch no_count only updates last_checked', () => {
  const noCount = new SourceError('no_count', 'AniList không có tổng số chương')
  assert.deepEqual(failurePatch(baseItem(), noCount, NOW), { last_checked: NOW })
})

test('HostBreaker opens after 2 host-level failures and resets on success', () => {
  const breaker = new HostBreaker()
  const host = 'site.test'
  const err = new SourceError('unreachable', 'Không thể kết nối tới trang')
  breaker.recordFailure(host, err)
  assert.equal(breaker.failureFor(host), null)
  assert.equal(breaker.isOpen(host), false)
  breaker.recordFailure(host, err)
  assert.equal(breaker.isOpen(host), true)
  assert.equal(breaker.failureFor(host)?.reason, 'unreachable')
  breaker.recordSuccess(host)
  assert.equal(breaker.isOpen(host), false)
  assert.equal(breaker.failureFor(host), null)
})

test('HostBreaker opens on first login failure and keeps movedTo', () => {
  const breaker = new HostBreaker()
  const host = 'nettruyen.gg'
  breaker.recordFailure(host, new SourceError('login', 'Phiên đăng nhập đã hết hạn'))
  assert.equal(breaker.isOpen(host), true)
  assert.equal(breaker.failureFor(host)?.reason, 'login')

  const movedBreaker = new HostBreaker()
  const moved = new SourceError('moved', 'Trang đã chuyển sang new.test', 'https://new.test/x')
  movedBreaker.recordFailure('old.test', moved)
  movedBreaker.recordFailure('old.test', moved)
  assert.equal(movedBreaker.failureFor('old.test')?.movedTo, 'https://new.test/x')
})

test('HostBreaker ignores non-host-level failures and separates hosts', () => {
  const breaker = new HostBreaker()
  breaker.recordFailure('a.test', new SourceError('http', 'HTTP 500'))
  breaker.recordFailure('a.test', new SourceError('gone', 'Trang không còn tồn tại'))
  breaker.recordFailure('a.test', new SourceError('no_data', 'Không tìm thấy chương nào'))
  assert.equal(breaker.isOpen('a.test'), false)

  const err = new SourceError('timeout', 'Hết thời gian chờ phản hồi')
  breaker.recordFailure('a.test', err)
  breaker.recordFailure('b.test', err)
  breaker.recordFailure('a.test', err)
  assert.equal(breaker.isOpen('a.test'), true)
  assert.equal(breaker.isOpen('b.test'), false)
})
