/**
 * Toasts must not show `Error: Error invoking remote method 'x': Error: ...`.
 * Peels those wrappers off and returns the message the user can actually act on.
 */
export function errorText(e: unknown): string {
  let s = (e instanceof Error ? e.message : String(e)).trim()
  for (let i = 0; i < 4 && s; i++) {
    const next = s
      .replace(/^Error invoking remote method '[^']*':\s*/i, '')
      .replace(/^[\w$]*Error:\s*/, '')
      .trim()
    if (next === s) break
    s = next
  }
  return s || 'Lỗi không xác định'
}
