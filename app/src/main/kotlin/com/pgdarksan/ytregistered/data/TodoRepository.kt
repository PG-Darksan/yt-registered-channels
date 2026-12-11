package com.pgdarksan.ytregistered.data

import org.json.JSONArray
import java.time.LocalDate

object TodoGatePolicy {
    fun shouldShowGate(
        frequency: TodoGateFrequency,
        lastConfirmedEpochMs: Long,
        lastConfirmedDate: String,
        nowEpochMs: Long,
        todayDate: String
    ): Boolean {
        return when (frequency) {
            TodoGateFrequency.OFF -> false
            TodoGateFrequency.EVERY_TIME -> true
            TodoGateFrequency.ONCE_PER_DAY -> lastConfirmedDate != todayDate
            else -> lastConfirmedEpochMs <= 0L || (nowEpochMs - lastConfirmedEpochMs) >= frequency.intervalMs
        }
    }
}

class TodoRepository(
    private val store: KeyValueStore,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val todayProvider: () -> String = { LocalDate.now().toString() }
) {

    fun loadAll(): List<TodoItem> {
        val raw = store.getString(KEY_TODOS, "")
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val item = TodoItem.fromJson(obj)
                    if (item.text.isNotBlank()) add(item)
                }
            }.sortedWith(
                compareBy<TodoItem> { it.done }
                    .thenByDescending { it.createdAt }
            )
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveAll(items: List<TodoItem>) {
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        store.putString(KEY_TODOS, arr.toString())
    }

    fun add(text: String): List<TodoItem> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return loadAll()
        val list = loadAll().toMutableList()
        list.add(0, TodoItem(text = trimmed, done = false, createdAt = nowProvider()))
        saveAll(list)
        return loadAll()
    }

    fun toggleDone(id: String): List<TodoItem> {
        val updated = loadAll().map {
            if (it.id == id) it.copy(done = !it.done) else it
        }
        saveAll(updated)
        return loadAll()
    }

    fun updateText(id: String, newText: String): List<TodoItem> {
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) return loadAll()
        val updated = loadAll().map {
            if (it.id == id) it.copy(text = trimmed) else it
        }
        saveAll(updated)
        return loadAll()
    }

    fun delete(id: String): List<TodoItem> {
        val remaining = loadAll().filterNot { it.id == id }
        saveAll(remaining)
        return loadAll()
    }

    fun clearCompleted(): List<TodoItem> {
        val remaining = loadAll().filterNot { it.done }
        saveAll(remaining)
        return loadAll()
    }

    fun loadFrequency(): TodoGateFrequency =
        TodoGateFrequency.fromCode(store.getString(KEY_FREQUENCY, TodoGateFrequency.EVERY_TIME.code))

    fun saveFrequency(frequency: TodoGateFrequency) {
        store.putString(KEY_FREQUENCY, frequency.code)
    }

    fun shouldShowGate(): Boolean {
        val freq = loadFrequency()
        val lastMs = store.getString(KEY_LAST_CONFIRMED_MS, "0").toLongOrNull() ?: 0L
        val lastDate = store.getString(KEY_LAST_CONFIRMED_DATE, "")
        return TodoGatePolicy.shouldShowGate(
            frequency = freq,
            lastConfirmedEpochMs = lastMs,
            lastConfirmedDate = lastDate,
            nowEpochMs = nowProvider(),
            todayDate = todayProvider()
        )
    }

    fun markGateConfirmed() {
        store.putString(KEY_LAST_CONFIRMED_MS, nowProvider().toString())
        store.putString(KEY_LAST_CONFIRMED_DATE, todayProvider())
    }

    companion object {
        private const val KEY_TODOS = "onlysub_todos_v1"
        private const val KEY_FREQUENCY = "onlysub_todo_gate_freq_v1"
        private const val KEY_LAST_CONFIRMED_MS = "onlysub_todo_gate_last_ms_v1"
        private const val KEY_LAST_CONFIRMED_DATE = "onlysub_todo_gate_last_date_v1"
    }
}
