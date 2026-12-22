package com.collection.tracker.core.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.abs

@Serializable
data class SyncItem(
    @SerialName("sync_id") val syncId: String,
    val type: String,
    val title: String,
    @SerialName("source_url") val sourceUrl: String? = null,
    @SerialName("read_url") val readUrl: String? = null,
    @SerialName("anilist_id") val anilistId: Long? = null,
    val adapter: String? = null,
    val status: String = "watching",
    val current: Double = 0.0,
    @SerialName("current_label") val currentLabel: String? = null,
    val latest: Double = 0.0,
    /** Lần gần nhất trang nguồn xác nhận `latest`; null = chưa lần nào. */
    @SerialName("latest_at") val latestAt: Long? = null,
    val total: Double? = null,
    val note: String? = null,
    val muted: Int = 0,
    @SerialName("created_at") val createdAt: Long = 0,
    @SerialName("updated_at") val updatedAt: Long = 0,
    @SerialName("progress_rev") val progressRev: Int = 0,
    @SerialName("meta_at") val metaAt: Long = 0,
    @SerialName("deleted_at") val deletedAt: Long? = null
)

data class SyncMergeOutcome(
    val items: List<SyncItem>,
    val newDeletions: Int,
    val localMatches: Map<String, String> = emptyMap()
)

object SyncMerge {
    private val NETTRUYEN_ALIAS = Regex("^https?://(?:www\\.)?(?:nettruyen\\.gg|hinettruyen\\.com)(?=/|$)")
    const val CLOCK_SKEW_LIMIT_MS = 5L * 60L * 1000L

    fun clockSkewTooLarge(phoneNow: Long, pcNow: Long): Boolean =
        abs(phoneNow - pcNow) > CLOCK_SKEW_LIMIT_MS

    fun normalizeSyncUrl(value: String?): String? {
        // hai tên miền này là cùng một trang NetTruyen, không để một truyện thành hai mục
        val key = value.orEmpty().trim().trimEnd('/').lowercase(Locale.ROOT).replace(NETTRUYEN_ALIAS, "nettruyen:")
        return key.takeIf { it.isNotEmpty() }
    }

