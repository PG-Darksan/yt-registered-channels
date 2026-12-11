package com.pgdarksan.ytregistered.network

import com.pgdarksan.ytregistered.data.FeedVideo
import com.pgdarksan.ytregistered.data.RegisteredChannel
import com.pgdarksan.ytregistered.logic.TimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

data class ResolvedChannelResult(
    val channel: RegisteredChannel,
    val initialVideos: List<FeedVideo>
)

/**
 * Resolves a user-provided channel identifier (@handle, channel URL, UC... ID, or video URL)
 * into either a verified RegisteredChannel + initial RSS videos OR a standalone single FeedVideo,
 * with ZERO login and ZERO API key.
 */
object ChannelResolver {

    const val SINGLE_VIDEO_CHANNEL_ID = "__single_video__"

    private val VIDEO_ID_EXACT = Regex("^[A-Za-z0-9_-]{11}$")
    private val CHANNEL_ID_EXACT = Regex("^UC[A-Za-z0-9_-]{22}$")
    private val CHANNEL_ID_IN_URL = Regex("""youtube\.com/channel/(UC[A-Za-z0-9_-]{22})""")
    private val URL_IN_TEXT = Regex("""https?://[^\s<>"]+""")

    private val HTML_PATTERNS_VIDEO = listOf(
        Regex(""""externalChannelId"\s*:\s*"(UC[A-Za-z0-9_-]{22})""""),
        Regex(""""videoDetails"\s*:\s*\{[^}]*"channelId"\s*:\s*"(UC[A-Za-z0-9_-]{22})""""),
        Regex(""""channelId"\s*:\s*"(UC[A-Za-z0-9_-]{22})"""")
    )

    private val HTML_PATTERNS_CHANNEL = listOf(
        Regex("""<link\s+rel="canonical"\s+href="https://www\.youtube\.com/channel/(UC[A-Za-z0-9_-]{22})""""),
        Regex("""<meta\s+itemprop="identifier"\s+content="(UC[A-Za-z0-9_-]{22})""""),
        Regex(""""externalId"\s*:\s*"(UC[A-Za-z0-9_-]{22})""""),
        Regex(""""browseId"\s*:\s*"(UC[A-Za-z0-9_-]{22})""""),
        Regex(""""channelId"\s*:\s*"(UC[A-Za-z0-9_-]{22})"""")
    )

    private val OG_TITLE_REGEX = Regex("""<meta\s+property="og:title"\s+content="([^"]+)"""")
    private val HTML_TITLE_REGEX = Regex("""<title>([^<]+)</title>""")
    private val VIDEO_DETAILS_TITLE_REGEX = Regex(""""videoDetails"\s*:\s*\{.*?"title"\s*:\s*"((?:\\.|[^"\\])*)"""")
    private val VIDEO_DETAILS_AUTHOR_REGEX = Regex(""""videoDetails"\s*:\s*\{.*?"author"\s*:\s*"((?:\\.|[^"\\])*)"""")
    private val VIDEO_DETAILS_LENGTH_REGEX = Regex(""""videoDetails"\s*:\s*\{.*?"lengthSeconds"\s*:\s*"(\d+)"""")

    fun extractVideoId(rawInput: String?): String? {
        if (rawInput.isNullOrBlank()) return null
        val trimmed = rawInput.trim()
        if (VIDEO_ID_EXACT.matches(trimmed)) return trimmed
        val candidate = URL_IN_TEXT.find(trimmed)?.value ?: trimmed
        return try {
            val uri = URI(candidate)
            val host = (uri.host ?: "").lowercase()
            val path = uri.path ?: ""
            when {
                host == "youtu.be" || host == "www.youtu.be" ->
                    path.trim('/').split('/').firstOrNull()?.takeIf { VIDEO_ID_EXACT.matches(it) }
                host == "youtube.com" || host.endsWith(".youtube.com") -> when {
                    path.startsWith("/watch") -> {
                        val query = uri.rawQuery ?: return null
                        query.split('&')
                            .mapNotNull { part ->
                                val idx = part.indexOf('=')
                                if (idx > 0) part.substring(0, idx) to part.substring(idx + 1) else null
                            }
                            .firstOrNull { it.first == "v" }
                            ?.second
                            ?.takeIf { VIDEO_ID_EXACT.matches(it) }
                    }
                    path.startsWith("/shorts/") ->
                        path.removePrefix("/shorts/").split('/').firstOrNull()?.takeIf { VIDEO_ID_EXACT.matches(it) }
                    path.startsWith("/embed/") ->
                        path.removePrefix("/embed/").split('/').firstOrNull()?.takeIf { VIDEO_ID_EXACT.matches(it) }
                    path.startsWith("/live/") ->
                        path.removePrefix("/live/").split('/').firstOrNull()?.takeIf { VIDEO_ID_EXACT.matches(it) }
                    else -> null
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun extractDirectChannelId(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (CHANNEL_ID_EXACT.matches(trimmed)) return trimmed
        CHANNEL_ID_IN_URL.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        return null
    }

    fun normalizeLookupUrl(rawInput: String): String {
        val trimmed = rawInput.trim()
        val foundUrl = URL_IN_TEXT.find(trimmed)?.value
        if (foundUrl != null) {
            return foundUrl
                .replace("://m.youtube.com", "://www.youtube.com")
                .replace("://youtube.com", "://www.youtube.com")
        }
        val directId = extractDirectChannelId(trimmed)
        if (directId != null) {
            return "https://www.youtube.com/channel/$directId"
        }
        val handle = if (trimmed.startsWith("@")) trimmed else "@$trimmed"
        return "https://www.youtube.com/$handle"
    }

    fun extractChannelIdFromHtml(html: String, isWatchPage: Boolean): String? {
        val patterns = if (isWatchPage) HTML_PATTERNS_VIDEO else HTML_PATTERNS_CHANNEL
        for (regex in patterns) {
            val match = regex.find(html)
            val id = match?.groupValues?.getOrNull(1)
            if (id != null && CHANNEL_ID_EXACT.matches(id)) return id
        }
        return null
    }

    fun parseSingleVideoFromHtml(videoId: String, html: String, nowMs: Long = System.currentTimeMillis()): FeedVideo? {
        val vdTitle = VIDEO_DETAILS_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.let { unescapeJsonString(it) }
        val ogTitle = OG_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.let { decodeHtmlEntities(it) }
        val pageTitle = HTML_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.let { decodeHtmlEntities(it) }
            ?.replace(Regex("""\s*-\s*YouTube\s*$"""), "")
        val title = listOfNotNull(vdTitle, ogTitle, pageTitle)
            .map { it.trim() }
            .firstOrNull { it.isNotBlank() && it != "YouTube" }
            ?: return null

        val author = VIDEO_DETAILS_AUTHOR_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?.let { unescapeJsonString(it) }
            ?.trim()
            .orEmpty()
            .ifBlank { "単体動画" }

        val lengthSec = VIDEO_DETAILS_LENGTH_REGEX.find(html)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val durationText = if (lengthSec > 0) TimeFormatter.formatDurationShort(lengthSec) else ""

        return FeedVideo(
            videoId = videoId,
            channelId = SINGLE_VIDEO_CHANNEL_ID,
            channelName = author,
            title = title,
            publishedIso = "",
            publishedEpochMs = nowMs,
            thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            linkUrl = "https://www.youtube.com/watch?v=$videoId",
            isShortCandidate = false,
            durationText = durationText,
            publishedDisplayText = "単体追加",
            sortOrder = 0
        )
    }

    suspend fun resolveSingleVideo(rawInput: String): FeedVideo = withContext(Dispatchers.IO) {
        val videoId = extractVideoId(rawInput)
            ?: throw IllegalArgumentException("有効な YouTube 動画リンクではありません")

        val now = System.currentTimeMillis()
        try {
            val html = httpGetText("https://www.youtube.com/watch?v=$videoId")
            parseSingleVideoFromHtml(videoId, html, now)?.let { return@withContext it }
        } catch (_: Exception) {
        }

        // Fallback to YouTube oEmbed endpoint
        try {
            val encoded = URLEncoder.encode("https://www.youtube.com/watch?v=$videoId", "UTF-8")
            val jsonStr = httpGetText("https://www.youtube.com/oembed?url=$encoded&format=json")
            val obj = JSONObject(jsonStr)
            val title = obj.optString("title", "").trim().ifBlank { videoId }
            val author = obj.optString("author_name", "").trim().ifBlank { "単体動画" }
            val thumb = obj.optString("thumbnail_url", "").ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }
            return@withContext FeedVideo(
                videoId = videoId,
                channelId = SINGLE_VIDEO_CHANNEL_ID,
                channelName = author,
                title = title,
                publishedIso = "",
                publishedEpochMs = now,
                thumbnailUrl = thumb,
                linkUrl = "https://www.youtube.com/watch?v=$videoId",
                isShortCandidate = false,
                durationText = "",
                publishedDisplayText = "単体追加",
                sortOrder = 0
            )
        } catch (_: Exception) {
        }

        FeedVideo(
            videoId = videoId,
            channelId = SINGLE_VIDEO_CHANNEL_ID,
            channelName = "単体動画",
            title = videoId,
            publishedIso = "",
            publishedEpochMs = now,
            thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            linkUrl = "https://www.youtube.com/watch?v=$videoId",
            isShortCandidate = false,
            durationText = "",
            publishedDisplayText = "単体追加",
            sortOrder = 0
        )
    }

    suspend fun resolve(rawInput: String): ResolvedChannelResult = withContext(Dispatchers.IO) {
        val trimmed = rawInput.trim()
        require(trimmed.isNotEmpty()) { "チャンネルURL・動画URL・@ハンドル・UC ID を入力してください" }

        var channelId = extractDirectChannelId(trimmed)
        if (channelId == null) {
            val lookupUrl = normalizeLookupUrl(trimmed)
            val isWatch = lookupUrl.contains("/watch") || lookupUrl.contains("youtu.be/") || lookupUrl.contains("/shorts/") || lookupUrl.contains("/live/")
            val html = httpGetText(lookupUrl)
            channelId = extractChannelIdFromHtml(html, isWatch)
                ?: throw IllegalStateException(
                    "チャンネルIDを取得できませんでした。@ハンドル名やチャンネルURL、またはそのチャンネルの動画URLを確認してください。"
                )
        }

        val rssUrl = "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"
        val rssXml = httpGetText(rssUrl)
        val parsed = YouTubeRssParser.parse(rssXml, fallbackChannelId = channelId, fallbackChannelName = trimmed)
        val channel = RegisteredChannel(
            channelId = channelId,
            name = parsed.channelTitle.ifBlank { trimmed },
            handleOrInput = trimmed
        )
        ResolvedChannelResult(channel = channel, initialVideos = parsed.videos)
    }

    fun httpGetText(urlStr: String, timeoutMs: Int = 12000): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            )
            setRequestProperty("Accept-Language", "ja,en-US;q=0.9,en;q=0.8")
            setRequestProperty("Cookie", "CONSENT=YES+cb.20210328-17-p0.en+FX+667; SOCS=CAI")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code ($urlStr)")
            }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun unescapeJsonString(raw: String): String {
        return try {
            JSONObject("{\"s\":\"$raw\"}").optString("s", raw)
        } catch (_: Exception) {
            raw
        }
    }

    private fun decodeHtmlEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
}
