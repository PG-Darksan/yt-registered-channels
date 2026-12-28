package com.pgdarksan.ytregistered

import com.pgdarksan.ytregistered.logic.MemoListFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MemoListFormatterTest {

    /** "|" marks the cursor. */
    private fun check(expected: String, before: String, edit: (String, Int) -> MemoListFormatter.Edit?) {
        val cursor = before.indexOf('|')
        val text = before.removeRange(cursor, cursor + 1)
        val result = edit(text, cursor) ?: error("no edit for $before")
        val after = result.applyTo(text)
        assertEquals(expected, after.substring(0, result.cursor) + "|" + after.substring(result.cursor))
    }

    private fun bullets(expected: String, before: String) =
        check(expected, before) { t, c -> MemoListFormatter.toggleBullets(t, c, c) }

    private fun section(expected: String, before: String) =
        check(expected, before) { t, c -> MemoListFormatter.toggleSection(t, c) }

    /** Types a line break at the cursor, then lets the formatter react to it. */
    private fun enter(expected: String, before: String) {
        val at = before.indexOf('|')
        check(expected, before.replaceFirst("|", "\n|")) { t, _ -> MemoListFormatter.continueAfterNewline(t, at) }
    }

    @Test
    fun bulletButtonTogglesTheCurrentLine() {
        bullets("・|", "|")
        bullets("・牛乳|", "牛乳|")
        bullets("牛乳|", "・牛乳|")
        bullets("|牛乳", "|・牛乳")
        bullets("メモ\n・|", "メモ\n|")
        bullets("■ 買い物\n・|", "■ 買い物|")
    }

    @Test
    fun bulletButtonTogglesSelectedLinesAndKeepsHeadings() {
        val text = "■ 買い物\n牛乳\n\n・卵"
        val on = MemoListFormatter.toggleBullets(text, 0, text.length).applyTo(text)
        assertEquals("■ 買い物\n・牛乳\n\n・卵", on)
        assertEquals("■ 買い物\n牛乳\n\n卵", MemoListFormatter.toggleBullets(on, 0, on.length).applyTo(on))
        // A selection ending right after a line break does not touch the following line
        assertEquals("・a\nb", MemoListFormatter.toggleBullets("a\nb", 0, 2).applyTo("a\nb"))
    }

    @Test
    fun sectionButtonMakesHeadingsAndStartsTheNextSection() {
        section("■ |", "|")
        section("■ 買い物|", "買い物|")
        section("買い物|", "■ 買い物|")
        section("・牛乳\n\n■ |", "・牛|乳")
        section("・牛乳\n\n■ |", "・牛乳\n・|")
        section("・牛乳\n\n■ |", "・牛乳\n\n|")
    }

    @Test
    fun enterContinuesAndEndsBullets() {
        enter("・牛乳\n・|", "・牛乳|")
        enter("・牛\n・|乳", "・牛|乳")
        enter("- milk\n- |", "- milk|")
        enter("■ 買い物\n・|", "■ 買い物|")
        enter("・牛乳\n|", "・牛乳\n・|")
        assertNull(MemoListFormatter.continueAfterNewline("ふつうの文\n", 5))
        assertNull(MemoListFormatter.continueAfterNewline("abc", 1))
    }
}
