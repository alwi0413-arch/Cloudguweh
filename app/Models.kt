package com.pribadi.teledrive.data

import org.json.JSONArray
import org.json.JSONObject

const val CHUNK_SIZE_BYTES: Long = 19L * 1024L * 1024L // 19 MB (aman di bawah batas 20 MB Bot API)

enum class FileCategory(val id: String, val label: String) {
    DOCUMENT("document", "Dokumen"),
    IMAGE("image", "Foto & Media"),
    VIDEO("video", "Video"),
    AUDIO("audio", "Audio"),
    ARCHIVE("archive", "Arsip");

    companion object {
        fun fromId(id: String): FileCategory =
            entries.firstOrNull { it.id == id } ?: DOCUMENT

        fun detect(fileName: String, mimeType: String? = null): FileCategory {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            val mime = mimeType?.lowercase().orEmpty()
            return when {
                mime.startsWith("image/") || ext in listOf("jpg", "jpeg", "png", "gif", "webp", "bmp") -> IMAGE
                mime.startsWith("video/") || ext in listOf("mp4", "mkv", "mov", "avi", "webm") -> VIDEO
                mime.startsWith("audio/") || ext in listOf("mp3", "wav", "ogg", "m4a", "flac") -> AUDIO
                ext in listOf("zip", "rar", "7z", "tar", "gz") -> ARCHIVE
                else -> DOCUMENT
            }
        }
    }
}

data class FileChunk(
    val index: Int,
    val name: String,
    val sizeBytes: Long,
    val telegramFileId: String,
    val telegramMessageId: Long? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("index", index)
        put("name", name)
        put("size", sizeBytes)
        put("telegramFileId", telegramFileId)
        if (telegramMessageId != null) put("telegramMessageId", telegramMessageId)
    }

    companion object {
        fun fromJson(obj: JSONObject): FileChunk = FileChunk(
            index = obj.optInt("index", 1),
            name = obj.optString("name", "part"),
            sizeBytes = obj.optLong("size", 0L),
            telegramFileId = obj.optString("telegramFileId", ""),
            telegramMessageId = if (obj.has("telegramMessageId") && !obj.isNull("telegramMessageId")) obj.optLong("telegramMessageId") else null
        )
    }
}

data class DriveFolder(
    val id: String,
    val name: String,
    val colorKey: String = "sky",
    val topicId: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("colorKey", colorKey)
        if (topicId != null) put("topicId", topicId)
        put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): DriveFolder = DriveFolder(
            id = obj.optString("id", "f_${System.currentTimeMillis()}"),
            name = obj.optString("name", "Folder"),
            colorKey = obj.optString("colorKey", "sky"),
            topicId = if (obj.has("topicId") && !obj.isNull("topicId")) obj.optLong("topicId") else null,
            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
        )
    }
}

data class DriveFile(
    val id: String,
    val name: String,
    val ext: String,
    val category: FileCategory,
    val sizeBytes: Long,
    val folderId: String? = null,
    val starred: Boolean = false,
    val trashed: Boolean = false,
    val caption: String = "",
    val telegramFileId: String = "",
    val telegramMessageId: Long? = null,
    val chunked: Boolean = false,
    val chunks: List<FileChunk> = emptyList(),
    val source: String = "Demo",
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("ext", ext)
        put("category", category.id)
        put("size", sizeBytes)
        put("folderId", folderId ?: JSONObject.NULL)
        put("starred", starred)
        put("trashed", trashed)
        put("caption", caption)
        put("telegramFileId", telegramFileId)
        if (telegramMessageId != null) put("telegramMessageId", telegramMessageId)
        put("chunked", chunked)
        if (chunks.isNotEmpty()) {
            val cArr = JSONArray()
            chunks.forEach { cArr.put(it.toJson()) }
            put("chunks", cArr)
        }
        put("source", source)
        put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): DriveFile {
            val rawFolder = if (obj.isNull("folderId")) null else obj.optString("folderId").takeIf { it.isNotBlank() }
            val name = obj.optString("name", "file")
            val cArr = obj.optJSONArray("chunks")
            val chunkList = if (cArr != null) {
                (0 until cArr.length()).map { FileChunk.fromJson(cArr.getJSONObject(it)) }
            } else emptyList()
            return DriveFile(
                id = obj.optString("id", "file_${System.currentTimeMillis()}"),
                name = name,
                ext = obj.optString("ext", name.substringAfterLast('.', "").lowercase()),
                category = FileCategory.fromId(obj.optString("category", "document")),
                sizeBytes = obj.optLong("size", 0L),
                folderId = rawFolder,
                starred = obj.optBoolean("starred", false),
                trashed = obj.optBoolean("trashed", false),
                caption = obj.optString("caption", ""),
                telegramFileId = obj.optString("telegramFileId", ""),
                telegramMessageId = if (obj.has("telegramMessageId") && !obj.isNull("telegramMessageId")) obj.optLong("telegramMessageId") else null,
                chunked = obj.optBoolean("chunked", chunkList.size > 1),
                chunks = chunkList,
                source = obj.optString("source", "Telegram"),
                createdAt = obj.optLong("createdAt", System.currentTimeMillis())
            )
        }
    }
}

data class BotSettings(
    val liveMode: Boolean = false,
    val botToken: String = "",
    val chatId: String = ""
) {
    val isReady: Boolean
        get() = liveMode && botToken.isNotBlank() && chatId.isNotBlank()
}

data class DriveSnapshot(
    val folders: List<DriveFolder>,
    val files: List<DriveFile>
) {
    fun toJsonString(): String {
        val root = JSONObject()
        root.put("app", "TeleDrive Pribadi")
        root.put("exportedAt", System.currentTimeMillis())
        val folderArr = JSONArray()
        folders.forEach { folderArr.put(it.toJson()) }
        root.put("folders", folderArr)
        val fileArr = JSONArray()
        files.forEach { fileArr.put(it.toJson()) }
        root.put("files", fileArr)
        return root.toString(2)
    }

    companion object {
        fun fromJsonString(raw: String): DriveSnapshot {
            val root = JSONObject(raw)
            val folderArr = root.optJSONArray("folders") ?: JSONArray()
            val fileArr = root.optJSONArray("files") ?: JSONArray()
            val folders = (0 until folderArr.length()).map { DriveFolder.fromJson(folderArr.getJSONObject(it)) }
            val files = (0 until fileArr.length()).map { DriveFile.fromJson(fileArr.getJSONObject(it)) }
            return DriveSnapshot(folders, files)
        }
    }
}
