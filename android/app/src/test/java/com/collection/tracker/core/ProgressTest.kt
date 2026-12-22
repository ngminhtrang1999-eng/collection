package com.collection.tracker.core

import com.collection.tracker.core.progress.chapterNumFromUrl
import com.collection.tracker.core.progress.formatChapterNumber
import com.collection.tracker.core.progress.nextProgress
import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressTest {
    @Test
    fun nextProgressHandlesDecimalsAndCap() {
        assertEquals(13.0, nextProgress(12.5, 20.0), 0.0)
        assertEquals(13.0, nextProgress(12.5, 13.0), 0.0)
        assertEquals(12.0, nextProgress(12.0, 12.0), 0.0)
    }

    @Test
    fun chapterNumberComesFromLinkNotStoryNumber() {
        assertEquals(12.5, chapterNumFromUrl("https://site.test/truyen/one/chapter-12.5"), 0.0)
        assertEquals(1234.0, chapterNumFromUrl("https://site.test/truyen/one/chapter-1,234"), 0.0)
        assertEquals(0.0, chapterNumFromUrl("https://site.test/truyen/solo-leveling-2"), 0.0)
        assertEquals(10.0, chapterNumFromUrl("https://site.test/truyen/one/10"), 0.0)
    }

    @Test
    fun chapterLabelIsCompact() {
        assertEquals("5", formatChapterNumber(5.0))
        assertEquals("12.5", formatChapterNumber(12.5))
    }

    @Test
    fun chapterNumberMatchesPcUnicodeCaseAndUnlimitedDigits() {
        // PC dùng cờ `iu`: chữ hoa tiếng Việt vẫn khớp keyword.
        assertEquals(12.0, chapterNumFromUrl("https://site.test/truyen/one/CHƯƠNG-12"), 0.0)
        // Khoảng trắng Unicode (NBSP) giữa keyword và số, như `\s` của JS.
        assertEquals(12.0, chapterNumFromUrl("https://site.test/truyen/one/chapter 12"), 0.0)
        // Segment số trần không giới hạn 5 chữ số như PC.
        assertEquals(123456.0, chapterNumFromUrl("https://site.test/truyen/one/123456"), 0.0)
        // Lặp mọi match tới khi gặp số > 0, không dừng ở match đầu (chapter-0).
        assertEquals(7.0, chapterNumFromUrl("https://site.test/truyen/one/chapter-0/chapter-7"), 0.0)
    }
}
