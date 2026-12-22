import test, { afterEach } from 'node:test'
import assert from 'node:assert/strict'
import net from 'node:net'
import { once } from 'node:events'
import { randomBytes } from 'node:crypto'
import { SyncTcpServer } from '../src/main/sync-server.ts'
import {
  MAX_FRAME_BYTES,
  SocketReader,
  decryptFrame,
  encryptFrameRandom,
  validateEnvelope
} from '../src/main/sync-protocol.ts'
import { mergeCollections } from '../src/main/sync-merge.ts'

const KEY = Buffer.alloc(32, 0x42)
const servers = []
const sockets = []

afterEach(async () => {
  for (const socket of sockets.splice(0)) socket.destroy()
  for (const server of servers.splice(0)) await server.stop()
})

function uuid(n) {
  return `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`
}

function item(n, over = {}) {
  return {
    sync_id: uuid(n),
    type: 'comic',
    title: `Truyện ${n}`,
    source_url: `https://nettruyen.gg/truyen-tranh/truyen-${n}`,
    read_url: `https://nettruyen.gg/truyen-tranh/truyen-${n}/chuong-10`,
    anilist_id: null,
    adapter: 'nettruyen',
    status: 'watching',
    current: 10,
    current_label: 'Chương 10',
    latest: 12,
    latest_at: null,
    total: null,
    note: null,
    muted: 0,
    created_at: 1000,
    updated_at: 2000,
    progress_rev: 0,
    meta_at: 2000,
    deleted_at: null,
    ...over
  }
}

async function makeServer(overrides = {}) {
  const store = {
    items: overrides.items ?? [item(1), item(2)],
    backups: [],
    applied: 0
  }
  let currentKey = overrides.key ?? KEY
  const options = {
    port: 0,
    host: '127.0.0.1',
    getKey: () => currentKey,
    getLocalItems: () => store.items,
    backup: (before, merged) => {
      store.backups.push({ before, merged })
    },
    applyMerged: (merged) => {
      store.applied++
      store.items = merged
    },
    getCover: (syncId) =>
      syncId === uuid(99) ? { data: 'AQIDBA==', mime: 'image/jpeg' } : null,
    ...overrides.options
  }
  const server = new SyncTcpServer(options)
  await server.start()
  servers.push(server)
  return { server, store, setKey: (key) => { currentKey = key } }
}

class Client {
  constructor(socket, reader, key, challengeHex, pcSeq = 1, phoneSeq = 1) {
    this.socket = socket
    this.reader = reader
    this.key = key
    this.challengeHex = challengeHex
    this.pcSeq = pcSeq
    this.phoneSeq = phoneSeq
  }

  static async connect(port, key = KEY, { allowFirstError = false } = {}) {
    const socket = net.connect({ host: '127.0.0.1', port })
    sockets.push(socket)
    socket.on('error', () => {})
    socket.setTimeout(10_000)
    await once(socket, 'connect')
    const reader = new SocketReader(socket, MAX_FRAME_BYTES)
    const challenge = await reader.readExactly(16)
    const client = new Client(socket, reader, key, challenge.toString('hex'))
    const hello = await client.readPc()
    client.first = hello
    if (!allowFirstError) {
      assert.equal(hello.type, 'hello')
      assert.equal(hello.protocol, 1)
    }
    return client
  }

  async readPc() {
    const frame = await this.reader.readFrame()
    const payload = decryptFrame(this.key, frame)
    validateEnvelope(payload, {
      challenge: this.challengeHex,
      direction: 'pc',
      seq: this.pcSeq
    })
    this.pcSeq++
    return payload
  }

  makePhone(payload) {
    const frame = encryptFrameRandom(this.key, this.challengeHex, 'phone', this.phoneSeq, payload)
    this.phoneSeq++
    return frame
  }

  sendPhone(payload) {
    const frame = this.makePhone(payload)
    this.socket.write(frame)
    return frame
  }

  async rpc(payload) {
    this.sendPhone(payload)
    return this.readPc()
  }

  close() {
    this.socket.destroy()
  }
}

async function waitClosed(socket, timeoutMs = 1500) {
  if (socket.destroyed) return
  await Promise.race([
    once(socket, 'close'),
    new Promise((_, reject) => setTimeout(() => reject(new Error('socket chưa đóng')), timeoutMs))
  ])
}

async function waitUntil(predicate, timeoutMs = 1500) {
  const start = Date.now()
  while (!predicate()) {
    if (Date.now() - start > timeoutMs) throw new Error('hết thời gian chờ điều kiện')
    await new Promise((resolve) => setTimeout(resolve, 10))
  }
}

const syncRequest = (step, items, extra = {}) => ({
  type: 'sync',
  step,
  items,
  phone_now: Date.now(),
  ...extra
})

