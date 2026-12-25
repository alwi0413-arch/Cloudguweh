package com.pribadi.teledrive

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pribadi.teledrive.data.BotSettings
import com.pribadi.teledrive.data.DriveFile
import com.pribadi.teledrive.data.DriveFolder
import com.pribadi.teledrive.data.DriveSnapshot
import com.pribadi.teledrive.data.FileCategory
import com.pribadi.teledrive.data.LocalStore
import com.pribadi.teledrive.data.TelegramApiClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DriveFilter(val id: String, val label: String) {
    ALL("all", "Semua"),
    STARRED("starred", "Bintang"),
    MEDIA("image", "Media"),
    DOCUMENT("document", "Dokumen"),
    TRASH("trash", "Sampah")
}

data class DriveUiState(
    val folders: List<DriveFolder> = emptyList(),
    val files: List<DriveFile> = emptyList(),
    val settings: BotSettings = BotSettings(),
    val filter: DriveFilter = DriveFilter.ALL,
    val activeFolderId: String? = null,
    val searchQuery: String = "",
    val isBusy: Boolean = false,
    val transferStatus: String? = null,
    val transferProgress: Float = 0f,
    val toastMessage: String? = null,
    val testResult: String? = null
)

class DriveViewModel(application: Application) : AndroidViewModel(application) {
    private val store = LocalStore(application)
    private val api = TelegramApiClient()

    private val _uiState = MutableStateFlow(
        run {
            val snap = store.loadSnapshot()
            DriveUiState(
                folders = snap.folders,
                files = snap.files,
                settings = store.loadSettings()
            )
        }
    )
    val uiState: StateFlow<DriveUiState> = _uiState.asStateFlow()

    private fun persist() {
        val s = _uiState.value
        store.saveSnapshot(DriveSnapshot(s.folders, s.files))
    }

    fun setFilter(filter: DriveFilter) {
        _uiState.update { it.copy(filter = filter, activeFolderId = null) }
    }

    fun openFolder(folderId: String?) {
        _uiState.update { it.copy(activeFolderId = folderId) }
    }

