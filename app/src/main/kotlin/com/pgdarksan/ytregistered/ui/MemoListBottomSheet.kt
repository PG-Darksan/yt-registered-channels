package com.pgdarksan.ytregistered.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.pgdarksan.ytregistered.data.MemoItem
import com.pgdarksan.ytregistered.data.MemoRepository
import com.pgdarksan.ytregistered.databinding.SheetMemoListBinding

object MemoListBottomSheet {

    fun show(
        context: Context,
        repo: MemoRepository,
        videoCtx: VideoMemoContext,
        onJumpTimestamp: (MemoItem) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val b = SheetMemoListBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(b.root)

        lateinit var adapter: MemoAdapter

        fun refresh() {
            val all = repo.loadAll()
            b.tvSheetMemoTitle.text = "メモ一覧 (${all.size})"
            b.tvSheetMemoEmpty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
            b.rvSheetMemos.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
            adapter.submit(all)
        }

        adapter = MemoAdapter(
            onJumpVideo = { m ->
                dialog.dismiss()
                onJumpTimestamp(m)
            },
            onCopy = { m ->
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("OnlySub Memo", m.body))
                Toast.makeText(context, "コピーしました", Toast.LENGTH_SHORT).show()
            },
            onEdit = { m ->
                MemoEditorBottomSheet.show(context, existing = m, videoCtx = videoCtx) { updated ->
                    repo.upsert(updated)
                    refresh()
                }
            },
            onDelete = { m ->
                repo.delete(m.id)
                refresh()
            }
        )

        b.rvSheetMemos.layoutManager = LinearLayoutManager(context)
        b.rvSheetMemos.adapter = adapter

        b.btnSheetNewMemo.setOnClickListener {
            MemoEditorBottomSheet.show(context, existing = null, videoCtx = videoCtx) { created ->
                repo.upsert(created)
                refresh()
            }
        }

        refresh()
        dialog.show()
    }
}
