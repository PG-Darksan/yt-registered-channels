package com.pgdarksan.ytregistered.network

import com.pgdarksan.ytregistered.data.FeedVideo
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.time.Instant
import javax.xml.parsers.DocumentBuilderFactory

data class ParsedRssFeed(
    val channelId: String,
    val channelTitle: String,
    val videos: List<FeedVideo>
)

/**
 * Pure JVM + Android compatible parser for YouTube official Atom RSS feeds:
 *   https://www.youtube.com/feeds/videos.xml?channel_id=UC...
 */
object YouTubeRssParser {

    fun normalizeChannelId(raw: String, fallback: String = ""): String {
        val trimmed = raw.trim()
        val fb = fallback.trim()
        if (trimmed.startsWith("UC") && trimmed.length == 24) return trimmed
        if (fb.startsWith("UC") && fb.length == 24) return fb
        // YouTube's root <yt:channelId> sometimes omits the leading "UC" (22 chars)
        if (trimmed.length == 22 && !trimmed.startsWith("UC")) return "UC$trimmed"
        return trimmed.ifBlank { fb }
    }

    fun parse(xml: String, fallbackChannelId: String = "", fallbackChannelName: String = ""): ParsedRssFeed {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        val builder = factory.newDocumentBuilder()
        val doc = builder.parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        val root = doc.documentElement

        val feedChannelId = normalizeChannelId(firstDirectChildText(root, "channelId"), fallbackChannelId)
        val feedAuthorName = run {
            val authorNodes = root.getElementsByTagName("author")
            if (authorNodes.length > 0) {
                val authorEl = authorNodes.item(0) as? Element
                authorEl?.let { firstChildText(it, "name") }.orEmpty()
            } else ""
        }
        val feedTitle = firstDirectChildText(root, "title")
        val resolvedChannelName = feedAuthorName
            .ifBlank { feedTitle }
            .ifBlank { fallbackChannelName }

        val entries = root.getElementsByTagName("entry")
        val videos = mutableListOf<FeedVideo>()

        for (i in 0 until entries.length) {
            val entry = entries.item(i) as? Element ?: continue
            val videoId = firstChildText(entry, "videoId")
                .ifBlank { firstChildText(entry, "id").substringAfterLast(":") }
            if (videoId.isBlank()) continue

            val chId = normalizeChannelId(firstChildText(entry, "channelId"), feedChannelId)
            val title = firstChildText(entry, "title").trim()
            val publishedIso = firstChildText(entry, "published").trim()
            val epochMs = parseIsoEpoch(publishedIso)

            val linkUrl = extractLinkHref(entry).ifBlank { "https://www.youtube.com/watch?v=$videoId" }
            val thumbUrl = extractThumbnailUrl(entry).ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }

            val isShort = isShortEntry(linkUrl, title)

            videos.add(
                FeedVideo(
                    videoId = videoId,
                    channelId = chId,
                    channelName = resolvedChannelName,
                    title = title,
                    publishedIso = publishedIso,
                    publishedEpochMs = epochMs,
                    thumbnailUrl = thumbUrl,
                    linkUrl = linkUrl,
                    isShortCandidate = isShort
                )
            )
        }

        return ParsedRssFeed(
            channelId = feedChannelId,
            channelTitle = resolvedChannelName,
            videos = videos.sortedByDescending { it.publishedEpochMs }
        )
    }

    private fun isShortEntry(linkUrl: String, title: String): Boolean {
        val lowerLink = linkUrl.lowercase()
        val lowerTitle = title.lowercase()
        return lowerLink.contains("/shorts/") ||
            lowerTitle.contains("#shorts") ||
            lowerTitle.contains("#short") ||
            lowerTitle.contains("#ショート")
    }

    private fun parseIsoEpoch(iso: String): Long {
        if (iso.isBlank()) return 0L
        return try {
            Instant.parse(iso).toEpochMilli()
        } catch (_: Exception) {
            0L
        }
    }

    private fun firstDirectChildText(parent: Element, localName: String): String {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            if (node.localName == localName || node.tagName == localName || node.tagName.endsWith(":$localName")) {
                return node.textContent?.trim().orEmpty()
            }
        }
        return ""
    }

    private fun firstChildText(parent: Element, localName: String): String {
        val nodes = parent.getElementsByTagNameNS("*", localName)
        if (nodes.length > 0) return nodes.item(0).textContent?.trim().orEmpty()
        val fallback = parent.getElementsByTagName(localName)
        if (fallback.length > 0) return fallback.item(0).textContent?.trim().orEmpty()
        return ""
    }

    private fun extractLinkHref(entry: Element): String {
        val links = entry.getElementsByTagName("link")
        for (i in 0 until links.length) {
            val el = links.item(i) as? Element ?: continue
            val href = el.getAttribute("href")
            if (href.isNotBlank()) return href
        }
        return ""
    }

    private fun extractThumbnailUrl(entry: Element): String {
        val thumbs = entry.getElementsByTagNameNS("*", "thumbnail")
        if (thumbs.length > 0) {
            val el = thumbs.item(0) as? Element
            val url = el?.getAttribute("url").orEmpty()
            if (url.isNotBlank()) return url
        }
        return ""
    }
}
