export type FailReason =
  | 'offline'
  | 'unreachable'
  | 'timeout'
  | 'http'
  | 'blocked'
  | 'moved'
  | 'gone'
  | 'no_data'
  | 'login'
  | 'no_count'
  | 'unknown'

export class SourceError extends Error {
  reason: FailReason = 'unknown'
  movedTo: string | undefined = undefined

  constructor(reason: FailReason, message: string, movedTo?: string) {
    super(message)
    this.name = 'SourceError'
    this.reason = reason
    this.movedTo = movedTo
  }
}

interface ErrorLike {
  code?: unknown
  errno?: unknown
  name?: unknown
  message?: unknown
  cause?: unknown
}

const NETWORK_CODES = new Set([
  'ENOTFOUND',
  'ECONNREFUSED',
  'ECONNRESET',
  'ETIMEDOUT',
  'EAI_AGAIN',
  'ENETUNREACH',
  'EHOSTUNREACH',
  'EPIPE',
  'ENETDOWN',
  'ECONNABORTED',
  'ERR_NAME_NOT_RESOLVED',
  'ERR_CONNECTION_REFUSED',
  'ERR_CONNECTION_RESET',
  'ERR_CONNECTION_TIMED_OUT',
  'ERR_TIMED_OUT',
  'ERR_INTERNET_DISCONNECTED',
  'ERR_NETWORK_CHANGED',
  'ERR_CERT_AUTHORITY_INVALID',
  'ERR_CERT_COMMON_NAME_INVALID',
  'ERR_CERT_DATE_INVALID',
  'ERR_SSL_PROTOCOL_ERROR',
  'ERR_SSL_VERSION_OR_CIPHER_MISMATCH',
  'UND_ERR_CONNECT_TIMEOUT',
  'UND_ERR_SOCKET',
  'UND_ERR_CLOSED'
])

function errorChain(e: unknown): ErrorLike[] {
  const out: ErrorLike[] = []
  let cur: unknown = e
  for (let i = 0; i < 8 && cur && typeof cur === 'object'; i++) {
    out.push(cur as ErrorLike)
    const next = (cur as ErrorLike).cause
    if (!next || next === cur) break
    cur = next
  }
  return out
}

export function toSourceError(e: unknown): SourceError {
  if (e instanceof SourceError) return e
  const chain = errorChain(e)
  if (chain.some((item) => item.name === 'TimeoutError')) {
    return new SourceError('timeout', 'Hết thời gian chờ phản hồi')
  }
  const codes: string[] = []
  const errnos: number[] = []
  for (const item of chain) {
    if (typeof item.code === 'string') codes.push(item.code.toUpperCase())
    if (typeof item.errno === 'string') codes.push(item.errno.toUpperCase())
    if (typeof item.errno === 'number') errnos.push(item.errno)
  }
  const messages = chain
    .map((item) => (typeof item.message === 'string' ? item.message : ''))
    .join(' ')
  const raw = typeof e === 'string' ? e : messages
  const lower = raw.toLowerCase()
  const isNetwork =
    errnos.some((n) => n !== -3 && n < 0 && n >= -300) ||
    codes.some(
      (c) =>
        NETWORK_CODES.has(c) ||
        c.startsWith('ERR_') ||
        c.startsWith('EAI_') ||
        c.startsWith('UND_ERR_')
    ) ||
    /fetch failed|getaddrinfo|enotfound|econnrefused|econnreset|etimedout|socket hang up|certificate|tls|dns|network error|failed to fetch|err_name_not_resolved|err_connection/.test(
      lower
    )
  if (isNetwork) return new SourceError('unreachable', 'Không thể kết nối tới trang')
  return new SourceError('unknown', 'Lỗi không xác định')
}

/** unreachable, timeout, blocked, moved, login */
export function isHostLevel(r: FailReason): boolean {
  return (
    r === 'unreachable' ||
    r === 'timeout' ||
    r === 'blocked' ||
    r === 'moved' ||
    r === 'login'
  )
}
