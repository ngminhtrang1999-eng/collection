/** Đọc cookie người dùng dán vào, theo mọi kiểu chép của Edge/Chrome. Không ghi log giá trị nào. */

export interface PastedCookie {
  pairs: [string, string][]
  /** Tên máy chủ của yêu cầu đã chép, null khi chỉ dán riêng chuỗi cookie. */
  host: string | null
}

const BAD = /[\r\n\0]/

function split(header: string): [string, string][] {
  const out: [string, string][] = []
  for (const part of header.split(';')) {
    const idx = part.indexOf('=')
    if (idx <= 0) continue
    const name = part.slice(0, idx).trim()
    const value = part.slice(idx + 1).trim()
    if (name && !/\s/.test(name) && !BAD.test(value)) out.push([name, value])
  }
  return out
}

export function parsePastedCookie(raw: string): PastedCookie {
  let s = raw.trim()
  // "Copy as cURL (cmd)" chèn ^ trước ký tự đặc biệt
  if (/\^["%]/.test(s)) s = s.replace(/\^([\s\S])/g, '$1')
  const link = s.match(/https?:\/\/[^\s'"]+/i)?.[0]
  let host: string | null = null
  try {
    if (link && /^(curl|fetch|invoke-webrequest|\$session)/i.test(s)) host = new URL(link).host
  } catch {
    host = null
  }

  // "Copy as PowerShell": mỗi cookie là một lệnh riêng
  const ps = [...s.matchAll(/Net\.Cookie\(\s*"([^"]+)"\s*,\s*"([^"]*)"/g)]
  if (ps.length) {
    const uri = s.match(/-Uri\s+"([^"]+)"/i)?.[1]
    try {
      if (uri) host = new URL(uri).host
    } catch {
      // giữ host đã tìm được
    }
    return { pairs: ps.map((m) => [m[1], m[2]]), host }
  }

  const quoted = (before: string): string | null =>
    s.match(new RegExp(`${before}\\$?'([^']*)'`, 'i'))?.[1] ??
    s.match(new RegExp(`${before}"((?:[^"\\\\]|\\\\.)*)"`, 'i'))?.[1].replace(/\\(.)/g, '$1') ??
    null
  const fromFlag = quoted('(?:^|\\s)(?:-b|--cookie)\\s+')
  if (fromFlag) return { pairs: split(fromFlag), host }
  // cURL không kèm cookie: đừng nhầm phần khác của lệnh thành cookie
  const header = s.match(/(?:^|['"\s])cookie:?\s*([^'"\r\n]+)/i)?.[1]
  if (/^curl\s/i.test(s)) return { pairs: header ? split(header) : [], host }
  return { pairs: split((header ?? s).replace(/^['"]|['"]$/g, '')), host }
}
