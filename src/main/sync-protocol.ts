import { createCipheriv, createDecipheriv, randomBytes } from 'node:crypto'
import type { Socket } from 'node:net'

export const MAX_FRAME_BYTES = 8 * 1024 * 1024
export const FRAME_TIMEOUT_MS = 10_000
export const MAX_CONCURRENT_CONNECTIONS = 2
export const AUTH_LOCK_MS = 60_000
export const AUTH_MAX_FAILURES = 5

export class SyncProtocolError extends Error {
  code: string
  constructor(code: string, message: string) {
    super(message)
    this.name = 'SyncProtocolError'
    this.code = code
  }
}

export interface FramePayload {
  type?: unknown
  challenge?: unknown
  direction?: unknown
  seq?: unknown
  [key: string]: unknown
}

/** Mã hoá đúng một khung: 4 byte độ dài big-endian + nonce 12 byte + AES-256-GCM(JSON). */
export function encryptFrame(
  key: Buffer,
  nonce: Buffer,
  challengeHex: string,
  direction: 'pc' | 'phone',
  seq: number,
  payload: Record<string, unknown>
): Buffer {
  if (key.length !== 32) throw new SyncProtocolError('bad_key', 'Khoá phải đủ 32 byte')
  if (nonce.length !== 12) throw new SyncProtocolError('bad_nonce', 'Nonce phải đủ 12 byte')
  const envelope = { ...payload, challenge: challengeHex, direction, seq }
  const cipher = createCipheriv('aes-256-gcm', key, nonce, { authTagLength: 16 })
  const plaintext = Buffer.from(JSON.stringify(envelope), 'utf8')
  const ciphertext = Buffer.concat([cipher.update(plaintext), cipher.final()])
  const tag = cipher.getAuthTag()
  const body = Buffer.concat([nonce, ciphertext, tag])
  if (body.length > MAX_FRAME_BYTES) throw new SyncProtocolError('frame_too_large', 'Khung quá lớn')
  const header = Buffer.alloc(4)
  header.writeUInt32BE(body.length, 0)
  return Buffer.concat([header, body])
}

export function encryptFrameRandom(
  key: Buffer,
  challengeHex: string,
  direction: 'pc' | 'phone',
  seq: number,
  payload: Record<string, unknown>
): Buffer {
  return encryptFrame(key, randomBytes(12), challengeHex, direction, seq, payload)
}

export function decryptFrame(key: Buffer, frame: Buffer): FramePayload {
  if (key.length !== 32) throw new SyncProtocolError('bad_key', 'Khoá phải đủ 32 byte')
  if (frame.length < 4) throw new SyncProtocolError('short_frame', 'Thiếu độ dài khung')
  const declared = frame.readUInt32BE(0)
  if (declared !== frame.length - 4) throw new SyncProtocolError('length_mismatch', 'Độ dài khung không khớp')
  if (declared < 12 + 16) throw new SyncProtocolError('short_frame', 'Khung quá ngắn')
  if (declared > MAX_FRAME_BYTES) throw new SyncProtocolError('frame_too_large', 'Khung quá lớn')
  const nonce = frame.subarray(4, 16)
  const ciphertextAndTag = frame.subarray(16)
  const ciphertext = ciphertextAndTag.subarray(0, ciphertextAndTag.length - 16)
  const tag = ciphertextAndTag.subarray(ciphertextAndTag.length - 16)
  try {
    const decipher = createDecipheriv('aes-256-gcm', key, nonce, { authTagLength: 16 })
    decipher.setAuthTag(tag)
    const plaintext = Buffer.concat([decipher.update(ciphertext), decipher.final()])
    const parsed: unknown = JSON.parse(plaintext.toString('utf8'))
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      throw new SyncProtocolError('invalid_json', 'Khung không phải đối tượng JSON')
    }
    return parsed as FramePayload
  } catch (e) {
    if (e instanceof SyncProtocolError) throw e
    throw new SyncProtocolError('auth_failed', 'Không xác thực được khung')
  }
}

/** Kiểm tra challenge, chiều gửi và số thứ tự của khung đã giải mã; sai thì đóng kết nối. */
export function validateEnvelope(
  payload: FramePayload,
  expected: { challenge: string; direction: 'pc' | 'phone'; seq: number }
): void {
  if (payload.challenge !== expected.challenge) throw new SyncProtocolError('bad_challenge', 'Sai thử thách')
  if (payload.direction !== expected.direction) throw new SyncProtocolError('bad_direction', 'Sai chiều gửi')
  if (typeof payload.seq !== 'number' || !Number.isInteger(payload.seq) || payload.seq !== expected.seq) {
    throw new SyncProtocolError('bad_sequence', 'Sai hoặc thiếu số thứ tự')
  }
}

/** Đọc TCP thành từng khung; kiểm tra độ dài trước khi cấp phát bộ đệm cho khung quá lớn. */
export class SocketReader {
  private buffer = Buffer.alloc(0)
  private ended = false
  private failure: Error | null = null
  private wake: (() => void) | null = null
  private readonly socket: Socket
  private readonly maxFrameBytes: number

  constructor(
    socket: Socket,
    maxFrameBytes: number = MAX_FRAME_BYTES
  ) {
    this.socket = socket
    this.maxFrameBytes = maxFrameBytes
    socket.on('data', (chunk: Buffer) => {
      // Giới hạn tổng bộ đệm: client pipelining nhiều khung 8MB (hoặc rác trước xác thực)
      // không được làm buffer phình vô hạn.
      const limit = this.maxFrameBytes * 2 + 4
      if (this.buffer.length + chunk.length > limit) {
        this.failure = new SyncProtocolError('frame_too_large', 'Dữ liệu vượt quá giới hạn bộ đệm')
        socket.destroy()
        this.notify()
        return
      }
      this.buffer = this.buffer.length ? Buffer.concat([this.buffer, chunk]) : Buffer.from(chunk)
      this.notify()
    })
    socket.on('end', () => {
      this.ended = true
      this.notify()
    })
    socket.on('close', () => {
      this.ended = true
      this.notify()
    })
    socket.on('error', (e: Error) => {
      this.failure = e
      this.notify()
    })
  }

  private notify(): void {
    const wake = this.wake
    this.wake = null
    wake?.()
  }

  private async waitForData(): Promise<void> {
    if (this.failure) throw new SyncProtocolError('disconnected', 'Kết nối bị ngắt')
    if (this.ended) throw new SyncProtocolError('disconnected', 'Kết nối đã đóng')
    await new Promise<void>((resolve) => {
      this.wake = resolve
    })
    if (this.failure) throw new SyncProtocolError('disconnected', 'Kết nối bị ngắt')
  }

  async readExactly(size: number): Promise<Buffer> {
    while (this.buffer.length < size) await this.waitForData()
    const out = this.buffer.subarray(0, size)
    this.buffer = this.buffer.subarray(size)
    return Buffer.from(out)
  }

  async readFrame(): Promise<Buffer> {
    const header = await this.readExactly(4)
    const length = header.readUInt32BE(0)
    if (length > this.maxFrameBytes) {
      throw new SyncProtocolError('frame_too_large', 'Khung vượt quá 8 MB')
    }
    if (length < 12 + 16) throw new SyncProtocolError('short_frame', 'Khung quá ngắn')
    const body = await this.readExactly(length)
    return Buffer.concat([header, body])
  }
}
