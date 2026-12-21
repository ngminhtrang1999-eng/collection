import test from 'node:test'
import assert from 'node:assert/strict'
import * as cheerio from 'cheerio'
import {
  CHAPTER_RE,
  chapterNumFromUrl,
  chapterNumberFromText,
  cleanTitle,
  classifyLanding,
  lastPageUrl,
  latestFromAnchors,
  movedUrlFor,
  seriesUrlFromGeneric,
  sameSite
} from '../src/main/parse.ts'

test('chapter regex ignores keywords embedded in words', () => {
  assert.equal(CHAPTER_RE.test('Step 3000'), false)
  assert.equal(CHAPTER_RE.test('Search 5000'), false)
  assert.equal(CHAPTER_RE.test('Watch 2024'), false)
  assert.equal(CHAPTER_RE.test('Chapter 12'), true)
  assert.equal(CHAPTER_RE.test('Chương 1234'), true)
  assert.equal(CHAPTER_RE.test('Chap 12.5'), true)
  assert.equal(CHAPTER_RE.test('Ch.7'), true)
  assert.equal(CHAPTER_RE.test('Tập 9'), true)
  assert.equal(CHAPTER_RE.test('Ep 12'), true)
})

test('chapter numbers: decoys, commas and dots', () => {
  assert.equal(chapterNumberFromText('Step 3000'), null)
  assert.equal(chapterNumberFromText('Search 5000'), null)
  assert.equal(chapterNumberFromText('Watch 2024'), null)
  assert.equal(chapterNumberFromText('Chapter 12'), 12)
  assert.equal(chapterNumberFromText('Chương 1234'), 1234)
  assert.equal(chapterNumberFromText('Chap 12.5'), 12.5)
  assert.equal(chapterNumberFromText('Ch.7'), 7)
  assert.equal(chapterNumberFromText('Tập 9'), 9)
  assert.equal(chapterNumberFromText('Ep 12'), 12)
  assert.equal(chapterNumberFromText('Chapter 1,234'), 1234)
  assert.equal(chapterNumberFromText('Chap 12,5'), 12.5)
})

test('chapterNumFromUrl reads chapter links', () => {
  assert.equal(chapterNumFromUrl('https://site.test/truyen/one-piece/chapter-10'), 10)
  assert.equal(chapterNumFromUrl('https://site.test/truyen/one-piece/123'), 123)
  assert.equal(chapterNumFromUrl('https://site.test/truyen/solo-leveling-2'), 0)
})

test('latestFromAnchors uses bounded slug links, same site only, never body text', () => {
  const seriesUrl = 'https://truyen.example.com/truyen-tranh/one-piece'
  const html = `
    <body>
      Chapter 9999 in body text must be ignored
      <a href="/truyen-tranh/one-piece/chapter-5">Chapter 5</a>
      <a href="/truyen-tranh/one-piece-chap-7">Chapter 7</a>
      <a href="https://truyen.example.com/truyen-tranh/one-piece-123-chap-9.html"></a>
      <a href="/truyen-tranh/one-piece-party/chapter-999">Chapter 999</a>
      <a href="https://other.example.com/truyen-tranh/one-piece/chapter-1000">Chapter 1000</a>
    </body>`
  const $ = cheerio.load(html)
  assert.equal(latestFromAnchors($, seriesUrl), 9)
})

test('latestFromAnchors fallback groups by parent path and ignores recommended list', () => {
  const seriesUrl = 'https://site.example/read/series'
  const html = `
    <a href="/truyen/current/chapter-9">Chapter 9</a>
    <a href="/truyen/current/chapter-10">Chapter 10</a>
    <a href="/truyen/current/chapter-11">Chapter 11</a>
    <a href="/truyen/current/chapter-12">Chapter 12</a>
    <a href="/truyen/recommended/chapter-999">Chapter 999</a>
    <a href="/truyen/recommended/chapter-998">Chapter 998</a>
    <a href="/truyen/other/chapter-997">Recommended Chapter 997</a>`
  const $ = cheerio.load(html)
  assert.equal(latestFromAnchors($, seriesUrl), 12)
})

test('latestFromAnchors returns null when nothing is found', () => {
  const seriesUrl = 'https://site.example/series'
  assert.equal(latestFromAnchors(cheerio.load('<body>Chapter 100</body>'), seriesUrl), null)
  assert.equal(
    latestFromAnchors(cheerio.load('<a href="/series">Home</a>'), seriesUrl),
    null
  )
})

