package com.pgdarksan.ytregistered.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.pgdarksan.ytregistered.data.MemoItem
import com.pgdarksan.ytregistered.databinding.SheetMemoEditorBinding
import com.pgdarksan.ytregistered.logic.TimeFormatter

object MemoEditorBottomSheet {

    fun show(
        context: Context,
        existing: MemoItem? = null,
        currentTimestampSec: Int? = null,
        onSaved: (MemoItem) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val b = SheetMemoEditorBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(b.root)
        dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true

        b.etMemoBody.setText(existing?.body.orEmpty())
        b.etMemoBody.setSelection(b.etMemoBody.text?.length ?: 0)

        if (currentTimestampSec != null && currentTimestampSec >= 0) {
            val formatted = TimeFormatter.formatDurationShort(currentTimestampSec)
            b.btnInsertTimestamp.visibility = View.VISIBLE
            b.btnInsertTimestamp.text = "+ $formatted"
            b.btnInsertTimestamp.setOnClickListener {
                val editable = b.etMemoBody.text ?: return@setOnClickListener
                val start = b.etMemoBody.selectionStart.coerceAtLeast(0)
                val end = b.etMemoBody.selectionEnd.coerceAtLeast(0)
                val insertText = "[$formatted] "
                editable.replace(minOf(start, end), maxOf(start, end), insertText)
            }
        } else {
            b.btnInsertTimestamp.visibility = View.GONE
        }

        b.btnCancel.setOnClickListener { dialog.dismiss() }
        b.btnSave.setOnClickListener {
            val body = b.etMemoBody.text?.toString()?.trim().orEmpty()
            if (body.isEmpty()) {
                Toast.makeText(context, "内容が空です", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val saved = (existing ?: MemoItem(body = body)).copy(
                body = body,
                updatedAt = System.currentTimeMillis()
            )
            onSaved(saved)
            dialog.dismiss()
        }

        dialog.show()
    }
}
