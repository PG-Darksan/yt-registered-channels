package com.pgdarksan.ytregistered.logic

/**
 * Plain-text outline editing for memos: "■ 項目" section headings and "・" bullets.
 * Memos stay ordinary strings, so search, copy, backup and timestamps keep working unchanged.
 */
object MemoListFormatter {
    const val BULLET = "・"
    const val HEADING = "■ "
    private const val HEADING_MARK = "■"
    private val BULLET_MARKERS = listOf(BULLET, "- ", "* ", "• ")

    /** Replace [start]..[end] with [replacement], then put the cursor at [cursor]. */
    data class Edit(val start: Int, val end: Int, val replacement: String, val cursor: Int) {
        fun applyTo(text: String): String = text.replaceRange(start, end, replacement)
    }

    fun bulletMarkerOf(line: String): String? = BULLET_MARKERS.firstOrNull { line.startsWith(it) }

    fun isHeading(line: String): Boolean = line.startsWith(HEADING_MARK)

    /** 「・箇条書き」: turns the selected lines into bullets, or back when they already are. */
    fun toggleBullets(text: String, selectionStart: Int, selectionEnd: Int): Edit {
        val from = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        val to = maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        val lastSelected = if (to > from && text[to - 1] == '\n') to - 1 else to
        val start = lineStart(text, from)
        val end = lineEnd(text, lastSelected)
        val block = text.substring(start, end)

        if ('\n' !in block) {
            if (isHeading(block)) return Edit(end, end, "\n$BULLET", end + 1 + BULLET.length)
            val marker = bulletMarkerOf(block)
            val newLine = if (marker != null) block.removePrefix(marker) else BULLET + block
            val cursor = (to + newLine.length - block.length).coerceIn(start, start + newLine.length)
            return Edit(start, end, newLine, cursor)
        }

        val lines = block.split('\n')
        val targets = lines.filter { it.isNotBlank() && !isHeading(it) }
        val removing = targets.isNotEmpty() && targets.all { bulletMarkerOf(it) != null }
        val newBlock = lines.joinToString("\n") { line ->
            val marker = bulletMarkerOf(line)
            when {
                line.isBlank() || isHeading(line) -> line
                removing && marker != null -> line.removePrefix(marker)
                !removing && marker == null -> BULLET + line
                else -> line
            }
        }
        return Edit(start, end, newBlock, start + newBlock.length)
    }

    /**
     * 「＋項目」: makes the current plain line a heading, starts a new section below a bullet,
     * or removes the heading mark when the line already is one.
     */
    fun toggleSection(text: String, cursor: Int): Edit {
        val at = cursor.coerceIn(0, text.length)
        val start = lineStart(text, at)
        val end = lineEnd(text, at)
        val line = text.substring(start, end)

        if (isHeading(line)) {
            val plain = line.removePrefix(HEADING_MARK).trimStart()
            val newCursor = (at + plain.length - line.length).coerceIn(start, start + plain.length)
            return Edit(start, end, plain, newCursor)
        }

        val marker = bulletMarkerOf(line)
        if (line.removePrefix(marker.orEmpty()).isBlank()) {
            val needsGap = start > 0 && text.substring(lineStart(text, start - 1), start - 1).isNotBlank()
            val replacement = (if (needsGap) "\n" else "") + HEADING
            return Edit(start, end, replacement, start + replacement.length)
        }
        if (marker != null) {
            val replacement = "\n\n$HEADING"
            return Edit(end, end, replacement, end + replacement.length)
        }
        return Edit(start, start, HEADING, at + HEADING.length)
    }

    /**
     * Called right after a line break was typed at [newlineIndex]. Continues the bullet list,
     * starts one under a heading, or ends it when the bullet that was left is still empty.
     */
    fun continueAfterNewline(text: String, newlineIndex: Int): Edit? {
        if (newlineIndex !in text.indices || text[newlineIndex] != '\n') return null
        val start = lineStart(text, newlineIndex)
        val previous = text.substring(start, newlineIndex)
        val marker = bulletMarkerOf(previous)
        val content = when {
            marker != null -> previous.removePrefix(marker)
            isHeading(previous) -> previous.removePrefix(HEADING_MARK)
            else -> return null
        }
        val next = newlineIndex + 1
        if (content.isBlank()) return Edit(start, next, "", start)
        val prefix = marker ?: BULLET
        return Edit(next, next, prefix, next + prefix.length)
    }

    private fun lineStart(text: String, index: Int): Int =
        if (index <= 0) 0 else text.lastIndexOf('\n', index - 1) + 1

    private fun lineEnd(text: String, index: Int): Int =
        text.indexOf('\n', index).let { if (it < 0) text.length else it }
}
