package com.pgdarksan.ytregistered.data

import org.json.JSONArray

class MemoRepository(private val store: KeyValueStore) {

    fun loadAll(): List<MemoItem> {
        val raw = store.getString(KEY_MEMOS, "")
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val item = MemoItem.fromJson(obj)
                    if (item.body.isNotBlank()) add(item)
                }
            }.sortedByDescending { it.updatedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveAll(items: List<MemoItem>) {
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        store.putString(KEY_MEMOS, arr.toString())
    }

    fun upsert(memo: MemoItem): List<MemoItem> {
        val current = loadAll().toMutableList()
        val idx = current.indexOfFirst { it.id == memo.id }
        val updated = memo.copy(updatedAt = System.currentTimeMillis())
        if (idx >= 0) current[idx] = updated else current.add(0, updated)
        val sorted = current.sortedByDescending { it.updatedAt }
        saveAll(sorted)
        return sorted
    }

    fun delete(id: String): List<MemoItem> {
        val remaining = loadAll().filterNot { it.id == id }
        saveAll(remaining)
        return remaining
    }

    fun search(query: String = ""): List<MemoItem> {
        val q = query.trim().lowercase()
        val all = loadAll()
        if (q.isEmpty()) return all
        return all.filter { it.body.lowercase().contains(q) }
    }

    companion object {
        private const val KEY_MEMOS = "onlysub_memos_v1"
    }
}
