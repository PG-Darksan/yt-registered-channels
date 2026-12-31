package com.pgdarksan.ytregistered.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.pgdarksan.ytregistered.R
import com.pgdarksan.ytregistered.databinding.ViewYoutubePickerBinding
import com.pgdarksan.ytregistered.logic.PickedVideo
import com.pgdarksan.ytregistered.logic.PickerNavigation
import com.pgdarksan.ytregistered.logic.YouTubePickerPolicy
import com.pgdarksan.ytregistered.logic.YouTubePickerScriptBuilder

/**
 * In-app YouTube screen shown in the feed tab while no video is embedded. Tapping a video selects it
 * (it never plays here); the selected videos are handed to [onAddPicked].
 * The WebView exists only while the screen is needed.
 */
class YouTubePickerController(
    private val b: ViewYoutubePickerBinding,
    private val onAddPicked: (List<PickedVideo>) -> Unit,
    private val onRetry: () -> Unit,
    private val onHistoryChanged: () -> Unit
) {
    private var webView: WebView? = null
    private val picked = LinkedHashMap<String, String>()
    private var lastBrowseUrl = YouTubePickerPolicy.HOME_URL
    private var hideShorts = true
    private var isAdding = false

    val isShowing: Boolean
        get() = b.root.visibility == View.VISIBLE

    init {
        b.btnPickerAdd.setOnClickListener {
            if (picked.isEmpty()) {
                Toast.makeText(b.root.context, "追加する動画をタップして選んでください", Toast.LENGTH_SHORT).show()
            } else {
                onAddPicked(picked.map { (id, title) -> PickedVideo(id, title) })
            }
        }
        b.btnPickerAdd.setOnLongClickListener {
            if (picked.isNotEmpty()) {
                picked.clear()
                syncPicked()
                Toast.makeText(b.root.context, "選択をすべて解除しました", Toast.LENGTH_SHORT).show()
            }
            true
        }
        b.btnPickerRetry.setOnClickListener {
            setErrorVisible(false)
            val current = webView
            if (current != null) current.reload() else show(hideShorts)
            onRetry()
        }
        updateAddButton()
    }

    /** Returns false when this device has no usable WebView. */
    fun show(hideShorts: Boolean): Boolean {
        val shortsSettingChanged = this.hideShorts != hideShorts
        this.hideShorts = hideShorts

        val existing = webView
        if (existing != null) {
            existing.onResume()
            if (shortsSettingChanged) existing.reload()
        } else {
            val created = try {
                createWebView()
            } catch (_: Exception) {
                hide()
                return false
            }
            webView = created
            setErrorVisible(false)
            b.root.addView(
                created,
                0,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            )
            created.loadUrl(lastBrowseUrl)
        }
        b.root.visibility = View.VISIBLE
        return true
    }

    fun pause() {
        webView?.onPause()
    }

    fun hide() {
        pause()
        b.root.visibility = View.GONE
    }

    /** Closes the screen for good: called once a video is embedded, and when the activity is destroyed. */
    fun release() {
        b.root.visibility = View.GONE
        destroyWebView()
        lastBrowseUrl = YouTubePickerPolicy.HOME_URL
        picked.clear()
        updateAddButton()
    }

    fun canGoBack(): Boolean = isShowing && webView?.canGoBack() == true

    fun goBack() {
        webView?.goBack()
    }

    fun hasWebFocus(): Boolean = isShowing && webView?.hasFocus() == true

    fun setAdding(adding: Boolean) {
        isAdding = adding
        updateAddButton()
    }

    fun saveState(out: Bundle) {
        out.putString(STATE_URL, lastBrowseUrl)
        out.putStringArrayList(STATE_IDS, ArrayList(picked.keys))
        out.putStringArrayList(STATE_TITLES, ArrayList(picked.values))
    }

    fun restoreState(state: Bundle) {
        lastBrowseUrl = state.getString(STATE_URL) ?: YouTubePickerPolicy.HOME_URL
        val ids = state.getStringArrayList(STATE_IDS).orEmpty()
        val titles = state.getStringArrayList(STATE_TITLES).orEmpty()
        picked.clear()
        ids.forEachIndexed { i, id -> picked[id] = titles.getOrNull(i).orEmpty() }
        updateAddButton()
    }

    private fun pick(videoId: String, title: String) {
        if (isAdding || picked.containsKey(videoId)) return
        picked[videoId] = title
        syncPicked()
    }

    private fun togglePick(videoId: String, title: String) {
        if (isAdding) return
        if (picked.remove(videoId) == null) picked[videoId] = title
        syncPicked()
    }

    private fun syncPicked() {
        webView?.evaluateJavascript(YouTubePickerScriptBuilder.buildSetPickedScript(picked.keys), null)
        updateAddButton()
    }

    private fun updateAddButton() {
        val count = picked.size
        b.btnPickerAdd.text = if (count == 0) "+" else "+ $count"
        b.btnPickerAdd.isEnabled = !isAdding
        b.btnPickerAdd.alpha = if (count > 0 && !isAdding) 1f else 0.6f
    }

    private fun setErrorVisible(visible: Boolean) {
        b.pickerErrorView.visibility = if (visible) View.VISIBLE else View.GONE
        b.btnPickerAdd.visibility = if (visible) View.GONE else View.VISIBLE
    }

    private fun installScript(view: WebView?) {
        view?.evaluateJavascript(
            YouTubePickerScriptBuilder.buildInstallScript(hideShorts, picked.keys),
            null
        )
    }

    private fun destroyWebView() {
        val target = webView ?: return
        webView = null
        b.root.removeView(target)
        b.pbPickerLoading.visibility = View.GONE
        target.stopLoading()
        target.destroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val view = WebView(b.root.context)
        view.setBackgroundColor(ContextCompat.getColor(b.root.context, R.color.bg_primary))
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(false)
        }
        view.addJavascriptInterface(PickerBridge(), YouTubePickerScriptBuilder.BRIDGE_NAME)
        view.webViewClient = PickerWebViewClient()
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                b.pbPickerLoading.progress = newProgress
                b.pbPickerLoading.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
            }
        }
        return view
    }

    private inner class PickerWebViewClient : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            if (request == null || !request.isForMainFrame) return false
            return when (val nav = YouTubePickerPolicy.classify(request.url?.toString())) {
                is PickerNavigation.Pick -> {
                    togglePick(nav.videoId, "")
                    true
                }
                PickerNavigation.Block -> true
                PickerNavigation.Browse -> false
            }
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            setErrorVisible(false)
        }

        override fun onPageCommitVisible(view: WebView?, url: String?) {
            installScript(view)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            installScript(view)
            onHistoryChanged()
        }

        // YouTube switches pages with the History API, which never reaches shouldOverrideUrlLoading.
        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            when (val nav = YouTubePickerPolicy.classify(url)) {
                PickerNavigation.Browse -> lastBrowseUrl = url ?: YouTubePickerPolicy.HOME_URL
                is PickerNavigation.Pick -> {
                    pick(nav.videoId, "")
                    leavePage(view)
                }
                PickerNavigation.Block -> if (url != "about:blank") leavePage(view)
            }
            onHistoryChanged()
        }

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
            if (request?.isForMainFrame == true) setErrorVisible(true)
        }

        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            destroyWebView()
            setErrorVisible(true)
            onHistoryChanged()
            return true
        }

        private fun leavePage(view: WebView?) {
            view?.post {
                if (view !== webView) return@post
                if (view.canGoBack()) view.goBack() else view.loadUrl(YouTubePickerPolicy.HOME_URL)
            }
        }
    }

    private inner class PickerBridge {
        @JavascriptInterface
        fun onVideoTapped(videoId: String?, title: String?) {
            if (videoId == null || !YouTubePickerPolicy.isVideoId(videoId)) return
            b.root.post { togglePick(videoId, title.orEmpty().take(200)) }
        }
    }

    companion object {
        private const val STATE_URL = "youtube_picker_url"
        private const val STATE_IDS = "youtube_picker_ids"
        private const val STATE_TITLES = "youtube_picker_titles"
    }
}
