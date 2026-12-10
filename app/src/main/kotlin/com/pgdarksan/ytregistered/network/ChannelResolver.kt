package com.pgdarksan.ytregistered.network

import com.pgdarksan.ytregistered.data.FeedVideo
import com.pgdarksan.ytregistered.data.RegisteredChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

data class ResolvedChannelResult(
    val channel: RegisteredChannel,
    val initialVideos: List<FeedVideo>
)

/**
 * Resolves a user-provided channel identifier (@handle, channel URL, UC... ID, or even a video URL)
 * into a verified RegisteredChannel + initial RSS videos, with ZERO login and ZERO API key.
 */
object ChannelResolver {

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

    suspend fun resolve(rawInput: String): ResolvedChannelResult = withContext(Dispatchers.IO) {
        val trimmed = rawInput.trim()
        require(trimmed.isNotEmpty()) { "チャンネルURL・@ハンドル・UC ID を入力してください" }

        var channelId = extractDirectChannelId(trimmed)
        if (channelId == null) {
            val lookupUrl = normalizeLookupUrl(trimmed)
            val isWatch = lookupUrl.contains("/watch") || lookupUrl.contains("youtu.be/") || lookupUrl.contains("/shorts/")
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
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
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
}
