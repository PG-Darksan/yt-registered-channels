package com.pgdarksan.ytregistered.network

import com.pgdarksan.ytregistered.data.FeedVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches ALL videos from a registered YouTube channel via /channel/<id>/videos +
 * InnerTube /youtubei/v1/browse continuation tokens (not limited to the 15-item RSS feed).
 */
object ChannelAllVideosFetcher {

    private const val WEB_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val COOKIE_HEADER = "CONSENT=YES+cb.20210328-17-p0.en+FX+667; SOCS=CAI"
    private val CLIENT_VERSION_REGEX = Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""")

    fun extractYtInitialDataJson(html: String): String? {
        val markers = listOf("var ytInitialData = ", "window[\"ytInitialData\"] = ")
        for (marker in markers) {
            val idx = html.indexOf(marker)
            if (idx == -1) continue
            val start = idx + marker.length
            val end = html.indexOf(";</script>", start)
            if (end > start) return html.substring(start, end)
        }
        return null
    }

    fun parsePageJson(
        rootJson: JSONObject,
        channelId: String,
        channelName: String,
        startOrderIndex: Int = 0
    ): Pair<List<FeedVideo>, String?> {
        val videos = mutableListOf<FeedVideo>()
        val seenIds = mutableSetOf<String>()
        var continuationToken: String? = null
        var orderCounter = startOrderIndex

        fun addItem(item: FeedVideo?) {
            if (item != null && seenIds.add(item.videoId)) {
                videos.add(item.copy(sortOrder = orderCounter++))
            }
        }

        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    if (node.has("lockupViewModel")) {
                        node.optJSONObject("lockupViewModel")?.let { lm ->
                            addItem(parseLockupViewModel(lm, channelId, channelName))
                        }
                    }
                    if (node.has("videoRenderer")) {
                        node.optJSONObject("videoRenderer")?.let { vr ->
                            addItem(parseVideoRenderer(vr, channelId, channelName))
                        }
                    }
                    if (node.has("gridVideoRenderer")) {
                        node.optJSONObject("gridVideoRenderer")?.let { vr ->
                            addItem(parseVideoRenderer(vr, channelId, channelName))
                        }
                    }
                    if (continuationToken == null && node.has("continuationItemRenderer")) {
                        val tok = node.optJSONObject("continuationItemRenderer")
                            ?.optJSONObject("continuationEndpoint")
                            ?.optJSONObject("continuationCommand")
                            ?.optString("token", "")
                            .orEmpty()
                        if (tok.isNotBlank()) continuationToken = tok
                    }
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (k == "lockupViewModel" || k == "videoRenderer" || k == "gridVideoRenderer") continue
                        walk(node.opt(k))
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        walk(node.opt(i))
                    }
                }
            }
        }

        val tabs = rootJson.optJSONObject("contents")
            ?.optJSONObject("twoColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")
        if (tabs != null) {
            var walkedSelected = false
            for (i in 0 until tabs.length()) {
                val tr = tabs.optJSONObject(i)?.optJSONObject("tabRenderer") ?: continue
                if (tr.optBoolean("selected", false)) {
                    walk(tr.opt("content"))
                    walkedSelected = true
                    break
                }
            }
            if (!walkedSelected) walk(rootJson)
        } else {
            walk(rootJson)
        }

        return videos to continuationToken
    }

    private fun parseLockupViewModel(lm: JSONObject, channelId: String, channelName: String): FeedVideo? {
        val contentType = lm.optString("contentType", "")
        if (contentType.isNotBlank() && contentType != "LOCKUP_CONTENT_TYPE_VIDEO") return null
        val vid = lm.optString("contentId", "").trim()
        if (vid.length != 11) return null

        val metaVm = lm.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
        val title = metaVm?.optJSONObject("title")?.optString("content", "").orEmpty().trim()
        if (title.isBlank()) return null

        val metaParts = mutableListOf<String>()
        val rows = metaVm?.optJSONObject("metadata")
            ?.optJSONObject("contentMetadataViewModel")
            ?.optJSONArray("metadataRows")
        if (rows != null) {
            for (r in 0 until rows.length()) {
                val parts = rows.optJSONObject(r)?.optJSONArray("metadataParts") ?: continue
                for (p in 0 until parts.length()) {
                    val txt = parts.optJSONObject(p)?.optJSONObject("text")?.optString("content", "").orEmpty().trim()
                    if (txt.isNotBlank()) metaParts.add(txt)
                }
            }
        }
        val publishedDisplay = metaParts.lastOrNull().orEmpty()

        var duration = ""
        val overlays = lm.optJSONObject("contentImage")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONArray("overlays")
        if (overlays != null) {
            for (i in 0 until overlays.length()) {
                val badges = overlays.optJSONObject(i)
                    ?.optJSONObject("thumbnailBottomOverlayViewModel")
                    ?.optJSONArray("badges") ?: continue
                for (j in 0 until badges.length()) {
                    val t = badges.optJSONObject(j)
                        ?.optJSONObject("thumbnailBadgeViewModel")
                        ?.optString("text", "")
                        .orEmpty()
                        .trim()
                    if (t.isNotBlank()) {
                        duration = t
                        break
                    }
                }
                if (duration.isNotBlank()) break
            }
        }

        val sources = lm.optJSONObject("contentImage")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("image")
            ?.optJSONArray("sources")
        val thumbUrl = if (sources != null && sources.length() > 0) {
            sources.optJSONObject(sources.length() - 1)?.optString("url", "").orEmpty()
        } else {
            "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
        }

        val lowerTitle = title.lowercase()
        val isShort = lowerTitle.contains("#shorts") || lowerTitle.contains("#short") || lowerTitle.contains("#ショート")

        return FeedVideo(
            videoId = vid,
            channelId = channelId,
            channelName = channelName,
            title = title,
            publishedIso = "",
            publishedEpochMs = 0L,
            thumbnailUrl = thumbUrl,
            linkUrl = "https://www.youtube.com/watch?v=$vid",
            isShortCandidate = isShort,
            durationText = duration,
            publishedDisplayText = publishedDisplay
        )
    }

    private fun parseVideoRenderer(vr: JSONObject, channelId: String, channelName: String): FeedVideo? {
        val vid = vr.optString("videoId", "").trim()
        if (vid.length != 11) return null
        val titleObj = vr.optJSONObject("title")
        val title = when {
            titleObj == null -> ""
            titleObj.has("simpleText") -> titleObj.optString("simpleText", "")
            titleObj.has("runs") -> {
                val runs = titleObj.optJSONArray("runs")
                buildString {
                    if (runs != null) {
                        for (i in 0 until runs.length()) {
                            append(runs.optJSONObject(i)?.optString("text", "").orEmpty())
                        }
                    }
                }
            }
            else -> ""
        }.trim()
        if (title.isBlank()) return null

        val duration = vr.optJSONObject("lengthText")?.optString("simpleText", "").orEmpty()
        val published = vr.optJSONObject("publishedTimeText")?.optString("simpleText", "").orEmpty()
        val thumbs = vr.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val thumbUrl = if (thumbs != null && thumbs.length() > 0) {
            thumbs.optJSONObject(thumbs.length() - 1)?.optString("url", "").orEmpty()
        } else {
            "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
        }
        val lowerTitle = title.lowercase()
        val isShort = lowerTitle.contains("#shorts") || lowerTitle.contains("#short") || lowerTitle.contains("#ショート")
        return FeedVideo(
            videoId = vid,
            channelId = channelId,
            channelName = channelName,
            title = title,
            publishedIso = "",
            publishedEpochMs = 0L,
            thumbnailUrl = thumbUrl,
            linkUrl = "https://www.youtube.com/watch?v=$vid",
            isShortCandidate = isShort,
            durationText = duration,
            publishedDisplayText = published
        )
    }

    suspend fun fetchAllForChannel(
        channelId: String,
        channelName: String,
        rssTimestampsByVideoId: Map<String, Long> = emptyMap(),
        maxPages: Int = 200,
        onPageLoaded: suspend (videos: List<FeedVideo>, page: Int, hasMore: Boolean) -> Unit
    ): List<FeedVideo> = withContext(Dispatchers.IO) {
        val videosHtml = ChannelResolver.httpGetText("https://www.youtube.com/channel/$channelId/videos", timeoutMs = 15000)
        val clientVersion = CLIENT_VERSION_REGEX.find(videosHtml)?.groupValues?.getOrNull(1)
            ?: "2.20261206.00.00"

        val accumulated = mutableListOf<FeedVideo>()
        val seenIds = mutableSetOf<String>()
        var continuation: String? = null

        val initialStr = extractYtInitialDataJson(videosHtml)
        if (!initialStr.isNullOrBlank()) {
            val (firstPage, nextToken) = parsePageJson(JSONObject(initialStr), channelId, channelName, 0)
            firstPage.forEach { v ->
                if (seenIds.add(v.videoId)) {
                    val ts = rssTimestampsByVideoId[v.videoId] ?: 0L
                    accumulated.add(v.copy(publishedEpochMs = ts))
                }
            }
            continuation = nextToken
            onPageLoaded(accumulated.toList(), 1, continuation != null)
        }

        var page = 1
        while (!continuation.isNullOrBlank() && page < maxPages) {
            currentCoroutineContext().ensureActive()
            page++
            val nextJson = try {
                postBrowseContinuation(continuation, clientVersion)
            } catch (_: Exception) {
                break
            }
            val (pageVideos, nextToken) = parsePageJson(nextJson, channelId, channelName, accumulated.size)
            var added = 0
            pageVideos.forEach { v ->
                if (seenIds.add(v.videoId)) {
                    val ts = rssTimestampsByVideoId[v.videoId] ?: 0L
                    accumulated.add(v.copy(publishedEpochMs = ts))
                    added++
                }
            }
            continuation = if (added == 0 || nextToken == continuation) null else nextToken
            onPageLoaded(accumulated.toList(), page, continuation != null)
        }

        accumulated.toList()
    }

    private fun postBrowseContinuation(token: String, clientVersion: String): JSONObject {
        val payload = JSONObject().apply {
            put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject().apply {
                        put("clientName", "WEB")
                        put("clientVersion", clientVersion)
                        put("hl", "ja")
                        put("gl", "JP")
                    }
                )
            )
            put("continuation", token)
        }
        val conn = (URL("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15000
            readTimeout = 15000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("User-Agent", WEB_UA)
            setRequestProperty("Accept-Language", "ja,en;q=0.9")
            setRequestProperty("Cookie", COOKIE_HEADER)
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }
}
