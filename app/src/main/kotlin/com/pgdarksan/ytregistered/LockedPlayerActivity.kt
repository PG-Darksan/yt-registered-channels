package com.pgdarksan.ytregistered

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.pgdarksan.ytregistered.data.AntiDopamineSettings
import com.pgdarksan.ytregistered.data.AppPrefs
import com.pgdarksan.ytregistered.data.Mp4Quality
import com.pgdarksan.ytregistered.databinding.ActivityLockedPlayerBinding
import com.pgdarksan.ytregistered.logic.LockedPlayerScriptBuilder
import com.pgdarksan.ytregistered.logic.TimeFormatter
import com.pgdarksan.ytregistered.logic.VideoExitLockPolicy
import com.pgdarksan.ytregistered.logic.WhitelistGuard
import com.pgdarksan.ytregistered.network.Mp4Downloader
import com.pgdarksan.ytregistered.ui.MemoEditorBottomSheet
import com.pgdarksan.ytregistered.ui.MemoGateDialog
import com.pgdarksan.ytregistered.ui.MemoListBottomSheet
import com.pgdarksan.ytregistered.ui.VoiceInputManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject

class LockedPlayerActivity : AppCompatActivity() {

    private lateinit var b: ActivityLockedPlayerBinding
    private lateinit var prefs: AppPrefs
    private lateinit var settings: AntiDopamineSettings
    private lateinit var voiceInputManager: VoiceInputManager
    private lateinit var exitLockPolicy: VideoExitLockPolicy

    private var videoId = ""
    private var channelId = ""
    private var channelName = ""
    private var videoTitle = ""

    private var playbackRate = 1.5f
    private var isAdPlaying = false
    private var isPlaying = false
    private var wantsPlay = false
    private var currentTimeSec = 0
    private var durationSec = 0
    private var pendingResumeSec = -1
    private var abStartSec = -1
    private var abEndSec = -1
    private var downloadJob: Job? = null

    private var hasRequestedLockTaskThisSession = false
    private var suppressLeaveGuardOnce = false
    private var emergencyUnlockDialog: AlertDialog? = null
    private var emergencyCountdownTimer: CountDownTimer? = null

    private var isHeaderCollapsed = false
    private var isFooterCollapsed = false
    private var lastTopInset = 0
    private var lastBottomInset = 0
    private var lastLeftInset = 0
    private var lastRightInset = 0

    private var isActivityResumed = false
    private var isBackgroundPlayback = false
    private var isIdleSuspendScheduled = false

    private var customFullscreenView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val progressSaveRunnable = object : Runnable {
        override fun run() {
            if (isPlaying && !isAdPlaying && currentTimeSec >= 5) {
                prefs.videoCacheRepository.saveVideoProgress(videoId, currentTimeSec, durationSec)
            }
            mainHandler.postDelayed(this, 5000L)
        }
    }

    private val suspendIfLeftAppRunnable = Runnable {
        if (isBackgroundPlayback && isScreenOn()) suspendPlayback()
    }

    private val idleSuspendRunnable = Runnable { suspendPlayback() }

    private val playbackControls = object : PlaybackService.Controls {
        override fun onPlayRequested() {
            b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildPlayScript(), null)
        }

