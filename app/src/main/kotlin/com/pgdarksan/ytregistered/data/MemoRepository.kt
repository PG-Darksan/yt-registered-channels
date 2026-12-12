package com.pgdarksan.ytregistered.data

import org.json.JSONArray
import java.time.LocalDate
import java.util.UUID

object MemoGatePolicy {
    fun shouldShowGate(
        frequency: MemoGateFrequency,
        lastConfirmedEpochMs: Long,
        lastConfirmedDate: String,
        nowEpochMs: Long,
        todayDate: String
    ): Boolean {
        return when (frequency) {
            MemoGateFrequency.OFF -> false
            MemoGateFrequency.EVERY_TIME -> true
            MemoGateFrequency.ONCE_PER_DAY -> lastConfirmedDate != todayDate
            else -> lastConfirmedEpochMs <= 0L || (nowEpochMs - lastConfirmedEpochMs) >= frequency.intervalMs
        }
    }
}

class MemoRepository(
    private val store: KeyValueStore,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val todayProvider: () -> String = { LocalDate.now().toString() }
) {

    fun loadAll(): List<MemoItem> {
        ensureLegacyTodosMigrated()
        return sortItems(parseMemosRaw(store.getString(KEY_MEMOS, "")))
    }

    fun saveAll(items: List<MemoItem>) {
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        store.putString(KEY_MEMOS, arr.toString())
    }

    fun add(body: String): List<MemoItem> {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return loadAll()
        return upsert(MemoItem(body = trimmed, done = false, updatedAt = nowProvider()))
    }

    fun upsert(memo: MemoItem): List<MemoItem> {
        val trimmed = memo.body.trim()
        if (trimmed.isEmpty()) return loadAll()
        val current = loadAll().toMutableList()
        val idx = current.indexOfFirst { it.id == memo.id }
        val updated = memo.copy(body = trimmed, updatedAt = nowProvider())
        if (idx >= 0) current[idx] = updated else current.add(0, updated)
        val sorted = sortItems(current)
        saveAll(sorted)
        return sorted
    }

    fun toggleDone(id: String): List<MemoItem> {
        val updated = loadAll().map {
            if (it.id == id) it.copy(done = !it.done) else it
        }
        val sorted = sortItems(updated)
        saveAll(sorted)
        return sorted
    }

    fun delete(id: String): List<MemoItem> {
        val remaining = loadAll().filterNot { it.id == id }
        saveAll(remaining)
        return remaining
    }

    fun clearCompleted(): List<MemoItem> {
        val remaining = loadAll().filterNot { it.done }
        saveAll(remaining)
        return remaining
    }

    fun search(query: String = ""): List<MemoItem> {
        val q = query.trim().lowercase()
        val all = loadAll()
        if (q.isEmpty()) return all
        return all.filter { it.body.lowercase().contains(q) }
    }

    fun loadFrequency(): MemoGateFrequency =
        MemoGateFrequency.fromCode(store.getString(KEY_FREQUENCY, MemoGateFrequency.EVERY_TIME.code))

    fun saveFrequency(frequency: MemoGateFrequency) {
        store.putString(KEY_FREQUENCY, frequency.code)
    }

    fun shouldShowGate(): Boolean {
        val freq = loadFrequency()
        val lastMs = store.getString(KEY_LAST_CONFIRMED_MS, "0").toLongOrNull() ?: 0L
        val lastDate = store.getString(KEY_LAST_CONFIRMED_DATE, "")
        return MemoGatePolicy.shouldShowGate(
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

    private fun ensureLegacyTodosMigrated() {
        if (store.getBoolean(KEY_LEGACY_TODOS_MIGRATED, false)) return
        val rawTodos = store.getString(KEY_LEGACY_TODOS, "")
        if (rawTodos.isNotBlank()) {
            val existing = parseMemosRaw(store.getString(KEY_MEMOS, "")).toMutableList()
            val existingIds = existing.mapTo(HashSet()) { it.id }
            val migrated = parseLegacyTodosRaw(rawTodos)
            var changed = false
            migrated.forEach { item ->
                if (existingIds.add(item.id)) {
                    existing.add(item)
                    changed = true
                }
            }
            if (changed) {
                saveAll(sortItems(existing))
            }
        }
        store.putBoolean(KEY_LEGACY_TODOS_MIGRATED, true)
    }

    private fun parseMemosRaw(raw: String): List<MemoItem> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val item = MemoItem.fromJson(obj)
                    if (item.body.isNotBlank()) add(item)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseLegacyTodosRaw(raw: String): List<MemoItem> {
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val text = obj.optString("text", "").trim()
                    if (text.isBlank()) continue
                    add(
                        MemoItem(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            body = text,
                            done = obj.optBoolean("done", false),
                            updatedAt = obj.optLong("createdAt", nowProvider())
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun sortItems(items: List<MemoItem>): List<MemoItem> =
        items.sortedWith(
            compareBy<MemoItem> { it.done }
                .thenByDescending { it.updatedAt }
        )

    companion object {
        private const val KEY_MEMOS = "onlysub_memos_v1"
        private const val KEY_LEGACY_TODOS = "onlysub_todos_v1"
        private const val KEY_LEGACY_TODOS_MIGRATED = "onlysub_todos_migrated_to_memos_v1"
        private const val KEY_FREQUENCY = "onlysub_todo_gate_freq_v1"
        private const val KEY_LAST_CONFIRMED_MS = "onlysub_todo_gate_last_ms_v1"
        private const val KEY_LAST_CONFIRMED_DATE = "onlysub_todo_gate_last_date_v1"
    }
}
