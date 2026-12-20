package com.hhst.youtubelite.extension

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.hhst.youtubelite.R
import com.hhst.youtubelite.diagnostics.AppLog
import com.hhst.youtubelite.diagnostics.DiagnosticOperation
import com.hhst.youtubelite.diagnostics.DiagnosticOutcome
import com.hhst.youtubelite.ui.theme.SettingsTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/**
 * Export channel list (mod.20 item 5): all subscribed channels as a
 * plain-text file, one per line — "Name — https://www.youtube.com/channel/<id>".
 *
 * The channel source is the persisted directory
 * ([ExtensionManager.subsChannelDirectory]), so the export works
 * without loading Subscriptions; it is empty until Subscriptions has
 * loaded once (same caveat as the Settings channels checklist). The
 * file goes through the same save-picker path the settings backup
 * uses (SettingsDataScreen's CreateDocument export): the user picks
 * where to save it, and the share sheet can send it on from there.
 * This composable is deliberately NOT wired into any screen here —
 * the integration step places [ExportChannelsRow] in Settings.
 */

/** The exported text, or "" when no channel is known yet. */
fun exportChannelListText(manager: ExtensionManager): String {
    val body = manager.subsChannelDirectory()
        .joinToString("\n") { (id, name) -> "$name — https://www.youtube.com/channel/$id" }
    return if (body.isEmpty()) "" else body + "\n"
}

/** A Settings-style row (icon + title + summary) that exports the channel list. */
@Composable
fun ExportChannelsRow(manager: ExtensionManager = koinInject(), modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.subs_export_channels)
    val summary = stringResource(R.string.subs_export_channels_summary)
    val emptyMessage = stringResource(R.string.subs_export_channels_empty)
    var pendingExport by remember { mutableStateOf<DiagnosticOperation?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        val operation = pendingExport.also { pendingExport = null }
        if (uri == null) {
            operation?.finish(DiagnosticOutcome.CANCELLED, "file_picker_cancelled")
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val written = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(exportChannelListText(manager).toByteArray())
                    } != null
                }.getOrDefault(false)
            }
            operation?.finish(if (written) DiagnosticOutcome.SUCCESS else DiagnosticOutcome.FAILURE,
                if (written) "channels_saved" else "file_write_failed")
            Toast.makeText(
                context,
                if (written) R.string.settings_export_done else R.string.settings_export_failed,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = SettingsTokens.RowHeight)
            .clickable(role = Role.Button) {
                if (manager.subsChannelDirectory().isEmpty()) {
                    Toast.makeText(context, emptyMessage, Toast.LENGTH_SHORT).show()
                    return@clickable
                }
                pendingExport?.finish(DiagnosticOutcome.SUPERSEDED, "picker_reopened")
                pendingExport = AppLog.operation(AppLog.Category.STORAGE, "channel_list_export")
                exportLauncher.launch("litube-channels.txt")
            }
            .padding(
                start = SettingsTokens.PageInset,
                end = SettingsTokens.PageInset,
                top = SettingsTokens.RowPadding,
                bottom = SettingsTokens.RowPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(SettingsTokens.IconSlot), contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(R.drawable.ic_share),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(SettingsTokens.IconSize),
            )
        }
        Spacer(Modifier.width(SettingsTokens.LabelGap))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
