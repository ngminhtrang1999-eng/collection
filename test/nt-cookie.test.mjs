import test from 'node:test'
import assert from 'node:assert/strict'
import { parsePastedCookie } from '../src/main/nt-cookie.ts'

const PAIRS = [
  ['XSRF-TOKEN', 'eyJ%3D%3D'],
  ['laravel_1_session', 'abc+/=='],
]
const PLAIN = 'XSRF-TOKEN=eyJ%3D%3D; laravel_1_session=abc+/=='
const URL_ = 'https://hinettruyen.com/Secure/ComicFollowed.aspx'

test('đọc được chuỗi cookie trơn và dòng Cookie', () => {
  for (const s of [PLAIN, `cookie: ${PLAIN}`, `Cookie:\n${PLAIN}`, `Cookie\n${PLAIN}`, ` "${PLAIN}" `])
    assert.deepEqual(parsePastedCookie(s), { pairs: PAIRS, host: null }, s)
})

test('đọc được cURL kiểu bash, cũ và mới', () => {
  for (const flag of [`-b '${PLAIN}'`, `-b $'${PLAIN}'`, `-H 'cookie: ${PLAIN}'`])
    assert.deepEqual(
      parsePastedCookie(`curl '${URL_}' \\\n  -H 'accept: text/html;q=0.9' \\\n  ${flag} \\\n  -H 'user-agent: x'`),
      { pairs: PAIRS, host: 'hinettruyen.com' },
      flag
    )
})

test('đọc được cURL kiểu cmd có dấu ^', () => {
  const v = PLAIN.replaceAll('%', '^%^')
  const s = `curl ^"${URL_}^" ^\r\n  -H ^"sec-ch-ua: ^\\^"Edge^\\^";v=^\\^"159^\\^"^" ^\r\n  -b ^"${v}^" ^\r\n  -H ^"user-agent: x^"`
  assert.deepEqual(parsePastedCookie(s), { pairs: PAIRS, host: 'hinettruyen.com' })
})

test('đọc được kiểu PowerShell', () => {
  const s = `$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
${PAIRS.map(([n, v]) => `$session.Cookies.Add((New-Object System.Net.Cookie("${n}", "${v}", "/", "hinettruyen.com")))`).join('\n')}
Invoke-WebRequest -UseBasicParsing -Uri "${URL_}"`
  assert.deepEqual(parsePastedCookie(s), { pairs: PAIRS, host: 'hinettruyen.com' })
})

test('cURL của trang khác hoặc không có cookie thì nhận ra được', () => {
  assert.equal(parsePastedCookie(`curl 'https://example.com/a' -b 'x=1'`).host, 'example.com')
  assert.equal(parsePastedCookie(`curl 'http://localhost:8099/a' -b 'x=1'`).host, 'localhost:8099')
  assert.deepEqual(parsePastedCookie(`curl '${URL_}?page=1' -H 'accept: a;q=0.9'`).pairs, [])
  assert.deepEqual(parsePastedCookie('khong phai cookie').pairs, [])
})