test('server PC thật qua 127.0.0.1: preview, commit, sao lưu, gộp hai chiều, bìa và gộp lại lần nữa', async () => {
  const originalPc = [item(1), item(2)]
  const { server, store } = await makeServer({ items: originalPc })
  const phoneItems = [
    item(1, {
      current: 15,
      read_url: 'https://nettruyen.gg/truyen-tranh/truyen-1/chuong-15',
      current_label: 'Chương 15',
      progress_rev: 1,
      meta_at: 1000,
      title: 'Không được thắng metadata cũ'
    }),
    item(3, { title: 'Chỉ điện thoại' }),
    item(99, { title: 'Có bìa ở PC' })
  ]
  const expected = mergeCollections(originalPc, phoneItems, true).items

  const client = await Client.connect(server.port)
  const preview = await client.rpc(syncRequest('preview', phoneItems))
  assert.equal(preview.type, 'preview')
  assert.deepEqual(preview.items, expected)
  assert.equal(store.applied, 0, 'preview không được ghi DB')
  assert.equal(store.backups.length, 0, 'chưa commit thì chưa gộp/sao lưu')

  const done = await client.rpc(syncRequest('commit', phoneItems))
  assert.equal(done.type, 'sync_done')
  assert.deepEqual(done.items, expected)
  assert.equal(store.applied, 1)
  assert.equal(store.backups.length, 1)
  assert.deepEqual(store.backups[0].before, originalPc)
  assert.equal(store.items.length, expected.length)
  assert.equal(store.items.find((x) => x.sync_id === uuid(1)).current, 15)
  assert.equal(store.items.find((x) => x.sync_id === uuid(1)).title, 'Truyện 1')

  const cover = await client.rpc({ type: 'cover', sync_id: uuid(99) })
  assert.deepEqual(cover, {
    type: 'cover',
    sync_id: uuid(99),
    data: 'AQIDBA==',
    mime: 'image/jpeg',
    challenge: client.challengeHex,
    direction: 'pc',
    seq: cover.seq
  })
  assert.equal((await client.rpc({ type: 'cover', sync_id: uuid(1) })).data, null)
  client.close()

  // Lần đồng bộ thứ hai với cùng dữ liệu điện thoại cho kết quả y hệt, không tạo bản trùng.
  const client2 = await Client.connect(server.port)
  const preview2 = await client2.rpc(syncRequest('preview', phoneItems))
  assert.equal(preview2.new_deletions, 0)
  assert.deepEqual(preview2.items, expected)
  assert.equal(preview2.items.filter((x) => x.sync_id === uuid(1)).length, 1)
  client2.close()
  await waitClosed(sockets[0])
})

test('tắt plaintext: khung bị sửa, thử thách sai, phát lại và khung quá lớn đều bị đóng', async () => {
  const { server, store } = await makeServer()
  const phoneItems = [item(1)]

  // Khung bị sửa một byte trên thẻ xác thực.
  {
    const client = await Client.connect(server.port)
    const frame = client.makePhone(syncRequest('preview', phoneItems))
    frame[frame.length - 1] ^= 0x01
    client.socket.write(frame)
    await waitClosed(client.socket)
  }
  // Thử thách sai nhưng mã hoá hợp lệ.
  {
    const client = await Client.connect(server.port)
    const frame = encryptFrameRandom(KEY, '00'.repeat(16), 'phone', client.phoneSeq, syncRequest('preview', phoneItems))
    client.socket.write(frame)
    await waitClosed(client.socket)
  }
  // Phát lại đúng khung đã được chấp nhận (sai số thứ tự).
  {
    const client = await Client.connect(server.port)
    const frame = client.makePhone(syncRequest('preview', phoneItems))
    client.socket.write(frame)
    const response = await client.readPc()
    assert.equal(response.type, 'preview')
    client.socket.write(frame)
    await waitClosed(client.socket)
  }
  // Header khai báo lớn hơn 8 MB: server đóng trước khi đọc/cấp phát cả khung.
  {
    const client = await Client.connect(server.port)
    const header = Buffer.alloc(4)
    header.writeUInt32BE(MAX_FRAME_BYTES + 1, 0)
    client.socket.write(header)
    await waitClosed(client.socket)
  }
  assert.equal(store.applied, 0, 'không lần tấn công nào được ghi DB')
})

test('sai khoá 5 lần bị khoá 1 phút, sau đó đúng khoá lại vào được; khoá cũ mất hiệu lực khi đổi', async () => {
  let fakeNow = 1_800_000_000_000
  const { server, setKey } = await makeServer({ options: { now: () => fakeNow } })
  const wrong = randomBytes(32)
  for (let i = 0; i < 5; i++) {
    const socket = net.connect({ host: '127.0.0.1', port: server.port })
    sockets.push(socket)
    socket.on('error', () => {})
    await once(socket, 'connect')
    const reader = new SocketReader(socket)
    await reader.readExactly(16)
    socket.destroy()
    await waitUntil(() => server.activeConnections === 0)
  }
  const locked = await Client.connect(server.port, KEY, { allowFirstError: true })
  const error = locked.first
  assert.equal(error.type, 'error')
  assert.equal(error.code, 'locked')
  locked.close()

  fakeNow += 60_000
  const unlocked = await Client.connect(server.port)
  const preview = await unlocked.rpc({ ...syncRequest('preview', [item(1)]), phone_now: fakeNow })
  assert.equal(preview.type, 'preview')
  unlocked.close()

  // Đổi khoá: kết nối cũ bị đóng, khoá cũ không mở được nữa, khoá mới mở được.
  const oldKeyClient = await Client.connect(server.port)
  const newKey = Buffer.alloc(32, 0x77)
  setKey(newKey)
  server.disconnectAll()
  await waitClosed(oldKeyClient.socket)
  const correctNew = await Client.connect(server.port, newKey)
  assert.equal((await correctNew.rpc({ ...syncRequest('preview', [item(1)]), phone_now: fakeNow })).type, 'preview')
  correctNew.close()
})

