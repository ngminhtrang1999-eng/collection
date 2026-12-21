import test from 'node:test'
import assert from 'node:assert/strict'
import { SourceError, isHostLevel, toSourceError } from '../src/main/source-error.ts'

test('toSourceError returns SourceError unchanged', () => {
  const e = new SourceError('moved', 'Trang đã chuyển sang new.test', 'https://new.test/x')
  assert.equal(toSourceError(e), e)
  assert.equal(e.reason, 'moved')
  assert.equal(e.movedTo, 'https://new.test/x')
})

test('toSourceError maps fetch/DNS/connection errors to unreachable', () => {
  const dns = new Error('fetch failed')
  dns.cause = Object.assign(new Error('getaddrinfo ENOTFOUND'), { code: 'ENOTFOUND' })
  assert.equal(toSourceError(dns).reason, 'unreachable')

  const refused = Object.assign(new Error('connect ECONNREFUSED'), { code: 'ECONNREFUSED' })
  assert.equal(toSourceError(refused).reason, 'unreachable')

  const chromium = Object.assign(new Error('net::ERR_NAME_NOT_RESOLVED'), {
    code: 'ERR_NAME_NOT_RESOLVED'
  })
  assert.equal(toSourceError(chromium).reason, 'unreachable')

  assert.equal(toSourceError(new Error('weird failure')).reason, 'unknown')
})

test('isHostLevel lists the host-level reasons', () => {
  for (const r of ['unreachable', 'timeout', 'blocked', 'moved', 'login']) {
    assert.equal(isHostLevel(r), true)
  }
  for (const r of ['offline', 'http', 'gone', 'no_data', 'no_count', 'unknown']) {
    assert.equal(isHostLevel(r), false)
  }
})

test('toSourceError maps TimeoutError to timeout', () => {
  const direct = Object.assign(new Error('timed out'), { name: 'TimeoutError' })
  const mapped = toSourceError(direct)
  assert.equal(mapped.reason, 'timeout')
  assert.equal(mapped.message, 'Hết thời gian chờ phản hồi')

  const wrapped = new Error('fetch failed')
  wrapped.cause = direct
  const mappedWrapped = toSourceError(wrapped)
  assert.equal(mappedWrapped.reason, 'timeout')
  assert.equal(mappedWrapped.message, 'Hết thời gian chờ phản hồi')
})
