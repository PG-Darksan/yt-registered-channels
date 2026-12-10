package com.pgdarksan.ytregistered.logic

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

object TimeFormatter {

    fun formatTimestamp(totalSeconds: Int): String {
        if (totalSeconds < 0) return "00:00"
        val hrs = totalSeconds / 3600
        val mins = (totalSeconds % 3600) / 60
        val secs = totalSeconds % 60
        return if (hrs > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    fun formatDurationShort(totalSeconds: Int): String {
        val safe = totalSeconds.coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", safe / 60, safe % 60)
    }

    fun formatRate(rate: Float): String {
        val v = rate.coerceIn(0.25f, 16.0f)
        val r = (v * 100f).roundToInt()
        return when {
            r % 10 == 0 -> String.format(Locale.US, "%.1fx", v)
            else -> String.format(Locale.US, "%.2fx", v)
        }
    }

    fun formatRelativeDate(epochMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (epochMs <= 0L) return ""
        val diffMin = ((nowMs - epochMs) / 60000L).coerceAtLeast(0L)
        return when {
            diffMin < 60 -> "${diffMin}分前"
            diffMin < 60 * 24 -> "${diffMin / 60}時間前"
            diffMin < 60 * 24 * 7 -> "${diffMin / (60 * 24)}日前"
            else -> SimpleDateFormat("yyyy/MM/dd", Locale.JAPAN).format(Date(epochMs))
        }
    }
}
