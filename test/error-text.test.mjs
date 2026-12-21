import test from 'node:test'
import assert from 'node:assert/strict'
import { errorText } from '../src/shared/error-text.ts'

test('plain messages pass through untouched', () => {
  assert.equal(errorText(new Error('Không thể kết nối tới trang')), 'Không thể kết nối tới trang')
  assert.equal(errorText('Link không hợp lệ'), 'Link không hợp lệ')
  assert.equal(errorText('  Đã lưu  '), 'Đã lưu')
})

test('Error-invoking-remote-method and Error: wrappers are stripped', () => {
  assert.equal(
    errorText("Error invoking remote method 'gotoChapter': Error: Chưa có chương tiếp theo"),
    'Chưa có chương tiếp theo'
  )
  assert.equal(errorText('Error: boom'), 'boom')
  assert.equal(errorText("Error invoking remote method 'x': TypeError: inner"), 'inner')
  assert.equal(errorText(new TypeError('bad input')), 'bad input')
  // double wrapper (an Error whose message repeats it) still unwraps
  assert.equal(errorText('Error: Error: once more'), 'once more')
})

test('empty leftovers get the Vietnamese fallback', () => {
  assert.equal(errorText(''), 'Lỗi không xác định')
  assert.equal(errorText('   '), 'Lỗi không xác định')
  assert.equal(errorText('Error:'), 'Lỗi không xác định')
  assert.equal(errorText("Error invoking remote method 'x': "), 'Lỗi không xác định')
})

test('never returns a raw wrapper prefix', () => {
  const shown = errorText(new Error("Error invoking remote method 'update': Error: db is busy"))
  assert.ok(!shown.includes('Error invoking remote method'))
  assert.ok(!shown.startsWith('Error:'))
  assert.equal(shown, 'db is busy')
})
