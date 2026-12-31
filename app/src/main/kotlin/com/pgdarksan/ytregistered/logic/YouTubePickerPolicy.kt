package com.pgdarksan.ytregistered.logic

/** A video the user tapped in the in-app YouTube screen. [title] is what the page showed, for offline fallback. */
data class PickedVideo(val videoId: String, val title: String)

sealed interface PickerNavigation {
    /** Opening this URL would play a video, so it is treated as a selection instead. */
    data class Pick(val videoId: String) : PickerNavigation
    data object Browse : PickerNavigation
    data object Block : PickerNavigation
}

/**
 * Navigation rules for the in-app YouTube screen shown while no video is embedded.
 * Search, channel and playlist pages can be browsed, but nothing can be played and
 * nothing outside YouTube can be opened.
 */
object YouTubePickerPolicy {

    const val HOME_URL = "https://m.youtube.com/"

    private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

    // java.net.URI は検索語に含まれる「|」などで例外になるため、必要な部分だけを取り出す。
    private val HTTPS_URL_REGEX = Regex("^https://([A-Za-z0-9.-]+)(/[^?#]*)?(?:\\?([^#]*))?(?:#.*)?$", RegexOption.IGNORE_CASE)

    private val YOUTUBE_HOSTS = setOf("m.youtube.com", "www.youtube.com", "youtube.com")
    private val CONSENT_HOSTS = setOf("consent.youtube.com", "consent.google.com")

    fun isVideoId(value: String?): Boolean = value != null && VIDEO_ID_REGEX.matches(value)

    fun classify(url: String?): PickerNavigation {
        val match = HTTPS_URL_REGEX.find(url.orEmpty().trim()) ?: return PickerNavigation.Block
        val host = match.groupValues[1].lowercase()
        val segments = match.groupValues[2].split('/').filter { it.isNotEmpty() }
        val query = match.groupValues[3]

        if (host in CONSENT_HOSTS) return PickerNavigation.Browse
        if (host == "youtu.be") return pickOrBlock(segments.getOrNull(0))
        if (host !in YOUTUBE_HOSTS) return PickerNavigation.Block

        return when (segments.getOrNull(0)?.lowercase()) {
            "watch" -> pickOrBlock(query.split('&').firstOrNull { it.startsWith("v=") }?.removePrefix("v="))
            "shorts", "embed", "v" -> pickOrBlock(segments.getOrNull(1))
            "live" -> if (segments.size > 1) pickOrBlock(segments[1]) else PickerNavigation.Browse
            "signin", "redirect" -> PickerNavigation.Block
            else -> PickerNavigation.Browse
        }
    }

    private fun pickOrBlock(videoId: String?): PickerNavigation =
        if (videoId != null && isVideoId(videoId)) PickerNavigation.Pick(videoId) else PickerNavigation.Block
}
