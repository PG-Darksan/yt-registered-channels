package com.pgdarksan.ytregistered.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pgdarksan.ytregistered.data.MemoItem
import com.pgdarksan.ytregistered.databinding.ItemMemoBinding
import com.pgdarksan.ytregistered.logic.TimeFormatter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MemoAdapter(
    private val onJumpVideo: (MemoItem) -> Unit,
    private val onCopy: (MemoItem) -> Unit,
    private val onEdit: (MemoItem) -> Unit,
    private val onDelete: (MemoItem) -> Unit
) : RecyclerView.Adapter<MemoAdapter.VH>() {

    private val items = mutableListOf<MemoItem>()
    private val fmt = SimpleDateFormat("MM/dd HH:mm", Locale.JAPAN)

    fun submit(list: List<MemoItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemMemoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val m = items[position]
        val b = holder.b
        b.tvMemoItemTitle.text = m.title.ifBlank { m.videoTitle.ifBlank { "メモ" } }
        b.tvMemoItemBody.text = m.body
        b.tvMemoItemDate.text = fmt.format(Date(m.updatedAt))

        if (m.tag.isNotBlank()) {
            b.tvMemoItemTag.visibility = View.VISIBLE
            b.tvMemoItemTag.text = m.tag
        } else {
            b.tvMemoItemTag.visibility = View.GONE
        }

        if (m.videoId.isNotBlank()) {
            val ch = if (m.channelName.isNotBlank()) "[${m.channelName}] " else ""
            val ts = if (m.timestampSeconds >= 0) " @ ${TimeFormatter.formatTimestamp(m.timestampSeconds)}" else ""
            b.tvMemoItemVideoJump.visibility = View.VISIBLE
            b.tvMemoItemVideoJump.text = "再生: $ch${m.videoTitle.ifBlank { m.videoId }}$ts"
            b.tvMemoItemVideoJump.setOnClickListener { onJumpVideo(m) }
        } else {
            b.tvMemoItemVideoJump.visibility = View.GONE
        }

        b.btnMemoItemCopy.setOnClickListener { onCopy(m) }
        b.btnMemoItemEdit.setOnClickListener { onEdit(m) }
        b.btnMemoItemDelete.setOnClickListener { onDelete(m) }
    }

    class VH(val b: ItemMemoBinding) : RecyclerView.ViewHolder(b.root)
}
