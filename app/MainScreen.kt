package com.pribadi.teledrive.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pribadi.teledrive.DriveFilter
import com.pribadi.teledrive.DriveViewModel
import com.pribadi.teledrive.data.BotSettings
import com.pribadi.teledrive.data.DriveFile
import com.pribadi.teledrive.data.DriveFolder
import com.pribadi.teledrive.data.FileCategory
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: DriveViewModel) {
    val state by vm.uiState.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showSettings by remember { mutableStateOf(false) }
    var showNewFolder by remember { mutableStateOf(false) }
    var selectedFile by remember { mutableStateOf<DriveFile?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) vm.uploadUri(uri, state.activeFolderId, "")
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportJsonToUri(uri)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importJsonFromUri(uri)
    }

    LaunchedEffect(state.toastMessage) {
        state.toastMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            vm.clearToast()
        }
    }

    val activeFolder = state.folders.firstOrNull { it.id == state.activeFolderId }
    val filteredFiles = remember(state.files, state.filter, state.activeFolderId, state.searchQuery) {
        state.files.filter { file ->
            val matchScope = when {
                state.filter == DriveFilter.TRASH -> file.trashed
                file.trashed -> false
                state.activeFolderId != null -> file.folderId == state.activeFolderId
                state.filter == DriveFilter.STARRED -> file.starred
                state.filter == DriveFilter.MEDIA -> file.category == FileCategory.IMAGE || file.category == FileCategory.VIDEO
                state.filter == DriveFilter.DOCUMENT -> file.category == FileCategory.DOCUMENT
                else -> true
            }
            val q = state.searchQuery.trim().lowercase()
            val matchSearch = q.isEmpty() ||
                file.name.lowercase().contains(q) ||
                file.caption.lowercase().contains(q)
            matchScope && matchSearch
        }.sortedByDescending { it.createdAt }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (activeFolder != null) {
                        IconButton(onClick = { vm.openFolder(null) }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
                        }
                    }
                },
                title = {
                    Column {
                        Text(
                            text = activeFolder?.name ?: "TeleDrive Pribadi",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (state.settings.isReady) "Live Bot Telegram" else "Mode Demo Lokal",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.settings.isReady) Color(0xFF059669) else Color(0xFFD97706)
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { vm.syncTelegram() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Sinkronkan")
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Pengaturan")
                    }
                }
            )
        },
        floatingActionButton = {
            if (state.filter != DriveFilter.TRASH) {
                ExtendedFloatingActionButton(
                    onClick = { filePicker.launch("*/*") },
                    icon = { Icon(Icons.Default.CloudUpload, contentDescription = null) },
                    text = { Text("Unggah") }
                )
            }
        },
        bottomBar = {
            NavigationBar {
                DriveFilter.entries.forEach { tab ->
                    val icon = when (tab) {
                        DriveFilter.ALL -> Icons.Default.Home
                        DriveFilter.STARRED -> Icons.Default.Star
                        DriveFilter.MEDIA -> Icons.Default.Image
                        DriveFilter.DOCUMENT -> Icons.Default.Description
                        DriveFilter.TRASH -> Icons.Default.Delete
                    }
                    NavigationBarItem(
                        selected = state.filter == tab && state.activeFolderId == null,
                        onClick = { vm.setFilter(tab) },
                        icon = { Icon(icon, contentDescription = tab.label) },
                        label = { Text(tab.label, maxLines = 1) }
                    )
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            if (state.isBusy) {
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    if (!state.transferStatus.isNullOrBlank()) {
                        Text(state.transferStatus.orEmpty(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(4.dp))
                    }
                    LinearProgressIndicator(
                        progress = { state.transferProgress.coerceIn(0.05f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { vm.setSearch(it) },
                placeholder = { Text("Cari file atau tag...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { vm.setSearch("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Hapus")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 88.dp)
            ) {
                if (state.filter == DriveFilter.ALL && activeFolder == null && state.searchQuery.isBlank()) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("FOLDER", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            TextButton(onClick = { showNewFolder = true }) {
                                Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Folder Baru")
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(state.folders, key = { it.id }) { folder ->
                                val count = state.files.count { !it.trashed && it.folderId == folder.id }
                                FolderChipCard(folder, count, onClick = { vm.openFolder(folder.id) })
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }

                item {
                    Text(
                        text = "FILE (${filteredFiles.size})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (filteredFiles.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Default.Inbox, contentDescription = null, modifier = Modifier.size(44.dp), tint = MaterialTheme.colorScheme.outline)
                                Spacer(Modifier.height(8.dp))
                                Text("Belum ada file di sini", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                } else {
                    items(filteredFiles, key = { it.id }) { file ->
                        FileRowCard(
                            file = file,
                            folderName = state.folders.firstOrNull { it.id == file.folderId }?.name,
                            onClick = { selectedFile = file },
                            onToggleStar = { vm.toggleStar(file.id) },
                            onDownload = { vm.downloadFile(file) }
                        )
                    }
                }
            }
        }
    }

    if (showNewFolder) {
        NewFolderDialog(
            onDismiss = { showNewFolder = false },
            onCreate = { name, topicId ->
                vm.addFolder(name, topicId)
                showNewFolder = false
            }
        )
    }

    if (showSettings) {
        SettingsDialog(
            current = state.settings,
            testResult = state.testResult,
            onTest = { token, chatId -> vm.testConnection(token, chatId) },
            onSave = { live, token, chatId ->
                vm.saveSettings(live, token, chatId)
                showSettings = false
            },
            onExport = { exportLauncher.launch("teledrive-config.json") },
            onImport = { importLauncher.launch(arrayOf("application/json", "*/*")) },
            onDismiss = { showSettings = false }
        )
    }

    selectedFile?.let { file ->
        FileDetailDialog(
            file = file,
            folders = state.folders,
            onDismiss = { selectedFile = null },
            onDownload = {
                vm.downloadFile(file)
                selectedFile = null
            },
            onCopyId = {
                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText("file_id", file.telegramFileId))
                selectedFile = null
            },
            onMove = { folderId ->
                vm.moveFile(file.id, folderId)
                selectedFile = null
            },
            onRestore = {
                vm.restoreFile(file.id)
                selectedFile = null
            },
            onDelete = {
                vm.trashOrDelete(file.id)
                selectedFile = null
            }
        )
    }
}

@Composable
private fun FolderChipCard(folder: DriveFolder, count: Int, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 1.dp,
        modifier = Modifier.width(156.dp).clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(folder.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val label = if (folder.topicId != null) "$count file · #${folder.topicId}" else "$count file"
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, maxLines = 1)
            }
        }
    }
}

@Composable
private fun FileRowCard(
    file: DriveFile,
    folderName: String?,
    onClick: () -> Unit,
    onToggleStar: () -> Unit,
    onDownload: () -> Unit
) {
    val icon = when (file.category) {
        FileCategory.IMAGE -> Icons.Default.Image
        FileCategory.VIDEO -> Icons.Default.Movie
        FileCategory.AUDIO -> Icons.Default.MusicNote
        FileCategory.ARCHIVE -> Icons.Default.FolderZip
        FileCategory.DOCUMENT -> Icons.Default.Description
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(file.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val meta = buildString {
                    append(formatBytes(file.sizeBytes))
                    append(" · ")
                    append(formatDate(file.createdAt))
                    if (file.chunks.size > 1) {
                        append(" · ")
                        append("${file.chunks.size} chunk")
                    }
                    if (!folderName.isNullOrBlank()) {
                        append(" · ")
                        append(folderName)
                    }
                }
                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onToggleStar) {
                Icon(
                    imageVector = if (file.starred) Icons.Default.Star else Icons.Default.StarBorder,
                    contentDescription = "Bintang",
                    tint = if (file.starred) Color(0xFFF59E0B) else MaterialTheme.colorScheme.outline
                )
            }
            IconButton(onClick = onDownload) {
                Icon(Icons.Default.Download, contentDescription = "Unduh", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun NewFolderDialog(onDismiss: () -> Unit, onCreate: (String, Long?) -> Unit) {
    var name by remember { mutableStateOf("") }
    var topicText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Folder Baru") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nama folder") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = topicText,
                    onValueChange = { v -> topicText = v.filter { it.isDigit() } },
                    label = { Text("ID Topik Telegram (opsional)") },
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name, topicText.toLongOrNull()) },
                enabled = name.isNotBlank()
            ) { Text("Buat") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}

@Composable
private fun SettingsDialog(
    current: BotSettings,
    testResult: String?,
    onTest: (String, String) -> Unit,
    onSave: (Boolean, String, String) -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit
) {
    var live by remember { mutableStateOf(current.liveMode) }
    var token by remember { mutableStateOf(current.botToken) }
    var chatId by remember { mutableStateOf(current.chatId) }
    var showToken by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pengaturan Bot Telegram") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Aktifkan Mode Live", fontWeight = FontWeight.Medium)
                    Switch(checked = live, onCheckedChange = { live = it })
                }
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("Bot Token (@BotFather)") },
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showToken = !showToken }) {
                            Icon(if (showToken) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = null)
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = chatId,
                    onValueChange = { chatId = it },
                    label = { Text("Chat ID Channel (-100...)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(onClick = { onTest(token, chatId) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Tes Koneksi Telegram")
                }
                if (!testResult.isNullOrBlank()) {
                    Text(testResult, style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
                Text("Backup Config Folder", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onExport, modifier = Modifier.weight(1f)) { Text("Ekspor Config") }
                    OutlinedButton(onClick = onImport, modifier = Modifier.weight(1f)) { Text("Impor Config") }
                }
                Text(
                    "Setup cepat: 1) Buat bot di @BotFather → 2) Tambahkan bot sebagai Admin di Channel Pribadimu → 3) Masukkan Token & Chat ID di atas. Batas Bot API standar: unggah maks. 50 MB, unduh maks. 20 MB.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(live, token, chatId) }) { Text("Simpan") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Tutup") }
        }
    )
}

@Composable
private fun FileDetailDialog(
    file: DriveFile,
    folders: List<DriveFolder>,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onCopyId: () -> Unit,
    onMove: (String?) -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ukuran: ${formatBytes(file.sizeBytes)} · Sumber: ${file.source}", style = MaterialTheme.typography.bodySmall)
                Text("Diunggah: ${formatDate(file.createdAt)}", style = MaterialTheme.typography.bodySmall)
                if (file.caption.isNotBlank()) {
                    Text("Catatan: ${file.caption}", style = MaterialTheme.typography.bodySmall)
                }
                if (file.telegramFileId.isNotBlank()) {
                    TextButton(onClick = onCopyId) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Salin file_id")
                    }
                }
                Text("Pindah ke folder:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(
                            selected = file.folderId == null,
                            onClick = { onMove(null) },
                            label = { Text("Luar Folder") }
                        )
                    }
                    items(folders, key = { it.id }) { folder ->
                        FilterChip(
                            selected = file.folderId == folder.id,
                            onClick = { onMove(folder.id) },
                            label = { Text(folder.name) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDownload) { Text("Unduh") }
        },
        dismissButton = {
            Row {
                if (file.trashed) {
                    TextButton(onClick = onRestore) { Text("Pulihkan") }
                }
                TextButton(onClick = onDelete) {
                    Text(if (file.trashed) "Hapus Permanen" else "Sampah", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    )
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var idx = 0
    while (value >= 1024 && idx < units.lastIndex) {
        value /= 1024.0
        idx++
    }
    return if (idx == 0) "${bytes} B" else String.format(Locale("id", "ID"), "%.1f %s", value, units[idx])
}

private fun formatDate(ts: Long): String =
    runCatching { SimpleDateFormat("d MMM yyyy", Locale("id", "ID")).format(Date(ts)) }.getOrDefault("-")
