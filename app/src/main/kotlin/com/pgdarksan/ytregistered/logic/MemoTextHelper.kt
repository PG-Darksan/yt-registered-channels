package com.pgdarksan.ytregistered.logic

object MemoTextHelper {

    /**
     * Inserts voice-recognized text into an existing memo string at [selectionStart]..[selectionEnd].
     * Returns the resulting text and the new cursor index placed right after the inserted text.
     */
    fun insertSpokenText(
        existing: String,
        selectionStart: Int,
        selectionEnd: Int,
        spoken: String,
        multiline: Boolean = true
    ): Pair<String, Int> {
        val cleanSpoken = spoken.trim()
        val len = existing.length
        if (cleanSpoken.isEmpty()) {
            val safeCursor = if (selectionEnd < 0) len else selectionEnd.coerceIn(0, len)
            return existing to safeCursor
        }

        val rawStart = if (selectionStart < 0) len else selectionStart.coerceIn(0, len)
        val rawEnd = if (selectionEnd < 0) len else selectionEnd.coerceIn(0, len)
        val start = minOf(rawStart, rawEnd)
        val end = maxOf(rawStart, rawEnd)

        val before = existing.substring(0, start)
        val after = existing.substring(end)

        val currentLine = before.substringAfterLast('\n')
        val bullet = MemoListFormatter.bulletMarkerOf(currentLine)
        val prefixSep = when {
            before.isEmpty() -> ""
            before.last().isWhitespace() -> ""
            currentLine == bullet -> ""
            multiline -> "\n" + bullet.orEmpty()
            else -> " "
        }
        val suffixSep = when {
            after.isEmpty() -> ""
            after.first().isWhitespace() -> ""
            multiline -> "\n"
            else -> " "
        }

        val inserted = "$prefixSep$cleanSpoken$suffixSep"
        val combined = before + inserted + after
        val newCursor = before.length + prefixSep.length + cleanSpoken.length
        return combined to newCursor
    }
}
