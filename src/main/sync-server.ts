import { randomBytes } from 'node:crypto'
import net, { type AddressInfo, type Socket } from 'node:net'
import {
  AUTH_LOCK_MS,
  AUTH_MAX_FAILURES,
  FRAME_TIMEOUT_MS,
  MAX_CONCURRENT_CONNECTIONS,
  MAX_FRAME_BYTES,
  SocketReader,
  SyncProtocolError,
  decryptFrame,
  encryptFrameRandom,
  validateEnvelope
} from './sync-protocol.ts'
import {
  clockSkewTooLarge,
  mergeCollections,
  type SyncItem
} from './sync-merge.ts'
import { sanitizeSyncItems } from './sync-validate.ts'

export interface SyncCoverData {
  data: string
  mime: string
}

export interface SyncServerOptions {
  port?: number
  host?: string
  getKey: () => Buffer | null
  getLocalItems: () => SyncItem[]
  applyMerged: (merged: SyncItem[], localMatches: Record<string, string>) => void | Promise<void>
  backup?: (localBefore: SyncItem[], merged: SyncItem[]) => void | Promise<void>
  isScanRunning?: () => boolean
  waitForScan?: () => Promise<void>
  getCover?: (syncId: string) => SyncCoverData | null | Promise<SyncCoverData | null>
  onItemsChanged?: () => void
  now?: () => number
  timeoutMs?: number
  maxConnections?: number
  maxFrameBytes?: number
  authLockMs?: number
}

const CLOCK_SKEW_MESSAGE =
  'Đồng hồ hai máy lệch quá 5 phút. Hãy bật tự động đặt giờ rồi thử lại.'
const LOCKED_MESSAGE = 'Sai khoá quá nhiều lần. Hãy thử lại sau 1 phút.'

interface ConnectionState {
  challengeHex: string
  pcSeq: number
  expectedPhoneSeq: number
  peerValid: boolean
}

/**
 * Server TCP thật của PC, thuần Node để test bằng loopback mà không cần Electron/app đã cài.
 * Mỗi kết nối: PC gửi 16 byte thử thách thô, sau đó mọi khung đều mã hoá và mang
 * challenge + direction + seq. Sai bất kỳ trường nào thì đóng kết nối.
 */
export class SyncTcpServer {
  private server: net.Server | null = null
  private readonly sockets = new Set<Socket>()
  private activeConnections = 0
  private authFailures = 0
  private lockUntil = 0
  private boundPort: number
  private stopping = false
  private readonly options: SyncServerOptions

  constructor(options: SyncServerOptions) {
    this.options = options
    this.boundPort = options.port ?? 47811
  }

  get port(): number {
    return this.boundPort
  }

  private now(): number {
    return (this.options.now ?? Date.now)()
  }

  start(): Promise<number> {
    if (this.server) return Promise.resolve(this.boundPort)
    this.stopping = false
    return new Promise<number>((resolve, reject) => {
      const server = net.createServer({ allowHalfOpen: false }, (socket) => {
        void this.handleConnection(socket)
      })
      this.server = server
      const onError = (error: Error): void => {
        this.server = null
        reject(error)
      }
      server.once('error', onError)
      server.listen(this.options.port ?? 47811, this.options.host ?? '0.0.0.0', () => {
        server.removeListener('error', onError)
        server.on('error', () => {
          // Lỗi sau khi đã lắng nghe không được làm sập main process.
        })
        const address = server.address() as AddressInfo | null
        this.boundPort = address?.port ?? (this.options.port ?? 47811)
        resolve(this.boundPort)
      })
    })
  }

  async stop(): Promise<void> {
    this.stopping = true
    for (const socket of this.sockets) socket.destroy()
    this.sockets.clear()
    const server = this.server
    this.server = null
    if (!server) return
    await new Promise<void>((resolve) => server.close(() => resolve()))
  }

  disconnectAll(): void {
    for (const socket of this.sockets) socket.destroy()
  }

  private recordAuthFailure(): void {
    const now = this.now()
    if (this.authFailures >= AUTH_MAX_FAILURES) this.authFailures = 0
    this.authFailures++
    if (this.authFailures >= AUTH_MAX_FAILURES) {
      this.authFailures = 0
      this.lockUntil = now + (this.options.authLockMs ?? AUTH_LOCK_MS)
    }
  }

