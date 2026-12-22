import { spawn } from 'node:child_process'
import { existsSync } from 'node:fs'
import { mkdir, rm, writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import type { Readable, Writable } from 'node:stream'

/**
 * Google không cho đăng nhập trong cửa sổ nhúng của app. Người dùng đăng nhập bằng Edge thật, trong
 * một hồ sơ Edge riêng của app; khi họ đóng cửa sổ, app đọc đúng cookie của NetTruyen rồi xoá hồ sơ.
 * Edge thường ngày của người dùng không bị đụng tới.
 */

export interface EdgeCookie {
  name: string
  value: string
  domain: string
}

const sleep = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms))

export function findEdge(env: NodeJS.ProcessEnv = process.env): string | null {
  for (const base of [env['ProgramFiles(x86)'], env.ProgramFiles, env.LOCALAPPDATA]) {
    if (!base) continue
    const exe = join(base, 'Microsoft', 'Edge', 'Application', 'msedge.exe')
    if (existsSync(exe)) return exe
  }
  return null
}

/** Trang đăng nhập của bên thứ ba, nơi cửa sổ nhúng bị từ chối. */
export function needsRealBrowser(url: string): boolean {
  try {
    return new URL(url).hostname === 'accounts.google.com'
  } catch {
    return false
  }
}

/** Chỉ giữ cookie trình duyệt sẽ gửi cho đúng máy chủ này. */
export function cookiesFor(all: EdgeCookie[], origin: string): EdgeCookie[] {
  const host = new URL(origin).hostname.toLowerCase()
  return all.filter((c) => {
    const d = c.domain.toLowerCase()
    return d.startsWith('.') ? host === d.slice(1) || host.endsWith(d) : host === d
  })
}

const common = (dir: string): string[] => [
  `--user-data-dir=${dir}`,
  '--no-first-run',
  '--no-default-browser-check',
  '--disable-background-mode',
  // nếu không, Edge tự mở lại thành tiến trình khác và app mất dấu nó
  '--edge-skip-compat-layer-relaunch'
]

export async function removeProfile(dir: string): Promise<void> {
  await rm(dir, { recursive: true, force: true, maxRetries: 10, retryDelay: 300 }).catch(() => {
    console.warn('edge login profile not removed yet')
  })
}

/** Mở Edge ở trang đăng nhập và chờ tới khi người dùng đóng cửa sổ. */
export async function openEdge(exe: string, dir: string, url: string): Promise<void> {
  await removeProfile(dir)
  await mkdir(join(dir, 'Default'), { recursive: true })
  // đóng cửa sổ là thoát hẳn, không chạy nền
  await writeFile(
    join(dir, 'Default', 'Preferences'),
    JSON.stringify({ background_mode: { enabled: false } })
  )
  const started = Date.now()
  await new Promise<void>((resolve, reject) => {
    const child = spawn(exe, [...common(dir), '--new-window', url], { stdio: 'ignore' })
    child.once('error', reject)
    child.once('exit', () => resolve())
  })
  // Edge vẫn có thể chuyển cửa sổ cho tiến trình khác: file khoá còn nghĩa là đang mở
  const lock = join(dir, 'lockfile')
  if (Date.now() - started < 5000) {
    for (let i = 0; i < 20 && !existsSync(lock); i++) await sleep(250)
  }
  while (existsSync(lock)) await sleep(500)
}

/** Đọc cookie của `origin` trong hồ sơ, qua kênh riêng với tiến trình con (không mở cổng mạng). */
export async function readEdgeCookies(
  exe: string,
  dir: string,
  origin: string
): Promise<EdgeCookie[]> {
  const child = spawn(
    exe,
    [...common(dir), '--headless=new', '--remote-debugging-pipe', 'about:blank'],
    { stdio: ['ignore', 'ignore', 'ignore', 'pipe', 'pipe'], windowsHide: true }
  )
  const exited = new Promise<void>((resolve) => child.once('exit', () => resolve()))
  const send = child.stdio[3] as Writable
  const receive = child.stdio[4] as Readable
  let timer: NodeJS.Timeout | undefined
  try {
    const cookies = await new Promise<EdgeCookie[]>((resolve, reject) => {
      timer = setTimeout(() => reject(new Error('Edge không trả lời')), 20_000)
      child.once('error', reject)
      child.once('exit', () => reject(new Error('Edge đã thoát sớm')))
      send.on('error', reject)
      receive.on('error', reject)
      let buf = Buffer.alloc(0)
      receive.on('data', (chunk: Buffer) => {
        buf = Buffer.concat([buf, chunk])
        for (let end = buf.indexOf(0); end >= 0; end = buf.indexOf(0)) {
          const msg = JSON.parse(buf.subarray(0, end).toString('utf8'))
          buf = buf.subarray(end + 1)
          if (msg.id !== 1) continue
          if (msg.result?.cookies) resolve(msg.result.cookies)
          else reject(new Error('Edge không cho đọc phiên đăng nhập'))
        }
      })
      send.write(JSON.stringify({ id: 1, method: 'Storage.getCookies' }) + '\0')
    })
    return cookiesFor(cookies, origin)
  } finally {
    clearTimeout(timer)
    send.write(JSON.stringify({ id: 2, method: 'Browser.close' }) + '\0', () => undefined)
    await Promise.race([exited, sleep(5000)])
    if (child.exitCode === null) child.kill()
  }
}
