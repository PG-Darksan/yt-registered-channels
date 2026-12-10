package com.pgdarksan.ytregistered

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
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
import com.pgdarksan.ytregistered.logic.WhitelistGuard
import com.pgdarksan.ytregistered.network.Mp4Downloader
import com.pgdarksan.ytregistered.ui.MemoEditorBottomSheet
import com.pgdarksan.ytregistered.ui.MemoListBottomSheet
import com.pgdarksan.ytregistered.ui.VideoMemoContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject

class LockedPlayerActivity : AppCompatActivity() {

    private lateinit var b: ActivityLockedPlayerBinding
    private lateinit var prefs: AppPrefs
    private lateinit var settings: AntiDopamineSettings

    private var videoId = ""
    private var channelId = ""
    private var channelName = ""
    private var videoTitle = ""
    private var startSeconds = 0

    private var playbackRate = 1.5f
    private var currentTimeSec = 0
    private var isPlaying = false
    private var isAdPlaying = false
    private var isResumed = false
    private var downloadJob: Job? = null

    private var customFullscreenView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var cooldownTimer: CountDownTimer? = null
    private var deliberateTimer: CountDownTimer? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val watchTick = object : Runnable {
        override fun run() {
            if (isResumed) {
                if (isPlaying && b.playerCooldownOverlay.visibility != View.VISIBLE) {
                    prefs.watchTimeTracker.addWatchedSeconds(1)
                }
                updateWatchTimerUi()
                if (prefs.watchTimeTracker.isLimitExceeded(settings.dailyLimitMinutes)) {
                    showCooldownOverlay()
                }
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        b = ActivityLockedPlayerBinding.inflate(layoutInflater)
        setContentView(b.root)

        applyNotchInsets()

        prefs = AppPrefs(this)
        settings = prefs.loadAntiDopamineSettings()
        playbackRate = settings.defaultPlaybackRate

        videoId = intent.getStringExtra(EXTRA_VIDEO_ID).orEmpty()
        channelId = intent.getStringExtra(EXTRA_CHANNEL_ID).orEmpty()
        channelName = intent.getStringExtra(EXTRA_CHANNEL_NAME).orEmpty()
        videoTitle = intent.getStringExtra(EXTRA_VIDEO_TITLE).orEmpty()
        startSeconds = intent.getIntExtra(EXTRA_START_SEC, 0).coerceAtLeast(0)

        if (videoId.isBlank() || channelId.isBlank() || !prefs.channelRepository.isRegistered(channelId)) {
            Toast.makeText(this, "登録済みチャンネルの動画以外は再生できません", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        prefs.videoCacheRepository.markWatched(videoId)

        b.tvPlayerChannelBadge.text = "$channelName（登録チャンネル限定）"
        b.tvPlayerVideoTitle.text = videoTitle.ifBlank { videoId }

        setupWebView()
        setupControls()
        setupBackHandler()
        updateSpeedUi()
        updateWatchTimerUi()

        if (prefs.watchTimeTracker.isLimitExceeded(settings.dailyLimitMinutes)) {
            showCooldownOverlay()
        } else {
            loadAuthorizedVideo()
            if (settings.deliberatePauseBeforeWatch) {
                showDeliberatePause()
            }
        }
    }

    private fun applyNotchInsets() {
        val topBase = dp(6)
        val sideBase = dp(8)
        val bottomBase = dp(6)

        ViewCompat.setOnApplyWindowInsetsListener(b.playerRootContainer) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottomInset = maxOf(bars.bottom, ime.bottom)

            b.playerTopBar.setPadding(
                sideBase + bars.left,
                topBase + bars.top,
                sideBase + bars.right,
                topBase
            )
            b.playerBottomBar.setPadding(
                dp(6) + bars.left,
                bottomBase,
                dp(6) + bars.right,
                bottomBase + bottomInset
            )
            b.playerContentFrame.setPadding(bars.left, 0, bars.right, 0)
            insets
        }
        ViewCompat.requestApplyInsets(b.playerRootContainer)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun loadAuthorizedVideo() {
        val url = if (startSeconds > 0) {
            "https://m.youtube.com/watch?v=$videoId&t=${startSeconds}s"
        } else {
            "https://m.youtube.com/watch?v=$videoId"
        }
        b.playerWebView.loadUrl(url)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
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
                if (request.isForMainFrame) {
                    val allowed = WhitelistGuard.isMainFrameUrlAllowed(url, videoId)
                    if (!allowed) {
                        Toast.makeText(
                            this@LockedPlayerActivity,
                            "登録チャンネル以外の画面への遷移をブロックしました",
                            Toast.LENGTH_SHORT
                        ).show()
                        return true
                    }
                }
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
                if (startSeconds > 0) {
                    val sec = startSeconds
                    startSeconds = 0
                    b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildSeekToScript(sec), null)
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
                b.playerTopBar.visibility = View.GONE
                b.playerBottomBar.visibility = View.GONE
                b.playerContentFrame.setPadding(0, 0, 0, 0)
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
        b.playerTopBar.visibility = View.VISIBLE
        b.playerBottomBar.visibility = View.VISIBLE
        customFullscreenView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        setFullscreenImmersive(false)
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
        b.btnPlayerBack.setOnClickListener { finish() }

        b.btnPlayerSeekBack.setOnClickListener {
            b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildSeekByScript(-10), null)
        }
        b.btnPlayerSeekFwd.setOnClickListener {
            b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildSeekByScript(10), null)
        }
        b.btnPlayerSpeedMinus.setOnClickListener {
            setPlaybackRate((playbackRate - 0.25f).coerceIn(0.25f, 16.0f))
        }
        b.btnPlayerSpeedPlus.setOnClickListener {
            setPlaybackRate((playbackRate + 0.25f).coerceIn(0.25f, 16.0f))
        }
        b.tvPlayerSpeedBadge.setOnClickListener {
            val cycle = listOf(1.0f, 1.25f, 1.5f, 2.0f, 2.5f, 3.0f, 4.0f)
            val next = cycle.firstOrNull { it > playbackRate + 0.05f } ?: cycle.first()
            setPlaybackRate(next)
        }
        b.tvPlayerSpeedBadge.setOnLongClickListener {
            setPlaybackRate(1.0f)
            true
        }

        b.btnPlayerDownloadMp4.setOnClickListener {
            if (downloadJob?.isActive == true) {
                Toast.makeText(this, "すでにMP4保存を実行中です", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val qualities = Mp4Quality.entries.toTypedArray()
            val labels = qualities.map { it.label }.toTypedArray()
            var chosen = 1
            AlertDialog.Builder(this)
                .setTitle("この動画をMP4で保存")
                .setSingleChoiceItems(labels, chosen) { _, w -> chosen = w }
                .setPositiveButton("保存") { _, _ ->
                    downloadJob = lifecycleScope.launch {
                        Toast.makeText(this@LockedPlayerActivity, "MP4ダウンロードを開始しました", Toast.LENGTH_SHORT).show()
                        try {
                            val path = Mp4Downloader.downloadVideoAsMp4(
                                context = this@LockedPlayerActivity,
                                videoId = videoId,
                                title = videoTitle.ifBlank { videoId },
                                channelName = channelName.ifBlank { "OnlySub" },
                                appFolderName = "OnlySub",
                                quality = qualities[chosen]
                            ) { _, _ -> }
                            Toast.makeText(this@LockedPlayerActivity, "保存完了: $path", Toast.LENGTH_LONG).show()
                        } catch (e: Exception) {
                            Toast.makeText(this@LockedPlayerActivity, "保存失敗: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                .setNegativeButton("キャンセル", null)
                .show()
        }

        b.btnPlayerWriteMemo.setOnClickListener {
            val ctx = VideoMemoContext(
                videoId = videoId,
                channelId = channelId,
                channelName = channelName,
                videoTitle = videoTitle,
                timestampSeconds = currentTimeSec
            )
            MemoEditorBottomSheet.show(this, existing = null, videoCtx = ctx) { saved ->
                prefs.memoRepository.upsert(saved)
                Toast.makeText(this, "メモを保存しました", Toast.LENGTH_SHORT).show()
            }
        }

        b.btnPlayerMemoList.setOnClickListener {
            val ctx = VideoMemoContext(
                videoId = videoId,
                channelId = channelId,
                channelName = channelName,
                videoTitle = videoTitle,
                timestampSeconds = currentTimeSec
            )
            MemoListBottomSheet.show(this, prefs.memoRepository, ctx) { memo ->
                if (memo.videoId == videoId) {
                    if (memo.timestampSeconds >= 0) {
                        b.playerWebView.evaluateJavascript(
                            LockedPlayerScriptBuilder.buildSeekToScript(memo.timestampSeconds),
                            null
                        )
                    }
                } else if (memo.videoId.isNotBlank() && prefs.channelRepository.isRegistered(memo.channelId)) {
                    start(this, memo.videoId, memo.channelId, memo.channelName, memo.videoTitle, memo.timestampSeconds.coerceAtLeast(0))
                    finish()
                } else {
                    Toast.makeText(this, "このメモのチャンネルは現在未登録です", Toast.LENGTH_SHORT).show()
                }
            }
        }

        b.btnPlayerCooldownClose.setOnClickListener { finish() }
        b.btnPlayerCooldownExtend.setOnClickListener {
            prefs.watchTimeTracker.grantExtensionMinutes(10)
            b.playerCooldownOverlay.visibility = View.GONE
            updateWatchTimerUi()
            if (b.playerWebView.url.isNullOrBlank()) loadAuthorizedVideo()
            Toast.makeText(this, "+10分延長しました", Toast.LENGTH_SHORT).show()
        }

        b.btnPlayerDeliberateCancel.setOnClickListener {
            deliberateTimer?.cancel()
            finish()
        }
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customFullscreenView != null) exitFullscreen() else finish()
            }
        })
    }

    private fun setPlaybackRate(rate: Float) {
        playbackRate = rate.coerceIn(0.25f, 16.0f)
        settings = settings.copy(defaultPlaybackRate = playbackRate)
        prefs.saveAntiDopamineSettings(settings)
        updateSpeedUi()
        b.playerWebView.evaluateJavascript(
            LockedPlayerScriptBuilder.buildUpdateRateScript(
                allowedVideoId = videoId,
                rate = playbackRate,
                applyToAds = settings.applyRateToAds,
                hideComments = settings.hideCommentsAndMetrics
            ),
            null
        )
    }

    private fun updateSpeedUi() {
        val label = TimeFormatter.formatRate(playbackRate)
        b.tvPlayerSpeedBadge.text = if (isAdPlaying && settings.applyRateToAds) "広告 $label" else label
    }

    private fun updateWatchTimerUi() {
        val watched = TimeFormatter.formatDurationShort(prefs.watchTimeTracker.getWatchedSecondsToday())
        b.tvPlayerWatchTimer.text = if (settings.dailyLimitMinutes <= 0) {
            watched
        } else {
            val effMin = prefs.watchTimeTracker.effectiveLimitSeconds(settings.dailyLimitMinutes) / 60
            "$watched/${effMin}m"
        }
    }

    private fun injectLockdown() {
        b.playerWebView.evaluateJavascript(
            LockedPlayerScriptBuilder.buildBootstrapScript(
                allowedVideoId = videoId,
                playbackRate = playbackRate,
                applyToAds = settings.applyRateToAds,
                hideCommentsAndMetrics = settings.hideCommentsAndMetrics
            ),
            null
        )
    }

    private fun showCooldownOverlay() {
        if (b.playerCooldownOverlay.visibility == View.VISIBLE) return
        b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildPauseAllScript(), null)
        b.playerCooldownOverlay.visibility = View.VISIBLE
        b.btnPlayerCooldownExtend.isEnabled = false
        cooldownTimer?.cancel()
        cooldownTimer = object : CountDownTimer(5000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                val sec = (millisUntilFinished / 1000L) + 1
                b.btnPlayerCooldownExtend.text = "延長可能まで ${sec} 秒..."
            }
            override fun onFinish() {
                b.btnPlayerCooldownExtend.isEnabled = true
                b.btnPlayerCooldownExtend.text = "+10分だけ延長する"
            }
        }.start()
    }

    private fun showDeliberatePause() {
        b.playerDeliberateOverlay.visibility = View.VISIBLE
        deliberateTimer?.cancel()
        deliberateTimer = object : CountDownTimer(3000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                val sec = (millisUntilFinished / 1000L) + 1
                b.tvPlayerDeliberateText.text = "この動画を見る目的を意識して再生します ($sec)"
            }
            override fun onFinish() {
                b.playerDeliberateOverlay.visibility = View.GONE
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        isResumed = true
        b.playerWebView.onResume()
        mainHandler.removeCallbacks(watchTick)
        mainHandler.postDelayed(watchTick, 1000L)
    }

    override fun onPause() {
        isResumed = false
        mainHandler.removeCallbacks(watchTick)
        b.playerWebView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        downloadJob?.cancel()
        cooldownTimer?.cancel()
        deliberateTimer?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        b.playerWebView.destroy()
        super.onDestroy()
    }

    private inner class PlayerBridge {
        @JavascriptInterface
        fun onPlayerState(jsonStr: String) {
            try {
                val obj = JSONObject(jsonStr)
                val ad = obj.optBoolean("isAd", false)
                currentTimeSec = obj.optInt("currentTime", 0)
                isPlaying = obj.optBoolean("isPlaying", false)
                if (ad != isAdPlaying) {
                    isAdPlaying = ad
                    runOnUiThread { updateSpeedUi() }
                }
            } catch (_: Exception) {
            }
        }

        @JavascriptInterface
        fun onUnauthorizedNavigation(href: String) {
            runOnUiThread {
                Toast.makeText(
                    this@LockedPlayerActivity,
                    "登録チャンネル以外の動画への移動を遮断しました",
                    Toast.LENGTH_SHORT
                ).show()
                loadAuthorizedVideo()
            }
        }
    }

    companion object {
        private const val EXTRA_VIDEO_ID = "extra_video_id"
        private const val EXTRA_CHANNEL_ID = "extra_channel_id"
        private const val EXTRA_CHANNEL_NAME = "extra_channel_name"
        private const val EXTRA_VIDEO_TITLE = "extra_video_title"
        private const val EXTRA_START_SEC = "extra_start_sec"

        fun start(
            context: Context,
            videoId: String,
            channelId: String,
            channelName: String,
            videoTitle: String,
            startSec: Int = 0
        ) {
            val intent = Intent(context, LockedPlayerActivity::class.java).apply {
                putExtra(EXTRA_VIDEO_ID, videoId)
                putExtra(EXTRA_CHANNEL_ID, channelId)
                putExtra(EXTRA_CHANNEL_NAME, channelName)
                putExtra(EXTRA_VIDEO_TITLE, videoTitle)
                putExtra(EXTRA_START_SEC, startSec)
            }
            context.startActivity(intent)
        }
    }
}
