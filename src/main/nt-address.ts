/**
 * Địa chỉ NetTruyen có thể đổi bất cứ lúc nào nên không cố định trong mã. Phần này chỉ tính
 * toán thuần: nhận ra trang đã chuyển, đếm số truyện cần đổi và đổi tên miền trong liên kết.
 * Cùng luật với `NettruyenAddress.kt` bên Android.
 */
export const NT_DEFAULT = 'https://hinettruyen.com'
const NT_FIRST = 'https://nettruyen.gg'

/** Tên miền đã biết chắc là chuyển đi, để vẫn đề xuất được khi nhà mạng chặn tên miền cũ. */
const KNOWN_MOVES: Record<string, string> = { 'nettruyen.gg': NT_DEFAULT }

export interface NtAddress {
  /** Địa chỉ đang dùng, dạng https://ten-mien */
  current: string
  /** Các tên miền từng dùng (dạng khoá của `siteKeyOf`) */
  past: string[]
  /** Địa chỉ mới mà chính trang chuyển hướng tới, chờ người dùng đồng ý */
  detected: string | null
}

export interface NtLinks {
  source_url: string | null
  read_url: string | null
  adapter: string | null
}

export interface NtMove {
  to: string
  count: number
}

export function siteKeyOf(url: string | null | undefined): string | null {
  try {
    const u = new URL(url ?? '')
    if (u.protocol !== 'http:' && u.protocol !== 'https:') return null
    const host = u.hostname.toLowerCase().replace(/^www\./, '')
    return u.port ? `${host}:${u.port}` : host
  } catch {
    return null
  }
}

/** "tenmien.com", "https://tenmien.com/abc" → "https://tenmien.com". Chỉ localhost được dùng http. */
export function ntOrigin(input: string | null | undefined): string | null {
  const raw = (input ?? '').trim()
  if (!raw || /\s/.test(raw)) return null
  try {
    const u = new URL(/^[a-z][a-z0-9+.-]*:\/\//i.test(raw) ? raw : `https://${raw}`)
    if (u.protocol !== 'http:' && u.protocol !== 'https:') return null
    if (u.username || u.password) return null
    const host = u.hostname.toLowerCase()
    if (host === 'localhost' || host === '127.0.0.1') return `${u.protocol}//${u.host}`
    if (!host.includes('.')) return null
    return `https://${u.host.toLowerCase()}`
  } catch {
    return null
  }
}

/**
 * Trang chuyển tên miền thật thì giữ nguyên đường dẫn (hoặc về trang chủ). Đích khác đường dẫn
 * thường là trang chặn của nhà mạng hoặc quảng cáo, không được coi là địa chỉ mới.
 */
export function movedOrigin(requested: string, target: string): string | null {
  try {
    const from = new URL(requested)
    const to = new URL(target)
    if (siteKeyOf(requested) === siteKeyOf(target)) return null
    if (to.pathname !== '/' && to.pathname.toLowerCase() !== from.pathname.toLowerCase()) return null
    return ntOrigin(target)
  } catch {
    return null
  }
}

/** Lần đầu chạy bản này: còn truyện hoặc phiên đăng nhập của tên miền cũ thì coi như đang ở đó. */
export function initialNtHost(items: NtLinks[], hasCookie: boolean): string {
  const old = siteKeyOf(NT_FIRST)
  return hasCookie || items.some((i) => siteKeyOf(i.source_url) === old) ? NT_FIRST : NT_DEFAULT
}

export function isNtUrl(url: string | null | undefined, addr: NtAddress): boolean {
  const key = siteKeyOf(url)
  if (!key) return false
  return (
    key === siteKeyOf(addr.current) ||
    key === siteKeyOf(NT_DEFAULT) ||
    key === siteKeyOf(NT_FIRST) ||
    addr.past.includes(key)
  )
}

/** Đổi tên miền của một liên kết, giữ nguyên phần còn lại. */
export function withOrigin(url: string, origin: string): string {
  const u = new URL(url)
  return `${origin}${u.pathname}${u.search}${u.hash}`
}

/** Liên kết NetTruyen ở bất kỳ tên miền đã biết nào → cùng liên kết ở `to`; liên kết khác giữ nguyên. */
export function rebaseNtUrl<T extends string | null>(url: T, addr: NtAddress, to = addr.current): T {
  return url && isNtUrl(url, addr) ? (withOrigin(url, to) as T) : url
}

/** Tên miền lạ mà phần lớn truyện NetTruyen đang dùng: máy kia đã đổi địa chỉ rồi đồng bộ sang. */
function unknownMajority(addr: NtAddress, items: NtLinks[]): string | null {
  const all = items.filter((i) => i.adapter === 'nettruyen' && siteKeyOf(i.source_url))
  const counts = new Map<string, { n: number; url: string }>()
  for (const i of all) {
    if (isNtUrl(i.source_url, addr)) continue
    const key = siteKeyOf(i.source_url) as string
    const hit = counts.get(key)
    if (hit) hit.n++
    else counts.set(key, { n: 1, url: i.source_url as string })
  }
  for (const c of counts.values()) if (c.n * 2 > all.length) return ntOrigin(c.url)
  return null
}

/** Đề xuất đổi địa chỉ để hỏi người dùng, hoặc null nếu mọi thứ đã khớp. */
export function moveProposal(addr: NtAddress, items: NtLinks[]): NtMove | null {
  const currentKey = siteKeyOf(addr.current)
  const known = KNOWN_MOVES[currentKey ?? '']
  const to =
    (addr.detected && siteKeyOf(addr.detected) !== currentKey ? addr.detected : null) ??
    unknownMajority(addr, items) ??
    (known && !addr.past.includes(siteKeyOf(known) as string) ? known : null) ??
    addr.current
  const toKey = siteKeyOf(to)
  const count = items.filter((i) =>
    [i.source_url, i.read_url].some((u) => isNtUrl(u, addr) && siteKeyOf(u) !== toKey)
  ).length
  return toKey !== currentKey || count > 0 ? { to, count } : null
}
