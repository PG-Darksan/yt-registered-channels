package com.pgdarksan.ytregistered.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pgdarksan.ytregistered.data.RegisteredChannel
import com.pgdarksan.ytregistered.databinding.ItemChannelBinding

class ChannelAdapter(
    private val onFetchAllVideos: (RegisteredChannel) -> Unit,
    private val onToggleEnabled: (RegisteredChannel, Boolean) -> Unit,
    private val onDelete: (RegisteredChannel) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    private val items = mutableListOf<RegisteredChannel>()

    fun submit(list: List<RegisteredChannel>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemChannelBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ch = items[position]
        val b = holder.b
        b.tvChannelItemName.text = ch.name
        val sub = if (ch.handleOrInput.isNotBlank() && ch.handleOrInput != ch.channelId) {
            "${ch.handleOrInput} · ${ch.channelId}"
        } else {
            ch.channelId
        }
        b.tvChannelItemId.text = sub

        b.btnChannelFetchAll.setOnClickListener { onFetchAllVideos(ch) }
        b.swChannelEnabled.setOnCheckedChangeListener(null)
        b.swChannelEnabled.isChecked = ch.enabled
        b.swChannelEnabled.setOnCheckedChangeListener { _, checked ->
            onToggleEnabled(ch, checked)
        }
        b.btnChannelDelete.setOnClickListener { onDelete(ch) }
    }

    class VH(val b: ItemChannelBinding) : RecyclerView.ViewHolder(b.root)
}
