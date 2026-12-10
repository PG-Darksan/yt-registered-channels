package com.pgdarksan.ytregistered.data

import com.pgdarksan.ytregistered.logic.TimeFormatter
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MemoRepository(private val store: KeyValueStore) {

    fun loadAll(): List<MemoItem> {
        val raw = store.getString(KEY_MEMOS, "")
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(MemoItem.fromJson(obj))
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

    fun filter(
        query: String = "",
        tagFilter: String = "",
        onlyWithVideo: Boolean = false,
        videoIdFilter: String? = null
    ): List<MemoItem> {
        val q = query.trim().lowercase()
        val t = tagFilter.trim()
        return loadAll().filter { memo ->
            val matchQ = if (q.isEmpty()) true else {
                memo.title.lowercase().contains(q) ||
                    memo.body.lowercase().contains(q) ||
                    memo.videoTitle.lowercase().contains(q) ||
                    memo.channelName.lowercase().contains(q) ||
                    memo.tag.lowercase().contains(q)
            }
            val matchT = if (t.isEmpty()) true else memo.tag == t
            val matchV = if (!onlyWithVideo) true else memo.videoId.isNotBlank()
            val matchVid = if (videoIdFilter.isNullOrBlank()) true else memo.videoId == videoIdFilter
            matchQ && matchT && matchV && matchVid
        }
    }

    fun exportMarkdown(items: List<MemoItem> = loadAll()): String {
        if (items.isEmpty()) return "# OnlySub メモ一覧\n\n（メモはまだありません）\n"
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.JAPAN)
        val sb = StringBuilder()
        sb.append("# OnlySub メモ一覧\n\n")
        for (m in items) {
            val heading = m.title.ifBlank { m.videoTitle.ifBlank { "無題のメモ" } }
            sb.append("## ").append(heading)
            if (m.tag.isNotBlank()) sb.append(" [").append(m.tag).append("]")
            sb.append("\n")
            sb.append("- 更新: ").append(fmt.format(Date(m.updatedAt))).append("\n")
            if (m.videoId.isNotBlank()) {
                val ts = if (m.timestampSeconds >= 0) " @ ${TimeFormatter.formatTimestamp(m.timestampSeconds)}" else ""
                val url = if (m.timestampSeconds > 0) {
                    "https://m.youtube.com/watch?v=${m.videoId}&t=${m.timestampSeconds}s"
                } else {
                    "https://m.youtube.com/watch?v=${m.videoId}"
                }
                val ch = if (m.channelName.isNotBlank()) " [${m.channelName}]" else ""
                sb.append("- 動画: ").append(m.videoTitle.ifBlank { url }).append(ch).append(ts).append(" (").append(url).append(")\n")
            }
            sb.append("\n").append(m.body.trim()).append("\n\n---\n\n")
        }
        return sb.toString()
    }

    companion object {
        private const val KEY_MEMOS = "onlysub_memos_v1"
        val DEFAULT_TAGS = listOf("学び", "要点", "アイデア", "後で見る", "重要")
    }
}
