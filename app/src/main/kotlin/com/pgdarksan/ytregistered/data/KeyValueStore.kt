package com.pgdarksan.ytregistered.data

import java.time.LocalDate

interface KeyValueStore {
    fun getString(key: String, default: String = ""): String
    fun putString(key: String, value: String)
    fun getInt(key: String, default: Int = 0): Int
    fun putInt(key: String, value: Int)
    fun getFloat(key: String, default: Float = 0f): Float
    fun putFloat(key: String, value: Float)
    fun getBoolean(key: String, default: Boolean = false): Boolean
    fun putBoolean(key: String, value: Boolean)
}

class WatchTimeTracker(
    private val store: KeyValueStore,
    private val todayProvider: () -> String = { LocalDate.now().toString() }
) {
    private fun ensureCurrentDay() {
        val today = todayProvider()
        if (store.getString(KEY_DATE, "") != today) {
            store.putString(KEY_DATE, today)
            store.putInt(KEY_SECONDS, 0)
            store.putInt(KEY_BONUS_SECONDS, 0)
        }
    }

    fun getWatchedSecondsToday(): Int {
        ensureCurrentDay()
        return store.getInt(KEY_SECONDS, 0).coerceAtLeast(0)
    }

    fun addWatchedSeconds(deltaSec: Int): Int {
        ensureCurrentDay()
        if (deltaSec <= 0) return getWatchedSecondsToday()
        val updated = getWatchedSecondsToday() + deltaSec
        store.putInt(KEY_SECONDS, updated)
        return updated
    }

    fun grantExtensionMinutes(minutes: Int) {
        ensureCurrentDay()
        if (minutes <= 0) return
        val updated = store.getInt(KEY_BONUS_SECONDS, 0).coerceAtLeast(0) + minutes * 60
        store.putInt(KEY_BONUS_SECONDS, updated)
    }

    fun effectiveLimitSeconds(baseLimitMinutes: Int): Int {
        if (baseLimitMinutes <= 0) return Int.MAX_VALUE
        ensureCurrentDay()
        return baseLimitMinutes * 60 + store.getInt(KEY_BONUS_SECONDS, 0).coerceAtLeast(0)
    }

    fun isLimitExceeded(baseLimitMinutes: Int): Boolean {
        if (baseLimitMinutes <= 0) return false
        return getWatchedSecondsToday() >= effectiveLimitSeconds(baseLimitMinutes)
    }

    fun remainingSeconds(baseLimitMinutes: Int): Int {
        if (baseLimitMinutes <= 0) return Int.MAX_VALUE
        return (effectiveLimitSeconds(baseLimitMinutes) - getWatchedSecondsToday()).coerceAtLeast(0)
    }

    fun resetToday() {
        store.putString(KEY_DATE, todayProvider())
        store.putInt(KEY_SECONDS, 0)
        store.putInt(KEY_BONUS_SECONDS, 0)
    }

    companion object {
        private const val KEY_DATE = "onlysub_watch_date"
        private const val KEY_SECONDS = "onlysub_watch_seconds"
        private const val KEY_BONUS_SECONDS = "onlysub_watch_bonus"
    }
}
