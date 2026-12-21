/**
 * Links handed to the OS browser must be web links. Anything else (file:, javascript:,
 * data:, ms-settings: and friends) is a shell/protocol trick, not a page to read.
 */
export function safeHttpUrl(raw: unknown): string | null {
  if (typeof raw !== 'string') return null
  const s = raw.trim()
  if (!s) return null
  try {
    const u = new URL(s)
    if (u.protocol !== 'http:' && u.protocol !== 'https:') return null
    return u.href
  } catch {
    return null
  }
}
