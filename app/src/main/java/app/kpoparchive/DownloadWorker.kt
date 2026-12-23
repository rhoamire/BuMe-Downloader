package app.kpoparchive

import android.content.ContentValues
import android.content.Context
import android.util.Log
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import androidx.work.WorkerParameters
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import org.json.JSONObject

class DownloadWorker(ctx: Context, params: WorkerParameters): CoroutineWorker(ctx, params) {
    private val dao = (applicationContext as ArchiveApp).db.dao()
    private val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val safeRequest = if (request.url.host != chain.call().request().url.host) {
                request.newBuilder().removeHeader("Cookie").removeHeader("Authorization").build()
            } else request
            chain.proceed(safeRequest)
        }.build()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        var next = dao.nextPost() ?: return@withContext Result.success()
        val notification = DownloadNotification(applicationContext)
        try {
            setForeground(notification.info("Preparing downloads"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            // Android can decline promotion after a background restart. Keep the scheduled job.
            Log.w(TAG, "Foreground promotion unavailable", e)
        }
        applicationContext.cacheDir.listFiles()?.filter {
            it.name.startsWith("archive-") && it.name.endsWith(".part")
        }?.forEach(File::delete)
        while (true) {
            ensureActive()
            if (dao.start(next.id) == 1) {
                try {
                    notification.update("Preparing " + next.platform.replace('_', ' ').lowercase())
                    downloadPost(next, notification)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val failed = dao.finish(next.id, "FAILED", e.message ?: "Download failed") == 1
                    if (failed) Log.e(TAG, "Post ${next.id} failed", e)
                    if (failed && next.platform.startsWith("INSTAGRAM")) {
                        next.batchId?.let { dao.stopInstagramBatch(it, next.id,
                            "Instagram batch stopped after an earlier error. Retry this link separately.") }
                    }
                }
            }
            next = dao.nextPost() ?: break
        }
        Result.success()
    }

    private suspend fun downloadPost(savedPost: PostEntity, notification: DownloadNotification) {
        val postId = savedPost.id
        Log.i(TAG, "Starting archive work for post $postId")
        dao.resetInterrupted(postId)
        val stream = savedPost.platform in setOf("YOUTUBE", "YOUTUBE_AUDIO", "TIKTOK")
        var resolved: List<ExtractedMedia>? = null
        var images = dao.imagesFor(postId)
        if (images.isEmpty()) {
            if (dao.postStatus(postId) != "DOWNLOADING") return
            val media = savedPost.resolve(applicationContext, sessionHeaders = stream)
            currentCoroutineContext().ensureActive()
            val identified = savedPost.identified(media)
            val app = applicationContext as ArchiveApp
            app.db.withTransaction {
                if (dao.postStatus(postId) != "DOWNLOADING") return@withTransaction
                dao.identify(postId, identified.url, identified.platform, identified.author, identified.published)
                dao.addImages(identified.rows(media))
            }
            images = dao.imagesFor(postId)
            resolved = media
        }
        if (dao.postStatus(postId) != "DOWNLOADING") return
        var done = 0
        Log.i(TAG, "Post $postId has ${images.size} media task(s)")
        val instagram = savedPost.platform.startsWith("INSTAGRAM")
        val refreshed by lazy { runCatching { PostExtractor.extract(savedPost.url) } }
        for (queuedImage in images) {
            if (queuedImage.state == "COMPLETE" || queuedImage.state == "DUPLICATE") { done++; continue }
            currentCoroutineContext().ensureActive()
            if (dao.postStatus(postId) != "DOWNLOADING") return
            notification.update("Saving file ${done + 1} of ${images.size}", done, images.size)
            var image = queuedImage
            var temp: File? = null
            val scratchFiles = mutableListOf<File>()
            try {
                if (dao.imageState(image.id, "DOWNLOADING", 0) == 0) return
                if (instagram && resolved == null && savedPost.retryRequested) {
                    val fresh = image.matchRefresh(refreshed.getOrThrow(), images.size)
                    image = image.copy(sourceUrl = fresh.url, requestHeadersJson = fresh.headersJson,
                        audioSourceUrl = fresh.audioUrl, audioHeadersJson = fresh.audioHeadersJson,
                        mediaType = fresh.mediaType, expectsAudio = image.expectsAudio || fresh.expectsAudio,
                        expectedWidth = maxOf(image.expectedWidth, fresh.width),
                        expectedHeight = maxOf(image.expectedHeight, fresh.height))
                }
                if (stream) {
                    val fresh = (resolved ?: savedPost.resolve(applicationContext, sessionHeaders = true)).single()
                    image = image.copy(sourceUrl = fresh.url, requestHeadersJson = fresh.headersJson, audioSourceUrl = fresh.audioUrl,
                        audioHeadersJson = fresh.audioHeadersJson, mediaType = fresh.mediaType,
                        filename = image.filename.substringBeforeLast('.') + "." + fresh.extension)
                    dao.refreshFilename(image.id, image.filename, image.mediaType)
                }
                if (instagram) {
                    // Also sanitize pending rows created by an older build.
                    image = image.copy(
                        requestHeadersJson = PostExtractor.publicHeaders(image.requestHeadersJson),
                        audioHeadersJson = PostExtractor.publicHeaders(image.audioHeadersJson),
                    )
                }
                if (image.audioSourceUrl != null) {
                    val videoTemp = File.createTempFile("archive-video-", ".part", applicationContext.cacheDir)
                    val audioTemp = File.createTempFile("archive-audio-", ".part", applicationContext.cacheDir)
                    scratchFiles += videoTemp
                    scratchFiles += audioTemp
                    temp = File.createTempFile("archive-merged-", ".mp4", applicationContext.cacheDir)
                    temp!!.delete()
                    downloadToFile(image.sourceUrl, image.requestHeadersJson, videoTemp, image.id, postId, 0, 45)
                    downloadToFile(image.audioSourceUrl, image.audioHeadersJson, audioTemp, image.id, postId, 45, 45)
                    mergeVideoAndAudio(videoTemp, audioTemp, temp!!)
                    checkRunning(postId)
                    dao.imageState(image.id, "DOWNLOADING", 95)
                } else {
                    temp = File.createTempFile("archive-", ".part", applicationContext.cacheDir)
                    downloadToFile(image.sourceUrl, image.requestHeadersJson, temp!!, image.id, postId)
                }
                val file = temp ?: throw ExtractionException("Temporary download was not created")
                if (file.length() == 0L) throw ExtractionException("Empty image file")
                if (instagram) {
                    val extension = InstagramFile.verify(file, image)
                    val name = image.filename.substringBeforeLast('.') + "." + extension
                    if (name != queuedImage.filename || image.mediaType != queuedImage.mediaType) {
                        image = image.copy(filename = name)
                        dao.refreshFilename(image.id, image.filename, image.mediaType)
                    }
                }
                val digest = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { input -> val buffer = ByteArray(64 * 1024); var n: Int; while (input.read(buffer).also { n = it } != -1) digest.update(buffer, 0, n) }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                val ext = image.filename.substringAfterLast('.', "jpg").lowercase()
                val mime = if (image.mediaType == "AUDIO") {
                    when (ext) { "webm" -> "audio/webm"; "m4a", "mp4" -> "audio/mp4"; "opus", "ogg" -> "audio/ogg"; else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "audio/mp4" }
                } else MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                    ?: if (image.mediaType.startsWith("VIDEO")) "video/mp4" else "image/jpeg"
                val selectedTree = applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("tree", null)?.let(android.net.Uri::parse)
                checkRunning(postId)
                val savedUri = if (selectedTree != null) {
                    val root = DocumentFile.fromTreeUri(applicationContext, selectedTree) ?: throw ExtractionException("Selected folder is unavailable")
                    val outputFile = root.createFile(mime, image.filename) ?: throw ExtractionException("Could not create image in selected folder")
                    try { copy(file, outputFile.uri, postId) } catch (e: Exception) { outputFile.delete(); throw e }; outputFile.uri
                } else {
                    val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, image.filename); put(MediaStore.MediaColumns.MIME_TYPE, mime); put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/BuMe Downloader"); put(MediaStore.MediaColumns.IS_PENDING, 1) }
                    val uri = applicationContext.contentResolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: throw ExtractionException("Could not create a file in Downloads")
                    try { copy(file, uri, postId); applicationContext.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) } catch (e: Exception) { applicationContext.contentResolver.delete(uri, null, null); throw e }; uri
                }
                if (dao.imageState(image.id, "COMPLETE", 100, uri = savedUri.toString(), hash = hash) == 0) {
                    // Cancellation won the race after the last write, before this file was committed.
                    if (selectedTree == null) applicationContext.contentResolver.delete(savedUri, null, null)
                    else DocumentFile.fromSingleUri(applicationContext, savedUri)?.delete()
                    return
                }
                done++
            } catch (e: StopPost) {
                dao.imageState(image.id, "PENDING")
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (dao.postStatus(postId) == "CANCELLED") return
                Log.e(TAG, "Media task ${image.id} failed (${image.mediaType})", e)
                dao.imageState(image.id, "FAILED", error = e.message ?: "Download failed")
            }
            finally { temp?.delete(); scratchFiles.forEach(File::delete) }
            setProgress(androidx.work.workDataOf("done" to done, "total" to images.size))
        }
        val failed = dao.imagesFor(postId).count { it.state == "FAILED" }
        dao.finish(postId, if (failed == 0) "COMPLETE" else "PARTIAL", if (failed > 0) "$failed item(s) failed" else null)
    }

    private suspend fun checkRunning(id: Long) {
        currentCoroutineContext().ensureActive()
        if (dao.postStatus(id) != "DOWNLOADING") throw StopPost()
    }

    private suspend fun copy(file: File, uri: android.net.Uri, postId: Long) {
        val output = applicationContext.contentResolver.openOutputStream(uri) ?: throw ExtractionException("Could not open the destination file")
        output.use {
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                var chunks = 0
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    if (chunks++ % 64 == 0) checkRunning(postId)
                    output.write(buffer, 0, size)
                }
            }
        }
    }

    private suspend fun downloadToFile(
        url: String, headersJson: String?, destination: File, imageId: Long, postId: Long,
        progressStart: Int = 0, progressRange: Int = 99,
    ) {
        val requestBuilder = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36")
        headersJson?.let { json -> runCatching {
            val headers = JSONObject(json)
            headers.keys().forEach { key -> headers.optString(key).takeIf(String::isNotBlank)?.let { requestBuilder.header(key, it) } }
        } }
        val host = android.net.Uri.parse(url).host.orEmpty()
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val chunked = host == "googlevideo.com" || host.endsWith(".googlevideo.com")
        var total = 0L
        var lastUpdate = 0L
        var expectedLength = -1L
        destination.outputStream().use { output ->
        do {
        val builder = requestBuilder.build().newBuilder()
        if (chunked) builder.header("Range", "bytes=$total-${total + 10 * 1024 * 1024 - 1}").header("Accept-Encoding", "identity")
        val before = total
        val call = client.newCall(builder.build())
        val transfers = (applicationContext as ArchiveApp).activeTransfers
        transfers[postId] = call
        try {
        checkRunning(postId)
        call.execute().use { response ->
            if (!response.isSuccessful) throw ExtractionException("Media server returned HTTP ${response.code}")
            val body = response.body ?: throw ExtractionException("Empty media response")
            if (response.code == 206) {
                val range = Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(response.header("Content-Range").orEmpty())
                    ?: throw ExtractionException("Media server returned an invalid byte range")
                if (range.groupValues[1].toLong() != total) throw ExtractionException("Media server returned the wrong byte range")
                expectedLength = range.groupValues[3].toLong()
            } else {
                if (total > 0L) throw ExtractionException("Media server stopped supporting range downloads")
                expectedLength = body.contentLength()
            }
            body.byteStream().use { input ->
                val buffer = ByteArray(64 * 1024); var count: Int
                while (input.read(buffer).also { count = it } != -1) {
                    if (isStopped) throw CancellationException("Worker interrupted")
                    output.write(buffer, 0, count); total += count
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastUpdate < 300) continue
                    lastUpdate = now
                    checkRunning(postId)
                    val fraction = if (expectedLength > 0) (total * progressRange / expectedLength).toInt() else 0
                    val progress = (progressStart + fraction).coerceIn(progressStart, progressStart + progressRange)
                    dao.imageState(imageId, "DOWNLOADING", progress)
                    setProgress(androidx.work.workDataOf("image" to imageId, "progress" to progress))
                }
            }
            if (body.contentLength() >= 0 && total - before != body.contentLength()) throw ExtractionException("Media transfer ended before the complete response arrived")
            if (response.code != 206) {
                if (expectedLength >= 0 && total != expectedLength) throw ExtractionException("Media transfer was interrupted")
                expectedLength = total
            }
        }
        } finally { transfers.remove(postId, call) }
        if (total == before) throw ExtractionException("Media server returned an empty chunk")
        } while (chunked && total < expectedLength)
        }
        if (expectedLength >= 0 && total != expectedLength) throw ExtractionException("Media transfer was incomplete")
        checkRunning(postId)
        dao.imageState(imageId, "DOWNLOADING", progressStart + progressRange)
        Log.i(TAG, "Transferred media $imageId: $total bytes in ${android.os.SystemClock.elapsedRealtime() - startedAt} ms, chunked=$chunked")
    }

    private fun mergeVideoAndAudio(video: File, audio: File, output: File) {
        val arguments = arrayOf(
            "-y", "-i", video.absolutePath, "-i", audio.absolutePath,
            "-map", "0:v:0", "-map", "1:a:0", "-c", "copy", "-movflags", "+faststart", output.absolutePath,
        )
        val session = FFmpegKit.executeWithArguments(arguments)
        if (!ReturnCode.isSuccess(session.returnCode)) {
            throw ExtractionException("FFmpeg could not merge this Reel's audio and video streams (code ${session.returnCode}).")
        }
        if (!output.isFile || output.length() == 0L) throw ExtractionException("FFmpeg returned success but produced an empty Reel file.")
    }

    private class StopPost: Exception()

    companion object { private const val TAG = "ArchiveDownloadWorker" }
}
