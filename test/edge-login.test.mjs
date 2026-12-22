import test from 'node:test'
import assert from 'node:assert/strict'
import { cookiesFor, findEdge, needsRealBrowser } from '../src/main/edge-login.ts'

test('chỉ trang đăng nhập Google mới phải mở bằng Edge', () => {
  assert.equal(needsRealBrowser('https://accounts.google.com/o/oauth2/auth?x=1'), true)
  for (const url of [
    'https://hinettruyen.com/Secure/Login.aspx',
    'https://accounts.google.com.evil.example/',
    'https://evil.example/?u=accounts.google.com',
    'khong phai url'
  ])
    assert.equal(needsRealBrowser(url), false, url)
})

test('chỉ lấy cookie của NetTruyen, không lấy cookie Google hay tên miền na ná', () => {
  const c = (domain) => ({ name: domain, value: 'x', domain })
  const all = ['hinettruyen.com', '.hinettruyen.com', '.google.com', 'www.hinettruyen.com', '.xhinettruyen.com', '.com.vn']
  assert.deepEqual(
    cookiesFor(all.map(c), 'https://hinettruyen.com').map((x) => x.domain),
    ['hinettruyen.com', '.hinettruyen.com']
  )
})

test('máy không có Edge thì trả về null', () => {
  assert.equal(findEdge({}), null)
  assert.equal(findEdge({ ProgramFiles: 'Z:\\khong-co' }), null)
})
