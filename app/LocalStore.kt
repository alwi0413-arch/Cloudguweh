package com.pribadi.teledrive.data

import android.content.Context

class LocalStore(context: Context) {
    private val prefs = context.getSharedPreferences("teledrive_pribadi_prefs", Context.MODE_PRIVATE)

    fun loadSettings(): BotSettings = BotSettings(
        liveMode = prefs.getBoolean("live_mode", false),
        botToken = prefs.getString("bot_token", "").orEmpty(),
        chatId = prefs.getString("chat_id", "").orEmpty()
    )

    fun saveSettings(settings: BotSettings) {
        prefs.edit()
            .putBoolean("live_mode", settings.liveMode)
            .putString("bot_token", settings.botToken.trim())
            .putString("chat_id", settings.chatId.trim())
            .apply()
    }

    fun loadSnapshot(): DriveSnapshot {
        val raw = prefs.getString("index_json", null)
        if (raw.isNullOrBlank()) return defaultSnapshot()
        return runCatching { DriveSnapshot.fromJsonString(raw) }.getOrElse { defaultSnapshot() }
    }

    fun saveSnapshot(snapshot: DriveSnapshot) {
        prefs.edit().putString("index_json", snapshot.toJsonString()).apply()
    }

    private fun defaultSnapshot(): DriveSnapshot {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        return DriveSnapshot(
            folders = listOf(
                DriveFolder("f_docs", "Dokumen Pribadi", "sky", now - day * 10),
                DriveFolder("f_media", "Foto & Media", "emerald", now - day * 7),
                DriveFolder("f_archive", "Arsip & Backup", "indigo", now - day * 3)
            ),
            files = listOf(
                DriveFile(
                    id = "demo_1",
                    name = "Scan_KTP_Backup.pdf",
                    ext = "pdf",
                    category = FileCategory.DOCUMENT,
                    sizeBytes = 1_420_500L,
                    folderId = "f_docs",
                    starred = true,
                    caption = "penting, identitas",
                    telegramFileId = "BQACAgUAAxkBAAIDemo01KTP",
                    source = "Demo",
                    createdAt = now - day * 6
                ),
                DriveFile(
                    id = "demo_2",
                    name = "Foto_Bromo_Sunrise.jpg",
                    ext = "jpg",
                    category = FileCategory.IMAGE,
                    sizeBytes = 3_840_200L,
                    folderId = "f_media",
                    starred = true,
                    caption = "liburan, jawa timur",
                    telegramFileId = "AgACAgUAAxkBAAIDemo02Bromo",
                    source = "Demo",
                    createdAt = now - day * 4
                ),
                DriveFile(
                    id = "demo_3",
                    name = "Backup_Setting_Router.zip",
                    ext = "zip",
                    category = FileCategory.ARCHIVE,
                    sizeBytes = 8_420_000L,
                    folderId = "f_archive",
                    caption = "jaringan rumah",
                    telegramFileId = "BQACAgUAAxkBAAIDemo03Router",
                    source = "Demo",
                    createdAt = now - day * 2
                )
            )
        )
    }
}
