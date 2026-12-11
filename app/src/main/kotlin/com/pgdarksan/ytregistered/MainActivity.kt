package com.pgdarksan.ytregistered

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.snackbar.Snackbar
import com.pgdarksan.ytregistered.data.AntiDopamineSettings
import com.pgdarksan.ytregistered.data.AppPrefs
import com.pgdarksan.ytregistered.data.FeedVideo
import com.pgdarksan.ytregistered.data.Mp4Quality
import com.pgdarksan.ytregistered.data.RegisteredChannel
import com.pgdarksan.ytregistered.databinding.ActivityMainBinding
import com.pgdarksan.ytregistered.databinding.DialogAddChannelBinding
import com.pgdarksan.ytregistered.databinding.DialogDurationFilterBinding
import com.pgdarksan.ytregistered.logic.DurationFilter
import com.pgdarksan.ytregistered.logic.FeedOrganizer
import com.pgdarksan.ytregistered.logic.FeedSortOrder
import com.pgdarksan.ytregistered.logic.TimeFormatter
import com.pgdarksan.ytregistered.network.ChannelAllVideosFetcher
import com.pgdarksan.ytregistered.network.ChannelResolver
import com.pgdarksan.ytregistered.network.FeedFetcher
import com.pgdarksan.ytregistered.network.Mp4Downloader
import com.pgdarksan.ytregistered.ui.ChannelAdapter
import com.pgdarksan.ytregistered.ui.FeedAdapter
import com.pgdarksan.ytregistered.ui.MemoAdapter
import com.pgdarksan.ytregistered.ui.MemoEditorBottomSheet
import com.pgdarksan.ytregistered.ui.TodoGateDialog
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
    private lateinit var feedTouchHelper: ItemTouchHelper
    private lateinit var channelAdapter: ChannelAdapter
    private lateinit var memoAdapter: MemoAdapter

    private var allCachedVideos: List<FeedVideo> = emptyList()
    private var selectedChannelIdFilter: String? = null
    private var feedQuery: String = ""
    private var onlyUnwatched: Boolean = false
    private var durationFilter: DurationFilter = DurationFilter()
    private var currentSortOrder: FeedSortOrder = FeedSortOrder.NEWEST_FIRST
    private var manualOrderIds: MutableList<String> = mutableListOf()
    private var memoSearchQuery: String = ""

    private var isHeaderCollapsed = false
    private var isFooterCollapsed = false
    private var lastTopInset = 0
    private var lastBottomInset = 0
    private var lastLeftInset = 0
    private var lastRightInset = 0

    private var resolveJob: Job? = null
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
        currentSortOrder = prefs.loadFeedSortOrder()
        manualOrderIds = prefs.videoCacheRepository.getManualOrderIds().toMutableList()

        setupFeedTab()
        setupChannelsTab()
        setupMemosTab()
        setupGuardTab()
        setupBottomNav()
        setupHeaderAndFooterActions()

        reloadAllLocalData()
        if (prefs.channelRepository.loadAll().isNotEmpty()) {
            refreshFeedFromNetwork(silentIfCached = true)
        }

        handleIncomingShareIntent(intent)
    }

    private fun applyNotchInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(b.rootContainer) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            lastLeftInset = bars.left
            lastTopInset = bars.top
            lastRightInset = bars.right
            lastBottomInset = maxOf(bars.bottom, ime.bottom)

            applyBarVisibilityAndInsets()
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(b.bottomNav) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, 0, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }
        ViewCompat.requestApplyInsets(b.rootContainer)
    }

    private fun applyBarVisibilityAndInsets() {
        b.headerBar.visibility = if (isHeaderCollapsed) View.GONE else View.VISIBLE
        b.btnExpandHeader.visibility = if (isHeaderCollapsed) View.VISIBLE else View.GONE
        b.bottomNavContainer.visibility = if (isFooterCollapsed) View.GONE else View.VISIBLE
        b.btnExpandFooter.visibility = if (isFooterCollapsed) View.VISIBLE else View.GONE

        b.headerBar.setPadding(
            dp(12) + lastLeftInset,
            dp(8) + lastTopInset,
            dp(12) + lastRightInset,
            0
        )

        val fetchVisible = b.channelFetchBanner.visibility == View.VISIBLE
        val dlVisible = b.downloadProgressBanner.visibility == View.VISIBLE
        var remainingTop = if (isHeaderCollapsed) lastTopInset else 0

        if (fetchVisible) {
            b.channelFetchBanner.setPadding(
                dp(12) + lastLeftInset,
                dp(6) + remainingTop,
                dp(12) + lastRightInset,
                dp(6)
            )
            remainingTop = 0
        } else {
            b.channelFetchBanner.setPadding(dp(12) + lastLeftInset, dp(6), dp(12) + lastRightInset, dp(6))
        }

        if (dlVisible) {
            b.downloadProgressBanner.setPadding(
                dp(12) + lastLeftInset,
                dp(6) + remainingTop,
                dp(12) + lastRightInset,
                dp(6)
            )
            remainingTop = 0
        } else {
            b.downloadProgressBanner.setPadding(dp(12) + lastLeftInset, dp(6), dp(12) + lastRightInset, dp(6))
        }

        val contentBottom = if (isFooterCollapsed) lastBottomInset else 0
        b.tabContentContainer.setPadding(lastLeftInset, remainingTop, lastRightInset, contentBottom)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShareIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        settings = prefs.loadAntiDopamineSettings()
        syncGuardSettingsUi()
        updateTodoFrequencySettingUi()
        updateDismissedRestoreButton()
        renderFeedList()
        renderMemosTab()
        if (DopagakiApp.consumePendingTodoGateCheck() && prefs.todoRepository.shouldShowGate()) {
            TodoGateDialog.show(
                activity = this,
                repo = prefs.todoRepository,
                isGateMode = true,
                onFrequencyChanged = { updateTodoFrequencySettingUi() }
            )
        }
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            if (shared.isNotBlank()) {
                resolveAndAddChannelFromUrl(shared)
            }
        }
    }

    private fun setupHeaderAndFooterActions() {
        // Collapsible Header & Footer
        b.btnCollapseHeader.setOnClickListener {
            hideKeyboard(b.etQuickUrl)
            isHeaderCollapsed = true
            applyBarVisibilityAndInsets()
        }
        b.btnExpandHeader.setOnClickListener {
            isHeaderCollapsed = false
            applyBarVisibilityAndInsets()
        }
        b.btnCollapseFooter.setOnClickListener {
            isFooterCollapsed = true
            applyBarVisibilityAndInsets()
        }
        b.btnExpandFooter.setOnClickListener {
            isFooterCollapsed = false
            applyBarVisibilityAndInsets()
        }

        // Inline URL bar (one-touch clear + auto clears on every fetch)
        b.etQuickUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                b.btnClearQuickUrl.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        b.btnClearQuickUrl.setOnClickListener {
            b.etQuickUrl.text?.clear()
        }

        val submitQuickUrl = {
            val raw = b.etQuickUrl.text?.toString()?.trim().orEmpty()
            hideKeyboard(b.etQuickUrl)
            if (raw.isNotEmpty()) {
                b.etQuickUrl.text?.clear()
                b.etQuickUrl.clearFocus()
                resolveAndAddChannelFromUrl(raw)
            }
        }
        b.btnQuickFetchUrl.setOnClickListener { submitQuickUrl() }
        b.etQuickUrl.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                submitQuickUrl()
                true
            } else false
        }
        b.btnQuickPasteUrl.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
            if (clip.isNotBlank()) {
                hideKeyboard(b.etQuickUrl)
                b.etQuickUrl.text?.clear()
                b.etQuickUrl.clearFocus()
                resolveAndAddChannelFromUrl(clip)
            }
        }

        b.btnQuickTodoTop.setOnClickListener {
            TodoGateDialog.show(
                activity = this,
                repo = prefs.todoRepository,
                isGateMode = false,
                onFrequencyChanged = { updateTodoFrequencySettingUi() }
            )
        }
        b.btnQuickMemoTop.setOnClickListener {
            MemoEditorBottomSheet.show(this, existing = null) { saved ->
                prefs.memoRepository.upsert(saved)
                renderMemosTab()
                Toast.makeText(this, "保存しました", Toast.LENGTH_SHORT).show()
            }
        }
        b.btnStopChannelFetch.setOnClickListener {
            resolveJob?.cancel()
            fullFetchJob?.cancel()
            b.channelFetchBanner.visibility = View.GONE
            applyBarVisibilityAndInsets()
        }
        b.btnCancelDownload.setOnClickListener { downloadJob?.cancel() }
    }

    private fun resolveAndAddChannelFromUrl(raw: String) {
        val input = raw.trim()
        if (input.isEmpty()) return

        val videoId = ChannelResolver.extractVideoId(input)
        if (videoId != null) {
            val options = arrayOf(
                "この動画のみ一覧に追加",
                "この動画のみ今すぐ再生",
                "このチャンネルを登録して全動画取得"
            )
            AlertDialog.Builder(this)
                .setTitle("動画リンクを検出")
                .setItems(options) { _, which ->
                    when (which) {
                        0 -> addSingleVideoFromUrl(input, playImmediately = false)
                        1 -> addSingleVideoFromUrl(input, playImmediately = true)
                        2 -> startChannelResolution(input)
                    }
                }
                .setNegativeButton("キャンセル", null)
                .show()
            return
        }

        startChannelResolution(input)
    }

    private fun addSingleVideoFromUrl(raw: String, playImmediately: Boolean) {
        resolveJob?.cancel()
        b.channelFetchBanner.visibility = View.VISIBLE
        b.tvChannelFetchStatus.text = "動画情報を取得中..."
        applyBarVisibilityAndInsets()

        resolveJob = lifecycleScope.launch {
            try {
                val video = ChannelResolver.resolveSingleVideo(raw)
                prefs.videoCacheRepository.upsertSingleVideo(video)
                reloadAllLocalData()
                b.bottomNav.selectedItemId = R.id.nav_feed
                b.channelFetchBanner.visibility = View.GONE
                applyBarVisibilityAndInsets()
                Toast.makeText(this@MainActivity, "単体動画を追加しました: ${video.title}", Toast.LENGTH_SHORT).show()
                if (playImmediately) {
                    LockedPlayerActivity.start(
                        context = this@MainActivity,
                        videoId = video.videoId,
                        channelId = video.channelId,
                        channelName = video.channelName,
                        videoTitle = video.title
                    )
                }
            } catch (_: CancellationException) {
                b.channelFetchBanner.visibility = View.GONE
                applyBarVisibilityAndInsets()
            } catch (e: Exception) {
                b.channelFetchBanner.visibility = View.GONE
                applyBarVisibilityAndInsets()
                Toast.makeText(this@MainActivity, e.message ?: "取得失敗", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startChannelResolution(input: String) {
        resolveJob?.cancel()
        b.channelFetchBanner.visibility = View.VISIBLE
        b.tvChannelFetchStatus.text = "チャンネル解決中..."
        applyBarVisibilityAndInsets()

        resolveJob = lifecycleScope.launch {
            try {
                val resolved = ChannelResolver.resolve(input)
                prefs.channelRepository.upsert(resolved.channel)
                val enabledIds = prefs.channelRepository.enabledChannelIds()
                prefs.videoCacheRepository.saveCachedVideos(resolved.initialVideos + allCachedVideos, enabledIds)
                reloadAllLocalData()
                b.bottomNav.selectedItemId = R.id.nav_feed
                startFetchAllVideosForChannel(resolved.channel, resolved.initialVideos)
            } catch (_: CancellationException) {
                b.channelFetchBanner.visibility = View.GONE
                applyBarVisibilityAndInsets()
            } catch (e: Exception) {
                b.channelFetchBanner.visibility = View.GONE
                applyBarVisibilityAndInsets()
                Toast.makeText(this@MainActivity, e.message ?: "取得失敗", Toast.LENGTH_SHORT).show()
            }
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
                R.id.nav_guard -> {
                    updateTodoFrequencySettingUi()
                    updateDismissedRestoreButton()
                }
            }
            true
        }
    }

    private fun setupFeedTab() {
        feedAdapter = FeedAdapter(
            scope = lifecycleScope,
            onClickVideo = { video ->
                val isAuthorized = prefs.channelRepository.isRegistered(video.channelId) ||
                    prefs.videoCacheRepository.isSingleVideo(video.videoId)
                if (!isAuthorized) {
                    reloadAllLocalData()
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
            onClickMp4 = { video -> promptAndDownloadVideos(listOf(video)) },
            onClickMemo = {
                MemoEditorBottomSheet.show(this, existing = null) { saved ->
                    prefs.memoRepository.upsert(saved)
                    renderMemosTab()
                    Toast.makeText(this, "保存しました", Toast.LENGTH_SHORT).show()
                }
            },
            onDeleteVideo = { video -> deleteVideosFromFeed(listOf(video)) },
            onToggleWatched = { video ->
                val nowWatched = prefs.videoCacheRepository.toggleWatched(video.videoId)
                if (!nowWatched) {
                    prefs.videoCacheRepository.saveVideoProgress(video.videoId, 0, 0)
                }
                renderFeedList()
                Toast.makeText(
                    this,
                    if (nowWatched) "視聴済にしました" else "未視聴に戻しました",
                    Toast.LENGTH_SHORT
                ).show()
            },
            onStartDrag = { holder ->
                if (!feedAdapter.isSelectionMode()) {
                    feedTouchHelper.startDrag(holder)
                }
            },
            onSelectionChanged = { count ->
                b.btnFeedBatchMp4.text = "MP4保存 ($count)"
                b.btnFeedBatchMp4.isEnabled = count > 0
                b.btnFeedBatchDelete.text = if (count > 0) "削除 ($count)" else "削除"
                b.btnFeedBatchDelete.isEnabled = count > 0
                b.feedBatchRow.visibility = if (feedAdapter.isSelectionMode()) View.VISIBLE else View.GONE
                b.btnFeedSelectMode.text = if (feedAdapter.isSelectionMode()) "完了" else "選択"
            }
        )
        b.rvFeed.layoutManager = LinearLayoutManager(this)
        b.rvFeed.adapter = feedAdapter

        val touchCallback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            override fun isLongPressDragEnabled(): Boolean = false
            override fun isItemViewSwipeEnabled(): Boolean = false

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                    viewHolder.itemView.alpha = 0.86f
                    viewHolder.itemView.scaleX = 1.01f
                    viewHolder.itemView.scaleY = 1.01f
                    materializeCurrentOrderForManualDrag()
                }
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val fromPos = viewHolder.bindingAdapterPosition
                val toPos = target.bindingAdapterPosition
                if (fromPos == RecyclerView.NO_POSITION || toPos == RecyclerView.NO_POSITION) return false
                val fromItem = feedAdapter.getItemAt(fromPos) ?: return false
                val toItem = feedAdapter.getItemAt(toPos) ?: return false
                if (!feedAdapter.moveItem(fromPos, toPos)) return false
                manualOrderIds = FeedOrganizer.moveByVideoId(
                    manualOrderIds,
                    fromItem.videoId,
                    toItem.videoId
                ).toMutableList()
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                viewHolder.itemView.alpha = 1f
                viewHolder.itemView.scaleX = 1f
                viewHolder.itemView.scaleY = 1f
                prefs.videoCacheRepository.saveManualOrderIds(manualOrderIds)
            }
        }
        feedTouchHelper = ItemTouchHelper(touchCallback)
        feedTouchHelper.attachToRecyclerView(b.rvFeed)

        b.swipeRefreshFeed.setOnRefreshListener { refreshFeedFromNetwork(silentIfCached = false) }

        b.etFeedSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                feedQuery = s?.toString().orEmpty()
                b.btnClearFeedSearch.visibility = if (feedQuery.isEmpty()) View.GONE else View.VISIBLE
                renderFeedList()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        b.btnClearFeedSearch.setOnClickListener {
            b.etFeedSearch.text?.clear()
            hideKeyboard(b.etFeedSearch)
        }

        b.btnClearFeedFilters.setOnClickListener {
            b.etFeedSearch.text?.clear()
            b.chipUnwatchedOnly.isChecked = false
            durationFilter = DurationFilter()
            updateDurationChipUi()
            selectedChannelIdFilter = null
            rebuildChannelFilterChips(prefs.channelRepository.loadAll().filter { it.enabled })
            renderFeedList()
        }

        b.chipUnwatchedOnly.setOnCheckedChangeListener { _, checked ->
            onlyUnwatched = checked
            renderFeedList()
        }

        updateDurationChipUi()
        b.chipDurationFilter.setOnClickListener {
            updateDurationChipUi()
            showDurationFilterDialog()
        }
        b.chipDurationFilter.setOnCloseIconClickListener {
            durationFilter = DurationFilter()
            updateDurationChipUi()
            renderFeedList()
        }

        b.btnFeedSort.text = currentSortOrder.shortLabel
        b.btnFeedSort.setOnClickListener { showFeedSortDialog() }
        b.btnFeedSelectMode.setOnClickListener { feedAdapter.setSelectionMode(!feedAdapter.isSelectionMode()) }
        b.btnFeedSelectAll.setOnClickListener { feedAdapter.selectAll() }
        b.btnFeedClearSel.setOnClickListener { feedAdapter.clearSelection() }
        b.btnFeedBatchDelete.setOnClickListener {
            val selected = feedAdapter.getSelectedItems()
            if (selected.isNotEmpty()) {
                feedAdapter.setSelectionMode(false)
                deleteVideosFromFeed(selected)
            }
        }
        b.btnFeedBatchMp4.setOnClickListener {
            val selected = feedAdapter.getSelectedItems()
            if (selected.isNotEmpty()) promptAndDownloadVideos(selected)
        }
        b.btnEmptyAddChannel.setOnClickListener { showAddChannelDialog() }
    }

    private fun updateDurationChipUi() {
        b.chipDurationFilter.text = durationFilter.chipLabel()
        b.chipDurationFilter.isChecked = durationFilter.isActive
        b.chipDurationFilter.isCloseIconVisible = durationFilter.isActive
    }

    private fun showDurationFilterDialog() {
        val db = DialogDurationFilterBinding.inflate(LayoutInflater.from(this))
        val cur = durationFilter.normalized()
        if (cur.minMinutes != null) db.etMinDurationMin.setText(cur.minMinutes.toString())
        if (cur.maxMinutes != null) db.etMaxDurationMin.setText(cur.maxMinutes.toString())

        val dialog = AlertDialog.Builder(this)
            .setTitle("動画の長さで絞り込み")
            .setView(db.root)
            .setPositiveButton("適用") { _, _ ->
                val minVal = db.etMinDurationMin.text?.toString()?.trim()?.toIntOrNull()
                val maxVal = db.etMaxDurationMin.text?.toString()?.trim()?.toIntOrNull()
                durationFilter = DurationFilter(minMinutes = minVal, maxMinutes = maxVal).normalized()
                updateDurationChipUi()
                renderFeedList()
            }
            .setNeutralButton("クリア") { _, _ ->
                durationFilter = DurationFilter()
                updateDurationChipUi()
                renderFeedList()
            }
            .setNegativeButton("キャンセル", null)
            .create()

        fun applyPreset(min: Int?, max: Int?) {
            durationFilter = DurationFilter(minMinutes = min, maxMinutes = max).normalized()
            updateDurationChipUi()
            renderFeedList()
            dialog.dismiss()
        }

        db.btnPresetAll.setOnClickListener { applyPreset(null, null) }
        db.btnPresetUnder5.setOnClickListener { applyPreset(null, 5) }
        db.btnPreset5To15.setOnClickListener { applyPreset(5, 15) }
        db.btnPreset15To30.setOnClickListener { applyPreset(15, 30) }
        db.btnPresetOver30.setOnClickListener { applyPreset(30, null) }
        db.btnPresetOver60.setOnClickListener { applyPreset(60, null) }

        dialog.show()
    }

    private fun materializeCurrentOrderForManualDrag() {
        if (currentSortOrder != FeedSortOrder.MANUAL) {
            val sortedAll = FeedOrganizer.applySort(allCachedVideos, currentSortOrder, manualOrderIds)
            manualOrderIds = sortedAll.map { it.videoId }.toMutableList()
            currentSortOrder = FeedSortOrder.MANUAL
            prefs.saveFeedSortOrder(currentSortOrder)
            prefs.videoCacheRepository.saveManualOrderIds(manualOrderIds)
            b.btnFeedSort.text = currentSortOrder.shortLabel
        } else {
            val known = manualOrderIds.toHashSet()
            allCachedVideos.forEach { v ->
                if (known.add(v.videoId)) manualOrderIds.add(v.videoId)
            }
        }
    }

    private fun showFeedSortDialog() {
        val orders = FeedSortOrder.entries.toTypedArray()
        val labels = orders.map { it.label }.toTypedArray()
        val currentIdx = orders.indexOf(currentSortOrder).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("並び替え")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                val chosen = orders[which]
                if (chosen == FeedSortOrder.MANUAL) {
                    materializeCurrentOrderForManualDrag()
                    Toast.makeText(this, "左端の ≡ をドラッグして並び替え", Toast.LENGTH_SHORT).show()
                } else {
                    currentSortOrder = chosen
                    prefs.saveFeedSortOrder(chosen)
                    b.btnFeedSort.text = chosen.shortLabel
                }
                renderFeedList()
                dialog.dismiss()
            }
            .setNegativeButton("閉じる", null)
            .show()
    }

    private fun deleteVideosFromFeed(targets: List<FeedVideo>) {
        if (targets.isEmpty()) return
        val enabledIds = prefs.channelRepository.enabledChannelIds()
        val ids = targets.map { it.videoId }
        prefs.videoCacheRepository.dismissVideoIds(ids, enabledIds)
        manualOrderIds.removeAll(ids.toSet())
        prefs.videoCacheRepository.saveManualOrderIds(manualOrderIds)

        reloadAllLocalData()

        val msg = if (targets.size == 1) "一覧から削除しました" else "${targets.size}件を一覧から削除しました"
        val snackbar = Snackbar.make(b.tabContentContainer, msg, Snackbar.LENGTH_LONG)
        if (b.bottomNavContainer.visibility == View.VISIBLE) {
            snackbar.anchorView = b.bottomNavContainer
        }
        snackbar.setAction("元に戻す") {
            val curEnabled = prefs.channelRepository.enabledChannelIds()
            prefs.videoCacheRepository.restoreVideoIds(targets, curEnabled)
            reloadAllLocalData()
        }
        snackbar.show()
    }

    private fun setupChannelsTab() {
        channelAdapter = ChannelAdapter(
            onFetchAllVideos = { ch ->
                startFetchAllVideosForChannel(ch, emptyList())
                b.bottomNav.selectedItemId = R.id.nav_feed
            },
            onToggleEnabled = { ch, enabled ->
                prefs.channelRepository.setEnabled(ch.channelId, enabled)
                reloadAllLocalData()
                if (enabled) refreshFeedFromNetwork(silentIfCached = true)
            },
            onDelete = { ch ->
                AlertDialog.Builder(this)
                    .setTitle(ch.name)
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
            onCopy = { memo ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Memo", memo.body))
                Toast.makeText(this, "コピーしました", Toast.LENGTH_SHORT).show()
            },
            onEdit = { memo ->
                MemoEditorBottomSheet.show(this, existing = memo) { updated ->
                    prefs.memoRepository.upsert(updated)
                    renderMemosTab()
                }
            },
            onDelete = { memo ->
                prefs.memoRepository.delete(memo.id)
                renderMemosTab()
            }
        )
        b.rvMemosTab.layoutManager = LinearLayoutManager(this)
        b.rvMemosTab.adapter = memoAdapter

        b.etMemoSearchTab.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                memoSearchQuery = s?.toString().orEmpty()
                b.btnClearMemoSearchTab.visibility = if (memoSearchQuery.isEmpty()) View.GONE else View.VISIBLE
                renderMemosTab()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        b.btnClearMemoSearchTab.setOnClickListener {
            b.etMemoSearchTab.text?.clear()
            hideKeyboard(b.etMemoSearchTab)
        }

        b.btnNewMemoTab.setOnClickListener {
            MemoEditorBottomSheet.show(this, existing = null) { saved ->
                prefs.memoRepository.upsert(saved)
                renderMemosTab()
            }
        }
    }

    private fun setupGuardTab() {
        b.sbGuardDefaultSpeed.max = TimeFormatter.SLIDER_MAX
        b.tvGuardSpeedMin.text = TimeFormatter.formatRate(TimeFormatter.MIN_RATE)
        b.tvGuardSpeedMax.text = TimeFormatter.formatRate(TimeFormatter.MAX_RATE)
        syncGuardSettingsUi()
        b.sbGuardDefaultSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val rate = TimeFormatter.sliderProgressToSpeed(progress)
                    b.tvGuardSpeedVal.text = TimeFormatter.formatRate(rate)
                    updateSettings(settings.copy(defaultPlaybackRate = rate))
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        b.btnGuardSpeed1x.setOnClickListener {
            updateSettings(settings.copy(defaultPlaybackRate = 1.0f))
            syncGuardSpeedSlider()
        }

        b.swExcludeShorts.setOnCheckedChangeListener { _, checked -> updateSettings(settings.copy(excludeShorts = checked)) }
        b.swGrayscaleThumbs.setOnCheckedChangeListener { _, checked -> updateSettings(settings.copy(grayscaleThumbnails = checked)) }
        b.swHideThumbs.setOnCheckedChangeListener { _, checked -> updateSettings(settings.copy(hideThumbnailsCompletely = checked)) }
        b.swGrayscalePlayer.setOnCheckedChangeListener { _, checked -> updateSettings(settings.copy(grayscalePlayerScreen = checked)) }
        b.swApplyRateToAds.setOnCheckedChangeListener { _, checked -> updateSettings(settings.copy(applyRateToAds = checked)) }
        b.swAutoSkipAd.setOnCheckedChangeListener { _, checked -> updateSettings(settings.copy(autoClickAdSkip = checked)) }

        b.btnTodoGateFrequencySetting.setOnClickListener {
            TodoGateDialog.showFrequencyPicker(this, prefs.todoRepository) {
                updateTodoFrequencySettingUi()
            }
        }
        b.btnOpenTodoListSetting.setOnClickListener {
            TodoGateDialog.show(
                activity = this,
                repo = prefs.todoRepository,
                isGateMode = false,
                onFrequencyChanged = { updateTodoFrequencySettingUi() }
            )
        }
        updateTodoFrequencySettingUi()

        b.btnRestoreDismissedVideos.setOnClickListener {
            prefs.videoCacheRepository.clearDismissedVideoIds()
            reloadAllLocalData()
            refreshFeedFromNetwork(silentIfCached = false)
            Toast.makeText(this, "削除した動画を再表示しました", Toast.LENGTH_SHORT).show()
        }
        updateDismissedRestoreButton()
    }

    private fun updateTodoFrequencySettingUi() {
        b.btnTodoGateFrequencySetting.text = prefs.todoRepository.loadFrequency().label
    }

    private fun syncGuardSettingsUi() {
        syncGuardSpeedSlider()
        if (b.swExcludeShorts.isChecked != settings.excludeShorts) b.swExcludeShorts.isChecked = settings.excludeShorts
        if (b.swGrayscaleThumbs.isChecked != settings.grayscaleThumbnails) b.swGrayscaleThumbs.isChecked = settings.grayscaleThumbnails
        if (b.swHideThumbs.isChecked != settings.hideThumbnailsCompletely) b.swHideThumbs.isChecked = settings.hideThumbnailsCompletely
        if (b.swGrayscalePlayer.isChecked != settings.grayscalePlayerScreen) b.swGrayscalePlayer.isChecked = settings.grayscalePlayerScreen
        if (b.swApplyRateToAds.isChecked != settings.applyRateToAds) b.swApplyRateToAds.isChecked = settings.applyRateToAds
        if (b.swAutoSkipAd.isChecked != settings.autoClickAdSkip) b.swAutoSkipAd.isChecked = settings.autoClickAdSkip
    }

    private fun updateDismissedRestoreButton() {
        val count = prefs.videoCacheRepository.getDismissedVideoIds().size
        if (count > 0) {
            b.btnRestoreDismissedVideos.visibility = View.VISIBLE
            b.btnRestoreDismissedVideos.text = "一覧から削除した動画を再表示 (${count}件)"
        } else {
            b.btnRestoreDismissedVideos.visibility = View.GONE
        }
    }

    private fun syncGuardSpeedSlider() {
        b.sbGuardDefaultSpeed.progress = TimeFormatter.speedToSliderProgress(settings.defaultPlaybackRate)
        b.tvGuardSpeedVal.text = TimeFormatter.formatRate(settings.defaultPlaybackRate)
    }

    private fun updateSettings(next: AntiDopamineSettings) {
        settings = next
        prefs.saveAntiDopamineSettings(next)
        renderFeedList()
    }

    private fun reloadAllLocalData() {
        val channels = prefs.channelRepository.loadAll()
        val enabledIds = channels.filter { it.enabled }.map { it.channelId }.toSet()
        allCachedVideos = prefs.videoCacheRepository.loadCachedVideos(enabledIds)

        rebuildChannelFilterChips(channels.filter { it.enabled })
        renderFeedList()
        renderChannelsTab()
        renderMemosTab()
        updateDismissedRestoreButton()
    }

    private fun rebuildChannelFilterChips(enabledChannels: List<RegisteredChannel>) {
        val singleVideos = prefs.videoCacheRepository.loadSingleVideos()
        if (selectedChannelIdFilter == ChannelResolver.SINGLE_VIDEO_CHANNEL_ID && singleVideos.isEmpty()) {
            selectedChannelIdFilter = null
        } else if (selectedChannelIdFilter != null &&
            selectedChannelIdFilter != ChannelResolver.SINGLE_VIDEO_CHANNEL_ID &&
            enabledChannels.none { it.channelId == selectedChannelIdFilter }
        ) {
            selectedChannelIdFilter = null
        }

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

        if (singleVideos.isNotEmpty()) {
            val singleChip = Chip(this).apply {
                text = "単体動画"
                isCheckable = true
                isChecked = selectedChannelIdFilter == ChannelResolver.SINGLE_VIDEO_CHANNEL_ID
                setOnClickListener {
                    selectedChannelIdFilter = ChannelResolver.SINGLE_VIDEO_CHANNEL_ID
                    renderFeedList()
                }
            }
            b.chipGroupChannelFilter.addView(singleChip)
        }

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
        val singleVideoIds = prefs.videoCacheRepository.loadSingleVideos().map { it.videoId }.toSet()
        val watched = prefs.videoCacheRepository.getWatchedVideoIds()
        val progressMap = prefs.videoCacheRepository.getAllVideoProgress()
        val q = feedQuery.trim().lowercase()

        val filtered = allCachedVideos.filter { v ->
            val allowedSource = v.channelId in enabledIds || v.channelId == ChannelResolver.SINGLE_VIDEO_CHANNEL_ID
            val matchesChannel = when (selectedChannelIdFilter) {
                null -> true
                ChannelResolver.SINGLE_VIDEO_CHANNEL_ID ->
                    v.channelId == ChannelResolver.SINGLE_VIDEO_CHANNEL_ID || v.videoId in singleVideoIds
                else -> v.channelId == selectedChannelIdFilter
            }
            allowedSource &&
                matchesChannel &&
                (!settings.excludeShorts || !v.isShortCandidate) &&
                (!onlyUnwatched || (v.videoId !in watched)) &&
                durationFilter.matches(v.durationText) &&
                (q.isEmpty() || v.title.lowercase().contains(q) || v.channelName.lowercase().contains(q))
        }
        val sorted = FeedOrganizer.applySort(filtered, currentSortOrder, manualOrderIds)

        if (channels.isEmpty() && allCachedVideos.isEmpty()) {
            if (feedAdapter.isSelectionMode()) feedAdapter.setSelectionMode(false)
            b.emptyFeedState.visibility = View.VISIBLE
            b.rvFeed.visibility = View.GONE
            b.tvEmptyFeedTitle.text = "動画・チャンネル未登録"
            b.btnEmptyAddChannel.visibility = View.VISIBLE
            b.btnClearFeedFilters.visibility = View.GONE
        } else if (sorted.isEmpty()) {
            if (feedAdapter.isSelectionMode()) feedAdapter.setSelectionMode(false)
            b.emptyFeedState.visibility = View.VISIBLE
            b.rvFeed.visibility = View.GONE
            b.tvEmptyFeedTitle.text = "該当動画なし"
            b.btnEmptyAddChannel.visibility = View.GONE
            val hasActiveFilters = q.isNotEmpty() || onlyUnwatched || durationFilter.isActive || selectedChannelIdFilter != null
            b.btnClearFeedFilters.visibility = if (hasActiveFilters) View.VISIBLE else View.GONE
        } else {
            b.emptyFeedState.visibility = View.GONE
            b.rvFeed.visibility = View.VISIBLE
            feedAdapter.submit(
                videos = sorted,
                watched = watched,
                progressMap = progressMap,
                grayscale = settings.grayscaleThumbnails,
                hideThumbnails = settings.hideThumbnailsCompletely
            )
        }
    }

    private fun renderChannelsTab() {
        val list = prefs.channelRepository.loadAll()
        b.tvChannelCountTitle.text = "チャンネル (${list.size})"
        b.tvChannelEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        b.rvChannels.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        channelAdapter.submit(list)
    }

    private fun renderMemosTab() {
        val items = prefs.memoRepository.search(memoSearchQuery)
        b.tvMemoTabTitle.text = "メモ一覧 (${items.size})"
        b.tvMemoEmptyTab.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        b.rvMemosTab.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        memoAdapter.submit(items)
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
                prefs.videoCacheRepository.saveCachedVideos(summary.videos + allCachedVideos, enabledIds)
                allCachedVideos = prefs.videoCacheRepository.loadCachedVideos(enabledIds)
            }
            b.swipeRefreshFeed.isRefreshing = false
            renderFeedList()
        }
    }

    private fun startFetchAllVideosForChannel(channel: RegisteredChannel, initialRssVideos: List<FeedVideo>) {
        fullFetchJob?.cancel()
        b.channelFetchBanner.visibility = View.VISIBLE
        b.tvChannelFetchStatus.text = "${channel.name} 取得中..."
        applyBarVisibilityAndInsets()

        val rssTsMap = initialRssVideos.associate { it.videoId to it.publishedEpochMs }
        fullFetchJob = lifecycleScope.launch {
            try {
                val fetched = ChannelAllVideosFetcher.fetchAllForChannel(
                    channelId = channel.channelId,
                    channelName = channel.name,
                    rssTimestampsByVideoId = rssTsMap,
                    onPageLoaded = { partial, _, hasMore ->
                        withContext(Dispatchers.Main) {
                            val enabledIds = prefs.channelRepository.enabledChannelIds()
                            val others = allCachedVideos.filterNot { it.channelId == channel.channelId }
                            prefs.videoCacheRepository.saveCachedVideos(partial + initialRssVideos + others, enabledIds)
                            allCachedVideos = prefs.videoCacheRepository.loadCachedVideos(enabledIds)
                            b.tvChannelFetchStatus.text = if (hasMore) "${channel.name} ${partial.size}件..." else "${channel.name} ${partial.size}件"
                            renderFeedList()
                        }
                    }
                )
                b.channelFetchBanner.visibility = View.GONE
                applyBarVisibilityAndInsets()
                Toast.makeText(this@MainActivity, "${channel.name} (${fetched.size}件)", Toast.LENGTH_SHORT).show()
            } catch (_: CancellationException) {
                b.channelFetchBanner.visibility = View.GONE
                applyBarVisibilityAndInsets()
            } catch (e: Exception) {
                b.channelFetchBanner.visibility = View.GONE
                applyBarVisibilityAndInsets()
                Toast.makeText(this@MainActivity, "取得エラー: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun promptAndDownloadVideos(targets: List<FeedVideo>) {
        if (targets.isEmpty() || downloadJob?.isActive == true) return
        val qualities = Mp4Quality.entries.toTypedArray()
        val labels = qualities.map { it.label }.toTypedArray()
        var chosenIdx = 1

        AlertDialog.Builder(this)
            .setTitle("MP4保存 (${targets.size}件)")
            .setSingleChoiceItems(labels, chosenIdx) { _, which -> chosenIdx = which }
            .setPositiveButton("開始") { _, _ -> startBatchMp4Download(targets, qualities[chosenIdx]) }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    private fun startBatchMp4Download(targets: List<FeedVideo>, quality: Mp4Quality) {
        b.downloadProgressBanner.visibility = View.VISIBLE
        applyBarVisibilityAndInsets()
        b.pbBatchDownload.progress = 0
        feedAdapter.setSelectionMode(false)

        downloadJob = lifecycleScope.launch {
            var ok = 0
            var fail = 0
            try {
                targets.forEachIndexed { idx, video ->
                    val num = idx + 1
                    b.tvDownloadStatus.text = "($num/${targets.size}) ${video.title}"
                    b.pbBatchDownload.progress = 0
                    try {
                        Mp4Downloader.downloadVideoAsMp4(
                            context = this@MainActivity,
                            videoId = video.videoId,
                            title = video.title,
                            channelName = video.channelName.ifBlank { "Channel" },
                            appFolderName = "ドパガキブロッキングチューブ",
                            quality = quality
                        ) { pct, _ ->
                            runOnUiThread {
                                b.pbBatchDownload.progress = pct
                                b.tvDownloadStatus.text = "($num/${targets.size}) ${pct}% ${video.title}"
                            }
                        }
                        ok++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        fail++
                    }
                }
                Toast.makeText(
                    this@MainActivity,
                    if (fail == 0) "MP4保存完了 (${ok}件)" else "保存 ${ok}件 / 失敗 ${fail}件",
                    Toast.LENGTH_SHORT
                ).show()
            } catch (_: CancellationException) {
                Toast.makeText(this@MainActivity, "中止 (保存済 ${ok}件)", Toast.LENGTH_SHORT).show()
            } finally {
                b.downloadProgressBanner.visibility = View.GONE
                applyBarVisibilityAndInsets()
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
            .setTitle("動画・チャンネル登録")
            .setView(db.root)
            .setPositiveButton("登録", null)
            .setNegativeButton("キャンセル", null)
            .create()

        dialog.setOnShowListener {
            val positiveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            positiveBtn.setOnClickListener {
                val raw = db.etChannelInput.text?.toString()?.trim().orEmpty()
                if (raw.isEmpty()) return@setOnClickListener
                db.etChannelInput.text?.clear()
                if (ChannelResolver.extractVideoId(raw) != null) {
                    dialog.dismiss()
                    resolveAndAddChannelFromUrl(raw)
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
                        prefs.videoCacheRepository.saveCachedVideos(resolved.initialVideos + allCachedVideos, enabledIds)
                        reloadAllLocalData()
                        dialog.dismiss()
                        b.bottomNav.selectedItemId = R.id.nav_feed
                        startFetchAllVideosForChannel(resolved.channel, resolved.initialVideos)
                    } catch (e: Exception) {
                        positiveBtn.isEnabled = true
                        db.pbResolvingChannel.visibility = View.GONE
                        db.tvChannelError.visibility = View.VISIBLE
                        db.tvChannelError.text = e.message ?: "取得失敗"
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showChannelJsonBackupDialog() {
        val options = arrayOf("JSONコピー", "JSONインポート")
        AlertDialog.Builder(this)
            .setTitle("JSON")
            .setItems(options) { _, which ->
                if (which == 0) {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Channels", prefs.channelRepository.exportJson()))
                    Toast.makeText(this, "コピーしました", Toast.LENGTH_SHORT).show()
                } else {
                    val input = EditText(this).apply { minLines = 4 }
                    AlertDialog.Builder(this)
                        .setTitle("JSONインポート")
                        .setView(input)
                        .setPositiveButton("取込") { _, _ ->
                            try {
                                val count = prefs.channelRepository.importJson(input.text.toString())
                                reloadAllLocalData()
                                refreshFeedFromNetwork(silentIfCached = false)
                                Toast.makeText(this, "${count}件取込", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(this, "エラー: ${e.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton("キャンセル", null)
                        .show()
                }
            }
            .show()
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(view.windowToken, 0)
    }

    override fun onDestroy() {
        val wasGateOpen = TodoGateDialog.dismissForActivityDestroy(this)
        if (wasGateOpen && isChangingConfigurations) {
            DopagakiApp.requestTodoGateRecheck()
        }
        resolveJob?.cancel()
        fullFetchJob?.cancel()
        downloadJob?.cancel()
        super.onDestroy()
    }
}
