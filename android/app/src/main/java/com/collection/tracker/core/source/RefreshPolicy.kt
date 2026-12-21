package com.collection.tracker.core.source

import com.collection.tracker.core.model.CollectionItem

data class HostFailure(
    val reason: String,
    val message: String,
    val movedTo: String? = null
)

fun CollectionItem.withScanSuccess(latest: Double, now: Long): CollectionItem =
    copy(
        latest = latest,
        lastChecked = now,
        lastOk = now,
        checkError = null,
        checkReason = null,
        movedTo = null,
        failCount = 0,
        updatedAt = if (latest > this.latest) now else updatedAt
    )

fun CollectionItem.withScanFailure(error: HostFailure, now: Long): CollectionItem {
    if (error.reason == FailReasons.NO_COUNT) return copy(lastChecked = now)
    return copy(
        lastChecked = now,
        checkError = error.message,
        checkReason = error.reason,
        movedTo = error.movedTo,
        failCount = failCount + 1
    )
}

fun SourceError.asHostFailure(): HostFailure = HostFailure(reason, message, movedTo)

class HostBreaker {
    private data class Entry(val count: Int, val failure: HostFailure)
    private val failures = HashMap<String, Entry>()

    fun recordFailure(host: String, error: SourceError) {
        if (!isHostLevel(error.reason)) return
        val count = (failures[host]?.count ?: 0) + 1
        failures[host] = Entry(count, error.asHostFailure())
    }

    fun recordFailure(host: String, failure: HostFailure) {
        if (!isHostLevel(failure.reason)) return
        val count = (failures[host]?.count ?: 0) + 1
        failures[host] = Entry(count, failure)
    }

    fun recordSuccess(host: String) {
        failures.remove(host)
    }

    fun failureFor(host: String): HostFailure? {
        val entry = failures[host] ?: return null
        val threshold = if (entry.failure.reason == FailReasons.LOGIN) 1 else 2
        return entry.failure.takeIf { entry.count >= threshold }
    }

    fun isOpen(host: String): Boolean = failureFor(host) != null

    fun reset() = failures.clear()
}
