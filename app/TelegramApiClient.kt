package com.pribadi.teledrive.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class TelegramApiClient {
    companion object {
        const val PARALLEL_CHUNKS = 3
        private const val MAX_RETRIES = 3
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    data class ChunkedUploadResult(
        val fileName: String,
        val totalSizeBytes: Long,
        val mimeType: String?,
        val primaryFileId: String,
        val primaryMessageId: Long?,
        val chunks: List<FileChunk>
    )

    data class IncomingUpdateItem(
        val file: DriveFile,
        val topicId: Long?,
        val topicName: String?
    )

    suspend fun testConnection(botToken: String, chatId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val token = botToken.trim()
            if (token.isEmpty()) error("Bot Token belum diisi.")

            val meReq = Request.Builder().url("https://api.telegram.org/bot$token/getMe").build()
            val meBody = client.newCall(meReq).execute().use { it.body?.string().orEmpty() }
            val meJson = JSONObject(meBody)
            if (!meJson.optBoolean("ok")) error(meJson.optString("description", "Token tidak valid."))
            val username = meJson.getJSONObject("result").optString("username", "bot")

            val trimmedChat = chatId.trim()
            if (trimmedChat.isNotEmpty()) {
                val encoded = URLEncoder.encode(trimmedChat, "UTF-8")
                val chatReq = Request.Builder().url("https://api.telegram.org/bot$token/getChat?chat_id=$encoded").build()
                val chatBody = client.newCall(chatReq).execute().use { it.body?.string().orEmpty() }
                val chatJson = JSONObject(chatBody)
                val chatLabel = if (chatJson.optBoolean("ok")) {
                    chatJson.getJSONObject("result").optString("title", trimmedChat)
                } else {
                    "Peringatan Chat ID: ${chatJson.optString("description", "tidak ditemukan")}"
                }
                "Terhubung sebagai @$username · $chatLabel"
            } else {
                "Terhubung sebagai @$username"
            }
        }
    }

    /**
     * Streaming Parallel Auto-Chunking Upload (maks. 3 chunk paralel × 19 MB):
     * - Membaca input stream bertahap dengan buffer 64 KB.
     * - Maks. 3 file cache sementara aktif bersamaan (Semaphore(3)).
     * - Retry otomatis jika Telegram mengembalikan HTTP 429 (rate limit).
     * - Hasil diurutkan berdasarkan index sehingga penggabungan tetap akurat.
     */
    suspend fun sendDocumentChunked(
        context: Context,
        botToken: String,
        chatId: String,
        uri: Uri,
        caption: String,
        topicId: Long?,
        onProgress: (status: String, fraction: Float) -> Unit
    ): Result<ChunkedUploadResult> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val token = botToken.trim()
            val target = chatId.trim()
            val fileName = queryFileName(resolver, uri) ?: "file_${System.currentTimeMillis()}"
            val mimeType = resolver.getType(uri) ?: "application/octet-stream"
            val declaredSize = queryFileSize(resolver, uri)
            val estTotalChunks = if (declaredSize > 0L) {
                ((declaredSize + CHUNK_SIZE_BYTES - 1) / CHUNK_SIZE_BYTES).toInt().coerceAtLeast(1)
            } else 1

            val semaphore = Semaphore(PARALLEL_CHUNKS)
            val completedCount = AtomicInteger(0)
            var totalBytes = 0L

            val uploadedChunks = coroutineScope {
                val jobs = mutableListOf<Deferred<FileChunk>>()

                resolver.openInputStream(uri)?.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var chunkIndex = 1

                    while (true) {
                        // Tahan di sini jika sudah ada 3 chunk aktif di cache/jaringan
                        semaphore.acquire()
                        val tempFile = File(context.cacheDir, "teledrive_up_${System.nanoTime()}_$chunkIndex.tmp")
                        var chunkBytesWritten = 0L
                        var eof = false

                        try {
                            FileOutputStream(tempFile).use { out ->
                                while (chunkBytesWritten < CHUNK_SIZE_BYTES) {
                                    val toRead = minOf(buffer.size.toLong(), CHUNK_SIZE_BYTES - chunkBytesWritten).toInt()
                                    val read = input.read(buffer, 0, toRead)
                                    if (read == -1) {
                                        eof = true
                                        break
                                    }
                                    out.write(buffer, 0, read)
                                    chunkBytesWritten += read
                                }
                            }
                        } catch (t: Throwable) {
                            tempFile.delete()
                            semaphore.release()
                            throw t
                        }

                        if (chunkBytesWritten == 0L && eof) {
                            tempFile.delete()
                            semaphore.release()
                            break
                        }

                        totalBytes += chunkBytesWritten
                        val currentIndex = chunkIndex
                        val currentSize = chunkBytesWritten
                        val isMulti = estTotalChunks > 1 || !eof
                        val partName = if (isMulti) {
                            "$fileName.part${currentIndex.toString().padStart(3, '0')}"
                        } else fileName
                        val labelTotal = if (estTotalChunks >= currentIndex) "$estTotalChunks" else "?"
                        val chunkCaption = if (isMulti) {
                            "[TeleDrive Chunk $currentIndex/$labelTotal] $fileName" + if (caption.isNotBlank()) " · $caption" else ""
                        } else caption

                        val job = async(Dispatchers.IO) {
                            try {
                                val chunk = uploadSingleChunkWithRetry(
                                    token = token,
                                    chatId = target,
                                    tempFile = tempFile,
                                    partName = partName,
                                    mimeType = mimeType,
                                    caption = chunkCaption,
                                    topicId = topicId,
                                    chunkIndex = currentIndex,
                                    chunkSize = currentSize
                                )
                                val done = completedCount.incrementAndGet()
                                val denom = estTotalChunks.coerceAtLeast(done)
                                onProgress(
                                    "Mengunggah paralel (${PARALLEL_CHUNKS} jalur): $done/$denom selesai...",
                                    done.toFloat() / denom.toFloat()
                                )
                                chunk
                            } finally {
                                if (tempFile.exists()) tempFile.delete()
                                semaphore.release()
                            }
                        }
                        jobs.add(job)
                        chunkIndex++
                        if (eof) break
                    }
                } ?: error("Tidak bisa membaca file dari perangkat.")

                jobs.awaitAll().sortedBy { it.index }
            }

            if (uploadedChunks.isEmpty()) error("File kosong (0 byte).")

            onProgress("Selesai (${uploadedChunks.size} bagian)!", 1f)
            ChunkedUploadResult(
                fileName = fileName,
                totalSizeBytes = totalBytes,
                mimeType = mimeType,
                primaryFileId = uploadedChunks.first().telegramFileId,
                primaryMessageId = uploadedChunks.first().telegramMessageId,
                chunks = uploadedChunks
            )
        }
    }

    private suspend fun uploadSingleChunkWithRetry(
        token: String,
        chatId: String,
        tempFile: File,
        partName: String,
        mimeType: String,
        caption: String,
        topicId: Long?,
        chunkIndex: Int,
        chunkSize: Long
    ): FileChunk {
        var lastError: Throwable? = null
        for (attempt in 1..MAX_RETRIES) {
            try {
                val bodyBuilder = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("chat_id", chatId)
                    .addFormDataPart("document", partName, tempFile.asRequestBody(mimeType.toMediaTypeOrNull()))

                if (topicId != null) {
                    bodyBuilder.addFormDataPart("message_thread_id", topicId.toString())
                }
                if (caption.isNotBlank()) {
                    bodyBuilder.addFormDataPart("caption", caption.trim())
                }

                val request = Request.Builder()
                    .url("https://api.telegram.org/bot$token/sendDocument")
                    .post(bodyBuilder.build())
                    .build()

                val responseBody = client.newCall(request).execute().use { it.body?.string().orEmpty() }
                val json = JSONObject(responseBody)
                if (!json.optBoolean("ok")) {
                    val code = json.optInt("error_code", 0)
                    if (code == 429 && attempt < MAX_RETRIES) {
                        val retryAfterSec = json.optJSONObject("parameters")?.optLong("retry_after", 3L) ?: 3L
                        delay(retryAfterSec * 1000L)
                        continue
                    }
                    error(json.optString("description", "Gagal mengunggah bagian $chunkIndex."))
                }

                val result = json.getJSONObject("result")
                val msgId = if (result.has("message_id")) result.optLong("message_id") else null
                val doc = result.optJSONObject("document")
                val video = result.optJSONObject("video")
                val audio = result.optJSONObject("audio")
                val photos = result.optJSONArray("photo")
                val fileId = doc?.optString("file_id")
                    ?: video?.optString("file_id")
                    ?: audio?.optString("file_id")
                    ?: photos?.takeIf { it.length() > 0 }?.getJSONObject(photos.length() - 1)?.optString("file_id")
                    ?: error("Telegram tidak mengembalikan file_id.")

                return FileChunk(
                    index = chunkIndex,
                    name = partName,
                    sizeBytes = chunkSize,
                    telegramFileId = fileId,
                    telegramMessageId = msgId
                )
            } catch (t: Throwable) {
                lastError = t
                if (attempt < MAX_RETRIES) delay(attempt * 1500L)
            }
        }
        throw lastError ?: IllegalStateException("Gagal mengunggah bagian $chunkIndex.")
    }

    /**
     * Streaming Parallel Download & Merge ke disk (maks. 3 chunk paralel):
     * Mengunduh hingga 3 bagian bersamaan ke file cache sementara, lalu menggabungkannya secara berurutan
     * (sortedBy index) langsung ke folder Downloads perangkat menggunakan buffer 64 KB.
     */
    suspend fun downloadAndMergeToDisk(
        context: Context,
        botToken: String,
        driveFile: DriveFile,
        onProgress: (status: String, fraction: Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val token = botToken.trim()
            val targetChunks = if (driveFile.chunks.isNotEmpty()) {
                driveFile.chunks.sortedBy { it.index }
            } else {
                listOf(FileChunk(1, driveFile.name, driveFile.sizeBytes, driveFile.telegramFileId))
            }

            val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: File(context.filesDir, "downloads")
            if (!baseDir.exists()) baseDir.mkdirs()
            val outFile = File(baseDir, driveFile.name)

            val tempDir = File(context.cacheDir, "teledrive_dl_${System.currentTimeMillis()}")
            tempDir.mkdirs()

            try {
                val semaphore = Semaphore(PARALLEL_CHUNKS)
                val completed = AtomicInteger(0)

                val partFiles: List<Pair<Int, File>> = coroutineScope {
                    targetChunks.map { chunk ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                val partFile = File(tempDir, "part_${chunk.index}.tmp")
                                downloadSingleChunkWithRetry(token, chunk, partFile)
                                val done = completed.incrementAndGet()
                                onProgress(
                                    "Mengunduh paralel (${PARALLEL_CHUNKS} jalur): $done/${targetChunks.size}...",
                                    (done.toFloat() / targetChunks.size.toFloat()) * 0.9f
                                )
                                chunk.index to partFile
                            }
                        }
                    }.awaitAll().sortedBy { it.first }
                }

                onProgress("Menggabungkan ${partFiles.size} bagian ke disk...", 0.92f)
                FileOutputStream(outFile).use { fos ->
                    val buffer = ByteArray(64 * 1024)
                    partFiles.forEach { (_, partFile) ->
                        FileInputStream(partFile).use { fis ->
                            while (true) {
                                val read = fis.read(buffer)
                                if (read == -1) break
                                fos.write(buffer, 0, read)
                            }
                        }
                        partFile.delete()
                    }
                }
            } finally {
                tempDir.deleteRecursively()
            }

            onProgress("Selesai digabung!", 1f)
            outFile
        }
    }

    private suspend fun downloadSingleChunkWithRetry(token: String, chunk: FileChunk, outFile: File) {
        var lastError: Throwable? = null
        for (attempt in 1..MAX_RETRIES) {
            try {
                val encoded = URLEncoder.encode(chunk.telegramFileId, "UTF-8")
                val metaReq = Request.Builder().url("https://api.telegram.org/bot$token/getFile?file_id=$encoded").build()
                val metaBody = client.newCall(metaReq).execute().use { it.body?.string().orEmpty() }
                val metaJson = JSONObject(metaBody)
                if (!metaJson.optBoolean("ok")) {
                    val code = metaJson.optInt("error_code", 0)
                    if (code == 429 && attempt < MAX_RETRIES) {
                        val retryAfterSec = metaJson.optJSONObject("parameters")?.optLong("retry_after", 3L) ?: 3L
                        delay(retryAfterSec * 1000L)
                        continue
                    }
                    error(metaJson.optString("description", "Gagal mengambil bagian ${chunk.index} (maks. 20 MB/bagian)."))
                }
                val filePath = metaJson.getJSONObject("result").optString("file_path")
                if (filePath.isBlank()) error("file_path kosong untuk bagian ${chunk.index}.")

                val binReq = Request.Builder().url("https://api.telegram.org/file/bot$token/$filePath").build()
                client.newCall(binReq).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code} saat mengunduh bagian ${chunk.index}.")
                    val stream = resp.body?.byteStream() ?: error("Stream kosong.")
                    FileOutputStream(outFile).use { fos ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = stream.read(buffer)
                            if (read == -1) break
                            fos.write(buffer, 0, read)
                        }
                    }
                }
                return
            } catch (t: Throwable) {
                lastError = t
                if (outFile.exists()) outFile.delete()
                if (attempt < MAX_RETRIES) delay(attempt * 1500L)
            }
        }
        throw lastError ?: IllegalStateException("Gagal mengunduh bagian ${chunk.index}.")
    }

    suspend fun getUpdatesFiles(botToken: String, chatId: String): Result<List<IncomingUpdateItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val token = botToken.trim()
            val targetChat = chatId.trim()
            val req = Request.Builder().url("https://api.telegram.org/bot$token/getUpdates?limit=50").build()
            val body = client.newCall(req).execute().use { it.body?.string().orEmpty() }
            val json = JSONObject(body)
            if (!json.optBoolean("ok")) error(json.optString("description", "Gagal mengambil update bot."))

            val arr = json.optJSONArray("result") ?: return@runCatching emptyList()
            val out = mutableListOf<IncomingUpdateItem>()
            for (i in 0 until arr.length()) {
                val upd = arr.getJSONObject(i)
                val msg = upd.optJSONObject("channel_post") ?: upd.optJSONObject("message") ?: continue
                val msgChatId = msg.optJSONObject("chat")?.optLong("id")?.toString().orEmpty()
                if (targetChat.isNotEmpty() && msgChatId != targetChat) continue

                val doc = msg.optJSONObject("document")
                val video = msg.optJSONObject("video")
                val audio = msg.optJSONObject("audio")
                val photos = msg.optJSONArray("photo")
                val photo = if (photos != null && photos.length() > 0) photos.getJSONObject(photos.length() - 1) else null

                val mediaObj = doc ?: video ?: audio ?: photo ?: continue
                val fileId = mediaObj.optString("file_id").takeIf { it.isNotBlank() } ?: continue
                val msgId = msg.optLong("message_id")
                val fileName = doc?.optString("file_name")
                    ?: video?.optString("file_name")
                    ?: audio?.optString("file_name")
                    ?: "Telegram_Media_$msgId.${if (photo != null) "jpg" else "bin"}"
                val mime = doc?.optString("mime_type") ?: video?.optString("mime_type") ?: audio?.optString("mime_type")
                val size = mediaObj.optLong("file_size", 0L)
                val dateMs = msg.optLong("date", System.currentTimeMillis() / 1000L) * 1000L
                val topicId = if (msg.has("message_thread_id") && !msg.isNull("message_thread_id")) msg.optLong("message_thread_id") else null
                val topicName = msg.optJSONObject("reply_to_message")
                    ?.optJSONObject("forum_topic_created")
                    ?.optString("name")
                    ?.takeIf { it.isNotBlank() }

                out.add(
                    IncomingUpdateItem(
                        file = DriveFile(
                            id = "tg_${msgId}_${fileId.take(6)}",
                            name = fileName,
                            ext = fileName.substringAfterLast('.', "").lowercase(),
                            category = FileCategory.detect(fileName, mime),
                            sizeBytes = size,
                            caption = msg.optString("caption", ""),
                            telegramFileId = fileId,
                            telegramMessageId = msgId,
                            source = "Telegram",
                            createdAt = dateMs
                        ),
                        topicId = topicId,
                        topicName = topicName
                    )
                )
            }
            out
        }
    }

    private fun queryFileName(resolver: ContentResolver, uri: Uri): String? {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return null
    }

    private fun queryFileSize(resolver: ContentResolver, uri: Uri): Long {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !cursor.isNull(idx)) return cursor.getLong(idx)
            }
        }
        return 0L
    }
}
