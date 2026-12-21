package com.collection.tracker.core

import com.collection.tracker.core.data.BackupExporter
import com.collection.tracker.core.data.BackupFormatException
import com.collection.tracker.core.data.BackupParser
import com.collection.tracker.core.data.ImportPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupImportTest {
    private fun backup(vararg entries: String): String =
        """{"app":"collection","version":2,"exported_at":1,"items":[${entries.joinToString(",")}]}"""

    @Test
    fun validFileReadsVietnameseAndDecimalChapter() {
        val parsed = BackupParser.parse(
            backup(
                """{"type":"comic","title":"  Đấu Trí Với Thần Linh  ","status":"watching","current":12.5,"latest":20,"cover_url":"https://img.test/a.jpg","source_url":"https://nettruyen.gg/truyen-tranh/than-linh","read_url":"https://nettruyen.gg/truyen-tranh/than-linh/chuong-12-5","total":30,"note":"Đọc lúc rảnh","muted":1,"created_at":111,"updated_at":222}"""
            )
        )
        assertEquals(0, parsed.invalid)
        assertEquals(1, parsed.items.size)
        val item = parsed.items.single()
        assertEquals("Đấu Trí Với Thần Linh", item.title)
        assertEquals(12.5, item.current, 0.0)
        assertEquals(20.0, item.latest, 0.0)
        assertEquals("Đọc lúc rảnh", item.note)
        assertEquals(1, item.muted)
        assertEquals(111L, item.createdAt)
        assertEquals(222L, item.updatedAt)
        assertEquals(30.0, item.total!!, 0.0)
    }

    @Test
    fun bareArrayAndVersionOneAreAccepted() {
        val bare = BackupParser.parse("""[{"type":"ln","title":"Một Truyện"}]""")
        assertEquals(1, bare.items.size)
        assertEquals("watching", bare.items.single().status)
        val v1 = BackupParser.parse("""{"version":1,"items":[{"type":"movie","title":"Phim Hay"}]}""")
        assertEquals(1, v1.items.size)
    }

    @Test
    fun brokenJsonAndWrongShapeThrowVietnameseErrors() {
        val broken = runCatching { BackupParser.parse("{broken") }.exceptionOrNull()
        assertTrue(broken is BackupFormatException)
        assertEquals("File backup không phải JSON hợp lệ", broken?.message)
        assertEquals(
            "File backup không đúng phiên bản",
            runCatching { BackupParser.parse("""{"version":3,"items":[]}""") }.exceptionOrNull()?.message
        )
        assertEquals(
            "File backup không đúng định dạng",
            runCatching { BackupParser.parse("null") }.exceptionOrNull()?.message
        )
    }

    @Test
    fun invalidEntriesAreSkippedAndCounted() {
        val parsed = BackupParser.parse(
            backup(
                """{"type":"comic","title":"Mục Tốt"}""",
                """{"type":"game","title":"Loại Lạ"}""",
                """{"type":"ln","title":"   "}""",
                "null",
                "42",
                """{"type":"comic","title":"Thiếu Dấu","source_url":"file:///etc/passwd"}"""
            )
        )
        assertEquals(2, parsed.items.size)
        assertEquals(4, parsed.invalid)
        assertNull(parsed.items.last().sourceUrl)
    }

    @Test
    fun onlyHttpAndHttpsLinksSurvive() {
        val parsed = BackupParser.parse(
            backup(
                """{"type":"comic","title":"A","source_url":"javascript:alert(1)","read_url":"file:///x","cover_url":"data:text/html,<b>"}""",
                """{"type":"comic","title":"B","source_url":"http://site.test/x","read_url":"https://site.test/chap-1","cover_url":"data:image/jpeg;base64,/9j/4AAQ"}"""
            )
        )
        val a = parsed.items[0]
        assertNull(a.sourceUrl)
        assertNull(a.readUrl)
        assertNull(a.coverUrl)
        val b = parsed.items[1]
        assertEquals("http://site.test/x", b.sourceUrl)
        assertEquals("https://site.test/chap-1", b.readUrl)
        assertEquals("data:image/jpeg;base64,/9j/4AAQ", b.coverUrl)
    }

    @Test
    fun importingTwiceDoesNotDuplicateByNormalisedUrlOrTypeTitle() {
        val first = BackupParser.parse(
            backup(
                """{"type":"comic","title":"Truyện Một","source_url":"https://Nettruyen.gg/truyen-tranh/mot/"}""",
                """{"type":"ln","title":"Truyện  Một","source_url":null}"""
            )
        ).items
        val existing = first.mapIndexed { index, item -> item.copy(id = index + 1L) }
        val second = BackupParser.parse(
            backup(
                """{"type":"ln","title":"Truyện Hai","source_url":"https://nettruyen.gg/truyen-tranh/mot"}""",
                """{"type":"ln","title":"truyện   một"}""",
                """{"type":"comic","title":"Mới","source_url":"https://nettruyen.gg/truyen-tranh/moi"}"""
            )
        ).items
        val plan = ImportPlanner.plan(existing, second)
        assertEquals(1, plan.fresh.size)
        assertEquals("Mới", plan.fresh.single().title)
        assertEquals(2, plan.skipped)
    }

    @Test
    fun exportRoundTripUsesVersionTwoAndDropsDeletedItems() {
        val parsed = BackupParser.parse(
            backup("""{"type":"comic","title":"Còn Sống","current":12.5,"latest":20,"note":"Ghi chú"}""")
        ).items.single()
        val exported = BackupExporter.export(
            listOf(parsed.copy(id = 1, createdAt = 10, updatedAt = 20, metaAt = 20), parsed.copy(id = 2, title = "Đã Xoá", deletedAt = 30)),
            now = 999,
            inlineCover = { it }
        )
        assertTrue(exported.contains("\"version\": 2"))
        assertFalse(exported.contains("Đã Xoá"))
        val round = BackupParser.parse(exported)
        assertEquals(1, round.items.size)
        assertEquals("Còn Sống", round.items.single().title)
        assertEquals(12.5, round.items.single().current, 0.0)
        assertNotNull(round.items.single().note)
    }
}
