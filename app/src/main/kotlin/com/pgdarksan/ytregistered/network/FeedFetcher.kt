package com.pgdarksan.ytregistered.network

import com.pgdarksan.ytregistered.data.FeedVideo
import com.pgdarksan.ytregistered.data.RegisteredChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

data class FeedFetchSummary(
    val videos: List<FeedVideo>,
    val succeededChannels: Int,
    val failedChannels: List<String>
)

object FeedFetcher {

    suspend fun fetchAll(channels: List<RegisteredChannel>): FeedFetchSummary = withContext(Dispatchers.IO) {
        val enabled = channels.filter { it.enabled && it.channelId.isNotBlank() }
        if (enabled.isEmpty()) {
            return@withContext FeedFetchSummary(emptyList(), 0, emptyList())
        }

        val allowedIds = enabled.map { it.channelId }.toSet()
        val failed = mutableListOf<String>()
        var okCount = 0

        val results = coroutineScope {
            enabled.map { ch ->
                async {
                    try {
                        val xml = ChannelResolver.httpGetText(ch.feedUrl(), timeoutMs = 10000)
                        val parsed = YouTubeRssParser.parse(
                            xml = xml,
                            fallbackChannelId = ch.channelId,
                            fallbackChannelName = ch.name
                        )
                        // Strictly enforce channelId whitelist
                        Result.success(parsed.videos.filter { it.channelId in allowedIds })
                    } catch (e: Exception) {
                        Result.failure(Exception("${ch.name}: ${e.message}"))
                    }
                }
            }.awaitAll()
        }

        val allVideos = mutableListOf<FeedVideo>()
        results.forEachIndexed { idx, res ->
            res.onSuccess { list ->
                okCount++
                allVideos.addAll(list)
            }.onFailure {
                failed.add(enabled[idx].name)
            }
        }

        val dedupSorted = allVideos
            .filter { it.channelId in allowedIds }
            .distinctBy { it.videoId }
            .sortedByDescending { it.publishedEpochMs }

        FeedFetchSummary(
            videos = dedupSorted,
            succeededChannels = okCount,
            failedChannels = failed
        )
    }
}
