package com.collection.tracker.core

import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.source.AdBlockList
import com.collection.tracker.core.source.chapterOfSameStory
import com.collection.tracker.core.source.readingUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderPolicyTest {
    private val item = CollectionItem(
        id = 1,
        type = "comic",
        title = "Một Truyện",
        sourceUrl = "https://nettruyen.gg/truyen-tranh/one-piece",
        readUrl = "https://nettruyen.gg/truyen-tranh/one-piece/chuong-12-5",
        current = 12.5,
        latest = 20.0
    )

    @Test
    fun ownStoryChapterUrlUpdatesForwardAndCarriesReadUrl() {
        val next = "https://nettruyen.gg/truyen-tranh/one-piece/chuong-13"
        val update = readingUpdate(item, next)
        assertNotNull(update)
        assertEquals(13.0, update!!.current, 0.0)
        assertEquals(next, update.readUrl)
        assertEquals(13.0, chapterOfSameStory(item.sourceUrl, next)!!, 0.0)
    }

    @Test
    fun reopeningOldChapterNeverLowersProgress() {
        val old = "https://nettruyen.gg/truyen-tranh/one-piece/chuong-10"
        assertNull(readingUpdate(item, old))
        val same = "https://nettruyen.gg/truyen-tranh/one-piece/chuong-12-5"
        assertNull(readingUpdate(item, same))
        assertNull(readingUpdate(item.copy(readUrl = old), same))
    }

    @Test
    fun sameChapterWithAnotherResumeLinkUpdatesOnlyLink() {
        val another = "https://www.nettruyen.gg/truyen-tranh/one-piece/chuong-12.5.html"
        val update = readingUpdate(item, another)
        assertNotNull(update)
        assertEquals(12.5, update!!.current, 0.0)
        assertEquals(another, update.readUrl)
    }

    @Test
    fun otherStoryOrOtherHostNeverChangesProgress() {
        assertNull(readingUpdate(item, "https://nettruyen.gg/truyen-tranh/one-piece-2/chuong-99"))
        assertNull(readingUpdate(item, "https://nettruyen.gg/truyen-tranh/other/chuong-99"))
        assertNull(readingUpdate(item, "https://truyenqq.example/truyen-tranh/one-piece/chuong-99"))
        assertNull(chapterOfSameStory(null, "https://nettruyen.gg/truyen-tranh/one-piece/chuong-13"))
    }

    @Test
    fun adDomainListIsOneSmallListAndBlocksSubdomainsOnly() {
        assertTrue(AdBlockList.isAdHost("ads.doubleclick.net"))
        assertTrue(AdBlockList.isAdHost("DOUBLECLICK.NET"))
        assertFalse(AdBlockList.isAdHost("notdoubleclick.net"))
        assertFalse(AdBlockList.isAdHost("nettruyen.gg"))
    }

    @Test
    fun resumesUnfinishedChapterInsteadOfSkippingAhead() {
        val item = com.collection.tracker.core.model.CollectionItem(
            type = "comic", title = "X", sourceUrl = "https://nettruyen.gg/truyen-tranh/x",
            readUrl = "https://nettruyen.gg/truyen-tranh/x/chuong-9", current = 9.0, latest = 12.0
        )
        org.junit.Assert.assertEquals(item.readUrl, com.collection.tracker.core.source.resumeUrl(item) { true })
        org.junit.Assert.assertNull(com.collection.tracker.core.source.resumeUrl(item) { false })
        // đã tự sửa số chương thì link cũ không còn là chương đang đọc
        org.junit.Assert.assertNull(com.collection.tracker.core.source.resumeUrl(item.copy(current = 10.0)) { true })
    }
}
