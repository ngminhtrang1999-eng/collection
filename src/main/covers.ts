import { app } from 'electron'
import { existsSync, mkdirSync, readFileSync, renameSync, unlinkSync, writeFileSync } from 'fs'
import { readFile } from 'fs/promises'
import { join } from 'path'
import {
  coverFileName,
  coverRef,
  fileFromCoverRef,
  mimeForExt,
  parseDataImage
} from './cover-name'

/**
 * Cover images live as files under <userData>/covers/ instead of as multi-megabyte
 * base64 strings inside the database. The DB keeps only `cover://img/<name>` references,
 * served back by the cover:// protocol registered in index.ts.
 *
 * Files in covers/ are NEVER deleted automatically: the daily snapshots in backups/
 * can be restored over collection.db at any time, and their rows still reference
 * these names. A leftover file costs disk; a missing one loses a cover after a restore.
 */

const coversDir = (): string => join(app.getPath('userData'), 'covers')

const extOf = (file: string): string => file.slice(file.lastIndexOf('.') + 1)

/**
 * A data:image/... URL → its file under covers/ → the `cover://img/<name>` reference.
 * Every other value (http(s) URL, existing reference, junk) is returned unchanged.
 * The file is written under a temp name and renamed into place, so a half-written
 * file can never be found under its final name. If the write fails the original data
 * URL comes back instead: a cover is never lost to a disk error.
 */
export function storeCover(value: string | null): string | null {
  if (!value) return null
  const img = parseDataImage(value)
  if (!img) return value
  const name = coverFileName(img.mime, img.bytes)
  const dir = coversDir()
  const file = join(dir, name)
  if (existsSync(file)) return coverRef(name)
  const tmp = `${file}.tmp`
  try {
    mkdirSync(dir, { recursive: true })
    writeFileSync(tmp, img.bytes)
    renameSync(tmp, file)
    return coverRef(name)
  } catch (e) {
    try {
      unlinkSync(tmp)
    } catch {
      /* nothing to clean up; a leftover .tmp is overwritten next time */
    }
    // another write may have created the same content meanwhile — the ref is valid anyway
    if (existsSync(file)) return coverRef(name)
    console.warn('cover save failed, keeping the inline image:', e)
    return value
  }
}

/**
 * The reverse of storeCover, for export: a reference becomes the data URL again so the
 * JSON file stays self-contained. A missing file becomes null — export without a cover
 * rather than a dead reference to a machine that no longer exists.
 */
export function inlineCover(value: string | null): string | null {
  if (!value) return null
  const file = fileFromCoverRef(value)
  if (!file) return value
  try {
    const bytes = readFileSync(join(coversDir(), file))
    const mime = mimeForExt(extOf(file)) ?? 'image/jpeg' // the ref regex guarantees one of five
    return `data:${mime};base64,${bytes.toString('base64')}`
  } catch {
    return null
  }
}

/** Bytes + content type for the cover:// protocol handler; null = not ours or gone → 404. */
export async function readCoverFor(
  url: string
): Promise<{ bytes: Buffer; mime: string } | null> {
  const file = fileFromCoverRef(url)
  if (!file) return null
  try {
    const bytes = await readFile(join(coversDir(), file))
    return { bytes, mime: mimeForExt(extOf(file)) ?? 'application/octet-stream' }
  } catch {
    return null
  }
}
