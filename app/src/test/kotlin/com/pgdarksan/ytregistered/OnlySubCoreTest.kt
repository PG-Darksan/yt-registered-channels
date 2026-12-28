package com.pgdarksan.ytregistered

import com.pgdarksan.ytregistered.data.ChannelRepository
import com.pgdarksan.ytregistered.data.FeedVideo
import com.pgdarksan.ytregistered.data.KeyValueStore
import com.pgdarksan.ytregistered.data.MemoItem
import com.pgdarksan.ytregistered.data.MemoRepository
import com.pgdarksan.ytregistered.data.Mp4Quality
import com.pgdarksan.ytregistered.data.RegisteredChannel
import com.pgdarksan.ytregistered.data.VideoCacheRepository
import com.pgdarksan.ytregistered.data.WatchTimeTracker
import com.pgdarksan.ytregistered.logic.FeedOrganizer
import com.pgdarksan.ytregistered.logic.FeedSortOrder
import com.pgdarksan.ytregistered.logic.LockedPlayerScriptBuilder
import com.pgdarksan.ytregistered.logic.TimeFormatter
import com.pgdarksan.ytregistered.logic.WhitelistGuard
import com.pgdarksan.ytregistered.network.ChannelAllVideosFetcher
import com.pgdarksan.ytregistered.network.ChannelResolver
import com.pgdarksan.ytregistered.network.Mp4Downloader
import com.pgdarksan.ytregistered.network.YouTubeRssParser
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemStore : KeyValueStore {
    private val map = mutableMapOf<String, Any>()
    override fun getString(key: String, default: String): String = map[key] as? String ?: default
    override fun putString(key: String, value: String) { map[key] = value }
    override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
    override fun putInt(key: String, value: Int) { map[key] = value }
    override fun getFloat(key: String, default: Float): Float = map[key] as? Float ?: default
    override fun putFloat(key: String, value: Float) { map[key] = value }
    override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
    override fun putBoolean(key: String, value: Boolean) { map[key] = value }
}

class OnlySubCoreTest {

    @Test
    fun speedSliderMappingRoundtripsKeySpeeds() {
        listOf(1.0f, 1.05f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 4.0f, 5.0f).forEach { target ->
            val p = TimeFormatter.speedToSliderProgress(target)
            assertEquals(target, TimeFormatter.sliderProgressToSpeed(p), 0.001f)
        }
        assertEquals(5.0f, TimeFormatter.clampRate(16.0f), 0.001f)
        assertEquals(TimeFormatter.SLIDER_MAX, TimeFormatter.speedToSliderProgress(16.0f))
        assertEquals("5.0x", TimeFormatter.formatRate(TimeFormatter.MAX_RATE))
        // Below 1.0x is no longer offered; rates saved by older versions are raised to 1.0x
        assertEquals("1.0x", TimeFormatter.formatRate(TimeFormatter.MIN_RATE))
        assertEquals(1.0f, TimeFormatter.clampRate(0.25f), 0.001f)
        assertEquals(1.0f, TimeFormatter.sliderProgressToSpeed(0), 0.001f)
    }

