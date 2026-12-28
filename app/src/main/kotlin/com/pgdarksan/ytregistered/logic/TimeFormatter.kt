package com.pgdarksan.ytregistered.logic

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

object TimeFormatter {
    const val MIN_RATE = 1.0f
    const val MAX_RATE = 5.0f

    /** 1.00x〜2.00x は 0.05 刻み、2.0x〜5.0x は 0.1 刻み。 */
    private const val FINE_STEPS = 20
    const val SLIDER_MAX = 50

    private val TIMESTAMP_REGEX = Regex("""(?:\[(\d{1,2}:\d{2}(?::\d{2})?)]|\b(\d{1,2}:\d{2}(?::\d{2})?)\b)""")

    fun clampRate(rate: Float): Float {
        if (rate.isNaN() || rate.isInfinite()) return 1.0f
        return (rate.coerceIn(MIN_RATE, MAX_RATE) * 100f).roundToInt() / 100f
    }

    fun sliderProgressToSpeed(progress: Int): Float {
        val p = progress.coerceIn(0, SLIDER_MAX)
        val raw = when {
            p <= FINE_STEPS -> MIN_RATE + p * 0.05f
            else -> 2.00f + (p - FINE_STEPS) * 0.10f
        }
        return clampRate(raw)
    }

    fun speedToSliderProgress(rate: Float): Int {
        val r = clampRate(rate)
        val p = when {
            r <= 2.00f -> ((r - MIN_RATE) / 0.05f).roundToInt()
            else -> FINE_STEPS + ((r - 2.00f) / 0.10f).roundToInt()
        }
        return p.coerceIn(0, SLIDER_MAX)
    }

    fun formatDurationShort(totalSeconds: Int): String {
        val safe = totalSeconds.coerceAtLeast(0)
        val hours = safe / 3600
        val mins = (safe % 3600) / 60
        val secs = safe % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    /**
     * Extracts the first timestamp (e.g. "[12:34]" or "1:05:22") from plain memo text in seconds.
     */
    fun extractFirstTimestampSeconds(text: String): Int? {
        val match = TIMESTAMP_REGEX.find(text) ?: return null
        val token = match.groupValues[1].ifBlank { match.groupValues[2] }
        val parts = token.split(':')
        if (parts.size !in 2..3) return null
        var total = 0
        for ((idx, part) in parts.withIndex()) {
            val v = part.toIntOrNull() ?: return null
            if (v < 0) return null
            if (idx > 0 && v >= 60) return null
            total = total * 60 + v
        }
        return total
    }

    fun formatRate(rate: Float): String {
        val v = clampRate(rate)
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