  private async handleConnection(socket: Socket): Promise<void> {
    const maxConnections = this.options.maxConnections ?? MAX_CONCURRENT_CONNECTIONS
    if (this.activeConnections >= maxConnections) {
      socket.destroy()
      return
    }
    this.activeConnections++
    this.sockets.add(socket)
    let finished = false
    const finish = (): void => {
      if (finished) return
      finished = true
      this.activeConnections = Math.max(0, this.activeConnections - 1)
      this.sockets.delete(socket)
      socket.destroy()
    }
    socket.on('close', finish)
    socket.on('error', () => undefined)
    socket.setTimeout(this.options.timeoutMs ?? FRAME_TIMEOUT_MS)
    socket.on('timeout', () => finish())

    const key = this.options.getKey()
    const now = this.now()
    if (this.lockUntil && now >= this.lockUntil) {
      this.lockUntil = 0
      this.authFailures = 0
    }
    if (!key || key.length !== 32) {
      finish()
      return
    }
    const challenge = randomBytes(16)
    const challengeHex = challenge.toString('hex')

    if (now < this.lockUntil) {
      const errorFrame = encryptFrameRandom(key, challengeHex, 'pc', 1, {
        type: 'error',
        code: 'locked',
        message: LOCKED_MESSAGE
      })
      socket.end(Buffer.concat([challenge, errorFrame]))
      return
    }

    const state: ConnectionState = {
      challengeHex,
      pcSeq: 1,
      expectedPhoneSeq: 1,
      peerValid: false
    }
    socket.write(challenge)
    this.send(socket, key, state, {
      type: 'hello',
      protocol: 1,
      pc_now: now,
      port: this.boundPort
    })
    const reader = new SocketReader(socket, this.options.maxFrameBytes ?? MAX_FRAME_BYTES)

    while (!finished) {
      let payload: ReturnType<typeof decryptFrame>
      try {
        const frame = await reader.readFrame()
        payload = decryptFrame(key, frame)
        validateEnvelope(payload, {
          challenge: challengeHex,
          direction: 'phone',
          seq: state.expectedPhoneSeq
        })
      } catch (_error) {
        if (!state.peerValid && !this.stopping) this.recordAuthFailure()
        finish()
        return
      }
      state.expectedPhoneSeq++
      if (!state.peerValid) {
        state.peerValid = true
        this.authFailures = 0
      }

      try {
        const keepGoing = await this.handleMessage(socket, key, state, payload)
        if (!keepGoing) {
          finish()
          return
        }
      } catch (_error) {
        finish()
        return
      }
    }
  }

  private send(socket: Socket, key: Buffer, state: ConnectionState, payload: Record<string, unknown>): void {
    if (socket.destroyed) return
    const frame = encryptFrameRandom(key, state.challengeHex, 'pc', state.pcSeq, payload)
    state.pcSeq++
    socket.write(frame)
  }

  private async sendAndFinish(
    socket: Socket,
    key: Buffer,
    state: ConnectionState,
    payload: Record<string, unknown>
  ): Promise<boolean> {
    if (socket.destroyed) return false
    const frame = encryptFrameRandom(key, state.challengeHex, 'pc', state.pcSeq, payload)
    state.pcSeq++
    await new Promise<void>((resolve) => {
      socket.write(frame, () => resolve())
    })
    return false
  }

  private async waitUntilScanFinishes(
    socket: Socket,
    key: Buffer,
    state: ConnectionState
  ): Promise<void> {
    if (!this.options.isScanRunning?.()) return
    const wait = this.options.waitForScan
    if (!wait) return
    let done = false
    const waiting = Promise.resolve(wait()).then(() => {
      done = true
    })
    while (!done && !socket.destroyed) {
      this.send(socket, key, state, { type: 'waiting', message: 'Máy tính đang kiểm tra nguồn, vui lòng chờ…' })
      await Promise.race([waiting, new Promise<void>((resolve) => setTimeout(resolve, 3500))])
    }
  }

  private async handleMessage(
    socket: Socket,
    key: Buffer,
    state: ConnectionState,
    payload: ReturnType<typeof decryptFrame>
  ): Promise<boolean> {
    const now = this.now()
    const type = payload.type
    if (type === 'sync') {
      const step = payload.step
      if ((step !== 'preview' && step !== 'commit') || typeof payload.phone_now !== 'number' || !Number.isFinite(payload.phone_now)) {
        return this.sendAndFinish(socket, key, state, {
          type: 'error',
          code: 'invalid_request',
          message: 'Yêu cầu đồng bộ không hợp lệ'
        })
      }
      if (clockSkewTooLarge(payload.phone_now, now)) {
        return this.sendAndFinish(socket, key, state, {
          type: 'error',
          code: 'clock_skew',
          message: CLOCK_SKEW_MESSAGE
        })
      }
      await this.waitUntilScanFinishes(socket, key, state)
      if (socket.destroyed) return false

      const sanitized = sanitizeSyncItems(payload.items, now)
      const localBefore = this.options.getLocalItems()
      const outcome = mergeCollections(localBefore, sanitized.items, true)
      if (step === 'preview') {
        this.send(socket, key, state, {
          type: 'preview',
          items: outcome.items,
          new_deletions: outcome.new_deletions,
          invalid_items: sanitized.invalid
        })
        return true
      }

      if (outcome.new_deletions > 10 && payload.confirm_deletions !== true) {
        this.send(socket, key, state, {
          type: 'confirm_required',
          new_deletions: outcome.new_deletions
        })
        return true
      }
      try {
        await this.options.backup?.(localBefore, outcome.items)
        await this.options.applyMerged(outcome.items, outcome.local_matches)
        this.options.onItemsChanged?.()
      } catch (_error) {
        return this.sendAndFinish(socket, key, state, {
          type: 'error',
          code: 'merge_failed',
          message: 'Không gộp được dữ liệu; dữ liệu cũ vẫn được giữ nguyên'
        })
      }
      this.send(socket, key, state, {
        type: 'sync_done',
        items: outcome.items,
        new_deletions: outcome.new_deletions,
        invalid_items: sanitized.invalid
      })
      return true
    }

    if (type === 'cover') {
      const syncId = typeof payload.sync_id === 'string' ? payload.sync_id : ''
      let cover: SyncCoverData | null = null
      try {
        cover = (await this.options.getCover?.(syncId)) ?? null
      } catch {
        cover = null
      }
      this.send(socket, key, state, {
        type: 'cover',
        sync_id: syncId,
        data: cover?.data ?? null,
        mime: cover?.mime ?? null
      })
      return true
    }

    if (type === 'bye' || type === 'abort') return false

    return this.sendAndFinish(socket, key, state, {
      type: 'error',
      code: 'unknown_type',
      message: 'Loại khung không hợp lệ'
    })
  }
}

export { SyncProtocolError }
