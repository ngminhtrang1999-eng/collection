import test from 'node:test'
import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import {
  coverFileName,
  coverRef,
  fileFromCoverRef,
  parseDataImage
} from '../src/main/cover-name.ts'

const b64 = (bytes) => Buffer.from(bytes).toString('base64')
const dataUrl = (mime, body) => `data:${mime};base64,${b64(body)}`
const BYTES = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]
const HEX32 = '0123456789abcdef0123456789abcdef'

test('parseDataImage accepts the five web image formats', () => {
  for (const [mime, ext] of [
    ['image/jpeg', 'jpg'],
    ['image/png', 'png'],
    ['image/webp', 'webp'],
    ['image/gif', 'gif'],
    ['image/avif', 'avif']
  ]) {
    const r = parseDataImage(dataUrl(mime, BYTES))
    assert.ok(r, mime)
    assert.equal(r.mime, mime)
    assert.deepEqual([...r.bytes], BYTES)
    assert.ok(coverFileName(r.mime, r.bytes).endsWith(`.${ext}`), mime)
  }
})

test('data URL prefix is case-insensitive, surrounding space is tolerated', () => {
  const r = parseDataImage(`  DATA:IMAGE/PNG;Base64,${b64(BYTES)} `)
  assert.equal(r.mime, 'image/png')
  assert.deepEqual([...r.bytes], BYTES)
})

test('parseDataImage refuses SVG and every non-image data URL', () => {
  const svg = dataUrl('image/svg+xml', '<svg><script>alert(1)</script></svg>')
  assert.equal(parseDataImage(svg), null)
  assert.equal(parseDataImage('data:image/vnd.microsoft.icon;base64,AAAA'), null)
  assert.equal(parseDataImage('data:text/html;base64,PGI+'), null)
  assert.equal(parseDataImage('data:;base64,AAAA'), null)
})

test('broken or empty base64 payloads are refused', () => {
  for (const v of [
    'data:image/png;base64,', // empty
    'data:image/png;base64,' + b64([]), // still empty
    'data:image/png;base64,!!!!not base64!!!!',
    'data:image/png;base64,R0l GOM', // space inside the payload
    'data:image/png;base64,YY=', // length not a multiple of 4
    'data:image/png;base64,YQ==="', // too much padding
    'data:image/png;charset=utf8,iVBORw0K', // not base64
    'data:image/png;base64;foo,iVBORw0K', // extra parameter after base64
    'data:image/png,iVBORw0K', // missing ;base64
    'iVBORw0KGgo=', // not a data URL at all
    'https://cdn.test/cover.jpg',
    `cover://img/${HEX32}.jpg`
  ]) {
    assert.equal(parseDataImage(v), null, JSON.stringify(v))
  }
  for (const v of [null, undefined, 42, true, {}, []]) {
    assert.equal(parseDataImage(v), null)
  }
})

test('images above the 10 MiB limit are refused, at the limit still pass', () => {
  const over = Buffer.alloc(10 * 1024 * 1024 + 1).toString('base64')
  assert.equal(parseDataImage(`data:image/png;base64,${over}`), null)
  const max = Buffer.alloc(10 * 1024 * 1024).toString('base64')
  const r = parseDataImage(`data:image/png;base64,${max}`)
  assert.equal(r.bytes.length, 10 * 1024 * 1024)
})

test('coverFileName is the sha256 prefix of the bytes plus the format extension', () => {
  const bytes = Buffer.from(BYTES)
  const name = coverFileName('image/png', bytes)
  assert.match(name, /^[0-9a-f]{32}\.png$/)
  assert.equal(name.slice(0, 32), createHash('sha256').update(bytes).digest('hex').slice(0, 32))
  assert.equal(coverFileName('image/png', bytes), name) // deterministic
  assert.notEqual(coverFileName('image/jpeg', Buffer.from([1, 2, 3])), name)
  // same bytes in another format → another file
  assert.notEqual(coverFileName('image/gif', bytes), name)
})

test('fileFromCoverRef only takes the exact reference shape', () => {
  const file = `${HEX32}.jpg`
  assert.equal(fileFromCoverRef(coverRef(file)), file)
  for (const ext of ['jpg', 'png', 'webp', 'gif', 'avif']) {
    assert.equal(fileFromCoverRef(`cover://img/${HEX32}.${ext}`), `${HEX32}.${ext}`)
  }
})

test('fileFromCoverRef refuses traversal, wrong hosts and anything not exact', () => {
  const file = `${HEX32}.jpg`
  const bad = [
    '',
    '   ',
    null,
    undefined,
    42,
    {},
    [],
    `cover://img/ ../${file}`, // traversal attempts (whitespace or not)
    `cover://img/../${file}`,
    'cover://img/%2e%2e/secret.jpg',
    'cover://img/..%2f..%2fwindows/win.ini',
    `cover://img/${file}/../../collection.db`,
    'cover://img/C:\\Windows\\calc.exe',
    'cover://img//etc/passwd',
    ` cover://img/${file}`, // no trim — exact or nothing
    `cover://img/${file} `,
    `cover://img/${file}?v=2`, // no query, no fragment, no trailing slash
    `cover://img/${file}#x`,
    `cover://img/${file}/`,
    'https://evil.test/img/0123456789abcdef0123456789abcdef.jpg', // wrong scheme/host
    `https://evil.test/${file}`,
    'file:///C:/Users/x/collection.db',
    'data:image/png;base64,iVBORw0K',
    'cover://evil/0123456789abcdef0123456789abcdef.jpg', // host must be img
    'cover:///0123456789abcdef0123456789abcdef.jpg',
    'cover:img/0123456789abcdef0123456789abcdef.jpg',
    `cover://img/${HEX32.toUpperCase()}.jpg`, // uppercase hex is not ours
    `cover://img/${HEX32}.JPG`, // uppercase extension either
    `cover://img/${'0'.repeat(31)}.jpg`, // hash too short / too long
    `cover://img/${'0'.repeat(33)}.jpg`,
    `cover://img/${HEX32}.svg`, // no extension outside the five
    `cover://img/${HEX32}.exe`,
    `cover://img/${HEX32}` // no extension
  ]
  for (const v of bad) assert.equal(fileFromCoverRef(v), null, JSON.stringify(v))
})

test('round trip: bytes → data URL → file name → reference → file name', () => {
  const bytes = Buffer.from([1, 2, 3, 250, 251, 252])
  const parsed = parseDataImage(dataUrl('image/jpeg', bytes))
  const name = coverFileName(parsed.mime, parsed.bytes)
  assert.equal(fileFromCoverRef(coverRef(name)), name)
  assert.match(name, /^[0-9a-f]{32}\.jpg$/)
})
