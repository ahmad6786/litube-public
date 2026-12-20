package com.hhst.youtubelite.settings.presentation

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.extension.AppShortcuts
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.ExternalBackup
import com.hhst.youtubelite.extension.ExternalBackupScheduler
import com.hhst.youtubelite.extension.HomeWidgetRefreshScheduler
import com.hhst.youtubelite.extension.OpmlChannel
import com.hhst.youtubelite.extension.OpmlImport
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.extension.ShortcutId
import com.hhst.youtubelite.extension.ShortcutSelection
import com.hhst.youtubelite.ui.components.AppAlertDialog
import com.hhst.youtubelite.ui.components.AppTextButton
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.DesignTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * mod.64, third approved batch (suggestions 36, 37, 38, 39, 40):
 * settings rows under Settings ← Mod additions ← Backup & shortcuts.
 * Every feature has its own toggle; choice rows only show while
 * their toggle is on. Defaults change nothing that already works:
 * the external backup is off until a folder is picked, the widget
 * refreshes manually only, and the shortcuts start with all four.
 */

@Composable
private fun rememberBackupManager(): ExtensionManager? =
    remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<ExtensionManager>() }

@Composable
private fun BackupChoiceRow(
    titleRes: Int,
    summaryRes: Int?,
    options: List<Int>,
    current: Int,
    tag: String,
    onPick: (Int) -> Unit,
) {
    var dialog by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(current) }
    SettingsRow(
        stringResource(titleRes),
        summaryRes?.let { stringResource(it) },
        value = stringResource(options[value.coerceIn(0, options.lastIndex)]),
        tag = tag, onClick = { dialog = true })
    if (dialog) RadioDialog(
        title = stringResource(titleRes),
        options = options.mapIndexed { index, res -> stringResource(res) to (index == value) },
        tag = "$tag-dialog",
        onSelect = { index -> onPick(index); value = index; dialog = false },
        onDismiss = { dialog = false })
}

