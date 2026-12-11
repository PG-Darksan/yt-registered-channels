package com.pgdarksan.ytregistered.logic

import com.pgdarksan.ytregistered.data.FeedVideo

enum class FeedSortOrder(val code: String, val label: String, val shortLabel: String) {
    NEWEST_FIRST("newest", "新しい順（デフォルト）", "並替"),
    OLDEST_FIRST("oldest", "古い順", "古い順"),
    TITLE_ASC("title_asc", "タイトル昇順 (A→Z)", "名前↑"),
    TITLE_DESC("title_desc", "タイトル降順 (Z→A)", "名前↓"),
    DURATION_SHORT("dur_short", "再生時間 短い順", "短い順"),
    DURATION_LONG("dur_long", "再生時間 長い順", "長い順"),
    MANUAL("manual", "手動並び替え（ドラッグ）", "手動");

    companion object {
        fun fromCode(code: String?): FeedSortOrder =
            entries.firstOrNull { it.code == code } ?: NEWEST_FIRST
    }
}

data class DurationFilter(
    val minMinutes: Int? = null,
    val maxMinutes: Int? = null
) {
    val isActive: Boolean get() = minMinutes != null || maxMinutes != null

    fun normalized(): DurationFilter {
        val min = minMinutes?.takeIf { it >= 0 }
        val max = maxMinutes?.takeIf { it >= 0 }
        return if (min != null && max != null && min > max) {
            DurationFilter(minMinutes = max, maxMinutes = min)
        } else {
            DurationFilter(minMinutes = min, maxMinutes = max)
        }
    }

    fun matches(durationText: String): Boolean {
        val n = normalized()
        if (!n.isActive) return true
        val sec = FeedOrganizer.parseDurationSeconds(durationText) ?: return false
        if (n.minMinutes != null && sec < n.minMinutes * 60) return false
        if (n.maxMinutes != null && sec > n.maxMinutes * 60) return false
        return true
    }

    fun chipLabel(): String {
        val n = normalized()
        return when {
            n.minMinutes != null && n.maxMinutes != null -> "${n.minMinutes}〜${n.maxMinutes}分"
            n.minMinutes != null -> if (n.minMinutes == 60) "1時間〜" else "${n.minMinutes}分〜"
            n.maxMinutes != null -> "〜${n.maxMinutes}分"
            else -> "長さ"
        }
    }
}

object FeedOrganizer {

    /**
     * Parses YouTube duration labels such as "3:45", "12:34", or "1:05:22" into total seconds.
     * Returns null for blank, "LIVE", "SHORTS", or non-numeric labels.
     */
    fun parseDurationSeconds(durationText: String): Int? {
        val cleaned = durationText.trim()
        if (cleaned.isEmpty()) return null
        val parts = cleaned.split(':')
        if (parts.size !in 2..3) return null
        var total = 0
        for (part in parts) {
            val value = part.trim().toIntOrNull() ?: return null
            if (value < 0) return null
            total = total * 60 + value
        }
        return total
    }

    fun applySort(
        videos: List<FeedVideo>,
        sortOrder: FeedSortOrder,
        manualOrderIds: List<String> = emptyList()
    ): List<FeedVideo> {
        return when (sortOrder) {
            FeedSortOrder.NEWEST_FIRST -> videos.sortedWith(
                compareByDescending<FeedVideo> { it.publishedEpochMs }
                    .thenBy { it.sortOrder }
            )
            FeedSortOrder.OLDEST_FIRST -> videos.sortedWith(
                compareBy<FeedVideo> { it.publishedEpochMs }
                    .thenByDescending { it.sortOrder }
            )
            FeedSortOrder.TITLE_ASC -> videos.sortedWith(
                compareBy<FeedVideo, String>(String.CASE_INSENSITIVE_ORDER) { it.title }
                    .thenByDescending { it.publishedEpochMs }
            )
            FeedSortOrder.TITLE_DESC -> videos.sortedWith(
                compareByDescending<FeedVideo, String>(String.CASE_INSENSITIVE_ORDER) { it.title }
                    .thenByDescending { it.publishedEpochMs }
            )
            FeedSortOrder.DURATION_SHORT -> videos.sortedWith(
                compareBy<FeedVideo> { parseDurationSeconds(it.durationText) ?: Int.MAX_VALUE }
                    .thenByDescending { it.publishedEpochMs }
                    .thenBy { it.sortOrder }
            )
            FeedSortOrder.DURATION_LONG -> videos.sortedWith(
                compareBy<FeedVideo> {
                    val sec = parseDurationSeconds(it.durationText)
                    if (sec == null) Long.MAX_VALUE else -sec.toLong()
                }
                    .thenByDescending { it.publishedEpochMs }
                    .thenBy { it.sortOrder }
            )
            FeedSortOrder.MANUAL -> {
                val indexMap = HashMap<String, Int>(manualOrderIds.size)
                manualOrderIds.forEachIndexed { idx, id -> indexMap.putIfAbsent(id, idx) }
                videos.sortedWith(
                    compareBy<FeedVideo> { indexMap[it.videoId] ?: Int.MAX_VALUE }
                        .thenByDescending { it.publishedEpochMs }
                        .thenBy { it.sortOrder }
                )
            }
        }
    }

    /**
     * Moves [fromVideoId] to the index currently occupied by [toVideoId].
     */
    fun moveByVideoId(
        orderIds: List<String>,
        fromVideoId: String,
        toVideoId: String
    ): List<String> {
        if (fromVideoId == toVideoId) return orderIds
        val fromIdx = orderIds.indexOf(fromVideoId)
        val toIdx = orderIds.indexOf(toVideoId)
        if (fromIdx == -1 || toIdx == -1 || fromIdx == toIdx) return orderIds
        val copy = orderIds.toMutableList()
        val moved = copy.removeAt(fromIdx)
        copy.add(toIdx, moved)
        return copy
    }
}