    fun setSearch(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    fun saveSettings(liveMode: Boolean, botToken: String, chatId: String) {
        val next = BotSettings(liveMode, botToken.trim(), chatId.trim())
        store.saveSettings(next)
        _uiState.update {
            it.copy(
                settings = next,
                testResult = null,
                toastMessage = if (next.isReady) "Mode Live Telegram diaktifkan." else "Pengaturan disimpan (Mode Demo Lokal)."
            )
        }
    }

    fun testConnection(botToken: String, chatId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, testResult = "Menguji koneksi ke Telegram...") }
            val result = api.testConnection(botToken, chatId)
            _uiState.update {
                it.copy(
                    isBusy = false,
                    testResult = result.fold(
                        onSuccess = { msg -> "OK: $msg" },
                        onFailure = { err -> "Gagal: ${err.message}" }
                    )
                )
            }
        }
    }

    fun addFolder(name: String, topicId: Long? = null, colorKey: String = "sky") {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val folder = DriveFolder("f_${System.currentTimeMillis()}", trimmed, colorKey, topicId)
        _uiState.update {
            it.copy(
                folders = listOf(folder) + it.folders,
                toastMessage = "Folder \"$trimmed\" dibuat" + if (topicId != null) " (Topik #$topicId)." else "."
            )
        }
        persist()
    }

    fun deleteFolder(folderId: String) {
        _uiState.update { state ->
            state.copy(
                folders = state.folders.filterNot { it.id == folderId },
                files = state.files.map { if (it.folderId == folderId) it.copy(folderId = null) else it },
                activeFolderId = if (state.activeFolderId == folderId) null else state.activeFolderId,
                toastMessage = "Folder dihapus. File dipindahkan ke luar folder."
            )
        }
        persist()
    }

    fun toggleStar(fileId: String) {
        _uiState.update { state ->
            state.copy(files = state.files.map { if (it.id == fileId) it.copy(starred = !it.starred) else it })
        }
        persist()
    }

    fun moveFile(fileId: String, folderId: String?) {
        _uiState.update { state ->
            state.copy(
                files = state.files.map { if (it.id == fileId) it.copy(folderId = folderId) else it },
                toastMessage = "File dipindahkan."
            )
        }
        persist()
    }

    fun trashOrDelete(fileId: String) {
        _uiState.update { state ->
            val target = state.files.firstOrNull { it.id == fileId } ?: return@update state
            if (!target.trashed) {
                state.copy(
                    files = state.files.map { if (it.id == fileId) it.copy(trashed = true) else it },
                    toastMessage = "\"${target.name}\" dipindahkan ke Sampah."
                )
            } else {
                state.copy(
                    files = state.files.filterNot { it.id == fileId },
                    toastMessage = "\"${target.name}\" dihapus dari indeks."
                )
            }
        }
        persist()
    }

    fun restoreFile(fileId: String) {
        _uiState.update { state ->
            state.copy(
                files = state.files.map { if (it.id == fileId) it.copy(trashed = false) else it },
                toastMessage = "File dipulihkan."
            )
        }
        persist()
    }

    fun uploadUri(uri: Uri, folderId: String?, caption: String) {
        val app = getApplication<Application>()
        val settings = _uiState.value.settings
        val destTopicId = folderId?.let { id -> _uiState.value.folders.firstOrNull { it.id == id }?.topicId }

        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, transferStatus = "Menyiapkan unggahan...", transferProgress = 0.05f) }
            if (settings.isReady) {
                val res = api.sendDocumentChunked(
                    context = app,
                    botToken = settings.botToken,
                    chatId = settings.chatId,
                    uri = uri,
                    caption = caption,
                    topicId = destTopicId
                ) { status, fraction ->
                    _uiState.update { it.copy(transferStatus = status, transferProgress = fraction) }
                }
                res.onSuccess { uploaded ->
                    val isChunked = uploaded.chunks.size > 1
                    val newFile = DriveFile(
                        id = "tg_${uploaded.primaryMessageId ?: System.currentTimeMillis()}",
                        name = uploaded.fileName,
                        ext = uploaded.fileName.substringAfterLast('.', "").lowercase(),
                        category = FileCategory.detect(uploaded.fileName, uploaded.mimeType),
                        sizeBytes = uploaded.totalSizeBytes,
                        folderId = folderId,
                        caption = caption,
                        telegramFileId = uploaded.primaryFileId,
                        telegramMessageId = uploaded.primaryMessageId,
                        chunked = isChunked,
                        chunks = uploaded.chunks,
                        source = "Telegram"
                    )
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            transferStatus = null,
                            transferProgress = 0f,
                            files = listOf(newFile) + it.files,
                            toastMessage = if (isChunked) {
                                "\"${uploaded.fileName}\" diunggah dalam ${uploaded.chunks.size} bagian!"
                            } else {
                                "\"${uploaded.fileName}\" tersimpan ke Telegram!"
                            }
                        )
                    }
                    persist()
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(isBusy = false, transferStatus = null, transferProgress = 0f, toastMessage = "Gagal unggah: ${err.message}")
                    }
                }
            } else {
                val name = "File_Lokal_${System.currentTimeMillis() % 10000}.dat"
                val newFile = DriveFile(
                    id = "local_${System.currentTimeMillis()}",
                    name = name,
                    ext = "dat",
                    category = FileCategory.DOCUMENT,
                    sizeBytes = 0L,
                    folderId = folderId,
                    caption = caption.ifBlank { "Mode Demo Lokal" },
                    telegramFileId = "LOCAL_${System.currentTimeMillis()}",
                    source = "Demo"
                )
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        transferStatus = null,
                        transferProgress = 0f,
                        files = listOf(newFile) + it.files,
                        toastMessage = "Mode Demo: file dicatat lokal. Aktifkan Mode Live untuk auto-chunking asli."
                    )
                }
                persist()
            }
        }
    }

    fun syncTelegram() {
        val settings = _uiState.value.settings
        if (!settings.isReady) {
            _uiState.update { it.copy(toastMessage = "Aktifkan Mode Live Telegram di Pengaturan dahulu.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, transferStatus = "Menyinkronkan dari Telegram...", transferProgress = 0.3f) }
            val result = api.getUpdatesFiles(settings.botToken, settings.chatId)
            result.onSuccess { incoming ->
                val existingIds = _uiState.value.files.map { it.telegramFileId }.toMutableSet()
                val folders = _uiState.value.folders.toMutableList()
                val freshFiles = mutableListOf<DriveFile>()

                incoming.forEach { item ->
                    if (item.file.telegramFileId in existingIds) return@forEach
                    existingIds.add(item.file.telegramFileId)
                    var matchedFolderId: String? = null
                    if (item.topicId != null) {
                        val existing = folders.firstOrNull { it.topicId == item.topicId }
                        if (existing != null) {
                            matchedFolderId = existing.id
                        } else {
                            val newFolder = DriveFolder(
                                id = "f_topic_${item.topicId}",
                                name = item.topicName ?: "Topik #${item.topicId}",
                                colorKey = "sky",
                                topicId = item.topicId
                            )
                            folders.add(0, newFolder)
                            matchedFolderId = newFolder.id
                        }
                    }
                    freshFiles.add(item.file.copy(folderId = matchedFolderId))
                }

                _uiState.update {
                    it.copy(
                        isBusy = false,
                        transferStatus = null,
                        transferProgress = 0f,
                        folders = folders,
                        files = freshFiles + it.files,
                        toastMessage = if (freshFiles.isNotEmpty()) "${freshFiles.size} file baru disinkronkan!" else "Tidak ada file baru di channel."
                    )
                }
                if (freshFiles.isNotEmpty()) persist()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isBusy = false, transferStatus = null, transferProgress = 0f, toastMessage = "Gagal sinkron: ${err.message}")
                }
            }
        }
    }

    fun downloadFile(file: DriveFile) {
        val settings = _uiState.value.settings
        if (file.source != "Telegram" || !settings.isReady) {
            _uiState.update { it.copy(toastMessage = "Unduhan streaming disk tersedia untuk file Telegram pada Mode Live.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, transferStatus = "Menyiapkan unduhan streaming...", transferProgress = 0.05f) }
            val res = api.downloadAndMergeToDisk(
                context = getApplication(),
                botToken = settings.botToken,
                driveFile = file
            ) { status, fraction ->
                _uiState.update { it.copy(transferStatus = status, transferProgress = fraction) }
            }
            res.onSuccess { outFile ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        transferStatus = null,
                        transferProgress = 0f,
                        toastMessage = "Tersimpan utuh di: ${outFile.name}"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isBusy = false, transferStatus = null, transferProgress = 0f, toastMessage = "Gagal unduh: ${err.message}")
                }
            }
        }
    }

    fun exportJsonToUri(uri: Uri) {
        val s = _uiState.value
        val json = DriveSnapshot(s.folders, s.files).toJsonString()
        runCatching {
            getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
            }
        }.onSuccess {
            _uiState.update { it.copy(toastMessage = "Config berhasil diekspor!") }
        }.onFailure { err ->
            _uiState.update { it.copy(toastMessage = "Gagal ekspor: ${err.message}") }
        }
    }

    fun importJsonFromUri(uri: Uri) {
        runCatching {
            val raw = getApplication<Application>().contentResolver.openInputStream(uri)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: error("File tidak bisa dibaca.")
            DriveSnapshot.fromJsonString(raw)
        }.onSuccess { snap ->
            _uiState.update {
                it.copy(
                    folders = snap.folders,
                    files = snap.files,
                    activeFolderId = null,
                    toastMessage = "Config diimpor: ${snap.files.size} file, ${snap.folders.size} folder."
                )
            }
            persist()
        }.onFailure { err ->
            _uiState.update { it.copy(toastMessage = "Gagal impor JSON: ${err.message}") }
        }
    }
}
