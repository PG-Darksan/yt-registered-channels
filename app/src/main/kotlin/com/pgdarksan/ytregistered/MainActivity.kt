package com.pgdarksan.ytregistered

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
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
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.snackbar.Snackbar
import com.pgdarksan.ytregistered.data.AntiDopamineSettings
import com.pgdarksan.ytregistered.data.AppPrefs
import com.pgdarksan.ytregistered.data.FeedVideo
import com.pgdarksan.ytregistered.data.MemoItem
import com.pgdarksan.ytregistered.data.Mp4Quality
import com.pgdarksan.ytregistered.data.RegisteredChannel
import com.pgdarksan.ytregistered.databinding.ActivityMainBinding
import com.pgdarksan.ytregistered.databinding.DialogAddChannelBinding
import com.pgdarksan.ytregistered.databinding.DialogDurationFilterBinding
import com.pgdarksan.ytregistered.databinding.SheetChannelManagerBinding
import com.pgdarksan.ytregistered.logic.DurationFilter
import com.pgdarksan.ytregistered.logic.FeedOrganizer
import com.pgdarksan.ytregistered.logic.FeedSortOrder
import com.pgdarksan.ytregistered.logic.PickedVideo
import com.pgdarksan.ytregistered.logic.TimeFormatter
import com.pgdarksan.ytregistered.network.ChannelAllVideosFetcher
import com.pgdarksan.ytregistered.network.ChannelResolver
import com.pgdarksan.ytregistered.network.FeedFetcher
import com.pgdarksan.ytregistered.network.Mp4Downloader
import com.pgdarksan.ytregistered.ui.ChannelAdapter
import com.pgdarksan.ytregistered.ui.FeedAdapter
import com.pgdarksan.ytregistered.ui.MemoAdapter
import com.pgdarksan.ytregistered.ui.MemoEditorBottomSheet
import com.pgdarksan.ytregistered.ui.MemoGateDialog
import com.pgdarksan.ytregistered.ui.MemoListInput
import com.pgdarksan.ytregistered.ui.VoiceInputManager
import com.pgdarksan.ytregistered.ui.YouTubePickerController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: AppPrefs
    private lateinit var voiceInputManager: VoiceInputManager
    private var settings = AntiDopamineSettings()
    private var isSyncingGuardUi = false

    private lateinit var feedAdapter: FeedAdapter
    private lateinit var feedTouchHelper: ItemTouchHelper
    private lateinit var memoAdapter: MemoAdapter
    private lateinit var youtubePicker: YouTubePickerController

    private val youtubeBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = youtubePicker.goBack()
    }

    private var allCachedVideos: List<FeedVideo> = emptyList()
    private var isFeedRefreshing: Boolean = false
    private var selectedChannelIdFilter: String? = null
    private var feedQuery: String = ""
    private var onlyUnwatched: Boolean = false
    private var durationFilter: DurationFilter = DurationFilter()
    private var currentSortOrder: FeedSortOrder = FeedSortOrder.NEWEST_FIRST
    private var manualOrderIds: MutableList<String> = mutableListOf()
    private var memoSearchQuery: String = ""

    private var currentTabId: Int = R.id.nav_feed
    private var isImeVisible: Boolean = false
    private var isMemoWriteMode: Boolean = true
    private var editingMemoItem: MemoItem? = null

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

        voiceInputManager = VoiceInputManager(this)
        setupYouTubePicker(savedInstanceState)

        applyNotchInsets()

        prefs = AppPrefs(this)
        settings = prefs.loadAntiDopamineSettings()
        currentSortOrder = prefs.loadFeedSortOrder()
        manualOrderIds = prefs.videoCacheRepository.getManualOrderIds().toMutableList()

        setupFeedTab()
        setupMemosTab()
        setupGuardTab()
        setupBottomNav()
        setupHeaderAndFooterActions()

        // 登録チャンネルの動画を取得し終えるまでは「動画なし」と判断せず、YouTube を開かない。
        isFeedRefreshing = prefs.channelRepository.loadAll().isNotEmpty()
        reloadAllLocalData()
        if (isFeedRefreshing) {
            refreshFeedFromNetwork(silentIfCached = true)
        }

        handleIncomingShareIntent(intent)
    }

    private fun setupYouTubePicker(savedInstanceState: Bundle?) {
        youtubePicker = YouTubePickerController(
            b = b.youtubePicker,
            onAddPicked = { picked -> addPickedVideos(picked) },
            onRetry = { refreshFeedFromNetwork(silentIfCached = false) },
            onHistoryChanged = { updateYouTubeBackCallback() }
        )
        savedInstanceState?.let { youtubePicker.restoreState(it) }
        onBackPressedDispatcher.addCallback(this, youtubeBackCallback)
    }

    private fun updateYouTubeBackCallback() {
        youtubeBackCallback.isEnabled = currentTabId == R.id.nav_feed && youtubePicker.canGoBack()
    }

    private fun applyNotchInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(b.rootContainer) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            isImeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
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
        val isMemosTab = currentTabId == R.id.nav_memos
        val isFeedTab = currentTabId == R.id.nav_feed
        // YouTube の検索欄に入力している間は、検索候補が見えるように上下のバーを隠す。
        val isTypingInYouTube = isFeedTab && isImeVisible && youtubePicker.hasWebFocus()
        val hideHeaderForTab = isMemosTab || isTypingInYouTube
        val hideFooterForIme = (isMemosTab && isImeVisible) || isTypingInYouTube

        b.tvQuickUrlLabel.visibility = if (isFeedTab) View.VISIBLE else View.GONE
        b.quickUrlRow.visibility = if (isFeedTab) View.VISIBLE else View.GONE
        b.headerBar.visibility = if (hideHeaderForTab || isHeaderCollapsed) View.GONE else View.VISIBLE
        b.btnExpandHeader.visibility = if (!hideHeaderForTab && isHeaderCollapsed) View.VISIBLE else View.GONE
        b.bottomNavContainer.visibility = if (hideFooterForIme || isFooterCollapsed) View.GONE else View.VISIBLE
        b.btnExpandFooter.visibility = if (!hideFooterForIme && isFooterCollapsed) View.VISIBLE else View.GONE

        b.headerBar.setPadding(
            dp(12) + lastLeftInset,
            dp(8) + lastTopInset,
            dp(12) + lastRightInset,
            0
        )

        val fetchVisible = b.channelFetchBanner.visibility == View.VISIBLE
        val dlVisible = b.downloadProgressBanner.visibility == View.VISIBLE
        var remainingTop = if (hideHeaderForTab || isHeaderCollapsed) lastTopInset else 0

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

        val contentBottom = if (hideFooterForIme || isFooterCollapsed) lastBottomInset else 0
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
        updateMemoFrequencySettingUi()
        updateChannelManagerButtonUi()
        updateDismissedRestoreButton()
        renderFeedList()
        renderMemosTab()
        if (DopagakiApp.consumePendingMemoGateCheck() && prefs.memoRepository.shouldShowGate()) {
            MemoGateDialog.show(
                activity = this,
                repo = prefs.memoRepository,
                isGateMode = true,
                voiceInputManager = voiceInputManager,
                onChanged = { renderMemosTab() },
                onFrequencyChanged = { updateMemoFrequencySettingUi() }
            )
        }
    }

    override fun onPause() {
        voiceInputManager.onActivityPause()
        youtubePicker.pause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        youtubePicker.saveState(outState)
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

        b.btnQuickMemoTop.setOnClickListener {
            MemoEditorBottomSheet.show(
                context = this,
                existing = null,
                voiceInputManager = voiceInputManager
            ) { saved ->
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

    private fun addPickedVideos(picked: List<PickedVideo>) {
        if (picked.isEmpty()) return
        resolveJob?.cancel()
        youtubePicker.setAdding(true)
        b.channelFetchBanner.visibility = View.VISIBLE
        applyBarVisibilityAndInsets()

        resolveJob = lifecycleScope.launch {
            var addedCount = 0
            try {
                picked.forEachIndexed { idx, item ->
                    b.tvChannelFetchStatus.text = "動画を追加中 (${idx + 1}/${picked.size})..."
                    val video = ChannelResolver.resolveSingleVideo(item.videoId)
                    // タイトルを取得できないと動画IDが入るので、YouTube の画面に出ていたタイトルで補う。
                    val hasTitle = video.title != item.videoId || item.title.isBlank()
                    prefs.videoCacheRepository.upsertSingleVideo(if (hasTitle) video else video.copy(title = item.title))
                    addedCount++
                }
            } finally {
                if (!isDestroyed) {
                    youtubePicker.setAdding(false)
                    if (resolveJob == coroutineContext[Job]) {
                        b.channelFetchBanner.visibility = View.GONE
                        applyBarVisibilityAndInsets()
                    }
                    if (addedCount > 0) {
                        resetFeedFilters()
                        reloadAllLocalData()
                        Toast.makeText(this@MainActivity, "${addedCount}件の動画を追加しました", Toast.LENGTH_SHORT).show()
                    }
                }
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
            if (currentTabId != item.itemId) {
                voiceInputManager.cancel()
                currentFocus?.let { hideKeyboard(it) }
                youtubePicker.pause()
            }
            currentTabId = item.itemId
            b.pageFeed.visibility = if (item.itemId == R.id.nav_feed) View.VISIBLE else View.GONE
            b.pageMemos.visibility = if (item.itemId == R.id.nav_memos) View.VISIBLE else View.GONE
            b.pageGuard.visibility = if (item.itemId == R.id.nav_guard) View.VISIBLE else View.GONE
            applyBarVisibilityAndInsets()
            updateYouTubeBackCallback()
            when (item.itemId) {
                R.id.nav_feed -> renderFeedList()
                R.id.nav_memos -> {
                    renderMemosTab()
                    syncMemoTabModeUi()
                }
                R.id.nav_guard -> {
                    syncLockUntilVideoEndsUi()
                    updateMemoFrequencySettingUi()
                    updateChannelManagerButtonUi()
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
                MemoEditorBottomSheet.show(
                    context = this,
                    existing = null,
                    voiceInputManager = voiceInputManager
                ) { saved ->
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
            resetFeedFilters()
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

    private fun resetFeedFilters() {
        b.etFeedSearch.text?.clear()
        b.chipUnwatchedOnly.isChecked = false
        durationFilter = DurationFilter()
        updateDurationChipUi()
        selectedChannelIdFilter = null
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

    private fun showChannelManagerSheet() {
        val dialog = BottomSheetDialog(this)
        val sb = SheetChannelManagerBinding.inflate(LayoutInflater.from(this))
        dialog.setContentView(sb.root)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true

        lateinit var adapter: ChannelAdapter

        fun refreshSheet() {
            val list = prefs.channelRepository.loadAll()
            sb.tvSheetChannelTitle.text = "登録チャンネル (${list.size})"
            sb.tvSheetChannelEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            sb.rvSheetChannels.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
            adapter.submit(list)
            updateChannelManagerButtonUi()
        }

        adapter = ChannelAdapter(
            onFetchAllVideos = { ch ->
                dialog.dismiss()
                startFetchAllVideosForChannel(ch, emptyList())
                b.bottomNav.selectedItemId = R.id.nav_feed
            },
            onToggleEnabled = { ch, enabled ->
                prefs.channelRepository.setEnabled(ch.channelId, enabled)
                reloadAllLocalData()
                refreshSheet()
                if (enabled) refreshFeedFromNetwork(silentIfCached = true)
            },
            onDelete = { ch ->
                AlertDialog.Builder(this)
                    .setTitle(ch.name)
                    .setPositiveButton("削除") { _, _ ->
                        prefs.channelRepository.delete(ch.channelId)
                        if (selectedChannelIdFilter == ch.channelId) selectedChannelIdFilter = null
                        reloadAllLocalData()
                        refreshSheet()
                    }
                    .setNegativeButton("キャンセル", null)
                    .show()
            }
        )
        sb.rvSheetChannels.layoutManager = LinearLayoutManager(this)
        sb.rvSheetChannels.adapter = adapter

        sb.btnSheetAddChannel.setOnClickListener {
            dialog.dismiss()
            showAddChannelDialog()
        }
        sb.btnSheetBackupChannels.setOnClickListener {
            showChannelJsonBackupDialog { refreshSheet() }
        }

        refreshSheet()
        dialog.show()
    }

    private fun updateChannelManagerButtonUi() {
        val count = prefs.channelRepository.loadAll().size
        b.btnManageChannelsSetting.text = "登録チャンネル管理 (${count}件)"
    }

    private fun setupMemosTab() {
        memoAdapter = MemoAdapter(
            onToggleDone = { memo ->
                prefs.memoRepository.toggleDone(memo.id)
                renderMemosTab()
            },
            onCopy = { memo ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Memo", memo.body))
                Toast.makeText(this, "コピーしました", Toast.LENGTH_SHORT).show()
            },
            onEdit = { memo ->
                openMemoInInlineEditor(memo)
            },
            onDelete = { memo ->
                prefs.memoRepository.delete(memo.id)
                if (editingMemoItem?.id == memo.id) {
                    resetInlineMemoEditor()
                }
                renderMemosTab()
            }
        )
        b.rvMemosTab.layoutManager = LinearLayoutManager(this)
        b.rvMemosTab.adapter = memoAdapter

        b.btnMemoModeWrite.setOnClickListener {
            isMemoWriteMode = true
            syncMemoTabModeUi()
        }
        b.btnMemoModeList.setOnClickListener {
            voiceInputManager.cancelForTarget(b.etInlineMemoBody)
            hideKeyboard(b.etInlineMemoBody)
            isMemoWriteMode = false
            syncMemoTabModeUi()
            renderMemosTab()
        }
        b.btnNewMemoTab.setOnClickListener { startNewInlineMemo() }
        MemoListInput.attach(b.etInlineMemoBody, b.btnInlineMemoSection, b.btnInlineMemoBullet)

        VoiceInputManager.applyButtonState(b.btnInlineMemoVoice, listening = false)
        b.btnInlineMemoVoice.setOnClickListener {
            voiceInputManager.toggle(
                target = b.etInlineMemoBody,
                multiline = true,
                allowExternalFallback = true
            ) { listening, statusText ->
                VoiceInputManager.applyButtonState(b.btnInlineMemoVoice, listening)
                if (!statusText.isNullOrBlank()) {
                    b.tvInlineVoiceStatus.visibility = View.VISIBLE
                    b.tvInlineVoiceStatus.text = statusText
                } else {
                    b.tvInlineVoiceStatus.visibility = View.GONE
                }
            }
        }

        b.etInlineMemoBody.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                syncInlineMemoActionsUi()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        b.btnInlineMemoReset.setOnClickListener {
            voiceInputManager.cancelForTarget(b.etInlineMemoBody)
            if (editingMemoItem != null) startNewInlineMemo() else resetInlineMemoEditor()
        }

        b.btnInlineMemoSave.setOnClickListener {
            voiceInputManager.cancelForTarget(b.etInlineMemoBody)
            val body = b.etInlineMemoBody.text?.toString()?.trim().orEmpty()
            if (body.isEmpty()) {
                Toast.makeText(this, "内容が空です", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val isUpdate = editingMemoItem != null
            storeInlineMemo(body)
            resetInlineMemoEditor()
            renderMemosTab()
            Toast.makeText(this, if (isUpdate) "更新しました" else "保存しました", Toast.LENGTH_SHORT).show()
        }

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
        b.btnClearCompletedMemosTab.setOnClickListener {
            prefs.memoRepository.clearCompleted()
            renderMemosTab()
        }

        syncMemoTabModeUi()
    }

    private fun storeInlineMemo(body: String) {
        val editing = editingMemoItem
        // 編集中に一覧で付けた完了チェックを戻さないよう、保存済みの最新の状態に上書きする。
        val base = editing?.let { e -> prefs.memoRepository.loadAll().firstOrNull { it.id == e.id } ?: e }
        prefs.memoRepository.upsert((base ?: MemoItem(body = body)).copy(body = body))
    }

    /** Saves unsaved text before the editor is reused for another memo, so it is never discarded. */
    private fun saveInlineDraft() {
        voiceInputManager.cancelForTarget(b.etInlineMemoBody)
        val body = b.etInlineMemoBody.text?.toString()?.trim().orEmpty()
        if (body.isEmpty() || body == editingMemoItem?.body?.trim()) return
        storeInlineMemo(body)
        Toast.makeText(this, "書きかけのメモを一覧に保存しました", Toast.LENGTH_SHORT).show()
    }

    private fun startNewInlineMemo() {
        saveInlineDraft()
        resetInlineMemoEditor()
        isMemoWriteMode = true
        syncMemoTabModeUi()
        renderMemosTab()
        b.etInlineMemoBody.requestFocus()
    }

    private fun openMemoInInlineEditor(memo: MemoItem) {
        val draft = b.etInlineMemoBody.text?.toString()?.trim().orEmpty()
        val isSameMemoWithDraft = editingMemoItem?.id == memo.id && draft != editingMemoItem?.body?.trim()
        if (!isSameMemoWithDraft) {
            saveInlineDraft()
            editingMemoItem = memo
            b.etInlineMemoBody.setText(memo.body)
            b.etInlineMemoBody.setSelection(b.etInlineMemoBody.text?.length ?: 0)
            renderMemosTab()
        }
        isMemoWriteMode = true
        syncMemoTabModeUi()
        b.etInlineMemoBody.requestFocus()
    }

    private fun resetInlineMemoEditor() {
        editingMemoItem = null
        b.etInlineMemoBody.text?.clear()
        syncInlineMemoActionsUi()
    }

    private fun syncMemoTabModeUi() {
        styleMemoModeButton(b.btnMemoModeWrite, isMemoWriteMode)
        styleMemoModeButton(b.btnMemoModeList, !isMemoWriteMode)
        b.memoWriteContainer.visibility = if (isMemoWriteMode) View.VISIBLE else View.GONE
        b.memoListContainer.visibility = if (isMemoWriteMode) View.GONE else View.VISIBLE
        b.btnNewMemoTab.visibility = if (isMemoWriteMode) View.GONE else View.VISIBLE
        syncInlineMemoActionsUi()
    }

    private fun syncInlineMemoActionsUi() {
        if (!isMemoWriteMode) {
            b.btnInlineMemoVoice.visibility = View.GONE
            b.btnInlineMemoReset.visibility = View.GONE
            b.btnInlineMemoSave.visibility = View.GONE
            return
        }
        val isEditing = editingMemoItem != null
        val hasText = !b.etInlineMemoBody.text.isNullOrEmpty()
        b.tvEditingMemoBanner.visibility = if (isEditing) View.VISIBLE else View.GONE
        b.btnInlineMemoVoice.visibility = View.VISIBLE
        b.btnInlineMemoSave.visibility = View.VISIBLE
        b.btnInlineMemoSave.text = if (isEditing) "更新" else "保存"
        b.btnInlineMemoReset.visibility = if (isEditing || hasText) View.VISIBLE else View.GONE
        b.btnInlineMemoReset.text = if (isEditing) "新規" else "クリア"
    }

    private fun styleMemoModeButton(button: MaterialButton, active: Boolean) {
        if (active) {
            button.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.accent_primary))
            button.setTextColor(ContextCompat.getColor(this, R.color.text_on_accent))
            button.strokeWidth = 0
        } else {
            button.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            button.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            button.strokeColor = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.border_subtle))
            button.strokeWidth = dp(1)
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

        b.swExcludeShorts.setOnCheckedChangeListener { _, checked ->
            if (!isSyncingGuardUi) updateSettings(settings.copy(excludeShorts = checked))
        }
        b.swGrayscalePlayer.setOnCheckedChangeListener { _, checked ->
            if (!isSyncingGuardUi) updateSettings(settings.copy(grayscalePlayerScreen = checked))
        }
        b.swApplyRateToAds.setOnCheckedChangeListener { _, checked ->
            if (!isSyncingGuardUi) updateSettings(settings.copy(applyRateToAds = checked))
        }
        b.swAutoSkipAd.setOnCheckedChangeListener { _, checked ->
            if (!isSyncingGuardUi) updateSettings(settings.copy(autoClickAdSkip = checked))
        }
        b.swLockUntilVideoEnds.setOnCheckedChangeListener { _, checked ->
            if (isSyncingGuardUi) return@setOnCheckedChangeListener
            updateSettings(settings.copy(lockUntilVideoEnds = checked))
            syncLockUntilVideoEndsUi()
            if (checked) {
                showVideoLockSetupGuideDialog()
            }
        }

        b.btnOpenAppPinningSettings.setOnClickListener { openAppPinningSettings() }
        b.btnOpenOverlayPermission.setOnClickListener { openOverlayPermissionSettings() }

        b.btnMemoGateFrequencySetting.setOnClickListener {
            MemoGateDialog.showFrequencyPicker(this, prefs.memoRepository) {
                updateMemoFrequencySettingUi()
            }
        }
        b.btnOpenMemoGateSetting.setOnClickListener {
            MemoGateDialog.show(
                activity = this,
                repo = prefs.memoRepository,
                isGateMode = false,
                voiceInputManager = voiceInputManager,
                onChanged = { renderMemosTab() },
                onFrequencyChanged = { updateMemoFrequencySettingUi() }
            )
        }
        updateMemoFrequencySettingUi()

        b.btnManageChannelsSetting.setOnClickListener { showChannelManagerSheet() }
        updateChannelManagerButtonUi()

        b.btnRestoreDismissedVideos.setOnClickListener {
            prefs.videoCacheRepository.clearDismissedVideoIds()
            reloadAllLocalData()
            refreshFeedFromNetwork(silentIfCached = false)
            Toast.makeText(this, "削除した動画を再表示しました", Toast.LENGTH_SHORT).show()
        }
        updateDismissedRestoreButton()
    }

    private fun openAppPinningSettings() {
        Toast.makeText(this, "「アプリの固定（画面の固定）」をONにしてください", Toast.LENGTH_LONG).show()
        try {
            startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    private fun openOverlayPermissionSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "設定画面を開けませんでした", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showVideoLockSetupGuideDialog() {
        val hasOverlay = Settings.canDrawOverlays(this)
        val overlayNote = if (hasOverlay) {
            "・自動復帰権限（他アプリの上に表示）: 許可済"
        } else {
            "・任意:「自動復帰」を許可すると、画面固定がOFFのときでもホーム移動後に自動で動画へ戻ります"
        }
        val builder = AlertDialog.Builder(this)
            .setTitle("動画終了までアプリ外ロック")
            .setMessage(
                "・動画再生中は「戻る」操作がブロックされ、動画が終わると自動解除されます\n" +
                    "・ホーム画面や他アプリへの切替もブロックするには、Android設定で「アプリの固定（画面固定）」をONにしてください\n" +
                    "$overlayNote\n" +
                    "・緊急時（ライブ配信や読込エラー等）は、再生画面左上の🔒を長押し（5秒）で解除できます"
            )
            .setPositiveButton("OK", null)
            .setNeutralButton("画面固定の設定") { _, _ -> openAppPinningSettings() }
        if (!hasOverlay) {
            builder.setNegativeButton("自動復帰を許可") { _, _ -> openOverlayPermissionSettings() }
        }
        builder.show()
    }

    private fun syncLockUntilVideoEndsUi() {
        b.lockUntilVideoEndsSetupContainer.visibility = if (settings.lockUntilVideoEnds) View.VISIBLE else View.GONE
        val hasOverlay = Settings.canDrawOverlays(this)
        b.btnOpenOverlayPermission.text = if (hasOverlay) "自動復帰: 許可済" else "自動復帰: 未許可"
    }

    private fun updateMemoFrequencySettingUi() {
        b.btnMemoGateFrequencySetting.text = prefs.memoRepository.loadFrequency().label
    }

    private fun syncGuardSettingsUi() {
        isSyncingGuardUi = true
        try {
            syncGuardSpeedSlider()
            if (b.swExcludeShorts.isChecked != settings.excludeShorts) b.swExcludeShorts.isChecked = settings.excludeShorts
            if (b.swGrayscalePlayer.isChecked != settings.grayscalePlayerScreen) b.swGrayscalePlayer.isChecked = settings.grayscalePlayerScreen
            if (b.swApplyRateToAds.isChecked != settings.applyRateToAds) b.swApplyRateToAds.isChecked = settings.applyRateToAds
            if (b.swAutoSkipAd.isChecked != settings.autoClickAdSkip) b.swAutoSkipAd.isChecked = settings.autoClickAdSkip
            if (b.swLockUntilVideoEnds.isChecked != settings.lockUntilVideoEnds) b.swLockUntilVideoEnds.isChecked = settings.lockUntilVideoEnds
            syncLockUntilVideoEndsUi()
        } finally {
            isSyncingGuardUi = false
        }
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
        updateChannelManagerButtonUi()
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

        // 絞り込む動画がないうちは、URL欄と見間違えないように絞り込み欄を出さない。
        val filterVisibility = if (allCachedVideos.isEmpty()) View.GONE else View.VISIBLE
        b.feedFilterRow.visibility = filterVisibility
        b.feedChipRow.visibility = filterVisibility

        if (allCachedVideos.isEmpty()) {
            renderFeedWithoutVideos()
            return
        }
        youtubePicker.release()
        updateYouTubeBackCallback()
        b.swipeRefreshFeed.visibility = View.VISIBLE

        if (sorted.isEmpty()) {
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
                progressMap = progressMap
            )
        }
    }

    /** With no video embedded, the feed tab becomes a YouTube screen to pick videos from. */
    private fun renderFeedWithoutVideos() {
        if (feedAdapter.isSelectionMode()) feedAdapter.setSelectionMode(false)
        b.rvFeed.visibility = View.GONE
        b.emptyFeedState.visibility = View.VISIBLE
        b.btnClearFeedFilters.visibility = View.GONE
        if (isFeedRefreshing) {
            youtubePicker.hide()
            b.tvEmptyFeedTitle.text = "動画を取得中..."
            b.btnEmptyAddChannel.visibility = View.GONE
        } else if (currentTabId == R.id.nav_feed && !youtubePicker.show(hideShorts = settings.excludeShorts)) {
            b.tvEmptyFeedTitle.text = "YouTubeを開けませんでした"
            b.btnEmptyAddChannel.visibility = View.VISIBLE
        }
        b.swipeRefreshFeed.visibility = if (youtubePicker.isShowing) View.GONE else View.VISIBLE
        updateYouTubeBackCallback()
    }

    private fun renderMemosTab() {
        val all = prefs.memoRepository.loadAll()
        val remaining = all.count { !it.done }
        val completed = all.count { it.done }
        val items = prefs.memoRepository.search(memoSearchQuery)
        b.btnMemoModeList.text = "一覧 (${all.size})"
        b.tvMemoTabSummary.text = "未完了 ${remaining} 件 / 完了 ${completed} 件"
        b.btnClearCompletedMemosTab.visibility = if (completed > 0) View.VISIBLE else View.GONE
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
        isFeedRefreshing = true
        if (allCachedVideos.isEmpty()) renderFeedList()
        b.swipeRefreshFeed.isRefreshing = true
        lifecycleScope.launch {
            val summary = FeedFetcher.fetchAll(channels)
            val enabledIds = channels.filter { it.enabled }.map { it.channelId }.toSet()
            if (summary.videos.isNotEmpty() || !silentIfCached) {
                prefs.videoCacheRepository.saveCachedVideos(summary.videos + allCachedVideos, enabledIds)
                allCachedVideos = prefs.videoCacheRepository.loadCachedVideos(enabledIds)
            }
            b.swipeRefreshFeed.isRefreshing = false
            isFeedRefreshing = false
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

    private fun showChannelJsonBackupDialog(onImported: (() -> Unit)? = null) {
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
                                onImported?.invoke()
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
        val wasGateOpen = MemoGateDialog.dismissForActivityDestroy(this)
        if (wasGateOpen && isChangingConfigurations) {
            DopagakiApp.requestMemoGateRecheck()
        }
        voiceInputManager.onActivityDestroy()
        resolveJob?.cancel()
        fullFetchJob?.cancel()
        downloadJob?.cancel()
        youtubePicker.release()
        super.onDestroy()
    }
}
