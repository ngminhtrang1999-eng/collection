package com.collection.tracker.core.source

/** Danh sách nhỏ tên miền quảng cáo bị chặn trong WebView; mọi tên miền con đều khớp. */
object AdBlockList {
    private val domains = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adsterra.com",
        "popads.net",
        "propellerads.com",
        "onclickads.net",
        "mgid.com",
        "taboola.com",
        "outbrain.com",
        "exoclick.com",
        "juicyads.com",
        "hilltopads.net",
        "clickadu.com",
        "adcash.com",
        "revcontent.com"
    )

    fun isAdHost(host: String): Boolean {
        val clean = host.trim().lowercase().trimEnd('.').removePrefix("www.")
        return domains.any { clean == it || clean.endsWith(".$it") }
    }
}
