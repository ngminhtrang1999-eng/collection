package com.collection.tracker.core.data

import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.model.isDeleted
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Xuất JSON cùng các trường và cấu trúc phiên bản 2 như bản PC. */
object BackupExporter {
    private val json = Json { prettyPrint = true }
    private val numberJson = Json { encodeDefaults = false }

    fun export(
        items: List<CollectionItem>,
        now: Long,
        inlineCover: (String?) -> String?
    ): String {
        val live = items.filter { !it.isDeleted() }
        val array = buildJsonArray {
            for (item in live) {
                add(
                    buildJsonObject {
                        put("type", item.type)
                        put("title", item.title)
                        put("cover_url", inlineCover(item.coverUrl)?.let(::JsonPrimitive) ?: JsonNull)
                        put("source_url", item.sourceUrl?.let(::JsonPrimitive) ?: JsonNull)
                        put("read_url", item.readUrl?.let(::JsonPrimitive) ?: JsonNull)
                        put("anilist_id", item.anilistId?.let(::JsonPrimitive) ?: JsonNull)
                        put("adapter", item.adapter?.let(::JsonPrimitive) ?: JsonNull)
                        put("status", item.status)
                        put("current", number(item.current))
                        put("current_label", item.currentLabel?.let(::JsonPrimitive) ?: JsonNull)
                        put("latest", number(item.latest))
                        put("total", item.total?.let(::number) ?: JsonNull)
                        put("note", item.note?.let(::JsonPrimitive) ?: JsonNull)
                        put("muted", JsonPrimitive(item.muted))
                        put("created_at", JsonPrimitive(item.createdAt))
                        put("updated_at", JsonPrimitive(item.updatedAt))
                    }
                )
            }
        }
        val payload = buildJsonObject {
            put("app", "collection")
            put("version", 2)
            put("exported_at", now)
            put("items", array)
        }
        return json.encodeToString(JsonObject.serializer(), payload)
    }

    private fun number(value: Double): JsonPrimitive =
        if (value.isFinite() && value == value.toLong().toDouble()) {
            JsonPrimitive(value.toLong())
        } else {
            JsonPrimitive(value)
        }
}
