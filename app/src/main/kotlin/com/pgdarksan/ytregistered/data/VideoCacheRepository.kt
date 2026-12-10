package com.pgdarksan.ytregistered.data

import org.json.JSONArray

class VideoCacheRepository(private val store: KeyValueStore) {

    fun loadCachedVideos(allowedChannelIds: Set<String>): List<FeedVideo> {
        if (allowedChannelIds.isEmpty()) return emptyList()
        val raw = store.getString(KEY_CACHE, "")
        if (raw.isBlank()) return emptyList()
        val dismissed = getDismissedVideoIds()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val video = FeedVideo.fromJson(obj)
                    if (video.videoId.isNotBlank() &&
                        video.channelId in allowedChannelIds &&
                        video.videoId !in dismissed
                    ) {
                        add(video)
                    }
                }
            }.sortedWith(
                compareByDescending<FeedVideo> { it.publishedEpochMs }
                    .thenBy { it.sortOrder }
            )
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveCachedVideos(videos: List<FeedVideo>, allowedChannelIds: Set<String>) {
        val dismissed = getDismissedVideoIds()
        val filtered = videos
            .filter {
                it.videoId.isNotBlank() &&
                    it.channelId in allowedChannelIds &&
                    it.videoId !in dismissed
            }
            .distinctBy { it.videoId }
            .sortedWith(
                compareByDescending<FeedVideo> { it.publishedEpochMs }
                    .thenBy { it.sortOrder }
            )
            .take(5000)
        val arr = JSONArray()
        filtered.forEach { arr.put(it.toJson()) }
        store.putString(KEY_CACHE, arr.toString())
    }

    fun getDismissedVideoIds(): Set<String> {
        val raw = store.getString(KEY_DISMISSED, "")
        if (raw.isBlank()) return emptySet()
        return raw.split(',').filter { it.isNotBlank() }.toSet()
    }

    fun dismissVideoIds(videoIds: Collection<String>, allowedChannelIds: Set<String>) {
        val clean = videoIds.filter { it.isNotBlank() }.toSet()
        if (clean.isEmpty()) return
        val updatedDismissed = linkedSetOf<String>()
        updatedDismissed.addAll(clean)
        updatedDismissed.addAll(getDismissedVideoIds())
        store.putString(KEY_DISMISSED, updatedDismissed.take(5000).joinToString(","))

        val remaining = loadCachedVideos(allowedChannelIds).filterNot { it.videoId in clean }
        saveCachedVideos(remaining, allowedChannelIds)
    }

    fun restoreVideoIds(videos: List<FeedVideo>, allowedChannelIds: Set<String>) {
        if (videos.isEmpty()) return
        val toRestore = videos.map { it.videoId }.filter { it.isNotBlank() }.toSet()
        val remainingDismissed = getDismissedVideoIds().filterNot { it in toRestore }
        store.putString(KEY_DISMISSED, remainingDismissed.joinToString(","))

        val existing = loadCachedVideos(allowedChannelIds)
        saveCachedVideos(videos + existing, allowedChannelIds)
    }

    fun clearDismissedVideoIds() {
        store.putString(KEY_DISMISSED, "")
    }

    fun getManualOrderIds(): List<String> {
        val raw = store.getString(KEY_MANUAL_ORDER, "")
        if (raw.isBlank()) return emptyList()
        return raw.split(',').filter { it.isNotBlank() }
    }

    fun saveManualOrderIds(videoIds: List<String>) {
        val cleaned = videoIds.filter { it.isNotBlank() }.distinct().take(5000)
        store.putString(KEY_MANUAL_ORDER, cleaned.joinToString(","))
    }

    fun getWatchedVideoIds(): Set<String> {
        val raw = store.getString(KEY_WATCHED, "")
        if (raw.isBlank()) return emptySet()
        return raw.split(',').filter { it.isNotBlank() }.toSet()
    }

    fun markWatched(videoId: String) {
        if (videoId.isBlank()) return
        val list = getWatchedVideoIds().toMutableList()
        list.remove(videoId)
        list.add(0, videoId)
        store.putString(KEY_WATCHED, list.take(1000).joinToString(","))
    }

    companion object {
        private const val KEY_CACHE = "onlysub_video_cache_v1"
        private const val KEY_WATCHED = "onlysub_watched_ids_v1"
        private const val KEY_DISMISSED = "onlysub_dismissed_ids_v1"
        private const val KEY_MANUAL_ORDER = "onlysub_manual_order_v1"
    }
}
