package com.collection.tracker.core

import com.collection.tracker.core.sync.SyncItem
import com.collection.tracker.core.sync.SyncMerge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SyncMergeVectorsTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val root: JsonObject by lazy {
        val path = System.getProperty("sync.vectors") ?: "../../shared-tests/sync-vectors.json"
        val file = File(path).let { if (it.isAbsolute) it else File(it.absolutePath) }
        json.parseToJsonElement(file.readText()).jsonObject
    }

    private fun item(element: kotlinx.serialization.json.JsonElement): SyncItem =
        json.decodeFromJsonElement(SyncItem.serializer(), element)

    private fun list(element: kotlinx.serialization.json.JsonElement): List<SyncItem> =
        element.jsonArray.map { item(it) }

    @Test
    fun bothSidesProduceExactExpectedResultForEverySharedVector() {
        val cases: JsonArray = root.getValue("cases").jsonArray
        assertTrue("Phải có bộ vector chung", cases.size >= 20)
        for (case in cases.map { it.jsonObject }) {
            val name = case.getValue("name").jsonPrimitive.content
            val kind = case.getValue("kind").jsonPrimitive.content
            val localIsPc = case.getValue("local_is_pc").jsonPrimitive.boolean
            val localNode = case.getValue("local")
            val remoteNode = case.getValue("remote")
            val expectedNode = case.getValue("expected")
            if (kind == "item") {
                val local = item(localNode)
                val remote = item(remoteNode)
                val expected = item(expectedNode)
                assertEquals(name, expected, SyncMerge.mergeItem(local, remote, localIsPc))
                assertEquals(name, expected, SyncMerge.mergeItem(remote, local, !localIsPc))
                assertEquals(name, expected, SyncMerge.mergeItem(expected, expected, localIsPc))
                assertEquals(name, expected, SyncMerge.mergeItem(expected, expected, true))
                assertEquals(name, expected, SyncMerge.mergeItem(expected, expected, false))
                assertEquals(name, expected, SyncMerge.mergeItem(expected, remote, localIsPc))
            } else {
                val local = list(localNode)
                val remote = list(remoteNode)
                val expected = list(expectedNode)
                val expectedNewDeletions = case.getValue("expected_new_deletions").jsonPrimitive.int
                val actual = SyncMerge.mergeCollections(local, remote, localIsPc)
                assertEquals(name, expected, actual.items)
                assertEquals(name, expectedNewDeletions, actual.newDeletions)

                val reversed = SyncMerge.mergeCollections(remote, local, !localIsPc)
                assertEquals(name, expected, reversed.items)

                val again = SyncMerge.mergeCollections(actual.items, remote, localIsPc)
                assertEquals(name, expected, again.items)
                assertEquals(name, 0, again.newDeletions)
                assertEquals(
                    name,
                    expected,
                    SyncMerge.mergeCollections(actual.items, actual.items, localIsPc).items
                )
            }
        }
    }

    @Test
    fun clockSkewLimitIsFiveMinutesAndCheckIsSymmetric() {
        val pc = 1_800_000_000_000L
        assertFalse(SyncMerge.clockSkewTooLarge(pc + 300_000, pc))
        assertFalse(SyncMerge.clockSkewTooLarge(pc - 300_000, pc))
        assertTrue(SyncMerge.clockSkewTooLarge(pc + 300_001, pc))
        assertTrue(SyncMerge.clockSkewTooLarge(pc, pc + 300_001))
        assertFalse(SyncMerge.clockSkewTooLarge(pc, pc))
    }
}
