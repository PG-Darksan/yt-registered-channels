package com.pgdarksan.ytregistered.logic

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

object TimeFormatter {
    const val MIN_RATE = 0.25f
    const val MAX_RATE = 16.0f
    const val SLIDER_MAX = 95

    fun clampRate(rate: Float): Float {
        if (rate.isNaN() || rate.isInfinite()) return 1.0f
        return (rate.coerceIn(MIN_RATE, MAX_RATE) * 100f).roundToInt() / 100f
    }

    fun sliderProgressToSpeed(progress: Int): Float {
        val p = progress.coerceIn(0, SLIDER_MAX)
        val raw = when {
            p <= 35 -> 0.25f + p * 0.05f
            p <= 55 -> 2.00f + (p - 35) * 0.10f
            p <= 75 -> 4.00f + (p - 55) * 0.20f
            else -> 8.00f + (p - 75) * 0.40f
        }
        return clampRate(raw)
    }

    fun speedToSliderProgress(rate: Float): Int {
        val r = clampRate(rate)
        val p = when {
            r <= 2.00f -> ((r - 0.25f) / 0.05f).roundToInt()
            r <= 4.00f -> 35 + ((r - 2.00f) / 0.10f).roundToInt()
            r <= 8.00f -> 55 + ((r - 4.00f) / 0.20f).roundToInt()
            else -> 75 + ((r - 8.00f) / 0.40f).roundToInt()
        }
        return p.coerceIn(0, SLIDER_MAX)
    }

    fun formatDurationShort(totalSeconds: Int): String {
        val safe = totalSeconds.coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", safe / 60, safe % 60)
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
