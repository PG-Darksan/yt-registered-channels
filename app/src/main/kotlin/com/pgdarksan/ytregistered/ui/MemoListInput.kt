package com.pgdarksan.ytregistered.ui

import android.graphics.Typeface
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.LeadingMarginSpan
import android.text.style.StyleSpan
import android.view.View
import android.widget.EditText
import android.widget.TextView
import com.pgdarksan.ytregistered.logic.MemoListFormatter

/** Wires the 項目 / 箇条書き buttons and automatic bullet continuation to a memo editor. */
object MemoListInput {

    fun attach(target: EditText, sectionButton: View, bulletButton: View) {
        var applying = false

        fun apply(editable: Editable, edit: MemoListFormatter.Edit) {
            applying = true
            try {
                editable.replace(edit.start, edit.end, edit.replacement)
            } finally {
                applying = false
            }
            target.setSelection(edit.cursor.coerceIn(0, target.length()))
        }

        target.addTextChangedListener(object : TextWatcher {
            private var typedNewlineAt = -1

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (applying) return
                val last = start + count - 1
                val typedNewline = s != null && count - before == 1 && s[last] == '\n'
                typedNewlineAt = if (typedNewline) last else -1
            }

            override fun afterTextChanged(s: Editable?) {
                val newlineAt = typedNewlineAt
                if (applying || newlineAt < 0 || s == null) return
                typedNewlineAt = -1
                MemoListFormatter.continueAfterNewline(s.toString(), newlineAt)?.let { apply(s, it) }
            }
        })

        sectionButton.setOnClickListener {
            val editable = target.text ?: return@setOnClickListener
            target.requestFocus()
            apply(editable, MemoListFormatter.toggleSection(editable.toString(), target.selectionEnd))
        }
        bulletButton.setOnClickListener {
            val editable = target.text ?: return@setOnClickListener
            target.requestFocus()
            apply(
                editable,
                MemoListFormatter.toggleBullets(editable.toString(), target.selectionStart, target.selectionEnd)
            )
        }
    }

    /** Bold section headings and hanging indents for wrapped bullets in the memo list. */
    fun styled(view: TextView, body: String): CharSequence {
        val out = SpannableString(body)
        var start = 0
        while (start < body.length) {
            val newline = body.indexOf('\n', start)
            val end = if (newline < 0) body.length else newline
            val line = body.substring(start, end)
            val marker = MemoListFormatter.bulletMarkerOf(line)
            if (MemoListFormatter.isHeading(line)) {
                out.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else if (marker != null) {
                val indent = view.paint.measureText(marker).toInt()
                val paragraphEnd = if (newline < 0) end else newline + 1
                out.setSpan(
                    LeadingMarginSpan.Standard(0, indent),
                    start,
                    paragraphEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            start = end + 1
        }
        return out
    }
}
