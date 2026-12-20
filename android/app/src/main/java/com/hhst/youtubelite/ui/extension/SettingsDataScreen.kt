package com.hhst.youtubelite.ui.extension

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import com.hhst.youtubelite.ui.components.AppAlertDialog as AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hhst.youtubelite.ui.components.AppTextButton as TextButton
import com.hhst.youtubelite.ui.components.AppTopAppBar as TopAppBar
import com.hhst.youtubelite.R
import com.hhst.youtubelite.downloader.core.DownloadPrefs
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.BackupPreviewLogic
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.extension.SettingsBackup
import com.hhst.youtubelite.extension.SettingsBackupData
import com.hhst.youtubelite.ui.components.ConstrainedPage
import com.hhst.youtubelite.ui.theme.SettingsTokens
import com.hhst.youtubelite.ui.theme.settingsAppBarHeight
import org.koin.compose.koinInject
import com.hhst.youtubelite.diagnostics.AppLog
import com.hhst.youtubelite.diagnostics.DiagnosticOperation
import com.hhst.youtubelite.diagnostics.DiagnosticOutcome

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDataScreen(
    onClose: () -> Unit,
    manager: ExtensionManager = koinInject(),
    downloadPrefs: DownloadPrefs = koinInject(),
    onReloadPages: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var pendingImport by remember { mutableStateOf<SettingsBackupData?>(null) }
    var importDone by remember { mutableStateOf(false) }
    val fileOperations = remember { arrayOfNulls<DiagnosticOperation>(2) }

    BackHandler { onClose() }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val operation = fileOperations[0].also { fileOperations[0] = null }
        if (uri == null) {
            operation?.finish(DiagnosticOutcome.CANCELLED, "file_picker_cancelled")
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val written = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(SettingsBackup.export(manager, downloadPrefs, context).toByteArray())
                    } != null
                }.getOrDefault(false)
            }
            operation?.finish(if (written) DiagnosticOutcome.SUCCESS else DiagnosticOutcome.FAILURE,
                if (written) "settings_saved" else "file_write_failed")
            Toast.makeText(
                context,
                if (written) R.string.settings_export_done else R.string.settings_export_failed,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    /** Reads at most [maxChars]; null when oversized or unreadable. */
    suspend fun readBoundedText(context: android.content.Context, uri: android.net.Uri,
        maxChars: Int = 512 * 1024): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val out = StringBuilder()
                val reader = java.io.InputStreamReader(stream, Charsets.UTF_8)
                val buf = CharArray(8192)
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    out.append(buf, 0, n)
                    if (out.length > maxChars) return@runCatching null
                }
                out.toString()
            }
        }.getOrNull()
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val operation = fileOperations[1].also { fileOperations[1] = null }
        if (uri == null) {
            operation?.finish(DiagnosticOutcome.CANCELLED, "file_picker_cancelled")
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val json = readBoundedText(context, uri)
            val backup = json?.let { SettingsBackup.parse(it) }
            operation?.finish(if (backup == null) DiagnosticOutcome.FAILURE else DiagnosticOutcome.SUCCESS,
                if (backup == null) "settings_read_failed" else "settings_read",
                fields = mapOf("bytes" to (json?.length ?: -1)))
            if (backup == null) {
                Toast.makeText(context, R.string.settings_import_failed, Toast.LENGTH_SHORT).show()
            } else {
                pendingImport = backup
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_backup_restore), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.navigate_back),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { padding ->
        ConstrainedPage(Modifier.padding(padding), maxWidth = 720.dp) {
            Column(Modifier.fillMaxSize()) {
                ActionRow(
                    icon = R.drawable.ic_share,
                    title = R.string.settings_export,
                    summary = R.string.settings_export_summary,
                    onClick = {
                        fileOperations[0]?.finish(DiagnosticOutcome.SUPERSEDED, "picker_reopened")
                        fileOperations[0] = AppLog.operation(AppLog.Category.STORAGE, "settings_export")
                        exportLauncher.launch("litube-settings.json")
                    },
                )
                ActionRow(
                    icon = R.drawable.ic_download,
                    title = R.string.settings_import,
                    summary = R.string.settings_import_summary,
                    onClick = {
                        fileOperations[1]?.finish(DiagnosticOutcome.SUPERSEDED, "picker_reopened")
                        fileOperations[1] = AppLog.operation(AppLog.Category.STORAGE, "settings_import_read")
                        importLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/plain"))
                    },
                )
                // mod.64 (37): the automatic copy of the current state
                // taken before the last restore, restorable itself.
                val snapshot = remember { latestPreRestoreSnapshot(context) }
                if (snapshot != null) {
                    ActionRow(
                        icon = R.drawable.ic_download,
                        title = R.string.settings_restore_snapshot,
                        summary = R.string.settings_restore_snapshot_summary,
                        onClick = {
                            scope.launch {
                                val text = kotlinx.coroutines.withContext(
                                    kotlinx.coroutines.Dispatchers.IO) {
                                    runCatching { snapshot.readText() }.getOrNull()
                                }
                                val backup = text?.let { SettingsBackup.parse(it) }
                                if (backup == null) {
                                    Toast.makeText(context,
                                        R.string.settings_import_failed,
                                        Toast.LENGTH_SHORT).show()
                                } else {
                                    pendingImport = backup
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    pendingImport?.let { backup ->
        val scheme = MaterialTheme.colorScheme
        val previewEnabled = manager.isEnabled(PreferenceKeys.BACKUP_PREVIEW_ENABLED)
        if (!previewEnabled) {
            // Toggle off: the old plain confirm, unchanged.
            AlertDialog(
                onDismissRequest = { pendingImport = null },
                containerColor = com.hhst.youtubelite.ui.theme.AppStyle.Panel,
                titleContentColor = scheme.onSurface,
                textContentColor = scheme.onSurfaceVariant,
                title = { Text(stringResource(R.string.settings_import_confirm_title)) },
                text = { Text(stringResource(R.string.settings_import_confirm_message)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            SettingsBackup.apply(backup, manager, downloadPrefs, context)
                            pendingImport = null
                            importDone = true
                        },
                    ) {
                        Text(text = stringResource(R.string.confirm), color = scheme.primary)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingImport = null }) {
                        Text(text = stringResource(R.string.cancel), color = scheme.onSurfaceVariant)
                    }
                },
            )
        } else {
            // mod.64 (37): preview first — date, counts, what would
            // change, restore all or only chosen parts, and a copy of
            // the current state is saved before anything changes.
            val current = remember(backup) {
                SettingsBackup.parse(SettingsBackup.export(manager, downloadPrefs, context))
            }
            val preview = remember(backup, current) {
                current?.let { BackupPreviewLogic.preview(backup, it) }
            }
            var restoreSettings by remember(backup) { mutableStateOf(true) }
            var restoreSubs by remember(backup) { mutableStateOf(true) }
            var restoreDownloads by remember(backup) { mutableStateOf(true) }
            val dateText = preview?.exportedAt?.let { millis ->
                java.text.DateFormat.getDateTimeInstance(
                    java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                    .format(java.util.Date(millis))
            } ?: stringResource(R.string.settings_preview_no_date)
            AlertDialog(
                onDismissRequest = { pendingImport = null },
                containerColor = com.hhst.youtubelite.ui.theme.AppStyle.Panel,
                titleContentColor = scheme.onSurface,
                textContentColor = scheme.onSurfaceVariant,
                title = { Text(stringResource(R.string.settings_preview_title)) },
                text = {
                    Column {
                        if (preview != null) {
                            Text(stringResource(R.string.settings_preview_date, dateText))
                            Text(stringResource(R.string.settings_preview_channels,
                                preview.channelCount, preview.groupCount))
                            Text(stringResource(R.string.settings_preview_watched,
                                preview.watchedCount, preview.autoDownloadCount))
                            Text(stringResource(R.string.settings_preview_changed,
                                preview.changedSettings, preview.totalSettings,
                                preview.changedDownloadSettings))
                        }
                        Text(stringResource(R.string.settings_preview_snapshot_note),
                            modifier = Modifier.padding(top = 8.dp))
                        if (preview?.hasSettings == true) {
                            PreviewPartRow(
                                stringResource(R.string.settings_preview_part_settings),
                                restoreSettings) { restoreSettings = it }
                        }
                        if (preview?.hasSubscriptions == true) {
                            PreviewPartRow(
                                stringResource(R.string.settings_preview_part_subs),
                                restoreSubs) { restoreSubs = it }
                        }
                        if (preview?.hasDownloads == true) {
                            PreviewPartRow(
                                stringResource(R.string.settings_preview_part_downloads),
                                restoreDownloads) { restoreDownloads = it }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            scope.launch {
                                // Copy of the current state first, so
                                // going back is always possible.
                                kotlinx.coroutines.withContext(
                                    kotlinx.coroutines.Dispatchers.IO) {
                                    writePreRestoreSnapshot(context, manager, downloadPrefs)
                                }
                                val parts = buildSet {
                                    if (restoreSettings) add(SettingsBackup.Part.SETTINGS)
                                    if (restoreSubs) add(SettingsBackup.Part.SUBSCRIPTIONS)
                                    if (restoreDownloads) add(SettingsBackup.Part.DOWNLOADS)
                                }
                                SettingsBackup.apply(
                                    backup, manager, downloadPrefs, context, parts)
                                pendingImport = null
                                importDone = true
                            }
                        },
                    ) {
                        Text(text = stringResource(R.string.settings_preview_restore),
                            color = scheme.primary)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingImport = null }) {
                        Text(text = stringResource(R.string.cancel), color = scheme.onSurfaceVariant)
                    }
                },
            )
        }
    }

    if (importDone) {
        AlertDialog(
            onDismissRequest = { importDone = false },
            title = { Text(stringResource(R.string.settings_import_done)) },
            text = { Text(stringResource(R.string.settings_import_reload_message)) },
            confirmButton = {
                TextButton(onClick = { importDone = false; onReloadPages() }) {
                    Text(stringResource(R.string.settings_reload_now))
                }
            },
            dismissButton = {
                TextButton(onClick = { importDone = false }) {
                    Text(stringResource(R.string.settings_reload_later))
                }
            },
        )
    }
}

@Composable
private fun ActionRow(
    icon: Int,
    title: Int,
    summary: Int,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = SettingsTokens.RowHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(
                start = SettingsTokens.PageInset,
                end = SettingsTokens.PageInset,
                top = SettingsTokens.RowPadding,
                bottom = SettingsTokens.RowPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(SettingsTokens.IconSlot), contentAlignment = Alignment.Center) { Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(SettingsTokens.IconSize),
        ) }
        Spacer(Modifier.width(SettingsTokens.LabelGap))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(title),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PreviewPartRow(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable { onChecked(!checked) }
            .padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChecked)
        Text(label)
    }
}

/** mod.64 (37): folder of automatic pre-restore copies, inside the app. */
private fun preRestoreDir(context: android.content.Context): java.io.File =
    java.io.File(context.filesDir, "backup-snapshots")

private fun latestPreRestoreSnapshot(context: android.content.Context): java.io.File? =
    preRestoreDir(context).listFiles()
        ?.filter { it.isFile && it.name.startsWith("litube-before-restore-") }
        ?.maxByOrNull { it.lastModified() }

/** Save the current state before a restore; keep the latest 3 copies. */
private fun writePreRestoreSnapshot(
    context: android.content.Context,
    manager: ExtensionManager,
    downloadPrefs: DownloadPrefs,
) {
    runCatching {
        val dir = preRestoreDir(context)
        if (!dir.exists()) dir.mkdirs()
        val stamp = java.time.LocalDateTime.now()
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        java.io.File(dir, "litube-before-restore-$stamp.json")
            .writeText(SettingsBackup.export(manager, downloadPrefs, context))
        dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("litube-before-restore-") }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(3)
            ?.forEach { runCatching { it.delete() } }
    }
}
