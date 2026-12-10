package com.pgdarksan.ytregistered.network

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.pgdarksan.ytregistered.data.Mp4Quality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer

data class ResolvedStreamPlan(
    val progressiveMp4Url: String?,
    val progressiveContentLength: Long,
    val adaptiveVideoUrl: String?,
    val adaptiveVideoLength: Long,
    val adaptiveAudioUrl: String?,
    val adaptiveAudioLength: Long,
    val userAgent: String,
    val qualityLabel: String
)

object Mp4Downloader {

    private data class ClientSpec(val name: String, val version: String, val userAgent: String)

    private val CLIENTS = listOf(
        ClientSpec(
            "ANDROID_VR",
            "1.60.19",
            "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        ),
        ClientSpec(
            "ANDROID",
            "20.10.38",
            "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"
        )
    )

    fun sanitizeFileName(raw: String, maxLen: Int = 80): String {
        val cleaned = raw
            .replace(Regex("""[\\/:*?"<>|\r\n\t]+"""), "_")
            .replace(Regex("""_+"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.', '_')
        val limited = if (cleaned.length > maxLen) cleaned.substring(0, maxLen).trim().trim('.', '_') else cleaned
        return limited.ifBlank { "video" }
    }

    fun selectBestStreamPlan(
        streamingData: JSONObject,
        quality: Mp4Quality,
        userAgent: String
    ): ResolvedStreamPlan? {
        val formats = streamingData.optJSONArray("formats") ?: JSONArray()
        var bestProgUrl: String? = null
        var bestProgHeight = 0
        var bestProgLen = -1L
        var bestProgLabel = "360p"

        for (i in 0 until formats.length()) {
            val f = formats.optJSONObject(i) ?: continue
            val mime = f.optString("mimeType", "")
            val url = f.optString("url", "")
            if (url.isBlank() || !mime.contains("video/mp4")) continue
            val h = f.optInt("height", 360)
            if (h >= bestProgHeight) {
                bestProgHeight = h
                bestProgUrl = url
                bestProgLen = f.optString("contentLength", "-1").toLongOrNull() ?: -1L
                bestProgLabel = f.optString("qualityLabel", "${h}p")
            }
        }

        if (quality == Mp4Quality.STANDARD_360P && bestProgUrl != null) {
            return ResolvedStreamPlan(
                progressiveMp4Url = bestProgUrl,
                progressiveContentLength = bestProgLen,
                adaptiveVideoUrl = null,
                adaptiveVideoLength = -1L,
                adaptiveAudioUrl = null,
                adaptiveAudioLength = -1L,
                userAgent = userAgent,
                qualityLabel = bestProgLabel
            )
        }

        val adaptive = streamingData.optJSONArray("adaptiveFormats") ?: JSONArray()
        var bestVidUrl: String? = null
        var bestVidHeight = 0
        var bestVidLen = -1L
        var bestVidLabel = ""
        var bestAudUrl: String? = null
        var bestAudBitrate = 0
        var bestAudLen = -1L

        for (i in 0 until adaptive.length()) {
            val f = adaptive.optJSONObject(i) ?: continue
            val mime = f.optString("mimeType", "")
            val url = f.optString("url", "")
            if (url.isBlank()) continue
            if (mime.contains("video/mp4") && mime.contains("avc1")) {
                val h = f.optInt("height", 0)
                if (h in 1..quality.maxHeight && h > bestVidHeight) {
                    bestVidHeight = h
                    bestVidUrl = url
                    bestVidLen = f.optString("contentLength", "-1").toLongOrNull() ?: -1L
                    bestVidLabel = f.optString("qualityLabel", "${h}p")
                }
            } else if (mime.contains("audio/mp4") && mime.contains("mp4a")) {
                val br = f.optInt("bitrate", 0)
                if (br > bestAudBitrate) {
                    bestAudBitrate = br
                    bestAudUrl = url
                    bestAudLen = f.optString("contentLength", "-1").toLongOrNull() ?: -1L
                }
            }
        }

        if (bestVidUrl != null && bestAudUrl != null && bestVidHeight > bestProgHeight) {
            return ResolvedStreamPlan(
                progressiveMp4Url = bestProgUrl,
                progressiveContentLength = bestProgLen,
                adaptiveVideoUrl = bestVidUrl,
                adaptiveVideoLength = bestVidLen,
                adaptiveAudioUrl = bestAudUrl,
                adaptiveAudioLength = bestAudLen,
                userAgent = userAgent,
                qualityLabel = bestVidLabel
            )
        }

        if (bestProgUrl != null) {
            return ResolvedStreamPlan(
                progressiveMp4Url = bestProgUrl,
                progressiveContentLength = bestProgLen,
                adaptiveVideoUrl = null,
                adaptiveVideoLength = -1L,
                adaptiveAudioUrl = null,
                adaptiveAudioLength = -1L,
                userAgent = userAgent,
                qualityLabel = bestProgLabel
            )
        }
        return null
    }

    suspend fun downloadVideoAsMp4(
        context: Context,
        videoId: String,
        title: String,
        channelName: String,
        appFolderName: String,
        quality: Mp4Quality,
        onProgress: (percent: Int, stage: String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        onProgress(0, "ストリーム取得中...")
        val plan = fetchStreamPlan(videoId, quality)
            ?: throw IllegalStateException("この動画のMP4ストリームを取得できませんでした")

        val safeChannel = sanitizeFileName(channelName, 40)
        val safeTitle = sanitizeFileName(title, 70)
        val fileName = "${safeTitle}_${videoId}.mp4"

        val workDir = File(context.cacheDir, "mp4_dl_tmp").apply { mkdirs() }
        val tmpFinal = File(workDir, "final_${videoId}_${System.currentTimeMillis()}.mp4")
        val tmpVideo = File(workDir, "vid_${videoId}_${System.currentTimeMillis()}.mp4")
        val tmpAudio = File(workDir, "aud_${videoId}_${System.currentTimeMillis()}.m4a")

        try {
            val useAdaptiveMux = plan.adaptiveVideoUrl != null && plan.adaptiveAudioUrl != null && quality != Mp4Quality.STANDARD_360P
            var downloadedReady = false

            if (useAdaptiveMux) {
                try {
                    downloadToFileChunked(plan.adaptiveVideoUrl!!, tmpVideo, plan.userAgent, plan.adaptiveVideoLength) { p ->
                        onProgress((p * 0.65).toInt(), "映像DL (${plan.qualityLabel}) ${p}%")
                    }
                    downloadToFileChunked(plan.adaptiveAudioUrl!!, tmpAudio, plan.userAgent, plan.adaptiveAudioLength) { p ->
                        onProgress(65 + (p * 0.20).toInt(), "音声DL ${p}%")
                    }
                    onProgress(86, "MP4結合中...")
                    muxVideoAndAudioToMp4(tmpVideo, tmpAudio, tmpFinal)
                    downloadedReady = tmpFinal.exists() && tmpFinal.length() > 1024
                } catch (e: Exception) {
                    if (plan.progressiveMp4Url == null) throw e
                    tmpFinal.delete()
                }
            }

            if (!downloadedReady) {
                val progUrl = plan.progressiveMp4Url
                    ?: throw IllegalStateException("MP4ダウンロードURLが利用できません")
                downloadToFileChunked(progUrl, tmpFinal, plan.userAgent, plan.progressiveContentLength) { p ->
                    onProgress((p * 0.92).toInt(), "MP4ダウンロード中 ${p}%")
                }
            }

            onProgress(95, "保存中...")
            val savedPath = saveToDownloadsFolder(context, tmpFinal, "$appFolderName/$safeChannel", fileName)
            onProgress(100, "完了")
            savedPath
        } finally {
            tmpFinal.delete()
            tmpVideo.delete()
            tmpAudio.delete()
        }
    }

    private suspend fun fetchStreamPlan(videoId: String, quality: Mp4Quality): ResolvedStreamPlan? {
        for (client in CLIENTS) {
            currentCoroutineContext().ensureActive()
            try {
                val payload = JSONObject().apply {
                    put("videoId", videoId)
                    put(
                        "context",
                        JSONObject().put(
                            "client",
                            JSONObject().apply {
                                put("clientName", client.name)
                                put("clientVersion", client.version)
                                put("hl", "ja")
                                put("gl", "JP")
                            }
                        )
                    )
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                }
                val conn = (URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("User-Agent", client.userAgent)
                }
                val json = try {
                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
                    if (conn.responseCode !in 200..299) continue
                    JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                } finally {
                    conn.disconnect()
                }
                val sd = json.optJSONObject("streamingData") ?: continue
                val plan = selectBestStreamPlan(sd, quality, client.userAgent)
                if (plan != null) return plan
            } catch (_: Exception) {
                continue
            }
        }
        return null
    }

    private suspend fun downloadToFileChunked(
        urlStr: String,
        target: File,
        userAgent: String,
        knownLength: Long,
        onProgress: (Int) -> Unit
    ) {
        val chunkSize = 2L * 1024L * 1024L
        var totalLength = knownLength
        var offset = 0L

        FileOutputStream(target).use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val rangeEnd = if (totalLength > 0) {
                    minOf(offset + chunkSize - 1, totalLength - 1)
                } else {
                    offset + chunkSize - 1
                }
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    connectTimeout = 15000
                    readTimeout = 30000
                    setRequestProperty("User-Agent", userAgent)
                    setRequestProperty("Range", "bytes=$offset-$rangeEnd")
                }
                try {
                    val code = conn.responseCode
                    if (code == 416) break
                    if (code !in 200..299) throw IllegalStateException("ダウンロードエラー HTTP $code")

                    if (totalLength <= 0) {
                        val cr = conn.getHeaderField("Content-Range")
                        val slashIdx = cr?.lastIndexOf('/') ?: -1
                        if (slashIdx > 0) {
                            totalLength = cr!!.substring(slashIdx + 1).trim().toLongOrNull() ?: -1L
                        }
                        if (totalLength <= 0 && code == 200) {
                            totalLength = conn.contentLengthLong
                        }
                    }

                    var chunkBytes = 0L
                    conn.inputStream.use { inp ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = inp.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            offset += read
                            chunkBytes += read
                            if (totalLength > 0) {
                                onProgress(((offset * 100L) / totalLength).toInt().coerceIn(0, 100))
                            }
                        }
                    }
                    if (code == 200) break
                    if (chunkBytes == 0L) break
                    if (totalLength > 0 && offset >= totalLength) break
                } finally {
                    conn.disconnect()
                }
            }
        }
        onProgress(100)
    }

    private fun muxVideoAndAudioToMp4(videoFile: File, audioFile: File, outputFile: File) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            var videoTrackIdx = -1
            var videoFormat: MediaFormat? = null
            for (i in 0 until videoExtractor.trackCount) {
                val fmt = videoExtractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) {
                    videoTrackIdx = i
                    videoFormat = fmt
                    break
                }
            }

            var audioTrackIdx = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until audioExtractor.trackCount) {
                val fmt = audioExtractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    audioTrackIdx = i
                    audioFormat = fmt
                    break
                }
            }

            if (videoTrackIdx < 0 || videoFormat == null || audioTrackIdx < 0 || audioFormat == null) {
                throw IllegalStateException("トラック解析に失敗しました")
            }

            videoExtractor.selectTrack(videoTrackIdx)
            audioExtractor.selectTrack(audioTrackIdx)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outVideoTrack = muxer.addTrack(videoFormat)
            val outAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()

            fun copyTrack(extractor: MediaExtractor, outTrack: Int) {
                while (true) {
                    val sampleSize = extractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = extractor.sampleTime
                    info.flags = extractor.sampleFlags
                    muxer.writeSampleData(outTrack, buffer, info)
                    extractor.advance()
                }
            }

            copyTrack(videoExtractor, outVideoTrack)
            copyTrack(audioExtractor, outAudioTrack)
        } finally {
            try { muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { videoExtractor.release() } catch (_: Exception) {}
            try { audioExtractor.release() } catch (_: Exception) {}
        }
    }

    private fun saveToDownloadsFolder(
        context: Context,
        sourceFile: File,
        subFolder: String,
        fileName: String
    ): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val relPath = "${Environment.DIRECTORY_DOWNLOADS}/$subFolder"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "video/mp4")
                put(MediaStore.Downloads.RELATIVE_PATH, relPath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Downloadフォルダへの保存先を作成できませんでした")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { inp -> inp.copyTo(out, 64 * 1024) }
                } ?: throw IllegalStateException("出力ストリームを開けませんでした")
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            return "$relPath/$fileName"
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), subFolder)
            dir.mkdirs()
            val dest = File(dir, fileName)
            FileInputStream(sourceFile).use { inp ->
                FileOutputStream(dest).use { out -> inp.copyTo(out, 64 * 1024) }
            }
            return dest.absolutePath
        }
    }
}