        override fun onPauseRequested() {
            b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildPauseAllScript(), null)
        }

        override fun onSeekRequested(positionSec: Int) {
            b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildSeekToScript(positionSec), null)
        }
    }

    private val requestLockTaskRunnable = Runnable {
        tryStartLockTaskIfNeeded(forceRetry = false)
    }

    private val bringBackToFrontRunnable = Runnable {
        if (isFinishing || isDestroyed) return@Runnable
        if (!exitLockPolicy.isLocked() || isInLockTaskMode()) return@Runnable
        if (!isScreenOn()) return@Runnable
        if (!Settings.canDrawOverlays(this)) return@Runnable
        try {
            val intent = Intent(applicationContext, LockedPlayerActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            }
            applicationContext.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        b = ActivityLockedPlayerBinding.inflate(layoutInflater)
        setContentView(b.root)

        voiceInputManager = VoiceInputManager(
            activity = this,
            onBeforeExternalActivity = { suppressLeaveGuardOnce = true }
        )

        applyNotchInsets()

        prefs = AppPrefs(this)
        settings = prefs.loadAntiDopamineSettings()
        playbackRate = TimeFormatter.clampRate(settings.defaultPlaybackRate)
        exitLockPolicy = VideoExitLockPolicy(isSettingEnabled = settings.lockUntilVideoEnds)

        videoId = intent.getStringExtra(EXTRA_VIDEO_ID).orEmpty()
        channelId = intent.getStringExtra(EXTRA_CHANNEL_ID).orEmpty()
        channelName = intent.getStringExtra(EXTRA_CHANNEL_NAME).orEmpty()
        videoTitle = intent.getStringExtra(EXTRA_VIDEO_TITLE).orEmpty()

        if (videoId.isBlank() ||
            (!prefs.channelRepository.isRegistered(channelId) && !prefs.videoCacheRepository.isSingleVideo(videoId))
        ) {
            finish()
            return
        }

        prefs.videoCacheRepository.markWatched(videoId)
        val savedProgress = prefs.videoCacheRepository.getVideoProgress(videoId)
        if (savedProgress != null && savedProgress.positionSec >= 5) {
            pendingResumeSec = savedProgress.positionSec
        }
        b.tvPlayerVideoTitle.text = videoTitle.ifBlank { videoId }

        setupWebView()
        setupControls()
        setupBackHandler()
        applyPlayerGrayscale()
        updateSpeedUi(syncBar = true)
        updateAbRepeatUi()
        updateExitLockUi()
        loadAuthorizedVideo()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Re-focus intents from the video exit guard carry no EXTRA_VIDEO_ID; keep current playback intact.
        val incomingVideoId = intent.getStringExtra(EXTRA_VIDEO_ID).orEmpty()
        if (incomingVideoId.isBlank() || incomingVideoId == videoId) {
            return
        }
        if (exitLockPolicy.isLocked()) {
            showExitBlockedNotice()
            return
        }
        videoId = incomingVideoId
        channelId = intent.getStringExtra(EXTRA_CHANNEL_ID).orEmpty()
        channelName = intent.getStringExtra(EXTRA_CHANNEL_NAME).orEmpty()
        videoTitle = intent.getStringExtra(EXTRA_VIDEO_TITLE).orEmpty()
        b.tvPlayerVideoTitle.text = videoTitle.ifBlank { videoId }
        hasRequestedLockTaskThisSession = false
        exitLockPolicy = VideoExitLockPolicy(isSettingEnabled = settings.lockUntilVideoEnds)
        updateExitLockUi()
        loadAuthorizedVideo()
    }

    private fun applyNotchInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(b.playerRootContainer) { _, insets ->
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
        ViewCompat.requestApplyInsets(b.playerRootContainer)
    }

    private fun applyBarVisibilityAndInsets() {
        if (customFullscreenView != null) {
            b.playerTopBar.visibility = View.GONE
            b.playerBottomBar.visibility = View.GONE
            b.btnExpandPlayerHeader.visibility = View.GONE
            b.btnExpandPlayerFooter.visibility = View.GONE
            b.playerContentFrame.setPadding(0, 0, 0, 0)
            return
        }

        b.playerTopBar.visibility = if (isHeaderCollapsed) View.GONE else View.VISIBLE
        b.btnExpandPlayerHeader.visibility = if (isHeaderCollapsed) View.VISIBLE else View.GONE
        b.playerBottomBar.visibility = if (isFooterCollapsed) View.GONE else View.VISIBLE
        b.btnExpandPlayerFooter.visibility = if (isFooterCollapsed) View.VISIBLE else View.GONE

        b.playerTopBar.setPadding(dp(8) + lastLeftInset, dp(6) + lastTopInset, dp(8) + lastRightInset, 0)
        b.playerBottomBar.setPadding(dp(8) + lastLeftInset, 0, dp(8) + lastRightInset, dp(6) + lastBottomInset)

        val contentTop = if (isHeaderCollapsed) lastTopInset else 0
        val contentBottom = if (isFooterCollapsed) lastBottomInset else 0
        b.playerContentFrame.setPadding(lastLeftInset, contentTop, lastRightInset, contentBottom)
        b.playerWebView.post {
            if (!isFinishing && !isDestroyed) {
                b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildRecenterScript(), null)
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun applyPlayerGrayscale() {
        if (settings.grayscalePlayerScreen) {
            val paint = Paint().apply {
                colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
            }
            b.playerWebView.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
        } else {
            b.playerWebView.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    private fun loadAuthorizedVideo() {
        b.playerWebView.loadUrl("https://m.youtube.com/watch?v=$videoId")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        b.playerWebView.setBackgroundColor(Color.BLACK)
        val ws = b.playerWebView.settings
        ws.javaScriptEnabled = true
        ws.domStorageEnabled = true
        ws.mediaPlaybackRequiresUserGesture = false
        ws.useWideViewPort = true
        ws.loadWithOverviewMode = true
        ws.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        ws.setSupportMultipleWindows(false)

        b.playerWebView.addJavascriptInterface(PlayerBridge(), "OnlySubBridge")

        b.playerWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return true
                if (request.isForMainFrame && !WhitelistGuard.isMainFrameUrlAllowed(url, videoId)) return true
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (url != null && url != "about:blank" && !WhitelistGuard.isMainFrameUrlAllowed(url, videoId)) {
                    view?.stopLoading()
                    loadAuthorizedVideo()
                    return
                }
                injectLockdown()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                injectLockdown()
                if (pendingResumeSec >= 5) {
                    val sec = pendingResumeSec
                    pendingResumeSec = -1
                    b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildSeekToScript(sec), null)
                    Toast.makeText(
                        this@LockedPlayerActivity,
                        "前回 ${TimeFormatter.formatDurationShort(sec)} から再開",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        b.playerWebView.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                if (customFullscreenView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customFullscreenView = view
                customViewCallback = callback
                b.playerFullscreenContainer.removeAllViews()
                b.playerFullscreenContainer.addView(view)
                b.playerFullscreenContainer.visibility = View.VISIBLE
                applyBarVisibilityAndInsets()
                setFullscreenImmersive(true)
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }
        }
    }

    private fun exitFullscreen() {
        val v = customFullscreenView ?: return
        b.playerFullscreenContainer.removeView(v)
        b.playerFullscreenContainer.visibility = View.GONE
        customFullscreenView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        setFullscreenImmersive(false)
        applyBarVisibilityAndInsets()
        ViewCompat.requestApplyInsets(b.playerRootContainer)
    }

    private fun setFullscreenImmersive(fullscreen: Boolean) {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (fullscreen) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            c.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun setupControls() {
        b.btnPlayerBack.setOnClickListener {
            if (exitLockPolicy.isLocked()) {
                showExitBlockedNotice()
            } else {
                finishPlayerCleanly()
            }
        }
        b.btnPlayerBack.setOnLongClickListener {
            if (exitLockPolicy.isLocked()) {
                showEmergencyUnlockDialog()
                true
            } else {
                false
            }
        }

        // Collapsible player header & footer
        b.btnCollapsePlayerHeader.setOnClickListener {
            isHeaderCollapsed = true
            applyBarVisibilityAndInsets()
        }
        b.btnExpandPlayerHeader.setOnClickListener {
            isHeaderCollapsed = false
            applyBarVisibilityAndInsets()
        }
        b.btnCollapsePlayerFooter.setOnClickListener {
            isFooterCollapsed = true
            applyBarVisibilityAndInsets()
        }
        b.btnExpandPlayerFooter.setOnClickListener {
            isFooterCollapsed = false
            applyBarVisibilityAndInsets()
        }

        // Direct speed slider bar with upper limit displayed on right end
        b.sbPlayerSpeedBar.max = TimeFormatter.SLIDER_MAX
        b.tvPlayerSpeedMax.text = TimeFormatter.formatRate(TimeFormatter.MAX_RATE)
        b.sbPlayerSpeedBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) setPlaybackRate(TimeFormatter.sliderProgressToSpeed(progress), syncBar = false)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        b.tvPlayerSpeedBadge.setOnClickListener { showSpeedOptionsDialog() }
        b.tvPlayerSpeedBadge.setOnLongClickListener {
            setPlaybackRate(1.0f, syncBar = true)
            Toast.makeText(this, "1.0x", Toast.LENGTH_SHORT).show()
            true
        }

        b.btnPlayerSeekBack.setOnClickListener {
            b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildSeekByScript(-10), null)
        }
        b.btnPlayerSeekFwd.setOnClickListener {
            b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildSeekByScript(10), null)
        }
        b.btnPlayerAbRepeat.setOnClickListener { cycleAbRepeat() }

        b.btnPlayerDownloadMp4.setOnClickListener {
            if (downloadJob?.isActive == true) return@setOnClickListener
            val qualities = Mp4Quality.entries.toTypedArray()
            val labels = qualities.map { it.label }.toTypedArray()
            var chosen = 1
            AlertDialog.Builder(this)
                .setTitle("MP4保存")
                .setSingleChoiceItems(labels, chosen) { _, w -> chosen = w }
                .setPositiveButton("保存") { _, _ ->
                    downloadJob = lifecycleScope.launch {
                        Toast.makeText(this@LockedPlayerActivity, "MP4保存開始", Toast.LENGTH_SHORT).show()
                        try {
                            Mp4Downloader.downloadVideoAsMp4(
                                context = this@LockedPlayerActivity,
                                videoId = videoId,
                                title = videoTitle.ifBlank { videoId },
                                channelName = channelName.ifBlank { "ドパガキブロッキングチューブ" },
                                appFolderName = "ドパガキブロッキングチューブ",
                                quality = qualities[chosen]
                            ) { _, _ -> }
                            Toast.makeText(this@LockedPlayerActivity, "MP4保存完了", Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) {
                            Toast.makeText(this@LockedPlayerActivity, "保存失敗: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton("キャンセル", null)
                .show()
        }

        b.btnPlayerWriteMemo.setOnClickListener {
            MemoEditorBottomSheet.show(
                context = this,
                existing = null,
                currentTimestampSec = if (!isAdPlaying) currentTimeSec else null,
                voiceInputManager = voiceInputManager,
                allowExternalVoiceFallback = !exitLockPolicy.isLocked(),
                onVoiceStarted = {
                    b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildPauseAllScript(), null)
                }
            ) { saved ->
                prefs.memoRepository.upsert(saved)
                Toast.makeText(this, "保存しました", Toast.LENGTH_SHORT).show()
            }
        }

        b.btnPlayerMemoList.setOnClickListener {
            MemoListBottomSheet.show(
                context = this,
                repo = prefs.memoRepository,
                currentTimestampSec = if (!isAdPlaying) currentTimeSec else null,
                voiceInputManager = voiceInputManager,
                allowExternalVoiceFallback = !exitLockPolicy.isLocked(),
                onVoiceStarted = {
                    b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildPauseAllScript(), null)
                },
                onJumpToSec = { sec ->
                    b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildSeekToScript(sec), null)
                }
            )
        }
    }

    private fun updateExitLockUi() {
        if (exitLockPolicy.isLocked()) {
            val rem = exitLockPolicy.remainingSeconds()
            b.btnPlayerBack.text = if (rem > 0) {
                "🔒 ${TimeFormatter.formatDurationShort(rem)}"
            } else {
                "🔒 固定中"
            }
            b.btnPlayerBack.setTextColor(ContextCompat.getColor(this, R.color.accent_warn))
        } else {
            b.btnPlayerBack.text = "戻る"
            b.btnPlayerBack.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        }
    }

    private fun showExitBlockedNotice() {
        val rem = exitLockPolicy.remainingSeconds()
        val msg = if (rem > 0) {
            "動画終了まで出られません（残り ${TimeFormatter.formatDurationShort(rem)}）\n緊急解除は🔒を長押し"
        } else {
            "動画が終わるまで出られません\n緊急解除は🔒を長押し"
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun showEmergencyUnlockDialog() {
        emergencyCountdownTimer?.cancel()
        emergencyUnlockDialog?.dismiss()

        val rem = exitLockPolicy.remainingSeconds()
        val remLine = if (rem > 0) "残り時間: ${TimeFormatter.formatDurationShort(rem)}\n\n" else ""
        val pinStatus = if (isInLockTaskMode()) "画面固定: ON" else "画面固定: OFF（タップで固定可能）"

        val builder = AlertDialog.Builder(this)
            .setTitle("動画終了までロック中")
            .setMessage(
                "${remLine}動画が終わると自動でロックが解除されます。\n" +
                    "読込エラー・ライブ配信・緊急時のみ強制解除できます。\n\n$pinStatus"
            )
            .setNegativeButton("見続ける", null)
            .setPositiveButton("5秒後に強制解除") { _, _ ->
                exitLockPolicy.unlockEmergency()
                mainHandler.removeCallbacks(bringBackToFrontRunnable)
                stopLockTaskSafe()
                updateExitLockUi()
                finishPlayerCleanly()
            }

        if (!isInLockTaskMode()) {
            builder.setNeutralButton("画面を固定する") { _, _ ->
                tryStartLockTaskIfNeeded(forceRetry = true)
            }
        }

        val dialog = builder.create()
        dialog.setOnShowListener {
            val unlockBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            unlockBtn.isEnabled = false
            emergencyCountdownTimer = object : CountDownTimer(5000L, 1000L) {
                override fun onTick(millisUntilFinished: Long) {
                    val sec = ((millisUntilFinished + 999L) / 1000L).coerceAtLeast(1L)
                    unlockBtn.text = "${sec}秒後に強制解除"
                }

                override fun onFinish() {
                    unlockBtn.text = "強制解除して戻る"
                    unlockBtn.isEnabled = true
                }
            }.start()
        }
        dialog.setOnDismissListener {
            emergencyCountdownTimer?.cancel()
            emergencyCountdownTimer = null
            if (emergencyUnlockDialog === dialog) {
                emergencyUnlockDialog = null
            }
        }
        emergencyUnlockDialog = dialog
        dialog.show()
    }

    private fun handleVideoEnded() {
        mainHandler.removeCallbacks(bringBackToFrontRunnable)
        emergencyCountdownTimer?.cancel()
        emergencyUnlockDialog?.dismiss()
        stopLockTaskSafe()
        updateExitLockUi()
        if (settings.lockUntilVideoEnds) {
            Toast.makeText(this, "動画が終了しました！ロックを解除しました", Toast.LENGTH_LONG).show()
        }
    }

    private fun finishPlayerCleanly() {
        mainHandler.removeCallbacks(bringBackToFrontRunnable)
        mainHandler.removeCallbacks(requestLockTaskRunnable)
        stopLockTaskSafe()
        finish()
    }

    private fun isInLockTaskMode(): Boolean {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        return am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
    }

    private fun tryStartLockTaskIfNeeded(forceRetry: Boolean) {
        if (isFinishing || isDestroyed) return
        if (!exitLockPolicy.isLocked()) return
        if (isInLockTaskMode()) return
        if (hasRequestedLockTaskThisSession && !forceRetry) return
        hasRequestedLockTaskThisSession = true
        try {
            startLockTask()
        } catch (_: Exception) {
        }
    }

    private fun stopLockTaskSafe() {
        if (!isInLockTaskMode()) return
        try {
            stopLockTask()
        } catch (_: Exception) {
        }
    }

    private fun cycleAbRepeat() {
        when {
            abStartSec < 0 -> {
                abStartSec = currentTimeSec.coerceAtLeast(0)
                abEndSec = -1
                updateAbRepeatUi()
                Toast.makeText(this, "A地点: ${TimeFormatter.formatDurationShort(abStartSec)}", Toast.LENGTH_SHORT).show()
            }
            abEndSec < 0 -> {
                if (currentTimeSec <= abStartSec + 1) {
                    Toast.makeText(this, "A地点より後で押してください", Toast.LENGTH_SHORT).show()
                    return
                }
                abEndSec = currentTimeSec
                b.playerWebView.evaluateJavascript(
                    LockedPlayerScriptBuilder.buildSetAbLoopScript(abStartSec, abEndSec),
                    null
                )
                updateAbRepeatUi()
                Toast.makeText(
                    this,
                    "A-B リピート (${TimeFormatter.formatDurationShort(abStartSec)}〜${TimeFormatter.formatDurationShort(abEndSec)})",
                    Toast.LENGTH_SHORT
                ).show()
            }
            else -> {
                abStartSec = -1
                abEndSec = -1
                b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildClearAbLoopScript(), null)
                updateAbRepeatUi()
                Toast.makeText(this, "A-B 解除", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateAbRepeatUi() {
        when {
            abStartSec < 0 -> {
                b.btnPlayerAbRepeat.text = "AB"
                b.btnPlayerAbRepeat.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            }
            abEndSec < 0 -> {
                b.btnPlayerAbRepeat.text = "A→"
                b.btnPlayerAbRepeat.setTextColor(ContextCompat.getColor(this, R.color.accent_warn))
            }
            else -> {
                b.btnPlayerAbRepeat.text = "A-B"
                b.btnPlayerAbRepeat.setTextColor(ContextCompat.getColor(this, R.color.accent_primary))
            }
        }
    }

    private fun showSpeedOptionsDialog() {
        val adLabel = if (settings.applyRateToAds) "広告にも倍率適用: ON → OFF" else "広告にも倍率適用: OFF → ON"
        val skipLabel = if (settings.autoClickAdSkip) "広告スキップ自動押下: ON → OFF" else "広告スキップ自動押下: OFF → ON"
        val grayLabel = if (settings.grayscalePlayerScreen) "動画画面 白黒: ON → OFF" else "動画画面 白黒: OFF → ON"
        val items = arrayOf("1.0x にリセット", adLabel, skipLabel, grayLabel)
        AlertDialog.Builder(this)
            .setTitle("再生設定 (${TimeFormatter.formatRate(playbackRate)})")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> setPlaybackRate(1.0f, syncBar = true)
                    1 -> {
                        settings = settings.copy(applyRateToAds = !settings.applyRateToAds)
                        prefs.saveAntiDopamineSettings(settings)
                        setPlaybackRate(playbackRate, syncBar = false)
                    }
                    2 -> {
                        settings = settings.copy(autoClickAdSkip = !settings.autoClickAdSkip)
                        prefs.saveAntiDopamineSettings(settings)
                        setPlaybackRate(playbackRate, syncBar = false)
                    }
                    3 -> {
                        settings = settings.copy(grayscalePlayerScreen = !settings.grayscalePlayerScreen)
                        prefs.saveAntiDopamineSettings(settings)
                        applyPlayerGrayscale()
                    }
                }
            }
            .setNegativeButton("閉じる", null)
            .show()
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customFullscreenView != null) {
                    exitFullscreen()
                } else if (exitLockPolicy.isLocked()) {
                    showExitBlockedNotice()
                } else {
                    finishPlayerCleanly()
                }
            }
        })
    }

    private fun setPlaybackRate(rate: Float, syncBar: Boolean) {
        playbackRate = TimeFormatter.clampRate(rate)
        settings = settings.copy(defaultPlaybackRate = playbackRate)
        prefs.saveAntiDopamineSettings(settings)
        updateSpeedUi(syncBar)
        b.playerWebView.evaluateJavascript(
            LockedPlayerScriptBuilder.buildUpdateRateScript(
                allowedVideoId = videoId,
                rate = playbackRate,
                applyToAds = settings.applyRateToAds,
                autoClickAdSkip = settings.autoClickAdSkip
            ),
            null
        )
    }

    private fun updateSpeedUi(syncBar: Boolean) {
        if (syncBar) b.sbPlayerSpeedBar.progress = TimeFormatter.speedToSliderProgress(playbackRate)
        val label = TimeFormatter.formatRate(playbackRate)
        b.tvPlayerSpeedBadge.text = if (isAdPlaying && settings.applyRateToAds) "広告 $label" else label
    }

    private fun injectLockdown() {
        b.playerWebView.evaluateJavascript(
            LockedPlayerScriptBuilder.buildBootstrapScript(
                allowedVideoId = videoId,
                playbackRate = playbackRate,
                applyToAds = settings.applyRateToAds,
                autoClickAdSkip = settings.autoClickAdSkip
            ),
            null
        )
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val suppressed = suppressLeaveGuardOnce
        suppressLeaveGuardOnce = false
        if (suppressed || isFinishing || isDestroyed) return
        if (!exitLockPolicy.isLocked() || isInLockTaskMode()) return
        if (!isScreenOn()) return

        if (Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "動画が終わるまでアプリの外に出られません", Toast.LENGTH_SHORT).show()
            mainHandler.removeCallbacks(bringBackToFrontRunnable)
            mainHandler.postDelayed(bringBackToFrontRunnable, 250L)
        }
    }

    private fun isScreenOn(): Boolean =
        (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive != false

    private fun saveProgressNow() {
        if (!isAdPlaying && currentTimeSec >= 5) {
            prefs.videoCacheRepository.saveVideoProgress(videoId, currentTimeSec, durationSec)
        }
    }

    /**
     * Leaving the player pauses the video, except when the power button turned the screen off.
     * Some devices report the screen as still on during onPause, so it is checked again shortly after.
     */
    private fun continueWhileScreenOff() {
        saveProgressNow()
        isBackgroundPlayback = true
        b.playerContentFrame.keepVisible = true
        if (isScreenOn()) {
            mainHandler.postDelayed(suspendIfLeftAppRunnable, SCREEN_OFF_CHECK_DELAY_MS)
        }
    }

    private fun suspendPlayback() {
        saveProgressNow()
        clearBackgroundPlayback()
        mainHandler.removeCallbacks(progressSaveRunnable)
        b.playerWebView.onPause()
        b.playerContentFrame.keepVisible = false
        PlaybackService.stop(playbackControls)
    }

    private fun clearBackgroundPlayback() {
        isBackgroundPlayback = false
        isIdleSuspendScheduled = false
        mainHandler.removeCallbacks(suspendIfLeftAppRunnable)
        mainHandler.removeCallbacks(idleSuspendRunnable)
    }

    /** Lets go of the player when it stays paused or finished with the screen off. */
    private fun updateIdleSuspend(isEnded: Boolean) {
        if (!isBackgroundPlayback) return
        if (wantsPlay) {
            mainHandler.removeCallbacks(idleSuspendRunnable)
            isIdleSuspendScheduled = false
        } else if (!isIdleSuspendScheduled) {
            isIdleSuspendScheduled = true
            mainHandler.postDelayed(idleSuspendRunnable, if (isEnded) IDLE_AFTER_END_MS else IDLE_AFTER_PAUSE_MS)
        }
    }

    private fun reportToPlaybackService() {
        PlaybackService.update(
            context = this,
            snapshot = PlaybackService.Snapshot(
                title = videoTitle.ifBlank { getString(R.string.app_name) },
                channelName = channelName,
                isPlaying = wantsPlay,
                positionSec = currentTimeSec,
                durationSec = durationSec,
                rate = playbackRate
            ),
            owner = playbackControls,
            canStart = isActivityResumed
        )
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        val returnedWhilePlaying = isBackgroundPlayback && wantsPlay
        clearBackgroundPlayback()
        mainHandler.removeCallbacks(bringBackToFrontRunnable)
        suppressLeaveGuardOnce = false

        // 画面オフ中も再生していた動画は、メモ確認画面で止めない（確認は一覧に戻ったときに出る）。
        val pendingGate = !returnedWhilePlaying && DopagakiApp.consumePendingMemoGateCheck()
        val shouldShowGate = pendingGate && !exitLockPolicy.isLocked() && prefs.memoRepository.shouldShowGate()
        if (shouldShowGate) {
            b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildPauseAllScript(), null)
            MemoGateDialog.show(
                activity = this,
                repo = prefs.memoRepository,
                isGateMode = true,
                voiceInputManager = voiceInputManager,
                onDismissed = {
                    if (!isFinishing && !isDestroyed) {
                        b.playerWebView.onResume()
                    }
                }
            )
        } else if (!MemoGateDialog.isShowing()) {
            b.playerWebView.onResume()
        }

        if (exitLockPolicy.isLocked() && !isInLockTaskMode() && !hasRequestedLockTaskThisSession) {
            mainHandler.removeCallbacks(requestLockTaskRunnable)
            mainHandler.postDelayed(requestLockTaskRunnable, 350L)
        }

        mainHandler.removeCallbacks(progressSaveRunnable)
        mainHandler.postDelayed(progressSaveRunnable, 5000L)
    }

    override fun onPause() {
        isActivityResumed = false
        mainHandler.removeCallbacks(requestLockTaskRunnable)
        voiceInputManager.onActivityPause()
        if (wantsPlay && !isFinishing) continueWhileScreenOff() else suspendPlayback()
        super.onPause()
    }

    override fun onDestroy() {
        val wasGateOpen = MemoGateDialog.dismissForActivityDestroy(this)
        if (wasGateOpen && isChangingConfigurations) {
            DopagakiApp.requestMemoGateRecheck()
        }
        emergencyCountdownTimer?.cancel()
        emergencyUnlockDialog?.dismiss()
        voiceInputManager.onActivityDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        downloadJob?.cancel()
        stopLockTaskSafe()
        PlaybackService.stop(playbackControls)
        b.playerWebView.destroy()
        super.onDestroy()
    }

    private inner class PlayerBridge {
        @JavascriptInterface
        fun onPlayerState(jsonStr: String) {
            try {
                val obj = JSONObject(jsonStr)
                val ad = obj.optBoolean("isAd", false)
                val cur = obj.optInt("currentTime", 0)
                val dur = obj.optInt("duration", 0)
                val playing = obj.optBoolean("isPlaying", false)
                val wants = obj.optBoolean("wantsPlay", playing)
                val ended = obj.optBoolean("isEnded", false)
                val adChanged = ad != isAdPlaying
                isAdPlaying = ad
                isPlaying = playing
                if (!ad) {
                    currentTimeSec = cur
                    if (dur > 0) durationSec = dur
                }
                val justEnded = exitLockPolicy.onPlayerState(
                    isAd = ad,
                    isPlaying = playing,
                    isEnded = ended,
                    currentTimeSec = cur,
                    durationSec = dur
                )
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    wantsPlay = wants
                    updateIdleSuspend(isEnded = ended)
                    reportToPlaybackService()
                    if (adChanged) updateSpeedUi(syncBar = false)
                    if (justEnded) {
                        handleVideoEnded()
                    } else if (exitLockPolicy.isLocked()) {
                        updateExitLockUi()
                    }
                }
            } catch (_: Exception) {
            }
        }

        @JavascriptInterface
        fun onVideoEnded(durSec: Int) {
            val justEnded = exitLockPolicy.onVideoEndedEvent(isAd = isAdPlaying, durationSec = durSec)
            if (justEnded) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        handleVideoEnded()
                    }
                }
            }
        }

        @JavascriptInterface
        fun onUnauthorizedNavigation(href: String) {
            runOnUiThread { loadAuthorizedVideo() }
        }
    }

    companion object {
        private const val EXTRA_VIDEO_ID = "extra_video_id"
        private const val EXTRA_CHANNEL_ID = "extra_channel_id"
        private const val EXTRA_CHANNEL_NAME = "extra_channel_name"
        private const val EXTRA_VIDEO_TITLE = "extra_video_title"

        private const val SCREEN_OFF_CHECK_DELAY_MS = 300L
        private const val IDLE_AFTER_PAUSE_MS = 10 * 60_000L
        private const val IDLE_AFTER_END_MS = 30_000L

        fun start(context: Context, videoId: String, channelId: String, channelName: String, videoTitle: String) {
            val intent = Intent(context, LockedPlayerActivity::class.java).apply {
                putExtra(EXTRA_VIDEO_ID, videoId)
                putExtra(EXTRA_CHANNEL_ID, channelId)
                putExtra(EXTRA_CHANNEL_NAME, channelName)
                putExtra(EXTRA_VIDEO_TITLE, videoTitle)
            }
            context.startActivity(intent)
        }
    }
}
