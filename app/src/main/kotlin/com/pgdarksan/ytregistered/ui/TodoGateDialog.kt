package com.pgdarksan.ytregistered.ui

import android.app.Activity
import android.app.Dialog
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.pgdarksan.ytregistered.R
import com.pgdarksan.ytregistered.data.TodoGateFrequency
import com.pgdarksan.ytregistered.data.TodoRepository
import com.pgdarksan.ytregistered.databinding.DialogTodoGateBinding

object TodoGateDialog {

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
        repo: TodoRepository,
        isGateMode: Boolean,
        onFrequencyChanged: (() -> Unit)? = null,
        onDismissed: (() -> Unit)? = null
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (activeDialog?.isShowing == true) return

        val dialog = Dialog(activity, R.style.Theme_OnlySub)
        val b = DialogTodoGateBinding.inflate(LayoutInflater.from(activity))
        dialog.setContentView(b.root)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            WindowCompat.setDecorFitsSystemWindows(this, false)
        }
        dialog.setCancelable(!isGateMode)
        dialog.setCanceledOnTouchOutside(false)

        val dp = { v: Int -> (v * activity.resources.displayMetrics.density).toInt() }
        ViewCompat.setOnApplyWindowInsetsListener(b.todoGateRoot) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottom = maxOf(bars.bottom, ime.bottom)
            v.setPadding(dp(16) + bars.left, dp(14) + bars.top, dp(16) + bars.right, dp(14) + bottom)
            insets
        }

        b.tvTodoGateTitle.text = if (isGateMode) "まず ToDo を確認" else "ToDo リスト"
        b.tvTodoGateSub.text = if (isGateMode) {
            "動画を見る前にやることを確認しましょう"
        } else {
            "やることを整理・チェックできます"
        }
        b.btnTodoConfirmProceed.text = if (isGateMode) "確認して動画を見る" else "閉じる"

        lateinit var adapter: TodoAdapter

        fun updateFrequencyButton() {
            val freq = repo.loadFrequency()
            b.btnTodoGateFrequency.text = "頻度: ${freq.shortLabel}"
        }

        fun refresh() {
            val all = repo.loadAll()
            val remaining = all.count { !it.done }
            val completed = all.count { it.done }
            b.tvTodoCountSummary.text = "未完了 ${remaining} 件 / 完了 ${completed} 件"
            b.btnClearCompletedTodos.visibility = if (completed > 0) View.VISIBLE else View.GONE
            b.tvTodoEmpty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
            b.rvTodos.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
            adapter.submit(all)
            if (isGateMode) {
                b.btnTodoConfirmProceed.text = if (remaining > 0) {
                    "未完了 ${remaining}件 を確認して動画を見る"
                } else {
                    "確認して動画を見る"
                }
            }
        }

        adapter = TodoAdapter(
            onToggleDone = { item ->
                repo.toggleDone(item.id)
                refresh()
            },
            onEdit = { item ->
                val input = EditText(activity).apply {
                    setText(item.text)
                    setSelection(text?.length ?: 0)
                }
                AlertDialog.Builder(activity)
                    .setTitle("ToDo を編集")
                    .setView(input)
                    .setPositiveButton("保存") { _, _ ->
                        repo.updateText(item.id, input.text?.toString().orEmpty())
                        refresh()
                    }
                    .setNegativeButton("キャンセル", null)
                    .show()
            },
            onDelete = { item ->
                repo.delete(item.id)
                refresh()
            }
        )

        b.rvTodos.layoutManager = LinearLayoutManager(activity)
        b.rvTodos.adapter = adapter

        val addCurrentTodo = {
            val text = b.etNewTodo.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) {
                repo.add(text)
                b.etNewTodo.text?.clear()
                refresh()
            }
        }
        b.btnAddTodo.setOnClickListener { addCurrentTodo() }
        b.etNewTodo.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                addCurrentTodo()
                true
            } else false
        }

        b.btnClearCompletedTodos.setOnClickListener {
            repo.clearCompleted()
            refresh()
        }

        b.btnTodoGateFrequency.setOnClickListener {
            showFrequencyPicker(activity, repo) {
                updateFrequencyButton()
                onFrequencyChanged?.invoke()
            }
        }

        b.btnTodoConfirmProceed.setOnClickListener {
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
        ViewCompat.requestApplyInsets(b.todoGateRoot)
    }

    fun showFrequencyPicker(
        activity: Activity,
        repo: TodoRepository,
        onSelected: (TodoGateFrequency) -> Unit
    ) {
        val options = TodoGateFrequency.entries.toTypedArray()
        val labels = options.map { it.label }.toTypedArray()
        val currentIdx = options.indexOf(repo.loadFrequency()).coerceAtLeast(0)

        AlertDialog.Builder(activity)
            .setTitle("起動時 ToDo の表示頻度")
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
