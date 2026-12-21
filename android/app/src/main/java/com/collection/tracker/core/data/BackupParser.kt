package com.collection.tracker.core.data

import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.model.ItemStatus
import com.collection.tracker.core.model.ItemTypes
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.net.URI
import kotlin.math.truncate

class BackupFormatException(message: String) : Exception(message)

data class ParsedBackup(
    val items: List<CollectionItem>,
    val invalid: Int
)

/** Đọc bản sao lưu của PC: mảng trần hoặc `{ version: 1|2, items: [...] }`. */
object BackupParser {
    private val json = Json { isLenient = false }

    fun parse(text: String): ParsedBackup {
        val root: JsonElement = try {
            json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            throw BackupFormatException("File backup không phải JSON hợp lệ")
        } catch (_: IllegalArgumentException) {
            throw BackupFormatException("File backup không phải JSON hợp lệ")
        }

        val entries = entryList(root)
        val items = ArrayList<CollectionItem>()
        var invalid = 0
        for (entry in entries) {
            val normalised = normalise(entry)
            if (normalised == null) invalid++ else items += normalised
        }
        return ParsedBackup(items, invalid)
    }

    private fun entryList(root: JsonElement): List<JsonElement> {
        if (root is JsonArray) return root
        if (root is JsonObject) {
            val versionElement = root["version"]
            if (versionElement != null && versionElement !is JsonNull) {
                val version = numeric(versionElement)
                if (version == null || (version != 1.0 && version != 2.0)) {
                    throw BackupFormatException("File backup không đúng phiên bản")
                }
            }
            val items = root["items"]
            if (items !is JsonArray) {
                throw BackupFormatException("File backup không có danh sách items")
            }
            return items
        }
        throw BackupFormatException("File backup không đúng định dạng")
    }

    private fun normalise(element: JsonElement): CollectionItem? {
        val e = element as? JsonObject ?: return null
        val title = text(e["title"])?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val type = string(e["type"]) ?: return null
        if (type !in ItemTypes.ALL) return null
        val status = string(e["status"])?.takeIf { it in ItemStatus.ALL } ?: ItemStatus.WATCHING

        val created = timestamp(e["created_at"]) ?: 0
        val updated = timestamp(e["updated_at"]) ?: 0
        val anilist = wholePositive(e["anilist_id"])
        val mutedValue = e["muted"]
        val muted = if (
            mutedValue is JsonPrimitive && !mutedValue.isString &&
            (mutedValue.booleanOrNull == true || mutedValue.doubleOrNull == 1.0)
        ) 1 else 0

        return CollectionItem(
            type = type,
            title = title,
            coverUrl = imageUrl(e["cover_url"]),
            sourceUrl = httpUrl(e["source_url"]),
            readUrl = httpUrl(e["read_url"]),
            anilistId = anilist,
            adapter = text(e["adapter"])?.trim()?.takeIf { it.isNotEmpty() },
            status = status,
            current = nonNegative(e["current"]) ?: 0.0,
            currentLabel = text(e["current_label"])?.trim()?.takeIf { it.isNotEmpty() },
            latest = nonNegative(e["latest"]) ?: 0.0,
            total = nonNegative(e["total"]),
            note = text(e["note"]),
            muted = muted,
            createdAt = created,
            updatedAt = updated
        )
    }

    private fun string(element: JsonElement?): String? {
        val p = element as? JsonPrimitive ?: return null
        return if (p.isString) p.content else null
    }

    private fun text(element: JsonElement?): String? = string(element)

    private fun numeric(element: JsonElement?): Double? {
        val p = element as? JsonPrimitive ?: return null
        if (p.isString) return null
        return p.doubleOrNull?.takeIf { it.isFinite() }
    }

    private fun nonNegative(element: JsonElement?): Double? =
        numeric(element)?.takeIf { it >= 0.0 }

    private fun timestamp(element: JsonElement?): Long? =
        numeric(element)?.takeIf { it > 0.0 }?.toLong()

    private fun wholePositive(element: JsonElement?): Long? {
        val n = numeric(element) ?: return null
        if (!(n > 0.0) || n != truncate(n) || n > Long.MAX_VALUE.toDouble()) return null
        return n.toLong()
    }

    private fun httpUrl(element: JsonElement?): String? {
        val raw = string(element)?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return try {
            val uri = URI(raw)
            val scheme = uri.scheme?.lowercase()
            if ((scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()) raw else null
        } catch (_: Exception) {
            null
        }
    }

    private fun imageUrl(element: JsonElement?): String? {
        val raw = string(element)?.trim().orEmpty()
        if (raw.lowercase().startsWith("data:image/")) return raw
        return httpUrl(element)
    }
}