test('latestFromAnchors fallback returns null for tied or single-link groups', () => {
  const seriesUrl = 'https://site.example/read/series'
  const tied = cheerio.load(`
    <a href="/truyen/a/chapter-1">Chapter 1</a>
    <a href="/truyen/a/chapter-2">Chapter 2</a>
    <a href="/truyen/b/chapter-9">Chapter 9</a>
    <a href="/truyen/b/chapter-10">Chapter 10</a>`)
  assert.equal(latestFromAnchors(tied, seriesUrl), null)

  const single = cheerio.load('<a href="/truyen/a/chapter-99">Chapter 99</a>')
  assert.equal(latestFromAnchors(single, seriesUrl), null)
})

test('cleanTitle keeps hyphenated titles and strips only real separators/chapter suffix', () => {
  assert.equal(cleanTitle('Spider-Man'), 'Spider-Man')
  assert.equal(cleanTitle('Kaguya-sama: Love Is War'), 'Kaguya-sama: Love Is War')
  assert.equal(cleanTitle('Solo Leveling - NetTruyen'), 'Solo Leveling')
  assert.equal(cleanTitle('Truyện X Chương 12'), 'Truyện X')
  assert.equal(cleanTitle('Something – Site'), 'Something')
  assert.equal(cleanTitle('Something | Site'), 'Something')
  assert.equal(cleanTitle('Something » Site'), 'Something')
  assert.equal(cleanTitle('Something Chap 7'), 'Something')
})

test('seriesUrlFromGeneric drops only chapter-like last segments', () => {
  const s = (u) => seriesUrlFromGeneric(new URL(u))
  assert.equal(
    s('https://site.test/truyen-tranh/one-piece/chapter-10'),
    'https://site.test/truyen-tranh/one-piece'
  )
  assert.equal(
    s('https://site.test/truyen-tranh/one-piece'),
    'https://site.test/truyen-tranh/one-piece'
  )
  assert.equal(
    s('https://site.test/truyen/solo-leveling-2'),
    'https://site.test/truyen/solo-leveling-2'
  )
  assert.equal(
    s('https://site.test/truyen/solo-leveling/123'),
    'https://site.test/truyen/solo-leveling'
  )
  assert.equal(
    s('https://site.test/truyen/one-piece/chapter_12'),
    'https://site.test/truyen/one-piece'
  )
})

test('sameSite ignores case, leading www, protocol and default ports', () => {
  assert.equal(sameSite('https://www.Example.com/a', 'http://example.com:80/b'), true)
  assert.equal(sameSite('https://example.com:443/a', 'http://example.com/b'), true)
  assert.equal(sameSite('https://example.com/a', 'https://other.com/a'), false)
  assert.equal(sameSite('https://example.com:8443/a', 'https://example.com/a'), false)
})

test('classifyLanding detects moved, gone and ok', () => {
  assert.equal(classifyLanding('https://site.test/series', 'https://other.test/series'), 'moved')
  assert.equal(classifyLanding('https://site.test/series', 'https://site.test/'), 'gone')
  assert.equal(classifyLanding('https://site.test/', 'https://site.test/'), 'ok')
  assert.equal(classifyLanding('https://site.test/series', 'https://site.test/home'), 'ok')
})

test('movedUrlFor keeps the old path and query on the moved origin', () => {
  assert.equal(
    movedUrlFor('https://old.test/truyen/series-b?page=2', 'https://new.test/truyen/series-a'),
    'https://new.test/truyen/series-b?page=2'
  )
  assert.equal(
    movedUrlFor('https://old.test/truyen/series-b?page=2', 'https://new.test/'),
    'https://new.test/truyen/series-b?page=2'
  )
})

test('chapter_12 underscore is accepted as a chapter separator', () => {
  assert.equal(chapterNumFromUrl('https://site.test/truyen/one-piece/chapter_12'), 12)
  assert.equal(
    seriesUrlFromGeneric(new URL('https://site.test/truyen/one-piece/chapter_12')),
    'https://site.test/truyen/one-piece'
  )
})

test('lastPageUrl finds highest page number', () => {
  const $ = cheerio.load(`
    <a href="?page=2">2</a>
    <a href="?page=5">5</a>
    <a href="?page=3">3</a>`)
  assert.equal(
    lastPageUrl($, 'https://site.test/series'),
    'https://site.test/series?page=5'
  )
})
