package com.hhst.youtubelite.downloader.ui

import android.app.TimePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.hhst.youtubelite.ui.components.AppAlertDialog as AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import com.hhst.youtubelite.ui.components.AppSwitch as Switch
import androidx.compose.material3.Text
import com.hhst.youtubelite.ui.components.AppTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.downloader.additions.DownloadExtrasLogic
import com.hhst.youtubelite.downloader.additions.DownloadExtrasStore
import com.hhst.youtubelite.downloader.additions.DownloadSort
import com.hhst.youtubelite.downloader.additions.LocalPlaylist
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.UUID

/**
 * mod.62 screens and dialogs for the first approved batch:
 * sorting (6), trash bin (9), scheduled downloads (10), local
 * playlists (33), rename + note (34). Sharing (35) lives in the row
 * menu and DownloadFileShare. Every feature here has its toggle in
 * download settings; the defaults keep the previous behaviour.
 */

// ---------------------------------------------------------------------------
// Sorting (6)
// ---------------------------------------------------------------------------

@Composable
internal fun sortLabel(sort: DownloadSort): String = stringResource(
    when (sort) {
        DownloadSort.PUBLISH_DATE -> R.string.download_sort_publish
        DownloadSort.NEWEST_DOWNLOAD -> R.string.download_sort_newest
        DownloadSort.OLDEST_DOWNLOAD -> R.string.download_sort_oldest
        DownloadSort.LARGEST -> R.string.download_sort_largest
        DownloadSort.SMALLEST -> R.string.download_sort_smallest
        DownloadSort.NAME -> R.string.download_sort_name
    },
)

