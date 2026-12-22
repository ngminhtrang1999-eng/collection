package com.collection.tracker.core.sync

import com.collection.tracker.core.model.ItemStatus
import com.collection.tracker.core.model.ItemTypes
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.net.URI
import java.util.Locale
import kotlin.math.truncate

data class SanitizedSyncItems(val items: List<SyncItem>, val invalid: Int)

/** Kiểm tra mọi trường nhận qua mạng giống lúc nhập file; mục hỏng bị bỏ và đếm. */
object SyncItemSanitizer {
    private val uuid = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE)

    fun parseArray(element: JsonElement?, now: Long = System.currentTimeMillis()): SanitizedSyncItems {
        if (element !is JsonArray) return SanitizedSyncItems(emptyList(), 1)
        val out = ArrayList<SyncItem>()
        var invalid = 0
        for (entry in element) {
            val safe = sanitize(entry, now)
            if (safe == null) invalid++ else out += safe
        }
        return SanitizedSyncItems(out, invalid)
    }

    fun sanitize(element: JsonElement, now: Long = System.currentTimeMillis()): SyncItem? {
        val obj = element as? JsonObject ?: return null
        val syncId = string(obj["sync_id"])?.trim()?.lowercase(Locale.ROOT) ?: return null
        if (!uuid.matches(syncId)) return null
        val title = string(obj["title"])?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val type = string(obj["type"])?.takeIf { it in ItemTypes.ALL } ?: return null
        val status = string(obj["status"])?.takeIf { it in ItemStatus.ALL } ?: ItemStatus.WATCHING
        val updatedRaw = stamp(obj["updated_at"])
        val createdRaw = stamp(obj["created_at"])
        val metaRaw = nonNeg(obj["meta_at"])?.toLong()
        val updatedAt = updatedRaw ?: metaRaw ?: createdRaw ?: now
        val createdAt = createdRaw ?: updatedAt
        val metaAt = metaRaw ?: updatedAt
        val mutedValue = obj["muted"]
        val muted = if (
            mutedValue is JsonPrimitive && !mutedValue.isString &&
            (mutedValue.booleanOrNull == true || mutedValue.doubleOrNull == 1.0)
        ) 1 else 0
        val anilistRaw = nonNeg(obj["anilist_id"])
        val anilistId = anilistRaw?.takeIf { it == truncate(it) && it <= Long.MAX_VALUE.toDouble() }?.toLong()
        return SyncItem(
            syncId = syncId,
            type = type,
            title = title,
            sourceUrl = httpUrl(obj["source_url"]),
            readUrl = httpUrl(obj["read_url"]),
            anilistId = anilistId,
            adapter = string(obj["adapter"])?.trim()?.takeIf { it.isNotEmpty() },
            status = status,
            current = nonNeg(obj["current"]) ?: 0.0,
            currentLabel = string(obj["current_label"])?.trim()?.takeIf { it.isNotEmpty() },
            latest = nonNeg(obj["latest"]) ?: 0.0,
            latestAt = stamp(obj["latest_at"]),
            total = nonNeg(obj["total"]),
            note = string(obj["note"]),
            muted = muted,
            createdAt = createdAt,
            updatedAt = updatedAt,
            progressRev = (nonNeg(obj["progress_rev"]) ?: 0.0).toInt(),
            metaAt = metaAt,
            deletedAt = stamp(obj["deleted_at"])
        )
    }

    private fun string(element: JsonElement?): String? {
        val p = element as? JsonPrimitive ?: return null
        return if (p.isString) p.content else null
    }

    private fun number(element: JsonElement?): Double? {
        val p = element as? JsonPrimitive ?: return null
        if (p.isString) return null
        return p.doubleOrNull?.takeIf { it.isFinite() }
    }

    private fun nonNeg(element: JsonElement?): Double? = number(element)?.takeIf { it >= 0.0 }

    private fun stamp(element: JsonElement?): Long? =
        number(element)?.takeIf { it > 0.0 && it <= Long.MAX_VALUE.toDouble() }?.toLong()

    private fun httpUrl(element: JsonElement?): String? {
        val raw = string(element)?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return try {
            val uri = URI(raw)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            if ((scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()) raw else null
        } catch (_: Exception) {
            null
        }
    }
}
