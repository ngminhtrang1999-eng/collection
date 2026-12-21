package com.collection.tracker.core.source

import java.io.InterruptedIOException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

object FailReasons {
    const val OFFLINE = "offline"
    const val UNREACHABLE = "unreachable"
    const val TIMEOUT = "timeout"
    const val HTTP = "http"
    const val BLOCKED = "blocked"
    const val MOVED = "moved"
    const val GONE = "gone"
    const val NO_DATA = "no_data"
    const val LOGIN = "login"
    const val NO_COUNT = "no_count"
    const val UNKNOWN = "unknown"
}

class SourceError(
    val reason: String,
    override val message: String,
    val movedTo: String? = null
) : Exception(message)

fun Throwable.toSourceError(): SourceError {
    if (this is SourceError) return this
    return when (this) {
        is SocketTimeoutException -> SourceError(FailReasons.TIMEOUT, "Hết thời gian chờ phản hồi")
        is InterruptedIOException -> {
            if (message?.contains("timeout", ignoreCase = true) == true || message?.contains("timed out", ignoreCase = true) == true) {
                SourceError(FailReasons.TIMEOUT, "Hết thời gian chờ phản hồi")
            } else {
                SourceError(FailReasons.UNREACHABLE, "Không thể kết nối tới trang")
            }
        }
        is UnknownHostException, is ConnectException, is SSLException ->
            SourceError(FailReasons.UNREACHABLE, "Không thể kết nối tới trang")
        is IOException -> SourceError(FailReasons.UNREACHABLE, "Không thể kết nối tới trang")
        else -> {
            val lower = message.orEmpty().lowercase()
            if (
                lower.contains("timeout") || lower.contains("timed out") ||
                lower.contains("econnreset") || lower.contains("econnrefused") ||
                lower.contains("enotfound") || lower.contains("network") ||
                lower.contains("socket") || lower.contains("certificate") ||
                lower.contains("ssl") || lower.contains("dns") ||
                lower.contains("connection")
            ) {
                if (lower.contains("timeout") || lower.contains("timed out")) {
                    SourceError(FailReasons.TIMEOUT, "Hết thời gian chờ phản hồi")
                } else {
                    SourceError(FailReasons.UNREACHABLE, "Không thể kết nối tới trang")
                }
            } else {
                SourceError(FailReasons.UNKNOWN, "Lỗi không xác định")
            }
        }
    }
}

fun isHostLevel(reason: String): Boolean =
    reason == FailReasons.UNREACHABLE || reason == FailReasons.TIMEOUT ||
        reason == FailReasons.BLOCKED || reason == FailReasons.MOVED || reason == FailReasons.LOGIN
