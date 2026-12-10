package com.pgdarksan.ytregistered.data

import org.json.JSONObject
import java.util.UUID

enum class Mp4Quality(val label: String, val maxHeight: Int) {
    STANDARD_360P("標準 MP4 (360p・高速)", 360),
    HD_720P("高画質 MP4 (最大720p)", 720),
    FULL_HD_1080P("最高画質 MP4 (最大1080p)", 1080)
}

data class RegisteredChannel(
    val channelId: String,
    val name: String,
    val handleOrInput: String = "",
    val note: String = "",
    val enabled: Boolean = true,
    val addedAt: Long = System.currentTimeMillis()
) {
    fun feedUrl(): String = "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"

    fun toJson(): JSONObject = JSONObject().apply {
        put("channelId", channelId)
        put("name", name)
        put("handleOrInput", handleOrInput)
        put("note", note)
        put("enabled", enabled)
        put("addedAt", addedAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): RegisteredChannel = RegisteredChannel(
            channelId = obj.optString("channelId", ""),
            name = obj.optString("name", ""),
            handleOrInput = obj.optString("handleOrInput", ""),
            note = obj.optString("note", ""),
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
    fun watchUrl(startSec: Int = 0): String {
        val base = "https://m.youtube.com/watch?v=$videoId"
        return if (startSec > 0) "$base&t=${startSec}s" else base
    }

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
    val title: String = "",
    val body: String,
    val videoId: String = "",
    val channelId: String = "",
    val channelName: String = "",
    val videoTitle: String = "",
    val timestampSeconds: Int = -1,
    val tag: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("body", body)
        put("videoId", videoId)
        put("channelId", channelId)
        put("channelName", channelName)
        put("videoTitle", videoTitle)
        put("timestampSeconds", timestampSeconds)
        put("tag", tag)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): MemoItem = MemoItem(
            id = obj.optString("id", UUID.randomUUID().toString()),
            title = obj.optString("title", ""),
            body = obj.optString("body", ""),
            videoId = obj.optString("videoId", ""),
            channelId = obj.optString("channelId", ""),
            channelName = obj.optString("channelName", ""),
            videoTitle = obj.optString("videoTitle", ""),
            timestampSeconds = obj.optInt("timestampSeconds", -1),
            tag = obj.optString("tag", ""),
            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
            updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
        )
    }
}

data class AntiDopamineSettings(
    val excludeShorts: Boolean = true,
    val grayscaleThumbnails: Boolean = true,
    val hideThumbnailsCompletely: Boolean = false,
    val hideCommentsAndMetrics: Boolean = true,
    val dailyLimitMinutes: Int = 30,
    val deliberatePauseBeforeWatch: Boolean = false,
    val defaultPlaybackRate: Float = 1.5f,
    val applyRateToAds: Boolean = true
)
