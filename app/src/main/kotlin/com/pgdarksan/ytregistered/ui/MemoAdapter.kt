package com.pgdarksan.ytregistered.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pgdarksan.ytregistered.data.MemoItem
import com.pgdarksan.ytregistered.databinding.ItemMemoBinding

class MemoAdapter(
    private val onCopy: (MemoItem) -> Unit,
    private val onEdit: (MemoItem) -> Unit,
    private val onDelete: (MemoItem) -> Unit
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
        holder.b.tvMemoItemBody.text = m.body
        holder.b.btnMemoItemCopy.setOnClickListener { onCopy(m) }
        holder.b.btnMemoItemEdit.setOnClickListener { onEdit(m) }
        holder.b.btnMemoItemDelete.setOnClickListener { onDelete(m) }
    }

    class VH(val b: ItemMemoBinding) : RecyclerView.ViewHolder(b.root)
}
