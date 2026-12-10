package com.pgdarksan.ytregistered.logic

import java.net.URI

/**
 * Strict navigation guard for LockedPlayerActivity.
 * Guarantees that ONLY the explicitly authorized videoId from a registered channel can ever load.
 * Every other YouTube page (Home, Shorts, Search, Recommendations, other Watch pages, Login, External)
 * is unconditionally blocked.
 */
object WhitelistGuard {

    private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

    fun extractVideoId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return try {
            val uri = URI(url.trim())
            val path = uri.path ?: ""
            if (path.startsWith("/watch")) {
                val query = uri.rawQuery ?: return null
                query.split('&')
                    .mapNotNull { part ->
                        val i = part.indexOf('=')
                        if (i > 0) part.substring(0, i) to part.substring(i + 1) else null
                    }
                    .firstOrNull { it.first == "v" }
                    ?.second
                    ?.takeIf { VIDEO_ID_REGEX.matches(it) }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun isMainFrameUrlAllowed(url: String?, allowedVideoId: String): Boolean {
        if (url.isNullOrBlank() || !VIDEO_ID_REGEX.matches(allowedVideoId)) return false
        val lower = url.lowercase()
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) return false
        if (lower.contains("accounts.google.com") || lower.contains("/shorts/") || lower.contains("/results")) {
            return false
        }
        val host = try {
            (URI(url).host ?: "").lowercase()
        } catch (_: Exception) {
            return false
        }
        val isYouTubeHost = host == "m.youtube.com" || host == "www.youtube.com" || host == "youtube.com"
        if (!isYouTubeHost) return false

        val requestedVideoId = extractVideoId(url) ?: return false
        return requestedVideoId == allowedVideoId
    }
}
