package com.pgdarksan.ytregistered.data

import org.json.JSONArray

class VideoCacheRepository(private val store: KeyValueStore) {

    fun loadCachedVideos(allowedChannelIds: Set<String>): List<FeedVideo> {
        if (allowedChannelIds.isEmpty()) return emptyList()
        val raw = store.getString(KEY_CACHE, "")
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val video = FeedVideo.fromJson(obj)
                    if (video.videoId.isNotBlank() && video.channelId in allowedChannelIds) {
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
        val filtered = videos
            .filter { it.videoId.isNotBlank() && it.channelId in allowedChannelIds }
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
    }
}