    @Test
    fun rssParserExtractsVideosAndFlagsShorts() {
        val sampleXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015"
                  xmlns:media="http://search.yahoo.com/mrss/"
                  xmlns="http://www.w3.org/2005/Atom">
              <yt:channelId>AuUUnT6oDeKwE6v1NGQxug</yt:channelId>
              <title>TED</title>
              <author><name>TED</name></author>
              <entry>
                <id>yt:video:dQw4w9WgXcQ</id>
                <yt:videoId>dQw4w9WgXcQ</yt:videoId>
                <yt:channelId>UCAuUUnT6oDeKwE6v1NGQxug</yt:channelId>
                <title>Deep Focus Lecture</title>
                <link rel="alternate" href="https://www.youtube.com/watch?v=dQw4w9WgXcQ"/>
                <published>2026-12-09T10:00:00+00:00</published>
              </entry>
              <entry>
                <id>yt:video:abcdefghijk</id>
                <yt:videoId>abcdefghijk</yt:videoId>
                <yt:channelId>UCAuUUnT6oDeKwE6v1NGQxug</yt:channelId>
                <title>Quick Clip #shorts</title>
                <link rel="alternate" href="https://www.youtube.com/shorts/abcdefghijk"/>
                <published>2026-12-10T01:00:00+00:00</published>
              </entry>
            </feed>
        """.trimIndent()

        val parsed = YouTubeRssParser.parse(sampleXml)
        assertEquals("UCAuUUnT6oDeKwE6v1NGQxug", parsed.channelId)
        assertEquals(2, parsed.videos.size)
        assertTrue(parsed.videos[0].isShortCandidate)
        assertFalse(parsed.videos[1].isShortCandidate)
    }

    @Test
    fun channelResolverAndWhitelistGuardWork() {
        assertEquals("UCAuUUnT6oDeKwE6v1NGQxug", ChannelResolver.extractDirectChannelId("UCAuUUnT6oDeKwE6v1NGQxug"))
        val watchHtmlReal = """{"microformat":{"playerMicroformatRenderer":{"externalChannelId":"UCuAXFkgsw1L7xaCfnd5JJOw"}}}"""
        assertEquals("UCuAXFkgsw1L7xaCfnd5JJOw", ChannelResolver.extractChannelIdFromHtml(watchHtmlReal, isWatchPage = true))

        val allowed = "dQw4w9WgXcQ"
        assertTrue(WhitelistGuard.isMainFrameUrlAllowed("https://m.youtube.com/watch?v=dQw4w9WgXcQ", allowed))
        assertFalse(WhitelistGuard.isMainFrameUrlAllowed("https://m.youtube.com/watch?v=12345678901", allowed))
        assertFalse(WhitelistGuard.isMainFrameUrlAllowed("https://m.youtube.com/results?search_query=test", allowed))
        assertFalse(WhitelistGuard.isMainFrameUrlAllowed("https://m.youtube.com/shorts/dQw4w9WgXcQ", allowed))
    }

    @Test
    fun videoCachePlainMemoAndLockdownScriptWork() {
        val store = MemStore()
        val chRepo = ChannelRepository(store)
        val cache = VideoCacheRepository(store)
        chRepo.upsert(RegisteredChannel("UCAuUUnT6oDeKwE6v1NGQxug", "TED"))
        val vAllowed = FeedVideo("dQw4w9WgXcQ", "UCAuUUnT6oDeKwE6v1NGQxug", "TED", "Allowed", "", 200L, "", "")
        val vForeign = FeedVideo("zzzzzzzzzzz", "UC9999999999999999999999", "Other", "Foreign", "", 300L, "", "")
        cache.saveCachedVideos(listOf(vAllowed, vForeign), chRepo.enabledChannelIds())
        assertEquals(1, cache.loadCachedVideos(chRepo.enabledChannelIds()).size)

        val memos = MemoRepository(store)
        memos.upsert(MemoItem(id = "1", body = "集中は環境設計で決まる"))
        assertEquals(1, memos.search("環境設計").size)

        val tracker = WatchTimeTracker(store, todayProvider = { "2026-12-10" })
        tracker.addWatchedSeconds(600)
        assertTrue(tracker.isLimitExceeded(10))

        val js = LockedPlayerScriptBuilder.buildBootstrapScript("dQw4w9WgXcQ", 2.0f, true)
        assertTrue(js.contains("ytm-subscribe-button-renderer"))
        assertTrue(js.contains("segmented-like-dislike-button-view-model"))
        assertTrue(js.contains("ytm-comment-section-renderer"))
        assertTrue(js.contains("HTMLMediaElement.prototype"))
        assertTrue(js.contains("defaultPlaybackRate"))
    }

    @Test
    fun fullChannelParserAndMp4PlannerWork() {
        val pageJson = JSONObject(
            """
            {
              "items": [
                {
                  "lockupViewModel": {
                    "contentType": "LOCKUP_CONTENT_TYPE_VIDEO",
                    "contentId": "K3XG7ndEq74",
                    "metadata": {
                      "lockupMetadataViewModel": {
                        "title": {"content": "Full Channel Lecture"},
                        "metadata": {
                          "contentMetadataViewModel": {
                            "metadataRows": [{"metadataParts": [{"text": {"content": "3日前"}}]}]
                          }
                        }
                      }
                    },
                    "contentImage": {
                      "thumbnailViewModel": {
                        "overlays": [{"thumbnailBottomOverlayViewModel": {"badges": [{"thumbnailBadgeViewModel": {"text": "18:20"}}]}}],
                        "image": {"sources": [{"url": "https://i.ytimg.com/vi/K3XG7ndEq74/hqdefault.jpg"}]}
                      }
                    }
                  }
                }
              ]
            }
            """.trimIndent()
        )
        val (videos, _) = ChannelAllVideosFetcher.parsePageJson(pageJson, "UCAuUUnT6oDeKwE6v1NGQxug", "TED")
        assertEquals(1, videos.size)
        val sd = JSONObject(
            """
            {
              "formats": [{"itag": 18, "height": 360, "mimeType": "video/mp4", "url": "https://example.com/360.mp4"}],
              "adaptiveFormats": [
                {"itag": 136, "height": 720, "mimeType": "video/mp4; codecs=\"avc1.4d401f\"", "url": "https://example.com/720.mp4"},
                {"itag": 140, "bitrate": 130000, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "url": "https://example.com/aud.m4a"}
              ]
            }
            """.trimIndent()
        )
        val plan = Mp4Downloader.selectBestStreamPlan(sd, Mp4Quality.HD_720P, "ua")
        assertEquals("https://example.com/720.mp4", plan?.adaptiveVideoUrl)
        assertEquals("Clean_Name", Mp4Downloader.sanitizeFileName("Clean/Name:*?"))
    }

    @Test
    fun feedOrganizerSortDragReorderAndDismissPersistenceWork() {
        assertEquals(225, FeedOrganizer.parseDurationSeconds("3:45"))
        assertEquals(3922, FeedOrganizer.parseDurationSeconds("1:05:22"))
        assertNull(FeedOrganizer.parseDurationSeconds("LIVE"))

        val v1 = FeedVideo("id1", "ch1", "Ch", "Beta", "", 1000L, "", "", durationText = "10:00", sortOrder = 0)
        val v2 = FeedVideo("id2", "ch1", "Ch", "Alpha", "", 900L, "", "", durationText = "2:30", sortOrder = 1)
        val v3 = FeedVideo("id3", "ch1", "Ch", "Gamma", "", 0L, "", "", durationText = "1:00:00", sortOrder = 2)
        val v4 = FeedVideo("id4", "ch1", "Ch", "Live", "", 0L, "", "", durationText = "LIVE", sortOrder = 3)
        val list = listOf(v1, v2, v3, v4)

        assertEquals(listOf("id1", "id2", "id3", "id4"),
            FeedOrganizer.applySort(list, FeedSortOrder.NEWEST_FIRST).map { it.videoId })
        assertEquals(listOf("id4", "id3", "id2", "id1"),
            FeedOrganizer.applySort(list, FeedSortOrder.OLDEST_FIRST).map { it.videoId })
        assertEquals(listOf("id2", "id1", "id3", "id4"),
            FeedOrganizer.applySort(list, FeedSortOrder.TITLE_ASC).map { it.videoId })
        assertEquals(listOf("id4", "id3", "id1", "id2"),
            FeedOrganizer.applySort(list, FeedSortOrder.TITLE_DESC).map { it.videoId })
        assertEquals(listOf("id2", "id1", "id3", "id4"),
            FeedOrganizer.applySort(list, FeedSortOrder.DURATION_SHORT).map { it.videoId })
        assertEquals(listOf("id3", "id1", "id2", "id4"),
            FeedOrganizer.applySort(list, FeedSortOrder.DURATION_LONG).map { it.videoId })

        val manual = FeedOrganizer.moveByVideoId(listOf("id1", "id2", "id3", "id4"), "id3", "id1")
        assertEquals(listOf("id3", "id1", "id2", "id4"), manual)
        assertEquals(listOf("id3", "id1", "id2", "id4"),
            FeedOrganizer.applySort(list, FeedSortOrder.MANUAL, manual).map { it.videoId })

        val store = MemStore()
        val cache = VideoCacheRepository(store)
        val allowed = setOf("ch1")
        cache.saveCachedVideos(list, allowed)
        cache.dismissVideoIds(listOf("id2"), allowed)
        assertEquals(listOf("id1", "id3", "id4"), cache.loadCachedVideos(allowed).map { it.videoId })

        // Re-saving full list must NOT re-add dismissed video
        cache.saveCachedVideos(list, allowed)
        assertEquals(listOf("id1", "id3", "id4"), cache.loadCachedVideos(allowed).map { it.videoId })

        // Restoring dismissed video brings it back
        cache.restoreVideoIds(listOf(v2), allowed)
        assertEquals(4, cache.loadCachedVideos(allowed).size)

        cache.saveManualOrderIds(manual)
        assertEquals(manual, cache.getManualOrderIds())
    }

    @Test
    fun studyFocusFeaturesWork() {
        assertEquals("12:34", TimeFormatter.formatDurationShort(754))
        assertEquals("1:05:22", TimeFormatter.formatDurationShort(3922))
        assertEquals(754, TimeFormatter.extractFirstTimestampSeconds("[12:34] 重要ポイント"))
        assertEquals(3922, TimeFormatter.extractFirstTimestampSeconds("解説 1:05:22 から"))
        assertNull(TimeFormatter.extractFirstTimestampSeconds("時刻なしメモ"))

        val store = MemStore()
        val cache = VideoCacheRepository(store)
        cache.saveVideoProgress("vid1", 120, 600)
        val prog = cache.getVideoProgress("vid1")
        assertEquals(120, prog?.positionSec)
        assertEquals(20, prog?.progressPercent())

        // Near-end progress automatically clears resume point
        cache.saveVideoProgress("vid1", 595, 600)
        assertNull(cache.getVideoProgress("vid1"))

        assertTrue(cache.toggleWatched("vid1"))
        assertTrue("vid1" in cache.getWatchedVideoIds())
        assertFalse(cache.toggleWatched("vid1"))
        assertFalse("vid1" in cache.getWatchedVideoIds())

        val js = LockedPlayerScriptBuilder.buildBootstrapScript("dQw4w9WgXcQ", 16.0f, true, autoClickAdSkip = true)
        assertTrue(js.contains("video-owner-view-model"))
        assertTrue(js.contains("yt-avatar-shape"))
        assertTrue(js.contains("branding-img-container"))
        assertTrue(js.contains("setAbLoop"))
        assertTrue(js.contains("autoClickAdSkip"))
        assertTrue(js.contains("watch-below-the-player"))
        assertTrue(js.contains("ytm-slim-video-information-renderer"))
        assertTrue(js.contains("findPlayerRoot"))
        assertTrue(js.contains("centerPlayer"))
        assertTrue(js.contains("translateY(-50%)"))
        assertTrue(js.contains("\"playbackRate\":5"))
        assertTrue(js.contains("if (r > 5.0) r = 5.0;"))
        assertTrue(LockedPlayerScriptBuilder.buildRecenterScript().contains("recenter"))
        assertTrue(LockedPlayerScriptBuilder.buildUpdateRateScript("dQw4w9WgXcQ", 12.0f, true).contains("\"playbackRate\":5"))
    }

    @Test
    fun durationFilterAndRssMetadataMergeWork() {
        val under5 = com.pgdarksan.ytregistered.logic.DurationFilter(maxMinutes = 5)
        assertTrue(under5.matches("4:59"))
        assertTrue(under5.matches("5:00"))
        assertFalse(under5.matches("5:01"))
        assertFalse(under5.matches("LIVE"))
        assertFalse(under5.matches(""))
        assertEquals("〜5分", under5.chipLabel())

        val swapped = com.pgdarksan.ytregistered.logic.DurationFilter(minMinutes = 30, maxMinutes = 10)
        assertEquals("10〜30分", swapped.chipLabel())
        assertTrue(swapped.matches("15:00"))
        assertFalse(swapped.matches("9:59"))
        assertFalse(swapped.matches("30:01"))

        val over60 = com.pgdarksan.ytregistered.logic.DurationFilter(minMinutes = 60)
        assertEquals("1時間〜", over60.chipLabel())
        assertTrue(over60.matches("1:00:00"))
        assertFalse(over60.matches("59:59"))

        // RSS refresh without durationText must preserve previously cached durationText
        val store = MemStore()
        val cache = VideoCacheRepository(store)
        val allowed = setOf("ch1")
        val fullVideo = FeedVideo("v1", "ch1", "Ch", "Lecture", "", 0L, "", "", durationText = "42:15", sortOrder = 1)
        val rssVideo = FeedVideo("v1", "ch1", "Ch", "Lecture", "2026-12-10", 5000L, "", "", durationText = "", sortOrder = 0)
        cache.saveCachedVideos(listOf(rssVideo, fullVideo), allowed)
        val loaded = cache.loadCachedVideos(allowed)
        assertEquals(1, loaded.size)
        assertEquals("42:15", loaded[0].durationText)
        assertEquals(5000L, loaded[0].publishedEpochMs)
    }

    @Test
    fun unifiedMemoRepositoryLegacyMigrationAndGateFrequencyPolicyWork() {
        val store = MemStore()
        var nowMs = 1_000_000L
        var today = "2026-12-10"

        // Pre-populate legacy ToDo entries and existing memo before first unified load
        store.putString(
            "onlysub_todos_v1",
            """[{"id":"legacy-1","text":"英単語 30個","done":false,"createdAt":1000},{"id":"legacy-2","text":"完了済みタスク","done":true,"createdAt":1500}]"""
        )
        store.putString(
            "onlysub_memos_v1",
            """[{"id":"memo-1","body":"既存メモ","updatedAt":1200}]"""
        )

        val repo = com.pgdarksan.ytregistered.data.MemoRepository(
            store = store,
            nowProvider = { nowMs },
            todayProvider = { today }
        )

        // Default frequency is OFF: the gate never opens unless the user opts in
        assertEquals(com.pgdarksan.ytregistered.data.MemoGateFrequency.OFF, repo.loadFrequency())
        assertFalse(repo.shouldShowGate())

        // Legacy ToDos are automatically merged into unified memos (incomplete newest first, completed after)
        val migrated = repo.loadAll()
        assertEquals(3, migrated.size)
        assertEquals("既存メモ", migrated[0].body)
        assertEquals("英単語 30個", migrated[1].body)
        assertFalse(migrated[1].done)
        assertEquals("完了済みタスク", migrated[2].body)
        assertTrue(migrated[2].done)

        // Adding, toggling done, updating, and clearing completed
        nowMs = 2_000L
        repo.add("数学 課題")
        val afterAdd = repo.loadAll()
        assertEquals("数学 課題", afterAdd[0].body)

        repo.toggleDone(afterAdd[0].id)
        val afterToggle = repo.loadAll()
        assertEquals("既存メモ", afterToggle[0].body)
        assertTrue(afterToggle.first { it.body == "数学 課題" }.done)

        val target = afterToggle.first { it.body == "英単語 30個" }
        nowMs = 3_000L
        repo.upsert(target.copy(body = "英単語 50個"))
        assertEquals("英単語 50個", repo.loadAll()[0].body)

        repo.clearCompleted()
        val remaining = repo.loadAll()
        assertEquals(2, remaining.size)
        assertTrue(remaining.none { it.done })

        // Frequency: EVERY_TIME always shows even after confirmation
        repo.saveFrequency(com.pgdarksan.ytregistered.data.MemoGateFrequency.EVERY_TIME)
        nowMs = 10_000_000L
        repo.markGateConfirmed()
        assertTrue(repo.shouldShowGate())

        // Frequency: EVERY_15_MIN suppresses before 15m, shows at/after 15m
        repo.saveFrequency(com.pgdarksan.ytregistered.data.MemoGateFrequency.EVERY_15_MIN)
        assertFalse(repo.shouldShowGate())
        nowMs += 14 * 60_000L
        assertFalse(repo.shouldShowGate())
        nowMs += 60_000L
        assertTrue(repo.shouldShowGate())

        // Frequency: ONCE_PER_DAY suppresses same day, shows next day
        repo.saveFrequency(com.pgdarksan.ytregistered.data.MemoGateFrequency.ONCE_PER_DAY)
        repo.markGateConfirmed()
        assertFalse(repo.shouldShowGate())
        today = "2026-12-11"
        assertTrue(repo.shouldShowGate())

        // Frequency: OFF never shows
        repo.saveFrequency(com.pgdarksan.ytregistered.data.MemoGateFrequency.OFF)
        assertFalse(repo.shouldShowGate())
    }

    @Test
    fun voiceMemoTextInsertionAndVideoExitLockPolicyWork() {
        // Empty text
        assertEquals("音声メモ" to 4, com.pgdarksan.ytregistered.logic.MemoTextHelper.insertSpokenText("", 0, 0, "  音声メモ  ", multiline = true))
        // Appending after timestamp ending with space does not insert extra newline
        assertEquals(
            "[03:15] 重要ポイント" to 14,
            com.pgdarksan.ytregistered.logic.MemoTextHelper.insertSpokenText("[03:15] ", 8, 8, "重要ポイント", multiline = true)
        )
        // Appending to existing multiline text adds newline; single-line adds space
        assertEquals(
            "1行目\n2行目" to 7,
            com.pgdarksan.ytregistered.logic.MemoTextHelper.insertSpokenText("1行目", -1, -1, "2行目", multiline = true)
        )
        assertEquals(
            "英単語 復習" to 6,
            com.pgdarksan.ytregistered.logic.MemoTextHelper.insertSpokenText("英単語", 3, 3, "復習", multiline = false)
        )

        // Spoken text fills an empty bullet and continues a bullet list
        assertEquals(
            "・牛乳" to 3,
            com.pgdarksan.ytregistered.logic.MemoTextHelper.insertSpokenText("・", 1, 1, "牛乳", multiline = true)
        )
        assertEquals(
            "・牛乳\n・卵" to 6,
            com.pgdarksan.ytregistered.logic.MemoTextHelper.insertSpokenText("・牛乳", 3, 3, "卵", multiline = true)
        )

        // Video exit lock disabled never locks
        val unlockedPolicy = com.pgdarksan.ytregistered.logic.VideoExitLockPolicy(isSettingEnabled = false)
        assertFalse(unlockedPolicy.isLocked())

        // Video exit lock enabled ignores pre-roll ad & post-ad stale ended frame, then unlocks on main video end
        val lockPolicy = com.pgdarksan.ytregistered.logic.VideoExitLockPolicy(isSettingEnabled = true)
        assertTrue(lockPolicy.isLocked())
        assertFalse(lockPolicy.onPlayerState(isAd = true, isPlaying = true, isEnded = false, currentTimeSec = 5, durationSec = 15))
        assertFalse(lockPolicy.onVideoEndedEvent(isAd = true, durationSec = 15))
        // Immediately after ad ends before main video begins, stale ended event must NOT unlock
        assertFalse(lockPolicy.onVideoEndedEvent(isAd = false, durationSec = 15))
        assertTrue(lockPolicy.isLocked())

        // Main video playback starts
        assertFalse(lockPolicy.onPlayerState(isAd = false, isPlaying = true, isEnded = false, currentTimeSec = 10, durationSec = 120))
        assertEquals(110, lockPolicy.remainingSeconds())
        assertTrue(lockPolicy.isLocked())

        // Main video finishes -> unlocks once
        assertTrue(lockPolicy.onPlayerState(isAd = false, isPlaying = false, isEnded = true, currentTimeSec = 120, durationSec = 120))
        assertFalse(lockPolicy.isLocked())
        assertFalse(lockPolicy.onVideoEndedEvent(isAd = false, durationSec = 120))

        // Short video without ads unlocks via ended event
        val shortPolicy = com.pgdarksan.ytregistered.logic.VideoExitLockPolicy(isSettingEnabled = true)
        assertTrue(shortPolicy.onVideoEndedEvent(isAd = false, durationSec = 2))
        assertFalse(shortPolicy.isLocked())

        // Emergency unlock releases lock immediately
        val emergencyPolicy = com.pgdarksan.ytregistered.logic.VideoExitLockPolicy(isSettingEnabled = true)
        assertTrue(emergencyPolicy.isLocked())
        emergencyPolicy.unlockEmergency()
        assertFalse(emergencyPolicy.isLocked())

        // Lockdown JS reports ended-mode & onVideoEnded to bridge
        val js = LockedPlayerScriptBuilder.buildBootstrapScript("dQw4w9WgXcQ", 2.0f, true)
        assertTrue(js.contains("detectEnded"))
        assertTrue(js.contains("ended-mode"))
        assertTrue(js.contains("onVideoEnded"))
        assertTrue(js.contains("isEnded"))
    }

    @Test
    fun singleVideoLinkExtractionParsingAndStorageWork() {
        assertEquals("dQw4w9WgXcQ", ChannelResolver.extractVideoId("https://youtu.be/dQw4w9WgXcQ?si=abc"))
        assertEquals("dQw4w9WgXcQ", ChannelResolver.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s"))
        assertEquals("dQw4w9WgXcQ", ChannelResolver.extractVideoId("https://m.youtube.com/watch?feature=share&v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", ChannelResolver.extractVideoId("https://www.youtube.com/live/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", ChannelResolver.extractVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", ChannelResolver.extractVideoId("おすすめ動画 https://youtu.be/dQw4w9WgXcQ 見て"))
        assertNull(ChannelResolver.extractVideoId("https://www.youtube.com/@TED"))
        assertNull(ChannelResolver.extractVideoId("UCAuUUnT6oDeKwE6v1NGQxug"))

        val sampleWatchHtml = """
            <html><head><title>Linear Algebra Intro - YouTube</title></head>
            <body><script>var ytInitialPlayerResponse = {"videoDetails":{"videoId":"dQw4w9WgXcQ","title":"Linear Algebra Intro","lengthSeconds":"1245","author":"MathLab"}};</script></body></html>
        """.trimIndent()
        val parsed = ChannelResolver.parseSingleVideoFromHtml("dQw4w9WgXcQ", sampleWatchHtml, nowMs = 9999L)
        assertEquals("dQw4w9WgXcQ", parsed?.videoId)
        assertEquals(ChannelResolver.SINGLE_VIDEO_CHANNEL_ID, parsed?.channelId)
        assertEquals("Linear Algebra Intro", parsed?.title)
        assertEquals("MathLab", parsed?.channelName)
        assertEquals("20:45", parsed?.durationText)

        // Standalone single videos persist and load even when 0 channels are registered
        val store = MemStore()
        val cache = VideoCacheRepository(store)
        cache.upsertSingleVideo(parsed!!)
        assertTrue(cache.isSingleVideo("dQw4w9WgXcQ"))
        val loadedWithNoChannels = cache.loadCachedVideos(emptySet())
        assertEquals(1, loadedWithNoChannels.size)
        assertEquals("dQw4w9WgXcQ", loadedWithNoChannels[0].videoId)

        // Dismiss hides single video; Undo restore AND clearDismissed both bring it back
        cache.dismissVideoIds(listOf("dQw4w9WgXcQ"), emptySet())
        assertTrue(cache.loadCachedVideos(emptySet()).isEmpty())
        assertFalse(cache.isSingleVideo("dQw4w9WgXcQ"))

        cache.clearDismissedVideoIds()
        assertEquals(1, cache.loadCachedVideos(emptySet()).size)
        assertTrue(cache.isSingleVideo("dQw4w9WgXcQ"))

        cache.dismissVideoIds(listOf("dQw4w9WgXcQ"), emptySet())
        cache.restoreVideoIds(listOf(parsed), emptySet())
        assertEquals(1, cache.loadCachedVideos(emptySet()).size)
    }
}
