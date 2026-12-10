package com.pgdarksan.ytregistered.ui

import android.content.Context
import android.view.LayoutInflater
import android.widget.Toast
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.pgdarksan.ytregistered.data.MemoItem
import com.pgdarksan.ytregistered.databinding.SheetMemoEditorBinding

object MemoEditorBottomSheet {

    fun show(
        context: Context,
        existing: MemoItem? = null,
        onSaved: (MemoItem) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val b = SheetMemoEditorBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(b.root)

        b.etMemoBody.setText(existing?.body.orEmpty())
        b.etMemoBody.setSelection(b.etMemoBody.text?.length ?: 0)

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