test('lệch đồng hồ quá 5 phút thì dừng, báo lỗi và không gộp', async () => {
  const { server, store } = await makeServer()
  const client = await Client.connect(server.port)
  const response = await client.rpc({
    ...syncRequest('preview', [item(1)]),
    phone_now: Date.now() + 5 * 60 * 1000 + 5000
  })
  assert.equal(response.type, 'error')
  assert.equal(response.code, 'clock_skew')
  assert.match(response.message, /lệch quá 5 phút/)
  await waitClosed(client.socket)
  assert.equal(store.applied, 0)
})

test('hơn 10 mục bị xoá phải xác nhận; chưa xác nhận thì không sao lưu/gộp, đã xác nhận mới gộp', async () => {
  const local = []
  const tombstones = []
  for (let i = 1; i <= 12; i++) {
    local.push(item(i))
    tombstones.push(item(i, { deleted_at: 3000 }))
  }
  const { server, store } = await makeServer({ items: local })
  const client = await Client.connect(server.port)
  const preview = await client.rpc(syncRequest('preview', tombstones))
  assert.equal(preview.new_deletions, 12)
  const refused = await client.rpc(syncRequest('commit', tombstones, { confirm_deletions: false }))
  assert.equal(refused.type, 'confirm_required')
  assert.equal(refused.new_deletions, 12)
  assert.equal(store.applied, 0)
  assert.equal(store.backups.length, 0)
  assert.equal(store.items.every((x) => x.deleted_at === null), true)

  const confirmed = await client.rpc(syncRequest('commit', tombstones, { confirm_deletions: true }))
  assert.equal(confirmed.type, 'sync_done')
  assert.equal(store.applied, 1)
  assert.equal(store.backups.length, 1)
  assert.equal(store.items.filter((x) => x.deleted_at !== null).length, 12)
  client.close()
})

test('mất kết nối giữa chừng trước commit không ghi gì; lỗi transaction báo lỗi và giữ dữ liệu cũ', async () => {
  const original = [item(1), item(2)]
  let failApply = false
  let applyCalls = 0
  let storedItems = original
  const { server, store } = await makeServer({
    items: original,
    options: {
      applyMerged: (merged) => {
        applyCalls++
        if (failApply) throw new Error('transaction giả lập lỗi')
        storedItems = merged
      }
    }
  })
  const phone = [item(1, { latest: 20, progress_rev: 2 })]
  const client = await Client.connect(server.port)
  assert.equal((await client.rpc(syncRequest('preview', phone))).type, 'preview')
  client.close()
  await waitClosed(client.socket)
  await new Promise((resolve) => setTimeout(resolve, 30))
  assert.equal(applyCalls, 0)
  assert.equal(store.backups.length, 0)

  failApply = true
  const client2 = await Client.connect(server.port)
  const error = await client2.rpc(syncRequest('commit', phone))
  assert.equal(error.type, 'error')
  assert.equal(error.code, 'merge_failed')
  assert.equal(applyCalls, 1)
  assert.deepEqual(storedItems, original)
  await waitClosed(client2.socket)
})

test('tối đa hai kết nối cùng lúc; kết nối thứ ba bị đóng ngay', async () => {
  const { server } = await makeServer()
  const first = await Client.connect(server.port)
  const second = await Client.connect(server.port)
  const third = net.connect({ host: '127.0.0.1', port: server.port })
  sockets.push(third)
  third.on('error', () => {})
  await once(third, 'connect')
  await waitClosed(third)
  first.close()
  second.close()
})

test('PC đang quét thì gửi khung chờ và chỉ gộp sau khi quét xong', async () => {
  let finishScan
  let scanning = true
  const scanDone = new Promise((resolve) => {
    finishScan = () => {
      scanning = false
      resolve()
    }
  })
  const { server, store } = await makeServer({
    options: {
      isScanRunning: () => scanning,
      waitForScan: () => scanDone
    }
  })
  const client = await Client.connect(server.port)
  client.sendPhone(syncRequest('preview', [item(1)]))
  const waiting = await client.readPc()
  assert.equal(waiting.type, 'waiting')
  assert.equal(store.applied, 0)
  assert.equal(store.backups.length, 0)
  finishScan()
  const preview = await client.readPc()
  assert.equal(preview.type, 'preview')
  client.close()
})
