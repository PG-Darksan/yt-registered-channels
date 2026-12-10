package com.pgdarksan.ytregistered

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.chip.Chip
import com.pgdarksan.ytregistered.data.AntiDopamineSettings
import com.pgdarksan.ytregistered.data.AppPrefs
import com.pgdarksan.ytregistered.data.FeedVideo
import com.pgdarksan.ytregistered.data.MemoRepository
import com.pgdarksan.ytregistered.data.Mp4Quality
import com.pgdarksan.ytregistered.data.RegisteredChannel
import com.pgdarksan.ytregistered.databinding.ActivityMainBinding
import com.pgdarksan.ytregistered.databinding.DialogAddChannelBinding
import com.pgdarksan.ytregistered.logic.TimeFormatter
import com.pgdarksan.ytregistered.network.ChannelAllVideosFetcher
import com.pgdarksan.ytregistered.network.ChannelResolver
import com.pgdarksan.ytregistered.network.FeedFetcher
import com.pgdarksan.ytregistered.network.Mp4Downloader
import com.pgdarksan.ytregistered.ui.ChannelAdapter
import com.pgdarksan.ytregistered.ui.FeedAdapter
import com.pgdarksan.ytregistered.ui.MemoAdapter
import com.pgdarksan.ytregistered.ui.MemoEditorBottomSheet
import com.pgdarksan.ytregistered.ui.VideoMemoContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: AppPrefs
    private var settings = AntiDopamineSettings()

    private lateinit var feedAdapter: FeedAdapter
    private lateinit var channelAdapter: ChannelAdapter
    private lateinit var memoAdapter: MemoAdapter

    private var allCachedVideos: List<FeedVideo> = emptyList()
    private var selectedChannelIdFilter: String? = null
    private var feedQuery: String = ""
    private var onlyUnwatched: Boolean = false

    private var memoSearchQuery: String = ""
    private var memoTagFilter: String = ""

    private var fullFetchJob: Job? = null
    private var downloadJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        applyNotchInsets()

        prefs = AppPrefs(this)
        settings = prefs.loadAntiDopamineSettings()

        setupFeedTab()
        setupChannelsTab()
        setupMemosTab()
        setupGuardTab()
        setupBottomNav()
        setupHeaderActions()

        reloadAllLocalData()
        if (prefs.channelRepository.loadAll().isNotEmpty()) {
            refreshFeedFromNetwork(silentIfCached = true)
        }

        handleIncomingShareIntent(intent)
    }

    private fun applyNotchInsets() {
        val hSide = dp(14)
        val hVert = dp(10)

        ViewCompat.setOnApplyWindowInsetsListener(b.rootContainer) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottomInset = maxOf(bars.bottom, ime.bottom)

            b.headerBar.setPadding(
                hSide + bars.left,
                hVert + bars.top,
                hSide + bars.right,
                hVert
            )
            b.tabContentContainer.setPadding(bars.left, 0, bars.right, 0)
            b.bottomNav.setPadding(bars.left, 0, bars.right, bottomInset)
            insets
        }
        ViewCompat.requestApplyInsets(b.rootContainer)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShareIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        settings = prefs.loadAntiDopamineSettings()
        updateWatchTimerUi()
        renderFeedList()
        renderMemosTab()
        updateGuardSummary()
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            if (shared.isNotBlank()) {
                b.bottomNav.selectedItemId = R.id.nav_channels
                showAddChannelDialog(prefill = shared)
            }
        }
    }

    private fun setupHeaderActions() {
        b.tvHeaderWatchTimer.setOnClickListener {
            b.bottomNav.selectedItemId = R.id.nav_guard
        }
        b.btnQuickMemoTop.setOnClickListener {
            MemoEditorBottomSheet.show(this, existing = null, videoCtx = null) { saved ->
                prefs.memoRepository.upsert(saved)
                renderMemosTab()
                Toast.makeText(this, "メモを保存しました", Toast.LENGTH_SHORT).show()
            }
        }
        b.btnStopChannelFetch.setOnClickListener {
            fullFetchJob?.cancel()
            b.channelFetchBanner.visibility = View.GONE
        }
        b.btnCancelDownload.setOnClickListener {
            downloadJob?.cancel()
        }
    }

    private fun setupBottomNav() {
        b.bottomNav.setOnItemSelectedListener { item ->
            b.pageFeed.visibility = if (item.itemId == R.id.nav_feed) View.VISIBLE else View.GONE
            b.pageChannels.visibility = if (item.itemId == R.id.nav_channels) View.VISIBLE else View.GONE
            b.pageMemos.visibility = if (item.itemId == R.id.nav_memos) View.VISIBLE else View.GONE
            b.pageGuard.visibility = if (item.itemId == R.id.nav_guard) View.VISIBLE else View.GONE
            when (item.itemId) {
                R.id.nav_feed -> renderFeedList()
                R.id.nav_channels -> renderChannelsTab()
                R.id.nav_memos -> renderMemosTab()
                R.id.nav_guard -> updateGuardSummary()
            }
            true
        }
    }

    private fun setupFeedTab() {
        feedAdapter = FeedAdapter(
            scope = lifecycleScope,
            onClickVideo = { video ->
                if (!prefs.channelRepository.isRegistered(video.channelId)) {
                    Toast.makeText(this, "このチャンネルは登録解除されています", Toast.LENGTH_SHORT).show()
                    reloadAllLocalData()
                    return@FeedAdapter
                }
                if (prefs.watchTimeTracker.isLimitExceeded(settings.dailyLimitMinutes)) {
                    Toast.makeText(this, "本日の視聴上限に達しています（ドパガキ対策タブで確認）", Toast.LENGTH_LONG).show()
                    b.bottomNav.selectedItemId = R.id.nav_guard
                    return@FeedAdapter
                }
                LockedPlayerActivity.start(
                    context = this,
                    videoId = video.videoId,
                    channelId = video.channelId,
                    channelName = video.channelName,
                    videoTitle = video.title
                )
            },
            onClickMp4 = { video ->
                promptAndDownloadVideos(listOf(video))
            },
            onClickMemo = { video ->
                val ctx = VideoMemoContext(
                    videoId = video.videoId,
                    channelId = video.channelId,
                    channelName = video.channelName,
                    videoTitle = video.title
                )
                MemoEditorBottomSheet.show(this, existing = null, videoCtx = ctx) { saved ->
                    prefs.memoRepository.upsert(saved)
                    renderMemosTab()
                    Toast.makeText(this, "メモを保存しました", Toast.LENGTH_SHORT).show()
                }
            },
            onSelectionChanged = { count ->
                b.btnFeedBatchMp4.text = "MP4一括保存 ($count)"
                b.btnFeedBatchMp4.isEnabled = count > 0
                b.feedBatchRow.visibility = if (feedAdapter.isSelectionMode()) View.VISIBLE else View.GONE
                b.btnFeedSelectMode.text = if (feedAdapter.isSelectionMode()) "完了" else "選択"
            }
        )
        b.rvFeed.layoutManager = LinearLayoutManager(this)
        b.rvFeed.adapter = feedAdapter

        b.swipeRefreshFeed.setOnRefreshListener {
            refreshFeedFromNetwork(silentIfCached = false)
        }

        b.etFeedSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                feedQuery = s?.toString().orEmpty()
                renderFeedList()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        b.chipUnwatchedOnly.setOnCheckedChangeListener { _, checked ->
            onlyUnwatched = checked
            renderFeedList()
        }

        b.btnFeedSelectMode.setOnClickListener {
            feedAdapter.setSelectionMode(!feedAdapter.isSelectionMode())
        }
        b.btnFeedSelectAll.setOnClickListener { feedAdapter.selectAll() }
        b.btnFeedClearSel.setOnClickListener { feedAdapter.clearSelection() }
        b.btnFeedBatchMp4.setOnClickListener {
            val selected = feedAdapter.getSelectedItems()
            if (selected.isEmpty()) {
                Toast.makeText(this, "ダウンロードする動画を選択してください", Toast.LENGTH_SHORT).show()
            } else {
                promptAndDownloadVideos(selected)
            }
        }

        b.btnEmptyAddChannel.setOnClickListener {
            showAddChannelDialog()
        }
    }

    private fun setupChannelsTab() {
        channelAdapter = ChannelAdapter(
            onFetchAllVideos = { ch ->
                startFetchAllVideosForChannel(ch, initialRssVideos = emptyList())
                b.bottomNav.selectedItemId = R.id.nav_feed
            },
            onToggleEnabled = { ch, enabled ->
                prefs.channelRepository.setEnabled(ch.channelId, enabled)
                reloadAllLocalData()
                if (enabled) refreshFeedFromNetwork(silentIfCached = true)
            },
            onDelete = { ch ->
                AlertDialog.Builder(this)
                    .setTitle("チャンネルを削除")
                    .setMessage("「${ch.name}」を登録解除しますか？\n解除すると、このチャンネルの動画はフィードに表示されなくなります。")
                    .setPositiveButton("削除") { _, _ ->
                        prefs.channelRepository.delete(ch.channelId)
                        if (selectedChannelIdFilter == ch.channelId) selectedChannelIdFilter = null
                        reloadAllLocalData()
                    }
                    .setNegativeButton("キャンセル", null)
                    .show()
            }
        )
        b.rvChannels.layoutManager = LinearLayoutManager(this)
        b.rvChannels.adapter = channelAdapter

        b.btnAddChannel.setOnClickListener { showAddChannelDialog() }
        b.btnBackupChannels.setOnClickListener { showChannelJsonBackupDialog() }
    }

    private fun setupMemosTab() {
        memoAdapter = MemoAdapter(
            onJumpVideo = { memo ->
                if (memo.videoId.isBlank()) return@MemoAdapter
                if (!prefs.channelRepository.isRegistered(memo.channelId)) {
                    Toast.makeText(this, "この動画のチャンネルは現在登録されていません", Toast.LENGTH_SHORT).show()
                    return@MemoAdapter
                }
                LockedPlayerActivity.start(
                    context = this,
                    videoId = memo.videoId,
                    channelId = memo.channelId,
                    channelName = memo.channelName,
                    videoTitle = memo.videoTitle,
                    startSec = memo.timestampSeconds.coerceAtLeast(0)
                )
            },
            onCopy = { memo ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val txt = buildString {
                    if (memo.title.isNotBlank()) append(memo.title).append("\n")
                    append(memo.body)
                }
                cm.setPrimaryClip(ClipData.newPlainText("OnlySub Memo", txt))
                Toast.makeText(this, "メモをコピーしました", Toast.LENGTH_SHORT).show()
            },
            onEdit = { memo ->
                MemoEditorBottomSheet.show(this, existing = memo, videoCtx = null) { updated ->
                    prefs.memoRepository.upsert(updated)
                    renderMemosTab()
                }
            },
            onDelete = { memo ->
                prefs.memoRepository.delete(memo.id)
                renderMemosTab()
                Toast.makeText(this, "メモを削除しました", Toast.LENGTH_SHORT).show()
            }
        )
        b.rvMemosTab.layoutManager = LinearLayoutManager(this)
        b.rvMemosTab.adapter = memoAdapter

        b.etMemoSearchTab.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                memoSearchQuery = s?.toString().orEmpty()
                renderMemosTab()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        val allChip = Chip(this).apply {
            text = "すべて"
            isCheckable = true
            isChecked = true
            setOnClickListener {
                memoTagFilter = ""
                renderMemosTab()
            }
        }
        b.chipGroupMemoTagsTab.addView(allChip)
        MemoRepository.DEFAULT_TAGS.forEach { tag ->
            val chip = Chip(this).apply {
                text = "#$tag"
                isCheckable = true
                setOnClickListener {
                    memoTagFilter = tag
                    renderMemosTab()
                }
            }
            b.chipGroupMemoTagsTab.addView(chip)
        }

        b.btnNewMemoTab.setOnClickListener {
            MemoEditorBottomSheet.show(this, existing = null, videoCtx = null) { saved ->
                prefs.memoRepository.upsert(saved)
                renderMemosTab()
            }
        }

        b.btnExportMemosTab.setOnClickListener {
            val md = prefs.memoRepository.exportMarkdown()
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("OnlySub Memos Markdown", md))
            Toast.makeText(this, "全メモをMarkdown形式でコピーしました", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupGuardTab() {
        val limits = listOf(10 to "10分", 15 to "15分", 30 to "30分", 45 to "45分", 60 to "60分", 90 to "90分", 0 to "無制限")
        limits.forEach { (min, label) ->
            val chip = Chip(this).apply {
                text = label
                isCheckable = true
                isChecked = settings.dailyLimitMinutes == min
                setOnClickListener { updateSettings(settings.copy(dailyLimitMinutes = min)) }
            }
            b.chipGroupGuardLimit.addView(chip)
        }

        val rates = listOf(1.0f, 1.25f, 1.5f, 2.0f, 2.5f, 3.0f, 4.0f)
        rates.forEach { r ->
            val chip = Chip(this).apply {
                text = TimeFormatter.formatRate(r)
                isCheckable = true
                isChecked = kotlin.math.abs(settings.defaultPlaybackRate - r) < 0.05f
                setOnClickListener { updateSettings(settings.copy(defaultPlaybackRate = r)) }
            }
            b.chipGroupDefaultRate.addView(chip)
        }

        b.swExcludeShorts.isChecked = settings.excludeShorts
        b.swExcludeShorts.setOnCheckedChangeListener { _, checked -> updateSettings(settings.copy(excludeShorts = checked)) }
        b.swGrayscaleThumbs.isChecked = settings.grayscaleThumbnails
        b.swGrayscaleThumbs.setOnCheckedChangeListener { _, checked -> updateSettings(settings.copy(grayscaleThumbnails = checked)) }
        b.swHideThumbs.isChecked = settings.hideThumbnailsCompletely
        b.swHideThumbs.setOnCheckedChangeListener { _, checked -> updateSettings(settings.copy(hideThumbnailsCompletely = checked)) }
        b.swHideComments.isChecked = settings.hideCommentsAndMetrics
        b.swHideComments.setOnCheckedChangeListener { _, checked -> updateSettings(settings.copy(hideCommentsAndMetrics = checked)) }
        b.swDeliberatePause.isChecked = settings.deliberatePauseBeforeWatch
        b.swDeliberatePause.setOnCheckedChangeListener { _, checked -> updateSettings(settings.copy(deliberatePauseBeforeWatch = checked)) }
        b.swApplyRateToAds.isChecked = settings.applyRateToAds
        b.swApplyRateToAds.setOnCheckedChangeListener { _, checked -> updateSettings(settings.copy(applyRateToAds = checked)) }

        b.btnResetGuardTimer.setOnClickListener {
            prefs.watchTimeTracker.resetToday()
            updateWatchTimerUi()
            updateGuardSummary()
            Toast.makeText(this, "本日の視聴タイマーをリセットしました", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateSettings(next: AntiDopamineSettings) {
        settings = next
        prefs.saveAntiDopamineSettings(next)
        updateWatchTimerUi()
        updateGuardSummary()
        renderFeedList()
    }

    private fun reloadAllLocalData() {
        val channels = prefs.channelRepository.loadAll()
        val enabledIds = channels.filter { it.enabled }.map { it.channelId }.toSet()
        allCachedVideos = prefs.videoCacheRepository.loadCachedVideos(enabledIds)

        b.tvHeaderSubtitle.text = "登録チャンネル ${channels.size}件 · 取得動画 ${allCachedVideos.size}件"
        rebuildChannelFilterChips(channels.filter { it.enabled })
        renderFeedList()
        renderChannelsTab()
        renderMemosTab()
        updateWatchTimerUi()
        updateGuardSummary()
    }

    private fun rebuildChannelFilterChips(enabledChannels: List<RegisteredChannel>) {
        b.chipGroupChannelFilter.removeAllViews()
        val allChip = Chip(this).apply {
            text = "すべて"
            isCheckable = true
            isChecked = selectedChannelIdFilter == null
            setOnClickListener {
                selectedChannelIdFilter = null
                renderFeedList()
            }
        }
        b.chipGroupChannelFilter.addView(allChip)

        enabledChannels.forEach { ch ->
            val chip = Chip(this).apply {
                text = ch.name
                isCheckable = true
                isChecked = selectedChannelIdFilter == ch.channelId
                setOnClickListener {
                    selectedChannelIdFilter = ch.channelId
                    renderFeedList()
                }
            }
            b.chipGroupChannelFilter.addView(chip)
        }
    }

    private fun renderFeedList() {
        val channels = prefs.channelRepository.loadAll()
        val enabledIds = channels.filter { it.enabled }.map { it.channelId }.toSet()
        val watched = prefs.videoCacheRepository.getWatchedVideoIds()
        val q = feedQuery.trim().lowercase()

        val filtered = allCachedVideos.filter { v ->
            val allowedChannel = v.channelId in enabledIds
            val matchChannelFilter = selectedChannelIdFilter == null || v.channelId == selectedChannelIdFilter
            val matchShorts = !settings.excludeShorts || !v.isShortCandidate
            val matchUnwatched = !onlyUnwatched || (v.videoId !in watched)
            val matchSearch = q.isEmpty() ||
                v.title.lowercase().contains(q) ||
                v.channelName.lowercase().contains(q)
            allowedChannel && matchChannelFilter && matchShorts && matchUnwatched && matchSearch
        }

        if (channels.isEmpty()) {
            b.emptyFeedState.visibility = View.VISIBLE
            b.rvFeed.visibility = View.GONE
            b.tvEmptyFeedTitle.text = "まだチャンネルが登録されていません"
            b.tvEmptyFeedDesc.text = "外部からチャンネルURLまたは動画URLを貼り付けて登録すると、\nそのチャンネルの全動画だけがここに表示されます。"
            b.btnEmptyAddChannel.visibility = View.VISIBLE
        } else if (filtered.isEmpty()) {
            b.emptyFeedState.visibility = View.VISIBLE
            b.rvFeed.visibility = View.GONE
            b.tvEmptyFeedTitle.text = "条件に合う動画がありません"
            b.tvEmptyFeedDesc.text = "下に引っ張って最新動画を取得するか、\nチャンネルタブの「全動画」で全件取得してください。"
            b.btnEmptyAddChannel.visibility = View.GONE
        } else {
            b.emptyFeedState.visibility = View.GONE
            b.rvFeed.visibility = View.VISIBLE
            feedAdapter.submit(
                videos = filtered,
                watched = watched,
                grayscale = settings.grayscaleThumbnails,
                hideThumbnails = settings.hideThumbnailsCompletely
            )
        }
    }

    private fun renderChannelsTab() {
        val list = prefs.channelRepository.loadAll()
        b.tvChannelCountTitle.text = "登録チャンネル (${list.size})"
        b.tvChannelEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        b.rvChannels.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        channelAdapter.submit(list)
    }

    private fun renderMemosTab() {
        val items = prefs.memoRepository.filter(query = memoSearchQuery, tagFilter = memoTagFilter)
        b.tvMemoTabTitle.text = "メモ一覧 (${items.size})"
        b.tvMemoEmptyTab.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        b.rvMemosTab.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        memoAdapter.submit(items)
    }

    private fun updateWatchTimerUi() {
        val watched = TimeFormatter.formatDurationShort(prefs.watchTimeTracker.getWatchedSecondsToday())
        b.tvHeaderWatchTimer.text = if (settings.dailyLimitMinutes <= 0) {
            watched
        } else {
            val effMin = prefs.watchTimeTracker.effectiveLimitSeconds(settings.dailyLimitMinutes) / 60
            "$watched/${effMin}m"
        }
    }

    private fun updateGuardSummary() {
        val watched = TimeFormatter.formatDurationShort(prefs.watchTimeTracker.getWatchedSecondsToday())
        val limit = if (settings.dailyLimitMinutes <= 0) {
            "無制限"
        } else {
            "${prefs.watchTimeTracker.effectiveLimitSeconds(settings.dailyLimitMinutes) / 60}分"
        }
        val chCount = prefs.channelRepository.loadAll().size
        b.tvGuardTodaySummary.text = "本日の動画視聴時間: $watched / 上限 $limit\n登録チャンネル数: ${chCount}件（未登録チャンネルは100%非表示）"
    }

    private fun refreshFeedFromNetwork(silentIfCached: Boolean) {
        val channels = prefs.channelRepository.loadAll()
        if (channels.isEmpty()) {
            b.swipeRefreshFeed.isRefreshing = false
            return
        }
        b.swipeRefreshFeed.isRefreshing = true
        lifecycleScope.launch {
            val summary = FeedFetcher.fetchAll(channels)
            val enabledIds = channels.filter { it.enabled }.map { it.channelId }.toSet()
            if (summary.videos.isNotEmpty() || !silentIfCached) {
                val merged = summary.videos + allCachedVideos
                prefs.videoCacheRepository.saveCachedVideos(merged, enabledIds)
                allCachedVideos = prefs.videoCacheRepository.loadCachedVideos(enabledIds)
            }
            b.swipeRefreshFeed.isRefreshing = false
            b.tvHeaderSubtitle.text = "登録チャンネル ${channels.size}件 · 取得動画 ${allCachedVideos.size}件"
            renderFeedList()
            if (!silentIfCached) {
                val msg = if (summary.failedChannels.isEmpty()) {
                    "最新動画を確認しました（合計 ${allCachedVideos.size}件）"
                } else {
                    "更新完了（一部失敗: ${summary.failedChannels.joinToString(", ")}）"
                }
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startFetchAllVideosForChannel(
        channel: RegisteredChannel,
        initialRssVideos: List<FeedVideo>
    ) {
        fullFetchJob?.cancel()
        b.channelFetchBanner.visibility = View.VISIBLE
        b.tvChannelFetchStatus.text = "「${channel.name}」の全動画を取得中..."

        val rssTsMap = initialRssVideos.associate { it.videoId to it.publishedEpochMs }

        fullFetchJob = lifecycleScope.launch {
            try {
                val fetched = ChannelAllVideosFetcher.fetchAllForChannel(
                    channelId = channel.channelId,
                    channelName = channel.name,
                    rssTimestampsByVideoId = rssTsMap,
                    onPageLoaded = { partial, page, hasMore ->
                        withContext(Dispatchers.Main) {
                            val enabledIds = prefs.channelRepository.enabledChannelIds()
                            val others = allCachedVideos.filterNot { it.channelId == channel.channelId }
                            val merged = partial + initialRssVideos + others
                            prefs.videoCacheRepository.saveCachedVideos(merged, enabledIds)
                            allCachedVideos = prefs.videoCacheRepository.loadCachedVideos(enabledIds)
                            b.tvChannelFetchStatus.text = if (hasMore) {
                                "「${channel.name}」全動画を取得中... ${partial.size}件 (${page}ページ目)"
                            } else {
                                "「${channel.name}」全 ${partial.size}件 取得完了"
                            }
                            b.tvHeaderSubtitle.text = "登録チャンネル ${prefs.channelRepository.loadAll().size}件 · 取得動画 ${allCachedVideos.size}件"
                            renderFeedList()
                        }
                    }
                )
                b.channelFetchBanner.visibility = View.GONE
                Toast.makeText(
                    this@MainActivity,
                    "「${channel.name}」の全 ${fetched.size} 件の動画を取得しました",
                    Toast.LENGTH_SHORT
                ).show()
            } catch (_: CancellationException) {
                b.channelFetchBanner.visibility = View.GONE
            } catch (e: Exception) {
                b.channelFetchBanner.visibility = View.GONE
                Toast.makeText(
                    this@MainActivity,
                    "全動画取得エラー: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun promptAndDownloadVideos(targets: List<FeedVideo>) {
        if (targets.isEmpty()) return
        if (downloadJob?.isActive == true) {
            Toast.makeText(this, "すでにMP4ダウンロードを実行中です", Toast.LENGTH_SHORT).show()
            return
        }
        val qualities = Mp4Quality.entries.toTypedArray()
        val labels = qualities.map { it.label }.toTypedArray()
        var chosenIdx = 1 // Default: HD 720p MP4

        AlertDialog.Builder(this)
            .setTitle("MP4 ダウンロード (${targets.size}件)")
            .setSingleChoiceItems(labels, chosenIdx) { _, which -> chosenIdx = which }
            .setPositiveButton("ダウンロード開始") { _, _ ->
                startBatchMp4Download(targets, qualities[chosenIdx])
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    private fun startBatchMp4Download(targets: List<FeedVideo>, quality: Mp4Quality) {
        b.downloadProgressBanner.visibility = View.VISIBLE
        b.pbBatchDownload.progress = 0
        feedAdapter.setSelectionMode(false)

        downloadJob = lifecycleScope.launch {
            var ok = 0
            var fail = 0
            var lastErr = ""
            try {
                targets.forEachIndexed { idx, video ->
                    val num = idx + 1
                    b.tvDownloadStatus.text = "MP4保存 ($num/${targets.size}): ${video.title}"
                    b.pbBatchDownload.progress = 0
                    try {
                        Mp4Downloader.downloadVideoAsMp4(
                            context = this@MainActivity,
                            videoId = video.videoId,
                            title = video.title,
                            channelName = video.channelName.ifBlank { "Channel" },
                            appFolderName = "OnlySub",
                            quality = quality
                        ) { pct, stage ->
                            runOnUiThread {
                                b.pbBatchDownload.progress = pct
                                b.tvDownloadStatus.text = "($num/${targets.size}) $stage - ${video.title}"
                            }
                        }
                        ok++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        fail++
                        lastErr = e.message ?: "error"
                    }
                }
                val msg = if (fail == 0) {
                    "MP4を Download/OnlySub に ${ok} 件保存しました"
                } else {
                    "完了: 成功 ${ok}件 / 失敗 ${fail}件 ($lastErr)"
                }
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
            } catch (_: CancellationException) {
                Toast.makeText(this@MainActivity, "MP4ダウンロードを中止しました（保存済: ${ok}件）", Toast.LENGTH_SHORT).show()
            } finally {
                b.downloadProgressBanner.visibility = View.GONE
            }
        }
    }

    private fun showAddChannelDialog(prefill: String = "") {
        val db = DialogAddChannelBinding.inflate(LayoutInflater.from(this))
        if (prefill.isNotBlank()) db.etChannelInput.setText(prefill)

        db.btnDialogPaste.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
            if (clip.isNotBlank()) db.etChannelInput.setText(clip)
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("外部リンクからチャンネルを登録")
            .setView(db.root)
            .setPositiveButton("登録して全動画取得", null)
            .setNegativeButton("キャンセル", null)
            .create()

        dialog.setOnShowListener {
            val positiveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            positiveBtn.setOnClickListener {
                val raw = db.etChannelInput.text?.toString()?.trim().orEmpty()
                if (raw.isEmpty()) {
                    db.tvChannelError.visibility = View.VISIBLE
                    db.tvChannelError.text = "外部URL・@ハンドル・UC ID のいずれかを入力してください"
                    return@setOnClickListener
                }
                positiveBtn.isEnabled = false
                db.pbResolvingChannel.visibility = View.VISIBLE
                db.tvChannelError.visibility = View.GONE

                lifecycleScope.launch {
                    try {
                        val resolved = ChannelResolver.resolve(raw)
                        prefs.channelRepository.upsert(resolved.channel)
                        val enabledIds = prefs.channelRepository.enabledChannelIds()
                        val merged = resolved.initialVideos + allCachedVideos
                        prefs.videoCacheRepository.saveCachedVideos(merged, enabledIds)
                        reloadAllLocalData()
                        dialog.dismiss()
                        b.bottomNav.selectedItemId = R.id.nav_feed
                        startFetchAllVideosForChannel(resolved.channel, resolved.initialVideos)
                    } catch (e: Exception) {
                        positiveBtn.isEnabled = true
                        db.pbResolvingChannel.visibility = View.GONE
                        db.tvChannelError.visibility = View.VISIBLE
                        db.tvChannelError.text = e.message ?: "チャンネル情報の取得に失敗しました"
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showChannelJsonBackupDialog() {
        val options = arrayOf("登録チャンネルJSONをコピー（エクスポート）", "JSONを貼り付けてインポート")
        AlertDialog.Builder(this)
            .setTitle("チャンネル一覧のバックアップ")
            .setItems(options) { _, which ->
                if (which == 0) {
                    val json = prefs.channelRepository.exportJson()
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("OnlySub Channels JSON", json))
                    Toast.makeText(this, "登録チャンネルJSONをコピーしました", Toast.LENGTH_SHORT).show()
                } else {
                    val input = EditText(this).apply {
                        hint = "[{\"channelId\":\"UC...\",\"name\":\"...\"}]"
                        minLines = 4
                    }
                    AlertDialog.Builder(this)
                        .setTitle("JSONインポート")
                        .setView(input)
                        .setPositiveButton("取り込む") { _, _ ->
                            try {
                                val count = prefs.channelRepository.importJson(input.text.toString())
                                reloadAllLocalData()
                                refreshFeedFromNetwork(silentIfCached = false)
                                Toast.makeText(this, "${count}件のチャンネルを取り込みました", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(this, "JSON形式が正しくありません: ${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                        .setNegativeButton("キャンセル", null)
                        .show()
                }
            }
            .show()
    }

    override fun onDestroy() {
        fullFetchJob?.cancel()
        downloadJob?.cancel()
        super.onDestroy()
    }
}
