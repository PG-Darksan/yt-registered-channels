package com.pgdarksan.ytregistered.ui

import android.graphics.Paint
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pgdarksan.ytregistered.data.TodoItem
import com.pgdarksan.ytregistered.databinding.ItemTodoBinding

class TodoAdapter(
    private val onToggleDone: (TodoItem) -> Unit,
    private val onEdit: (TodoItem) -> Unit,
    private val onDelete: (TodoItem) -> Unit
) : RecyclerView.Adapter<TodoAdapter.VH>() {

    private val items = mutableListOf<TodoItem>()

    fun submit(list: List<TodoItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemTodoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val b = holder.b
        b.cbTodoDone.setOnCheckedChangeListener(null)
        b.cbTodoDone.isChecked = item.done
        b.cbTodoDone.setOnCheckedChangeListener { _, _ -> onToggleDone(item) }

        b.tvTodoText.text = item.text
        if (item.done) {
            b.tvTodoText.paintFlags = b.tvTodoText.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            b.tvTodoText.alpha = 0.5f
        } else {
            b.tvTodoText.paintFlags = b.tvTodoText.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            b.tvTodoText.alpha = 1.0f
        }
        b.tvTodoText.setOnClickListener { onEdit(item) }
        b.btnTodoDelete.setOnClickListener { onDelete(item) }
    }

    class VH(val b: ItemTodoBinding) : RecyclerView.ViewHolder(b.root)
}
