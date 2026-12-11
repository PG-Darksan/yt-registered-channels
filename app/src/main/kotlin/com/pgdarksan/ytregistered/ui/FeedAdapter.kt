package com.pgdarksan.ytregistered.ui

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pgdarksan.ytregistered.data.FeedVideo
import com.pgdarksan.ytregistered.data.VideoProgress
import com.pgdarksan.ytregistered.databinding.ItemFeedVideoBinding
import com.pgdarksan.ytregistered.logic.TimeFormatter
import com.pgdarksan.ytregistered.network.ThumbnailLoader
import kotlinx.coroutines.CoroutineScope

class FeedAdapter(
    private val scope: CoroutineScope,
    private val onClickVideo: (FeedVideo) -> Unit,
    private val onClickMp4: (FeedVideo) -> Unit,
    private val onClickMemo: (FeedVideo) -> Unit,
    private val onDeleteVideo: (FeedVideo) -> Unit,
    private val onToggleWatched: (FeedVideo) -> Unit,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit,
    private val onSelectionChanged: (Int) -> Unit
) : RecyclerView.Adapter<FeedAdapter.VH>() {

    private val items = mutableListOf<FeedVideo>()
    private val selectedIds = linkedSetOf<String>()
    private var selectionMode = false
    private var watchedIds: Set<String> = emptySet()
    private var progressByVideoId: Map<String, VideoProgress> = emptyMap()
    private var grayscaleThumbs = true
    private var hideThumbs = false

    fun submit(
        videos: List<FeedVideo>,
        watched: Set<String>,
        progressMap: Map<String, VideoProgress>,
        grayscale: Boolean,
        hideThumbnails: Boolean
    ) {
        items.clear()
        items.addAll(videos)
        watchedIds = watched
        progressByVideoId = progressMap
        grayscaleThumbs = grayscale
        hideThumbs = hideThumbnails
        val validIds = videos.map { it.videoId }.toSet()
        selectedIds.retainAll(validIds)
        notifyDataSetChanged()
        onSelectionChanged(selectedIds.size)
    }

    fun getItemAt(position: Int): FeedVideo? = items.getOrNull(position)

    fun moveItem(fromPosition: Int, toPosition: Int): Boolean {
        if (fromPosition !in items.indices || toPosition !in items.indices || fromPosition == toPosition) {
            return false
        }
        val moved = items.removeAt(fromPosition)
        items.add(toPosition, moved)
        notifyItemMoved(fromPosition, toPosition)
        return true
    }

    fun setSelectionMode(enabled: Boolean) {
        selectionMode = enabled
        if (!enabled) selectedIds.clear()
        notifyDataSetChanged()
        onSelectionChanged(selectedIds.size)
    }

    fun isSelectionMode(): Boolean = selectionMode

    fun selectAll() {
        selectionMode = true
        selectedIds.clear()
        items.forEach { selectedIds.add(it.videoId) }
        notifyDataSetChanged()
        onSelectionChanged(selectedIds.size)
    }

    fun clearSelection() {
        selectedIds.clear()
        notifyDataSetChanged()
        onSelectionChanged(0)
    }

    fun getSelectedItems(): List<FeedVideo> =
        items.filter { it.videoId in selectedIds }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemFeedVideoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount(): Int = items.size

    @SuppressLint("ClickableViewAccessibility")
    override fun onBindViewHolder(holder: VH, position: Int) {
        val video = items[position]
        val b = holder.b
        b.tvVideoTitle.text = video.title
        b.tvChannelName.text = video.channelName
        b.tvPublished.text = video.publishedDisplayText.ifBlank {
            TimeFormatter.formatRelativeDate(video.publishedEpochMs)
        }

        val watched = video.videoId in watchedIds
        val progress = progressByVideoId[video.videoId]
        b.tvWatchedBadge.visibility = if (watched) View.VISIBLE else View.GONE
        b.tvWatchedBadge.text = if (progress != null) {
            "続き ${TimeFormatter.formatDurationShort(progress.positionSec)}"
        } else {
            "視聴済"
        }
        b.tvWatchedBadge.setOnClickListener { onToggleWatched(video) }
        b.root.alpha = if (watched && progress == null) 0.72f else 1.0f

        if (hideThumbs) {
            b.thumbContainer.visibility = View.GONE
        } else {
            b.thumbContainer.visibility = View.VISIBLE
            ThumbnailLoader.load(scope, b.ivThumb, video.thumbnailUrl, grayscale = grayscaleThumbs)
            if (video.durationText.isNotBlank()) {
                b.tvFeedDuration.visibility = View.VISIBLE
                b.tvFeedDuration.text = video.durationText
            } else {
                b.tvFeedDuration.visibility = View.GONE
            }
            val pct = progress?.progressPercent() ?: 0
            if (pct in 1..99) {
                b.pbThumbProgress.visibility = View.VISIBLE
                b.pbThumbProgress.progress = pct
            } else {
                b.pbThumbProgress.visibility = View.GONE
            }
        }

        b.ivFeedDragHandle.visibility = if (selectionMode) View.GONE else View.VISIBLE
        b.ivFeedDragHandle.setOnTouchListener { _, event ->
            if (!selectionMode && event.actionMasked == MotionEvent.ACTION_DOWN) {
                onStartDrag(holder)
            }
            false
        }

        b.cbSelectFeedVideo.visibility = if (selectionMode) View.VISIBLE else View.GONE
        b.cbSelectFeedVideo.setOnCheckedChangeListener(null)
        b.cbSelectFeedVideo.isChecked = video.videoId in selectedIds
        b.cbSelectFeedVideo.setOnCheckedChangeListener { _, checked ->
            if (checked) selectedIds.add(video.videoId) else selectedIds.remove(video.videoId)
            onSelectionChanged(selectedIds.size)
        }

        b.root.setOnClickListener {
            if (selectionMode) {
                b.cbSelectFeedVideo.isChecked = !b.cbSelectFeedVideo.isChecked
            } else {
                onClickVideo(video)
            }
        }
        b.root.setOnLongClickListener {
            if (!selectionMode) {
                selectionMode = true
                selectedIds.add(video.videoId)
                notifyDataSetChanged()
                onSelectionChanged(selectedIds.size)
            }
            true
        }

        b.btnFeedMp4.setOnClickListener { onClickMp4(video) }
        b.btnFeedMemo.setOnClickListener { onClickMemo(video) }
        b.btnFeedDelete.setOnClickListener { onDeleteVideo(video) }
    }

    class VH(val b: ItemFeedVideoBinding) : RecyclerView.ViewHolder(b.root)
}
