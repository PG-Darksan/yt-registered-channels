package com.pgdarksan.ytregistered.data

import android.content.Context
import android.content.SharedPreferences
import com.pgdarksan.ytregistered.logic.FeedSortOrder
import com.pgdarksan.ytregistered.logic.TimeFormatter

class SharedPrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun getString(key: String, default: String): String = prefs.getString(key, default) ?: default
    override fun putString(key: String, value: String) { prefs.edit().putString(key, value).apply() }
    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)
    override fun putInt(key: String, value: Int) { prefs.edit().putInt(key, value).apply() }
    override fun getFloat(key: String, default: Float): Float = prefs.getFloat(key, default)
    override fun putFloat(key: String, value: Float) { prefs.edit().putFloat(key, value).apply() }
    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    override fun putBoolean(key: String, value: Boolean) { prefs.edit().putBoolean(key, value).apply() }
}

class AppPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("onlysub_prefs_v1", Context.MODE_PRIVATE)

    val store: KeyValueStore = SharedPrefsStore(prefs)
    val channelRepository = ChannelRepository(store)
    val videoCacheRepository = VideoCacheRepository(store)
    val memoRepository = MemoRepository(store)

    fun loadAntiDopamineSettings(): AntiDopamineSettings = AntiDopamineSettings(
        excludeShorts = store.getBoolean("os_exclude_shorts", true),
        grayscaleThumbnails = store.getBoolean("os_grayscale_thumbs", true),
        hideThumbnailsCompletely = store.getBoolean("os_hide_thumbs", false),
        grayscalePlayerScreen = store.getBoolean("os_grayscale_player", false),
        defaultPlaybackRate = store.getFloat("os_playback_rate", 1.5f)
            .coerceIn(TimeFormatter.MIN_RATE, TimeFormatter.MAX_RATE),
        applyRateToAds = store.getBoolean("os_apply_rate_ads", true),
        autoClickAdSkip = store.getBoolean("os_auto_skip_ad", true),
        lockUntilVideoEnds = store.getBoolean("os_lock_until_video_ends", false)
    )

    fun saveAntiDopamineSettings(s: AntiDopamineSettings) {
        prefs.edit()
            .putBoolean("os_exclude_shorts", s.excludeShorts)
            .putBoolean("os_grayscale_thumbs", s.grayscaleThumbnails)
            .putBoolean("os_hide_thumbs", s.hideThumbnailsCompletely)
            .putBoolean("os_grayscale_player", s.grayscalePlayerScreen)
            .putFloat("os_playback_rate", s.defaultPlaybackRate.coerceIn(TimeFormatter.MIN_RATE, TimeFormatter.MAX_RATE))
            .putBoolean("os_apply_rate_ads", s.applyRateToAds)
            .putBoolean("os_auto_skip_ad", s.autoClickAdSkip)
            .putBoolean("os_lock_until_video_ends", s.lockUntilVideoEnds)
            .apply()
    }

    fun loadFeedSortOrder(): FeedSortOrder =
        FeedSortOrder.fromCode(store.getString("os_feed_sort_order", FeedSortOrder.NEWEST_FIRST.code))

    fun saveFeedSortOrder(order: FeedSortOrder) {
        store.putString("os_feed_sort_order", order.code)
    }
}
