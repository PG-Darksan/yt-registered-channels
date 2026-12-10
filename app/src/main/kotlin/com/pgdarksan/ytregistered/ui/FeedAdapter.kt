package com.pgdarksan.ytregistered.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pgdarksan.ytregistered.data.FeedVideo
import com.pgdarksan.ytregistered.databinding.ItemFeedVideoBinding
import com.pgdarksan.ytregistered.logic.TimeFormatter
import com.pgdarksan.ytregistered.network.ThumbnailLoader
import kotlinx.coroutines.CoroutineScope

class FeedAdapter(
    private val scope: CoroutineScope,
    private val onClickVideo: (FeedVideo) -> Unit,
    private val onClickMemo: (FeedVideo) -> Unit
) : RecyclerView.Adapter<FeedAdapter.VH>() {

    private val items = mutableListOf<FeedVideo>()
    private var watchedIds: Set<String> = emptySet()
    private var grayscaleThumbs = true
    private var hideThumbs = false

    fun submit(
        videos: List<FeedVideo>,
        watched: Set<String>,
        grayscale: Boolean,
        hideThumbnails: Boolean
    ) {
        items.clear()
        items.addAll(videos)
        watchedIds = watched
        grayscaleThumbs = grayscale
        hideThumbs = hideThumbnails
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemFeedVideoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val video = items[position]
        val b = holder.b
        b.tvVideoTitle.text = video.title
        b.tvChannelName.text = video.channelName
        b.tvPublished.text = TimeFormatter.formatRelativeDate(video.publishedEpochMs)

        val watched = video.videoId in watchedIds
        b.tvWatchedBadge.visibility = if (watched) View.VISIBLE else View.GONE
        b.root.alpha = if (watched) 0.72f else 1.0f

        if (hideThumbs) {
            b.ivThumb.visibility = View.GONE
        } else {
            b.ivThumb.visibility = View.VISIBLE
            ThumbnailLoader.load(scope, b.ivThumb, video.thumbnailUrl, grayscale = grayscaleThumbs)
        }

        b.root.setOnClickListener { onClickVideo(video) }
        b.btnFeedMemo.setOnClickListener { onClickMemo(video) }
    }

    class VH(val b: ItemFeedVideoBinding) : RecyclerView.ViewHolder(b.root)
}
