package com.pgdarksan.ytregistered.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.pgdarksan.ytregistered.logic.MemoTextHelper
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Manages in-app voice dictation via Android's [SpeechRecognizer] (works inside dialogs,
 * bottom sheets, and screen-pinned lock mode without leaving the activity) with optional
 * fallback to [RecognizerIntent.ACTION_RECOGNIZE_SPEECH].
 */
class VoiceInputManager(
    private val activity: AppCompatActivity,
    private val onBeforeExternalActivity: (() -> Unit)? = null
) {

    private data class Request(
        val targetRef: WeakReference<EditText>,
        val multiline: Boolean,
        val allowExternalFallback: Boolean,
        val onStartedListening: (() -> Unit)?,
        val onStateChanged: (isListening: Boolean, statusText: String?) -> Unit
    )

    private var speechRecognizer: SpeechRecognizer? = null
    private var activeRequest: Request? = null
    private var pendingPermissionRequest: Request? = null
    private var fallbackTargetRequest: Request? = null
    private var isListening = false
    private var stopRequestedByUser = false
    private var lastPartialText = ""

    private val permissionLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val req = pendingPermissionRequest
        pendingPermissionRequest = null
        if (req == null) return@registerForActivityResult
        if (granted) {
            startRecognition(req)
        } else {
            req.onStateChanged(false, null)
            Toast.makeText(activity, "音声入力にはマイク権限が必要です", Toast.LENGTH_SHORT).show()
        }
    }

    private val fallbackSpeechLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val req = fallbackTargetRequest
        fallbackTargetRequest = null
        if (req == null) return@registerForActivityResult
        req.onStateChanged(false, null)
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) {
                insertIntoTarget(req, spoken)
            }
        }
    }

    fun toggle(
        target: EditText,
        multiline: Boolean = true,
        allowExternalFallback: Boolean = true,
        onStartedListening: (() -> Unit)? = null,
        onStateChanged: (isListening: Boolean, statusText: String?) -> Unit
    ) {
        if (isListening && activeRequest?.targetRef?.get() === target) {
            stopListening()
            return
        }
        if (isListening) {
            cancel()
        }

        val req = Request(
            targetRef = WeakReference(target),
            multiline = multiline,
            allowExternalFallback = allowExternalFallback,
            onStartedListening = onStartedListening,
            onStateChanged = onStateChanged
        )

        val hasAudioPermission = ContextCompat.checkSelfPermission(
            activity,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasAudioPermission) {
            pendingPermissionRequest = req
            onBeforeExternalActivity?.invoke()
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        startRecognition(req)
    }

    fun stopListening() {
        if (!isListening) return
        stopRequestedByUser = true
        activeRequest?.onStateChanged(true, "音声を確定中...")
        try {
            speechRecognizer?.stopListening()
        } catch (_: Exception) {
            commitPartialAndFinish()
        }
    }

    fun cancelForTarget(target: EditText) {
        if (activeRequest?.targetRef?.get() === target) {
            cancel()
        }
        if (pendingPermissionRequest?.targetRef?.get() === target) {
            pendingPermissionRequest = null
        }
        if (fallbackTargetRequest?.targetRef?.get() === target) {
            fallbackTargetRequest = null
        }
    }

    fun cancel() {
        val prev = activeRequest
        activeRequest = null
        isListening = false
        stopRequestedByUser = false
        lastPartialText = ""
        destroyRecognizer()
        prev?.onStateChanged(false, null)
    }

    fun onActivityPause() {
        if (isListening) {
            cancel()
        }
    }

    fun onActivityDestroy() {
        pendingPermissionRequest = null
        fallbackTargetRequest = null
        cancel()
    }

    private fun startRecognition(req: Request) {
        if (activity.isFinishing || activity.isDestroyed) return

        if (SpeechRecognizer.isRecognitionAvailable(activity)) {
            startInAppSpeechRecognizer(req)
            return
        }

        if (req.allowExternalFallback) {
            launchExternalFallback(req)
        } else {
            req.onStateChanged(false, null)
            Toast.makeText(
                activity,
                "アプリ内音声認識が利用できません（Google音声サービスを有効にしてください）",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun startInAppSpeechRecognizer(req: Request) {
        destroyRecognizer()
        val recognizer = try {
            SpeechRecognizer.createSpeechRecognizer(activity)
        } catch (_: Exception) {
            null
        }
        if (recognizer == null) {
            if (req.allowExternalFallback) {
                launchExternalFallback(req)
            } else {
                req.onStateChanged(false, null)
                Toast.makeText(activity, "音声認識の初期化に失敗しました", Toast.LENGTH_SHORT).show()
            }
            return
        }

        speechRecognizer = recognizer
        activeRequest = req
        isListening = true
        stopRequestedByUser = false
        lastPartialText = ""

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (activeRequest !== req) return
                req.onStateChanged(true, "音声入力中... 話してください")
            }

            override fun onBeginningOfSpeech() {
                if (activeRequest !== req) return
                req.onStateChanged(true, "音声を聞き取っています...")
            }

            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                if (activeRequest !== req) return
                req.onStateChanged(true, "音声を変換中...")
            }

            override fun onError(error: Int) {
                if (activeRequest !== req) return
                val wasManualStop = stopRequestedByUser
                val partial = lastPartialText
                finishSession()
                if (wasManualStop && partial.isNotBlank()) {
                    insertIntoTarget(req, partial)
                    return
                }
                if (wasManualStop && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_CLIENT)) {
                    return
                }
                val msg = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH -> "音声を聞き取れませんでした"
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "音声が検出されませんでした"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "マイク権限を許可してください"
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ネットワークエラーで音声認識できませんでした"
                    SpeechRecognizer.ERROR_AUDIO -> "マイクの録音に失敗しました"
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "音声認識が使用中です。もう一度お試しください"
                    else -> null
                }
                if (msg != null) {
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                }
            }

            override fun onResults(results: Bundle?) {
                if (activeRequest !== req) return
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val spoken = matches?.firstOrNull()?.takeIf { it.isNotBlank() } ?: lastPartialText
                finishSession()
                if (spoken.isNotBlank()) {
                    insertIntoTarget(req, spoken)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (activeRequest !== req) return
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val partial = matches?.firstOrNull().orEmpty().trim()
                if (partial.isNotEmpty()) {
                    lastPartialText = partial
                    req.onStateChanged(true, "認識中: $partial")
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = buildRecognizerIntent()
        req.onStartedListening?.invoke()
        req.onStateChanged(true, "音声入力を準備中...")
        try {
            recognizer.startListening(intent)
        } catch (_: Exception) {
            finishSession()
            if (req.allowExternalFallback) {
                launchExternalFallback(req)
            } else {
                Toast.makeText(activity, "音声認識を開始できませんでした", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun launchExternalFallback(req: Request) {
        val intent = buildRecognizerIntent().apply {
            putExtra(RecognizerIntent.EXTRA_PROMPT, "メモを音声で入力")
        }
        val canHandle = intent.resolveActivity(activity.packageManager) != null
        if (!canHandle) {
            req.onStateChanged(false, null)
            Toast.makeText(activity, "音声認識サービスが見つかりません", Toast.LENGTH_SHORT).show()
            return
        }
        req.onStartedListening?.invoke()
        fallbackTargetRequest = req
        req.onStateChanged(true, "音声入力中...")
        onBeforeExternalActivity?.invoke()
        try {
            fallbackSpeechLauncher.launch(intent)
        } catch (_: Exception) {
            fallbackTargetRequest = null
            req.onStateChanged(false, null)
            Toast.makeText(activity, "音声入力を起動できませんでした", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildRecognizerIntent(): Intent {
        val localeTag = Locale.getDefault().toLanguageTag().ifBlank { "ja-JP" }
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, activity.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
        }
    }

    private fun insertIntoTarget(req: Request, spoken: String) {
        val target = req.targetRef.get() ?: return
        val existing = target.text?.toString().orEmpty()
        val (merged, cursor) = MemoTextHelper.insertSpokenText(
            existing = existing,
            selectionStart = target.selectionStart,
            selectionEnd = target.selectionEnd,
            spoken = spoken,
            multiline = req.multiline
        )
        target.setText(merged)
        target.setSelection(cursor.coerceIn(0, merged.length))
        target.requestFocus()
    }

    private fun commitPartialAndFinish() {
        val req = activeRequest
        val partial = lastPartialText
        finishSession()
        if (req != null && partial.isNotBlank()) {
            insertIntoTarget(req, partial)
        }
    }

    private fun finishSession() {
        val prev = activeRequest
        activeRequest = null
        isListening = false
        stopRequestedByUser = false
        lastPartialText = ""
        destroyRecognizer()
        prev?.onStateChanged(false, null)
    }

    private fun destroyRecognizer() {
        try {
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
    }

    companion object {
        fun applyButtonState(button: com.google.android.material.button.MaterialButton, listening: Boolean) {
            val ctx = button.context
            if (listening) {
                button.text = "停止"
                button.backgroundTintList = android.content.res.ColorStateList.valueOf(
                    ContextCompat.getColor(ctx, com.pgdarksan.ytregistered.R.color.accent_danger)
                )
                button.setTextColor(android.graphics.Color.WHITE)
                button.iconTint = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
                button.strokeWidth = 0
            } else {
                button.text = "音声"
                button.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
                val primary = ContextCompat.getColor(ctx, com.pgdarksan.ytregistered.R.color.text_primary)
                button.setTextColor(primary)
                button.iconTint = android.content.res.ColorStateList.valueOf(primary)
                button.strokeColor = android.content.res.ColorStateList.valueOf(
                    ContextCompat.getColor(ctx, com.pgdarksan.ytregistered.R.color.border_subtle)
                )
                button.strokeWidth = (1 * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(1)
            }
        }
    }
}
