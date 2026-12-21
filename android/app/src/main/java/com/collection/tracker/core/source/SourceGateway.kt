package com.collection.tracker.core.source

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Gói các nguồn mạng dùng chung OkHttp, không có cache đĩa cho ảnh trang truyện. */
class SourceGateway(
    val http: SourceHttp,
    val nettruyen: NettruyenSource,
    val series: SeriesSource
) {
    fun cancelActiveCalls() {
        http.cancelActiveCalls()
    }

    companion object {
        fun default(): SourceGateway {
            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .cache(null)
                .build()
            val http = SourceHttp(client)
            return SourceGateway(http, NettruyenSource(http), SeriesSource(http))
        }

        fun forTest(client: OkHttpClient, baseUrl: String? = null): SourceGateway {
            val http = SourceHttp(client)
            val net = if (baseUrl != null) NettruyenSource(http, baseUrl) else NettruyenSource(http)
            return SourceGateway(http, net, SeriesSource(http))
        }
    }
}
