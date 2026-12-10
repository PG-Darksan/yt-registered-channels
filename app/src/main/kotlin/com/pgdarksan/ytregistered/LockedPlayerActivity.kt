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
import android.widget.SeekBar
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

    private var playbackRate = 1.5f
    private var isPlaying = false
    private var isAdPlaying = false
    private var isResumed = false
    private var downloadJob: Job? = null

    private var customFullscreenView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var cooldownTimer: CountDownTimer? = null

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

        if (videoId.isBlank() || channelId.isBlank() || !prefs.channelRepository.isRegistered(channelId)) {
            finish()
            return
        }

        prefs.videoCacheRepository.markWatched(videoId)
        b.tvPlayerVideoTitle.text = videoTitle.ifBlank { videoId }

        setupWebView()
        setupControls()
        setupBackHandler()
        updateSpeedUi(syncBar = true)
        updateWatchTimerUi()

        if (prefs.watchTimeTracker.isLimitExceeded(settings.dailyLimitMinutes)) {
            showCooldownOverlay()
        } else {
            loadAuthorizedVideo()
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

            b.playerTopBar.setPadding(sideBase + bars.left, topBase + bars.top, sideBase + bars.right, topBase)
            b.playerBottomBar.setPadding(dp(8) + bars.left, bottomBase, dp(8) + bars.right, bottomBase + bottomInset)
            b.playerContentFrame.setPadding(bars.left, 0, bars.right, 0)
            insets
        }
        ViewCompat.requestApplyInsets(b.playerRootContainer)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun loadAuthorizedVideo() {
        b.playerWebView.loadUrl("https://m.youtube.com/watch?v=$videoId")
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

        b.sbPlayerSpeedBar.max = TimeFormatter.SLIDER_MAX
        b.sbPlayerSpeedBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    setPlaybackRate(TimeFormatter.sliderProgressToSpeed(progress), syncBar = false)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        b.btnPlayerSpeed1x.setOnClickListener {
            setPlaybackRate(1.0f, syncBar = true)
        }

        b.btnPlayerSeekBack.setOnClickListener {
            b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildSeekByScript(-10), null)
        }
        b.btnPlayerSeekFwd.setOnClickListener {
            b.playerWebView.evaluateJavascript(LockedPlayerScriptBuilder.buildSeekByScript(10), null)
        }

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
                                channelName = channelName.ifBlank { "OnlySub" },
                                appFolderName = "OnlySub",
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
            MemoEditorBottomSheet.show(this, existing = null) { saved ->
                prefs.memoRepository.upsert(saved)
                Toast.makeText(this, "保存しました", Toast.LENGTH_SHORT).show()
            }
        }

        b.btnPlayerMemoList.setOnClickListener {
            MemoListBottomSheet.show(this, prefs.memoRepository)
        }

        b.btnPlayerCooldownClose.setOnClickListener { finish() }
        b.btnPlayerCooldownExtend.setOnClickListener {
            prefs.watchTimeTracker.grantExtensionMinutes(10)
            b.playerCooldownOverlay.visibility = View.GONE
            updateWatchTimerUi()
            if (b.playerWebView.url.isNullOrBlank()) loadAuthorizedVideo()
        }
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customFullscreenView != null) exitFullscreen() else finish()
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
                applyToAds = settings.applyRateToAds
            ),
            null
        )
    }

    private fun updateSpeedUi(syncBar: Boolean) {
        if (syncBar) {
            b.sbPlayerSpeedBar.progress = TimeFormatter.speedToSliderProgress(playbackRate)
        }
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
                applyToAds = settings.applyRateToAds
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
                b.btnPlayerCooldownExtend.text = "${(millisUntilFinished / 1000L) + 1}秒待機..."
            }
            override fun onFinish() {
                b.btnPlayerCooldownExtend.isEnabled = true
                b.btnPlayerCooldownExtend.text = "+10分延長"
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
                isPlaying = obj.optBoolean("isPlaying", false)
                if (ad != isAdPlaying) {
                    isAdPlaying = ad
                    runOnUiThread { updateSpeedUi(syncBar = false) }
                }
            } catch (_: Exception) {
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
