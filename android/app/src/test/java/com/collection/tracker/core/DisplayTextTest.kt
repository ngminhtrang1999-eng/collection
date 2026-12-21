package com.collection.tracker.core

import com.collection.tracker.core.text.sourceErrorText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayTextTest {
    @Test
    fun netTruyenDisconnectTellsUserToEnableWarpAndNeverLooksLikeNoNewChapters() {
        val message = sourceErrorText(
            "unreachable",
            "Không thể kết nối tới trang",
            "https://nettruyen.gg/truyen-tranh/mot"
        )
        assertEquals("Không vào được NetTruyen. Hãy bật WARP rồi thử lại.", message)
        assertEquals("Không vào được NetTruyen. Hãy bật WARP rồi thử lại.", sourceErrorText("timeout", "Hết giờ", "https://www.nettruyen.gg/x"))
    }

    @Test
    fun loginRedirectAndOtherReasonsHaveActionableVietnameseText() {
        assertEquals("Cần đăng nhập lại NetTruyen", sourceErrorText("login", null, "https://nettruyen.gg/x"))
        assertEquals("Trang truyện không còn tồn tại.", sourceErrorText("gone", null, "https://truyenqq.test/x"))
        assertEquals("Trang nguồn đang gặp lỗi. Hãy thử lại sau.", sourceErrorText("http", "HTTP 500", "https://truyenqq.test/x"))
        assertNull(sourceErrorText(null, null, null))
    }
}
