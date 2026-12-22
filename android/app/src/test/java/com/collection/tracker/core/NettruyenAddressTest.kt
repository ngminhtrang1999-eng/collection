package com.collection.tracker.core

import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.source.NettruyenAddress
import com.collection.tracker.core.source.NettruyenMove
import com.collection.tracker.core.source.movedOrigin
import com.collection.tracker.core.source.nettruyenOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Cùng các tình huống với `test/nt-address.test.mjs` của PC. */
class NettruyenAddressTest {
    private val gg = "https://nettruyen.gg"
    private val hi = "https://hinettruyen.com"
    private val x = "https://moi.example"

    private fun comic(host: String, adapter: String? = "nettruyen") = CollectionItem(
        type = "comic",
        title = "A",
        sourceUrl = "$host/truyen-tranh/a",
        readUrl = "$host/truyen-tranh/a/chuong-1",
        adapter = adapter
    )

    @Test
    fun manualAddressIsNormalisedAndBadOnesRejected() {
        assertEquals("https://nettruyen.example", nettruyenOrigin(" NetTruyen.example/abc "))
        assertEquals("https://nettruyen.example", nettruyenOrigin("http://nettruyen.example"))
        assertEquals("http://localhost:8099", nettruyenOrigin("http://localhost:8099/x"))
        for (bad in listOf("", "abc", "ftp://a.com", "javascript:alert(1)", "a b.com", "https://u:p@a.com")) {
            assertNull(bad, nettruyenOrigin(bad))
        }
    }

    @Test
    fun onlySamePathOrHomeCountsAsMove() {
        val asked = "$gg/Secure/ComicFollowed.aspx?page=1"
        assertEquals(hi, movedOrigin(asked, "$hi/Secure/ComicFollowed.aspx?page=1"))
        assertEquals(hi, movedOrigin(asked, "$hi/"))
        assertNull(movedOrigin(asked, "$hi/", allowHome = false))
        assertNull(movedOrigin(asked, "https://chan.example/warning.html"))
        assertNull(movedOrigin(asked, "https://www.nettruyen.gg/Secure/ComicFollowed.aspx"))
    }

    @Test
    fun proposals() {
        assertEquals(NettruyenMove(hi, 1), NettruyenAddress(gg).proposal(listOf(comic(gg), comic("https://khac.example", null))))
        assertEquals(NettruyenMove(x, 1), NettruyenAddress(detected = x).proposal(listOf(comic(hi))))
        assertNull(NettruyenAddress(detected = hi).proposal(listOf(comic(hi))))
        assertNull(NettruyenAddress().proposal(emptyList()))
        assertEquals(NettruyenMove(hi, 1), NettruyenAddress().proposal(listOf(comic(gg), comic(hi))))
        assertNull(NettruyenAddress(gg, setOf("hinettruyen.com")).proposal(listOf(comic(gg))))
        assertEquals(x, NettruyenAddress().proposal(listOf(comic(x), comic(x), comic(hi)))?.to)
        assertNull(NettruyenAddress().proposal(listOf(comic(x), comic(hi), comic(hi))))
    }

    @Test
    fun rebaseKeepsPathAndLeavesOtherSites() {
        val address = NettruyenAddress(past = setOf("cu.example"))
        assertEquals("$hi/a/chuong-1?x=1#y", address.rebase("$gg/a/chuong-1?x=1#y"))
        assertEquals("$hi/a", address.rebase("https://www.cu.example/a"))
        assertEquals("https://khac.example/a", address.rebase("https://khac.example/a"))
        assertNull(address.rebase(null))
    }
}
