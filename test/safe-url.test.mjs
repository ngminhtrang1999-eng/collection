import test from 'node:test'
import assert from 'node:assert/strict'
import { safeHttpUrl } from '../src/main/safe-url.ts'

test('http and https links pass and come back normalised', () => {
  assert.equal(safeHttpUrl('https://site.test/x'), 'https://site.test/x')
  assert.equal(safeHttpUrl('http://site.test/x?a=1&b=2'), 'http://site.test/x?a=1&b=2')
  assert.equal(safeHttpUrl('  https://site.test  '), 'https://site.test/')
  assert.equal(safeHttpUrl('HTTPS://Site.test/Chap-1'), 'https://site.test/Chap-1')
  assert.equal(safeHttpUrl('https://site.test/a%20b'), 'https://site.test/a%20b')
})

test('dangerous protocols are refused', () => {
  const bad = [
    'file:///C:/Windows/System32/calc.exe',
    'file://server/share/x.html',
    'javascript:alert(document.cookie)',
    'JaVaScRiPt:alert(1)',
    'ms-settings:privacy',
    'data:text/html,<script>alert(1)</script>',
    'blob:https://site.test/6c2a',
    'mailto:someone@example.com',
    'ftp://site.test/x',
    'vbscript:msgbox(1)',
    'powershell:-c "calc"',
    '\\\\server\\share\\x.exe'
  ]
  for (const url of bad) assert.equal(safeHttpUrl(url), null, url)
})

test('junk and missing input are refused', () => {
  for (const v of ['', '   ', '\n', '/chapter-1', 'site.test/x', 'https://', '#frag', '.']) {
    assert.equal(safeHttpUrl(v), null, JSON.stringify(v))
  }
  for (const v of [null, undefined, 42, true, {}, [], { url: 'https://site.test' }]) {
    assert.equal(safeHttpUrl(v), null)
  }
})
