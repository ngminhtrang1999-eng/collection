import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { encryptFrame, decryptFrame, validateEnvelope } from '../src/main/sync-protocol.ts'

const vector = JSON.parse(
  readFileSync(new URL('../shared-tests/sync-protocol-vector.json', import.meta.url), 'utf8')
)

test('Node và Kotlin dùng chung vector: khung cố định mã hoá đúng từng byte và giải mã lại đúng', () => {
  const key = Buffer.from(vector.key_hex, 'hex')
  const nonce = Buffer.from(vector.nonce_hex, 'hex')
  const frame = encryptFrame(
    key,
    nonce,
    vector.challenge_hex,
    vector.direction,
    vector.seq,
    vector.payload
  )
  assert.equal(frame.toString('hex'), vector.frame_hex)
  const decoded = decryptFrame(key, frame)
  assert.deepEqual(decoded, vector.decoded)
  validateEnvelope(decoded, {
    challenge: vector.challenge_hex,
    direction: vector.direction,
    seq: vector.seq
  })
  const tampered = Buffer.from(frame)
  tampered[tampered.length - 1] ^= 1
  assert.throws(() => decryptFrame(key, tampered), /xác thực/)
  assert.throws(
    () => validateEnvelope(decoded, { challenge: vector.challenge_hex, direction: vector.direction, seq: vector.seq + 1 }),
    /số thứ tự/
  )
})
