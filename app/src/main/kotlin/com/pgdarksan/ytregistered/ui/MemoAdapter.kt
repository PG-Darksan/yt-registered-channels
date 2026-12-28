package com.pgdarksan.ytregistered.ui

import android.graphics.Paint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pgdarksan.ytregistered.data.MemoItem
import com.pgdarksan.ytregistered.databinding.ItemMemoBinding
import com.pgdarksan.ytregistered.logic.TimeFormatter

class MemoAdapter(
    private val onToggleDone: (MemoItem) -> Unit,
    private val onCopy: (MemoItem) -> Unit,
    private val onEdit: (MemoItem) -> Unit,
    private val onDelete: (MemoItem) -> Unit,
    private val onJumpToSec: ((Int) -> Unit)? = null
) : RecyclerView.Adapter<MemoAdapter.VH>() {

    private val items = mutableListOf<MemoItem>()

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

        b.cbMemoDone.setOnCheckedChangeListener(null)
        b.cbMemoDone.isChecked = m.done
        b.cbMemoDone.setOnCheckedChangeListener { _, _ -> onToggleDone(m) }

        b.tvMemoItemBody.text = MemoListInput.styled(b.tvMemoItemBody, m.body)
        if (m.done) {
            b.tvMemoItemBody.paintFlags = b.tvMemoItemBody.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            b.tvMemoItemBody.alpha = 0.5f
        } else {
            b.tvMemoItemBody.paintFlags = b.tvMemoItemBody.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            b.tvMemoItemBody.alpha = 1.0f
        }

        val tsSec = if (onJumpToSec != null) TimeFormatter.extractFirstTimestampSeconds(m.body) else null
        if (tsSec != null && onJumpToSec != null) {
            b.btnMemoItemJump.visibility = View.VISIBLE
            b.btnMemoItemJump.text = "▶ ${TimeFormatter.formatDurationShort(tsSec)}"
            b.btnMemoItemJump.setOnClickListener { onJumpToSec.invoke(tsSec) }
        } else {
            b.btnMemoItemJump.visibility = View.GONE
            b.btnMemoItemJump.setOnClickListener(null)
        }
        b.tvMemoItemBody.setOnClickListener { onEdit(m) }
        b.btnMemoItemCopy.setOnClickListener { onCopy(m) }
        b.btnMemoItemEdit.setOnClickListener { onEdit(m) }
        b.btnMemoItemDelete.setOnClickListener { onDelete(m) }
    }

    class VH(val b: ItemMemoBinding) : RecyclerView.ViewHolder(b.root)
}
