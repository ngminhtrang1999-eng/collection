package com.collection.tracker.core.query

import java.text.Normalizer
import java.util.Locale

/** Chuẩn hoá tìm kiếm: không phân biệt hoa thường và không phân biệt dấu tiếng Việt. */
fun normalizeSearch(value: String): String {
    val lower = value.lowercase(Locale.ROOT).replace('đ', 'd')
    val decomposed = Normalizer.normalize(lower, Normalizer.Form.NFD)
    return decomposed.replace(Regex("\\p{M}+"), "")
}

fun matchesSearch(title: String, query: String): Boolean {
    val q = normalizeSearch(query.trim())
    return q.isEmpty() || normalizeSearch(title).contains(q)
}