@Composable
internal fun Mod64BackupExtras(
    preferences: Map<String, Boolean>,
    onToggle: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val manager = rememberBackupManager()

    // --- 36: scheduled backup into a chosen folder ---
    SettingsGroup(stringResource(R.string.settings_backup_external_group))
    SettingsToggle(
        stringResource(R.string.settings_backup_external),
        stringResource(R.string.settings_backup_external_summary),
        PreferenceKeys.BACKUP_EXTERNAL_ENABLED, preferences, onToggle,
    )
    if (preferences[PreferenceKeys.BACKUP_EXTERNAL_ENABLED] == true && manager != null) {
        var folder by remember { mutableStateOf(manager.backupExternalFolder()) }
        val folderLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocumentTree(),
        ) { uri ->
            if (uri != null) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
                manager.setBackupExternalFolder(uri.toString())
                folder = uri.toString()
                ExternalBackupScheduler.apply(context, manager)
            }
        }
        SettingsRow(
            stringResource(R.string.settings_backup_external_folder),
            stringResource(R.string.settings_backup_external_folder_summary),
            value = if (folder.isBlank()) stringResource(R.string.settings_backup_external_no_folder)
                    else folderDisplayName(folder),
            tag = "settings-row-backup-external-folder",
            onClick = { folderLauncher.launch(null) })
        BackupChoiceRow(
            R.string.settings_backup_external_period, null,
            listOf(
                R.string.settings_backup_external_daily,
                R.string.settings_backup_external_3days,
                R.string.settings_backup_external_weekly,
            ),
            manager.backupExternalPeriod(),
            "settings-row-backup-external-period",
        ) { manager.setBackupExternalPeriod(it); ExternalBackupScheduler.apply(context, manager) }
        val keepOptions = listOf(1, 3, 5, 10)
        var keepDialog by remember { mutableStateOf(false) }
        var keep by remember { mutableStateOf(manager.backupExternalKeep()) }
        SettingsRow(
            stringResource(R.string.settings_backup_external_keep),
            stringResource(R.string.settings_backup_external_keep_summary),
            value = keep.toString(),
            tag = "settings-row-backup-external-keep",
            onClick = { keepDialog = true })
        if (keepDialog) RadioDialog(
            title = stringResource(R.string.settings_backup_external_keep),
            options = keepOptions.map { it.toString() to (it == keep) },
            tag = "settings-row-backup-external-keep-dialog",
            onSelect = { index ->
                keep = keepOptions[index]
                manager.setBackupExternalKeep(keep)
                keepDialog = false
            },
            onDismiss = { keepDialog = false })
        SettingsRow(
            stringResource(R.string.settings_backup_external_now),
            stringResource(R.string.settings_backup_external_now_summary),
            tag = "settings-row-backup-external-now",
            onClick = {
                if (folder.isBlank()) {
                    Toast.makeText(context,
                        R.string.settings_backup_external_pick_first,
                        Toast.LENGTH_SHORT).show()
                } else {
                    ExternalBackupScheduler.runNow(context)
                    Toast.makeText(context,
                        R.string.settings_backup_external_started,
                        Toast.LENGTH_SHORT).show()
                }
            })
        val last = ExternalBackup.parseLast(manager.backupExternalLast())
        if (last != null) {
            val whenText = DateFormat.getDateTimeInstance(
                DateFormat.MEDIUM, DateFormat.SHORT).format(Date(last.first))
            SettingsRow(
                stringResource(R.string.settings_backup_external_last),
                if (last.second) stringResource(
                    R.string.settings_backup_external_last_ok, whenText)
                else stringResource(
                    R.string.settings_backup_external_last_failed, whenText),
                tag = "settings-row-backup-external-last",
                onClick = {})
        }
    }

    // --- 37: preview before restore ---
    SettingsToggle(
        stringResource(R.string.settings_backup_preview),
        stringResource(R.string.settings_backup_preview_summary),
        PreferenceKeys.BACKUP_PREVIEW_ENABLED, preferences, onToggle,
    )

    // --- 38: OPML import ---
    SettingsToggle(
        stringResource(R.string.settings_opml_import),
        stringResource(R.string.settings_opml_import_summary),
        PreferenceKeys.OPML_IMPORT_ENABLED, preferences, onToggle,
    )
    if (preferences[PreferenceKeys.OPML_IMPORT_ENABLED] != false && manager != null) {
        OpmlImportRow(manager)
    }

    // --- 39: home-screen widget ---
    SettingsGroup(stringResource(R.string.settings_widget_group))
    SettingsToggle(
        stringResource(R.string.settings_widget),
        stringResource(R.string.settings_widget_summary),
        PreferenceKeys.HOME_WIDGET_ENABLED, preferences, onToggle,
    )
    if (preferences[PreferenceKeys.HOME_WIDGET_ENABLED] != false && manager != null) {
        BackupChoiceRow(
            R.string.settings_widget_network,
            R.string.settings_widget_network_summary,
            listOf(
                R.string.settings_widget_network_manual,
                R.string.settings_widget_network_wifi,
                R.string.settings_widget_network_any,
            ),
            manager.homeWidgetNetwork(),
            "settings-row-widget-network",
        ) { manager.setHomeWidgetNetwork(it); HomeWidgetRefreshScheduler.apply(context, manager) }
    }

    // --- 40: icon shortcuts ---
    SettingsToggle(
        stringResource(R.string.settings_shortcuts),
        stringResource(R.string.settings_shortcuts_summary),
        PreferenceKeys.APP_SHORTCUTS_ENABLED, preferences, onToggle,
    )
    if (preferences[PreferenceKeys.APP_SHORTCUTS_ENABLED] != false && manager != null) {
        var selection by remember {
            mutableStateOf(ShortcutSelection.parse(manager.appShortcutsSelection()))
        }
        for (id in ShortcutId.entries) {
            val checked = id in selection
            Row(
                Modifier.fillMaxWidth()
                    .clickable {
                        selection = ShortcutSelection.toggled(selection, id)
                        manager.setAppShortcutsSelection(ShortcutSelection.encode(selection))
                        AppShortcuts.apply(context, manager)
                    }
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, onCheckedChange = {
                    selection = ShortcutSelection.toggled(selection, id)
                    manager.setAppShortcutsSelection(ShortcutSelection.encode(selection))
                    AppShortcuts.apply(context, manager)
                })
                AppText(stringResource(AppShortcuts.labelRes(id)), size = 15, line = 20)
            }
        }
    }
}

private fun folderDisplayName(uriString: String): String {
    val decoded = runCatching { Uri.decode(uriString) }.getOrDefault(uriString)
    return decoded.substringAfterLast(':').substringAfterLast('/')
        .ifBlank { decoded }
}

/**
 * Suggestion 38 row + preview dialog: pick an OPML file, see its
 * channels with duplicates marked, choose, then subscribe to the
 * chosen new ones one by one through the same write the channel
 * page's Subscribe button uses. Nothing is ever unsubscribed.
 */