    fun normalizeSyncTitle(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

    private fun idKey(value: String): String = value.lowercase(Locale.ROOT)

    /**
     * Bên được trang nguồn xác nhận gần hơn thắng, kể cả khi số nhỏ hơn: có vậy một số chương sai đã
     * sửa ở máy này mới không bị máy kia đưa trở lại. Bằng nhau hoặc chưa kiểm tra thì lấy số lớn hơn.
     */
    private fun mergedLatest(a: SyncItem, b: SyncItem): Double {
        val at = a.latestAt ?: 0L
        val bt = b.latestAt ?: 0L
        if (at != bt) return if (at > bt) a.latest else b.latest
        return maxOf(a.latest, b.latest)
    }

    private fun progressWinner(a: SyncItem, b: SyncItem, aIsPc: Boolean): SyncItem {
        if (a.progressRev != b.progressRev) return if (a.progressRev > b.progressRev) a else b
        if (a.current != b.current) return if (a.current > b.current) a else b
        if (a.metaAt != b.metaAt) return if (a.metaAt > b.metaAt) a else b
        return if (aIsPc) a else b
    }

    fun mergeItem(a: SyncItem, b: SyncItem, aIsPc: Boolean): SyncItem {
        val aWinsMeta = a.metaAt > b.metaAt || (a.metaAt == b.metaAt && aIsPc)
        val meta = if (aWinsMeta) a else b
        val progress = progressWinner(a, b, aIsPc)
        val deleteCandidates = buildList {
            val ad = a.deletedAt
            if (ad != null && ad >= b.metaAt) add(ad)
            val bd = b.deletedAt
            if (bd != null && bd >= a.metaAt) add(bd)
        }
        return SyncItem(
            syncId = if (idKey(a.syncId) <= idKey(b.syncId)) idKey(a.syncId) else idKey(b.syncId),
            type = meta.type,
            title = meta.title,
            sourceUrl = meta.sourceUrl,
            readUrl = progress.readUrl,
            anilistId = meta.anilistId,
            adapter = meta.adapter,
            status = meta.status,
            current = progress.current,
            currentLabel = progress.currentLabel,
            latest = mergedLatest(a, b),
            latestAt = maxOf(a.latestAt ?: 0L, b.latestAt ?: 0L).takeIf { it > 0L },
            total = meta.total,
            note = meta.note,
            muted = meta.muted,
            createdAt = minOf(a.createdAt, b.createdAt),
            updatedAt = maxOf(a.updatedAt, b.updatedAt),
            progressRev = progress.progressRev,
            metaAt = meta.metaAt,
            deletedAt = deleteCandidates.maxOrNull()
        )
    }

    private fun pairGroups(
        local: List<SyncItem>,
        remote: List<SyncItem>,
        usedLocal: MutableSet<Int>,
        usedRemote: MutableSet<Int>,
        pairs: MutableList<Pair<Int, Int>>,
        keyOf: (SyncItem) -> String?
    ) {
        val localGroups = HashMap<String, MutableList<Int>>()
        val remoteGroups = HashMap<String, MutableList<Int>>()
        local.forEachIndexed { index, item ->
            if (index in usedLocal) return@forEachIndexed
            val key = keyOf(item) ?: return@forEachIndexed
            localGroups.getOrPut(key) { ArrayList() }.add(index)
        }
        remote.forEachIndexed { index, item ->
            if (index in usedRemote) return@forEachIndexed
            val key = keyOf(item) ?: return@forEachIndexed
            remoteGroups.getOrPut(key) { ArrayList() }.add(index)
        }
        val keys = localGroups.keys.filter { it in remoteGroups }.sorted()
        for (key in keys) {
            val left = localGroups.getValue(key).sortedWith(
                compareBy<Int> { idKey(local[it].syncId) }.thenBy { it }
            )
            val right = remoteGroups.getValue(key).sortedWith(
                compareBy<Int> { idKey(remote[it].syncId) }.thenBy { it }
            )
            val count = minOf(left.size, right.size)
            for (i in 0 until count) {
                usedLocal.add(left[i])
                usedRemote.add(right[i])
                pairs.add(left[i] to right[i])
            }
        }
    }

    fun mergeCollections(local: List<SyncItem>, remote: List<SyncItem>, localIsPc: Boolean): SyncMergeOutcome {
        val usedLocal = HashSet<Int>()
        val usedRemote = HashSet<Int>()
        val pairs = ArrayList<Pair<Int, Int>>()
        pairGroups(local, remote, usedLocal, usedRemote, pairs) { idKey(it.syncId) }
        pairGroups(local, remote, usedLocal, usedRemote, pairs) { normalizeSyncUrl(it.sourceUrl) }
        pairGroups(local, remote, usedLocal, usedRemote, pairs) {
            "${it.type.lowercase(Locale.ROOT)}::${normalizeSyncTitle(it.title)}"
        }
        val output = ArrayList<SyncItem>()
        var newDeletions = 0
        val localMatches = HashMap<String, String>()
        for ((li, ri) in pairs) {
            val item = mergeItem(local[li], remote[ri], localIsPc)
            output += item
            localMatches[item.syncId] = local[li].syncId
            if (local[li].deletedAt == null && item.deletedAt != null) newDeletions++
        }
        local.forEachIndexed { index, item ->
            if (index !in usedLocal) {
                val copy = item.copy(syncId = idKey(item.syncId))
                output += copy
                localMatches[copy.syncId] = item.syncId
            }
        }
        remote.forEachIndexed { index, item ->
            if (index !in usedRemote) output += item.copy(syncId = idKey(item.syncId))
        }
        output.sortWith(compareBy<SyncItem> { idKey(it.syncId) }.thenBy { it.title })
        return SyncMergeOutcome(output, newDeletions, localMatches)
    }
}

/**
 * progress_rev chỉ tăng khi người dùng chủ động HẠ số chương (cùng luật với `nextProgressRev` ở PC).
 * Đọc tiến lên giữ nguyên rev để bên đọc xa hơn thắng khi gộp.
 */
fun nextProgressRev(rev: Int, before: Double, after: Double): Int = if (after < before) rev + 1 else rev
