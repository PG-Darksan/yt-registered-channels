package com.pgdarksan.ytregistered.ui

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.pgdarksan.ytregistered.R
import com.pgdarksan.ytregistered.data.MemoGateFrequency
import com.pgdarksan.ytregistered.data.MemoRepository
import com.pgdarksan.ytregistered.databinding.DialogMemoGateBinding

object MemoGateDialog {

    private var activeDialog: Dialog? = null
    private var activeOwnerActivity: Activity? = null
    private var activeIsGateMode: Boolean = false

    fun isShowing(): Boolean = activeDialog?.isShowing == true

    fun dismissForActivityDestroy(activity: Activity): Boolean {
        if (activeOwnerActivity !== activity) return false
        val wasGate = activeIsGateMode && activeDialog?.isShowing == true
        try {
            activeDialog?.setOnDismissListener(null)
            activeDialog?.dismiss()
        } catch (_: Exception) {
        }
        activeDialog = null
        activeOwnerActivity = null
        activeIsGateMode = false
        return wasGate
    }

    fun show(
        activity: Activity,
        repo: MemoRepository,
        isGateMode: Boolean,
        voiceInputManager: VoiceInputManager? = null,
        onChanged: (() -> Unit)? = null,
        onFrequencyChanged: (() -> Unit)? = null,
        onDismissed: (() -> Unit)? = null
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (activeDialog?.isShowing == true) return

        val dialog = Dialog(activity, R.style.Theme_OnlySub)
        val b = DialogMemoGateBinding.inflate(LayoutInflater.from(activity))
        dialog.setContentView(b.root)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            WindowCompat.setDecorFitsSystemWindows(this, false)
        }
        dialog.setCancelable(!isGateMode)
        dialog.setCanceledOnTouchOutside(false)

        val dp = { v: Int -> (v * activity.resources.displayMetrics.density).toInt() }
        ViewCompat.setOnApplyWindowInsetsListener(b.memoGateRoot) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottom = maxOf(bars.bottom, ime.bottom)
            v.setPadding(dp(16) + bars.left, dp(14) + bars.top, dp(16) + bars.right, dp(14) + bottom)
            insets
        }

        b.tvMemoGateTitle.text = if (isGateMode) "まずメモを確認" else "メモ"
        b.tvMemoGateSub.text = if (isGateMode) {
            "動画を見る前にメモを確認しましょう"
        } else {
            "メモの確認・追加・完了チェックができます"
        }
        b.btnMemoGateConfirmProceed.text = if (isGateMode) "確認して動画を見る" else "閉じる"

        lateinit var adapter: MemoAdapter

        fun updateFrequencyButton() {
            val freq = repo.loadFrequency()
            b.btnMemoGateFrequency.text = "頻度: ${freq.shortLabel}"
        }

        fun refresh() {
            val all = repo.loadAll()
            val remaining = all.count { !it.done }
            val completed = all.count { it.done }
            b.tvMemoGateCountSummary.text = "未完了 ${remaining} 件 / 完了 ${completed} 件"
            b.btnClearCompletedMemosGate.visibility = if (completed > 0) View.VISIBLE else View.GONE
            b.tvMemoGateEmpty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
            b.rvMemoGate.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
            adapter.submit(all)
            if (isGateMode) {
                b.btnMemoGateConfirmProceed.text = if (remaining > 0) {
                    "未完了 ${remaining}件 を確認して動画を見る"
                } else {
                    "確認して動画を見る"
                }
            }
            onChanged?.invoke()
        }

        adapter = MemoAdapter(
            onToggleDone = { item ->
                repo.toggleDone(item.id)
                refresh()
            },
            onCopy = { item ->
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Memo", item.body))
                Toast.makeText(activity, "コピーしました", Toast.LENGTH_SHORT).show()
            },
            onEdit = { item ->
                MemoEditorBottomSheet.show(
                    context = activity,
                    existing = item,
                    voiceInputManager = voiceInputManager
                ) { updated ->
                    repo.upsert(updated)
                    refresh()
                }
            },
            onDelete = { item ->
                repo.delete(item.id)
                refresh()
            }
        )

        b.rvMemoGate.layoutManager = LinearLayoutManager(activity)
        b.rvMemoGate.adapter = adapter

        if (voiceInputManager != null) {
            b.btnGateMemoVoice.visibility = View.VISIBLE
            VoiceInputManager.applyButtonState(b.btnGateMemoVoice, listening = false)
            b.btnGateMemoVoice.setOnClickListener {
                voiceInputManager.toggle(
                    target = b.etNewMemoGate,
                    multiline = false,
                    allowExternalFallback = true
                ) { listening, statusText ->
                    VoiceInputManager.applyButtonState(b.btnGateMemoVoice, listening)
                    if (!statusText.isNullOrBlank()) {
                        b.tvGateVoiceStatus.visibility = View.VISIBLE
                        b.tvGateVoiceStatus.text = statusText
                    } else {
                        b.tvGateVoiceStatus.visibility = View.GONE
                    }
                }
            }
        } else {
            b.btnGateMemoVoice.visibility = View.GONE
        }

        val addCurrentMemo = {
            voiceInputManager?.cancelForTarget(b.etNewMemoGate)
            val text = b.etNewMemoGate.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) {
                repo.add(text)
                b.etNewMemoGate.text?.clear()
                refresh()
            }
        }
        b.btnAddMemoGate.setOnClickListener { addCurrentMemo() }
        b.etNewMemoGate.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                addCurrentMemo()
                true
            } else false
        }

        b.btnClearCompletedMemosGate.setOnClickListener {
            repo.clearCompleted()
            refresh()
        }

        b.btnMemoGateFrequency.setOnClickListener {
            showFrequencyPicker(activity, repo) {
                updateFrequencyButton()
                onFrequencyChanged?.invoke()
            }
        }

        b.btnMemoGateConfirmProceed.setOnClickListener {
            voiceInputManager?.cancelForTarget(b.etNewMemoGate)
            if (isGateMode) {
                repo.markGateConfirmed()
            }
            dialog.dismiss()
        }

        dialog.setOnKeyListener { _, keyCode, event ->
            if (isGateMode && keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                activity.moveTaskToBack(true)
                true
            } else {
                false
            }
        }

        dialog.setOnDismissListener {
            voiceInputManager?.cancelForTarget(b.etNewMemoGate)
            if (activeDialog === dialog) {
                activeDialog = null
                activeOwnerActivity = null
                activeIsGateMode = false
            }
            onDismissed?.invoke()
        }

        updateFrequencyButton()
        refresh()
        activeDialog = dialog
        activeOwnerActivity = activity
        activeIsGateMode = isGateMode
        dialog.show()
        ViewCompat.requestApplyInsets(b.memoGateRoot)
    }

    fun showFrequencyPicker(
        activity: Activity,
        repo: MemoRepository,
        onSelected: (MemoGateFrequency) -> Unit
    ) {
        val options = MemoGateFrequency.entries.toTypedArray()
        val labels = options.map { it.label }.toTypedArray()
        val currentIdx = options.indexOf(repo.loadFrequency()).coerceAtLeast(0)

        AlertDialog.Builder(activity)
            .setTitle("起動時メモの表示頻度")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                val chosen = options[which]
                repo.saveFrequency(chosen)
                onSelected(chosen)
                dialog.dismiss()
            }
            .setNegativeButton("閉じる", null)
            .show()
    }
}