@Composable
private fun OpmlImportRow(manager: ExtensionManager) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var channels by remember { mutableStateOf<List<OpmlChannel>?>(null) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var importing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val bytes = stream.readBytes()
                        if (bytes.size > 2 * 1024 * 1024) null
                        else String(bytes, Charsets.UTF_8)
                    }
                }.getOrNull()
            }
            val parsed = text?.let {
                OpmlImport.parse(it, manager.subsChannelDirectory().map { c -> c.first }.toSet())
            }.orEmpty()
            if (parsed.isEmpty()) {
                Toast.makeText(context, R.string.settings_opml_empty,
                    Toast.LENGTH_SHORT).show()
            } else {
                channels = parsed
                selected = parsed.filter { !it.alreadySubscribed }
                    .map { it.channelId }.toSet()
            }
        }
    }

    SettingsRow(
        stringResource(R.string.settings_opml_pick),
        stringResource(R.string.settings_opml_pick_summary),
        tag = "settings-row-opml-pick",
        onClick = { picker.launch(arrayOf("*/*")) })

    val list = channels
    if (list != null) {
        val newCount = list.count { !it.alreadySubscribed }
        val dupCount = list.size - newCount
        AppAlertDialog(
            onDismissRequest = { if (!importing) channels = null },
            title = { AppText(stringResource(R.string.settings_opml_title),
                size = 16, line = 22) },
            text = {
                Column {
                    AppText(
                        stringResource(R.string.settings_opml_counts, newCount, dupCount),
                        size = 13, line = 18, color = DesignTokens.Secondary)
                    if (progress.isNotEmpty()) {
                        AppText(progress, size = 13, line = 18,
                            color = DesignTokens.Link,
                            modifier = Modifier.padding(top = 6.dp))
                    }
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)
                        .padding(top = 8.dp)) {
                        items(list, key = { it.channelId }) { channel ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(enabled = !channel.alreadySubscribed && !importing) {
                                        selected = if (channel.channelId in selected)
                                            selected - channel.channelId
                                        else selected + channel.channelId
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = channel.alreadySubscribed ||
                                        channel.channelId in selected,
                                    enabled = !channel.alreadySubscribed && !importing,
                                    onCheckedChange = {
                                        selected = if (channel.channelId in selected)
                                            selected - channel.channelId
                                        else selected + channel.channelId
                                    })
                                Column(Modifier.weight(1f)) {
                                    AppText(channel.name, size = 14, line = 18, maxLines = 1)
                                    if (channel.alreadySubscribed) {
                                        AppText(
                                            stringResource(R.string.settings_opml_duplicate),
                                            size = 12, line = 16,
                                            color = DesignTokens.Secondary)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                AppTextButton(
                    enabled = !importing && selected.isNotEmpty(),
                    onClick = {
                        val toAdd = OpmlImport.toAdd(list, selected)
                        if (toAdd.isEmpty()) return@AppTextButton
                        if (!com.hhst.youtubelite.data.media.MediaSession.signedIn()) {
                            Toast.makeText(context, R.string.settings_opml_sign_in,
                                Toast.LENGTH_SHORT).show()
                            return@AppTextButton
                        }
                        importing = true
                        scope.launch {
                            val actions = runCatching {
                                org.koin.core.context.GlobalContext.get()
                                    .get<com.hhst.youtubelite.data.media.ContentRepositories>()
                                    .videoActions
                            }.getOrNull()
                            var done = 0
                            var failed = 0
                            val added = mutableListOf<Pair<String, String>>()
                            for (channel in toAdd) {
                                progress = context.getString(
                                    R.string.settings_opml_progress,
                                    done + failed + 1, toAdd.size)
                                val ok = actions != null && runCatching {
                                    actions.subscribe(channel.channelId, true)
                                }.isSuccess
                                if (ok) {
                                    done++
                                    added += channel.channelId to channel.name
                                } else failed++
                            }
                            if (added.isNotEmpty()) {
                                val merged = (added + manager.subsChannelDirectory())
                                    .distinctBy { it.first }
                                manager.setSubsChannelDirectory(merged)
                            }
                            importing = false
                            progress = ""
                            channels = null
                            Toast.makeText(context, context.getString(
                                R.string.settings_opml_done, done, failed),
                                Toast.LENGTH_LONG).show()
                        }
                    },
                ) { AppText(stringResource(R.string.settings_opml_add), size = 14, line = 20) }
            },
            dismissButton = {
                AppTextButton(enabled = !importing, onClick = { channels = null }) {
                    AppText(stringResource(R.string.cancel), size = 14, line = 20)
                }
            },
        )
    }
}
