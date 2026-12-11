package com.pgdarksan.ytregistered.data

import org.json.JSONObject
import java.util.UUID

enum class Mp4Quality(val label: String, val maxHeight: Int) {
    STANDARD_360P("360p (高速)", 360),
    HD_720P("720p", 720),
    FULL_HD_1080P("1080p", 1080)
}

data class RegisteredChannel(
    val channelId: String,
    val name: String,
    val handleOrInput: String = "",
    val enabled: Boolean = true,
    val addedAt: Long = System.currentTimeMillis()
) {
    fun feedUrl(): String = "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"

    fun toJson(): JSONObject = JSONObject().apply {
        put("channelId", channelId)
        put("name", name)
        put("handleOrInput", handleOrInput)
        put("enabled", enabled)
        put("addedAt", addedAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): RegisteredChannel = RegisteredChannel(
            channelId = obj.optString("channelId", ""),
            name = obj.optString("name", ""),
            handleOrInput = obj.optString("handleOrInput", ""),
            enabled = obj.optBoolean("enabled", true),
            addedAt = obj.optLong("addedAt", System.currentTimeMillis())
        )
    }
}

data class FeedVideo(
    val videoId: String,
    val channelId: String,
    val channelName: String,
    val title: String,
    val publishedIso: String,
    val publishedEpochMs: Long,
    val thumbnailUrl: String,
    val linkUrl: String,
    val isShortCandidate: Boolean = false,
    val durationText: String = "",
    val publishedDisplayText: String = "",
    val sortOrder: Int = 0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("videoId", videoId)
        put("channelId", channelId)
        put("channelName", channelName)
        put("title", title)
        put("publishedIso", publishedIso)
        put("publishedEpochMs", publishedEpochMs)
        put("thumbnailUrl", thumbnailUrl)
        put("linkUrl", linkUrl)
        put("isShortCandidate", isShortCandidate)
        put("durationText", durationText)
        put("publishedDisplayText", publishedDisplayText)
        put("sortOrder", sortOrder)
    }

    companion object {
        fun fromJson(obj: JSONObject): FeedVideo = FeedVideo(
            videoId = obj.optString("videoId", ""),
            channelId = obj.optString("channelId", ""),
            channelName = obj.optString("channelName", ""),
            title = obj.optString("title", ""),
            publishedIso = obj.optString("publishedIso", ""),
            publishedEpochMs = obj.optLong("publishedEpochMs", 0L),
            thumbnailUrl = obj.optString("thumbnailUrl", ""),
            linkUrl = obj.optString("linkUrl", ""),
            isShortCandidate = obj.optBoolean("isShortCandidate", false),
            durationText = obj.optString("durationText", ""),
            publishedDisplayText = obj.optString("publishedDisplayText", ""),
            sortOrder = obj.optInt("sortOrder", 0)
        )
    }
}

data class MemoItem(
    val id: String = UUID.randomUUID().toString(),
    val body: String,
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("body", body)
        put("updatedAt", updatedAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): MemoItem {
            val legacyTitle = obj.optString("title", "").trim()
            val rawBody = obj.optString("body", "").trim()
            val merged = if (legacyTitle.isNotEmpty() && !rawBody.startsWith(legacyTitle)) {
                "$legacyTitle\n$rawBody"
            } else {
                rawBody
            }
            return MemoItem(
                id = obj.optString("id", UUID.randomUUID().toString()),
                body = merged,
                updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
            )
        }
    }
}

data class VideoProgress(
    val positionSec: Int,
    val durationSec: Int
) {
    fun progressPercent(): Int {
        if (durationSec <= 0 || positionSec <= 0) return 0
        return ((positionSec.toFloat() / durationSec.toFloat()) * 100f).toInt().coerceIn(0, 100)
    }
}

data class AntiDopamineSettings(
    val excludeShorts: Boolean = true,
    val grayscaleThumbnails: Boolean = true,
    val hideThumbnailsCompletely: Boolean = false,
    val grayscalePlayerScreen: Boolean = false,
    val defaultPlaybackRate: Float = 1.5f,
    val applyRateToAds: Boolean = true,
    val autoClickAdSkip: Boolean = true
)

data class TodoItem(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val done: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("text", text)
        put("done", done)
        put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): TodoItem = TodoItem(
            id = obj.optString("id", UUID.randomUUID().toString()),
            text = obj.optString("text", "").trim(),
            done = obj.optBoolean("done", false),
            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
        )
    }
}

enum class TodoGateFrequency(val code: String, val label: String, val shortLabel: String, val intervalMs: Long) {
    EVERY_TIME("every_time", "毎回（アプリを開く度）", "毎回", 0L),
    EVERY_15_MIN("15m", "15分ごと", "15分", 15 * 60_000L),
    EVERY_30_MIN("30m", "30分ごと", "30分", 30 * 60_000L),
    EVERY_1_HOUR("1h", "1時間ごと", "1時間", 60 * 60_000L),
    EVERY_3_HOURS("3h", "3時間ごと", "3時間", 3 * 60 * 60_000L),
    ONCE_PER_DAY("daily", "1日1回", "1日1回", -1L),
    OFF("off", "自動で開かない（手動のみ）", "手動", Long.MAX_VALUE);

    companion object {
        fun fromCode(code: String?): TodoGateFrequency =
            entries.firstOrNull { it.code == code } ?: EVERY_TIME
    }
}
