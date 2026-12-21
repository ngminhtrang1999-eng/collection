import test from 'node:test'
import assert from 'node:assert/strict'
import { chapterNumFromUrl, nextProgress } from '../src/shared/progress.ts'

test('nextProgress moves one whole chapter forward', () => {
  assert.equal(nextProgress(10, 12), 11)
  assert.equal(nextProgress(0, 1), 1)
  assert.equal(nextProgress(11, 12), 12)
})

test('nextProgress never passes latest', () => {
  assert.equal(nextProgress(12, 12), 12)
  assert.equal(nextProgress(11, 12), 12)
  assert.equal(nextProgress(12, 5), 5) // formula, even if the button would be hidden
})

test('nextProgress handles decimal chapters', () => {
  assert.equal(nextProgress(12.5, 20), 13) // floor first, then +1
  assert.equal(nextProgress(12.5, 13), 13) // capped exactly
  assert.equal(nextProgress(12.9, 13.5), 13)
  assert.equal(nextProgress(0.5, 2), 1)
})

test('chapterNumFromUrl finds the chapter inside a link', () => {
  assert.equal(chapterNumFromUrl('https://nettruyen.gg/truyen-tranh/one-piece/chuong-100'), 100)
  assert.equal(chapterNumFromUrl('https://site.test/naruto/chapter-12.5'), 12.5)
  assert.equal(chapterNumFromUrl('https://site.test/naruto/chapter-12-5'), 12)
  assert.equal(chapterNumFromUrl('https://site.test/phim/tap-9'), 9)
  assert.equal(chapterNumFromUrl('https://site.test/x/episode-3.html'), 3)
  assert.equal(chapterNumFromUrl('https://site.test/one-piece/chap_7'), 7)
  assert.equal(chapterNumFromUrl('https://site.test/truyen/solo/ch%C6%B0%C6%A1ng-12'), 12)
  assert.equal(chapterNumFromUrl('https://site.test/truyen/one-piece/123'), 123)
  assert.equal(chapterNumFromUrl('https://site.test/truyen/one-piece/123.html'), 123)
  assert.equal(chapterNumFromUrl('https://site.test/a/Ch.7'), 7)
  assert.equal(chapterNumFromUrl('https://site.test/a/chap-12,5'), 12.5)
  assert.equal(chapterNumFromUrl('https://site.test/a/chapter-1,234'), 1234)
})

test('chapterNumFromUrl ignores numbers that are not chapters', () => {
  assert.equal(chapterNumFromUrl('https://site.test/truyen/solo-leveling-2'), 0)
  assert.equal(chapterNumFromUrl('https://site.test/search-5000'), 0)
  assert.equal(chapterNumFromUrl('https://site.test/step-3'), 0)
  assert.equal(chapterNumFromUrl('https://site.test/truyen/one-piece'), 0)
  assert.equal(chapterNumFromUrl(''), 0)
  assert.equal(chapterNumFromUrl('no url here 42'), 0)
})
