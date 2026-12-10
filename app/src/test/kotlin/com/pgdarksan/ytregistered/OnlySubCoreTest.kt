package com.pgdarksan.ytregistered

import com.pgdarksan.ytregistered.data.ChannelRepository
import com.pgdarksan.ytregistered.data.FeedVideo
import com.pgdarksan.ytregistered.data.KeyValueStore
import com.pgdarksan.ytregistered.data.MemoItem
import com.pgdarksan.ytregistered.data.MemoRepository
import com.pgdarksan.ytregistered.data.RegisteredChannel
import com.pgdarksan.ytregistered.data.VideoCacheRepository
import com.pgdarksan.ytregistered.data.WatchTimeTracker
import com.pgdarksan.ytregistered.logic.LockedPlayerScriptBuilder
import com.pgdarksan.ytregistered.logic.TimeFormatter
import com.pgdarksan.ytregistered.logic.WhitelistGuard
import com.pgdarksan.ytregistered.network.ChannelResolver
import com.pgdarksan.ytregistered.network.YouTubeRssParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun rssParserExtractsVideosAndFlagsShorts() {
        val sampleXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015"
                  xmlns:media="http://search.yahoo.com/mrss/"
                  xmlns="http://www.w3.org/2005/Atom">
              <yt:channelId>UCAuUUnT6oDeKwE6v1NGQxug</yt:channelId>
              <title>TED</title>
              <author><name>TED</name></author>
              <entry>
                <id>yt:video:dQw4w9WgXcQ</id>
                <yt:videoId>dQw4w9WgXcQ</yt:videoId>
                <yt:channelId>UCAuUUnT6oDeKwE6v1NGQxug</yt:channelId>
                <title>Deep Focus Lecture</title>
                <link rel="alternate" href="https://www.youtube.com/watch?v=dQw4w9WgXcQ"/>
                <published>2026-12-09T10:00:00+00:00</published>
                <media:group>
                  <media:thumbnail url="https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"/>
                </media:group>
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
        assertEquals("UCAuUUnT6oDeKwE6v1NGQxug", YouTubeRssParser.normalizeChannelId("AuUUnT6oDeKwE6v1NGQxug"))
        assertEquals("UCAuUUnT6oDeKwE6v1NGQxug", parsed.channelId)
        assertEquals("TED", parsed.channelTitle)
        assertEquals(2, parsed.videos.size)
        assertTrue(parsed.videos[0].isShortCandidate)
        assertFalse(parsed.videos[1].isShortCandidate)
        assertEquals("dQw4w9WgXcQ", parsed.videos[1].videoId)
    }

    @Test
    fun channelResolverParsesDirectIdAndHtmlChannelIds() {
        assertEquals("UCAuUUnT6oDeKwE6v1NGQxug", ChannelResolver.extractDirectChannelId("UCAuUUnT6oDeKwE6v1NGQxug"))
        assertEquals(
            "UCAuUUnT6oDeKwE6v1NGQxug",
            ChannelResolver.extractDirectChannelId("https://www.youtube.com/channel/UCAuUUnT6oDeKwE6v1NGQxug/videos")
        )
        assertEquals("https://www.youtube.com/@TED", ChannelResolver.normalizeLookupUrl("@TED"))
        assertEquals("https://www.youtube.com/@TED", ChannelResolver.normalizeLookupUrl("TED"))

        val watchHtml = """{"videoDetails":{"videoId":"dQw4w9WgXcQ","title":"Test","channelId":"UCAuUUnT6oDeKwE6v1NGQxug"}}"""
        assertEquals("UCAuUUnT6oDeKwE6v1NGQxug", ChannelResolver.extractChannelIdFromHtml(watchHtml, isWatchPage = true))

        val watchHtmlReal = """{"microformat":{"playerMicroformatRenderer":{"externalChannelId":"UCuAXFkgsw1L7xaCfnd5JJOw"}}}"""
        assertEquals("UCuAXFkgsw1L7xaCfnd5JJOw", ChannelResolver.extractChannelIdFromHtml(watchHtmlReal, isWatchPage = true))

        val chHtml = """<link rel="canonical" href="https://www.youtube.com/channel/UCAuUUnT6oDeKwE6v1NGQxug">"""
        assertEquals("UCAuUUnT6oDeKwE6v1NGQxug", ChannelResolver.extractChannelIdFromHtml(chHtml, isWatchPage = false))
    }

    @Test
    fun whitelistGuardStrictlyBlocksEverythingExceptAllowedVideo() {
        val allowed = "dQw4w9WgXcQ"
        assertTrue(WhitelistGuard.isMainFrameUrlAllowed("https://m.youtube.com/watch?v=dQw4w9WgXcQ", allowed))
        assertTrue(WhitelistGuard.isMainFrameUrlAllowed("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=90s", allowed))

        // Different video -> BLOCKED
        assertFalse(WhitelistGuard.isMainFrameUrlAllowed("https://m.youtube.com/watch?v=12345678901", allowed))
        // Home feed -> BLOCKED
        assertFalse(WhitelistGuard.isMainFrameUrlAllowed("https://m.youtube.com/", allowed))
        // Search results -> BLOCKED
        assertFalse(WhitelistGuard.isMainFrameUrlAllowed("https://m.youtube.com/results?search_query=test", allowed))
        // Shorts -> BLOCKED
        assertFalse(WhitelistGuard.isMainFrameUrlAllowed("https://m.youtube.com/shorts/dQw4w9WgXcQ", allowed))
        // Login -> BLOCKED
        assertFalse(WhitelistGuard.isMainFrameUrlAllowed("https://accounts.google.com/ServiceLogin", allowed))
        // Channel page -> BLOCKED
        assertFalse(WhitelistGuard.isMainFrameUrlAllowed("https://m.youtube.com/@TED", allowed))
    }

    @Test
    fun videoCacheEnforcesRegisteredChannelsOnly() {
        val store = MemStore()
        val chRepo = ChannelRepository(store)
        val cache = VideoCacheRepository(store)

        val registered = RegisteredChannel("UCAuUUnT6oDeKwE6v1NGQxug", "TED")
        chRepo.upsert(registered)

        val vAllowed = FeedVideo("dQw4w9WgXcQ", "UCAuUUnT6oDeKwE6v1NGQxug", "TED", "Allowed", "", 200L, "", "")
        val vForeign = FeedVideo("zzzzzzzzzzz", "UC9999999999999999999999", "Other", "Foreign", "", 300L, "", "")

        cache.saveCachedVideos(listOf(vAllowed, vForeign), chRepo.enabledChannelIds())
        val loaded = cache.loadCachedVideos(chRepo.enabledChannelIds())
        assertEquals(1, loaded.size)
        assertEquals("dQw4w9WgXcQ", loaded[0].videoId)

        // JSON backup roundtrip
        val exported = chRepo.exportJson()
        val chRepo2 = ChannelRepository(MemStore())
        assertEquals(1, chRepo2.importJson(exported))
        assertTrue(chRepo2.isRegistered("UCAuUUnT6oDeKwE6v1NGQxug"))
    }

    @Test
    fun memoRepositoryAndWatchTrackerWork() {
        val store = MemStore()
        val memos = MemoRepository(store)
        memos.upsert(
            MemoItem(
                id = "1",
                title = "講義メモ",
                body = "集中は環境設計で決まる",
                videoId = "dQw4w9WgXcQ",
                channelId = "UCAuUUnT6oDeKwE6v1NGQxug",
                channelName = "TED",
                videoTitle = "Deep Focus",
                timestampSeconds = 75,
                tag = "学び"
            )
        )
        assertEquals(1, memos.filter(query = "環境設計").size)
        val md = memos.exportMarkdown()
        assertTrue(md.contains("01:15"))
        assertTrue(md.contains("[TED]"))

        val tracker = WatchTimeTracker(store, todayProvider = { "2026-12-10" })
        tracker.addWatchedSeconds(600)
        assertTrue(tracker.isLimitExceeded(10))
        assertEquals("10:00", TimeFormatter.formatDurationShort(600))
    }

    @Test
    fun lockedPlayerScriptContainsVideoLockAndNoRelatedCss() {
        val js = LockedPlayerScriptBuilder.buildBootstrapScript(
            allowedVideoId = "dQw4w9WgXcQ",
            playbackRate = 2.0f,
            applyToAds = true,
            hideCommentsAndMetrics = true
        )
        assertTrue(js.contains("dQw4w9WgXcQ"))
        assertTrue(js.contains("onUnauthorizedNavigation"))
        assertTrue(js.contains("ytm-watch-next-results-renderer"))
        assertTrue(js.contains("HTMLMediaElement.prototype"))
    }

    @Test
    fun fullChannelParserAndMp4PlannerWork() {
        val pageJson = org.json.JSONObject(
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
                },
                {
                  "continuationItemRenderer": {
                    "continuationEndpoint": {"continuationCommand": {"token": "CONT_XYZ"}}
                  }
                }
              ]
            }
            """.trimIndent()
        )
        val (videos, nextTok) = com.pgdarksan.ytregistered.network.ChannelAllVideosFetcher.parsePageJson(
            pageJson, "UCAuUUnT6oDeKwE6v1NGQxug", "TED"
        )
        assertEquals(1, videos.size)
        assertEquals("Full Channel Lecture", videos[0].title)
        assertEquals("18:20", videos[0].durationText)
        assertEquals("CONT_XYZ", nextTok)

        val sd = org.json.JSONObject(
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
        val plan = com.pgdarksan.ytregistered.network.Mp4Downloader.selectBestStreamPlan(
            sd, com.pgdarksan.ytregistered.data.Mp4Quality.HD_720P, "ua"
        )
        assertEquals("https://example.com/720.mp4", plan?.adaptiveVideoUrl)
        assertEquals("https://example.com/aud.m4a", plan?.adaptiveAudioUrl)
        assertEquals("Clean_Name", com.pgdarksan.ytregistered.network.Mp4Downloader.sanitizeFileName("Clean/Name:*?"))
    }
}
