package com.pgdarksan.ytregistered.data

import org.json.JSONArray
import org.json.JSONObject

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
        val mergedById = LinkedHashMap<String, FeedVideo>()
        for (v in videos) {
            if (v.videoId.isBlank() || v.channelId !in allowedChannelIds || v.videoId in dismissed) continue
            val existing = mergedById[v.videoId]
            if (existing == null) {
                mergedById[v.videoId] = v
            } else {
                mergedById[v.videoId] = existing.copy(
                    title = existing.title.ifBlank { v.title },
                    publishedIso = existing.publishedIso.ifBlank { v.publishedIso },
                    publishedEpochMs = maxOf(existing.publishedEpochMs, v.publishedEpochMs),
                    thumbnailUrl = existing.thumbnailUrl.ifBlank { v.thumbnailUrl },
                    linkUrl = existing.linkUrl.ifBlank { v.linkUrl },
                    isShortCandidate = existing.isShortCandidate || v.isShortCandidate,
                    durationText = existing.durationText.ifBlank { v.durationText },
                    publishedDisplayText = existing.publishedDisplayText.ifBlank { v.publishedDisplayText },
                    sortOrder = if (existing.sortOrder > 0) existing.sortOrder else v.sortOrder
                )
            }
        }
        val filtered = mergedById.values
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

    fun unmarkWatched(videoId: String) {
        if (videoId.isBlank()) return
        val list = getWatchedVideoIds().filterNot { it == videoId }
        store.putString(KEY_WATCHED, list.joinToString(","))
    }

    fun toggleWatched(videoId: String): Boolean {
        if (videoId.isBlank()) return false
        return if (videoId in getWatchedVideoIds()) {
            unmarkWatched(videoId)
            false
        } else {
            markWatched(videoId)
            true
        }
    }

    fun saveVideoProgress(videoId: String, positionSec: Int, durationSec: Int) {
        if (videoId.isBlank()) return
        val map = loadProgressJson()
        val finished = durationSec > 20 && (positionSec >= durationSec - 10 || positionSec.toFloat() / durationSec >= 0.96f)
        if (positionSec < 5 || finished) {
            if (map.has(videoId)) {
                map.remove(videoId)
                store.putString(KEY_PROGRESS, map.toString())
            }
            return
        }
        val entry = JSONObject().apply {
            put("p", positionSec)
            put("d", durationSec.coerceAtLeast(0))
        }
        map.put(videoId, entry)
        while (map.length() > 200) {
            val first = map.keys().next()
            map.remove(first)
        }
        store.putString(KEY_PROGRESS, map.toString())
    }

    fun getVideoProgress(videoId: String): VideoProgress? {
        if (videoId.isBlank()) return null
        val entry = loadProgressJson().optJSONObject(videoId) ?: return null
        val pos = entry.optInt("p", 0)
        if (pos < 5) return null
        return VideoProgress(positionSec = pos, durationSec = entry.optInt("d", 0))
    }

    fun getAllVideoProgress(): Map<String, VideoProgress> {
        val obj = loadProgressJson()
        val out = HashMap<String, VideoProgress>(obj.length())
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val entry = obj.optJSONObject(k) ?: continue
            val pos = entry.optInt("p", 0)
            if (pos >= 5) {
                out[k] = VideoProgress(positionSec = pos, durationSec = entry.optInt("d", 0))
            }
        }
        return out
    }

    private fun loadProgressJson(): JSONObject {
        val raw = store.getString(KEY_PROGRESS, "")
        if (raw.isBlank()) return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    companion object {
        private const val KEY_CACHE = "onlysub_video_cache_v1"
        private const val KEY_WATCHED = "onlysub_watched_ids_v1"
        private const val KEY_DISMISSED = "onlysub_dismissed_ids_v1"
        private const val KEY_MANUAL_ORDER = "onlysub_manual_order_v1"
        private const val KEY_PROGRESS = "onlysub_video_progress_v1"
    }
}
