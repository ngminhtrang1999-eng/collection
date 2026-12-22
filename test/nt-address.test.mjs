import test from 'node:test'
import assert from 'node:assert/strict'
import {
  initialNtHost,
  movedOrigin,
  moveProposal,
  ntOrigin,
  rebaseNtUrl
} from '../src/main/nt-address.ts'

const GG = 'https://nettruyen.gg'
const HI = 'https://hinettruyen.com'
const addr = (over = {}) => ({ current: HI, past: [], detected: null, ...over })
const comic = (host, over = {}) => ({
  source_url: `${host}/truyen-tranh/a`,
  read_url: `${host}/truyen-tranh/a/chuong-1`,
  adapter: 'nettruyen',
  ...over
})

test('địa chỉ nhập tay được chuẩn hoá, địa chỉ hỏng bị từ chối', () => {
  assert.equal(ntOrigin(' NetTruyen.example/abc '), 'https://nettruyen.example')
  assert.equal(ntOrigin('http://nettruyen.example'), 'https://nettruyen.example')
  assert.equal(ntOrigin('http://localhost:8099/x'), 'http://localhost:8099')
  for (const bad of ['', 'abc', 'ftp://a.com', 'javascript:alert(1)', 'a b.com', 'https://u:p@a.com'])
    assert.equal(ntOrigin(bad), null, bad)
})

test('chỉ coi là chuyển địa chỉ khi giữ nguyên đường dẫn hoặc về trang chủ', () => {
  const asked = `${GG}/Secure/ComicFollowed.aspx?page=1`
  assert.equal(movedOrigin(asked, `${HI}/Secure/ComicFollowed.aspx?page=1`), HI)
  assert.equal(movedOrigin(asked, `${HI}/`), HI)
  assert.equal(movedOrigin(asked, 'https://chan.example/warning.html'), null)
  assert.equal(movedOrigin(asked, 'https://www.nettruyen.gg/Secure/ComicFollowed.aspx'), null)
})

test('dữ liệu cũ bắt đầu ở nettruyen.gg và được hỏi chuyển ngay cả khi tên miền cũ bị chặn', () => {
  const items = [comic(GG), comic(GG), comic('https://khac.example', { adapter: null })]
  assert.equal(initialNtHost(items, false), GG)
  assert.equal(initialNtHost([], true), GG)
  assert.equal(initialNtHost([], false), HI)
  assert.deepEqual(moveProposal(addr({ current: GG }), items), { to: HI, count: 2 })
})

test('địa chỉ trang tự chuyển tới được ưu tiên; đã khớp thì không hỏi', () => {
  const x = 'https://moi.example'
  assert.deepEqual(moveProposal(addr({ detected: x }), [comic(HI)]), { to: x, count: 1 })
  assert.equal(moveProposal(addr({ detected: HI }), [comic(HI)]), null)
  assert.equal(moveProposal(addr(), []), null)
})

test('nhập file cũ còn nettruyen.gg thì hỏi đổi về địa chỉ đang dùng', () => {
  assert.deepEqual(moveProposal(addr(), [comic(GG), comic(HI)]), { to: HI, count: 1 })
})

test('chủ động quay lại tên miền cũ thì không hỏi vòng lại', () => {
  assert.equal(moveProposal(addr({ current: GG, past: ['hinettruyen.com'] }), [comic(GG)]), null)
})

test('máy kia đã đổi sang địa chỉ lạ: hỏi khi đa số truyện ở đó, bỏ qua một truyện lẻ', () => {
  const x = 'https://moi.example'
  assert.equal(moveProposal(addr(), [comic(x), comic(x), comic(HI)])?.to, x)
  assert.equal(moveProposal(addr(), [comic(x), comic(HI), comic(HI)]), null)
})

test('đổi tên miền giữ nguyên đường dẫn và không đụng trang khác', () => {
  const a = addr({ past: ['cu.example'] })
  assert.equal(rebaseNtUrl(`${GG}/a/chuong-1?x=1#y`, a), `${HI}/a/chuong-1?x=1#y`)
  assert.equal(rebaseNtUrl('https://www.cu.example/a', a), `${HI}/a`)
  assert.equal(rebaseNtUrl('https://khac.example/a', a), 'https://khac.example/a')
  assert.equal(rebaseNtUrl(null, a), null)
})
