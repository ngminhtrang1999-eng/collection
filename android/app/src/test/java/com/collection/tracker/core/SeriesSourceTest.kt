package com.collection.tracker.core

import com.collection.tracker.core.source.FailReasons
import com.collection.tracker.core.source.SeriesSource
import com.collection.tracker.core.source.SourceError
import com.collection.tracker.core.source.SourceHttp
import com.collection.tracker.core.source.chapterNumberFromText
import com.collection.tracker.core.source.lastPageUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.jsoup.Jsoup
import java.util.concurrent.TimeUnit

class SeriesSourceTest {
    private lateinit var server: MockWebServer
    private lateinit var source: SeriesSource

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
        source = SeriesSource(SourceHttp(client))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun chapterNumbersHandleDecimalsCommasAndIgnoreDecoys() {
        assertEquals(12.5, chapterNumberFromText("Chương 12.5")!!, 0.0)
        assertEquals(1234.0, chapterNumberFromText("Chapter 1,234")!!, 0.0)
        assertNull(chapterNumberFromText("Step 3000"))
    }

    @Test
    fun chapterKeywordMatchesUppercaseVietnamese() {
        assertEquals(12.0, chapterNumberFromText("CHƯƠNG 12")!!, 0.0)
        assertEquals(3.0, chapterNumberFromText("TẬP 3")!!, 0.0)
    }

    @Test
    fun lastPageUrlReplacesExistingPageParamLikePc() {
        val doc = Jsoup.parse("""<a href="?page=9">Trang cuối</a>""", "https://site.test/truyen/abc")
        assertEquals("https://site.test/truyen/abc?page=9", lastPageUrl(doc, "https://site.test/truyen/abc?page=2"))
        assertEquals("https://site.test/truyen/abc?page=9", lastPageUrl(doc, "https://site.test/truyen/abc"))
    }

    @Test
    fun scansFirstAndLastPaginationPagesAndTakesMaximum() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (request.requestUrl?.queryParameter("page") == "2") {
                    MockResponse().setResponseCode(200).setBody(
                        """<a href="/truyen/abc/chapter-11">Chương 11</a>
                           <a href="/truyen/abc/chapter-12.5">Chương 12.5</a>"""
                    )
                } else {
                    MockResponse().setResponseCode(200).setBody(
                        """<a href="/truyen/abc/chapter-5">Chương 5</a>
                           <a href="/truyen/abc/chapter-6">Chương 6</a>
                           <a href="https://other.example/truyen/abc/chapter-999">Chương 999</a>
                           <a href="/truyen/abc-khac/chapter-888">Chương 888</a>
                           <a href="?page=2">Trang cuối</a>"""
                    )
                }
            }
        }
        val seriesUrl = server.url("/truyen/abc").toString()
        assertEquals(12.5, source.scanSeriesLatest(seriesUrl), 0.0)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun noChapterAnchorsIsNoDataNotZeroNewChapters() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html><body>Chương 999 ở chữ body</body></html>"))
        val error = runCatching { source.scanSeriesLatest(server.url("/truyen/abc").toString()) }.exceptionOrNull() as SourceError
        assertEquals(FailReasons.NO_DATA, error.reason)
    }

    @Test
    fun http500AndCloudflareAreClassified() {
        server.enqueue(MockResponse().setResponseCode(500))
        var error = runCatching { source.scanSeriesLatest(server.url("/truyen/a").toString()) }.exceptionOrNull() as SourceError
        assertEquals(FailReasons.HTTP, error.reason)
        server.enqueue(MockResponse().setResponseCode(503).setBody("<title>Just a moment...</title>"))
        error = runCatching { source.scanSeriesLatest(server.url("/truyen/b").toString()) }.exceptionOrNull() as SourceError
        assertEquals(FailReasons.BLOCKED, error.reason)
    }

    @Test
    fun adjacentNextChapterFollowsPcSelectorsAndRejectsForeignDomain() {
        val chapterUrl = server.url("/truyen/abc/chapter-12").toString()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """<a id="next_chap" href="/truyen/abc/chapter-12.5">Chương sau</a>"""
            )
        )
        assertEquals(server.url("/truyen/abc/chapter-12.5").toString(), source.adjacentChapterUrl(chapterUrl, "next"))

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """<a rel="next" href="https://ads.example/truyen/abc/chapter-13">Chương sau</a>"""
            )
        )
        assertNull(source.adjacentChapterUrl(chapterUrl, "next"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("""<a rel="prev" href="#">Trước</a>"""))
        assertNull(source.adjacentChapterUrl(chapterUrl, "prev"))
        assertTrue(server.takeRequest(1, TimeUnit.SECONDS)!!.path!!.startsWith("/truyen/abc/chapter-12"))
    }
}
