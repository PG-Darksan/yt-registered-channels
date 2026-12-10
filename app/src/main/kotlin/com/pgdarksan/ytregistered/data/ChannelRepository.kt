package com.pgdarksan.ytregistered.data

import org.json.JSONArray

class ChannelRepository(private val store: KeyValueStore) {

    fun loadAll(): List<RegisteredChannel> {
        val raw = store.getString(KEY_CHANNELS, "")
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val ch = RegisteredChannel.fromJson(obj)
                    if (ch.channelId.isNotBlank()) add(ch)
                }
            }.sortedByDescending { it.addedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveAll(channels: List<RegisteredChannel>) {
        val arr = JSONArray()
        channels.forEach { arr.put(it.toJson()) }
        store.putString(KEY_CHANNELS, arr.toString())
    }

    fun upsert(channel: RegisteredChannel): List<RegisteredChannel> {
        val list = loadAll().toMutableList()
        val idx = list.indexOfFirst { it.channelId == channel.channelId }
        if (idx >= 0) {
            list[idx] = channel
        } else {
            list.add(0, channel)
        }
        saveAll(list)
        return list
    }

    fun delete(channelId: String): List<RegisteredChannel> {
        val remaining = loadAll().filterNot { it.channelId == channelId }
        saveAll(remaining)
        return remaining
    }

    fun setEnabled(channelId: String, enabled: Boolean): List<RegisteredChannel> {
        val updated = loadAll().map {
            if (it.channelId == channelId) it.copy(enabled = enabled) else it
        }
        saveAll(updated)
        return updated
    }

    fun isRegistered(channelId: String): Boolean =
        loadAll().any { it.channelId == channelId }

    fun enabledChannelIds(): Set<String> =
        loadAll().filter { it.enabled }.map { it.channelId }.toSet()

    fun exportJson(): String {
        val arr = JSONArray()
        loadAll().forEach { arr.put(it.toJson()) }
        return arr.toString(2)
    }

    fun importJson(jsonStr: String): Int {
        val arr = JSONArray(jsonStr.trim())
        var count = 0
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val ch = RegisteredChannel.fromJson(obj)
            if (ch.channelId.startsWith("UC") && ch.channelId.length == 24) {
                upsert(ch)
                count++
            }
        }
        return count
    }

    companion object {
        private const val KEY_CHANNELS = "onlysub_channels_v1"
    }
}
