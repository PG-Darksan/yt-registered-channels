package com.pgdarksan.ytregistered.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.pgdarksan.ytregistered.data.MemoRepository
import com.pgdarksan.ytregistered.databinding.SheetMemoListBinding

object MemoListBottomSheet {

    fun show(
        context: Context,
        repo: MemoRepository,
        currentTimestampSec: Int? = null,
        voiceInputManager: VoiceInputManager? = null,
        allowExternalVoiceFallback: Boolean = true,
        onVoiceStarted: (() -> Unit)? = null,
        onJumpToSec: ((Int) -> Unit)? = null
    ) {
        val dialog = BottomSheetDialog(context)
        val b = SheetMemoListBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(b.root)

        var query = ""
        lateinit var adapter: MemoAdapter

        fun refresh() {
            val items = repo.search(query)
            b.tvSheetMemoTitle.text = "メモ一覧 (${items.size})"
            b.tvSheetMemoEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            b.rvSheetMemos.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
            adapter.submit(items)
        }

        adapter = MemoAdapter(
            onToggleDone = { m ->
                repo.toggleDone(m.id)
                refresh()
            },
            onCopy = { m ->
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Memo", m.body))
                Toast.makeText(context, "コピーしました", Toast.LENGTH_SHORT).show()
            },
            onEdit = { m ->
                MemoEditorBottomSheet.show(
                    context = context,
                    existing = m,
                    currentTimestampSec = currentTimestampSec,
                    voiceInputManager = voiceInputManager,
                    allowExternalVoiceFallback = allowExternalVoiceFallback,
                    onVoiceStarted = onVoiceStarted
                ) { updated ->
                    repo.upsert(updated)
                    refresh()
                }
            },
            onDelete = { m ->
                repo.delete(m.id)
                refresh()
            },
            onJumpToSec = onJumpToSec?.let { jump ->
                { sec ->
                    dialog.dismiss()
                    jump(sec)
                }
            }
        )

        b.rvSheetMemos.layoutManager = LinearLayoutManager(context)
        b.rvSheetMemos.adapter = adapter

        b.etSheetMemoSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                query = s?.toString().orEmpty()
                b.btnClearSheetMemoSearch.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
                refresh()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        b.btnClearSheetMemoSearch.setOnClickListener {
            b.etSheetMemoSearch.text?.clear()
        }

        b.btnSheetNewMemo.setOnClickListener {
            MemoEditorBottomSheet.show(
                context = context,
                existing = null,
                currentTimestampSec = currentTimestampSec,
                voiceInputManager = voiceInputManager,
                allowExternalVoiceFallback = allowExternalVoiceFallback,
                onVoiceStarted = onVoiceStarted
            ) { created ->
                repo.upsert(created)
                refresh()
            }
        }

        refresh()
        dialog.show()
    }
}
