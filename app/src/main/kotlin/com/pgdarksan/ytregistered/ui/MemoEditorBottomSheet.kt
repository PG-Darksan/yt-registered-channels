package com.pgdarksan.ytregistered.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.pgdarksan.ytregistered.data.MemoItem
import com.pgdarksan.ytregistered.data.MemoRepository
import com.pgdarksan.ytregistered.databinding.SheetMemoEditorBinding
import com.pgdarksan.ytregistered.logic.TimeFormatter

data class VideoMemoContext(
    val videoId: String,
    val channelId: String,
    val channelName: String,
    val videoTitle: String,
    val timestampSeconds: Int = -1
)

object MemoEditorBottomSheet {

    fun show(
        context: Context,
        existing: MemoItem? = null,
        videoCtx: VideoMemoContext? = null,
        onSaved: (MemoItem) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val b = SheetMemoEditorBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(b.root)

        val vid = existing?.videoId?.takeIf { it.isNotBlank() } ?: videoCtx?.videoId.orEmpty()
        val chId = existing?.channelId?.takeIf { it.isNotBlank() } ?: videoCtx?.channelId.orEmpty()
        val chName = existing?.channelName?.takeIf { it.isNotBlank() } ?: videoCtx?.channelName.orEmpty()
        val vTitle = existing?.videoTitle?.takeIf { it.isNotBlank() } ?: videoCtx?.videoTitle.orEmpty()
        val ts = when {
            existing != null -> existing.timestampSeconds
            videoCtx != null -> videoCtx.timestampSeconds
            else -> -1
        }

        b.tvEditorHeading.text = if (existing == null) "メモを書く" else "メモを編集"

        if (vid.isBlank()) {
            b.cbAttachVideo.visibility = View.GONE
            b.tvAttachedVideo.visibility = View.GONE
        } else {
            b.cbAttachVideo.isChecked = existing == null || existing.videoId.isNotBlank()
            val tsText = if (ts >= 0) " @ ${TimeFormatter.formatTimestamp(ts)}" else ""
            val chPrefix = if (chName.isNotBlank()) "[$chName] " else ""
            b.tvAttachedVideo.text = "動画: $chPrefix${vTitle.ifBlank { vid }}$tsText"
            b.tvAttachedVideo.visibility = if (b.cbAttachVideo.isChecked) View.VISIBLE else View.GONE
            b.cbAttachVideo.setOnCheckedChangeListener { _, checked ->
                b.tvAttachedVideo.visibility = if (checked) View.VISIBLE else View.GONE
            }
        }

        b.etMemoTitle.setText(existing?.title.orEmpty())
        b.etMemoBody.setText(existing?.body.orEmpty())

        var selectedTag = existing?.tag.orEmpty()
        MemoRepository.DEFAULT_TAGS.forEach { tag ->
            val chip = Chip(context).apply {
                text = tag
                isCheckable = true
                isChecked = selectedTag == tag
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedTag = tag else if (selectedTag == tag) selectedTag = ""
                }
            }
            b.chipGroupTags.addView(chip)
        }

        b.btnCancel.setOnClickListener { dialog.dismiss() }
        b.btnSave.setOnClickListener {
            val body = b.etMemoBody.text?.toString()?.trim().orEmpty()
            if (body.isEmpty()) {
                Toast.makeText(context, "メモ内容を入力してください", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val attach = vid.isNotBlank() && b.cbAttachVideo.isChecked
            val saved = (existing ?: MemoItem(body = body)).copy(
                title = b.etMemoTitle.text?.toString()?.trim().orEmpty(),
                body = body,
                videoId = if (attach) vid else "",
                channelId = if (attach) chId else "",
                channelName = if (attach) chName else "",
                videoTitle = if (attach) vTitle else "",
                timestampSeconds = if (attach) ts else -1,
                tag = selectedTag,
                updatedAt = System.currentTimeMillis()
            )
            onSaved(saved)
            dialog.dismiss()
        }

        dialog.show()
    }
}
