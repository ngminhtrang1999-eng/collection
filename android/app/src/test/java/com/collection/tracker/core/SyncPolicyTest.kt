package com.collection.tracker.core

import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.model.ItemStatus
import com.collection.tracker.core.source.FailReasons
import com.collection.tracker.core.source.FollowedComic
import com.collection.tracker.core.source.HostBreaker
import com.collection.tracker.core.source.SourceError
import com.collection.tracker.core.source.asHostFailure
import com.collection.tracker.core.source.syncPatch
import com.collection.tracker.core.source.withScanFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPolicyTest {
    private fun hit(overrides: CollectionItem.() -> CollectionItem = { this }) = CollectionItem(
        id = 1,
        type = "comic",
        title = "X",
        coverUrl = "https://old.cover/x.jpg",
        sourceUrl = "https://nettruyen.gg/truyen-tranh/x",
        readUrl = "https://nettruyen.gg/truyen-tranh/x/chuong-10",
        adapter = "nettruyen",
        current = 10.0,
        latest = 10.0,
        status = ItemStatus.WATCHING
    ).overrides()

    private fun comic(overrides: FollowedComic.() -> FollowedComic = { this }) = FollowedComic(
        title = "X",
        url = "https://nettruyen.gg/truyen-tranh/x",
        cover = null,
        unread = false,
        current = 10.0,
        currentUrl = "https://nettruyen.gg/truyen-tranh/x/chuong-10",
        latest = 10.0,
        latestUrl = "https://nettruyen.gg/truyen-tranh/x/chuong-10"
    ).overrides()

    @Test
    fun nothingChangedProducesEmptyPatch() {
        assertTrue(syncPatch(hit(), comic(), null).isEmpty())
    }

    @Test
    fun latestForwardOnlyAndCurrentMovesOnlyForward() {
        assertEquals(12.0, syncPatch(hit(), comic { copy(latest = 12.0) }, null).latest)
        assertNull(syncPatch(hit { copy(latest = 20.0) }, comic { copy(latest = 15.0) }, null).latest)
        val backward = comic { copy(current = 5.0, currentUrl = "https://nettruyen.gg/truyen-tranh/x/chuong-5") }
        val patch = syncPatch(hit { copy(latest = 20.0) }, backward, null)
        assertNull(patch.current)
        assertNull(patch.readUrl)
    }

    @Test
    fun completedIsNeverModifiedAndCoverFilledOnlyOnce() {
        val done = hit { copy(status = ItemStatus.COMPLETED, current = 3.0, latest = 3.0, coverUrl = null) }
        assertTrue(syncPatch(done, comic { copy(current = 50.0, latest = 90.0, cover = "c.jpg") }, "data:x").isEmpty())
        val missingCover = hit { copy(coverUrl = null) }
        assertEquals("data:file", syncPatch(missingCover, comic { copy(cover = "https://cdn/x.jpg") }, "data:file").coverUrl)
        assertNull(syncPatch(hit(), comic { copy(cover = "https://cdn/x.jpg") }, "data:file").coverUrl)
    }

    @Test
    fun decimalChapterAndNullCurrentUrlAreHandled() {
        val patch = syncPatch(
            hit { copy(current = 12.5, latest = 12.5) },
            comic { copy(current = 13.5, latest = 13.5, currentUrl = "https://nettruyen.gg/x/chuong-13-5") },
            null
        )
        assertEquals(13.5, patch.current)
        assertEquals("https://nettruyen.gg/x/chuong-13-5", patch.readUrl)
        val withoutUrl = syncPatch(hit { copy(readUrl = null) }, comic { copy(current = 12.0, currentUrl = null, latest = 12.0) }, null)
        assertEquals(12.0, withoutUrl.current)
        assertNull(withoutUrl.readUrl)
    }

    @Test
    fun failedScanChangesErrorFieldsButNeverLatest() {
        val item = hit { copy(latest = 27.0, failCount = 2) }
        val failed = item.withScanFailure(SourceError(FailReasons.UNREACHABLE, "Không kết nối được").asHostFailure(), 999)
        assertEquals(27.0, failed.latest, 0.0)
        assertEquals(FailReasons.UNREACHABLE, failed.checkReason)
        assertEquals(3, failed.failCount)
        assertEquals(999L, failed.lastChecked)
    }

    @Test
    fun hostBreakerOpensOnSecondHostFailureAndFirstLoginFailure() {
        val breaker = HostBreaker()
        val unreachable = SourceError(FailReasons.UNREACHABLE, "Không kết nối được")
        breaker.recordFailure("site.test", unreachable)
        assertFalse(breaker.isOpen("site.test"))
        breaker.recordFailure("site.test", unreachable)
        assertTrue(breaker.isOpen("site.test"))
        breaker.reset()
        breaker.recordFailure("nettruyen.gg", SourceError(FailReasons.LOGIN, "Cần đăng nhập lại NetTruyen"))
        assertTrue(breaker.isOpen("nettruyen.gg"))
        breaker.recordFailure("other.test", SourceError(FailReasons.HTTP, "HTTP 500"))
        assertFalse(breaker.isOpen("other.test"))
    }
}
