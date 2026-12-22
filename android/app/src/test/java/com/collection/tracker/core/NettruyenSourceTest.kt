package com.collection.tracker.core

import com.collection.tracker.core.source.FailReasons
import com.collection.tracker.core.source.NettruyenAddress
import com.collection.tracker.core.source.NettruyenAddressBook
import com.collection.tracker.core.source.NettruyenSource
import com.collection.tracker.core.source.SourceError
import com.collection.tracker.core.source.SourceHttp
import com.collection.tracker.core.text.sourceErrorText
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class NettruyenSourceTest {
    private lateinit var server: MockWebServer
    private lateinit var source: NettruyenSource
    private lateinit var book: FakeBook

    private class FakeBook(var value: NettruyenAddress) : NettruyenAddressBook {
        override fun address() = value
        override fun setDetected(origin: String?) {
            value = value.copy(detected = origin)
        }
    }

    private fun client(): OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        book = FakeBook(NettruyenAddress(server.url("/").toString().trimEnd('/')))
        source = NettruyenSource(SourceHttp(client()), book)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun pageHtml(page: Int, total: Int): String = """
        <html><body>
        <div class="comics-followed"><table><tbody>
          <tr class="${if (page == 1) "unread" else ""}">
            <td><a class="image" href="/truyen-tranh/truyen-$page"><img data-original="/images/$page.jpg"></a></td>
            <td><a class="comic-name" href="/truyen-tranh/truyen-$page">Truyện số $page</a></td>
            <td class="nowrap chapter"><a href="/truyen-tranh/truyen-$page/chuong-$page.5">Chương $page.5</a></td>
            <td class="nowrap chapter"><a href="/truyen-tranh/truyen-$page/chuong-${page + 10}.5">Chương ${page + 10}.5</a></td>
          </tr>
        </tbody></table></div>
        <a href="ComicFollowed.aspx?page=$total">Trang cuối</a>
        </body></html>
    """.trimIndent()

    @Test
    fun fetchFollowedReadsAllSixPagesWithDecimalChaptersAndKeepsCookiePrivate() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val page = request.requestUrl?.queryParameter("page")?.toIntOrNull() ?: 1
                return MockResponse().setResponseCode(200).setBody(pageHtml(page, 6))
            }
        }
        val comics = source.fetchFollowed("session=test-only")
        assertEquals(6, server.requestCount)
        assertEquals(6, comics.size)
        val first = comics.first()
        assertEquals("Truyện số 1", first.title)
        assertEquals(1.5, first.current, 0.0)
        assertEquals(11.5, first.latest, 0.0)
        assertTrue(first.unread)
        assertTrue(first.url.endsWith("/truyen-tranh/truyen-1"))
        assertTrue(first.cover!!.endsWith("/images/1.jpg"))
        assertEquals(6.5, comics.last().current, 0.0)
        assertEquals(16.5, comics.last().latest, 0.0)
        repeat(6) {
            val request = server.takeRequest(1, TimeUnit.SECONDS)!!
            assertEquals("session=test-only", request.getHeader("Cookie"))
            assertTrue(request.path!!.startsWith("/Secure/ComicFollowed.aspx?page="))
            assertTrue(request.getHeader("User-Agent")!!.contains("Chrome/"))
        }
    }

    @Test
    fun maxFiftyPagesEvenWhenPaginationSaysMore() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(200).setBody(pageHtml(1, 60))
        }
        val comics = source.fetchFollowed("session=test-only")
        assertEquals(50, server.requestCount)
        assertEquals(50, comics.size)
    }

    @Test
    fun noCookieAsksOnceWithoutCookieThenNeedsLogin() {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/Secure/Login.aspx?ReturnUrl=x"))
        val error = runCatching { source.fetchFollowed(null) }.exceptionOrNull()
        assertTrue(error is SourceError)
        assertEquals(FailReasons.LOGIN, (error as SourceError).reason)
        assertEquals("Cần đăng nhập lại NetTruyen", error.message)
        assertEquals(1, server.requestCount)
        assertNull(server.takeRequest().getHeader("Cookie"))
    }

    @Test
    fun redirectToLoginIsReportedAsLoginNotNoNewChapters() {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/Secure/Login.aspx?ReturnUrl=x"))
        val error = runCatching { source.fetchFollowed("session=test-only") }.exceptionOrNull() as SourceError
        assertEquals(FailReasons.LOGIN, error.reason)
        assertEquals("Cần đăng nhập lại NetTruyen", error.message)
    }

    @Test
    fun http500IsHttpFailure() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("lỗi máy chủ"))
        val error = runCatching { source.fetchFollowed("session=test-only") }.exceptionOrNull() as SourceError
        assertEquals(FailReasons.HTTP, error.reason)
        assertEquals("Trang trả về lỗi HTTP 500", error.message)
    }

    @Test
    fun disconnectedConnectionIsUnreachableAndShowsWarpAdvice() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val error = runCatching { source.fetchFollowed("session=test-only") }.exceptionOrNull() as SourceError
        assertEquals(FailReasons.UNREACHABLE, error.reason)
        assertEquals(
            "Không vào được NetTruyen. Hãy bật WARP rồi thử lại.",
            sourceErrorText(error.reason, error.message, "https://nettruyen.gg/truyen-tranh/a")
        )
    }

    @Test
    fun cloudflareChallengeIsBlockedAndNeverBypassed() {
        server.enqueue(
            MockResponse().setResponseCode(403)
                .setHeader("cf-mitigated", "challenge")
                .setBody("<html><title>Just a moment...</title><script>window._cf_chl_opt={}</script></html>")
        )
        val error = runCatching { source.fetchFollowed("session=test-only") }.exceptionOrNull() as SourceError
        assertEquals(FailReasons.BLOCKED, error.reason)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun redirectToAnotherPageElsewhereIsBlockedAndNeverProposed() {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://chan.example/warning.html"))
        val error = runCatching { source.fetchFollowed("session=test-only") }.exceptionOrNull() as SourceError
        assertEquals(FailReasons.BLOCKED, error.reason)
        assertNull(book.value.detected)
    }

    @Test
    fun workingAddressClearsOldProposal() {
        book.setDetected("https://other.example")
        server.enqueue(MockResponse().setResponseCode(200).setBody(pageHtml(1, 1)))
        source.fetchFollowed("session=test-only")
        assertNull(book.value.detected)
    }

    @Test
    fun probeAcceptsRealSiteWithoutCookieAndRejectsOthers() {
        val origin = book.value.current
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/Secure/Login.aspx"))
        assertEquals(origin, source.probe(origin))
        assertNull(server.takeRequest().getHeader("Cookie"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("<h1>Trang khác</h1>"))
        val error = runCatching { source.probe(origin) }.exceptionOrNull() as SourceError
        assertEquals(FailReasons.UNKNOWN, error.reason)
    }

    @Test
    fun redirectToAnotherDomainIsMovedAndNotFollowed() {
        server.enqueue(
            MockResponse().setResponseCode(301).setHeader("Location", "https://other.example/Secure/ComicFollowed.aspx?page=1")
        )
        val error = runCatching { source.fetchFollowed("session=test-only") }.exceptionOrNull() as SourceError
        assertEquals(FailReasons.MOVED, error.reason)
        assertEquals("https://other.example/", error.movedTo)
        assertEquals("https://other.example", book.value.detected)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun defaultThumbnailBecomesNoCover() {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """<div class="comics-followed"><table><tbody><tr>
                <td><a class="image" href="/x"><img src="/assets/images/thumb-default.jpg"></a></td>
                <td><a class="comic-name" href="/x">Không Bìa</a></td>
                <td class="nowrap chapter"><a href="/x/chuong-1">Chương 1</a></td>
                <td class="nowrap chapter"><a href="/x/chuong-2">Chương 2</a></td>
                </tr></tbody></table></div>"""
            )
        )
        val comic = source.fetchFollowed("session=test-only").single()
        assertNull(comic.cover)
        assertEquals(2.0, comic.latest, 0.0)
    }
}