@Composable
internal fun SortDialog(
    current: DownloadSort,
    onDismiss: () -> Unit,
    onPick: (DownloadSort) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.download_sort_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                DownloadSort.entries.forEach { sort ->
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = DownloadTokens.MinTouch)
                            .clickable { onPick(sort) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(sortLabel(sort), Modifier.weight(1f))
                        if (sort == current) {
                            Text(
                                stringResource(R.string.download_sort_current),
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

// ---------------------------------------------------------------------------
// Rename + note (34)
// ---------------------------------------------------------------------------

@Composable
internal fun RenameNoteDialog(
    item: DownloadItemUiState,
    onDismiss: () -> Unit,
    onSave: (displayName: String?, note: String?) -> Unit,
) {
    var name by remember(item.taskId) { mutableStateOf(item.displayName.orEmpty()) }
    var note by remember(item.taskId) { mutableStateOf(item.note.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.download_rename_note)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.download_original_title, item.title),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.download_display_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.size(12.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(stringResource(R.string.download_note)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    stringResource(R.string.download_rename_hint),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(name.trim().ifBlank { null }, note.trim().ifBlank { null })
            }) { Text(stringResource(R.string.confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

// ---------------------------------------------------------------------------
// Schedule (10)
// ---------------------------------------------------------------------------

/**
 * Pick a time of day and a network condition. The system time picker
 * does the clock; the network choice is Ahmad's per schedule: Wi-Fi
 * only (waits if there is none) or any network.
 */
@Composable
internal fun ScheduleDialog(
    item: DownloadItemUiState,
    onDismiss: () -> Unit,
    onSchedule: (triggerAtMs: Long, wifiOnly: Boolean) -> Unit,
    onCancelSchedule: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var wifiOnly by remember(item.taskId) { mutableStateOf(item.scheduleWifiOnly) }
    var picked by remember(item.taskId) {
        mutableStateOf(
            item.scheduledAtMs.takeIf { it > 0L } ?: DownloadExtrasLogic.nextTriggerMs(
                Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
                Calendar.getInstance().get(Calendar.MINUTE),
                System.currentTimeMillis(),
            ),
        )
    }
    val timeText = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(picked))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.download_schedule)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.download_schedule_hint),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.download_schedule_time, timeText),
                        Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        val cal = Calendar.getInstance().apply { timeInMillis = picked }
                        TimePickerDialog(
                            context,
                            { _, hour, minute ->
                                picked = DownloadExtrasLogic.nextTriggerMs(
                                    hour, minute, System.currentTimeMillis())
                            },
                            cal.get(Calendar.HOUR_OF_DAY),
                            cal.get(Calendar.MINUTE),
                            false,
                        ).show()
                    }) { Text(stringResource(R.string.download_schedule_pick)) }
                }
                Spacer(Modifier.size(8.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DownloadFilterChip(
                        wifiOnly, stringResource(R.string.download_schedule_wifi_only),
                        compact = true,
                    ) { wifiOnly = true }
                    DownloadFilterChip(
                        !wifiOnly, stringResource(R.string.download_schedule_any_network),
                        compact = true,
                    ) { wifiOnly = false }
                }
                if (onCancelSchedule != null && item.scheduledAtMs > 0L) {
                    Spacer(Modifier.size(8.dp))
                    TextButton(onClick = onCancelSchedule) {
                        Text(stringResource(R.string.download_schedule_cancel))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSchedule(picked, wifiOnly) }) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

// ---------------------------------------------------------------------------
// Local playlists (33)
// ---------------------------------------------------------------------------

@Composable
internal fun AddToPlaylistDialog(
    item: DownloadItemUiState,
    playlists: List<LocalPlaylist>,
    onDismiss: () -> Unit,
    onAdd: (LocalPlaylist) -> Unit,
    onCreateAndAdd: (String) -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.download_add_to_playlist)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (playlists.isEmpty()) {
                    Text(
                        stringResource(R.string.download_playlists_empty),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.size(8.dp))
                }
                playlists.forEach { playlist ->
                    val already = item.taskId in playlist.taskIds
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = DownloadTokens.MinTouch)
                            .clickable(enabled = !already) { onAdd(playlist) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(playlist.name, Modifier.weight(1f))
                        Text(
                            if (already) {
                                stringResource(R.string.download_playlist_already)
                            } else {
                                stringResource(
                                    R.string.download_playlist_count, playlist.taskIds.size)
                            },
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.size(12.dp))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text(stringResource(R.string.download_playlist_new_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onCreateAndAdd(newName.trim()) },
                enabled = newName.isNotBlank(),
            ) { Text(stringResource(R.string.download_playlist_create)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
internal fun PlaylistsPane(
    playlists: List<LocalPlaylist>,
    padding: PaddingValues,
    onOpen: (LocalPlaylist) -> Unit,
    onCreate: (String) -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(padding)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = DownloadTokens.PageInset, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.download_playlists_hint),
                Modifier.weight(1f),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { creating = true }) {
                Text(stringResource(R.string.download_playlist_create))
            }
        }
        DownloadHairline()
        if (playlists.isEmpty()) {
            Text(
                stringResource(R.string.download_playlists_empty),
                Modifier.padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(playlists, key = { it.id }) { playlist ->
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = DownloadTokens.MinTouch)
                            .clickable { onOpen(playlist) }
                            .padding(horizontal = DownloadTokens.PageInset, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(playlist.name)
                            Text(
                                stringResource(
                                    R.string.download_playlist_count, playlist.taskIds.size),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    DownloadHairline()
                }
            }
        }
    }
    if (creating) {
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(stringResource(R.string.download_playlist_create)) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text(stringResource(R.string.download_playlist_new_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onCreate(newName.trim())
                        newName = ""
                        creating = false
                    },
                    enabled = newName.isNotBlank(),
                ) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { creating = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
internal fun PlaylistDetailPane(
    playlist: LocalPlaylist,
    items: List<DownloadItemUiState>,
    padding: PaddingValues,
    onPlayAll: (shuffle: Boolean) -> Unit,
    onOpenItem: (DownloadItemUiState) -> Unit,
    onAction: (DownloadItemUiState, DownloadRowAction) -> Unit,
    onRemoveFromPlaylist: (DownloadItemUiState) -> Unit,
    onMove: (DownloadItemUiState, Int) -> Unit,
    onRenamePlaylist: (String) -> Unit,
    onDeletePlaylist: () -> Unit,
) {
    var renaming by remember(playlist.id) { mutableStateOf(false) }
    var confirmDelete by remember(playlist.id) { mutableStateOf(false) }
    var newName by remember(playlist.id) { mutableStateOf(playlist.name) }
    val playable = items.count { it.publishedUris.isNotEmpty() && !it.fileMissing }
    Column(Modifier.fillMaxSize().padding(padding)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState())
                .padding(horizontal = DownloadTokens.PageInset, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DownloadCapsuleButton(
                text = stringResource(R.string.download_playlist_play_all),
                onClick = { onPlayAll(false) },
                enabled = playable > 0,
                compact = true,
            )
            DownloadCapsuleButton(
                text = stringResource(R.string.download_playlist_shuffle),
                onClick = { onPlayAll(true) },
                enabled = playable > 0,
                compact = true,
            )
            TextButton(onClick = { renaming = true }) {
                Text(stringResource(R.string.download_playlist_rename))
            }
            TextButton(onClick = { confirmDelete = true }) {
                Text(stringResource(R.string.download_playlist_delete))
            }
        }
        Text(
            stringResource(R.string.download_playlist_count, items.size),
            Modifier.padding(horizontal = DownloadTokens.PageInset, vertical = 4.dp),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DownloadHairline()
        if (items.isEmpty()) {
            Text(
                stringResource(R.string.download_playlist_no_items),
                Modifier.padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(items, key = { it.taskId }) { item ->
                    DownloadItemRow(
                        item = item,
                        onOpen = { onOpenItem(item) },
                        onAction = { onAction(item, it) },
                    )
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = DownloadTokens.PageInset),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { onMove(item, -1) }) {
                            Text(stringResource(R.string.download_move_up))
                        }
                        TextButton(onClick = { onMove(item, 1) }) {
                            Text(stringResource(R.string.download_move_down))
                        }
                        TextButton(onClick = { onRemoveFromPlaylist(item) }) {
                            Text(stringResource(R.string.download_playlist_remove_item))
                        }
                    }
                    DownloadHairline()
                }
            }
        }
    }
    if (renaming) {
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.download_playlist_rename)) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { onRenamePlaylist(newName.trim()); renaming = false },
                    enabled = newName.isNotBlank(),
                ) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { renaming = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.download_playlist_delete)) },
            text = { Text(stringResource(R.string.download_playlist_delete_hint)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDeletePlaylist() }) {
                    Text(stringResource(R.string.download_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Trash bin (9)
// ---------------------------------------------------------------------------

@Composable
internal fun TrashPane(
    items: List<DownloadItemUiState>,
    trashedAtByTask: Map<String, Long>,
    keepDays: Long,
    padding: PaddingValues,
    onRestore: (DownloadItemUiState) -> Unit,
    onDeleteForever: (DownloadItemUiState) -> Unit,
    onEmptyTrash: () -> Unit,
) {
    var confirmEmpty by remember { mutableStateOf(false) }
    val totalBytes = remember(items) { items.sumOf(::downloadItemBytes) }
    Column(Modifier.fillMaxSize().padding(padding)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = DownloadTokens.PageInset, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(
                    R.string.download_trash_summary,
                    items.size,
                    DownloadPresentation.formatBytes(totalBytes),
                    keepDays.toInt(),
                ),
                Modifier.weight(1f),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (items.isNotEmpty()) {
                TextButton(onClick = { confirmEmpty = true }) {
                    Text(stringResource(R.string.download_trash_empty))
                }
            }
        }
        DownloadHairline()
        if (items.isEmpty()) {
            Text(
                stringResource(R.string.download_trash_is_empty),
                Modifier.padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(items, key = { it.taskId }) { item ->
                    Column(Modifier.padding(horizontal = DownloadTokens.PageInset, vertical = 8.dp)) {
                        Text(item.shownTitle, maxLines = 2)
                        val daysLeft = DownloadExtrasLogic.trashDaysLeft(
                            com.hhst.youtubelite.downloader.additions.DownloadMeta(
                                trashedAtMs = trashedAtByTask[item.taskId] ?: 0L),
                            System.currentTimeMillis(),
                            keepDays,
                        )
                        Text(
                            stringResource(
                                R.string.download_trash_item_meta,
                                DownloadPresentation.formatBytes(downloadItemBytes(item)),
                                daysLeft.toInt(),
                            ),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { onRestore(item) }) {
                                Text(stringResource(R.string.download_trash_restore))
                            }
                            TextButton(onClick = { onDeleteForever(item) }) {
                                Text(stringResource(R.string.download_trash_delete_forever))
                            }
                        }
                    }
                    DownloadHairline()
                }
            }
        }
    }
    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text(stringResource(R.string.download_trash_empty)) },
            text = { Text(stringResource(R.string.download_trash_empty_hint)) },
            confirmButton = {
                TextButton(onClick = { confirmEmpty = false; onEmptyTrash() }) {
                    Text(stringResource(R.string.download_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmpty = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Settings section: one toggle per feature (organised, defaults safe)
// ---------------------------------------------------------------------------

@Composable
internal fun DownloadExtrasSettingsSection() {
    val context = LocalContext.current
    val manager: com.hhst.youtubelite.extension.ExtensionManager =
        org.koin.compose.koinInject()
    val keys = com.hhst.youtubelite.extension.PreferenceKeys
    @Composable
    fun toggleRow(key: String, titleRes: Int, summaryRes: Int) {
        var checked by remember(key) { mutableStateOf(manager.isEnabled(key)) }
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = DownloadTokens.MinTouch)
                .clickable {
                    checked = !checked
                    manager.setEnabled(key, checked)
                }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(titleRes), color = MaterialTheme.colorScheme.onSurface)
                Text(
                    stringResource(summaryRes),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = checked, onCheckedChange = {
                checked = it
                manager.setEnabled(key, it)
            })
        }
        DownloadHairline()
    }
    Text(
        text = stringResource(R.string.download_extras_section),
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
        color = MaterialTheme.colorScheme.onSurface,
    )
    toggleRow(keys.DOWNLOADS_SORT_ENABLED,
        R.string.download_sort_title, R.string.download_sort_summary)
    toggleRow(keys.DOWNLOADS_TRASH_ENABLED,
        R.string.download_trash_title, R.string.download_trash_summary_setting)
    // Trash keep-days, chosen from fixed steps so it stays simple.
    var trashDays by remember { mutableStateOf(DownloadExtrasStore.trashDays(context)) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.download_trash_days),
            Modifier.weight(1f),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(7L, 30L, 90L).forEach { days ->
                DownloadFilterChip(
                    trashDays == days,
                    stringResource(R.string.download_trash_days_value, days.toInt()),
                    compact = true,
                ) {
                    trashDays = days
                    DownloadExtrasStore.setTrashDays(context, days)
                }
            }
        }
    }
    DownloadHairline()
    toggleRow(keys.DOWNLOADS_SCHEDULE_ENABLED,
        R.string.download_schedule, R.string.download_schedule_summary)
    toggleRow(keys.DOWNLOADS_PLAYLISTS_ENABLED,
        R.string.download_playlists_title, R.string.download_playlists_summary)
    toggleRow(keys.DOWNLOADS_RENAME_ENABLED,
        R.string.download_rename_note, R.string.download_rename_summary)
    toggleRow(keys.DOWNLOADS_SHARE_ENABLED,
        R.string.download_share_file, R.string.download_share_summary)
}

/** A fresh local playlist with a stable id. */
internal fun newLocalPlaylist(name: String): LocalPlaylist = LocalPlaylist(
    id = UUID.randomUUID().toString(),
    name = name,
    createdAtMs = System.currentTimeMillis(),
)
